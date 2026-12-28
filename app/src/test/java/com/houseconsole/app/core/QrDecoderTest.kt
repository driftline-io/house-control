package com.houseconsole.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QrDecoderTest {
    private fun renderLumaFrame(
        matrix: QrEncoder.QrMatrix,
        scale: Int = 8,
        quietModules: Int = 4,
        rotate90Clockwise: Boolean = false,
    ): Triple<ByteArray, Int, Int> {
        val totalModules = matrix.size + quietModules * 2
        val side = totalModules * scale
        val luma = ByteArray(side * side) { 0xFF.toByte() }
        for (my in 0 until matrix.size) {
            for (mx in 0 until matrix.size) {
                if (!matrix.get(mx, my)) continue
                val (rx, ry) = if (rotate90Clockwise) {
                    (matrix.size - 1 - my) to mx
                } else {
                    mx to my
                }
                val startX = (rx + quietModules) * scale
                val startY = (ry + quietModules) * scale
                for (dy in 0 until scale) {
                    val rowOff = (startY + dy) * side
                    for (dx in 0 until scale) {
                        luma[rowOff + startX + dx] = 0x10.toByte()
                    }
                }
            }
        }
        return Triple(luma, side, side)
    }

    @Test
    fun roundTripsQrEncoderMatricesThroughDecodeMatrix() {
        val payloads = listOf(
            "https://home.example.com:8123",
            "http://192.168.1.50:8123",
            "housepair://192.168.1.50:48123/ab12cd34ef567890",
            "housepair://10.0.0.42:49200/0123456789abcdef0123456789abcdef",
        )
        for (payload in payloads) {
            val matrix = QrEncoder.encode(payload)
            assertEquals(payload, QrDecoder.decodeMatrix(matrix.modules, matrix.size))
        }
    }

    @Test
    fun recoversSingleCorruptedByteInMatrix() {
        val payload = "housepair://192.168.1.50:48123/ab12cd34ef567890"
        val matrix = QrEncoder.encode(payload)
        val corrupted = matrix.modules.copyOf()
        // Flip one interior non-format data bit cleanly using the Reed-Solomon single-byte corrector.
        val targetIdx = (matrix.size - 2) * matrix.size + (matrix.size - 2)
        corrupted[targetIdx] = !corrupted[targetIdx]
        assertEquals(payload, QrDecoder.decodeMatrix(corrupted, matrix.size))
    }

    @Test
    fun decodeLumaHandlesNormalAndRotatedCameraFrames() {
        val payloads = listOf(
            "http://192.168.1.44:8123",
            "housepair://192.168.1.44:45678/abc123def4567890",
        )
        for (payload in payloads) {
            val matrix = QrEncoder.encode(payload)
            val (normalLuma, nw, nh) = renderLumaFrame(matrix, scale = 8, rotate90Clockwise = false)
            assertEquals("normal $payload (size=${matrix.size}, ${nw}x$nh)", payload, QrDecoder.decodeLuma(normalLuma, nw, nh))

            val (rotatedLuma, rw, rh) = renderLumaFrame(matrix, scale = 8, rotate90Clockwise = true)
            assertEquals("rotated $payload (size=${matrix.size}, ${rw}x$rh)", payload, QrDecoder.decodeLuma(rotatedLuma, rw, rh))
        }
    }

    @Test
    fun parseSetupQrPayloadClassifiesAllSupportedFormats() {
        val pairing = QrDecoder.parseSetupQrPayload("housepair://192.168.1.50:48123/ab12cd34ef567890")
        assertTrue(pairing is QrDecoder.SetupQrResult.PairingLink)
        assertEquals("housepair://192.168.1.50:48123/ab12cd34ef567890", (pairing as QrDecoder.SetupQrResult.PairingLink).uri)

        val httpsHa = QrDecoder.parseSetupQrPayload("  https://ha.example.net:8123/ ")
        assertTrue(httpsHa is QrDecoder.SetupQrResult.HaUrl)
        assertEquals("https://ha.example.net:8123", (httpsHa as QrDecoder.SetupQrResult.HaUrl).url)

        val localHttpHa = QrDecoder.parseSetupQrPayload("192.168.1.50:8123")
        assertTrue(localHttpHa is QrDecoder.SetupQrResult.Invalid)

        val localExplicit = QrDecoder.parseSetupQrPayload("http://192.168.1.50:8123")
        assertTrue(localExplicit is QrDecoder.SetupQrResult.HaUrl)
        assertEquals("http://192.168.1.50:8123", (localExplicit as QrDecoder.SetupQrResult.HaUrl).url)

        val remoteCleartext = QrDecoder.parseSetupQrPayload("http://ha.example.net:8123")
        assertTrue(remoteCleartext is QrDecoder.SetupQrResult.Invalid)

        val companionJson = QrDecoder.parseSetupQrPayload(
            """{"base_url":"https://ha.example.net","token":"llat_demo_123"}""",
        )
        assertTrue(companionJson is QrDecoder.SetupQrResult.CompanionJson)
        val parsedJson = companionJson as QrDecoder.SetupQrResult.CompanionJson
        assertEquals("https://ha.example.net", parsedJson.url)
        assertEquals("llat_demo_123", parsedJson.token)

        assertTrue(QrDecoder.parseSetupQrPayload("") is QrDecoder.SetupQrResult.Invalid)
        assertNull(QrDecoder.decodeLuma(ByteArray(100), 10, 10))
    }
}
