package com.houseconsole.app.car

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.ParkedOnlyOnClickListener
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.houseconsole.app.HouseApp
import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.HouseUnits
import com.houseconsole.app.core.HouseholdLivingEngine
import com.houseconsole.app.core.ResolvedUnitPrefs
import com.houseconsole.app.ui.GuestModePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZonedDateTime

/**
 * Android Auto template service (`androidx.car.app`, phone edition only) giving drivers
 * glanceable, list-limit-safe access to Pre-Flight, Arrival Choreography, All Lights Off,
 * Doors & Gates, Climate & EV (unit-aware via [HouseUnits]), and Announce Home TTS presets.
 *
 * Security: Refuses restricted, child, or Guest Mode sessions so children/guests cannot control
 * home locks or garage doors from a shared vehicle head unit.
 */
class HouseCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator {
        return if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            // Includes official Android Auto (gearhead) & AAOS template host signing digests.
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }
    }

    override fun onCreateSession(): Session = HouseCarSession()
}

private class HouseCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen = HouseCarHomeScreen(carContext)
}

private fun CarContext.listLimit(fallback: Int = 6): Int = runCatching {
    getCarService(ConstraintManager::class.java)
        .getContentLimit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST)
        .coerceAtLeast(1)
}.getOrDefault(fallback)

private fun headerOf(title: String, startAction: Action): Header =
    Header.Builder()
        .setTitle(title)
        .setStartHeaderAction(startAction)
        .build()

private fun isSelfAwayFromHome(app: HouseApp): Boolean {
    val selfId = app.ha.currentUser.value?.id
    val entities = app.ha.entities.value
    val person = entities.values.firstOrNull {
        it.domain == "person" && selfId != null && it.str("user_id") == selfId
    } ?: return false
    val st = person.state.lowercase()
    return st == "not_home" || st == "away"
}

private fun guardTemplate(carContext: CarContext): Pair<HouseApp?, Template?> {
    val app = carContext.applicationContext as? HouseApp
    if (app == null || !app.auth.signedIn.value || !app.config.current.setupComplete) {
        return null to MessageTemplate.Builder("Sign in to House Control on your phone first.")
            .setHeader(headerOf("House Control", Action.APP_ICON))
            .build()
    }
    if (GuestModePrefs.load(carContext).active || app.ha.isRestrictedOrChildSession()) {
        return null to MessageTemplate.Builder("Car controls are disabled during Guest or Restricted sessions.")
            .setHeader(headerOf("House Control", Action.APP_ICON))
            .build()
    }
    if (!(app.ha.isAdmin.value || app.ha.policyReady.value)) {
        return null to MessageTemplate.Builder("Connecting to your home…")
            .setHeader(headerOf("House Control", Action.APP_ICON))
            .setLoading(true)
            .build()
    }
    return app to null
}

private abstract class LiveCarScreen(carContext: CarContext) : Screen(carContext) {
    protected val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) {
                val app = carContext.applicationContext as? HouseApp ?: return
                scope.launch {
                    @OptIn(FlowPreview::class)
                    app.ha.entities.debounce(600L).collect { invalidate() }
                }
            }

            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }
}

