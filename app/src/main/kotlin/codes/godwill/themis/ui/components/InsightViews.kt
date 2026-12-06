package codes.godwill.themis.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.InsightRenderer
import codes.godwill.themis.ui.format.InsightWords
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.PercentFormat
import codes.godwill.themis.ui.format.RenderedInsight
import codes.godwill.themis.ui.format.ResourceWords
import codes.godwill.themis.ui.format.Segment
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.BarListKind
import codes.godwill.themis.ui.model.BarListUi
import codes.godwill.themis.ui.model.BarUi
import codes.godwill.themis.ui.model.ConfidenceNote
import codes.godwill.themis.ui.model.ObservationUi
import codes.godwill.themis.ui.model.SmallChartUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.draw.clip
import codes.godwill.themis.ui.theme.ThemisIcons
import java.time.LocalDate

/** The words observations need, from resources. [today] decides when a date shows its year. */
@Composable
fun rememberInsightWords(today: LocalDate): InsightWords {
    val resources = LocalContext.current.resources
    return remember(resources, today) { ResourceWords(resources, today) }
}

/**
 * An observation as a sentence. Every figure in it is drawn in tabular numerals and is a link to
 * the entries behind it; a comparison on thin data keeps its figures at body weight, so it does
 * not read as a finding. TalkBack reads amounts as words.
 */
@Composable
fun ObservationText(
    rendered: RenderedInsight,
    emphasised: Boolean,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    val figureColor = if (emphasised) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val valueStyle = SpanStyle(
        fontWeight = if (emphasised) FontWeight.SemiBold else FontWeight.Medium,
        fontFeatureSettings = NUMERIC_FEATURES,
        color = figureColor,
    )
    val linkStyles = TextLinkStyles(style = valueStyle.copy(textDecoration = TextDecoration.Underline))
    val text: AnnotatedString = buildAnnotatedString {
        rendered.segments.forEach { s ->
            when (s) {
                is Segment.Text -> append(s.text)
                is Segment.Value -> {
                    val id = s.figureId
                    if (id != null) {
                        withLink(LinkAnnotation.Clickable(id, linkStyles) { onOpenFigure(id) }) { append(s.text) }
                    } else {
                        withStyle(valueStyle) { append(s.text) }
                    }
                }
            }
        }
    }
    Text(
        text,
        style = style,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.semantics { contentDescription = rendered.spoken },
    )
}

/**
 * "Early days: based on 49 days" when the history is short, or "Based on 3 payments" when the
 * history is long but few entries stand behind it; quietly, for an observation on thin data.
 */
@Composable
fun ConfidenceNoteLabel(note: ConfidenceNote, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(ThemisIcons.Pending, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(Spacing.half))
        Text(
            when (note) {
                is ConfidenceNote.EarlyDays -> pluralStringResource(R.plurals.insights_early_days, note.days, note.days)
                is ConfidenceNote.FewEntries -> pluralStringResource(R.plurals.insights_few_entries, note.entries, note.entries)
            },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * One observation with its figures as chips: each chip is a full 48 dp target that opens the
 * entries behind that amount, so an inline link is never the only way in. [counts] gives how
 * many entries each figure opens. In the headline it sits on a tinted card; in a section, flat.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ObservationCard(
    observation: ObservationUi,
    words: InsightWords,
    counts: (String) -> Int,
    onOpenFigure: (String) -> Unit,
    modifier: Modifier = Modifier,
    headline: Boolean = false,
) {
    val rendered = remember(observation, words) { InsightRenderer.render(observation, words) } ?: return
    val body = @Composable {
        Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
            ObservationText(
                rendered,
                emphasised = observation.emphasised,
                onOpenFigure = onOpenFigure,
                style = if (headline && observation.emphasised) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            )
            observation.note?.let { ConfidenceNoteLabel(it) }
            val openable = observation.openable()
            if (openable.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                    openable.forEach { (_, money) -> FigureChip(money.amount, counts(money.figureId!!)) { onOpenFigure(money.figureId) } }
                }
            }
        }
    }
    if (headline) {
        ThemisCard(modifier.fillMaxWidth(), raised = observation.emphasised, contentPadding = PaddingValues(0.dp)) { body() }
    } else {
        Box(modifier.fillMaxWidth()) { body() }
    }
}

