package com.houseconsole.app.ui

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Astronomical projection engine + anti-clumping, anti-overlap rotating star label scheduler
 * for the Live Night Sky ambient screensaver.
 *
 * Pure Kotlin (no Android UI dependencies) so all orbital math, sidereal projections,
 * spatial spread, and collision avoidance are directly unit-testable.
 */
object NightSkyEngine {

    data class CatalogStar(
        val name: String,
        val constellation: String,
        val raHours: Double,
        val decDeg: Double,
        val mag: Float,
        val tintArgb: Long,
    )

    data class SphereDot(
        val raHours: Double,
        val decDeg: Double,
        val mag: Float,
    )

    data class GalacticPatch(
        val raHours: Double,
        val decDeg: Double,
        val intensity: Float,
    )

    data class HorizontalPos(
        val altDeg: Double,
        val azDeg: Double,
    )

    data class SkyPoint(
        val x: Float,
        val y: Float,
    )

    data class SkyRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top

        fun intersects(other: SkyRect, pad: Float = 0f): Boolean =
            left - pad < other.right && right + pad > other.left &&
                top - pad < other.bottom && bottom + pad > other.top

        fun containsPoint(x: Float, y: Float, pad: Float = 0f): Boolean =
            x >= left - pad && x <= right + pad && y >= top - pad && y <= bottom + pad

