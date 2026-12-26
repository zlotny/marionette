package dev.marionette.ui.home

import androidx.lifecycle.lifecycleScope
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.animation.Crossfade
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import dev.marionette.ui.MainActivity
import dev.marionette.ui.components.WritingReveal
import dev.marionette.agent.StepStatus
import androidx.compose.material.icons.rounded.AttachFile
import dev.marionette.ui.withTap
import androidx.compose.material.icons.rounded.Add
import dev.marionette.agent.Attachments
import dev.marionette.MarionetteApp
import dev.marionette.assist.AssistantSession
import dev.marionette.ui.OpenTarget
import dev.marionette.ui.AppRequests
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.marionette.R
import dev.marionette.agent.WaitCause
import android.os.SystemClock
import dev.marionette.access.Access
import dev.marionette.agent.Chat
import dev.marionette.settings.AppSettings
import dev.marionette.agent.ToolStep
import dev.marionette.agent.Turn
import dev.marionette.agent.StopReason
import dev.marionette.agent.TurnStatus
import dev.marionette.tools.Attachment
import dev.marionette.tools.ShowInChatTool
import dev.marionette.ui.Haptic
import dev.marionette.ui.rememberAppHaptics
import dev.marionette.tools.AskChoiceTool
import dev.marionette.tools.SuggestRepliesTool
import dev.marionette.tools.CARD_TOOLS
import dev.marionette.tools.Question
import dev.marionette.tools.Suggestions
import dev.marionette.ui.access.rememberAccessState
import dev.marionette.ui.access.presentation
import dev.marionette.ui.agentName
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import dev.marionette.agent.TurnSource
import dev.marionette.ui.settings.updateSettings
import dev.marionette.ui.assist.label
import dev.marionette.ui.components.ListeningGlow
import dev.marionette.ui.components.TranscriptText
import dev.marionette.ui.components.Waveform
import dev.marionette.ui.theme.scaled
import dev.marionette.ui.theme.Space
import dev.marionette.voice.VoiceBus
import dev.marionette.voice.VoicePhase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit,
    onOpenActivity: () -> Unit,
    onTalk: () -> Unit,
    onCancelVoice: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenBackend: () -> Unit,
    onOpenWake: () -> Unit,
    onOpenRecognition: () -> Unit,
    onOpenSpeech: () -> Unit,
    viewModel: HomeViewModel = viewModel(),
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val access = rememberAccessState()
    val missingAccess = remember(access.stamp, settings) { Access.relevant(context, settings).filter { it.essential && !access.isGranted(it) } }
    val missingEssential = missingAccess.isNotEmpty()
    val hasTurns by remember { viewModel.turns.map { it.isNotEmpty() }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember { viewModel.turns.value.isNotEmpty() })
    val busy by viewModel.busyHere.collectAsStateWithLifecycle()
    val voice by remember { VoiceBus.status.map { it.copy(partial = "") }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember { VoiceBus.status.value.copy(partial = "") })
    val covered by AssistantSession.covers.collectAsStateWithLifecycle()
    val voiceActive = !covered && (voice.phase == VoicePhase.LISTENING || voice.phase == VoicePhase.TRANSCRIBING)
    val health by viewModel.health.collectAsStateWithLifecycle()
    val issue = rememberIssue(health, voice, settings)
    var showIssue by rememberSaveable { mutableStateOf(false) }
    var showModels by rememberSaveable { mutableStateOf(false) }
    val agentModels by viewModel.picker.agentModels.collectAsStateWithLifecycle()
    LaunchedEffect(settings.liveProgress, settings.baseUrl, settings.model) { viewModel.picker.refreshAgent() }
    val haptics = LocalHapticFeedback.current
    LifecycleResumeEffect(Unit) {
        MainActivity.chatOnScreen = true
        onPauseOrDispose { MainActivity.chatOnScreen = false }
    }
    LifecycleResumeEffect(Unit) {
        val photos = lifecycleScope.launch { preloadRecentPhotos(context) }
        viewModel.checkHealth()
        viewModel.picker.refreshAgent()
        onPauseOrDispose { photos.cancel() }
    }

    val chats by viewModel.chats.collectAsStateWithLifecycle()
    val chat by remember { viewModel.chat.map { it.copy(turns = emptyList()) }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember { viewModel.chat.value.copy(turns = emptyList()) })
    val modelTitle = modelSubtitle(settings, viewModel.picker.choice(settings, chat), viewModel.picker.agentModels(settings, agentModels))
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(drawer.targetValue) {
        if (drawer.targetValue == DrawerValue.Open) {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
    val scope = rememberCoroutineScope()
    val actions = remember(viewModel) {
        val closeDrawerThen: (() -> Unit) -> Unit = { action ->
            action()
            scope.launch { drawer.close() }
        }
        ChatActions(
            onNew = { closeDrawerThen(viewModel::newConversation) },
            onOpen = { id -> closeDrawerThen { viewModel.chatActions.onOpen(id) } },
            onRename = viewModel.chatActions.onRename,
            onArchive = viewModel.chatActions.onArchive,
            onDelete = viewModel.chatActions.onDelete,
            onDeleteArchived = viewModel.chatActions.onDeleteArchived,
            onPin = viewModel.chatActions.onPin,
            onClear = viewModel.chatActions.onClear,
            onActivity = { closeDrawerThen(onOpenActivity) },
            onSettings = { closeDrawerThen(onOpenSettings) },
        )
    }
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val motionScheme = MaterialTheme.motionScheme

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                ChatDrawer(chats = chats, currentId = chat.id, actions = actions, voiceFirst = settings.voiceChatsFirst, onSwap = { updateSettings { it.copy(voiceChatsFirst = !it.voiceChatsFirst) } }, style = DrawerStyle(settings.drawerActionsBottom, settings.chatListText, settings.chatListPreview),
                    collapsed = settings.collapsedChatSections,
                    onToggle = { kind -> updateSettings { it.copy(collapsedChatSections = if (kind in it.collapsedChatSections) it.collapsedChatSections - kind else it.collapsedChatSections + kind) } },
                )
            }
        },
    ) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            val sky by rememberSky(shown = !hasTurns)
            var shownSky by remember { mutableStateOf(sky) }
            if (sky != null) shownSky = sky
            AnimatedVisibility(!hasTurns && sky != null, enter = fadeIn(motionScheme.slowEffectsSpec()), exit = fadeOut(motionScheme.defaultEffectsSpec()) + slideOutVertically(motionScheme.defaultSpatialSpec()) { -it / 14 }) {
                shownSky?.let { DaySky(it, active = voice.phase != VoicePhase.OFF && voice.phase != VoicePhase.PAUSED, Modifier.fillMaxSize()) }
            }
            ListeningGlow(
                visible = !covered && voice.phase == VoicePhase.LISTENING,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
            Scaffold(
                containerColor = Color.Transparent,
                modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                topBar = {
                    TopAppBar(
                        scrollBehavior = scrollBehavior,
                        navigationIcon = {
                            IconButton(onClick = withTap { scope.launch { drawer.open() } }, shapes = IconButtonDefaults.shapes()) {
                                Icon(Icons.Rounded.Menu, stringResource(R.string.chats_open))
                            }
                        },
                        title = {
                            AnimatedVisibility(settings.modelInHeader, enter = fadeIn(), exit = fadeOut()) {
                            val subtitle = modelTitle?.let { if (chat.overrideLost(settings)) stringResource(R.string.home_model_reset, it) else it }
                            Row(
                                Modifier
                                    .clip(MaterialTheme.shapes.medium)
                                    .clickable(onClickLabel = stringResource(R.string.model_sheet_open), role = Role.Button, onClick = withTap { showModels = true })
                                    .padding(horizontal = Space.s, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                AnimatedContent(
                                    subtitle ?: settings.provider.title,
                                    modifier = Modifier.weight(1f, fill = false),
                                    transitionSpec = {
                                        (slideInVertically(motionScheme.fastSpatialSpec()) { it } + fadeIn(motionScheme.fastEffectsSpec())) togetherWith
                                            (slideOutVertically(motionScheme.fastSpatialSpec()) { -it } + fadeOut(motionScheme.fastEffectsSpec()))
                                    },
                                    label = "subtitle",
                                ) { text ->
                                    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(Icons.Rounded.ArrowDropDown, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            }
                        },
                        actions = {
                            var shownIssue by remember { mutableStateOf(issue) }
                            if (issue != null) shownIssue = issue
                            AnimatedVisibility(issue != null, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
                                shownIssue?.let { HealthBadge(it, onClick = withTap { showIssue = true }) }
                            }
                            AnimatedVisibility(hasTurns && settings.newChatInHeader, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                                IconButton(onClick = viewModel::newConversation, shapes = IconButtonDefaults.shapes()) {
                                    Icon(Icons.Rounded.AddComment, stringResource(R.string.home_new_conversation))
                                }
                            }
                            AnimatedVisibility(hasTurns || chat.pinned || chat.session > 0, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                                ChatMenu(chat, hasTurns, actions)
                            }
                            AnimatedVisibility(settings.settingsInHeader || !settings.drawerActionsBottom, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                                IconButton(onClick = withTap(action = onOpenSettings), shapes = IconButtonDefaults.shapes()) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings_title)) }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = if (settings.headerFade) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer,
                        ),
                    )
                },
                bottomBar = {
                    Box(Modifier.imePadding().navigationBarsPadding()) {
                        AnimatedContent(
                            targetState = voiceActive,
                            transitionSpec = { (fadeIn() + slideInVertically { it / 3 }) togetherWith fadeOut() },
                            label = "composer",
                        ) { listening ->
                            if (listening) VoicePanel(onCancelVoice) else Composer(
                                busy, settings.enterSends, settings.hideKeyboardOnSend, viewModel::send, viewModel::stop, onTalk, viewModel::warmUp,
                                modelLabel = if (settings.modelInHeader) null else (modelTitle ?: settings.provider.title).let { if (chat.overrideLost(settings)) stringResource(R.string.home_model_reset, it) else it },
                                modelPinned = chat.overrideProvider != null,
                                onModel = { showModels = true },
                            )
                        }
                    }
                },
            ) { padding ->
                val fade = settings.headerFade
                val top = padding.calculateTopPadding()
                Column(Modifier.padding(start = padding.calculateStartPadding(LocalLayoutDirection.current), end = padding.calculateEndPadding(LocalLayoutDirection.current), bottom = padding.calculateBottomPadding(), top = if (fade) 0.dp else top)) {
                    AnimatedVisibility(fade && missingEssential, enter = expandVertically(motionScheme.defaultSpatialSpec()), exit = shrinkVertically(motionScheme.defaultSpatialSpec())) { Spacer(Modifier.height(top)) }
                    AnimatedVisibility(
                        missingEssential,
                        enter = expandVertically(motionScheme.defaultSpatialSpec()) + fadeIn(),
                        exit = shrinkVertically(motionScheme.defaultSpatialSpec()) + fadeOut(),
                    ) { missingAccess.firstOrNull()?.let { AccessBanner(it, missingAccess.size - 1, onOpenPermissions) } }
                    AnimatedContent(
                        chat.id to hasTurns,
                        modifier = Modifier.weight(1f),
                        transitionSpec = { fadeIn(motionScheme.defaultEffectsSpec()) togetherWith fadeOut(motionScheme.fastEffectsSpec()) },
                        contentKey = { it },
                        label = "home",
                    ) { (_, any) ->
                        if (any) {
                            ChatText(settings.messageText.scale) {
                                Conversation(viewModel, topInset = if (fade && !missingEssential) top else 0.dp, fade = fade, hideKeyboard = settings.hideKeyboardOnSend)
                            }
                        } else {
                            Welcome(chats, chat.id, onOpen = viewModel.chatActions.onOpen, onSuggestion = viewModel::send, modifier = Modifier.padding(top = if (fade && !missingEssential) top else 0.dp))
                        }
                    }
                }
            }
        }
    }

    if (showModels) {
        ModelSheet(
            picker = viewModel.picker,
            settings = settings,
            chat = chat,
            onOpenBackend = {
                showModels = false
                onOpenBackend()
            },
            onDismiss = { showModels = false },
        )
    }
    if (showIssue && issue != null) {
        HealthSheet(
            issue = issue,
            backend = health,
            settings = settings,
            onDismiss = { showIssue = false },
            onRetry = viewModel::checkHealth,
            onOpenBackend = onOpenBackend,
            onOpenWake = onOpenWake,
            onOpenPermissions = onOpenPermissions,
            onOpenRecognition = onOpenRecognition,
            onOpenSpeech = onOpenSpeech,
        )
    }

}