private class HouseCarHomeScreen(carContext: CarContext) : LiveCarScreen(carContext) {
    override fun onGetTemplate(): Template {
        val (app, blocked) = guardTemplate(carContext)
        if (blocked != null || app == null) return blocked!!

        val cfg = app.config.current
        val entities = app.ha.accessibleEntities()
        val areaOf = app.ha.areaOf.value
        val nowMs = System.currentTimeMillis()
        val homeName = EntityResolver.homeName(cfg, entities)
        val limit = carContext.listLimit()

        val list = ItemList.Builder()
        var count = 0

        val preFlight = HouseholdLivingEngine.evaluatePreFlightCheck(cfg, entities, areaOf, rainSoon = false, nowMs = nowMs)
        val pfSubtitle = if (preFlight.allClear) "Doors locked & appliances safe" else "${preFlight.items.size} items open · Tap to Lock Up"
        if (count < limit) {
            list.addItem(
                Row.Builder()
                    .setTitle(if (preFlight.allClear) "Pre-Flight: All Clear" else "Pre-Flight: Lock Up (${preFlight.allFixCalls.size})")
                    .addText(pfSubtitle)
                    .setOnClickListener {
                        if (preFlight.allFixCalls.isNotEmpty()) {
                            scope.launch {
                                runCatching { app.ha.executeServiceCalls(preFlight.allFixCalls) }
                                    .onSuccess { CarToast.makeText(carContext, "Locked up home", CarToast.LENGTH_SHORT).show() }
                                invalidate()
                            }
                        } else {
                            CarToast.makeText(carContext, "Home is already secured", CarToast.LENGTH_SHORT).show()
                        }
                    }
                    .build(),
            )
            count++
        }

        val arrivePlan = HouseholdLivingEngine.buildArrivalChoreography(
            config = cfg,
            entities = entities,
            isFirstHome = true,
            hourOfDay = ZonedDateTime.now(app.ha.homeZone.value).hour,
        )
        if (arrivePlan.calls.isNotEmpty() && count < limit) {
            list.addItem(
                Row.Builder()
                    .setTitle("I'm Arriving Home")
                    .addText(arrivePlan.label)
                    .setOnClickListener {
                        scope.launch {
                            runCatching { app.ha.executeServiceCalls(arrivePlan.calls) }
                                .onSuccess { CarToast.makeText(carContext, arrivePlan.label, CarToast.LENGTH_SHORT).show() }
                            invalidate()
                        }
                    }
                    .build(),
            )
            count++
        }

        val activeLights = entities.values.filter {
            it.domain == "light" &&
                it.available &&
                it.on &&
                !it.attrs.containsKey("entity_id") &&
                !EntityResolver.isEvEntity(cfg, it.id)
        }
        if (count < limit) {
            list.addItem(
                Row.Builder()
                    .setTitle("All Lights Off")
                    .addText(if (activeLights.isEmpty()) "No indoor lights on" else "${activeLights.size} light(s) on · Tap to turn off")
                    .setOnClickListener {
                        if (activeLights.isEmpty()) {
                            CarToast.makeText(carContext, "All lights are already off", CarToast.LENGTH_SHORT).show()
                        } else {
                            scope.launch {
                                var ok = 0
                                activeLights.forEach { light ->
                                    if (runCatching { app.ha.callService("light", "turn_off", light.id) }.isSuccess) ok++
                                }
                                CarToast.makeText(carContext, "Turned off $ok light(s)", CarToast.LENGTH_SHORT).show()
                                invalidate()
                            }
                        }
                    }
                    .build(),
            )
            count++
        }

        if (count < limit) {
            list.addItem(
                Row.Builder()
                    .setTitle("Doors & Gates")
                    .addText("Garage doors, gates & locks")
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(HouseCarEntryScreen(carContext)) }
                    .build(),
            )
            count++
        }

        if (count < limit) {
            list.addItem(
                Row.Builder()
                    .setTitle("Climate & EV")
                    .addText("EV charge, range & climate zones")
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(HouseCarClimateEvScreen(carContext)) }
                    .build(),
            )
            count++
        }

        if (count < limit) {
            list.addItem(
                Row.Builder()
                    .setTitle("Announce Home")
                    .addText("Send quick voice announcements")
                    .setBrowsable(true)
                    .setOnClickListener { screenManager.push(HouseCarAnnounceScreen(carContext)) }
                    .build(),
            )
        }

        return ListTemplate.Builder()
            .setHeader(headerOf(homeName, Action.APP_ICON))
            .setSingleList(list.build())
            .build()
    }
}

