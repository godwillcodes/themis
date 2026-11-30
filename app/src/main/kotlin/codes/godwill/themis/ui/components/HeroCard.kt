package codes.godwill.themis.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.Figure
import codes.godwill.themis.ui.model.Flow
import codes.godwill.themis.ui.model.MonthSummaryUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.Motion
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.math.BigInteger

/**
 * An amount that counts up from zero the first time it is shown, then holds. The last frame is
 * exactly [amount] (never a rounded neighbour), and TalkBack only ever hears the final amount in
 * words ([SpokenMoney]), never the numbers flying past. With reduced motion it simply appears.
 * Once counted, a fold, an unfold or a rotation does not count it again (saved state).
 */
@Composable
fun CountUpAmount(
    amount: UiMoney,
    modifier: Modifier = Modifier,
    style: TextStyle = AmountStyles.Hero,
    color: Color = MaterialTheme.colorScheme.onSurface,
    flow: Flow = Flow.NONE,
    /** What TalkBack reads; null when a parent already describes the amount (it then reads nothing here). */
    spoken: String? = SpokenMoney.phrase(amount, flow),
) {
    val reduced = LocalReducedMotion.current
    var counted by rememberSaveable(amount.minor, amount.currency) { mutableStateOf(false) }
    val progress = remember(amount) { Animatable(if (counted || reduced) 1f else 0f) }
    LaunchedEffect(amount, reduced) {
        if (!counted && !reduced) progress.animateTo(1f, tween(Motion.COUNT_UP_MS, easing = Motion.EmphasizedDecelerate))
        progress.snapTo(1f)
        counted = true
    }
    val shown = CountUp.frame(amount, progress.value)
    Text(
        text = MoneyFormat.format(shown, flow),
        modifier = modifier.clearAndSetSemantics { if (spoken != null) contentDescription = spoken },
        style = style,
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Visible,
    )
}

/** The count-up's arithmetic, in integer minor units. Pure, so it is tested. */
object CountUp {
    /** The amount shown at [progress] (0 to 1): a whole number of minor units, exactly [target] at 1. */
    fun frame(target: UiMoney, progress: Float): UiMoney {
        if (progress >= 1f) return target
        if (progress <= 0f) return UiMoney(0, target.currency)
        // Scaled in ten-thousandths so no floating point touches the money.
        val p = (progress * 10_000).toLong().coerceIn(0, 10_000)
        val minor = BigInteger.valueOf(target.minor).multiply(BigInteger.valueOf(p)).divide(BigInteger.valueOf(10_000)).toLong()
        return UiMoney(minor, target.currency)
    }

    /**
     * [part] as a whole percentage of [whole], rounded half up, at most [PERCENT_CAP] + 1 (meaning
     * "more than the cap"); null when [whole] is not positive or the currencies differ.
     */
    fun percent(part: UiMoney, whole: UiMoney): Int? {
        if (whole.minor <= 0 || part.currency != whole.currency) return null
        val p = BigInteger.valueOf(part.minor).multiply(BigInteger.valueOf(200)).add(BigInteger.valueOf(whole.minor))
            .divide(BigInteger.valueOf(whole.minor).shiftLeft(1))
        // One past the cap means "more than the cap".
        return p.toLong().coerceIn(0, PERCENT_CAP + 1L).toInt()
    }

    /** Percentages are shown up to this; [percent] returns one more for anything above it, read as "over 999%". */
    const val PERCENT_CAP = 999
}

