package dev.marionette.ui.settings

import android.content.Intent
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.Quiz
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.llm.Provider
import dev.marionette.ui.components.SettingsGroup
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.SettingsNote
import dev.marionette.ui.components.SettingsRow
import dev.marionette.ui.components.SettingsScaffold
import dev.marionette.ui.components.SwitchRow

@Composable
fun NotificationsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    SettingsScaffold(title = stringResource(R.string.notifications_title), onBack = onBack) {
        item { SettingsNote(stringResource(R.string.notifications_note)) }
        if (settings.provider == Provider.OPENCLAW) item {
            SettingsGroup(stringResource(R.string.notifications_group_background)) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.speak_all_updates),
                        supporting = stringResource(R.string.speak_all_updates_body),
                        checked = settings.speakAllUpdates,
                        leading = { SettingsIcon(Icons.Rounded.Campaign) },
                        onCheckedChange = { on -> updateSettings { it.copy(speakAllUpdates = on) } },
                    )
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.notifications_group_when)) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.notify_replies),
                        supporting = stringResource(R.string.notify_replies_body),
                        checked = settings.notifyReplies,
                        leading = { SettingsIcon(Icons.Rounded.ChatBubble) },
                        onCheckedChange = { on -> updateSettings { it.copy(notifyReplies = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.notify_voice_replies),
                        supporting = stringResource(R.string.notify_voice_replies_body),
                        checked = settings.notifyVoiceReplies,
                        leading = { SettingsIcon(Icons.Rounded.Mic) },
                        onCheckedChange = { on -> updateSettings { it.copy(notifyVoiceReplies = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.notify_questions),
                        supporting = stringResource(R.string.notify_questions_body),
                        checked = settings.notifyQuestions,
                        leading = { SettingsIcon(Icons.Rounded.Quiz) },
                        onCheckedChange = { on -> updateSettings { it.copy(notifyQuestions = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.notify_attention),
                        supporting = stringResource(R.string.notify_attention_body),
                        checked = settings.notifyAttention,
                        leading = { SettingsIcon(Icons.Rounded.PanTool) },
                        onCheckedChange = { on -> updateSettings { it.copy(notifyAttention = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.notify_errors),
                        supporting = stringResource(R.string.notify_errors_body),
                        checked = settings.notifyErrors,
                        leading = { SettingsIcon(Icons.Rounded.ErrorOutline) },
                        onCheckedChange = { on -> updateSettings { it.copy(notifyErrors = on) } },
                    )
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.notifications_group_privacy)) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.notify_preview),
                        supporting = stringResource(R.string.notify_preview_body),
                        checked = settings.notifyPreview,
                        leading = { SettingsIcon(Icons.Rounded.Visibility) },
                        onCheckedChange = { on -> updateSettings { it.copy(notifyPreview = on) } },
                    )
                }
                item { i, n ->
                    SettingsRow(
                        i, n,
                        headline = stringResource(R.string.notifications_system),
                        supporting = stringResource(R.string.notifications_system_body),
                        leading = { SettingsIcon(Icons.AutoMirrored.Rounded.OpenInNew) },
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    .putExtra(Settings.EXTRA_CHANNEL_ID, MarionetteApp.CHANNEL_CHAT),
                            )
                        },
                    )
                }
            }
        }
    }
}
