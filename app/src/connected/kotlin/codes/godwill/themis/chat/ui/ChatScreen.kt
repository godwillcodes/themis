package codes.godwill.themis.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.chat.ChatActions
import codes.godwill.themis.chat.ChatController
import codes.godwill.themis.chat.ChatProblem
import codes.godwill.themis.chat.ChatSummary
import codes.godwill.themis.chat.ChatUiState
import codes.godwill.themis.core.TransactionKey
import codes.godwill.themis.core.chat.ChatFigure
import codes.godwill.themis.core.chat.ChatHistory
import codes.godwill.themis.core.chat.StarterSeed
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/** The chat page as the connected build shows it: reads the state once, then draws [ChatScreen]. */
@Composable
fun ChatPage(
    state: ChatUiState,
    controller: ChatController,
    onBack: (() -> Unit)?,
    onOpenEntry: (TransactionKey) -> Unit,
    onOpenKeys: () -> Unit,
) {
    LaunchedEffect(controller) { controller.refresh() }
    ChatScreen(state, controller, onBack = onBack, onOpenEntry = onOpenEntry, onOpenKeys = onOpenKeys)
}

private enum class ChatOverlay { NONE, SETUP, DELETE_ALL }

/**
 * The chat. On a wide screen (the inner screen unfolded) the conversations sit in a pane beside
 * it; on a narrow one they open over it. [startDraft] and [startList] are for screenshot tests.
 */
@Composable
fun ChatScreen(
    state: ChatUiState,
    actions: ChatActions,
    onBack: (() -> Unit)?,
    onOpenEntry: (TransactionKey) -> Unit,
    onOpenKeys: () -> Unit,
    startDraft: String = "",
    startList: Boolean = false,
) {
    var draft by rememberSaveable { mutableStateOf(startDraft) }
    var showList by rememberSaveable { mutableStateOf(startList) }
    var overlay by remember { mutableStateOf(ChatOverlay.NONE) }
    var figure by remember { mutableStateOf<ChatFigure?>(null) }

    // A question given back (stopped, or the consent declined) returns to the composer.
    LaunchedEffect(state.draftVersion) {
        state.returnedDraft?.let {
            draft = it
            actions.draftTaken()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoPane = maxWidth >= Spacing.twoPaneMinWidth
        val listOpen = showList && !twoPane
        if (onBack != null && !listOpen) BackHandler(onBack = onBack)
        if (listOpen) BackHandler { showList = false }

        val chats: @Composable (Boolean) -> Unit = { overlayList ->
            ChatsPane(
                conversations = state.conversations,
                openId = state.open?.id,
                busy = state.pending != null,
                onClose = if (overlayList) ({ showList = false }) else null,
                onNew = {
                    actions.newChat()
                    showList = false
                },
                onOpen = { id ->
                    actions.openConversation(id)
                    showList = false
                },
                onDelete = actions::delete,
                onDeleteAll = { overlay = ChatOverlay.DELETE_ALL },
            )
        }
        val chat: @Composable () -> Unit = {
            ChatPane(
                state = state,
                actions = actions,
                twoPane = twoPane,
                draft = draft,
                onDraft = { draft = it },
                onSend = {
                    val q = draft.trim()
                    if (q.isNotEmpty()) {
                        draft = ""
                        actions.send(q)
                    }
                },
                onBack = onBack,
                onOpenList = { showList = true },
                onSetup = { overlay = ChatOverlay.SETUP },
                onFigure = { figure = it },
                onOpenKeys = onOpenKeys,
            )
        }

        if (twoPane) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.width(300.dp).fillMaxHeight()) { chats(false) }
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).fillMaxHeight()) { chat() }
            }
        } else if (listOpen) {
            chats(true)
        } else {
            chat()
        }

        figure?.let { f ->
            FigureSheet(f, remember(f) { actions.entriesOf(f) }, onOpenEntry = { key -> figure = null; onOpenEntry(key) }, onDismiss = { figure = null })
        }
        when (overlay) {
            ChatOverlay.SETUP -> SetupSheet(
                keys = state.keys,
                model = state.model,
                scope = state.scope,
                onModel = actions::setModel,
                onKey = actions::useKey,
                onOpenKeys = { overlay = ChatOverlay.NONE; onOpenKeys() },
                onDismiss = { overlay = ChatOverlay.NONE },
            )
            ChatOverlay.DELETE_ALL -> DeleteAllSheet(
                onConfirm = { overlay = ChatOverlay.NONE; actions.deleteAll() },
                onDismiss = { overlay = ChatOverlay.NONE },
            )
            ChatOverlay.NONE -> Unit
        }
        if (state.consentFor != null) {
            ConsentSheet(state.scope, state.model, onAgree = actions::agree, onDecline = actions::decline)
        }
    }
}

