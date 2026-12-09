package codes.godwill.themis.ui.screens.parts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import codes.godwill.themis.R
import codes.godwill.themis.core.Money
import codes.godwill.themis.ui.components.ProviderMonogram
import codes.godwill.themis.ui.format.MoneyFormat
import codes.godwill.themis.ui.format.SpokenMoney
import codes.godwill.themis.ui.format.TimeFormat
import codes.godwill.themis.ui.model.AccountBalanceUi
import codes.godwill.themis.ui.model.AccountMonthUi
import codes.godwill.themis.ui.model.AccountUi
import codes.godwill.themis.ui.model.BalanceTrust
import codes.godwill.themis.ui.model.BalancesUi
import codes.godwill.themis.ui.model.CombinedBalanceUi
import codes.godwill.themis.ui.model.MonthCheck
import codes.godwill.themis.ui.model.MonthLineKind
import codes.godwill.themis.ui.model.UiMoney
import codes.godwill.themis.ui.theme.AmountStyles
import codes.godwill.themis.ui.theme.BrandColors
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons
import codes.godwill.themis.ui.theme.ThemisTokens

/*
 * The balance cards at the top of home: one card per account and, once two balances are known,
 * their total. Every figure is the core's (codes.godwill.themis.core.balances.Balances), shown as
 * given; nothing is added up here except the combined bar's proportions, which are only drawn.
 *
 * Airtel Money wears the Airtel red; Absa a restrained paper card with a burgundy thread. How far
 * the figure can be trusted is drawn, not only written: a seal for a balance a text printed, a half
 * disc for one worked out from later texts, a faded ring for a quiet account, and a dashed ring
 * with no figure at all when nothing is known. Each skin dresses the cards its own way.
 *
 * The cards grow with the data: from the first week on, a thirty-day line of the daily closing
 * balance and, a month in, the change on this day last month.
 */

/** Width from which the two cards sit side by side (the inner screen). */
private val SideBySideMinWidth = 600.dp

/**
 * The balance cards. On a narrow screen the account cards are a pager with the next card peeking;
 * on the inner screen they sit side by side. Tapping a card opens [onOpenAccount] for it. When
 * [onSetBalance] is given, an account with no printed balance offers to take one from the owner.
 */
@Composable
fun AccountBalanceCards(
    model: BalancesUi,
    onOpenAccount: (AccountUi) -> Unit,
    modifier: Modifier = Modifier,
    onSetBalance: ((AccountUi, UiMoney) -> Unit)? = null,
) {
    if (model.accounts.isEmpty()) return
    var asking by rememberSaveable { mutableStateOf<AccountUi?>(null) }
    val ask: ((AccountUi) -> Unit)? = onSetBalance?.let { { a: AccountUi -> asking = a } }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth >= SideBySideMinWidth
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
            BalancesHeader(model.combined)
            if (wide) {
                EqualHeightRow(model.accounts.size, Spacing.x2) { i, m ->
                    val a = model.accounts[i]
                    BalanceCard(a, model.nowMs, { onOpenAccount(a.account) }, ask, m)
                }
            } else {
                val pager = rememberPagerState { model.accounts.size }
                HorizontalPager(
                    state = pager,
                    contentPadding = PaddingValues(end = if (model.accounts.size > 1) Spacing.x5 else 0.dp),
                    pageSpacing = Spacing.x1_5,
                    verticalAlignment = Alignment.Top,
                ) { page ->
                    val a = model.accounts[page]
                    BalanceCard(a, model.nowMs, { onOpenAccount(a.account) }, ask, Modifier.fillMaxWidth())
                }
                if (model.accounts.size > 1) PageDots(model.accounts, pager.currentPage)
            }
        }
    }
    val target = asking
    if (target != null && onSetBalance != null) {
        BalanceDialog(target, onDismiss = { asking = null }, onSave = { m -> asking = null; onSetBalance(target, m) })
    }
}

/**
 * Home's balances, sized for the first screenful: the combined total with its composition bar,
 * then each account as a compact card (its provider mark, the balance, how far to trust it and
 * when it last moved, and from a week of balances a small line of the last thirty days). Side by
 * side; stacked at large font sizes, where two columns would squeeze the figures. Tapping a card
 * opens [onOpen] for it: the full card ([AccountBalanceDetail]) in a sheet or the detail pane.
 */
@Composable
fun CompactBalanceCards(model: BalancesUi, onOpen: (AccountUi) -> Unit, modifier: Modifier = Modifier) {
    if (model.accounts.isEmpty()) return
    val stacked = LocalDensity.current.fontScale >= 1.5f || model.accounts.size == 1
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
        BalancesHeader(model.combined)
        if (stacked) {
            model.accounts.forEach { a -> CompactCard(a, model.nowMs, { onOpen(a.account) }, Modifier.fillMaxWidth()) }
        } else {
            EqualHeightRow(model.accounts.size, Spacing.x1_5) { i, m ->
                val a = model.accounts[i]
                CompactCard(a, model.nowMs, { onOpen(a.account) }, m)
            }
        }
    }
}

/**
 * One account in full, as home's compact card opens it: the detailed card (the month's opening
 * and closing balances, the lines between them that add up, Update or Add my balance), then the
 * way to the account's payments for the month. For a sheet on the outer screen or the detail pane
 * on the inner one. Shows nothing when the account has gone from [model].
 */
