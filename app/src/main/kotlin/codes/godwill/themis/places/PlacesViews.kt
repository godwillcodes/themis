package codes.godwill.themis.places

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.ui.components.ButtonEmphasis
import codes.godwill.themis.ui.components.PageTopBar
import codes.godwill.themis.ui.components.ThemisButton
import codes.godwill.themis.ui.components.ThemisCard
import codes.godwill.themis.ui.screens.parts.FlowCard
import codes.godwill.themis.ui.screens.parts.RowDivider
import codes.godwill.themis.ui.screens.parts.RowEnd
import codes.godwill.themis.ui.screens.parts.SettingsRow
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

// ---- The card on a transaction ------------------------------------------------------------------

/**
 * "Where you paid" on a transaction: a hand-drawn target (no map, no network) with the accuracy
 * drawn to scale inside a labelled ring, the coordinates, how precise and how timely the fix is,
 * and one button that hands the point to the owner's maps app.
 */
@Composable
fun PaymentPlaceCard(place: PaymentPlaceUi, onOpenMaps: () -> Unit, modifier: Modifier = Modifier, mapsMissing: Boolean = false) {
    val r = LocalContext.current.resources
    val tint = Themis.semantic.transfer.fg
    val coords = PlaceFormat.coordinates(r, place.latitude, place.longitude)
    val accuracy = PlaceFormat.accuracy(r, place.accuracyM)
    val spoken = stringResource(R.string.places_card_title) + ". " +
        PlaceFormat.coordinatesSpoken(r, place.latitude, place.longitude) + ", " + PlaceFormat.accuracy(r, place.accuracyM, spoken = true) + ". " +
        PlaceFormat.provider(r, place.provider) + ". " + PlaceFormat.timing(r, place)
    val stacked = LocalDensity.current.fontScale >= 1.5f
    ThemisCard(modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1)) {
        Text(
            stringResource(R.string.places_card_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(bottom = Spacing.x1_5).semantics { heading() },
        )
        val facts = @Composable { m: Modifier ->
            Column(m) {
                Text(
                    coords,
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = NUMERIC_FEATURES),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(Spacing.x1))
                AccuracyPill(accuracy, rough = (place.accuracyM ?: 0f) > PlaceFormat.ROUGH_M)
                Spacer(Modifier.height(Spacing.x1))
                Text(PlaceFormat.provider(r, place.provider), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(PlaceFormat.timing(r, place), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box(Modifier.clearAndSetSemantics { contentDescription = spoken }) {
            if (stacked) {
                Column {
                    PlaceTarget(place.accuracyM, tint)
                    Spacer(Modifier.height(Spacing.x2))
                    facts(Modifier.fillMaxWidth())
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PlaceTarget(place.accuracyM, tint)
                    Spacer(Modifier.width(Spacing.x2))
                    facts(Modifier.weight(1f))
                }
            }
        }
        if ((place.accuracyM ?: 0f) > PlaceFormat.ROUGH_M) {
            Spacer(Modifier.height(Spacing.x1_5))
            Text(stringResource(R.string.places_rough), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(Spacing.x2))
        ThemisButton(
            stringResource(R.string.places_open_maps),
            onClick = onOpenMaps,
            emphasis = ButtonEmphasis.TONAL,
            icon = PlaceIcons.Pin,
            modifier = Modifier.fillMaxWidth(),
        )
        if (mapsMissing) {
            Spacer(Modifier.height(Spacing.x1))
            Text(stringResource(R.string.places_no_maps), style = MaterialTheme.typography.bodySmall, color = Themis.semantic.warning.fg)
        }
    }
}

@Composable
private fun AccuracyPill(text: String, rough: Boolean) {
    val swatch = if (rough) Themis.semantic.warning else Themis.semantic.moneyIn
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(swatch.container)
            .padding(horizontal = Spacing.x1_5, vertical = Spacing.half),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PlaceIcons.Target, contentDescription = null, tint = swatch.onContainer, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = NUMERIC_FEATURES), color = swatch.onContainer)
    }
}

/**
 * The target: rings at a third, two thirds and the full scale, faint crosshairs with a north
 * tick, the accuracy disc to scale, and the point. The scale is written under it. Decorative for
 * TalkBack (the card speaks the figures).
 */
@Composable
fun PlaceTarget(accuracyM: Float?, tint: Color, modifier: Modifier = Modifier, showScale: Boolean = true) {
    val r = LocalContext.current.resources
    val scale = PlaceFormat.scaleM(accuracyM)
    val surface = MaterialTheme.colorScheme.surface
    val line = MaterialTheme.colorScheme.outlineVariant
    Column(modifier.width(112.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(104.dp)) {
            val c = center
            val radius = size.minDimension / 2f - 2.dp.toPx()
            drawCircle(tint.copy(alpha = 0.07f), radius, c)
            val hair = 1.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
            drawLine(line, Offset(c.x - radius, c.y), Offset(c.x + radius, c.y), hair, pathEffect = dash)
            drawLine(line, Offset(c.x, c.y - radius), Offset(c.x, c.y + radius), hair, pathEffect = dash)
            for (f in listOf(1f / 3f, 2f / 3f)) drawCircle(line, radius * f, c, style = Stroke(hair))
            drawCircle(tint.copy(alpha = 0.55f), radius, c, style = Stroke(1.5.dp.toPx()))
            // North tick.
            drawLine(tint, Offset(c.x, c.y - radius - 1.dp.toPx()), Offset(c.x, c.y - radius + 6.dp.toPx()), 2.dp.toPx())
            val acc = accuracyM?.takeIf { it.isFinite() && it > 0f }
            if (acc != null) {
                val disc = (acc / scale * radius).coerceIn(3.dp.toPx(), radius)
                drawCircle(tint.copy(alpha = 0.20f), disc, c)
                drawCircle(tint.copy(alpha = 0.70f), disc, c, style = Stroke(1.5.dp.toPx()))
            }
            drawCircle(surface, 6.5.dp.toPx(), c)
            drawCircle(tint, 4.5.dp.toPx(), c)
        }
        if (!showScale) return@Column
        Spacer(Modifier.height(Spacing.half))
        Text(
            PlaceFormat.scaleLabel(r, scale),
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = NUMERIC_FEATURES),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---- The settings entry -------------------------------------------------------------------------

/** The row in Settings that opens "Where you paid", saying where things stand. */
@Composable
fun PlacesEntry(ui: PlacesUi, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val (body, warn) = when (ui.status) {
        PlacesStatus.OFF -> R.string.places_entry_off to false
        PlacesStatus.NEEDS_LOCATION -> R.string.places_entry_needs_location to true
        PlacesStatus.LOCATION_OFF -> R.string.places_entry_location_off to true
        PlacesStatus.NEEDS_ALL_THE_TIME -> R.string.places_entry_needs_all_the_time to true
        PlacesStatus.READY -> R.string.places_entry_ready to false
    }
    FlowCard(modifier.fillMaxWidth()) {
        SettingsRow(
            PlaceIcons.Pin,
            stringResource(R.string.places_title),
            body = stringResource(body),
            bodyColor = if (warn) Themis.semantic.warning.fg else MaterialTheme.colorScheme.onSurfaceVariant,
            tint = Themis.semantic.transfer.fg,
            end = RowEnd.Chevron,
            onClick = onOpen,
        )
    }
    Spacer(Modifier.height(Spacing.x1))
}

// ---- The page -----------------------------------------------------------------------------------

/**
 * "Where you paid": what is kept and where, the switch, the two permission steps (each says
 * exactly what to pick on the system's screen), and forgetting. One column, at most the readable
 * width, centred on the inner screen.
 */
@Composable
fun PlacesScreen(ui: PlacesUi, actions: PlacesActions, onBack: () -> Unit, modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues()) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = Spacing.maxContentWidth).fillMaxWidth()) {
            PageTopBar(stringResource(R.string.places_title), onBack = onBack)
            Hero()
            Text(
                stringResource(R.string.places_lede),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = Spacing.x3).padding(bottom = Spacing.x2),
            )
            val card = Modifier.fillMaxWidth().padding(horizontal = Spacing.x2, vertical = Spacing.x1)
            FlowCard(card) {
                SettingsRow(
                    PlaceIcons.Pin,
                    stringResource(R.string.places_toggle),
                    body = stringResource(if (ui.enabled) R.string.places_toggle_on else R.string.places_toggle_off),
                    tint = Themis.semantic.transfer.fg,
                    end = RowEnd.Toggle(ui.enabled),
                    onToggle = actions.onToggle,
                )
            }
            if (ui.enabled) Steps(ui, actions, card)
            SectionTitle(stringResource(R.string.places_kept_title))
            FlowCard(card) {
                Column(Modifier.padding(Spacing.x2), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
                    Kept(PlaceIcons.Target, stringResource(R.string.places_kept_spot))
                    Kept(ThemisIcons.MoneyOut, stringResource(R.string.places_kept_when))
                    Kept(ThemisIcons.Phone, stringResource(R.string.places_kept_where))
                    Kept(ThemisIcons.Lock, stringResource(R.string.places_kept_lock))
                }
            }
            SectionTitle(stringResource(R.string.places_saved_title))
            FlowCard(card) {
                Column(Modifier.padding(Spacing.x2)) {
                    Text(
                        if (ui.saved > 0) pluralStringResource(R.plurals.places_saved_count, ui.saved, ui.saved) else stringResource(R.string.places_saved_none),
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = NUMERIC_FEATURES),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(Spacing.half))
                    Text(stringResource(R.string.places_forget_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(Spacing.x1_5))
                    ThemisButton(
                        stringResource(R.string.places_forget),
                        onClick = { confirming = true },
                        emphasis = ButtonEmphasis.OUTLINED,
                        enabled = ui.saved > 0,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(Spacing.x4))
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.places_forget_confirm_title)) },
            text = { Text(pluralStringResource(R.plurals.places_forget_confirm_body, ui.saved, ui.saved)) },
            confirmButton = {
                TextButton(onClick = { confirming = false; actions.onForget() }) {
                    Text(stringResource(R.string.places_forget_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.places_forget_cancel)) } },
        )
    }
}