// ---- The chat itself -------------------------------------------------------------------------------------

@Composable
private fun ChatPane(
    state: ChatUiState,
    actions: ChatActions,
    twoPane: Boolean,
    draft: String,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onBack: (() -> Unit)?,
    onOpenList: () -> Unit,
    onSetup: () -> Unit,
    onFigure: (ChatFigure) -> Unit,
    onOpenKeys: () -> Unit,
) {
    val open = state.open
    val pending = state.pending
    val exchanges = open?.exchanges.orEmpty()
    val hasKey = state.keys.active != null
    val listState = rememberLazyListState()
    val reduced = LocalReducedMotion.current
    val itemCount = (if (exchanges.isEmpty() && pending == null) 2 else exchanges.size) + (if (pending != null) 1 else 0)
    LaunchedEffect(open?.id, exchanges.size, pending != null, pending?.steps?.size) {
        if (itemCount > 0 && (exchanges.isNotEmpty() || pending != null)) {
            if (reduced) listState.scrollToItem(itemCount - 1) else listState.animateScrollToItem(itemCount - 1)
        }
    }

    Column(Modifier.fillMaxSize()) {
        ChatTopBar(state, showListButton = !twoPane, onBack = if (twoPane) null else onBack, onOpenList = onOpenList, onSetup = onSetup, onNew = actions::newChat)
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = Spacing.x2, vertical = Spacing.x2),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.x3),
        ) {
            if (exchanges.isEmpty() && pending == null) {
                item(key = "intro") { Box(Modifier.widthIn(max = ChatColumnMax)) { ChatIntro(hasKey, onOpenKeys) } }
                item(key = "starters") {
                    Box(Modifier.widthIn(max = ChatColumnMax)) {
                        val starters = state.starters.ifEmpty { listOf(StarterSeed(StarterSeed.Kind.WHERE_THIS_MONTH)) }
                        Starters(starters, onPick = onDraft)
                    }
                }
            }
            items(exchanges.size, key = { i -> "x$i-${exchanges[i].askedAtMs}" }) { i ->
                val exchange = exchanges[i]
                val last = i == exchanges.lastIndex
                Column(Modifier.widthIn(max = ChatColumnMax).fillMaxWidth()) {
                    QuestionBubble(exchange.question)
                    Spacer(Modifier.height(Spacing.x2))
                    val answer = remember(open?.id, i, exchange.answer) { open?.let { actions.answerOf(it, exchange) } }
                    if (answer != null) {
                        AnswerCard(answer, exchange, onFigure, notKept = last && state.notKept, onUndo = { a -> open?.let { actions.undo(it.id, a.id) } }, undoNotice = state.undoNotice)
                    } else {
                        val problem = ChatProblem.byName(exchange.problem) ?: ChatProblem.BAD_RESPONSE
                        ProblemCard(problem, exchange, onRetry = if (last && pending == null) actions::retry else null, onOpenKeys = onOpenKeys,
                            onUndo = { a -> open?.let { actions.undo(it.id, a.id) } },
                            undoNotice = state.undoNotice,
                        )
                    }
                }
            }
            if (pending != null) {
                item(key = "pending") {
                    Column(Modifier.widthIn(max = ChatColumnMax).fillMaxWidth()) {
                        QuestionBubble(pending.question)
                        Spacer(Modifier.height(Spacing.x2))
                        ThinkingCard(pending)
                    }
                }
            }
        }
        Composer(
            text = draft,
            onText = onDraft,
            working = pending != null,
            canSend = hasKey && state.ready,
            onSend = onSend,
            onStop = actions::stop,
        )
    }
}

