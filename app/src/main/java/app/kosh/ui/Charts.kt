package app.kosh.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Smooth line with a soft gradient underneath. Draws a flat line when there is a single value. */
@Composable
fun LineChart(values: List<Double>, color: Color, modifier: Modifier = Modifier) {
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
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent)))
        drawPath(line, color, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(color, 4.dp.toPx(), Offset(x(pts.size - 1), y(pts.last())))
    }
}

@Composable
fun Donut(
    values: List<Double>,
    colors: List<Color>,
    track: Color,
    modifier: Modifier = Modifier,
    thickness: Dp = 22.dp,
    center: @Composable () -> Unit = {},
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val t = thickness.toPx()
            val d = size.minDimension - t
            val topLeft = Offset((size.width - d) / 2, (size.height - d) / 2)
            val total = values.sum()
            if (total <= 0.0) {
                drawArc(track, 0f, 360f, false, topLeft, Size(d, d), style = Stroke(t))
                return@Canvas
            }
            val gap = if (values.size > 1) 3f else 0f
            var start = -90f
            values.forEachIndexed { i, v ->
                val sweep = (v / total * 360.0).toFloat()
                if (sweep > gap) {
                    drawArc(
                        colors[i % colors.size], start + gap / 2, sweep - gap, false, topLeft, Size(d, d),
                        style = Stroke(t, cap = StrokeCap.Butt),
                    )
                }
                start += sweep
            }
        }
        center()
    }
}

/** Vertical bars; [highlight] marks one bar (e.g. today) in the accent colour. */
@Composable
fun Bars(values: List<Double>, color: Color, highlightColor: Color, modifier: Modifier = Modifier, highlight: Int = -1) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val max = values.max().takeIf { it > 0 } ?: 1.0
        val slot = size.width / values.size
        val w = (slot * 0.62f).coerceAtMost(28.dp.toPx())
        val r = CornerRadius(w / 3, w / 3)
        values.forEachIndexed { i, v ->
            val h = (size.height * (v / max)).toFloat().coerceAtLeast(2.dp.toPx())
            drawRoundRect(
                if (i == highlight) highlightColor else color,
                Offset(slot * i + (slot - w) / 2, size.height - h), Size(w, h), r,
            )
        }
    }
}

/** Side-by-side pairs (income vs spending per month). */
@Composable
fun PairedBars(a: List<Double>, b: List<Double>, colorA: Color, colorB: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val n = a.size
        if (n == 0) return@Canvas
        val max = (a + b).max().takeIf { it > 0 } ?: 1.0
        val slot = size.width / n
        val w = (slot * 0.26f).coerceAtMost(16.dp.toPx())
        val r = CornerRadius(w / 3, w / 3)
        for (i in 0 until n) {
            val ha = (size.height * (a[i] / max)).toFloat().coerceAtLeast(2.dp.toPx())
            val hb = (size.height * (b[i] / max)).toFloat().coerceAtLeast(2.dp.toPx())
            val cx = slot * i + slot / 2
            drawRoundRect(colorA, Offset(cx - w - 2.dp.toPx(), size.height - ha), Size(w, ha), r)
            drawRoundRect(colorB, Offset(cx + 2.dp.toPx(), size.height - hb), Size(w, hb), r)
        }
    }
}
