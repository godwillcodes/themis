package codes.godwill.themis.chat.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import codes.godwill.themis.R
import codes.godwill.themis.chat.ChatProblem
import codes.godwill.themis.chat.PendingAnswer
import codes.godwill.themis.core.chat.AnswerBlock
import codes.godwill.themis.core.chat.AnswerPart
import codes.godwill.themis.core.chat.ChatAnswer
import codes.godwill.themis.core.chat.ChatExchange
import codes.godwill.themis.core.chat.ChatFigure
import codes.godwill.themis.core.chat.ChatHistory
import codes.godwill.themis.core.chat.ChatValue
import codes.godwill.themis.core.chat.StarterSeed
import codes.godwill.themis.core.digest.DigestText
import codes.godwill.themis.digest.DigestModel
import codes.godwill.themis.ui.components.MorphingLoader
import codes.godwill.themis.ui.theme.InlineFigure
import codes.godwill.themis.ui.theme.NUMERIC_FEATURES
import codes.godwill.themis.ui.theme.Skin
import codes.godwill.themis.ui.theme.Spacing
import codes.godwill.themis.ui.theme.Themis
import codes.godwill.themis.ui.theme.ThemisIcons

// ---- The owner's question --------------------------------------------------------------------------------

/**
 * The owner's question: a bubble in the skin's hero colours, on the right. Shown as it was sent
 * ([ChatHistory.sendable]): each part taken out (a phone number, a code, an account ending) is a
 * muted "removed" mark, so what the owner reads is what went.
 */
@Composable
internal fun QuestionBubble(text: String) {
    val hero = Themis.tokens.hero
    val shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 6.dp, bottomStart = 22.dp)
    val sent = remember(text) { ChatHistory.sendable(text) }
    val removedWord = stringResource(R.string.chat_removed)
    val shown = remember(sent, removedWord, hero) {
        buildAnnotatedString {
            val pieces = sent.split(DigestText.REMOVED)
            pieces.forEachIndexed { i, piece ->
                append(piece)
                if (i < pieces.lastIndex) {
                    withStyle(SpanStyle(color = hero.content.copy(alpha = 0.72f), background = hero.content.copy(alpha = 0.12f), fontStyle = FontStyle.Italic)) {
                        append("\u2009" + removedWord + "\u2009")
                    }
                }
            }
        }
    }
    val spoken = stringResource(R.string.chat_you_asked, sent.replace(DigestText.REMOVED, removedWord))
    Row(Modifier.fillMaxWidth().padding(start = Spacing.x6), horizontalArrangement = Arrangement.End) {
        Box(
            Modifier
                .clip(shape)
                .background(Brush.linearGradient(listOf(hero.container, hero.containerEnd)))
                .then(if (Themis.tokens.skin == Skin.INK) Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape) else Modifier)
                .padding(horizontal = Spacing.x2, vertical = Spacing.x1_5)
                .semantics(mergeDescendants = true) { contentDescription = spoken },
        ) {
            Text(shown, style = MaterialTheme.typography.bodyLarge, color = hero.content, modifier = Modifier.clearAndSetSemantics {})
        }
    }
}

// ---- An answer -------------------------------------------------------------------------------------------

