import Foundation

/// Pure astronomical projection engine & J2000 catalog shared with Android `:core-ha`
/// (`NightSkyCatalog.kt` + `NightSkyEngine.kt`) for iOS Ambient Night Sky.
public enum NightSkyEngine {

    public struct CatalogStar: Sendable {
        public let name: String
        public let constellation: String
        public let raHours: Double
        public let decDeg: Double
        public let mag: Float
        public let tintHex: UInt32
    }

    public struct SphereDot: Sendable {
        public let raHours: Double
        public let decDeg: Double
        public let mag: Float
    }

    public struct GalacticPatch: Sendable {
        public let raHours: Double
        public let decDeg: Double
        public let intensity: Float
    }

    public struct HorizontalPos: Sendable {
        public let altDeg: Double
        public let azDeg: Double
    }

    public struct SkyPoint: Sendable {
        public let x: Double
        public let y: Double
    }

    public struct PlanetEphemeris: Sendable {
        public let name: String
        public let raHours: Double
        public let decDeg: Double
        public let mag: Float
        public let tintHex: UInt32
    }

    public struct MoonEphemeris: Sendable {
        public let raHours: Double
        public let decDeg: Double
        public let phase: Double
        public let phaseName: String
    }

    private static let blueWhite: UInt32 = 0xCAE4FF
    private static let iceBlue: UInt32 = 0xD5E9FF
    private static let pureWhite: UInt32 = 0xF3F6FF
    private static let creamWhite: UInt32 = 0xFFF7E6
    private static let warmYellow: UInt32 = 0xFFEAB8
    private static let goldOrange: UInt32 = 0xFFCA8A
    private static let redGiant: UInt32 = 0xFFA97A

