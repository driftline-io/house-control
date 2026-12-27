package com.houseconsole.core.ha

/**
 * Pure JVM Read-Only Entity Health & Setup Doctor shared across Android & TV/shared contracts.
 *
 * Scans non-blank configured entity slots for:
 * - Missing / deleted entities (with unambiguous domain-compatible replacement suggestions)
 * - Entities unavailable/unknown for > 24 hours
 * - Live controllable entities unassigned to any Home Assistant area
 *
 * Strictly read-only: never mutates any configuration by itself; callers present `DoctorPatch`
 * items inside an explicit confirmation UI before writing anything.
 */
object EntityHealthDoctor {

    enum class DoctorIssueKind { MISSING, UNAVAILABLE, UNASSIGNED_AREA }

    data class DoctorEntitySnapshot(
        val id: String,
        val name: String,
        val domain: String,
        val state: String,
        val lastChangedEpochSec: Double,
        val areaId: String? = null,
    )

    data class DoctorRefSpec(
        val slotKey: String,
        val slotLabel: String,
        val category: String,
        val entityId: String,
        val allowedDomains: Set<String> = emptySet(),
        val hintKeywords: List<String> = emptyList(),
    )

    data class DoctorPatch(
        val slotKey: String,
        val slotLabel: String,
        val fromEntityId: String,
        val toEntityId: String,
        val candidateName: String,
        val reason: String,
    )

    data class DoctorIssue(
        val id: String,
        val kind: DoctorIssueKind,
        val entityId: String,
        val friendlyName: String,
        val category: String,
        val detail: String,
        val patch: DoctorPatch? = null,
    )

    data class HealthDoctorReport(
        val scannedRefs: Int,
        val missingIssues: List<DoctorIssue>,
        val unavailableIssues: List<DoctorIssue>,
        val unassignedAreaIssues: List<DoctorIssue>,
        val suggestedPatches: List<DoctorPatch>,
        val generatedAtMs: Long,
    ) {
        val totalIssues: Int get() = missingIssues.size + unavailableIssues.size + unassignedAreaIssues.size
    }

    private val CONTROLLABLE_AREAS_DOMAINS = setOf(
        "light", "switch", "climate", "cover", "lock", "fan", "media_player", "vacuum", "camera",
    )

    private val JWT_OR_TOKEN_RE = Regex("""\beyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+|\bBearer\s+\S+""", RegexOption.IGNORE_CASE)
    private val URL_RE = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val SECRET_KV_RE = Regex("""(token|password|secret|api_key|authsig)=[^\s&]+""", RegexOption.IGNORE_CASE)
    private val SLUG_SUFFIX_RE = Regex("""_[0-9]+$""")

    fun redactText(raw: String): String {
        var clean = raw.trim()
        clean = JWT_OR_TOKEN_RE.replace(clean, "[redacted]")
        clean = SECRET_KV_RE.replace(clean, "$1=[redacted]")
        clean = URL_RE.replace(clean, "[redacted-url]")
        return clean.take(180)
    }

