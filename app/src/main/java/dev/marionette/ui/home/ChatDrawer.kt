package dev.marionette.ui.home

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.marionette.MarionetteApp
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.ui.platform.LocalContext
import dev.marionette.ui.withTap
import android.text.format.DateUtils
import androidx.compose.material.icons.rounded.History
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.key
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.animateBounds
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedContent
import androidx.compose.ui.unit.Dp
import androidx.compose.animation.scaleOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import dev.marionette.settings.TextSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.marionette.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import dev.marionette.agent.Chat
import dev.marionette.ui.components.TextDialog
import java.util.Calendar

class ChatActions(
    val onNew: () -> Unit,
    val onOpen: (String) -> Unit,
    val onRename: (String, String) -> Unit,
    val onArchive: (String, Boolean) -> Unit,
    val onDelete: (String) -> Unit,
    val onDeleteArchived: () -> Unit,
    val onPin: (String, Boolean) -> Unit = { _, _ -> },
    val onClear: (String) -> Unit = {},
    val onActivity: () -> Unit = {},
    val onSettings: () -> Unit = {},
)

data class DrawerStyle(val actionsBottom: Boolean = true, val textSize: TextSize = TextSize.SMALL, val preview: Boolean = true)

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun ChatDrawer(chats: List<Chat>, currentId: String, actions: ChatActions, voiceFirst: Boolean = false, onSwap: () -> Unit = {}, style: DrawerStyle = DrawerStyle(), collapsed: Set<String> = emptySet(), onToggle: (String) -> Unit = {}) {
    var query by rememberSaveable { mutableStateOf("") }
    var archived by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Chat?>(null) }
    var deleting by remember { mutableStateOf<Chat?>(null) }
    var deletingArchived by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val archivedCount = chats.count { it.archived }
    val visible = remember(chats, archived, query) { chats.filter { it.archived == archived && it.matches(query.trim()) } }
    val (pinned, unpinned) = remember(visible, archived) { if (archived) emptyList<Chat>() to visible else visible.partition { it.pinned } }
    val (voiceChats, textChats) = remember(unpinned) { unpinned.partition { it.voice } }
    val groups = listOf(ChatKind.TEXT to textChats, ChatKind.VOICE to voiceChats).let { if (voiceFirst) it.reversed() else it }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        SearchBox(query, onQuery = { query = it }, Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp))
        AnimatedVisibility(!style.actionsBottom, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
          Column {
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.chats_new)) },
                icon = { Icon(Icons.Rounded.AddComment, null) },
                selected = false,
                onClick = withTap(action = actions.onNew),
            )
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.activity_title)) },
                icon = { Icon(Icons.Rounded.History, null) },
                selected = false,
                onClick = withTap(action = actions.onActivity),
            )
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.settings_title)) },
                icon = { Icon(Icons.Rounded.Settings, null) },
                selected = false,
                onClick = withTap(action = actions.onSettings),
            )
          }
        }
        AnimatedVisibility(archivedCount > 0 || archived) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = archived,
                    onClick = withTap { archived = !archived },
                    label = { Text(stringResource(R.string.chats_archived_count, archivedCount)) },
                    leadingIcon = { Icon(Icons.Rounded.Archive, null) },
                )
                AnimatedVisibility(archived && archivedCount > 0, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                    TextButton(onClick = withTap { deletingArchived = true }) { Text(stringResource(R.string.chats_delete_archived)) }
                }
            }
        }
        AnimatedVisibility(visible.isEmpty(), enter = fadeIn(), exit = fadeOut()) {
            val empty = when {
                query.isNotBlank() -> Icons.Rounded.Search to R.string.chats_no_results
                archived -> Icons.Rounded.Archive to R.string.chats_none_archived
                else -> Icons.Rounded.ChatBubbleOutline to R.string.chats_empty
            }
            AnimatedContent(empty, transitionSpec = { (fadeIn() + scaleIn(initialScale = 0.9f)) togetherWith fadeOut() }, label = "empty") { (icon, text) ->
            Column(Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.size(12.dp))
                Text(
                    stringResource(text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            }
        }
        val shown = buildList {
            if (pinned.isNotEmpty()) add(ChatKind.FAVORITE to pinned.sortedByDescending { it.updated })
            if (unpinned.isNotEmpty()) addAll(groups)
        }
        val openKinds = shown.filter { it.first.name !in collapsed }.map { it.first }
        val openLists = openKinds.count { it != ChatKind.FAVORITE }
        val firstGroup = groups.first().first
        val spatial = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
        val rest by animateFloatAsState(if (openLists == 0 && shown.isNotEmpty()) 1f else 0f, spatial, label = "rest")
        val sectionMotion = MaterialTheme.motionScheme.slowSpatialSpec<Rect>()
        val swapTurn by animateFloatAsState(if (voiceFirst) 180f else 0f, MaterialTheme.motionScheme.slowSpatialSpec(), label = "swap")
        Box(Modifier.weight(1f).fillMaxWidth()) {
        LookaheadScope {
        Column(Modifier.fillMaxSize()) {
        shown.forEach { (kind, items) -> key(kind) {
            val expanded = kind.name !in collapsed
            val weight by animateFloatAsState(if (expanded) 1f else 0f, spatial, label = "section")
            val grows = kind != ChatKind.FAVORITE && weight > MIN_WEIGHT
            Column(
                Modifier
                    .then(if (grows) Modifier.weight(weight) else Modifier)
                    .fillMaxWidth()
                    .animateBounds(this@LookaheadScope, boundsTransform = { _, _ -> sectionMotion }),
            ) {
            KindHeader(kind, items.size, expanded = expanded, onToggle = { onToggle(kind.name) }, swap = if (kind == firstGroup) onSwap else null, swapTurn = swapTurn)
            if (kind == ChatKind.FAVORITE) {
                AnimatedVisibility(
                    expanded,
                    enter = expandVertically(MaterialTheme.motionScheme.slowSpatialSpec()) + fadeIn(MaterialTheme.motionScheme.slowEffectsSpec()),
                    exit = shrinkVertically(MaterialTheme.motionScheme.slowSpatialSpec()) + fadeOut(MaterialTheme.motionScheme.defaultEffectsSpec()),
                ) {
                    LazyColumn(Modifier.heightIn(max = if (openLists > 0) FAVORITES_MAX_HEIGHT else Dp.Infinity)) {
                        items(items, key = { "pin-" + it.id }, contentType = { "chat" }) { chat ->
                            ChatItem(
                                modifier = Modifier.animateItem(),
                                style = style,
                                chat = chat,
                                selected = chat.id == currentId,
                                kind = if (chat.voice) ChatKind.VOICE else ChatKind.TEXT,
                                onOpen = { actions.onOpen(chat.id) },
                                onPin = { actions.onPin(chat.id, false) },
                                onRename = { renaming = chat },
                                onArchive = { actions.onArchive(chat.id, !chat.archived) },
                                onDelete = { deleting = chat },
                            )
                        }
                    }
                }
            } else if (grows) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clipToBounds()
                        .graphicsLayer { alpha = weight.coerceIn(0f, 1f) },
                ) {
                    Crossfade(items.isEmpty(), label = "sectionEmpty") { empty ->
                    when {
                        empty -> Text(
                            stringResource(kind.empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp),
                        )
                        else -> {
                            val state = rememberLazyListState()
                            val newest = items.maxOfOrNull { it.updated }
                            val sections = remember(items) { sectionsOf(items) }
                            LaunchedEffect(newest) { state.scrollToItem(0) }
                            LazyColumn(Modifier.fillMaxSize(), state = state) {
                                sections.forEach { (section, list) ->
                                    item(key = "section-$section", contentType = "section") {
                                        Text(
                                            stringResource(section.label),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.animateItem().padding(start = 16.dp, top = 8.dp, bottom = 4.dp).semantics { heading() },
                                        )
                                    }
                                    items(list, key = { it.id }, contentType = { "chat" }) { chat ->
                                        ChatItem(
                                            modifier = Modifier.animateItem(),
                                            style = style,
                                            chat = chat,
                                            selected = chat.id == currentId,
                                            onOpen = { actions.onOpen(chat.id) },
                                            onPin = { actions.onPin(chat.id, true) },
                                            onRename = { renaming = chat },
                                            onArchive = { actions.onArchive(chat.id, !chat.archived) },
                                            onDelete = { deleting = chat },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
            }
        } }
        if (shown.isEmpty() || rest > MIN_WEIGHT) Spacer(Modifier.weight(if (shown.isEmpty()) 1f else rest))
        }
        }
        }
        if (style.actionsBottom) {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = withTap(action = actions.onSettings),
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.heightIn(min = 56.dp),
                ) {
                    Icon(Icons.Rounded.Settings, null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_title))
                }
                Spacer(Modifier.weight(1f))
                ExtendedFloatingActionButton(
                    onClick = withTap(action = actions.onNew),
                    icon = { Icon(Icons.Rounded.Add, null) },
                    text = { Text(stringResource(R.string.chats_new)) },
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
                )
            }
        }
    }
    }

    renaming?.let { chat ->
        TextDialog(
            title = stringResource(R.string.chat_rename),
            initial = chat.title,
            label = stringResource(R.string.chat_title_label),
            capitalization = KeyboardCapitalization.Sentences,
            onDismiss = { renaming = null },
            onSave = {
                actions.onRename(chat.id, it)
                renaming = null
            },
        )
    }
    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.chat_delete_title)) },
            text = { Text(stringResource(R.string.chat_delete_body, chat.title)) },
            confirmButton = {
                TextButton(onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    actions.onDelete(chat.id)
                    deleting = null
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (deletingArchived) {
        AlertDialog(
            onDismissRequest = { deletingArchived = false },
            title = { Text(stringResource(R.string.chats_delete_archived_title)) },
            text = { Text(pluralStringResource(R.plurals.chats_delete_archived_body, archivedCount, archivedCount)) },
            confirmButton = {
                TextButton(onClick = {
                    actions.onDeleteArchived()
                    deletingArchived = false
                    archived = false
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { deletingArchived = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun SearchBox(query: String, onQuery: (String) -> Unit, modifier: Modifier) {
    var searching by rememberSaveable { mutableStateOf(false) }
    Crossfade(searching || query.isNotEmpty(), modifier, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "search") { open ->
        if (open) SearchField(query, onQuery, onClose = { searching = false }) else SearchPill(onOpen = { searching = true })
    }
}

@Composable
private fun SearchPill(onOpen: () -> Unit) {
    Surface(onClick = withTap(action = onOpen), shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(16.dp))
            Text(stringResource(R.string.chats_search), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TextField(
        value = query,
        onValueChange = onQuery,
        placeholder = { Text(stringResource(R.string.chats_search)) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            IconButton(onClick = withTap {
                onQuery("")
                onClose()
            }) { Icon(Icons.Rounded.Close, stringResource(R.string.action_clear)) }
        },
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        colors = TextFieldDefaults.colors(
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
    )
}

@Composable
private fun MenuAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(
        onClick = withTap(action = onClick),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = 3.dp,
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp))
            Spacer(Modifier.size(10.dp))
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ChatItem(chat: Chat, selected: Boolean, onOpen: () -> Unit, onPin: () -> Unit, onRename: () -> Unit, onArchive: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier, style: DrawerStyle = DrawerStyle(), kind: ChatKind? = null) {
    var menu by remember { mutableStateOf(false) }
    val pinLabel = stringResource(if (chat.pinned) R.string.chat_unpin else R.string.chat_pin)
    val renameLabel = stringResource(R.string.chat_rename)
    val archiveLabel = stringResource(if (chat.archived) R.string.chat_unarchive else R.string.chat_archive)
    val deleteLabel = stringResource(R.string.action_delete)
    val titleStyle = when (style.textSize) {
        TextSize.SMALL -> MaterialTheme.typography.bodyMedium
        TextSize.NORMAL -> MaterialTheme.typography.bodyLarge
        TextSize.LARGE -> MaterialTheme.typography.titleMedium
    }
    val detailStyle = when (style.textSize) {
        TextSize.SMALL -> MaterialTheme.typography.labelSmall
        TextSize.NORMAL -> MaterialTheme.typography.bodySmall
        TextSize.LARGE -> MaterialTheme.typography.bodyMedium
    }
    Surface(
        onClick = withTap(action = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = animateColorAsState(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "selected").value,
        modifier = modifier.fillMaxWidth().semantics {
            customActions = listOf(
                CustomAccessibilityAction(pinLabel) { onPin(); true },
                CustomAccessibilityAction(renameLabel) { onRename(); true },
                CustomAccessibilityAction(archiveLabel) { onArchive(); true },
                CustomAccessibilityAction(deleteLabel) { onDelete(); true },
            )
        },
    ) {
        Row(Modifier.padding(start = 16.dp, end = 0.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = if (style.textSize == TextSize.SMALL) 8.dp else 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    kind?.let {
                        Icon(it.icon, stringResource(it.label), Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.size(6.dp))
                    }
                    Text(
                        chat.title.ifBlank { stringResource(R.string.chats_new) },
                        style = titleStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val context = LocalContext.current
                val time = DateUtils.formatDateTime(context, chat.updated, if (DateUtils.isToday(chat.updated)) DateUtils.FORMAT_SHOW_TIME else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
                val preview = if (style.preview) chat.turns.lastOrNull { it.reply.isNotBlank() }?.reply?.lineSequence()?.firstOrNull()?.trim().orEmpty() else ""
                Text(
                    listOf(time, preview).filter { it.isNotBlank() }.joinToString(" · "),
                    style = detailStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val working by remember(chat.id) { MarionetteApp.graph.agent.busyChats.map { chat.id in it }.distinctUntilChanged() }.collectAsStateWithLifecycle(chat.id in MarionetteApp.graph.agent.busyChats.value)
            val workingLabel = stringResource(R.string.chat_working)
            val unreadLabel = stringResource(R.string.chat_unread)
            AnimatedContent(if (working) 2 else if (chat.unread && !selected) 1 else 0, label = "state") { state ->
                when (state) {
                    2 -> Box(Modifier.padding(start = 8.dp).semantics { contentDescription = workingLabel }) { WorkingRing() }
                    1 -> Box(Modifier.padding(start = 8.dp).size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape).semantics { contentDescription = unreadLabel })
                }
            }
            Box {
                IconButton(onClick = withTap { menu = true }, modifier = Modifier.size(40.dp)) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.chat_options)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (!chat.archived) {
                        DropdownMenuItem(
                            text = { Text(pinLabel) },
                            leadingIcon = { Icon(if (chat.pinned) Icons.Rounded.StarOutline else Icons.Rounded.Star, null) },
                            onClick = withTap {
                                menu = false
                                onPin()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_rename)) },
                        leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
                        onClick = withTap {
                            menu = false
                            onRename()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(if (chat.archived) R.string.chat_unarchive else R.string.chat_archive)) },
                        leadingIcon = { Icon(if (chat.archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive, null) },
                        onClick = withTap {
                            menu = false
                            onArchive()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_delete)) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                        onClick = withTap {
                            menu = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

private val FAVORITES_MAX_HEIGHT = 240.dp
private const val MIN_WEIGHT = 0.002f

private enum class ChatKind(val label: Int, val empty: Int, val icon: androidx.compose.ui.graphics.vector.ImageVector) {
    FAVORITE(R.string.chats_favorites, R.string.chats_favorites, Icons.Rounded.Star),
    TEXT(R.string.chats_typed, R.string.chats_typed_empty, Icons.Rounded.Keyboard),
    VOICE(R.string.chats_voice, R.string.chats_voice_empty, Icons.Rounded.Mic),
}

@Composable
private fun KindHeader(kind: ChatKind, count: Int, expanded: Boolean, onToggle: () -> Unit, swap: (() -> Unit)?, swapTurn: Float = 0f) {
    val label = stringResource(kind.label)
    val haptics = LocalHapticFeedback.current
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val turn by animateFloatAsState(if (expanded) 0f else -180f, spatial, label = "chevron")
    val tint by animateColorAsState(
        if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "header",
    )
    val fill by animateColorAsState(
        if (expanded) Color.Transparent else MaterialTheme.colorScheme.surfaceContainerHigh,
        MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "fill",
    )
    val clickLabel = stringResource(if (expanded) R.string.chats_collapse else R.string.chats_expand, label)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = fill,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClickLabel = clickLabel) {
                haptics.performHapticFeedback(if (expanded) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                onToggle()
            }
            .semantics { heading() },
    ) {
        Row(Modifier.padding(start = 16.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(kind.icon, null, Modifier.size(18.dp), tint = tint)
            Spacer(Modifier.size(8.dp))
            Text(label, style = MaterialTheme.typography.labelLarge, color = tint)
            if (count > 0) {
                Spacer(Modifier.size(8.dp))
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    AnimatedContent(count, transitionSpec = { (slideInVertically { -it } + fadeIn()) togetherWith (slideOutVertically { it } + fadeOut()) }, label = "count") { shownCount ->
                    Text(
                        "$shownCount",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(swap != null, enter = fadeIn() + scaleIn(), exit = fadeOut() + scaleOut()) {
                IconButton(onClick = withTap { swap?.invoke() }) { Icon(Icons.Rounded.SwapVert, stringResource(R.string.chats_swap), Modifier.graphicsLayer { rotationZ = swapTurn }) }
            }
            Icon(
                Icons.Rounded.ExpandLess,
                null,
                Modifier.padding(horizontal = 12.dp).size(22.dp).graphicsLayer { rotationZ = turn },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private enum class ChatSection(val label: Int) {
    TODAY(R.string.chats_today),
    WEEK(R.string.chats_week),
    OLDER(R.string.chats_older),
}

private fun sectionsOf(chats: List<Chat>): List<Pair<ChatSection, List<Chat>>> {
    val today = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val week = today - 6 * 24 * 60 * 60 * 1000L
    return chats.groupBy {
        when {
            it.updated >= today -> ChatSection.TODAY
            it.updated >= week -> ChatSection.WEEK
            else -> ChatSection.OLDER
        }
    }.toSortedMap().map { (section, list) -> section to list.sortedByDescending { it.updated } }
}
