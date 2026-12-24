package com.houseconsole.app.core

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import com.houseconsole.app.R
import java.util.Locale

/**
 * English-first regional string & terminology resolver backed by Android `strings.xml`
 * (`values/strings.xml` default AU/UK + `values-en-rUS/strings.xml` US English).
 *
 * Allows runtime switching between US English (`en-US`), Australian English (`en-AU`), and
 * UK English (`en-GB`) inside the app even when the OS system locale is unchanged, while keeping
 * every key externalized in XML resources for straightforward future multi-language expansion.
 */
object HouseStrings {
    const val BASE_ENGLISH = "en"

    fun localeFor(prefs: ResolvedUnitPrefs): Locale =
        if (prefs.isUsEnglish) Locale.US
        else Locale.Builder()
            .setLanguage("en")
            .setRegion(if (prefs.country.equals("GB", ignoreCase = true)) "GB" else "AU")
            .build()

    fun resolveResource(
        context: Context,
        @StringRes resId: Int,
        prefs: ResolvedUnitPrefs = ResolvedUnitPrefs.METRIC,
    ): String {
        val targetLocale = localeFor(prefs)
        val cfg = Configuration(context.resources.configuration)
        cfg.setLocale(targetLocale)
        return runCatching {
            context.createConfigurationContext(cfg).resources.getString(resId)
        }.getOrElse {
            context.getString(resId)
        }
    }

    fun moldWatchHeader(context: Context, prefs: ResolvedUnitPrefs): String =
        resolveResource(context, R.string.mold_watch_header, prefs)

    fun moldRiskHigh(context: Context, prefs: ResolvedUnitPrefs): String =
        resolveResource(context, R.string.mold_risk_high, prefs)

    fun moldWord(prefs: ResolvedUnitPrefs, capitalized: Boolean = false): String =
        when {
            prefs.isUsEnglish && capitalized -> "Mold"
            prefs.isUsEnglish -> "mold"
            capitalized -> "Mould"
            else -> "mould"
        }

    fun colorWord(prefs: ResolvedUnitPrefs, capitalized: Boolean = false): String =
        when {
            prefs.isUsEnglish && capitalized -> "Color"
            prefs.isUsEnglish -> "color"
            capitalized -> "Colour"
            else -> "colour"
        }

    fun favoriteWord(prefs: ResolvedUnitPrefs, capitalized: Boolean = false): String =
        when {
            prefs.isUsEnglish && capitalized -> "Favorite"
            prefs.isUsEnglish -> "favorite"
            capitalized -> "Favourite"
            else -> "favourite"
        }

    fun canceledWord(prefs: ResolvedUnitPrefs, capitalized: Boolean = false): String =
        when {
            prefs.isUsEnglish && capitalized -> "Canceled"
            prefs.isUsEnglish -> "canceled"
            capitalized -> "Cancelled"
            else -> "cancelled"
        }

    fun tabLabelRes(tabName: String): Int? = when (tabName.lowercase(Locale.US)) {
        "overview", "home" -> R.string.tab_overview
        "areas", "rooms" -> R.string.tab_areas
        "climate" -> R.string.tab_climate
        "energy" -> R.string.tab_energy
        "weather" -> R.string.tab_weather
        "lights" -> R.string.tab_lights
        "covers" -> R.string.tab_covers
        "devices" -> R.string.tab_devices
        "cars" -> R.string.tab_cars
        "family" -> R.string.tab_family
        "network" -> R.string.tab_network
        "security" -> R.string.tab_security
        "flows" -> R.string.tab_flows
        "calendar" -> R.string.tab_calendar
        "media" -> R.string.tab_media
        else -> null
    }
}
