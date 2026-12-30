package com.houseconsole.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.houseconsole.app.BuildConfig
import com.houseconsole.app.core.Endpoints
import com.houseconsole.app.ha.Auth
import com.houseconsole.app.kiosk.KioskLockManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * OTA build checker & user-confirmed installer for builds published by `release.sh` to `/app/`.
 *
 * Checks only fetch the lightweight JSON manifest and surface an update prompt (`Status.Available`);
 * APKs are NEVER downloaded or installed until the user explicitly clicks Download & Install.
 */
class Updater(private val context: Context, private val http: OkHttpClient, private val auth: Auth) {
    data class Offer(val code: Int, val name: String, val apk: String, val sha256: String? = null, val sig: String? = null)

    sealed interface Status {
        data object Idle : Status
        data class Available(val offer: Offer) : Status
        data class Downloading(val offer: Offer, val pct: Int) : Status
        data class Installing(val offer: Offer) : Status
        data class Failed(val why: String, val offer: Offer? = null) : Status
    }

    sealed interface CheckResult {
        data class UpdateAvailable(val offer: Offer) : CheckResult
        data object UpToDate : CheckResult
        data object Busy : CheckResult
        data object Skipped : CheckResult
        data class Error(val message: String) : CheckResult
    }

    val status = MutableStateFlow<Status>(Status.Idle)
    val dismissedVersionCode = MutableStateFlow<Int?>(null)

    @Volatile
    private var pendingInstallOffer: Offer? = null

    private val noRedirectHttp: OkHttpClient by lazy {
        http.newBuilder().followRedirects(false).followSslRedirects(false).build()
    }

