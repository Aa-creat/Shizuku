package moe.shizuku.manager;

import static java.lang.annotation.RetentionPolicy.SOURCE;

import android.app.ActivityThread;
import android.app.Application;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;

import java.lang.annotation.Retention;
import java.util.Locale;

import moe.shizuku.manager.utils.EmptySharedPreferencesImpl;
import moe.shizuku.manager.utils.EnvironmentUtils;
import moe.shizuku.manager.utils.Token;
import moe.shizuku.manager.watchdog.WatchdogCheckWorker;
import moe.shizuku.manager.watchdog.WatchdogService;

public class ShizukuSettings {

    public static final String NAME = "settings";
    public static final String NIGHT_MODE = "night_mode";
    public static final String LANGUAGE = "language";
    public static final String KEEP_START_ON_BOOT = "start_on_boot";
    public static final String KEEP_START_ON_BOOT_WIRELESS = "start_on_boot_wireless";
    public static final String WATCHDOG_ENABLED_ADB = "watchdog_enabled_adb";
    public static final String AUTO_PAIRING_ENABLED = "auto_pairing_enabled";
    public static final String ADB_ROOT = "adb_root";
    public static final String TCPIP_PORT = "tcpip_port";
    public static final String TCP_MODE = "tcp_mode";
    public static final String AUTO_DISABLE_USB_DEBUGGING = "auto_disable_usb_debugging";
    public static final String AUTH_TOKEN = "auth_token";
    public static final String USER_STOPPED = "user_stopped";

    private static SharedPreferences sPreferences;

    public static SharedPreferences getPreferences() {
        if (sPreferences == null) {
            ActivityThread thread = ActivityThread.currentActivityThread();
            Context app = thread != null ? thread.getApplication() : null;
            if (app != null) {
                initialize(app);
            }
        }
        return sPreferences != null ? sPreferences : new EmptySharedPreferencesImpl();
    }

    @NonNull
    private static Context getSettingsStorageContext(@NonNull Context context) {
        Context storageContext = context.createDeviceProtectedStorageContext();

        storageContext = new ContextWrapper(storageContext) {
            @Override
            public SharedPreferences getSharedPreferences(String name, int mode) {
                try {
                    return super.getSharedPreferences(name, mode);
                } catch (IllegalStateException e) {
                    // SharedPreferences in credential encrypted storage are not available until after user is unlocked
                    return new EmptySharedPreferencesImpl();
                }
            }
        };

        return storageContext;
    }

    public static void initialize(Context context) {
        if (sPreferences == null && context != null) {
            sPreferences = getSettingsStorageContext(context).getSharedPreferences(NAME, Context.MODE_PRIVATE);
        }
    }

    @IntDef({LaunchMethod.UNKNOWN, LaunchMethod.ROOT, LaunchMethod.ADB,})
    @Retention(SOURCE)
    public @interface LaunchMethod {
        int UNKNOWN = -1;
        int ROOT = 0;
        int ADB = 1;
    }

    @LaunchMethod
    public static int getLastLaunchMode() {
        return getPreferences().getInt("mode", LaunchMethod.UNKNOWN);
    }

    public static void setLastLaunchMode(@LaunchMethod int method) {
        getPreferences().edit().putInt("mode", method).apply();
    }

    public static boolean isWatchdogEnabled() {
        return getPreferences().getBoolean(WATCHDOG_ENABLED_ADB, false);
    }

    public static void setWatchdog(@NonNull Context context, boolean enable) {
        getPreferences().edit().putBoolean(WATCHDOG_ENABLED_ADB, enable).apply();
        if (enable) {
            WatchdogService.start(context);
            WatchdogCheckWorker.ensureScheduled(context);
        } else {
            WatchdogService.stop(context);
            WatchdogCheckWorker.cancel(context);
        }
    }

    public static boolean getTcpMode() {
        return getPreferences().getBoolean(TCP_MODE, true);
    }

    public static void setTcpMode(boolean enable) {
        getPreferences().edit().putBoolean(TCP_MODE, enable).apply();
    }

    public static int getTcpPort() {
        String value = getPreferences().getString(TCPIP_PORT, null);
        if (value == null) {
            return 5555;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return 5555;
        }
        try {
            int port = Integer.parseInt(trimmed);
            if (port >= 1 && port <= 65535) {
                return port;
            }
        } catch (NumberFormatException ignored) {
        }
        return 5555;
    }

    public static void setTcpPort(@Nullable Integer port) {
        if (port != null && port >= 1 && port <= 65535) {
            getPreferences().edit().putString(TCPIP_PORT, Integer.toString(port)).apply();
        } else {
            getPreferences().edit().remove(TCPIP_PORT).apply();
        }
    }

    public static boolean getAutoDisableUsbDebugging() {
        return getPreferences().getBoolean(AUTO_DISABLE_USB_DEBUGGING, false);
    }

    public static void setAutoDisableUsbDebugging(boolean enable) {
        getPreferences().edit().putBoolean(AUTO_DISABLE_USB_DEBUGGING, enable).apply();
    }

    public static boolean isUserStopped() {
        return getPreferences().getBoolean(USER_STOPPED, false);
    }

    public static void setUserStopped(boolean stopped) {
        getPreferences().edit().putBoolean(USER_STOPPED, stopped).apply();
    }

    @NonNull
    public static String getAuthToken() {
        String authToken = getPreferences().getString(AUTH_TOKEN, null);
        if (authToken == null || authToken.isEmpty()) {
            authToken = generateAuthToken();
        }
        return authToken;
    }

    @NonNull
    public static String generateAuthToken() {
        String token = Token.generateToken();
        getPreferences().edit().putString(AUTH_TOKEN, token).apply();
        return token;
    }

    @AppCompatDelegate.NightMode
    public static int getNightMode() {
        int defValue = AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        ActivityThread thread = ActivityThread.currentActivityThread();
        Application app = thread != null ? thread.getApplication() : null;
        if (app != null && EnvironmentUtils.isWatch(app)) {
            defValue = AppCompatDelegate.MODE_NIGHT_YES;
        }
        return getPreferences().getInt(NIGHT_MODE, defValue);
    }

    public static Locale getLocale() {
        String tag = getPreferences().getString(LANGUAGE, null);
        if (TextUtils.isEmpty(tag) || "SYSTEM".equals(tag)) {
            return Locale.getDefault();
        }
        return Locale.forLanguageTag(tag);
    }
}
