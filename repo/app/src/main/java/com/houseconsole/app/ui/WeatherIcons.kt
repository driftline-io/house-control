package com.houseconsole.app.ui

import androidx.compose.ui.graphics.vector.ImageVector

/** HA weather states to the console's mdi icons (weather-tab.js ICONS). */
object WeatherIcons {
    fun name(state: String?) = when (state) {
        "sunny" -> "weather-sunny"; "clear-night" -> "weather-night"; "partlycloudy" -> "weather-partly-cloudy"; "partlycloudy-night" -> "weather-night-partly-cloudy"
        "cloudy" -> "weather-cloudy"; "rainy" -> "weather-rainy"; "pouring" -> "weather-pouring"; "lightning-rainy" -> "weather-lightning-rainy"; "lightning" -> "weather-lightning"
        "snowy" -> "weather-snowy"; "snowy-rainy" -> "weather-snowy-rainy"; "hail" -> "weather-hail"; "fog" -> "weather-fog"; "windy" -> "weather-windy"
        "windy-variant" -> "weather-windy-variant"; "exceptional" -> "alert-circle-outline"; else -> "weather-cloudy"
    }
    fun of(state: String?): ImageVector = MdiIcons.of(name(state))
}
