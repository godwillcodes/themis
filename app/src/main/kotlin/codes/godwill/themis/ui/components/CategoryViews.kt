package codes.godwill.themis.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.CategoryStyle
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.themisSpec

/** How much of a category's hue tints its tile: enough to carry the colour, quiet enough for the glyph to hold 3:1. */
const val CATEGORY_TINT = 0.16f

/** The tile fill for a hue over [surface]. */
fun categoryTint(hue: Color, surface: Color): Color = hue.copy(alpha = CATEGORY_TINT).compositeOver(surface)

/**
 * A category's glyph on a soft tile of its hue: the leading mark of a categorised row and of a
 * chart's legend. Decorative (the name is always beside it).
 */
@Composable
fun CategoryGlyph(style: CategoryStyle, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    val hue = style.color
    val tile = Themis.tokens.shapes.tile
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(tile * (size / 44.dp)))
            .background(categoryTint(hue, MaterialTheme.colorScheme.surface)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(style.glyph, contentDescription = null, tint = hue, modifier = Modifier.size(size * 0.5f))
    }
}

/**
 * A category as a chip: glyph, name and, when [selected], a filled hue with a check. For quick
 * answers in "what was this for?" and for filters. A 48 dp touch target; the selection eases in
 * on an effects spring.
 */
@Composable
fun CategoryChip(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: CategoryStyle = CategoryStyle.ofName(name),
) {
    val reduced = LocalReducedMotion.current
    val hue = style.color
    val surface = MaterialTheme.colorScheme.surface
    val fill by animateColorAsState(if (selected) categoryTint(hue, surface) else surface, themisSpec(MotionToken.EFFECTS, reduced), label = "chip-fill")
    val edge by animateColorAsState(if (selected) hue else MaterialTheme.colorScheme.outlineVariant, themisSpec(MotionToken.EFFECTS, reduced), label = "chip-edge")
    Row(
        modifier
            .heightIn(min = Spacing.touchTarget)
            .clip(CircleShape)
            .background(fill)
            .border(BorderStroke(if (selected) 1.5.dp else 1.dp, edge), CircleShape)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(start = Spacing.x1_5, end = Spacing.x2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (selected) ThemisIcons.Check else style.glyph, contentDescription = null, tint = hue, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(Spacing.x1))
        Text(name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
    }
}

/**
 * A category as a square-ish tile for grids: big glyph, name and an optional amount. Pressing
 * squashes it slightly (expressive feedback). [onClick] opens the category.
 */
@Composable
fun CategoryTile(
    name: String,
    modifier: Modifier = Modifier,
    amount: UiMoney? = null,
    style: CategoryStyle = CategoryStyle.ofName(name),
    onClick: (() -> Unit)? = null,
) {
    val hue = style.color
    val shapes = Themis.tokens.shapes
    val spoken = listOfNotNull(name, amount?.let(SpokenMoney::amount)).joinToString(", ")
    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        shape = RoundedCornerShape(shapes.card),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        Column(Modifier.padding(Spacing.x2).clearAndSetSemantics {}) {
            CategoryGlyph(style, size = 40.dp)
            Spacer(Modifier.height(Spacing.x1_5))
            Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (amount != null) {
                Text(MoneyFormat.format(amount), style = AmountStyles.Small, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(Spacing.half))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(hue))
        }
    }
}

/**
 * Which account a transaction came from, as a monogram: letters plus a shape of its own (Airtel
 * Money a circle, Absa a rounded square, PesaLink a diamond-cut square, Kenya Power a squircle),
 * so the two red-branded providers are never told apart by colour alone. Fixed fills, white
 * letters at 4.5:1 or more. Colours and letters only: never a provider's logo.
 */
@Composable
fun ProviderMonogram(account: AccountUi, modifier: Modifier = Modifier, size: Dp = 20.dp, ring: Color = MaterialTheme.colorScheme.surface) {
    val (letters, fill, shape) = when (account) {
        AccountUi.AIRTEL_MONEY -> Triple("AM", Color(0xFFE40000), CircleShape)
        AccountUi.ABSA -> Triple("AB", Color(0xFF8B1538), RoundedCornerShape(size * 0.22f))
        AccountUi.PESALINK -> Triple("PL", Color(0xFF1B4F72), RoundedCornerShape(topStart = size * 0.5f, bottomEnd = size * 0.5f, topEnd = size * 0.12f, bottomStart = size * 0.12f))
        AccountUi.KENYA_POWER -> Triple("KP", Color(0xFF7A4B00), RoundedCornerShape(size * 0.36f))
    }
    val name = stringResource(account.label)
    // Sized in dp, not sp: the monogram is a mark, not text to read (its name is spoken instead).
    val letterSize = with(LocalDensity.current) { (size * 0.4f).toSp() }
    Box(
        modifier
            .size(size + 4.dp)
            .background(ring, if (shape == CircleShape) CircleShape else RoundedCornerShape(size * 0.36f))
            .padding(2.dp)
            .clip(shape)
            .background(fill)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            letters,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = letterSize, lineHeight = letterSize * 1.1f, fontWeight = FontWeight.Bold, letterSpacing = 0.sp),
            maxLines = 1,
        )
    }
}
