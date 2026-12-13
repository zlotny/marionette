package dev.marionette.ui.settings

import android.text.format.Formatter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.labs.Labs
import dev.marionette.ui.components.SettingsGroup
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.SettingsNote
import dev.marionette.ui.components.SettingsRow
import dev.marionette.ui.components.SettingsScaffold
import dev.marionette.ui.components.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun LabsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    val bytes by Labs.bytes.collectAsStateWithLifecycle()
    var markers by remember { mutableIntStateOf(0) }
    var marked by remember { mutableIntStateOf(0) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val all = settings.labsAudio && settings.labsCommands && settings.labsLogs
    val any = settings.labsAudio || settings.labsCommands || settings.labsLogs
    LaunchedEffect(marked) {
        while (true) {
            withContext(Dispatchers.IO) {
                Labs.refreshSize()
                markers = Labs.markers()
            }
            delay(2_000)
        }
    }
    SettingsScaffold(title = stringResource(R.string.labs_title), onBack = onBack) {
        item { SettingsNote(stringResource(R.string.labs_note)) }
        item {
            SettingsGroup(null) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.labs_all),
                        supporting = stringResource(if (any) R.string.labs_recording else R.string.labs_not_recording),
                        checked = all,
                        leading = { SettingsIcon(Icons.Rounded.Science) },
                        onCheckedChange = { on -> updateSettings { it.copy(labsAudio = on, labsCommands = on, labsLogs = on) } },
                    )
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.labs_group_record)) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.labs_audio),
                        supporting = stringResource(R.string.labs_audio_body),
                        checked = settings.labsAudio,
                        leading = { SettingsIcon(Icons.Rounded.Mic) },
                        onCheckedChange = { on -> updateSettings { it.copy(labsAudio = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.labs_commands),
                        supporting = stringResource(R.string.labs_commands_body),
                        checked = settings.labsCommands,
                        leading = { SettingsIcon(Icons.Rounded.RecordVoiceOver) },
                        onCheckedChange = { on -> updateSettings { it.copy(labsCommands = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.labs_logs),
                        supporting = stringResource(R.string.labs_logs_body),
                        checked = settings.labsLogs,
                        leading = { SettingsIcon(Icons.Rounded.Article) },
                        onCheckedChange = { on -> updateSettings { it.copy(labsLogs = on) } },
                    )
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.labs_group_data)) {
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.labs_mark),
                        supporting = pluralStringResource(R.plurals.labs_mark_body, markers, markers),
                        leading = { SettingsIcon(Icons.Rounded.Flag) },
                        onClick = {
                            Thread { Labs.mark() }.start()
                            marked++
                        },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.labs_delete),
                        supporting = stringResource(R.string.labs_delete_body, Formatter.formatShortFileSize(context, bytes)),
                        leading = { SettingsIcon(Icons.Rounded.DeleteForever, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer) },
                        enabled = bytes > 0,
                        onClick = { confirmDelete = true },
                    )
                }
            }
        }
        item { SettingsNote(stringResource(R.string.labs_folder, Labs.root.path)) }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.labs_delete_title)) },
            text = { Text(stringResource(R.string.labs_delete_confirm, Formatter.formatShortFileSize(context, bytes))) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    Thread {
                        Labs.clear()
                    }.start()
                    marked++
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