@Composable
private fun AccessBanner(first: Access, more: Int, onReview: () -> Unit) {
    Surface(
        onClick = onReview,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.l, vertical = Space.s),
    ) {
        Row(Modifier.heightIn(min = 56.dp).padding(start = Space.l, end = Space.l, top = Space.s, bottom = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Shield, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.size(Space.m))
            Text(
                if (more > 0) stringResource(R.string.home_banner_missing_more, stringResource(first.presentation.title), more) else stringResource(R.string.home_banner_missing_one, stringResource(first.presentation.title)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.size(Space.m))
            Text(
                stringResource(R.string.home_banner_fix),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
        }
    }
}

private const val PIN_SLACK = 64

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Conversation(viewModel: HomeViewModel, topInset: Dp = 0.dp, fade: Boolean = false, hideKeyboard: Boolean = true) {
    val turns by viewModel.turns.collectAsStateWithLifecycle()
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val motionScheme = MaterialTheme.motionScheme
    val haptics = LocalHapticFeedback.current
    val newestFirst = remember(turns) { turns.asReversed() }
    val lastId = turns.lastOrNull()?.id
    val appHaptics = rememberAppHaptics()
    val lastStatus = turns.lastOrNull()?.status
    var seenStatus by remember { mutableStateOf(lastStatus) }
    LaunchedEffect(lastId, lastStatus) {
        if (seenStatus == TurnStatus.THINKING && lastStatus == TurnStatus.ANSWERED) {
            appHaptics.message(Haptic.RECEIVE)
        }
        if (seenStatus == TurnStatus.THINKING && lastStatus == TurnStatus.FAILED) appHaptics.message(Haptic.ERROR)
        seenStatus = lastStatus
    }
    val dismissKeyboard = rememberKeyboardDismiss()
    val send: (String) -> Unit = { text ->
        appHaptics.message(Haptic.SEND)
        if (hideKeyboard) dismissKeyboard()
        viewModel.send(text)
    }
    val atBottom by remember { derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < 64 } }
    LaunchedEffect(turns.size) { if (turns.isNotEmpty()) state.animateScrollToItem(0) }
    val pin = remember(lastId) { TurnPin(lastStatus == TurnStatus.THINKING || lastStatus == TurnStatus.WAITING) }
    val viewport by remember { derivedStateOf { with(state.layoutInfo) { viewportEndOffset - viewportStartOffset - beforeContentPadding - afterContentPadding } } }
    val unpin = {
        if (pin.on) {
            val over = pin.height - viewport
            pin.on = false
            if (over > 0 && state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset < PIN_SLACK) state.requestScrollToItem(0, over)
        }
    }
    LaunchedEffect(pin) { state.interactionSource.interactions.collect { if (it is DragInteraction.Start) unpin() } }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = state,
            reverseLayout = true,
            modifier = Modifier.widthIn(max = Space.readable).fillMaxSize().then(if (fade) Modifier.fadeTop(topInset, topInset + HEADER_FADE) else Modifier),
            contentPadding = PaddingValues(start = Space.l, end = Space.l, top = Space.s + topInset, bottom = Space.xl),
            verticalArrangement = Arrangement.spacedBy(28.dp, Alignment.Bottom),
        ) {
            items(newestFirst, key = { it.id }, contentType = { "turn" }) { turn ->
                TurnItem(
                    turn,
                    last = turn.id == lastId,
                    modifier = Modifier.animateItem(
                        fadeInSpec = motionScheme.defaultEffectsSpec(),
                        placementSpec = motionScheme.defaultSpatialSpec(),
                        fadeOutSpec = motionScheme.fastEffectsSpec(),
                    ),
                    onSend = send,
                    onCard = viewModel::updateCard,
                    pin = pin.takeIf { turn.id == lastId },
                    viewport = { viewport },
                    onWritten = unpin,
                    onRetry = { viewModel.retry(turn.id) }.takeIf { turn.id == lastId && viewModel.canRetry(turn) },
                    onWithdraw = { viewModel.withdraw(turn.id) },
                )
            }
        }
        AnimatedVisibility(
            !atBottom,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Space.s),
            enter = scaleIn(motionScheme.fastSpatialSpec()) + fadeIn(),
            exit = scaleOut(motionScheme.fastSpatialSpec()) + fadeOut(),
        ) {
            Surface(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    scope.launch { state.animateScrollToItem(0) }
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = 3.dp,
                modifier = Modifier.size(40.dp),
            ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.home_jump_latest)) } }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TurnItem(turn: Turn, last: Boolean, modifier: Modifier = Modifier, onSend: (String) -> Unit = {}, onCard: (Long, String, String) -> Unit = { _, _, _ -> }, pin: TurnPin? = null, viewport: () -> Int = { 0 }, onWritten: () -> Unit = {}, onRetry: (() -> Unit)? = null, onWithdraw: () -> Unit = {}) {
    val live = remember(turn.id) { turn.status == TurnStatus.THINKING || turn.status == TurnStatus.WAITING }
    var written by remember(turn.id) { mutableStateOf(!live) }
    var actions by rememberSaveable(turn.id) { mutableStateOf(false) }
    val answered = turn.status == TurnStatus.ANSWERED
    LaunchedEffect(answered) {
        if (written || !answered) return@LaunchedEffect
        delay(WRITTEN_WAIT_MILLIS)
        written = true
    }
    val settled = answered && (written || turn.reply.isBlank())
    val over = settled || turn.status == TurnStatus.FAILED || turn.status == TurnStatus.CANCELLED
    LaunchedEffect(over, pin) {
        if (!over || pin == null) return@LaunchedEffect
        delay(UNPIN_MILLIS)
        onWritten()
    }
    Column(modifier.fillMaxWidth().then(if (live && pin != null) Modifier.pinned(pin, growing = !settled, viewport) else Modifier), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        if (turn.input.isNotBlank() || turn.attachments.isNotEmpty()) UserBubble(turn)
        Column(Modifier.fillMaxWidth()) {
            WorkLog(turn, live)
            val replying = turn.reply.isNotEmpty() && turn.status != TurnStatus.FAILED
            val busyTool = turn.steps.any { it is ToolStep && it.status == StepStatus.RUNNING && it.logged }
            var quiet by remember(turn.id) { mutableStateOf(false) }
            LaunchedEffect(turn.reply, turn.status) {
                quiet = false
                if (turn.status != TurnStatus.THINKING) return@LaunchedEffect
                delay(QUIET_REPLY_MILLIS)
                quiet = true
            }
            val wait by remember(turn.id, turn.status) { MarionetteApp.graph.agent.waitOf(turn.id) }.collectAsStateWithLifecycle()
            val reconnecting = wait?.cause == WaitCause.RECONNECTING
            Fold(turn.status == TurnStatus.THINKING && (!busyTool || reconnecting) && !replying) { ThinkingRow(turn.id, turn.steps.size to turn.reply.length) }
            if (replying) {
                WritingReveal(
                    animate = live,
                    onCaughtUp = { written = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Space.xs)
                        .then(if (last) Modifier else Modifier.clickable(remember { MutableInteractionSource() }, null, onClickLabel = stringResource(R.string.reply_actions)) { actions = !actions })
                        .then(if (answered) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
                ) {
                    if (turn.source != TurnSource.VOICE) ChatMarkdown(turn.reply, Modifier.fillMaxWidth())
                    else Text(turn.reply, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth())
                }
            }
            Fold(turn.status == TurnStatus.THINKING && !busyTool && replying && quiet) { ThinkingRow(turn.id, turn.steps.size to turn.reply.length) }
            if (turn.status == TurnStatus.FAILED) Appear(live) { FailedReply(turn, onRetry) }
            var waiting by remember(turn.id) { mutableStateOf(turn) }
            if (turn.status == TurnStatus.WAITING) waiting = turn
            Fold(turn.status == TurnStatus.WAITING) { WaitingRow(waiting, onWithdraw) }
            if (turn.status == TurnStatus.CANCELLED) {
                Appear(live) {
                    Row(Modifier.padding(vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Text(stringResource(turn.stopLabel), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = Space.m).weight(1f, fill = false))
                        if (onRetry != null && turn.stopReason in RESUMABLE) TextButton(onClick = withTap(action = onRetry), modifier = Modifier.padding(start = Space.s)) { Text(stringResource(R.string.home_continue)) }
                    }
                }
            }
            val tools = remember(turn.steps) { turn.steps.filterIsInstance<ToolStep>() }
            val cards = if (over) tools else emptyList()
            cards.filter { it.tool == ShowInChatTool.NAME }.forEach { step ->
                key(step.callId) {
                    remember(step.detail) { Attachment.parse(step.detail) }?.let { Appear(live) { Box(Modifier.padding(top = CARD_GAP)) { AttachmentCard(it) } } }
                }
            }
            cards.filter { it.tool in AskChoiceTool.NAMES }.forEach { step ->
                key(step.callId) {
                    remember(step.detail) { Question.parse(step.detail) }?.let { question ->
                        Appear(live) { Box(Modifier.padding(top = CARD_GAP)) { QuestionCard(question, active = last && answered, onAnswer = onSend) } }
                    }
                }
            }
            cards.filter { it.tool in CARD_TOOLS && it.status == StepStatus.DONE }.forEach { step ->
                key(step.callId) { Appear(live) { Box(Modifier.padding(top = CARD_GAP)) { ToolCard(step, onSend) { onCard(turn.id, step.callId, it) } } } }
            }
            Fold(settled && turn.reply.isNotBlank() && (last || actions)) { ReplyActions(turn, last) }
            val suggestions = remember(tools) { tools.lastOrNull { it.tool == SuggestRepliesTool.NAME }?.let { Suggestions.parse(it.detail) } }
            Fold(last && settled && suggestions != null) { suggestions?.let { SuggestionRow(it, onPick = onSend) } }
        }
    }
}

private class TurnPin(live: Boolean) {
    var on by mutableStateOf(live)
    var floor = 0
    var height = 0
}

private fun Modifier.pinned(pin: TurnPin, growing: Boolean, viewport: () -> Int): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    if (growing) pin.floor = maxOf(pin.floor, placeable.height.coerceAtMost(viewport()))
    pin.height = maxOf(pin.floor, placeable.height)
    val limit = viewport()
    layout(placeable.width, if (pin.on && limit > 0) minOf(pin.height, limit) else pin.height) { placeable.place(0, 0) }
}

