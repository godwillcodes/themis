package codes.godwill.themis.digest.ui

import codes.godwill.themis.ui.screens.parts.SettingsRow
import codes.godwill.themis.ui.screens.parts.RowDivider
import androidx.compose.foundation.layout.PaddingValues
import codes.godwill.themis.ui.components.ThemisCard
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.DigestController
import codes.godwill.themis.digest.DigestFailure
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.DigestProblem
import codes.godwill.themis.digest.DigestStep
import codes.godwill.themis.digest.DigestUiState
import codes.godwill.themis.digest.MorningChoice
import codes.godwill.themis.digest.StoredDigest
import codes.godwill.themis.ui.components.MorphingLoader
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.SectionHeader
import codes.godwill.themis.ui.screens.parts.FlowCard
import codes.godwill.themis.ui.screens.parts.RowEnd
import codes.godwill.themis.ui.screens.parts.SettingsRow
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/** Where the page opens: the digest itself, the keys, the morning summaries, or the summaries' newest issue. */
enum class PageFocus { DIGEST, KEYS, MORNING, SUMMARIES }

/**
 * The one way into the digest from Settings: a single row that says where things stand (no key
 * yet, or which key and whether morning summaries are on) and opens the digest page. Keys and
 * morning summaries are reached from that page.
 */
@Composable
fun DigestSettingsRows(state: DigestUiState, onOpen: (PageFocus) -> Unit) {
    val active = state.activeKey
    val summary = when {
        !state.keySaved || active == null -> stringResource(R.string.digest_settings_row_body_no_key)
        state.morning.any -> stringResource(R.string.digest_entry_key_morning, active.name, morningList(state.morning))
        else -> stringResource(R.string.digest_entry_key, active.name)
    }
    Spacer(Modifier.height(Spacing.x1_5))
    FlowCard(Modifier.fillMaxWidth()) {
        SettingsRow(
            icon = ThemisIcons.Insights,
            title = stringResource(R.string.digest_settings_row_title),
            body = summary,
            end = RowEnd.Chevron,
            onClick = { onOpen(PageFocus.DIGEST) },
        )
    }
    Spacer(Modifier.height(Spacing.x2))
}

@Composable
private fun morningList(choice: MorningChoice): String = listOfNotNull(
    stringResource(R.string.morning_kind_day_short).takeIf { choice.daily },
    stringResource(R.string.morning_kind_week_short).takeIf { choice.weekly },
    stringResource(R.string.morning_kind_month_short).takeIf { choice.monthly },
).joinToString(", ")