@Composable
fun AccountBalanceDetail(
    model: BalancesUi,
    account: AccountUi,
    onShowPayments: () -> Unit,
    modifier: Modifier = Modifier,
    onSetBalance: ((AccountUi, UiMoney) -> Unit)? = null,
    /** Open the balance dialog straight away (a balance check's "Not quite"); [onAsked] once it is open. */
    askFirst: Boolean = false,
    onAsked: () -> Unit = {},
) {
    val a = model.of(account) ?: return
    var asking by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(askFirst) {
        if (askFirst && onSetBalance != null) {
            asking = true
            onAsked()
        }
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.x2)) {
        BalanceCard(a, model.nowMs, onShowPayments, onSetBalance?.let { { _: AccountUi -> asking = true } }, Modifier.fillMaxWidth())
        if (a.entries > 0) {
            codes.godwill.themis.ui.components.ThemisButton(
                stringResource(R.string.bal_sheet_payments),
                onClick = onShowPayments,
                modifier = Modifier.fillMaxWidth(),
                emphasis = codes.godwill.themis.ui.components.ButtonEmphasis.TONAL,
            )
        }
    }
    if (asking && onSetBalance != null) {
        BalanceDialog(account, onDismiss = { asking = false }, onSave = { m -> asking = false; onSetBalance(account, m) })
    }
}

/** [AccountBalanceDetail] in a sheet in the skin's material, for the outer screen. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AccountBalanceSheet(
    model: BalancesUi,
    account: AccountUi,
    onShowPayments: () -> Unit,
    onDismiss: () -> Unit,
    onSetBalance: ((AccountUi, UiMoney) -> Unit)? = null,
    askFirst: Boolean = false,
    onAsked: () -> Unit = {},
) {
    val look = Themis.look
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = look.sheetCorner, topEnd = look.sheetCorner),
        containerColor = look.sheet,
    ) {
        AccountBalanceDetail(
            model, account, onShowPayments,
            modifier = Modifier
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(start = Spacing.x2, end = Spacing.x2, bottom = Spacing.x3),
            onSetBalance = onSetBalance,
            askFirst = askFirst,
            onAsked = onAsked,
        )
    }
}

/** A compact card: the account's identity and balance at a glance. The whole card is one button. */
@Composable
private fun CompactCard(a: AccountBalanceUi, nowMs: Long, onOpen: () -> Unit, modifier: Modifier) {
    val t = Themis.tokens
    val look = lookFor(a.account)
    val shape = RoundedCornerShape(t.shapes.card)
    val name = stringResource(a.account.label)
    val trustText = trustLine(a, nowMs)
    val spoken = if (a.amount != null) {
        stringResource(R.string.bal_card_spoken, name, SpokenMoney.amount(a.amount), trustText)
    } else {
        stringResource(R.string.bal_card_unknown_spoken, name, unknownBody(a))
    }
    val askAbsa = a.amount == null && a.entries > 0 && a.account == AccountUi.ABSA
    Box(
        modifier
            .clip(shape)
            .background(look.fill)
            .border(1.dp, look.border, shape)
            .clickable(onClickLabel = stringResource(R.string.bal_compact_open, name), onClick = onOpen)
            .semantics(mergeDescendants = true) { contentDescription = spoken },
    ) {
        Canvas(Modifier.matchParentSize()) {
            val c = Offset(size.width * look.glowAt.x, size.height * look.glowAt.y)
            drawCircle(Brush.radialGradient(listOf(look.glow, Color.Transparent), center = c, radius = size.maxDimension * 0.8f), radius = size.maxDimension, center = c)
            if (t.skin == Skin.NOIR) {
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.06f), Color.Transparent), endY = size.height * 0.4f))
            }
            look.watermark?.let { w ->
                val r = size.height * 0.5f
                drawCircle(w, radius = r, center = Offset(size.width - r * 0.3f, r * 0.2f), style = Stroke(width = r * 0.2f))
            }
        }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 14.dp).clearAndSetSemantics {}) {
            // Mark and way in on one line, the name on its own below: the full name fits even on the
            // inner screen's narrow pane, and cards side by side keep their lines level.
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProviderMonogram(a.account, size = 22.dp, ring = Color.White.copy(alpha = if (a.account == AccountUi.AIRTEL_MONEY) 0.95f else 0f))
                Spacer(Modifier.weight(1f))
                Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = look.muted, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.height(Spacing.x1))
            Text(name, style = MaterialTheme.typography.labelLarge, color = look.content, maxLines = 2)
            Spacer(Modifier.height(2.dp))
            if (a.amount != null) {
                val text = remember(a.amount) { amountText(a.amount) }
                BasicText(
                    text,
                    style = AmountStyles.Hero.copy(color = look.content.copy(alpha = if (a.trust == BalanceTrust.STALE) 0.72f else 1f)),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = 26.sp, stepSize = 1.sp),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                Text(stringResource(R.string.bal_compact_unknown), style = MaterialTheme.typography.titleMedium, color = look.content)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TrustGlyph(a.trust, look.accent, Modifier.size(10.dp))
                Spacer(Modifier.width(6.dp))
                val line = when {
                    askAbsa -> stringResource(R.string.bal_compact_add)
                    // The glyph already says how fresh; the card keeps to the age so it stays on one line.
                    a.asOfMs != null -> agoText(a.asOfMs, nowMs).replaceFirstChar { it.uppercase() }
                    else -> trustText
                }
                Text(line, style = MaterialTheme.typography.labelSmall, color = look.muted, maxLines = 2)
            }
            if (a.amount != null && a.hasTrend) {
                Spacer(Modifier.height(Spacing.x1))
                Sparkline(a.trend, look, Modifier.fillMaxWidth().height(22.dp))
            }
        }
    }
}

/**
 * Cards side by side at one height: each is measured at its natural height first, then all are laid
 * out at the tallest. Intrinsic heights undercount auto-sized text and wrapped rows at large font
 * sizes and clipped the cards, so this measures for real instead.
 */
