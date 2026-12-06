package codes.godwill.themis.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import codes.godwill.themis.ui.theme.Skin
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.EmptyState
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.rememberHaptics
import codes.godwill.themis.ui.format.PercentFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.displayName
import codes.godwill.themis.ui.model.CategoryUi
import codes.godwill.themis.ui.model.CoverageCopy
import codes.godwill.themis.ui.model.FirstRunGroupUi
import codes.godwill.themis.ui.model.FirstRunUi
import codes.godwill.themis.ui.model.FirstRunUiMapper
import codes.godwill.themis.ui.screens.parts.CelebrationBurst
import codes.godwill.themis.ui.screens.parts.FlowCard
import codes.godwill.themis.ui.screens.parts.GoalBar
import codes.godwill.themis.ui.screens.parts.heroGlowStrength
import codes.godwill.themis.ui.screens.parts.springPress
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.themisSpec

/**
 * The first-run pass: the biggest unlabelled merchants and people first, each answered with one
 * tap on a best guess (or "Something else" for the full list). A progress card at the top shows
 * how much of the spending is labelled against the 90% goal and grows with each answer.
 * Groups answered or skipped leave the list at once; skipped ones come back on request. Reaching
 * the goal is celebrated once per visit (a burst of confetti, none with reduced motion), and the owner can
 * stop at any time.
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
    val haptics = rememberHaptics()
    LazyColumn(
        modifier.fillMaxSize(),
        state = listState,
        contentPadding = contentPadding,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "top") {
            PageTopBar(
                title = stringResource(R.string.firstrun_title),
                onBack = onClose,
                // At the goal the card carries Done; one way out is enough.
                action = if (state.reached) null else stringResource(R.string.firstrun_skip),
                onAction = if (state.reached) null else onClose,
            )
        }
        item(key = "coverage") {
            Coverage(state, Modifier.widthIn(max = Spacing.maxContentWidth).padding(horizontal = Spacing.x2, vertical = Spacing.x1), onDone = onClose)
        }
        if (shown.isNotEmpty()) {
            item(key = "intro") {
                Text(
                    stringResource(R.string.firstrun_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = Spacing.maxContentWidth).fillMaxWidth().padding(horizontal = Spacing.x3, vertical = Spacing.x1_5),
                )
            }
        }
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
                onAnswer = { haptics.confirm(); onAnswer(group, it) },
                onOther = { onOther(group) },
                onSkip = { onSkipGroup(group) },
                modifier = Modifier
                    .widthIn(max = Spacing.maxContentWidth)
                    .padding(horizontal = Spacing.x2, vertical = Spacing.x1)
                    .then(if (reduced) Modifier.animateItem(null, null, null) else Modifier.animateItem()),
            )
        }
        item(key = "end") { Spacer(Modifier.height(Spacing.x3)) }
    }
}

/**
 * The progress card: the labelled share as a big figure, a bar with the goal marked, and a plain
 * sentence. A live region, so TalkBack hears it rise. At the goal it turns into the celebration:
 * the skin's hero surface (paper with a red glow on Ink, ember glass on Noir, the brand red on
 * Bold), the bar in the hero's accent, and Done in the hero's own ink, so it reads as the brand
 * cheering rather than a stock success colour. The text and bar colours are hero tokens that
 * ContrastTest checks on both gradient ends; the glow behind them stays as faint as the lock
 * screen's.
 */
