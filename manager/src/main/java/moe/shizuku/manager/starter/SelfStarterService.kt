package moe.shizuku.manager.starter

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbKeyException
import moe.shizuku.manager.adb.AdbMdns
import moe.shizuku.manager.adb.AdbMdnsResult
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.adb.AdbWirelessHelper
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.watchdog.WatchdogCheckWorker
import moe.shizuku.manager.watchdog.WatchdogService
import rikka.shizuku.Shizuku
import java.net.ConnectException

class SelfStarterService : Service(), LifecycleOwner {

    companion object {
        const val EXTRA_AUTO_ENABLE_WIRELESS_DEBUGGING =
            "moe.shizuku.manager.extra.AUTO_ENABLE_WIRELESS_DEBUGGING"
        const val EXTRA_FORCE_RESTART =
            "moe.shizuku.manager.extra.FORCE_RESTART"
        const val EXTRA_DISABLE_WIRELESS_DEBUGGING_WHEN_FINISHED =
            "moe.shizuku.manager.extra.DISABLE_WIRELESS_DEBUGGING_WHEN_FINISHED"
        const val EXTRA_STARTED_BY_WATCHDOG =
            "moe.shizuku.manager.extra.STARTED_BY_WATCHDOG"
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    private val targetLive = MutableLiveData<AdbMdnsResult>()
    private var adbMdns: AdbMdns? = null
    private val adbWirelessHelper = AdbWirelessHelper()
    private var disableWirelessDebuggingWhenFinished = false
    private var isStarting = false

    private val targetObserver = Observer<AdbMdnsResult> { result ->
        if (result.isValid) {
            if (isStarting) return@Observer
            Log.i(
                AppConstants.TAG,
                "Discovered adb target via mDNS: ${result.host}:${result.port}, starting Shizuku directly"
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                adbMdns?.stop()
            }
            startShizukuViaAdb(result.host, result.port, disableWirelessDebuggingWhenFinished)
        } else {
            Log.w(AppConstants.TAG, "mDNS returned invalid target: ${result.host}:${result.port}")
        }
    }

    override fun onCreate() {
        super.onCreate()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        startServiceNotification()
        Log.i(AppConstants.TAG, "SelfStarterService created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        Log.i(AppConstants.TAG, "SelfStarterService starting command")

        ShizukuSettings.setUserStopped(false)

        val forceRestart = intent?.getBooleanExtra(EXTRA_FORCE_RESTART, false) == true
        disableWirelessDebuggingWhenFinished =
            intent?.getBooleanExtra(EXTRA_DISABLE_WIRELESS_DEBUGGING_WHEN_FINISHED, false) == true
        val startedByWatchdog = intent?.getBooleanExtra(EXTRA_STARTED_BY_WATCHDOG, false) == true

        if (startedByWatchdog) {
            Log.i(AppConstants.TAG, "SelfStarterService invoked by WatchdogService")
        }

        // Already running? Manual start can choose to force restart.
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            if (!forceRestart) {
                Log.i(AppConstants.TAG, "Shizuku is already running, stopping service.")
                stopSelf()
                return START_NOT_STICKY
            }
            Log.i(AppConstants.TAG, "Shizuku is running, forcing stop before restart.")
            ShizukuStateMachine.set(ShizukuStateMachine.State.STOPPING)
            try {
                Shizuku.exit()
                Thread.sleep(300)
            } catch (tr: Throwable) {
                Log.w(AppConstants.TAG, "Failed to force stop Shizuku before restart", tr)
            }
        }

        val autoEnableWirelessDebugging =
            intent?.getBooleanExtra(EXTRA_AUTO_ENABLE_WIRELESS_DEBUGGING, false) == true
        if (autoEnableWirelessDebugging && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            adbWirelessHelper.validateThenEnableWirelessAdb(contentResolver, this, false)
        }

        val activeTcpPort = EnvironmentUtils.getAdbTcpPort()
        if (activeTcpPort in 1..65535 && ShizukuSettings.getTcpMode()) {
            Log.i(AppConstants.TAG, "Using active ADB TCP port: $activeTcpPort")
            startShizukuViaAdb("127.0.0.1", activeTcpPort, disableWirelessDebuggingWhenFinished)
            return START_NOT_STICKY
        }

        val wirelessEnabled = Settings.Global.getInt(contentResolver, "adb_wifi_enabled", 0) == 1
        Log.d(AppConstants.TAG, "Wireless Debugging enabled setting: $wirelessEnabled")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wirelessEnabled) {
            Log.i(AppConstants.TAG, "Starting mDNS discovery for wireless ADB port.")

            targetLive.removeObserver(targetObserver)
            targetLive.observeForever(targetObserver)

            if (adbMdns == null) {
                adbMdns = AdbMdns(
                    context = this,
                    serviceType = AdbMdns.TLS_CONNECT,
                    observer = targetObserver
                )
            }
            adbMdns?.start()
        } else {
            Log.i(
                AppConstants.TAG,
                "Using fallback: EnvironmentUtils/Custom Port for ADB port (or wireless debugging setting off)."
            )
            val systemPort = EnvironmentUtils.getAdbTcpPort()
            val customPort = adbWirelessHelper.getConfiguredTcpipPort() ?: -1
            val port = if (systemPort in 1..65535) systemPort else customPort

            if (port in 1..65535) {
                Log.i(AppConstants.TAG, "Found adb port: $port, starting Shizuku directly.")
                startShizukuViaAdb("127.0.0.1", port, disableWirelessDebuggingWhenFinished)
            } else {
                Log.e(AppConstants.TAG, "Could not determine ADB TCP port, aborting.")
                stopSelf()
            }
        }

        // Service should only run once per trigger
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int) {
        Log.w(AppConstants.TAG, "SelfStarterService timed out (startId=$startId), stopping")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            adbMdns?.stop()
        }
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(AppConstants.TAG, "SelfStarterService timed out (startId=$startId, fgsType=$fgsType), stopping")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            adbMdns?.stop()
        }
        stopSelf()
    }

    private fun startShizukuViaAdb(
        host: String,
        port: Int,
        disableWirelessDebuggingWhenFinished: Boolean
    ) {
        if (isStarting) return
        isStarting = true

        lifecycleScope.launch(Dispatchers.Main) {
            Toast.makeText(this@SelfStarterService, "Starting Shizuku service...", Toast.LENGTH_SHORT)
                .show()
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                AdbStarter.startAdb(
                    context = this@SelfStarterService,
                    host = host,
                    port = port,
                    disableWifiAfter = disableWirelessDebuggingWhenFinished
                )
                runCatching { Starter.waitForBinder(30_000L) }
                ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ADB)
                ShizukuSettings.setUserStopped(false)
                maybeStartWatchdog()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(AppConstants.TAG, "SelfStarterService ADB start failed", e)
                withContext(Dispatchers.Main) {
                    val message = when (e) {
                        is AdbKeyException -> getString(R.string.adb_error_key_store)
                        is ConnectException -> "ADB Connection failed to $host:$port"
                        else -> "Error: ${e.message}"
                    }
                    Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
                }
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    isStarting = false
                    stopSelf()
                }
            }
        }
    }

    private fun maybeStartWatchdog() {
        if (!ShizukuSettings.isWatchdogEnabled()) {
            return
        }
        WatchdogService.start(this)
        WatchdogCheckWorker.ensureScheduled(this)
    }

    private fun startServiceNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    AppConstants.NOTIFICATION_CHANNEL_STATUS,
                    getString(R.string.notification_channel_service_status),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }

        val notification = NotificationCompat.Builder(this, AppConstants.NOTIFICATION_CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_system_icon)
            .setColor(ContextCompat.getColor(this, R.color.notification))
            .setContentTitle(getString(R.string.notification_service_starting))
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                AppConstants.NOTIFICATION_ID_STATUS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
            )
        } else {
            startForeground(AppConstants.NOTIFICATION_ID_STATUS, notification)
        }
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Log.i(AppConstants.TAG, "SelfStarterService destroying")
            adbMdns?.stop()
        }

        targetLive.removeObserver(targetObserver)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