/** A chip with an amount that opens the [count] entries behind it, in the skin's chip colours. A 48 dp target. */
@Composable
fun FigureChip(amount: UiMoney, count: Int, onClick: () -> Unit) {
    val spoken = pluralStringResource(R.plurals.insights_open_entries, count, count, SpokenMoney.amount(amount))
    val look = Themis.look
    Box(
        Modifier
            .heightIn(min = Spacing.touchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .heightIn(min = 32.dp)
                .clip(CircleShape)
                .background(look.chip)
                .border(1.dp, look.chipBorder, CircleShape)
                .padding(start = Spacing.x1_5, end = Spacing.x1),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(MoneyFormat.format(amount), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = NUMERIC_FEATURES), color = look.onChip)
            Spacer(Modifier.width(Spacing.half))
            Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = look.onChip, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * A horizontal bar list drawn to scale: each bar's length is its amount against the largest, and
 * each row says its amount and share in text, so the bars never carry meaning alone. Each row
 * opens the entries behind its amount.
 */
@Composable
fun BarList(list: BarListUi, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    val unlabelled = stringResource(R.string.insights_unlabelled)
    // Habits are ranked by how often, so their bars are drawn to that scale; the rest by amount.
    val measure: (BarUi) -> Long = if (list.kind == BarListKind.HABITS) { b -> (b.count ?: 0).toLong() } else { b -> b.amount.minor }
    val max = list.bars.maxOfOrNull(measure)?.coerceAtLeast(1L) ?: 1L
    Column(modifier.fillMaxWidth()) {
        Text(
            stringResource(list.kind.title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        )
        list.bars.forEach { bar -> BarRow(list.kind, bar, bar.label ?: unlabelled, measure(bar), max, onOpenFigure) }
    }
}

@Composable
private fun BarRow(kind: BarListKind, bar: BarUi, label: String, value: Long, max: Long, onOpenFigure: (String) -> Unit) {
    val details = buildList {
        if (bar.shareBp > 0) add(PercentFormat.share(bar.shareBp))
        bar.count?.let { add(pluralStringResource(R.plurals.count_payments, it, it)) }
        bar.typical?.let { add(stringResource(R.string.insights_bar_typical, MoneyFormat.format(it))) }
        bar.note?.let { add(stringResource(R.string.insights_bar_noted, MoneyFormat.format(it))) }
    }
    val spokenDetails = buildList {
        if (bar.shareBp > 0) add(PercentFormat.share(bar.shareBp))
        bar.count?.let { add(pluralStringResource(R.plurals.count_payments, it, it)) }
        bar.typical?.let { add(stringResource(R.string.insights_bar_typical, SpokenMoney.amount(it))) }
        bar.note?.let { add(stringResource(R.string.insights_bar_noted, SpokenMoney.amount(it))) }
    }
    val description = (listOf(label, SpokenMoney.amount(bar.amount)) + spokenDetails).joinToString(", ")
    val fraction = (value.coerceAtLeast(0L).toDouble() / max).toFloat().coerceIn(0f, 1f)
    val id = bar.figureId
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (id != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.summary_open_figure)) { onOpenFigure(id) } else Modifier)
            .clearAndSetSemantics { contentDescription = description }
            .heightIn(min = Spacing.touchTarget)
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color = if (bar.label == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Spacing.x1))
            AmountText(bar.amount, style = AmountStyles.Small)
        }
        Spacer(Modifier.height(Spacing.half))
        ScaleBar(fraction, muted = bar.label == null && kind != BarListKind.PLACES)
        if (details.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.half))
            Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A bar on its track, in the skin's chart accent. Spending with no category is drawn in the outline colour. */
@Composable
fun ScaleBar(fraction: Float, modifier: Modifier = Modifier, muted: Boolean = false) {
    val fill = if (muted) MaterialTheme.colorScheme.outline else Themis.look.chartAccent
    val track = Themis.look.chartTrack
    Box(modifier.fillMaxWidth().height(8.dp).background(track, CircleShape)) {
        if (fraction > 0f) {
            // A sliver still shows: at least the bar's height, so a small amount is not invisible.
            Box(Modifier.widthIn(min = 8.dp).fillMaxWidth(fraction).fillMaxHeight().background(fill, CircleShape))
        }
    }
}

/**
 * Seven bars, Monday first, to scale against the busiest day. Each day with spending opens its
 * entries. Every bar is described in text for TalkBack.
 */
