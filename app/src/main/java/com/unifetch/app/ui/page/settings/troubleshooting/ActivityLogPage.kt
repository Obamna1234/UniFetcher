package com.unifetch.app.ui.page.settings.troubleshooting

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.unifetch.app.App
import com.unifetch.app.R
import com.unifetch.app.ui.common.booleanState
import com.unifetch.app.ui.component.PreferenceSubtitle
import com.unifetch.app.ui.component.PreferenceSwitch
import com.unifetch.app.ui.page.settings.BasePreferencePage
import com.unifetch.app.util.ACTIVITY_LOG
import com.unifetch.app.util.ActivityLog
import com.unifetch.app.util.ActivityLogFormat
import com.unifetch.app.util.PreferenceUtil.updateBoolean
import com.unifetch.app.util.makeToast

/**
 * Settings → Troubleshooting → Activity and crash log: read what the app did and any crashes, and
 * copy them (the text can also be selected by hand). Everything shown is already cleaned of links,
 * titles and cookies (see ActivityLogFormat).
 */
@Composable
fun ActivityLogPage(onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var keepLog by ACTIVITY_LOG.booleanState
    var activity by remember { mutableStateOf(ActivityLog.activityText()) }
    var crashes by remember { mutableStateOf(ActivityLog.crashText()) }

    fun copy(text: String) {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (manager != null) {
            val clip = ClipData.newPlainText("UniFetcher log", text)
            if (Build.VERSION.SDK_INT >= 33) {
                // Keeps the text out of the clipboard preview bubble on Android 13 and later.
                clip.description.extras =
                    PersistableBundle().apply {
                        putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
            }
            manager.setPrimaryClip(clip)
        } else {
            clipboard.setText(AnnotatedString(text))
        }
        context.makeToast(R.string.activity_log_copied)
    }

    val header = remember { ActivityLogFormat.redact(App.getVersionReport()) }
    val activityLabel = stringResource(R.string.activity_log_activity)
    val crashLabel = stringResource(R.string.activity_log_crashes)
    val emptyText = stringResource(R.string.activity_log_empty)
    val noCrashText = stringResource(R.string.activity_log_no_crashes)

    BasePreferencePage(title = stringResource(R.string.activity_log), onBack = onBack) {
        LazyColumn(contentPadding = it) {
            item {
                PreferenceSwitch(
                    title = stringResource(R.string.activity_log_keep),
                    description = stringResource(R.string.activity_log_keep_desc),
                    icon = Icons.Outlined.BugReport,
                    isChecked = keepLog,
                ) {
                    keepLog = !keepLog
                    ACTIVITY_LOG.updateBoolean(keepLog)
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FilledTonalButton(
                        onClick = {
                            copy(
                                buildString {
                                    appendLine(header)
                                    appendLine()
                                    appendLine("== $crashLabel ==")
                                    appendLine(crashes.ifBlank { noCrashText })
                                    appendLine()
                                    appendLine("== $activityLabel ==")
                                    append(activity.ifBlank { emptyText })
                                }
                            )
                        }
                    ) {
                        Text(stringResource(R.string.activity_log_copy_all))
                    }
                    OutlinedButton(
                        onClick = {
                            ActivityLog.clear()
                            activity = ""
                            crashes = ""
                            context.makeToast(R.string.activity_log_cleared)
                        }
                    ) {
                        Text(stringResource(R.string.activity_log_clear))
                    }
                }
            }
            item { PreferenceSubtitle(text = crashLabel) }
            item {
                LogCard(
                    text = crashes.ifBlank { noCrashText },
                    copyLabel = stringResource(R.string.activity_log_copy_crashes),
                    canCopy = crashes.isNotBlank(),
                    onCopy = { copy(crashes) },
                )
            }
            item { PreferenceSubtitle(text = activityLabel) }
            item {
                LogCard(
                    // Newest first, so the latest problem is at the top.
                    text =
                        activity.ifBlank { emptyText }.lines().asReversed().joinToString("\n"),
                    copyLabel = stringResource(R.string.activity_log_copy_activity),
                    canCopy = activity.isNotBlank(),
                    onCopy = { copy(activity) },
                )
            }
        }
    }
}

@Composable
private fun LogCard(text: String, copyLabel: String, canCopy: Boolean, onCopy: () -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        SelectionContainer {
            Text(
                text = text,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(12.dp).horizontalScroll(rememberScrollState()),
            )
        }
        if (canCopy) {
            OutlinedButton(onClick = onCopy, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp)) {
                Text(copyLabel)
            }
        }
    }
}
