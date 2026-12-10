package moe.shizuku.manager.stealth

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import moe.shizuku.manager.R
import moe.shizuku.manager.utils.ApkUtils.ORIGINAL_PACKAGE_NAME
import moe.shizuku.manager.utils.ApkUtils.changePackageName
import moe.shizuku.manager.utils.ApkUtils.createStubApk
import moe.shizuku.manager.utils.ApkUtils.workDir
import java.io.File

sealed class UiState {
    data class Idle(
        val action: Action,
    ) : UiState()

    object Loading : UiState()

    data class Pending(
        val apk: File,
        val apkType: ApkType
    ) : UiState()

    data class Error(
        val error: Exception,
    ) : UiState()
}

enum class Action {
    HIDE,
    UNHIDE,
    REHIDE
}

enum class ApkType {
    CLONE,
    STUB
}

class StealthTutorialViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val app: Application = getApplication()
    private val appContext = app.applicationContext

    private val _uiState = MutableLiveData<UiState>(UiState.Idle(Action.HIDE))
    val uiState: LiveData<UiState> = _uiState

    private var _packageName: String? = null
    private var handledPending: UiState.Pending? = null

    var pendingExportDir: Uri? = null

    private fun isShizukuHidden(): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.packageManager.getPackageInfo(
                    ORIGINAL_PACKAGE_NAME,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                appContext.packageManager.getPackageInfo(ORIGINAL_PACKAGE_NAME, 0)
            }
        }.isFailure

    init {
        refresh()
    }

    fun refresh() {
        val action =
            if (isShizukuHidden()) Action.UNHIDE
            else if (app.packageName == ORIGINAL_PACKAGE_NAME) Action.HIDE
            else Action.REHIDE
        val next = UiState.Idle(action)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _uiState.value = next
        } else {
            _uiState.postValue(next)
        }
    }

    fun setPackageName(packageName: String? = null) {
        _packageName = packageName?.trim()?.ifEmpty { null } ?: app.packageName.appendRandomSuffix()
    }

    fun setLoading() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _uiState.value = UiState.Loading
        } else {
            _uiState.postValue(UiState.Loading)
        }
    }

    fun setError(error: Exception) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            _uiState.value = UiState.Error(error)
        } else {
            _uiState.postValue(UiState.Error(error))
        }
    }

    fun consumePending(state: UiState.Pending): Boolean {
        if (handledPending === state) return false
        handledPending = state
        return true
    }

    fun createApk(apkType: ApkType) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                _uiState.postValue(UiState.Loading)

                val apk =
                    when (apkType) {
                        ApkType.CLONE -> {
                            val targetPackage = _packageName ?: app.packageName.appendRandomSuffix()
                            File(app.applicationInfo.sourceDir)
                                .changePackageName(targetPackage, maybeCreateSigningKey = true)
                        }
                        ApkType.STUB -> createStubApk(ORIGINAL_PACKAGE_NAME)
                    }

                _uiState.postValue(UiState.Pending(apk, apkType))
            } catch (e: Exception) {
                _uiState.postValue(UiState.Error(e))
                Log.e("StealthTutorialViewModel", "Error creating APK", e)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        workDir.deleteRecursively()
    }
}

fun validatePackageName(input: String): Int? =
    when {
        input.isBlank() -> null

        !input.matches(Regex("^[a-zA-Z0-9.]+$")) ->
            R.string.stealth_error_invalid_characters

        input.split('.').any { it.firstOrNull()?.isDigit() == true } ->
            R.string.stealth_error_segment_starts_with_number

        input.split('.').size < 2 ->
            R.string.stealth_error_needs_two_segments

        input.endsWith('.') ->
            R.string.stealth_error_ends_with_period

        input.startsWith('.') || input.contains("..") ->
            R.string.stealth_error_invalid_characters

        else -> null
    }

@JvmName("validatePackageNameExt")
fun String.validatePackageName(): Int? = validatePackageName(this)

fun appendRandomSuffix(basePackageName: String = ORIGINAL_PACKAGE_NAME): String {
    val letters = ('a'..'z')
    val chars = letters + ('0'..'9')

    val first = letters.random()
    val rest = (1..4).map { chars.random() }

    val randomSuffix = (listOf(first) + rest).joinToString("")

    return "$basePackageName.$randomSuffix"
}

@JvmName("appendRandomSuffixExt")
fun String.appendRandomSuffix(): String = appendRandomSuffix(this)
