package codes.godwill.themis.ui.screens.parts

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.model.NudgeLevelUi
import codes.godwill.themis.ui.model.NudgesUi
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.LocalReducedMotion
import codes.godwill.themis.ui.theme.MotionToken
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.themisSpec
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Where the rows' text starts: after the icon tile, as in every settings row. */
private val Inset = Spacing.x2 + 40.dp + Spacing.x2

/**
 * The firmer-prompts settings, inside the notifications card: how firmly to ask (Gentle, Firm,
 * Relentless) with the rhythm it means drawn as a small timeline, the daily spending update with
 * its time, and the balance check. The timeline is decoration: the sentence under it says the same.
 */
@Composable
fun NudgeRows(
    nudges: NudgesUi,
    onLevel: (NudgeLevelUi) -> Unit,
    onDaily: (Boolean, Int) -> Unit,
    onBalanceCheck: (Boolean) -> Unit,
) {
    SettingsRow(
        ThemisIcons.Bell,
        stringResource(R.string.settings_nudge_title),
        body = stringResource(R.string.settings_nudge_body),
        tint = Themis.semantic.warning.fg,
    )
    Column(Modifier.fillMaxWidth().padding(start = Spacing.x2, end = Spacing.x2, bottom = Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
        LevelControl(nudges.level, onLevel)
        Rhythm(nudges.level)
    }
    RowDivider()
    SettingsRow(
        ThemisIcons.Spark,
        stringResource(R.string.settings_daily_title),
        body = stringResource(R.string.settings_daily_body),
        tint = Themis.semantic.moneyOut.fg,
        end = RowEnd.Toggle(nudges.dailyOn),
        onToggle = { onDaily(it, nudges.dailyMinute) },
    )
    if (nudges.dailyOn) DailyTime(nudges.dailyMinute) { onDaily(true, it) }
    RowDivider()
    SettingsRow(
        ThemisIcons.Scales,
        stringResource(R.string.settings_balance_check_title),
        body = stringResource(R.string.settings_balance_check_body),
        tint = Themis.semantic.transfer.fg,
        end = RowEnd.Toggle(nudges.balanceCheck),
        onToggle = onBalanceCheck,
    )
}

/** How hard each level leans in, for its little signal glyph: one, two or three bars. */
private fun NudgeLevelUi.bars(): Int = ordinal + 1

/**
 * Three equal segments, each a signal glyph and a name; the indicator slides to the chosen one
 * on a spatial spring (or jumps, with reduced motion). Stacked at large text.
 */
@Composable
private fun LevelControl(level: NudgeLevelUi, onLevel: (NudgeLevelUi) -> Unit) {
    val reduced = LocalReducedMotion.current
    val c = MaterialTheme.colorScheme
    val levels = NudgeLevelUi.entries
    if (LocalDensity.current.fontScale >= 1.5f) {
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
            levels.forEach { l ->
                LevelSegment(l, l == level, Modifier.fillMaxWidth().clip(CircleShape).background(if (l == level) c.primary else c.surfaceContainerHigh)) { onLevel(l) }
            }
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
        val unit = maxWidth / levels.size
        val x by animateDpAsState(unit * levels.indexOf(level), themisSpec(MotionToken.FAST_SPATIAL, reduced), label = "nudge-indicator")
        Box(Modifier.offset(x = x).width(unit).fillMaxHeight().clip(CircleShape).background(c.primary))
        Row(Modifier.fillMaxWidth().fillMaxHeight().selectableGroup()) {
            levels.forEach { l -> LevelSegment(l, l == level, Modifier.weight(1f).fillMaxHeight()) { onLevel(l) } }
        }
    }
}

@Composable
private fun LevelSegment(level: NudgeLevelUi, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val reduced = LocalReducedMotion.current
    val c = MaterialTheme.colorScheme
    val content by animateColorAsState(if (selected) c.onPrimary else c.onSurfaceVariant, themisSpec(MotionToken.EFFECTS, reduced), label = "nudge-segment")
    Row(
        modifier
            .heightIn(min = Spacing.touchTarget)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Spacing.x1),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SignalGlyph(level.bars(), content)
        Spacer(Modifier.width(6.dp))
        Text(stringResource(level.label), style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1, textAlign = TextAlign.Center)
    }
}

