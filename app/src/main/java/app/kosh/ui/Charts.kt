package app.kosh.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/** Smooth line with a soft gradient underneath, left-to-right reveal, and breathing latest-point halo. */
@Composable
fun LineChart(values: List<Double>, color: Color, modifier: Modifier = Modifier) {
    val reveal = remember { Animatable(0f) }
    LaunchedEffect(values.size, values.firstOrNull(), values.lastOrNull()) {
        reveal.snapTo(0f)
        reveal.animateTo(1f, tween(520, easing = FastOutSlowInEasing))
    }
    val inf = rememberInfiniteTransition(label = "lineDot")
    val halo by inf.animateFloat(
        initialValue = 4.dp.value,
        targetValue = 9.dp.value,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "haloR",
    )
    val haloAlpha by inf.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.05f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "haloA",
    )

    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val pts = if (values.size == 1) listOf(values[0], values[0]) else values
        val min = pts.min()
        val max = pts.max()
        val span = (max - min).takeIf { it > 1e-9 } ?: 1.0
        val pad = 6.dp.toPx()
        val h = size.height - pad * 2
        fun x(i: Int) = size.width * i / (pts.size - 1)
        fun y(v: Double) = if (max - min < 1e-9) size.height / 2 else pad + h * (1f - ((v - min) / span).toFloat())

        val line = Path()
        line.moveTo(x(0), y(pts[0]))
        for (i in 1 until pts.size) {
            val px = x(i - 1); val py = y(pts[i - 1]); val cx = x(i); val cy = y(pts[i])
            val mid = (px + cx) / 2
            line.cubicTo(mid, py, mid, cy, cx, cy)
        }
        val fill = Path().apply {
            addPath(line)
            lineTo(size.width, size.height); lineTo(0f, size.height); close()
        }
        val r = reveal.value
        clipRect(right = size.width * r + 10.dp.toPx()) {
            drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent)))
            drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        if (r > 0.92f) {
            val end = Offset(x(pts.size - 1), y(pts.last()))
            drawCircle(color.copy(alpha = haloAlpha), halo.dp.toPx(), end)
            drawCircle(color, 4.dp.toPx(), end)
        }
    }
}

/**
 * Ring chart; when [onSelect] is given, tapping a slice highlights it (and tapping the same slice or
 * the center clears the selection by passing `-1`).
 */
@Composable
fun Donut(
    values: List<Double>,
    colors: List<Color>,
    track: Color,
    modifier: Modifier = Modifier,
    thickness: Dp = 22.dp,
    selected: Int = -1,
    onSelect: ((Int) -> Unit)? = null,
    center: @Composable () -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val currentValues by rememberUpdatedState(values)
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val touch = if (onSelect == null) Modifier else Modifier.pointerInput(values.size) {
        detectTapGestures { pos ->
            val list = currentValues
            val total = list.sum()
            if (total <= 0.0) return@detectTapGestures
            val cx = size.width / 2f
            val cy = size.height / 2f
            val dx = pos.x - cx
            val dy = pos.y - cy
            val r = hypot(dx, dy)
            val strokePx = thickness.toPx()
            val outer = minOf(size.width, size.height) / 2f
            val inner = (outer - strokePx - 16.dp.toPx()).coerceAtLeast(0f)
            if (r < inner) {
                if (currentSelected != -1) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentOnSelect?.invoke(-1)
                }
                return@detectTapGestures
            }
            if (r > outer + 12.dp.toPx()) return@detectTapGestures
            val deg = ((atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI) + 90.0 + 360.0) % 360.0
            var acc = 0.0
            for (i in list.indices) {
                val sweep = list[i] / total * 360.0
                if (deg >= acc && deg < acc + sweep) {
                    val next = if (currentSelected == i) -1 else i
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentOnSelect?.invoke(next)
                    return@detectTapGestures
                }
                acc += sweep
            }
        }
    }

    val sweepAnim = remember { Animatable(0f) }
    val totalVal = values.sum()
    LaunchedEffect(values.size, totalVal) {
        sweepAnim.snapTo(0f)
        sweepAnim.animateTo(1f, tween(480, easing = FastOutSlowInEasing))
    }
    val selProgress by animateFloatAsState(
        targetValue = if (selected in values.indices) 1f else 0f,
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "donutSel",
    )

    Box(modifier.then(touch), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val t = thickness.toPx()
            val extra = if (onSelect != null) 4.dp.toPx() else 0f
            val d = size.minDimension - t - extra * 2
            val topLeft = Offset((size.width - d) / 2, (size.height - d) / 2)
            val total = values.sum()
            if (total <= 0.0) {
                drawArc(track, 0f, 360f, false, topLeft, Size(d, d), style = Stroke(t))
                return@Canvas
            }
            val gap = if (values.size > 1) 3f else 0f
            val hasSelection = selected in values.indices
            val maxAngle = 360f * sweepAnim.value
            var start = -90f
            var drawn = 0f
            values.forEachIndexed { i, v ->
                val fullSweep = (v / total * 360.0).toFloat()
                val visible = (maxAngle - drawn).coerceIn(0f, fullSweep)
                if (visible > gap) {
                    val isPicked = i == selected
                    val base = colors[i % colors.size]
                    val dimAlpha = 1f - 0.70f * selProgress
                    val sliceColor = if (hasSelection && !isPicked) base.copy(alpha = dimAlpha) else base
                    val strokeWidth = if (isPicked) t + extra * selProgress else t
                    drawArc(
                        sliceColor, start + gap / 2, visible - gap, false, topLeft, Size(d, d),
                        style = Stroke(strokeWidth, cap = StrokeCap.Butt),
                    )
                }
                start += fullSweep
                drawn += fullSweep
            }
        }
        center()
    }
}