    fun scan(
        refs: List<DoctorRefSpec>,
        entities: Map<String, DoctorEntitySnapshot>,
        nowMs: Long,
        staleUnavailableSec: Long = 86_400L,
        includeUnassignedAreas: Boolean = true,
    ): HealthDoctorReport {
        val nowSec = nowMs / 1000.0
        val missing = mutableListOf<DoctorIssue>()
        val unavailable = mutableListOf<DoctorIssue>()
        val patches = mutableListOf<DoctorPatch>()
        val seenUnavailable = mutableSetOf<String>()
        val seenMissing = mutableSetOf<String>()
        var scannedCount = 0

        for (ref in refs) {
            val eid = ref.entityId.trim()
            if (eid.isEmpty()) continue
            scannedCount++

            val live = entities[eid]
            if (live == null) {
                val dedupeKey = "${ref.slotKey}|$eid"
                if (!seenMissing.add(dedupeKey)) continue
                val patch = findUnambiguousCandidate(ref, eid, entities)
                if (patch != null) patches += patch
                val safeId = redactText(eid)
                val safeLabel = redactText(ref.slotLabel)
                missing += DoctorIssue(
                    id = "missing:$dedupeKey",
                    kind = DoctorIssueKind.MISSING,
                    entityId = safeId,
                    friendlyName = safeLabel,
                    category = ref.category,
                    detail = if (patch != null) {
                        "Missing from HA · match found: ${redactText(patch.toEntityId)}"
                    } else {
                        "Entity $safeId was not found in Home Assistant"
                    },
                    patch = patch,
                )
            } else {
                val st = live.state.trim().lowercase()
                if (st in setOf("unavailable", "unknown") && seenUnavailable.add(eid)) {
                    val ageSec = if (live.lastChangedEpochSec > 0.0) (nowSec - live.lastChangedEpochSec).coerceAtLeast(0.0) else staleUnavailableSec.toDouble()
                    if (ageSec >= staleUnavailableSec.toDouble()) {
                        val hours = (ageSec / 3600.0).toInt().coerceAtLeast(24)
                        val name = redactText(live.name.ifBlank { eid })
                        unavailable += DoctorIssue(
                            id = "unavail:$eid",
                            kind = DoctorIssueKind.UNAVAILABLE,
                            entityId = redactText(eid),
                            friendlyName = name,
                            category = ref.category,
                            detail = "${redactText(ref.slotLabel)} · unavailable ~${hours}h",
                        )
                    }
                }
            }
        }

        val unassigned = if (!includeUnassignedAreas) emptyList() else {
            entities.values
                .asSequence()
                .filter { e ->
                    e.domain in CONTROLLABLE_AREAS_DOMAINS &&
                        e.state.trim().lowercase() !in setOf("unavailable", "unknown") &&
                        e.areaId.isNullOrBlank()
                }
                .sortedBy { it.name.lowercase() }
                .take(24)
                .map { e ->
                    DoctorIssue(
                        id = "area:${e.id}",
                        kind = DoctorIssueKind.UNASSIGNED_AREA,
                        entityId = redactText(e.id),
                        friendlyName = redactText(e.name.ifBlank { e.id }),
                        category = "Rooms & Areas",
                        detail = "No Home Assistant area assigned (${e.domain})",
                    )
                }
                .toList()
        }

        return HealthDoctorReport(
            scannedRefs = scannedCount,
            missingIssues = missing,
            unavailableIssues = unavailable,
            unassignedAreaIssues = unassigned,
            suggestedPatches = patches,
            generatedAtMs = nowMs,
        )
    }

    private fun findUnambiguousCandidate(
        ref: DoctorRefSpec,
        missingId: String,
        entities: Map<String, DoctorEntitySnapshot>,
    ): DoctorPatch? {
        val domain = missingId.substringBefore('.', "")
        if (domain.isBlank()) return null
        val allowed = if (ref.allowedDomains.isNotEmpty()) ref.allowedDomains else setOf(domain)
        val rawObjectId = missingId.substringAfter('.', "").lowercase()
        val baseSlug = SLUG_SUFFIX_RE.replace(rawObjectId, "")
        if (baseSlug.length < 3) return null

        val pool = entities.values.filter { cand ->
            cand.id != missingId &&
                cand.domain in allowed &&
                cand.state.trim().lowercase() !in setOf("unavailable", "unknown")
        }

        // Tier 1: exact same domain + `_<digit>` rename (e.g. sensor.foo -> sensor.foo_2 or vice versa)
        val slugMatches = pool.filter { cand ->
            cand.domain == domain && SLUG_SUFFIX_RE.replace(cand.id.substringAfter('.').lowercase(), "") == baseSlug
        }
        if (slugMatches.size == 1) {
            val match = slugMatches.first()
            return DoctorPatch(
                slotKey = ref.slotKey,
                slotLabel = redactText(ref.slotLabel),
                fromEntityId = redactText(missingId),
                toEntityId = redactText(match.id),
                candidateName = redactText(match.name.ifBlank { match.id }),
                reason = "Unique entity slug match",
            )
        }

        // Tier 2: unique token overlap + domain match
        val tokens = baseSlug.split('_').filter { it.length >= 3 }.toSet()
        if (tokens.size >= 2) {
            val tokenMatches = pool.filter { cand ->
                val cid = cand.id.substringAfter('.').lowercase()
                tokens.all { tok -> tok in cid }
            }
            if (tokenMatches.size == 1) {
                val match = tokenMatches.first()
                return DoctorPatch(
                    slotKey = ref.slotKey,
                    slotLabel = redactText(ref.slotLabel),
                    fromEntityId = redactText(missingId),
                    toEntityId = redactText(match.id),
                    candidateName = redactText(match.name.ifBlank { match.id }),
                    reason = "Unique keyword match",
                )
            }
        }
        return null
    }
}