@Composable
private fun UserBubble(turn: Turn) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Box(Modifier.fillMaxWidth(USER_BUBBLE_FRACTION), contentAlignment = Alignment.CenterEnd) {
            Surface(shape = RoundedCornerShape(topStart = 24.dp, topEnd = 8.dp, bottomStart = 24.dp, bottomEnd = 24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(horizontal = Space.l, vertical = Space.m), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (turn.source == TurnSource.VOICE) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Mic, null, Modifier.size(14.dp), tint = muted)
                            Spacer(Modifier.size(Space.xs))
                            Text(stringResource(R.string.home_by_voice), style = MaterialTheme.typography.labelMedium, color = muted)
                        }
                    }
                    turn.attachments.forEach { label ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AttachFile, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.size(Space.xs))
                            Text(label, style = MaterialTheme.typography.labelLarge, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (turn.input.isNotBlank()) Text(turn.input, style = MaterialTheme.typography.bodyLarge.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content))
                }
            }
        }
    }
}

private val RESUMABLE = setOf(StopReason.CLOSED, StopReason.EXPIRED)

private val Turn.stopLabel: Int
    get() = when (stopReason) {
        StopReason.VOICE -> R.string.home_cancelled_voice
        StopReason.CLOSED -> R.string.home_cancelled_closed
        StopReason.EXPIRED -> R.string.home_expired
        else -> R.string.home_cancelled
    }