@Composable
fun WeekChart(chart: SmallChartUi, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    val max = chart.bars.maxOfOrNull { it.amount.minor }?.coerceAtLeast(1L) ?: 1L
    val nothing = stringResource(R.string.insights_chart_none)
    val look = Themis.look
    val glow = Themis.tokens.skin == Skin.NOIR
    // One highlight only: on a tie, the first of the busiest days.
    val highlighted = busiestIndex(chart.bars.map { it.amount.minor })
    val track = look.chartTrack
    Column(modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
        ChartTitle(stringResource(chart.kind.title))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.half)) {
            chart.bars.forEachIndexed { i, bar ->
                val label = bar.label.orEmpty()
                val spoken = stringResource(R.string.insights_chart_item, label, if (bar.amount.minor > 0) SpokenMoney.amount(bar.amount) else nothing)
                val id = bar.figureId
                Column(
                    Modifier
                        .weight(1f)
                        .then(if (id != null) Modifier.clickable(role = Role.Button) { onOpenFigure(id) } else Modifier)
                        .clearAndSetSemantics { contentDescription = spoken }
                        .heightIn(min = Spacing.touchTarget),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val fraction = (bar.amount.minor.coerceAtLeast(0L).toDouble() / max).toFloat()
                    // The busiest day takes the highlight; the rest the skin's chart accent.
                    val fill = if (i == highlighted) look.chartHighlight else look.chartAccent
                    Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
                        val w = size.width * 0.6f
                        val x = (size.width - w) / 2f
                        val r = CornerRadius(w / 4f, w / 4f)
                        drawRoundRect(track, Offset(x, 0f), Size(w, size.height), r)
                        if (fraction > 0f) {
                            val h = (size.height * fraction).coerceAtLeast(w / 2f)
                            if (glow && i == highlighted) {
                                // Noir: the busiest day glows like an ember; the rest stay quiet.
                                val g = 6.dp.toPx()
                                drawRoundRect(fill.copy(alpha = 0.22f), Offset(x - g, size.height - h - g), Size(w + 2 * g, h + 2 * g), CornerRadius(w / 4f + g))
                            }
                            drawRoundRect(fill, Offset(x, size.height - h), Size(w, h), r)
                        }
                    }
                    Spacer(Modifier.height(Spacing.half))
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

/**
 * Twenty-four thin bars, midnight first, to scale against the busiest hour, labelled every six
 * hours. Too narrow to tap; the busiest hours are said in text for TalkBack.
 */
@Composable
fun HourChart(chart: SmallChartUi, modifier: Modifier = Modifier) {
    val max = chart.bars.maxOfOrNull { it.amount.minor }?.coerceAtLeast(1L) ?: 1L
    val fill = Themis.look.chartAccent
    val track = Themis.look.chartTrack
    val busiest = chart.bars.withIndex().filter { it.value.amount.minor > 0 }.sortedByDescending { it.value.amount.minor }.take(3)
        .map { (h, bar) -> stringResource(R.string.insights_chart_item, stringResource(R.string.insights_chart_hour, "%02d".format(h)), SpokenMoney.amount(bar.amount)) }
    val description = stringResource(R.string.insights_chart_hours_spoken, busiest.joinToString("; "))
    Column(modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
        ChartTitle(stringResource(chart.kind.title))
        Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT).clearAndSetSemantics { contentDescription = description }) {
            val n = chart.bars.size
            val slot = size.width / n
            val w = slot * 0.6f
            chart.bars.forEachIndexed { i, bar ->
                val x = i * slot + (slot - w) / 2f
                val r = CornerRadius(w / 2f, w / 2f)
                drawRoundRect(track, Offset(x, 0f), Size(w, size.height), r)
                val fraction = (bar.amount.minor.coerceAtLeast(0L).toDouble() / max).toFloat()
                if (fraction > 0f) {
                    val h = (size.height * fraction).coerceAtLeast(w)
                    drawRoundRect(fill, Offset(x, size.height - h), Size(w, h), r)
                }
            }
        }
        Spacer(Modifier.height(Spacing.half))
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            listOf(0, 6, 12, 18).forEach { h ->
                Text(
                    stringResource(R.string.insights_chart_hour, "%02d".format(h)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ChartTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = Spacing.x1).semantics { heading() },
    )
}

private val CHART_HEIGHT = 88.dp

/**
 * Progress toward a target: the labelled share as a filled bar, with a tick at the target. The
 * text beside it says the same, so the bar is never the only signal.
 */
@Composable
fun CoverageBar(coveredBp: Int, targetBp: Int?, modifier: Modifier = Modifier) {
    val fill = Themis.look.chartAccent
    val track = Themis.look.chartTrack
    val tick = MaterialTheme.colorScheme.onSurfaceVariant
    val tickWidth = with(LocalDensity.current) { 2.dp.toPx() }
    val covered = (coveredBp / 10_000f).coerceIn(0f, 1f)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(12.dp)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(covered, 0f..1f) },
    ) {
        val r = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(track, cornerRadius = r)
        if (covered > 0f) drawRoundRect(fill, size = Size((size.width * covered).coerceAtLeast(size.height), size.height), cornerRadius = r)
        if (targetBp != null) {
            val x = size.width * (targetBp / 10_000f) - tickWidth / 2f
            drawRect(tick, Offset(x, -size.height * 0.35f), Size(tickWidth, size.height * 1.7f))
        }
    }
}

/** A quiet confirmation: a check in a tinted circle and a line of text. No animation, no confetti. */
@Composable
fun CalmConfirmation(title: String, body: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(Spacing.x2), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(32.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(ThemisIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(Spacing.x1_5))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(Spacing.half))
                Text(body, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** The one bar a chart highlights: the first of the largest positive amounts, or -1 when none is above zero. */
internal fun busiestIndex(amounts: List<Long>): Int {
    var best = -1
    amounts.forEachIndexed { i, a -> if (a > 0 && (best < 0 || a > amounts[best])) best = i }
    return best
}
