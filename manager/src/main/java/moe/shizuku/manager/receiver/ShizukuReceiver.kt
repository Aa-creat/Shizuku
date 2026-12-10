package moe.shizuku.manager.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.shell.ShellBinderRequestHandler
import rikka.shizuku.Shizuku

class ShizukuReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if ("rikka.shizuku.intent.action.REQUEST_BINDER" == intent.action) {
            ShellBinderRequestHandler.handleRequest(context, intent)
        }
        val userUnlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (userUnlocked &&
            !runCatching { Shizuku.pingBinder() }.getOrDefault(false) &&
            !ShizukuSettings.isUserStopped()
        ) {
            val startOnBootWirelessIsEnabled = ShizukuSettings.getPreferences()
                .getBoolean(ShizukuSettings.KEEP_START_ON_BOOT_WIRELESS, false)
            if (startOnBootWirelessIsEnabled) {
                ShizukuReceiverStarter.startWireless(context)
            }
        }
    }
}
