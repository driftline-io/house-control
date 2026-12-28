package com.houseconsole.wear.core

import com.houseconsole.core.ha.AccessEntityInfo
import com.houseconsole.core.ha.AccessPersonRole
import com.houseconsole.core.ha.AccessPolicyRule
import com.houseconsole.core.ha.RoleAccessControl
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.math.roundToInt

object WearAccessControl {
    val ADULT_LABELS = RoleAccessControl.ADULT_LABELS
    val CHILD_LABELS = RoleAccessControl.CHILD_LABELS
    const val UNASSIGNED_AREA_KEY = RoleAccessControl.UNASSIGNED_AREA_KEY

    internal fun WearUserAccessPolicy.toCoreRule(): AccessPolicyRule = AccessPolicyRule(
        userId = userId,
        displayName = displayName,
        enabled = enabled,
        allowedTabs = allowedTabs,
        allowedSubViews = allowedSubViews,
        allowedAreaIds = allowedAreaIds,
        allowedEntitiesByArea = allowedEntitiesByArea,
        uiMode = uiMode,
        hideExactGps = hideExactGps,
        expiresAtMs = expiresAtMs,
        schemaVersion = schemaVersion,
    )

    private fun AccessPolicyRule.toWearPolicy(): WearUserAccessPolicy = WearUserAccessPolicy(
        userId = userId,
        displayName = displayName,
        enabled = enabled,
        allowedTabs = allowedTabs,
        allowedSubViews = allowedSubViews,
        allowedAreaIds = allowedAreaIds,
        allowedEntitiesByArea = allowedEntitiesByArea,
        uiMode = uiMode,
        hideExactGps = hideExactGps,
        expiresAtMs = expiresAtMs,
        schemaVersion = schemaVersion,
    )

    fun resolveActivePolicy(
        userId: String?,
        userName: String?,
        isAdmin: Boolean,
        policies: List<WearUserAccessPolicy>,
        nowMs: Long = System.currentTimeMillis(),
    ): WearUserAccessPolicy? =
        RoleAccessControl.resolveActivePolicy(
            userId = userId,
            userName = userName,
            isAdmin = isAdmin,
            policies = policies.map { it.toCoreRule() },
            nowMs = nowMs,
        )?.toWearPolicy()

    fun isExpiredPolicy(policy: WearUserAccessPolicy?, nowMs: Long = System.currentTimeMillis()): Boolean =
        RoleAccessControl.isExpiredPolicy(policy?.toCoreRule(), nowMs)

    fun hasAnyRestriction(policy: WearUserAccessPolicy): Boolean =
        RoleAccessControl.hasAnyRestriction(policy.toCoreRule())

    fun resolvePersonRole(
        personId: String?,
        labelsOf: Map<String, Set<String>>,
        entities: Map<String, WearEntity>,
    ): WearPersonRole {
        val linkedTracker = if (!personId.isNullOrBlank()) entities[personId]?.str("source")?.takeIf { it.isNotBlank() } else null
        return when (RoleAccessControl.resolvePersonRole(personId, linkedTracker, labelsOf)) {
            AccessPersonRole.CHILD -> WearPersonRole.CHILD
            AccessPersonRole.ADULT -> WearPersonRole.ADULT
            AccessPersonRole.UNSPECIFIED -> WearPersonRole.UNSPECIFIED
        }
    }

    fun allowedSubViews(policy: WearUserAccessPolicy?): Set<String> =
        RoleAccessControl.allowedSubViews(policy?.toCoreRule())

    fun isSubViewAllowed(subView: String, policy: WearUserAccessPolicy?): Boolean =
        RoleAccessControl.isSubViewAllowed(subView, policy?.toCoreRule())

    fun isTabAllowed(tabName: String, policy: WearUserAccessPolicy?): Boolean =
        RoleAccessControl.isTabOrRouteAllowed(tabName, policy?.toCoreRule())

