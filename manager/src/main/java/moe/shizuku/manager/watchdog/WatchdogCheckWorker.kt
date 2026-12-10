package moe.shizuku.manager.watchdog

import android.content.Context
import android.os.UserManager
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.receiver.ShizukuReceiverStarter
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

class WatchdogCheckWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!ShizukuSettings.isWatchdogEnabled()) {
            cancel(applicationContext)
            return Result.success()
        }

        if (!WatchdogService.isRunning()) {
            WatchdogService.start(applicationContext)
        }

        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!ShizukuSettings.isUserStopped() &&
            !alive &&
            ShizukuStateMachine.get() != ShizukuStateMachine.State.STARTING
        ) {
            ShizukuStateMachine.update()
            runCatching {
                ShizukuReceiverStarter.start(applicationContext)
            }.onFailure {
                Log.w(AppConstants.TAG, "WatchdogCheckWorker recovery start failed", it)
            }
        }

        return Result.success()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "shizuku_watchdog_periodic"

        private fun isUserUnlocked(context: Context): Boolean {
            return context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        }

        @JvmStatic
        fun ensureScheduled(context: Context) {
            val appContext = context.applicationContext ?: context
            if (!isUserUnlocked(appContext)) {
                return
            }
            runCatching {
                val request = PeriodicWorkRequestBuilder<WatchdogCheckWorker>(15, TimeUnit.MINUTES)
                    .build()
                WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            }.onFailure {
                Log.w(AppConstants.TAG, "Failed to schedule WatchdogCheckWorker", it)
            }
        }

        @JvmStatic
        fun cancel(context: Context) {
            val appContext = context.applicationContext ?: context
            if (!isUserUnlocked(appContext)) {
                return
            }
            runCatching {
                WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            }.onFailure {
                Log.w(AppConstants.TAG, "Failed to cancel WatchdogCheckWorker", it)
            }
        }
    }
}
