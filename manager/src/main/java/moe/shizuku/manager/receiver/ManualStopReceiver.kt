package moe.shizuku.manager.receiver

import android.content.Context
import android.content.Intent
import android.util.Log
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.BuildConfig
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.watchdog.WatchdogService
import rikka.shizuku.Shizuku

class ManualStopReceiver : AuthenticatedReceiver() {
    override fun onAuthenticated(context: Context, intent: Intent) {
        val action = intent.action
        if (action == "${BuildConfig.APPLICATION_ID}.STOP" ||
            action == "${context.packageName}.STOP" ||
            action == "moe.shizuku.privileged.api.STOP"
        ) {
            Log.i(AppConstants.TAG, "Received manual stop broadcast")
            ShizukuSettings.setUserStopped(true)
            ShizukuStateMachine.set(ShizukuStateMachine.State.STOPPING)
            WirelessBootStartWorker.cancel(context)
            WatchdogService.stop(context)
            try {
                if (Shizuku.pingBinder()) {
                    Shizuku.exit()
                } else {
                    ShizukuStateMachine.setDead()
                }
            } catch (t: Throwable) {
                Log.w(AppConstants.TAG, "Error stopping Shizuku service via broadcast", t)
                ShizukuStateMachine.update()
            }
        }
    }
}
