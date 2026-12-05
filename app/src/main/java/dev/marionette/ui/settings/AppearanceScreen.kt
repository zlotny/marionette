package dev.marionette.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Gradient
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.ShortText
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.MarionetteApp
import dev.marionette.R
import dev.marionette.settings.TextSize
import dev.marionette.ui.components.ChoiceRow
import dev.marionette.ui.components.SettingsGroup
import dev.marionette.ui.components.SettingsIcon
import dev.marionette.ui.components.SettingsScaffold
import dev.marionette.ui.components.SwitchRow

@Composable
fun AppearanceScreen(onBack: () -> Unit) {
    val settings by MarionetteApp.graph.settings.settings.collectAsStateWithLifecycle()
    val sizes = listOf(
        TextSize.SMALL to stringResource(R.string.text_size_small),
        TextSize.NORMAL to stringResource(R.string.text_size_normal),
        TextSize.LARGE to stringResource(R.string.text_size_large),
    )
    SettingsScaffold(title = stringResource(R.string.appearance_title), onBack = onBack) {
        item {
            SettingsGroup(stringResource(R.string.appearance_group_chat)) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.appearance_header_fade),
                        supporting = stringResource(R.string.appearance_header_fade_body),
                        checked = settings.headerFade,
                        leading = { SettingsIcon(Icons.Rounded.Gradient) },
                        onCheckedChange = { on -> updateSettings { it.copy(headerFade = on) } },
                    )
                }
                item { i, n ->
                    ChoiceRow(
                        i, n,
                        headline = stringResource(R.string.appearance_message_text),
                        options = sizes,
                        selected = settings.messageText,
                        leading = { SettingsIcon(Icons.Rounded.TextFields) },
                        onSelect = { size -> updateSettings { it.copy(messageText = size) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.appearance_settings_header),
                        supporting = stringResource(R.string.appearance_settings_header_body),
                        checked = settings.settingsInHeader,
                        leading = { SettingsIcon(Icons.Rounded.Settings) },
                        onCheckedChange = { on -> updateSettings { it.copy(settingsInHeader = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.appearance_new_chat_header),
                        supporting = stringResource(R.string.appearance_new_chat_header_body),
                        checked = settings.newChatInHeader,
                        leading = { SettingsIcon(Icons.Rounded.AddComment) },
                        onCheckedChange = { on -> updateSettings { it.copy(newChatInHeader = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.appearance_model_header),
                        supporting = stringResource(R.string.appearance_model_header_body),
                        checked = settings.modelInHeader,
                        leading = { SettingsIcon(Icons.Rounded.Tune) },
                        onCheckedChange = { on -> updateSettings { it.copy(modelInHeader = on) } },
                    )
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.appearance_group_drawer)) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.appearance_actions_bottom),
                        supporting = stringResource(R.string.appearance_actions_bottom_body),
                        checked = settings.drawerActionsBottom,
                        leading = { SettingsIcon(Icons.AutoMirrored.Rounded.ViewList) },
                        onCheckedChange = { on -> updateSettings { it.copy(drawerActionsBottom = on) } },
                    )
                }
                item { i, n ->
                    ChoiceRow(
                        i, n,
                        headline = stringResource(R.string.appearance_list_text),
                        options = sizes,
                        selected = settings.chatListText,
                        leading = { SettingsIcon(Icons.Rounded.FormatSize) },
                        onSelect = { size -> updateSettings { it.copy(chatListText = size) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.appearance_list_preview),
                        supporting = stringResource(R.string.appearance_list_preview_body),
                        checked = settings.chatListPreview,
                        leading = { SettingsIcon(Icons.Rounded.ShortText) },
                        onCheckedChange = { on -> updateSettings { it.copy(chatListPreview = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.appearance_voice_first),
                        checked = settings.voiceChatsFirst,
                        onCheckedChange = { on -> updateSettings { it.copy(voiceChatsFirst = on) } },
                    )
                }
            }
        }
        item {
            SettingsGroup(stringResource(R.string.haptics_group)) {
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.haptics_touch),
                        supporting = stringResource(R.string.haptics_touch_body),
                        checked = settings.hapticTouch,
                        leading = { SettingsIcon(Icons.Rounded.TouchApp) },
                        onCheckedChange = { on -> updateSettings { it.copy(hapticTouch = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.haptics_messages),
                        supporting = stringResource(R.string.haptics_messages_body),
                        checked = settings.hapticMessages,
                        leading = { SettingsIcon(Icons.Rounded.Forum) },
                        onCheckedChange = { on -> updateSettings { it.copy(hapticMessages = on) } },
                    )
                }
                item { i, n ->
                    SwitchRow(
                        i, n,
                        headline = stringResource(R.string.haptics_voice),
                        supporting = stringResource(R.string.haptics_voice_body),
                        checked = settings.hapticVoice,
                        leading = { SettingsIcon(Icons.Rounded.Vibration) },
                        onCheckedChange = { on -> updateSettings { it.copy(hapticVoice = on) } },
                    )
                }
            }
        }
    }
}
