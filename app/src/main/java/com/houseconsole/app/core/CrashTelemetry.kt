package com.houseconsole.app.core

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.util.UUID

/**
 * Strict PII, secret, URL, IP, and GPS redactor so crash reports and support bundles
 * never leak Home Assistant tokens, server addresses, coordinates, or personal identifiers.
 */
object TelemetryRedactor {
    private val BEARER_RE = Regex("""Bearer\s+[A-Za-z0-9._~+/=-]+""", RegexOption.IGNORE_CASE)
    private val JWT_RE = Regex("""eyJ[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]*""")
    private val SECRET_KV_RE = Regex(
        """("(?:access_token|refresh_token|llatToken|client_secret|password|pin|token|authorization|webhook|dsn)"\s*:\s*)"[^"]*"""",
        RegexOption.IGNORE_CASE,
    )
    private val URL_RE = Regex("""(?:https?|wss?)://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val QUERY_SECRET_RE = Regex(
        """([?&](?:token|access_token|refresh_token|authSig|api_key|key|sig|secret|password|pin|code)=)[^&\s"'<>]+""",
        RegexOption.IGNORE_CASE,
    )
    private val IPV4_RE = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}(?::\d{1,5})?\b""")
    private val IPV6_RE = Regex("""\[?(?:[0-9a-fA-F]{1,4}:){2,7}[0-9a-fA-F]{0,4}(?:%[A-Za-z0-9_.-]+)?\]?(?::\d{1,5})?""")
    private val COORD_RE = Regex("""(-?\d{1,3}\.\d{4,})\s*,\s*(-?\d{1,3}\.\d{4,})""")
    private val EMAIL_RE = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")

    fun redact(raw: String, maxLength: Int = 16_000): String {
        if (raw.isEmpty()) return ""
        var s = raw
        s = BEARER_RE.replace(s, "Bearer [REDACTED]")
        s = JWT_RE.replace(s, "[JWT_REDACTED]")
        s = SECRET_KV_RE.replace(s) { m -> "${m.groupValues[1]}\"[REDACTED]\"" }
        s = QUERY_SECRET_RE.replace(s) { m -> "${m.groupValues[1]}[REDACTED]" }
        s = URL_RE.replace(s, "[URL_REDACTED]")
        s = IPV4_RE.replace(s, "[IP_REDACTED]")
        s = IPV6_RE.replace(s, "[IP6_REDACTED]")
        s = COORD_RE.replace(s, "[COORDS_REDACTED]")
        s = EMAIL_RE.replace(s, "[EMAIL_REDACTED]")
        return if (s.length > maxLength) s.take(maxLength) + "\n...[TRUNCATED]" else s
    }
}

@Serializable
data class TelemetryBreadcrumb(
    val timestampMs: Long,
    val category: String,
    val message: String,
)

@Serializable
data class CrashReport(
    val id: String,
    val timestampMs: Long,
    val kind: String, // "uncaught", "unexpected_exit", "non_fatal", "test"
    val platform: String,
    val appVersion: String,
    val versionCode: Int,
    val osVersion: String,
    val deviceModel: String,
    val threadName: String,
    val exceptionType: String,
    val message: String,
    val stackTrace: String,
    val breadcrumbs: List<TelemetryBreadcrumb> = emptyList(),
    val uploaded: Boolean = false,
)

data class ParsedSentryDsn(
    val scheme: String,
    val publicKey: String,
    val hostWithPort: String,
    val projectId: String,
    val envelopeUrl: String,
) {
    fun authHeader(clientName: String): String =
        "Sentry sentry_version=7, sentry_client=$clientName, sentry_key=$publicKey"

    companion object {
        /** Parses `https://<publicKey>@<host>/<projectId>` or returns null if invalid/insecure. */
        fun parse(rawDsn: String): ParsedSentryDsn? {
            val trimmed = rawDsn.trim()
            if (trimmed.isEmpty()) return null
            val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "https") return null
            val key = uri.userInfo?.substringBefore(':')?.trim().orEmpty()
            val host = uri.host?.trim().orEmpty()
            val projectId = uri.path?.trim('/')?.substringAfterLast('/')?.trim().orEmpty()
            if (key.isEmpty() || host.isEmpty() || projectId.isEmpty()) return null
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            val hostWithPort = "$host$portPart"
            val basePath = uri.path.trim('/').substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "/$it" }
            val envelopeUrl = "https://$hostWithPort$basePath/api/$projectId/envelope/"
            return ParsedSentryDsn(
                scheme = scheme,
                publicKey = key,
                hostWithPort = hostWithPort,
                projectId = projectId,
                envelopeUrl = envelopeUrl,
            )
        }
    }
}

/**
 * Privacy-first, zero-third-party-SDK crash capture, breadcrumb ring buffer, redacted support
 * bundle generator, and strictly opt-in HTTPS Sentry Envelope / webhook uploader.
 */
object CrashTelemetry {
    private const val DIR_NAME = "telemetry"
    private const val CRASH_DIR = "crashes"
    private const val MARKER_FILE = "session_active.marker"
    private const val MAX_STORED_REPORTS = 25
    private const val MAX_BREADCRUMBS = 50

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    private val compactJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = Any()
    private val breadcrumbs = ArrayDeque<TelemetryBreadcrumb>(MAX_BREADCRUMBS)
    @Volatile private var installed = false
    @Volatile private var priorHandler: Thread.UncaughtExceptionHandler? = null
    @Volatile private var appFilesDir: File? = null
    @Volatile private var appVersionName: String = "0.0.0"
    @Volatile private var appVersionCode: Int = 0
    @Volatile private var platformTag: String = "android"

    fun install(
        context: Context,
        versionName: String,
        versionCode: Int,
        platform: String = "android",
    ) {
        val appCtx = context.applicationContext ?: context
        synchronized(lock) {
            appFilesDir = appCtx.filesDir
            appVersionName = versionName
            appVersionCode = versionCode
            platformTag = platform
            if (!installed) {
                priorHandler = Thread.getDefaultUncaughtExceptionHandler()
                Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                    runCatching { recordUncaughtLocked(thread, throwable) }
                    priorHandler?.uncaughtException(thread, throwable)
                }
                installed = true
            }
        }
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "CrashTelemetryInit").apply { isDaemon = true }
        }.execute {
            synchronized(lock) {
                telemetryDir()?.mkdirs()
                crashesDir()?.mkdirs()
                checkUnexpectedPreviousExitLocked(appCtx)
                writeSessionMarkerLocked()
            }
        }
        addBreadcrumb("lifecycle", "Session started ($platform $versionName)")
    }

    fun markCleanBackground() {
        synchronized(lock) {
            runCatching {
                markerFile()?.let { if (it.exists()) it.delete() }
            }
        }
    }

    fun addBreadcrumb(category: String, message: String) {
        val entry = TelemetryBreadcrumb(
            timestampMs = System.currentTimeMillis(),
            category = TelemetryRedactor.redact(category, 40),
            message = TelemetryRedactor.redact(message, 240),
        )
        synchronized(lock) {
            if (breadcrumbs.size >= MAX_BREADCRUMBS) breadcrumbs.removeFirst()
            breadcrumbs.addLast(entry)
        }
    }

    fun recordNonFatal(tag: String, throwable: Throwable, extra: String? = null) {
        val stack = stackTraceToString(throwable)
        val combined = if (extra.isNullOrBlank()) stack else "$extra\n$stack"
        val report = buildReport(
            kind = "non_fatal",
            threadName = Thread.currentThread().name,
            exceptionType = "$tag:${throwable::class.java.name}",
            message = throwable.message ?: tag,
            stackTrace = combined,
        )
        saveReport(report)
    }

    fun recordTestDiagnostic(): CrashReport {
        val report = buildReport(
            kind = "test",
            threadName = Thread.currentThread().name,
            exceptionType = "HouseConsole.DiagnosticCheck",
            message = "Manual diagnostic test triggered from Settings (no sensitive data included).",
            stackTrace = Thread.currentThread().stackTrace.take(20).joinToString("\n") { "at $it" },
        )
        saveReport(report)
        return report
    }

    fun listReports(): List<CrashReport> = synchronized(lock) {
        val dir = crashesDir() ?: return@synchronized emptyList()
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?.mapNotNull { f ->
                runCatching { json.decodeFromString(CrashReport.serializer(), f.readText()) }.getOrNull()
            }
            ?: emptyList()
    }

    fun clearReports() {
        synchronized(lock) {
            crashesDir()?.listFiles()?.forEach { runCatching { it.delete() } }
        }
    }

    fun buildRedactedSupportBundle(
        config: AppConfig,
        unitPrefs: ResolvedUnitPrefs,
    ): String {
        val reports = listReports().take(10)
        val crumbs = synchronized(lock) { breadcrumbs.toList() }
        val root = buildJsonObject {
            put("generatedAtIso", Instant.now().toString())
            put("platform", platformTag)
            put("appVersion", appVersionName)
            put("versionCode", appVersionCode)
            put("osVersion", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            put("deviceModel", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("uiMode", config.uiMode)
            put("authMode", config.authMode)
            put("haConfigured", config.hasHaUrl)
            put("unitPrefs", buildJsonObject {
                put("unitSystemPref", config.unitSystemPref)
                put("resolvedFahrenheit", unitPrefs.isFahrenheit)
                put("resolvedImperialDistance", unitPrefs.isImperialDistance)
                put("use12HourClock", unitPrefs.use12HourClock)
                put("englishVariant", config.englishVariant)
                put("haCountry", unitPrefs.country)
            })
            put("crashTelemetryOptIn", config.crashTelemetryEnabled)
            put("recentBreadcrumbs", buildJsonArray {
                crumbs.takeLast(25).forEach { b ->
                    add(buildJsonObject {
                        put("ts", b.timestampMs)
                        put("cat", b.category)
                        put("msg", b.message)
                    })
                }
            })
            put("recentReports", compactJson.parseToJsonElement(
                compactJson.encodeToString(ListSerializer(CrashReport.serializer()), reports),
            ))
        }
        return json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), root)
    }

    fun buildSentryEnvelopePayload(report: CrashReport): String {
        val eventId = report.id.replace("-", "").take(32).padEnd(32, '0')
        val isoTs = Instant.ofEpochMilli(report.timestampMs).toString()
        val header = buildJsonObject {
            put("event_id", eventId)
            put("sent_at", isoTs)
        }
        val itemHeader = buildJsonObject {
            put("type", "event")
        }
        val itemPayload = buildJsonObject {
            put("event_id", eventId)
            put("timestamp", isoTs)
            put("platform", "java")
            put("level", if (report.kind == "uncaught" || report.kind == "unexpected_exit") "fatal" else "error")
            put("release", "house-console@$appVersionName+$appVersionCode")
            put("tags", buildJsonObject {
                put("platform", report.platform)
                put("kind", report.kind)
                put("os", report.osVersion)
                put("device", report.deviceModel)
            })
            put("exception", buildJsonObject {
                put("values", buildJsonArray {
                    add(buildJsonObject {
                        put("type", report.exceptionType)
                        put("value", TelemetryRedactor.redact("${report.message}\n${report.stackTrace}", 8_000))
                    })
                })
            })
            put("breadcrumbs", buildJsonObject {
                put("values", buildJsonArray {
                    report.breadcrumbs.takeLast(20).forEach { b ->
                        add(buildJsonObject {
                            put("timestamp", Instant.ofEpochMilli(b.timestampMs).toString())
                            put("category", b.category)
                            put("message", b.message)
                        })
                    }
                })
            })
        }
        return buildString {
            append(compactJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), header)).append('\n')
            append(compactJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), itemHeader)).append('\n')
            append(compactJson.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), itemPayload)).append('\n')
        }
    }

    /** Uploads pending reports when (and ONLY when) the user explicitly opted in and configured an HTTPS endpoint/DSN. */
    fun uploadPendingIfEnabled(
        http: OkHttpClient,
        config: AppConfig,
    ): Int {
        if (!config.crashTelemetryEnabled) return 0
        val endpoint = config.crashTelemetryEndpoint.trim()
        if (!endpoint.startsWith("https://", ignoreCase = true)) return 0
        val pending = listReports().filter { !it.uploaded }
        if (pending.isEmpty()) return 0

        val client = http.newBuilder().followRedirects(false).followSslRedirects(false).build()
        val dsn = ParsedSentryDsn.parse(endpoint)
        var sentCount = 0

        for (report in pending.take(5)) {
            val req = if (dsn != null) {
                val payload = buildSentryEnvelopePayload(report)
                Request.Builder()
                    .url(dsn.envelopeUrl)
                    .header("X-Sentry-Auth", dsn.authHeader("house-console/$appVersionName"))
                    .post(payload.toRequestBody("application/x-sentry-envelope".toMediaType()))
                    .build()
            } else {
                val payload = compactJson.encodeToString(CrashReport.serializer(), report)
                Request.Builder()
                    .url(endpoint)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            val ok = runCatching {
                client.newCall(req).execute().use { res -> res.isSuccessful }
            }.getOrDefault(false)
            if (ok) {
                markUploaded(report.id)
                sentCount++
            }
        }
        return sentCount
    }

    private fun markUploaded(id: String) {
        synchronized(lock) {
            val dir = crashesDir() ?: return
            val file = File(dir, "$id.json")
            if (!file.exists()) return
            runCatching {
                val decoded = json.decodeFromString(CrashReport.serializer(), file.readText())
                file.writeText(json.encodeToString(CrashReport.serializer(), decoded.copy(uploaded = true)))
            }
        }
    }

    private fun recordUncaughtLocked(thread: Thread, throwable: Throwable) {
        val report = buildReport(
            kind = "uncaught",
            threadName = thread.name,
            exceptionType = throwable::class.java.name,
            message = throwable.message ?: "Uncaught exception",
            stackTrace = stackTraceToString(throwable),
        )
        writeReportLocked(report)
        markerFile()?.let { if (it.exists()) runCatching { it.delete() } }
    }

    private fun checkUnexpectedPreviousExitLocked(context: Context) {
        val marker = markerFile() ?: return
        val hadUncleanMarker = marker.exists()
        if (!hadUncleanMarker) return

        var exitSummary: String? = null
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val recent = am?.getHistoricalProcessExitReasons(context.packageName, 0, 3).orEmpty()
                val bad = recent.firstOrNull {
                    it.reason == android.app.ApplicationExitInfo.REASON_CRASH ||
                        it.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE ||
                        it.reason == android.app.ApplicationExitInfo.REASON_ANR ||
                        it.reason == android.app.ApplicationExitInfo.REASON_LOW_MEMORY
                }
                if (bad != null) {
                    val trace = bad.traceInputStream?.bufferedReader()?.use { it.readText().take(4_000) }.orEmpty()
                    exitSummary = "reason=${bad.reason} status=${bad.status} desc=${bad.description.orEmpty()}\n$trace"
                }
            }
        }
        val report = buildReport(
            kind = "unexpected_exit",
            threadName = "main",
            exceptionType = "UnexpectedTermination",
            message = "Previous session ended unexpectedly before clean backgrounding.",
            stackTrace = exitSummary ?: "No native stack available (OS kill, ANR, or hard crash).",
        )
        writeReportLocked(report)
    }

    private fun writeSessionMarkerLocked() {
        runCatching {
            markerFile()?.writeText(System.currentTimeMillis().toString())
        }
    }

    private fun buildReport(
        kind: String,
        threadName: String,
        exceptionType: String,
        message: String,
        stackTrace: String,
    ): CrashReport {
        val crumbs = synchronized(lock) { breadcrumbs.toList() }
        return CrashReport(
            id = UUID.randomUUID().toString(),
            timestampMs = System.currentTimeMillis(),
            kind = kind,
            platform = platformTag,
            appVersion = appVersionName,
            versionCode = appVersionCode,
            osVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            threadName = TelemetryRedactor.redact(threadName, 80),
            exceptionType = TelemetryRedactor.redact(exceptionType, 180),
            message = TelemetryRedactor.redact(message, 600),
            stackTrace = TelemetryRedactor.redact(stackTrace, 14_000),
            breadcrumbs = crumbs,
            uploaded = false,
        )
    }

    private fun saveReport(report: CrashReport) {
        synchronized(lock) { writeReportLocked(report) }
    }

    private fun writeReportLocked(report: CrashReport) {
        val dir = crashesDir() ?: return
        dir.mkdirs()
        runCatching {
            File(dir, "${report.id}.json").writeText(
                json.encodeToString(CrashReport.serializer(), report),
            )
            val all = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
            if (all.size > MAX_STORED_REPORTS) {
                all.drop(MAX_STORED_REPORTS).forEach { runCatching { it.delete() } }
            }
        }
    }

    private fun stackTraceToString(t: Throwable): String {
        val sw = StringWriter()
        t.printStackTrace(PrintWriter(sw))
        return sw.toString()
    }

    private fun telemetryDir(): File? = appFilesDir?.let { File(it, DIR_NAME) }
    private fun crashesDir(): File? = telemetryDir()?.let { File(it, CRASH_DIR) }
    private fun markerFile(): File? = telemetryDir()?.let { File(it, MARKER_FILE) }
}