private class HouseCarEntryScreen(carContext: CarContext) : LiveCarScreen(carContext) {
    override fun onGetTemplate(): Template {
        val (app, blocked) = guardTemplate(carContext)
        if (blocked != null || app == null) return blocked!!

        val cfg = app.config.current
        val entities = app.ha.accessibleEntities()
        val limit = carContext.listLimit()
        val list = ItemList.Builder()
        var count = 0

        val covers = entities.values.filter {
            it.domain == "cover" &&
                it.available &&
                !EntityResolver.isEvEntity(cfg, it.id) &&
                (it.str("device_class") in setOf("garage", "gate") || "garage" in it.id.lowercase() || "gate" in it.id.lowercase())
        }.sortedBy { it.name.lowercase() }

        for (cover in covers) {
            if (count >= limit) break
            val isOpen = cover.state in setOf("open", "opening")
            list.addItem(
                Row.Builder()
                    .setTitle("${cover.name}: ${cover.state.replaceFirstChar(Char::uppercase)}")
                    .addText(if (isOpen) "Tap to close" else "Requires parked confirmation")
                    .setOnClickListener {
                        if (isOpen) {
                            scope.launch {
                                runCatching { app.ha.callService("cover", "close_cover", cover.id) }
                                    .onSuccess { CarToast.makeText(carContext, "${cover.name} closing", CarToast.LENGTH_SHORT).show() }
                                invalidate()
                            }
                        } else {
                            screenManager.push(
                                HouseCarConfirmActionScreen(
                                    carContext = carContext,
                                    title = "Open ${cover.name}?",
                                    message = "Confirm you are parked and clear to open ${cover.name}.",
                                    confirmLabel = "Open",
                                    domain = "cover",
                                    service = "open_cover",
                                    entityId = cover.id,
                                    successToast = "${cover.name} opening",
                                ),
                            )
                        }
                    }
                    .build(),
            )
            count++
        }

        val locks = entities.values
            .filter { it.domain == "lock" && it.available && !EntityResolver.isEvEntity(cfg, it.id) }
            .sortedBy { it.name.lowercase() }

        for (lock in locks) {
            if (count >= limit) break
            val isLocked = lock.state == "locked"
            list.addItem(
                Row.Builder()
                    .setTitle("${lock.name}: ${if (isLocked) "Locked" else "Unlocked"}")
                    .addText(if (isLocked) "Requires parked confirmation" else "Tap to lock")
                    .setOnClickListener {
                        if (!isLocked) {
                            scope.launch {
                                runCatching { app.ha.callService("lock", "lock", lock.id) }
                                    .onSuccess { CarToast.makeText(carContext, "${lock.name} locked", CarToast.LENGTH_SHORT).show() }
                                invalidate()
                            }
                        } else {
                            screenManager.push(
                                HouseCarConfirmActionScreen(
                                    carContext = carContext,
                                    title = "Unlock ${lock.name}?",
                                    message = "Confirm you are parked and want to unlock ${lock.name}.",
                                    confirmLabel = "Unlock",
                                    domain = "lock",
                                    service = "unlock",
                                    entityId = lock.id,
                                    successToast = "${lock.name} unlocked",
                                ),
                            )
                        }
                    }
                    .build(),
            )
            count++
        }

        if (count == 0) {
            return MessageTemplate.Builder("No garage doors, gates, or locks found.")
                .setHeader(headerOf("Doors & Gates", Action.BACK))
                .build()
        }

        return ListTemplate.Builder()
            .setHeader(headerOf("Doors & Gates", Action.BACK))
            .setSingleList(list.build())
            .build()
    }
}

