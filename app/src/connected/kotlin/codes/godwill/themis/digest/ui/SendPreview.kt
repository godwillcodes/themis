package codes.godwill.themis.digest.ui

import codes.godwill.themis.ui.screens.parts.RowDivider
import androidx.compose.foundation.layout.PaddingValues
import codes.godwill.themis.ui.components.ThemisCard
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.core.digest.DigestScope
import codes.godwill.themis.digest.CostEstimate
import codes.godwill.themis.digest.DigestStep
import codes.godwill.themis.digest.PreviewSection
import codes.godwill.themis.digest.PreviewSectionKind
import codes.godwill.themis.digest.key.AiKeyInfo
import codes.godwill.themis.digest.net.MessagesRequest
import codes.godwill.themis.ui.components.MorphingLoader
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.themisTween
import codes.godwill.themis.ui.theme.themisSpec
import codes.godwill.themis.ui.theme.MotionToken
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * "What will be sent": the exact request, readably, with where it goes, the key, what Claude
 * sees, what it covers, how many transactions, its size and rough price. Nothing is sent from
 * here except by [onSend], the Send button.
 */
@Composable
internal fun SendPreviewScreen(
    preview: DigestStep.Preview,
    keys: List<AiKeyInfo>,
    onChooseKey: (String) -> Unit,
    onCancel: () -> Unit,
    onSend: () -> Unit,
) {
    var exact by remember(preview.id) { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val headers = remember(preview.id) { MessagesRequest.shownHeaders(preview.body.toByteArray(Charsets.UTF_8).size) }
    val numbers = NumberFormat.getIntegerInstance()
    val key = keys.firstOrNull { it.id == preview.keyId }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            PageTopBar(stringResource(R.string.digest_preview_title), onBack = onCancel)
            Column(Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2)) {
                Text(stringResource(R.string.digest_preview_intro), style = MaterialTheme.typography.bodyLarge, color = muted)
                Spacer(Modifier.height(Spacing.x2))

                // The envelope: where it goes, with what, and what it costs.
                ThemisCard(Modifier.testTag(PREVIEW_SUMMARY_TAG).fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                    Row(Modifier.padding(Spacing.x2), verticalAlignment = Alignment.CenterVertically) {
                        GlyphDisc(DigestIcons.Send, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, size = 44.dp)
                        Spacer(Modifier.width(Spacing.x2))
                        Fact(stringResource(R.string.digest_preview_to), stringResource(R.string.digest_preview_to_value), Modifier.weight(1f))
                    }
                    RowDivider(inset = 0.dp)
                    Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag(PREVIEW_KEY_TAG)) {
                            Fact(stringResource(R.string.digest_preview_key), key?.let { stringResource(R.string.digest_preview_key_value, it.name, it.hint) } ?: "", Modifier.weight(1f))
                            if (keys.size > 1) {
                                TextButton(onClick = { choosing = true }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_preview_key_change)) }
                            }
                        }
                        Fact(stringResource(R.string.digest_preview_model), preview.model.displayName)
                        Fact(
                            stringResource(R.string.scope_in_preview),
                            stringResource(if (preview.scope == DigestScope.FULL_DETAIL) R.string.scope_full_title else R.string.scope_totals_title),
                        )
                        preview.payload.period?.let { p ->
                            val f = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                            Fact(
                                stringResource(R.string.digest_preview_covers),
                                stringResource(R.string.digest_preview_covers_value, f.format(p.from), f.format(p.to), f.format(p.comparison.from), f.format(p.comparison.to)),
                            )
                        }
                        if (preview.entries > 0) {
                            Fact(stringResource(R.string.digest_preview_entries_title), pluralStringResource(R.plurals.digest_preview_entries, preview.entries, preview.entries))
                        }
                        Fact(
                            stringResource(R.string.digest_preview_size),
                            stringResource(R.string.digest_preview_size_value, numbers.format(preview.estimate.characters), numbers.format(preview.estimate.inputTokens)),
                        )
                    }
                    RowDivider(inset = 0.dp)
                    Fact(
                        stringResource(R.string.digest_preview_cost),
                        stringResource(
                            R.string.digest_preview_cost_value,
                            CostEstimate.formatUsd(preview.estimate.typicalMicroUsd).orEmpty(),
                            CostEstimate.formatUsd(preview.estimate.maxMicroUsd).orEmpty(),
                        ),
                        Modifier.padding(Spacing.x2),
                        strong = true,
                    )
                }

                Spacer(Modifier.height(Spacing.x3))
                DigestSectionTitle(stringResource(R.string.digest_preview_goes))
                Spacer(Modifier.height(Spacing.x1))
                ThemisCard(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.Top) {
                        GlyphDisc(DigestIcons.Eye, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, size = 36.dp)
                        Spacer(Modifier.width(Spacing.x1_5))
                        Text(
                            stringResource(if (preview.scope == DigestScope.FULL_DETAIL) R.string.digest_preview_full_sends else R.string.digest_preview_totals_sends),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(Spacing.x2))
                    Row(verticalAlignment = Alignment.Top) {
                        GlyphDisc(DigestIcons.Shield, Themis.semantic.moneyIn.container, Themis.semantic.moneyIn.onContainer, size = 36.dp)
                        Spacer(Modifier.width(Spacing.x1_5))
                        Text(stringResource(R.string.digest_preview_never), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(Spacing.x1_5))
                Text(stringResource(R.string.digest_preview_legend), style = MaterialTheme.typography.bodySmall, color = muted)

                Spacer(Modifier.height(Spacing.x3))
                DigestSectionTitle(stringResource(R.string.digest_preview_request))
                Spacer(Modifier.height(Spacing.x1))
                ThemisCard(Modifier.fillMaxWidth(), contentPadding = PaddingValues(0.dp)) {
                    preview.sections.forEachIndexed { i, section ->
                        if (i > 0) RowDivider(inset = 0.dp)
                        CollapsibleSection(section, startOpen = section.title != PreviewSectionKind.ENTRIES || section.rows.size <= OPEN_ENTRIES)
                    }
                }

                Spacer(Modifier.height(Spacing.x3))
                DigestSectionTitle(stringResource(R.string.digest_preview_section_headers))
                Spacer(Modifier.height(Spacing.x1))
                ThemisCard(Modifier.fillMaxWidth()) {
                    headers.forEach { (name, value) -> KeyValueRow(name, value) }
                    Spacer(Modifier.height(Spacing.x1))
                    Text(stringResource(R.string.digest_preview_headers_note), style = MaterialTheme.typography.bodySmall, color = muted)
                }

                Spacer(Modifier.height(Spacing.x2))
                TextButton(onClick = { exact = !exact }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(if (exact) R.string.digest_preview_hide_exact else R.string.digest_preview_show_exact))
                }
                if (exact) {
                    Text(stringResource(R.string.digest_preview_exact_note), style = MaterialTheme.typography.bodySmall, color = muted)
                    Spacer(Modifier.height(Spacing.x1))
                    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                        Text(preview.body, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.padding(Spacing.x1_5))
                    }
                }
                Spacer(Modifier.height(Spacing.x3))
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(
            // widthIn before fillMaxWidth: the other way round, the full width wins and the bar runs past the content.
            Modifier.widthIn(max = Spacing.maxContentWidth).fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1_5).testTag(SEND_BAR_TAG),
            horizontalArrangement = Arrangement.spacedBy(Spacing.x1, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_cancel)) }
            Button(onClick = onSend, enabled = key != null, modifier = Modifier.heightIn(min = 52.dp)) {
                Icon(DigestIcons.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.x1))
                Text(stringResource(R.string.digest_send))
            }
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            icon = { Icon(DigestIcons.Key, contentDescription = null) },
            title = { Text(stringResource(R.string.digest_preview_key_choose)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    keys.forEach { k ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .selectable(selected = k.id == preview.keyId, role = Role.RadioButton) {
                                    choosing = false
                                    onChooseKey(k.id)
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = k.id == preview.keyId, onClick = null)
                            Spacer(Modifier.width(Spacing.x1_5))
                            Column {
                                Text(k.name, style = MaterialTheme.typography.titleMedium)
                                Text(k.hint, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.digest_cancel)) } },
        )
    }
}