        fun insideBounds(w: Float, h: Float, margin: Float = 0f): Boolean =
            left >= margin && top >= margin && right <= w - margin && bottom <= h - margin
    }

    data class ProjectedBody(
        val id: String,
        val name: String,
        val subtitle: String,
        val x: Float,
        val y: Float,
        val altDeg: Double,
        val azDeg: Double,
        val mag: Float,
        val tintArgb: Long,
        val isPlanet: Boolean = false,
        val isMoon: Boolean = false,
    )

    data class PlanetEphemeris(
        val name: String,
        val raHours: Double,
        val decDeg: Double,
        val mag: Float,
        val tintArgb: Long,
    )

    data class MoonEphemeris(
        val raHours: Double,
        val decDeg: Double,
        val phase: Double, // 0 = new, 0.5 = full
        val phaseName: String,
    )

    // Spectral tint palette
    private const val BLUE_WHITE = 0xFFCAE4FFL
    private const val ICE_BLUE = 0xFFD5E9FFL
    private const val PURE_WHITE = 0xFFF3F6FFL
    private const val CREAM_WHITE = 0xFFFFF7E6L
    private const val WARM_YELLOW = 0xFFFFEAB8L
    private const val GOLD_ORANGE = 0xFFFFCA8AL
    private const val RED_GIANT = 0xFFFFA97AL

    /**
     * Brightest ~86 named stars across both Southern and Northern hemispheres (J2000.0 RA/Dec).
     */
    val BRIGHT_STARS: List<CatalogStar> = listOf(
        // Canis Major & Minor
        CatalogStar("Sirius", "Canis Major", 6.7525, -16.7161, -1.46f, BLUE_WHITE),
        CatalogStar("Adhara", "Canis Major", 6.9771, -28.9721, 1.50f, BLUE_WHITE),
        CatalogStar("Wezen", "Canis Major", 7.1399, -26.3932, 1.83f, CREAM_WHITE),
        CatalogStar("Mirzam", "Canis Major", 6.3783, -17.9559, 1.98f, BLUE_WHITE),
        CatalogStar("Aludra", "Canis Major", 7.4016, -29.3031, 2.45f, BLUE_WHITE),
        CatalogStar("Procyon", "Canis Minor", 7.6550, 5.2250, 0.34f, CREAM_WHITE),
        CatalogStar("Gomeisa", "Canis Minor", 7.4525, 8.2893, 2.89f, ICE_BLUE),

        // Carina, Vela & Puppis (Southern Argo / False Cross)
        CatalogStar("Canopus", "Carina", 6.3992, -52.6957, -0.74f, CREAM_WHITE),
        CatalogStar("Miaplacidus", "Carina", 9.2200, -69.7172, 1.67f, ICE_BLUE),
        CatalogStar("Avior", "Carina", 8.3752, -59.5095, 1.86f, GOLD_ORANGE),
        CatalogStar("Aspidiske", "Carina", 9.2848, -59.2752, 2.21f, PURE_WHITE),
        CatalogStar("Regor", "Vela", 8.1589, -47.3366, 1.75f, BLUE_WHITE),
        CatalogStar("Alsephina", "Vela", 8.7451, -54.7088, 1.93f, PURE_WHITE),
        CatalogStar("Suhail", "Vela", 9.1333, -43.4326, 2.23f, GOLD_ORANGE),
        CatalogStar("Markeb", "Vela", 9.3684, -55.0107, 2.47f, BLUE_WHITE),
        CatalogStar("Naos", "Puppis", 8.0598, -40.0031, 2.21f, BLUE_WHITE),

        // Crux (Southern Cross) & Centaurus
        CatalogStar("Acrux", "Crux", 12.4433, -63.0991, 0.77f, BLUE_WHITE),
        CatalogStar("Mimosa", "Crux", 12.7953, -59.6888, 1.25f, BLUE_WHITE),
        CatalogStar("Gacrux", "Crux", 12.5194, -57.1132, 1.63f, RED_GIANT),
        CatalogStar("Imai", "Crux", 12.2524, -58.7489, 2.79f, BLUE_WHITE),
        CatalogStar("Rigil Kentaurus", "Centaurus", 14.6601, -60.8340, -0.27f, WARM_YELLOW),
        CatalogStar("Hadar", "Centaurus", 14.0637, -60.3730, 0.61f, BLUE_WHITE),
        CatalogStar("Menkent", "Centaurus", 14.1114, -36.3700, 2.06f, GOLD_ORANGE),
        CatalogStar("Muhlifain", "Centaurus", 12.6919, -48.9599, 2.17f, PURE_WHITE),

        // Orion
        CatalogStar("Rigel", "Orion", 5.2423, -8.2016, 0.13f, BLUE_WHITE),
        CatalogStar("Betelgeuse", "Orion", 5.9195, 7.4071, 0.50f, RED_GIANT),
        CatalogStar("Bellatrix", "Orion", 5.4189, 6.3497, 1.64f, BLUE_WHITE),
        CatalogStar("Alnilam", "Orion", 5.6036, -1.2019, 1.69f, BLUE_WHITE),
        CatalogStar("Alnitak", "Orion", 5.6793, -1.9426, 1.77f, BLUE_WHITE),
        CatalogStar("Saiph", "Orion", 5.7959, -9.6696, 2.09f, BLUE_WHITE),
        CatalogStar("Mintaka", "Orion", 5.5334, -0.2991, 2.23f, BLUE_WHITE),

        // Taurus, Gemini, Auriga
        CatalogStar("Aldebaran", "Taurus", 4.5987, 16.5093, 0.86f, GOLD_ORANGE),
        CatalogStar("Elnath", "Taurus", 5.4382, 28.6074, 1.65f, ICE_BLUE),
        CatalogStar("Alcyone", "Taurus", 3.7914, 24.1051, 2.87f, BLUE_WHITE),
        CatalogStar("Pollux", "Gemini", 7.7553, 28.0262, 1.14f, GOLD_ORANGE),
        CatalogStar("Castor", "Gemini", 7.5767, 31.8883, 1.58f, PURE_WHITE),
        CatalogStar("Alhena", "Gemini", 6.6285, 16.3993, 1.93f, PURE_WHITE),
        CatalogStar("Capella", "Auriga", 5.2782, 45.9980, 0.08f, WARM_YELLOW),
        CatalogStar("Menkalinan", "Auriga", 5.9921, 44.9474, 1.90f, PURE_WHITE),

        // Scorpius & Sagittarius
        CatalogStar("Antares", "Scorpius", 16.4901, -26.4320, 0.96f, RED_GIANT),
        CatalogStar("Shaula", "Scorpius", 17.5601, -37.1038, 1.62f, BLUE_WHITE),
        CatalogStar("Sargas", "Scorpius", 17.6219, -42.9978, 1.86f, CREAM_WHITE),
        CatalogStar("Dschubba", "Scorpius", 16.0056, -22.6217, 2.29f, BLUE_WHITE),
        CatalogStar("Larawag", "Scorpius", 16.8361, -34.2932, 2.29f, GOLD_ORANGE),
        CatalogStar("Graffias", "Scorpius", 16.0906, -19.8055, 2.62f, BLUE_WHITE),
        CatalogStar("Lesath", "Scorpius", 17.5127, -37.2958, 2.70f, BLUE_WHITE),
        CatalogStar("Kaus Australis", "Sagittarius", 18.4029, -34.3846, 1.79f, ICE_BLUE),
        CatalogStar("Nunki", "Sagittarius", 18.9211, -26.2967, 2.05f, BLUE_WHITE),
        CatalogStar("Ascella", "Sagittarius", 19.0435, -29.8801, 2.60f, PURE_WHITE),
        CatalogStar("Kaus Media", "Sagittarius", 18.3499, -29.8281, 2.72f, GOLD_ORANGE),
        CatalogStar("Kaus Borealis", "Sagittarius", 18.4660, -25.4217, 2.82f, GOLD_ORANGE),

        // Southern Bright Solo Stars (Eridanus, Piscis Austrinus, Grus, Pavo, Triangulum Australe, Phoenix, Cetus)
        CatalogStar("Achernar", "Eridanus", 1.6286, -57.2368, 0.46f, BLUE_WHITE),
        CatalogStar("Cursa", "Eridanus", 5.1308, -5.0864, 2.79f, PURE_WHITE),
        CatalogStar("Fomalhaut", "Piscis Austrinus", 22.9608, -29.6222, 1.16f, PURE_WHITE),
        CatalogStar("Alnair", "Grus", 22.1372, -46.9610, 1.74f, BLUE_WHITE),
        CatalogStar("Tiaki", "Grus", 22.7112, -46.8846, 2.11f, RED_GIANT),
        CatalogStar("Peacock", "Pavo", 20.4275, -56.7351, 1.94f, BLUE_WHITE),
        CatalogStar("Atria", "Triangulum Australe", 16.8111, -69.0277, 1.91f, GOLD_ORANGE),
        CatalogStar("Ankaa", "Phoenix", 0.4381, -42.3060, 2.40f, GOLD_ORANGE),
        CatalogStar("Diphda", "Cetus", 0.7265, -17.9866, 2.04f, GOLD_ORANGE),
        CatalogStar("Menkar", "Cetus", 3.0380, 4.0897, 2.54f, RED_GIANT),
        CatalogStar("Alphard", "Hydra", 9.4598, -8.6586, 1.99f, GOLD_ORANGE),

        // Leo, Virgo, Boötes, Ophiuchus
        CatalogStar("Arcturus", "Boötes", 14.2610, 19.1824, -0.05f, GOLD_ORANGE),
        CatalogStar("Spica", "Virgo", 13.4199, -11.1613, 0.97f, BLUE_WHITE),
        CatalogStar("Regulus", "Leo", 10.1395, 11.9672, 1.35f, BLUE_WHITE),
        CatalogStar("Denebola", "Leo", 11.8177, 14.5721, 2.14f, PURE_WHITE),
        CatalogStar("Algieba", "Leo", 10.3329, 19.8415, 2.01f, GOLD_ORANGE),
        CatalogStar("Rasalhague", "Ophiuchus", 17.5822, 12.5600, 2.08f, PURE_WHITE),
        CatalogStar("Hamal", "Aries", 2.1196, 23.4624, 2.01f, GOLD_ORANGE),

        // Summer Triangle (Lyra, Aquila, Cygnus)
        CatalogStar("Vega", "Lyra", 18.6156, 38.7837, 0.03f, ICE_BLUE),
        CatalogStar("Altair", "Aquila", 19.8464, 8.8683, 0.76f, PURE_WHITE),
        CatalogStar("Deneb", "Cygnus", 20.6905, 45.2803, 1.25f, ICE_BLUE),
        CatalogStar("Sadr", "Cygnus", 20.3705, 40.2567, 2.23f, CREAM_WHITE),
        CatalogStar("Gienah", "Cygnus", 20.7702, 33.9703, 2.48f, GOLD_ORANGE),
        CatalogStar("Albireo", "Cygnus", 19.5120, 27.9597, 3.05f, WARM_YELLOW),

        // Pegasus, Andromeda, Perseus, Cassiopeia
        CatalogStar("Alpheratz", "Andromeda", 0.1398, 29.0904, 2.07f, ICE_BLUE),
        CatalogStar("Mirach", "Andromeda", 1.1622, 35.6206, 2.07f, RED_GIANT),
        CatalogStar("Almach", "Andromeda", 2.0650, 42.3297, 2.10f, GOLD_ORANGE),
        CatalogStar("Markab", "Pegasus", 23.0793, 15.2053, 2.49f, ICE_BLUE),
        CatalogStar("Scheat", "Pegasus", 23.0629, 28.0828, 2.44f, RED_GIANT),
        CatalogStar("Enif", "Pegasus", 21.7364, 9.8750, 2.38f, GOLD_ORANGE),
        CatalogStar("Mirfak", "Perseus", 3.4054, 49.8612, 1.79f, CREAM_WHITE),
        CatalogStar("Algol", "Perseus", 3.1361, 40.9556, 2.12f, BLUE_WHITE),
        CatalogStar("Schedar", "Cassiopeia", 0.6751, 56.5373, 2.24f, GOLD_ORANGE),
        CatalogStar("Caph", "Cassiopeia", 0.1529, 59.1498, 2.28f, CREAM_WHITE),
        CatalogStar("Tsih", "Cassiopeia", 0.9451, 60.7167, 2.15f, BLUE_WHITE),

        // Ursa Major & Minor
        CatalogStar("Polaris", "Ursa Minor", 2.5303, 89.2641, 1.98f, CREAM_WHITE),
        CatalogStar("Kochab", "Ursa Minor", 14.8451, 74.1555, 2.07f, GOLD_ORANGE),
        CatalogStar("Alioth", "Ursa Major", 12.9005, 55.9598, 1.76f, PURE_WHITE),
        CatalogStar("Dubhe", "Ursa Major", 11.0621, 61.7510, 1.79f, GOLD_ORANGE),
        CatalogStar("Alkaid", "Ursa Major", 13.7923, 49.3133, 1.85f, BLUE_WHITE),
        CatalogStar("Mizar", "Ursa Major", 13.3987, 54.9254, 2.23f, PURE_WHITE),
        CatalogStar("Merak", "Ursa Major", 11.0307, 56.3824, 2.37f, PURE_WHITE),
        CatalogStar("Phecda", "Ursa Major", 11.8972, 53.6948, 2.44f, PURE_WHITE),
    )

    val CONSTELLATION_EDGES: List<Pair<String, String>> = listOf(
        // Orion
        "Betelgeuse" to "Bellatrix", "Betelgeuse" to "Alnitak", "Bellatrix" to "Mintaka",
        "Mintaka" to "Alnilam", "Alnilam" to "Alnitak", "Alnitak" to "Saiph", "Mintaka" to "Rigel", "Rigel" to "Saiph",
        // Crux (Southern Cross) + Pointers
        "Acrux" to "Gacrux", "Mimosa" to "Imai", "Rigil Kentaurus" to "Hadar",
        // Canis Major
        "Sirius" to "Mirzam", "Sirius" to "Wezen", "Wezen" to "Adhara", "Wezen" to "Aludra",
        // False Cross (Carina / Vela)
        "Avior" to "Alsephina", "Alsephina" to "Markeb", "Markeb" to "Aspidiske", "Aspidiske" to "Avior",
        "Canopus" to "Miaplacidus", "Regor" to "Suhail",
        // Scorpius
        "Graffias" to "Dschubba", "Dschubba" to "Antares", "Antares" to "Larawag",
        "Larawag" to "Sargas", "Sargas" to "Shaula", "Shaula" to "Lesath",
        // Sagittarius (Teapot)
        "Kaus Australis" to "Kaus Media", "Kaus Media" to "Kaus Borealis",
        "Kaus Borealis" to "Nunki", "Nunki" to "Ascella", "Ascella" to "Kaus Australis",
        // Gemini & Leo
        "Castor" to "Pollux", "Pollux" to "Alhena",
        "Regulus" to "Algieba", "Algieba" to "Denebola",
        // Cygnus (Northern Cross)
        "Deneb" to "Sadr", "Sadr" to "Albireo", "Sadr" to "Gienah",
        // Pegasus / Andromeda / Cassiopeia
        "Alpheratz" to "Scheat", "Scheat" to "Markab", "Alpheratz" to "Mirach", "Mirach" to "Almach",
        "Caph" to "Schedar", "Schedar" to "Tsih",
        // Big Dipper (Ursa Major)
        "Dubhe" to "Merak", "Merak" to "Phecda", "Phecda" to "Alioth", "Alioth" to "Mizar", "Mizar" to "Alkaid",
        // Grus
        "Alnair" to "Tiaki",
    )

    /** 220 deterministic equatorial faint field stars uniformly distributed across the celestial sphere. */
    val BACKGROUND_SPHERE_STARS: List<SphereDot> = run {
        val n = 220
        val goldenAngle = PI * (3.0 - sqrt(5.0))
        List(n) { i ->
            val y = 1.0 - (i + 0.5) * 2.0 / n
            val decDeg = Math.toDegrees(asin(y.coerceIn(-1.0, 1.0)))
            val raHours = (((i * goldenAngle) % (2.0 * PI)) + 2.0 * PI) % (2.0 * PI) * (12.0 / PI)
            val mag = 3.2f + ((i * 37) % 18) * 0.12f
            SphereDot(raHours, decDeg, mag)
        }
    }

    /** 48 live Galactic Equator patches converted from IAU J2000 Galactic (l, b=0) -> Equatorial (RA, Dec). */
    val MILKY_WAY_EQUATOR: List<GalacticPatch> = run {
        val raG = Math.toRadians(192.85948)
        val decG = Math.toRadians(27.12825)
        val lNcp = Math.toRadians(122.93192)
        List(48) { idx ->
            val lDeg = idx * (360.0 / 48.0)
            val l = Math.toRadians(lDeg)
            val dec = Math.toDegrees(asin((cos(decG) * cos(lNcp - l)).coerceIn(-1.0, 1.0)))
            val y = sin(lNcp - l)
            val x = -sin(decG) * cos(lNcp - l)
            val raDeg = norm360(Math.toDegrees(atan2(y, x) + raG))
            // Brighter near Galactic Center (l ~ 0 / 360) and Carina-Crux arm (l ~ 295)
            val distCenter = min(lDeg, 360.0 - lDeg)
            val distCarina = abs(lDeg - 295.0)
            val centerBoost = (1.0 - (distCenter / 75.0)).coerceIn(0.0, 1.0)
            val carinaBoost = (1.0 - (distCarina / 55.0)).coerceIn(0.0, 1.0) * 0.7
            val intensity = (0.35 + max(centerBoost, carinaBoost) * 0.65).toFloat()
            GalacticPatch(raDeg / 15.0, dec, intensity)
        }
    }

    /* ------------------------------------------------------------------ */
    /* SIDEREAL TIME & HORIZONTAL SKY PROJECTION                          */
    /* ------------------------------------------------------------------ */

    fun norm360(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

    fun julianDate(epochSec: Double): Double = epochSec / 86400.0 + 2440587.5

    fun gmstDegrees(jd: Double): Double =
        norm360(280.46061837 + 360.98564736629 * (jd - 2451545.0))

    fun localSiderealDegrees(jd: Double, lonDeg: Double): Double =
        norm360(gmstDegrees(jd) + lonDeg)

    /**
     * Converts J2000 equatorial (RA hours, Dec degrees) to local horizontal (Altitude, Azimuth degrees).
     * Azimuth is clockwise from true North: 0° = N, 90° = E, 180° = S, 270° = W.
     */
    fun equatorialToHorizontal(
        raHours: Double,
        decDeg: Double,
        lstDeg: Double,
        latDeg: Double,
    ): HorizontalPos {
        val haRad = Math.toRadians(lstDeg - raHours * 15.0)
        val decRad = Math.toRadians(decDeg)
        val latRad = Math.toRadians(latDeg)
        val sinAlt = sin(decRad) * sin(latRad) + cos(decRad) * cos(latRad) * cos(haRad)
        val altRad = asin(sinAlt.coerceIn(-1.0, 1.0))
        val azRad = atan2(
            -sin(haRad) * cos(decRad),
            sin(decRad) * cos(latRad) - cos(decRad) * sin(latRad) * cos(haRad),
        )
        return HorizontalPos(
            altDeg = Math.toDegrees(altRad),
            azDeg = norm360(Math.toDegrees(azRad)),
        )
    }

    /**
     * Azimuthal equidistant sky-dome projection looking UP at the sky overhead:
     * North at top, East on the left, South at bottom, West on the right (standard all-sky star chart).
     */
    fun projectLookingUp(
        altDeg: Double,
        azDeg: Double,
        cx: Float,
        cy: Float,
        skyR: Float,
    ): SkyPoint {
        val r = skyR * ((90.0 - altDeg) / 90.0).toFloat()
        val azRad = Math.toRadians(azDeg)
        return SkyPoint(
            x = cx - sin(azRad).toFloat() * r,
            y = cy - cos(azRad).toFloat() * r,
        )
    }

    /* ------------------------------------------------------------------ */
    /* LIVE MOON & PLANET EPHEMERIS (USNO / JPL J2000)                    */
    /* ------------------------------------------------------------------ */

    fun moonPosition(jd: Double): MoonEphemeris {
        val d = jd - 2451545.0
        val l = norm360(218.316 + 13.176396 * d)
        val m = norm360(134.963 + 13.064993 * d)
        val f = norm360(93.272 + 13.229350 * d)
        val lon = l + 6.289 * sin(Math.toRadians(m))
        val lat = 5.128 * sin(Math.toRadians(f))
        val eps = Math.toRadians(23.439 - 0.0000004 * d)
        val lr = Math.toRadians(lon)
        val br = Math.toRadians(lat)
        val ra = norm360(
            Math.toDegrees(
                atan2(sin(lr) * cos(eps) - kotlin.math.tan(br) * sin(eps), cos(lr)),
            ),
        ) / 15.0
        val dec = Math.toDegrees(
            asin((sin(br) * cos(eps) + cos(br) * sin(eps) * sin(lr)).coerceIn(-1.0, 1.0)),
        )
        val synodic = 29.53058867
        val phase = (((jd - 2451550.1) % synodic) + synodic) % synodic / synodic
        return MoonEphemeris(ra, dec, phase, moonPhaseName(phase))
    }

    fun moonPhaseName(phase: Double): String = when {
        phase < 0.04 || phase >= 0.96 -> "New Moon"
        phase < 0.21 -> "Waxing Crescent"
        phase < 0.29 -> "First Quarter"
        phase < 0.46 -> "Waxing Gibbous"
        phase < 0.54 -> "Full Moon"
        phase < 0.71 -> "Waning Gibbous"
        phase < 0.79 -> "Last Quarter"
        else -> "Waning Crescent"
    }

    private data class OrbitalElements(
        val name: String,
        val mag: Float,
        val tintArgb: Long,
        val a0: Double, val ad: Double,
        val e0: Double, val ed: Double,
        val i0: Double, val idot: Double,
        val l0: Double, val ld: Double,
        val w0: Double, val wd: Double,
        val o0: Double, val od: Double,
    )

    private val EARTH_ORBIT = OrbitalElements(
        "Earth", 0f, 0L,
        1.00000261, 0.00000562, 0.01671123, -0.00004392,
        -0.00001531, -0.01294668, 100.46457166, 35999.37244981,
        102.93768193, 0.32327364, 0.0, 0.0,
    )

    private val PLANET_ORBITS = listOf(
        OrbitalElements(
            "Mercury", -0.2f, 0xFFE2E8F0L,
            0.38709927, 0.00000037, 0.20563593, 0.00001906,
            7.00497902, -0.00594749, 252.25032350, 149472.67411175,
            77.45779628, 0.16047689, 48.33076593, -0.12534081,
        ),
        OrbitalElements(
            "Venus", -3.9f, 0xFFFFFAE0L,
            0.72333566, 0.00000390, 0.00677672, -0.00004107,
            3.39467605, -0.00078890, 181.97909950, 58517.81538729,
            131.60246718, 0.00268329, 76.67984255, -0.27769418,
        ),
        OrbitalElements(
            "Mars", 0.4f, 0xFFFF9A6CL,
            1.52371034, 0.00001847, 0.09339410, 0.00007882,
            1.84969142, -0.00813131, -4.55343205, 19140.30268499,
            -23.94362959, 0.44441088, 49.55953891, -0.29257343,
        ),
        OrbitalElements(
            "Jupiter", -2.3f, 0xFFFFE4B5L,
            5.20288700, -0.00011607, 0.04838624, -0.00013253,
            1.30439695, -0.00183714, 34.39644051, 3034.74612775,
            14.72847983, 0.21252668, 100.47390909, 0.20469106,
        ),
        OrbitalElements(
            "Saturn", 0.5f, 0xFFFDE68AL,
            9.53667594, -0.00125060, 0.05386179, -0.00050991,
            2.48599187, 0.00193609, 49.95424423, 1222.49362201,
            92.59887831, -0.41897216, 113.66242448, -0.28867794,
        ),
    )

    private fun helioXyz(el: OrbitalElements, tCenturies: Double): Triple<Double, Double, Double> {
        val a = el.a0 + el.ad * tCenturies
        val e = el.e0 + el.ed * tCenturies
        val inc = Math.toRadians(el.i0 + el.idot * tCenturies)
        val l = el.l0 + el.ld * tCenturies
        val wBar = el.w0 + el.wd * tCenturies
        val omegaDeg = el.o0 + el.od * tCenturies
        val omega = Math.toRadians(omegaDeg)
        val w = Math.toRadians(wBar - omegaDeg)
        val m = Math.toRadians(norm360(l - wBar))
        var ecc = m
        repeat(6) {
            ecc -= (ecc - e * sin(ecc) - m) / (1.0 - e * cos(ecc))
        }
        val xp = a * (cos(ecc) - e)
        val yp = a * sqrt((1.0 - e * e).coerceAtLeast(0.0)) * sin(ecc)
        val cw = cos(w); val sw = sin(w)
        val cO = cos(omega); val sO = sin(omega)
        val cI = cos(inc); val sI = sin(inc)
        val x = (cw * cO - sw * sO * cI) * xp + (-sw * cO - cw * sO * cI) * yp
        val y = (cw * sO + sw * cO * cI) * xp + (-sw * sO + cw * cO * cI) * yp
        val z = (sw * sI) * xp + (cw * sI) * yp
        return Triple(x, y, z)
    }

    /** Computes J2000 geocentric RA/Dec for the 5 bright naked-eye planets. */
    fun planetPositions(jd: Double): List<PlanetEphemeris> {
        val t = (jd - 2451545.0) / 36525.0
        val eps = Math.toRadians(23.43928 - 0.0130125 * t)
        val (ex, ey, ez) = helioXyz(EARTH_ORBIT, t)
        val cEps = cos(eps)
        val sEps = sin(eps)
        return PLANET_ORBITS.map { el ->
            val (px, py, pz) = helioXyz(el, t)
            val dx = px - ex; val dy = py - ey; val dz = pz - ez
            val xEq = dx
            val yEq = dy * cEps - dz * sEps
            val zEq = dy * sEps + dz * cEps
            val ra = norm360(Math.toDegrees(atan2(yEq, xEq))) / 15.0
            val dec = Math.toDegrees(atan2(zEq, hypot(xEq, yEq)))
            PlanetEphemeris(el.name, ra, dec, el.mag, el.tintArgb)
        }
    }

    /* ------------------------------------------------------------------ */
    /* STAGGERED ANTI-CLUMPING, ANTI-OVERLAP ROTATING STAR LABELS         */
    /* ------------------------------------------------------------------ */

    data class ActiveSkyLabel(
        val bodyId: String,
        val name: String,
        val subtitle: String,
        val starX: Float,
        val starY: Float,
        val rect: SkyRect,
        val startedAtMs: Long,
        val expiresAtMs: Long,
        val tintArgb: Long,
    ) {
        /** Smooth ease-in / steady hold / ease-out alpha (0f..1f). */
        fun alphaAt(nowMs: Long, fadeMs: Long): Float {
            if (nowMs <= startedAtMs || nowMs >= expiresAtMs) return 0f
            val inFrac = ((nowMs - startedAtMs).toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f)
            val outFrac = ((expiresAtMs - nowMs).toFloat() / fadeMs.toFloat()).coerceIn(0f, 1f)
            val raw = min(inFrac, outFrac)
            return raw * raw * (3f - 2f * raw)
        }
    }

    /**
     * Slowly rotates through visible star & planet names overhead while guaranteeing:
     * 1. Only a calm handful (4–5) are visible at once, staggered so one gently dissolves out
     *    and another fades in every few seconds.
     * 2. No clumping: enforces a generous minimum distance between simultaneously labeled stars
     *    and prefers unoccupied sky quadrants (farthest-point spread).
     * 3. Zero overlap: tests 8 candidate bounding-box positions around each star and rejects any
     *    overlap with active labels, screen edges, the clock/date area, or other bright stars.
     */
    class SkyLabelScheduler(
        val lifetimeMs: Long = 17_000L,
        val fadeMs: Long = 2_600L,
        val staggerMs: Long = 3_400L,
    ) {
        private val active = mutableListOf<ActiveSkyLabel>()
        private val lastShownMs = mutableMapOf<String, Long>()
        private var lastSpawnMs: Long = Long.MIN_VALUE

        fun currentLabels(): List<ActiveSkyLabel> = active.toList()

        fun reset() {
            active.clear()
            lastShownMs.clear()
            lastSpawnMs = Long.MIN_VALUE
        }

        fun update(
            nowMs: Long,
            bodies: List<ProjectedBody>,
            cx: Float,
            cy: Float,
            skyR: Float,
            canvasW: Float,
            canvasH: Float,
            density: Float,
            maxVisible: Int,
            excludedRects: List<SkyRect>,
        ): List<ActiveSkyLabel> {
            if (canvasW <= 1f || canvasH <= 1f || skyR <= 1f) return emptyList()

            val byId = bodies.associateBy { it.id }

            // 1. Prune expired or set bodies and refresh star coordinates gently as the sky rotates
            val iter = active.listIterator()
            while (iter.hasNext()) {
                val lbl = iter.next()
                val live = byId[lbl.bodyId]
                if (nowMs >= lbl.expiresAtMs || live == null || live.altDeg < 3.0) {
                    iter.remove()
                } else {
                    val dx = live.x - lbl.starX
                    val dy = live.y - lbl.starY
                    if (abs(dx) > 0.25f || abs(dy) > 0.25f) {
                        val shifted = SkyRect(lbl.rect.left + dx, lbl.rect.top + dy, lbl.rect.right + dx, lbl.rect.bottom + dy)
                        iter.set(lbl.copy(starX = live.x, starY = live.y, rect = shifted))
                    }
                }
            }

            val edgeMargin = 16f * density
            val boxPad = 14f * density
            val minStarSeparation = max(skyR * 0.44f, 118f * density)

            // 2. Seed initial spread cleanly on startup, then stagger new additions slowly
            val allowSpawn = active.size < maxVisible && (
                active.isEmpty() ||
                    lastSpawnMs == Long.MIN_VALUE ||
                    (nowMs - lastSpawnMs) >= staggerMs
                )

            if (allowSpawn) {
                // On very first paint, stagger 3 initial labels nicely (starting at slight time offsets
                // so they don't all expire simultaneously later!)
                val toSpawn = if (active.isEmpty() && lastSpawnMs == Long.MIN_VALUE) min(3, maxVisible) else 1
                val activeIds = active.map { it.bodyId }.toMutableSet()

                repeat(toSpawn) { stepIdx ->
                    val chosen = pickNextLabel(
                        bodies = bodies,
                        activeIds = activeIds,
                        cx = cx,
                        cy = cy,
                        skyR = skyR,
                        canvasW = canvasW,
                        canvasH = canvasH,
                        density = density,
                        edgeMargin = edgeMargin,
                        boxPad = boxPad,
                        minStarSeparation = minStarSeparation,
                        excludedRects = excludedRects,
                    )
                    if (chosen != null) {
                        // Stagger initial batch expiration times so future swaps roll 1 by 1
                        val staggerOffset = if (toSpawn > 1) stepIdx * staggerMs else 0L
                        val startAt = nowMs - (if (toSpawn > 1) (toSpawn - 1 - stepIdx) * 600L else 0L)
                        val expireAt = nowMs + lifetimeMs - staggerOffset
                        active += chosen.copy(startedAtMs = startAt, expiresAtMs = expireAt)
                        activeIds += chosen.bodyId
                        lastShownMs[chosen.bodyId] = nowMs
                        lastSpawnMs = nowMs
                    }
                }
            }

            return active.toList()
        }

        private fun pickNextLabel(
            bodies: List<ProjectedBody>,
            activeIds: Set<String>,
            cx: Float,
            cy: Float,
            skyR: Float,
            canvasW: Float,
            canvasH: Float,
            density: Float,
            edgeMargin: Float,
            boxPad: Float,
            minStarSeparation: Float,
            excludedRects: List<SkyRect>,
        ): ActiveSkyLabel? {
            val eligible = bodies.filter { b ->
                b.id !in activeIds &&
                    b.altDeg >= 6.5 &&
                    b.x in edgeMargin..(canvasW - edgeMargin) &&
                    b.y in edgeMargin..(canvasH - edgeMargin) &&
                    excludedRects.none { it.containsPoint(b.x, b.y, pad = 10f * density) }
            }
            if (eligible.isEmpty()) return null

            // Active quadrants (0=NE, 1=NW, 2=SW, 3=SE) so we spread labels across the dome
            val occupiedQuadrants = active.map { quadrantOf(it.starX, it.starY, cx, cy) }.toSet()

            // Sort primarily by recency (unshown stars first so we rotate through the entire sky),
            // then by farthest distance from active stars + unoccupied quadrant + brightness.
            val minRecency = eligible.minOf { lastShownMs[it.id] ?: 0L }
            val recencyBucketMs = 30_000L

            val ranked = eligible.mapNotNull { b ->
                val minDistToActive = if (active.isEmpty()) {
                    skyR
                } else {
                    active.minOf { hypot((b.x - it.starX).toDouble(), (b.y - it.starY).toDouble()).toFloat() }
                }
                if (active.isNotEmpty() && minDistToActive < minStarSeparation) return@mapNotNull null

                val recency = lastShownMs[b.id] ?: 0L
                val isFreshTurn = recency <= minRecency + recencyBucketMs
                val quad = quadrantOf(b.x, b.y, cx, cy)
                val quadBonus = if (quad !in occupiedQuadrants) 120f else 0f
                val brightBonus = ((3.0f - b.mag).coerceIn(0f, 5f)) * 16f + if (b.isPlanet || b.isMoon) 25f else 0f
                val spreadScore = (minDistToActive / skyR.coerceAtLeast(1f)) * 180f
                val score = (if (isFreshTurn) 1000f else 0f) + spreadScore + quadBonus + brightBonus
                b to score
            }.sortedByDescending { it.second }

            val brightObstacles = bodies.filter { it.mag < 1.8f }

            for ((body, _) in ranked) {
                val rect = findBestLabelRect(
                    body = body,
                    brightObstacles = brightObstacles,
                    canvasW = canvasW,
                    canvasH = canvasH,
                    density = density,
                    edgeMargin = edgeMargin,
                    boxPad = boxPad,
                    excludedRects = excludedRects,
                )
                if (rect != null) {
                    return ActiveSkyLabel(
                        bodyId = body.id,
                        name = body.name,
                        subtitle = body.subtitle,
                        starX = body.x,
                        starY = body.y,
                        rect = rect,
                        startedAtMs = 0L,
                        expiresAtMs = 0L,
                        tintArgb = body.tintArgb,
                    )
                }
            }
            return null
        }

        private fun findBestLabelRect(
            body: ProjectedBody,
            brightObstacles: List<ProjectedBody>,
            canvasW: Float,
            canvasH: Float,
            density: Float,
            edgeMargin: Float,
            boxPad: Float,
            excludedRects: List<SkyRect>,
        ): SkyRect? {
            // Conservative width estimate matching 12.5sp name + 9.5sp constellation subtitle
            val nameW = body.name.length * 7.8f * density
            val subW = body.subtitle.length * 5.8f * density
            val boxW = max(nameW, subW).coerceAtLeast(52f * density) + 14f * density
            val boxH = 30f * density
            val gap = 12f * density

            // 8 candidate positions radiating cleanly from the star
            val candidates = listOf(
                SkyRect(body.x + gap, body.y - boxH - gap * 0.45f, body.x + gap + boxW, body.y - gap * 0.45f), // top-right
                SkyRect(body.x + gap, body.y + gap * 0.45f, body.x + gap + boxW, body.y + gap * 0.45f + boxH), // bottom-right
                SkyRect(body.x - gap - boxW, body.y - boxH - gap * 0.45f, body.x - gap, body.y - gap * 0.45f), // top-left
                SkyRect(body.x - gap - boxW, body.y + gap * 0.45f, body.x - gap, body.y + gap * 0.45f + boxH), // bottom-left
                SkyRect(body.x - boxW / 2f, body.y - boxH - gap, body.x + boxW / 2f, body.y - gap), // above
                SkyRect(body.x - boxW / 2f, body.y + gap, body.x + boxW / 2f, body.y + gap + boxH), // below
                SkyRect(body.x + gap * 1.15f, body.y - boxH / 2f, body.x + gap * 1.15f + boxW, body.y + boxH / 2f), // right
                SkyRect(body.x - gap * 1.15f - boxW, body.y - boxH / 2f, body.x - gap * 1.15f, body.y + boxH / 2f), // left
            )

            return candidates.firstOrNull { cand ->
                cand.insideBounds(canvasW, canvasH, edgeMargin) &&
                    excludedRects.none { cand.intersects(it, pad = 8f * density) } &&
                    active.none { cand.intersects(it.rect, pad = boxPad) } &&
                    brightObstacles.none { other ->
                        other.id != body.id && cand.containsPoint(other.x, other.y, pad = 6f * density)
                    }
            }
        }

        private fun quadrantOf(x: Float, y: Float, cx: Float, cy: Float): Int =
            (if (x >= cx) 1 else 0) + (if (y >= cy) 2 else 0)
    }
}