@Composable
private fun EqualHeightRow(count: Int, gap: Dp, item: @Composable (Int, Modifier) -> Unit) {
    SubcomposeLayout(Modifier.fillMaxWidth()) { c ->
        val gapPx = gap.roundToPx()
        val w = ((c.maxWidth - gapPx * (count - 1)) / count).coerceAtLeast(0)
        val natural = subcompose("natural") { for (i in 0 until count) item(i, Modifier) }
            .map { it.measure(Constraints(minWidth = w, maxWidth = w)) }
        // Kept within the space given, so a bounded parent clips the cards rather than overlapping them.
        val h = c.constrainHeight(natural.maxOfOrNull { it.height } ?: 0)
        val placeables = subcompose("placed") { for (i in 0 until count) item(i, Modifier.fillMaxHeight()) }
            .map { it.measure(Constraints.fixed(w, h)) }
        layout(c.maxWidth, h) { placeables.forEachIndexed { i, p -> p.placeRelative(i * (w + gapPx), 0) } }
    }
}

// ------------------------------------------------------------ header and total

@Composable
private fun BalancesHeader(combined: CombinedBalanceUi?) {
    val scheme = MaterialTheme.colorScheme
    if (combined == null) {
        Text(
            stringResource(R.string.bal_header),
            style = MaterialTheme.typography.titleSmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.half).semantics { heading() },
        )
        return
    }
    val parts = combined.parts.map { (a, m) -> stringResource(R.string.bal_part_spoken, stringResource(a.label), SpokenMoney.amount(m)) }
    val flight = combined.inFlight?.let { m ->
        stringResource(R.string.bal_in_flight_spoken, SpokenMoney.amount(m), stringResource(AccountUi.ABSA.label))
    }
    val awaiting = combined.awaitingAlert?.let { m -> stringResource(R.string.bal_awaiting_alert, MoneyFormat.format(m)) }
    val awaitingSpoken = combined.awaitingAlert?.let { m -> stringResource(R.string.bal_awaiting_alert_spoken, SpokenMoney.amount(m)) }
    val spoken = (listOf(stringResource(R.string.bal_combined_spoken, SpokenMoney.amount(combined.total))) + parts + listOfNotNull(flight, awaitingSpoken))
        .joinToString(". ")
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.half).semantics(mergeDescendants = true) {
            heading()
            contentDescription = spoken
        },
    ) {
        val label = @Composable { m: Modifier ->
            Text(
                stringResource(R.string.bal_header_combined),
                style = MaterialTheme.typography.titleSmall,
                color = scheme.onSurfaceVariant,
                modifier = m.clearAndSetSemantics {},
            )
        }
        val total = @Composable {
            Text(
                MoneyFormat.format(combined.total),
                style = AmountStyles.Figure,
                color = scheme.onSurface,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {},
            )
        }
        // At large font sizes the label above the figure, so neither is squeezed into a column.
        if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f) {
            label(Modifier)
            total()
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                label(Modifier.weight(1f).padding(bottom = 4.dp))
                total()
            }
        }
        Spacer(Modifier.height(Spacing.x1))
        CompositionBar(combined)
        combined.inFlight?.let { m ->
            Spacer(Modifier.height(Spacing.x1))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clearAndSetSemantics {}) {
                Icon(ThemisIcons.Transfer, null, tint = Themis.semantic.transfer.fg, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(Spacing.x1))
                Text(
                    stringResource(R.string.bal_in_flight, MoneyFormat.format(m), stringResource(AccountUi.ABSA.label)),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        if (awaiting != null) {
            Spacer(Modifier.height(Spacing.half))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clearAndSetSemantics {}) {
                Icon(ThemisIcons.Transfer, null, tint = Themis.semantic.transfer.fg, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(Spacing.x1))
                Text(awaiting, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/** The total split by account, to scale. Each segment carries its account's colour and is named in the legend. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompositionBar(combined: CombinedBalanceUi) {
    val positive = combined.parts.filter { it.second.minor > 0 }
    val sum = positive.sumOf { it.second.minor.toDouble() }
    val t = Themis.tokens
    val gap = with(LocalDensity.current) { 3.dp.toPx() }
    Canvas(Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics {}) {
        val r = CornerRadius(size.height / 2)
        if (sum <= 0.0) {
            drawRoundRect(t.hero.track, cornerRadius = r)
            return@Canvas
        }
        var x = 0f
        val usable = size.width - gap * (positive.size - 1).coerceAtLeast(0)
        positive.forEachIndexed { i, (a, m) ->
            val w = (usable * (m.minor / sum)).toFloat().coerceAtLeast(size.height)
            drawRoundRect(accountInk(a, t), topLeft = Offset(x, 0f), size = Size(w.coerceAtMost(size.width - x), size.height), cornerRadius = r)
            x += w + gap
            if (i == positive.lastIndex) return@forEachIndexed
        }
    }
    Spacer(Modifier.height(Spacing.x1))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x2), modifier = Modifier.clearAndSetSemantics {}) {
        for ((a, m) in combined.parts) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(accountInk(a, t)))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(a.label) + "  " + MoneyFormat.format(m),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** An account's own colour on the page background (legend dots, bar segments). */
private fun accountInk(a: AccountUi, t: ThemisTokens): Color = when (a) {
    AccountUi.AIRTEL_MONEY -> if (t.dark) Color(0xFFFF5A4E) else Color(BrandColors.RED)
    AccountUi.ABSA -> if (t.dark) Color(0xFFE88BA6) else Color(0xFF8B1538)
    else -> if (t.dark) Color(0xFFB5C8DB) else Color(0xFF4B5B6B)
}

@Composable
private fun PageDots(accounts: List<AccountBalanceUi>, current: Int) {
    val scheme = MaterialTheme.colorScheme
    val t = Themis.tokens
    val label = stringResource(R.string.bal_page_of, current + 1, accounts.size)
    Row(
        Modifier.fillMaxWidth().semantics { contentDescription = label },
        horizontalArrangement = Arrangement.Center,
    ) {
        accounts.forEachIndexed { i, a ->
            val on = i == current
            Box(
                Modifier
                    .padding(horizontal = 3.dp)
                    .size(width = if (on) 18.dp else 6.dp, height = 6.dp)
                    .clip(CircleShape)
                    .background(if (on) accountInk(a.account, t) else scheme.outlineVariant),
            )
        }
    }
}

// ------------------------------------------------------------ the card

/** How one card is dressed, by account and skin. */
private class CardLook(
    val fill: Brush,
    val glow: Color,
    /** Where the glow sits, as fractions of the card. */
    val glowAt: Offset,
    val border: Color,
    val content: Color,
    val muted: Color,
    /** The trend line, the trust glyph and the net change. */
    val accent: Color,
    /** Translucent fills: chips, the month panel. */
    val wash: Color,
    /** A big faint ring behind the monogram, on Bold only. */
    val watermark: Color?,
)

@Composable
private fun lookFor(account: AccountUi): CardLook {
    val t = Themis.tokens
    val scheme = MaterialTheme.colorScheme
    val white = Color.White
    return if (account == AccountUi.AIRTEL_MONEY) {
        when (t.skin) {
            Skin.INK -> if (!t.dark) {
                CardLook(
                    Brush.linearGradient(listOf(Color(0xFFCC0000), Color(0xFF8A0000))), white.copy(alpha = 0.16f), Offset(0.95f, 0f),
                    Color.Transparent, white, white.copy(alpha = 0.9f), white, white.copy(alpha = 0.14f), null,
                )
            } else {
                CardLook(
                    Brush.linearGradient(listOf(Color(0xFF7A0C0C), Color(0xFF330707))), Color(0xFFFF3B2F).copy(alpha = 0.34f), Offset(0.95f, 0f),
                    white.copy(alpha = 0.08f), white, white.copy(alpha = 0.86f), Color(0xFFFFB4AB), white.copy(alpha = 0.10f), null,
                )
            }
            Skin.NOIR -> CardLook(
                Brush.linearGradient(listOf(Color(0xFF151213), Color(0xFF1F0B0B))), Color(BrandColors.RED).copy(alpha = if (t.dark) 0.42f else 0.50f),
                Offset(0.05f, 1.05f), Color(0xFFFF5A4E).copy(alpha = 0.30f), white, white.copy(alpha = 0.80f), Color(0xFFFF7466),
                white.copy(alpha = 0.07f), null,
            )
            Skin.BOLD -> CardLook(
                Brush.linearGradient(listOf(Color(0xFFD60000), Color(0xFFA30000))), Color(0xFFFF6A4D).copy(alpha = 0.45f), Offset(1f, 0f),
                Color.Transparent, white, white.copy(alpha = 0.92f), white, white.copy(alpha = 0.16f), white.copy(alpha = 0.10f),
            )
        }
    } else {
        val burgundy = Color(0xFF8B1538)
        when (t.skin) {
            Skin.INK -> if (!t.dark) {
                CardLook(
                    Brush.linearGradient(listOf(scheme.surfaceContainerLowest, scheme.surfaceContainerLowest)), burgundy.copy(alpha = 0.07f),
                    Offset(0.95f, 0f), scheme.outlineVariant, scheme.onSurface, scheme.onSurfaceVariant, burgundy, scheme.surfaceContainer, null,
                )
            } else {
                CardLook(
                    Brush.linearGradient(listOf(scheme.surfaceContainer, scheme.surfaceContainerHigh)), Color(0xFFE88BA6).copy(alpha = 0.14f),
                    Offset(0.95f, 0f), white.copy(alpha = 0.08f), scheme.onSurface, scheme.onSurfaceVariant, Color(0xFFF2A7BC),
                    white.copy(alpha = 0.06f), null,
                )
            }
            Skin.NOIR -> CardLook(
                Brush.linearGradient(listOf(Color(0xFF141213), Color(0xFF1C1015))), burgundy.copy(alpha = 0.55f), Offset(0.05f, 1.05f),
                white.copy(alpha = 0.10f), white, white.copy(alpha = 0.78f), Color(0xFFF2A7BC), white.copy(alpha = 0.06f), null,
            )
            Skin.BOLD -> CardLook(
                Brush.linearGradient(listOf(Color(0xFF8B1538), Color(0xFF560C22))), Color(0xFFE88BA6).copy(alpha = 0.35f), Offset(1f, 0f),
                Color.Transparent, white, white.copy(alpha = 0.90f), white, white.copy(alpha = 0.14f), white.copy(alpha = 0.09f),
            )
        }
    }
}

@Composable
private fun BalanceCard(
    a: AccountBalanceUi,
    nowMs: Long,
    onOpen: () -> Unit,
    onAsk: ((AccountUi) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val t = Themis.tokens
    val look = lookFor(a.account)
    val shape = RoundedCornerShape(t.shapes.hero)
    val name = stringResource(a.account.label)
    val trustText = trustLine(a, nowMs)
    val spoken = if (a.amount != null) {
        stringResource(R.string.bal_card_spoken, name, SpokenMoney.amount(a.amount), trustText)
    } else {
        stringResource(R.string.bal_card_unknown_spoken, name, unknownBody(a))
    }
    Box(
        modifier
            .clip(shape)
            .background(look.fill)
            .border(1.dp, look.border, shape)
            .clickable(onClickLabel = stringResource(R.string.bal_open_account, name), onClick = onOpen),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val c = Offset(size.width * look.glowAt.x, size.height * look.glowAt.y)
            drawCircle(Brush.radialGradient(listOf(look.glow, Color.Transparent), center = c, radius = size.maxDimension * 0.8f), radius = size.maxDimension, center = c)
            if (t.skin == Skin.NOIR) {
                drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.06f), Color.Transparent), endY = size.height * 0.3f))
            }
            look.watermark?.let { w ->
                val r = size.height * 0.62f
                drawCircle(w, radius = r, center = Offset(size.width - r * 0.35f, r * 0.25f), style = Stroke(width = r * 0.22f))
            }
        }
        Column(
            Modifier
                .heightIn(min = 200.dp)
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Column(Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }) {
                CardTop(a, name, trustText, look)
                Spacer(Modifier.height(Spacing.x1_5))
                if (a.amount != null) {
                    BigAmount(a.amount, look.content.copy(alpha = if (a.trust == BalanceTrust.STALE) 0.72f else 1f))
                    Spacer(Modifier.height(Spacing.half))
                    a.asOfMs?.let {
                        Text(
                            stringResource(R.string.bal_updated, agoText(it, nowMs)),
                            style = MaterialTheme.typography.bodySmall,
                            color = look.muted,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                    if (a.leftOut > 0) {
                        Text(
                            pluralStringResource(R.plurals.bal_left_out, a.leftOut, a.leftOut),
                            style = MaterialTheme.typography.bodySmall,
                            color = look.muted,
                            modifier = Modifier.clearAndSetSemantics {},
                        )
                    }
                } else {
                    UnknownBody(a, look)
                }
            }
            if (a.amount != null && a.ownerSet && onAsk != null) {
                Spacer(Modifier.height(Spacing.x1))
                CardButton(stringResource(R.string.bal_update_balance), look, small = true) { onAsk(a.account) }
            }
            if (a.amount == null && a.entries > 0 && a.account == AccountUi.ABSA && onAsk != null) {
                Spacer(Modifier.height(Spacing.x1_5))
                CardButton(stringResource(R.string.bal_add_balance), look) { onAsk(a.account) }
            }
            if (a.amount != null && a.hasTrend) {
                Spacer(Modifier.height(Spacing.x1_5))
                Trend(a, look)
            }
            if (a.amount != null) {
                Spacer(Modifier.weight(1f, fill = false))
                Spacer(Modifier.height(Spacing.x1_5))
                MonthPanel(a.month, look)
            }
        }
    }
}

@Composable
private fun CardTop(a: AccountBalanceUi, name: String, trust: String, look: CardLook) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ProviderMonogram(a.account, size = 30.dp, ring = Color.White.copy(alpha = if (a.account == AccountUi.AIRTEL_MONEY) 0.95f else 0f))
        Spacer(Modifier.width(Spacing.x1_5))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, color = look.content, modifier = Modifier.clearAndSetSemantics {})
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clearAndSetSemantics {}) {
                TrustGlyph(a.trust, look.accent, Modifier.size(12.dp))
                Spacer(Modifier.width(6.dp))
                Text(trust, style = MaterialTheme.typography.labelMedium, color = look.muted)
            }
        }
        Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = look.muted, modifier = Modifier.size(20.dp))
    }
}