/** Three rising bars, [lit] of them solid: how hard the level leans in. Decorative. */
@Composable
private fun SignalGlyph(lit: Int, color: Color) {
    Canvas(Modifier.size(width = 14.dp, height = 14.dp)) {
        val gap = size.width / 7f
        val w = (size.width - 2 * gap) / 3f
        for (i in 0 until 3) {
            val h = size.height * (0.45f + 0.275f * i)
            drawRoundRect(
                color = if (i < lit) color else color.copy(alpha = 0.3f),
                topLeft = Offset(i * (w + gap), size.height - h),
                size = Size(w, h),
                cornerRadius = CornerRadius(w / 2f),
            )
        }
    }
}

/** One stop on the rhythm: its label, and the levels that use it. */
private class Stop(val label: String, val usedBy: Set<NudgeLevelUi>)

/**
 * The chosen level as a rhythm: "You pay", then each reminder, then the 7 pm round-up, on a line;
 * the stops this level uses are solid, the others faint. The sentence under it says the same in
 * words, and is what TalkBack reads.
 */
@Composable
private fun Rhythm(level: NudgeLevelUi) {
    val c = MaterialTheme.colorScheme
    val accent = Themis.semantic.warning.fg
    val all = NudgeLevelUi.entries.toSet()
    val firmUp = setOf(NudgeLevelUi.FIRM, NudgeLevelUi.RELENTLESS)
    val stops = listOf(
        Stop(stringResource(R.string.settings_nudge_stop_pay), all),
        Stop(stringResource(R.string.settings_nudge_stop_30m), firmUp),
        Stop(stringResource(R.string.settings_nudge_stop_3h), firmUp),
        Stop(stringResource(R.string.settings_nudge_stop_6h), setOf(NudgeLevelUi.RELENTLESS)),
        Stop(stringResource(R.string.settings_nudge_stop_7pm), all),
    )
    val words = stringResource(level.body) + " " + stringResource(R.string.settings_nudge_quiet_note)
    Surface(
        shape = RoundedCornerShape(Themis.tokens.shapes.tile),
        color = c.surfaceContainerHighest.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = words },
    ) {
        Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
            Box(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
                // The line behind the dots, drawn from the first stop's centre to the last's.
                val reduced = LocalReducedMotion.current
                val line by animateColorAsState(c.outlineVariant, themisSpec(MotionToken.EFFECTS, reduced), label = "rhythm-line")
                Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                    val step = size.width / stops.size
                    drawLine(line, Offset(step / 2f, size.height / 2f), Offset(size.width - step / 2f, size.height / 2f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                    stops.forEachIndexed { i, s ->
                        val on = level in s.usedBy
                        val centre = Offset(step * i + step / 2f, size.height / 2f)
                        drawCircle(c.surfaceContainerHighest, radius = 7.dp.toPx(), center = centre)
                        if (on) drawCircle(if (i == stops.lastIndex) accent else c.primary, radius = 6.dp.toPx(), center = centre)
                        else drawCircle(line, radius = 5.dp.toPx(), center = centre, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
                stops.forEach { s ->
                    val on = level in s.usedBy
                    Text(
                        s.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (on) c.onSurface else c.onSurfaceVariant.copy(alpha = 0.6f),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            Text(words, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, modifier = Modifier.clearAndSetSemantics { })
        }
    }
}

/** "Arrives at 8:30 PM", a chip that opens the time picker. The choice survives a fold. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DailyTime(minute: Int, onChange: (Int) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val time = LocalTime.of(minute / 60, minute % 60).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    val description = stringResource(R.string.settings_daily_at_spoken, time)
    Surface(
        onClick = { picking = true },
        shape = RoundedCornerShape(Themis.tokens.shapes.tile),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier
            .padding(start = Inset, end = Spacing.x2, bottom = Spacing.x2)
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .semantics { contentDescription = description },
    ) {
        Column(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
            Text(stringResource(R.string.settings_daily_at), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(time, style = AmountStyles.Row.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize), color = MaterialTheme.colorScheme.onSurface)
        }
    }
    if (picking) {
        val state = rememberTimePickerState(minute / 60, minute % 60, is24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current))
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.settings_daily_pick)) },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = {
                    picking = false
                    onChange(state.hour * 60 + state.minute)
                }) { Text(stringResource(R.string.settings_time_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.settings_cancel)) } },
        )
    }
}
