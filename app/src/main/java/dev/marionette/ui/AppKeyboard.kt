package dev.marionette.ui

import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputSession
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object AppKeyboard {
    private val _open = MutableStateFlow(false)
    val open: StateFlow<Boolean> = _open.asStateFlow()

    private var shown = false
    private var resumed = false

    fun resumed(value: Boolean) {
        resumed = value
        _open.value = shown && resumed
    }

    private fun shown(value: Boolean) {
        shown = value
        _open.value = shown && resumed
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private val interceptor = object : PlatformTextInputInterceptor {
        override suspend fun interceptStartInputMethod(request: PlatformTextInputMethodRequest, nextHandler: PlatformTextInputSession): Nothing {
            val view = nextHandler.view
            val check = ViewTreeObserver.OnPreDrawListener {
                shown(ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true)
                true
            }
            view.viewTreeObserver.addOnPreDrawListener(check)
            try {
                nextHandler.startInputMethod(request)
            } finally {
                view.viewTreeObserver.removeOnPreDrawListener(check)
                shown(false)
            }
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Composable
    fun Track(content: @Composable () -> Unit) = InterceptPlatformTextInput(interceptor, content)
}
