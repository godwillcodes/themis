package codes.godwill.themis.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.toPath
import codes.godwill.themis.ui.theme.Backdrop
import codes.godwill.themis.ui.theme.ListTreatment
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import kotlin.random.Random

/**
 * The skin's page backdrop behind everything on a page: Ink's paper (a warm wash and a faint
 * grain), Noir's black glass with red embers glowing in from the edges, Bold's big soft red
 * shapes. Put it on a page's outermost container. Decorative and still: it does not scroll,
 * animate or carry meaning, and it is drawn only from the skin's own checked surfaces plus a
 * low-alpha accent.
 */
@Composable
fun Modifier.skinBackdrop(): Modifier {
        val look = Themis.look
        val blob = remember { android.graphics.Path().also { ExpressiveShapes.cookie.toPath(it) }.asComposePath() }
        val pebble = remember { android.graphics.Path().also { ExpressiveShapes.blob.toPath(it) }.asComposePath() }
        return this.drawWithCache {
            val base = Brush.verticalGradient(listOf(look.backdropTop, look.backdropBottom), endY = size.height * 0.6f)
            val accent = look.backdropAccent
            val a = look.backdropAccentAlpha
            // Paper grain: a fixed scatter (same seed every time, so it never shimmers).
            val grain = if (look.backdrop == Backdrop.PAPER) {
                val r = Random(7)
                val n = ((size.width * size.height) / (14.dp.toPx() * 14.dp.toPx())).toInt().coerceAtMost(4000)
                List(n) { Offset(r.nextFloat() * size.width, r.nextFloat() * size.height) }
            } else {
                emptyList()
            }
            fun shape(path: androidx.compose.ui.graphics.Path, cx: Float, cy: Float, radius: Float, turn: Float) =
                androidx.compose.ui.graphics.Path().apply {
                    addPath(path)
                    transform(Matrix().apply { translate(cx, cy); rotateZ(turn); scale(radius, radius) })
                }
            val bloomA = shape(blob, size.width * 1.02f, size.height * 0.02f, size.width * 0.62f, 12f)
            val bloomB = shape(pebble, -size.width * 0.08f, size.height * 0.58f, size.width * 0.42f, 30f)
            onDrawBehind {
                drawRect(base)
                when (look.backdrop) {
                    Backdrop.PAPER -> {
                        val dot = 0.6.dp.toPx()
                        drawPoints(grain, PointMode.Points, accent.copy(alpha = a), strokeWidth = dot * 2, cap = StrokeCap.Round)
                    }
                    Backdrop.EMBER -> {
                        val tr = Offset(size.width * 1.0f, 0f)
                        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = a), Color.Transparent), tr, size.width * 0.95f), size.width * 0.95f, tr)
                        val bl = Offset(0f, size.height * 0.72f)
                        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = a * 0.55f), Color.Transparent), bl, size.width * 0.7f), size.width * 0.7f, bl)
                    }
                    Backdrop.BLOOM -> {
                        drawPath(bloomA, accent.copy(alpha = a))
                        drawPath(bloomB, accent.copy(alpha = a * 0.7f))
                    }
                }
            }
        }
}

/**
 * A card in the skin's own material: a white sheet with a hairline on paper (Ink), a slab of
 * glass with a specular rim (Noir), a soft lifted pebble (Bold). [raised] brings it forward (the
 * headline insight, an active banner). With [onClick] the whole card is one button.
 */
