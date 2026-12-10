package moe.shizuku.manager.stealth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import moe.shizuku.manager.R
import moe.shizuku.manager.ui.theme.ShizukuComposeTheme
import moe.shizuku.manager.utils.ApkUtils.ORIGINAL_PACKAGE_NAME

@Composable
fun StealthTutorialComposeScreen(
    uiState: UiState,
    codeSnippet: String,
    showChooseFolderDialog: Boolean,
    showUninstallDialog: Boolean,
    errorMessage: String?,
    onNavigateUp: () -> Unit,
    onActionClick: (Action, String) -> Unit,
    onCopySnippet: () -> Unit,
    onDismissChooseFolder: () -> Unit,
    onConfirmChooseFolder: () -> Unit,
    onDismissUninstall: () -> Unit,
    onConfirmUninstall: () -> Unit,
    onDismissError: () -> Unit
) {
    ShizukuComposeTheme {
        StealthTutorialContent(
            uiState = uiState,
            codeSnippet = codeSnippet,
            showChooseFolderDialog = showChooseFolderDialog,
            showUninstallDialog = showUninstallDialog,
            errorMessage = errorMessage,
            onNavigateUp = onNavigateUp,
            onActionClick = onActionClick,
            onCopySnippet = onCopySnippet,
            onDismissChooseFolder = onDismissChooseFolder,
            onConfirmChooseFolder = onConfirmChooseFolder,
            onDismissUninstall = onDismissUninstall,
            onConfirmUninstall = onConfirmUninstall,
            onDismissError = onDismissError
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StealthTutorialContent(
    uiState: UiState,
    codeSnippet: String,
    showChooseFolderDialog: Boolean,
    showUninstallDialog: Boolean,
    errorMessage: String?,
    onNavigateUp: () -> Unit,
    onActionClick: (Action, String) -> Unit,
    onCopySnippet: () -> Unit,
    onDismissChooseFolder: () -> Unit,
    onConfirmChooseFolder: () -> Unit,
    onDismissUninstall: () -> Unit,
    onConfirmUninstall: () -> Unit,
    onDismissError: () -> Unit
) {
    var lastAction by rememberSaveable { mutableStateOf(Action.HIDE) }
    if (uiState is UiState.Idle) {
        lastAction = uiState.action
    }
    val currentAction = if (uiState is UiState.Idle) uiState.action else lastAction

    var customPackageName by rememberSaveable { mutableStateOf("") }
    var showCancelConfirmDialog by remember { mutableStateOf(false) }

    val isLoading = uiState is UiState.Loading
    val isBusy = uiState is UiState.Loading || uiState is UiState.Pending

    val packageNameErrorRes = remember(currentAction, customPackageName) {
        if (currentAction == Action.HIDE) {
            validatePackageName(customPackageName)
        } else {
            null
        }
    }
    val isActionEnabled = !isBusy && (currentAction != Action.HIDE || packageNameErrorRes == null)

    val handleBack: () -> Unit = {
        if (isLoading || uiState is UiState.Pending) {
            showCancelConfirmDialog = true
        } else {
            onNavigateUp()
        }
    }

    BackHandler(enabled = isBusy) {
        showCancelConfirmDialog = true
    }

    Scaffold(
        modifier = Modifier.imePadding(),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.home_stealth_title)) },
                navigationIcon = {
                    IconButton(onClick = handleBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            val fabText = when {
                isBusy -> stringResource(R.string.stealth_working)
                currentAction == Action.HIDE -> stringResource(R.string.stealth_hide)
                currentAction == Action.UNHIDE -> stringResource(R.string.stealth_unhide)
                else -> stringResource(R.string.stealth_rehide)
            }
            val fabIcon = when (currentAction) {
                Action.UNHIDE -> Icons.Outlined.Visibility
                Action.HIDE, Action.REHIDE -> Icons.Outlined.VisibilityOff
            }

            ExtendedFloatingActionButton(
                onClick = {
                    if (isActionEnabled) {
                        onActionClick(currentAction, customPackageName)
                    }
                },
                modifier = Modifier.semantics {
                    if (!isActionEnabled) {
                        disabled()
                    }
                },
                containerColor = if (isActionEnabled || isBusy) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                contentColor = if (isActionEnabled || isBusy) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                },
                elevation = if (isActionEnabled || isBusy) {
                    FloatingActionButtonDefaults.elevation()
                } else {
                    FloatingActionButtonDefaults.elevation(
                        defaultElevation = 0.dp,
                        pressedElevation = 0.dp,
                        focusedElevation = 0.dp,
                        hoveredElevation = 0.dp
                    )
                },
                icon = {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    } else {
                        Icon(imageVector = fabIcon, contentDescription = null)
                    }
                },
                text = { Text(fabText) }
            )
        }
    ) { innerPadding ->
        Surface(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 20.dp,
                    top = innerPadding.calculateTopPadding() + 12.dp,
                    end = 20.dp,
                    bottom = innerPadding.calculateBottomPadding() + 92.dp
                ),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    ExplanationCard(action = currentAction)
                }

                if (currentAction == Action.HIDE) {
                    item {
                        PackageNameInputCard(
                            packageName = customPackageName,
                            errorRes = packageNameErrorRes,
                            enabled = !isBusy,
                            onPackageNameChange = { customPackageName = it }
                        )
                    }
                }

                item {
                    ImportantNotesCard()
                }

                item {
                    CompatibilityCodeCard(
                        codeSnippet = codeSnippet,
                        onCopy = onCopySnippet
                    )
                }
            }
        }
    }

    if (showCancelConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showCancelConfirmDialog = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCancelConfirmDialog = false
                        onNavigateUp()
                    }
                ) {
                    Text(stringResource(R.string.stealth_cancel_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelConfirmDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            title = { Text(stringResource(R.string.stealth_cancel_title)) },
            text = { Text(stringResource(R.string.stealth_cancel_message)) },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge
        )
    }

    if (showChooseFolderDialog) {
        AlertDialog(
            onDismissRequest = onDismissChooseFolder,
            confirmButton = {
                TextButton(onClick = onConfirmChooseFolder) {
                    Text(stringResource(R.string.choose_folder))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissChooseFolder) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
            title = { Text(stringResource(R.string.choose_folder)) },
            text = { Text(stringResource(R.string.stealth_choose_folder_message)) },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge
        )
    }

    if (showUninstallDialog) {
        AlertDialog(
            onDismissRequest = onDismissUninstall,
            confirmButton = {
                TextButton(onClick = onConfirmUninstall) {
                    Text(stringResource(R.string.stealth_uninstall))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissUninstall) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
            title = { Text(stringResource(R.string.stealth_uninstall_required)) },
            text = { Text(stringResource(R.string.stealth_uninstall_message)) },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge
        )
    }

    if (errorMessage != null) {
        AlertDialog(
            onDismissRequest = onDismissError,
            confirmButton = {
                TextButton(onClick = onDismissError) {
                    Text(stringResource(android.R.string.ok))
                }
            },
            title = { Text(stringResource(R.string.error)) },
            text = { Text(errorMessage) },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.extraLarge
        )
    }
}

@Composable
private fun ExplanationCard(action: Action) {
    val icon = when (action) {
        Action.UNHIDE -> Icons.Outlined.Visibility
        Action.HIDE, Action.REHIDE -> Icons.Outlined.VisibilityOff
    }
    val titleRes = when (action) {
        Action.HIDE -> R.string.stealth_mode_hide_title
        Action.UNHIDE -> R.string.stealth_mode_unhide_title
        Action.REHIDE -> R.string.stealth_mode_rehide_title
    }
    val descriptionRes = when (action) {
        Action.HIDE -> R.string.stealth_mode_hide_description
        Action.UNHIDE -> R.string.stealth_mode_unhide_description
        Action.REHIDE -> R.string.stealth_mode_rehide_description
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.size(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(titleRes),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(descriptionRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PackageNameInputCard(
    packageName: String,
    errorRes: Int?,
    enabled: Boolean,
    onPackageNameChange: (String) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = packageName,
                onValueChange = onPackageNameChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = enabled,
                singleLine = true,
                label = { Text(stringResource(R.string.stealth_package_name)) },
                placeholder = { Text("$ORIGINAL_PACKAGE_NAME.xxxxx") },
                trailingIcon = {
                    if (packageName.isNotEmpty() && enabled) {
                        IconButton(onClick = { onPackageNameChange("") }) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.cancel)
                            )
                        }
                    }
                },
                isError = errorRes != null,
                supportingText = {
                    val text = if (errorRes != null) {
                        stringResource(errorRes)
                    } else {
                        stringResource(R.string.stealth_package_name_helper_text)
                    }
                    Text(text)
                },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done
                )
            )
        }
    }
}

@Composable
private fun ImportantNotesCard() {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.size(16.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.stealth_warning_detection),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = stringResource(R.string.stealth_warning_compatibility),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Text(
                        text = stringResource(R.string.stealth_warning_compatibility_2),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalAlignment = Alignment.Top
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.size(14.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.stealth_info_reconfigure),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.stealth_info_rish),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.stealth_info_intents),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stringResource(R.string.stealth_info_update),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun CompatibilityCodeCard(
    codeSnippet: String,
    onCopy: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .clickable(onClick = onCopy),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Outlined.Code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.size(14.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = stringResource(R.string.stealth_code_snippet_label),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.stealth_warning_compatibility_3),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = codeSnippet,
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(14.dp),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(onClick = onCopy) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(stringResource(R.string.stealth_copy_snippet))
                }
            }
        }
    }
}
