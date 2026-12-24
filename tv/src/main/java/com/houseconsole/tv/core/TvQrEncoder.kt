package com.houseconsole.tv.core

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code generator (Byte mode, Error Correction Level L, Versions 1–6)
 * for scannable phone-to-TV pairing QR codes with zero external library dependencies.
 */
object TvQrEncoder {
    data class QrMatrix(val size: Int, val modules: BooleanArray) {
        fun get(x: Int, y: Int): Boolean = modules[y * size + x]
    }

    private data class VersionSpec(
        val version: Int,
        val totalCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val numBlocks: Int,
        val alignmentCenters: IntArray,
    ) {
        val dataCodewords: Int get() = totalCodewords - ecCodewordsPerBlock * numBlocks
        val maxBytes: Int get() = dataCodewords - 2 // 4-bit mode + 8-bit count + 4-bit terminator = 16 bits
    }

    // Error Correction Level L tables (ISO/IEC 18004 Table 9 & Annex E)
    private val SPECS = listOf(
        VersionSpec(1, 26, 7, 1, intArrayOf()),
        VersionSpec(2, 44, 10, 1, intArrayOf(6, 18)),
        VersionSpec(3, 70, 15, 1, intArrayOf(6, 22)),
        VersionSpec(4, 100, 20, 1, intArrayOf(6, 26)),
        VersionSpec(5, 134, 26, 1, intArrayOf(6, 30)),
        VersionSpec(6, 172, 18, 2, intArrayOf(6, 34)),
    )

