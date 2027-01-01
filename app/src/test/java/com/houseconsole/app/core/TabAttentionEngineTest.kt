package com.houseconsole.app.core

import com.houseconsole.app.MainConsoleCoordinator
import com.houseconsole.app.family.FamilyMessage
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ui.Tab
import com.houseconsole.app.ui.VehicleDiscovery
import com.houseconsole.app.ui.dispatchTabAttentionOpen
import com.houseconsole.core.ha.CoreVoiceAndProviderPolicy
import com.houseconsole.core.ha.EvGarageMeta
import com.houseconsole.core.ha.HouseControlProtocol
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TabAttentionEngineTest {

    private fun ent(id: String, state: String, attrs: kotlinx.serialization.json.JsonObject = buildJsonObject {}): Entity =
        Entity(id = id, state = state, attrs = attrs, lastChanged = 0.0)

    @Test
    fun routineLightsBlindsAcMediaAndChargingProduceZeroDots() {
        val cfg = AppConfig(
            entities = EntityConfig(
                evs = listOf(EvConfig(name = "Model Y", batteryLevel = "sensor.ev_bat", charging = "sensor.ev_chg")),
                washerStatus = "sensor.washer_status",
            ),
        )
        val entities = mapOf(
            "light.kitchen" to ent("light.kitchen", "on", buildJsonObject { put("friendly_name", "Kitchen Light") }),
            "cover.living_blind" to ent("cover.living_blind", "open", buildJsonObject { put("friendly_name", "Living Blind"); put("device_class", "blind") }),
            "climate.living" to ent("climate.living", "cool", buildJsonObject { put("friendly_name", "Living AC"); put("current_temperature", 23.0) }),
            "media_player.lounge" to ent("media_player.lounge", "playing", buildJsonObject { put("friendly_name", "Lounge Speaker") }),
            "sensor.ev_bat" to ent("sensor.ev_bat", "45"),
            "sensor.ev_chg" to ent("sensor.ev_chg", "charging"),
            "sensor.washer_status" to ent("sensor.washer_status", "washing"),
            "lock.front" to ent("lock.front", "locked", buildJsonObject { put("friendly_name", "Front Door") }),
            "weather.home" to ent("weather.home", "partlycloudy"),
        )
        val summary = TabAttentionEngine.evaluate(
            config = cfg,
            entities = entities,
            areas = listOf(Area("living", "Living Room", null)),
            areaOf = mapOf("light.kitchen" to "living", "cover.living_blind" to "living", "climate.living" to "living"),
        )
        assertTrue("Expected zero attention items, got ${summary.byTab}", summary.byTab.isEmpty())
        assertTrue(summary.badgeCounts.isEmpty())
        assertTrue(summary.criticalTabs.isEmpty())
    }

    @Test
    fun importantAndCriticalSignalsMapToRightTabsAndTargets() {
        val today = LocalDate.of(2026, 12, 31)
        val cfg = AppConfig(
            entities = EntityConfig(
                batterySoc = "sensor.bat_soc",
                batteryPower = "sensor.bat_kw",
                washerStatus = "sensor.washer_status",
                evs = listOf(
                    EvConfig(
                        name = "Family Wagon",
                        batteryLevel = "sensor.ev_bat",
                        charging = "sensor.ev_chg",
                        garage = EvGarageMeta(powertrain = "ev", regoDueDateIso = "2026-12-20"),
                    ),
                ),
            ),
        )
        val entities = mapOf(
            "sensor.bath_temp" to ent("sensor.bath_temp", "20.0", buildJsonObject { put("device_class", "temperature"); put("unit_of_measurement", "°C") }),
            "sensor.bath_hum" to ent("sensor.bath_hum", "88.0", buildJsonObject { put("device_class", "humidity"); put("unit_of_measurement", "%") }),
            "alarm_control_panel.home" to ent("alarm_control_panel.home", "triggered", buildJsonObject { put("friendly_name", "Home Alarm") }),
            "binary_sensor.kitchen_leak" to ent("binary_sensor.kitchen_leak", "on", buildJsonObject { put("friendly_name", "Kitchen Leak"); put("device_class", "moisture") }),
            "lock.side" to ent("lock.side", "unlocked", buildJsonObject { put("friendly_name", "Side Door") }),
            "cover.garage" to ent("cover.garage", "open", buildJsonObject { put("friendly_name", "Garage Door"); put("device_class", "garage") }),
            "weather.home" to ent("weather.home", "lightning-rainy"),
            "sensor.bat_soc" to ent("sensor.bat_soc", "9"),
            "sensor.bat_kw" to ent("sensor.bat_kw", "0.0"),
            "sensor.ev_bat" to ent("sensor.ev_bat", "12"),
            "sensor.ev_chg" to ent("sensor.ev_chg", "disconnected"),
            "vacuum.main" to ent("vacuum.main", "error", buildJsonObject { put("friendly_name", "Vac") }),
            "sensor.washer_status" to ent("sensor.washer_status", "finished"),
        )
        val brain = HouseControlProtocol.StateSnapshot(
            sentinelIncidents = listOf(
                HouseControlProtocol.SentinelIncidentSnapshot(id = "inc1", title = "NAS down", status = "firing", severity = "warning", acknowledged = false),
            ),
        )
        val msgs = listOf(
            FamilyMessage(
                id = "m1",
                senderPersonId = "person.alex",
                senderName = "Alex",
                senderDeviceId = "dev_other",
                recipientPersonId = "family",
                recipientName = "Family",
                text = "Home in 10",
                ts = 5_000L,
            ),
        )

        val summary = TabAttentionEngine.evaluate(
            config = cfg,
            entities = entities,
            areas = listOf(Area("bath", "Bathroom", null)),
            areaOf = mapOf("sensor.bath_temp" to "bath", "sensor.bath_hum" to "bath"),
            familyMessages = msgs,
            familySenderId = "person.sam",
            familyReadByThread = emptyMap(),
            deviceId = "dev_me",
            isTabletMode = false,
            haBrainState = brain,
            wanMonitorEnabled = true,
            wanState = CoreVoiceAndProviderPolicy.WanState.OFFLINE,
            todayEpochDay = today.toEpochDay(),
        )

        assertTrue(summary.byTab[Tab.Areas].orEmpty().any { it.targetSubView == "climate" && it.targetAreaId == "bath" })
        val familyItem = summary.byTab[Tab.Family].orEmpty().single()
        assertTrue(familyItem.stickyUntilResolved)
        assertEquals("family", familyItem.targetChatPeerId)
        assertEquals("m1", familyItem.targetMessageId)
        assertTrue(familyItem.detail.contains("Alex") && familyItem.detail.contains("Home in 10"))
        assertTrue(Tab.Security in summary.criticalTabs)
        assertTrue(summary.byTab[Tab.Security].orEmpty().any { it.id == "alarm:alarm_control_panel.home" })
        assertTrue(summary.byTab[Tab.Security].orEmpty().any { it.id == "hazard:binary_sensor.kitchen_leak" })
        assertTrue(summary.byTab[Tab.Security].orEmpty().any { it.id == "lock_open:lock.side" })
        assertTrue(summary.byTab[Tab.Security].orEmpty().any { it.id == "garage_open:cover.garage" })
        assertTrue(summary.byTab[Tab.Security].orEmpty().any { it.id == "sentinel:inc1" && it.targetSubView == "network" })
        assertTrue(summary.byTab[Tab.Security].orEmpty().any { it.id == "wan:offline" && it.targetSubView == "network" })
        assertEquals(1, summary.badgeCounts[Tab.Weather])
        assertTrue(Tab.Energy in summary.criticalTabs)
        assertTrue(summary.byTab[Tab.Cars].orEmpty().any { it.id.contains("rego") })
        assertTrue(summary.byTab[Tab.Cars].orEmpty().any { it.id.startsWith("car_low:") })
        assertEquals(2, summary.badgeCounts[Tab.Devices])
    }

    @Test
    fun dismissesNonStickyItemsAndKeepsStickyCriticalAlerts() {
        val entities = mapOf(
            "alarm_control_panel.home" to ent("alarm_control_panel.home", "triggered", buildJsonObject { put("friendly_name", "Alarm") }),
            "lock.side" to ent("lock.side", "unlocked", buildJsonObject { put("friendly_name", "Side Door") }),
        )
        val dismissed = setOf("alarm:alarm_control_panel.home", "lock_open:lock.side")
        val summary = TabAttentionEngine.evaluate(
            config = AppConfig(),
            entities = entities,
            areas = emptyList(),
            areaOf = emptyMap(),
            dismissedIds = dismissed,
        )
        val secIds = summary.byTab[Tab.Security].orEmpty().map { it.id }
        assertTrue("Sticky alarm must remain visible", "alarm:alarm_control_panel.home" in secIds)
        assertFalse("Dismissed non-sticky lock should be hidden", "lock_open:lock.side" in secIds)
        assertTrue("alarm:alarm_control_panel.home" in summary.activeIds)
        assertTrue("lock_open:lock.side" in summary.activeIds)

        // Once resolved, activeIds drops lock_open so pruning clears dismissal and lets it re-alert later.
        val resolved = TabAttentionEngine.evaluate(
            config = AppConfig(),
            entities = mapOf("lock.side" to ent("lock.side", "locked")),
            areas = emptyList(),
            areaOf = emptyMap(),
            dismissedIds = dismissed,
        )
        assertTrue(dismissed.intersect(resolved.activeIds).isEmpty())
    }

    @Test
    fun familyUnreadTargetsNewestMessageAndDispatchesOpenIntent() {
        val msgs = listOf(
            FamilyMessage(
                id = "m_old",
                senderPersonId = "person.alex",
                senderName = "Alex",
                senderDeviceId = "dev_a",
                recipientPersonId = "family",
                recipientName = "Family",
                text = "Earlier group note",
                ts = 1_000L,
            ),
            FamilyMessage(
                id = "m_new",
                senderPersonId = "person.alex",
                senderName = "Alex",
                senderDeviceId = "dev_a",
                recipientPersonId = "person.sam",
                recipientName = "Sam",
                text = "Pick up milk please",
                ts = 9_000L,
            ),
        )
        val summary = TabAttentionEngine.evaluate(
            config = AppConfig(),
            entities = emptyMap(),
            areas = emptyList(),
            areaOf = emptyMap(),
            familyMessages = msgs,
            familySenderId = "person.sam",
            deviceId = "dev_sam",
        )
        val item = summary.byTab[Tab.Family].orEmpty().single()
        assertEquals("person.alex", item.targetChatPeerId)
        assertEquals("m_new", item.targetMessageId)
        assertTrue(item.detail.contains("Alex") && item.detail.contains("Pick up milk please"))

        val coordinator = MainConsoleCoordinator()
        var subViewSet: String? = null
        var navigatedTab: Tab? = null
        var navigatedArea: String? = "unset"
        dispatchTabAttentionOpen(
            item = item,
            coordinator = coordinator,
            applySubViewForKey = { subViewSet = it },
            navigateTo = { tab, area -> navigatedTab = tab; navigatedArea = area },
        )
        assertEquals("family", subViewSet)
        assertEquals(Tab.Family, navigatedTab)
        assertEquals(null, navigatedArea)
        val pending = coordinator.pendingFamilyChat.value
        assertEquals("person.alex", pending?.peerId)
        assertEquals("m_new", pending?.messageId)
        assertTrue((pending?.nonce ?: 0L) > 0L)
    }

    @Test
    fun asleepVehicleWithStalePreSleepUnlockedStateDoesNotAlertAndIgnoresChargeCableLock() {
        val ev = EvConfig(
            name = "MyCar",
            prefix = "mycar_",
            batteryLevel = "sensor.mycar_battery_level",
            location = "device_tracker.mycar_location",
            lock = "lock.mycar_lock",
        )
        val cfg = AppConfig(entities = EntityConfig(evs = listOf(ev)))
        val base = mapOf(
            "sensor.mycar_battery_level" to ent("sensor.mycar_battery_level", "73"),
            "device_tracker.mycar_location" to ent("device_tracker.mycar_location", "home"),
        )

        // Case A: pre-sleep unlocked state before vehicle status switched off (asleep).
        val staleEntities = base + mapOf(
            "binary_sensor.mycar_status" to Entity("binary_sensor.mycar_status", "off", buildJsonObject {}, lastChanged = 2000.0),
            "lock.mycar_lock" to Entity("lock.mycar_lock", "unlocked", buildJsonObject {}, lastChanged = 1400.0),
        )
        assertTrue(VehicleDiscovery.isLockStateStaleWhileAsleep(ev, staleEntities))
        assertTrue(VehicleDiscovery.discover(cfg, staleEntities).single().lockStateStale)
        val staleSummary = TabAttentionEngine.evaluate(cfg, staleEntities, emptyList(), emptyMap())
        assertTrue(staleSummary.byTab[Tab.Cars].orEmpty().none { it.id.startsWith("car_unlock:") })

        // Case B: awake car with unlocked door lock alerts normally.
        val awakeEntities = base + mapOf(
            "binary_sensor.mycar_status" to Entity("binary_sensor.mycar_status", "on", buildJsonObject {}, lastChanged = 2000.0),
            "lock.mycar_lock" to Entity("lock.mycar_lock", "unlocked", buildJsonObject {}, lastChanged = 1900.0),
        )
        assertFalse(VehicleDiscovery.isLockStateStaleWhileAsleep(ev, awakeEntities))
        assertTrue(TabAttentionEngine.evaluate(cfg, awakeEntities, emptyList(), emptyMap()).byTab[Tab.Cars].orEmpty().any { it.id.startsWith("car_unlock:") })

        // Case C: live post-sleep telemetry update after sleep timestamp still alerts.
        val postSleepEntities = base + mapOf(
            "binary_sensor.mycar_status" to Entity("binary_sensor.mycar_status", "off", buildJsonObject {}, lastChanged = 2000.0),
            "lock.mycar_lock" to Entity("lock.mycar_lock", "unlocked", buildJsonObject {}, lastChanged = 2600.0),
        )
        assertFalse(VehicleDiscovery.isLockStateStaleWhileAsleep(ev, postSleepEntities))
        assertTrue(TabAttentionEngine.evaluate(cfg, postSleepEntities, emptyList(), emptyMap()).byTab[Tab.Cars].orEmpty().any { it.id.startsWith("car_unlock:") })

        // Case D: secondary charge-cable lock is excluded when resolving door lock.
        val unmappedEv = ev.copy(lock = "")
        val cableEntities = base + mapOf(
            "lock.mycar_charge_cable_lock" to Entity("lock.mycar_charge_cable_lock", "unlocked", buildJsonObject {}, lastChanged = 3000.0),
            "lock.mycar_lock" to Entity("lock.mycar_lock", "locked", buildJsonObject {}, lastChanged = 2500.0),
        )
        assertEquals("lock.mycar_lock", VehicleDiscovery.resolveDoorLockEntity(unmappedEv, cableEntities)?.id)
        assertTrue(TabAttentionEngine.evaluate(AppConfig(entities = EntityConfig(evs = listOf(unmappedEv))), cableEntities, emptyList(), emptyMap()).byTab[Tab.Cars].orEmpty().none { it.id.startsWith("car_unlock:") })
    }

    @Test
    fun householdDismissalHidesApplianceAlertAcrossDevicesAndReappearsOnNewCycle() {
        val cfg = AppConfig(entities = EntityConfig(washerStatus = "sensor.washer", dishwasherStatus = "sensor.dishwasher"))
        val entitiesCycle1 = mapOf(
            "sensor.washer" to Entity("sensor.washer", "finished", buildJsonObject {}, lastChanged = 1_000.0),
            "sensor.dishwasher" to Entity("sensor.dishwasher", "finished", buildJsonObject {}, lastChanged = 1_100.0),
        )
        val brain = HouseControlProtocol.StateSnapshot(
            version = 7L,
            attentionDismissals = mapOf(
                "appliance_done:washer" to com.houseconsole.core.ha.CoreAttentionDismissalSync.AttentionDismissalEntry(
                    id = "appliance_done:washer",
                    dismissedAtMs = 1_005_000L,
                    dismissedBy = "Alex",
                    entityChangedMs = 1_000_000L,
                ),
            ),
        )
        val summary = TabAttentionEngine.evaluate(
            config = cfg,
            entities = entitiesCycle1,
            areas = emptyList(),
            areaOf = emptyMap(),
            haBrainState = brain,
            dismissedIds = emptySet(),
            nowMs = 1_010_000L,
        )
        val deviceIds = summary.byTab[Tab.Devices].orEmpty().map { it.id }
        assertFalse("appliance_done:washer" in deviceIds)
        assertTrue("appliance_done:dishwasher" in deviceIds)

        // New wash cycle after dismissal automatically brings back the washer banner
        val entitiesCycle2 = mapOf(
            "sensor.washer" to Entity("sensor.washer", "finished", buildJsonObject {}, lastChanged = 2_000.0),
            "sensor.dishwasher" to Entity("sensor.dishwasher", "finished", buildJsonObject {}, lastChanged = 1_100.0),
        )
        val nextSummary = TabAttentionEngine.evaluate(
            config = cfg,
            entities = entitiesCycle2,
            areas = emptyList(),
            areaOf = emptyMap(),
            haBrainState = brain,
            dismissedIds = emptySet(),
            nowMs = 2_010_000L,
        )
        assertTrue("appliance_done:washer" in nextSummary.byTab[Tab.Devices].orEmpty().map { it.id })
    }
}
