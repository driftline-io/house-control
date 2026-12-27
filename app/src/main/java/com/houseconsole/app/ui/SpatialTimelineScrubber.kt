package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@Composable
internal fun HairlineTimelineScrubber(
    hoursAgo: Int,
    accent: Color,
    track: Color,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    val fraction = ((24 - hoursAgo).toFloat() / 24f).coerceIn(0f, 1f)
    fun updateFromX(px: Float) {
        val frac = (px / widthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
        onChange((24 - (frac * 24f).roundToInt()).coerceIn(0, 24))
    }
    Column(modifier) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .onSizeChanged { widthPx = it.width }
                .pointerInput(Unit) { detectTapGestures { updateFromX(it.x) } }
                .pointerInput(Unit) { detectDragGestures { change, _ -> change.consume(); updateFromX(change.position.x) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val y = size.height / 2f
                drawLine(track, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                drawLine(accent, Offset(0f, y), Offset(size.width * fraction, y), strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
                for (h in listOf(0, 6, 12, 18, 24)) {
                    val tx = size.width * (h / 24f)
                    drawLine(track, Offset(tx, y - 4.dp.toPx()), Offset(tx, y + 4.dp.toPx()), strokeWidth = 1.dp.toPx())
                }
                val thumbX = size.width * fraction
                drawCircle(accent.copy(alpha = 0.22f), radius = 8.dp.toPx(), center = Offset(thumbX, y))
                drawCircle(accent, radius = 4.5.dp.toPx(), center = Offset(thumbX, y))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("-24h", style = WcType.label.copy(fontSize = 9.5.sp), color = LocalWc.current.inkDim)
            Text("-18h", style = WcType.label.copy(fontSize = 9.5.sp), color = LocalWc.current.inkDim)
            Text("-12h", style = WcType.label.copy(fontSize = 9.5.sp), color = LocalWc.current.inkDim)
            Text("-6h", style = WcType.label.copy(fontSize = 9.5.sp), color = LocalWc.current.inkDim)
            Text("Now", style = WcType.label.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold), color = accent)
        }
    }
}