    public static let brightStars: [CatalogStar] = [
        CatalogStar(name: "Sirius", constellation: "Canis Major", raHours: 6.7525, decDeg: -16.7161, mag: -1.46, tintHex: blueWhite),
        CatalogStar(name: "Adhara", constellation: "Canis Major", raHours: 6.9771, decDeg: -28.9721, mag: 1.50, tintHex: blueWhite),
        CatalogStar(name: "Wezen", constellation: "Canis Major", raHours: 7.1399, decDeg: -26.3932, mag: 1.83, tintHex: creamWhite),
        CatalogStar(name: "Mirzam", constellation: "Canis Major", raHours: 6.3783, decDeg: -17.9559, mag: 1.98, tintHex: blueWhite),
        CatalogStar(name: "Aludra", constellation: "Canis Major", raHours: 7.4016, decDeg: -29.3031, mag: 2.45, tintHex: blueWhite),
        CatalogStar(name: "Procyon", constellation: "Canis Minor", raHours: 7.6550, decDeg: 5.2250, mag: 0.34, tintHex: creamWhite),
        CatalogStar(name: "Gomeisa", constellation: "Canis Minor", raHours: 7.4525, decDeg: 8.2893, mag: 2.89, tintHex: iceBlue),
        CatalogStar(name: "Canopus", constellation: "Carina", raHours: 6.3992, decDeg: -52.6957, mag: -0.74, tintHex: creamWhite),
        CatalogStar(name: "Miaplacidus", constellation: "Carina", raHours: 9.2200, decDeg: -69.7172, mag: 1.67, tintHex: iceBlue),
        CatalogStar(name: "Avior", constellation: "Carina", raHours: 8.3752, decDeg: -59.5095, mag: 1.86, tintHex: goldOrange),
        CatalogStar(name: "Aspidiske", constellation: "Carina", raHours: 9.2848, decDeg: -59.2752, mag: 2.21, tintHex: pureWhite),
        CatalogStar(name: "Regor", constellation: "Vela", raHours: 8.1589, decDeg: -47.3366, mag: 1.75, tintHex: blueWhite),
        CatalogStar(name: "Alsephina", constellation: "Vela", raHours: 8.7451, decDeg: -54.7088, mag: 1.93, tintHex: pureWhite),
        CatalogStar(name: "Suhail", constellation: "Vela", raHours: 9.1333, decDeg: -43.4326, mag: 2.23, tintHex: goldOrange),
        CatalogStar(name: "Markeb", constellation: "Vela", raHours: 9.3684, decDeg: -55.0107, mag: 2.47, tintHex: blueWhite),
        CatalogStar(name: "Naos", constellation: "Puppis", raHours: 8.0598, decDeg: -40.0031, mag: 2.21, tintHex: blueWhite),
        CatalogStar(name: "Acrux", constellation: "Crux", raHours: 12.4433, decDeg: -63.0991, mag: 0.77, tintHex: blueWhite),
        CatalogStar(name: "Mimosa", constellation: "Crux", raHours: 12.7953, decDeg: -59.6888, mag: 1.25, tintHex: blueWhite),
        CatalogStar(name: "Gacrux", constellation: "Crux", raHours: 12.5194, decDeg: -57.1132, mag: 1.63, tintHex: redGiant),
        CatalogStar(name: "Imai", constellation: "Crux", raHours: 12.2524, decDeg: -58.7489, mag: 2.79, tintHex: blueWhite),
        CatalogStar(name: "Rigil Kentaurus", constellation: "Centaurus", raHours: 14.6601, decDeg: -60.8340, mag: -0.27, tintHex: warmYellow),
        CatalogStar(name: "Hadar", constellation: "Centaurus", raHours: 14.0637, decDeg: -60.3730, mag: 0.61, tintHex: blueWhite),
        CatalogStar(name: "Menkent", constellation: "Centaurus", raHours: 14.1114, decDeg: -36.3700, mag: 2.06, tintHex: goldOrange),
        CatalogStar(name: "Muhlifain", constellation: "Centaurus", raHours: 12.6919, decDeg: -48.9599, mag: 2.17, tintHex: pureWhite),
        CatalogStar(name: "Rigel", constellation: "Orion", raHours: 5.2423, decDeg: -8.2016, mag: 0.13, tintHex: blueWhite),
        CatalogStar(name: "Betelgeuse", constellation: "Orion", raHours: 5.9195, decDeg: 7.4071, mag: 0.50, tintHex: redGiant),
        CatalogStar(name: "Bellatrix", constellation: "Orion", raHours: 5.4189, decDeg: 6.3497, mag: 1.64, tintHex: blueWhite),
        CatalogStar(name: "Alnilam", constellation: "Orion", raHours: 5.6036, decDeg: -1.2019, mag: 1.69, tintHex: blueWhite),
        CatalogStar(name: "Alnitak", constellation: "Orion", raHours: 5.6793, decDeg: -1.9426, mag: 1.77, tintHex: blueWhite),
        CatalogStar(name: "Saiph", constellation: "Orion", raHours: 5.7959, decDeg: -9.6696, mag: 2.09, tintHex: blueWhite),
        CatalogStar(name: "Mintaka", constellation: "Orion", raHours: 5.5334, decDeg: -0.2991, mag: 2.23, tintHex: blueWhite),
        CatalogStar(name: "Aldebaran", constellation: "Taurus", raHours: 4.5987, decDeg: 16.5093, mag: 0.86, tintHex: goldOrange),
        CatalogStar(name: "Elnath", constellation: "Taurus", raHours: 5.4382, decDeg: 28.6074, mag: 1.65, tintHex: iceBlue),
        CatalogStar(name: "Alcyone", constellation: "Taurus", raHours: 3.7914, decDeg: 24.1051, mag: 2.87, tintHex: blueWhite),
        CatalogStar(name: "Pollux", constellation: "Gemini", raHours: 7.7553, decDeg: 28.0262, mag: 1.14, tintHex: goldOrange),
        CatalogStar(name: "Castor", constellation: "Gemini", raHours: 7.5767, decDeg: 31.8883, mag: 1.58, tintHex: pureWhite),
        CatalogStar(name: "Alhena", constellation: "Gemini", raHours: 6.6285, decDeg: 16.3993, mag: 1.93, tintHex: pureWhite),
        CatalogStar(name: "Capella", constellation: "Auriga", raHours: 5.2782, decDeg: 45.9980, mag: 0.08, tintHex: warmYellow),
        CatalogStar(name: "Menkalinan", constellation: "Auriga", raHours: 5.9921, decDeg: 44.9474, mag: 1.90, tintHex: pureWhite),
        CatalogStar(name: "Antares", constellation: "Scorpius", raHours: 16.4901, decDeg: -26.4320, mag: 0.96, tintHex: redGiant),
        CatalogStar(name: "Shaula", constellation: "Scorpius", raHours: 17.5601, decDeg: -37.1038, mag: 1.62, tintHex: blueWhite),
        CatalogStar(name: "Sargas", constellation: "Scorpius", raHours: 17.6219, decDeg: -42.9978, mag: 1.86, tintHex: creamWhite),
        CatalogStar(name: "Dschubba", constellation: "Scorpius", raHours: 16.0056, decDeg: -22.6217, mag: 2.29, tintHex: blueWhite),
        CatalogStar(name: "Larawag", constellation: "Scorpius", raHours: 16.8361, decDeg: -34.2932, mag: 2.29, tintHex: goldOrange),
        CatalogStar(name: "Graffias", constellation: "Scorpius", raHours: 16.0906, decDeg: -19.8055, mag: 2.62, tintHex: blueWhite),
        CatalogStar(name: "Lesath", constellation: "Scorpius", raHours: 17.5127, decDeg: -37.2958, mag: 2.70, tintHex: blueWhite),
        CatalogStar(name: "Kaus Australis", constellation: "Sagittarius", raHours: 18.4029, decDeg: -34.3846, mag: 1.79, tintHex: iceBlue),
        CatalogStar(name: "Nunki", constellation: "Sagittarius", raHours: 18.9211, decDeg: -26.2967, mag: 2.05, tintHex: blueWhite),
        CatalogStar(name: "Ascella", constellation: "Sagittarius", raHours: 19.0435, decDeg: -29.8801, mag: 2.60, tintHex: pureWhite),
        CatalogStar(name: "Kaus Media", constellation: "Sagittarius", raHours: 18.3499, decDeg: -29.8281, mag: 2.72, tintHex: goldOrange),
        CatalogStar(name: "Kaus Borealis", constellation: "Sagittarius", raHours: 18.4660, decDeg: -25.4217, mag: 2.82, tintHex: goldOrange),
        CatalogStar(name: "Achernar", constellation: "Eridanus", raHours: 1.6286, decDeg: -57.2368, mag: 0.46, tintHex: blueWhite),
        CatalogStar(name: "Cursa", constellation: "Eridanus", raHours: 5.1308, decDeg: -5.0864, mag: 2.79, tintHex: pureWhite),
        CatalogStar(name: "Fomalhaut", constellation: "Piscis Austrinus", raHours: 22.9608, decDeg: -29.6222, mag: 1.16, tintHex: pureWhite),
        CatalogStar(name: "Alnair", constellation: "Grus", raHours: 22.1372, decDeg: -46.9610, mag: 1.74, tintHex: blueWhite),
        CatalogStar(name: "Tiaki", constellation: "Grus", raHours: 22.7112, decDeg: -46.8846, mag: 2.11, tintHex: redGiant),
        CatalogStar(name: "Peacock", constellation: "Pavo", raHours: 20.4275, decDeg: -56.7351, mag: 1.94, tintHex: blueWhite),
        CatalogStar(name: "Atria", constellation: "Triangulum Australe", raHours: 16.8111, decDeg: -69.0277, mag: 1.91, tintHex: goldOrange),
        CatalogStar(name: "Ankaa", constellation: "Phoenix", raHours: 0.4381, decDeg: -42.3060, mag: 2.40, tintHex: goldOrange),
        CatalogStar(name: "Diphda", constellation: "Cetus", raHours: 0.7265, decDeg: -17.9866, mag: 2.04, tintHex: goldOrange),
        CatalogStar(name: "Menkar", constellation: "Cetus", raHours: 3.0380, decDeg: 4.0897, mag: 2.54, tintHex: redGiant),
        CatalogStar(name: "Alphard", constellation: "Hydra", raHours: 9.4598, decDeg: -8.6586, mag: 1.99, tintHex: goldOrange),
        CatalogStar(name: "Arcturus", constellation: "Boötes", raHours: 14.2610, decDeg: 19.1824, mag: -0.05, tintHex: goldOrange),
        CatalogStar(name: "Spica", constellation: "Virgo", raHours: 13.4199, decDeg: -11.1613, mag: 0.97, tintHex: blueWhite),
        CatalogStar(name: "Regulus", constellation: "Leo", raHours: 10.1395, decDeg: 11.9672, mag: 1.35, tintHex: blueWhite),
        CatalogStar(name: "Denebola", constellation: "Leo", raHours: 11.8177, decDeg: 14.5721, mag: 2.14, tintHex: pureWhite),
        CatalogStar(name: "Algieba", constellation: "Leo", raHours: 10.3329, decDeg: 19.8415, mag: 2.01, tintHex: goldOrange),
        CatalogStar(name: "Rasalhague", constellation: "Ophiuchus", raHours: 17.5822, decDeg: 12.5600, mag: 2.08, tintHex: pureWhite),
        CatalogStar(name: "Hamal", constellation: "Aries", raHours: 2.1196, decDeg: 23.4624, mag: 2.01, tintHex: goldOrange),
        CatalogStar(name: "Vega", constellation: "Lyra", raHours: 18.6156, decDeg: 38.7837, mag: 0.03, tintHex: iceBlue),
        CatalogStar(name: "Altair", constellation: "Aquila", raHours: 19.8464, decDeg: 8.8683, mag: 0.76, tintHex: pureWhite),
        CatalogStar(name: "Deneb", constellation: "Cygnus", raHours: 20.6905, decDeg: 45.2803, mag: 1.25, tintHex: iceBlue),
        CatalogStar(name: "Sadr", constellation: "Cygnus", raHours: 20.3705, decDeg: 40.2567, mag: 2.23, tintHex: creamWhite),
        CatalogStar(name: "Gienah", constellation: "Cygnus", raHours: 20.7702, decDeg: 33.9703, mag: 2.48, tintHex: goldOrange),
        CatalogStar(name: "Albireo", constellation: "Cygnus", raHours: 19.5120, decDeg: 27.9597, mag: 3.05, tintHex: warmYellow),
        CatalogStar(name: "Alpheratz", constellation: "Andromeda", raHours: 0.1398, decDeg: 29.0904, mag: 2.07, tintHex: iceBlue),
        CatalogStar(name: "Mirach", constellation: "Andromeda", raHours: 1.1622, decDeg: 35.6206, mag: 2.07, tintHex: redGiant),
        CatalogStar(name: "Almach", constellation: "Andromeda", raHours: 2.0650, decDeg: 42.3297, mag: 2.10, tintHex: goldOrange),
        CatalogStar(name: "Markab", constellation: "Pegasus", raHours: 23.0793, decDeg: 15.2053, mag: 2.49, tintHex: iceBlue),
        CatalogStar(name: "Scheat", constellation: "Pegasus", raHours: 23.0629, decDeg: 28.0828, mag: 2.44, tintHex: redGiant),
        CatalogStar(name: "Enif", constellation: "Pegasus", raHours: 21.7364, decDeg: 9.8750, mag: 2.38, tintHex: goldOrange),
        CatalogStar(name: "Mirfak", constellation: "Perseus", raHours: 3.4054, decDeg: 49.8612, mag: 1.79, tintHex: creamWhite),
        CatalogStar(name: "Algol", constellation: "Perseus", raHours: 3.1361, decDeg: 40.9556, mag: 2.12, tintHex: blueWhite),
        CatalogStar(name: "Schedar", constellation: "Cassiopeia", raHours: 0.6751, decDeg: 56.5373, mag: 2.24, tintHex: goldOrange),
        CatalogStar(name: "Caph", constellation: "Cassiopeia", raHours: 0.1529, decDeg: 59.1498, mag: 2.28, tintHex: creamWhite),
        CatalogStar(name: "Tsih", constellation: "Cassiopeia", raHours: 0.9451, decDeg: 60.7167, mag: 2.15, tintHex: blueWhite),
        CatalogStar(name: "Polaris", constellation: "Ursa Minor", raHours: 2.5303, decDeg: 89.2641, mag: 1.98, tintHex: creamWhite),
        CatalogStar(name: "Kochab", constellation: "Ursa Minor", raHours: 14.8451, decDeg: 74.1555, mag: 2.07, tintHex: goldOrange),
        CatalogStar(name: "Alioth", constellation: "Ursa Major", raHours: 12.9005, decDeg: 55.9598, mag: 1.76, tintHex: pureWhite),
        CatalogStar(name: "Dubhe", constellation: "Ursa Major", raHours: 11.0621, decDeg: 61.7510, mag: 1.79, tintHex: goldOrange),
        CatalogStar(name: "Alkaid", constellation: "Ursa Major", raHours: 13.7923, decDeg: 49.3133, mag: 1.85, tintHex: blueWhite),
        CatalogStar(name: "Mizar", constellation: "Ursa Major", raHours: 13.3987, decDeg: 54.9254, mag: 2.23, tintHex: pureWhite),
        CatalogStar(name: "Merak", constellation: "Ursa Major", raHours: 11.0307, decDeg: 56.3824, mag: 2.37, tintHex: pureWhite),
        CatalogStar(name: "Phecda", constellation: "Ursa Major", raHours: 11.8972, decDeg: 53.6948, mag: 2.44, tintHex: pureWhite),
    ]