private const val USER_BUBBLE_FRACTION = 0.85f
private const val THINKING_CLOCK_SECONDS = 5L
private const val WRITTEN_WAIT_MILLIS = 2_500L
private const val QUIET_REPLY_MILLIS = 1_500L
private const val UNPIN_MILLIS = 700L
private val CARD_GAP = 14.dp
private val CHAT_TRACKING = 0.1.sp
private val CHAT_LINE = 25.sp
private val HEADER_FADE = 24.dp

private fun Modifier.fadeTop(clear: Dp, height: Dp): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val end = height.toPx()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, (clear.toPx() / size.height) to Color.Transparent, (end / size.height) to Color.Black, startY = 0f, endY = size.height),
            blendMode = BlendMode.DstIn,
        )
    }

@Composable
private fun ChatText(scale: Float, content: @Composable () -> Unit) {
    val t = MaterialTheme.typography
    MaterialTheme(
        typography = t.copy(
            bodyLarge = t.bodyLarge.copy(letterSpacing = CHAT_TRACKING, lineHeight = CHAT_LINE),
            bodyMedium = t.bodyMedium.copy(letterSpacing = CHAT_TRACKING),
            bodySmall = t.bodySmall.copy(letterSpacing = CHAT_TRACKING),
            labelMedium = t.labelMedium.copy(letterSpacing = CHAT_TRACKING),
        ).scaled(scale),
        content = content,
    )
}

