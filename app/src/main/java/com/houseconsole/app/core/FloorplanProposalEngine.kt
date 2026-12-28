package com.houseconsole.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * AI / MCP Floorplan Proposal Review Engine (clean-room draft-only safety boundary).
 * MCP assistants can ONLY submit a validated draft proposal (`<= 64 KB`) with uncertainty notes;
 * nothing mutates the live floorplan or room pins until an admin explicitly accepts it in UI.
 */
object FloorplanProposalEngine {
    const val MAX_PROPOSAL_BYTES = 64 * 1024
    const val MAX_ROOMS = 64
    const val MAX_LINKS = 256
    private const val FILE_NAME = "floorplan-proposal.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val revision: kotlinx.coroutines.flow.StateFlow<Long> = _revision

    @Serializable
    data class ProposedRoom(
        val areaId: String,
        val name: String,
        val x: Float = 0.1f,
        val y: Float = 0.1f,
        val w: Float = 0.25f,
        val h: Float = 0.25f,
        val confidencePct: Int = 80,
    )

    @Serializable
    data class ProposedDeviceLink(
        val entityId: String,
        val areaId: String,
        val label: String = "",
        val isEvCharger: Boolean = false,
    )

    @Serializable
    data class FloorplanProposal(
        val id: String,
        val createdAtMs: Long,
        val summary: String,
        val rooms: List<ProposedRoom> = emptyList(),
        val deviceLinks: List<ProposedDeviceLink> = emptyList(),
        val uncertaintyNotes: List<String> = emptyList(),
    )

    fun validateProposalJson(rawJson: String): Result<FloorplanProposal> = runCatching {
        require(rawJson.toByteArray(Charsets.UTF_8).size <= MAX_PROPOSAL_BYTES) { "Proposal exceeds 64 KB limit" }
        val parsed = json.decodeFromString<FloorplanProposal>(rawJson)
        require(parsed.id.isNotBlank() && parsed.id.length <= 64) { "Invalid proposal id" }
        require(parsed.rooms.size <= MAX_ROOMS) { "Too many proposed rooms (max $MAX_ROOMS)" }
        require(parsed.deviceLinks.size <= MAX_LINKS) { "Too many device links (max $MAX_LINKS)" }
        val cleanRooms = parsed.rooms.map { r ->
            r.copy(
                areaId = r.areaId.trim().take(64),
                name = r.name.trim().take(64),
                x = r.x.coerceIn(0f, 1f),
                y = r.y.coerceIn(0f, 1f),
                w = r.w.coerceIn(0.05f, 1f),
                h = r.h.coerceIn(0.05f, 1f),
                confidencePct = r.confidencePct.coerceIn(0, 100),
            )
        }.filter { it.areaId.isNotBlank() }
        val cleanLinks = parsed.deviceLinks.map { l ->
            l.copy(entityId = l.entityId.trim().take(128), areaId = l.areaId.trim().take(64), label = l.label.trim().take(64))
        }.filter { it.entityId.contains('.') && it.areaId.isNotBlank() }
        parsed.copy(
            summary = parsed.summary.trim().take(240),
            rooms = cleanRooms,
            deviceLinks = cleanLinks,
            uncertaintyNotes = parsed.uncertaintyNotes.map { it.trim().take(180) }.filter { it.isNotBlank() }.take(24),
        )
    }

    fun saveProposal(filesDir: File, rawJson: String): Result<FloorplanProposal> =
        validateProposalJson(rawJson).mapCatching { p ->
            val target = File(filesDir, FILE_NAME)
            val tmp = File(filesDir, "$FILE_NAME.tmp")
            tmp.writeText(json.encodeToString(p))
            if (!tmp.renameTo(target)) {
                target.writeText(json.encodeToString(p))
                tmp.delete()
            }
            _revision.value += 1L
            p
        }

    fun loadProposal(filesDir: File): FloorplanProposal? {
        val target = File(filesDir, FILE_NAME)
        if (!target.exists() || target.length() > MAX_PROPOSAL_BYTES) return null
        return runCatching { json.decodeFromString<FloorplanProposal>(target.readText()) }.getOrNull()
    }

    fun clearProposal(filesDir: File) {
        runCatching { File(filesDir, FILE_NAME).delete() }
        _revision.value += 1L
    }

    fun proposalToPins(proposal: FloorplanProposal): List<FloorplanLayoutEngine.FloorplanPin> =
        proposal.rooms.map { FloorplanLayoutEngine.FloorplanPin(it.areaId, (it.x + it.w / 2f).coerceIn(0f, 1f), (it.y + it.h / 2f).coerceIn(0f, 1f)) }
}
