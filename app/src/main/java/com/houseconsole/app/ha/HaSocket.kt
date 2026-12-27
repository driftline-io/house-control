package com.houseconsole.app.ha

import android.util.Base64
import android.util.Log
import com.houseconsole.app.core.Endpoints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * The one connection to Home Assistant's websocket. Keeps every entity's state (subscribe_entities), the areas, and which area each
 * entity is in; sends commands. Reconnects by itself, backing off, and at once after a network change.
 */
class HaSocket(
    private val scope: CoroutineScope,
    private val http: OkHttpClient,
    private val auth: Auth,
    private val cacheFile: File? = null,
    private val secrets: com.houseconsole.app.core.Secrets? = null,
) {
    private val noRedirectHttp: OkHttpClient by lazy {
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }
    enum class Link { Offline, Connecting, Online }

    private val _link = MutableStateFlow(Link.Offline)
    val link: StateFlow<Link> = _link
    private val _entities = MutableStateFlow<Map<String, Entity>>(emptyMap())
    val entities: StateFlow<Map<String, Entity>> = _entities
    private val entityMergeLock = Any()
    private var pendingEntityMap: MutableMap<String, Entity>? = null
    private var entityFlushJob: Job? = null
    @Volatile private var lastEntityEmitMs = 0L
    private val _areas = MutableStateFlow<List<Area>>(emptyList())
    val areas: StateFlow<List<Area>> = _areas
    private val _areaOf = MutableStateFlow<Map<String, String>>(emptyMap())
    data class Device(val name: String, val model: String?, val manufacturer: String?)
    data class HaUser(
        val id: String,
        val name: String,
        val isAdmin: Boolean,
        val isOwner: Boolean,
    )
    data class HaAccount(
        val id: String,
        val name: String,
        val isAdmin: Boolean,
        val isOwner: Boolean,
        val isActive: Boolean = true,
    )

    private val _devices = MutableStateFlow<Map<String, Device>>(emptyMap())
    private val _platforms = MutableStateFlow<Map<String, String>>(emptyMap())
    private val _hidden = MutableStateFlow<Set<String>>(emptySet())
    private val _labelsOf = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    private val _currentUser = MutableStateFlow<HaUser?>(null)
    private val _isAdmin = MutableStateFlow(false)
    private val _haAccounts = MutableStateFlow<List<HaAccount>>(emptyList())
    private val _remoteSharedConfig = MutableStateFlow<com.houseconsole.app.core.SharedHomeConfig?>(null)
    private val _remoteConfigChecked = MutableStateFlow(false)
    private val _remoteBrainLog = MutableStateFlow<List<com.houseconsole.app.assistant.AssistantLogEntry>>(emptyList())
    private val _familyMessages = MutableStateFlow<List<com.houseconsole.app.family.FamilyMessage>>(emptyList())
    private val _haBrainActive = MutableStateFlow(false); val haBrainActive: StateFlow<Boolean> = _haBrainActive
    private val _notifyServices = MutableStateFlow<Set<String>>(emptySet())
    private val homeTzFile: File? get() = cacheFile?.parentFile?.let { File(it, "home_tz.txt") }
    private val _homeZone = MutableStateFlow<java.time.ZoneId>(
        runCatching {
            homeTzFile?.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { java.time.ZoneId.of(it) }
        }.getOrNull() ?: java.time.ZoneId.systemDefault(),
    )
    private val unitsJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val homeUnitsFile: File? get() = cacheFile?.parentFile?.let { File(it, "home_units.json") }
    private val _unitSystem = MutableStateFlow(
        runCatching<com.houseconsole.app.core.HaUnitSystem?> {
            homeUnitsFile?.takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() }?.let { raw ->
                unitsJson.decodeFromString(com.houseconsole.app.core.HaUnitSystem.serializer(), raw)
            }
        }.getOrNull() ?: com.houseconsole.app.core.HaUnitSystem.METRIC,
    )
    private val _policyReady = MutableStateFlow(false)

    @Volatile private var lastVerifiedAdmin: Boolean = false
    @Volatile private var persistedRestricted: Boolean = false
    @Volatile private var activeAccessPolicy: com.houseconsole.app.core.UserAccessPolicy? = null
    @Volatile private var activePersonRole: com.houseconsole.app.core.PersonRole = com.houseconsole.app.core.PersonRole.UNSPECIFIED
    @Volatile private var guestModeActive: Boolean = false
    @Volatile private var guestAllowedAreaIds: Set<String> = emptySet()
    @Volatile private var guestAllowedEntityIds: Set<String> = emptySet()

    /** True once `auth/current_user`, shared household config, and labels have loaded for this session. */
    val policyReady: StateFlow<Boolean> = _policyReady
    /** entity id → its device (name, model, maker), for grouping media players the console's way */
    val deviceOf: StateFlow<Map<String, Device>> = _devices
    /** entity id → HA integration platform (e.g. "cast", "music_assistant", "sonos") */
    val platformOf: StateFlow<Map<String, String>> = _platforms
    /** entity id → area id (the entity's own, else its device's) */
    val areaOf: StateFlow<Map<String, String>> = _areaOf
    /** entity ids marked hidden (`hb = true`) in HA's entity registry */
    val hiddenIds: StateFlow<Set<String>> = _hidden
    /** entity id → lowercase Home Assistant labels (combining entity labels and parent device labels) */
    val labelsOf: StateFlow<Map<String, Set<String>>> = _labelsOf
    /** Authenticated Home Assistant user (`auth/current_user`). */
    val currentUser: StateFlow<HaUser?> = _currentUser
    /** True when the authenticated Home Assistant account has admin privileges. */
    val isAdmin: StateFlow<Boolean> = _isAdmin
    /** Non-system Home Assistant user accounts (`config/auth/list`, populated when signed in as an admin). */
    val haAccounts: StateFlow<List<HaAccount>> = _haAccounts
    /** Single household-wide config stored in Home Assistant (readable by all users, editable by admins). */
    val remoteSharedConfig: StateFlow<com.houseconsole.app.core.SharedHomeConfig?> = _remoteSharedConfig
    /** True once the current session has checked HA for an existing household config. */
    val remoteConfigChecked: StateFlow<Boolean> = _remoteConfigChecked
    /** Household-wide House Brain activity log synced via Home Assistant (`house-console-brain-log`). */
    val remoteBrainLog: StateFlow<List<com.houseconsole.app.assistant.AssistantLogEntry>> = _remoteBrainLog
    /** Synced household family direct & group messages (`house-console-family-chat`). */
    val familyMessages: StateFlow<List<com.houseconsole.app.family.FamilyMessage>> = _familyMessages
    /** Available Home Assistant `notify.<service>` names (without the `notify.` prefix). */
    val notifyServices: StateFlow<Set<String>> = _notifyServices
    /** Home Assistant's configured home timezone (`get_config.time_zone`), falling back to device timezone. */
    val homeZone: StateFlow<java.time.ZoneId> = _homeZone
    /** Home Assistant's configured unit system & country (`get_config.unit_system`, `country`). */
    val unitSystem: StateFlow<com.houseconsole.app.core.HaUnitSystem> = _unitSystem

    data class IntercomEvent(
        val id: String,
        val sender: String,
        val senderId: String,
        val target: String,
        val message: String,
        val mediaContentId: String?,
        val timestamp: Long,
    )

    private val _intercomEvents = MutableSharedFlow<IntercomEvent>(extraBufferCapacity = 16)
    /** Live device-to-device intercom messages fired via HA's `house_console_intercom` event. */
    val intercomEvents: SharedFlow<IntercomEvent> = _intercomEvents.asSharedFlow()

    /** Every service call made from this app (used by the assistant to learn household habits). */
    data class ServiceCallEvent(val domain: String, val service: String, val entityIds: List<String>, val data: JsonObject, val ts: Long)
    private val _serviceCalls = MutableSharedFlow<ServiceCallEvent>(extraBufferCapacity = 64)
    val serviceCalls: SharedFlow<ServiceCallEvent> = _serviceCalls.asSharedFlow()
    private fun emitCall(domain: String, service: String, entityIds: List<String>, data: JsonObject, preStates: Map<String, Entity?> = emptyMap()) {
        if (entityIds.isEmpty()) return
        val now = System.currentTimeMillis()
        if (service == "toggle" && domain in setOf("light", "switch", "fan", "climate", "input_boolean")) {
            // Resolve ambiguous "toggle" to concrete turn_on / turn_off using pre-call state so habits know direction.
            val turnOffIds = mutableListOf<String>()
            val turnOnIds = mutableListOf<String>()
            for (id in entityIds) {
                val pre = preStates[id] ?: continue
                val wasOn = pre.on || (domain == "climate" && pre.state != "off")
                if (wasOn) turnOffIds += id else turnOnIds += id
            }
            if (turnOffIds.isNotEmpty()) _serviceCalls.tryEmit(ServiceCallEvent(domain, "turn_off", turnOffIds, JsonObject(emptyMap()), now))
            if (turnOnIds.isNotEmpty()) _serviceCalls.tryEmit(ServiceCallEvent(domain, "turn_on", turnOnIds, JsonObject(emptyMap()), now))
            return
        }
        val filteredIds = if (domain == "light" && service == "turn_on" && data.containsKey("brightness_pct")) {
            // Dimming a light that is already on (e.g. lowering to 1% before bedtime) is not a "turn light on" habit.
            entityIds.filter { id -> preStates[id]?.on != true }
        } else {
            entityIds
        }
        if (filteredIds.isNotEmpty()) {
            _serviceCalls.tryEmit(ServiceCallEvent(domain, service, filteredIds, data, now))
        }
    }

    private val ids = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonElement>>()
    private val eventSubs = ConcurrentHashMap<Int, (JsonObject) -> Unit>()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var entitySub = -1
    @Volatile private var replaceEntitiesOnNext = false
    private var loop: Job? = null
    private var setupJob: Job? = null
    private var saveJob: Job? = null
    private var wake = Channel<Unit>(Channel.CONFLATED)

    init {
        restoreAccessSnapshot()
        if (cacheFile != null) scope.launch(Dispatchers.IO) { restoreCache(cacheFile) }
    }

    private val accessJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun restoreAccessSnapshot() = runCatching {
        val raw = secrets?.get(ACCESS_SNAPSHOT_KEY) ?: return@runCatching
        val obj = Json.parseToJsonElement(raw).obj() ?: return@runCatching
        lastVerifiedAdmin = (obj["isAdmin"] as? JsonPrimitive)?.content == "true"
        persistedRestricted = (obj["restricted"] as? JsonPrimitive)?.content == "true"
        activePersonRole = runCatching {
            com.houseconsole.app.core.PersonRole.valueOf(obj.s("role") ?: "UNSPECIFIED")
        }.getOrDefault(com.houseconsole.app.core.PersonRole.UNSPECIFIED)
        val policyJson = obj["policy"]?.toString()?.takeIf { it != "null" && it.isNotBlank() }
        activeAccessPolicy = policyJson?.let {
            runCatching { accessJson.decodeFromString(com.houseconsole.app.core.UserAccessPolicy.serializer(), it) }.getOrNull()
        }
    }

    private fun saveAccessSnapshot() {
        val s = secrets ?: return
        val adminSnap = lastVerifiedAdmin
        val restrictedSnap = persistedRestricted
        val roleSnap = activePersonRole.name
        val policySnap = activeAccessPolicy
        scope.launch(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject {
                    put("isAdmin", adminSnap)
                    put("restricted", restrictedSnap)
                    put("role", roleSnap)
                    policySnap?.let { p ->
                        put("policy", accessJson.encodeToJsonElement(com.houseconsole.app.core.UserAccessPolicy.serializer(), p))
                    }
                }
                s.put(ACCESS_SNAPSHOT_KEY, payload.toString())
            }
        }
    }

    /** Recomputes transport-level access policy directly from live HA user, shared config, and HA labels. */
    fun recomputeAccessPolicy() {
        val user = _currentUser.value ?: return
        val policies = _remoteSharedConfig.value?.entities?.userAccessPolicies
            ?: Endpoints.currentConfig().entities.userAccessPolicies
        val policy = com.houseconsole.app.core.UserAccessControl.resolveActivePolicy(
            userId = user.id,
            userName = user.name,
            isAdmin = user.isAdmin,
            policies = policies,
        )
        val selfPersonId = _entities.value.values
            .firstOrNull { it.domain == "person" && it.str("user_id") == user.id }
            ?.id
        val role = com.houseconsole.app.core.UserAccessControl.resolvePersonRole(selfPersonId, _labelsOf.value, _entities.value)
        val nextRestricted = policy != null || role == com.houseconsole.app.core.PersonRole.CHILD
        val changed = activeAccessPolicy != policy ||
            activePersonRole != role ||
            lastVerifiedAdmin != user.isAdmin ||
            persistedRestricted != nextRestricted
        activeAccessPolicy = policy
        activePersonRole = role
        lastVerifiedAdmin = user.isAdmin
        persistedRestricted = nextRestricted
        if (changed && _policyReady.value) saveAccessSnapshot()
    }

    /** Synchronizes UI/Guest Mode access context into the transport gate. */
    fun updateAccessContext(
        policy: com.houseconsole.app.core.UserAccessPolicy?,
        personRole: com.houseconsole.app.core.PersonRole,
        guestActive: Boolean,
        guestAreaIds: Set<String> = emptySet(),
        guestEntityIds: Set<String> = emptySet(),
    ) {
        if (_policyReady.value || _currentUser.value != null) {
            val nextAdmin = _isAdmin.value
            val nextRestricted = policy != null || personRole == com.houseconsole.app.core.PersonRole.CHILD
            val snapshotChanged = activeAccessPolicy != policy ||
                activePersonRole != personRole ||
                lastVerifiedAdmin != nextAdmin ||
                persistedRestricted != nextRestricted
            activeAccessPolicy = policy
            activePersonRole = personRole
            lastVerifiedAdmin = nextAdmin
            persistedRestricted = nextRestricted
            if (snapshotChanged && _policyReady.value) saveAccessSnapshot()
        }
        guestModeActive = guestActive
        guestAllowedAreaIds = guestAreaIds
        guestAllowedEntityIds = guestEntityIds
    }

    /** True when the active session is restricted by Guest Mode, Child label, per-user policy, or unverified startup. */
    fun isRestrictedOrChildSession(): Boolean {
        if (guestModeActive) return true
        if (activePersonRole == com.houseconsole.app.core.PersonRole.CHILD) return true
        if (activeAccessPolicy != null) return true
        if (!_policyReady.value && (persistedRestricted || !lastVerifiedAdmin)) return true
        return false
    }

    /** True when a paired Watch can safely receive the user's own HA session credentials (blocked for Guest/Child/Unverified). */
    fun canSyncWatchCredentials(): Boolean {
        if (guestModeActive) return false
        if (activePersonRole == com.houseconsole.app.core.PersonRole.CHILD) return false
        if (!_policyReady.value && (persistedRestricted || !lastVerifiedAdmin)) return false
        return true
    }

    /** True when navigation to [tab] is permitted under the active policy & Guest Mode. */
    fun isTabAllowedNow(tab: com.houseconsole.app.ui.Tab): Boolean {
        if (guestModeActive) return false
        if (!_policyReady.value && (persistedRestricted || !lastVerifiedAdmin)) return false
        return com.houseconsole.app.core.UserAccessControl.isTabAllowed(tab, activeAccessPolicy)
    }

    /** Returns entities filtered by the active Guest Mode / per-user access policy (fail-closed during unverified startup). */
    fun accessibleEntities(): Map<String, Entity> {
        val all = _entities.value
        val areas = _areaOf.value
        val cfg = Endpoints.currentConfig()
        if (guestModeActive) {
            return all.filter { (id, e) ->
                if (guestAllowedEntityIds.isNotEmpty()) {
                    id in guestAllowedEntityIds || e.domain in setOf("weather", "sun")
                } else {
                    (areas[id] in guestAllowedAreaIds && e.domain in GUEST_SAFE_DOMAINS &&
                        !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, id) &&
                        id != cfg.entities.poolHeater &&
                        "master" !in e.name.lowercase()) ||
                        e.domain in setOf("weather", "sun")
                }
            }
        }
        val childFiltered = if (activePersonRole == com.houseconsole.app.core.PersonRole.CHILD && !_isAdmin.value) {
            all.filterValues { e -> e.domain !in CHILD_BLOCKED_DOMAINS }
        } else all
        if (!_policyReady.value && (persistedRestricted || !lastVerifiedAdmin)) {
            val p = activeAccessPolicy
            return if (p != null) com.houseconsole.app.core.UserAccessControl.filterEntities(childFiltered, areas, p) else emptyMap()
        }
        val p = activeAccessPolicy ?: return childFiltered
        return com.houseconsole.app.core.UserAccessControl.filterEntities(childFiltered, areas, p)
    }

    /** Returns areas filtered by the active Guest Mode / per-user access policy (fail-closed during unverified startup). */
    fun accessibleAreas(): List<Area> {
        val all = _areas.value
        if (guestModeActive) return all.filter { it.id in guestAllowedAreaIds }
        if (!_policyReady.value && (persistedRestricted || !lastVerifiedAdmin)) {
            val p = activeAccessPolicy
            return if (p != null) com.houseconsole.app.core.UserAccessControl.filterAreas(all, p) else emptyList()
        }
        return com.houseconsole.app.core.UserAccessControl.filterAreas(all, activeAccessPolicy)
    }

    private fun enforceCameraAllowed(entityId: String) {
        if (guestModeActive) throw SecurityException("Cameras are unavailable in Guest Mode")
        if (!_policyReady.value && (persistedRestricted || !lastVerifiedAdmin)) {
            throw SecurityException("Access policy not yet verified")
        }
        if (activePersonRole == com.houseconsole.app.core.PersonRole.CHILD && !_isAdmin.value && activeAccessPolicy == null) {
            throw SecurityException("Cameras are restricted for child accounts")
        }
        val policy = activeAccessPolicy ?: return
        val allowedTabs = com.houseconsole.app.core.UserAccessControl.allowedTabs(policy)
        val ent = _entities.value[entityId] ?: Entity(entityId, "unknown", JsonObject(emptyMap()), 0.0)
        val areaAllowed = com.houseconsole.app.core.UserAccessControl.isEntityAllowed(ent, _areaOf.value, policy)
        val inAllowedArea = _areaOf.value[entityId]?.let { it in policy.allowedAreaIds } == true
        val securityTabAllowed = com.houseconsole.app.ui.Tab.Security in allowedTabs
        if (!areaAllowed || (!securityTabAllowed && policy.allowedTabs.isNotEmpty() && !inAllowedArea)) {
            throw SecurityException("Camera $entityId is not permitted under this access policy")
        }
    }

    private fun enforceServiceAllowed(domain: String, service: String, entityIds: List<String>) {
        // Always permit read-only weather forecast; permit own tracker reporting unless Guest Mode
        if (domain == "weather" && service == "get_forecasts") return
        if (domain == "device_tracker" && service == "see") {
            if (guestModeActive || isRestrictedOrChildSession()) {
                throw SecurityException("Tracker updates are blocked in Guest or Restricted sessions")
            }
            return
        }

        if (guestModeActive) {
            if (domain !in GUEST_SAFE_DOMAINS || entityIds.isEmpty()) {
                throw SecurityException("Action $domain.$service is blocked in Guest Mode")
            }
            val areas = _areaOf.value
            val cfg = Endpoints.currentConfig()
            for (eid in entityIds) {
                if (eid.equals("all", ignoreCase = true)) {
                    throw SecurityException("Wildcard target 'all' is blocked in Guest Mode")
                }
                val ent = _entities.value[eid]
                if (domain == "cover" && service in RESTRICTED_COVER_SERVICES) {
                    val dc = ent?.str("device_class")?.lowercase().orEmpty()
                    val nm = "${eid.lowercase()} ${ent?.name?.lowercase().orEmpty()}"
                    if (dc in setOf("garage", "gate", "door") || "garage" in nm || "gate" in nm) {
                        throw SecurityException("Entry cover action $domain.$service is blocked in Guest Mode")
                    }
                }
                val allowed = if (guestAllowedEntityIds.isNotEmpty()) {
                    eid in guestAllowedEntityIds
                } else {
                    areas[eid] in guestAllowedAreaIds &&
                        !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, eid) &&
                        eid != cfg.entities.poolHeater &&
                        (ent == null || "master" !in ent.name.lowercase())
                }
                if (!allowed) throw SecurityException("Entity $eid is blocked in Guest Mode")
            }
            return
        }

        if (!_policyReady.value && (persistedRestricted || !lastVerifiedAdmin)) {
            val policy = activeAccessPolicy
                ?: throw SecurityException("Access policy not yet verified")
            enforcePolicyOnTargets(domain, service, entityIds, policy)
            return
        }

        val isChild = activePersonRole == com.houseconsole.app.core.PersonRole.CHILD && !_isAdmin.value
        if (isChild) {
            val explicitlyAllowListed = entityIds.isNotEmpty() && entityIds.all { eid ->
                activeAccessPolicy?.allowedEntitiesByArea?.values?.any { eid in it } == true
            }
            val blockedSwitchOrBool = domain in CHILD_ALLOWLIST_ONLY_DOMAINS && !explicitlyAllowListed
            if (domain in CHILD_BLOCKED_DOMAINS || blockedSwitchOrBool || (domain == "cover" && service in RESTRICTED_COVER_SERVICES)) {
                throw SecurityException("Action $domain.$service is restricted for child accounts")
            }
            if (entityIds.any { it.equals("all", ignoreCase = true) }) {
                throw SecurityException("Wildcard target 'all' is restricted for child accounts")
            }
            if (entityIds.isEmpty() && domain != "tts" && !(domain == "persistent_notification" && service in setOf("dismiss", "create"))) {
                throw SecurityException("Domain-wide action $domain.$service is restricted for child accounts")
            }
        }

        val policy = activeAccessPolicy ?: return
        enforcePolicyOnTargets(domain, service, entityIds, policy)
    }

    private fun enforcePolicyOnTargets(
        domain: String,
        service: String,
        entityIds: List<String>,
        policy: com.houseconsole.app.core.UserAccessPolicy,
    ) {
        if (entityIds.isEmpty()) {
            val safeGlobal = (domain == "persistent_notification" && service in setOf("dismiss", "create")) ||
                (domain == "tts")
            if (!safeGlobal) {
                throw SecurityException("Domain-wide action $domain.$service is blocked under this access policy")
            }
            return
        }
        val all = _entities.value
        val areas = _areaOf.value
        val trackers = com.houseconsole.app.core.UserAccessControl.personLinkedTrackers(all)
        for (eid in entityIds) {
            if (eid.equals("all", ignoreCase = true)) {
                throw SecurityException("Wildcard target 'all' is blocked under this access policy")
            }
            val ent = all[eid] ?: Entity(eid, "unknown", JsonObject(emptyMap()), 0.0)
            if (!com.houseconsole.app.core.UserAccessControl.isEntityAllowed(ent, areas, policy, trackers)) {
                throw SecurityException("Action $domain.$service on $eid is blocked under this access policy")
            }
        }
    }

    /** Clears all in-memory HA state, cached disk snapshot, and persisted access snapshot on sign-out. */
    fun clearAllLocalData() {
        stop()
        saveJob?.cancel()
        saveJob = null
        synchronized(entityMergeLock) {
            entityFlushJob?.cancel()
            entityFlushJob = null
            pendingEntityMap = null
            lastEntityEmitMs = 0L
            _entities.value = emptyMap()
        }
        _areas.value = emptyList()
        _areaOf.value = emptyMap()
        _devices.value = emptyMap()
        _platforms.value = emptyMap()
        _hidden.value = emptySet()
        _labelsOf.value = emptyMap()
        _haAccounts.value = emptyList()
        _currentUser.value = null
        _isAdmin.value = false
        _remoteSharedConfig.value = null
        _remoteConfigChecked.value = false
        _remoteBrainLog.value = emptyList()
        _familyMessages.value = emptyList()
        _notifyServices.value = emptySet()
        _policyReady.value = false
        lastVerifiedAdmin = false
        persistedRestricted = false
        activeAccessPolicy = null
        activePersonRole = com.houseconsole.app.core.PersonRole.UNSPECIFIED
        guestModeActive = false
        guestAllowedAreaIds = emptySet()
        guestAllowedEntityIds = emptySet()
        lastRemoteLovelaceDoc = null
        capabilitiesCache.clear()
        webrtcClientConfigCache.clear()
        secrets?.delete(ACCESS_SNAPSHOT_KEY)
        cacheFile?.let { f ->
            runCatching { f.delete() }
            runCatching { File(f.path + ".tmp").delete() }
        }
    }

    private fun scheduleSave() {
        val f = cacheFile ?: return
        if (saveJob?.isActive == true) return
        saveJob = scope.launch(Dispatchers.IO) {
            delay(90_000)
            saveCache(f)
        }
    }

    private fun saveCache(f: File) = runCatching {
        val ents = _entities.value; if (ents.isEmpty()) return@runCatching
        val obj = buildJsonObject {
            put("entities", JsonObject(ents.mapValues { (_, e) -> buildJsonObject { put("s", e.state); put("a", e.attrs); put("lc", e.lastChanged) } }))
            put("areas", JsonArray(_areas.value.map { a -> buildJsonObject { put("id", a.id); put("n", a.name); a.floor?.let { put("f", it) }; a.icon?.let { put("i", it) }; put("l", a.floorLevel) } }))
            put("areaOf", JsonObject(_areaOf.value.mapValues { JsonPrimitive(it.value) }))
            put("devices", JsonObject(_devices.value.mapValues { (_, d) -> buildJsonObject { put("n", d.name); d.model?.let { put("m", it) }; d.manufacturer?.let { put("k", it) } } }))
            put("hidden", JsonArray(_hidden.value.map { JsonPrimitive(it) }))
        }
        val tmp = File(f.path + ".tmp")
        tmp.writeText(obj.toString())
        tmp.renameTo(f)
    }

    private fun restoreCache(f: File) = runCatching {
        if (!f.exists() || _entities.value.isNotEmpty()) return@runCatching
        val root = Json.parseToJsonElement(f.readText()).obj() ?: return@runCatching
        val ents = root["entities"].obj()?.mapValues { (id, v) ->
            val o = v.jsonObject
            Entity(id, o.s("s") ?: "unknown", o["a"].obj() ?: JsonObject(emptyMap()), (o["lc"] as? JsonPrimitive)?.doubleOrNull ?: 0.0)
        }.orEmpty()
        val ars = root["areas"].arr()?.mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            val id = o.s("id") ?: return@mapNotNull null
            Area(id, o.s("n") ?: id, o.s("f"), o.s("i"), (o["l"] as? JsonPrimitive)?.intOrNull ?: 0)
        }.orEmpty()
        val aOf = root["areaOf"].obj()?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }?.toMap().orEmpty()
        val devs = root["devices"].obj()?.mapValues { (_, v) ->
            val o = v.jsonObject
            Device(o.s("n") ?: "", o.s("m"), o.s("k"))
        }.orEmpty()
        val hid = root["hidden"].arr()?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet().orEmpty()
        if (_entities.value.isEmpty() && ents.isNotEmpty()) {
            _entities.value = ents; _areas.value = ars; _areaOf.value = aOf; _devices.value = devs; _hidden.value = hid
        }
    }

    fun start() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            var backoff = 1000L
            while (true) {
                val began = System.currentTimeMillis()
                try { session() } catch (e: CancellationException) { throw e } catch (e: Auth.SignedOut) { _link.value = Link.Offline; return@launch } catch (e: Exception) { Log.w(TAG, "session ended: ${e.message}") }
                _link.value = Link.Offline
                if (System.currentTimeMillis() - began > 30_000) backoff = 1000L
                kotlinx.coroutines.withTimeoutOrNull(backoff) { wake.receive() }
                backoff = (backoff * 2).coerceAtMost(30_000)
            }
        }
    }

    fun stop() {
        setupJob?.cancel(); setupJob = null
        loop?.cancel(); loop = null
        synchronized(entityMergeLock) {
            entityFlushJob?.cancel()
            entityFlushJob = null
            pendingEntityMap = null
        }
        socket?.close(1000, null); socket = null; _link.value = Link.Offline
        _currentUser.value = null; _isAdmin.value = false
        _remoteSharedConfig.value = null; _remoteConfigChecked.value = false
        _policyReady.value = false
    }

    /** Connect again now (network changed, app came back): the old socket is dropped. */
    fun reconnect() { socket?.cancel(); wake.trySend(Unit) }

    /** A command; its result. Throws if HA answers with an error or not in time. */
    suspend fun call(type: String, extra: JsonObject = JsonObject(emptyMap()), timeoutMs: Long = 15_000L): JsonElement {
        val ws = socket ?: error("Not connected to Home Assistant")
        val id = ids.getAndIncrement()
        val done = CompletableDeferred<JsonElement>()
        pending[id] = done
        ws.send(JsonObject(extra + mapOf("id" to JsonPrimitive(id), "type" to JsonPrimitive(type))).toString())
        return try { withTimeout(timeoutMs) { done.await() } } finally { pending.remove(id) }
    }

    /** history/history_during_period: for each entity its changes ("s" state, "a" attributes, "lu" seconds). */
    suspend fun history(
        ids: List<String>,
        startMs: Long,
        endMs: Long,
        significantChangesOnly: Boolean = false,
        minimalResponse: Boolean = false,
        noAttributes: Boolean = false,
        timeoutMs: Long = 15_000L,
    ): Map<String, List<JsonObject>> {
        val r = call("history/history_during_period", buildJsonObject {
            put("start_time", java.time.Instant.ofEpochMilli(startMs).toString()); put("end_time", java.time.Instant.ofEpochMilli(endMs).toString())
            put("entity_ids", kotlinx.serialization.json.JsonArray(ids.map { JsonPrimitive(it) }))
            put("minimal_response", minimalResponse); put("no_attributes", noAttributes); put("significant_changes_only", significantChangesOnly)
        }, timeoutMs = timeoutMs)
        return r.obj().orEmpty().mapValues { (_, v) -> v.arr().orEmpty().map { it.jsonObject } }
    }

    /** recorder/statistics_during_period: each statistic's mean per period (5minute, hour, ...). */
    suspend fun statistics(ids: List<String>, startMs: Long, endMs: Long, period: String): Map<String, List<JsonObject>> {
        val r = call("recorder/statistics_during_period", buildJsonObject {
            put("start_time", java.time.Instant.ofEpochMilli(startMs).toString()); put("end_time", java.time.Instant.ofEpochMilli(endMs).toString())
            put("statistic_ids", kotlinx.serialization.json.JsonArray(ids.map { JsonPrimitive(it) })); put("period", period)
            put("types", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("mean"))))
        })
        return r.obj().orEmpty().mapValues { (_, v) -> v.arr().orEmpty().map { it.jsonObject } }
    }

    /** A camera's still picture now (camera_proxy), as bytes. */
    suspend fun cameraStill(entityId: String): ByteArray = withContext(Dispatchers.IO) {
        enforceCameraAllowed(entityId)
        val req = Request.Builder().url("${Endpoints.ha(http)}/api/camera_proxy/$entityId").header("Authorization", "Bearer ${auth.token()}").build()
        noRedirectHttp.newCall(req).execute().use { if (!it.isSuccessful) error("HTTP ${it.code}"); it.body.bytes() }
    }

    /** Fires a Home Assistant event via REST API (POST /api/events/<eventType>). */
    suspend fun fireEvent(eventType: String, data: JsonObject) = withContext(Dispatchers.IO) {
        if (guestModeActive) throw SecurityException("Events are disabled in Guest Mode")
        if (isRestrictedOrChildSession() &&
            eventType != "house_console_location" &&
            eventType != com.houseconsole.app.core.AppConfig.HA_INTERCOM_EVENT_TYPE
        ) {
            throw SecurityException("Event $eventType is blocked under this access policy")
        }
        val body = data.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url("${Endpoints.ha(http)}/api/events/$eventType")
            .header("Authorization", "Bearer ${auth.token()}")
            .post(body)
            .build()
        noRedirectHttp.newCall(req).execute().use {
            if (!it.isSuccessful) error("HTTP ${it.code}: ${it.body.string().take(180)}")
        }
    }

    /**
     * Executes an authenticated Home Assistant REST call over [noRedirectHttp] (never forwarding
     * Bearer tokens across HTTP redirects) and transparently retries once after 401 refresh.
     */
    private suspend fun executeAuthenticatedRest(
        method: String,
        url: String,
        body: okhttp3.RequestBody? = null,
    ): String = withContext(Dispatchers.IO) {
        fun attempt(tok: String): Response {
            val builder = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $tok")
            when (method) {
                "POST" -> builder.post(body ?: ByteArray(0).toRequestBody(null))
                "DELETE" -> if (body != null) builder.delete(body) else builder.delete()
                else -> builder.get()
            }
            return noRedirectHttp.newCall(builder.build()).execute()
        }
        attempt(auth.token()).use { first ->
            if (first.code == 401 && !auth.hasLongLivedToken()) {
                auth.invalidate()
                attempt(auth.token()).use { retry ->
                    val raw = retry.body.string()
                    if (!retry.isSuccessful) error("HTTP ${retry.code}: ${raw.take(180)}")
                    raw
                }
            } else {
                val raw = first.body.string()
                if (!first.isSuccessful) error("HTTP ${first.code}: ${raw.take(180)}")
                raw
            }
        }
    }

    /** Creates or updates a Home Assistant state via REST API (POST /api/states/<entityId>). Admin-only in HA. */
    suspend fun setState(entityId: String, state: String, attributes: JsonObject) {
        if (!_isAdmin.value) return
        val payload = buildJsonObject {
            put("state", state)
            put("attributes", attributes)
        }
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        executeAuthenticatedRest("POST", "${Endpoints.ha(http)}/api/states/$entityId", body)
    }

    /** Deletes a Home Assistant synthetic state via REST API (DELETE /api/states/<entityId>). Admin-only in HA. */
    suspend fun deleteState(entityId: String): Boolean {
        if (!_isAdmin.value) return false
        return runCatching {
            executeAuthenticatedRest("DELETE", "${Endpoints.ha(http)}/api/states/$entityId")
            true
        }.getOrDefault(false)
    }

    /** Saves or updates a native Home Assistant automation via REST API (POST /api/config/automation/config/<id>). */
    suspend fun saveAutomation(id: String, config: JsonObject) {
        check(_isAdmin.value) { "Only Home Assistant admins can save automations" }
        val body = config.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        executeAuthenticatedRest("POST", "${Endpoints.ha(http)}/api/config/automation/config/$id", body)
    }

    data class LogbookEntry(
        val whenMs: Long,
        val name: String,
        val message: String,
        val entityId: String?,
        val state: String? = null,
        val domain: String? = null,
        val contextName: String? = null,
        val contextEntityId: String? = null,
    )

    /** Fetches recent Home Assistant logbook events via WebSocket `logbook/get_events`. */
    suspend fun logbookEvents(startMs: Long, endMs: Long): List<LogbookEntry> {
        val res = call(
            "logbook/get_events",
            buildJsonObject {
                put("start_time", java.time.Instant.ofEpochMilli(startMs).toString())
                put("end_time", java.time.Instant.ofEpochMilli(endMs).toString())
            },
        ).arr().orEmpty()
        return res.mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            val name = o.s("name") ?: o.s("entity_id") ?: return@mapNotNull null
            val state = o.s("state")
            val msg = o.s("message")?.takeIf { it.isNotBlank() }
                ?: state?.let { "changed to $it" }
                ?: return@mapNotNull null
            val whenSec = (o["when"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            LogbookEntry(
                whenMs = (whenSec * 1000.0).toLong(),
                name = name,
                message = msg,
                entityId = o.s("entity_id"),
                state = state,
                domain = o.s("domain") ?: o.s("entity_id")?.substringBefore('.'),
                contextName = o.s("context_name") ?: o.s("context_event_type"),
                contextEntityId = o.s("context_entity_id"),
            )
        }
    }

    data class HaNotification(val id: String, val title: String, val message: String, val createdAt: String?)

    /** Fetches active Home Assistant persistent notifications via WebSocket `persistent_notification/get`. */
    suspend fun persistentNotifications(): List<HaNotification> {
        val res = call("persistent_notification/get").arr().orEmpty()
        return res.mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            val id = o.s("notification_id") ?: return@mapNotNull null
            if (id.startsWith(com.houseconsole.app.family.FamilyMessaging.RELAY_NOTIF_PREFIX)) return@mapNotNull null
            HaNotification(
                id = id,
                title = o.s("title")?.takeIf { it.isNotBlank() } ?: "Home Assistant",
                message = o.s("message").orEmpty(),
                createdAt = o.s("created_at"),
            )
        }
    }

    suspend fun dismissNotification(notificationId: String) {
        service("persistent_notification", "dismiss", buildJsonObject { put("notification_id", notificationId) })
    }

    private val capabilitiesCache = ConcurrentHashMap<String, Pair<Long, List<String>>>()
    private val webrtcClientConfigCache = ConcurrentHashMap<String, Pair<Long, String>>()

    /** A camera's supported frontend stream types (e.g. ["web_rtc"], ["hls"]), cached 5 min. */
    suspend fun cameraCapabilities(entityId: String): List<String> {
        enforceCameraAllowed(entityId)
        val now = System.currentTimeMillis()
        capabilitiesCache[entityId]?.let { (ts, cached) -> if (now - ts < 300_000L) return cached }
        val result = runCatching {
            val r = call("camera/capabilities", buildJsonObject { put("entity_id", entityId) }).obj()
            r?.get("frontend_stream_types").arr().orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
        }.getOrDefault(emptyList())
        if (result.isNotEmpty()) capabilitiesCache[entityId] = now to result
        return result
    }

    /** WebRTC client config JSON (including configuration.iceServers and optional dataChannel for Nest/SDM cameras), cached 5 min. */
    suspend fun cameraWebRtcClientConfig(entityId: String): String {
        enforceCameraAllowed(entityId)
        val now = System.currentTimeMillis()
        webrtcClientConfigCache[entityId]?.let { (ts, cached) -> if (now - ts < 300_000L) return cached }
        val result = runCatching {
            call("camera/webrtc/get_client_config", buildJsonObject { put("entity_id", entityId) }).toString()
        }.getOrDefault("{}")
        if (result != "{}") webrtcClientConfigCache[entityId] = now to result
        return result
    }

    /** Subscribes to HA's camera/webrtc/offer event stream (session, answer, candidate, error). Returns subscription id. */
    suspend fun startWebRtcOffer(entityId: String, offerSdp: String, onEvent: (JsonObject) -> Unit): Int {
        enforceCameraAllowed(entityId)
        val ws = socket ?: throw IllegalStateException("Not connected to Home Assistant")
        val id = ids.getAndIncrement()
        eventSubs[id] = onEvent
        val done = CompletableDeferred<JsonElement>()
        pending[id] = done
        ws.send(buildJsonObject {
            put("id", id)
            put("type", "camera/webrtc/offer")
            put("entity_id", entityId)
            put("offer", offerSdp)
        }.toString())
        try {
            withTimeout(15_000) { done.await() }
        } catch (e: Throwable) {
            eventSubs.remove(id)
            throw e
        } finally {
            pending.remove(id)
        }
        return id
    }

    /** Sends a local ICE candidate to HA for an active WebRTC session. */
    suspend fun sendWebRtcCandidate(entityId: String, sessionId: String, candidateJson: String) {
        runCatching {
            val candObj = Json.parseToJsonElement(candidateJson)
            call("camera/webrtc/candidate", buildJsonObject {
                put("entity_id", entityId)
                put("session_id", sessionId)
                put("candidate", candObj)
            })
        }
    }

    /** Unsubscribes from a WebRTC offer subscription when the camera sheet closes. */
    fun unsubscribeWebRtc(subId: Int) {
        eventSubs.remove(subId)
        val ws = socket ?: return
        val id = ids.getAndIncrement()
        ws.send(buildJsonObject {
            put("id", id)
            put("type", "unsubscribe_events")
            put("subscription", subId)
        }.toString())
    }

    /** A camera's live HLS stream URL via HA's camera/stream WS command (null if unsupported). */
    suspend fun cameraStreamUrl(entityId: String): String? = runCatching {
        enforceCameraAllowed(entityId)
        val r = call("camera/stream", buildJsonObject { put("entity_id", entityId); put("format", "hls") }).obj()
        val path = r?.s("url") ?: return@runCatching null
        if (path.startsWith("http://") || path.startsWith("https://")) {
            path
        } else {
            require(path.startsWith("/") && !path.startsWith("//")) { "Invalid stream path" }
            "${Endpoints.ha(http)}$path"
        }
    }.getOrNull()

    /** Fetch an HA-proxied image (e.g. entity_picture, /local/..., media-source://..., or https://...) as bytes. */
    suspend fun proxyImage(path: String): ByteArray = withContext(Dispatchers.IO) {
        val clean = path.trim()
        require(clean.isNotEmpty()) { "Empty image path" }
        require(!clean.startsWith("file:", ignoreCase = true)) { "file:// paths are not permitted" }
        val resolved = if (clean.startsWith("media-source://")) {
            resolveMediaUrl(clean) ?: error("Unable to resolve media source")
        } else {
            clean
        }
        val haBase = Endpoints.ha(http)
        val full = if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
            resolved
        } else {
            require(resolved.startsWith("/") && !resolved.startsWith("//")) { "Relative image path must start with '/'" }
            "$haBase$resolved"
        }
        val sameOrigin = haBase.isNotBlank() && Endpoints.isSameOrigin(full, haBase)
        val b = Request.Builder().url(full)
        if (sameOrigin) {
            b.header("Authorization", "Bearer ${auth.token()}")
        }
        val client = if (sameOrigin) noRedirectHttp else http
        client.newCall(b.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            val contentLength = resp.body.contentLength()
            if (contentLength > MAX_PROXY_IMAGE_BYTES) error("Image too large")
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            resp.body.byteStream().use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_PROXY_IMAGE_BYTES) error("Image exceeds size limit")
                    out.write(buf, 0, n)
                }
            }
            out.toByteArray()
        }
    }

    /** A file HA serves openly under /local (the console's thermal.json). */
    suspend fun local(path: String): JsonElement = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        http.newCall(Request.Builder().url("${Endpoints.ha(http)}/local/$path").build()).execute().use { if (!it.isSuccessful) error("HTTP ${it.code}"); Json.parseToJsonElement(it.body.string()) }
    }

    /** A GET on HA's REST API (e.g. calendars), with the access token (no redirects). */
    suspend fun rest(path: String): JsonElement {
        val raw = executeAuthenticatedRest("GET", "${Endpoints.ha(http)}/api/$path")
        return Json.parseToJsonElement(raw)
    }

    /** A weather entity's forecast ("hourly" / "daily"), by weather.get_forecasts with its response. */
    suspend fun forecast(entityId: String, type: String): List<JsonObject> {
        val r = call("call_service", buildJsonObject {
            put("domain", "weather"); put("service", "get_forecasts")
            put("service_data", buildJsonObject { put("type", type) })
            put("target", buildJsonObject { put("entity_id", entityId) })
            put("return_response", true)
        })
        return r.obj()?.get("response").obj()?.get(entityId).obj()?.get("forecast").arr().orEmpty().map { it.jsonObject }
    }

    /** Fetch uncompleted item summaries for a Home Assistant `todo.*` entity via `todo.get_items`. */
    suspend fun getTodoItems(entityId: String): List<String> {
        val r = call("call_service", buildJsonObject {
            put("domain", "todo"); put("service", "get_items")
            put("service_data", buildJsonObject { put("status", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("needs_action")))) })
            put("target", buildJsonObject { put("entity_id", entityId) })
            put("return_response", true)
        })
        val items = r.obj()?.get("response").obj()?.get(entityId).obj()?.get("items").arr().orEmpty()
        return items.mapNotNull { el ->
            val o = el.obj() ?: return@mapNotNull null
            (o["summary"] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() }
        }
    }

    /** A service with its own data (entity_id inside it, or none). */
    suspend fun service(domain: String, service: String, data: JsonObject, recordHabit: Boolean = true, timeoutMs: Long = 15_000L) {
        val ids = when (val raw = data["entity_id"]) {
            is JsonPrimitive -> listOf(raw.content)
            is kotlinx.serialization.json.JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.content }
            else -> emptyList()
        }
        enforceServiceAllowed(domain, service, ids)
        val pre = if (recordHabit && ids.isNotEmpty()) ids.associateWith { _entities.value[it] } else emptyMap()
        call("call_service", buildJsonObject { put("domain", domain); put("service", service); put("service_data", data) }, timeoutMs = timeoutMs)
        if (recordHabit && ids.isNotEmpty()) emitCall(domain, service, ids, data, pre)
    }

    suspend fun callService(domain: String, service: String, entityIds: List<String>, data: JsonObject = JsonObject(emptyMap()), recordHabit: Boolean = true, timeoutMs: Long = 15_000L) {
        enforceServiceAllowed(domain, service, entityIds)
        val pre = if (recordHabit && entityIds.isNotEmpty()) entityIds.associateWith { _entities.value[it] } else emptyMap()
        call("call_service", buildJsonObject {
            put("domain", domain); put("service", service)
            put("service_data", data)
            put("target", buildJsonObject { put("entity_id", kotlinx.serialization.json.JsonArray(entityIds.map { JsonPrimitive(it) })) })
        }, timeoutMs = timeoutMs)
        if (recordHabit) emitCall(domain, service, entityIds, data, pre)
    }

    suspend fun callService(domain: String, service: String, entityId: String, data: JsonObject = JsonObject(emptyMap()), recordHabit: Boolean = true, timeoutMs: Long = 15_000L) {
        enforceServiceAllowed(domain, service, listOf(entityId))
        val pre = if (recordHabit) mapOf(entityId to _entities.value[entityId]) else emptyMap()
        call("call_service", buildJsonObject {
            put("domain", domain); put("service", service)
            put("service_data", data)
            put("target", buildJsonObject { put("entity_id", entityId) })
        }, timeoutMs = timeoutMs)
        if (recordHabit) emitCall(domain, service, listOf(entityId), data, pre)
    }

    /** Executes captured service calls; throws if any call fails. */
    suspend fun executeServiceCalls(calls: List<com.houseconsole.app.core.ServiceCallSpec>, recordHabit: Boolean = true) {
        val failures = calls.mapNotNull { c -> runCatching { callService(c.domain, c.service, c.entityId, c.data, recordHabit = recordHabit) }.exceptionOrNull()?.let { "${c.entityId}: ${it.message ?: "failed"}" } }
        if (failures.isNotEmpty()) throw IllegalStateException(if (failures.size == 1) failures.first() else "${failures.size}/${calls.size} failed (${failures.first()})")
    }

    /** Calls an HA service with a JSON-encoded service_data string (used by One-Off Promises). */
    suspend fun callServiceRaw(domain: String, service: String, entityId: String, serviceDataJson: String) {
        val data = runCatching { Json.parseToJsonElement(serviceDataJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))
        if (entityId.isNotBlank()) callService(domain, service, entityId, data)
        else service(domain, service, data)
    }
    suspend fun probeHaBrain(): Boolean = runCatching { call("house_control/ping"); true }.getOrDefault(false).also { _haBrainActive.value = it }
    suspend fun callHaBrain(type: String, payload: JsonObject = JsonObject(emptyMap())): Boolean = runCatching { call(type, payload); true }.getOrDefault(false)
    /** A node returned by Home Assistant's `media_player/browse_media` WebSocket API. */
    data class MediaBrowseItem(
        val title: String,
        val mediaClass: String,
        val mediaContentType: String,
        val mediaContentId: String,
        val canPlay: Boolean,
        val canExpand: Boolean,
        val thumbnail: String?,
        val children: List<MediaBrowseItem>,
    )

    private fun parseBrowseItem(o: JsonObject): MediaBrowseItem = MediaBrowseItem(
        title = o.s("title") ?: "",
        mediaClass = o.s("media_class") ?: "",
        mediaContentType = o.s("media_content_type") ?: "",
        mediaContentId = o.s("media_content_id") ?: "",
        canPlay = o.s("can_play") == "true",
        canExpand = o.s("can_expand") == "true",
        thumbnail = o.s("thumbnail")?.takeIf { it.isNotBlank() },
        children = o["children"].arr().orEmpty().mapNotNull { it.obj()?.let(::parseBrowseItem) },
    )

    /** Browses a media_player's library (Music Assistant, Sonos, Spotify, local media, etc.). */
    suspend fun browseMedia(
        entityId: String,
        mediaContentType: String? = null,
        mediaContentId: String? = null,
    ): MediaBrowseItem? {
        val body = buildJsonObject {
            put("entity_id", entityId)
            if (!mediaContentType.isNullOrBlank()) put("media_content_type", mediaContentType)
            if (!mediaContentId.isNullOrBlank()) put("media_content_id", mediaContentId)
        }
        val res = call("media_player/browse_media", body).obj() ?: return null
        return parseBrowseItem(res)
    }

    /** Plays a browsed media item on any target media_player. */
    suspend fun playMedia(entityId: String, mediaContentType: String, mediaContentId: String) {
        callService(
            "media_player",
            "play_media",
            entityId,
            buildJsonObject {
                put("media_content_type", mediaContentType)
                put("media_content_id", mediaContentId)
            },
        )
    }

    /** Creates an event in a Home Assistant calendar entity via `calendar.create_event`. */
    suspend fun createCalendarEvent(
        calendarId: String,
        summary: String,
        start: String,
        end: String,
        allDay: Boolean,
        location: String = "",
        description: String = "",
    ) {
        val data = buildJsonObject {
            put("summary", summary)
            if (allDay) {
                put("start_date", start)
                put("end_date", end)
            } else {
                put("start_date_time", start)
                put("end_date_time", end)
            }
            if (location.isNotBlank()) put("location", location)
            if (description.isNotBlank()) put("description", description)
        }
        callService("calendar", "create_event", calendarId, data)
    }

    /** Publishes a local tablet/device sensor state to HA via `/api/states/<entityId>`. */
    suspend fun publishSensorState(
        entityId: String,
        state: String,
        attributes: JsonObject = JsonObject(emptyMap()),
    ): Boolean = withContext(Dispatchers.IO) {
        if (!_isAdmin.value) return@withContext false
        runCatching {
            val base = Endpoints.ha(http)
            val payload = buildJsonObject {
                put("state", state)
                put("attributes", attributes)
            }.toString()
            val req = Request.Builder()
                .url("$base/api/states/$entityId")
                .header("Authorization", "Bearer ${auth.token()}")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            noRedirectHttp.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    data class AssistResult(val speech: String, val success: Boolean)

    /**
     * Runs a natural-language command or question through Home Assistant's native `assist_pipeline/run`
     * WebSocket API (text-only intent stage).
     */
    suspend fun runAssist(text: String): AssistResult {
        if (isRestrictedOrChildSession()) {
            throw SecurityException("Assist is unavailable under this access policy")
        }
        val ws = socket ?: error("Not connected to Home Assistant")
        val subId = ids.getAndIncrement()
        val ack = CompletableDeferred<JsonElement>()
        val result = CompletableDeferred<AssistResult>()
        pending[subId] = ack
        eventSubs[subId] = { ev ->
            when (ev.s("type")) {
                "intent-end" -> {
                    val resp = ev["data"].obj()?.get("intent_output").obj()?.get("response").obj()
                    val speech = resp?.get("speech").obj()?.get("plain").obj()?.s("speech")?.trim().orEmpty()
                    val rType = resp?.s("response_type").orEmpty()
                    val ok = rType != "error" && speech.isNotEmpty()
                    if (!result.isCompleted) result.complete(AssistResult(speech.ifBlank { "Done" }, ok))
                }
                "error" -> {
                    val msg = ev["data"].obj()?.s("message") ?: "Assist error"
                    if (!result.isCompleted) result.complete(AssistResult(msg, false))
                }
                "run-end" -> {
                    if (!result.isCompleted) result.complete(AssistResult("Done", true))
                }
            }
        }
        try {
            ws.send(buildJsonObject {
                put("id", subId)
                put("type", "assist_pipeline/run")
                put("start_stage", "intent")
                put("end_stage", "intent")
                put("input", buildJsonObject { put("text", text) })
            }.toString())
            withTimeout(8_000) { ack.await() }
            pending.remove(subId)
            return withTimeout(12_000) { result.await() }
        } finally {
            pending.remove(subId)
            eventSubs.remove(subId)
        }
    }

    /**
     * Uploads an image to Home Assistant's built-in Image Storage (`/api/image/upload`, stored in
     * `/config/image/<id>/original` and included in HA backups), returning `/api/image/serve/<id>/original`.
     * Enforces admin-only uploads; falls back to `uploadLocalMedia` if `image_upload` is unavailable.
     */
    suspend fun uploadImage(fileName: String, bytes: ByteArray, mimeType: String = "image/jpeg"): String {
        check(_isAdmin.value) { "Only Home Assistant admins can upload shared household images" }
        val primary = withContext(Dispatchers.IO) {
            runCatching {
                val base = Endpoints.ha(http)
                val body = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("file", fileName, bytes.toRequestBody(mimeType.toMediaType()))
                    .build()
                val raw = executeAuthenticatedRest("POST", "$base/api/image/upload", body)
                val id = Json.parseToJsonElement(raw).obj()?.s("id")?.takeIf { it.isNotBlank() }
                    ?: error("Image upload did not return an image id")
                "/api/image/serve/$id/original"
            }
        }
        return primary.getOrElse { firstErr ->
            Log.w(TAG, "HA /api/image/upload failed (${firstErr.message}); falling back to local media_source")
            uploadLocalMedia(fileName, bytes, mimeType)
        }
    }

    /**
     * Deletes a previously uploaded Home Assistant Image Storage asset (`/api/image/serve/<id>/...`)
     * via the admin-only `image/delete` WebSocket command. No-ops cleanly for non-managed URLs.
     */
    suspend fun deleteUploadedImage(urlOrId: String): Boolean {
        if (!_isAdmin.value) return false
        val imageId = extractHaImageId(urlOrId) ?: return false
        return runCatching {
            call("image/delete", buildJsonObject { put("image_id", imageId) })
            true
        }.getOrDefault(false)
    }

    /** Uploads an audio clip to HA's local media source (`/api/media_source/local_source/upload`). */
    suspend fun uploadLocalMedia(fileName: String, bytes: ByteArray, mimeType: String = "audio/mp4"): String = withContext(Dispatchers.IO) {
        check(!guestModeActive) { "Uploads are disabled in Guest Mode" }
        val base = Endpoints.ha(http)
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("media_content_id", "media-source://media_source/local/.")
            .addFormDataPart("file", fileName, bytes.toRequestBody(mimeType.toMediaType()))
            .build()
        val req = Request.Builder()
            .url("$base/api/media_source/local_source/upload")
            .header("Authorization", "Bearer ${auth.token()}")
            .post(body)
            .build()
        noRedirectHttp.newCall(req).execute().use { resp ->
            val raw = resp.body.string()
            if (!resp.isSuccessful) error("Media upload HTTP ${resp.code}: ${raw.take(120)}")
            val parsed = runCatching { Json.parseToJsonElement(raw).obj()?.s("media_content_id") }.getOrNull()
            parsed?.takeIf { it.isNotBlank() } ?: "media-source://media_source/local/$fileName"
        }
    }

    /** Resolves an HA media_source URI into a signed playable URL. */
    suspend fun resolveMediaUrl(mediaContentId: String): String? = runCatching {
        val r = call("media_source/resolve_media", buildJsonObject { put("media_content_id", mediaContentId) }).obj()
        val path = r?.s("url") ?: return@runCatching null
        if (path.startsWith("http://") || path.startsWith("https://")) {
            path
        } else {
            require(path.startsWith("/") && !path.startsWith("//")) { "Invalid media path" }
            "${Endpoints.ha(http)}$path"
        }
    }.getOrNull()

    /**
     * Resolves an incoming intercom clip ONLY if it comes from HA's own local media source
     * (`media-source://media_source/local/...`) and resolves strictly to the configured HA origin.
     */
    suspend fun resolveTrustedIntercomMediaUrl(mediaContentId: String): String? {
        val clean = mediaContentId.trim()
        if (!clean.startsWith("media-source://media_source/local/") || clean.contains("..")) return null
        val url = resolveMediaUrl(clean) ?: return null
        val haBase = Endpoints.ha(http)
        return url.takeIf { haBase.isNotBlank() && Endpoints.isSameOrigin(url, haBase) }
    }

    /** Per-speaker delivery summary for multi-room voice & TTS broadcasts. */
    data class BroadcastDeliveryReport(
        val succeededIds: List<String>,
        val failedIds: Map<String, String> = emptyMap(),
    ) {
        val totalCount: Int get() = succeededIds.size + failedIds.size
    }

    /** Plays a media_source clip as an announcement on one or more HA media players. */
    suspend fun playMediaAnnounce(speakerIds: List<String>, mediaContentId: String, mimeType: String = "audio/mp4") {
        if (speakerIds.isEmpty()) error("No speakers available for announcement")
        callService(
            domain = "media_player",
            service = "play_media",
            entityIds = speakerIds,
            data = buildJsonObject {
                put("media_content_id", mediaContentId)
                put("media_content_type", mimeType)
                put("announce", true)
            },
            recordHabit = false,
            timeoutMs = 25_000L,
        )
    }

    /**
     * Broadcasts a voice clip across one or more HA speakers with:
     *  - Optional broadcast volume override (snapshots each speaker's pre-broadcast volume & restores after playback)
     *  - Smart duck/resume (remembers speakers that were `playing` and resumes them if they remain paused after `announce`)
     *  - Concurrent per-speaker dispatch returning exact succeeded vs failed speaker IDs
     */
    suspend fun broadcastMediaToSpeakers(
        speakerIds: List<String>,
        mediaContentId: String,
        mimeType: String = "audio/mp4",
        durationMs: Long = 5_000L,
        broadcastVolume: Float? = null,
        duckAndResume: Boolean = true,
    ): BroadcastDeliveryReport {
        val targets = speakerIds.distinct().filter { it.startsWith("media_player.") }
        if (targets.isEmpty()) error("No speakers available for announcement")

        val ents = _entities.value
        val prevSnapshots = targets.associateWith { id ->
            val e = ents[id]
            val wasPlaying = e?.state.equals("playing", ignoreCase = true)
            val prevVol = e?.double("volume_level")?.toFloat()
            wasPlaying to prevVol
        }

        val clampedVol = broadcastVolume?.coerceIn(0.15f, 1.0f)
        if (clampedVol != null) {
            coroutineScope {
                targets.map { id ->
                    async {
                        runCatching {
                            callService(
                                domain = "media_player",
                                service = "volume_set",
                                entityId = id,
                                data = buildJsonObject { put("volume_level", clampedVol.toDouble()) },
                                recordHabit = false,
                                timeoutMs = 8_000L,
                            )
                        }
                    }
                }.awaitAll()
            }
            delay(180L)
        }

        val results = coroutineScope {
            targets.map { id ->
                async {
                    val res = runCatching {
                        callService(
                            domain = "media_player",
                            service = "play_media",
                            entityId = id,
                            data = buildJsonObject {
                                put("media_content_id", mediaContentId)
                                put("media_content_type", mimeType)
                                put("announce", true)
                                if (clampedVol != null) {
                                    put("extra", buildJsonObject { put("volume", clampedVol.toDouble()) })
                                }
                            },
                            recordHabit = false,
                            timeoutMs = 25_000L,
                        )
                    }
                    id to res.exceptionOrNull()?.message
                }
            }.awaitAll()
        }

        val succeeded = results.filter { it.second == null }.map { it.first }
        val failed = results.mapNotNull { (id, err) -> err?.let { id to it } }.toMap()

        if (succeeded.isNotEmpty() && (clampedVol != null || duckAndResume)) {
            val restoreDelayMs = (durationMs + 2_400L).coerceIn(3_800L, 65_000L)
            scope.launch {
                delay(restoreDelayMs)
                for (id in succeeded) {
                    val (wasPlaying, prevVol) = prevSnapshots[id] ?: continue
                    if (clampedVol != null && prevVol != null) {
                        runCatching {
                            callService(
                                domain = "media_player",
                                service = "volume_set",
                                entityId = id,
                                data = buildJsonObject { put("volume_level", prevVol.toDouble().coerceIn(0.0, 1.0)) },
                                recordHabit = false,
                                timeoutMs = 8_000L,
                            )
                        }
                    }
                    if (duckAndResume && wasPlaying) {
                        val curState = _entities.value[id]?.state.orEmpty()
                        if (curState.equals("paused", ignoreCase = true) || curState.equals("idle", ignoreCase = true)) {
                            runCatching {
                                callService(
                                    domain = "media_player",
                                    service = "media_play",
                                    entityId = id,
                                    recordHabit = false,
                                    timeoutMs = 8_000L,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (succeeded.isEmpty()) {
            val firstErr = failed.values.firstOrNull().orEmpty()
            error(firstErr.ifBlank { "Speakers could not play announcement" })
        }
        return BroadcastDeliveryReport(succeededIds = succeeded, failedIds = failed)
    }

    /** Speaks a TTS message on one or more HA media players using `tts.speak` (preferred) or legacy fallbacks. */
    suspend fun speakTts(
        speakerIds: List<String>,
        message: String,
        ttsEntityId: String? = null,
        broadcastVolume: Float? = null,
        duckAndResume: Boolean = true,
    ) {
        val targets = speakerIds.distinct().filter { it.startsWith("media_player.") }
        if (targets.isEmpty()) error("No speakers available for announcement")
        if (message.isBlank()) return

        val ents = _entities.value
        val prevSnapshots = targets.associateWith { id ->
            val e = ents[id]
            (e?.state.equals("playing", ignoreCase = true) == true) to e?.double("volume_level")?.toFloat()
        }
        val clampedVol = broadcastVolume?.coerceIn(0.15f, 1.0f)
        if (clampedVol != null) {
            coroutineScope {
                targets.map { id ->
                    async {
                        runCatching {
                            callService(
                                domain = "media_player",
                                service = "volume_set",
                                entityId = id,
                                data = buildJsonObject { put("volume_level", clampedVol.toDouble()) },
                                recordHabit = false,
                                timeoutMs = 8_000L,
                            )
                        }
                    }
                }.awaitAll()
            }
            delay(180L)
        }

        if (!ttsEntityId.isNullOrBlank()) {
            val playersJson: JsonElement = if (targets.size == 1) JsonPrimitive(targets.first())
            else JsonArray(targets.map { JsonPrimitive(it) })
            callService(
                domain = "tts",
                service = "speak",
                entityId = ttsEntityId,
                data = buildJsonObject {
                    put("media_player_entity_id", playersJson)
                    put("message", message)
                    put("cache", false)
                },
                recordHabit = false,
                timeoutMs = 25_000L,
            )
        } else {
            val legacyData = buildJsonObject {
                put("entity_id", if (targets.size == 1) JsonPrimitive(targets.first()) else JsonArray(targets.map { JsonPrimitive(it) }))
                put("message", message)
            }
            val cloudOk = runCatching { service("tts", "cloud_say", legacyData, recordHabit = false, timeoutMs = 25_000L) }.isSuccess
            if (!cloudOk) {
                runCatching { service("tts", "google_translate_say", legacyData, recordHabit = false, timeoutMs = 25_000L) }
                    .getOrElse { error("No Text-to-Speech integration configured in Home Assistant") }
            }
        }

        if (clampedVol != null || duckAndResume) {
            val estSpeechMs = (2_600L + message.length * 75L).coerceIn(3_500L, 18_000L)
            scope.launch {
                delay(estSpeechMs)
                for (id in targets) {
                    val (wasPlaying, prevVol) = prevSnapshots[id] ?: continue
                    if (clampedVol != null && prevVol != null) {
                        runCatching {
                            callService(
                                domain = "media_player",
                                service = "volume_set",
                                entityId = id,
                                data = buildJsonObject { put("volume_level", prevVol.toDouble().coerceIn(0.0, 1.0)) },
                                recordHabit = false,
                                timeoutMs = 8_000L,
                            )
                        }
                    }
                    if (duckAndResume && wasPlaying) {
                        val curState = _entities.value[id]?.state.orEmpty()
                        if (curState.equals("paused", ignoreCase = true) || curState.equals("idle", ignoreCase = true)) {
                            runCatching {
                                callService(
                                    domain = "media_player",
                                    service = "media_play",
                                    entityId = id,
                                    recordHabit = false,
                                    timeoutMs = 8_000L,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun session() {
        val base = Endpoints.ha(http)
        if (base.isBlank()) { _link.value = Link.Offline; return }
        _link.value = Link.Connecting
        val url = base.replaceFirst("http", "ws") + "/api/websocket"
        val inbox = Channel<String>(Channel.UNLIMITED)
        val ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { inbox.trySend(text) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { inbox.close() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { inbox.close(t) }
        })
        try {
            for (text in inbox) {
                val msg = Json.parseToJsonElement(text)
                val list = if (msg is JsonArray) msg.map { it.jsonObject } else listOf(msg.jsonObject)
                for (m in list) handle(ws, m)
            }
        } finally {
            ws.cancel()
            if (socket === ws) socket = null
            pending.values.forEach { it.completeExceptionally(IllegalStateException("Connection lost")) }
            pending.clear()
            eventSubs.clear()
        }
    }

    private suspend fun handle(ws: WebSocket, m: JsonObject) {
        when (m.s("type")) {
            "auth_required" -> ws.send(buildJsonObject { put("type", "auth"); put("access_token", auth.token()) }.toString())
            "auth_invalid" -> { auth.invalidate(); ws.close(1000, null) }
            "auth_ok" -> {
                socket = ws
                _link.value = Link.Online
                setupJob?.cancel()
                setupJob = scope.launch { runCatching { setup() }.onFailure { Log.w(TAG, "setup: ${it.message}") } }
            }
            "result" -> {
                val id = m["id"]?.jsonPrimitive?.intOrNull ?: return
                val p = pending[id] ?: return
                if ((m["success"] as? JsonPrimitive)?.content == "true") p.complete(m["result"] ?: JsonObject(emptyMap()))
                else p.completeExceptionally(IllegalStateException(m["error"].obj()?.s("message") ?: "Home Assistant refused"))
            }
            "event" -> {
                val evId = m["id"]?.jsonPrimitive?.intOrNull
                val ev = m["event"].obj()
                if (evId == entitySub && ev != null) {
                    applyEntityDeltaCoalesced(ev)
                    scheduleSave()
                } else if (evId != null && ev != null) {
                    eventSubs[evId]?.invoke(ev)
                }
            }
        }
    }

    private fun applyEntityDeltaCoalesced(ev: JsonObject) {
        val isInitialSnapshot = replaceEntitiesOnNext || ev.containsKey("a")
        val nowMs = System.currentTimeMillis()
        var needDelayedFlush = false
        synchronized(entityMergeLock) {
            val base: MutableMap<String, Entity> = if (replaceEntitiesOnNext) {
                replaceEntitiesOnNext = false
                HashMap()
            } else {
                pendingEntityMap ?: HashMap(_entities.value)
            }
            val merged = Compressed.apply(base, ev)
            if (isInitialSnapshot || (nowMs - lastEntityEmitMs) >= 120L) {
                pendingEntityMap = null
                entityFlushJob?.cancel()
                entityFlushJob = null
                lastEntityEmitMs = nowMs
                _entities.value = merged
            } else {
                pendingEntityMap = if (merged is MutableMap<String, Entity>) merged else HashMap(merged)
                if (entityFlushJob?.isActive != true) needDelayedFlush = true
            }
        }
        if (needDelayedFlush) {
            val scheduled = scope.launch {
                delay(120L)
                synchronized(entityMergeLock) {
                    val m = pendingEntityMap
                    pendingEntityMap = null
                    entityFlushJob = null
                    if (m != null) {
                        lastEntityEmitMs = System.currentTimeMillis()
                        _entities.value = HashMap(m)
                    }
                }
            }
            synchronized(entityMergeLock) {
                if (pendingEntityMap != null && entityFlushJob?.isActive != true) {
                    entityFlushJob = scheduled
                } else if (pendingEntityMap == null) {
                    scheduled.cancel()
                }
            }
        }
    }

    suspend fun refreshHaAccounts(): List<HaAccount> {
        if (!_isAdmin.value) return emptyList()
        val list = runCatching {
            call("config/auth/list").arr().orEmpty().mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val systemGen = (o["system_generated"] as? JsonPrimitive)?.content == "true"
                if (systemGen) return@mapNotNull null
                val id = o.s("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = o.s("name")?.takeIf { it.isNotBlank() } ?: o.s("username").orEmpty().ifBlank { "User" }
                val groupIds = (o["group_ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
                val isAdmin = (o["is_admin"] as? JsonPrimitive)?.content == "true" || "system-admin" in groupIds
                val isOwner = (o["is_owner"] as? JsonPrimitive)?.content == "true"
                val isActive = (o["is_active"] as? JsonPrimitive)?.content != "false"
                HaAccount(id = id, name = name, isAdmin = isAdmin, isOwner = isOwner, isActive = isActive)
            }.sortedWith(compareBy<HaAccount> { it.isAdmin }.thenBy { it.name.lowercase() })
        }.getOrElse { emptyList() }
        if (list.isNotEmpty()) _haAccounts.value = list
        return list
    }

    /** After each (re)connect: current user, shared household config, entity stream, areas, labels, and subscriptions. */
    private suspend fun setup() {
        // 1. Identify current HA user & admin privileges (available to every HA user)
        runCatching {
            val u = call("auth/current_user").obj()
            if (u != null) {
                val user = HaUser(
                    id = u.s("id").orEmpty(),
                    name = u.s("name").orEmpty().ifBlank { "Home Assistant user" },
                    isAdmin = (u["is_admin"] as? JsonPrimitive)?.content == "true",
                    isOwner = (u["is_owner"] as? JsonPrimitive)?.content == "true",
                )
                _currentUser.value = user
                _isAdmin.value = user.isAdmin
                if (user.isAdmin) {
                    runCatching { refreshHaAccounts() }
                } else {
                    _haAccounts.value = emptyList()
                }
            }
        }.onFailure { Log.w(TAG, "auth/current_user: ${it.message}") }

        // 1b. Fetch Home Assistant's configured home timezone & unit system so schedules, tariffs, and °F/°C display match the house
        runCatching {
            val cfgObj = call("get_config").obj()
            val tzId = cfgObj?.s("time_zone")?.trim().orEmpty()
            if (tzId.isNotEmpty()) {
                _homeZone.value = java.time.ZoneId.of(tzId)
                runCatching { homeTzFile?.writeText(tzId) }
            }
            val us = com.houseconsole.app.core.HaUnitSystem.fromGetConfig(cfgObj)
            _unitSystem.value = us
            runCatching {
                homeUnitsFile?.writeText(accessJson.encodeToString(com.houseconsole.app.core.HaUnitSystem.serializer(), us))
            }
        }.onFailure { Log.w(TAG, "get_config: ${it.message}") }

        val id = ids.getAndIncrement()
        entitySub = id
        replaceEntitiesOnNext = true
        val done = CompletableDeferred<JsonElement>(); pending[id] = done
        try {
            socket?.send(buildJsonObject { put("id", id); put("type", "subscribe_entities") }.toString())
            withTimeout(15_000) { done.await() }
        } finally {
            pending.remove(id)
        }

        // 2. Load the single HA-wide household config (readable by ALL users, editable by HA admins)
        val sharedLoadedOk = loadSharedConfigWithStatus()
        // 2b. Probe optional HA Brain, synced House Brain log, Family Chat & notify services
        scope.launch { probeHaBrain(); runCatching { loadBrainLog() } }
        scope.launch { runCatching { loadFamilyMessages() } }
        scope.launch { runCatching { refreshNotifyServices() } }
        if (_isAdmin.value) {
            scope.launch { runCatching { ingestRelayedFamilyMessages() } }
        }

        val floorList = runCatching { call("config/floor_registry/list").arr().orEmpty().mapNotNull { it as? JsonObject } }.getOrNull().orEmpty()
        val floors = floorList.mapNotNull { o ->
            val fid = o.s("floor_id") ?: return@mapNotNull null
            fid to (o.s("name") ?: "")
        }.toMap()
        val floorLevel = floorList.mapNotNull { o ->
            val fid = o.s("floor_id") ?: return@mapNotNull null
            fid to (o.s("level")?.toIntOrNull() ?: 0)
        }.toMap()
        _areas.value = runCatching { call("config/area_registry/list").arr().orEmpty() }.getOrDefault(emptyList()).mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val aid = o.s("area_id") ?: return@mapNotNull null
            val f = o.s("floor_id")
            Area(aid, o.s("name") ?: aid, f?.let { x -> floors[x] ?: x }, o.s("icon"), f?.let { x -> floorLevel[x] } ?: 99)
        }
        val devList = runCatching { call("config/device_registry/list").arr().orEmpty().mapNotNull { it as? JsonObject } }.getOrDefault(emptyList())
        val devs = devList.mapNotNull { d ->
            val did = d.s("id") ?: return@mapNotNull null
            did to Device(d.s("name_by_user") ?: d.s("name") ?: "", d.s("model"), d.s("manufacturer"))
        }.toMap()
        val deviceArea = devList.mapNotNull { d ->
            val did = d.s("id") ?: return@mapNotNull null
            d.s("area_id")?.let { did to it }
        }.toMap()
        val shown = runCatching {
            call("config/entity_registry/list_for_display").obj()?.get("entities").arr().orEmpty().mapNotNull { it as? JsonObject }
        }.getOrDefault(emptyList())
        val excluded = Endpoints.currentConfig().entities.excludedEntities.toSet()
        val isHidden: (JsonObject) -> Boolean = { e -> e.s("hb").let { hb -> hb != null && hb != "false" && hb.isNotBlank() } }
        _devices.value = shown.mapNotNull { e ->
            val ei = e.s("ei") ?: return@mapNotNull null
            e.s("di")?.let { devs[it] }?.let { ei to it }
        }.toMap()
        _platforms.value = shown.mapNotNull { e ->
            val ei = e.s("ei")
            val pl = e.s("pl")
            if (!ei.isNullOrBlank() && !pl.isNullOrBlank()) ei to pl else null
        }.toMap()
        _hidden.value = shown.filter(isHidden).mapNotNull { it.s("ei") }.toSet() + excluded
        _areaOf.value = shown.filter { e -> val ei = e.s("ei"); ei != null && !isHidden(e) && ei !in excluded }
            .mapNotNull { e ->
                val ei = e.s("ei") ?: return@mapNotNull null
                val area = e.s("ai") ?: e.s("di")?.let { deviceArea[it] }
                area?.let { ei to it }
            }.toMap()
        val labelsLoadedOk = refreshLabels(devList, shown)
        if (sharedLoadedOk && labelsLoadedOk) {
            _policyReady.value = true
            recomputeAccessPolicy()
        } else {
            // Fail closed on transient load failure and schedule a prompt retry
            recomputeAccessPolicy()
            scope.launch {
                delay(2_500L)
                if (_link.value == Link.Online && !_policyReady.value) {
                    val cfgRetry = loadSharedConfigWithStatus()
                    val lblRetry = refreshLabels()
                    if (cfgRetry && lblRetry) _policyReady.value = true
                    recomputeAccessPolicy()
                }
            }
        }
        // Live-refresh HA labels when user tags/untags devices or entities in Home Assistant (admin-only WS event)
        if (_isAdmin.value) {
            listOf("device_registry_updated", "entity_registry_updated", "label_registry_updated").forEach { evType ->
                runCatching {
                    val subId = ids.getAndIncrement()
                    val subDone = CompletableDeferred<JsonElement>()
                    pending[subId] = subDone
                    eventSubs[subId] = { _ -> scope.launch { runCatching { refreshLabels(); recomputeAccessPolicy() } } }
                    socket?.send(buildJsonObject { put("id", subId); put("type", "subscribe_events"); put("event_type", evType) }.toString())
                    withTimeout(4_000) { subDone.await() }
                    pending.remove(subId)
                }
            }
        }
        // Live-refresh shared household config whenever an HA admin updates it (lovelace_updated is allowed for all users)
        runCatching {
            val subId = ids.getAndIncrement()
            val subDone = CompletableDeferred<JsonElement>()
            pending[subId] = subDone
            eventSubs[subId] = { ev ->
                val urlPath = ev["data"].obj()?.s("url_path")
                if (urlPath == com.houseconsole.app.core.AppConfig.HA_CONFIG_STORAGE_URL_PATH) {
                    scope.launch { runCatching { loadSharedConfig(); recomputeAccessPolicy() } }
                } else if (urlPath == com.houseconsole.app.assistant.BrainLogSync.HA_STORAGE_URL_PATH) {
                    scope.launch { runCatching { loadBrainLog() } }
                } else if (urlPath == com.houseconsole.app.family.FamilyMessaging.HA_STORAGE_URL_PATH) {
                    scope.launch { runCatching { loadFamilyMessages() } }
                }
            }
            socket?.send(buildJsonObject { put("id", subId); put("type", "subscribe_events"); put("event_type", "lovelace_updated") }.toString())
            withTimeout(4_000) { subDone.await() }
            pending.remove(subId)
        }
        // Subscribe to device-to-device intercom events (HA restricts custom event subscriptions to admins)
        if (_isAdmin.value) {
            runCatching {
                val subId = ids.getAndIncrement()
                val subDone = CompletableDeferred<JsonElement>()
                pending[subId] = subDone
                eventSubs[subId] = { _ -> scope.launch { runCatching { ingestRelayedFamilyMessages() } } }
                socket?.send(buildJsonObject { put("id", subId); put("type", "subscribe_events"); put("event_type", "persistent_notifications_updated") }.toString())
                withTimeout(4_000) { subDone.await() }
                pending.remove(subId)
            }
            runCatching {
                val subId = ids.getAndIncrement()
                val subDone = CompletableDeferred<JsonElement>()
                pending[subId] = subDone
                eventSubs[subId] = { ev -> parseIntercomEvent(ev)?.let { _intercomEvents.tryEmit(it) } }
                socket?.send(buildJsonObject {
                    put("id", subId)
                    put("type", "subscribe_events")
                    put("event_type", com.houseconsole.app.core.AppConfig.HA_INTERCOM_EVENT_TYPE)
                }.toString())
                withTimeout(6_000) { subDone.await() }
                pending.remove(subId)
            }.onFailure { if (com.houseconsole.app.BuildConfig.DEBUG) Log.w(TAG, "intercom subscribe: ${it.message}") }
        }
        scheduleSave()
    }

    /** Refreshes HA labels & access policy on foreground resume for non-admin sessions (since registry events are admin-only). */
    suspend fun refreshLabelsIfNonAdmin() {
        if (_link.value != Link.Online || _isAdmin.value) return
        runCatching {
            refreshLabels()
            loadSharedConfig()
            recomputeAccessPolicy()
        }
    }

    @Volatile private var lastRemoteLovelaceDoc: JsonObject? = null

    private suspend fun loadSharedConfigWithStatus(): Boolean {
        val result = runCatching {
            val doc = call(
                "lovelace/config",
                buildJsonObject { put("url_path", com.houseconsole.app.core.AppConfig.HA_CONFIG_STORAGE_URL_PATH) },
            ).obj()
            if (doc != null) lastRemoteLovelaceDoc = doc
            doc?.let { com.houseconsole.app.core.AppConfig.parseSharedFromLovelaceDoc(it) }
        }
        val errMsg = result.exceptionOrNull()?.message.orEmpty()
        val missingDashboard = errMsg.contains("Unable to find", ignoreCase = true) ||
            errMsg.contains("config_not_found", ignoreCase = true) ||
            errMsg.contains("not found", ignoreCase = true)
        if (result.isFailure && !missingDashboard) {
            return false
        }
        val fromStorage = result.getOrNull()
        if (fromStorage != null) {
            _remoteSharedConfig.value = fromStorage
        }
        _remoteConfigChecked.value = true
        return true
    }

    /**
     * Loads the single Home Assistant-wide household config (`house-console-config` Lovelace storage).
     * Admin-writable only via Home Assistant's Lovelace storage API; readable by ALL HA users.
     */
    suspend fun loadSharedConfig(): com.houseconsole.app.core.SharedHomeConfig? {
        loadSharedConfigWithStatus()
        return _remoteSharedConfig.value
    }

    /**
     * Persists the single Home Assistant-wide household config into HA's native `.storage/` via a
     * hidden Lovelace storage dashboard (`url_path = "house-console-config"`, `show_in_sidebar = false`,
     * `require_admin = false`). Enforced admin-only both here and server-side by Home Assistant;
     * survives HA restarts with zero manual YAML and live-notifies all connected users via `lovelace_updated`.
     */
    suspend fun saveSharedConfig(shared: com.houseconsole.app.core.SharedHomeConfig) {
        check(_isAdmin.value) { "Only Home Assistant admins can edit household configuration" }
        val urlPath = com.houseconsole.app.core.AppConfig.HA_CONFIG_STORAGE_URL_PATH
        val remoteDoc = runCatching {
            call("lovelace/config", buildJsonObject { put("url_path", urlPath) }).obj()
        }.getOrNull() ?: lastRemoteLovelaceDoc
        val doc = com.houseconsole.app.core.AppConfig.mergeLovelaceConfigDoc(
            remoteDoc,
            com.houseconsole.app.core.AppConfig.buildLovelaceConfigDoc(shared),
        )
        val savePayload = buildJsonObject {
            put("url_path", urlPath)
            put("config", doc)
        }
        val firstTry = runCatching { call("lovelace/config/save", savePayload) }
        if (firstTry.isFailure) {
            // Create the hidden storage dashboard on first write (idempotent if already present)
            runCatching {
                call(
                    "lovelace/dashboards/create",
                    buildJsonObject {
                        put("url_path", urlPath)
                        put("title", "House Console Config")
                        put("icon", "mdi:home-cog")
                        put("require_admin", false)
                        put("show_in_sidebar", false)
                        put("mode", "storage")
                    },
                )
            }
            call("lovelace/config/save", savePayload)
        }
        lastRemoteLovelaceDoc = doc
        _remoteSharedConfig.value = shared
        _remoteConfigChecked.value = true
    }

    /**
     * Loads the household-wide House Brain activity log from Home Assistant's hidden Lovelace storage
     * (`url_path = "house-console-brain-log"`). Readable by all users; survives HA restarts.
     */
    suspend fun loadBrainLog(): List<com.houseconsole.app.assistant.AssistantLogEntry> {
        val entries = runCatching {
            val doc = call(
                "lovelace/config",
                buildJsonObject { put("url_path", com.houseconsole.app.assistant.BrainLogSync.HA_STORAGE_URL_PATH) },
            ).obj()
            doc?.let { com.houseconsole.app.assistant.BrainLogSync.parseFromLovelaceDoc(it) }
        }.getOrNull()
        if (entries != null) {
            _remoteBrainLog.value = entries
        }
        return _remoteBrainLog.value
    }

    /**
     * Merges [localEntries] with the remote House Brain log and persists to Home Assistant's hidden
     * Lovelace storage (`house-console-brain-log`). Admin-only; auto-creates the hidden storage
     * dashboard on first write and live-notifies all connected devices via `lovelace_updated`.
     */
    suspend fun saveBrainLog(localEntries: List<com.houseconsole.app.assistant.AssistantLogEntry>): List<com.houseconsole.app.assistant.AssistantLogEntry> {
        if (!_isAdmin.value) return _remoteBrainLog.value
        val urlPath = com.houseconsole.app.assistant.BrainLogSync.HA_STORAGE_URL_PATH
        val remoteEntries = runCatching {
            call("lovelace/config", buildJsonObject { put("url_path", urlPath) }).obj()
                ?.let { com.houseconsole.app.assistant.BrainLogSync.parseFromLovelaceDoc(it) }
        }.getOrNull() ?: _remoteBrainLog.value
        val merged = com.houseconsole.app.assistant.BrainLogSync.mergeLogs(
            local = localEntries,
            remote = remoteEntries,
            maxKeep = com.houseconsole.app.assistant.BrainLogSync.MAX_REMOTE_ENTRIES,
        )
        val doc = com.houseconsole.app.assistant.BrainLogSync.buildLovelaceDoc(merged, System.currentTimeMillis())
        val savePayload = buildJsonObject {
            put("url_path", urlPath)
            put("config", doc)
        }
        val firstTry = runCatching { call("lovelace/config/save", savePayload) }
        if (firstTry.isFailure) {
            runCatching {
                call(
                    "lovelace/dashboards/create",
                    buildJsonObject {
                        put("url_path", urlPath)
                        put("title", "House Console Brain Log")
                        put("icon", "mdi:brain")
                        put("require_admin", false)
                        put("show_in_sidebar", false)
                        put("mode", "storage")
                    },
                )
            }
            call("lovelace/config/save", savePayload)
        }
        _remoteBrainLog.value = merged
        return merged
    }

    /**
     * Writes a best-effort entry into Home Assistant's native Logbook (`logbook.log`) so House Brain
     * actions and their explanations are also visible in Home Assistant's own Activity / Logbook UI.
     */
    suspend fun writeLogbookEntry(title: String, reason: String, entityId: String? = null) {
        if (!_isAdmin.value) return
        val msg = if (reason.isNotBlank()) "$title — $reason" else title
        runCatching {
            service(
                "logbook",
                "log",
                buildJsonObject {
                    put("name", "House Brain")
                    put("message", msg.take(480))
                    if (!entityId.isNullOrBlank()) put("entity_id", entityId)
                    put("domain", "homeassistant")
                },
            )
        }
    }

    /** Loads the live set of available Home Assistant `notify.<service>` names via `get_services`. */
    suspend fun refreshNotifyServices(): Set<String> {
        val services = runCatching {
            call("get_services").obj()?.get("notify")?.obj()?.keys.orEmpty()
        }.getOrNull()
        if (services != null && services.isNotEmpty()) {
            _notifyServices.value = services
        }
        return _notifyServices.value
    }

    /**
     * Loads synced Family Chat messages from Home Assistant's hidden Lovelace storage
     * (`url_path = "house-console-family-chat"`). Readable by all household users; survives HA restarts.
     */
    suspend fun loadFamilyMessages(): List<com.houseconsole.app.family.FamilyMessage> {
        if (guestModeActive) return emptyList()
        val entries = runCatching {
            val doc = call(
                "lovelace/config",
                buildJsonObject { put("url_path", com.houseconsole.app.family.FamilyMessaging.HA_STORAGE_URL_PATH) },
            ).obj()
            doc?.let { com.houseconsole.app.family.FamilyMessaging.parseFromLovelaceDoc(it) }
        }.getOrNull()
        if (entries != null) {
            _familyMessages.value = com.houseconsole.app.family.FamilyMessaging.mergeMessages(
                local = _familyMessages.value,
                remote = entries,
            )
        }
        return _familyMessages.value
    }

    /**
     * Admin-only persistence helper: merges [extraMessages] with remote `house-console-family-chat`
     * storage and saves via `lovelace/config/save` (auto-creating the hidden storage dashboard on first write).
     */
    private suspend fun persistFamilyMessagesAdmin(
        extraMessages: List<com.houseconsole.app.family.FamilyMessage>,
    ): List<com.houseconsole.app.family.FamilyMessage> {
        val urlPath = com.houseconsole.app.family.FamilyMessaging.HA_STORAGE_URL_PATH
        val remote = runCatching {
            call("lovelace/config", buildJsonObject { put("url_path", urlPath) }).obj()
                ?.let { com.houseconsole.app.family.FamilyMessaging.parseFromLovelaceDoc(it) }
        }.getOrNull() ?: _familyMessages.value
        val merged = com.houseconsole.app.family.FamilyMessaging.mergeMessages(
            local = _familyMessages.value + extraMessages,
            remote = remote,
        )
        val doc = com.houseconsole.app.family.FamilyMessaging.buildLovelaceDoc(merged, System.currentTimeMillis())
        val savePayload = buildJsonObject {
            put("url_path", urlPath)
            put("config", doc)
        }
        val firstTry = runCatching { call("lovelace/config/save", savePayload) }
        if (firstTry.isFailure) {
            runCatching {
                call(
                    "lovelace/dashboards/create",
                    buildJsonObject {
                        put("url_path", urlPath)
                        put("title", "House Console Family Chat")
                        put("icon", "mdi:message-text")
                        put("require_admin", false)
                        put("show_in_sidebar", false)
                        put("mode", "storage")
                    },
                )
            }
            call("lovelace/config/save", savePayload)
        }
        _familyMessages.value = merged
        return merged
    }

    /** Relays a self-pause/resume state for non-admin adults so online admin consoles sync `pausedMembers`. */
    suspend fun relaySelfPause(personId: String, untilMs: Long) {
        if (guestModeActive || !personId.startsWith("person.")) return
        val slug = personId.removePrefix("person.").replace(Regex("[^a-zA-Z0-9_]"), "_")
        val nid = "$PAUSE_RELAY_PREFIX$slug"
        val payload = buildJsonObject {
            put("personId", personId)
            put("untilMs", untilMs)
            put("ts", System.currentTimeMillis())
        }.toString()
        runCatching {
            call(
                "call_service",
                buildJsonObject {
                    put("domain", "persistent_notification")
                    put("service", "create")
                    put(
                        "service_data",
                        buildJsonObject {
                            put("notification_id", nid)
                            put("title", "House Console Pause Sync")
                            put("message", payload)
                        },
                    )
                },
            )
        }
    }

    /**
     * Ingests ephemeral non-admin family message relays (`hc_fmsg_*`) and adult pause relays
     * (`hc_fpause_*`) from HA persistent notifications and immediately dismisses them.
     */
    suspend fun ingestRelayedFamilyMessages() {
        if (!_isAdmin.value || _link.value != Link.Online) return
        val raw = runCatching { call("persistent_notification/get").arr().orEmpty() }.getOrNull().orEmpty()
        val relayed = mutableListOf<Pair<String, com.houseconsole.app.family.FamilyMessage>>()
        val pauseUpdates = mutableListOf<Triple<String, String, Long>>()
        val entitiesSnap = _entities.value

        for (el in raw) {
            val o = el.obj() ?: continue
            val nid = o.s("notification_id") ?: continue
            val body = o.s("message").orEmpty()
            val creatorUserId = o["context"].obj()?.s("user_id")
            if (nid.startsWith(PAUSE_RELAY_PREFIX)) {
                val pobj = runCatching { Json.parseToJsonElement(body.trim()).jsonObject }.getOrNull() ?: continue
                val pid = pobj.s("personId") ?: continue
                val until = (pobj["untilMs"] as? JsonPrimitive)?.longOrNull ?: continue
                val pUser = entitiesSnap[pid]?.str("user_id")
                if (!creatorUserId.isNullOrBlank() && !pUser.isNullOrBlank() && creatorUserId != pUser) continue
                pauseUpdates += Triple(nid, pid, until)
                continue
            }
            val msg = com.houseconsole.app.family.FamilyMessaging.parseRelayEnvelope(nid, body) ?: continue
            val senderEnt = entitiesSnap[msg.senderPersonId] ?: continue
            val senderUserId = senderEnt.str("user_id")
            if (!creatorUserId.isNullOrBlank() && !senderUserId.isNullOrBlank() && creatorUserId != senderUserId) {
                continue
            }
            relayed += nid to msg
        }

        if (pauseUpdates.isNotEmpty()) {
            val shared = _remoteSharedConfig.value ?: Endpoints.currentConfig().toSharedHomeConfig()
            val fl = shared.entities.familyLocator
            val nowMs = System.currentTimeMillis()
            val nextMap = fl.pausedMembers.filterValues { it > nowMs }.toMutableMap()
            for ((nid, pid, until) in pauseUpdates) {
                if (until > nowMs) nextMap[pid] = until else nextMap.remove(pid)
                runCatching {
                    call(
                        "call_service",
                        buildJsonObject {
                            put("domain", "persistent_notification")
                            put("service", "dismiss")
                            put("service_data", buildJsonObject { put("notification_id", nid) })
                        },
                    )
                }
            }
            val updated = shared.copy(
                updatedAt = System.currentTimeMillis(),
                entities = shared.entities.copy(familyLocator = fl.copy(pausedMembers = nextMap)),
            )
            runCatching { saveSharedConfig(updated) }
        }

        if (relayed.isEmpty()) return
        // Promote validated inline non-admin base64 voice notes into HA's local media_source.
        val promoted = relayed.map { (nid, msg) ->
            val upgraded = if (msg.audioMediaId.isBlank() && msg.audioBase64.isNotBlank()) {
                runCatching {
                    val decoded = Base64.decode(msg.audioBase64, Base64.DEFAULT)
                    if (decoded.size in 128..MAX_RELAY_AUDIO_BYTES && isValidAudioBytes(decoded)) {
                        val safeSuffix = msg.id.takeLast(4).replace(Regex("[^a-zA-Z0-9_-]"), "0")
                        val fileName = "fmsg_${msg.ts}_$safeSuffix.m4a"
                        val mediaId = uploadLocalMedia(fileName, decoded, "audio/mp4")
                        msg.copy(audioMediaId = mediaId, audioBase64 = "")
                    } else {
                        msg.copy(audioBase64 = "")
                    }
                }.getOrDefault(msg.copy(audioBase64 = ""))
            } else {
                msg
            }
            nid to upgraded
        }
        runCatching {
            persistFamilyMessagesAdmin(promoted.map { it.second })
            for ((nid, _) in promoted) {
                runCatching {
                    call(
                        "call_service",
                        buildJsonObject {
                            put("domain", "persistent_notification")
                            put("service", "dismiss")
                            put("service_data", buildJsonObject { put("notification_id", nid) })
                        },
                    )
                }
            }
        }
    }

    /**
     * Sends a direct or group family message from the Family screen:
     *  1. Dispatches instant Home Assistant `notify.mobile_app_*` push notifications to the recipient's phone(s).
     *  2. Persists the message to synced `house-console-family-chat` storage (directly if admin, or via ephemeral
     *     `hc_fmsg_*` relay ingested by the House Brain / any admin device for non-admin/child accounts).
     *  Never available in Guest Mode.
     */
    suspend fun sendFamilyMessage(
        senderPersonId: String,
        senderName: String,
        senderDeviceId: String,
        recipientPersonId: String,
        recipientName: String,
        text: String,
    ): com.houseconsole.app.family.FamilyMessage {
        if (guestModeActive) throw SecurityException("Family messaging is unavailable in Guest Mode")
        val cleanText = text.trim().take(com.houseconsole.app.family.FamilyMessaging.MAX_TEXT_LENGTH)
        require(cleanText.isNotEmpty()) { "Message cannot be empty" }

        val nowMs = System.currentTimeMillis()
        val msgId = "${senderDeviceId.take(10).ifBlank { "dev" }}_${nowMs}_${(Math.random() * 9000 + 1000).toInt()}"
        val ents = _entities.value
        val availNotify = _notifyServices.value.ifEmpty { runCatching { refreshNotifyServices() }.getOrDefault(emptySet()) }
        val notifyTargets = com.houseconsole.app.family.FamilyMessaging.resolveNotifyServices(
            recipientPersonId = recipientPersonId,
            senderPersonId = senderPersonId,
            entities = ents,
            availableNotifyServices = availNotify,
        )

        val pushTitle = if (recipientPersonId == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) {
            "$senderName · Family"
        } else {
            senderName
        }
        val threadKey = com.houseconsole.app.family.FamilyMessaging.threadKey(senderPersonId, recipientPersonId)
        var pushCount = 0
        for (svc in notifyTargets) {
            // Strictly allow only mobile_app_* phone push services (safe for both admin & non-admin accounts)
            if (!svc.startsWith("mobile_app_")) continue
            runCatching {
                call(
                    "call_service",
                    buildJsonObject {
                        put("domain", "notify")
                        put("service", svc)
                        put(
                            "service_data",
                            buildJsonObject {
                                put("title", pushTitle)
                                put("message", cleanText)
                                put(
                                    "data",
                                    buildJsonObject {
                                        put("tag", "hc-msg-${threadKey.take(48)}")
                                        put("group", "house-family-chat")
                                        put("channel", "Family Messages")
                                    },
                                )
                            },
                        )
                    },
                )
                pushCount++
            }
        }

        val deliveryNote = when {
            recipientPersonId == com.houseconsole.app.family.FamilyMessaging.HOME_ID -> "Sent to Home Tablet"
            pushCount > 1 -> "In-app + pushed to $pushCount devices"
            pushCount == 1 -> "In-app + phone push sent"
            else -> "Delivered in House Console"
        }
        val message = com.houseconsole.app.family.FamilyMessage(
            id = msgId,
            ts = nowMs,
            senderPersonId = senderPersonId,
            senderName = senderName,
            senderDeviceId = senderDeviceId,
            recipientPersonId = recipientPersonId,
            recipientName = recipientName,
            text = cleanText,
            pushSent = pushCount > 0,
            deliveryNote = deliveryNote,
        )

        // Optimistically update local feed right away
        _familyMessages.value = com.houseconsole.app.family.FamilyMessaging.mergeMessages(
            local = _familyMessages.value + message,
            remote = emptyList(),
        )

        if (_isAdmin.value) {
            runCatching { persistFamilyMessagesAdmin(listOf(message)) }
                .onFailure { Log.w(TAG, "persistFamilyMessagesAdmin failed: ${it.message}") }
        } else {
            // Relay via ephemeral notification so the always-on House Brain / any admin persists & broadcasts it
            runCatching {
                call(
                    "call_service",
                    buildJsonObject {
                        put("domain", "persistent_notification")
                        put("service", "create")
                        put(
                            "service_data",
                            buildJsonObject {
                                put("notification_id", "${com.houseconsole.app.family.FamilyMessaging.RELAY_NOTIF_PREFIX}$msgId")
                                put("title", "Family Message Relay")
                                put("message", com.houseconsole.app.family.FamilyMessaging.encodeRelayEnvelope(message))
                            },
                        )
                    },
                )
            }.onFailure { Log.w(TAG, "family message relay failed: ${it.message}") }
        }
        return message
    }

    /**
     * Sends a direct or group **voice message** to another family member, Family Chat, or Home Tablet.
     *  - Admin accounts upload `.m4a` audio straight to HA's local `media_source`.
     *  - Non-admin / child accounts gracefully fall back to compact inline base64 relay (<= 48 KB)
     *    which any online admin console / Wall Tablet auto-promotes into HA `media_source` on ingest.
     *  - Dispatches instant `notify.mobile_app_*` phone push notifications (`🎤 Voice message (0:07)`).
     */
    suspend fun sendFamilyVoiceMessage(
        senderPersonId: String,
        senderName: String,
        senderDeviceId: String,
        recipientPersonId: String,
        recipientName: String,
        audioBytes: ByteArray,
        durationSec: Int,
        waveform: List<Int>,
        preUploadedMediaId: String? = null,
    ): com.houseconsole.app.family.FamilyMessage {
        if (guestModeActive) throw SecurityException("Family messaging is unavailable in Guest Mode")
        require(audioBytes.size >= 256 || !preUploadedMediaId.isNullOrBlank()) { "Voice clip is too short" }

        val nowMs = System.currentTimeMillis()
        val msgId = "${senderDeviceId.take(10).ifBlank { "dev" }}_${nowMs}_${(Math.random() * 9000 + 1000).toInt()}"
        val cleanDur = durationSec.coerceIn(1, 60)
        val cleanWave = waveform.take(24).map { it.coerceIn(8, 100) }

        var uploadedMediaId = preUploadedMediaId?.trim().orEmpty()
        var inlineBase64 = ""
        if (uploadedMediaId.isBlank()) {
            if (_isAdmin.value) {
                uploadedMediaId = uploadLocalMedia("fmsg_${nowMs}.m4a", audioBytes, "audio/mp4")
            } else {
                // Non-admin accounts cannot call /api/media_source/local_source/upload directly in HA;
                // try once in case custom permissions allow it, otherwise use compact inline relay.
                val tryUpload = runCatching { uploadLocalMedia("fmsg_${nowMs}.m4a", audioBytes, "audio/mp4") }.getOrNull()
                if (!tryUpload.isNullOrBlank()) {
                    uploadedMediaId = tryUpload
                } else {
                    require(audioBytes.size <= com.houseconsole.app.family.FamilyMessaging.MAX_INLINE_AUDIO_BYTES) {
                        "Keep voice notes under ~12 seconds on standard accounts"
                    }
                    inlineBase64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
                }
            }
        }

        val summaryText = com.houseconsole.app.family.FamilyMessaging.voiceNoteSummaryText(cleanDur)
        val ents = _entities.value
        val availNotify = _notifyServices.value.ifEmpty { runCatching { refreshNotifyServices() }.getOrDefault(emptySet()) }
        val notifyTargets = com.houseconsole.app.family.FamilyMessaging.resolveNotifyServices(
            recipientPersonId = recipientPersonId,
            senderPersonId = senderPersonId,
            entities = ents,
            availableNotifyServices = availNotify,
        )

        val pushTitle = if (recipientPersonId == com.houseconsole.app.family.FamilyMessaging.FAMILY_GROUP_ID) {
            "$senderName · Family"
        } else {
            senderName
        }
        val threadKey = com.houseconsole.app.family.FamilyMessaging.threadKey(senderPersonId, recipientPersonId)
        var pushCount = 0
        for (svc in notifyTargets) {
            if (!svc.startsWith("mobile_app_")) continue
            runCatching {
                call(
                    "call_service",
                    buildJsonObject {
                        put("domain", "notify")
                        put("service", svc)
                        put(
                            "service_data",
                            buildJsonObject {
                                put("title", pushTitle)
                                put("message", "🎤 $summaryText")
                                put(
                                    "data",
                                    buildJsonObject {
                                        put("tag", "hc-msg-${threadKey.take(48)}")
                                        put("group", "house-family-chat")
                                        put("channel", "Family Messages")
                                    },
                                )
                            },
                        )
                    },
                )
                pushCount++
            }
        }

        val deliveryNote = when {
            recipientPersonId == com.houseconsole.app.family.FamilyMessaging.HOME_ID -> "Voice note sent to Home Tablet"
            pushCount > 1 -> "Voice note + pushed to $pushCount devices"
            pushCount == 1 -> "Voice note + phone push sent"
            else -> "Voice note delivered in House Console"
        }
        val message = com.houseconsole.app.family.FamilyMessage(
            id = msgId,
            ts = nowMs,
            senderPersonId = senderPersonId,
            senderName = senderName,
            senderDeviceId = senderDeviceId,
            recipientPersonId = recipientPersonId,
            recipientName = recipientName,
            text = summaryText,
            pushSent = pushCount > 0,
            deliveryNote = deliveryNote,
            audioMediaId = uploadedMediaId,
            audioBase64 = inlineBase64,
            audioDurationSec = cleanDur,
            audioWaveform = cleanWave,
        )

        _familyMessages.value = com.houseconsole.app.family.FamilyMessaging.mergeMessages(
            local = _familyMessages.value + message,
            remote = emptyList(),
        )

        if (_isAdmin.value) {
            runCatching { persistFamilyMessagesAdmin(listOf(message)) }
                .onFailure { Log.w(TAG, "persistFamilyMessagesAdmin(voice) failed: ${it.message}") }
        } else {
            runCatching {
                call(
                    "call_service",
                    buildJsonObject {
                        put("domain", "persistent_notification")
                        put("service", "create")
                        put(
                            "service_data",
                            buildJsonObject {
                                put("notification_id", "${com.houseconsole.app.family.FamilyMessaging.RELAY_NOTIF_PREFIX}$msgId")
                                put("title", "Family Message Relay")
                                put("message", com.houseconsole.app.family.FamilyMessaging.encodeRelayEnvelope(message))
                            },
                        )
                    },
                )
            }.onFailure { Log.w(TAG, "family voice message relay failed: ${it.message}") }
        }
        return message
    }

    /**
     * Fetches Home Assistant's label, device, and entity registries to map `entity_id -> labels`.
     * Falls back to `config/entity_registry/list_for_display` (`ei` / `lb` / `di`) for non-admin
     * users since HA restricts `config/entity_registry/list` to administrators.
     */
    suspend fun refreshLabels(
        cachedDevices: List<JsonObject>? = null,
        cachedDisplayEntities: List<JsonObject>? = null,
    ): Boolean {
        val labelRes = runCatching { call("config/label_registry/list").arr().orEmpty().mapNotNull { it as? JsonObject } }
        val labelList = labelRes.getOrElse { emptyList() }
        val devRes = cachedDevices?.let { Result.success(it) }
            ?: runCatching { call("config/device_registry/list").arr().orEmpty().mapNotNull { it as? JsonObject } }
        val devList = devRes.getOrElse { emptyList() }
        val fullEntList = runCatching { call("config/entity_registry/list").arr().orEmpty().mapNotNull { it as? JsonObject } }.getOrNull().orEmpty()
        val entRes = if (fullEntList.isNotEmpty()) Result.success(fullEntList)
        else cachedDisplayEntities?.let { Result.success(it) }
            ?: runCatching {
                call("config/entity_registry/list_for_display").obj()?.get("entities").arr().orEmpty().mapNotNull { it as? JsonObject }
            }
        val entList = entRes.getOrElse { emptyList() }
        if (entList.isNotEmpty()) {
            val fromEnt = entList.mapNotNull { e ->
                val ei = e.s("entity_id") ?: e.s("ei")
                val pl = e.s("platform") ?: e.s("pl")
                if (!ei.isNullOrBlank() && !pl.isNullOrBlank()) ei to pl else null
            }.toMap()
            if (fromEnt.isNotEmpty()) _platforms.value = _platforms.value + fromEnt
        }
        val ok = labelRes.isSuccess && devRes.isSuccess && entRes.isSuccess
        if (ok || _labelsOf.value.isEmpty()) {
            _labelsOf.value = resolveEntityLabels(labelList, devList, entList)
        }
        return ok
    }

    companion object {
        private const val TAG = "HaSocket"
        private const val ACCESS_SNAPSHOT_KEY = "ha-access-snapshot"
        private const val PAUSE_RELAY_PREFIX = "hc_fpause_"
        private const val MAX_PROXY_IMAGE_BYTES = 20L * 1024L * 1024L
        private const val MAX_RELAY_AUDIO_BYTES = 2_500_000
        private val GUEST_SAFE_DOMAINS = setOf("light", "climate", "media_player", "fan", "cover", "switch")
        private val CHILD_BLOCKED_DOMAINS = setOf(
            "lock", "alarm_control_panel", "siren", "valve", "automation", "script",
            "homeassistant", "camera", "scene", "button", "remote",
        )
        private val CHILD_ALLOWLIST_ONLY_DOMAINS = setOf("switch", "input_boolean")
        private val RESTRICTED_COVER_SERVICES = setOf(
            "open_cover", "set_cover_position", "toggle", "open_cover_tilt", "set_cover_tilt_position",
        )
        private val BLOCKED_DOMAIN_WIDE_FOR_RESTRICTED = setOf(
            "lock", "alarm_control_panel", "homeassistant", "script", "scene", "automation",
            "notify", "tts", "persistent_notification", "camera", "cover", "valve", "siren",
        )

        private fun isValidAudioBytes(bytes: ByteArray): Boolean {
            if (bytes.size < 12) return false
            if (bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() && bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()) return true
            if (bytes[0] == 'O'.code.toByte() && bytes[1] == 'g'.code.toByte() && bytes[2] == 'g'.code.toByte() && bytes[3] == 'S'.code.toByte()) return true
            if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()) return true
            if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) return true
            if ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xF0) == 0xF0) return true
            return false
        }
        /** User-facing entity domains that must never appear in UI lists when marked hidden in HA's entity registry.
         *  Note: `"person"` is intentionally excluded — hiding `person.*` from HA's auto-dashboard must not erase
         *  household members from Family Locator, Presence, Vacation auto-return, or self-pause matching. */
        val HIDDEN_DISPLAY_DOMAINS = setOf("media_player", "light", "climate", "cover", "vacuum", "automation", "camera", "scene", "script", "switch", "fan", "lock", "todo", "tts")

        private val HA_IMAGE_SERVE_REGEX = Regex("""/api/image/serve/([a-fA-F0-9]{16,64})(?:/|$)""")

        /** Extracts the HA Image Storage `image_id` from `/api/image/serve/<id>/...` (or returns null for other URLs). */
        fun extractHaImageId(urlOrId: String): String? {
            val clean = urlOrId.trim()
            if (clean.isEmpty()) return null
            HA_IMAGE_SERVE_REGEX.find(clean)?.groupValues?.getOrNull(1)?.let { return it }
            return if (clean.matches(Regex("^[a-fA-F0-9]{32}$"))) clean else null
        }

        /**
         * Resolves Home Assistant labels per entity by combining entity-level labels with parent
         * device-level labels and expanding each `label_id` to both its lowercase id and name.
         */
        fun resolveEntityLabels(
            labelRegistry: List<JsonObject>,
            deviceRegistry: List<JsonObject>,
            entityRegistry: List<JsonObject>,
        ): Map<String, Set<String>> {
            fun JsonObject.strVal(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            fun JsonObject.strArr(k: String) = (this[k] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                .orEmpty()

            val labelTokens = mutableMapOf<String, Set<String>>()
            for (l in labelRegistry) {
                val id = l.strVal("label_id")?.trim() ?: continue
                val name = l.strVal("name")?.trim().orEmpty()
                labelTokens[id] = buildSet {
                    add(id.lowercase())
                    if (name.isNotEmpty()) add(name.lowercase())
                }
            }
            fun expand(rawIds: List<String>): Set<String> = buildSet {
                for (id in rawIds) {
                    val clean = id.trim()
                    if (clean.isEmpty()) continue
                    add(clean.lowercase())
                    labelTokens[clean]?.let { addAll(it) }
                }
            }

            val devLabels = deviceRegistry.mapNotNull { d ->
                val did = d.strVal("id") ?: return@mapNotNull null
                val exp = expand(d.strArr("labels"))
                if (exp.isEmpty()) null else did to exp
            }.toMap()

            val out = HashMap<String, Set<String>>()
            for (e in entityRegistry) {
                val eid = e.strVal("entity_id") ?: e.strVal("ei") ?: continue
                val own = expand(e.strArr("labels").ifEmpty { e.strArr("lb") })
                val fromDev = (e.strVal("device_id") ?: e.strVal("di"))?.let { devLabels[it] }.orEmpty()
                if (own.isNotEmpty() || fromDev.isNotEmpty()) {
                    out[eid] = own + fromDev
                }
            }
            return out
        }

        fun parseIntercomEvent(ev: JsonObject): IntercomEvent? {
            val d = ev["data"].obj() ?: ev
            val msg = d.s("message")?.trim().orEmpty()
            val mediaId = d.s("media_content_id")?.trim()?.takeIf { it.isNotEmpty() }
            if (msg.isEmpty() && mediaId == null) return null
            val ts = (d["timestamp"] as? JsonPrimitive)?.longOrNull ?: System.currentTimeMillis()
            return IntercomEvent(
                id = d.s("id")?.takeIf { it.isNotBlank() } ?: "$ts",
                sender = d.s("sender")?.takeIf { it.isNotBlank() } ?: "House Console",
                senderId = d.s("sender_id").orEmpty(),
                target = d.s("target")?.takeIf { it.isNotBlank() } ?: "all",
                message = msg,
                mediaContentId = mediaId,
                timestamp = ts,
            )
        }
    }
}
