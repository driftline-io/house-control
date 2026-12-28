package com.houseconsole.wear.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal object WearHaGlanceBuilder {
    fun computeLiveSnapshot(
        cur: WearLiveState,
        rawEntities: Map<String, WearEntity>,
        rawAreas: List<WearArea>,
        rawAreaOf: Map<String, String>,
        rawHidden: Set<String>,
        rawLabelsOf: Map<String, Set<String>>,
    ): WearLiveState {
        val user = cur.currentUser
        val shared = cur.sharedConfig
        val policy = WearAccessControl.resolveActivePolicy(
            userId = user?.id,
            userName = user?.name,
            isAdmin = user?.isAdmin == true,
            policies = shared.entities.userAccessPolicies,
        )
        val selfPersonId = rawEntities.values.firstOrNull { it.domain == "person" && it.str("user_id") == user?.id }?.id
        val role = WearAccessControl.resolvePersonRole(selfPersonId, rawLabelsOf, rawEntities)
        val isChild = user?.isAdmin != true && role == WearPersonRole.CHILD
        val nonHidden = rawEntities.filterKeys { it !in rawHidden || it.startsWith("person.") }
        val visibleEntities = if (user == null || (!user.isAdmin && !cur.policyReady)) {
            emptyMap()
        } else {
            WearAccessControl.filterEntities(nonHidden, rawAreaOf, policy, isRestrictedChild = isChild, config = shared.entities)
        }
        val visibleAreas = if (user == null || (!user.isAdmin && !cur.policyReady)) {
            emptyList()
        } else {
            WearAccessControl.filterAreas(rawAreas, policy)
        }
        return cur.copy(
            entities = rawEntities,
            visibleEntities = visibleEntities,
            areas = rawAreas,
            visibleAreas = visibleAreas,
            areaOf = rawAreaOf,
            labelsOf = rawLabelsOf,
            activePolicy = policy,
            personRole = role,
        )
    }

    fun resolveActiveHaUrl(store: WearConfigStore, noRedirectHttp: OkHttpClient): String {
        val cfg = store.currentConfig
        val lan = cfg.haLocalUrl
        val remote = cfg.haRemoteUrl
        if (lan.isBlank()) return remote
        if (remote.isBlank()) return lan
        val quick = noRedirectHttp.newBuilder()
            .connectTimeout(900, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .build()
        val lanOk = runCatching {
            quick.newCall(Request.Builder().url("$lan/manifest.json").build()).execute().use { res ->
                res.code == 200 && res.body.string().contains("Home Assistant", ignoreCase = true)
            }
        }.getOrDefault(false)
        return if (lanOk) lan else remote
    }

    fun fetchAndRefreshToken(
        store: WearConfigStore,
        noRedirectHttp: OkHttpClient,
        json: Json,
        activeBase: String,
    ): Pair<String, Long> {
        val refresh = store.refreshToken() ?: throw IllegalStateException("Signed out")
        val cfg = store.currentConfig
        val authBase = cfg.haAuthBase.ifBlank { activeBase }
        if (!WearUrlPolicy.isLocalAddress(authBase) && !authBase.startsWith("https://", ignoreCase = true)) {
            throw IOException("Remote OAuth refresh requires HTTPS")
        }
        val body = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refresh)
            .add("client_id", cfg.oauthClientId)
            .build()
        noRedirectHttp.newCall(Request.Builder().url("$authBase/auth/token").post(body).build()).execute().use { res ->
            val text = res.body.string()
            if (res.code == 400) {
                store.clearCredentials()
                throw IllegalStateException("Session expired — sync from phone")
            }
            if (!res.isSuccessful) throw IOException("Token refresh HTTP ${res.code}")
            val obj = json.parseToJsonElement(text).jsonObject
            val next = obj.str("access_token") ?: throw IOException("Missing access_token")
            val expSec = obj["expires_in"]?.jsonPrimitive?.longOrNull ?: 1800L
            val expiryMs = System.currentTimeMillis() + expSec * 1000L
            store.saveCachedAccessToken(next)
            return next to expiryMs
        }
    }

    suspend fun runAssist(
        text: String,
        isRestricted: Boolean,
        sendText: (String) -> Unit,
        ids: AtomicInteger,
        pending: ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>,
        eventSubs: ConcurrentHashMap<Int, (JsonObject) -> Unit>,
    ): WearAssistReply {
        if (isRestricted) return WearAssistReply("Assist is unavailable for this account.", false)
        val subId = ids.getAndIncrement()
        val ack = CompletableDeferred<JsonElement>()
        val reply = CompletableDeferred<WearAssistReply>()
        pending[subId] = ack
        eventSubs[subId] = { ev ->
            when (ev.str("type")) {
                "intent-end" -> {
                    val resp = ev["data"]?.asObj()?.get("intent_output")?.asObj()?.get("response")?.asObj()
                    val speech = resp?.get("speech")?.asObj()?.get("plain")?.asObj()?.str("speech")?.trim().orEmpty()
                    val rType = resp?.str("response_type").orEmpty()
                    val ok = rType != "error" && speech.isNotEmpty()
                    if (!reply.isCompleted) reply.complete(WearAssistReply(speech.ifBlank { "Done" }, ok))
                }
                "error" -> {
                    val msg = ev["data"]?.asObj()?.str("message") ?: "Assist error"
                    if (!reply.isCompleted) reply.complete(WearAssistReply(msg, false))
                }
                "run-end" -> {
                    if (!reply.isCompleted) reply.complete(WearAssistReply("Done", true))
                }
            }
        }
        return try {
            sendText(
                buildJsonObject {
                    put("id", subId)
                    put("type", "assist_pipeline/run")
                    put("start_stage", "intent")
                    put("end_stage", "intent")
                    put("input", buildJsonObject { put("text", text) })
                }.toString(),
            )
            withTimeout(8_000) { ack.await() }
            pending.remove(subId)
            withTimeout(12_000) { reply.await() }
        } catch (e: Throwable) {
            WearAssistReply(e.message ?: "Assist timed out", false)
        } finally {
            pending.remove(subId)
            eventSubs.remove(subId)
        }
    }

    suspend fun fetchSharedConfigWithStatus(
        callWs: suspend (String, JsonObject) -> JsonElement,
        json: Json,
    ): Pair<WearSharedHomeConfig?, Boolean> {
        val result = runCatching {
            val doc = callWs(
                "lovelace/config",
                buildJsonObject { put("url_path", WearSyncContract.HA_CONFIG_STORAGE_URL_PATH) },
            ).asObj()
            val raw = doc?.get("house_console_config")
            when (raw) {
                is JsonObject -> json.decodeFromString<WearSharedHomeConfig>(raw.toString())
                is JsonPrimitive -> if (raw.isString && raw.content.isNotBlank()) {
                    json.decodeFromString<WearSharedHomeConfig>(raw.content)
                } else null
                else -> null
            }
        }
        if (result.isSuccess) return result.getOrNull() to true
        val msg = result.exceptionOrNull()?.message.orEmpty()
        val legitimatelyAbsent = msg.contains("config_not_found", ignoreCase = true) ||
            msg.contains("not_found", ignoreCase = true)
        return null to legitimatelyAbsent
    }

    suspend fun fetchSharedConfig(
        callWs: suspend (String, JsonObject) -> JsonElement,
        json: Json,
    ): WearSharedHomeConfig? = fetchSharedConfigWithStatus(callWs, json).first
    fun buildGlance(s: WearLiveState): WearGlanceSnapshot {
        val cfg = s.sharedConfig.entities
        val lights = s.visibleEntities.values.filter { it.domain == "light" && it.attrs["entity_id"] == null && it.available }
        val allowSecurity = !s.isLockedDown && WearAccessControl.isTabAllowed("Security", s.activePolicy)
        val allowEnergy = !s.isLockedDown && WearAccessControl.isTabAllowed("Energy", s.activePolicy)
        val allowEv = !s.isLockedDown && WearAccessControl.isTabAllowed("Vehicles", s.activePolicy)
        val allowWeather = WearAccessControl.isTabAllowed("Weather", s.activePolicy)
        val sec = if (allowSecurity) WearDomainResolver.security(s.visibleEntities, cfg) else WearSecuritySummary()
        val lock = sec.locks.firstOrNull()
        val energy = if (allowEnergy) WearDomainResolver.energy(s.visibleEntities, cfg) else WearEnergySummary()
        val ev = if (allowEv) WearDomainResolver.vehicles(s.visibleEntities, cfg).firstOrNull() else null
        val fam = WearDomainResolver.family(s.visibleEntities, cfg)
        return WearGlanceSnapshot(
            homeName = s.homeName,
            updatedAtMs = System.currentTimeMillis(),
            isOnline = s.link == WearLinkState.Online,
            lightsOn = lights.count { it.isOn },
            lightsTotal = lights.size,
            indoorTempC = WearDomainResolver.indoorTemp(s.visibleEntities, cfg),
            weatherTempC = if (allowWeather) WearDomainResolver.weatherTemp(s.visibleEntities, cfg) else null,
            primaryLockId = lock?.id,
            primaryLockName = lock?.name,
            primaryLockLocked = lock?.let { it.state == "locked" },
            alarmState = sec.alarm?.state,
            solarKw = if (!allowEnergy) null else energy.solarKw,
            loadKw = if (!allowEnergy) null else energy.loadKw,
            batterySoc = if (!allowEnergy) null else energy.batterySoc,
            batteryKw = if (!allowEnergy) null else energy.batteryKw,
            gridKw = if (!allowEnergy) null else energy.netGridKw,
            freePower = allowEnergy && energy.freePower,
            evName = if (!allowEv) null else ev?.name,
            evBatteryPct = if (!allowEv) null else ev?.batteryPct,
            evRangeKm = if (!allowEv) null else ev?.rangeKm,
            evRangeUnit = if (!allowEv) "km" else (ev?.rangeUnit ?: "km"),
            evState = if (!allowEv) null else ev?.stateLabel,
            peopleHomeCount = fam.count { it.isHome },
            isRestricted = s.isRestricted,
            isFahrenheit = s.isFahrenheit,
            isImperialDistance = s.isImperialDistance,
        )
    }

    suspend fun loadRegistryAndUnits(
        callWs: suspend (String, JsonObject) -> JsonElement,
        shared: WearSharedHomeConfig,
    ): WearRegistrySnapshot {
        val areas = runCatching {
            callWs("config/area_registry/list", JsonObject(emptyMap())).asArr().orEmpty().mapNotNull { el ->
                val o = el.asObj() ?: return@mapNotNull null
                val aid = o.str("area_id") ?: return@mapNotNull null
                WearArea(aid, o.str("name") ?: aid, o.str("icon"))
            }
        }.getOrDefault(emptyList())

        val devList = runCatching {
            callWs("config/device_registry/list", JsonObject(emptyMap())).asArr().orEmpty().mapNotNull { it.asObj() }
        }.getOrDefault(emptyList())
        val deviceArea = devList.mapNotNull { d ->
            val id = d.str("id")
            val areaId = d.str("area_id")
            if (id != null && areaId != null) id to areaId else null
        }.toMap()

        val shown = runCatching {
            callWs("config/entity_registry/list_for_display", JsonObject(emptyMap())).asObj()?.get("entities")?.asArr().orEmpty().mapNotNull { it.asObj() }
        }.getOrDefault(emptyList())

        val excluded = shared.entities.excludedEntities.toSet()
        val isHidden: (JsonObject) -> Boolean = { e -> e.str("hb").let { hb -> hb != null && hb != "false" && hb.isNotBlank() } }
        val hidden = shown.filter(isHidden).mapNotNull { it.str("ei") }.toSet() + excluded
        val areaOf = shown.filter { !isHidden(it) && it.str("ei") !in excluded }
            .mapNotNull { e ->
                val ei = e.str("ei") ?: return@mapNotNull null
                val area = e.str("ai") ?: e.str("di")?.let { deviceArea[it] }
                area?.let { ei to it }
            }.toMap()

        val labelResult = runCatching {
            callWs("config/label_registry/list", JsonObject(emptyMap())).asArr().orEmpty().mapNotNull { it.asObj() }
        }
        val labelsLoadedOk = labelResult.isSuccess || labelResult.exceptionOrNull()?.message?.let {
            it.contains("unknown_command", ignoreCase = true) || it.contains("not_found", ignoreCase = true)
        } == true
        val labelList = labelResult.getOrDefault(emptyList())
        val fullEntList = runCatching {
            callWs("config/entity_registry/list", JsonObject(emptyMap())).asArr().orEmpty().mapNotNull { it.asObj() }
        }.getOrDefault(emptyList())
        val labelsOf = com.houseconsole.core.ha.HaRegistryLabels.expandEntityLabels(labelList, devList, fullEntList.ifEmpty { shown })
        val cfgObj = runCatching { callWs("get_config", JsonObject(emptyMap())).asObj() }.getOrNull()
        val parsedHomeZone = cfgObj?.str("time_zone")?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
        val usObj = cfgObj?.get("unit_system") as? JsonObject
        val haCountry = cfgObj?.str("country")?.uppercase().orEmpty()
        val haTempU = (usObj?.get("temperature") as? JsonPrimitive)?.content.orEmpty()
        val haLenU = (usObj?.get("length") as? JsonPrimitive)?.content.orEmpty()
        return WearRegistrySnapshot(
            areas = areas,
            areaOf = areaOf,
            hidden = hidden,
            labelsOf = labelsOf,
            labelsLoadedOk = labelsLoadedOk,
            homeZone = parsedHomeZone,
            isFahrenheit = haTempU.contains("F", ignoreCase = true) || (haTempU.isBlank() && haCountry == "US"),
            isImperialDistance = haLenU.equals("mi", ignoreCase = true) || (haLenU.isBlank() && haCountry in setOf("US", "GB", "UK")),
        )
    }

    suspend fun fetchInitialPolicyAndRegistry(
        callWs: suspend (String, JsonObject) -> JsonElement,
        json: Json,
        defaultHomeName: String,
    ): Pair<Pair<WearHaUser?, WearSharedHomeConfig>, Pair<WearRegistrySnapshot, Boolean>> {
        val user = runCatching {
            val u = callWs("auth/current_user", JsonObject(emptyMap())).asObj()
            u?.let {
                WearHaUser(
                    id = it.str("id").orEmpty(),
                    name = it.str("name").orEmpty().ifBlank { "User" },
                    isAdmin = (it["is_admin"] as? JsonPrimitive)?.content == "true",
                    isOwner = (it["is_owner"] as? JsonPrimitive)?.content == "true",
                )
            }
        }.getOrNull()
        val (fetchedShared, sharedLoadedOk) = fetchSharedConfigWithStatus(callWs, json)
        val shared = fetchedShared ?: WearSharedHomeConfig(homeName = defaultHomeName)
        val reg = loadRegistryAndUnits(callWs, shared)
        val ready = user != null && sharedLoadedOk && reg.labelsLoadedOk
        return (user to shared) to (reg to ready)
    }

    suspend fun retryPolicyAndRegistry(
        callWs: suspend (String, JsonObject) -> JsonElement,
        json: Json,
        fallbackConfig: WearSharedHomeConfig,
    ): Triple<WearSharedHomeConfig, WearRegistrySnapshot, Boolean>? {
        val (retryCfg, retrySharedOk) = fetchSharedConfigWithStatus(callWs, json)
        val effectiveCfg = retryCfg ?: fallbackConfig
        val retryReg = loadRegistryAndUnits(callWs, effectiveCfg)
        return if (retrySharedOk && retryReg.labelsLoadedOk) {
            Triple(effectiveCfg, retryReg, true)
        } else {
            null
        }
    }

    private fun JsonElement.asObj(): JsonObject? = this as? JsonObject
    private fun JsonElement.asArr(): JsonArray? = this as? JsonArray
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.content?.takeIf { it != "null" }
}

internal data class WearRegistrySnapshot(
    val areas: List<WearArea>,
    val areaOf: Map<String, String>,
    val hidden: Set<String>,
    val labelsOf: Map<String, Set<String>>,
    val homeZone: ZoneId,
    val isFahrenheit: Boolean,
    val isImperialDistance: Boolean,
    val labelsLoadedOk: Boolean = true,
)
