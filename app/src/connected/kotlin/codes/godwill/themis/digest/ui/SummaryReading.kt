package codes.godwill.themis.digest.ui

import codes.godwill.themis.ui.screens.parts.RowDivider
import androidx.compose.foundation.layout.PaddingValues
import codes.godwill.themis.ui.components.ThemisCard
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import codes.godwill.themis.R
import codes.godwill.themis.core.digest.SummaryKind
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.digest.StoredDigest
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// ---- Reading a summary ---------------------------------------------------------------------------

/**
 * A summary, laid out to be read: a masthead in the skin's hero colours (what it is, the stretch it
 * covers, when it was made), then each observation numbered, the first set large as the lede, each
 * rising into place in turn, and a colophon that says where the figures come from and what the
 * checks left out. The figures inside the observations are set a weight heavier and read aloud as
 * spoken amounts; the words themselves are shown exactly as kept.
 */
@Composable
internal fun SummaryReading(
    digest: StoredDigest,
    justMade: Boolean,
    onBack: (() -> Unit)?,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    // Played the first time this summary is opened here; a fold, a rotation or a recomposition keeps it still.
    var played by rememberSaveable(digest.id) { mutableStateOf(false) }
    // Decided once per summary: the recomposition that marks it played must not cancel the rise.
    val play = remember(digest.id) { !played }
    androidx.compose.runtime.LaunchedEffect(digest.id) { played = true }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (onBack != null) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = Spacing.half), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(ThemisIcons.Back, contentDescription = stringResource(R.string.back)) }
            }
        } else {
            Spacer(Modifier.height(Spacing.x2))
        }
        Column(Modifier.widthIn(max = READING_MEASURE).padding(horizontal = Spacing.x2)) {
            Masthead(Modifier.riseIn(0, play)) {
                val hero = Themis.tokens.hero
                Kicker(
                    stringResource(if (digest.automatic) R.string.reading_kicker_morning else R.string.reading_kicker_on_demand),
                    color = hero.accent,
                    icon = if (digest.automatic) DigestIcons.Sunrise else DigestIcons.Spark,
                )
                Spacer(Modifier.height(Spacing.x1_5))
                Text(
                    stringResource(digest.kind.title),
                    style = MaterialTheme.typography.displaySmall,
                    color = hero.content,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(Spacing.x1))
                Text(SummaryDates.dateline(digest), style = MaterialTheme.typography.titleMedium, color = hero.content)
                Spacer(Modifier.height(Spacing.half))
                Text(
                    stringResource(R.string.reading_made_at, SummaryDates.madeFull(digest.madeAtMs)) + "  ·  " +
                        pluralStringResource(R.plurals.history_observations, digest.observations.size, digest.observations.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = hero.contentMuted,
                )
                if (justMade) {
                    Spacer(Modifier.height(Spacing.x2))
                    Surface(shape = CircleShape, color = hero.accent.copy(alpha = 0.16f), contentColor = hero.content) {
                        Row(
                            Modifier.padding(horizontal = Spacing.x1_5, vertical = Spacing.x1).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(ThemisIcons.Check, contentDescription = null, tint = hero.accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(Spacing.x1))
                            Text(stringResource(R.string.digest_ready_announce), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.x4))
            digest.observations.forEachIndexed { i, line ->
                Observation(i, digest.observations.size, line, Modifier.riseIn(i + 1, play))
            }
            Spacer(Modifier.height(Spacing.x3))
            Colophon(digest, Modifier.riseIn(digest.observations.size + 1, play))
            Spacer(Modifier.height(Spacing.x1))
            TextButton(onClick = { confirm = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                Icon(DigestIcons.Bin, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.x1))
                Text(stringResource(R.string.reading_remove))
            }
            Spacer(Modifier.height(Spacing.x4))
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            icon = { Icon(DigestIcons.Bin, contentDescription = null) },
            title = { Text(stringResource(R.string.digest_clear_title)) },
            text = { Text(stringResource(R.string.digest_clear_body)) },
            confirmButton = { TextButton(onClick = { confirm = false; onRemove() }) { Text(stringResource(R.string.history_remove)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.reading_keep)) } },
        )
    }
}

/** One observation: its number in the accent, a hairline, and the words; the first is the lede, set large. */
@Composable
private fun Observation(index: Int, count: Int, text: String, modifier: Modifier) {
    val lede = index == 0
    val emphasis = SpanStyle(fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
    val styled = remember(text, emphasis) { ObservationText.styled(text, emphasis) }
    val spoken = remember(text) { ObservationText.spoken(text) }
    val position = stringResource(R.string.reading_number, index + 1, count)
    Column(modifier.fillMaxWidth().padding(bottom = if (lede) Spacing.x4 else Spacing.x3)) {
        ObservationNumber(index + 1)
        Spacer(Modifier.height(Spacing.x1_5))
        Text(
            styled,
            style = if (lede) {
                MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Normal, lineHeight = 34.sp)
            } else {
                MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 28.sp)
            },
            color = if (lede) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
            modifier = Modifier.semantics { contentDescription = "$position. $spoken" },
        )
    }
}

