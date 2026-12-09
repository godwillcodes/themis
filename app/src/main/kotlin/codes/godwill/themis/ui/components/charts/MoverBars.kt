package codes.godwill.themis.ui.components.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.model.MoverUi
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Spacing

/**
 * What moved against the same days of last month: one row per category, a bar growing right from
 * a centre line for more and left for less, each with its signed amount printed ("+KSh 2,400",
 * "−KSh 900"), so direction never rests on colour (less is the money-in colour, more the series
 * colour). Each row opens this month's and last month's entries, each under its own total.
 */
@Composable
fun MoverBars(movers: List<MoverUi>, onOpenFigure: (String) -> Unit, modifier: Modifier = Modifier) {
    val colors = ChartColors.current()
    val max = movers.maxOfOrNull { Math.abs(it.change.minor) }?.coerceAtLeast(1L) ?: 1L
    val enter = rememberEnter(movers)
    val big = LocalDensity.current.fontScale >= 1.5f
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        // "KSh 10,640 → KSh 11,060" needs about half a phone's width; in a narrow column the bar goes under it.
        val stacked = big || maxWidth < 360.dp
        Column(Modifier.fillMaxWidth()) {
            movers.forEach { m ->
                val change = m.change
                val more = change.minor > 0
                val signed = (if (more) "+" else "") + MoneyFormat.format(change)
                val spoken = stringResource(
                    if (more) R.string.charts_mover_more_spoken else R.string.charts_mover_less_spoken,
                    m.label, SpokenMoney.amount(UiMoney(Math.abs(change.minor), change.currency)),
                    SpokenMoney.amount(m.current), SpokenMoney.amount(m.previous),
                )
                val id = m.figureId
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = Spacing.touchTarget)
                        .then(if (id != null) Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.summary_open_figure)) { onOpenFigure(id) } else Modifier)
                        .clearAndSetSemantics { contentDescription = spoken }
                        .padding(vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(m.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(Spacing.x1))
                        Text(
                            signed,
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = NUMERIC_FEATURES),
                            color = if (more) MaterialTheme.colorScheme.onSurface else colors.moneyIn,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    val fromTo = @Composable { mod: Modifier ->
                        Text(
                            stringResource(R.string.charts_mover_from_to, MoneyFormat.format(m.previous), MoneyFormat.format(m.current)),
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = NUMERIC_FEATURES),
                            color = colors.label,
                            maxLines = 1,
                            modifier = mod,
                        )
                    }
                    val fill = if (more) colors.series else colors.moneyIn
                    val bar = @Composable { mod: Modifier ->
                        Canvas(mod.height(10.dp)) {
                            val mid = size.width / 2f
                            drawLine(colors.axis, Offset(mid, -3.dp.toPx()), Offset(mid, size.height + 3.dp.toPx()), 1.dp.toPx())
                            val w = ((size.width / 2f - 2.dp.toPx()) * (Math.abs(change.minor).toFloat() / max) * enter).coerceAtLeast(3.dp.toPx())
                            val r = CornerRadius(size.height / 2f)
                            val x = if (more) mid + 1.dp.toPx() else mid - 1.dp.toPx() - w
                            drawRoundRect(fill, Offset(x, 0f), Size(w, size.height), r)
                        }
                    }
                    if (stacked) {
                        fromTo(Modifier)
                        Spacer(Modifier.height(4.dp))
                        bar(Modifier.fillMaxWidth())
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            fromTo(Modifier.weight(1f))
                            Spacer(Modifier.width(Spacing.x1))
                            bar(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