private class HouseCarConfirmActionScreen(
    carContext: CarContext,
    private val title: String,
    private val message: String,
    private val confirmLabel: String,
    private val domain: String,
    private val service: String,
    private val entityId: String,
    private val successToast: String,
) : Screen(carContext) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) {
                scope.cancel()
            }
        })
    }

    override fun onGetTemplate(): Template {
        val (app, blocked) = guardTemplate(carContext)
        if (blocked != null || app == null) return blocked!!

        if (isSelfAwayFromHome(app)) {
            val backAction = Action.Builder()
                .setTitle("OK")
                .setOnClickListener { screenManager.pop() }
                .build()
            return MessageTemplate.Builder("You appear to be away from home. Confirm unlocks or garage opens on your phone instead.")
                .setHeader(headerOf(title, Action.BACK))
                .addAction(backAction)
                .build()
        }

        val confirmAction = Action.Builder()
            .setTitle(confirmLabel)
            .setOnClickListener(
                ParkedOnlyOnClickListener.create {
                    scope.launch {
                        val (freshApp, freshBlocked) = guardTemplate(carContext)
                        if (freshBlocked == null && freshApp != null && !isSelfAwayFromHome(freshApp)) {
                            runCatching { freshApp.ha.callService(domain, service, entityId) }
                                .onSuccess { CarToast.makeText(carContext, successToast, CarToast.LENGTH_SHORT).show() }
                                .onFailure { CarToast.makeText(carContext, "Action failed", CarToast.LENGTH_SHORT).show() }
                        }
                        screenManager.pop()
                    }
                },
            )
            .build()

        val cancelAction = Action.Builder()
            .setTitle("Cancel")
            .setOnClickListener { screenManager.pop() }
            .build()

        return MessageTemplate.Builder(message)
            .setHeader(headerOf(title, Action.BACK))
            .addAction(confirmAction)
            .addAction(cancelAction)
            .build()
    }
}

private class HouseCarClimateEvScreen(carContext: CarContext) : LiveCarScreen(carContext) {
    override fun onGetTemplate(): Template {
        val (app, blocked) = guardTemplate(carContext)
        if (blocked != null || app == null) return blocked!!

        val cfg = app.config.current
        val entities = app.ha.accessibleEntities()
        val unitPrefs = ResolvedUnitPrefs.resolve(cfg, app.ha.unitSystem.value)
        val limit = carContext.listLimit()
        val list = ItemList.Builder()
        var count = 0

        val evs = cfg.entities.resolvedEvs()
        for ((idx, ev) in evs.withIndex()) {
            if (count >= limit) break
            val bat = ev.batteryLevel.takeIf { it.isNotBlank() }?.let { entities[it]?.state }
            val rngEnt = ev.range.takeIf { it.isNotBlank() }?.let { entities[it] }
            val rngText = rngEnt?.state?.toDoubleOrNull()?.let { raw ->
                val unit = rngEnt.str("unit_of_measurement")
                val km = HouseUnits.distanceToKm(raw, unit, haDefaultIsMiles = unitPrefs.isImperialDistance && unit.isNullOrBlank())
                HouseUnits.formatDistanceKm(km, imperial = unitPrefs.isImperialDistance)
            }
            val climId = ev.climate.takeIf { it.isNotBlank() && it in entities }
            val statusText = listOfNotNull(
                bat?.let { "$it%" },
                rngText,
                climId?.let { if (entities[it]?.state == "off") "Cabin Off" else "Cabin On" },
            ).joinToString(" · ").ifBlank { "Ready" }
            list.addItem(
                Row.Builder()
                    .setTitle(ev.name.ifBlank { "EV ${idx + 1}" })
                    .addText(statusText)
                    .apply {
                        if (climId != null) {
                            val cOn = entities[climId]?.state != "off"
                            setOnClickListener {
                                scope.launch {
                                    val svc = if (cOn) "turn_off" else "turn_on"
                                    runCatching { app.ha.callService("climate", svc, climId) }
                                        .onSuccess { CarToast.makeText(carContext, "EV cabin ${if (cOn) "off" else "conditioning"}", CarToast.LENGTH_SHORT).show() }
                                    invalidate()
                                }
                            }
                        }
                    }
                    .build(),
            )
            count++
        }

        val climates = entities.values
            .filter { it.domain == "climate" && it.available && !EntityResolver.isEvEntity(cfg, it.id) }
            .sortedBy { it.name.lowercase() }

        for (cl in climates) {
            if (count >= limit) break
            val curC = cl.double("current_temperature")?.let { HouseUnits.entityTempToC(it, cl, unitPrefs.haIsFahrenheit) }
            val targetC = cl.double("temperature")?.let { HouseUnits.entityTempToC(it, cl, unitPrefs.haIsFahrenheit) }
            val curStr = curC?.let { HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 0, includeUnit = true) }
                ?: cl.state.replaceFirstChar(Char::uppercase)
            val tgtStr = targetC?.let { " → ${HouseUnits.formatCanonicalTempC(it, unitPrefs, decimals = 0, includeUnit = true)}" }.orEmpty()
            val isOff = cl.state.equals("off", ignoreCase = true)
            list.addItem(
                Row.Builder()
                    .setTitle(cl.name)
                    .addText("$curStr$tgtStr · ${cl.state.replaceFirstChar(Char::uppercase)}")
                    .setOnClickListener {
                        scope.launch {
                            val modes = cl.strings("hvac_modes").map { it.lowercase() }
                            val nextMode = if (isOff) (modes.firstOrNull { it != "off" } ?: "heat_cool") else "off"
                            runCatching {
                                app.ha.callService("climate", "set_hvac_mode", cl.id, buildJsonObject { put("hvac_mode", nextMode) })
                            }.onSuccess {
                                CarToast.makeText(carContext, "${cl.name}: ${nextMode.replaceFirstChar(Char::uppercase)}", CarToast.LENGTH_SHORT).show()
                            }
                            invalidate()
                        }
                    }
                    .build(),
            )
            count++
        }

