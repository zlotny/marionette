package dev.marionette.ui.settings

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PanTool
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.ui.graphics.vector.ImageVector
import dev.marionette.R
import dev.marionette.ui.ActivityRoute
import java.text.Normalizer

data class SettingsEntry(
    @StringRes val title: Int,
    val route: Any,
    val icon: ImageVector,
    @StringRes val path: List<Int>,
)

object SettingsIndex {
    private val assistant = R.string.settings_group_assistant
    private val voice = R.string.settings_group_voice
    private val phone = R.string.settings_group_phone
    private val app = R.string.settings_group_app

    private fun under(icon: ImageVector, route: Any, vararg path: Int, titles: List<Int>) =
        titles.map { SettingsEntry(it, route, icon, path.toList()) }

    val entries: List<SettingsEntry> = buildList {
        add(SettingsEntry(R.string.settings_agent_name, SettingsNavigation.Root, Icons.Rounded.Badge, listOf(assistant)))
        add(SettingsEntry(R.string.settings_backend, SettingsNavigation.Backend, Icons.Rounded.Cloud, listOf(assistant)))
        add(SettingsEntry(R.string.settings_instructions, SettingsNavigation.Instructions, Icons.Rounded.Description, listOf(assistant)))
        add(SettingsEntry(R.string.settings_context, SettingsNavigation.Context, Icons.Rounded.DataObject, listOf(assistant)))
        add(SettingsEntry(R.string.settings_wake, SettingsNavigation.Wake, Icons.Rounded.RecordVoiceOver, listOf(voice)))
        add(SettingsEntry(R.string.settings_stop_phrases, SettingsNavigation.StopPhrases, Icons.Rounded.PanTool, listOf(voice)))
        add(SettingsEntry(R.string.voice_group_recognition, SettingsNavigation.Recognition, Icons.Rounded.Translate, listOf(voice)))
        add(SettingsEntry(R.string.voice_group_speech, SettingsNavigation.Speech, Icons.Rounded.GraphicEq, listOf(voice)))
        add(SettingsEntry(R.string.audio_devices_title, SettingsNavigation.AudioDevices, Icons.Rounded.Headphones, listOf(voice)))
        add(SettingsEntry(R.string.voice_group_conversation, SettingsNavigation.Conversation, Icons.Rounded.Forum, listOf(voice)))
        add(SettingsEntry(R.string.settings_tools, SettingsNavigation.Tools, Icons.Rounded.Build, listOf(phone)))
        add(SettingsEntry(R.string.settings_permissions, SettingsNavigation.Permissions, Icons.Rounded.Shield, listOf(phone)))
        add(SettingsEntry(R.string.settings_screen_control, SettingsNavigation.ScreenControl, Icons.Rounded.TouchApp, listOf(phone)))
        add(SettingsEntry(R.string.appearance_title, SettingsNavigation.Appearance, Icons.Rounded.Palette, listOf(app)))
        add(SettingsEntry(R.string.notifications_title, SettingsNavigation.Notifications, Icons.Rounded.Notifications, listOf(app)))
        add(SettingsEntry(R.string.settings_credentials, SettingsNavigation.Credentials, Icons.Rounded.Key, listOf(app)))
        add(SettingsEntry(R.string.labs_title, SettingsNavigation.Labs, Icons.Rounded.Science, listOf(app)))
        addAll(under(Icons.Rounded.Science, SettingsNavigation.Labs, app, R.string.labs_title, titles = listOf(R.string.labs_all, R.string.labs_audio, R.string.labs_commands, R.string.labs_logs, R.string.labs_mark, R.string.labs_delete)))
        add(SettingsEntry(R.string.activity_title, ActivityRoute, Icons.Rounded.History, listOf(app)))
        add(SettingsEntry(R.string.settings_about, SettingsNavigation.About, Icons.Rounded.Info, listOf(app)))

        addAll(under(Icons.Rounded.Cloud, SettingsNavigation.Backend, assistant, R.string.settings_backend, titles = listOf(
            R.string.conversation_mode, R.string.conversation_idle, R.string.send_context, R.string.instructions_send,
        )))
        addAll(under(Icons.Rounded.RecordVoiceOver, SettingsNavigation.Wake, voice, R.string.settings_wake, titles = listOf(
            R.string.wake_enabled, R.string.speaker_end, R.string.wake_headset, R.string.wake_notification_talk,
            R.string.wake_overlay, R.string.overlay_style, R.string.overlay_text, R.string.wake_screen_on, R.string.quiet_hours, R.string.wake_delete,
        )))
        add(SettingsEntry(R.string.voice_test_title, SettingsNavigation.VoiceTest, Icons.Rounded.RecordVoiceOver, listOf(voice, R.string.settings_wake)))
        add(SettingsEntry(R.string.activations_title, SettingsNavigation.Activations, Icons.Rounded.RecordVoiceOver, listOf(voice, R.string.settings_wake)))
        add(SettingsEntry(R.string.wake_sensitivity, SettingsNavigation.WakeSensitivity, Icons.Rounded.RecordVoiceOver, listOf(voice, R.string.settings_wake)))
        add(SettingsEntry(R.string.wake_test_live, SettingsNavigation.WakeSensitivity, Icons.Rounded.RecordVoiceOver, listOf(voice, R.string.settings_wake, R.string.wake_sensitivity)))
        add(SettingsEntry(R.string.stop_add, SettingsNavigation.StopPhrases, Icons.Rounded.PanTool, listOf(voice, R.string.settings_stop_phrases)))
        addAll(under(Icons.Rounded.Translate, SettingsNavigation.Recognition, voice, R.string.voice_group_recognition, titles = listOf(
            R.string.voice_engine, R.string.voice_parakeet_model, R.string.voice_languages, R.string.voice_cleanup, R.string.voice_level, R.string.voice_noise,
        )))
        addAll(under(Icons.Rounded.GraphicEq, SettingsNavigation.Speech, voice, R.string.voice_group_speech, titles = listOf(
            R.string.voice_speech_engine, R.string.voice_voice, R.string.voice_rate,
        )))
        add(SettingsEntry(R.string.audio_devices_phone, SettingsNavigation.AudioDevices, Icons.Rounded.Headphones, listOf(voice, R.string.audio_devices_title)))
        addAll(under(Icons.Rounded.Forum, SettingsNavigation.Conversation, voice, R.string.voice_group_conversation, titles = listOf(
            R.string.voice_silence, R.string.voice_follow_up, R.string.voice_spoken_replies, R.string.voice_earcons, R.string.voice_warm_up,
            R.string.voice_silence_buttons, R.string.voice_button_follow_up, R.string.settings_enter_sends, R.string.settings_hide_keyboard, R.string.voice_earcons_volume,
        )))
        add(SettingsEntry(R.string.voice_hold_title, SettingsNavigation.HoldPhrases, Icons.Rounded.Forum, listOf(voice, R.string.voice_group_conversation)))
        addAll(under(Icons.Rounded.Forum, SettingsNavigation.HoldPhrases, voice, R.string.voice_group_conversation, R.string.voice_hold_title, titles = listOf(
            R.string.voice_hold_delay, R.string.voice_hold_add,
        )))
        add(SettingsEntry(R.string.tools_ask_first, SettingsNavigation.Tools, Icons.Rounded.Build, listOf(phone, R.string.settings_tools)))
        add(SettingsEntry(R.string.places_title, SettingsNavigation.Places, Icons.Rounded.Build, listOf(phone, R.string.settings_tools)))
        addAll(under(Icons.Rounded.Build, SettingsNavigation.Places, phone, R.string.settings_tools, R.string.places_title, titles = listOf(
            R.string.places_enabled, R.string.tools_places_key,
        )))
        addAll(under(Icons.Rounded.TouchApp, SettingsNavigation.ScreenControl, phone, R.string.settings_screen_control, titles = listOf(
            R.string.screen_control_relock, R.string.screen_control_apps,
        )))
        addAll(under(Icons.Rounded.Palette, SettingsNavigation.Appearance, app, R.string.appearance_title, titles = listOf(
            R.string.appearance_header_fade, R.string.appearance_message_text, R.string.appearance_settings_header, R.string.appearance_new_chat_header, R.string.appearance_model_header,
            R.string.appearance_actions_bottom, R.string.appearance_list_text, R.string.appearance_list_preview, R.string.appearance_voice_first,
            R.string.haptics_group, R.string.haptics_touch, R.string.haptics_messages, R.string.haptics_voice,
        )))
        addAll(under(Icons.Rounded.Notifications, SettingsNavigation.Notifications, app, R.string.notifications_title, titles = listOf(
            R.string.speak_all_updates, R.string.notify_replies, R.string.notify_voice_replies, R.string.notify_questions, R.string.notify_attention,
            R.string.notify_errors, R.string.notify_preview, R.string.notifications_system,
        )))
        addAll(under(Icons.Rounded.Info, SettingsNavigation.About, app, R.string.settings_about, titles = listOf(
            R.string.about_version, R.string.about_update_check, R.string.about_source, R.string.about_privacy_policy, R.string.about_licenses,
        )))
    }

    fun search(query: String, text: (Int) -> String): List<SettingsEntry> {
        val words = normalize(query).split(' ').filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()
        return entries
            .map { entry -> entry to normalize(text(entry.title)) }
            .filter { (entry, title) ->
                val haystack = title + " " + entry.path.joinToString(" ") { normalize(text(it)) }
                words.all { it in haystack }
            }
            .sortedWith(compareBy({ (_, title) -> if (title.startsWith(words.first())) 0 else if (words.all { it in title }) 1 else 2 }, { (entry, _) -> entry.path.size }))
            .map { it.first }
            .distinctBy { it.title to it.route }
    }

    fun normalize(text: String): String =
        Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")

    private val MARKS = Regex("\\p{Mn}+")
}
