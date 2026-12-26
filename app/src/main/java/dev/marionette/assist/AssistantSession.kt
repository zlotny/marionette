package dev.marionette.assist

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.service.voice.VoiceInteractionSession
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.marionette.MarionetteApp
import dev.marionette.core.Logger
import dev.marionette.core.SelfEvents
import dev.marionette.launch.Launcher
import dev.marionette.launch.UnlockTrampolineActivity
import dev.marionette.screen.MarionetteAccessibilityService
import dev.marionette.ui.MainActivity
import dev.marionette.ui.assist.OverlayScreen
import dev.marionette.ui.assist.AssistOverlay
import dev.marionette.ui.theme.MarionetteTheme
import dev.marionette.voice.TriggerSource
import dev.marionette.voice.VoiceBus
import dev.marionette.voice.VoiceService
import dev.marionette.voice.idle
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AssistantSession(context: Context) : VoiceInteractionSession(context), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    private var sinceTurnId by mutableLongStateOf(0L)
    private var followUp by mutableStateOf(false)
    private var showCount by mutableLongStateOf(0L)
    private val power = context.getSystemService(PowerManager::class.java)
    private val windows = context.getSystemService(WindowManager::class.java)
    private var screenWatched = false
    private var screenWasOn = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> {
                    screenWasOn = true
                    turnScreenOn(false)
                }
                Intent.ACTION_SCREEN_OFF -> onScreenOff()
            }
        }
    }

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    @Suppress("DEPRECATION")
    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
        window?.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION or WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            navigationBarColor = Color.TRANSPARENT
            statusBarColor = Color.TRANSPARENT
            isNavigationBarContrastEnforced = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) attributes = attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        }
    }

    override fun onCreateContentView(): View = ComposeView(context).apply {
        setViewTreeLifecycleOwner(this@AssistantSession)
        setViewTreeSavedStateRegistryOwner(this@AssistantSession)
        setViewTreeViewModelStoreOwner(this@AssistantSession)
        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this@AssistantSession)
            decor.setViewTreeSavedStateRegistryOwner(this@AssistantSession)
            decor.setViewTreeViewModelStoreOwner(this@AssistantSession)
        }
        setContent {
            MarionetteTheme {
                key(showCount) {
                    AssistOverlay(sinceTurnId = sinceTurnId, onCancelTurn = { cancelTurn() }, onDismiss = ::hide, followUp = followUp)
                }
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        MarionetteAccessibilityService.keyFilter?.invoke(event) == true || super.onKeyDown(keyCode, event)

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (args?.getBoolean(Launcher.EXTRA_LAUNCH) == true) {
            runCatching { startAssistantActivity(Intent(context, UnlockTrampolineActivity::class.java)) }
                .onFailure { Logger.w("startAssistantActivity failed", it) }
            hide()
            return
        }
        val graph = MarionetteApp.graph
        if (!graph.settings.current.onboarded || !hasMic()) {
            runCatching { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            hide()
            return
        }
        val attach = args?.getBoolean(EXTRA_ATTACH) == true
        turnScreenOn(args?.getBoolean(EXTRA_SCREEN_ON) == true && !power.isInteractive)
        sinceTurnId = graph.conversation.turns.value.lastOrNull()?.id ?: 0L
        followUp = args?.getBoolean(EXTRA_FOLLOW_UP) == true
        showCount++
        Logger.ux("overlay_show", if (followUp) "follow_up" else if (attach) "attach" else "assist")
        registry.currentState = Lifecycle.State.RESUMED
        shown = this
        covering.value = true
        watchScreen(true)
        if (!attach) talk()
    }

    override fun onHide() {
        Logger.ux("overlay_hide")
        release()
        val screenTurnedOff = screenWasOn && !power.isInteractive
        watchScreen(false)
        if (screenTurnedOff && busy() && OverlayScreen.heldOn && !SelfEvents.ownScreenOff()) cancelTurn()
        if (registry.currentState.isAtLeast(Lifecycle.State.STARTED)) registry.currentState = Lifecycle.State.CREATED
        super.onHide()
    }

    override fun onDestroy() {
        release()
        watchScreen(false)
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        super.onDestroy()
    }

    private fun release() {
        if (shown !== this) return
        shown = null
        covering.value = false
    }

    private fun watchScreen(on: Boolean) {
        if (on == screenWatched) return
        screenWatched = on
        if (on) {
            screenWasOn = power.isInteractive
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(context, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        } else {
            runCatching { context.unregisterReceiver(screenReceiver) }
        }
    }

    private fun onScreenOff() {
        val wasOn = screenWasOn
        screenWasOn = false
        if (!wasOn || SelfEvents.ownScreenOff()) return
        Logger.i("Screen turned off while the overlay showed")
        if (busy() && OverlayScreen.heldOn) cancel() else hide()
    }

    @Suppress("DEPRECATION")
    private fun turnScreenOn(on: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        if (on) SelfEvents.screenOn()
        window?.window?.apply { if (on) addFlags(flag) else clearFlags(flag) }
    }

    private fun busy(): Boolean = !VoiceBus.status.value.phase.idle || MarionetteApp.graph.confirmations.pending.value != null

    private fun cancel() {
        cancelTurn()
        hide()
    }

    private fun cancelTurn() = VoiceService.send(context, VoiceService.ACTION_CANCEL)

    private fun talk() = VoiceService.send(context, VoiceService.ACTION_TALK, TriggerSource.ASSIST)

    private fun hasMic() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val EXTRA_ATTACH = "dev.marionette.ATTACH"
        const val EXTRA_SCREEN_ON = "dev.marionette.SCREEN_ON"
        const val EXTRA_FOLLOW_UP = "dev.marionette.FOLLOW_UP"

        @Volatile
        private var shown: AssistantSession? = null

        private const val SHOW_WITHIN_MILLIS = 2_000L
        private val covering = MutableStateFlow(false)
        val covers: StateFlow<Boolean> = covering.asStateFlow()

        val isShown: Boolean get() = shown != null

        fun expect() {
            covering.value = true
            Handler(Looper.getMainLooper()).postDelayed({ if (!isShown) covering.value = false }, SHOW_WITHIN_MILLIS)
        }

        fun hideShown(): Boolean {
            val session = shown ?: return false
            Handler(Looper.getMainLooper()).post { session.hide() }
            return true
        }
    }
}
