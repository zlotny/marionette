package dev.marionette.ui

import androidx.navigation.NavDestination.Companion.hasRoute
import kotlinx.coroutines.launch
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import dev.marionette.screen.MarionetteAccessibilityService
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import dev.marionette.ui.components.LocalMotion
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.activity.BackEventCompat
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import dev.marionette.MarionetteApp
import dev.marionette.ui.activity.ActivityScreen
import dev.marionette.ui.activity.ScheduledScreen
import dev.marionette.ui.home.ConfirmationDialog
import dev.marionette.ui.home.HomeScreen
import dev.marionette.ui.onboarding.OnboardingScreen
import dev.marionette.ui.settings.SettingsNavigation
import dev.marionette.ui.settings.settingsGraph
import dev.marionette.ui.theme.MarionetteTheme
import dev.marionette.voice.TriggerSource
import dev.marionette.voice.VoiceService
import kotlinx.serialization.Serializable

@Serializable
object HomeRoute

@Serializable
object OnboardingRoute

@Serializable
object ActivityRoute

@Serializable
object ScheduledRoute

class MainActivity : ComponentActivity() {
    private val graph get() = MarionetteApp.graph

    private val talkPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) VoiceService.send(this, VoiceService.ACTION_TALK, TriggerSource.CHAT)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        val startOnboarding = !graph.settings.current.onboarded
        if (savedInstanceState == null) readOpen(intent)
        enableEdgeToEdge()
        setContent {
            MarionetteTheme {
                AppKeyboard.Track { AppNavHost(rememberNavController(), startOnboarding) }
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        MarionetteAccessibilityService.keyFilter?.invoke(event) == true || super.dispatchKeyEvent(event)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readOpen(intent)
    }

    private fun readOpen(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(AppRequests.EXTRA_CHAT)?.let {
            graph.conversation.open(it)
            graph.notices.opened(it)
        }
        intent.getStringExtra(AppRequests.EXTRA_OPEN)?.let { name -> OpenTarget.entries.firstOrNull { it.name == name } }?.let(AppRequests::request)
        intent.removeExtra(AppRequests.EXTRA_CHAT)
        intent.removeExtra(AppRequests.EXTRA_OPEN)
    }

    override fun onStart() {
        super.onStart()
        started++
    }

    override fun onStop() {
        started--
        super.onStop()
    }

    override fun onPause() {
        AppKeyboard.resumed(false)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        AppKeyboard.resumed(true)
        graph.scope.launch { graph.updates.checkIfDue() }
        startVoiceIfReady()
    }

    fun startVoiceIfReady() {
        if (graph.settings.current.onboarded && hasMic() && !VoiceService.running) {
            VoiceService.send(this, VoiceService.ACTION_START)
        }
    }

    private fun hasMic() = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun talk() {
        if (hasMic()) {
            VoiceService.send(this, VoiceService.ACTION_TALK, TriggerSource.CHAT)
        } else {
            talkPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    @Composable
    private fun AppNavHost(nav: NavHostController, startOnboarding: Boolean) {
        val scheme = MaterialTheme.motionScheme
        val reduced = LocalMotion.current.reduced
        val dir = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        val open by AppRequests.open.collectAsStateWithLifecycle()
        LaunchedEffect(open, startOnboarding) {
            val target = open?.first ?: return@LaunchedEffect
            if (startOnboarding && !graph.settings.current.onboarded) return@LaunchedEffect
            when (target) {
                OpenTarget.SCHEDULED -> nav.navigate(ScheduledRoute) { launchSingleTop = true }
                OpenTarget.CHAT -> nav.popBackStack(HomeRoute, inclusive = false)
                OpenTarget.KEYBOARD, OpenTarget.ATTACH -> {
                    nav.popBackStack(HomeRoute, inclusive = false)
                    return@LaunchedEffect
                }
            }
            AppRequests.consume()
        }
        NavHost(
            navController = nav,
            startDestination = if (startOnboarding) OnboardingRoute else HomeRoute,
            enterTransition = {
                if (reduced) fadeIn(scheme.fastEffectsSpec()) else slideInHorizontally(scheme.defaultSpatialSpec()) { dir * it / 5 } + fadeIn(scheme.defaultEffectsSpec())
            },
            exitTransition = {
                if (reduced) fadeOut(scheme.fastEffectsSpec()) else slideOutHorizontally(scheme.defaultSpatialSpec()) { -dir * it / 10 } + fadeOut(scheme.fastEffectsSpec())
            },
            popEnterTransition = {
                if (reduced) fadeIn(scheme.fastEffectsSpec()) else slideInHorizontally(scheme.defaultSpatialSpec()) { -dir * it / 10 } + fadeIn(scheme.defaultEffectsSpec())
            },
            popExitTransition = {
                if (reduced) fadeOut(scheme.fastEffectsSpec()) else slideOutHorizontally(scheme.defaultSpatialSpec()) { dir * it / 5 } + fadeOut(scheme.fastEffectsSpec())
            },
            predictivePopEnterTransition = { scaleIn(tween(), initialScale = 0.95f) + fadeIn(tween()) },
            predictivePopExitTransition = { edge ->
                scaleOut(tween(), targetScale = 0.9f, transformOrigin = TransformOrigin(if (edge == BackEventCompat.EDGE_LEFT) 1f else 0f, 0.5f)) + fadeOut(tween())
            },
        ) {
            composable<OnboardingRoute>(
                exitTransition = { fadeOut(scheme.defaultEffectsSpec()) + scaleOut(scheme.defaultSpatialSpec(), targetScale = 0.96f) },
            ) {
                OnboardingScreen(onDone = {
                    startVoiceIfReady()
                    nav.navigate(HomeRoute) { popUpTo(OnboardingRoute) { inclusive = true } }
                })
            }
            composable<HomeRoute>(
                enterTransition = {
                    if (initialState.destination.hasRoute<OnboardingRoute>()) {
                        fadeIn(scheme.slowEffectsSpec()) + scaleIn(scheme.slowSpatialSpec(), initialScale = 1.04f)
                    } else {
                        if (reduced) fadeIn(scheme.fastEffectsSpec()) else slideInHorizontally(scheme.defaultSpatialSpec()) { dir * it / 5 } + fadeIn(scheme.defaultEffectsSpec())
                    }
                },
            ) {
                HomeScreen(
                    onOpenSettings = { nav.navigate(SettingsNavigation.Root) },
                    onOpenActivity = { nav.navigate(ActivityRoute) },
                    onTalk = ::talk,
                    onCancelVoice = { VoiceService.send(this@MainActivity, VoiceService.ACTION_CANCEL) },
                    onOpenPermissions = { nav.navigate(SettingsNavigation.Permissions) },
                    onOpenBackend = { nav.navigate(SettingsNavigation.Backend) },
                    onOpenWake = { nav.navigate(SettingsNavigation.Wake) },
                    onOpenRecognition = { nav.navigate(SettingsNavigation.Recognition) },
                    onOpenSpeech = { nav.navigate(SettingsNavigation.Speech) },
                )
            }
            composable<ActivityRoute> { ActivityScreen(onBack = nav::navigateUp, onOpenScheduled = { nav.navigate(ScheduledRoute) }) }
            composable<ScheduledRoute> { ScheduledScreen(onBack = nav::navigateUp) }
            settingsGraph(nav)
        }
        val confirmation by graph.confirmations.pending.collectAsStateWithLifecycle()
        ConfirmationDialog(confirmation, graph.confirmations::answer)
    }

    companion object {
        @Volatile private var started = 0
        val visible: Boolean get() = started > 0
        @Volatile var chatOnScreen = false
    }
}
