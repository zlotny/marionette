package dev.marionette.ui.home

import androidx.compose.foundation.layout.Box
import dev.marionette.ui.withTap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import dev.marionette.R
import dev.marionette.agent.Chat
import dev.marionette.ui.components.TextDialog

private enum class ChatDialog { RENAME, CLEAR, DELETE }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ChatMenu(chat: Chat, hasTurns: Boolean, actions: ChatActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf<ChatDialog?>(null) }
    val haptics = LocalHapticFeedback.current
    Box {
        IconButton(onClick = withTap { open = true }, shapes = IconButtonDefaults.shapes()) {
            Icon(Icons.Rounded.MoreVert, stringResource(R.string.chat_options))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun entry(label: Int, icon: ImageVector, action: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(label)) },
                leadingIcon = { Icon(icon, null) },
                onClick = withTap {
                    open = false
                    action()
                },
            )
            if (chat.pinned) {
                entry(R.string.chat_unpin, Icons.Rounded.StarOutline) { actions.onPin(chat.id, false) }
            } else {
                entry(R.string.chat_pin, Icons.Rounded.Star) { actions.onPin(chat.id, true) }
            }
            entry(R.string.chat_rename, Icons.Rounded.DriveFileRenameOutline) { dialog = ChatDialog.RENAME }
            if (hasTurns) entry(R.string.chat_clear, Icons.Rounded.CleaningServices) { dialog = ChatDialog.CLEAR }
            entry(R.string.chat_archive, Icons.Rounded.Archive) { actions.onArchive(chat.id, true) }
            entry(R.string.action_delete, Icons.Rounded.Delete) { dialog = ChatDialog.DELETE }
        }
    }
    when (dialog) {
        ChatDialog.RENAME -> TextDialog(
            title = stringResource(R.string.chat_rename),
            initial = chat.title,
            label = stringResource(R.string.chat_title_label),
            capitalization = KeyboardCapitalization.Sentences,
            onDismiss = { dialog = null },
            onSave = {
                actions.onRename(chat.id, it)
                dialog = null
            },
        )
        ChatDialog.CLEAR -> Confirm(
            title = stringResource(R.string.chat_clear_title),
            body = stringResource(R.string.chat_clear_body),
            confirm = stringResource(R.string.chat_clear_confirm),
            onDismiss = { dialog = null },
            onConfirm = {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                actions.onClear(chat.id)
                dialog = null
            },
        )
        ChatDialog.DELETE -> Confirm(
            title = stringResource(R.string.chat_delete_title),
            body = stringResource(R.string.chat_delete_body, chat.title),
            confirm = stringResource(R.string.action_delete),
            onDismiss = { dialog = null },
            onConfirm = {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                actions.onDelete(chat.id)
                dialog = null
            },
        )
        null -> Unit
    }
}

@Composable
private fun Confirm(title: String, body: String, confirm: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