@Composable
private fun SettingsLink(title: String, body: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        leadingContent = { Icon(ThemisIcons.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Icon(ThemisIcons.ChevronRight, contentDescription = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.heightIn(min = Spacing.touchTarget).clickable(role = Role.Button, onClick = onClick),
    )
}

/**
 * The digest page. When it leaves the screen for good (not a rotation or a fold), a preview left
 * open is dropped, so a stale one can never be sent on a later visit.
 *
 * Narrow, it is one column: the page, or a summary open to read over it. With room for the list
 * and a readable column beside it (the inner screen, when the page has the width), the summaries
 * sit beside the one being read.
 */
@Composable
fun DigestPage(state: DigestUiState, controller: DigestController, focus: PageFocus = PageFocus.DIGEST, onBack: () -> Unit) {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(controller) {
        onDispose { if (activity?.isChangingConfigurations != true) controller.pageClosed() }
    }
    LaunchedEffect(controller) { controller.refresh() }
    var sub by rememberSaveable(focus) { mutableStateOf(focus) }
    // The summary open to read, by id; and the tab of the summaries.
    var reading by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf((state.last?.kind ?: SummaryKind.MONTH_SO_FAR).id) }
    // A summary just made opens to be read, once (not again after a fold).
    var openedFor by rememberSaveable { mutableStateOf<String?>(null) }
    val newest = state.last
    LaunchedEffect(state.justMade, newest?.id) {
        if (state.justMade && newest != null && newest.id != openedFor) {
            openedFor = newest.id
            reading = newest.id
            tab = newest.kind.id
        }
    }
    // From a morning summary's notification: the newest summary opens, once it has loaded.
    var openNewest by rememberSaveable(focus) { mutableStateOf(focus == PageFocus.SUMMARIES) }
    LaunchedEffect(openNewest, newest?.id) {
        if (openNewest && newest != null) {
            val pick = state.history.firstOrNull { it.automatic } ?: newest
            reading = pick.id
            tab = pick.kind.id
            openNewest = false
        }
    }
    when (val step = state.step) {
        is DigestStep.Preview -> {
            BackHandler(onBack = controller::cancel)
            SendPreviewScreen(
                step,
                keys = state.keys.keys,
                onChooseKey = controller::chooseKey,
                onCancel = controller::cancel,
                // The one place a digest is sent from the page: this button, naming the preview it sits on.
                onSend = { controller.send(step.id) },
            )
        }
        is DigestStep.Sending -> {
            BackHandler(onBack = controller::cancel)
            SendingScreen(onStop = controller::cancel)
        }
        else -> when (sub) {
            PageFocus.KEYS -> {
                val back = if (focus == PageFocus.KEYS) onBack else ({ sub = PageFocus.DIGEST })
                BackHandler(onBack = back)
                KeysPage(state, controller, onBack = back)
            }
            PageFocus.MORNING -> {
                val back = if (focus == PageFocus.MORNING) onBack else ({ sub = PageFocus.DIGEST })
                BackHandler(onBack = back)
                MorningPage(state, controller, onBack = back, onKeys = { sub = PageFocus.KEYS })
            }
            else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val open = state.history.firstOrNull { it.id == reading }
                val tabKind = SummaryKind.entries.firstOrNull { it.id == tab } ?: SummaryKind.MONTH_SO_FAR
                val home: @Composable (Boolean, String?) -> Unit = { wide, selected ->
                    DigestHome(
                        state, controller, onBack,
                        onKeys = { sub = PageFocus.KEYS },
                        onMorning = { sub = PageFocus.MORNING },
                        wide = wide,
                        tab = tabKind,
                        onTab = { tab = it.id },
                        selectedId = selected,
                        onOpen = { reading = it.id },
                    )
                }
                if (maxWidth >= MIN_LIST_WIDTH + MIN_READING_WIDTH) {
                    BackHandler(onBack = onBack)
                    val shown = open ?: state.history.firstOrNull { it.kind == tabKind } ?: newest
                    // The list keeps its full width when there is room; on the unfolded phone beside
                    // the rail it gives a little so the reading side stays readable.
                    val listWidth = (maxWidth - MIN_READING_WIDTH).coerceIn(MIN_LIST_WIDTH, LIST_PANE_WIDTH)
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.width(listWidth).fillMaxHeight()) { home(true, shown?.id) }
                        ReadingPane(Modifier.weight(1f)) {
                            if (shown == null) {
                                ReadingPaneEmpty()
                            } else {
                                SummaryReading(
                                    shown,
                                    justMade = state.justMade && shown.id == newest?.id,
                                    onBack = null,
                                    onRemove = { controller.clearDigest(shown.id); reading = null },
                                )
                            }
                        }
                    }
                } else if (open != null) {
                    BackHandler { reading = null }
                    SummaryReading(
                        open,
                        justMade = state.justMade && open.id == newest?.id,
                        onBack = { reading = null },
                        onRemove = { controller.clearDigest(open.id); reading = null },
                    )
                } else {
                    BackHandler(onBack = onBack)
                    home(false, null)
                }
            }
        }
    }
}