private const val LEAVE_WAIT_MILLIS = 1_500L
private const val ATTACH_WAIT_MILLIS = 4_000L

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ThinkingRow(turnId: Long, progress: Any) {
    val graph = MarionetteApp.graph
    val wait by remember(turnId) { graph.agent.waitOf(turnId) }.collectAsStateWithLifecycle()
    val chatId = remember(turnId) { graph.conversation.owner(turnId)?.id }
    val asking by graph.confirmations.pending.collectAsStateWithLifecycle()
    val phase = when {
        asking != null && asking?.chatId == chatId -> R.string.home_waiting_answer
        wait?.cause == WaitCause.RECONNECTING -> R.string.home_reconnecting
        wait?.cause == WaitCause.RETRY_NETWORK || wait?.cause == WaitCause.RETRY_SERVER -> R.string.home_retrying
        wait?.cause == WaitCause.CONNECTING || wait?.cause == WaitCause.UPLOADING -> R.string.home_sending
        else -> R.string.home_thinking
    }
    val since = remember(progress, phase) { SystemClock.elapsedRealtime() }
    var seconds by remember(since) { mutableLongStateOf(0L) }
    LaunchedEffect(since) {
        while (true) {
            val elapsed = SystemClock.elapsedRealtime() - since
            seconds = elapsed / 1000
            delay(1000 - elapsed % 1000)
        }
    }
    Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { WorkingRing() }
        Text(
            if (seconds < THINKING_CLOCK_SECONDS) stringResource(phase) else stringResource(R.string.home_phase_for, stringResource(phase), seconds),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Space.m),
        )
    }
}

