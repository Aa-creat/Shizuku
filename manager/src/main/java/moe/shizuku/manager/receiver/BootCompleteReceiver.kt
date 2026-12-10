package moe.shizuku.manager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.watchdog.WatchdogCheckWorker
import moe.shizuku.manager.watchdog.WatchdogService
import kotlin.concurrent.thread

class BootCompleteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (Intent.ACTION_LOCKED_BOOT_COMPLETED != action &&
            Intent.ACTION_BOOT_COMPLETED != action
        ) {
            return
        }

        // Root shell acquisition and the starter command block; keep them off the main thread.
        val pendingResult = goAsync()
        thread(name = "ShizukuBootStart") {
            try {
                val userUnlocked =
                    context.getSystemService(UserManager::class.java)?.isUserUnlocked == true

                if (action == Intent.ACTION_LOCKED_BOOT_COMPLETED) {
                    val rootBootEnabled = ShizukuSettings.getPreferences()
                        .getBoolean(ShizukuSettings.KEEP_START_ON_BOOT, false)
                    if (rootBootEnabled && (userUnlocked || EnvironmentUtils.isRooted())) {
                        ShizukuReceiverStarter.startOnBoot(context)
                    }
                    return@thread
                }

                if (!userUnlocked) {
                    return@thread
                }

                ShizukuReceiverStarter.startOnBoot(context)

                if (ShizukuSettings.isWatchdogEnabled()) {
                    WatchdogCheckWorker.ensureScheduled(context)
                    WatchdogService.start(context)
                }
            } catch (t: Throwable) {
                Log.e(AppConstants.TAG, "Boot start failed", t)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
