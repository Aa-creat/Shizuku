package moe.shizuku.manager.receiver

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.topjohnwu.superuser.Shell
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbWirelessHelper
import moe.shizuku.manager.starter.Starter
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.utils.UserHandleCompat
import rikka.shizuku.Shizuku

object ShizukuReceiverStarter {

    fun start(context: Context, forceStart: Boolean = false) {
        if (UserHandleCompat.myUserId() > 0 || (runCatching { Shizuku.pingBinder() }.getOrDefault(false) && !forceStart)) {
            return
        }

        ShizukuSettings.setUserStopped(false)

        val lastLaunchMethod = ShizukuSettings.getLastLaunchMode()
        val isRooted = EnvironmentUtils.isRooted()
        val wirelessBootEnabled = ShizukuSettings.getPreferences()
            .getBoolean(ShizukuSettings.KEEP_START_ON_BOOT_WIRELESS, false)

        if (lastLaunchMethod == ShizukuSettings.LaunchMethod.ROOT && isRooted) {
            rootStart()
        } else if (lastLaunchMethod == ShizukuSettings.LaunchMethod.UNKNOWN && isRooted && !wirelessBootEnabled) {
            rootStart()
        } else {
            startWireless(context, force = forceStart)
        }
    }

    fun startOnBoot(context: Context) {
        if (UserHandleCompat.myUserId() > 0 || runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            return
        }

        val preferences = ShizukuSettings.getPreferences()
        val startOnBootRootEnabled =
            preferences.getBoolean(ShizukuSettings.KEEP_START_ON_BOOT, false)
        val startOnBootWirelessEnabled =
            preferences.getBoolean(ShizukuSettings.KEEP_START_ON_BOOT_WIRELESS, false)

        if (startOnBootRootEnabled) {
            ShizukuSettings.setUserStopped(false)
            rootStart()
            return
        }

        if (startOnBootWirelessEnabled) {
            ShizukuSettings.setUserStopped(false)
            startWireless(context, requireBootSupport = true)
            return
        }

        Log.w(AppConstants.TAG, "No start on boot option enabled")
    }

    fun startWireless(
        context: Context,
        force: Boolean = false,
        requireBootSupport: Boolean = false
    ) {
        if (UserHandleCompat.myUserId() > 0 || (runCatching { Shizuku.pingBinder() }.getOrDefault(false) && !force)) {
            BootStartNotifications.dismiss(context)
            return
        }

        ShizukuSettings.setUserStopped(false)

        if (requireBootSupport &&
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R &&
            !EnvironmentUtils.isTelevision(context) &&
            EnvironmentUtils.getAdbTcpPort() <= 0
        ) {
            Log.w(AppConstants.TAG, "Wireless boot start requires Android 11 or above")
            BootStartNotifications.showFailure(
                context,
                context.getString(R.string.wireless_boot_wifi_required)
            )
            return
        }

        val hasSecureSettingsPermission =
            context.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
        val startablePort = AdbWirelessHelper().getStartableAdbPort()

        if (!hasSecureSettingsPermission && startablePort == null) {
            Log.w(AppConstants.TAG, "Wireless boot worker missing WRITE_SECURE_SETTINGS")
            BootStartNotifications.showPermissionError(context)
            return
        }

        WirelessBootStartWorker.enqueue(context)
    }

    private fun rootStart() {
        if (!Shell.getShell().isRoot) {
            Shell.getCachedShell()?.close()
            ShizukuStateMachine.update()
            return
        }

        runCatching {
            ShizukuStateMachine.set(ShizukuStateMachine.State.STARTING)
            val result = Shell.cmd(Starter.internalCommand).exec()
            if (result.isSuccess) {
                ShizukuSettings.setLastLaunchMode(ShizukuSettings.LaunchMethod.ROOT)
            } else if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                ShizukuStateMachine.update()
            }
        }.onFailure {
            Log.e(AppConstants.TAG, "Failed to start Shizuku with root", it)
            ShizukuStateMachine.update()
        }
    }
}