/** The reading side of the wide page: a card with the skin's corners, inset like the shell's detail pane. */
@Composable
private fun ReadingPane(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(Themis.tokens.shapes.card),
        modifier = modifier.fillMaxHeight().padding(top = Spacing.x1, bottom = Spacing.x1, end = Spacing.x1),
    ) { content() }
}

@Composable
private fun DigestHome(
    state: DigestUiState,
    controller: DigestController,
    onBack: () -> Unit,
    onKeys: () -> Unit,
    onMorning: () -> Unit,
    wide: Boolean,
    tab: SummaryKind,
    onTab: (SummaryKind) -> Unit,
    selectedId: String?,
    onOpen: (StoredDigest) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        PageTopBar(stringResource(R.string.digest_title), onBack = onBack)
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
            when (val step = state.step) {
                is DigestStep.Failed -> {
                    FailureNotice(
                        step,
                        onDismiss = controller::dismiss,
                        onRetry = if (state.keySaved) ({ controller.prepare() }) else null,
                        onFallback = controller::tryWithKey,
                        onKeys = onKeys,
                    )
                    Spacer(Modifier.height(Spacing.x2))
                }
                DigestStep.NothingToSend -> {
                    Notice(
                        title = stringResource(R.string.digest_nothing_title),
                        body = stringResource(R.string.digest_nothing_body),
                        tone = NoticeTone.NOTE,
                        action = stringResource(R.string.digest_ok),
                        onAction = controller::dismiss,
                    )
                    Spacer(Modifier.height(Spacing.x2))
                }
                else -> Unit
            }

            if (!wide) {
                Cover(state.last, onOpen)
                Spacer(Modifier.height(Spacing.x3))
            }

            DigestSectionTitle(stringResource(R.string.digest_ask_section))
            Spacer(Modifier.height(Spacing.x1))
            AskCard(state, controller, onKeys)
            Spacer(Modifier.height(Spacing.x3))

            Summaries(state.history, tab, onTab, selectedId, onOpen)
            Spacer(Modifier.height(Spacing.x3))

            DigestSectionTitle(stringResource(R.string.digest_settings_section))
            Spacer(Modifier.height(Spacing.x1))
            ThemisCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                SettingsRow(
                    DigestIcons.Key,
                    stringResource(R.string.keys_row_title),
                    body = state.activeKey?.let { stringResource(R.string.keys_row_active, it.name) } ?: stringResource(R.string.keys_row_none),
                    end = RowEnd.Chevron,
                    onClick = onKeys,
                )
                RowDivider(inset = 72.dp)
                SettingsRow(
                    DigestIcons.Sunrise,
                    stringResource(R.string.morning_row_title),
                    body = if (state.morning.any) stringResource(R.string.morning_row_on, morningList(state.morning)) else stringResource(R.string.morning_row_off),
                    end = RowEnd.Chevron,
                    onClick = onMorning,
                )
            }
            Spacer(Modifier.height(Spacing.x3))

            DigestSectionTitle(stringResource(R.string.scope_section))
            Spacer(Modifier.height(Spacing.x1))
            ScopeChoice(state.scope, controller::setScope)
            Spacer(Modifier.height(Spacing.x3))

            DigestSectionTitle(stringResource(R.string.digest_model_section))
            Spacer(Modifier.height(Spacing.x1))
            ThemisCard(Modifier.selectableGroup().fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                DigestModel.entries.forEachIndexed { i, model ->
                    if (i > 0) RowDivider(inset = 64.dp)
                    ModelRow(model, selected = model == state.model) { controller.setModel(model) }
                }
            }
            Spacer(Modifier.height(Spacing.x4))
        }
    }
}

/**
 * The top of the page on the outer screen: the newest summary as a cover (what it is, its stretch,
 * the first lines of its lede, "Read it"), or, before the first one, what the digest is for.
 */
