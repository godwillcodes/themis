package codes.godwill.themis.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.adaptive.ShellLayout
import codes.godwill.themis.ui.components.ThemisMark
import codes.godwill.themis.ui.components.rememberHaptics
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.themisSpec
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild

/**
 * The outer screen's navigation: a floating pill of frosted glass over the content (Haze blur,
 * Android 12+). The selected tab grows to show its name on a brand-red pill; the others are
 * icons alone, each still a 48 dp target with its name for TalkBack. A tick of haptics on change.
 */
@Composable
internal fun FloatingNavBar(
    tab: AppTab,
    reviewCount: Int,
    onTab: (AppTab) -> Unit,
    haze: HazeState?,
    modifier: Modifier = Modifier,
) {
    val t = Themis.tokens
    val shape = RoundedCornerShape(t.shapes.bar)
    val glass = MaterialTheme.colorScheme.surfaceContainer
    val haptics = rememberHaptics()
    val glassModifier = if (haze != null) {
        Modifier.hazeChild(haze, shape, HazeStyle(backgroundColor = glass, tint = HazeTint(glass.copy(alpha = 0.72f)), blurRadius = 24.dp, noiseFactor = 0f))
    } else {
        Modifier.background(glass.copy(alpha = 0.96f), shape)
    }
    Row(
        modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(bottom = Spacing.x2)
            .shadow(if (t.skin == Skin.NOIR) 0.dp else 10.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
            .clip(shape)
            .then(glassModifier)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .padding(6.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppTab.entries.forEach { item ->
            BarItem(item, selected = item == tab, reviewCount = reviewCount) {
                if (item != tab) haptics.tick()
                onTab(item)
            }
        }
    }
}

@Composable
private fun BarItem(item: AppTab, selected: Boolean, reviewCount: Int, onClick: () -> Unit) {
    val reduced = LocalReducedMotion.current
    val c = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (selected) c.primary else Color.Transparent, themisSpec(MotionToken.EFFECTS, reduced), label = "bar-fill")
    val content by animateColorAsState(if (selected) c.onPrimary else c.onSurfaceVariant, themisSpec(MotionToken.EFFECTS, reduced), label = "bar-content")
    val label = stringResource(item.label)
    Row(
        Modifier
            .heightIn(min = 52.dp)
            .clip(CircleShape)
            .background(fill)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .semantics { contentDescription = label }
            .padding(horizontal = if (selected) 18.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TabGlyph(item, reviewCount, content)
        AnimatedVisibility(
            visible = selected,
            enter = expandHorizontally(themisSpec(MotionToken.FAST_SPATIAL, reduced)) + fadeIn(themisSpec(MotionToken.EFFECTS, reduced)),
            exit = shrinkHorizontally(themisSpec(MotionToken.FAST_SPATIAL, reduced)) + fadeOut(themisSpec(MotionToken.FAST_EFFECTS, reduced)),
        ) {
            Row {
                Spacer(Modifier.width(Spacing.x1))
                Text(label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
            }
        }
    }
}

/**
 * True under the inner screen's rail, which already carries the Themis mark, so a page header
 * there leaves its own mark out rather than show it twice.
 */
internal val LocalMarkInRail = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * The inner screen's navigation rail: the Themis mark at the top, then each tab as an icon in a
 * pill with its name underneath, the selected one in the brand red.
 */
@Composable
internal fun ThemisRail(tab: AppTab, reviewCount: Int, onTab: (AppTab) -> Unit, modifier: Modifier = Modifier) {
    val reduced = LocalReducedMotion.current
    val haptics = rememberHaptics()
    val c = MaterialTheme.colorScheme
    Column(
        modifier
            .width(ShellLayout.RailWidth)
            .fillMaxHeight()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(vertical = Spacing.x3)
            .selectableGroup(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.x2),
    ) {
        ThemisMark(size = 36.dp, color = c.primary)
        Spacer(Modifier.height(Spacing.x3))
        AppTab.entries.forEach { item ->
            val selected = item == tab
            val fill by animateColorAsState(if (selected) c.primary else Color.Transparent, themisSpec(MotionToken.EFFECTS, reduced), label = "rail-fill")
            val content by animateColorAsState(if (selected) c.onPrimary else c.onSurfaceVariant, themisSpec(MotionToken.EFFECTS, reduced), label = "rail-content")
            val label = stringResource(item.label)
            Column(
                Modifier
                    .selectable(selected = selected, role = Role.Tab, onClick = { if (!selected) haptics.tick(); onTab(item) })
                    .semantics(mergeDescendants = true) { contentDescription = label }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(width = 56.dp, height = 36.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
                    TabGlyph(item, reviewCount, content)
                }
                Spacer(Modifier.height(4.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) c.onSurface else c.onSurfaceVariant)
            }
        }
    }
}

/** A tab's icon, with the review count as a small amber badge (never red: red is the brand). */
@Composable
private fun TabGlyph(item: AppTab, reviewCount: Int, tint: Color) {
    Box {
        Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        if (item == AppTab.REVIEW && reviewCount > 0) {
            val warning = Themis.semantic.warning
            val spoken = stringResource(R.string.overview_review_banner, reviewCount)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(start = 14.dp)
                    .heightIn(min = 16.dp)
                    .clip(CircleShape)
                    .background(warning.container)
                    .border(1.5.dp, MaterialTheme.colorScheme.surfaceContainer, CircleShape)
                    .padding(horizontal = 4.dp)
                    .semantics { contentDescription = spoken },
                contentAlignment = Alignment.Center,
            ) {
                // In dp: the badge sits on a 24 dp icon and must not grow over it at large text
                // (the count is also spoken in full through its description).
                val size = with(LocalDensity.current) { 11.dp.toSp() }
                Text(reviewCount.coerceAtMost(99).toString(), style = MaterialTheme.typography.labelSmall.copy(fontSize = size, lineHeight = size), color = warning.onContainer)
            }
        }
    }
}