    public static let constellationEdges: [(String, String)] = [
        ("Betelgeuse", "Bellatrix"), ("Betelgeuse", "Alnitak"), ("Bellatrix", "Mintaka"),
        ("Mintaka", "Alnilam"), ("Alnilam", "Alnitak"), ("Alnitak", "Saiph"), ("Mintaka", "Rigel"), ("Rigel", "Saiph"),
        ("Acrux", "Gacrux"), ("Mimosa", "Imai"), ("Rigil Kentaurus", "Hadar"),
        ("Sirius", "Mirzam"), ("Sirius", "Wezen"), ("Wezen", "Adhara"), ("Wezen", "Aludra"),
        ("Avior", "Alsephina"), ("Alsephina", "Markeb"), ("Markeb", "Aspidiske"), ("Aspidiske", "Avior"),
        ("Canopus", "Miaplacidus"), ("Regor", "Suhail"),
        ("Graffias", "Dschubba"), ("Dschubba", "Antares"), ("Antares", "Larawag"),
        ("Larawag", "Sargas"), ("Sargas", "Shaula"), ("Shaula", "Lesath"),
        ("Kaus Australis", "Kaus Media"), ("Kaus Media", "Kaus Borealis"),
        ("Kaus Borealis", "Nunki"), ("Nunki", "Ascella"), ("Ascella", "Kaus Australis"),
        ("Castor", "Pollux"), ("Pollux", "Alhena"),
        ("Regulus", "Algieba"), ("Algieba", "Denebola"),
        ("Deneb", "Sadr"), ("Sadr", "Albireo"), ("Sadr", "Gienah"),
        ("Alpheratz", "Scheat"), ("Scheat", "Markab"), ("Alpheratz", "Mirach"), ("Mirach", "Almach"),
        ("Caph", "Schedar"), ("Schedar", "Tsih"),
        ("Dubhe", "Merak"), ("Merak", "Phecda"), ("Phecda", "Alioth"), ("Alioth", "Mizar"), ("Mizar", "Alkaid"),
        ("Alnair", "Tiaki"),
    ]