/**
 * Vertical bars; [highlight] marks one bar (e.g. today) in the accent colour. When [onSelect] is
 * provided, tapping or dragging across bars selects one for inspection.
 */
@Composable
fun Bars(
    values: List<Double>,
    color: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
    highlight: Int = -1,
    selected: Int = -1,
    onSelect: ((Int) -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val touch = if (onSelect == null || values.isEmpty()) Modifier else Modifier
        .pointerInput(values.size) {
            detectTapGestures { offset ->
                val idx = ((offset.x / size.width) * values.size).toInt().coerceIn(0, values.lastIndex)
                val next = if (currentSelected == idx) -1 else idx
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                currentOnSelect?.invoke(next)
            }
        }
        .pointerInput(values.size) {
            var last = -1
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    val idx = ((offset.x / size.width) * values.size).toInt().coerceIn(0, values.lastIndex)
                    last = idx
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentOnSelect?.invoke(idx)
                },
                onHorizontalDrag = { change, _ ->
                    val idx = ((change.position.x / size.width) * values.size).toInt().coerceIn(0, values.lastIndex)
                    if (idx != last) {
                        last = idx
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnSelect?.invoke(idx)
                    }
                },
            )
        }

    val grow = remember { Animatable(0f) }
    val sum = values.sum()
    LaunchedEffect(values.size, sum) {
        grow.snapTo(0f)
        grow.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
    }

    Canvas(modifier.then(touch)) {
        if (values.isEmpty()) return@Canvas
        val max = values.max().takeIf { it > 0 } ?: 1.0
        val slot = size.width / values.size
        val w = (slot * 0.62f).coerceAtMost(28.dp.toPx())
        val r = CornerRadius(w / 3, w / 3)
        val hasSelection = selected in values.indices
        val topPad = if (onSelect != null) 8.dp.toPx() else 0f
        val availH = (size.height - topPad).coerceAtLeast(1f)
        val g = grow.value
        values.forEachIndexed { i, v ->
            val h = (availH * (v / max) * g).toFloat().coerceAtLeast(2.dp.toPx())
            val barColor = when {
                i == selected -> highlightColor
                hasSelection -> if (i == highlight) highlightColor.copy(alpha = 0.42f) else color.copy(alpha = color.alpha * 0.48f)
                i == highlight -> highlightColor
                else -> color
            }
            val left = slot * i + (slot - w) / 2
            val top = size.height - h
            drawRoundRect(barColor, Offset(left, top), Size(w, h), r)
            if (i == selected) {
                drawCircle(highlightColor, 2.5.dp.toPx(), Offset(left + w / 2, (top - 5.dp.toPx()).coerceAtLeast(2.5.dp.toPx())))
            }
        }
    }
}

/**
 * Side-by-side pairs (income vs spending per month). When [onSelect] is provided, tapping or
 * dragging across months selects one pair to inspect.
 */
@Composable
fun PairedBars(
    a: List<Double>,
    b: List<Double>,
    colorA: Color,
    colorB: Color,
    modifier: Modifier = Modifier,
    selected: Int = -1,
    onSelect: ((Int) -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val n = a.size
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)

    val touch = if (onSelect == null || n == 0) Modifier else Modifier
        .pointerInput(n) {
            detectTapGestures { offset ->
                val idx = ((offset.x / size.width) * n).toInt().coerceIn(0, n - 1)
                val next = if (currentSelected == idx) -1 else idx
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                currentOnSelect?.invoke(next)
            }
        }
        .pointerInput(n) {
            var last = -1
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    val idx = ((offset.x / size.width) * n).toInt().coerceIn(0, n - 1)
                    last = idx
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    currentOnSelect?.invoke(idx)
                },
                onHorizontalDrag = { change, _ ->
                    val idx = ((change.position.x / size.width) * n).toInt().coerceIn(0, n - 1)
                    if (idx != last) {
                        last = idx
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        currentOnSelect?.invoke(idx)
                    }
                },
            )
        }

    val grow = remember { Animatable(0f) }
    val totalSum = a.sum() + b.sum()
    LaunchedEffect(n, totalSum) {
        grow.snapTo(0f)
        grow.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
    }

    Canvas(modifier.then(touch)) {
        if (n == 0) return@Canvas
        val max = (a + b).max().takeIf { it > 0 } ?: 1.0
        val slot = size.width / n
        val w = (slot * 0.26f).coerceAtMost(16.dp.toPx())
        val r = CornerRadius(w / 3, w / 3)
        val hasSelection = selected in 0 until n
        val g = grow.value
        for (i in 0 until n) {
            val ha = (size.height * (a[i] / max) * g).toFloat().coerceAtLeast(2.dp.toPx())
            val hb = (size.height * (b[i] / max) * g).toFloat().coerceAtLeast(2.dp.toPx())
            val cx = slot * i + slot / 2
            val isPicked = i == selected
            if (isPicked) {
                val padX = w + 7.dp.toPx()
                drawRoundRect(
                    colorA.copy(alpha = 0.09f),
                    Offset(cx - padX, 0f),
                    Size(padX * 2, size.height),
                    CornerRadius(10.dp.toPx(), 10.dp.toPx()),
                )
            }
            val alpha = if (hasSelection && !isPicked) 0.35f else 1f
            drawRoundRect(colorA.copy(alpha = alpha), Offset(cx - w - 2.dp.toPx(), size.height - ha), Size(w, ha), r)
            drawRoundRect(colorB.copy(alpha = alpha), Offset(cx + 2.dp.toPx(), size.height - hb), Size(w, hb), r)
        }
    }
}