        if (count == 0) {
            return MessageTemplate.Builder("No EVs or climate zones configured.")
                .setHeader(headerOf("Climate & EV", Action.BACK))
                .build()
        }

        return ListTemplate.Builder()
            .setHeader(headerOf("Climate & EV", Action.BACK))
            .setSingleList(list.build())
            .build()
    }
}

private class HouseCarAnnounceScreen(carContext: CarContext) : LiveCarScreen(carContext) {
    private val presets = listOf(
        "I'm 5 minutes away from home.",
        "Could someone open the garage door?",
        "I've arrived home safely.",
        "Heading out now, see you soon.",
    )

    override fun onGetTemplate(): Template {
        val (app, blocked) = guardTemplate(carContext)
        if (blocked != null || app == null) return blocked!!

        val limit = carContext.listLimit()
        val list = ItemList.Builder()
        presets.take(limit).forEach { phrase ->
            list.addItem(
                Row.Builder()
                    .setTitle(phrase)
                    .addText("Tap to announce on home speakers")
                    .setOnClickListener {
                        scope.launch {
                            val ents = app.ha.accessibleEntities()
                            val tts = EntityResolver.primaryTtsEntity(ents)
                            val speaker = EntityResolver.intercomSpeakers(
                                config = app.config.current,
                                entities = ents,
                                platformOf = app.ha.platformOf.value,
                                deviceOf = app.ha.deviceOf.value,
                                areaOf = app.ha.areaOf.value,
                                includeGroups = false,
                            ).firstOrNull()
                            if (tts != null && speaker != null) {
                                runCatching {
                                    app.ha.callService(
                                        "tts",
                                        "speak",
                                        tts.id,
                                        buildJsonObject {
                                            put("media_player_entity_id", speaker.id)
                                            put("message", phrase)
                                        },
                                    )
                                }.onSuccess {
                                    CarToast.makeText(carContext, "Announced on ${speaker.name}", CarToast.LENGTH_SHORT).show()
                                }.onFailure {
                                    CarToast.makeText(carContext, "Announcement failed", CarToast.LENGTH_SHORT).show()
                                }
                            } else {
                                CarToast.makeText(carContext, "No TTS speaker configured", CarToast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .build(),
            )
        }

        return ListTemplate.Builder()
            .setHeader(headerOf("Announce Home", Action.BACK))
            .setSingleList(list.build())
            .build()
    }
}