/**
 * The number over an observation, dressed by the skin: Ink sets it in the red over a hairline,
 * like a printed page; Noir lights it in the ember with a rule that fades out; Bold puts it in a
 * red pebble on a heavier rule.
 */
@Composable
private fun ObservationNumber(n: Int) {
    val t = Themis.tokens
    val c = MaterialTheme.colorScheme
    val label = n.toString().padStart(2, '0')
    val numberStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clearAndSetSemantics {}) {
        when (t.skin) {
            Skin.INK -> {
                Text(label, style = numberStyle, color = c.primary)
                Spacer(Modifier.width(Spacing.x1_5))
                HorizontalDivider(Modifier.weight(1f), color = c.outlineVariant)
            }
            Skin.NOIR -> {
                Text(label, style = numberStyle, color = if (t.dark) t.hero.accent else c.primary)
                Spacer(Modifier.width(Spacing.x1_5))
                Box(
                    Modifier.weight(1f).height(1.dp).background(
                        Brush.horizontalGradient(listOf((if (t.dark) t.hero.accent else c.primary).copy(alpha = 0.6f), Color.Transparent)),
                    ),
                )
            }
            Skin.BOLD -> {
                Box(Modifier.clip(CircleShape).background(c.primary).padding(horizontal = Spacing.x1_5, vertical = 2.dp)) {
                    Text(label, style = numberStyle, color = c.onPrimary)
                }
                Spacer(Modifier.width(Spacing.x1))
                Box(Modifier.weight(1f).height(2.dp).clip(CircleShape).background(c.primary.copy(alpha = 0.25f)))
            }
        }
    }
}

