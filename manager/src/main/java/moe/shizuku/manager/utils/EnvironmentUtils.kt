package moe.shizuku.manager.utils

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.SystemProperties
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import java.io.File

object EnvironmentUtils {

    @JvmStatic
    @JvmOverloads
    fun isWatch(context: Context = ShizukuApplication.appContext): Boolean {
        return context.getSystemService(UiModeManager::class.java)?.currentModeType ==
            Configuration.UI_MODE_TYPE_WATCH
    }

    @JvmStatic
    @JvmOverloads
    fun isTelevision(context: Context = ShizukuApplication.appContext): Boolean {
        val uiMode = context.getSystemService(UiModeManager::class.java)?.currentModeType
        return uiMode == Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    @JvmStatic
    fun isRooted(): Boolean {
        return System.getenv("PATH")?.split(File.pathSeparatorChar)?.find { File("$it/su").exists() } != null
    }

    @JvmStatic
    fun getAdbTcpPort(): Int {
        var port = SystemProperties.getInt("service.adb.tcp.port", -1)
        if (port == -1) {
            port = SystemProperties.getInt("persist.adb.tcp.port", -1)
        }
        return if (port in 1..65535) port else -1
    }

    @JvmStatic
    @JvmOverloads
    fun isTlsSupported(context: Context = ShizukuApplication.appContext): Boolean {
        return if (isTelevision(context)) {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        } else {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        }
    }

    @JvmStatic
    fun isWifiRequired(): Boolean {
        return getAdbTcpPort() <= 0 || !ShizukuSettings.getTcpMode()
    }
}