@Composable
internal fun Coverage(state: FirstRunUi, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null) {
    val copy = FirstRunUiMapper.copy(state)
    val spoken = stringResource(R.string.firstrun_target_spoken, PercentFormat.progress(state.coveredBp), PercentFormat.progress(state.targetBp))
    val reached = copy is CoverageCopy.Reached
    val hero = Themis.tokens.hero
    val label = if (reached) hero.contentMuted else MaterialTheme.colorScheme.onSurfaceVariant
    val figure = if (reached) hero.content else MaterialTheme.colorScheme.onSurface
    Box(modifier.fillMaxWidth()) {
        val body: @Composable () -> Unit = {
            Column(Modifier.padding(Spacing.x3)) {
                Row(
                    Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.firstrun_gauge_label), style = MaterialTheme.typography.labelLarge, color = label)
                        Text(PercentFormat.progress(state.coveredBp), style = AmountStyles.Hero, color = figure)
                    }
                    Text(
                        stringResource(R.string.firstrun_goal, PercentFormat.progress(state.targetBp)),
                        style = MaterialTheme.typography.labelLarge,
                        color = label,
                        modifier = Modifier.padding(bottom = Spacing.x1_5),
                    )
                }
                Spacer(Modifier.height(Spacing.x1))
                if (reached) {
                    GoalBar(state.coveredBp / 10_000f, state.targetBp / 10_000f, fill = hero.accent, track = hero.track, tick = hero.content)
                } else {
                    GoalBar(state.coveredBp / 10_000f, state.targetBp / 10_000f)
                }
                Spacer(Modifier.height(Spacing.x1_5))
                if (copy is CoverageCopy.Reached) {
                    Text(
                        stringResource(R.string.firstrun_reached_title, copy.covered),
                        style = MaterialTheme.typography.titleLarge,
                        color = hero.content,
                        modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                    )
                    Spacer(Modifier.height(Spacing.half))
                    Text(stringResource(R.string.firstrun_reached), style = MaterialTheme.typography.bodyMedium, color = hero.contentMuted)
                    if (onDone != null) {
                        Spacer(Modifier.height(Spacing.x2))
                        // The hero's ink on its fill, inverted: the one action, in the brand's own colours.
                        Button(
                            onClick = onDone,
                            shape = RoundedCornerShape(Themis.look.buttonCorner),
                            colors = ButtonDefaults.buttonColors(containerColor = hero.content, contentColor = hero.container),
                            modifier = Modifier.heightIn(min = Spacing.touchTarget),
                        ) {
                            Text(stringResource(R.string.firstrun_done), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                } else {
                    Text(
                        coverageTail(copy),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
        if (reached) GoalReachedSurface(Modifier.fillMaxWidth()) { body() } else FlowCard(Modifier.fillMaxWidth()) { body() }
        // The one celebration of the flow: the goal, reached. Plays once; nothing with reduced motion.
        if (reached) CelebrationBurst(key = "goal", modifier = Modifier.matchParentSize())
    }
}

/**
 * The goal card's celebration surface: the skin's hero fill (as on the month's hero card), its
 * glow blooming from the top corner, and the skin's edge (a hairline on Ink, a lit rim on Noir,
 * none on Bold). Decorative; the words on it carry the meaning.
 */
@Composable
private fun GoalReachedSurface(modifier: Modifier, content: @Composable () -> Unit) {
    val t = Themis.tokens
    val hero = t.hero
    val shape = RoundedCornerShape(t.shapes.hero)
    val edge = when (t.skin) {
        Skin.INK -> MaterialTheme.colorScheme.outlineVariant
        Skin.NOIR -> Color.White.copy(alpha = if (t.dark) 0.10f else 0.16f)
        Skin.BOLD -> Color.Transparent
    }
    // The same soft glow as the lock screen's hero, kept faint so the text's contrast holds.
    val glow = heroGlowStrength()
    Box(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(hero.container, hero.containerEnd)))
            .border(1.dp, edge, shape)
            .drawBehind {
                val c = Offset(size.width * 0.92f, 0f)
                drawCircle(Brush.radialGradient(listOf(hero.glow.copy(alpha = glow), Color.Transparent), c, size.maxDimension * 0.75f), size.maxDimension * 0.75f, c)
                if (t.skin == Skin.NOIR) drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.07f), Color.Transparent), endY = size.height * 0.35f))
            },
    ) { content() }
}

/** "72% of your spending is labelled. 31 more answers get you to 90%." */
@Composable
fun coverageSentence(copy: CoverageCopy): String = when (copy) {
    is CoverageCopy.Progress -> stringResource(R.string.firstrun_coverage, copy.covered) + " " +
        pluralStringResource(R.plurals.firstrun_more, copy.more, copy.more, copy.target)
    is CoverageCopy.Short -> stringResource(R.string.firstrun_coverage, copy.covered) + " " + stringResource(R.string.firstrun_short, copy.reachable)
    is CoverageCopy.Reached -> stringResource(R.string.firstrun_coverage, copy.covered)
}