    fun filterAreas(areas: List<WearArea>, policy: WearUserAccessPolicy?): List<WearArea> {
        if (policy == null || policy.allowedAreaIds.isEmpty()) return areas
        val allowed = policy.allowedAreaIds.toSet()
        return areas.filter { it.id in allowed }
    }

    fun filterEntities(
        entities: Map<String, WearEntity>,
        areaOf: Map<String, String>,
        policy: WearUserAccessPolicy?,
        isRestrictedChild: Boolean = false,
        config: WearSharedEntityConfig? = null,
    ): Map<String, WearEntity> {
        if (policy == null && !isRestrictedChild) return entities
        val trackers = buildSet {
            for (e in entities.values) {
                if (e.domain != "person") continue
                e.str("source")?.takeIf { it.isNotBlank() }?.let { add(it) }
                e.strings("device_trackers").forEach { if (it.isNotBlank()) add(it) }
            }
        }
        val rule = policy?.toCoreRule()
        return entities.filterValues { e ->
            val info = AccessEntityInfo(
                id = e.id,
                domain = e.domain,
                areaId = areaOf[e.id],
                deviceClass = e.str("device_class"),
                isEv = config?.let { WearDomainResolver.isEvEntity(it, e.id) } ?: false,
            )
            RoleAccessControl.isEntityAllowed(
                entity = info,
                policy = rule,
                personTrackerIds = trackers,
                isRestrictedChild = isRestrictedChild,
            )
        }
    }
}

/**
 * Classifies wrist actions that require Hold-to-Confirm to prevent accidental sleeve/pocket taps:
 * unlocking doors, disarming alarms, opening garage/gate/entry covers, and EV unlock/frunk/trunk.
 */
object SensitiveActionPolicy {
    private val SENSITIVE_COVER_TOKENS = listOf("garage", "gate", "door", "entry", "driveway", "roller")
    private val SENSITIVE_EV_TOKENS = listOf("frunk", "trunk", "boot", "unlock")

    fun requiresHoldToConfirm(
        domain: String,
        service: String,
        entityId: String = "",
        entityName: String = "",
        deviceClass: String? = null,
    ): Boolean {
        val d = domain.lowercase()
        val s = service.lowercase()
        val text = "${entityId.lowercase()} ${entityName.lowercase()}"
        val dc = deviceClass?.lowercase().orEmpty()
        return when {
            d == "lock" && s == "unlock" -> true
            d == "alarm_control_panel" && s == "alarm_disarm" -> true
            d == "cover" && s == "open_cover" && (dc == "garage" || dc == "gate" || dc == "door" || SENSITIVE_COVER_TOKENS.any { it in text }) -> true
            (d == "button" || d == "cover" || d == "switch") && SENSITIVE_EV_TOKENS.any { it in text } -> true
            else -> false
        }
    }

    private val RESTRICTED_BLOCKED_DOMAINS = setOf(
        "lock", "alarm_control_panel", "siren", "valve", "automation", "script",
        "homeassistant", "camera", "scene", "button", "remote",
    )
    private val RESTRICTED_ALLOWLIST_ONLY_DOMAINS = setOf("switch", "input_boolean")
    private val RESTRICTED_COVER_SERVICES = setOf(
        "open_cover", "set_cover_position", "toggle", "open_cover_tilt", "set_cover_tilt_position",
    )

    fun isBlockedForRestrictedSession(
        domain: String,
        service: String,
        isRestricted: Boolean,
        explicitlyAllowed: Boolean = false,
    ): Boolean {
        if (!isRestricted) return false
        val d = domain.lowercase()
        val s = service.lowercase()
        if (d in RESTRICTED_BLOCKED_DOMAINS) return true
        if (d in RESTRICTED_ALLOWLIST_ONLY_DOMAINS && !explicitlyAllowed) return true
        if (d == "cover" && s in RESTRICTED_COVER_SERVICES) return true
        return false
    }
}

// MARK: - Resolved Watch Domain Snapshots