/** The page's picture: the same target the transaction card draws, at rest on a soft tile. */
@Composable
private fun Hero() {
    Box(Modifier.fillMaxWidth().padding(vertical = Spacing.x1), contentAlignment = Alignment.Center) {
        Box(Modifier.clearAndSetSemantics {}) { PlaceTarget(accuracyM = 8f, tint = Themis.semantic.transfer.fg, showScale = false) }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = Spacing.x3, end = Spacing.x3, top = Spacing.x2, bottom = Spacing.half).semantics { heading() },
    )
}

@Composable
private fun Kept(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = Themis.semantic.transfer.fg, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Spacer(Modifier.width(Spacing.x1_5))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** The permission steps, numbered, each ticked off in form (a check) as well as in words. */
@Composable
private fun Steps(ui: PlacesUi, actions: PlacesActions, card: Modifier) {
    SectionTitle(stringResource(R.string.places_steps_title))
    FlowCard(card) {
        if (!ui.locationOn && ui.foreground) {
            Notice(stringResource(R.string.places_location_off), stringResource(R.string.places_action_location_settings), actions.onOpenLocationSettings)
            RowDivider(inset = 0.dp)
        }
        Step(
            number = 1,
            title = stringResource(R.string.places_step_location),
            body = when {
                !ui.foreground -> stringResource(R.string.places_step_location_body)
                ui.precise -> stringResource(R.string.places_step_location_done_precise)
                else -> stringResource(R.string.places_step_location_done_approximate)
            },
            done = ui.foreground,
            warn = ui.foreground && !ui.precise,
        ) {
            when {
                !ui.foreground -> ThemisButton(stringResource(R.string.places_action_allow), onClick = actions.onAllowLocation, modifier = Modifier.fillMaxWidth())
                !ui.precise -> ThemisButton(stringResource(R.string.places_action_app_settings), onClick = actions.onOpenAppSettings, emphasis = ButtonEmphasis.TONAL, modifier = Modifier.fillMaxWidth())
            }
        }
        RowDivider(inset = 0.dp)
        Step(
            number = 2,
            title = stringResource(R.string.places_step_all_the_time),
            body = if (ui.background) stringResource(R.string.places_step_all_the_time_done) else stringResource(R.string.places_step_all_the_time_body),
            done = ui.background,
            warn = false,
            note = if (!ui.background) stringResource(R.string.places_step_all_the_time_without) else null,
        ) {
            if (!ui.background) {
                ThemisButton(
                    stringResource(R.string.places_action_all_the_time),
                    onClick = actions.onAllowAllTheTime,
                    enabled = ui.foreground,
                    emphasis = if (ui.foreground) ButtonEmphasis.PRIMARY else ButtonEmphasis.TONAL,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (ui.foreground) {
                    ThemisButton(stringResource(R.string.places_action_app_settings), onClick = actions.onOpenAppSettings, emphasis = ButtonEmphasis.TEXT, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun Step(number: Int, title: String, body: String, done: Boolean, warn: Boolean, note: String? = null, actions: @Composable ColumnScope.() -> Unit) {
    val accent = when {
        warn -> Themis.semantic.warning
        done -> Themis.semantic.moneyIn
        else -> Themis.semantic.transfer
    }
    Row(Modifier.fillMaxWidth().padding(Spacing.x2), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(50)).background(accent.container),
            contentAlignment = Alignment.Center,
        ) {
            if (done && !warn) {
                Icon(ThemisIcons.Check, contentDescription = null, tint = accent.onContainer, modifier = Modifier.size(18.dp))
            } else {
                Text("$number", style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = NUMERIC_FEATURES), color = accent.onContainer)
            }
        }
        Spacer(Modifier.width(Spacing.x1_5))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(2.dp))
            Text(body, style = MaterialTheme.typography.bodyMedium, color = if (warn) Themis.semantic.warning.fg else MaterialTheme.colorScheme.onSurfaceVariant)
            if (note != null) {
                Spacer(Modifier.height(Spacing.x1))
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(Spacing.x1))
            actions()
        }
    }
}

@Composable
private fun Notice(text: String, action: String, onAction: () -> Unit) {
    val w = Themis.semantic.warning
    Column(Modifier.fillMaxWidth().background(w.container).padding(Spacing.x2)) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(ThemisIcons.Warning, contentDescription = null, tint = w.onContainer, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.x1))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = w.onContainer)
        }
        Spacer(Modifier.height(Spacing.x1))
        ThemisButton(action, onClick = onAction, emphasis = ButtonEmphasis.TONAL, modifier = Modifier.fillMaxWidth())
    }
}