    public static let backgroundSphereStars: [SphereDot] = {
        let n = 220
        let goldenAngle = Double.pi * (3.0 - sqrt(5.0))
        return (0..<n).map { i in
            let y = 1.0 - (Double(i) + 0.5) * 2.0 / Double(n)
            let decDeg = asin(min(max(y, -1.0), 1.0)) * 180.0 / .pi
            let rawRa = ((Double(i) * goldenAngle).truncatingRemainder(dividingBy: 2.0 * .pi) + 2.0 * .pi).truncatingRemainder(dividingBy: 2.0 * .pi)
            let raHours = rawRa * (12.0 / .pi)
            let mag = Float(3.2 + Double((i * 37) % 18) * 0.12)
            return SphereDot(raHours: raHours, decDeg: decDeg, mag: mag)
        }
    }()

    public static let milkyWayEquator: [GalacticPatch] = {
        let deg2rad = Double.pi / 180.0
        let raG = 192.85948 * deg2rad
        let decG = 27.12825 * deg2rad
        let lNcp = 122.93192 * deg2rad
        return (0..<48).map { idx in
            let lDeg = Double(idx) * (360.0 / 48.0)
            let l = lDeg * deg2rad
            let dec = asin(min(max(cos(decG) * cos(lNcp - l), -1.0), 1.0)) * 180.0 / .pi
            let y = sin(lNcp - l)
            let x = -sin(decG) * cos(lNcp - l)
            let raDeg = norm360((atan2(y, x) + raG) * 180.0 / .pi)
            let distCenter = min(lDeg, 360.0 - lDeg)
            let distCarina = abs(lDeg - 295.0)
            let centerBoost = min(max(1.0 - (distCenter / 75.0), 0.0), 1.0)
            let carinaBoost = min(max(1.0 - (distCarina / 55.0), 0.0), 1.0) * 0.7
            let intensity = Float(0.35 + max(centerBoost, carinaBoost) * 0.65)
            return GalacticPatch(raHours: raDeg / 15.0, decDeg: dec, intensity: intensity)
        }
    }()

