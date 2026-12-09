package codes.godwill.themis.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.places.LocalPlaces
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.ButtonEmphasis
import codes.godwill.themis.ui.components.CategoryGlyph
import codes.godwill.themis.ui.components.ListPosition
import codes.godwill.themis.ui.components.ProviderMonogram
import codes.godwill.themis.ui.components.SemanticAvatar
import codes.godwill.themis.ui.components.ThemisButton
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.TreatmentChip
import codes.godwill.themis.ui.components.amountColor
import codes.godwill.themis.ui.components.provisional
import codes.godwill.themis.ui.components.sharedAmount
import codes.godwill.themis.ui.components.sharedContainer
import codes.godwill.themis.ui.components.skinBackdrop
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.format.displayName
import codes.godwill.themis.ui.model.TransactionDetailUi
import codes.godwill.themis.ui.model.TreatmentUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * One transaction in full, as a short story: who and when, the amount large, how it counts; then
 * the one thing to do here (say what it was for); then the facts in one card (when, account and
 * how it is checked, balance, fee, references); then the other side of a transfer or the payment
 * a refund undoes; then the messages it was built from (a count and template names, never text).
 *
 * Its container is the row's, grown (container transform) in the single-column layout. [onBack]
 * is null in the two-pane layout, where the list stays visible.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransactionDetailScreen(
    detail: TransactionDetailUi,
    onCategoryClick: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
    /** "Yes, a ride" on a first-time send ([TransactionDetailUi.askRide]); "No" opens the picker. */
    onRide: () -> Unit = {},
) {
    val row = detail.row
    val title = row.title?.let(::displayName) ?: stringResource(row.kind.label)
    val account = stringResource(row.account.label)
    val shape = Themis.tokens.shapes.card
    Column(
        modifier
            .fillMaxSize()
            .sharedContainer(row.key, shape)
            .skinBackdrop(),
    ) {
        if (onBack != null) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = Spacing.half), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(ThemisIcons.Back, contentDescription = stringResource(R.string.detail_back)) }
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(bottom = Spacing.x3),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = Spacing.maxContentWidth).fillMaxWidth()) {
                // Who, when, how much.
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.x3, vertical = Spacing.x2),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val category = row.category
                    when {
                        category != null && row.treatment == TreatmentUi.SPENDING -> CategoryGlyph(CategoryStyle.ofName(category), size = 64.dp)
                        else -> SemanticAvatar(row.treatment.role, size = 64.dp, outlined = row.treatment.provisional)
                    }
                    Spacer(Modifier.height(Spacing.x2))
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(Spacing.half))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProviderMonogram(row.account, size = 16.dp, ring = androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.clearAndSetSemantics {})
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "$account  ·  ${TimeFormat.dayTime(row.occurredAtMs, TimeFormat.date(row.occurredAtMs))}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(Spacing.x2))
                    AmountText(
                        row.amount,
                        flow = row.flow,
                        style = AmountStyles.Hero,
                        color = amountColor(row.treatment, row.flow),
                        modifier = sharedAmount(row.key),
                        fitWidth = true,
                    )
                    Spacer(Modifier.height(Spacing.x1_5))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(Spacing.x1),
                    ) {
                        if (row.treatment != TreatmentUi.SPENDING) TreatmentChip(row.treatment)
                    }
                    Text(
                        stringResource(if (row.countedInOrOut) R.string.detail_counts_in_totals else R.string.detail_not_in_totals),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = Spacing.half),
                    )
                }

                if (detail.reviews.isNotEmpty()) {
                    val warning = Themis.semantic.warning
                    ThemisCard(
                        Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
                        color = warning.container,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(ThemisIcons.Warning, contentDescription = null, tint = warning.onContainer, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(Spacing.x1))
                            Text(stringResource(R.string.detail_needs_review), style = MaterialTheme.typography.titleSmall, color = warning.onContainer, modifier = Modifier.semantics { heading() })
                        }
                        Spacer(Modifier.height(Spacing.half))
                        detail.reviews.forEach { Text(stringResource(it.label), style = MaterialTheme.typography.bodyMedium, color = warning.onContainer) }
                    }
                }

                // What it was for: the one action on this screen. A first-time send asks about a ride first.
                if (detail.askRide) RideCard(onYes = onRide, onNo = onCategoryClick) else ForCard(row.category, row.unlabelled, onCategoryClick)

                // The facts.
                Card(stringResource(R.string.detail_facts)) {
                    // Who paid: the printed name, or plainly that the text names nobody. Never a guess.
                    if (detail.paidIn) {
                        val payer = detail.payer
                        if (payer != null) {
                            Fact(stringResource(R.string.engine_detail_from), displayName(payer))
                        } else {
                            Fact(
                                stringResource(R.string.engine_detail_from),
                                stringResource(R.string.engine_detail_from_none),
                                note = stringResource(R.string.engine_detail_from_none_note),
                            )
                        }
                    }
                    Fact(stringResource(R.string.detail_when), TimeFormat.full(row.occurredAtMs), note = if (row.timeApproximate) stringResource(R.string.detail_when_approximate) else null)
                    Fact(
                        stringResource(R.string.detail_account),
                        "$account · ${stringResource(row.account.verification.label)}",
                        note = stringResource(row.account.verification.explanation),
                    )
                    detail.balanceAfter?.let { MoneyFact(stringResource(R.string.detail_balance_after), MoneyFormat.format(it), SpokenMoney.amount(it)) }
                    row.fee?.let { MoneyFact(stringResource(R.string.detail_fee), MoneyFormat.format(it), SpokenMoney.amount(it)) }
                    detail.counterpartyNumber?.let { Fact(stringResource(R.string.detail_number), it) }
                    detail.institution?.let { Fact(stringResource(R.string.detail_institution), it) }
                    detail.reference?.let { Fact(stringResource(R.string.detail_reference), it) }
                    listOfNotNull(detail.location, detail.countryCode).takeIf { it.isNotEmpty() }?.let {
                        Fact(stringResource(R.string.detail_location), it.joinToString(", "))
                    }
                    detail.energyWh?.let {
                        val kwh = "%d.%01d".format(it / 1000, (it % 1000) / 100)
                        Fact(stringResource(R.string.detail_energy), stringResource(R.string.detail_energy_value, kwh))
                    }
                }

                // Where it was paid from, when the owner has places on and a fix was taken (nothing otherwise).
                LocalPlaces.current.DetailCard(row.key)

                detail.transferPartner?.let { partner ->
                    DetailHeading(stringResource(R.string.detail_other_side))
                    TransactionRow(partner, onClick = { onOpenTransaction(partner.key) }, position = ListPosition.ALONE)
                }
                detail.refundOf?.let { original ->
                    DetailHeading(stringResource(R.string.detail_refund_of))
                    TransactionRow(original, onClick = { onOpenTransaction(original.key) }, position = ListPosition.ALONE)
                }

                Card(stringResource(R.string.detail_built_from)) {
                    Text(
                        pluralStringResource(R.plurals.detail_message_count, detail.messageCount, detail.messageCount),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(Spacing.half))
                    detail.templates.forEach {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(Spacing.half))
                    Text(
                        stringResource(R.string.detail_templates_explained),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * "What was this for?": the category as a tile and its name with "Change", or, for spending with
 * no label, the question and one primary button. The only action on the screen.
 */
@Composable
private fun ForCard(category: String?, unlabelled: Boolean, onClick: () -> Unit) {
    ThemisCard(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        raised = unlabelled,
    ) {
        Text(
            stringResource(R.string.detail_category),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.x1_5))
        if (category != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CategoryGlyph(CategoryStyle.ofName(category), size = 40.dp)
                Spacer(Modifier.width(Spacing.x1_5))
                Text(category, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                ThemisButton(stringResource(R.string.detail_category_change), onClick = onClick, emphasis = ButtonEmphasis.TEXT)
            }
        } else {
            Text(
                stringResource(if (unlabelled) R.string.detail_category_none else R.string.detail_category_none_other),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.x1_5))
            ThemisButton(
                stringResource(R.string.detail_category_set),
                onClick = onClick,
                icon = ThemisIcons.Label,
                emphasis = if (unlabelled) ButtonEmphasis.PRIMARY else ButtonEmphasis.TONAL,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * "Was this a ride?" for money to someone never paid before, in place of the usual question: one
 * tap labels it ride-hailing (and the person is asked about each time after, with ride first);
 * "No, something else" opens the usual picker. The only action on the screen.
 */
@Composable
private fun RideCard(onYes: () -> Unit, onNo: () -> Unit) {
    ThemisCard(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1), raised = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CategoryGlyph(CategoryStyle.of("transport.ride_hailing"), size = 40.dp)
            Spacer(Modifier.width(Spacing.x1_5))
            Text(
                stringResource(R.string.ride_card_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
        }
        Spacer(Modifier.height(Spacing.x1))
        Text(stringResource(R.string.ride_card_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(Spacing.x2))
        ThemisButton(
            stringResource(R.string.ride_card_yes),
            onClick = onYes,
            icon = ThemisIcons.Transport,
            emphasis = ButtonEmphasis.PRIMARY,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Spacing.x1))
        ThemisButton(stringResource(R.string.ride_card_no), onClick = onNo, emphasis = ButtonEmphasis.TONAL, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun DetailHeading(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = Spacing.x3, end = Spacing.x3, top = Spacing.x2, bottom = Spacing.x1).semantics { heading() },
    )
}

/** A titled card of facts, with hairlines between them. */
@Composable
private fun Card(title: String, content: @Composable ColumnScope.() -> Unit) {
    ThemisCard(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(bottom = Spacing.x1).semantics { heading() },
        )
        content()
    }
}

/** A fact: its label and value side by side (stacked at large text), with an optional note. */
@Composable
private fun Fact(label: String, value: String, note: String? = null) {
    val stacked = LocalDensity.current.fontScale >= 1.5f
    FactRule()
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.x1).semantics(mergeDescendants = true) {}) {
        if (stacked) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        } else {
            Row {
                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(112.dp))
                Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            }
        }
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = if (stacked) 0.dp else 112.dp, top = 2.dp),
            )
        }
    }
}

@Composable
private fun MoneyFact(label: String, value: String, spoken: String) {
    FactRule()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.x1)
            .clearAndSetSemantics { contentDescription = "$label, $spoken" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurface)
    }
}


/** The hairline above each fact. */
@Composable
private fun FactRule() {
    HorizontalDivider(color = Themis.look.divider.takeIf { it.alpha > 0f } ?: MaterialTheme.colorScheme.outlineVariant)
}