/** The card's sentence: only what the big figure above it does not already say. */
@Composable
private fun coverageTail(copy: CoverageCopy): String = when (copy) {
    is CoverageCopy.Progress -> pluralStringResource(R.plurals.firstrun_more, copy.more, copy.more, copy.target)
    is CoverageCopy.Short -> stringResource(R.string.firstrun_short, copy.reachable)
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
    val who = group.name?.let(::displayName)
        ?: stringResource(if (group.isPerson) R.string.firstrun_unnamed_person else R.string.firstrun_unnamed_merchant)
    val kind = stringResource(if (group.isPerson) R.string.firstrun_person else R.string.firstrun_merchant)
    val count = pluralStringResource(R.plurals.firstrun_group_count, group.count, group.count)
    val stacked = LocalDensity.current.fontScale >= 1.5f
    FlowCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = Spacing.x2, end = Spacing.x2, top = Spacing.x2, bottom = Spacing.x1)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clearAndSetSemantics {
                    heading()
                    contentDescription = "$who, $kind, ${SpokenMoney.amount(group.total)}, $count"
                },
            ) {
                Monogram(who, group.isPerson, named = group.name != null)
                Spacer(Modifier.width(Spacing.x1_5))
                Column(Modifier.weight(1f)) {
                    Text(
                        who,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (group.name == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = if (stacked) 3 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("$kind · $count", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // At the largest font the name gets the full width and the amount goes under it.
                    if (stacked) AmountText(group.total, style = AmountStyles.Row)
                }
                if (!stacked) {
                    Spacer(Modifier.width(Spacing.x1))
                    AmountText(group.total, style = AmountStyles.Row)
                }
            }
            Spacer(Modifier.height(Spacing.x2))
            Text(
                stringResource(R.string.firstrun_ask),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.x1))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                group.suggestions.forEachIndexed { i, c ->
                    QuickAnswer(c, stringResource(R.string.firstrun_answer_spoken, who, c.path), index = i, enterKey = group.id) { onAnswer(c) }
                }
            }
            Spacer(Modifier.height(Spacing.half))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val otherSpoken = stringResource(R.string.firstrun_other_spoken, who)
                TextButton(
                    onClick = onOther,
                    modifier = Modifier.heightIn(min = Spacing.touchTarget).semantics { contentDescription = otherSpoken },
                ) { Text(stringResource(R.string.firstrun_other)) }
                TextButton(onClick = onSkip, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.firstrun_skip_group), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * Up to two initials: the first letter of each of the first two words that have one. Whole code
 * points, so a name starting with an emoji or a non-Latin letter never shows half a character.
 * Empty when no word has a letter; the caller then shows the glyph.
 */
internal fun initials(name: String): String = name.split(' ')
    .mapNotNull { word ->
        var i = 0
        var found: String? = null
        while (i < word.length && found == null) {
            val cp = word.codePointAt(i)
            if (Character.isLetter(cp)) found = String(Character.toChars(Character.toUpperCase(cp)))
            i += Character.charCount(cp)
        }
        found
    }
    .take(2)
    .joinToString("")

/** Initials on a soft circle for a named merchant or person; a glyph for one with no name. Decorative. */
@Composable
private fun Monogram(who: String, isPerson: Boolean, named: Boolean) {
    val tint = if (isPerson) Themis.semantic.transfer else Themis.semantic.pending
    Box(Modifier.size(44.dp).clip(CircleShape).background(tint.container), contentAlignment = Alignment.Center) {
        if (named && initials(who).isNotEmpty()) {
            Text(initials(who), style = MaterialTheme.typography.titleSmall, color = tint.onContainer)
        } else {
            Icon(if (isPerson) ThemisIcons.People else ThemisIcons.Shopping, contentDescription = null, tint = tint.onContainer, modifier = Modifier.size(22.dp))
        }
    }
}

/**
 * A best guess as a chip: glyph on the category's hue and the name. Pops in on a spatial spring
 * (one after another), squashes when pressed. Still when motion is reduced.
 */
@Composable
private fun QuickAnswer(c: CategoryUi, spoken: String, index: Int, enterKey: Any, onClick: () -> Unit) {
    val style = CategoryStyle.of(c.id.takeIf { !c.isOwn })
    val hue = style.color
    val reduced = LocalReducedMotion.current
    val enter = remember(enterKey) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(enterKey, reduced) {
        if (reduced) enter.snapTo(1f) else {
            kotlinx.coroutines.delay(50L * index)
            enter.animateTo(1f, themisSpec(MotionToken.SPATIAL, false))
        }
    }
    val interaction = remember { MutableInteractionSource() }
    Row(
        Modifier
            .graphicsLayer {
                alpha = enter.value.coerceIn(0f, 1f)
                scaleX = 0.85f + 0.15f * enter.value
                scaleY = 0.85f + 0.15f * enter.value
            }
            .springPress(interaction, 0.92f)
            .heightIn(min = Spacing.touchTarget)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(interactionSource = interaction, indication = ripple(), role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken }
            .padding(start = Spacing.x1, end = Spacing.x2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(hue.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            Icon(style.glyph, contentDescription = null, tint = hue, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(Spacing.x1))
        Text(c.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}
