package com.houseconsole.core.ha

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Clean-room lighting, WLED DDP/DNRGB framing, tri-state reachability, Fixture Role,
 * Night Min Glow floor, low-luma confidence glow, and silence-frozen 3-band Audio DSP.
 */
object CoreWledAndAudioDsp {

    const val DDP_PORT = 4048
    const val DNRGB_PORT = 21324
    const val MAX_WLED_DISCOVERED_DEVICES = 64

    enum class FixtureRole(val key: String, val label: String) {
        OVERHEAD("overhead", "Overhead"),
        TV_BIAS("tv_bias", "TV Bias"),
        STRIP_ACCENT("strip_accent", "Strip / Accent"),
        PATHWAY("pathway", "Pathway / Night"),
        TASK("task", "Lamp / Task"),
    }

    enum class WledReachability { ONLINE_ON, ONLINE_OFF, OFFLINE_UNREACHABLE }

    enum class WledEffectCategory(val label: String) {
        CALM("Calm"),
        NATURE("Nature"),
        AMBIENT("Ambient"),
        MUSIC_REACTIVE("Music"),
        DYNAMIC("Dynamic"),
    }

    data class DspFrame(
        val intensity: Double,
        val level: Double,
        val bass: Double,
        val mid: Double,
        val treble: Double,
        val beat: Double,
        val ambient: Double,
        val gain: Double,
        val variation: Double,
        val musicalBed: Double,
        val rms: Int,
        val peak: Int,
    )

    private val STROBE_RE = Regex("strobe|police|siren|lightning|blink|flash", RegexOption.IGNORE_CASE)
    private val CALM_RE = Regex("solid|breathe|warm|candle|relax|glow|blending|percent", RegexOption.IGNORE_CASE)
    private val NATURE_RE = Regex("aurora|ocean|pacifica|lake|fire|lava|ember|sunrise|sunset", RegexOption.IGNORE_CASE)
    private val MUSIC_RE = Regex("freq|grav|puddles|juggle|bpm|rocktaves|sound|music|Spectrum", RegexOption.IGNORE_CASE)

    /** Rejects non-canonical literals, loopback (`127/8`), link-local (`169.254/16`), CGNAT (`100.64/10`), and hostnames. */
    fun isStrictPrivateIpv4(address: String): Boolean {
        val clean = address.trim()
        if (clean.isEmpty() || clean.length > 15) return false
        val parts = clean.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { p ->
            if (p.isEmpty() || p.length > 3 || (p.length > 1 && p.startsWith('0')) || !p.all { it in '0'..'9' }) return false
            p.toIntOrNull() ?: return false
        }
        val a = octets[0]
        val b = octets[1]
        if (octets.any { it !in 0..255 }) return false
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }

    /** 10-byte DDP header (`flags=0x41` VER1+PUSH) + raw 24-bit RGB bytes for WLED UDP `:4048`. */
    fun buildDdpPacket(rgbBytes: ByteArray, offset: Int = 0, id: Int = 1): ByteArray {
        val len = rgbBytes.size.coerceAtMost(1440)
        val out = ByteArray(10 + len)
        out[0] = 0x41.toByte()
        out[1] = 0x00
        out[2] = 0x01
        out[3] = (id and 0xFF).toByte()
        out[4] = ((offset ushr 24) and 0xFF).toByte()
        out[5] = ((offset ushr 16) and 0xFF).toByte()
        out[6] = ((offset ushr 8) and 0xFF).toByte()
        out[7] = (offset and 0xFF).toByte()
        out[8] = ((len ushr 8) and 0xFF).toByte()
        out[9] = (len and 0xFF).toByte()
        System.arraycopy(rgbBytes, 0, out, 10, len)
        return out
    }

    /** WLED DNRGB UDP packet (`proto=4`, timeout=2s, big-endian start index + RGB stream) for `:21324`. */
    fun buildDnrgbPacket(rgbBytes: ByteArray, startLedIndex: Int = 0, timeoutSec: Int = 2): ByteArray {
        val len = rgbBytes.size.coerceAtMost(489 * 3)
        val out = ByteArray(4 + len)
        out[0] = 0x04
        out[1] = timeoutSec.coerceIn(1, 255).toByte()
        out[2] = ((startLedIndex ushr 8) and 0xFF).toByte()
        out[3] = (startLedIndex and 0xFF).toByte()
        System.arraycopy(rgbBytes, 0, out, 4, len)
        return out
    }

