package codes.godwill.themis.ui.screens.parts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.core.insights.FeeRoute
import codes.godwill.themis.ui.components.AmountText
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.theme.HeaderTreatment
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.DayMark
import codes.godwill.themis.ui.model.DueSoonUi
import codes.godwill.themis.ui.model.FeeRoutesUi
import codes.godwill.themis.ui.model.HeadsUpUi
import codes.godwill.themis.ui.model.PaceUi
import codes.godwill.themis.ui.model.UsefulUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import java.time.LocalDate

/*
 * The "what to do with this month" pieces. Each is a self-contained card drawn from [UsefulUi],
 * with every amount from the core, every figure opening its entries through [onOpenFigure], and
 * every visual also said in words for TalkBack. Hidden when it has nothing to say.
 */

/** Every useful card that has something to say, in reading order. */
@Composable
fun UsefulCards(useful: UsefulUi, today: LocalDate, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.x2)) {
        useful.pace?.let { UsefulPaceCard(it, today, onOpenFigure) }
        if (useful.comingUp.isNotEmpty()) UsefulComingUpCard(useful.comingUp, today, onOpenFigure)
        useful.feeRoutes?.let { UsefulFeeRoutesCard(it, onOpenFigure) }
        useful.headsUp?.let { UsefulHeadsUpCard(it, onOpenFigure) }
    }
}

/** A useful card in the skin's own material, as the insights' cards and the month's hero wear it. */
@Composable
private fun UsefulCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    ThemisCard(modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.x1)) { content() }
    }
}