/** The title, and under it the model and key in use: one tap to switch either. */
@Composable
private fun ChatTopBar(state: ChatUiState, showListButton: Boolean, onBack: (() -> Unit)?, onOpenList: () -> Unit, onSetup: () -> Unit, onNew: () -> Unit) {
    val key = state.keys.active
    val model = shortModel(state.model)
    val keyName = key?.name ?: stringResource(R.string.chat_no_key_short)
    val cd = stringResource(R.string.chat_setup_cd, state.model.displayName, keyName)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = Spacing.half, vertical = Spacing.half),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(ThemisIcons.Back, contentDescription = stringResource(R.string.back)) }
        // The title and, under it, the model and key: one target, at least 48dp tall, that opens the choice.
        Column(
            Modifier
                .weight(1f)
                .padding(start = if (onBack == null) Spacing.x1 else 0.dp)
                .clip(RoundedCornerShape(Spacing.x1_5))
                .clickable(role = Role.Button, onClick = onSetup)
                .heightIn(min = Spacing.touchTarget)
                .padding(horizontal = Spacing.x1, vertical = Spacing.half)
                .semantics(mergeDescendants = true) { contentDescription = cd },
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                stringResource(R.string.chat_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (key != null) Themis.tokens.semantic.moneyIn.fg else MaterialTheme.colorScheme.outline),
                )
                Spacer(Modifier.width(Spacing.x1))
                Text(
                    stringResource(R.string.chat_subtitle, model, keyName),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(ChatIcons.Expand, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
        }
        if (showListButton) IconButton(onClick = onOpenList) { Icon(ChatIcons.Chats, contentDescription = stringResource(R.string.chat_open_chats)) }
        IconButton(onClick = onNew, enabled = state.open != null && state.pending == null) {
            Icon(ChatIcons.NewChat, contentDescription = stringResource(R.string.chat_new))
        }
    }
}

// ---- The composer ----------------------------------------------------------------------------------------

/** Where the owner writes. Nothing is sent until they press Send. */
@Composable
private fun Composer(text: String, onText: (String) -> Unit, working: Boolean, canSend: Boolean, onSend: () -> Unit, onStop: () -> Unit) {
    val t = Themis.tokens
    val scheme = MaterialTheme.colorScheme
    val max = ChatHistory.MAX_QUESTION_CHARS
    val hint = stringResource(R.string.chat_composer_hint)
    Column(
        Modifier
            .fillMaxWidth()
            .aboveKeyboard()
            .padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x1, bottom = Spacing.x2),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val shape = RoundedCornerShape(28.dp)
        Row(
            Modifier
                .widthIn(max = ChatColumnMax)
                .fillMaxWidth()
                .clip(shape)
                .background(scheme.surfaceContainerHigh)
                .then(if (t.skin == Skin.INK) Modifier.border(BorderStroke(1.dp, scheme.outlineVariant), shape) else Modifier)
                .padding(start = Spacing.x2 + Spacing.half, end = Spacing.half, top = Spacing.half, bottom = Spacing.half),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f).heightIn(min = Spacing.touchTarget).padding(vertical = Spacing.x1_5), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    value = text,
                    onValueChange = { onText(it.take(max)) },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
                    cursorBrush = SolidColor(scheme.primary),
                    maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                    decorationBox = { inner ->
                        if (text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                        inner()
                    },
                )
            }
            Spacer(Modifier.width(Spacing.x1))
            if (working) {
                RoundAction(ChatIcons.Stop, stringResource(R.string.chat_stop), enabled = true, filled = false, onClick = onStop)
            } else {
                RoundAction(ChatIcons.Send, stringResource(R.string.chat_send), enabled = canSend && text.isNotBlank(), filled = true, onClick = onSend)
            }
        }
        val left = max - text.length
        if (left <= 60) {
            Text(
                stringResource(R.string.chat_composer_left, left),
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.half),
            )
        }
    }
}

