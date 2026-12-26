package dev.marionette.ui.components

import android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.flow.drop

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSheet(onDismiss: () -> Unit, typing: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    val asksForKeyboard by rememberUpdatedState(typing)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        contentWindowInsets = { WindowInsets.navigationBars.only(WindowInsetsSides.Bottom) },
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        remember(window, typing) {
            if (typing) window?.clearFlags(FLAG_ALT_FOCUSABLE_IM) else window?.addFlags(FLAG_ALT_FOCUSABLE_IM)
        }
        val sheetKeyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) {
            snapshotFlow { asksForKeyboard }.drop(1).collect {
                keyboard?.hide()
                sheetKeyboard?.hide()
            }
        }
        content()
    }
}