@Composable
private fun Cover(latest: StoredDigest?, onOpen: (StoredDigest) -> Unit) {
    val hero = Themis.tokens.hero
    Masthead {
        if (latest == null) {
            Kicker(stringResource(R.string.digest_cover_kicker), color = hero.accent, icon = DigestIcons.Spark)
            Spacer(Modifier.height(Spacing.x1_5))
            Text(stringResource(R.string.digest_cover_title), style = MaterialTheme.typography.headlineMedium, color = hero.content)
            Spacer(Modifier.height(Spacing.x1))
            Text(stringResource(R.string.digest_cover_body), style = MaterialTheme.typography.bodyLarge, color = hero.contentMuted)
        } else {
            Kicker(
                stringResource(R.string.digest_cover_latest) + "  ·  " +
                    stringResource(if (latest.automatic) R.string.reading_kicker_morning else R.string.reading_kicker_on_demand),
                color = hero.accent,
                icon = if (latest.automatic) DigestIcons.Sunrise else DigestIcons.Spark,
            )
            Spacer(Modifier.height(Spacing.x1_5))
            Text(stringResource(latest.kind.title), style = MaterialTheme.typography.headlineMedium, color = hero.content)
            Text(SummaryDates.dateline(latest), style = MaterialTheme.typography.titleSmall, color = hero.contentMuted)
            latest.observations.firstOrNull()?.let { lede ->
                Spacer(Modifier.height(Spacing.x2))
                Text(lede, style = MaterialTheme.typography.bodyLarge, color = hero.content, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(Spacing.x2))
            Button(
                onClick = { onOpen(latest) },
                colors = ButtonDefaults.buttonColors(containerColor = hero.content, contentColor = hero.container),
                modifier = Modifier.heightIn(min = Spacing.touchTarget),
            ) {
                Text(stringResource(R.string.digest_cover_read))
                Spacer(Modifier.width(Spacing.x1))
                Icon(ThemisIcons.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** "Ask for one now": which stretch, with which key, and the one button that prepares (never sends). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AskCard(state: DigestUiState, controller: DigestController, onKeys: () -> Unit) {
    val c = MaterialTheme.colorScheme
    ThemisCard(Modifier.fillMaxWidth()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), verticalArrangement = Arrangement.spacedBy(Spacing.half)) {
            for (kind in listOf(SummaryKind.MONTH_SO_FAR, SummaryKind.DAY, SummaryKind.WEEK, SummaryKind.MONTH)) {
                val on = kind == state.kind
                FilterChip(
                    selected = on,
                    onClick = { controller.setKind(kind) },
                    label = { Text(stringResource(kind.spanLabel)) },
                    leadingIcon = if (on) ({ Icon(ThemisIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }) else null,
                    shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = c.secondaryContainer,
                        selectedLabelColor = c.onSecondaryContainer,
                        selectedLeadingIconColor = c.onSecondaryContainer,
                    ),
                    modifier = Modifier.heightIn(min = Spacing.touchTarget),
                )
            }
        }
        Spacer(Modifier.height(Spacing.x2))
        if (!state.keySaved) {
            Text(stringResource(R.string.digest_prepare_needs_key), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.x1_5))
            Button(onClick = onKeys, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Icon(DigestIcons.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.x1))
                Text(stringResource(R.string.keys_add))
            }
            return@ThemisCard
        }
        state.activeKey?.let { key ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(DigestIcons.Key, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(Spacing.x1))
                Text(stringResource(R.string.digest_ask_key, key.name), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = onKeys, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_ask_change)) }
            }
            Spacer(Modifier.height(Spacing.x1))
        }
        if (state.step == DigestStep.Preparing) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                MorphingLoader(size = 28.dp)
                Spacer(Modifier.width(Spacing.x1_5))
                Text(stringResource(R.string.digest_preparing), style = MaterialTheme.typography.titleMedium)
            }
        } else {
            Button(onClick = { controller.prepare() }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(stringResource(R.string.digest_prepare))
            }
        }
        Spacer(Modifier.height(Spacing.x1))
        Row(verticalAlignment = Alignment.Top) {
            Icon(DigestIcons.Shield, contentDescription = null, tint = Themis.semantic.moneyIn.fg, modifier = Modifier.padding(top = 2.dp).size(14.dp))
            Spacer(Modifier.width(Spacing.x1))
            Text(stringResource(R.string.digest_ask_caption), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }
    }
}

