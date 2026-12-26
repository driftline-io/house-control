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

    fun fileFor(snapshot: VisitorSnapshot): File? {
        val base = dir.canonicalFile
        val candidate = File(base, File(snapshot.fileName).name).canonicalFile
        return candidate.takeIf { it.parentFile == base && it.path.startsWith(base.path + File.separator) }
    }

    fun list(): List<VisitorSnapshot> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            json.decodeFromString<List<VisitorSnapshot>>(indexFile.readText())
        }.getOrDefault(emptyList())
            .filter { fileFor(it)?.exists() == true }
            .sortedByDescending { it.ts }
    }

    fun save(
        bytes: ByteArray,
        cameraEntity: String,
        label: String = "Doorbell ring",
        ts: Long = System.currentTimeMillis(),
        transformBytes: ((ByteArray) -> ByteArray)? = null,
    ): VisitorSnapshot? {
        if (bytes.isEmpty()) return null
        if (!dir.exists()) dir.mkdirs()
        val id = "snap_${ts}_${bytes.size}"
        val fileName = "$id.jpg"
        val target = File(dir.canonicalFile, fileName)
        val stored = transformBytes?.invoke(bytes) ?: bytes
        runCatching { target.writeBytes(stored) }.getOrElse { return null }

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
        drop.forEach { snap -> fileFor(snap)?.let { runCatching { it.delete() } } }
        writeIndex(keep)
        return entry
    }

    fun pruneOlderThan(ttlMs: Long, nowMs: Long = System.currentTimeMillis()): Int {
        if (ttlMs <= 0L) return 0
        val cutoff = nowMs - ttlMs
        val current = list()
        val expired = current.filter { it.ts < cutoff }
        if (expired.isEmpty()) return 0
        expired.forEach { snap -> fileFor(snap)?.let { runCatching { it.delete() } } }
        writeIndex(current.filter { it.ts >= cutoff })
        return expired.size
    }

    fun delete(id: String) {
        val current = list()
        val target = current.firstOrNull { it.id == id }
        if (target != null) {
            fileFor(target)?.let { runCatching { it.delete() } }
            writeIndex(current.filterNot { it.id == id })
        }
    }

    fun clearAll() {
        list().forEach { snap -> fileFor(snap)?.let { runCatching { it.delete() } } }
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
