package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import codes.godwill.themis.ui.screens.parts.FlowCard
import codes.godwill.themis.ui.screens.parts.IconTile
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.MessageReading
import codes.godwill.themis.ui.model.MessageReadingUi
import codes.godwill.themis.ui.model.ReadingStatus
import codes.godwill.themis.ui.model.SenderReadingUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

/**
 * "Message reading" (Settings): for each sender Themis reads, how many messages came, what became
 * of them, and the newest one's date, so a silent change of wording is noticed. Counts only: no
 * message text is kept, so none is shown. Messages that were not understood open in Review.
 */
@Composable
fun MessageReadingScreen(
    state: MessageReadingUi,
    today: LocalDate,
    onBack: () -> Unit,
    onOpenReview: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)) {
        PageTopBar(stringResource(R.string.reading_title), onBack = onBack)
        Column(Modifier.widthIn(max = Spacing.maxContentWidth)) {
            MessageReadingContent(state, today, onOpenReview)
            Spacer(Modifier.height(Spacing.x3))
        }
    }
}

/** The page's content without its top bar: also the settings detail on a wide screen. */
@Composable
fun MessageReadingContent(state: MessageReadingUi, today: LocalDate, onOpenReview: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(horizontal = Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
        Text(
            stringResource(R.string.reading_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.warnings > 0) Summary(state.warnings)
        state.senders.forEach { SenderCard(it, today, onOpenReview) }
    }
}

@Composable
private fun Summary(warnings: Int) {
    val warning = Themis.semantic.warning
    Surface(shape = RoundedCornerShape(Themis.tokens.shapes.tile), color = warning.container, contentColor = warning.onContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Spacing.x2), verticalAlignment = Alignment.CenterVertically) {
            Icon(ThemisIcons.Warning, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(Spacing.x1_5))
            Text(pluralStringResource(R.plurals.settings_reading_warnings, warnings, warnings), style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun SenderCard(sender: SenderReadingUi, today: LocalDate, onOpenReview: () -> Unit) {
    FlowCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.half)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    ThemisIcons.Message,
                    when (sender.status) {
                        ReadingStatus.WARNING -> Themis.semantic.warning.fg
                        ReadingStatus.OK -> Themis.semantic.moneyIn.fg
                        ReadingStatus.NO_MESSAGES -> Themis.semantic.pending.fg
                    },
                )
                Spacer(Modifier.width(Spacing.x1_5))
                Column(Modifier.weight(1f)) {
                    Text(sender.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                    Spacer(Modifier.height(2.dp))
                    StatusPill(sender.status)
                }
            }
            if (sender.read > 0) {
                Spacer(Modifier.height(Spacing.x1))
                OutcomeBar(sender)
            }
            sender.newest?.let { newest ->
                Spacer(Modifier.height(Spacing.half))
                Text(
                    stringResource(R.string.reading_newest, TimeFormat.day(newest, today)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    sender.newestTransaction?.let { stringResource(R.string.reading_newest_transaction, TimeFormat.day(it, today)) }
                        ?: stringResource(R.string.reading_no_transaction_yet),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(Spacing.x1))
            Stat(stringResource(R.string.reading_read), sender.read, bold = true)
            Stat(stringResource(R.string.reading_parsed), sender.transactions, dot = Themis.semantic.moneyIn.fg)
            Stat(stringResource(R.string.reading_evidence), sender.evidence, dot = Themis.semantic.transfer.fg)
            Stat(stringResource(R.string.reading_ignored), sender.ignored, dot = MaterialTheme.colorScheme.outline)
            Stat(stringResource(R.string.reading_sensitive), sender.sensitive, dot = Themis.semantic.pending.fg)
            Stat(stringResource(R.string.reading_unknown), sender.unknown, emphasise = sender.unknown > 0, dot = Themis.semantic.warning.fg)
            if (sender.unknownRecent > 0) {
                Warning(pluralStringResource(R.plurals.reading_unknown_recent, sender.unknownRecent, sender.unknownRecent, MessageReading.RECENT_DAYS))
            } else if (sender.unknownWaiting > 0) {
                Warning(pluralStringResource(R.plurals.reading_unknown_waiting, sender.unknownWaiting, sender.unknownWaiting))
            }
            sender.quietDays?.let { days -> Warning(pluralStringResource(R.plurals.reading_quiet, days, days)) }
            // The same silence on the transactions alone is said once, by the line above.
            if (sender.quietDays == null) {
                sender.transactionQuietDays?.let { days -> Warning(pluralStringResource(R.plurals.reading_quiet_transactions, days, days)) }
            }
            if (sender.ignoredRising) Warning(pluralStringResource(R.plurals.reading_ignored_rising, MessageReading.RECENT_DAYS, MessageReading.RECENT_DAYS))
            if (sender.unknownWaiting > 0) {
                Spacer(Modifier.height(Spacing.x1))
                FilledTonalButton(onClick = onOpenReview, shape = CircleShape, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.reading_open_review))
                }
            }
        }
    }
}

