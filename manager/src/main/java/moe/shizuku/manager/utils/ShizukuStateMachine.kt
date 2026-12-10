package moe.shizuku.manager.utils

import android.Manifest.permission.WRITE_SECURE_SETTINGS
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import moe.shizuku.manager.ShizukuApplication
import moe.shizuku.manager.ShizukuSettings
import rikka.shizuku.Shizuku
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

object ShizukuStateMachine {

    private const val TAG = "ShizukuStateMachine"

    enum class State { STARTING, RUNNING, STOPPING, STOPPED, CRASHED }

    private val state = AtomicReference(State.STOPPED)
    private val listeners = CopyOnWriteArrayList<(State) -> Unit>()

    private val appContext: Context
        get() = ShizukuApplication.appContext

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        ShizukuSettings.setUserStopped(false)
        set(State.RUNNING)
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        setDead()
    }

    init {
        if (!isJvmUnitTest()) {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
        }
    }

    private fun isJvmUnitTest(): Boolean =
        runCatching { Looper.getMainLooper(); false }.getOrDefault(true)

    @JvmStatic
    fun nextStateOnDead(current: State): State = when (current) {
        State.RUNNING -> State.CRASHED
        State.STOPPING -> State.STOPPED
        else -> current
    }

    @JvmStatic
    fun get(): State = state.get()

    private fun transition(transform: (State) -> State): Pair<State, State> {
        while (true) {
            val oldState = state.get()
            val newState = transform(oldState)
            if (oldState == newState) {
                return oldState to newState
            }
            if (state.compareAndSet(oldState, newState)) {
                runCatching { Log.d(TAG, "$oldState -> $newState") }
                listeners.forEach { it(newState) }
                return oldState to newState
            }
        }
    }

    @JvmStatic
    fun set(newState: State) {
        transition { newState }
    }

    @JvmStatic
    fun setDead() {
        val (oldState, newState) = transition { nextStateOnDead(it) }
        if (oldState == State.STOPPING && newState == State.STOPPED) {
            disableUsbDebuggingIfConfigured()
        }
    }

    private fun disableUsbDebuggingIfConfigured() {
        runCatching {
            val context = appContext
            val permissionGranted =
                context.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
            if (permissionGranted && ShizukuSettings.getAutoDisableUsbDebugging()) {
                Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0)
            }
        }.onFailure {
            runCatching { Log.w(TAG, "Failed to disable USB debugging", it) }
        }
    }

    @JvmStatic
    fun update(): State {
        val next = if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
            State.RUNNING
        } else {
            State.STOPPED
        }
        set(next)
        return next
    }

    @JvmStatic
    fun isRunning(): Boolean = get() == State.RUNNING

    @JvmStatic
    fun isDead(): Boolean {
        val current = get()
        return current == State.STOPPED || current == State.CRASHED
    }

    fun addListener(listener: (State) -> Unit) {
        listeners.add(listener)
        listener(state.get())
    }

    fun removeListener(listener: (State) -> Unit) {
        listeners.remove(listener)
    }

    fun asFlow(): Flow<State> = callbackFlow {
        val listener: (State) -> Unit = { trySend(it) }
        addListener(listener)
        awaitClose { removeListener(listener) }
    }
}
