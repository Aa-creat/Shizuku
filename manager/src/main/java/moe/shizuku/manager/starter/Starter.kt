package moe.shizuku.manager.starter

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import moe.shizuku.manager.application
import moe.shizuku.manager.utils.ShizukuStateMachine
import java.io.File
import java.util.concurrent.TimeoutException

object Starter {

    private val starterFile = File(application.applicationInfo.nativeLibraryDir, "libshizuku.so")

    val userCommand: String = starterFile.absolutePath

    val adbCommand = "adb shell $userCommand"

    val internalCommand = "$userCommand --apk=${application.applicationInfo.sourceDir}"

    suspend fun waitForBinder(timeoutMs: Long = 30_000L, log: ((String) -> Unit)? = null) {
        log?.invoke("\nWaiting for service...\n")
        try {
            withTimeout(timeoutMs) {
                ShizukuStateMachine.asFlow()
                    .first { it == ShizukuStateMachine.State.RUNNING }
            }
        } catch (e: TimeoutCancellationException) {
            throw TimeoutException("Failed to receive binder within ${timeoutMs}ms").initCause(e)
        }
    }
}