/** "KSh" small, the shillings large, the cents smaller: one line that shrinks rather than wraps. */
@Composable
private fun BigAmount(amount: UiMoney, color: Color) {
    val text = remember(amount) { amountText(amount) }
    BasicText(
        text,
        style = AmountStyles.Hero.copy(color = color),
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = 46.sp, stepSize = 1.sp),
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
    )
}

private fun amountText(amount: UiMoney): AnnotatedString {
    val full = MoneyFormat.format(amount, cents = MoneyFormat.Cents.ALWAYS)
    val prefix = MoneyFormat.currencyPrefix(amount.currency) + MoneyFormat.NBSP
    val sign = if (full.startsWith(MoneyFormat.MINUS)) MoneyFormat.MINUS else ""
    val body = full.removePrefix(sign).removePrefix(prefix)
    val dot = body.lastIndexOf('.')
    val whole = if (dot >= 0) body.substring(0, dot) else body
    val cents = if (dot >= 0) body.substring(dot) else ""
    return buildAnnotatedString {
        withStyle(SpanStyle(fontSize = 0.42.em, fontWeight = FontWeight.Medium)) { append(prefix) }
        append(sign)
        append(whole)
        if (cents != ".00") withStyle(SpanStyle(fontSize = 0.55.em)) { append(cents) }
    }
}