/** Where the figures come from, what the checks left out, when and with what it was made, and its cost. */
@Composable
private fun Colophon(digest: StoredDigest, modifier: Modifier) {
    ThemisCard(modifier.fillMaxWidth(), contentPadding = PaddingValues(Spacing.x2)) {
        Row(verticalAlignment = Alignment.Top) {
            GlyphDisc(DigestIcons.Shield, Themis.semantic.moneyIn.container, Themis.semantic.moneyIn.onContainer)
            Spacer(Modifier.width(Spacing.x2))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(stringResource(R.string.reading_figures_title), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(Spacing.half))
                Text(stringResource(R.string.reading_figures_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(Spacing.x1))
                val checks = if (digest.dropped == 0) {
                    pluralStringResource(R.plurals.reading_checks_all, digest.observations.size, digest.observations.size)
                } else {
                    pluralStringResource(R.plurals.reading_checks_dropped, digest.dropped, digest.dropped)
                }
                Text(checks, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.height(Spacing.x2))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        Spacer(Modifier.height(Spacing.x1_5))
        Column(Modifier.semantics(mergeDescendants = true) {}) {
            Text(
                stringResource(R.string.reading_words_by, DigestModel.byId(digest.modelId).displayName),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            digest.costMicroUsd?.let(CostEstimate::formatUsd)?.let { cost ->
                Text(stringResource(R.string.digest_cost, cost), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The wide screen's reading pane before a summary is chosen, or when there is none yet. */
@Composable
internal fun ReadingPaneEmpty(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(Spacing.x4), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        GlyphDisc(DigestIcons.Spark, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, size = 72.dp)
        Spacer(Modifier.height(Spacing.x3))
        Text(stringResource(R.string.reading_pane_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
        Spacer(Modifier.height(Spacing.x1))
        Text(
            stringResource(R.string.reading_pane_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 360.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

// ---- The summaries ---------------------------------------------------------------------------------

/** The tabs of the summaries, in the order the owner meets them. */
internal val SummaryTabs = listOf(SummaryKind.DAY, SummaryKind.WEEK, SummaryKind.MONTH, SummaryKind.MONTH_SO_FAR)

/**
 * The kept summaries by span: a segmented row of tabs, then the issues of that span, newest first,
 * each opening its reading view. [selectedId] marks the one open beside the list on a wide screen.
 */
@Composable
internal fun Summaries(
    history: List<StoredDigest>,
    tab: SummaryKind,
    onTab: (SummaryKind) -> Unit,
    selectedId: String?,
    onOpen: (StoredDigest) -> Unit,
) {
    DigestSectionTitle(stringResource(R.string.history_section))
    Spacer(Modifier.height(Spacing.x1))
    SegmentedTabs(tab, onTab)
    Spacer(Modifier.height(Spacing.x1_5))
    val list = history.filter { it.kind == tab }
    if (list.isEmpty()) {
        ThemisCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphDisc(if (tab == SummaryKind.MONTH_SO_FAR) DigestIcons.Spark else DigestIcons.Sunrise, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                Spacer(Modifier.width(Spacing.x2))
                Text(stringResource(tab.emptyText), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            }
        }
        return
    }
    ThemisCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
        list.forEachIndexed { i, d ->
            if (i > 0) RowDivider(inset = 84.dp)
            SummaryRow(d, selected = d.id == selectedId, onClick = { onOpen(d) })
        }
    }
}

private val SummaryKind.emptyText: Int get() = when (this) {
    SummaryKind.DAY -> R.string.history_empty_day
    SummaryKind.WEEK -> R.string.history_empty_week
    SummaryKind.MONTH -> R.string.history_empty_month
    SummaryKind.MONTH_SO_FAR -> R.string.history_empty_on_demand
}

/** Day, Week, Month, On demand: one pill sliding between them, each a 48 dp target. */
@Composable
private fun SegmentedTabs(selected: SummaryKind, onSelect: (SummaryKind) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(CircleShape).background(c.surfaceContainerHigh).padding(Spacing.half).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.half),
    ) {
        for (kind in SummaryTabs) {
            val on = kind == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = Spacing.touchTarget)
                    .clip(CircleShape)
                    .background(if (on) c.surface else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { onSelect(kind) }
                    .padding(horizontal = 2.dp, vertical = Spacing.x1),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(kind.tabLabel),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) c.onSurface else c.onSurfaceVariant,
                    maxLines = 2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

private val SummaryKind.tabLabel: Int get() = when (this) {
    SummaryKind.DAY -> R.string.history_tab_day
    SummaryKind.WEEK -> R.string.history_tab_week
    SummaryKind.MONTH -> R.string.history_tab_month
    SummaryKind.MONTH_SO_FAR -> R.string.history_tab_on_demand
}

/** One summary in the list: a date tile, its title and stretch, the lede's first lines, and "Morning" when it came by itself. */
@Composable
private fun SummaryRow(digest: StoredDigest, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val tile = SummaryDates.tile(digest)
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) c.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.history_open), onClick = onClick)
            .padding(horizontal = Spacing.x2, vertical = Spacing.x2),
        verticalAlignment = Alignment.Top,
    ) {
        Column(
            Modifier.width(52.dp).clip(RoundedCornerShape(Themis.tokens.shapes.tile)).background(c.primaryContainer).padding(vertical = Spacing.x1).clearAndSetSemantics {},
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(tile.top, style = MaterialTheme.typography.labelSmall, color = c.onPrimaryContainer)
            Text(tile.big, style = MaterialTheme.typography.titleLarge, color = c.onPrimaryContainer, maxLines = 1)
        }
        Spacer(Modifier.width(Spacing.x2))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(digest.kind.title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
                if (digest.automatic) {
                    Spacer(Modifier.width(Spacing.x1))
                    Surface(shape = CircleShape, color = c.tertiaryContainer, contentColor = c.onTertiaryContainer) {
                        Row(Modifier.padding(horizontal = Spacing.x1, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(DigestIcons.Sunrise, contentDescription = null, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(Spacing.half))
                            Text(stringResource(R.string.history_morning), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Text(SummaryDates.dateline(digest), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            digest.observations.firstOrNull()?.let { lede ->
                Spacer(Modifier.height(Spacing.half))
                Text(lede, style = MaterialTheme.typography.bodyMedium, color = c.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

internal val SummaryKind.title: Int get() = when (this) {
    SummaryKind.DAY -> R.string.morning_title_day
    SummaryKind.WEEK -> R.string.morning_title_week
    SummaryKind.MONTH -> R.string.morning_title_month
    SummaryKind.MONTH_SO_FAR -> R.string.morning_title_month_so_far
}

/** The reading measure: about 70 characters of body text, the comfortable line for long reading. */
internal val READING_MEASURE = 640.dp

// ---- Pure helpers ---------------------------------------------------------------------------------

/**
 * The words of an observation, set and spoken. The words are never changed: only the app's own
 * figures ("KSh 1,234", "KSh 1,234.50", "+KSh 120", "-KSh 120", "12%") are found again, to be set a
 * weight heavier and read aloud as spoken amounts. Pure, so it is tested.
 */
internal object ObservationText {
    private val AMOUNT = Regex("""([+\-−]?)KSh ([0-9]{1,3}(?:,[0-9]{3})*)(?:\.([0-9]{2}))?""")
    private val FIGURE = Regex("""[+\-−]?KSh [0-9]{1,3}(?:,[0-9]{3})*(?:\.[0-9]{2})?|[+\-\u2212]?[0-9]+(?:\.[0-9]+)?%""")

    fun styled(text: String, emphasis: SpanStyle): AnnotatedString = buildAnnotatedString {
        var at = 0
        for (m in FIGURE.findAll(text)) {
            append(text, at, m.range.first)
            // A no-break space keeps "KSh" with its figure at the end of a line.
            withStyle(emphasis) { append(m.value.replace(' ', '\u00A0')) }
            at = m.range.last + 1
        }
        append(text, at, text.length)
    }

    /** The text with each shilling amount spelled out ("one thousand two hundred and thirty-four shillings"). */
    fun spoken(text: String): String = AMOUNT.replace(text) { m ->
        val (sign, whole, cents) = m.destructured
        val shillings = whole.replace(",", "").toLongOrNull() ?: return@replace m.value
        val minor = runCatching { Math.addExact(Math.multiplyExact(shillings, 100L), cents.ifEmpty { "0" }.toLong()) }.getOrNull() ?: return@replace m.value
        val words = SpokenMoney.amount(UiMoney(minor))
        when (sign) {
            "+" -> "plus $words"
            "-", "−" -> "minus $words"
            else -> words
        }
    }
}

/** The dates a summary shows, in Nairobi time and the app's British English style. Pure, so it is tested. */
internal object SummaryDates {
    private val NAIROBI: ZoneId = ZoneId.of("Africa/Nairobi")
    private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.UK)
    private val D = DateTimeFormatter.ofPattern("d", Locale.UK)
    private val D_MON = DateTimeFormatter.ofPattern("d MMM", Locale.UK)
    private val D_MON_Y = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK)
    private val MON = DateTimeFormatter.ofPattern("MMM", Locale.UK)
    private val DOW = DateTimeFormatter.ofPattern("EEE", Locale.UK)
    private val FULL = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.UK)

    private fun parse(s: String?): LocalDate? = s?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    /** "Saturday 5 December 2026", "30 Nov – 6 Dec 2026", "November 2026", "1 – 20 Nov 2026". */
    fun dateline(d: StoredDigest): String {
        val from = parse(d.from)
        val to = parse(d.to)
        if (d.kind == SummaryKind.MONTH) {
            val month = to ?: runCatching { YearMonth.parse(d.month).atEndOfMonth() }.getOrNull()
            return month?.let(MONTH::format) ?: d.month
        }
        return when {
            from != null && to != null && from == to -> DAY.format(from)
            from != null && to != null -> range(from, to)
            else -> runCatching { MONTH.format(YearMonth.parse(d.month)) }.getOrDefault(d.month)
        }
    }

    fun range(from: LocalDate, to: LocalDate): String = when {
        from.year != to.year -> "${D_MON_Y.format(from)} – ${D_MON_Y.format(to)}"
        from.month != to.month -> "${D_MON.format(from)} – ${D_MON_Y.format(to)}"
        else -> "${D.format(from)} – ${D_MON_Y.format(to)}"
    }

    /** "6 Dec 2026, 08:00". */
    fun madeFull(ms: Long): String = FULL.format(Instant.ofEpochMilli(ms).atZone(NAIROBI))

    /** The list's date tile: a small line over a big one. */
    data class Tile(val top: String, val big: String)

    fun tile(d: StoredDigest): Tile {
        val to = parse(d.to) ?: runCatching { YearMonth.parse(d.month).atEndOfMonth() }.getOrNull()
            ?: Instant.ofEpochMilli(d.madeAtMs).atZone(NAIROBI).toLocalDate()
        return when (d.kind) {
            SummaryKind.MONTH -> Tile(to.year.toString(), MON.format(to))
            SummaryKind.DAY -> Tile(DOW.format(to).uppercase(Locale.UK), D.format(to))
            SummaryKind.WEEK, SummaryKind.MONTH_SO_FAR -> Tile(MON.format(to).uppercase(Locale.UK), D.format(to))
        }
    }
}
