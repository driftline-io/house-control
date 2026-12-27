package com.houseconsole.core.ha

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure J2000 star catalog, constellation edges, faint sphere star distribution, and IAU Galactic Equator
 * shared between phone/tablet Ambient Night Sky and Google TV screensaver.
 */
object NightSkyCatalog {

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

    private const val BLUE_WHITE = 0xFFCAE4FFL
    private const val ICE_BLUE = 0xFFD5E9FFL
    private const val PURE_WHITE = 0xFFF3F6FFL
    private const val CREAM_WHITE = 0xFFFFF7E6L
    private const val WARM_YELLOW = 0xFFFFEAB8L
    private const val GOLD_ORANGE = 0xFFFFCA8AL
    private const val RED_GIANT = 0xFFFFA97AL

    /** Brightest ~86 named stars across both Southern and Northern hemispheres (J2000.0 RA/Dec). */
    val BRIGHT_STARS: List<CatalogStar> = listOf(
        // Canis Major & Minor
        CatalogStar("Sirius", "Canis Major", 6.7525, -16.7161, -1.46f, BLUE_WHITE),
        CatalogStar("Adhara", "Canis Major", 6.9771, -28.9721, 1.50f, BLUE_WHITE),
        CatalogStar("Wezen", "Canis Major", 7.1399, -26.3932, 1.83f, CREAM_WHITE),
        CatalogStar("Mirzam", "Canis Major", 6.3783, -17.9559, 1.98f, BLUE_WHITE),
        CatalogStar("Aludra", "Canis Major", 7.4016, -29.3031, 2.45f, BLUE_WHITE),
        CatalogStar("Procyon", "Canis Minor", 7.6550, 5.2250, 0.34f, CREAM_WHITE),
        CatalogStar("Gomeisa", "Canis Minor", 7.4525, 8.2893, 2.89f, ICE_BLUE),
        // Carina, Vela & Puppis
        CatalogStar("Canopus", "Carina", 6.3992, -52.6957, -0.74f, CREAM_WHITE),
        CatalogStar("Miaplacidus", "Carina", 9.2200, -69.7172, 1.67f, ICE_BLUE),
        CatalogStar("Avior", "Carina", 8.3752, -59.5095, 1.86f, GOLD_ORANGE),
        CatalogStar("Aspidiske", "Carina", 9.2848, -59.2752, 2.21f, PURE_WHITE),
        CatalogStar("Regor", "Vela", 8.1589, -47.3366, 1.75f, BLUE_WHITE),
        CatalogStar("Alsephina", "Vela", 8.7451, -54.7088, 1.93f, PURE_WHITE),
        CatalogStar("Suhail", "Vela", 9.1333, -43.4326, 2.23f, GOLD_ORANGE),
        CatalogStar("Markeb", "Vela", 9.3684, -55.0107, 2.47f, BLUE_WHITE),
        CatalogStar("Naos", "Puppis", 8.0598, -40.0031, 2.21f, BLUE_WHITE),
        // Crux & Centaurus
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
        // Southern Bright Solo Stars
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
        // Summer Triangle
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
        "Betelgeuse" to "Bellatrix", "Betelgeuse" to "Alnitak", "Bellatrix" to "Mintaka",
        "Mintaka" to "Alnilam", "Alnilam" to "Alnitak", "Alnitak" to "Saiph", "Mintaka" to "Rigel", "Rigel" to "Saiph",
        "Acrux" to "Gacrux", "Mimosa" to "Imai", "Rigil Kentaurus" to "Hadar",
        "Sirius" to "Mirzam", "Sirius" to "Wezen", "Wezen" to "Adhara", "Wezen" to "Aludra",
        "Avior" to "Alsephina", "Alsephina" to "Markeb", "Markeb" to "Aspidiske", "Aspidiske" to "Avior",
        "Canopus" to "Miaplacidus", "Regor" to "Suhail",
        "Graffias" to "Dschubba", "Dschubba" to "Antares", "Antares" to "Larawag",
        "Larawag" to "Sargas", "Sargas" to "Shaula", "Shaula" to "Lesath",
        "Kaus Australis" to "Kaus Media", "Kaus Media" to "Kaus Borealis",
        "Kaus Borealis" to "Nunki", "Nunki" to "Ascella", "Ascella" to "Kaus Australis",
        "Castor" to "Pollux", "Pollux" to "Alhena",
        "Regulus" to "Algieba", "Algieba" to "Denebola",
        "Deneb" to "Sadr", "Sadr" to "Albireo", "Sadr" to "Gienah",
        "Alpheratz" to "Scheat", "Scheat" to "Markab", "Alpheratz" to "Mirach", "Mirach" to "Almach",
        "Caph" to "Schedar", "Schedar" to "Tsih",
        "Dubhe" to "Merak", "Merak" to "Phecda", "Phecda" to "Alioth", "Alioth" to "Mizar", "Mizar" to "Alkaid",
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
            val raDeg = (((Math.toDegrees(atan2(y, x) + raG) % 360.0) + 360.0) % 360.0)
            val distCenter = min(lDeg, 360.0 - lDeg)
            val distCarina = abs(lDeg - 295.0)
            val centerBoost = (1.0 - (distCenter / 75.0)).coerceIn(0.0, 1.0)
            val carinaBoost = (1.0 - (distCarina / 55.0)).coerceIn(0.0, 1.0) * 0.7
            val intensity = (0.35 + max(centerBoost, carinaBoost) * 0.65).toFloat()
            GalacticPatch(raDeg / 15.0, dec, intensity)
        }
    }
}