/** A section of the payload with its line count; a tap folds or unfolds it. Every row is the key and value exactly as sent. */
@Composable
internal fun CollapsibleSection(section: PreviewSection, startOpen: Boolean) {
    var open by rememberSaveable(section.title) { mutableStateOf(startOpen) }
    val reduced = LocalReducedMotion.current
    val turn by animateFloatAsState(if (open) 180f else 0f, themisTween(reduced), label = "chevron")
    val label = stringResource(section.title.label)
    val action = stringResource(if (open) R.string.digest_preview_collapse else R.string.digest_preview_expand, label.lowercase())
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = Role.Button, onClickLabel = action) { open = !open }
            .padding(horizontal = Spacing.x2, vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(
                pluralStringResource(R.plurals.digest_preview_rows, section.rows.size, section.rows.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            ThemisIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.rotate(90f + turn),
        )
    }
    AnimatedVisibility(
        visible = open,
        enter = expandVertically(themisSpec(MotionToken.SPATIAL, reduced)) + fadeIn(themisSpec(MotionToken.EFFECTS, reduced)),
        exit = shrinkVertically(themisSpec(MotionToken.SPATIAL, reduced)) + fadeOut(themisSpec(MotionToken.FAST_EFFECTS, reduced)),
    ) {
        Column(Modifier.padding(start = Spacing.x2, end = Spacing.x2, bottom = Spacing.x1_5)) {
            section.rows.forEach { row -> KeyValueRow(row.key, row.value) }
        }
    }
}

