package codes.godwill.themis.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.CalmConfirmation
import codes.godwill.themis.ui.components.CoverageBar
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.SemanticAvatar
import codes.godwill.themis.ui.format.PercentFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.CoverageCopy
import codes.godwill.themis.ui.model.FirstRunGroupUi
import codes.godwill.themis.ui.model.FirstRunUi
import codes.godwill.themis.ui.model.FirstRunUiMapper
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.SemanticRole
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemisIcons

/**
 * The first-run pass: the biggest unlabelled merchants and people first, each answered with one
 * tap on a suggestion (or "Other…" for the full list). A live bar shows how much of the spending
 * is labelled against the 90% target. Groups answered or skipped leave the list at once; skipped
 * ones come back on request. Reaching the target is confirmed quietly, and the owner can stop.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FirstRunScreen(
    state: FirstRunUi,
    onAnswer: (FirstRunGroupUi, CategoryUi) -> Unit,
    onOther: (FirstRunGroupUi) -> Unit,
    onSkipGroup: (FirstRunGroupUi) -> Unit,
    onShowSkipped: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** Groups hidden on this screen: answered (waiting for the data layer) or skipped. */
    hidden: Set<String> = emptySet(),
    skippedCount: Int = 0,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(),
) {
    val shown = state.groups.filter { it.id !in hidden }
    val reduced = LocalReducedMotion.current
    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = contentPadding) {
        item(key = "top") {
            PageTopBar(
                title = stringResource(R.string.firstrun_title),
                onBack = onClose,
                action = stringResource(if (state.reached) R.string.firstrun_done else R.string.firstrun_skip),
                onAction = onClose,
            )
        }
        item(key = "intro") {
            Text(
                stringResource(R.string.firstrun_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.x2).widthIn(max = Spacing.maxContentWidth),
            )
        }
        item(key = "coverage") { Coverage(state, Modifier.padding(Spacing.x2)) }
        if (shown.isEmpty()) {
            item(key = "empty") {
                if (skippedCount > 0) {
                    EmptyState(
                        ThemisIcons.Label,
                        stringResource(R.string.firstrun_skipped_title),
                        stringResource(R.string.firstrun_skipped_body),
                        actionLabel = stringResource(R.string.firstrun_show_skipped),
                        onAction = onShowSkipped,
                    )
                } else {
                    EmptyState(ThemisIcons.Check, stringResource(R.string.firstrun_empty_title), stringResource(R.string.firstrun_empty_body))
                }
            }
        }
        items(shown, key = { it.id }) { group ->
            GroupCard(
                group,
                onAnswer = { onAnswer(group, it) },
                onOther = { onOther(group) },
                onSkip = { onSkipGroup(group) },
                modifier = Modifier
                    .padding(horizontal = Spacing.x2, vertical = Spacing.x1)
                    .then(if (reduced) Modifier.animateItem(null, null, null) else Modifier.animateItem()),
            )
        }
        item(key = "end") { Spacer(Modifier.height(Spacing.x3)) }
    }
}

/** The coverage bar and its plain sentence. A live region, so TalkBack hears it rise. */
@Composable
internal fun Coverage(state: FirstRunUi, modifier: Modifier = Modifier) {
    val copy = FirstRunUiMapper.copy(state)
    if (copy is CoverageCopy.Reached) {
        Column(modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            CalmConfirmation(stringResource(R.string.firstrun_coverage, copy.covered), stringResource(R.string.firstrun_reached))
        }
        return
    }
    val sentence = coverageSentence(copy)
    val spoken = stringResource(R.string.firstrun_target_spoken, PercentFormat.progress(state.coveredBp), PercentFormat.progress(state.targetBp))
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
            Text(
                sentence,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            CoverageBar(state.coveredBp, state.targetBp, Modifier.semantics { contentDescription = spoken })
        }
    }
}

/** "72% of your spending is labelled. 31 more to reach 90%." */
@Composable
fun coverageSentence(copy: CoverageCopy): String = when (copy) {
    is CoverageCopy.Progress -> stringResource(R.string.firstrun_coverage, copy.covered) + " " +
        pluralStringResource(R.plurals.firstrun_more, copy.more, copy.more, copy.target)
    is CoverageCopy.Short -> stringResource(R.string.firstrun_coverage, copy.covered) + " " + stringResource(R.string.firstrun_short, copy.reachable)
    is CoverageCopy.Reached -> stringResource(R.string.firstrun_coverage, copy.covered)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupCard(
    group: FirstRunGroupUi,
    onAnswer: (CategoryUi) -> Unit,
    onOther: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val who = group.name ?: stringResource(if (group.isPerson) R.string.firstrun_unnamed_person else R.string.firstrun_unnamed_merchant)
    val kind = stringResource(if (group.isPerson) R.string.firstrun_person else R.string.firstrun_merchant)
    val count = pluralStringResource(R.plurals.firstrun_group_count, group.count, group.count)
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x2, bottom = Spacing.x1)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.semantics(mergeDescendants = true) {
                    contentDescription = "$who, $kind, ${SpokenMoney.amount(group.total)}, $count"
                },
            ) {
                SemanticAvatar(SemanticRole.MONEY_OUT, size = 40.dp)
                Spacer(Modifier.width(Spacing.x1_5))
                Column(Modifier.weight(1f)) {
                    Text(
                        who,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (group.name == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text("$kind · $count", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(Spacing.x1))
                AmountText(group.total, style = AmountStyles.Row)
            }
            Spacer(Modifier.height(Spacing.x1))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                group.suggestions.forEach { c ->
                    val spoken = stringResource(R.string.firstrun_answer_spoken, who, c.path)
                    SuggestionChip(
                        onClick = { onAnswer(c) },
                        label = { Text(c.name, style = MaterialTheme.typography.labelLarge) },
                        icon = { Icon(ThemisIcons.Category, contentDescription = null, modifier = Modifier.size(SuggestionChipDefaults.IconSize)) },
                        modifier = Modifier.heightIn(min = Spacing.touchTarget).semantics { contentDescription = spoken },
                    )
                }
                val otherSpoken = stringResource(R.string.firstrun_other_spoken, who)
                SuggestionChip(
                    onClick = onOther,
                    label = { Text(stringResource(R.string.firstrun_other), style = MaterialTheme.typography.labelLarge) },
                    modifier = Modifier.heightIn(min = Spacing.touchTarget).semantics { contentDescription = otherSpoken },
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onSkip, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.firstrun_skip_group))
                }
            }
        }
    }
}