    public static func norm360(_ deg: Double) -> Double {
        ((deg.truncatingRemainder(dividingBy: 360.0)) + 360.0).truncatingRemainder(dividingBy: 360.0)
    }

    public static func julianDate(epochSec: Double) -> Double {
        epochSec / 86400.0 + 2440587.5
    }

    public static func gmstDegrees(jd: Double) -> Double {
        norm360(280.46061837 + 360.98564736629 * (jd - 2451545.0))
    }

    public static func localSiderealDegrees(jd: Double, lonDeg: Double) -> Double {
        norm360(gmstDegrees(jd: jd) + lonDeg)
    }

    public static func equatorialToHorizontal(raHours: Double, decDeg: Double, lstDeg: Double, latDeg: Double) -> HorizontalPos {
        let d2r = Double.pi / 180.0
        let haRad = (lstDeg - raHours * 15.0) * d2r
        let decRad = decDeg * d2r
        let latRad = latDeg * d2r
        let sinAlt = sin(decRad) * sin(latRad) + cos(decRad) * cos(latRad) * cos(haRad)
        let altRad = asin(min(max(sinAlt, -1.0), 1.0))
        let azRad = atan2(-sin(haRad) * cos(decRad), sin(decRad) * cos(latRad) - cos(decRad) * sin(latRad) * cos(haRad))
        return HorizontalPos(altDeg: altRad * 180.0 / .pi, azDeg: norm360(azRad * 180.0 / .pi))
    }

