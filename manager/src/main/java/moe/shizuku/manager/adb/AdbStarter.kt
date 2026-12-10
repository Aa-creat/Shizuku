package moe.shizuku.manager.adb

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.shizuku.manager.AppConstants
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.starter.Starter
import moe.shizuku.manager.utils.EnvironmentUtils
import moe.shizuku.manager.utils.ShizukuStateMachine
import rikka.shizuku.Shizuku
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLProtocolException

object AdbStarter {

    @JvmStatic
    fun putGlobalIntIfChanged(cr: ContentResolver, name: String, value: Int): Boolean {
        return runCatching {
            val current = Settings.Global.getString(cr, name)?.toIntOrNull()
            if (current == value) {
                true
            } else {
                Settings.Global.putInt(cr, name, value)
            }
        }.getOrElse { e ->
            Log.w(AppConstants.TAG, "Failed to update global setting $name=$value", e)
            false
        }
    }

    @JvmStatic
    fun putGlobalLongIfChanged(cr: ContentResolver, name: String, value: Long): Boolean {
        return runCatching {
            val current = Settings.Global.getString(cr, name)?.toLongOrNull()
            if (current == value) {
                true
            } else {
                Settings.Global.putLong(cr, name, value)
            }
        }.getOrElse { e ->
            Log.w(AppConstants.TAG, "Failed to update global setting $name=$value", e)
            false
        }
    }

    suspend fun startAdb(
        context: Context,
        host: String = "127.0.0.1",
        port: Int,
        disableWifiAfter: Boolean = true,
        log: ((String) -> Unit)? = null
    ) {
        ShizukuSettings.setUserStopped(false)
        ShizukuStateMachine.set(ShizukuStateMachine.State.STARTING)
        log?.invoke("Starting with wireless adb...\n")

        try {
            withContext(Dispatchers.IO) {
                val key = runCatching {
                    AdbKey(PreferenceAdbKeyStore(ShizukuSettings.getPreferences()), "shizuku")
                }.getOrElse {
                    if (it is CancellationException) throw it
                    throw AdbKeyException(it)
                }

                var activeHost = host
                var activePort = port

                if (ShizukuSettings.getPreferences().getBoolean(ShizukuSettings.ADB_ROOT, false)) {
                    runCatching {
                        connectWithRetry(activeHost, activePort, key).use { client ->
                            var restarted = false
                            client.command("root:") { bytes ->
                                val out = String(bytes)
                                log?.invoke(out)
                                if (out.contains("restarting adbd as root")) {
                                    restarted = true
                                }
                            }
                            if (restarted) {
                                delay(400)
                            }
                        }
                    }.onFailure { e ->
                        if (e is CancellationException || e is AdbKeyException || e is SSLProtocolException) {
                            throw e
                        }
                        if (e is EOFException || e is SocketException) {
                            delay(400)
                        } else {
                            Log.w(AppConstants.TAG, "ADB root command failed", e)
                        }
                    }
                }

                val targetTcpPort = ShizukuSettings.getTcpPort()
                if (ShizukuSettings.getTcpMode() && activePort != targetTcpPort) {
                    log?.invoke("Connecting on port $activePort...\n")
                    connectWithRetry(activeHost, activePort, key).use { client ->
                        log?.invoke("Successfully connected on port $activePort...\n")
                        log?.invoke("Restarting in TCP mode port: $targetTcpPort\n")
                        runCatching {
                            client.command("tcpip:$targetTcpPort") { bytes ->
                                log?.invoke(String(bytes))
                            }
                        }.onFailure { e ->
                            if (e !is EOFException && e !is SocketException) throw e
                        }
                    }
                    activeHost = "127.0.0.1"
                    activePort = targetTcpPort
                    delay(400)
                }

                log?.invoke("Connecting on port $activePort...\n")
                connectWithRetry(activeHost, activePort, key).use { client ->
                    log?.invoke("Successfully connected on port $activePort...\n")
                    client.command("shell:${Starter.internalCommand}") { bytes ->
                        log?.invoke(String(bytes))
                    }
                }
            }
        } catch (t: Throwable) {
            if (!runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                ShizukuStateMachine.update()
            }
            throw t
        } finally {
            if (disableWifiAfter && context.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) {
                putGlobalIntIfChanged(context.contentResolver, "adb_wifi_enabled", 0)
            }
        }
    }

    suspend fun stopTcp(context: Context, port: Int) {
        runCatching {
            val cr = context.contentResolver
            if (context.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) {
                putGlobalIntIfChanged(cr, Settings.Global.ADB_ENABLED, 1)
                putGlobalLongIfChanged(cr, "adb_allowed_connection_time", 0L)
            }

            val adbEnabled = Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0)
            if (adbEnabled == 0) {
                error("ADB is not enabled")
            }

            val key = AdbKey(PreferenceAdbKeyStore(ShizukuSettings.getPreferences()), "shizuku")
            withContext(Dispatchers.IO) {
                connectWithRetry("127.0.0.1", port, key).use { client ->
                    runCatching {
                        client.command("usb:")
                    }.onFailure { e ->
                        if (e !is EOFException && e !is SocketException) throw e
                    }
                }
            }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.w(AppConstants.TAG, "Failed to stop ADB TCP mode on port $port", e)
            if (EnvironmentUtils.getAdbTcpPort() > 0) {
                ShizukuStateMachine.update()
            }
        }
    }

    private suspend fun connectWithRetry(host: String, port: Int, key: AdbKey): AdbClient {
        val maxAttempts = 5
        for (attempt in 1..maxAttempts) {
            val client = AdbClient(host, port, key)
            try {
                client.connect()
                return client
            } catch (e: Exception) {
                runCatching { client.close() }
                if (e is CancellationException ||
                    e is AdbKeyException ||
                    e is SSLProtocolException
                ) {
                    throw e
                }
                val retryable = e is SocketTimeoutException ||
                    e is ConnectException ||
                    e is EOFException ||
                    e is SocketException
                if (!retryable || attempt == maxAttempts) {
                    throw e
                }
                delay(500L * attempt)
            }
        }
        error("Unreachable")
    }
}
