package com.unifetch.app.ui.page.settings.troubleshooting

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.unifetch.app.R
import com.unifetch.app.ui.component.PreferenceItem
import com.unifetch.app.util.PreferenceUtil
import com.unifetch.app.util.SettingsBackup
import com.unifetch.app.util.makeToast
import com.unifetch.app.util.readAtMost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Export and import of app settings through Android's file picker (no storage permission). The
 * file never holds cookies, sessions, the app-lock code, folders or the proxy (see SettingsBackup).
 */
@Composable
fun SettingsBackupItems() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<SettingsBackup.Imported?>(null) }

    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
            uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val ok =
                    withContext(Dispatchers.IO) {
                        runCatching {
                                val text =
                                    SettingsBackup.toJson(PreferenceUtil.readSettingsForBackup())
                                context.contentResolver.openOutputStream(uri, "wt")!!.use {
                                    it.write(text.toByteArray())
                                }
                            }
                            .isSuccess
                    }
                context.makeToast(
                    if (ok) R.string.settings_export_done else R.string.settings_export_failed
                )
            }
        }

    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val result =
                    withContext(Dispatchers.IO) {
                        runCatching {
                                // Read one byte past the limit so a huge file is refused, not loaded.
                                val bytes =
                                    context.contentResolver.openInputStream(uri)!!.use {
                                        it.readAtMost(SettingsBackup.MAX_FILE_BYTES + 1)
                                    }
                                SettingsBackup.parse(String(bytes)).getOrThrow()
                            }
                    }
                result
                    .onSuccess { pending = it }
                    .onFailure { context.makeToast(R.string.settings_import_bad_file) }
            }
        }

    Column {
        PreferenceItem(
            title = stringResource(R.string.settings_export),
            description = stringResource(R.string.settings_export_desc),
            icon = Icons.Outlined.FileUpload,
            onClick = { exportLauncher.launch("unifetcher-settings.json") },
        )
        PreferenceItem(
            title = stringResource(R.string.settings_import),
            description = stringResource(R.string.settings_import_desc),
            icon = Icons.Outlined.FileDownload,
            onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
        )
    }

    pending?.let { imported ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.settings_import)) },
            text = {
                Text(
                    stringResource(
                        R.string.settings_import_confirm,
                        imported.values.size,
                        imported.skipped,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    enabled = imported.values.isNotEmpty(),
                    onClick = {
                        val count = PreferenceUtil.writeSettingsFromBackup(imported.values)
                        pending = null
                        context.makeToast(context.getString(R.string.settings_import_done, count))
                    },
                ) {
                    Text(stringResource(R.string.settings_import_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}
