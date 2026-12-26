package com.houseconsole.app.doorbell

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * #4 Doorbell Visitor Snapshot metadata stored locally on device.
 */
@Serializable
data class VisitorSnapshot(
    val id: String,
    val ts: Long,
    val cameraEntity: String,
    val fileName: String,
    val label: String = "Doorbell ring",
)

/**
 * Stores recent doorbell ring snapshots locally under `filesDir/doorbell_snapshots`
 * and automatically prunes older entries so storage stays bounded.
 */
class VisitorSnapshotStore(
    private val dir: File,
    private val maxKeep: Int = MAX_SNAPSHOTS,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val indexFile get() = File(dir, "index.json")

    fun list(): List<VisitorSnapshot> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<VisitorSnapshot>>(indexFile.readText())
        }.getOrDefault(emptyList())
            .filter { File(dir, it.fileName).exists() }
            .sortedByDescending { it.ts }
    }

    fun fileFor(snapshot: VisitorSnapshot): File = File(dir, snapshot.fileName)

    fun save(
        bytes: ByteArray,
        cameraEntity: String,
        label: String = "Doorbell ring",
        ts: Long = System.currentTimeMillis(),
    ): VisitorSnapshot? {
        if (bytes.isEmpty()) return null
        if (!dir.exists()) dir.mkdirs()
        val id = "snap_${ts}_${bytes.size}"
        val fileName = "$id.jpg"
        val target = File(dir, fileName)
        runCatching { target.writeBytes(bytes) }.getOrElse { return null }

        val entry = VisitorSnapshot(
            id = id,
            ts = ts,
            cameraEntity = cameraEntity,
            fileName = fileName,
            label = label.ifBlank { "Doorbell ring" },
        )
        val merged = (listOf(entry) + list().filterNot { it.id == id }).sortedByDescending { it.ts }
        val keep = merged.take(maxKeep.coerceAtLeast(1))
        val drop = merged.drop(keep.size)
        drop.forEach { runCatching { File(dir, it.fileName).delete() } }
        writeIndex(keep)
        return entry
    }

    fun delete(id: String) {
        val current = list()
        val target = current.firstOrNull { it.id == id }
        if (target != null) {
            runCatching { File(dir, target.fileName).delete() }
            writeIndex(current.filterNot { it.id == id })
        }
    }

    fun clearAll() {
        list().forEach { runCatching { File(dir, it.fileName).delete() } }
        writeIndex(emptyList())
    }

    private fun writeIndex(items: List<VisitorSnapshot>) {
        if (!dir.exists()) dir.mkdirs()
        runCatching {
            indexFile.writeText(json.encodeToString(kotlinx.serialization.builtins.ListSerializer(VisitorSnapshot.serializer()), items))
        }
    }

    companion object {
        const val MAX_SNAPSHOTS = 20
    }
}
