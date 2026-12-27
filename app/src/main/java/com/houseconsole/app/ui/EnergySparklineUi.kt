package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
internal fun SparklineArea(
    values: List<Double>,
    minVal: Double,
    maxVal: Double,
    color: Color,
    timeLabels: List<String> = emptyList(),
    modifier: Modifier,
) {
    val t = LocalWc.current
    val sparkLinePath = remember { Path() }
    val sparkFillPath = remember { Path() }
    val midVal = (minVal + maxVal) / 2.0
    val yAxisW = 34.dp
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(76.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier.fillMaxHeight().width(yAxisW).padding(end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                val lblStyle = WcType.bodySm.copy(fontSize = 10.sp, lineHeight = 12.sp)
                Text("${maxVal.roundToInt()}%", style = lblStyle, color = t.inkMuted, maxLines = 1)
                Text("${midVal.roundToInt()}%", style = lblStyle, color = t.inkMuted.copy(alpha = 0.8f), maxLines = 1)
                Text("${minVal.roundToInt()}%", style = lblStyle, color = t.inkMuted, maxLines = 1)
            }
            Canvas(Modifier.weight(1f).fillMaxHeight()) {
                if (values.size < 2) return@Canvas
                val padY = 6.dp.toPx()
                val topY = padY
                val bottomY = (size.height - padY).coerceAtLeast(topY + 1f)
                val midY = (topY + bottomY) / 2f
                val chartH = bottomY - topY
                val rightPad = 3.dp.toPx()
                val usableW = (size.width - rightPad).coerceAtLeast(1f)

                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                val gridColor = t.border.copy(alpha = if (t.dark) 0.55f else 0.75f)
                drawLine(gridColor, Offset(0f, topY), Offset(size.width, topY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                drawLine(gridColor, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                drawLine(t.border, Offset(0f, bottomY), Offset(size.width, bottomY), strokeWidth = 1.dp.toPx())

                val vGuide = t.border.copy(alpha = if (t.dark) 0.25f else 0.35f)
                val tickH = 3.dp.toPx()
                for (q in 0..4) {
                    val x = usableW * (q / 4f)
                    if (q in 1..3) {
                        drawLine(vGuide, Offset(x, topY), Offset(x, bottomY), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                    }
                    drawLine(t.border, Offset(x, bottomY), Offset(x, bottomY + tickH), strokeWidth = 1.dp.toPx())
                }

                val span = (maxVal - minVal).coerceAtLeast(1.0)
                val stepX = usableW / (values.size - 1)
                val pts = values.mapIndexed { i, v ->
                    val yFrac = ((v - minVal) / span).toFloat().coerceIn(0f, 1f)
                    Offset(i * stepX, bottomY - yFrac * chartH)
                }
                val line = sparkLinePath.apply {
                    reset()
                    moveTo(pts.first().x, pts.first().y)
                    for (i in 1 until pts.size) {
                        val p0 = pts[i - 1]; val p1 = pts[i]
                        val cx = (p0.x + p1.x) / 2f
                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                    }
                }
                val fill = sparkFillPath.apply {
                    reset()
                    addPath(line)
                    lineTo(pts.last().x, bottomY)
                    lineTo(pts.first().x, bottomY)
                    close()
                }
                drawPath(
                    fill,
                    brush = Brush.verticalGradient(
                        colors = listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.02f)),
                        startY = topY,
                        endY = bottomY,
                    ),
                )
                drawPath(line, color = color, style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(color = color, radius = 3.dp.toPx(), center = pts.last())
            }
        }
        if (timeLabels.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            val shownLabels = if (timeLabels.size > 3) listOf(timeLabels.first(), timeLabels[timeLabels.size / 2], timeLabels.last()) else timeLabels
            Row(
                Modifier.fillMaxWidth().padding(start = yAxisW),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                shownLabels.forEach { lbl ->
                    Text(
                        lbl,
                        style = WcType.bodySm.copy(fontSize = 10.sp),
                        color = t.inkMuted,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