    // GF(256) log/exp tables for primitive polynomial 0x11D
    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var v = 1
        for (i in 0 until 255) {
            GF_EXP[i] = v
            GF_LOG[v] = i
            v = v shl 1
            if (v >= 256) v = v xor 0x11D
        }
        for (i in 255 until 512) GF_EXP[i] = GF_EXP[i - 255]
    }

    fun encode(text: String): QrMatrix {
        val payload = text.toByteArray(Charsets.UTF_8)
        val spec = SPECS.firstOrNull { payload.size <= it.maxBytes }
            ?: throw IllegalArgumentException("QR payload too long (${payload.size} bytes, max ${SPECS.last().maxBytes})")

        val codewords = buildCodewords(payload, spec)
        val size = 17 + spec.version * 4
        val grid = BooleanArray(size * size)
        val isFunction = BooleanArray(size * size)

        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                grid[y * size + x] = dark
                isFunction[y * size + x] = true
            }
        }

        // Finder patterns + separators
        fun drawFinder(cx: Int, cy: Int) {
            for (dy in -4..4) {
                for (dx in -4..4) {
                    val x = cx + dx
                    val y = cy + dy
                    if (x !in 0 until size || y !in 0 until size) continue
                    val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    setFunc(x, y, dist != 2 && dist != 4)
                }
            }
        }
        drawFinder(3, 3)
        drawFinder(size - 4, 3)
        drawFinder(3, size - 4)

        // Timing patterns
        for (i in 8 until size - 8) {
            val dark = (i % 2 == 0)
            setFunc(i, 6, dark)
            setFunc(6, i, dark)
        }

        // Alignment patterns
        val centers = spec.alignmentCenters
        for (cy in centers) {
            for (cx in centers) {
                val overlapsFinder =
                    (cx <= 8 && cy <= 8) ||
                        (cx >= size - 9 && cy <= 8) ||
                        (cx <= 8 && cy >= size - 9)
                if (overlapsFinder) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                        setFunc(cx + dx, cy + dy, dist != 1)
                    }
                }
            }
        }

        // Reserve format info strips + dark module
        for (i in 0..8) {
            if (i != 6) {
                setFunc(8, i, false)
                setFunc(i, 8, false)
            }
        }
        for (i in 0 until 8) {
            setFunc(size - 1 - i, 8, false)
            setFunc(8, size - 1 - i, false)
        }
        setFunc(8, size - 8, true) // Dark module

        // Place data bits in zigzag column pairs
        var bitIdx = 0
        val totalBits = codewords.size * 8
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col-- // Skip vertical timing column
            for (step in 0 until size) {
                val row = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val x = col - dx
                    val idx = row * size + x
                    if (!isFunction[idx]) {
                        val bit = if (bitIdx < totalBits) {
                            ((codewords[bitIdx ushr 3].toInt() ushr (7 - (bitIdx and 7))) and 1) != 0
                        } else {
                            false
                        }
                        grid[idx] = bit
                        bitIdx++
                    }
                }
            }
            col -= 2
            upward = !upward
        }

        // Choose the lowest-penalty mask (0..7)
        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestGrid = grid
        for (mask in 0..7) {
            val cand = grid.copyOf()
            applyMask(cand, isFunction, size, mask)
            writeFormatBits(cand, size, mask)
            val p = penaltyScore(cand, size)
            if (p < bestPenalty) {
                bestPenalty = p
                bestMask = mask
                bestGrid = cand
            }
        }
        // Keep bestMask referenced cleanly
        check(bestMask in 0..7)
        return QrMatrix(size, bestGrid)
    }

    private fun buildCodewords(payload: ByteArray, spec: VersionSpec): ByteArray {
        val bits = ArrayList<Boolean>(spec.dataCodewords * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add(((value ushr i) and 1) != 0)
        }
        pushBits(0b0100, 4) // Byte mode indicator
        pushBits(payload.size, 8) // Byte count (8 bits for versions 1–9)
        for (b in payload) pushBits(b.toInt() and 0xFF, 8)
        val capacityBits = spec.dataCodewords * 8
        val term = minOf(4, capacityBits - bits.size)
        pushBits(0, term)
        while (bits.size % 8 != 0) bits.add(false)

        val data = ByteArray(spec.dataCodewords)
        var bytePos = 0
        var i = 0
        while (i < bits.size) {
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or (if (bits[i + b]) 1 else 0)
            data[bytePos++] = v.toByte()
            i += 8
        }
        var padIdx = 0
        while (bytePos < data.size) {
            data[bytePos++] = if (padIdx++ % 2 == 0) 0xEC.toByte() else 0x11.toByte()
        }

        // Split into RS blocks and interleave (for versions 1-6 Level L, all blocks have equal length)
        val blocks = spec.numBlocks
        val blockLen = spec.dataCodewords / blocks
        val ecLen = spec.ecCodewordsPerBlock
        val dataBlocks = Array(blocks) { b -> data.copyOfRange(b * blockLen, (b + 1) * blockLen) }
        val ecBlocks = Array(blocks) { b -> rsCompute(dataBlocks[b], ecLen) }

        val out = ByteArray(spec.totalCodewords)
        var pos = 0
        for (k in 0 until blockLen) {
            for (b in 0 until blocks) out[pos++] = dataBlocks[b][k]
        }
        for (k in 0 until ecLen) {
            for (b in 0 until blocks) out[pos++] = ecBlocks[b][k]
        }
        return out
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    private fun rsGeneratorPoly(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsCompute(data: ByteArray, ecLen: Int): ByteArray {
        val gen = rsGeneratorPoly(ecLen)
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecLen) {
                    rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    private fun applyMask(grid: BooleanArray, isFunction: BooleanArray, size: Int, mask: Int) {
        for (y in 0 until size) {
            for (x in 0 until size) {
                val idx = y * size + x
                if (isFunction[idx]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> (y / 2 + x / 3) % 2 == 0
                    5 -> (x * y) % 2 + (x * y) % 3 == 0
                    6 -> ((x * y) % 2 + (x * y) % 3) % 2 == 0
                    else -> ((x + y) % 2 + (x * y) % 3) % 2 == 0
                }
                if (invert) grid[idx] = !grid[idx]
            }
        }
    }

    private fun writeFormatBits(grid: BooleanArray, size: Int, mask: Int) {
        // Error correction Level L format indicator = 01
        val data = (0b01 shl 3) or mask
        var rem = data
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        val bits = ((data shl 10) or rem) xor 0x5412

        fun bit(i: Int): Boolean = ((bits ushr i) and 1) != 0
        for (i in 0..5) grid[i * size + 8] = bit(i)
        grid[7 * size + 8] = bit(6)
        grid[8 * size + 8] = bit(7)
        grid[8 * size + 7] = bit(8)
        for (i in 9..14) grid[8 * size + (14 - i)] = bit(i)

        for (i in 0..7) grid[8 * size + (size - 1 - i)] = bit(i)
        for (i in 8..14) grid[(size - 15 + i) * size + 8] = bit(i)
    }

    private fun penaltyScore(grid: BooleanArray, size: Int): Int {
        var score = 0
        // Horizontal & vertical runs
        for (y in 0 until size) {
            var runColor = grid[y * size]
            var runLen = 1
            for (x in 1 until size) {
                val c = grid[y * size + x]
                if (c == runColor) {
                    runLen++
                    if (runLen == 5) score += 3 else if (runLen > 5) score += 1
                } else {
                    runColor = c
                    runLen = 1
                }
            }
        }
        for (x in 0 until size) {
            var runColor = grid[x]
            var runLen = 1
            for (y in 1 until size) {
                val c = grid[y * size + x]
                if (c == runColor) {
                    runLen++
                    if (runLen == 5) score += 3 else if (runLen > 5) score += 1
                } else {
                    runColor = c
                    runLen = 1
                }
            }
        }
        // 2x2 uniform blocks
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val c = grid[y * size + x]
                if (c == grid[y * size + x + 1] && c == grid[(y + 1) * size + x] && c == grid[(y + 1) * size + x + 1]) {
                    score += 3
                }
            }
        }
        return score
    }
}