    public static func projectLookingUp(altDeg: Double, azDeg: Double, cx: Double, cy: Double, skyR: Double) -> SkyPoint {
        let r = skyR * ((90.0 - altDeg) / 90.0)
        let azRad = azDeg * .pi / 180.0
        return SkyPoint(x: cx - sin(azRad) * r, y: cy - cos(azRad) * r)
    }

    public static func moonPosition(jd: Double) -> MoonEphemeris {
        let d2r = Double.pi / 180.0
        let d = jd - 2451545.0
        let l = norm360(218.316 + 13.176396 * d)
        let m = norm360(134.963 + 13.064993 * d)
        let f = norm360(93.272 + 13.229350 * d)
        let lon = l + 6.289 * sin(m * d2r)
        let lat = 5.128 * sin(f * d2r)
        let eps = (23.439 - 0.0000004 * d) * d2r
        let lr = lon * d2r
        let br = lat * d2r
        let ra = norm360(atan2(sin(lr) * cos(eps) - tan(br) * sin(eps), cos(lr)) * 180.0 / .pi) / 15.0
        let dec = asin(min(max(sin(br) * cos(eps) + cos(br) * sin(eps) * sin(lr), -1.0), 1.0)) * 180.0 / .pi
        let synodic = 29.53058867
        let phase = (((jd - 2451550.1).truncatingRemainder(dividingBy: synodic)) + synodic).truncatingRemainder(dividingBy: synodic) / synodic
        return MoonEphemeris(raHours: ra, decDeg: dec, phase: phase, phaseName: moonPhaseName(phase: phase))
    }

    public static func moonPhaseName(phase: Double) -> String {
        switch phase {
        case ..<0.04, 0.96...: return "New Moon"
        case ..<0.21: return "Waxing Crescent"
        case ..<0.29: return "First Quarter"
        case ..<0.46: return "Waxing Gibbous"
        case ..<0.54: return "Full Moon"
        case ..<0.71: return "Waning Gibbous"
        case ..<0.79: return "Last Quarter"
        default: return "Waning Crescent"
        }
    }

    private struct OrbitalElements {
        let name: String
        let mag: Float
        let tintHex: UInt32
        let a0, ad, e0, ed, i0, idot, l0, ld, w0, wd, o0, od: Double
    }

    private static let earthOrbit = OrbitalElements(
        name: "Earth", mag: 0, tintHex: 0,
        a0: 1.00000261, ad: 0.00000562, e0: 0.01671123, ed: -0.00004392,
        i0: -0.00001531, idot: -0.01294668, l0: 100.46457166, ld: 35999.37244981,
        w0: 102.93768193, wd: 0.32327364, o0: 0.0, od: 0.0
    )