/**
 * The month at a glance: the signature card at the top of the month. One huge number, money
 * out, counting up; under it what came in and the fees as two pills; and one bar that says how
 * much of what came in went out. Dressed by the skin: a white paper card (Ink), a black glass
 * slab with a red ember (Noir) or the brand red itself (Bold).
 *
 * Every figure is the engine's, shown as given; only the percentage is worked out here, in
 * integers. Each figure that has entries is a button that opens them.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MonthHeroCard(
    monthName: String,
    spent: UiMoney,
    received: UiMoney,
    fees: UiMoney,
    modifier: Modifier = Modifier,
    pending: UiMoney? = null,
    onOpenSpent: (() -> Unit)? = null,
    onOpenReceived: (() -> Unit)? = null,
    onOpenFees: (() -> Unit)? = null,
) {
    val t = Themis.tokens
    val hero = t.hero
    val shape = RoundedCornerShape(t.shapes.hero)
    val border = when (t.skin) {
        Skin.INK -> MaterialTheme.colorScheme.outlineVariant
        Skin.NOIR -> Color.White.copy(alpha = 0.10f)
        Skin.BOLD -> Color.Transparent
    }
    val pendingSpoken = if (pending != null && pending.minor != 0L) stringResource(R.string.hero_pending, SpokenMoney.amount(pending)) else null
    val spoken = listOfNotNull(stringResource(R.string.hero_spoken, monthName, SpokenMoney.amount(spent)), pendingSpoken).joinToString(". ")
    Box(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(hero.container, hero.containerEnd), start = Offset.Zero, end = Offset.Infinite))
            .border(1.dp, border, shape),
    ) {
        // The glow: a soft light behind the number, top-right. Decorative.
        Canvas(Modifier.matchParentSize()) {
            val alpha = when (t.skin) { Skin.INK -> if (t.dark) 0.20f else 0.07f; Skin.NOIR -> 0.38f; Skin.BOLD -> 0.45f }
            drawCircle(
                Brush.radialGradient(
                    listOf(hero.glow.copy(alpha = alpha), Color.Transparent),
                    center = Offset(size.width * 0.92f, size.height * 0.05f),
                    radius = size.maxDimension * 0.75f,
                ),
                radius = size.maxDimension,
                center = Offset(size.width * 0.92f, size.height * 0.05f),
            )
            if (t.skin == Skin.NOIR) {
                // A thin specular edge along the top, as on glass.
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.07f), Color.Transparent), endY = size.height * 0.35f))
            }
        }
        Column(Modifier.padding(horizontal = Spacing.x3, vertical = Spacing.x3)) {
            Column(
                Modifier
                    .then(if (onOpenSpent != null) Modifier.clickable(onClickLabel = stringResource(R.string.summary_open_figure), onClick = onOpenSpent) else Modifier)
                    .semantics(mergeDescendants = true) { contentDescription = spoken },
            ) {
                Text(
                    stringResource(R.string.hero_spent_in, monthName),
                    style = MaterialTheme.typography.titleSmall,
                    color = hero.contentMuted,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Spacer(Modifier.height(Spacing.half))
                CountUpAmount(spent, style = AmountStyles.Hero, color = hero.content, spoken = null)
                if (pending != null && pending.minor != 0L) {
                    Text(
                        stringResource(R.string.hero_pending, MoneyFormat.format(pending)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = hero.contentMuted,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }
            Spacer(Modifier.height(Spacing.x2))
            ShareOfIncome(spent, received)
            Spacer(Modifier.height(Spacing.x2))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                HeroPill(ThemisIcons.MoneyIn, stringResource(R.string.hero_received), received, Flow.IN, onOpenReceived)
                HeroPill(ThemisIcons.Fee, stringResource(R.string.hero_fees), fees, Flow.NONE, onOpenFees)
            }
        }
    }
}

/** [MonthHeroCard] for the engine's month summary; [onFigureClick] opens a figure's entries. */
@Composable
fun MonthHeroCard(summary: MonthSummaryUi, monthName: String, onFigureClick: (Figure) -> Unit, modifier: Modifier = Modifier) {
    fun open(f: Figure): (() -> Unit)? = if (summary.count(f) > 0) ({ onFigureClick(f) }) else null
    MonthHeroCard(
        monthName = monthName,
        spent = summary.total(Figure.MONEY_OUT),
        received = summary.total(Figure.MONEY_IN),
        fees = summary.total(Figure.FEES),
        pending = summary.total(Figure.PENDING),
        onOpenSpent = open(Figure.MONEY_OUT),
        onOpenReceived = open(Figure.MONEY_IN),
        onOpenFees = open(Figure.FEES),
        modifier = modifier,
    )
}

/** The bar under the hero number: money out as a share of money in, drawn to scale. */
@Composable
private fun ShareOfIncome(spent: UiMoney, received: UiMoney) {
    val hero = Themis.tokens.hero
    // Different currencies cannot be compared: no bar rather than a wrong one.
    if (spent.currency != received.currency) return
    val percent = CountUp.percent(spent, received)
    val label = when {
        percent == null -> stringResource(R.string.hero_nothing_in)
        percent > CountUp.PERCENT_CAP -> stringResource(R.string.hero_share_capped, CountUp.PERCENT_CAP)
        else -> stringResource(R.string.hero_share_of_income, percent)
    }
    Column(Modifier.semantics(mergeDescendants = true) {}) {
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(hero.track, cornerRadius = r)
            val f = ((percent ?: 0) / 100f).coerceIn(0f, 1f)
            if (f > 0f) drawRoundRect(hero.accent, size = Size(size.width * f, size.height), cornerRadius = r)
        }
        Spacer(Modifier.height(Spacing.x1))
        Text(label, style = MaterialTheme.typography.labelLarge, color = hero.contentMuted)
    }
}

@Composable
private fun HeroPill(icon: ImageVector, label: String, amount: UiMoney, flow: Flow, onClick: (() -> Unit)?) {
    val hero = Themis.tokens.hero
    val spoken = "$label, ${SpokenMoney.amount(amount)}"
    Row(
        Modifier
            .clip(CircleShape)
            .background(hero.track)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = stringResource(R.string.summary_open_figure), onClick = onClick) else Modifier)
            .heightIn(min = Spacing.touchTarget)
            .padding(horizontal = Spacing.x2)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = hero.content, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(Spacing.x1))
        Text(label, style = MaterialTheme.typography.labelLarge, color = hero.contentMuted, modifier = Modifier.clearAndSetSemantics {})
        Spacer(Modifier.width(Spacing.x1))
        Text(
            // The pill's arrow and word already say which way; the amount stays unsigned.
            MoneyFormat.format(amount),
            style = AmountStyles.Small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
            color = hero.content,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}