    fun canSilentUpdate(): Boolean {
        if (KioskLockManager.isDeviceOwner(context)) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val installerPkg = runCatching {
                context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            }.getOrNull()
            if (installerPkg == context.packageName) return true
        }
        return false
    }

    /**
     * Checks the OTA manifest for a newer build. Never downloads or installs automatically;
     * when a newer version exists, transitions [status] to [Status.Available] so the user can
     * choose to download and install it.
     */
    suspend fun check(manual: Boolean = false): CheckResult {
        if (BuildConfig.DEBUG && !manual) return CheckResult.Skipped
        if (status.value is Status.Downloading || status.value is Status.Installing) {
            return CheckResult.Busy
        }
        return runCatching {
            if (!BuildConfig.ALLOW_SELF_UPDATE) return CheckResult.Skipped
            val base = Endpoints.otaBase() ?: Endpoints.house(http)
                ?: return CheckResult.Error("Update server not configured")
            requireSafeOtaBase(base)
            val defaultApk = if (BuildConfig.KIOSK_EDITION) "house.apk" else "house-phone.apk"
            val raw = get("$base/app/${BuildConfig.OTA_MANIFEST_FILE}") { it.body.string() }
            val offer = parseOffer(raw, defaultApk, supportedAbis = Build.SUPPORTED_ABIS.toList())
            verifySignatureIfPinned(raw, offer)
            val next = nextStatusAfterCheck(offer, BuildConfig.VERSION_CODE, status.value)
            if (next is Status.Available) {
                if (manual) {
                    dismissedVersionCode.value = null
                }
                status.value = next
                CheckResult.UpdateAvailable(offer)
            } else {
                status.value = next
                CheckResult.UpToDate
            }
        }.getOrElse { err ->
            CheckResult.Error(err.message ?: "Update check failed")
        }
    }

    /** Downloads, verifies SHA-256, and hands the APK to Android's PackageInstaller after explicit user action. */
    suspend fun install(offer: Offer) {
        if (status.value is Status.Downloading || status.value is Status.Installing) return
        dismissedVersionCode.value = null
        pendingInstallOffer = offer
        status.value = Status.Downloading(offer, 0)
        val file = File(context.cacheDir, "update.apk")
        runCatching {
            if (!BuildConfig.ALLOW_SELF_UPDATE) error("Updates are managed by your app store")
            val expectedApk = if (BuildConfig.KIOSK_EDITION) "house.apk" else "house-phone.apk"
            require(isAllowedEditionApk(offer.apk, expectedApk)) { "Update edition mismatch (expected $expectedApk)" }
            val expectedSha = offer.sha256?.takeIf { SHA256_REGEX.matches(it) }
                ?: error("Update manifest missing required SHA-256 checksum")
            val base = Endpoints.otaBase() ?: Endpoints.house(http) ?: error("Update server not configured")
            requireSafeOtaBase(base)
            val digest = MessageDigest.getInstance("SHA-256")
            get("$base/app/${offer.apk}") { res ->
                val rawLen = res.body.contentLength()
                if (rawLen > 0L) require(rawLen <= MAX_APK_BYTES) { "Update file too large" }
                DigestInputStream(res.body.byteStream(), digest).use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        var n: Int
                        var got = 0L
                        while (input.read(buf).also { n = it } > 0) {
                            got += n
                            require(got <= MAX_APK_BYTES) { "Update file exceeded maximum size" }
                            out.write(buf, 0, n)
                            val pct = if (rawLen > 0L) {
                                (got * 100 / rawLen).toInt().coerceIn(0, 100)
                            } else {
                                // Unknown Content-Length (chunked): show steady asymptotic progress up to 95%
                                (got / (750 * 1024)).toInt().coerceIn(1, 95)
                            }
                            status.value = Status.Downloading(offer, pct)
                        }
                    }
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (actualSha != expectedSha.lowercase()) {
                error("Update checksum mismatch")
            }
            status.value = Status.Installing(offer)
            val installer = context.packageManager.packageInstaller
            // Only ever this app: Android refuses a file for another package, and an update not signed with this app's key
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val silentMode = if (canSilentUpdate()) {
                        PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED
                    } else {
                        PackageInstaller.SessionParams.USER_ACTION_REQUIRED
                    }
                    setRequireUserAction(silentMode)
                }
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                file.inputStream().use { input -> s.openWrite(offer.apk, 0, file.length()).use { out -> input.copyTo(out); s.fsync(out) } }
                val pi = PendingIntent.getBroadcast(context, id, Intent(ACTION_STATUS).setPackage(context.packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                s.commit(pi.intentSender)
            }
        }.onFailure {
            status.value = Status.Failed(it.message ?: "Download failed", offer)
        }
        runCatching { file.delete() }
    }

    /** Handles Android PackageInstaller broadcast callbacks for a user-initiated install session. */
    fun onInstallStatus(installStatus: Int, message: String?) {
        val offer = pendingInstallOffer ?: (status.value as? Status.Installing)?.offer
        val next = nextStatusAfterInstallResult(installStatus, message, offer)
        if (next != null) {
            status.value = next
            if (next is Status.Idle) pendingInstallOffer = null
        }
    }

    /** Hides the top update banner for the current offered version until a newer build arrives or user checks manually. */
    fun dismissBanner() {
        when (val cur = status.value) {
            is Status.Available -> dismissedVersionCode.value = cur.offer.code
            is Status.Failed -> {
                if (cur.offer != null) {
                    dismissedVersionCode.value = cur.offer.code
                    status.value = Status.Available(cur.offer)
                } else {
                    status.value = Status.Idle
                }
            }
            else -> Unit
        }
    }

    private fun requireSafeOtaBase(base: String) {
        if (!base.startsWith("https://", ignoreCase = true) && !Endpoints.isLocalAddress(base)) {
            error("Remote OTA server must use HTTPS")
        }
    }

    private fun verifySignatureIfPinned(rawJson: String, offer: Offer) {
        val pubB64 = BuildConfig.OTA_PUBLIC_KEY_B64.trim()
        if (pubB64.isEmpty()) return
        val o = Json.parseToJsonElement(rawJson).jsonObject
        val sigB64 = offer.sig?.trim()?.takeIf { it.isNotEmpty() }
            ?: o["sig"]?.jsonPrimitive?.content?.trim()
            ?: error("Update manifest missing required Ed25519 signature")
        val canonical = "${offer.code}|${offer.name}|${offer.apk}|${offer.sha256.orEmpty()}"
        val keyBytes = java.util.Base64.getDecoder().decode(pubB64)
        val sigBytes = java.util.Base64.getDecoder().decode(sigB64)
        val kf = java.security.KeyFactory.getInstance("Ed25519")
        val pub = kf.generatePublic(java.security.spec.X509EncodedKeySpec(keyBytes))
        val ver = java.security.Signature.getInstance("Ed25519")
        ver.initVerify(pub)
        ver.update(canonical.toByteArray(Charsets.UTF_8))
        require(ver.verify(sigBytes)) { "Update manifest signature invalid" }
    }

    private suspend fun <T> get(url: String, read: (okhttp3.Response) -> T): T = withContext(Dispatchers.IO) {
        // /app/ OTA endpoints never need Home Assistant Bearer tokens — never forward HA credentials to OTA URLs.
        val req = Request.Builder().url(url).build()
        noRedirectHttp.newCall(req).execute().use { res -> if (!res.isSuccessful) error("HTTP ${res.code}"); read(res) }
    }

    companion object {
        const val ACTION_STATUS = "${BuildConfig.APPLICATION_ID}.INSTALL_STATUS"
        private val APK_NAME_REGEX = Regex("[a-z0-9._-]{1,64}\\.apk")
        private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
        private val ALLOWED_OTA_ABIS = listOf("arm64-v8a", "armeabi-v7a")
        private const val MAX_APK_BYTES = 250L * 1024L * 1024L

        fun isAllowedEditionApk(apkName: String, defaultApk: String): Boolean {
            if (!APK_NAME_REGEX.matches(apkName)) return false
            if (apkName == defaultApk) return true
            val stem = defaultApk.removeSuffix(".apk")
            return ALLOWED_OTA_ABIS.any { abi -> apkName == "$stem-$abi.apk" }
        }

        fun parseOffer(
            jsonBody: String,
            defaultApk: String,
            supportedAbis: List<String> = emptyList(),
        ): Offer {
            val o = Json.parseToJsonElement(jsonBody).jsonObject
            val code = o["versionCode"]?.jsonPrimitive?.int ?: error("missing versionCode")
            val name = o["versionName"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "0.1.$code"

            val abisObj = o["abis"] as? kotlinx.serialization.json.JsonObject
            if (abisObj != null && supportedAbis.isNotEmpty()) {
                val stem = defaultApk.removeSuffix(".apk")
                for (abi in supportedAbis) {
                    if (abi !in ALLOWED_OTA_ABIS) continue
                    val entry = abisObj[abi] as? kotlinx.serialization.json.JsonObject ?: continue
                    val abiApk = entry["apk"]?.jsonPrimitive?.content ?: continue
                    val abiSha = entry["sha256"]?.jsonPrimitive?.content?.trim()?.lowercase() ?: continue
                    if (abiApk == "$stem-$abi.apk" && SHA256_REGEX.matches(abiSha)) {
                        val abiSig = entry["sig"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
                        return Offer(code = code, name = name, apk = abiApk, sha256 = abiSha, sig = abiSig)
                    }
                }
            }

            val apk = o["apk"]?.jsonPrimitive?.content ?: defaultApk
            require(APK_NAME_REGEX.matches(apk)) { "bad file name" }
            require(apk == defaultApk) { "unexpected edition apk: $apk (expected $defaultApk)" }
            val sha = o["sha256"]?.jsonPrimitive?.content?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("missing sha256")
            require(SHA256_REGEX.matches(sha)) { "bad sha256" }
            val sig = o["sig"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            return Offer(code = code, name = name, apk = apk, sha256 = sha, sig = sig)
        }

        /**
         * Pure transition for an OTA manifest check: surfaces [Status.Available] when newer,
         * never starts downloading/installing, and never interrupts an active download/install.
         */
        fun nextStatusAfterCheck(offer: Offer, currentVersionCode: Int, currentStatus: Status): Status {
            if (currentStatus is Status.Downloading || currentStatus is Status.Installing) {
                return currentStatus
            }
            return if (offer.code > currentVersionCode) {
                Status.Available(offer)
            } else {
                Status.Idle
            }
        }

        /**
         * Pure transition for Android [PackageInstaller] broadcast status codes.
         * Returns `null` when status should remain unchanged (e.g. awaiting user confirmation dialog).
         */
        fun nextStatusAfterInstallResult(installStatus: Int, message: String?, offer: Offer?): Status? = when (installStatus) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> null
            PackageInstaller.STATUS_SUCCESS -> Status.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> if (offer != null) Status.Available(offer) else Status.Idle
            else -> Status.Failed(message?.takeIf { it.isNotBlank() } ?: "Install failed (code $installStatus)", offer)
        }

        /** Whether the top update banner should be visible given the current status and dismissed version code. */
        fun shouldShowBanner(status: Status, dismissedVersionCode: Int?): Boolean = when (status) {
            Status.Idle -> false
            is Status.Available -> dismissedVersionCode != status.offer.code
            is Status.Downloading, is Status.Installing, is Status.Failed -> true
        }
    }
}
