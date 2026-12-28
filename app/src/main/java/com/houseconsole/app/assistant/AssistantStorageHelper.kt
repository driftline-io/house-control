package com.houseconsole.app.assistant

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.Locale
import kotlin.coroutines.resume

internal object AssistantStorageHelper {
    private val fileWriteLock = Any()

    fun atomicWrite(f: File, text: String) {
        synchronized(fileWriteLock) {
            runCatching {
                val tmp = File(f.parentFile, "${f.name}.tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(f)) {
                    f.writeText(text)
                    tmp.delete()
                }
            }
        }
    }

    fun <T> readFile(f: File, parse: (String) -> T): T? =
        if (!f.exists()) null else runCatching { parse(f.readText()) }.getOrNull()

    suspend fun reverseGeocode(app: Context, lat: Double, lon: Double): List<String> = runCatching {
        if (!Geocoder.isPresent()) return@runCatching emptyList()
        val geocoder = Geocoder(app, Locale.getDefault())
        val list: List<Address> = if (Build.VERSION.SDK_INT >= 33) {
            suspendCancellableCoroutine { cont ->
                geocoder.getFromLocation(lat, lon, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) {
                        if (cont.isActive) cont.resume(addresses)
                    }
                    override fun onError(errorMessage: String?) {
                        if (cont.isActive) cont.resume(emptyList())
                    }
                })
            }
        } else {
            @Suppress("DEPRECATION")
            geocoder.getFromLocation(lat, lon, 1).orEmpty()
        }
        val a = list.firstOrNull() ?: return@runCatching emptyList()
        val out = linkedSetOf<String>()
        a.getAddressLine(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
        val sub = a.subThoroughfare?.trim().orEmpty()
        val th = a.thoroughfare?.trim().orEmpty()
        if (sub.isNotEmpty() && th.isNotEmpty()) out += "$sub $th"
        val feat = a.featureName?.trim().orEmpty()
        if (feat.isNotEmpty() && feat.any(Char::isDigit) && feat.count(Char::isLetter) >= 3) out += feat
        out.toList()
    }.getOrDefault(emptyList())
}