    fun resolveWledReachability(powerOn: Boolean?, reachable: Boolean): WledReachability = when {
        !reachable -> WledReachability.OFFLINE_UNREACHABLE
        powerOn == true -> WledReachability.ONLINE_ON
        else -> WledReachability.ONLINE_OFF
    }

    fun isGentleWledEffect(effectName: String): Boolean = !STROBE_RE.containsMatchIn(effectName)

    fun categorizeWledEffect(effectName: String): WledEffectCategory = when {
        CALM_RE.containsMatchIn(effectName) -> WledEffectCategory.CALM
        NATURE_RE.containsMatchIn(effectName) -> WledEffectCategory.NATURE
        MUSIC_RE.containsMatchIn(effectName) -> WledEffectCategory.MUSIC_REACTIVE
        STROBE_RE.containsMatchIn(effectName) -> WledEffectCategory.DYNAMIC
        else -> WledEffectCategory.AMBIENT
    }

    fun groupGentleEffects(effects: List<String>): Map<WledEffectCategory, List<String>> =
        effects.distinct()
            .filter(::isGentleWledEffect)
            .groupBy(::categorizeWledEffect)

    fun inferFixtureRole(entityId: String, name: String, labels: Set<String> = emptySet(), explicitRoles: Map<String, String> = emptyMap()): FixtureRole {
        explicitRoles[entityId]?.let { raw ->
            FixtureRole.entries.firstOrNull { it.key == raw }?.let { return it }
        }
        val joined = "$entityId $name ${labels.joinToString(" ")}".lowercase()
        return when {
            "tv" in joined || "bias" in joined || "backlight" in joined || "monitor" in joined -> FixtureRole.TV_BIAS
            "strip" in joined || "wled" in joined || "shelf" in joined || "cabinet" in joined || "accent" in joined -> FixtureRole.STRIP_ACCENT
            "hall" in joined || "stair" in joined || "entry" in joined || "foyer" in joined || "night" in joined || "path" in joined -> FixtureRole.PATHWAY
            "lamp" in joined || "desk" in joined || "bedside" in joined || "sconce" in joined -> FixtureRole.TASK
            else -> FixtureRole.OVERHEAD
        }
    }

    /** Clamps step-down dimming at [minFloorPct] so a 10% hallway nightlight steps to 3% instead of going pitch-black. */
    fun computeNightMinStep(currentPct: Int, deltaPct: Int, minFloorPct: Int = 3): Int {
        val floor = minFloorPct.coerceIn(1, 20)
        val raw = currentPct + deltaPct
        return if (deltaPct < 0 && currentPct > floor && raw < floor) {
            floor
        } else {
            raw.coerceIn(0, 100)
        }
    }

    /**
     * Smoothstep confidence blend between an extracted image swatch and warm 2900K neutral white
     * so dark/B&W album covers never snap to harsh magenta.
     */
    fun lowLumaConfidenceGlow(r: Int, g: Int, b: Int, neutralRgb: Triple<Int, Int, Int> = Triple(240, 198, 148)): Triple<Int, Int, Int> {
        val maxChannel = max(r, max(g, b)).toDouble()
        val t = ((maxChannel - 2.0) / 10.0).coerceIn(0.0, 1.0)
        val conf = t * t * (3.0 - 2.0 * t)
        val nr = (neutralRgb.first + (r - neutralRgb.first) * conf).roundToInt().coerceIn(0, 255)
        val ng = (neutralRgb.second + (g - neutralRgb.second) * conf).roundToInt().coerceIn(0, 255)
        val nb = (neutralRgb.third + (b - neutralRgb.third) * conf).roundToInt().coerceIn(0, 255)
        return Triple(nr, ng, nb)
    }

