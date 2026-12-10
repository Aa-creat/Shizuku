package moe.shizuku.manager.watchdog

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import moe.shizuku.manager.MainActivity
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean

class WatchdogService : Service() {

    companion object {
        private const val TAG = "ShizukuWatchdog"
        const val ACTION_STOP_SERVICE = "moe.shizuku.manager.watchdog.action.STOP"
        const val NOTIFICATION_ID_WATCHDOG = 1001
        const val NOTIFICATION_ID_CRASH = 1002
        const val CHANNEL_ID_WATCHDOG = "watchdog_status"
        const val CRASH_CHANNEL_ID = "crash_reports"
        const val HEALTH_CHECK_INTERVAL_MS = 60_000L

        private val isRunning = AtomicBoolean(false)

        @JvmStatic
        fun start(context: Context) {
            val appContext = context.applicationContext ?: context
            val intent = Intent(appContext, WatchdogService::class.java)
            runCatching {
                ContextCompat.startForegroundService(appContext, intent)
            }.onFailure {
                Log.w(TAG, "Failed to start WatchdogService", it)
            }
        }

        @JvmStatic
        fun stop(context: Context) {
            val appContext = context.applicationContext ?: context
            runCatching {
                appContext.stopService(Intent(appContext, WatchdogService::class.java))
            }.onFailure {
                Log.w(TAG, "Failed to stop WatchdogService", it)
            }
        }

        @JvmStatic
        fun isRunning(): Boolean = isRunning.get()
    }

    private val handler = Handler(Looper.getMainLooper())
    private val recoveryThrottle = WatchdogRecoveryThrottle()
    private var crashNotifiedForCurrentDeath = false

    private val healthCheck = object : Runnable {
        override fun run() {
            recoverIfNecessary()
            handler.postDelayed(this, HEALTH_CHECK_INTERVAL_MS)
        }
    }

    private val stateListener: (ShizukuStateMachine.State) -> Unit = { state ->
        when (state) {
            ShizukuStateMachine.State.RUNNING -> {
                crashNotifiedForCurrentDeath = false
                recoveryThrottle.reset()
            }
            ShizukuStateMachine.State.CRASHED -> {
                if (!crashNotifiedForCurrentDeath &&
                    ShizukuSettings.isWatchdogEnabled() &&
                    !ShizukuSettings.isUserStopped()
                ) {
                    crashNotifiedForCurrentDeath = true
                    showCrashNotification()
                    handler.post { recoverIfNecessary() }
                }
            }
            else -> Unit
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning.set(true)
        createWatchdogNotificationChannel()

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID_WATCHDOG,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID_WATCHDOG, notification)
        }

        ShizukuStateMachine.addListener(stateListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            ShizukuSettings.setWatchdog(applicationContext, false)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!ShizukuSettings.isWatchdogEnabled()) {
            stopSelf()
            return START_NOT_STICKY
        }

        handler.removeCallbacks(healthCheck)
        handler.post(healthCheck)
        return START_STICKY
    }

    private fun recoverIfNecessary() {
        if (!ShizukuSettings.isWatchdogEnabled() || ShizukuSettings.isUserStopped()) {
            return
        }

        val currentState = ShizukuStateMachine.get()
        if (currentState == ShizukuStateMachine.State.STOPPING) {
            return
        }

        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!recoveryThrottle.shouldRecover(
                serverAlive = alive,
                starting = currentState == ShizukuStateMachine.State.STARTING,
                nowMs = SystemClock.elapsedRealtime()
            )
        ) {
            return
        }

        Log.w(TAG, "Watchdog detected dead Shizuku server (state=$currentState), scheduling recovery")
        ShizukuStateMachine.update()
        runCatching {
            ShizukuReceiverStarter.start(applicationContext)
        }.onFailure {
            Log.w(TAG, "Watchdog recovery start failed", it)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(healthCheck)
        handler.removeCallbacksAndMessages(null)
        ShizukuStateMachine.removeListener(stateListener)
        isRunning.set(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createWatchdogNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return
        }
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID_WATCHDOG,
                getString(R.string.notification_channel_watchdog),
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun buildNotification(): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val launchPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, WatchdogService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val stopPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            PendingIntent.getService(
                this,
                1,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID_WATCHDOG)
            .setSmallIcon(R.drawable.ic_system_icon)
            .setColor(ContextCompat.getColor(this, R.color.notification))
            .setContentTitle(getString(R.string.notification_watchdog_title))
            .setContentText(getString(R.string.notification_watchdog_content))
            .setContentIntent(launchPendingIntent)
            .addAction(
                R.drawable.ic_close_24,
                getString(R.string.watchdog_turn_off),
                stopPendingIntent
            )
            .setOngoing(true)
            .build()
    }

    private fun showCrashNotification() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CRASH_CHANNEL_ID,
                    getString(R.string.notification_channel_watchdog_crash),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            2,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disableIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, CRASH_CHANNEL_ID)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val disablePendingIntent = PendingIntent.getActivity(
            this,
            3,
            disableIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, CRASH_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_system_icon)
            .setColor(ContextCompat.getColor(this, R.color.notification))
            .setContentTitle(getString(R.string.watchdog_shizuku_crashed_title))
            .setContentText(getString(R.string.watchdog_shizuku_crashed_text))
            .setContentIntent(openAppPendingIntent)
            .setAutoCancel(true)
            .addAction(
                0,
                getString(R.string.watchdog_shizuku_crashed_action_turn_off_alerts),
                disablePendingIntent
            )
            .build()

        runCatching {
            manager.notify(NOTIFICATION_ID_CRASH, notification)
        }
    }
}