@Composable
private fun trustLine(a: AccountBalanceUi, nowMs: Long): String = when (a.trust) {
    BalanceTrust.PRINTED -> stringResource(if (a.confirmed) R.string.engine_bal_trust_confirmed else R.string.bal_trust_printed)
    BalanceTrust.WORKED_OUT -> if (a.ownerSet) {
        if (a.movementsSince == 0) stringResource(R.string.bal_trust_owner) else pluralStringResource(R.plurals.bal_trust_owner_since, a.movementsSince, a.movementsSince)
    } else {
        pluralStringResource(R.plurals.bal_trust_worked_out, a.movementsSince, a.movementsSince)
    }
    BalanceTrust.STALE -> {
        // From the last thing heard, a text or the owner's own figure, as the core counts it.
        val heard = listOfNotNull(a.lastMessageAtMs, a.asOfMs).maxOrNull() ?: nowMs
        val days = ((nowMs - heard) / (24 * 60 * 60 * 1000L)).toInt().coerceAtLeast(1)
        pluralStringResource(R.plurals.bal_trust_stale, days, days)
    }
    BalanceTrust.UNKNOWN -> stringResource(R.string.bal_trust_unknown)
}

@Composable
private fun agoText(thenMs: Long, nowMs: Long): String = when (val ago = TimeFormat.ago(thenMs, nowMs)) {
    TimeFormat.Ago.JustNow -> stringResource(R.string.bal_ago_just_now)
    is TimeFormat.Ago.Minutes -> pluralStringResource(R.plurals.bal_ago_minutes, ago.n, ago.n)
    is TimeFormat.Ago.Hours -> pluralStringResource(R.plurals.bal_ago_hours, ago.n, ago.n)
    is TimeFormat.Ago.Yesterday -> stringResource(R.string.bal_ago_yesterday, ago.time)
    is TimeFormat.Ago.On -> stringResource(R.string.bal_ago_on, ago.day, ago.time)
}

