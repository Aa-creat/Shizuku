package moe.shizuku.manager.starter

import android.content.Context
import android.os.Bundle
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import moe.shizuku.manager.AppConstants.EXTRA
import moe.shizuku.manager.R
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.adb.AdbKeyException
import moe.shizuku.manager.adb.AdbStarter
import moe.shizuku.manager.app.AppBarActivity
import moe.shizuku.manager.databinding.StarterActivityBinding
import moe.shizuku.manager.utils.ShizukuStateMachine
import moe.shizuku.manager.watchdog.WatchdogCheckWorker
import moe.shizuku.manager.watchdog.WatchdogService
import rikka.lifecycle.Resource
import rikka.lifecycle.Status
import rikka.lifecycle.viewModels
import rikka.shizuku.Shizuku
import java.net.ConnectException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLProtocolException

private class NotRootedException : Exception()

class StarterActivity : AppBarActivity() {

    companion object {
        const val EXTRA_IS_ROOT = "$EXTRA.IS_ROOT"
        const val EXTRA_HOST = "$EXTRA.HOST"
        const val EXTRA_PORT = "$EXTRA.PORT"
        const val EXTRA_FORCE_RESTART = "$EXTRA.FORCE_RESTART"
    }

    private var waitingForServiceListener: Shizuku.OnBinderReceivedListener? = null

    private val viewModel by viewModels {
        ViewModel(
            this,
            intent.getBooleanExtra(EXTRA_IS_ROOT, true),
            intent.getStringExtra(EXTRA_HOST),
            intent.getIntExtra(EXTRA_PORT, 0)
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setHomeAsUpIndicator(R.drawable.ic_close_24)

        val binding = StarterActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)

        viewModel.output.observe(this) {
            val output = it.data.orEmpty().trim()
            if (output.endsWith("info: shizuku_starter exit with 0")) {
                beginWaitingForService()
            } else if (it.status == Status.ERROR) {
                var message = 0
                when (it.error) {
                    is AdbKeyException -> {
                        message = R.string.adb_error_key_store
                    }
                    is NotRootedException -> {
                        message = R.string.start_with_root_failed
                    }
                    is ConnectException, is SocketTimeoutException -> {
                        message = R.string.cannot_connect_port
                    }
                    is SSLProtocolException -> {
                        message = R.string.adb_pair_required
                    }
                }

                if (message != 0) {
                    MaterialAlertDialogBuilder(this)
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
            binding.text1.text = output
        }
    }

    override fun onDestroy() {
        waitingForServiceListener?.let(Shizuku::removeBinderReceivedListener)
        waitingForServiceListener = null
        super.onDestroy()
    }

    private fun beginWaitingForService() {
        if (waitingForServiceListener != null) {
            return
        }

        viewModel.appendOutput("")
        viewModel.appendOutput("Waiting for service...")

        val listener = object : Shizuku.OnBinderReceivedListener {
            override fun onBinderReceived() {
                completeServiceStart(this)
            }
        }
        waitingForServiceListener = listener

        if (Shizuku.pingBinder()) {
            completeServiceStart(listener)
            return
        }

        Shizuku.addBinderReceivedListenerSticky(listener)
    }

    private fun completeServiceStart(listener: Shizuku.OnBinderReceivedListener) {
        if (waitingForServiceListener !== listener) {
            return
        }

        Shizuku.removeBinderReceivedListener(listener)
        waitingForServiceListener = null

        val isRoot = intent.getBooleanExtra(EXTRA_IS_ROOT, true)
        ShizukuSettings.setLastLaunchMode(
            if (isRoot) ShizukuSettings.LaunchMethod.ROOT else ShizukuSettings.LaunchMethod.ADB
        )
        ShizukuSettings.setUserStopped(false)
        if (ShizukuSettings.isWatchdogEnabled()) {
            WatchdogService.start(this)
            WatchdogCheckWorker.ensureScheduled(this)
        }

        viewModel.appendOutput("Service started, this window will be automatically closed in 3 seconds")

        window?.decorView?.postDelayed({
            if (!isFinishing) finish()
        }, 3000)
    }
}

private class ViewModel(
    context: Context,
    root: Boolean,
    host: String?,
    port: Int
) : androidx.lifecycle.ViewModel() {
    private val appContext = context.applicationContext ?: context
    private val sb = StringBuilder()
    private val _output = MutableLiveData<Resource<String>>()

    val output = _output as LiveData<Resource<String>>

    init {
        ShizukuSettings.setUserStopped(false)
        ShizukuStateMachine.set(ShizukuStateMachine.State.STARTING)
        try {
            if (root) {
                startRoot()
            } else {
                startAdb(host ?: "127.0.0.1", port)
            }
        } catch (e: Throwable) {
            ShizukuStateMachine.update()
            postResult(e)
        }
    }

    fun appendOutput(line: String) {
        synchronized(sb) {
            sb.appendLine(line)
        }
        postResult()
    }

    private fun postResult(throwable: Throwable? = null) {
        val text = synchronized(sb) { sb.toString() }
        if (throwable == null) {
            _output.postValue(Resource.success(text))
        } else {
            _output.postValue(Resource.error(throwable, text))
        }
    }

    private fun startRoot() {
        synchronized(sb) {
            sb.append("Starting with root...").append('\n').append('\n')
        }
        postResult()

        viewModelScope.launch(Dispatchers.IO) {
            if (!Shell.getShell().isRoot) {
                Shell.getCachedShell()?.close()
                synchronized(sb) {
                    sb.append('\n').append("Can't open root shell, try again...").append('\n')
                }

                postResult()
                if (!Shell.getShell().isRoot) {
                    synchronized(sb) {
                        sb.append('\n').append("Still not :(").append('\n')
                    }
                    ShizukuStateMachine.update()
                    postResult(NotRootedException())
                    return@launch
                }
            }

            Shell.cmd(Starter.internalCommand).to(object : CallbackList<String?>() {
                override fun onAddElement(s: String?) {
                    synchronized(sb) {
                        sb.append(s).append('\n')
                    }
                    postResult()
                }
            }).submit {
                if (it.code != 0) {
                    synchronized(sb) {
                        sb.append('\n').append("Send this to developer may help solve the problem.")
                    }
                    ShizukuStateMachine.update()
                    postResult()
                }
            }
        }
    }

    private fun startAdb(host: String, port: Int) {
        synchronized(sb) {
            sb.append("Starting with wireless adb in port $port...").append('\n').append('\n')
        }
        postResult()

        viewModelScope.launch {
            try {
                AdbStarter.startAdb(
                    context = appContext,
                    host = host,
                    port = port,
                    disableWifiAfter = false
                ) { outputString ->
                    synchronized(sb) {
                        sb.append(outputString)
                    }
                    postResult()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                synchronized(sb) {
                    val message = e.message
                    if (!message.isNullOrBlank()) {
                        sb.append('\n').append(message).append('\n')
                    }
                }
                postResult(e)
            }
        }
    }
}