    /**
     * Clean-room 3-band IIR crossover + silence-frozen asymmetric dB AGC + L-R speech rejection
     * DSP analyzer for 10 ms PCM windows (mono or interleaved stereo 16-bit).
     */
    class MusicReactiveAudioDsp(
        sampleRateHz: Int = 48000,
        private val frameSamples: Int = 480,
    ) {
        private val safeRate = sampleRateHz.coerceAtLeast(8000)
        private val dt = frameSamples.toDouble() / safeRate
        private val subCoeff = 1.0 - exp(-2.0 * PI * 22.0 / safeRate)
        private val lowCoeff = 1.0 - exp(-2.0 * PI * 115.0 / safeRate)
        private val highCoeff = 1.0 - exp(-2.0 * PI * 2000.0 / safeRate)

        private var dcL = 0.0; private var low1L = 0.0; private var low2L = 0.0; private var midL = 0.0
        private var dcR = 0.0; private var low1R = 0.0; private var low2R = 0.0; private var midR = 0.0

        var reference: Double = 0.0
            private set
        var gainDb: Double = 0.0
            private set
        private var fast = 0.0
        private var background = 0.0
        private var lowFast = 0.0
        private var lowBackground = 0.0
        private var highBed = 0.0
        private var stereo = 0.0
        private var musicalBed = 0.0
        private var cooldown = 0.0
        private var hit = 0.0
        private var hitHold = 0.0
        private var armed = true

        private var intensity = 0.0
        private var level = 0.0
        private var bass = 0.0
        private var mid = 0.0
        private var treble = 0.0
        private var ambient = 0.0
        private var windowEnergy = 0.0
        private var windowRise = 0.0
        private var windowCount = 0
        private var priorRms = 0
        private var variation = 0.0

        private fun unit(x: Double) = x.coerceIn(0.0, 1.0)
        private fun follow(v: Double, target: Double, sec: Double) = target + (v - target) * exp(-dt / sec.coerceAtLeast(0.001))
        private fun envelope(v: Double, target: Double, atk: Double, rel: Double) = follow(v, target, if (target > v) atk else rel)
        private fun display(rms: Double, scale: Double) = 1.0 - exp(-8.0 * rms * scale)

        fun analyzeStereo(pcmInterleaved: ShortArray, sensitivityPct: Int = 100, smoothingMs: Int = 80): DspFrame {
            if (pcmInterleaved.size < 2) return DspFrame(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0, 0)
            var total = 0.0; var bassSum = 0.0; var midSum = 0.0; var trebleSum = 0.0; var sideEnergy = 0.0; var peak = 0.0
            val pairs = pcmInterleaved.size / 2
            for (i in 0 until pairs * 2 step 2) {
                var l = pcmInterleaved[i] / 32768.0
                var r = pcmInterleaved[i + 1] / 32768.0
                dcL += subCoeff * (l - dcL); l -= dcL
                dcR += subCoeff * (r - dcR); r -= dcR
                low1L += lowCoeff * (l - low1L); low2L += lowCoeff * (low1L - low2L); midL += highCoeff * (l - midL)
                low1R += lowCoeff * (r - low1R); low2R += lowCoeff * (low1R - low2R); midR += highCoeff * (r - midR)
                val ml = midL - low1L; val hl = l - midL
                val mr = midR - low1R; val hr = r - midR
                total += l * l + r * r
                bassSum += low2L * low2L + low2R * low2R
                midSum += ml * ml + mr * mr
                trebleSum += hl * hl + hr * hr
                sideEnergy += (l - r) * (l - r)
                peak = max(peak, max(abs(l), abs(r)))
            }
            val nSamples = pairs * 2.0
            val raw = sqrt(total / nSamples)

            // Freeze AGC reference & gain during silence so quiet breaks never amplify white noise!
            if (raw > 0.003) {
                reference = if (reference == 0.0) raw else follow(reference, raw, if (raw > reference) 0.65 else 2.8)
                val wantedDb = (20.0 * log10(0.085 / reference.coerceAtLeast(1e-6))).coerceIn(-20.0, 12.0)
                gainDb = follow(gainDb, wantedDb, if (wantedDb < gainDb) 0.7 else 3.0)
            }
            val gain = 10.0.pow(gainDb / 20.0)
            val rms = raw * gain
            val low = sqrt(bassSum / nSamples) * gain
            val midVal = sqrt(midSum / nSamples) * gain
            val high = sqrt(trebleSum / nSamples) * gain
            val scale = (sensitivityPct.coerceIn(25, 300)) / 100.0
            val gate = unit((rms - 0.0015) / 0.006)
            val full = display(rms, scale) * gate

            fast = follow(fast, rms, 0.022)
            lowFast = follow(lowFast, low, 0.028)
            val novelty = max((fast - background) / (0.025 + background), (lowFast - lowBackground) / (0.018 + lowBackground))

            windowEnergy += rms * rms
            if (rms > 0.013) windowRise = max(windowRise, novelty)
            if (++windowCount >= 25) {
                val wRms = (1000.0 * unit(sqrt(windowEnergy / windowCount))).roundToInt()
                val wAcc = (100.0 * unit(windowRise)).roundToInt()
                val jump = abs(wRms - priorRms) / max(20.0, max(wRms, priorRms).toDouble())
                val activity = if (wRms < 4) 0.0 else unit(0.75 * jump + 0.45 * wAcc / 100.0)
                variation += (activity - variation) * (if (activity > variation) 0.12 else 0.05)
                priorRms = wRms; windowCount = 0; windowEnergy = 0.0; windowRise = 0.0
            }
            background = follow(background, fast, 0.16)
            lowBackground = follow(lowBackground, lowFast, 0.20)
            val trebleRise = (high - highBed) / (0.012 + highBed)
            highBed = follow(highBed, high, 0.12)

            // Centered dialogue rejection: mono midrange speech lacks L-R width and deep bass weight.
            stereo = follow(stereo, unit(sqrt(sideEnergy / (2.0 * total + 1e-8))), 0.07)
            val energy = max(0.012, rms)
            val depth = unit((low / energy - 0.40) * 3.6)
            val air = unit((high / energy - 0.32) * 3.0)
            val width = unit((stereo - 0.07) * 3.0)
            val bassWeight = unit((low / energy - 0.32) * 4.5)
            val texture = max(width, max(depth, air * 0.55))
            musicalBed = envelope(musicalBed, texture * gate, 0.065, 0.23)
            val presence = max(musicalBed, bassWeight * gate)
            val rise = max(novelty, trebleRise * 0.45)
            val evidence = max(presence, max(air, width))

            cooldown -= dt
            if (rise < 0.075) armed = true
            if (armed && cooldown <= 0.0 && rms > 0.013 && rise > 0.15 && evidence > 0.15) {
                hitHold = 0.045; cooldown = 0.135; armed = false; hit = 0.0
            }
            if (hitHold > 0.0) {
                hit = max(hit, unit((0.42 + 0.8 * rise) * scale) * gate * evidence)
                hitHold -= dt
            } else {
                hit = follow(hit, 0.0, 0.065)
            }

            val motion = unit(novelty * 2.4) * gate * presence
            val accent = max(hit, motion)
            val bed = full * musicalBed
            val fade = smoothingMs.coerceIn(0, 500) * 0.001
            val soften = fade * 0.10
            level = envelope(level, unit(0.75 * bed + 0.65 * accent), 0.020 + soften, 0.115 + fade)
            intensity = envelope(intensity, unit(0.30 * bed + 0.97 * accent), 0.016 + soften, 0.075 + fade)
            val bandGain = gate * (0.90 * musicalBed + 1.65 * accent)
            bass = envelope(bass, unit(bandGain * display(low, scale)), 0.018 + soften, 0.13 + fade)
            mid = envelope(mid, unit(bandGain * display(midVal, scale)), 0.022 + soften, 0.115 + fade)
            treble = envelope(treble, unit(bandGain * display(high, scale)), 0.015 + soften, 0.085 + fade)
            ambient = envelope(ambient, level, 0.12, 0.20)
            return DspFrame(
                intensity = intensity, level = level, bass = bass, mid = mid, treble = treble,
                beat = hit, ambient = ambient, gain = gain, variation = variation, musicalBed = musicalBed,
                rms = (255.0 * unit(rms * 4.0)).roundToInt(),
                peak = (255.0 * unit(peak * gain)).roundToInt(),
            )
        }
    }
}