/**
 * What became of the sender's messages, as one bar drawn to scale: transactions, confirmations,
 * set aside, codes, not understood, each in the colour of its dot below. Decorative: the counts
 * under it say the same in words.
 */
@Composable
private fun OutcomeBar(sender: SenderReadingUi) {
    val parts = listOf(
        sender.transactions to Themis.semantic.moneyIn.fg,
        sender.evidence to Themis.semantic.transfer.fg,
        sender.ignored to MaterialTheme.colorScheme.outline,
        sender.sensitive to Themis.semantic.pending.fg,
        sender.unknown to Themis.semantic.warning.fg,
    ).filter { it.first > 0 }
    val total = parts.sumOf { it.first }.coerceAtLeast(1)
    val gap = MaterialTheme.colorScheme.surface
    Canvas(Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).clearAndSetSemantics {}) {
        var x = 0f
        parts.forEach { (n, color) ->
            val w = size.width * n / total
            drawRect(color, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Size(w, size.height))
            x += w
            if (x < size.width) drawRect(gap, androidx.compose.ui.geometry.Offset(x - 1f, 0f), androidx.compose.ui.geometry.Size(2f, size.height))
        }
    }
}

/** One reason the sender needs a look, in the warning colour. */
@Composable
private fun Warning(text: String) {
    Spacer(Modifier.height(Spacing.x1))
    Text(text, style = MaterialTheme.typography.bodyMedium, color = Themis.semantic.warning.fg)
}

/**
 * "Reading normally", "Needs a look" or "No messages yet", in form as well as text: a tinted pill
 * with an icon. A sender that has sent nothing gets a neutral pill: nothing is known either way.
 */
@Composable
private fun StatusPill(status: ReadingStatus) {
    val warning = Themis.semantic.warning
    val (container, content) = when (status) {
        ReadingStatus.WARNING -> warning.container to warning.onContainer
        ReadingStatus.OK -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        ReadingStatus.NO_MESSAGES -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = CircleShape, color = container, contentColor = content) {
        Row(Modifier.padding(horizontal = Spacing.x1, vertical = Spacing.half), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (status) {
                    ReadingStatus.WARNING -> ThemisIcons.Warning
                    ReadingStatus.OK -> ThemisIcons.Check
                    ReadingStatus.NO_MESSAGES -> ThemisIcons.Message
                },
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(Spacing.half))
            Text(
                stringResource(
                    when (status) {
                        ReadingStatus.WARNING -> R.string.reading_status_warning
                        ReadingStatus.OK -> R.string.reading_status_ok
                        ReadingStatus.NO_MESSAGES -> R.string.reading_none_yet
                    },
                ),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** One count, read by TalkBack as one item: "Became transactions, 1,204". The dot matches the bar above. */
@Composable
private fun Stat(label: String, value: Int, emphasise: Boolean = false, dot: androidx.compose.ui.graphics.Color? = null, bold: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 28.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != null) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
            Spacer(Modifier.width(Spacing.x1))
        }
        Text(
            label,
            style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f).padding(end = Spacing.x2),
        )
        Text(
            NumberFormat.getIntegerInstance(Locale.UK).format(value),
            style = AmountStyles.Row,
            color = if (emphasise) Themis.semantic.warning.fg else MaterialTheme.colorScheme.onSurface,
        )
    }
}
