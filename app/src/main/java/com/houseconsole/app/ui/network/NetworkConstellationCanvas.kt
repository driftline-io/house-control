package com.houseconsole.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

@Composable
internal fun OpticalConstellationCanvas(
    branches: List<ConstellationBranch>,
    gatewaySlug: String?,
    healthPct: Int,
    wide: Boolean,
    selectedHub: HubId?,
    selectedNodeSlug: String?,
    coreSweepState: State<Float>?,
    photonPhaseState: State<Float>?,
    breathState: State<Float>?,
    p: NetColors,
    onSelectHub: (HubId, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val textMeasurer = rememberTextMeasurer()
    val hitTargets = remember { ArrayList<Triple<Offset, Float, Pair<HubId, String?>>>(32) }
    val hitTargetSig = remember { arrayOf("") }
    val spokePath = remember { Path() }
    val leafPath = remember { Path() }
    val measuredTextCache = remember { HashMap<String, TextLayoutResult>(48) }

    fun cachedText(key: String, text: String, style: TextStyle): TextLayoutResult {
        measuredTextCache[key]?.let { return it }
        if (measuredTextCache.size > 96) measuredTextCache.clear()
        return textMeasurer.measure(text, style = style).also { measuredTextCache[key] = it }
    }

    Canvas(
        modifier.pointerInput(branches, selectedHub, selectedNodeSlug) {
            detectTapGestures { tap ->
                val hit = hitTargets.minByOrNull { (pos, _, _) -> hypot(tap.x - pos.x, tap.y - pos.y) }
                if (hit != null && hypot(tap.x - hit.first.x, tap.y - hit.first.y) <= hit.second) {
                    onSelectHub(hit.third.first, hit.third.second)
                } else if (selectedHub != null) {
                    onSelectHub(selectedHub, selectedNodeSlug)
                }
            }
        },
    ) {
        val w = size.width
        val h = size.height
        val photonPhase = photonPhaseState?.value ?: 0.45f
        val breath = breathState?.value ?: 0.5f
        val coreSweepAngle = coreSweepState?.value ?: 0f
        val cx = if (wide) w * 0.53f else w * 0.50f
        val cy = if (wide) h * 0.47f else h * 0.46f
        val center = Offset(cx, cy)
        val minDim = min(w, h)
        val coreR = (minDim * 0.115f).coerceIn(34.dp.toPx(), 52.dp.toPx())
        val hubOrbitR = (minDim * 0.285f).coerceIn(82.dp.toPx(), 150.dp.toPx())
        val leafOrbitR = (minDim * 0.435f).coerceIn(124.dp.toPx(), 224.dp.toPx())

        val sig = "$w|$h|$wide|$selectedHub|${branches.size}|$gatewaySlug"
        val rebuildHits = hitTargetSig[0] != sig
        if (rebuildHits) {
            hitTargets.clear()
            hitTargets += Triple(center, coreR * 1.25f, HubId.CORE to gatewaySlug)
        }

        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    p.cyan.copy(alpha = if (p.dark) 0.085f else 0.075f),
                    p.indigo.copy(alpha = if (p.dark) 0.03f else 0.035f),
                    Color.Transparent,
                ),
                center = Offset(cx, cy - minDim * 0.35f),
                radius = minDim * 0.72f,
            ),
        )

        val ringRadii = listOf(coreR * 1.55f, hubOrbitR, leafOrbitR * 0.88f, leafOrbitR * 1.04f)
        ringRadii.forEachIndexed { idx, r ->
            drawCircle(
                color = p.ringLine.copy(alpha = if (idx == 1) (if (p.dark) 0.08f else 0.11f) else (if (p.dark) 0.045f else 0.065f)),
                radius = r,
                center = center,
                style = Stroke(width = 1.dp.toPx(), pathEffect = if (idx == 2) PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 7.dp.toPx())) else null),
            )
        }
        for (deg in 0 until 360 step 30) {
            val rad = deg * PI / 180.0
            val p0 = Offset(cx + (coreR * 1.35f) * cos(rad).toFloat(), cy + (coreR * 1.35f) * sin(rad).toFloat())
            val p1 = Offset(cx + (leafOrbitR * 1.04f) * cos(rad).toFloat(), cy + (leafOrbitR * 1.04f) * sin(rad).toFloat())
            drawLine(p.spokeLine, p0, p1, strokeWidth = 0.8.dp.toPx())
        }

        branches.forEachIndexed { bIdx, branch ->
            val isFocused = selectedHub == null || selectedHub == branch.hub || selectedHub == HubId.CORE
            val alphaMul = if (!branch.active) 0.32f else if (isFocused) 1.0f else 0.24f
            val accent = branch.hub.accent(p)
            val rad = branch.hub.angleDeg * PI / 180.0
            val dirX = cos(rad).toFloat()
            val dirY = sin(rad).toFloat()
            val perpX = -dirY
            val perpY = dirX

            val startPt = Offset(cx + dirX * (coreR + 4.dp.toPx()), cy + dirY * (coreR + 4.dp.toPx()))
            val hubPt = Offset(cx + dirX * hubOrbitR, cy + dirY * hubOrbitR)
            val hubR = (minDim * 0.044f).coerceIn(14.dp.toPx(), 21.dp.toPx())
            if (rebuildHits) hitTargets += Triple(hubPt, hubR * 1.8f, branch.hub to null)

            val c1 = Offset(startPt.x + (hubPt.x - startPt.x) * 0.45f + perpX * 8.dp.toPx(), startPt.y + (hubPt.y - startPt.y) * 0.45f + perpY * 8.dp.toPx())
            val c2 = Offset(startPt.x + (hubPt.x - startPt.x) * 0.72f - perpX * 5.dp.toPx(), startPt.y + (hubPt.y - startPt.y) * 0.72f - perpY * 5.dp.toPx())
            spokePath.reset()
            spokePath.apply {
                moveTo(startPt.x, startPt.y)
                cubicTo(c1.x, c1.y, c2.x, c2.y, hubPt.x, hubPt.y)
            }

            drawPath(spokePath, color = accent.copy(alpha = (if (selectedHub == branch.hub) 0.26f else 0.13f) * alphaMul), style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round))
            drawPath(spokePath, brush = Brush.linearGradient(listOf(p.emerald.copy(alpha = 0.62f * alphaMul), accent.copy(alpha = 0.92f * alphaMul)), start = startPt, end = hubPt), style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round))

            if (branch.active && alphaMul > 0.4f) {
                val baseU = (photonPhase + bIdx * 0.19f) % 1f
                drawOpticalComet(startPt, c1, c2, hubPt, baseU, accent, alphaMul, dark = p.dark)
            }

            val midPt = bezierPoint(startPt, c1, c2, hubPt, 0.50f)
            val jR = 5.5.dp.toPx()
            drawCircle(p.stage, radius = jR, center = midPt)
            drawCircle(accent.copy(alpha = 0.50f * alphaMul), radius = jR, center = midPt, style = Stroke(1.dp.toPx()))
            val plusHalf = 2.4.dp.toPx()
            drawLine(p.inkSub.copy(alpha = 0.85f * alphaMul), Offset(midPt.x - plusHalf, midPt.y), Offset(midPt.x + plusHalf, midPt.y), 1.dp.toPx())
            drawLine(p.inkSub.copy(alpha = 0.85f * alphaMul), Offset(midPt.x, midPt.y - plusHalf), Offset(midPt.x, midPt.y + plusHalf), 1.dp.toPx())

            val leafCount = branch.leaves.size
            val spreadDeg = when {
                leafCount <= 1 -> 0.0
                leafCount == 2 -> 32.0
                leafCount == 3 -> 52.0
                else -> 66.0
            }
            branch.leaves.forEachIndexed { lIdx, leaf ->
                val frac = if (leafCount <= 1) 0f else (lIdx.toFloat() / (leafCount - 1)) - 0.5f
                val leafDeg = branch.hub.angleDeg + frac * spreadDeg
                val lRad = leafDeg * PI / 180.0
                val lDist = leafOrbitR * (if (lIdx % 2 == 0) 1.0f else 0.93f)
                val leafPt = Offset(cx + cos(lRad).toFloat() * lDist, cy + sin(lRad).toFloat() * lDist)
                val leafR = (minDim * 0.021f).coerceIn(7.dp.toPx(), 10.dp.toPx())
                val isLeafSelected = selectedNodeSlug != null && leaf.nodeSlug == selectedNodeSlug
                val leafAlpha = alphaMul * (if (leaf.online) 1f else 0.45f)

                val lc1 = Offset(hubPt.x + (leafPt.x - hubPt.x) * 0.45f + perpX * (frac * 14.dp.toPx()), hubPt.y + (leafPt.y - hubPt.y) * 0.45f + perpY * (frac * 14.dp.toPx()))
                val lc2 = Offset(hubPt.x + (leafPt.x - hubPt.x) * 0.78f, hubPt.y + (leafPt.y - hubPt.y) * 0.78f)
                leafPath.reset()
                leafPath.apply {
                    moveTo(hubPt.x, hubPt.y)
                    cubicTo(lc1.x, lc1.y, lc2.x, lc2.y, leafPt.x, leafPt.y)
                }
                drawPath(leafPath, color = leaf.accent.copy(alpha = (if (isLeafSelected) 0.30f else 0.11f) * leafAlpha), style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
                drawPath(leafPath, color = leaf.accent.copy(alpha = (if (isLeafSelected) 0.95f else 0.58f) * leafAlpha), style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round))

                if (leaf.online && leafAlpha > 0.5f) {
                    val u = (photonPhase + bIdx * 0.23f + lIdx * 0.31f) % 1f
                    drawOpticalComet(hubPt, lc1, lc2, leafPt, u, leaf.accent, leafAlpha * 0.85f, tiny = true, dark = p.dark)
                }

                drawCircle(leaf.accent.copy(alpha = (if (isLeafSelected) 0.28f else 0.15f) * leafAlpha), radius = leafR * 1.65f, center = leafPt)
                drawCircle(p.card, radius = leafR, center = leafPt)
                drawCircle(leaf.accent.copy(alpha = 0.92f * leafAlpha), radius = leafR, center = leafPt, style = Stroke(width = (if (isLeafSelected) 1.8.dp else 1.25.dp).toPx()))
                drawCircle(leaf.accent.copy(alpha = leafAlpha), radius = leafR * 0.36f, center = leafPt)

                if (wide || selectedHub == branch.hub) {
                    val lbl = if (leaf.sub != null) "${leaf.label} · ${leaf.sub}" else leaf.label
                    val tm = cachedText("leaf|${branch.hub}|$lIdx|$lbl|${p.dark}|$leafAlpha|$wide", lbl, TextStyle(fontSize = 9.sp, fontWeight = FontWeight.Medium, color = p.inkSub.copy(alpha = 0.88f * leafAlpha)))
                    val ox = cos(lRad).toFloat()
                    val oy = sin(lRad).toFloat()
                    val lx = (leafPt.x + ox * (leafR + 6.dp.toPx()) - (if (ox < -0.25f) tm.size.width.toFloat() else if (ox > 0.25f) 0f else tm.size.width / 2f)).coerceIn(6.dp.toPx(), (w - tm.size.width - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))
                    val ly = (leafPt.y + oy * (leafR + 5.dp.toPx()) - tm.size.height / 2f).coerceIn(6.dp.toPx(), (h - tm.size.height - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))
                    drawText(tm, topLeft = Offset(lx, ly))
                }
                if (rebuildHits) hitTargets += Triple(leafPt, leafR * 2.2f, branch.hub to leaf.nodeSlug)
            }

            drawCircle(brush = Brush.radialGradient(listOf(accent.copy(alpha = (if (selectedHub == branch.hub) 0.32f else 0.18f) * alphaMul), Color.Transparent), center = hubPt, radius = hubR * 2.1f), radius = hubR * 2.1f, center = hubPt)
            drawCircle(p.card, radius = hubR, center = hubPt)
            drawCircle(accent.copy(alpha = 0.92f * alphaMul), radius = hubR, center = hubPt, style = Stroke(width = (if (selectedHub == branch.hub) 2.2.dp else 1.5.dp).toPx()))
            drawCircle(accent.copy(alpha = 0.18f * alphaMul), radius = hubR * 0.54f, center = hubPt)
            drawCircle(accent.copy(alpha = 0.95f * alphaMul), radius = hubR * 0.22f, center = hubPt)

            val titleMeasure = cachedText("hub_t|${branch.hub}|${branch.subLabel}|${p.dark}|$alphaMul|$wide", branch.subLabel, TextStyle(fontSize = if (wide) 9.5.sp else 8.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.85.sp, color = p.ink.copy(alpha = 0.92f * alphaMul)))
            val valMeasure = cachedText("hub_v|${branch.hub}|${branch.metricText}|${p.dark}|$alphaMul|$wide", branch.metricText, TextStyle(fontSize = if (wide) 11.5.sp else 10.sp, fontWeight = if (p.dark) FontWeight.Light else FontWeight.Medium, color = accent.copy(alpha = 0.96f * alphaMul)))
            val blockW = maxOf(titleMeasure.size.width, valMeasure.size.width).toFloat()
            val blockH = (titleMeasure.size.height + valMeasure.size.height + 1.dp.toPx())
            val padX = 6.dp.toPx()
            val padY = 3.dp.toPx()
            val gap = hubR + 8.dp.toPx()
            val (rawBx, rawBy) = when (branch.hub) {
                HubId.SWITCHES -> (hubPt.x - blockW / 2f) to (hubPt.y - gap - blockH - padY)
                HubId.ACCESS_POINTS -> (hubPt.x - blockW * 0.45f) to (hubPt.y - gap - blockH - padY)
                HubId.WIFI -> (hubPt.x - blockW * 0.55f) to (hubPt.y - gap - blockH - padY)
                HubId.CLIENTS -> (hubPt.x + hubR * 0.55f) to (hubPt.y + hubR * 0.45f)
                HubId.INTERNET -> (hubPt.x - hubR * 0.55f - blockW) to (hubPt.y + hubR * 0.45f)
                HubId.CORE -> (hubPt.x - blockW / 2f) to (hubPt.y + gap)
            }
            val bx = rawBx.coerceIn(10.dp.toPx(), (w - blockW - 10.dp.toPx()).coerceAtLeast(10.dp.toPx()))
            val by = rawBy.coerceIn(10.dp.toPx(), (h - blockH - 10.dp.toPx()).coerceAtLeast(10.dp.toPx()))

            drawRoundRect(color = p.stage.copy(alpha = (if (p.dark) 0.84f else 0.90f) * alphaMul), topLeft = Offset(bx - padX, by - padY), size = Size(blockW + padX * 2f, blockH + padY * 2f), cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()))
            drawText(titleMeasure, topLeft = Offset(bx + (blockW - titleMeasure.size.width) / 2f, by))
            drawText(valMeasure, topLeft = Offset(bx + (blockW - valMeasure.size.width) / 2f, by + titleMeasure.size.height + 1.dp.toPx()))
        }

        val haloR = coreR * (1.58f + breath * 0.14f)
        drawCircle(brush = Brush.radialGradient(colors = listOf(p.cyan.copy(alpha = (if (p.dark) 0.26f else 0.20f) + breath * 0.06f), p.emerald.copy(alpha = 0.12f), Color.Transparent), center = center, radius = haloR), radius = haloR, center = center)
        rotate(degrees = coreSweepAngle, pivot = center) {
            drawCircle(
                brush = Brush.sweepGradient(0.00f to p.emerald, 0.32f to p.cyan, 0.66f to p.indigo, 0.88f to Color(0xFF14B8A6), 1.00f to p.emerald, center = center),
                radius = coreR, center = center, style = Stroke(width = (coreR * 0.28f).coerceIn(8.dp.toPx(), 13.dp.toPx())),
            )
        }
        val innerR = coreR * 0.72f
        drawCircle(p.coreDisc, radius = innerR, center = center)
        drawCircle(p.coreBorder, radius = innerR, center = center, style = Stroke(1.dp.toPx()))

        val pctText = cachedText("core_pct|$healthPct|${p.dark}|$wide", "$healthPct%", TextStyle(fontSize = if (wide) 18.sp else 15.sp, fontWeight = FontWeight.Medium, color = p.ink))
        val subCore = cachedText("core_sub|${p.dark}", "HEALTH", TextStyle(fontSize = 7.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = p.emerald))
        drawText(pctText, topLeft = Offset(center.x - pctText.size.width / 2f, center.y - pctText.size.height / 2f - 4.dp.toPx()))
        drawText(subCore, topLeft = Offset(center.x - subCore.size.width / 2f, center.y + pctText.size.height / 2f - 3.dp.toPx()))

        if (rebuildHits) hitTargetSig[0] = sig
    }
}

