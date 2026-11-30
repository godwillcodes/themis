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
        Column(
            Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.screenCompact),
            verticalArrangement = Arrangement.spacedBy(Spacing.x2),
        ) {
            Text(
                stringResource(R.string.reading_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (state.warnings > 0) Summary(state.warnings)
            state.senders.forEach { SenderCard(it, today, onOpenReview) }
            Spacer(Modifier.height(Spacing.x2))
        }
    }
}

@Composable
private fun Summary(warnings: Int) {
    val warning = Themis.semantic.warning
    Surface(shape = MaterialTheme.shapes.medium, color = warning.container, contentColor = warning.onContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Spacing.x2), verticalAlignment = Alignment.CenterVertically) {
            Icon(ThemisIcons.Warning, contentDescription = null, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(Spacing.x1_5))
            Text(pluralStringResource(R.plurals.settings_reading_warnings, warnings, warnings), style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun SenderCard(sender: SenderReadingUi, today: LocalDate, onOpenReview: () -> Unit) {
    val warning = Themis.semantic.warning
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.half)) {
            Text(sender.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            StatusPill(sender.status)
            sender.newest?.let { newest ->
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
            Stat(stringResource(R.string.reading_read), sender.read)
            Stat(stringResource(R.string.reading_parsed), sender.transactions)
            Stat(stringResource(R.string.reading_evidence), sender.evidence)
            Stat(stringResource(R.string.reading_ignored), sender.ignored)
            Stat(stringResource(R.string.reading_sensitive), sender.sensitive)
            Stat(stringResource(R.string.reading_unknown), sender.unknown, emphasise = sender.unknown > 0)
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
                FilledTonalButton(onClick = onOpenReview, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.reading_open_review))
                }
            }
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
    Surface(shape = MaterialTheme.shapes.small, color = container, contentColor = content) {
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

/** One count, read by TalkBack as one item: "Became transactions, 1,204". */
@Composable
private fun Stat(label: String, value: Int, emphasise: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = Spacing.x2))
        Text(
            NumberFormat.getIntegerInstance(Locale.UK).format(value),
            style = AmountStyles.Row,
            color = if (emphasise) Themis.semantic.warning.fg else MaterialTheme.colorScheme.onSurface,
        )
    }
}
