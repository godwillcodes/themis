package codes.godwill.themis.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.SemanticAvatar
import codes.godwill.themis.ui.components.TransactionRow
import codes.godwill.themis.ui.components.UnlabelledChip
import codes.godwill.themis.ui.components.TreatmentChip
import codes.godwill.themis.ui.components.VerificationBadge
import codes.godwill.themis.ui.components.amountColor
import codes.godwill.themis.ui.components.provisional
import codes.godwill.themis.ui.components.sharedAmount
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.TransactionDetailUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * One transaction in full: the amount, how it counts, what it was for, its account and how that
 * account is checked, and the messages it was built from (a count and template names, never text).
 * [onBack] is null in the two-pane layout, where the list stays visible.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionDetailScreen(
    detail: TransactionDetailUi,
    onCategoryClick: () -> Unit,
    onOpenTransaction: (String) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    val row = detail.row
    val title = row.title ?: stringResource(row.kind.label)
    Column(modifier.fillMaxSize()) {
        if (onBack != null) {
            TopAppBar(
                title = { Text(stringResource(R.string.detail_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(ThemisIcons.Back, contentDescription = stringResource(R.string.detail_back)) }
                },
                windowInsets = WindowInsets(0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(bottom = Spacing.x3),
        ) {
            // Header: who, the amount, how it counts.
            Column(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x2).widthIn(max = Spacing.maxContentWidth)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SemanticAvatar(row.treatment.role, size = 48.dp, outlined = row.treatment.provisional)
                    Spacer(Modifier.width(Spacing.x2))
                    Text(
                        title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f).semantics { heading() },
                    )
                }
                Spacer(Modifier.height(Spacing.x2))
                AmountText(
                    row.amount,
                    flow = row.flow,
                    style = AmountStyles.Hero,
                    color = amountColor(row.treatment, row.flow),
                    modifier = sharedAmount(row.key),
                )
                Spacer(Modifier.height(Spacing.x1))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                    TreatmentChip(row.treatment)
                    VerificationBadge(row.account.verification, account = row.account)
                }
                Spacer(Modifier.height(Spacing.x1))
                Text(
                    stringResource(if (row.countedInOrOut) R.string.detail_counts_in_totals else R.string.detail_not_in_totals),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (detail.reviews.isNotEmpty()) {
                val warning = Themis.semantic.warning
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1),
                    colors = CardDefaults.cardColors(containerColor = warning.container, contentColor = warning.onContainer),
                ) {
                    Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.half)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(ThemisIcons.Warning, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(Spacing.x1))
                            Text(stringResource(R.string.detail_needs_review), style = MaterialTheme.typography.titleSmall)
                        }
                        detail.reviews.forEach { Text(stringResource(it.label), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }

            // What it was for: the one action on this screen.
            DetailSection(stringResource(R.string.detail_category))
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clickable(onClickLabel = stringResource(R.string.picker_title), onClick = onCategoryClick)
                    .padding(horizontal = Spacing.x2, vertical = Spacing.x1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(ThemisIcons.Category, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(Spacing.x2))
                if (row.unlabelled) {
                    Box(Modifier.weight(1f)) { UnlabelledChip() }
                } else {
                    Text(
                        row.category ?: stringResource(R.string.detail_category_none),
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (row.category == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(
                    stringResource(if (row.category == null) R.string.detail_category_set else R.string.detail_category_change),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            DetailSection(stringResource(R.string.detail_when))
            Field(null, TimeFormat.full(row.occurredAtMs), note = if (row.timeApproximate) stringResource(R.string.detail_when_approximate) else null)

            DetailSection(stringResource(R.string.detail_account))
            Field(null, stringResource(row.account.label), note = stringResource(row.account.verification.explanation))
            detail.balanceAfter?.let { MoneyField(stringResource(R.string.detail_balance_after), MoneyFormat.format(it), SpokenMoney.amount(it)) }
            row.fee?.let { MoneyField(stringResource(R.string.detail_fee), MoneyFormat.format(it), SpokenMoney.amount(it)) }
            detail.counterpartyNumber?.let { Field(stringResource(R.string.detail_number), it) }
            detail.institution?.let { Field(stringResource(R.string.detail_institution), it) }
            detail.reference?.let { Field(stringResource(R.string.detail_reference), it) }
            listOfNotNull(detail.location, detail.countryCode).takeIf { it.isNotEmpty() }?.let {
                Field(stringResource(R.string.detail_location), it.joinToString(", "))
            }
            detail.energyWh?.let {
                val kwh = "%d.%01d".format(it / 1000, (it % 1000) / 100)
                Field(stringResource(R.string.detail_energy), stringResource(R.string.detail_energy_value, kwh))
            }

            detail.transferPartner?.let { partner ->
                DetailSection(stringResource(R.string.detail_other_side))
                TransactionRow(partner, onClick = { onOpenTransaction(partner.key) })
            }
            detail.refundOf?.let { original ->
                DetailSection(stringResource(R.string.detail_refund_of))
                TransactionRow(original, onClick = { onOpenTransaction(original.key) })
            }

            DetailSection(stringResource(R.string.detail_built_from))
            Column(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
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

@Composable
private fun DetailSection(title: String) {
    Column {
        HorizontalDivider(Modifier.padding(top = Spacing.x1), color = MaterialTheme.colorScheme.outlineVariant)
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x2, bottom = Spacing.half).semantics { heading() },
        )
    }
}

@Composable
private fun Field(label: String?, value: String, note: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1).semantics(mergeDescendants = true) {}) {
        if (label != null) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        if (note != null) {
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun MoneyField(label: String, value: String, spoken: String) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1)
            .clearAndSetSemantics { contentDescription = "$label, $spoken" },
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurface)
    }
}