/** The card's question, set as the insights screen sets its sections; [trailing] a quiet note at the end. */
@Composable
private fun CardTitle(text: String, trailing: String? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = if (Themis.look.header == HeaderTreatment.SHOUT) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        trailing?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// ---------------------------------------------------------------- Pace

/**
 * Money out since payday (or this month), a strip of the cycle's days drawn to scale, the pace
 * from day 7, the same days last time, and the no-spend days celebrated.
 */
@Composable
fun UsefulPaceCard(pace: PaceUi, today: LocalDate, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    UsefulCard(modifier) {
        CardTitle(
            stringResource(if (pace.payday) R.string.useful_pace_title_payday else R.string.useful_pace_title_month),
            stringResource(R.string.useful_pace_day_of, pace.day, pace.cycleDays),
        )
        AmountText(pace.outSoFar, style = AmountStyles.Figure)
        DayStrip(pace.days, Modifier.padding(vertical = Spacing.half))
        val projected = pace.projected
        val paydayDue = pace.nextPayday?.let { !it.isAfter(today) } == true
        if (paydayDue) {
            // Past the expected payday: a projection "by" a day gone by would read wrong.
            Text(stringResource(R.string.useful_pace_payday_due), style = MaterialTheme.typography.bodyLarge)
        } else if (projected != null) {
            val by = pace.nextPayday?.let { TimeFormat.day(it, today) } ?: stringResource(R.string.useful_pace_projection_month_end)
            val text = stringResource(R.string.useful_pace_projection, MoneyFormat.format(projected), by)
            val spoken = stringResource(R.string.useful_pace_projection, SpokenMoney.amount(projected), by)
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.semantics { contentDescription = spoken })
        } else {
            Text(stringResource(R.string.useful_pace_too_early), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        pace.previous?.let { prev ->
            val spokenPrevious = stringResource(R.string.useful_pace_previous, SpokenMoney.amount(prev))
            Text(
                stringResource(R.string.useful_pace_previous, MoneyFormat.format(prev)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics { contentDescription = spokenPrevious },
            )
        }
        if (pace.quietDays > 0) QuietPill(pace.quietDays, pace.quietStreak)
        if (pace.firstGuess) {
            Text(stringResource(R.string.useful_pace_first_guess), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = { onOpenFigure(pace.outFigureId) }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
            Text(stringResource(R.string.useful_open_spending))
        }
    }
}

/**
 * One rounded tick per day of the cycle: a spending day is filled, a no-spend day is a pill with
 * a dot in the money-in colour, today is a taller tick, days to come sit on the track, and days
 * before the messages start are an outline only, claiming nothing. Drawn to scale
 * across the width, so the cycle's progress reads at a glance.
 */
@Composable
private fun DayStrip(days: List<DayMark>, modifier: Modifier = Modifier) {
    // A day with money out is ink, as money out is everywhere in Themis; the accent marks today.
    val spent = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f)
    val quiet = Themis.semantic.moneyIn.fg
    val quietFill = Themis.semantic.moneyIn.container
    val ahead = MaterialTheme.colorScheme.surfaceContainerHighest
    val todayColor = MaterialTheme.colorScheme.primary
    val unknownColor = MaterialTheme.colorScheme.outlineVariant
    val unknown = days.count { it == DayMark.UNKNOWN }
    val counts = intArrayOf(days.count { it == DayMark.SPENT }, days.count { it == DayMark.QUIET }, days.count { it == DayMark.AHEAD })
    val description = if (unknown == 0) {
        stringResource(R.string.useful_pace_strip_description, counts[0], counts[1], counts[2])
    } else {
        stringResource(R.string.useful_pace_strip_description_unknown, counts[0], counts[1], counts[2], unknown)
    }
    Canvas(modifier.fillMaxWidth().height(28.dp).clearAndSetSemantics { contentDescription = description }) {
        if (days.isEmpty()) return@Canvas
        val gap = 3.dp.toPx()
        val w = ((size.width - gap * (days.size - 1)) / days.size).coerceAtLeast(1f)
        val short = size.height * 0.62f
        days.forEachIndexed { i, mark ->
            val x = i * (w + gap)
            val h = if (mark == DayMark.TODAY) size.height else short
            val top = (size.height - h) / 2f
            val r = CornerRadius(w / 2f, w / 2f)
            when (mark) {
                DayMark.SPENT -> drawRoundRect(spent, Offset(x, top), Size(w, h), r)
                DayMark.AHEAD -> drawRoundRect(ahead, Offset(x, top), Size(w, h), r)
                DayMark.UNKNOWN -> {
                    val stroke = 1.dp.toPx()
                    drawRoundRect(unknownColor, Offset(x + stroke / 2f, top + stroke / 2f), Size(w - stroke, h - stroke), r, style = Stroke(stroke))
                }
                DayMark.TODAY -> drawRoundRect(todayColor, Offset(x, top), Size(w, h), r)
                DayMark.QUIET -> {
                    // A no-spend day: a soft money-in pill with a dot at its heart, never mistaken for a gap.
                    drawRoundRect(quietFill, Offset(x, top), Size(w, h), r)
                    drawCircle(quiet, radius = (w / 2f) * 0.55f, center = Offset(x + w / 2f, top + h / 2f))
                }
            }
        }
    }
}

@Composable
private fun QuietPill(days: Int, streak: Int) {
    val swatch = Themis.semantic.moneyIn
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.half)) {
        Row(
            Modifier.background(swatch.container, CircleShape).padding(horizontal = Spacing.x1_5, vertical = Spacing.half),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ThemisIcons.Check, contentDescription = null, tint = swatch.onContainer, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Spacing.half))
            Text(pluralStringResource(R.plurals.useful_quiet_days, days, days), style = MaterialTheme.typography.labelLarge, color = swatch.onContainer)
        }
        if (streak > 0) {
            Text(pluralStringResource(R.plurals.useful_quiet_streak, streak, streak), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

// ---------------------------------------------------------------- Coming up

/** Regular payments expected within a week, soonest first, each opening the payments it was found from. */
@Composable
fun UsefulComingUpCard(due: List<DueSoonUi>, today: LocalDate, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    UsefulCard(modifier) {
        CardTitle(stringResource(R.string.useful_coming_title))
        Text(stringResource(R.string.useful_coming_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        due.forEach { d -> DueRow(d, today, onOpenFigure) }
    }
}

@Composable
private fun DueRow(d: DueSoonUi, today: LocalDate, onOpenFigure: (String) -> Unit) {
    val name = d.name ?: stringResource(R.string.useful_coming_unnamed)
    val day = TimeFormat.day(d.expected, today)
    val whenText = when {
        d.daysAway == 0 -> stringResource(R.string.useful_coming_today)
        d.daysAway == 1 -> stringResource(R.string.useful_coming_tomorrow)
        d.daysAway > 1 -> pluralStringResource(R.plurals.useful_coming_in_days, d.daysAway, d.daysAway)
        else -> pluralStringResource(R.plurals.useful_coming_overdue, -d.daysAway, -d.daysAway)
    }
    val spoken = listOf(name, stringResource(R.string.useful_coming_usual, SpokenMoney.amount(d.usual)), whenText, day).joinToString(", ")
    // A calm calendar tile; one that has passed its expected day takes the warning tint, so lateness shows in form.
    val late = d.daysAway < 0
    val tile = if (late) Themis.semantic.warning.container else MaterialTheme.colorScheme.surfaceContainerHighest
    val onTile = if (late) Themis.semantic.warning.onContainer else MaterialTheme.colorScheme.onSurface
    val monthColor = if (late) Themis.semantic.warning.onContainer else MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.useful_open_spending)) { onOpenFigure(d.figureId) }
            .clearAndSetSemantics { contentDescription = spoken }
            .heightIn(min = Spacing.touchTarget)
            .padding(vertical = Spacing.x1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).background(tile, MaterialTheme.shapes.medium).padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(d.expected.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, color = onTile)
            Text(
                d.expected.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.UK),
                style = MaterialTheme.typography.labelSmall, color = monthColor,
            )
        }
        Spacer(Modifier.width(Spacing.x1_5))
        // At large text the figure moves under the name, so the name keeps the row's width.
        val stacked = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(whenText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (stacked) {
                Row(verticalAlignment = Alignment.Bottom) {
                    AmountText(d.usual, style = AmountStyles.Small)
                    Spacer(Modifier.width(Spacing.x1))
                    Text(stringResource(R.string.useful_coming_usual_label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (!stacked) {
            Spacer(Modifier.width(Spacing.x1))
            Column(horizontalAlignment = Alignment.End) {
                AmountText(d.usual, style = AmountStyles.Small)
                Text(stringResource(R.string.useful_coming_usual_label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------------------------------------------------------------- Fee routes

/** Which way of moving money the month's printed fees came from, each bar to scale, each row opening its fees. */
@Composable
fun UsefulFeeRoutesCard(fees: FeeRoutesUi, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    UsefulCard(modifier) {
        CardTitle(stringResource(R.string.useful_fees_title))
        val spokenTotal = stringResource(R.string.useful_fees_total, SpokenMoney.amount(fees.total))
        if (fees.total.minor == 0L) {
            Text(stringResource(R.string.useful_fees_none), style = MaterialTheme.typography.bodyLarge)
        } else {
            Text(
                stringResource(R.string.useful_fees_total, MoneyFormat.format(fees.total)),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.clearAndSetSemantics { contentDescription = spokenTotal },
            )
        }
        val max = (fees.routes.maxOfOrNull { it.fees.minor } ?: 0L).coerceAtLeast(1L)
        val fill = Themis.semantic.fee.fg
        val track = MaterialTheme.colorScheme.surfaceContainerHighest
        // A route that cost nothing has no bar to draw; the free sends get their own line below.
        fees.routes.filter { it.fees.minor > 0 }.forEach { r ->
            val label = stringResource(feeRouteLabel(r.route))
            val detail = stringResource(R.string.useful_route_detail, r.withFee, r.payments)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = stringResource(R.string.useful_open_spending)) { onOpenFigure(r.figureId) }
                    .clearAndSetSemantics { contentDescription = "$label, ${SpokenMoney.amount(r.fees)}, $detail" }
                    .heightIn(min = Spacing.touchTarget)
                    .padding(vertical = Spacing.half),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    AmountText(r.fees, style = AmountStyles.Small)
                }
                Spacer(Modifier.height(Spacing.half))
                val fraction = (r.fees.minor.toFloat() / max).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(6.dp).background(track, CircleShape)) {
                    if (fraction > 0f) Box(Modifier.widthIn(min = 6.dp).fillMaxWidth(fraction).height(6.dp).background(fill, CircleShape))
                }
                Spacer(Modifier.height(Spacing.half))
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (fees.freeOnAirtel > 0) {
            Text(
                pluralStringResource(R.plurals.useful_fees_free_on_airtel, fees.freeOnAirtel, fees.freeOnAirtel),
                style = MaterialTheme.typography.bodyMedium,
                color = Themis.semantic.moneyIn.fg,
            )
        }
    }
}

/** A way of moving money, as the fee routes card and its entries page name it. */
internal fun feeRouteLabel(route: FeeRoute): Int = when (route) {
    FeeRoute.SEND_TO_MPESA -> R.string.useful_route_send_to_mpesa
    FeeRoute.SEND_ON_AIRTEL -> R.string.useful_route_send_on_airtel
    FeeRoute.PAY_VIA_MPESA -> R.string.useful_route_pay_via_mpesa
    FeeRoute.AIRTEL_PAYMENTS -> R.string.useful_route_airtel_payments
    FeeRoute.BANK -> R.string.useful_route_bank
}

// ---------------------------------------------------------------- Heads-up

/** Failed payments and possible double charges, said warmly and plainly, each with a way to look. */
@Composable
fun UsefulHeadsUpCard(heads: HeadsUpUi, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    val warn = Themis.semantic.warning
    UsefulCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(ThemisIcons.Warning, contentDescription = null, tint = warn.fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.x1))
            CardTitle(stringResource(R.string.useful_heads_title))
        }
        if (heads.retriedOk > 0) {
            Text(pluralStringResource(R.plurals.useful_heads_retried, heads.retriedOk, heads.retriedOk), style = MaterialTheme.typography.bodyMedium)
        }
        if (heads.notThrough > 0) {
            Text(pluralStringResource(R.plurals.useful_heads_not_through, heads.notThrough, heads.notThrough), style = MaterialTheme.typography.bodyMedium)
        }
        heads.twice.forEach { t ->
            val text = twiceText(t.name, t.minutesApart, MoneyFormat.format(t.amount))
            val spoken = twiceText(t.name, t.minutesApart, SpokenMoney.amount(t.amount))
            Column(
                Modifier.fillMaxWidth().background(warn.container, MaterialTheme.shapes.medium).padding(Spacing.x1_5),
                verticalArrangement = Arrangement.spacedBy(Spacing.half),
            ) {
                Text(text, style = MaterialTheme.typography.bodyLarge, color = warn.onContainer, modifier = Modifier.clearAndSetSemantics { contentDescription = spoken })
                Text(stringResource(R.string.useful_heads_twice_note), style = MaterialTheme.typography.bodySmall, color = warn.onContainer)
                TextButton(onClick = { onOpenFigure(t.figureId) }, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                    Text(stringResource(R.string.useful_open_spending), color = warn.onContainer)
                }
            }
        }
    }
}

@Composable
private fun twiceText(name: String?, minutes: Int, shown: String): String =
    if (minutes == 0) {
        if (name != null) stringResource(R.string.useful_heads_twice_same_minute, shown, name)
        else stringResource(R.string.useful_heads_twice_same_minute_unnamed, shown)
    } else if (name != null) pluralStringResource(R.plurals.useful_heads_twice, minutes, shown, name, minutes)
    else pluralStringResource(R.plurals.useful_heads_twice_unnamed, minutes, shown, minutes)
