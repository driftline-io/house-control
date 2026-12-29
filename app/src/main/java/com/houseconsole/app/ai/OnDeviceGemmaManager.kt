package com.houseconsole.app.ai

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.HouseFlow
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import androidx.core.content.edit
import androidx.core.graphics.scale

/**
 * Manages opt-in on-device Gemma inference via Google LiteRT-LM (`litertlm-android`).
 *
 * Key design choices for phones & 8 GB wall tablets running 3D:
 * - Default OFF: zero native library init, zero RAM, zero disk until opted in.
 * - On-demand model download (direct ungated Hugging Face `.litertlm`) or local file import.
 * - Lazy engine loading on first request + serialized Mutex execution + automatic idle RAM unload.
 * - Automatic GPU -> CPU fallback if a device GPU delegate fails to initialize.
 */
class OnDeviceGemmaManager(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    sealed class DownloadState {
        data object Idle : DownloadState()
        data class Downloading(
            val modelId: String,
            val bytesRead: Long,
            val totalBytes: Long,
            val bytesPerSec: Long,
            val statusNote: String? = null,
        ) : DownloadState()
        data class Importing(val fileName: String) : DownloadState()
        data class Error(val message: String) : DownloadState()
    }

    sealed class EngineState {
        data object Unloaded : EngineState()
        data class Loading(val modelName: String) : EngineState()
        data class Ready(val modelName: String, val backendLabel: String) : EngineState()
        data class Busy(val taskLabel: String) : EngineState()
        data class Error(val message: String) : EngineState()
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val modelsDir = File(context.filesDir, "gemma_models").apply { mkdirs() }
    private val cacheDir = File(context.cacheDir, "litertlm_cache").apply { mkdirs() }

    private val downloadHttp = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .protocols(listOf(Protocol.HTTP_1_1))
        .followRedirects(true)
        .followSslRedirects(false) // never allow HTTPS -> HTTP downgrade redirects
        .addNetworkInterceptor { chain ->
            val req = chain.request()
            if (!req.url.isHttps) {
                throw IOException("Refused non-HTTPS model download connection: ${req.url.host}")
            }
            chain.proceed(req)
        }
        .build()

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<GemmaSettings> = _settings.asStateFlow()

    private val _downloadState = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val downloadState: StateFlow<DownloadState> = _downloadState.asStateFlow()

    private val _engineState = MutableStateFlow<EngineState>(EngineState.Unloaded)
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    private val _downloadedIds = MutableStateFlow(scanDownloadedModels())
    val downloadedIds: StateFlow<Set<String>> = _downloadedIds.asStateFlow()

    private val _partialBytes = MutableStateFlow(scanPartialDownloads())
    val partialBytes: StateFlow<Map<String, Long>> = _partialBytes.asStateFlow()

    private val inferenceMutex = Mutex()
    @Volatile private var engine: Engine? = null
    @Volatile private var loadedModelPath: String? = null
    @Volatile private var loadedWithVision: Boolean = false
    @Volatile private var loadedBackendLabel: String = ""
    @Volatile private var activeHttpCall: Call? = null
    private var idleUnloadJob: Job? = null
    private var activeDownloadJob: Job? = null

    fun isTransferActive(): Boolean = activeDownloadJob?.isActive == true

    /** Total device RAM in GB (rounded), helpful for showing E2B vs E4B guidance in Settings. */
    fun deviceRamGb(): Int = runCatching {
        val am = context.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        ((mi.totalMem / (1024.0 * 1024.0 * 1024.0)) + 0.4).toInt().coerceAtLeast(4)
    }.getOrDefault(8)

    fun activeModelFile(): File? {
        val s = _settings.value
        if (s.selectedModelId == GemmaModelCatalog.MODEL_CUSTOM) {
            val f = File(s.customModelPath)
            return f.takeIf { it.exists() && it.length() > 10_000_000L }
        }
        val spec = GemmaModelCatalog.byId(s.selectedModelId) ?: return null
        val f = File(modelsDir, spec.fileName)
        return f.takeIf { it.exists() && it.length() > 10_000_000L }
    }

    fun activeModelName(): String {
        val s = _settings.value
        if (s.selectedModelId == GemmaModelCatalog.MODEL_CUSTOM) {
            return s.customModelName.ifBlank { File(s.customModelPath).name.ifBlank { "Custom Gemma" } }
        }
        return GemmaModelCatalog.byId(s.selectedModelId)?.name ?: "Gemma"
    }

    fun activeModelSupportsVision(): Boolean {
        val s = _settings.value
        if (s.selectedModelId == GemmaModelCatalog.MODEL_CUSTOM) return s.customSupportsVision
        return GemmaModelCatalog.byId(s.selectedModelId)?.supportsVision ?: false
    }

    fun isModelDownloaded(modelId: String): Boolean = modelId in _downloadedIds.value

    fun isReadyForFlowBuilder(): Boolean {
        val s = _settings.value
        return s.enabled && s.enableFlowBuilder && activeModelFile() != null
    }

    fun isReadyForSmartSearch(): Boolean {
        val s = _settings.value
        return s.enabled && s.enableSmartSearch && activeModelFile() != null
    }

    fun isReadyForVision(): Boolean {
        val s = _settings.value
        return s.enabled && s.enableCameraVision && activeModelSupportsVision() && activeModelFile() != null
    }

    fun updateSettings(transform: (GemmaSettings) -> GemmaSettings) {
        val prev = _settings.value; val next = transform(prev); _settings.value = next
        prefs.edit { putString(KEY_SETTINGS, json.encodeToString(next)) }
        if (!next.enabled ||
            prev.selectedModelId != next.selectedModelId ||
            prev.backend != next.backend ||
            prev.customModelPath != next.customModelPath
        ) {
            unloadNow()
        }
    }

    /* ------------------------------------------------------------------ */
    /* MODEL DOWNLOAD, LOCAL IMPORT, AND CLEANUP                          */
    /* ------------------------------------------------------------------ */

    fun downloadModel(modelId: String) {
        val spec = GemmaModelCatalog.byId(modelId) ?: return
        if (activeDownloadJob?.isActive == true) return
        GemmaDownloadService.start(context, spec.name)
        activeDownloadJob = scope.launch(Dispatchers.IO) {
            val partFile = File(modelsDir, "${spec.fileName}.part")
            val etagFile = File(modelsDir, "${spec.fileName}.etag")
            val finalFile = File(modelsDir, spec.fileName)
            try {
                require(spec.downloadUrl.startsWith("https://", ignoreCase = true)) {
                    "Model download requires HTTPS"
                }
                // Check available storage with 500 MB safety headroom
                val usable = runCatching { context.getSystemService(android.os.storage.StorageManager::class.java)?.let { it.getAllocatableBytes(it.getUuidForPath(modelsDir)) } }.getOrNull() ?: android.os.StatFs(modelsDir.path).availableBytes
                val initialBytes = if (partFile.exists()) partFile.length() else 0L
                val remaining = (spec.approxBytes - initialBytes).coerceAtLeast(0L)
                if (usable < remaining + 500L * 1024L * 1024L) {
                    val needGb = "%.1f".format((remaining + 500_000_000L) / 1e9)
                    _downloadState.value = DownloadState.Error("Not enough free storage (need ~${needGb} GB free)")
                    return@launch
                }

                var attempt = 0
                var completed = false
                while (isActive && !completed) {
                    val existingBytes = if (partFile.exists()) partFile.length() else 0L
                    val storedEtag = if (etagFile.exists()) runCatching { etagFile.readText().trim() }.getOrNull().orEmpty() else ""
                    _downloadState.value = DownloadState.Downloading(
                        modelId = modelId,
                        bytesRead = existingBytes,
                        totalBytes = spec.approxBytes,
                        bytesPerSec = 0L,
                        statusNote = if (attempt > 0) "Resuming download (attempt ${attempt + 1})…" else null,
                    )
                    try {
                        val reqBuilder = Request.Builder().url(spec.downloadUrl)
                        if (existingBytes > 0L) {
                            reqBuilder.header("Range", "bytes=$existingBytes-")
                            if (storedEtag.isNotBlank()) {
                                reqBuilder.header("If-Range", storedEtag)
                            }
                        }
                        val call = downloadHttp.newCall(reqBuilder.build())
                        activeHttpCall = call
                        call.execute().use { resp ->
                            if (!resp.request.url.isHttps) {
                                error("Refused non-HTTPS redirect during model download")
                            }
                            if (resp.code == 416) {
                                // Range not satisfiable: either file is already complete or stale
                                val totalFromRange = parseContentRangeTotal(resp.header("Content-Range"))
                                if (totalFromRange != null && existingBytes >= totalFromRange) {
                                    completed = true
                                    return@use
                                }
                                partFile.delete()
                                etagFile.delete()
                                throw IOException("Restarting download from beginning")
                            }
                            if (!resp.isSuccessful && resp.code != 206) {
                                error("Download failed (HTTP ${resp.code})")
                            }
                            val respEtag = resp.header("ETag")?.trim().orEmpty()
                            if (respEtag.isNotBlank()) {
                                if (resp.code == 206 && storedEtag.isNotBlank() && storedEtag != respEtag) {
                                    partFile.delete()
                                    etagFile.delete()
                                    throw IOException("Upstream model changed during resume; restarting cleanly")
                                }
                                runCatching { etagFile.writeText(respEtag) }
                            }
                            val append = resp.code == 206 && existingBytes > 0L
                            val contentLen = resp.body.contentLength()
                            val rangeTotal = parseContentRangeTotal(resp.header("Content-Range"))
                            val expectedTotal = when {
                                rangeTotal != null && rangeTotal > 0L -> rangeTotal
                                contentLen > 0L && append -> existingBytes + contentLen
                                contentLen > 0L -> contentLen
                                else -> spec.approxBytes
                            }
                            var written = if (append) existingBytes else 0L
                            var lastTickMs = System.currentTimeMillis()
                            var lastTickBytes = written
                            var bytesThisAttempt = 0L

                            resp.body.byteStream().use { input ->
                                FileOutputStream(partFile, append).use { output ->
                                    val buf = ByteArray(128 * 1024)
                                    while (isActive) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        output.write(buf, 0, n)
                                        written += n
                                        bytesThisAttempt += n
                                        val now = System.currentTimeMillis()
                                        val dt = now - lastTickMs
                                        if (dt >= 400L) {
                                            val bps = ((written - lastTickBytes) * 1000L) / dt.coerceAtLeast(1L)
                                            _downloadState.value = DownloadState.Downloading(modelId, written, expectedTotal, bps)
                                            lastTickMs = now
                                            lastTickBytes = written
                                        }
                                    }
                                    output.flush()
                                }
                            }
                            if (!isActive) throw CancellationException("Download cancelled")
                            if (expectedTotal > 0L && written < expectedTotal) {
                                // Reset attempt budget whenever we made real forward progress
                                if (bytesThisAttempt > 1_000_000L) attempt = 0
                                throw IOException("Connection interrupted at ${"%.2f".format(written / 1e9)} / ${"%.2f".format(expectedTotal / 1e9)} GB")
                            }
                            completed = true
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (io: IOException) {
                        if (!isActive) throw CancellationException("Download cancelled")
                        val savedNow = if (partFile.exists()) partFile.length() else 0L
                        _partialBytes.value = scanPartialDownloads()
                        if (attempt >= MAX_DOWNLOAD_RETRIES) {
                            throw io
                        }
                        attempt++
                        val backoffMs = (attempt * 2_000L).coerceAtMost(10_000L)
                        Log.w(TAG, "Transient download error on attempt $attempt (${io.message}); retrying in ${backoffMs}ms from $savedNow bytes")
                        _downloadState.value = DownloadState.Downloading(
                            modelId = modelId,
                            bytesRead = savedNow,
                            totalBytes = spec.approxBytes,
                            bytesPerSec = 0L,
                            statusNote = "Connection dropped · auto-resuming ($attempt/$MAX_DOWNLOAD_RETRIES)…",
                        )
                        delay(backoffMs)
                    } finally {
                        activeHttpCall = null
                    }
                }

                if (!isActive) throw CancellationException("Download cancelled")
                val storedSha = runCatching { etagFile.readText().trim().trim('"').removePrefix("W/").trim('"') }
                    .getOrNull()
                    ?.takeIf { SHA256_REGEX.matches(it) }
                val expectedSha = spec.sha256.trim().takeIf { it.isNotBlank() } ?: storedSha
                if (!expectedSha.isNullOrBlank()) {
                    _downloadState.value = DownloadState.Downloading(
                        modelId = modelId,
                        bytesRead = partFile.length(),
                        totalBytes = partFile.length().coerceAtLeast(1L),
                        bytesPerSec = 0L,
                        statusNote = "Verifying model integrity…",
                    )
                    val actualHex = GemmaPrompts.sha256HexFile(partFile)
                    if (!actualHex.equals(expectedSha, ignoreCase = true)) {
                        partFile.delete()
                        etagFile.delete()
                        error("Model integrity check failed (SHA-256 mismatch)")
                    }
                }
                etagFile.delete()
                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                _downloadedIds.value = scanDownloadedModels()
                _partialBytes.value = scanPartialDownloads()
                _downloadState.value = DownloadState.Idle
                updateSettings { it.copy(selectedModelId = modelId) }
            } catch (_: CancellationException) {
                _partialBytes.value = scanPartialDownloads()
                _downloadState.value = DownloadState.Idle
            } catch (t: Throwable) {
                Log.w(TAG, "Model download failed: ${t.message}", t)
                _partialBytes.value = scanPartialDownloads()
                _downloadState.value = DownloadState.Error(t.message?.take(140) ?: "Download failed")
            } finally {
                activeHttpCall = null
                activeDownloadJob = null
                GemmaDownloadService.stop(context)
            }
        }
    }

    fun cancelDownload() {
        activeHttpCall?.cancel()
        activeHttpCall = null
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        _partialBytes.value = scanPartialDownloads()
        _downloadState.value = DownloadState.Idle
        GemmaDownloadService.stop(context)
    }

    fun importLocalModel(uri: Uri) {
        if (activeDownloadJob?.isActive == true) return
        GemmaDownloadService.start(context, "local Gemma model")
        activeDownloadJob = scope.launch(Dispatchers.IO) {
            try {
                val displayName = resolveDisplayName(uri) ?: "custom-gemma.litertlm"
                if (!displayName.endsWith(".litertlm", ignoreCase = true) && !displayName.endsWith(".task", ignoreCase = true)) {
                    _downloadState.value = DownloadState.Error("Please select a .litertlm or .task Gemma model file")
                    return@launch
                }
                _downloadState.value = DownloadState.Importing(displayName)
                val dest = File(modelsDir, "custom_${displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output -> input.copyTo(output, 128 * 1024) }
                } ?: error("Unable to read selected file")
                val visionGuess = !displayName.contains("1b", ignoreCase = true) && !displayName.contains("270m", ignoreCase = true)
                _downloadedIds.value = scanDownloadedModels()
                _downloadState.value = DownloadState.Idle
                updateSettings {
                    it.copy(
                        selectedModelId = GemmaModelCatalog.MODEL_CUSTOM,
                        customModelPath = dest.absolutePath,
                        customModelName = displayName.substringBeforeLast('.'),
                        customSupportsVision = visionGuess,
                    )
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Model import failed: ${t.message}", t)
                _downloadState.value = DownloadState.Error(t.message?.take(120) ?: "Import failed")
            } finally {
                activeDownloadJob = null
                GemmaDownloadService.stop(context)
            }
        }
    }

    fun deleteModel(modelId: String) {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        scope.launch(Dispatchers.IO) {
            inferenceMutex.withLock {
                closeEngineLocked()
                if (modelId == GemmaModelCatalog.MODEL_CUSTOM) {
                    val path = _settings.value.customModelPath
                    if (path.isNotBlank()) runCatching { File(path).delete() }
                    updateSettings { it.copy(customModelPath = "", customModelName = "", selectedModelId = GemmaModelCatalog.MODEL_GEMMA_4_E2B) }
                } else {
                    val spec = GemmaModelCatalog.byId(modelId) ?: return@withLock
                    runCatching { File(modelsDir, spec.fileName).delete() }
                    runCatching { File(modelsDir, "${spec.fileName}.part").delete() }
                }
            }
            _downloadedIds.value = scanDownloadedModels()
            _partialBytes.value = scanPartialDownloads()
        }
    }

    fun modelFileSizeBytes(modelId: String): Long {
        if (modelId == GemmaModelCatalog.MODEL_CUSTOM) {
            val f = File(_settings.value.customModelPath)
            return if (f.exists()) f.length() else 0L
        }
        val spec = GemmaModelCatalog.byId(modelId) ?: return 0L
        val f = File(modelsDir, spec.fileName)
        return if (f.exists()) f.length() else 0L
    }

    /* ------------------------------------------------------------------ */
    /* LAZY ENGINE LIFECYCLE + IDLE AUTO-UNLOAD                           */
    /* ------------------------------------------------------------------ */

    fun unloadNow() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        scope.launch(Dispatchers.IO) {
            inferenceMutex.withLock {
                closeEngineLocked()
            }
        }
    }

    private fun closeEngineLocked() {
        runCatching { engine?.close() }
        engine = null
        loadedModelPath = null
        loadedWithVision = false
        loadedBackendLabel = ""
        _engineState.value = EngineState.Unloaded
    }

    private fun scheduleIdleUnload() {
        idleUnloadJob?.cancel()
        val mins = _settings.value.idleUnloadMinutes.coerceIn(1, 30)
        idleUnloadJob = scope.launch(Dispatchers.IO) {
            delay(mins * 60_000L)
            inferenceMutex.withLock {
                if (_engineState.value !is EngineState.Busy) {
                    Log.i(TAG, "Auto-unloading on-device Gemma engine after ${mins}m idle to free RAM")
                    closeEngineLocked()
                }
            }
        }
    }

    private fun ensureEngineLocked(needVision: Boolean): Engine {
        val file = activeModelFile() ?: error("No Gemma model downloaded yet. Download one in Settings → On-Device AI.")
        val path = file.absolutePath
        val wantVision = needVision && activeModelSupportsVision()
        val cur = engine
        if (cur != null && cur.isInitialized() && loadedModelPath == path && (!wantVision || loadedWithVision)) {
            return cur
        }
        closeEngineLocked()
        val modelName = activeModelName()
        _engineState.value = EngineState.Loading(modelName)

        val prefBackend = _settings.value.backend
        val attempts: List<Pair<String, Backend>> = when (prefBackend) {
            "cpu" -> listOf("CPU" to Backend.CPU())
            "gpu" -> listOf("GPU" to Backend.GPU())
            else -> listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())
        }

        var lastError: Throwable? = null
        for ((label, backend) in attempts) {
            try {
                val cfg = EngineConfig(
                    modelPath = path,
                    backend = backend,
                    visionBackend = if (activeModelSupportsVision()) backend else null,
                    maxNumTokens = 2048,
                    cacheDir = cacheDir.absolutePath,
                )
                val created = Engine(cfg)
                created.initialize()
                engine = created
                loadedModelPath = path
                loadedWithVision = activeModelSupportsVision()
                loadedBackendLabel = label
                _engineState.value = EngineState.Ready(modelName, label)
                Log.i(TAG, "Initialized LiteRT-LM ($modelName) on $label")
                return created
            } catch (t: Throwable) {
                Log.w(TAG, "LiteRT-LM init failed on $label: ${t.message}")
                lastError = t
            }
        }
        val msg = lastError?.message?.take(140) ?: "Failed to initialize on-device Gemma engine"
        _engineState.value = EngineState.Error(msg)
        error(msg)
    }

    /* ------------------------------------------------------------------ */
    /* FEATURE A & B INFERENCE APIS                                       */
    /* ------------------------------------------------------------------ */

    /** Quick smoke test from Settings to confirm model load & decode speed. */
    suspend fun runSelfTest(): Result<String> = withContext(Dispatchers.IO) {
        com.houseconsole.core.ha.suspendRunCatching {
            inferenceMutex.withLock {
                val t0 = System.currentTimeMillis()
                val eng = ensureEngineLocked(needVision = false)
                _engineState.value = EngineState.Busy("Testing Gemma…")
                val reply = eng.createConversation(
                    ConversationConfig(
                        samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2),
                        maxOutputToken = 48,
                        thinkingConfig = ThinkingConfig(enableThinking = false),
                    ),
                ).use { conv ->
                    extractText(conv.sendMessage("Reply in 6 words or less: confirm you are ready to help run the home."))
                }
                val secs = (System.currentTimeMillis() - t0) / 1000.0
                _engineState.value = EngineState.Ready(activeModelName(), loadedBackendLabel)
                scheduleIdleUnload()
                "\"$reply\" (${"%.1f".format(secs)}s · $loadedBackendLabel)"
            }
        }.onFailure { err ->
            if (_engineState.value is EngineState.Busy) {
                _engineState.value = EngineState.Error(err.message?.take(100) ?: "Inference failed")
            }
        }
    }

    /** Feature A1: Compiles plain English into a strictly validated [HouseFlow] using constrained JSON output. */
    suspend fun parseFlowWithAi(
        prompt: String,
        entities: Map<String, Entity>,
        areas: List<Area>,
        config: AppConfig,
    ): Result<HouseFlow> = withContext(Dispatchers.IO) {
        com.houseconsole.core.ha.suspendRunCatching {
            inferenceMutex.withLock {
                val eng = ensureEngineLocked(needVision = false)
                _engineState.value = EngineState.Busy("Building flow…")
                val userMsg = GemmaPrompts.buildFlowPrompt(prompt, entities, areas, config)
                val raw = eng.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(GemmaPrompts.FLOW_SYSTEM_INSTRUCTION),
                        samplerConfig = SamplerConfig(topK = 24, topP = 0.9, temperature = 0.15),
                        maxOutputToken = 320,
                        thinkingConfig = ThinkingConfig(enableThinking = false),
                        enableResponseFormat = true,
                    ),
                ).use { conv ->
                    val msg = com.houseconsole.core.ha.suspendRunCatching {
                        conv.sendMessage(
                            contents = Contents.of(userMsg),
                            thinkingConfig = ThinkingConfig(enableThinking = false),
                            responseFormat = ResponseFormat.json(GemmaPrompts.FLOW_JSON_SCHEMA),
                        )
                    }.getOrElse {
                        conv.sendMessage(userMsg)
                    }
                    extractText(msg)
                }
                _engineState.value = EngineState.Ready(activeModelName(), loadedBackendLabel)
                scheduleIdleUnload()
                GemmaPrompts.parseFlowJson(raw, prompt, entities, areas)
                    ?: error("Gemma couldn't map that flow to your Home Assistant entities — try naming the room or device.")
            }
        }.onFailure { err ->
            if (_engineState.value is EngineState.Busy) {
                _engineState.value = EngineState.Ready(activeModelName(), loadedBackendLabel)
                scheduleIdleUnload()
            }
            Log.w(TAG, "parseFlowWithAi failed: ${err.message}")
        }
    }

    /** Feature A2: Private on-device Q&A + safe validated device action proposals inside Quick Search. */
    suspend fun askHouseWithAi(
        query: String,
        entities: Map<String, Entity>,
        areas: List<Area>,
        areaOf: Map<String, String>,
        config: AppConfig,
    ): Result<AiHouseAnswer> = withContext(Dispatchers.IO) {
        com.houseconsole.core.ha.suspendRunCatching {
            inferenceMutex.withLock {
                val eng = ensureEngineLocked(needVision = false)
                _engineState.value = EngineState.Busy("Thinking…")
                val userMsg = GemmaPrompts.buildHouseQueryPrompt(query, entities, areas, areaOf, config)
                val raw = eng.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(GemmaPrompts.QUERY_SYSTEM_INSTRUCTION),
                        samplerConfig = SamplerConfig(topK = 32, topP = 0.9, temperature = 0.25),
                        maxOutputToken = 360,
                        thinkingConfig = ThinkingConfig(enableThinking = false),
                        enableResponseFormat = true,
                    ),
                ).use { conv ->
                    val msg = com.houseconsole.core.ha.suspendRunCatching {
                        conv.sendMessage(
                            contents = Contents.of(userMsg),
                            thinkingConfig = ThinkingConfig(enableThinking = false),
                            responseFormat = ResponseFormat.json(GemmaPrompts.HOUSE_QUERY_SCHEMA),
                        )
                    }.getOrElse {
                        conv.sendMessage(userMsg)
                    }
                    extractText(msg)
                }
                _engineState.value = EngineState.Ready(activeModelName(), loadedBackendLabel)
                scheduleIdleUnload()
                GemmaPrompts.parseHouseQueryJson(raw, entities)
            }
        }.onFailure { err ->
            if (_engineState.value is EngineState.Busy) {
                _engineState.value = EngineState.Ready(activeModelName(), loadedBackendLabel)
                scheduleIdleUnload()
            }
            Log.w(TAG, "askHouseWithAi failed: ${err.message}")
        }
    }

    /** Feature B: On-device multimodal vision summary for camera & doorbell snapshots (Gemma 4 E2B/E4B). */
    suspend fun describeCameraSnapshot(
        cameraName: String,
        jpegBytes: ByteArray,
        isDoorbell: Boolean,
        question: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        com.houseconsole.core.ha.suspendRunCatching {
            check(activeModelSupportsVision()) { "Selected model is text-only. Switch to Gemma 4 E2B or E4B for camera vision." }
            val scaledBytes = downscaleJpegForVision(jpegBytes, maxDim = 512)
            inferenceMutex.withLock {
                val eng = ensureEngineLocked(needVision = true)
                _engineState.value = EngineState.Busy("Analyzing $cameraName…")
                val prompt = GemmaPrompts.cameraVisionPrompt(cameraName, isDoorbell, question)
                val reply = eng.createConversation(
                    ConversationConfig(
                        systemInstruction = Contents.of(GemmaPrompts.VISION_SYSTEM_INSTRUCTION),
                        samplerConfig = SamplerConfig(topK = 32, topP = 0.9, temperature = 0.25),
                        maxOutputToken = 140,
                        thinkingConfig = ThinkingConfig(enableThinking = false),
                    ),
                ).use { conv ->
                    val msg = conv.sendMessage(
                        Contents.of(
                            Content.ImageBytes(scaledBytes),
                            Content.Text(prompt),
                        ),
                    )
                    extractText(msg)
                }
                _engineState.value = EngineState.Ready(activeModelName(), loadedBackendLabel)
                scheduleIdleUnload()
                reply.ifBlank { "No clear details detected in snapshot." }
            }
        }.onFailure { err ->
            if (_engineState.value is EngineState.Busy) {
                _engineState.value = EngineState.Ready(activeModelName(), loadedBackendLabel)
                scheduleIdleUnload()
            }
            Log.w(TAG, "describeCameraSnapshot failed: ${err.message}")
        }
    }

    /* ------------------------------------------------------------------ */
    /* HELPERS                                                            */
    /* ------------------------------------------------------------------ */

    private fun extractText(msg: Message): String {
        val parts = msg.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }.trim()
        return parts.ifBlank { msg.toString().trim() }
    }

    private fun downscaleJpegForVision(raw: ByteArray, maxDim: Int): ByteArray {
        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return raw
        val w = bmp.width
        val h = bmp.height
        val scaled = if (w > maxDim || h > maxDim) {
            val scale = maxDim.toFloat() / maxOf(w, h).toFloat()
            bmp.scale((w * scale).toInt().coerceAtLeast(32), (h * scale).toInt().coerceAtLeast(32), true)
        } else {
            bmp
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (scaled !== bmp) scaled.recycle()
        bmp.recycle()
        return out.toByteArray()
    }

    private fun scanDownloadedModels(): Set<String> = buildSet {
        for (spec in GemmaModelCatalog.MODELS) {
            val f = File(modelsDir, spec.fileName)
            if (f.exists() && f.length() > 10_000_000L) add(spec.id)
        }
        val customPath = _settings.value.customModelPath
        if (customPath.isNotBlank() && File(customPath).let { it.exists() && it.length() > 10_000_000L }) {
            add(GemmaModelCatalog.MODEL_CUSTOM)
        }
    }

    private fun scanPartialDownloads(): Map<String, Long> = buildMap {
        for (spec in GemmaModelCatalog.MODELS) {
            val part = File(modelsDir, "${spec.fileName}.part")
            val finalFile = File(modelsDir, spec.fileName)
            if (!finalFile.exists() && part.exists() && part.length() > 0L) {
                put(spec.id, part.length())
            }
        }
    }

    private fun parseContentRangeTotal(header: String?): Long? {
        val slash = header?.lastIndexOf('/') ?: return null
        if (slash < 0 || slash + 1 >= header.length) return null
        return header.substring(slash + 1).trim().toLongOrNull()
    }

    private fun loadSettings(): GemmaSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return GemmaSettings()
        return runCatching { json.decodeFromString<GemmaSettings>(raw) }.getOrDefault(GemmaSettings())
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')

    companion object {
        private const val TAG = "OnDeviceGemma"
        private const val PREFS_NAME = "gemma_ai_prefs"
        private const val KEY_SETTINGS = "settings_json"
        private const val MAX_DOWNLOAD_RETRIES = 10
        private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    }
}