@Composable
private fun unknownBody(a: AccountBalanceUi): String = when {
    a.entries == 0 && a.account == AccountUi.AIRTEL_MONEY -> stringResource(R.string.bal_nothing_yet_airtel)
    a.entries == 0 -> stringResource(R.string.bal_nothing_yet_absa)
    a.account != AccountUi.ABSA -> stringResource(R.string.bal_no_balance_printed_body)
    else -> stringResource(R.string.bal_absa_silent_body) + " " +
        stringResource(R.string.bal_absa_silent_flows, MoneyFormat.format(a.month.moneyIn), MoneyFormat.format(a.month.moneyOut))
}

@Composable
private fun UnknownBody(a: AccountBalanceUi, look: CardLook) {
    val title = when {
        a.entries == 0 -> stringResource(R.string.bal_nothing_yet_title)
        a.account != AccountUi.ABSA -> stringResource(R.string.bal_no_balance_printed_title)
        else -> stringResource(R.string.bal_absa_silent_title)
    }
    Text(title, style = MaterialTheme.typography.headlineSmall, color = look.content, modifier = Modifier.clearAndSetSemantics {})
    Spacer(Modifier.height(Spacing.x1))
    val body = when {
        a.entries == 0 && a.account == AccountUi.AIRTEL_MONEY -> stringResource(R.string.bal_nothing_yet_airtel)
        a.entries == 0 -> stringResource(R.string.bal_nothing_yet_absa)
        a.account != AccountUi.ABSA -> stringResource(R.string.bal_no_balance_printed_body)
        else -> stringResource(R.string.bal_absa_silent_body)
    }
    Text(body, style = MaterialTheme.typography.bodyMedium, color = look.muted, modifier = Modifier.clearAndSetSemantics {})
    if (a.entries > 0) {
        Spacer(Modifier.height(Spacing.x1_5))
        FlowChips(a.month, look)
    }
}

@Composable
private fun CardButton(label: String, look: CardLook, small: Boolean = false, onClick: () -> Unit) {
    // The touch target stays 48 dp; a small button only draws a slimmer pill inside it.
    Box(
        Modifier
            .heightIn(min = Spacing.touchTarget)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clip(CircleShape)
                .background(look.wash)
                .border(1.dp, look.content.copy(alpha = if (small) 0.22f else 0f), CircleShape)
                .heightIn(min = if (small) 32.dp else Spacing.touchTarget)
                .padding(horizontal = if (small) Spacing.x1_5 else Spacing.x2),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge, color = look.content)
        }
    }
}

// ------------------------------------------------------------ trust in form

/**
 * A seal (printed), a half disc (worked out), a faded ring with a clock hand (quiet), or a dashed
 * ring (nothing known). Drawn, so the state reads at a glance as well as in words.
 */
@Composable
private fun TrustGlyph(trust: BalanceTrust, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val r = size.minDimension / 2
        val c = center
        val stroke = r * 0.28f
        when (trust) {
            BalanceTrust.PRINTED -> {
                drawCircle(color, r, c)
                val p = Path().apply {
                    moveTo(c.x - r * 0.45f, c.y + r * 0.02f)
                    lineTo(c.x - r * 0.1f, c.y + r * 0.36f)
                    lineTo(c.x + r * 0.5f, c.y - r * 0.32f)
                }
                drawPath(p, contrastOn(color), style = Stroke(width = r * 0.26f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            BalanceTrust.WORKED_OUT -> {
                drawCircle(color, r - stroke / 2, c, style = Stroke(stroke))
                drawArc(color, 90f, 180f, useCenter = true, topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2))
            }
            BalanceTrust.STALE -> {
                drawCircle(color.copy(alpha = 0.6f), r - stroke / 2, c, style = Stroke(stroke))
                drawLine(color.copy(alpha = 0.6f), c, Offset(c.x, c.y - r * 0.5f), strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(color.copy(alpha = 0.6f), c, Offset(c.x + r * 0.38f, c.y + r * 0.1f), strokeWidth = stroke, cap = StrokeCap.Round)
            }
            BalanceTrust.UNKNOWN -> drawCircle(
                color, r - stroke / 2, c,
                style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(r * 0.42f, r * 0.34f))),
            )
        }
    }
}

/** Black or white, whichever reads on [c]. */
private fun contrastOn(c: Color): Color = if (0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue > 0.5f) Color(0xFF1F1A17) else Color.White

// ------------------------------------------------------------ after a week: the trend

