package moe.shizuku.manager

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.UserManager
import androidx.appcompat.app.AppCompatDelegate
import com.topjohnwu.superuser.Shell
import moe.shizuku.manager.ktx.logd
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.watchdog.WatchdogCheckWorker
import moe.shizuku.manager.watchdog.WatchdogService
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.core.util.BuildUtils.atLeast30
import rikka.material.app.LocaleDelegate

lateinit var application: ShizukuApplication

class ShizukuApplication : Application() {

    companion object {

        init {
            logd("ShizukuApplication", "init")

            Shell.setDefaultBuilder(Shell.Builder.create().setFlags(Shell.FLAG_REDIRECT_STDERR))
            if (Build.VERSION.SDK_INT >= 28) {
                HiddenApiBypass.setHiddenApiExemptions("")
            }
            if (atLeast30) {
                System.loadLibrary("adb")
            }
        }

        lateinit var appContext: Context
            private set
    }

    private fun init(context: Context) {
        ShizukuSettings.initialize(context)
        LocaleDelegate.defaultLocale = ShizukuSettings.getLocale()
        AppCompatDelegate.setDefaultNightMode(ShizukuSettings.getNightMode())

        ShizukuStateMachine.update()

        val userUnlocked = context.getSystemService(UserManager::class.java)?.isUserUnlocked == true
        if (userUnlocked && ShizukuSettings.isWatchdogEnabled()) {
            WatchdogService.start(context)
            WatchdogCheckWorker.ensureScheduled(context)
        }
    }

    override fun onCreate() {
        super.onCreate()
        application = this
        appContext = applicationContext
        init(this)
    }
}
