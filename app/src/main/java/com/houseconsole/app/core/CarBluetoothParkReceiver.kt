package com.houseconsole.app.core

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.houseconsole.core.ha.CoreVehicleGarageAndReminders
import com.houseconsole.core.ha.EvGarageMeta

/**
 * Listens for Bluetooth ACL disconnect events and automatically drops a parked-spot pin on the
 * matching vehicle when `BLUETOOTH_CONNECT` (API 31+) and location permission are already granted.
 * Never prompts for permissions or interrupts the user.
 */
class CarBluetoothParkReceiver(
    private val configStore: AppConfigStore,
) : BroadcastReceiver() {

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BluetoothDevice.ACTION_ACL_DISCONNECTED) return
        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return
        val device = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        } ?: return
        val deviceName = runCatching { device.name }.getOrNull() ?: return

        val evs = configStore.current.entities.resolvedEvs()
        val matchIdx = evs.indexOfFirst { ev ->
            val cfgName = ev.garage?.bluetoothDeviceName.orEmpty()
            CoreVehicleGarageAndReminders.matchesCarBluetoothName(cfgName, deviceName)
        }
        if (matchIdx < 0) return

        val loc = readLastKnownCoordinates(context) ?: return
        val nowMs = System.currentTimeMillis()
        configStore.update { cfg ->
            val list = cfg.entities.resolvedEvs().toMutableList()
            if (matchIdx !in list.indices) return@update cfg
            val target = list[matchIdx]
            val meta = target.garage ?: EvGarageMeta()
            list[matchIdx] = target.copy(
                garage = meta.copy(
                    parkedLat = loc.first,
                    parkedLon = loc.second,
                    parkedAtMs = nowMs,
                ),
            )
            cfg.copy(entities = cfg.entities.withEvs(list))
        }
    }

    @SuppressLint("MissingPermission")
    private fun readLastKnownCoordinates(context: Context): Pair<Double, Double>? {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = buildList {
            if (hasFine) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        return providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { it.latitude to it.longitude }
    }

    companion object {
        fun registerSafe(context: Context, store: AppConfigStore): CarBluetoothParkReceiver? = runCatching {
            val rx = CarBluetoothParkReceiver(store)
            val filter = IntentFilter(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            ContextCompat.registerReceiver(context, rx, filter, ContextCompat.RECEIVER_EXPORTED)
            rx
        }.getOrNull()
    }
}