@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, filled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val bg = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.10f)
        filled -> scheme.primary
        else -> scheme.onSurface
    }
    val fg = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.38f)
        filled -> scheme.onPrimary
        else -> scheme.surface
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = bg,
        modifier = Modifier.size(Spacing.touchTarget).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp)) }
    }
}

/**
 * Lifts the composer above the keyboard. The shell takes the window's insets before the page
 * sees them, so this reads the keyboard's height directly and pads by however much of it covers
 * this spot.
 */
@Composable
private fun Modifier.aboveKeyboard(): Modifier {
    val density = LocalDensity.current
    val view = LocalView.current
    val ime = WindowInsets.ime.getBottom(density)
    var gap by remember { mutableIntStateOf(0) }
    val lift = (ime - gap).coerceAtLeast(0)
    return this
        .onGloballyPositioned { c -> gap = (view.rootView.height - c.boundsInWindow().bottom).toInt().coerceAtLeast(0) }
        .padding(bottom = with(density) { lift.toDp() })
}

// ---- Your chats ------------------------------------------------------------------------------------------

@Composable
private fun ChatsPane(
    conversations: List<ChatSummary>,
    openId: String?,
    busy: Boolean,
    onClose: (() -> Unit)?,
    onNew: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDeleteAll: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = Spacing.half, vertical = Spacing.half),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onClose != null) IconButton(onClick = onClose) { Icon(ThemisIcons.Back, contentDescription = stringResource(R.string.back)) }
            Text(
                stringResource(R.string.chat_list_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(start = if (onClose == null) Spacing.x1_5 else Spacing.half).semantics { heading() },
            )
            IconButton(onClick = onNew, enabled = !busy) { Icon(ChatIcons.NewChat, contentDescription = stringResource(R.string.chat_new)) }
        }
        if (conversations.isEmpty()) {
            Text(
                stringResource(R.string.chat_list_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
            )
            return@Column
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = Spacing.x1, vertical = Spacing.half),
            verticalArrangement = Arrangement.spacedBy(Spacing.half),
        ) {
            items(conversations, key = { it.id }) { c -> ChatRow(c, selected = c.id == openId, enabled = !busy, onOpen = { onOpen(c.id) }, onDelete = { onDelete(c.id) }) }
        }
        TextButton(
            onClick = onDeleteAll,
            enabled = !busy,
            modifier = Modifier.padding(horizontal = Spacing.x1, vertical = Spacing.x1).heightIn(min = Spacing.touchTarget),
        ) {
            Icon(ChatIcons.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.x1))
            Text(stringResource(R.string.chat_delete_all))
        }
    }
}

@Composable
private fun ChatRow(c: ChatSummary, selected: Boolean, enabled: Boolean, onOpen: () -> Unit, onDelete: () -> Unit) {
    val t = Themis.tokens
    val scheme = MaterialTheme.colorScheme
    val meta = pluralStringResource(R.plurals.chat_list_questions, c.questions, c.questions) + " · " + shortDate(c.updatedAtMs)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(t.shapes.tile))
            .background(if (selected) scheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(enabled = enabled, onClick = onOpen)
            .semantics { this.selected = selected }
            .heightIn(min = 64.dp)
            .padding(start = Spacing.x1_5, top = Spacing.x1, bottom = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                c.title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(meta, style = MaterialTheme.typography.bodySmall, color = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant)
        }
        IconButton(onClick = onDelete, enabled = enabled) {
            Icon(ChatIcons.Delete, contentDescription = stringResource(R.string.chat_delete_cd, c.title), modifier = Modifier.size(20.dp))
        }
    }
}
