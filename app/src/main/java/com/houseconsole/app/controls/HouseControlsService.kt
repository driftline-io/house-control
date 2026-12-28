package com.houseconsole.app.controls

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.controls.Control
import android.service.controls.ControlsProviderService
import android.service.controls.DeviceTypes
import android.service.controls.actions.BooleanAction
import android.service.controls.actions.CommandAction
import android.service.controls.actions.ControlAction
import android.service.controls.templates.StatelessTemplate
import android.service.controls.templates.ToggleTemplate
import androidx.annotation.RequiresApi
import com.houseconsole.app.HouseApp
import com.houseconsole.app.MainActivity
import com.houseconsole.app.ha.Entity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.Flow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

/**
 * 3.2 Android Device Controls (Quick Settings / Lock Screen "Home" panel, API 30+).
 * Exposes lights, switches, locks, climates, and scenes from Home Assistant directly to Android.
 */
@RequiresApi(Build.VERSION_CODES.R)
class HouseControlsService : ControlsProviderService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun appOrNull(): HouseApp? = applicationContext as? HouseApp

    private fun openAppIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(this, 100, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun isDeviceLockedCompat(): Boolean =
        getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == true

    private fun exposedEntities(): List<Entity> {
        val app = appOrNull() ?: return emptyList()
        if (com.houseconsole.app.ui.GuestModePrefs.load(this).active) return emptyList()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && isDeviceLockedCompat()) {
            return emptyList()
        }
        val cfg = app.config.current
        val entities = app.ha.accessibleEntities()
        val allowed = setOf("light", "switch", "lock", "climate", "scene")
        return entities.values
            .filter {
                it.domain in allowed &&
                    it.available &&
                    !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, it.id)
            }
            .sortedWith(
                compareBy<Entity> {
                    when (it.domain) {
                        "lock" -> 0
                        "scene" -> 1
                        "light" -> 2
                        "climate" -> 3
                        else -> 4
                    }
                }.thenBy { it.name.lowercase() },
            )
            .take(24)
    }

    private fun deviceTypeFor(e: Entity): Int = when (e.domain) {
        "light" -> DeviceTypes.TYPE_LIGHT
        "lock" -> DeviceTypes.TYPE_LOCK
        "climate" -> DeviceTypes.TYPE_AC_UNIT
        "scene" -> DeviceTypes.TYPE_ROUTINE
        else -> DeviceTypes.TYPE_SWITCH
    }

    private fun toStatelessControl(e: Entity): Control = Control.StatelessBuilder(e.id, openAppIntent())
        .setTitle(e.name)
        .setSubtitle(e.domain.replaceFirstChar(Char::uppercase))
        .setDeviceType(deviceTypeFor(e))
        .build()

    private fun toStatefulControl(e: Entity): Control {
        val template = if (e.domain == "scene") {
            StatelessTemplate(e.id)
        } else {
            val checked = when (e.domain) {
                "lock" -> e.state == "locked"
                "climate" -> e.state != "off"
                else -> e.on
            }
            ToggleTemplate(e.id, android.service.controls.templates.ControlButton(checked, e.name))
        }
        val statusText = when (e.domain) {
            "lock" -> if (e.state == "locked") "Locked" else "Unlocked"
            "scene" -> "Tap to run"
            "climate" -> e.state.replace('_', ' ').replaceFirstChar(Char::uppercase)
            else -> if (e.on) "On" else "Off"
        }
        val builder = Control.StatefulBuilder(e.id, openAppIntent())
            .setTitle(e.name)
            .setSubtitle(e.domain.replaceFirstChar(Char::uppercase))
            .setDeviceType(deviceTypeFor(e))
            .setStatus(if (e.available) Control.STATUS_OK else Control.STATUS_DISABLED)
            .setStatusText(statusText)
            .setControlTemplate(template)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.setAuthRequired(true)
        }
        return builder.build()
    }

    override fun createPublisherForAllAvailable(): Flow.Publisher<Control> = Flow.Publisher { sub ->
        val cancelled = AtomicBoolean(false)
        sub.onSubscribe(object : Flow.Subscription {
            override fun request(n: Long) {
                if (n <= 0 || cancelled.get()) return
                var emitted = 0L
                for (e in exposedEntities()) {
                    if (cancelled.get() || emitted >= n) break
                    sub.onNext(toStatelessControl(e))
                    emitted++
                }
                if (!cancelled.get()) sub.onComplete()
            }
            override fun cancel() { cancelled.set(true) }
        })
    }

    override fun createPublisherFor(controlIds: MutableList<String>): Flow.Publisher<Control> = Flow.Publisher { sub ->
        val cancelled = AtomicBoolean(false)
        sub.onSubscribe(object : Flow.Subscription {
            override fun request(n: Long) {
                if (n <= 0 || cancelled.get()) return
                val app = appOrNull()
                val guestActive = com.houseconsole.app.ui.GuestModePrefs.load(this@HouseControlsService).active
                val preTiramisuLocked = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && isDeviceLockedCompat()
                if (!guestActive && !preTiramisuLocked && app != null) {
                    val cfg = app.config.current
                    val map = app.ha.accessibleEntities()
                    var emitted = 0L
                    for (id in controlIds) {
                        if (cancelled.get() || emitted >= n) break
                        val ent = map[id]
                        if (ent != null && !com.houseconsole.app.core.EntityResolver.isEvEntity(cfg, ent.id)) {
                            sub.onNext(toStatefulControl(ent))
                            emitted++
                        }
                    }
                }
                if (!cancelled.get()) sub.onComplete()
            }
            override fun cancel() { cancelled.set(true) }
        })
    }

    override fun performControlAction(controlId: String, action: ControlAction, consumer: Consumer<Int>) {
        val app = appOrNull()
        if (app == null || com.houseconsole.app.ui.GuestModePrefs.load(this).active) {
            consumer.accept(ControlAction.RESPONSE_FAIL)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && isDeviceLockedCompat()) {
            consumer.accept(ControlAction.RESPONSE_FAIL)
            return
        }
        val domain = controlId.substringBefore('.')
        if (domain == "lock" && action is BooleanAction && !action.newState && action.challengeValue.isNullOrEmpty()) {
            // Require explicit confirmation challenge before unlocking any door via Device Controls
            consumer.accept(ControlAction.RESPONSE_CHALLENGE_ACK)
            return
        }
        scope.launch {
            val ok = runCatching {
                when {
                    domain == "scene" || action is CommandAction -> app.ha.callService(domain, "turn_on", controlId)
                    domain == "lock" && action is BooleanAction -> app.ha.callService("lock", if (action.newState) "lock" else "unlock", controlId)
                    domain == "climate" && action is BooleanAction -> app.ha.callService("climate", if (action.newState) "turn_on" else "turn_off", controlId)
                    action is BooleanAction -> app.ha.callService(domain, if (action.newState) "turn_on" else "turn_off", controlId)
                    else -> app.ha.callService(domain, "toggle", controlId)
                }
            }.isSuccess
            consumer.accept(if (ok) ControlAction.RESPONSE_OK else ControlAction.RESPONSE_FAIL)
        }
    }
}