private val PreviewSectionKind.label: Int get() = when (this) {
    PreviewSectionKind.ABOUT -> R.string.digest_preview_section_about
    PreviewSectionKind.FIGURES -> R.string.digest_preview_section_figures
    PreviewSectionKind.HEADLINE -> R.string.digest_preview_section_headline
    PreviewSectionKind.ENTRIES -> R.string.digest_preview_section_entries
    PreviewSectionKind.RECURRING -> R.string.digest_preview_section_recurring
    PreviewSectionKind.GAPS -> R.string.digest_preview_section_gaps
    PreviewSectionKind.BALANCES -> R.string.digest_preview_section_balances
    PreviewSectionKind.OTHER -> R.string.digest_preview_section_other
}

/** A label over its value, read out together. */
@Composable
private fun Fact(label: String, value: String, modifier: Modifier = Modifier, strong: Boolean = false) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = if (strong) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge)
    }
}

/** One key and its value, both exactly as sent, read out together. Wraps rather than clips at large text sizes. */
@Composable
private fun KeyValueRow(key: String, value: String) {
    val spoken = "$key: $value"
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.half).semantics(mergeDescendants = true) { contentDescription = spoken }) {
        Text(key, style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** While the request is out: the morphing loader, what is happening, and the honest note on stopping. */
@Composable
internal fun SendingScreen(onStop: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(Spacing.x3),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        MorphingLoader(size = 72.dp)
        Spacer(Modifier.height(Spacing.x3))
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.digest_sending), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Spacer(Modifier.height(Spacing.x1))
            Text(
                stringResource(R.string.digest_sending_note),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
        Spacer(Modifier.height(Spacing.x4))
        OutlinedButton(onClick = onStop, modifier = Modifier.heightIn(min = Spacing.touchTarget)) { Text(stringResource(R.string.digest_stop)) }
        Spacer(Modifier.height(Spacing.x1))
        Text(
            stringResource(R.string.digest_stop_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 360.dp),
        )
    }
}

/** Above this many entries the transactions section starts folded. */
private const val OPEN_ENTRIES = 20

/** Test tags: the preview's summary card, its key line and the Send bar, whose edges line up on every width. */
internal const val PREVIEW_SUMMARY_TAG = "digest_preview_summary"
internal const val PREVIEW_KEY_TAG = "digest_preview_key"
internal const val SEND_BAR_TAG = "digest_send_bar"