    private static let planetOrbits: [OrbitalElements] = [
        OrbitalElements(name: "Mercury", mag: -0.2, tintHex: 0xE2E8F0, a0: 0.38709927, ad: 0.00000037, e0: 0.20563593, ed: 0.00001906, i0: 7.00497902, idot: -0.00594749, l0: 252.25032350, ld: 149472.67411175, w0: 77.45779628, wd: 0.16047689, o0: 48.33076593, od: -0.12534081),
        OrbitalElements(name: "Venus", mag: -3.9, tintHex: 0xFFFAE0, a0: 0.72333566, ad: 0.00000390, e0: 0.00677672, ed: -0.00004107, i0: 3.39467605, idot: -0.00078890, l0: 181.97909950, ld: 58517.81538729, w0: 131.60246718, wd: 0.00268329, o0: 76.67984255, od: -0.27769418),
        OrbitalElements(name: "Mars", mag: 0.4, tintHex: 0xFF9A6C, a0: 1.52371034, ad: 0.00001847, e0: 0.09339410, ed: 0.00007882, i0: 1.84969142, idot: -0.00813131, l0: -4.55343205, ld: 19140.30268499, w0: -23.94362959, wd: 0.44441088, o0: 49.55953891, od: -0.29257343),
        OrbitalElements(name: "Jupiter", mag: -2.3, tintHex: 0xFFE4B5, a0: 5.20288700, ad: -0.00011607, e0: 0.04838624, ed: -0.00013253, i0: 1.30439695, idot: -0.00183714, l0: 34.39644051, ld: 3034.74612775, w0: 14.72847983, wd: 0.21252668, o0: 100.47390909, od: 0.20469106),
        OrbitalElements(name: "Saturn", mag: 0.5, tintHex: 0xFDE68A, a0: 9.53667594, ad: -0.00125060, e0: 0.05386179, ed: -0.00050991, i0: 2.48599187, idot: 0.00193609, l0: 49.95424423, ld: 1222.49362201, w0: 92.59887831, wd: -0.41897216, o0: 113.66242448, od: -0.28867794),
    ]

    private static func helioXyz(_ el: OrbitalElements, tCenturies: Double) -> (Double, Double, Double) {
        let d2r = Double.pi / 180.0
        let a = el.a0 + el.ad * tCenturies
        let e = el.e0 + el.ed * tCenturies
        let inc = (el.i0 + el.idot * tCenturies) * d2r
        let l = el.l0 + el.ld * tCenturies
        let wBar = el.w0 + el.wd * tCenturies
        let omegaDeg = el.o0 + el.od * tCenturies
        let omega = omegaDeg * d2r
        let w = (wBar - omegaDeg) * d2r
        let m = norm360(l - wBar) * d2r
        var ecc = m
        for _ in 0..<6 {
            ecc -= (ecc - e * sin(ecc) - m) / (1.0 - e * cos(ecc))
        }
        let xp = a * (cos(ecc) - e)
        let yp = a * sqrt(max(1.0 - e * e, 0.0)) * sin(ecc)
        let cw = cos(w), sw = sin(w)
        let cO = cos(omega), sO = sin(omega)
        let cI = cos(inc), sI = sin(inc)
        return (
            (cw * cO - sw * sO * cI) * xp + (-sw * cO - cw * sO * cI) * yp,
            (cw * sO + sw * cO * cI) * xp + (-sw * sO + cw * cO * cI) * yp,
            (sw * sI) * xp + (cw * sI) * yp
        )
    }

    public static func planetPositions(jd: Double) -> [PlanetEphemeris] {
        let t = (jd - 2451545.0) / 36525.0
        let eps = (23.43928 - 0.0130125 * t) * .pi / 180.0
        let (ex, ey, ez) = helioXyz(earthOrbit, tCenturies: t)
        let cEps = cos(eps), sEps = sin(eps)
        return planetOrbits.map { el in
            let (px, py, pz) = helioXyz(el, tCenturies: t)
            let dx = px - ex, dy = py - ey, dz = pz - ez
            let xEq = dx
            let yEq = dy * cEps - dz * sEps
            let zEq = dy * sEps + dz * cEps
            let ra = norm360(atan2(yEq, xEq) * 180.0 / .pi) / 15.0
            let dec = atan2(zEq, hypot(xEq, yEq)) * 180.0 / .pi
            return PlanetEphemeris(name: el.name, raHours: ra, decDeg: dec, mag: el.mag, tintHex: el.tintHex)
        }
    }
}
