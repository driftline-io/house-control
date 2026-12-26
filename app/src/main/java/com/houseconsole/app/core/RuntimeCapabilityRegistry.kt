package com.houseconsole.app.core

import com.houseconsole.app.ambient.AmbientPerfPolicy
import com.houseconsole.app.assistant.VoiceSatellitePolicy
import com.houseconsole.app.audio.LocalSoundMonitor
import com.houseconsole.app.kiosk.BatteryLimiterPolicy
import com.houseconsole.app.kiosk.FleetProfile
import com.houseconsole.app.kiosk.RemoteAdminRouter
import com.houseconsole.app.positioning.RoomConsensusEngine
import com.houseconsole.app.ui.CompassNavPolicy
import java.time.LocalDate

/**
 * #2.5 Runtime Capability Registry:
 * Single observable inventory reporting which local engines/policies are configured and active,
 * surfaced inside Settings diagnostics so nothing runs silently or blindly.
 */
data class CapabilityStatus(
    val id: String,
    val label: String,
    val enabled: Boolean,
    val summary: String,
)

object RuntimeCapabilityRegistry {
    fun snapshot(
        config: AppConfig,
        soundMonitor: LocalSoundMonitor? = null,
        ambientActive: Boolean = false,
        batteryPct: Int = 100,
        plugIsOn: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): List<CapabilityStatus> {
        val ec = config.entities
        val perf = AmbientPerfPolicy.decide(ambientActive, config = config.entities.ambientPerf)
        val batAction = BatteryLimiterPolicy.decide(batteryPct, plugIsOn, ec.batteryLimiter)
        val alarmSummary = AlarmAndTimerPolicy.ambientSummary(ec.homeAlarms, ec.homeTimers, nowMs)
        val localeHome = LocalizationStrings.t("home", ec.uiLocale)
        val visCount = ModuleVisibilityPolicy.visibleTabs(
            ec.autoHideEmptyModules,
            HomeModuleAvailability(hasLights = true, hasClimate = true, hasEnergy = true, hasCameras = true),
            listOf("overview", "areas", "lights", "climate", "energy", "cameras", "settings"),
        ).size
        val rtcSummary = RtcPrivacyPolicy.privacySummary(ec.rtcPrivacy)
        val sampleDist = PlacesPolicy.formatDistance(0.0)
        val compassHint = if (CompassNavPolicy.resolveSwipe(0f, 0f, 70f, ec.compassNav) == null) "Ready" else "Active"
        val wakeReady = VoiceSatellitePolicy.matchesWakeWord(ec.voiceSatellite.wakeWord, ec.voiceSatellite.wakeWord)
        val roomEntity = RoomConsensusEngine.haEntityId(config.homeName)
        val powerCost = VirtualPowerEngine.formatCostBadge(0.0, ec.tariff.importWindows.firstOrNull()?.ratePerKwh ?: 0.30)
        val adminAuthState = if (RemoteAdminRouter.isAuthorized(null, ec.remoteAdmin)) "Open" else "Protected"
        val wasteCount = ec.wasteBins.size
        val upkeepCount = ec.upkeepTasks.size
        val fleet = FleetProfile(group = ec.remoteAdmin.fleetGroup, theme = "auto", updatedAtMs = nowMs)
        val qh = QuietHoursPolicy.formatWindow(ec.quietHours)

        return listOf(
            CapabilityStatus(
                "sound_monitor",
                "On-Device Sound Monitor",
                ec.soundMonitor.enabled,
                if (soundMonitor?.running?.value == true) "Listening (${ec.soundMonitor.mode})" else "Standby (${ec.soundMonitor.mode})",
            ),
            CapabilityStatus("quiet_hours", "Quiet Hours", ec.quietHours.enabled, qh),
            CapabilityStatus("remote_admin", "Remote Web Admin", ec.remoteAdmin.enabled, "Port ${ec.remoteAdmin.port} · $adminAuthState · ${fleet.group}"),
            CapabilityStatus("alarms_timers", "Alarms & Multi-Timers", ec.homeAlarms.isNotEmpty() || ec.homeTimers.isNotEmpty(), alarmSummary ?: "No active timers"),
            CapabilityStatus("voice_satellite", "Voice Satellite", ec.voiceSatellite.enabled, if (wakeReady) "Wake word: ${ec.voiceSatellite.wakeWord}" else "Not set"),
            CapabilityStatus("compass_nav", "Edge-Swipe Navigation", ec.compassNav.enabled, compassHint),
            CapabilityStatus("battery_limiter", "Battery Charge Limiter", ec.batteryLimiter.enabled, "${ec.batteryLimiter.minPercent}–${ec.batteryLimiter.maxPercent}% · ${batAction.name}"),
            CapabilityStatus("ambient_perf", "Ambient CPU/GPU Optimizer", ec.ambientPerf.pauseDashboardRendering, "Target ${perf.targetFps} fps · ${perf.telemetryIntervalMs / 1000}s poll"),
            CapabilityStatus("virtual_power", "Virtual Power Modeling", ec.virtualPowerProfiles.isNotEmpty(), "${ec.virtualPowerProfiles.size} profiles · base $powerCost"),
            CapabilityStatus("places", "Place Labels & GPS Filter", ec.places.enabled, "${ec.places.mapProvider.uppercase()} · origin $sampleDist"),
            CapabilityStatus("module_visibility", "Auto-Hide Empty Modules", ec.autoHideEmptyModules, "$visCount tabs visible"),
            CapabilityStatus("i18n", "Localization", true, "${ec.uiLocale.uppercase()} ($localeHome)"),
            CapabilityStatus("room_consensus", "Room Presence Consensus", ec.presenceConsensus.enabled, "$roomEntity · ±${ec.presenceConsensus.hysteresisDbm} dB"),
            CapabilityStatus("rtc_privacy", "Call Privacy", ec.rtcPrivacy.localOnly, rtcSummary),
            CapabilityStatus("waste_and_upkeep", "Household Schedule", wasteCount > 0 || upkeepCount > 0, "$wasteCount bins · $upkeepCount tasks · ${LocalDate.now()}"),
        )
    }
}