/** The mark beside everything Themis says: a spark in the accent colour. */
@Composable
private fun AnswerMark(modifier: Modifier = Modifier) {
    val hero = Themis.tokens.hero
    Box(
        modifier.size(28.dp).clip(CircleShape).background(Brush.linearGradient(listOf(hero.container, hero.containerEnd))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(ChatIcons.Spark, contentDescription = null, tint = hero.accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun AnswerFrom() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AnswerMark()
        Spacer(Modifier.width(Spacing.x1))
        Text(
            stringResource(R.string.chat_answer_from),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

/**
 * An answer: the model's words, with every figure filled from the app's own numbers and tappable,
 * then the figures again as chips with room for a thumb, then what it took and cost.
 */
@Composable
internal fun AnswerCard(
    answer: ChatAnswer,
    exchange: ChatExchange,
    onFigure: (ChatFigure) -> Unit,
    notKept: Boolean,
) {
    Column(Modifier.fillMaxWidth().padding(end = Spacing.x2)) {
        AnswerFrom()
        Spacer(Modifier.height(Spacing.x1))
        Column(Modifier.padding(start = 36.dp), verticalArrangement = Arrangement.spacedBy(Spacing.x1_5)) {
            answer.blocks.forEach { AnswerParagraph(it, onFigure) }
            // Amounts only: a date or a count opens the same payments as the amount beside it.
            val receipts = answer.figures.filter { it.entries.isNotEmpty() && it.value is codes.godwill.themis.core.chat.ChatValue.Amount }
            if (receipts.isNotEmpty()) Receipts(receipts, onFigure)
            if (answer.untraced > 0) {
                Text(
                    pluralStringResource(R.plurals.chat_untraced_note, answer.untraced, answer.untraced),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MetaLine(exchange)
            if (notKept) {
                Text(stringResource(R.string.chat_not_kept), style = MaterialTheme.typography.bodySmall, color = Themis.tokens.semantic.warning.fg)
            }
        }
    }
}

/**
 * One paragraph or list item. Every figure is set in the text's own ink, semibold, in tabular
 * digits, on a faint wash of that ink with an underline that says it opens ([InlineFigure]); a
 * date is quieter (muted ink, a dotted underline, no wash). Never red: in Themis red is the brand,
 * and money out is ink. A figure the app could not trace stays apart: italic, in a dashed outline.
 */
@Composable
private fun AnswerParagraph(block: AnswerBlock, onFigure: (ChatFigure) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val t = Themis.tokens
    val ink = scheme.onSurface
    val muted = scheme.onSurfaceVariant
    val wash = ink.copy(alpha = InlineFigure.washAlpha(t.skin, t.dark))
    val underline = ink.copy(alpha = InlineFigure.UNDERLINE_ALPHA)
    val hiddenWord = stringResource(R.string.chat_untraced_chip)
    val marks = ArrayList<Mark>()
    val text = buildAnnotatedString {
        for (part in block.parts) {
            when (part) {
                is AnswerPart.Words -> append(part.text)
                is AnswerPart.Figure -> {
                    val start = length
                    val date = part.figure.value is ChatValue.When
                    val style = if (date) {
                        SpanStyle(color = muted, fontWeight = FontWeight.Medium, fontFeatureSettings = NUMERIC_FEATURES)
                    } else {
                        SpanStyle(color = ink, fontWeight = FontWeight.SemiBold, fontFeatureSettings = NUMERIC_FEATURES)
                    }
                    withLink(LinkAnnotation.Clickable(part.figure.ref, TextLinkStyles(style)) { onFigure(part.figure) }) { append(FigureText.shown(part.figure)) }
                    marks += if (date) Mark(start, length, MarkKind.DATE, muted) else Mark(start, length, MarkKind.FIGURE, wash, underline)
                }
                AnswerPart.Untraced -> {
                    val start = length
                    withStyle(SpanStyle(color = muted, fontStyle = FontStyle.Italic)) { append(hiddenWord) }
                    marks += Mark(start, length, MarkKind.HIDDEN, muted.copy(alpha = 0.6f))
                }
            }
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val density = LocalDensity.current
    val padX = with(density) { 4.dp.toPx() }
    val radius = with(density) { InlineFigure.corner(t.skin).toPx() }
    Row {
        if (block.bullet) {
            Text("•", style = MaterialTheme.typography.bodyLarge, color = muted, modifier = Modifier.padding(end = Spacing.x1).clearAndSetSemantics {})
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = ink,
            onTextLayout = { layout = it },
            modifier = Modifier.drawBehind {
                val l = layout ?: return@drawBehind
                for (m in marks) drawMark(l, m, padX, radius)
            },
        )
    }
}

private enum class MarkKind { FIGURE, DATE, HIDDEN }

/** What is drawn behind a run of text: a figure's wash and underline, a date's dotted line, or the hidden word's dashed outline. */
private class Mark(val start: Int, val end: Int, val kind: MarkKind, val color: Color, val line: Color = color)

/** [m] behind its run, one piece per line it runs over. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMark(l: TextLayoutResult, m: Mark, padX: Float, radius: Float) {
    val length = l.layoutInput.text.length
    if (m.start >= m.end || m.end > length) return
    val first = l.getLineForOffset(m.start)
    val last = l.getLineForOffset(m.end - 1)
    val hair = 1.dp.toPx()
    for (line in first..last) {
        val s = maxOf(m.start, l.getLineStart(line))
        val e = minOf(m.end, l.getLineEnd(line, visibleEnd = true))
        if (s >= e) continue
        val left = l.getBoundingBox(s).left
        val right = l.getBoundingBox(e - 1).right
        val top = l.getLineTop(line) + 1f
        val bottom = l.getLineBottom(line) - 1f
        val baseline = l.getLineBaseline(line)
        val r = CornerRadius(minOf(radius, (bottom - top) / 2f))
        when (m.kind) {
            MarkKind.FIGURE -> {
                drawRoundRect(m.color, Offset(left - padX, top), Size(right - left + padX * 2, bottom - top), r)
                // The underline: under the digits, inside the wash, so the figure reads as something to tap.
                val y = minOf(baseline + 3 * hair, bottom - 2 * hair)
                drawLine(m.line, Offset(left, y), Offset(right, y), strokeWidth = 1.5f * hair, cap = StrokeCap.Round)
            }
            MarkKind.DATE -> {
                val y = minOf(baseline + 3 * hair, bottom - hair)
                drawLine(
                    m.color, Offset(left, y), Offset(right, y), strokeWidth = 1.5f * hair, cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(hair, 3 * hair)),
                )
            }
            MarkKind.HIDDEN -> drawRoundRect(
                m.color, Offset(left - padX, top), Size(right - left + padX * 2, bottom - top), r,
                style = Stroke(hair, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3 * hair, 2 * hair))),
            )
        }
    }
}

/** "Behind these figures": each figure again, as a chip big enough to tap, saying what it is. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Receipts(figures: List<ChatFigure>, onFigure: (ChatFigure) -> Unit) {
    Column {
        Text(
            stringResource(R.string.chat_receipts_heading),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.half))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
            figures.forEach { f -> ReceiptChip(f) { onFigure(f) } }
        }
    }
}

@Composable
private fun ReceiptChip(f: ChatFigure, onClick: () -> Unit) {
    val t = Themis.tokens
    val label = shortLabel(f.label)
    val spoken = stringResource(R.string.chat_figure_cd, labelText(f.label), FigureText.spoken(f))
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(t.shapes.tile),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = if (t.skin == Skin.INK) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
        modifier = Modifier
            .heightIn(min = Spacing.touchTarget)
            .widthIn(max = 260.dp)
            .padding(vertical = Spacing.half)
            .semantics { contentDescription = spoken },
    ) {
        Row(Modifier.padding(horizontal = Spacing.x1_5, vertical = Spacing.x1), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f, fill = false)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(
                    FigureText.shown(f),
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = NUMERIC_FEATURES, fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.width(Spacing.x1))
            Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

/** "3 checks on your phone · about $0.0021 · Haiku 5.5". */
@Composable
private fun MetaLine(exchange: ChatExchange) {
    val parts = buildList {
        if (exchange.toolCalls > 0) add(pluralStringResource(R.plurals.chat_checks, exchange.toolCalls, exchange.toolCalls))
        usd(exchange.costMicroUsd)?.let { add(stringResource(R.string.chat_cost_about, it)) }
        exchange.modelId?.let { id -> DigestModel.entries.firstOrNull { it.id == id }?.let { add(shortModel(it)) } }
    }
    if (parts.isEmpty()) return
    Text(
        parts.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = NUMERIC_FEATURES),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

// ---- Working ---------------------------------------------------------------------------------------------

/** While an answer is being worked out: each check the phone runs, as it runs. */
@Composable
internal fun ThinkingCard(pending: PendingAnswer) {
    val scheme = MaterialTheme.colorScheme
    val steps = pending.steps
    val current = if (steps.isEmpty()) R.string.chat_step_waiting else R.string.chat_step_writing
    val currentText = stringResource(current)
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                MorphingLoader(size = 28.dp, color = Themis.tokens.hero.accent.takeIf { Themis.tokens.skin != Skin.INK } ?: scheme.primary)
            }
            Spacer(Modifier.width(Spacing.x1))
            Text(stringResource(R.string.chat_thinking_title), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(Spacing.x1))
        Column(Modifier.padding(start = 36.dp), verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
            steps.distinct().forEach { tool -> StepRow(stringResource(stepText(tool)), done = true) }
            StepRow(currentText, done = false)
        }
    }
}

@Composable
private fun StepRow(text: String, done: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (done) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(scheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(ThemisIcons.Check, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(14.dp))
            }
        } else {
            Canvas(Modifier.size(20.dp)) {
                drawCircle(scheme.primary.copy(alpha = 0.18f), radius = size.minDimension / 2)
                drawCircle(scheme.primary, radius = size.minDimension / 6)
            }
        }
        Spacer(Modifier.width(Spacing.x1_5))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (done) scheme.onSurfaceVariant else scheme.onSurface,
            fontWeight = if (done) FontWeight.Normal else FontWeight.Medium,
        )
    }
}

// ---- No answer -------------------------------------------------------------------------------------------

/** Why a question got no answer, warmly, and the one thing to do about it. */
@Composable
internal fun ProblemCard(problem: ChatProblem, exchange: ChatExchange, onRetry: (() -> Unit)?, onOpenKeys: () -> Unit) {
    val t = Themis.tokens
    val (title, body) = problemText(problem)
    val warning = t.semantic.warning
    Column(Modifier.fillMaxWidth().padding(end = Spacing.x2)) {
        AnswerFrom()
        Spacer(Modifier.height(Spacing.x1))
        Column(
            Modifier
                .padding(start = 36.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(t.shapes.card))
                .background(warning.container)
                .padding(Spacing.x2),
        ) {
            Text(
                stringResource(title),
                style = MaterialTheme.typography.titleMedium,
                color = warning.onContainer,
                modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.height(Spacing.half))
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = warning.onContainer)
            usd(exchange.costMicroUsd)?.let {
                Spacer(Modifier.height(Spacing.half))
                Text(
                    stringResource(R.string.chat_cost_about, it),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = NUMERIC_FEATURES),
                    color = warning.onContainer.copy(alpha = 0.8f),
                )
            }
            val keys = problem.needsKeys()
            if (onRetry != null || keys) {
                Spacer(Modifier.height(Spacing.x1_5))
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.x1)) {
                    if (keys) {
                        Button(
                            onClick = onOpenKeys,
                            colors = ButtonDefaults.buttonColors(containerColor = warning.onContainer, contentColor = warning.container),
                            modifier = Modifier.heightIn(min = Spacing.touchTarget),
                        ) { Text(stringResource(R.string.chat_open_keys)) }
                    }
                    if (onRetry != null) {
                        if (keys) {
                            OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = Spacing.touchTarget)) {
                                Text(stringResource(R.string.chat_retry), color = warning.onContainer)
                            }
                        } else {
                            Button(
                                onClick = onRetry,
                                colors = ButtonDefaults.buttonColors(containerColor = warning.onContainer, contentColor = warning.container),
                                modifier = Modifier.heightIn(min = Spacing.touchTarget),
                            ) { Text(stringResource(R.string.chat_retry)) }
                        }
                    }
                }
            }
        }
    }
}

