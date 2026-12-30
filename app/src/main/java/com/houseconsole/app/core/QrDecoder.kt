package com.houseconsole.app.core

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code decoder (Versions 1–6, EC Levels L/M/Q/H, Byte/Alphanumeric/Numeric)
 * plus setup payload classifier for HA URLs, Companion JSON, and `housepair://` invite links.
 */
object QrDecoder {
    sealed interface SetupQrResult {
        data class DevicePairingLink(val baseUrl: String, val code: String, val uri: String) : SetupQrResult
        data class PairingLink(val uri: String) : SetupQrResult
        data class HaUrl(val url: String) : SetupQrResult
        data class CompanionJson(val url: String, val token: String?) : SetupQrResult
        data class Invalid(val reason: String) : SetupQrResult
    }

    fun parseSetupQrPayload(raw: String): SetupQrResult {
        val clean = raw.trim()
        if (clean.isEmpty()) return SetupQrResult.Invalid("Empty QR code")
        if (clean.startsWith("{")) {
            val base = Regex(""""(?:base_url|haLocalUrl|url)"\s*:\s*"([^"]+)"""").find(clean)?.groupValues?.getOrNull(1).orEmpty()
            val norm = AppConfig.normalizeUrl(base, defaultHttps = !Endpoints.isLocalAddress(base))
            if (norm.isNotBlank()) {
                val tok = Regex(""""token"\s*:\s*"([^"]+)"""").find(clean)?.groupValues?.getOrNull(1)?.trim()
                return SetupQrResult.CompanionJson(norm, tok?.takeIf { it.isNotEmpty() })
            }
            return SetupQrResult.Invalid("Unrecognized JSON setup QR code")
        }
        com.houseconsole.core.ha.CoreAlertCallsAndPairing.QrDevicePairingContract.parsePairingUri(clean)?.let { parsed ->
            return SetupQrResult.DevicePairingLink(parsed.baseUrl, parsed.code, clean)
        }
        if (com.houseconsole.app.ha.LanPairingManager.parsePairingInput(clean) != null) {
            return SetupQrResult.PairingLink(clean)
        }
        if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
            if (clean.startsWith("http://", true) && !Endpoints.isLocalAddress(clean)) {
                return SetupQrResult.Invalid("Remote QR links must use HTTPS")
            }
            val norm = AppConfig.normalizeUrl(clean, defaultHttps = false)
            return if (norm.isNotBlank() && (norm.startsWith("https://", true) || Endpoints.isLocalAddress(norm))) {
                SetupQrResult.HaUrl(norm)
            } else {
                SetupQrResult.Invalid("Remote QR links must use HTTPS")
            }
        }
        return SetupQrResult.Invalid("QR code is not a Home Assistant URL or invite link")
    }

    private data class Spec(val version: Int, val ecLevel: Int, val totalCw: Int, val ecCw: Int, val dataCw: Int, val align: IntArray)

    // ecLevel codes: 1 = L (01), 0 = M (00), 3 = Q (11), 2 = H (10)
    private val SPECS = listOf(
        Spec(1, 1, 26, 7, 19, intArrayOf()),
        Spec(1, 0, 26, 10, 16, intArrayOf()),
        Spec(2, 1, 44, 10, 34, intArrayOf(6, 18)),
        Spec(2, 0, 44, 16, 28, intArrayOf(6, 18)),
        Spec(3, 1, 70, 15, 55, intArrayOf(6, 22)),
        Spec(3, 0, 70, 26, 44, intArrayOf(6, 22)),
        Spec(4, 1, 100, 20, 80, intArrayOf(6, 26)),
        Spec(4, 0, 100, 36, 64, intArrayOf(6, 26)),
        Spec(5, 1, 134, 26, 108, intArrayOf(6, 30)),
        Spec(6, 1, 172, 36, 136, intArrayOf(6, 34)),
    )

    private data class Center(val x: Float, val y: Float, val moduleSize: Float, val count: Int)

    fun decodeLuma(luma: ByteArray, width: Int, height: Int): String? {
        if (width < 21 || height < 21 || luma.size < width * height) return null
        val dark = binarize(luma, width, height)
        val centers = findFinderCenters(dark, width, height)
        if (centers.size < 3) return null

        for (i in centers.indices) {
            for (j in i + 1 until centers.size) {
                for (k in j + 1 until centers.size) {
                    val ordered = orderTriangle(centers[i], centers[j], centers[k]) ?: continue
                    val (tl, tr, bl) = ordered
                    val estMod = (tl.moduleSize + tr.moduleSize + bl.moduleSize) / 3f
                    if (estMod < 1.5f) continue
                    val dSpan = hypot((tr.x - tl.x).toDouble(), (tr.y - tl.y).toDouble()).toFloat()
                    val vFloat = ((dSpan / estMod) - 10f) / 4f
                    val baseV = vFloat.roundToInt().coerceIn(1, 6)
                    for (v in listOf(baseV, baseV - 1, baseV + 1).distinct().filter { it in 1..6 }) {
                        val size = 17 + 4 * v
                        val grid = sampleGrid(dark, width, height, size, tl, tr, bl)
                        decodeMatrix(grid, size)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    fun decodeMatrix(grid: BooleanArray, size: Int): String? {
        if (size < 21 || (size - 17) % 4 != 0 || grid.size != size * size) return null
        val version = (size - 17) / 4
        if (version !in 1..6) return null

        val fmt = decodeFormat(grid, size) ?: return null
        val ecLevel = (fmt ushr 3) and 0x03
        val mask = fmt and 0x07
        val spec = SPECS.firstOrNull { it.version == version && it.ecLevel == ecLevel } ?: return null

        val isFunc = buildFunctionMask(size, spec.align)
        val unmasked = BooleanArray(size * size) { idx ->
            if (isFunc[idx]) grid[idx] else grid[idx] xor isMasked(idx % size, idx / size, mask)
        }

        val cw = ByteArray(spec.totalCw)
        var bitIdx = 0
        val totalBits = spec.totalCw * 8
        var col = size - 1
        var upward = true
        while (col > 0 && bitIdx < totalBits) {
            if (col == 6) col--
            for (step in 0 until size) {
                val row = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val x = col - dx
                    val idx = row * size + x
                    if (!isFunc[idx] && bitIdx < totalBits) {
                        if (unmasked[idx]) {
                            val bPos = bitIdx ushr 3
                            cw[bPos] = (cw[bPos].toInt() or (1 shl (7 - (bitIdx and 7)))).toByte()
                        }
                        bitIdx++
                    }
                }
            }
            col -= 2
            upward = !upward
        }

        // Single-block check or simple 2-block deinterleave (v5 L has 1 block; v6 L has 2 blocks of 68 data + 18 EC each)
        val dataBytes = extractDataCodewords(cw, spec) ?: return null
        return parseBitStream(dataBytes)
    }

    private fun extractDataCodewords(cw: ByteArray, spec: Spec): ByteArray? {
        val numBlocks = if (spec.version == 6 && spec.ecLevel == 1) 2 else if (spec.version == 4 && spec.ecLevel == 0) 2 else 1
        val dPerBlock = spec.dataCw / numBlocks
        val ePerBlock = spec.ecCw / numBlocks
        val dataOut = ByteArray(spec.dataCw)
        for (b in 0 until numBlocks) {
            val dBlk = ByteArray(dPerBlock) { k -> cw[k * numBlocks + b] }
            val eBlk = ByteArray(ePerBlock) { k -> cw[spec.dataCw + k * numBlocks + b] }
            val fullBlk = dBlk + eBlk
            if (!verifyOrCorrectSingleError(fullBlk, ePerBlock)) return null
            System.arraycopy(fullBlk, 0, dataOut, b * dPerBlock, dPerBlock)
        }
        return dataOut
    }

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) GF_EXP[i] = GF_EXP[i - 255]
    }

    private fun gfMul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    private fun verifyOrCorrectSingleError(block: ByteArray, ecLen: Int): Boolean {
        val syn = IntArray(ecLen)
        var nonZero = false
        for (i in 0 until ecLen) {
            var eval = 0
            val alpha = GF_EXP[i]
            for (b in block) eval = gfMul(eval, alpha) xor (b.toInt() and 0xFF)
            syn[i] = eval
            if (eval != 0) nonZero = true
        }
        if (!nonZero) return true
        // Fast single-byte RS error recovery: syn[0] == errVal, syn[1] == errVal * X -> posIdx from GF_LOG[X]
        val errVal = syn[0]
        if (errVal == 0 || syn[1] == 0) return false
        val locator = gfMul(syn[1], GF_EXP[255 - GF_LOG[errVal]])
        val expPos = GF_LOG[locator]
        val arrIdx = block.size - 1 - expPos
        if (arrIdx !in block.indices) return false
        val restored = (block[arrIdx].toInt() and 0xFF) xor errVal
        block[arrIdx] = restored.toByte()
        // Re-verify all syndromes are now zero
        for (i in 0 until ecLen) {
            var eval = 0
            val alpha = GF_EXP[i]
            for (b in block) eval = gfMul(eval, alpha) xor (b.toInt() and 0xFF)
            if (eval != 0) return false
        }
        return true
    }

    private fun parseBitStream(data: ByteArray): String? {
        var bitPos = 0
        val total = data.size * 8
        fun readBits(count: Int): Int? {
            if (bitPos + count > total) return null
            var v = 0
            repeat(count) {
                val b = (data[bitPos ushr 3].toInt() ushr (7 - (bitPos and 7))) and 1
                v = (v shl 1) or b
                bitPos++
            }
            return v
        }

        val sb = StringBuilder()
        while (bitPos + 4 <= total) {
            val mode = readBits(4) ?: break
            if (mode == 0) break
            when (mode) {
                0b0100 -> {
                    val count = readBits(8) ?: return null
                    val bytes = ByteArray(count) { (readBits(8) ?: return null).toByte() }
                    sb.append(bytes.toString(Charsets.UTF_8))
                }
                0b0010 -> {
                    val alnum = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"
                    var rem = readBits(9) ?: return null
                    while (rem >= 2) {
                        val v = readBits(11) ?: return null
                        sb.append(alnum[v / 45]).append(alnum[v % 45])
                        rem -= 2
                    }
                    if (rem == 1) {
                        val v = readBits(6) ?: return null
                        sb.append(alnum[v])
                    }
                }
                0b0001 -> {
                    var rem = readBits(10) ?: return null
                    while (rem >= 3) {
                        sb.append("%03d".format(readBits(10) ?: return null))
                        rem -= 3
                    }
                    if (rem == 2) sb.append("%02d".format(readBits(7) ?: return null))
                    else if (rem == 1) sb.append("%01d".format(readBits(4) ?: return null))
                }
                else -> return null
            }
        }
        return sb.toString().takeIf { it.isNotEmpty() }
    }

    private fun decodeFormat(grid: BooleanArray, size: Int): Int? {
        var f1 = 0
        fun bAt(x: Int, y: Int) = if (grid[y * size + x]) 1 else 0
        for (i in 0..5) f1 = f1 or (bAt(8, i) shl i)
        f1 = f1 or (bAt(8, 7) shl 6) or (bAt(8, 8) shl 7) or (bAt(7, 8) shl 8)
        for (i in 9..14) f1 = f1 or (bAt(14 - i, 8) shl i)
        var f2 = 0
        for (i in 0..7) f2 = f2 or (bAt(size - 1 - i, 8) shl i)
        for (i in 8..14) f2 = f2 or (bAt(8, size - 15 + i) shl i)

        var bestData = -1
        var bestDist = 4
        for (candidate in 0 until 32) {
            var rem = candidate
            repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
            val expected = ((candidate shl 10) or rem) xor 0x5412
            val d1 = Integer.bitCount(f1 xor expected)
            val d2 = Integer.bitCount(f2 xor expected)
            val d = minOf(d1, d2)
            if (d < bestDist) {
                bestDist = d
                bestData = candidate
            }
        }
        return bestData.takeIf { it >= 0 }
    }

    private fun buildFunctionMask(size: Int, alignCenters: IntArray): BooleanArray {
        val m = BooleanArray(size * size)
        fun markFinder(cx: Int, cy: Int) {
            for (dy in -4..4) for (dx in -4..4) {
                val x = cx + dx; val y = cy + dy
                if (x in 0 until size && y in 0 until size) m[y * size + x] = true
            }
        }
        markFinder(3, 3); markFinder(size - 4, 3); markFinder(3, size - 4)
        for (i in 8 until size - 8) { m[6 * size + i] = true; m[i * size + 6] = true }
        for (cy in alignCenters) for (cx in alignCenters) {
            val overlaps = (cx <= 8 && cy <= 8) || (cx >= size - 9 && cy <= 8) || (cx <= 8 && cy >= size - 9)
            if (overlaps) continue
            for (dy in -2..2) for (dx in -2..2) m[(cy + dy) * size + (cx + dx)] = true
        }
        for (i in 0..8) { if (i != 6) { m[i * size + 8] = true; m[8 * size + i] = true } }
        for (i in 0 until 8) { m[8 * size + (size - 1 - i)] = true; m[(size - 1 - i) * size + 8] = true }
        m[(size - 8) * size + 8] = true
        return m
    }

    private fun isMasked(x: Int, y: Int, mask: Int): Boolean = when (mask) {
        0 -> (x + y) % 2 == 0
        1 -> y % 2 == 0
        2 -> x % 3 == 0
        3 -> (x + y) % 3 == 0
        4 -> (y / 2 + x / 3) % 2 == 0
        5 -> (x * y) % 2 + (x * y) % 3 == 0
        6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
        else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
    }

    private fun binarize(luma: ByteArray, w: Int, h: Int): BooleanArray {
        val block = maxOf(8, minOf(w, h) / 16)
        val bw = (w + block - 1) / block
        val bh = (h + block - 1) / block
        val avgs = IntArray(bw * bh)
        for (by in 0 until bh) {
            val y0 = by * block; val y1 = minOf(h, y0 + block)
            for (bx in 0 until bw) {
                val x0 = bx * block; val x1 = minOf(w, x0 + block)
                var sum = 0; var cnt = 0
                for (y in y0 until y1) {
                    val row = y * w
                    for (x in x0 until x1) { sum += (luma[row + x].toInt() and 0xFF); cnt++ }
                }
                avgs[by * bw + bx] = if (cnt > 0) sum / cnt else 128
            }
        }
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val by = y / block; val row = y * w
            for (x in 0 until w) {
                val bx = x / block
                var thrSum = 0; var c = 0
                for (dy in maxOf(0, by - 1)..minOf(bh - 1, by + 1)) {
                    for (dx in maxOf(0, bx - 1)..minOf(bw - 1, bx + 1)) { thrSum += avgs[dy * bw + dx]; c++ }
                }
                val thr = (thrSum / c) - 8
                out[row + x] = (luma[row + x].toInt() and 0xFF) < thr
            }
        }
        return out
    }

    private fun findFinderCenters(dark: BooleanArray, w: Int, h: Int): List<Center> {
        val found = mutableListOf<Center>()
        val step = maxOf(1, h / 120)
        for (y in 0 until h step step) {
            val counts = IntArray(5)
            var state = 0
            for (x in 0 until w) {
                val isDark = dark[y * w + x]
                if ((state % 2 == 0) == isDark) {
                    counts[state]++
                } else {
                    if (state < 4) {
                        state++
                        counts[state] = 1
                    } else {
                        if (matchesFinderRatio(counts)) {
                            val totalW = counts.sum()
                            val cx = x - counts[4] - counts[3] - counts[2] / 2f
                            if (verifyVerticalFinder(dark, w, h, cx.roundToInt(), y, totalW / 7f)) {
                                mergeCenter(found, cx, y.toFloat(), totalW / 7f)
                            }
                        }
                        counts[0] = counts[2]; counts[1] = counts[3]; counts[2] = counts[4]; counts[3] = 1; counts[4] = 0
                        state = 3
                    }
                }
            }
        }
        return found.sortedByDescending { it.count }.take(6)
    }

    private fun matchesFinderRatio(c: IntArray): Boolean {
        val total = c[0] + c[1] + c[2] + c[3] + c[4]
        if (total < 7) return false
        val m = total / 7f
        val tol = m * 0.55f
        return abs(m - c[0]) <= tol && abs(m - c[1]) <= tol && abs(3f * m - c[2]) <= 3f * tol &&
            abs(m - c[3]) <= tol && abs(m - c[4]) <= tol
    }

    private fun verifyVerticalFinder(dark: BooleanArray, w: Int, h: Int, x: Int, y: Int, modSize: Float): Boolean {
        if (x !in 0 until w || y !in 0 until h) return false
        val maxSpan = (modSize * 5).roundToInt().coerceAtLeast(6)
        var top = y; while (top > 0 && y - top < maxSpan && dark[top * w + x]) top--
        var bot = y; while (bot < h - 1 && bot - y < maxSpan && dark[bot * w + x]) bot++
        return (bot - top) >= modSize * 1.5f
    }

    private fun mergeCenter(list: MutableList<Center>, cx: Float, cy: Float, modSize: Float) {
        val idx = list.indexOfFirst { hypot((it.x - cx).toDouble(), (it.y - cy).toDouble()) < modSize * 4f }
        if (idx >= 0) {
            val prev = list[idx]; val n = prev.count + 1
            list[idx] = Center((prev.x * prev.count + cx) / n, (prev.y * prev.count + cy) / n, (prev.moduleSize * prev.count + modSize) / n, n)
        } else {
            list += Center(cx, cy, modSize, 1)
        }
    }

    private fun orderTriangle(a: Center, b: Center, c: Center): Triple<Center, Center, Center>? {
        val dAb = hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble())
        val dBc = hypot((b.x - c.x).toDouble(), (b.y - c.y).toDouble())
        val dAc = hypot((a.x - c.x).toDouble(), (a.y - c.y).toDouble())
        val (tl, p1, p2) = when {
            dBc >= dAb && dBc >= dAc -> Triple(a, b, c)
            dAc >= dAb && dAc >= dBc -> Triple(b, a, c)
            else -> Triple(c, a, b)
        }
        val cross = (p1.x - tl.x) * (p2.y - tl.y) - (p1.y - tl.y) * (p2.x - tl.x)
        return if (cross < 0) Triple(tl, p2, p1) else Triple(tl, p1, p2)
    }

    private fun sampleGrid(dark: BooleanArray, w: Int, h: Int, size: Int, tl: Center, tr: Center, bl: Center): BooleanArray {
        val span = (size - 7).toFloat()
        val ux = (tr.x - tl.x) / span; val uy = (tr.y - tl.y) / span
        val vx = (bl.x - tl.x) / span; val vy = (bl.y - tl.y) / span
        val grid = BooleanArray(size * size)
        for (my in 0 until size) {
            val dv = my - 3.0f
            for (mx in 0 until size) {
                val du = mx - 3.0f
                val px = (tl.x + du * ux + dv * vx).roundToInt().coerceIn(0, w - 1)
                val py = (tl.y + du * uy + dv * vy).roundToInt().coerceIn(0, h - 1)
                grid[my * size + mx] = dark[py * w + px]
            }
        }
        return grid
    }
}