@Composable
private fun Trend(a: AccountBalanceUi, look: CardLook) {
    val known = a.trend.filterNotNull()
    val first = known.first()
    val last = known.last()
    val spoken = stringResource(R.string.bal_trend_spoken, SpokenMoney.amount(first), SpokenMoney.amount(last))
    Column(Modifier.semantics(mergeDescendants = true) { contentDescription = spoken }) {
        Sparkline(a.trend, look, Modifier.fillMaxWidth().height(36.dp).clearAndSetSemantics {})
        a.vsMonthAgo?.let { d ->
            Spacer(Modifier.height(Spacing.x1))
            val text = when {
                d.minor > 0 -> stringResource(R.string.bal_vs_month_up, MoneyFormat.format(d))
                d.minor < 0 -> stringResource(R.string.bal_vs_month_down, MoneyFormat.format(UiMoney(-d.minor, d.currency)))
                else -> stringResource(R.string.bal_vs_month_level)
            }
            // The mark sits on the first line, so it stays put when large text wraps the line.
            val line = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() }
            Row(verticalAlignment = Alignment.Top) {
                if (d.minor != 0L) {
                    TrendMark(up = d.minor > 0, color = look.accent, modifier = Modifier.padding(top = ((line - 10.dp) / 2).coerceAtLeast(0.dp)).size(10.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(text, style = MaterialTheme.typography.labelMedium, color = look.content)
            }
        }
    }
}

/** A small solid triangle, up or down: the direction of a change, drawn so it never depends on colour. */
@Composable
private fun TrendMark(up: Boolean, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val p = Path().apply {
            if (up) {
                moveTo(size.width / 2, 0f); lineTo(size.width, size.height * 0.85f); lineTo(0f, size.height * 0.85f)
            } else {
                moveTo(0f, size.height * 0.15f); lineTo(size.width, size.height * 0.15f); lineTo(size.width / 2, size.height)
            }
            close()
        }
        drawPath(p, color)
    }
}

/** Thirty days of closing balances, drawn to scale between the period's low and high. Unknown days leave a break. */
@Composable
private fun Sparkline(points: List<UiMoney?>, look: CardLook, modifier: Modifier) {
    Canvas(modifier) {
        val values = points.map { it?.minor }
        val known = values.filterNotNull()
        if (known.size < 2) return@Canvas
        val lo = known.min()
        val hi = known.max()
        val span = (hi - lo).takeIf { it > 0 } ?: 1L
        val pad = 4.dp.toPx()
        val h = size.height - pad * 2
        val step = size.width / (points.size - 1).coerceAtLeast(1)
        fun y(v: Long) = pad + h - (h * ((v - lo).toDouble() / span)).toFloat()
        val line = Path()
        val area = Path()
        var started = false
        var segStartX = 0f
        var lastX = 0f
        values.forEachIndexed { i, v ->
            val x = i * step
            if (v == null) {
                if (started) {
                    area.lineTo(lastX, size.height); area.lineTo(segStartX, size.height); area.close()
                }
                started = false
                return@forEachIndexed
            }
            if (!started) {
                line.moveTo(x, y(v)); area.moveTo(x, y(v)); segStartX = x; started = true
            } else {
                line.lineTo(x, y(v)); area.lineTo(x, y(v))
            }
            lastX = x
        }
        if (started) {
            area.lineTo(lastX, size.height); area.lineTo(segStartX, size.height); area.close()
        }
        drawPath(area, Brush.verticalGradient(listOf(look.accent.copy(alpha = 0.22f), Color.Transparent)))
        drawPath(line, look.accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val lastIndex = values.indexOfLast { it != null }
        val end = Offset(lastIndex * step, y(values[lastIndex]!!))
        drawCircle(look.accent.copy(alpha = 0.25f), 6.dp.toPx(), end)
        drawCircle(look.accent, 3.dp.toPx(), end)
    }
}

// ------------------------------------------------------------ the month

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthPanel(m: AccountMonthUi, look: CardLook) {
    val t = Themis.tokens
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(t.shapes.tile))
            .background(look.wash)
            .padding(Spacing.x1_5),
    ) {
        // Side by side when they fit; at large font sizes "Now" drops under "Opened at" instead of colliding.
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(Spacing.half)) {
            Figure(
                if (m.openingWorkedBack) stringResource(R.string.bal_month_worked_back) else stringResource(R.string.bal_month_opened),
                m.opening, look, Modifier.padding(end = Spacing.x2),
            )
            Figure(
                if (m.soFar) stringResource(R.string.bal_month_now) else stringResource(R.string.bal_month_closed),
                m.closing, look, Modifier,
            )
        }
        m.net?.let { net ->
            Spacer(Modifier.height(Spacing.x1))
            NetBar(m, look)
            Spacer(Modifier.height(6.dp))
            val text = when {
                net.minor > 0 -> stringResource(R.string.bal_net_up, MoneyFormat.format(net))
                net.minor < 0 -> stringResource(R.string.bal_net_down, MoneyFormat.format(UiMoney(-net.minor, net.currency)))
                else -> stringResource(R.string.bal_net_level)
            }
            Text(text, style = MaterialTheme.typography.labelLarge, color = look.content)
        }
        Spacer(Modifier.height(Spacing.x1))
        FlowChips(m, look)
        Spacer(Modifier.height(Spacing.x1))
        CheckLine(m, look)
    }
}

@Composable
private fun Figure(label: String, amount: UiMoney?, look: CardLook, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = look.muted)
        Text(
            amount?.let { MoneyFormat.format(it) } ?: "–",
            style = AmountStyles.Row,
            color = look.content,
            maxLines = 1,
        )
    }
}