internal fun DrawScope.drawOpticalComet(
    p0: Offset,
    p1: Offset,
    p2: Offset,
    p3: Offset,
    uHead: Float,
    color: Color,
    alphaMul: Float,
    tiny: Boolean = false,
    dark: Boolean = true,
) {
    val tailSteps = 6
    val tailLen = if (tiny) 0.14f else 0.18f
    for (s in tailSteps downTo 1) {
        val u = (uHead - s * (tailLen / tailSteps)).coerceIn(0f, 1f)
        if (u <= 0.01f) continue
        val pt = bezierPoint(p0, p1, p2, p3, u)
        val frac = 1f - (s.toFloat() / (tailSteps + 1))
        drawCircle(color = color.copy(alpha = frac * (if (dark) 0.42f else 0.34f) * alphaMul), radius = ((if (tiny) 1.6f else 2.2f) * frac).dp.toPx(), center = pt)
    }
    val head = bezierPoint(p0, p1, p2, p3, uHead)
    drawCircle(color = color.copy(alpha = (if (dark) 0.35f else 0.28f) * alphaMul), radius = (if (tiny) 4.2f else 5.5f).dp.toPx(), center = head)
    drawCircle(color = (if (dark) Color.White else color).copy(alpha = 0.94f * alphaMul), radius = (if (tiny) 1.5f else 2.1f).dp.toPx(), center = head)
}

internal fun bezierPoint(p0: Offset, p1: Offset, p2: Offset, p3: Offset, t: Float): Offset {
    val u = 1f - t
    val tt = t * t
    val uu = u * u
    val uuu = uu * u
    val ttt = tt * t
    return Offset(
        x = uuu * p0.x + 3f * uu * t * p1.x + 3f * u * tt * p2.x + ttt * p3.x,
        y = uuu * p0.y + 3f * uu * t * p1.y + 3f * u * tt * p2.y + ttt * p3.y,
    )
}
