package moe.shizuku.manager.stealth

import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.shizuku.manager.R
import moe.shizuku.manager.app.AppActivity
import moe.shizuku.manager.utils.ApkUtils.ORIGINAL_PACKAGE_NAME
import moe.shizuku.manager.utils.ApkUtils.buildApkFilename
import moe.shizuku.manager.utils.ApkUtils.installPackage
import moe.shizuku.manager.utils.ApkUtils.installerReceiver
import moe.shizuku.manager.utils.ApkUtils.uninstallPackage
import rikka.core.util.ClipboardUtils
import rikka.lifecycle.viewModels
import java.io.File
import java.io.IOException

class StealthTutorialActivity : AppActivity() {

    private val viewModel by viewModels { StealthTutorialViewModel(application) }

    private var showChooseFolderDialog by mutableStateOf(false)
    private var showUninstallDialog by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var waitingForInstallerResult = false

    private val pickFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { folder: Uri? ->
            if (folder == null) return@registerForActivityResult
            viewModel.pendingExportDir = folder
            viewModel.createApk(ApkType.CLONE)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        viewModel.uiState.observe(this) { state ->
            when (state) {
                is UiState.Pending -> handlePendingState(state)
                is UiState.Error -> errorMessage = state.error.message ?: getString(R.string.error)
                else -> Unit
            }
        }

        setContent {
            val uiState by viewModel.uiState.observeAsState(UiState.Idle(Action.HIDE))

            StealthTutorialComposeScreen(
                uiState = uiState,
                codeSnippet = SHIZUKU_COMPAT_CODE_SNIPPET,
                showChooseFolderDialog = showChooseFolderDialog,
                showUninstallDialog = showUninstallDialog,
                errorMessage = errorMessage,
                onNavigateUp = { finish() },
                onActionClick = { action, customPackageName ->
                    onActionClick(action, customPackageName)
                },
                onCopySnippet = { copyCodeSnippet() },
                onDismissChooseFolder = { showChooseFolderDialog = false },
                onConfirmChooseFolder = {
                    showChooseFolderDialog = false
                    pickFolderLauncher.launch(null)
                },
                onDismissUninstall = { showUninstallDialog = false },
                onConfirmUninstall = {
                    showUninstallDialog = false
                    waitingForInstallerResult = true
                    uninstallPackage(packageName) { isSuccess, msg ->
                        handleInstallerResult(isSuccess, msg)
                    }
                },
                onDismissError = {
                    errorMessage = null
                    if (viewModel.uiState.value is UiState.Error) {
                        viewModel.refresh()
                    }
                }
            )
        }
    }

    override fun onResume() {
        super.onResume()
        val currentState = viewModel.uiState.value
        if (currentState is UiState.Idle) {
            viewModel.refresh()
        } else if (waitingForInstallerResult && currentState is UiState.Pending) {
            // Ensure UI does not stay stuck if the system installer result was lost across activity recreation.
            waitingForInstallerResult = false
            viewModel.refresh()
        }
    }

    override fun onDestroy() {
        runCatching {
            unregisterReceiver(installerReceiver)
        }
        super.onDestroy()
    }

    private fun onActionClick(action: Action, customPackageName: String) {
        when (action) {
            Action.HIDE -> {
                val trimmed = customPackageName.trim().ifEmpty { null }
                viewModel.setPackageName(trimmed)
                showChooseFolderDialog = true
            }
            Action.UNHIDE -> {
                viewModel.createApk(ApkType.STUB)
            }
            Action.REHIDE -> {
                waitingForInstallerResult = true
                uninstallPackage(ORIGINAL_PACKAGE_NAME) { isSuccess, msg ->
                    handleInstallerResult(isSuccess, msg)
                }
            }
        }
    }

    private fun handlePendingState(state: UiState.Pending) {
        if (!viewModel.consumePending(state)) return

        when (state.apkType) {
            ApkType.CLONE -> {
                val treeUri = viewModel.pendingExportDir
                if (treeUri == null) {
                    viewModel.setError(IllegalStateException("No folder selected"))
                    return
                }
                viewModel.setLoading()
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) {
                            exportApk(treeUri, state.apk)
                        }
                        viewModel.refresh()
                        showUninstallDialog = true
                    } catch (e: Exception) {
                        viewModel.setError(e)
                    }
                }
            }

            ApkType.STUB -> {
                try {
                    waitingForInstallerResult = true
                    installPackage(state.apk) { isSuccess, msg ->
                        handleInstallerResult(isSuccess, msg)
                    }
                } catch (e: Exception) {
                    waitingForInstallerResult = false
                    viewModel.setError(e)
                }
            }
        }
    }

    private fun exportApk(treeUri: Uri, apk: File) {
        val docUri =
            DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri),
            )

        val doc =
            DocumentsContract.createDocument(
                contentResolver,
                docUri,
                "application/vnd.android.package-archive",
                buildApkFilename()
            ) ?: throw IOException("Could not create file in selected folder")

        val outputStream = contentResolver.openOutputStream(doc)
            ?: throw IOException("Could not open output stream for selected folder")

        outputStream.use { output ->
            apk.inputStream().use { input ->
                input.copyTo(output)
            }
        }
    }

    private fun handleInstallerResult(isSuccess: Boolean, msg: String?) {
        waitingForInstallerResult = false
        viewModel.refresh()
        if (isSuccess) {
            Toast.makeText(
                this,
                getString(R.string.success),
                Toast.LENGTH_SHORT,
            ).show()
        } else {
            errorMessage = msg ?: "Unknown error"
        }
    }

    private fun copyCodeSnippet() {
        if (ClipboardUtils.put(this, SHIZUKU_COMPAT_CODE_SNIPPET) &&
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2
        ) {
            Toast.makeText(
                this,
                getString(R.string.toast_copied_to_clipboard, getString(R.string.stealth_code_snippet_label)),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}

private const val SHIZUKU_COMPAT_CODE_SNIPPET = """import android.content.Context
import rikka.shizuku.ShizukuProvider

private fun Context.shizukuPermission() =
    runCatching {
        packageManager.getPermissionInfo(ShizukuProvider.PERMISSION, 0)
    }.getOrNull()

fun Context.isShizukuInstalled() =
    shizukuPermission() != null

fun Context.getShizukuPackageName() =
    shizukuPermission()?.packageName"""
