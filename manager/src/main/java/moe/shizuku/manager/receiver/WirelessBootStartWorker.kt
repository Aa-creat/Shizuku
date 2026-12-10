package moe.shizuku.manager.receiver

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbMdns
import moe.shizuku.manager.adb.AdbMdnsResult
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.adb.AdbWirelessHelper
import moe.shizuku.manager.starter.Starter
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UserHandleCompat
import moe.shizuku.manager.watchdog.WatchdogCheckWorker
import moe.shizuku.manager.watchdog.WatchdogService
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class WirelessBootStartWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val adbWirelessHelper = AdbWirelessHelper()

    override suspend fun doWork(): Result {
        if (ShizukuStateMachine.get() == ShizukuStateMachine.State.STOPPING) {
            var waited = 0L
            while (waited < 2_000L && runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                delay(100L)
                waited += 100L
            }
        }

        if (UserHandleCompat.myUserId() > 0 || runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            ShizukuStateMachine.update()
            UserPresentRestartReceiver.setEnabled(applicationContext, false)
            BootStartNotifications.dismiss(applicationContext)
            return Result.success()
        }

        if (ShizukuSettings.isUserStopped()) {
            UserPresentRestartReceiver.setEnabled(applicationContext, false)
            BootStartNotifications.dismiss(applicationContext)
            return Result.success()
        }

        val activeTcpPort = EnvironmentUtils.getAdbTcpPort()
        val configuredPort = adbWirelessHelper.getConfiguredTcpipPort()
        val hasSecureSettingsPermission =
            applicationContext.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
        val wifiRequired = EnvironmentUtils.isWifiRequired()

        if (wifiRequired && !hasSecureSettingsPermission && activeTcpPort !in 1..65535 && configuredPort == null) {
            Log.w(AppConstants.TAG, "Wireless boot worker missing WRITE_SECURE_SETTINGS")
            BootStartNotifications.showPermissionError(applicationContext)
            return Result.failure()
        }

        if (wifiRequired) {
            val keyguardManager =
                applicationContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (keyguardManager != null && (keyguardManager.isDeviceLocked || keyguardManager.isKeyguardLocked)) {
                Log.i(AppConstants.TAG, "Wireless boot worker waiting for user unlock")
                UserPresentRestartReceiver.setEnabled(applicationContext, true)
                BootStartNotifications.showWaitingForUnlock(applicationContext)
                return Result.success()
            }
        }

        UserPresentRestartReceiver.setEnabled(applicationContext, false)

        try {
            BootStartNotifications.showConnecting(applicationContext)

            val cr = applicationContext.contentResolver
            if (hasSecureSettingsPermission) {
                AdbStarter.putGlobalIntIfChanged(cr, Settings.Global.ADB_ENABLED, 1)
                AdbStarter.putGlobalLongIfChanged(cr, "adb_allowed_connection_time", 0L)
            }

            if (activeTcpPort > 0 && !ShizukuSettings.getTcpMode()) {
                AdbStarter.stopTcp(applicationContext, activeTcpPort)
            }

            val target = if (!EnvironmentUtils.isWifiRequired() && activeTcpPort in 1..65535) {
                AdbMdnsResult("127.0.0.1", activeTcpPort)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasSecureSettingsPermission) {
                withContext(Dispatchers.IO) {
                    try {
                        discoverWirelessAdbTarget()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(AppConstants.TAG, "Wireless ADB discovery failed", e)
                        null
                    }
                }
            } else if (activeTcpPort in 1..65535) {
                AdbMdnsResult("127.0.0.1", activeTcpPort)
            } else if (configuredPort != null) {
                AdbMdnsResult("127.0.0.1", configuredPort)
            } else {
                null
            }

            if (target == null || !target.isValid) {
                Log.w(AppConstants.TAG, "Failed to discover wireless ADB target")
                if (runAttemptCount >= 5) {
                    BootStartNotifications.showFailure(
                        applicationContext,
                        applicationContext.getString(R.string.wireless_boot_wifi_required)
                    )
                    return Result.failure()
                }
                BootStartNotifications.showWaitingForRetry(applicationContext)
                return Result.retry()
            }

            Log.i(AppConstants.TAG, "Starting Shizuku with wireless ADB on ${target.host}:${target.port}")
            AdbStarter.startAdb(applicationContext, host = target.host, port = target.port)

            val binderStarted = runCatching {
                Starter.waitForBinder(30_000L)
                true
            }.getOrElse {
                runCatching { Shizuku.pingBinder() }.getOrDefault(false)
            }

            if (binderStarted) {
                Log.i(AppConstants.TAG, "Shizuku started successfully via WirelessBootStartWorker")
                ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ADB)
                ShizukuSettings.setUserStopped(false)

                if (ShizukuSettings.isWatchdogEnabled()) {
                    WatchdogService.start(applicationContext)
                    WatchdogCheckWorker.ensureScheduled(applicationContext)
                }

                BootStartNotifications.dismiss(applicationContext)
                return Result.success()
            } else {
                Log.w(AppConstants.TAG, "Timed out waiting for Shizuku binder after adb start")
                if (runAttemptCount >= 5) {
                    BootStartNotifications.showFailure(
                        applicationContext,
                        applicationContext.getString(R.string.start_service_timeout)
                    )
                    return Result.failure()
                }
                BootStartNotifications.showWaitingForRetry(applicationContext)
                return Result.retry()
            }
        } catch (e: CancellationException) {
            Log.i(AppConstants.TAG, "WirelessBootStartWorker cancelled", e)
            if (!ShizukuSettings.isUserStopped() && !runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                BootStartNotifications.showWaitingForRetry(applicationContext)
            }
            throw e
        } catch (e: Exception) {
            Log.e(AppConstants.TAG, "WirelessBootStartWorker error", e)
            if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ADB)
                ShizukuSettings.setUserStopped(false)
                if (ShizukuSettings.isWatchdogEnabled()) {
                    WatchdogService.start(applicationContext)
                    WatchdogCheckWorker.ensureScheduled(applicationContext)
                }
                BootStartNotifications.dismiss(applicationContext)
                return Result.success()
            }
            if (runAttemptCount >= 5) {
                BootStartNotifications.showFailure(
                    applicationContext,
                    e.message ?: applicationContext.getString(R.string.notification_service_start_failed)
                )
                return Result.failure()
            }
            BootStartNotifications.showWaitingForRetry(applicationContext)
            return Result.retry()
        }
    }

    private suspend fun discoverWirelessAdbTarget(): AdbMdnsResult? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null
        }

        return callbackFlow {
            val cr = applicationContext.contentResolver
            val km = applicationContext.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            var unlockReceiver: BroadcastReceiver? = null
            var timeoutJob: Job? = null
            var awaitingAuth = false

            val adbMdns = AdbMdns(applicationContext, AdbMdns.TLS_CONNECT) { result ->
                if (result.isValid) {
                    trySend(result)
                }
            }

            fun startDiscoveryWithTimeout() {
                awaitingAuth = false
                try {
                    adbMdns.start()
                } catch (e: Exception) {
                    Log.w(AppConstants.TAG, "mDNS start failed", e)
                }
                timeoutJob?.cancel()
                timeoutJob = launch {
                    delay(15_000L)
                    close(TimeoutException("Timed out during mDNS port discovery"))
                }
            }

            fun handleKeyguardOrAuth() {
                if ((km.isKeyguardLocked || km.isDeviceLocked) && unlockReceiver == null) {
                    val filter = IntentFilter(Intent.ACTION_USER_PRESENT)
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            if (intent.action == Intent.ACTION_USER_PRESENT) {
                                runCatching { context.unregisterReceiver(this) }
                                unlockReceiver = null
                                AdbStarter.putGlobalIntIfChanged(cr, "adb_wifi_enabled", 1)
                            }
                        }
                    }
                    unlockReceiver = receiver
                    ContextCompat.registerReceiver(
                        applicationContext,
                        receiver,
                        filter,
                        ContextCompat.RECEIVER_NOT_EXPORTED
                    )
                    timeoutJob?.cancel()
                } else {
                    awaitingAuth = true
                    timeoutJob?.cancel()
                    timeoutJob = launch {
                        delay(15_000L)
                        close(SecurityException("Network is not authorized for wireless debugging"))
                    }
                }
                adbMdns.stop()
            }

            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) {
                    when (Settings.Global.getInt(cr, "adb_wifi_enabled", 0)) {
                        0 -> if (awaitingAuth) {
                            close(SecurityException("Network is not authorized for wireless debugging"))
                        } else {
                            handleKeyguardOrAuth()
                        }
                        1 -> startDiscoveryWithTimeout()
                    }
                }
            }

            cr.registerContentObserver(Settings.Global.getUriFor("adb_wifi_enabled"), false, observer)
            val enabled = AdbStarter.putGlobalIntIfChanged(cr, "adb_wifi_enabled", 1)
            if (!enabled && Settings.Global.getInt(cr, "adb_wifi_enabled", 0) != 1) {
                close(SecurityException("Permission denied enabling adb_wifi_enabled (Android 15+ MANAGE_DEBUGGING)"))
            } else {
                startDiscoveryWithTimeout()
            }

            awaitClose {
                adbMdns.stop()
                timeoutJob?.cancel()
                cr.unregisterContentObserver(observer)
                unlockReceiver?.let {
                    runCatching { applicationContext.unregisterReceiver(it) }
                }
            }
        }.first()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "wireless_boot_start"

        fun getStartableAdbPort(): Int? = AdbWirelessHelper().getStartableAdbPort()

        private fun isUserUnlocked(context: Context): Boolean {
            return context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        }

        private fun isRunning(context: Context): Boolean = try {
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWork(UNIQUE_WORK_NAME)
                .get(2, TimeUnit.SECONDS)
                .any { it.state == WorkInfo.State.RUNNING }
        } catch (_: Exception) {
            false
        }

        fun enqueue(context: Context) {
            val appContext = context.applicationContext ?: context
            if (!isUserUnlocked(appContext)) {
                Log.w(AppConstants.TAG, "User is locked (Direct Boot), deferring WirelessBootStartWorker enqueue")
                return
            }

            // Boot, unlock and Wi-Fi triggers arrive together; REPLACE would cancel an in-flight
            // ADB start and restart it from scratch.
            if (isRunning(appContext)) {
                Log.i(AppConstants.TAG, "Wireless boot start already running, skip enqueue")
                return
            }

            val constraints = if (EnvironmentUtils.isWifiRequired()) {
                BootStartNotifications.showWaitingForNetwork(appContext)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val wifiRequest = NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                        .build()
                    Constraints.Builder()
                        .setRequiredNetworkRequest(wifiRequest, NetworkType.UNMETERED)
                        .build()
                } else {
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .build()
                }
            } else {
                BootStartNotifications.showConnecting(appContext)
                Constraints.NONE
            }

            val request = OneTimeWorkRequestBuilder<WirelessBootStartWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .build()

            runCatching {
                WorkManager.getInstance(appContext).enqueueUniqueWork(
                    UNIQUE_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    request
                )
            }.onFailure {
                Log.w(AppConstants.TAG, "Failed to enqueue WirelessBootStartWorker", it)
            }
        }

        fun cancel(context: Context) {
            val appContext = context.applicationContext ?: context
            if (isUserUnlocked(appContext)) {
                runCatching {
                    WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK_NAME)
                }.onFailure {
                    Log.w(AppConstants.TAG, "Failed to cancel WirelessBootStartWorker", it)
                }
            }
            UserPresentRestartReceiver.setEnabled(appContext, false)
            BootStartNotifications.dismiss(appContext)
        }
    }
}
