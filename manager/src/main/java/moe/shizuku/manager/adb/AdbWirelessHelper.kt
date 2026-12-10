package moe.shizuku.manager.adb

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.ShizukuSettings.TCPIP_PORT
import moe.shizuku.manager.starter.StarterActivity
import moe.shizuku.manager.utils.EnvironmentUtils

class AdbWirelessHelper {

    fun validateThenEnableWirelessAdb(
        contentResolver: ContentResolver,
        context: Context,
        wait: Boolean = false
    ): Boolean {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        if (wait) {
            val timeoutMs = 20_000L
            val intervalMs = 1000L
            var elapsed = 0L

            var success = false
            runBlocking {
                while (elapsed < timeoutMs) {
                    if (hasWifiTransport(connectivityManager)) {
                        success = enableWirelessADB(contentResolver, context)
                        return@runBlocking
                    }
                    delay(intervalMs)
                    elapsed += intervalMs
                }
            }
            return success
        }

        if (hasWifiTransport(connectivityManager)) {
            return enableWirelessADB(contentResolver, context)
        } else {
            Log.w(AppConstants.TAG, "Wireless ADB auto-start condition not met: Not on Wi-Fi.")
        }
        return false
    }

    private fun hasWifiTransport(connectivityManager: ConnectivityManager): Boolean {
        @Suppress("DEPRECATION")
        return connectivityManager.allNetworks.any { network ->
            connectivityManager.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    }

    private fun enableWirelessADB(contentResolver: ContentResolver, context: Context): Boolean {
        return try {
            val wifiEnabled = AdbStarter.putGlobalIntIfChanged(contentResolver, "adb_wifi_enabled", 1)
            if (!wifiEnabled && Settings.Global.getInt(contentResolver, "adb_wifi_enabled", 0) != 1) {
                Log.w(
                    AppConstants.TAG,
                    "Permission denied trying to enable wireless debugging (requires MANAGE_DEBUGGING on Android 15+)."
                )
                return false
            }
            AdbStarter.putGlobalIntIfChanged(contentResolver, Settings.Global.ADB_ENABLED, 1)
            AdbStarter.putGlobalLongIfChanged(contentResolver, "adb_allowed_connection_time", 0L)

            Log.i(AppConstants.TAG, "Wireless Debugging enabled via secure setting.")
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context.applicationContext, "Wireless Debugging enabled", Toast.LENGTH_SHORT).show()
            }
            true
        } catch (se: SecurityException) {
            Log.w(
                AppConstants.TAG,
                "Permission denied trying to enable wireless debugging (requires MANAGE_DEBUGGING on Android 15+).",
                se
            )
            false
        } catch (e: Exception) {
            Log.e(AppConstants.TAG, "Error enabling wireless debugging.", e)
            false
        }
    }

    fun disableWirelessAdb(contentResolver: ContentResolver) {
        AdbStarter.putGlobalIntIfChanged(contentResolver, "adb_wifi_enabled", 0)
    }

    fun launchStarterActivity(
        context: Context,
        host: String,
        port: Int,
        forceRestart: Boolean = false
    ) {
        val intent = Intent(context, StarterActivity::class.java).apply {
            putExtra(StarterActivity.EXTRA_IS_ROOT, false)
            putExtra(StarterActivity.EXTRA_HOST, host)
            putExtra(StarterActivity.EXTRA_PORT, port)
            putExtra(StarterActivity.EXTRA_FORCE_RESTART, forceRestart)
        }
        context.startActivity(intent)
    }

    fun getConfiguredTcpipPort(): Int? {
        val value = ShizukuSettings.getPreferences().getString(TCPIP_PORT, "")?.trim()
        if (value.isNullOrEmpty()) {
            return null
        }
        val port = value.toIntOrNull()
        return port?.takeIf { it in 1..65535 }
    }

    fun getStartableAdbPort(): Int? {
        val systemPort = EnvironmentUtils.getAdbTcpPort()
        if (systemPort in 1..65535) {
            return systemPort
        }
        return getConfiguredTcpipPort()
    }

    fun startShizukuViaAdb(
        host: String,
        port: Int,
        coroutineScope: CoroutineScope,
        onOutput: (String) -> Unit,
        onError: (Throwable) -> Unit,
        onSuccess: () -> Unit = {}
    ) {
        coroutineScope.launch(Dispatchers.IO) {
            try {
                AdbStarter.startAdb(
                    context = ShizukuApplication.appContext,
                    host = host,
                    port = port
                ) { outputString ->
                    onOutput(outputString)
                }
                Log.i(AppConstants.TAG, "Shizuku start via ADB completed successfully")
                onSuccess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.e(AppConstants.TAG, "Error in startShizukuViaAdb", e)
                onError(e)
            }
        }
    }
}