@Composable
private fun WaitingRow(turn: Turn, onWithdraw: () -> Unit) {
    val graph = MarionetteApp.graph
    val online by graph.queue.online.collectAsStateWithLifecycle()
    val label = when {
        !online -> R.string.home_waiting_offline
        turn.failure != null -> R.string.home_waiting_agent
        else -> R.string.home_queued
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Schedule, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Crossfade(label, Modifier.padding(start = Space.m).weight(1f), MaterialTheme.motionScheme.defaultEffectsSpec(), label = "waiting") {
            Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = withTap(action = onWithdraw)) { Icon(Icons.Rounded.Close, stringResource(R.string.home_withdraw), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Composer(busy: Boolean, enterSends: Boolean, hideKeyboard: Boolean, onSend: (String) -> Unit, onStop: () -> Unit, onTalk: () -> Unit, onStartTyping: () -> Unit, modelLabel: String? = null, onModel: () -> Unit = {}, modelPinned: Boolean = false) {
    var text by rememberSaveable { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val appHaptics = rememberAppHaptics()
    val scheme = MaterialTheme.motionScheme
    val focus = remember { FocusRequester() }
    val open by AppRequests.open.collectAsStateWithLifecycle()
    val attached by Attachments.pending.collectAsStateWithLifecycle()
    var attaching by remember { mutableStateOf(false) }
    var voiceAfter by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(open) {
        when (open?.first) {
            OpenTarget.KEYBOARD -> {
                AppRequests.consume()
                delay(KEYBOARD_FOCUS_DELAY_MILLIS)
                runCatching { focus.requestFocus() }
            }
            OpenTarget.ATTACH -> {
                AppRequests.consume()
                voiceAfter = true
                attaching = true
            }
            else -> Unit
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(picked) {
        val before = picked ?: return@LaunchedEffect
        val left = withTimeoutOrNull(LEAVE_WAIT_MILLIS) { lifecycle.currentStateFlow.first { !it.isAtLeast(Lifecycle.State.RESUMED) } } != null
        if (left) lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        withTimeoutOrNull(ATTACH_WAIT_MILLIS) { Attachments.pending.first { it.size > before } }
        picked = null
        voiceAfter = false
        onTalk()
    }
    val attach = rememberAttacher()
    if (attaching) {
        AttachSheet(
            onPick = { kind ->
                if (voiceAfter) picked = attached.size
                attach(kind)
            },
            onRecent = { if (voiceAfter) picked = attached.size },
            onDismiss = {
                attaching = false
                if (voiceAfter && picked == null) {
                    voiceAfter = false
                    onTalk()
                }
            },
        )
    }
    val dismissKeyboard = rememberKeyboardDismiss()
    val send = {
        if (text.isNotBlank() || attached.isNotEmpty()) {
            appHaptics.message(Haptic.SEND)
            if (hideKeyboard) dismissKeyboard()
            onSend(text)
            text = ""
        }
    }
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .wrapContentWidth()
            .widthIn(max = Space.readable)
            .padding(horizontal = Space.l, vertical = Space.s),
    ) {
        Column(Modifier.animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())) {
        PendingAttachments(Modifier.padding(start = Space.m, end = Space.m, top = Space.s))
        val wide = modelLabel != null && (focused || text.isNotEmpty() || attached.isNotEmpty() || modelPinned)
        val attach: @Composable () -> Unit = {
            IconButton(onClick = withTap { attaching = true }) {
                Icon(Icons.Rounded.Add, stringResource(R.string.attach_title))
            }
        }
        val action: @Composable () -> Unit = {
                val mode = when {
                    text.isNotBlank() || attached.isNotEmpty() -> 1
                    busy -> 0
                    else -> 2
                }
                AnimatedContent(
                    mode,
                    contentAlignment = Alignment.Center,
                    transitionSpec = {
                        (scaleIn(scheme.fastSpatialSpec(), 0.6f) + fadeIn(scheme.fastEffectsSpec())) togetherWith
                            (scaleOut(scheme.fastSpatialSpec(), targetScale = 0.6f) + fadeOut(scheme.fastEffectsSpec())) using SizeTransform(clip = false)
                    },
                    label = "action",
                ) { action ->
                    when (action) {
                        0 -> FilledTonalIconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.ToggleOff)
                                onStop()
                            },
                            shapes = IconButtonDefaults.shapes(),
                            modifier = Modifier.size(48.dp),
                        ) { Icon(Icons.Rounded.Stop, stringResource(R.string.home_stop)) }
                        1 -> Row(verticalAlignment = Alignment.CenterVertically) {
                            AnimatedVisibility(busy, enter = expandHorizontally() + fadeIn() + scaleIn(), exit = shrinkHorizontally() + fadeOut() + scaleOut()) {
                                IconButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.ToggleOff)
                                        onStop()
                                    },
                                    shapes = IconButtonDefaults.shapes(),
                                ) { Icon(Icons.Rounded.Stop, stringResource(R.string.home_stop)) }
                            }
                            AnimatedVisibility(text.isBlank() && !busy, enter = expandHorizontally() + fadeIn() + scaleIn(), exit = shrinkHorizontally() + fadeOut() + scaleOut()) {
                                IconButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                                        onTalk()
                                    },
                                    shapes = IconButtonDefaults.shapes(),
                                ) { Icon(Icons.Rounded.Mic, stringResource(R.string.home_continue_voice)) }
                            }
                            FilledIconButton(onClick = send, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(48.dp)) {
                                Icon(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.home_send))
                            }
                        }
                        else -> FilledIconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                                onTalk()
                            },
                            shapes = IconButtonDefaults.shapes(),
                            modifier = Modifier.size(48.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer),
                        ) { Icon(Icons.Rounded.Mic, stringResource(R.string.home_talk)) }
                    }
                }
        }
        Row(Modifier.padding(start = Space.xs, end = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(!wide, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) { attach() }
            if (wide) Spacer(Modifier.size(Space.s))
            TextField(
                value = text,
                onValueChange = {
                    if (text.isEmpty() && it.isNotEmpty()) onStartTyping()
                    text = it
                },
                placeholder = { Text(stringResource(R.string.home_input_hint, agentName()), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.weight(1f).focusRequester(focus).onFocusChanged { focused = it.isFocused }.onPreviewKeyEvent {
                    if (it.key == Key.Enter && (enterSends || it.isCtrlPressed) && !it.isShiftPressed && it.type == KeyEventType.KeyDown && text.isNotBlank()) {
                        send()
                        true
                    } else {
                        false
                    }
                },
                maxLines = 5,
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(imeAction = if (enterSends) ImeAction.Send else ImeAction.Default),
                keyboardActions = if (enterSends) KeyboardActions(onSend = { send() }) else KeyboardActions.Default,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
            AnimatedVisibility(!wide, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) { action() }
        }
        AnimatedVisibility(wide, enter = fadeIn(scheme.defaultEffectsSpec()) + expandVertically(scheme.defaultSpatialSpec()), exit = fadeOut(scheme.fastEffectsSpec()) + shrinkVertically(scheme.defaultSpatialSpec())) {
            Row(Modifier.padding(start = Space.xs, end = Space.xs, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                attach()
                modelLabel?.let { label ->
                    Surface(
                        onClick = withTap(action = onModel),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier.semantics { contentDescription = label },
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = Space.m, vertical = Space.s))
                    }
                }
                Spacer(Modifier.weight(1f))
                action()
            }
        }
        }
    }
}

