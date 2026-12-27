package com.houseconsole.app.audio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serializes speaker announcement duck/play/restore lifecycles per target `media_player.*`
 * so overlapping TTS or intercom broadcasts never race `volume_set`, lose pre-announcement
 * volume snapshots, or restore mid-announcement.
 */
class SpeakerAnnouncementCoordinator {
    data class SpeakerSnapshot(
        val wasPlaying: Boolean,
        val prevVol: Float?,
    )

    private data class ActiveDuck(
        val snapshot: SpeakerSnapshot,
        val restoreJob: Job?,
        val generation: Long,
    )

    val dispatchMutex = Mutex()
    private val stateLock = Any()
    private val activeByEntity = LinkedHashMap<String, ActiveDuck>()
    private var nextGeneration = 1L

    /**
     * Enters a new announcement phase for [targetIds]. Cancels any pending restore jobs for those
     * speakers and preserves the original pre-announcement [SpeakerSnapshot] if a previous
     * announcement was still active on a speaker.
     */
    fun begin(
        targetIds: List<String>,
        snapshotProvider: (String) -> SpeakerSnapshot,
    ): Pair<Long, Map<String, SpeakerSnapshot>> = synchronized(stateLock) {
        val gen = nextGeneration++
        val resolved = LinkedHashMap<String, SpeakerSnapshot>(targetIds.size)
        for (id in targetIds) {
            val prev = activeByEntity[id]
            prev?.restoreJob?.cancel()
            val preserved = prev?.snapshot ?: snapshotProvider(id)
            resolved[id] = preserved
            activeByEntity[id] = ActiveDuck(snapshot = preserved, restoreJob = null, generation = gen)
        }
        gen to resolved
    }

    /**
     * Schedules delayed volume/playback restoration for [targetIds] belonging to [generation].
     * Superseded generations are skipped safely without touching active playback.
     */
    fun scheduleRestore(
        scope: CoroutineScope,
        generation: Long,
        targetIds: List<String>,
        delayMs: Long,
        restoreBlock: suspend (Map<String, SpeakerSnapshot>) -> Unit,
    ): Job? {
        if (targetIds.isEmpty()) return null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(delayMs)
            dispatchMutex.withLock {
                val toRestore = synchronized(stateLock) {
                    val due = LinkedHashMap<String, SpeakerSnapshot>()
                    for (id in targetIds) {
                        val entry = activeByEntity[id]
                        if (entry != null && entry.generation == generation) {
                            due[id] = entry.snapshot
                            activeByEntity.remove(id)
                        }
                    }
                    due
                }
                if (toRestore.isNotEmpty()) {
                    restoreBlock(toRestore)
                }
            }
        }
        var attached = false
        synchronized(stateLock) {
            for (id in targetIds) {
                val cur = activeByEntity[id]
                if (cur != null && cur.generation == generation) {
                    activeByEntity[id] = cur.copy(restoreJob = job)
                    attached = true
                }
            }
        }
        if (attached) job.start() else job.cancel()
        return job
    }

    /**
     * Runs an announcement [playBlock] under [dispatchMutex], optionally ducking [targets] to
     * [clampedVol] first, and schedules non-clobbering restoration across [targets].
     */
    suspend fun <T> executeAnnouncement(
        scope: CoroutineScope,
        targets: List<String>,
        clampedVol: Float?,
        duckAndResume: Boolean,
        restoreDelayMs: Long,
        snapshotProvider: (String) -> SpeakerSnapshot,
        setVolume: suspend (id: String, level: Float) -> Unit,
        currentStateOf: (String) -> String,
        resumePlay: suspend (id: String) -> Unit,
        succeededFilter: (T) -> List<String>,
        playBlock: suspend () -> T,
    ): T {
        val generation: Long
        var outcome: Result<T>
        dispatchMutex.withLock {
            val (gen, _) = begin(targets, snapshotProvider)
            generation = gen
            if (clampedVol != null) {
                coroutineScope {
                    targets.map { id -> async { runCatching { setVolume(id, clampedVol) } } }.awaitAll()
                }
                delay(180L)
            }
            outcome = runCatching { playBlock() }
        }

        val restoreAction: suspend (Map<String, SpeakerSnapshot>) -> Unit = { snaps ->
            for ((id, snap) in snaps) {
                val pv = snap.prevVol
                if (clampedVol != null && pv != null) runCatching { setVolume(id, pv.coerceIn(0f, 1f)) }
                if (duckAndResume && snap.wasPlaying) {
                    val cur = currentStateOf(id)
                    if (cur.equals("paused", ignoreCase = true) || cur.equals("idle", ignoreCase = true)) {
                        runCatching { resumePlay(id) }
                    }
                }
            }
        }

        outcome.onFailure { err ->
            if (clampedVol != null || duckAndResume) {
                scheduleRestore(scope, generation, targets, 0L, restoreAction)
            }
            throw err
        }
        val value = outcome.getOrThrow()
        val succeeded = succeededFilter(value)
        val failed = targets.filterNot { it in succeeded }
        if (clampedVol != null || duckAndResume) {
            if (failed.isNotEmpty()) scheduleRestore(scope, generation, failed, 0L, restoreAction)
            if (succeeded.isNotEmpty()) scheduleRestore(scope, generation, succeeded, restoreDelayMs, restoreAction)
        }
        return value
    }

    /** Clears pending restore metadata (called on sign-out / disconnect). */
    fun clear() {
        val jobs: List<Job>
        synchronized(stateLock) {
            jobs = activeByEntity.values.mapNotNull { it.restoreJob }
            activeByEntity.clear()
        }
        jobs.forEach { it.cancel() }
    }
}
