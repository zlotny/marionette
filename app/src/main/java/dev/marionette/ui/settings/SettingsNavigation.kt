package dev.marionette.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import dev.marionette.ui.components.LocalSettingsScreen
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import kotlinx.serialization.Serializable

object SettingsNavigation {
    @Serializable
    object Root

    @Serializable
    object Backend

    @Serializable
    object Instructions

    @Serializable
    object Credentials

    @Serializable
    object Wake

    @Serializable
    object WakeSensitivity

    @Serializable
    object Activations

    @Serializable
    object StopPhrases

    @Serializable
    object VoiceTest

    @Serializable
    object Recognition

    @Serializable
    object Speech

    @Serializable
    object AudioDevices

    @Serializable
    data class AudioDevice(val id: String)

    @Serializable
    object Conversation

    @Serializable
    object Appearance

    @Serializable
    object Notifications

    @Serializable
    object HoldPhrases

    @Serializable
    object Context

    @Serializable
    object Tools

    @Serializable
    object Places

    @Serializable
    object Permissions

    @Serializable
    object ScreenControl

    @Serializable
    object Labs

    @Serializable
    object About
}

private inline fun <reified T : Any> NavGraphBuilder.screen(crossinline content: @Composable (NavBackStackEntry) -> Unit) {
    composable<T> { entry -> CompositionLocalProvider(LocalSettingsScreen provides T::class) { content(entry) } }
}

fun NavGraphBuilder.settingsGraph(nav: NavHostController) {
    screen<SettingsNavigation.Root> {
        SettingsScreen(onBack = nav::navigateUp, onOpen = { nav.navigate(it) })
    }
    screen<SettingsNavigation.Backend> { BackendScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Credentials> { CredentialsScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Instructions> { InstructionsScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Wake> {
        WakeScreen(
            onBack = nav::navigateUp,
            onOpenSensitivity = { nav.navigate(SettingsNavigation.WakeSensitivity) },
            onOpenVoiceTest = { nav.navigate(SettingsNavigation.VoiceTest) },
            onOpenActivations = { nav.navigate(SettingsNavigation.Activations) },
        )
    }
    screen<SettingsNavigation.Activations> { ActivationsScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.VoiceTest> { VoiceTestScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.WakeSensitivity> { WakeSensitivityScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.StopPhrases> { StopPhrasesScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Recognition> { RecognitionScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Speech> { SpeechScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.AudioDevices> { AudioDevicesScreen(onBack = nav::navigateUp, onOpen = { nav.navigate(SettingsNavigation.AudioDevice(it)) }) }
    screen<SettingsNavigation.AudioDevice> { entry -> AudioDeviceScreen(id = entry.toRoute<SettingsNavigation.AudioDevice>().id, onBack = nav::navigateUp) }
    screen<SettingsNavigation.Conversation> { ConversationScreen(onBack = nav::navigateUp, onOpenHoldPhrases = { nav.navigate(SettingsNavigation.HoldPhrases) }) }
    screen<SettingsNavigation.Appearance> { AppearanceScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Notifications> { NotificationsScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.HoldPhrases> { HoldPhrasesScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Context> { ContextScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Tools> { ToolsScreen(onBack = nav::navigateUp, onOpenPlaces = { nav.navigate(SettingsNavigation.Places) }) }
    screen<SettingsNavigation.Places> { PlacesScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Permissions> { PermissionsScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.ScreenControl> { ScreenControlScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.Labs> { LabsScreen(onBack = nav::navigateUp) }
    screen<SettingsNavigation.About> { AboutScreen(onBack = nav::navigateUp) }
}
