package codes.godwill.themis.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.theme.Appearance
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.ThemeMode
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.ThemisPalette
import codes.godwill.themis.ui.theme.themisSpec

/**
 * Settings, "Look and feel": light or dark as a three-way segmented control with a sliding red
 * indicator, the skin as three little previews, and "Match my wallpaper". A choice applies at
 * once, everywhere: the whole palette crossfades (ThemisTheme), the system bars follow, and the
 * phone remembers it for the splash screen. A haptic tick on each change.
 */
@Composable
fun AppearanceSection(
    appearance: Appearance,
    onMode: (ThemeMode) -> Unit,
    onSkin: (Skin) -> Unit,
    onMatchWallpaper: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    Column(modifier.padding(horizontal = Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x2)) {
        Text(stringResource(R.string.appearance_mode_label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        ModeControl(appearance.mode) { if (it != appearance.mode) { haptics.tick(); onMode(it) } }
        Text(stringResource(R.string.appearance_skin_label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Three across while the words fit; one above another at large text, so a skin's name is
        // never broken mid-word.
        if (LocalDensity.current.fontScale >= 1.5f) {
            Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                Skin.entries.forEach { skin ->
                    SkinCard(skin, selected = skin == appearance.skin, modifier = Modifier.fillMaxWidth()) {
                        if (skin != appearance.skin) { haptics.tick(); onSkin(skin) }
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                Skin.entries.forEach { skin ->
                    SkinCard(skin, selected = skin == appearance.skin, modifier = Modifier.weight(1f)) {
                        if (skin != appearance.skin) { haptics.tick(); onSkin(skin) }
                    }
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .toggleable(value = appearance.matchWallpaper, role = Role.Switch, onValueChange = { haptics.tick(); onMatchWallpaper(it) }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.appearance_wallpaper_title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Text(stringResource(R.string.appearance_wallpaper_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(Spacing.x2))
            Switch(checked = appearance.matchWallpaper, onCheckedChange = null)
        }
    }
}

private val ModeOptions = listOf(
    Triple(ThemeMode.SYSTEM, R.string.appearance_mode_system, ThemisIcons.Phone),
    Triple(ThemeMode.LIGHT, R.string.appearance_mode_light, ThemisIcons.Sun),
    Triple(ThemeMode.DARK, R.string.appearance_mode_dark, ThemisIcons.Moon),
)

/** Three equal segments; the red indicator slides to the chosen one on a spatial spring. Stacks at large text. */
@Composable
private fun ModeControl(mode: ThemeMode, onMode: (ThemeMode) -> Unit) {
    val reduced = LocalReducedMotion.current
    val c = MaterialTheme.colorScheme
    val stacked = LocalDensity.current.fontScale >= 1.5f
    val index = ModeOptions.indexOfFirst { it.first == mode }
    if (stacked) {
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
            ModeOptions.forEach { (m, label, icon) -> Segment(m == mode, label, icon, Modifier.fillMaxWidth().clip(CircleShape).background(if (m == mode) c.primary else c.surfaceContainerHigh)) { onMode(m) } }
        }
        return
    }
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(CircleShape)
            .background(c.surfaceContainerHigh)
            .padding(4.dp),
    ) {
        // "Follow my phone" is the longest label, so its segment is wider; the indicator slides
        // and stretches between the segments' real positions.
        val weights = listOf(1.5f, 1f, 1f)
        val unit = maxWidth / weights.sum()
        val x by animateDpAsState(unit * weights.take(index).sum(), themisSpec(MotionToken.FAST_SPATIAL, reduced), label = "mode-indicator-x")
        val w by animateDpAsState(unit * weights[index], themisSpec(MotionToken.FAST_SPATIAL, reduced), label = "mode-indicator-w")
        Box(Modifier.offset(x = x).width(w).fillMaxHeight().clip(CircleShape).background(c.primary))
        Row(Modifier.fillMaxWidth().fillMaxHeight().selectableGroup()) {
            ModeOptions.forEachIndexed { i, (m, label, icon) -> Segment(m == mode, label, icon, Modifier.weight(weights[i]).fillMaxHeight()) { onMode(m) } }
        }
    }
}

@Composable
private fun Segment(selected: Boolean, label: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, onClick: () -> Unit) {
    val reduced = LocalReducedMotion.current
    val c = MaterialTheme.colorScheme
    val content by animateColorAsState(if (selected) c.onPrimary else c.onSurfaceVariant, themisSpec(MotionToken.EFFECTS, reduced), label = "segment")
    Row(
        modifier
            .heightIn(min = Spacing.touchTarget)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Spacing.x1),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = content, maxLines = 2, textAlign = TextAlign.Center)
    }
}

/** A skin as a tiny preview of its hero surface (its own colours, light version), its name and its one-liner. */
@Composable
private fun SkinCard(skin: Skin, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val reduced = LocalReducedMotion.current
    val c = MaterialTheme.colorScheme
    val (name, body) = when (skin) {
        Skin.INK -> R.string.appearance_skin_ink to R.string.appearance_skin_ink_body
        Skin.NOIR -> R.string.appearance_skin_noir to R.string.appearance_skin_noir_body
        Skin.BOLD -> R.string.appearance_skin_bold to R.string.appearance_skin_bold_body
    }
    val edge by animateColorAsState(if (selected) c.primary else c.outlineVariant, themisSpec(MotionToken.EFFECTS, reduced), label = "skin-edge")
    val p = ThemisPalette.of(skin, dark = false)
    val label = stringResource(name)
    val bodyText = stringResource(body)
    val selectedWord = stringResource(R.string.appearance_selected)
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .border(BorderStroke(if (selected) 2.dp else 1.dp, edge), RoundedCornerShape(20.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(label, bodyText, selectedWord.takeIf { selected }).joinToString(", ") }
            .padding(Spacing.x1),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.linearGradient(listOf(Color(p.scheme.surface), Color(p.scheme.surfaceContainerHigh))))
                .clearAndSetSemantics {},
        ) {
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .fillMaxWidth(0.78f)
                    .height(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(Color(p.hero.container), Color(p.hero.containerEnd))))
                    .border(1.dp, Color(p.scheme.outlineVariant).copy(alpha = if (skin == Skin.INK) 1f else 0f), RoundedCornerShape(10.dp)),
            ) {
                Box(Modifier.align(Alignment.CenterStart).padding(start = 8.dp).width(28.dp).height(6.dp).clip(CircleShape).background(Color(p.hero.content)))
            }
        }
        Spacer(Modifier.height(Spacing.x1))
        Text(label, style = MaterialTheme.typography.titleSmall, color = c.onSurface, modifier = Modifier.clearAndSetSemantics {})
        Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 3, modifier = Modifier.clearAndSetSemantics {})
    }
}