// ---- A new chat ------------------------------------------------------------------------------------------

/** The top of a new chat: what the chat is, in the skin's hero colours, or how to start without a key. */
@Composable
internal fun ChatIntro(hasKey: Boolean, onOpenKeys: () -> Unit) {
    val t = Themis.tokens
    val hero = t.hero
    val shape = RoundedCornerShape(t.shapes.hero)
    val border = when (t.skin) {
        Skin.INK -> MaterialTheme.colorScheme.outlineVariant
        Skin.NOIR -> Color.White.copy(alpha = 0.10f)
        Skin.BOLD -> Color.Transparent
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(hero.container, hero.containerEnd), start = Offset.Zero, end = Offset.Infinite))
            .border(1.dp, border, shape),
    ) {
        Canvas(Modifier.matchParentSize()) {
            val alpha = when (t.skin) { Skin.INK -> if (t.dark) 0.22f else 0.10f; Skin.NOIR -> 0.40f; Skin.BOLD -> 0.45f }
            val c = Offset(size.width * 0.9f, size.height * 0.1f)
            drawCircle(Brush.radialGradient(listOf(hero.glow.copy(alpha = alpha), Color.Transparent), center = c, radius = size.maxDimension * 0.7f), radius = size.maxDimension, center = c)
            if (t.skin == Skin.NOIR) drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.07f), Color.Transparent), endY = size.height * 0.35f))
        }
        Column(Modifier.padding(Spacing.x3)) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(hero.content.copy(alpha = 0.10f)), contentAlignment = Alignment.Center) {
                Icon(ChatIcons.Spark, contentDescription = null, tint = hero.accent, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.height(Spacing.x2))
            Text(
                stringResource(if (hasKey) R.string.chat_empty_title else R.string.chat_no_key_title),
                style = MaterialTheme.typography.headlineSmall,
                color = hero.content,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(Spacing.x1))
            Text(
                stringResource(if (hasKey) R.string.chat_empty_body else R.string.chat_no_key_body),
                style = MaterialTheme.typography.bodyMedium,
                color = hero.contentMuted,
            )
            if (!hasKey) {
                Spacer(Modifier.height(Spacing.x2))
                Button(
                    onClick = onOpenKeys,
                    colors = ButtonDefaults.buttonColors(containerColor = hero.content, contentColor = hero.container),
                    modifier = Modifier.heightIn(min = Spacing.touchTarget),
                ) { Text(stringResource(R.string.chat_no_key_action)) }
            }
        }
    }
}

/** Questions built from the owner's own data. A tap puts one in the composer; Send still sends it. */
@Composable
internal fun Starters(starters: List<StarterSeed>, onPick: (String) -> Unit) {
    if (starters.isEmpty()) return
    val t = Themis.tokens
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.x1)) {
        Text(
            stringResource(R.string.chat_starters_heading),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = Spacing.half, bottom = Spacing.half).semantics { heading() },
        )
        starters.forEach { seed ->
            val text = starterText(seed)
            Surface(
                onClick = { onPick(text) },
                shape = RoundedCornerShape(t.shapes.card),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = if (t.skin == Skin.INK) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) {
                Row(Modifier.padding(horizontal = Spacing.x2, vertical = Spacing.x1_5), verticalAlignment = Alignment.CenterVertically) {
                    Icon(ChatIcons.Spark, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(Spacing.x1_5))
                    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(Spacing.x1))
                    Icon(ThemisIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

internal val ChatColumnMax = 720.dp

