import Foundation

/// Centralized English-first regional string & terminology helper backed by Apple String Catalogs
/// (`Localizable.xcstrings`), ready for future non-English language packs while supporting
/// immediate regional US (`en-US`) vs AU/GB (`en-AU`/`en-GB`) spelling selection.
public enum HouseStrings {
    public static func localized(_ key: String, fallback: String? = nil) -> String {
        #if canImport(Darwin)
        return Bundle.module.localizedString(forKey: key, value: fallback ?? key, table: nil)
        #else
        return fallback ?? key
        #endif
    }

    public static func moldWatchHeader(prefs: ResolvedUnitPrefs) -> String {
        prefs.isUsEnglish ? "MOLD & CONDENSATION WATCH" : "MOULD & CONDENSATION WATCH"
    }

    public static func moldRiskHigh(prefs: ResolvedUnitPrefs) -> String {
        prefs.isUsEnglish ? "MOLD & CONDENSATION RISK · HIGH" : "MOULD & CONDENSATION RISK · HIGH"
    }

    public static func moldWord(prefs: ResolvedUnitPrefs, capitalized: Bool = false) -> String {
        if prefs.isUsEnglish {
            return capitalized ? "Mold" : "mold"
        }
        return capitalized ? "Mould" : "mould"
    }

    public static func colorWord(prefs: ResolvedUnitPrefs, capitalized: Bool = false) -> String {
        if prefs.isUsEnglish {
            return capitalized ? "Color" : "color"
        }
        return capitalized ? "Colour" : "colour"
    }

    public static func favoriteWord(prefs: ResolvedUnitPrefs, capitalized: Bool = false) -> String {
        if prefs.isUsEnglish {
            return capitalized ? "Favorite" : "favorite"
        }
        return capitalized ? "Favourite" : "favourite"
    }

    public static func canceledWord(prefs: ResolvedUnitPrefs, capitalized: Bool = false) -> String {
        if prefs.isUsEnglish {
            return capitalized ? "Canceled" : "canceled"
        }
        return capitalized ? "Cancelled" : "cancelled"
    }
}