@Composable
private fun rememberKeyboardDismiss(): () -> Unit {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    return remember(keyboard, focusManager) {
        {
            focusManager.clearFocus()
            keyboard?.hide()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun VoicePanel(onCancel: () -> Unit) {
    val voice by VoiceBus.status.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.l),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val placeholder = if (voice.phase == VoicePhase.TRANSCRIBING) stringResource(R.string.home_transcribing) else stringResource(if (voice.followUp) R.string.home_listening_follow_up else R.string.home_listening)
        val transcriptColor by animateColorAsState(
            if (voice.partial.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            MaterialTheme.motionScheme.defaultEffectsSpec(),
            label = "transcript",
        )
        val panelStyle = MaterialTheme.typography.headlineSmall.merge(TextStyle(color = transcriptColor, textAlign = TextAlign.Center))
        AnimatedContent(
            voice.partial.isBlank() to placeholder,
            contentKey = { (blank, hint) -> if (blank) hint else "" },
            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) using SizeTransform(clip = false) },
            label = "panelText",
        ) { (blank, hint) ->
            TranscriptText(
                if (blank) hint else voice.partial,
                style = panelStyle,
                maxLines = 4,
                animate = !blank,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Spacer(Modifier.height(Space.l))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Waveform(color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.size(Space.xl))
            FilledTonalIconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.ToggleOff)
                    onCancel()
                },
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(56.dp),
            ) { Icon(Icons.Rounded.Close, stringResource(R.string.home_cancel)) }
        }
        Spacer(Modifier.height(Space.m))
    }
}

@Composable
private fun FailedReply(turn: Turn, onRetry: (() -> Unit)?) {
    var details by rememberSaveable(turn.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = Space.xs).semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(turn.reply, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        Fold(details) {
            turn.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Space.s)) }
        }
        Row(Modifier.padding(top = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalAlignment = Alignment.CenterVertically) {
            onRetry?.let {
                FilledTonalButton(onClick = withTap(action = it)) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(Space.s))
                    Text(stringResource(R.string.home_retry))
                }
            }
            if (turn.error != null) TextButton(onClick = withTap { details = !details }) { Text(stringResource(R.string.home_details)) }
        }
    }
}

private const val KEYBOARD_FOCUS_DELAY_MILLIS = 300L

private fun Chat.overrideLost(settings: AppSettings): Boolean = overrideProvider != null && overrideProvider != settings.provider.name
