package com.houseconsole.wear.surfaces

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.houseconsole.wear.R
import com.houseconsole.wear.WearMainActivity
import com.houseconsole.wear.core.WearDomainResolver
import com.houseconsole.wear.wearApp
import kotlin.math.roundToInt

private fun Context.openWatchRouteIntent(route: String, reqCode: Int): PendingIntent {
    val intent = Intent(this, WearMainActivity::class.java).apply {
        putExtra(WearMainActivity.EXTRA_ROUTE, route)
    }
    return PendingIntent.getActivity(
        this,
        reqCode,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

private fun plain(text: String) = PlainComplicationText.Builder(text).build()

private fun Context.brandMonoIcon(): MonochromaticImage =
    MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_brand_mark)).build()

/** Watch Face Complication: Home Battery % & Live Solar/Load. */
class EnergyComplicationService : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildEnergyData(type, soc = 84f, solarText = "4.2 kW", loadText = "1.6 kW")

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val snap = applicationContext.wearApp.store.currentGlance
        return buildEnergyData(
            type = request.complicationType,
            soc = snap.batterySoc?.toFloat()?.coerceIn(0f, 100f),
            solarText = WearDomainResolver.formatKw(snap.solarKw),
            loadText = WearDomainResolver.formatKw(snap.loadKw),
        )
    }

    private fun buildEnergyData(type: ComplicationType, soc: Float?, solarText: String, loadText: String): ComplicationData? {
        val tap = openWatchRouteIntent("energy", 101)
        val socText = soc?.let { "${it.roundToInt()}%" } ?: solarText
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                value = soc ?: 0f,
                min = 0f,
                max = 100f,
                contentDescription = plain("Home battery $socText"),
            )
                .setText(plain(socText))
                .setTitle(plain("Bat"))
                .setMonochromaticImage(brandMonoIcon())
                .setTapAction(tap)
                .build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                text = plain(socText),
                contentDescription = plain("Home energy $socText"),
            )
                .setTitle(plain("Energy"))
                .setMonochromaticImage(brandMonoIcon())
                .setTapAction(tap)
                .build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                text = plain("Bat $socText · Sol $solarText"),
                contentDescription = plain("Home battery $socText, solar $solarText, load $loadText"),
            )
                .setTitle(plain("Load $loadText"))
                .setMonochromaticImage(brandMonoIcon())
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}

/** Watch Face Complication: EV Battery % & Range. */
class EvComplicationService : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildEvData(type, name = "EV", pct = 78f, rangeVal = 360, rangeUnit = "km", state = "Parked")

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val snap = applicationContext.wearApp.store.currentGlance
        val rawRange = snap.evRangeKm
        val useMi = snap.isImperialDistance && snap.evRangeUnit == "km"
        val rangeVal = rawRange?.let { (if (useMi) it * 0.621371 else it).roundToInt() }
        val rangeUnit = if (useMi) "mi" else snap.evRangeUnit
        return buildEvData(
            type = request.complicationType,
            name = snap.evName ?: "EV",
            pct = snap.evBatteryPct?.toFloat()?.coerceIn(0f, 100f),
            rangeVal = rangeVal,
            rangeUnit = rangeUnit,
            state = snap.evState ?: "—",
        )
    }

    private fun buildEvData(type: ComplicationType, name: String, pct: Float?, rangeVal: Int?, rangeUnit: String, state: String): ComplicationData? {
        val tap = openWatchRouteIntent("ev", 102)
        val pctText = pct?.let { "${it.roundToInt()}%" } ?: "—"
        val rangeText = rangeVal?.let { "$it $rangeUnit" } ?: state
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                value = pct ?: 0f,
                min = 0f,
                max = 100f,
                contentDescription = plain("$name battery $pctText"),
            )
                .setText(plain(pctText))
                .setTitle(plain(name.take(8)))
                .setMonochromaticImage(brandMonoIcon())
                .setTapAction(tap)
                .build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                text = plain(pctText),
                contentDescription = plain("$name $pctText"),
            )
                .setTitle(plain(name.take(8)))
                .setMonochromaticImage(brandMonoIcon())
                .setTapAction(tap)
                .build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                text = plain("$name $pctText · $rangeText"),
                contentDescription = plain("$name $pctText, $rangeText"),
            )
                .setTitle(plain(state))
                .setMonochromaticImage(brandMonoIcon())
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}

/** Watch Face Complication: Home Status (Indoor Temp, Lights, Lock). */
class HomeStatusComplicationService : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        buildStatusData(type, tempText = "22°", lightsOn = 3, locked = true)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val snap = applicationContext.wearApp.store.currentGlance
        val temp = (snap.indoorTempC ?: snap.weatherTempC)?.let { "${it.roundToInt()}°" } ?: "—"
        return buildStatusData(request.complicationType, temp, snap.lightsOn, snap.primaryLockLocked)
    }

    private fun buildStatusData(type: ComplicationType, tempText: String, lightsOn: Int, locked: Boolean?): ComplicationData? {
        val tap = openWatchRouteIntent("home", 103)
        val lockStr = when (locked) {
            true -> "Locked"
            false -> "Unlocked"
            null -> "$lightsOn lit"
        }
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                text = plain(tempText),
                contentDescription = plain("Home $tempText, $lightsOn lights on"),
            )
                .setTitle(plain("$lightsOn lit"))
                .setMonochromaticImage(brandMonoIcon())
                .setTapAction(tap)
                .build()
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                text = plain("$tempText · $lightsOn lit · $lockStr"),
                contentDescription = plain("Home $tempText, $lightsOn lights on, $lockStr"),
            )
                .setTitle(plain("House"))
                .setMonochromaticImage(brandMonoIcon())
                .setTapAction(tap)
                .build()
            else -> null
        }
    }
}