/** Opening to closing as one bar: the shorter of the two, and the change on top of it, to scale. */
@Composable
private fun NetBar(m: AccountMonthUi, look: CardLook) {
    val open = m.opening?.minor ?: return
    val close = m.closing?.minor ?: return
    Canvas(Modifier.fillMaxWidth().height(6.dp).clearAndSetSemantics {}) {
        val r = CornerRadius(size.height / 2)
        val hi = maxOf(open, close, 1L).toFloat()
        drawRoundRect(look.content.copy(alpha = 0.14f), cornerRadius = r)
        val base = (minOf(open, close).coerceAtLeast(0) / hi) * size.width
        drawRoundRect(look.content.copy(alpha = 0.45f), size = Size(base.coerceAtLeast(size.height), size.height), cornerRadius = r)
        if (close > open) {
            val w = (close.coerceAtLeast(0) / hi) * size.width
            drawRoundRect(look.accent, topLeft = Offset(base, 0f), size = Size((w - base).coerceAtLeast(size.height), size.height), cornerRadius = r)
        } else if (open > close) {
            val w = (open.coerceAtLeast(0) / hi) * size.width
            drawRoundRect(
                look.content.copy(alpha = 0.5f), topLeft = Offset(base, 0f), size = Size((w - base).coerceAtLeast(size.height), size.height),
                cornerRadius = r, style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))),
            )
        }
    }
}

/**
 * The month's lines between the opening and the closing balance ([AccountMonthUi.lines]): In, Out,
 * and, when there were any, moves between the owner's own accounts and fees. Together with the
 * two balances above them they add up, so the check mark under them can be checked by eye.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowChips(m: AccountMonthUi, look: CardLook) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1_5), verticalArrangement = Arrangement.spacedBy(Spacing.half)) {
        for (line in m.lines) {
            val (icon, label, spoken) = when (line.kind) {
                MonthLineKind.IN -> Triple(ThemisIcons.MoneyIn, R.string.bal_month_in, R.string.bal_month_in_spoken)
                MonthLineKind.MOVED_IN -> Triple(ThemisIcons.Transfer, R.string.bal_month_moved_in, R.string.bal_month_moved_in_spoken)
                MonthLineKind.OUT -> Triple(ThemisIcons.MoneyOut, R.string.bal_month_out, R.string.bal_month_out_spoken)
                MonthLineKind.MOVED_OUT -> Triple(ThemisIcons.Transfer, R.string.bal_month_moved_out, R.string.bal_month_moved_out_spoken)
                MonthLineKind.FEES -> Triple(ThemisIcons.Fee, R.string.bal_month_fees, R.string.bal_month_fees_spoken)
            }
            Chip(icon, stringResource(label), line.amount, look, stringResource(spoken, SpokenMoney.amount(line.amount)))
        }
    }
}

@Composable
private fun Chip(icon: ImageVector, label: String, amount: UiMoney, look: CardLook, spoken: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clearAndSetSemantics { contentDescription = spoken }) {
        Icon(icon, null, tint = look.muted, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(label + " " + MoneyFormat.format(amount), style = MaterialTheme.typography.labelMedium, color = look.muted)
    }
}

@Composable
private fun CheckLine(m: AccountMonthUi, look: CardLook) {
    val (icon, text) = when (m.check) {
        MonthCheck.ADDS_UP -> ThemisIcons.Check to stringResource(R.string.bal_check_adds_up)
        MonthCheck.GAP -> {
            val g = m.gap ?: UiMoney.ZERO
            val size = MoneyFormat.format(UiMoney(Math.abs(g.minor), g.currency))
            ThemisIcons.Warning to stringResource(if (g.minor < 0) R.string.bal_check_gap_out else R.string.bal_check_gap_in, size)
        }
        MonthCheck.NOT_CHECKED -> ThemisIcons.Pending to stringResource(R.string.bal_check_not_checked)
        MonthCheck.OTHER_CURRENCY -> ThemisIcons.Pending to stringResource(R.string.bal_check_other_currency)
        MonthCheck.UNKNOWN -> return
    }
    val gap = m.check == MonthCheck.GAP
    Row(
        Modifier
            .then(if (gap) Modifier.clip(RoundedCornerShape(8.dp)).background(look.wash).padding(horizontal = Spacing.x1, vertical = 6.dp) else Modifier),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, null, tint = if (gap) look.content else look.accent, modifier = Modifier.padding(top = 1.dp).size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = if (gap) look.content else look.muted)
    }
}

// ------------------------------------------------------------ giving a balance

@Composable
internal fun BalanceDialog(account: AccountUi, onDismiss: () -> Unit, onSave: (UiMoney) -> Unit) {
    // Plain remember: a typed balance never goes into the saved-state bundle; it is quick to retype.
    var text by remember { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val name = stringResource(account.label)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bal_dialog_title, name)) },
        text = {
            Column {
                Text(stringResource(R.string.bal_dialog_body), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(Spacing.x2))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(20); invalid = false },
                    label = { Text(stringResource(R.string.bal_dialog_field)) },
                    singleLine = true,
                    isError = invalid,
                    supportingText = if (invalid) ({ Text(stringResource(R.string.bal_dialog_invalid)) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val m = parseBalance(text)
                if (m == null) invalid = true else onSave(m)
            }) { Text(stringResource(R.string.bal_dialog_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.bal_dialog_cancel)) } },
    )
}

/** What the owner typed as a balance, read with the same rules as an amount in a message; null when it is not one. */
fun parseBalance(text: String): UiMoney? {
    var cleaned = text.trim()
    for (prefix in listOf("KSH", "KES")) if (cleaned.uppercase().startsWith(prefix)) cleaned = cleaned.drop(prefix.length).trim()
    // An overdrawn account has a balance below zero: "-1,200" reads as minus 1,200.
    val negative = cleaned.startsWith("-")
    if (negative) cleaned = cleaned.drop(1).trim()
    val m = Money.parse(cleaned) ?: return null
    return UiMoney(if (negative) -m.minorUnits else m.minorUnits, m.currency)
}