@Composable
fun ThemisCard(
    modifier: Modifier = Modifier,
    raised: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    shape: Shape = RoundedCornerShape(Themis.tokens.shapes.card),
    color: Color = if (raised) Themis.look.cardRaised else Themis.look.card,
    contentPadding: PaddingValues = PaddingValues(Spacing.x2),
    content: @Composable ColumnScope.() -> Unit,
) {
    val look = Themis.look
    val border = if (look.cardBorder.alpha > 0f) BorderStroke(1.dp, look.cardBorder) else null
    val sheen = look.cardSheen
    val inner = @Composable {
        Column(
            Modifier
                .then(
                    if (sheen.alpha > 0f) {
                        Modifier.drawBehind {
                            drawRect(Brush.verticalGradient(listOf(sheen, Color.Transparent), endY = 28.dp.toPx()))
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(contentPadding),
            content = content,
        )
    }
    if (onClick != null) {
        Surface(modifier = modifier, shape = shape, color = color, border = border, shadowElevation = look.cardElevation) {
            Box(Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick)) { inner() }
        }
    } else {
        Surface(modifier = modifier, shape = shape, color = color, border = border, shadowElevation = look.cardElevation) { inner() }
    }
}

/** Where a row sits in its run of rows, so the skin can group, separate or float it. */
enum class ListPosition {
    ALONE, FIRST, MIDDLE, LAST;

    val isFirst: Boolean get() = this == ALONE || this == FIRST
    val isLast: Boolean get() = this == ALONE || this == LAST

    companion object {
        fun of(index: Int, count: Int): ListPosition = when {
            count <= 1 -> ALONE
            index == 0 -> FIRST
            index == count - 1 -> LAST
            else -> MIDDLE
        }
    }
}

/**
 * Dresses one row of a run of rows in the skin's list treatment: Ink leaves it flat and draws an
 * inset hairline under it (not after the last); Noir draws its slice of one glass slab, rounded at
 * the run's ends; Bold makes it a pebble of its own with air below. [inset] is where Ink's
 * hairline starts (past the leading mark). Apply it before the row's own padding and click.
 */
@Composable
fun Modifier.skinListItem(position: ListPosition, inset: Dp = 72.dp, horizontal: Dp = Spacing.x2): Modifier {
    val look = Themis.look
    val corner = Themis.tokens.shapes.card
    return when (look.list) {
        ListTreatment.HAIRLINE -> this
            .padding(horizontal = horizontal - Spacing.x1)
            .drawBehind {
                if (!position.isLast) {
                    val x = inset.toPx()
                    drawRect(look.divider, Offset(x, size.height - 1.dp.toPx()), Size(size.width - x - Spacing.x1.toPx(), 1.dp.toPx()))
                }
            }
        ListTreatment.GLASS_GROUP -> {
            val r = corner
            val shape = RoundedCornerShape(
                topStart = if (position.isFirst) r else 0.dp, topEnd = if (position.isFirst) r else 0.dp,
                bottomStart = if (position.isLast) r else 0.dp, bottomEnd = if (position.isLast) r else 0.dp,
            )
            this
                .padding(horizontal = horizontal)
                .background(look.rowContainer, shape)
                .drawBehind {
                    if (!position.isLast) {
                        val x = inset.toPx()
                        drawRect(look.divider, Offset(x, size.height - 1.dp.toPx()), Size(size.width - x - Spacing.x2.toPx(), 1.dp.toPx()))
                    }
                }
        }
        ListTreatment.PEBBLES -> this
            .padding(start = horizontal, end = horizontal, bottom = if (position.isLast) 0.dp else look.rowGap)
            .background(look.rowContainer, RoundedCornerShape(Themis.tokens.shapes.tile + 8.dp))
    }
}

/** What a button says about its weight: the one main action, a second choice, or a quiet link. */
enum class ButtonEmphasis { PRIMARY, TONAL, OUTLINED, TEXT }

/**
 * A button in the skin's shape (crisp on Ink, soft on Noir, a full pill on Bold), at least 48 dp
 * tall. The label is a plain verb that says what happens ("Label it", "Show me").
 */
@Composable
fun ThemisButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasis: ButtonEmphasis = ButtonEmphasis.PRIMARY,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val shape = RoundedCornerShape(Themis.look.buttonCorner)
    val m = modifier.heightIn(min = Spacing.touchTarget)
    val label = @Composable {
        Row(horizontalArrangement = Arrangement.Center) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.x1))
            }
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
    when (emphasis) {
        ButtonEmphasis.PRIMARY -> Button(onClick, m, enabled, shape = shape) { label() }
        ButtonEmphasis.TONAL -> FilledTonalButton(onClick, m, enabled, shape = shape) { label() }
        ButtonEmphasis.OUTLINED -> OutlinedButton(onClick, m, enabled, shape = shape) { label() }
        ButtonEmphasis.TEXT -> TextButton(onClick, m, enabled, shape = shape, colors = ButtonDefaults.textButtonColors()) { label() }
    }
}

/** A box sized to its content that wears the skin's backdrop: for previews and pages. */
@Composable
fun SkinPage(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.skinBackdrop()) { content() }
}
