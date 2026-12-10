package moe.shizuku.manager.receiver

import android.content.Context
import android.content.Intent
import moe.shizuku.manager.BuildConfig

class ManualStartReceiver : AuthenticatedReceiver() {
    override fun onAuthenticated(context: Context, intent: Intent) {
        val action = intent.action
        if (action == "${BuildConfig.APPLICATION_ID}.START" ||
            action == "${context.packageName}.START" ||
            action == "moe.shizuku.privileged.api.START"
        ) {
            ShizukuReceiverStarter.start(context, forceStart = true)
        }
    }
}