private val SummaryKind.spanLabel: Int get() = when (this) {
    SummaryKind.MONTH_SO_FAR -> R.string.span_month_so_far
    SummaryKind.DAY -> R.string.span_day
    SummaryKind.WEEK -> R.string.span_week
    SummaryKind.MONTH -> R.string.span_month
}

/** "What Claude sees": full detail or totals only, with what each means and what never goes. */
@Composable
internal fun ScopeChoice(scope: DigestScope, onSelect: (DigestScope) -> Unit) {
    ThemisCard(Modifier.selectableGroup().fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        listOf(
            Triple(DigestScope.FULL_DETAIL, R.string.scope_full_title, R.string.scope_full_body),
            Triple(DigestScope.TOTALS_ONLY, R.string.scope_totals_title, R.string.scope_totals_body),
        ).forEachIndexed { i, (value, title, body) ->
            if (i > 0) RowDivider(inset = 64.dp)
            RadioRow(stringResource(title), stringResource(body), selected = value == scope) { onSelect(value) }
        }
        RowDivider(inset = 0.dp)
        Row(Modifier.padding(Spacing.x2), verticalAlignment = Alignment.Top) {
            Icon(DigestIcons.Shield, contentDescription = null, tint = Themis.semantic.moneyIn.fg, modifier = Modifier.padding(top = 2.dp).size(16.dp))
            Spacer(Modifier.width(Spacing.x1_5))
            Text(stringResource(R.string.scope_never), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RadioRow(title: String, body: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(horizontal = Spacing.x1, vertical = Spacing.x1_5),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(horizontal = Spacing.x1))
        Spacer(Modifier.width(Spacing.x1))
        Column(Modifier.weight(1f).padding(end = Spacing.x1)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ModelRow(model: DigestModel, selected: Boolean, onSelect: () -> Unit) {
    val note = when (model) {
        DigestModel.HAIKU -> R.string.digest_model_cheapest
        DigestModel.SONNET -> R.string.digest_model_stronger
        DigestModel.OPUS -> R.string.digest_model_strongest
    }
    RadioRow(
        model.displayName,
        stringResource(note) + " " + stringResource(R.string.digest_model_price, perMillion(model.inputMicroUsdPerMillion), perMillion(model.outputMicroUsdPerMillion)),
        selected = selected,
        onSelect = onSelect,
    )
}

/** "0.10" for 100,000 micro-dollars. */
internal fun perMillion(microUsd: Long): String {
    val dollars = microUsd / MICRO_PER_DOLLAR
    val cents = (microUsd % MICRO_PER_DOLLAR) / MICRO_PER_CENT
    return "$dollars." + cents.toString().padStart(2, '0')
}

private const val MICRO_PER_DOLLAR = 1_000_000L
private const val MICRO_PER_CENT = MICRO_PER_DOLLAR / 100

/**
 * What went wrong and the way forward. A key, billing or spend-limit failure with another key saved
 * offers that key, never uses it on its own. After a timeout the first request may have been
 * answered and charged, so OK comes first and a new attempt is a deliberate second choice, through
 * a fresh preview, never a silent resend. A key Anthropic refused or could not read points to the keys.
 */
@Composable
private fun FailureNotice(step: DigestStep.Failed, onDismiss: () -> Unit, onRetry: (() -> Unit)?, onFallback: (String) -> Unit, onKeys: () -> Unit) {
    val failure = step.failure
    val fallback = step.fallback
    val title = stringResource(R.string.digest_failed_title)
    val body = stringResource(failure.message)
    val ok = stringResource(R.string.digest_ok)
    if (fallback != null) {
        Notice(title, body, NoticeTone.WARNING, action = stringResource(R.string.digest_try_with, fallback.keyName), onAction = { onFallback(fallback.keyId) }, secondary = ok, onSecondary = onDismiss)
        return
    }
    val keyProblem = failure is DigestFailure.KeyUnreadable || failure == DigestFailure.Call(DigestProblem.KEY_REJECTED)
    if (keyProblem) {
        Notice(title, body, NoticeTone.WARNING, action = stringResource(R.string.keys_title), onAction = { onDismiss(); onKeys() }, secondary = ok, onSecondary = onDismiss)
        return
    }
    val retryable = failure !is DigestFailure.NotStored
    val retryFirst = failure != DigestFailure.Call(DigestProblem.TIMED_OUT)
    val retryLabel = stringResource(
        if (failure == DigestFailure.Call(DigestProblem.TIMED_OUT) || failure == DigestFailure.Stale) R.string.digest_prepare_again else R.string.digest_try_again,
    )
    val retry: (() -> Unit)? = if (retryable && onRetry != null) ({ onDismiss(); onRetry() }) else null
    Notice(
        title,
        body,
        NoticeTone.WARNING,
        action = if (retry != null && retryFirst) retryLabel else ok,
        onAction = if (retry != null && retryFirst) retry else onDismiss,
        secondary = when {
            retry == null -> null
            retryFirst -> ok
            else -> retryLabel
        },
        onSecondary = if (retry != null && !retryFirst) retry else onDismiss,
    )
}

internal val DigestFailure.message: Int get() = when (this) {
    is DigestFailure.Rejected -> R.string.digest_problem_rejected
    DigestFailure.KeyUnreadable -> R.string.digest_problem_key_unreadable
    DigestFailure.KeyBusy -> R.string.digest_problem_key_busy
    DigestFailure.Stale -> R.string.digest_problem_stale
    DigestFailure.NoInsights -> R.string.digest_problem_no_insights
    DigestFailure.NotStored -> R.string.digest_problem_not_stored
    is DigestFailure.Call -> when (problem) {
        DigestProblem.NOT_AVAILABLE -> R.string.digest_problem_not_available
        DigestProblem.KEY_REJECTED -> R.string.digest_problem_key_rejected
        DigestProblem.NOT_PERMITTED -> R.string.digest_problem_not_permitted
        DigestProblem.BILLING -> R.string.digest_problem_billing
        DigestProblem.SPEND_LIMIT -> R.string.digest_problem_spend_limit
        DigestProblem.RATE_LIMITED -> R.string.digest_problem_rate_limited
        DigestProblem.OVERLOADED -> R.string.digest_problem_overloaded
        DigestProblem.SERVER -> R.string.digest_problem_server
        DigestProblem.MODEL_UNAVAILABLE -> R.string.digest_problem_model_unavailable
        DigestProblem.REQUEST_REFUSED -> R.string.digest_problem_request_refused
        DigestProblem.NO_CONNECTION -> R.string.digest_problem_no_connection
        DigestProblem.TIMED_OUT -> R.string.digest_problem_timed_out
        DigestProblem.CUT_SHORT -> R.string.digest_problem_cut_short
        DigestProblem.DECLINED -> R.string.digest_problem_declined
        DigestProblem.BAD_RESPONSE -> R.string.digest_problem_bad_response
    }
}

/** The activity this context belongs to, if any. */
private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** The summaries' side of the wide page at its widest: room for the four tabs on one line, the reading gets the rest. */
private val LIST_PANE_WIDTH = 400.dp

/** The narrowest the summaries' side gets (the unfolded Pixel Fold beside the rail is about 700 dp). */
private val MIN_LIST_WIDTH = 340.dp

/** Below this the reading side would be too narrow to read, so the page stays one column. */
private val MIN_READING_WIDTH = 340.dp
