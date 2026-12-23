package com.houseconsole.app.ui

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EntityConfig
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.ha.Entity
import com.houseconsole.app.ha.HaSocket
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VehiclesAndNetworkTest {

    private fun ent(
        id: String,
        state: String,
        name: String = id.substringAfter('.').replace('_', ' '),
        attrs: Map<String, Any> = emptyMap(),
    ): Entity {
        val m = buildMap<String, kotlinx.serialization.json.JsonElement> {
            put("friendly_name", JsonPrimitive(name))
            attrs.forEach { (k, v) ->
                when (v) {
                    is Number -> put(k, JsonPrimitive(v))
                    is Boolean -> put(k, JsonPrimitive(v))
                    is List<*> -> put(k, JsonArray(v.map { JsonPrimitive(it.toString()) }))
                    else -> put(k, JsonPrimitive(v.toString()))
                }
            }
        }
        return Entity(id, state, JsonObject(m), 0.0)
    }

    @Test
    fun vehicleDiscoverySwitchesImageUrlByMotionStateAndExtractsTelemetry() {
        val ev = EvConfig(
            name = "Family EV",
            prefix = "myev_",
            subtitle = "SUV",
            imageUrl = "/local/vehicles/myev_parked.jpg",
            drivingImageUrl = "/local/vehicles/myev_driving.jpg",
            chargingImageUrl = "/local/vehicles/myev_charging.jpg",
            batteryLevel = "sensor.myev_battery_level",
            range = "sensor.myev_battery_range",
            charging = "sensor.myev_charging",
            power = "sensor.myev_charger_power",
            location = "device_tracker.myev_location",
            lock = "lock.myev_lock",
            insideTemp = "sensor.myev_inside_temperature",
            climate = "climate.myev_climate",
        )
        val cfg = AppConfig(entities = EntityConfig(evs = listOf(ev)))

        val baseEntities = mapOf(
            "zone.home" to ent("zone.home", "1", "Home", mapOf("latitude" to -33.86, "longitude" to 151.20)),
            "sensor.myev_battery_level" to ent("sensor.myev_battery_level", "72", "Battery level", mapOf("unit_of_measurement" to "%")),
            "sensor.myev_battery_range" to ent("sensor.myev_battery_range", "345", "Battery range", mapOf("unit_of_measurement" to "km")),
            "sensor.myev_charging" to ent("sensor.myev_charging", "disconnected", "Charging"),
            "sensor.myev_charger_power" to ent("sensor.myev_charger_power", "0", "Charger power", mapOf("unit_of_measurement" to "kW")),
            "sensor.myev_speed" to ent("sensor.myev_speed", "0", "Speed", mapOf("unit_of_measurement" to "km/h")),
            "sensor.myev_tire_pressure_front_left" to ent("sensor.myev_tire_pressure_front_left", "42.1", "FL", mapOf("unit_of_measurement" to "psi")),
            "sensor.myev_tire_pressure_front_right" to ent("sensor.myev_tire_pressure_front_right", "41.8", "FR", mapOf("unit_of_measurement" to "psi")),
            "sensor.myev_tire_pressure_rear_left" to ent("sensor.myev_tire_pressure_rear_left", "42.0", "RL", mapOf("unit_of_measurement" to "psi")),
            "sensor.myev_tire_pressure_rear_right" to ent("sensor.myev_tire_pressure_rear_right", "42.2", "RR", mapOf("unit_of_measurement" to "psi")),
            "binary_sensor.myev_front_driver_door" to ent("binary_sensor.myev_front_driver_door", "off", "Front driver door"),
            "cover.myev_frunk" to ent("cover.myev_frunk", "closed", "Frunk"),
            "cover.myev_trunk" to ent("cover.myev_trunk", "closed", "Trunk"),
            "lock.myev_lock" to ent("lock.myev_lock", "locked", "Lock"),
            "switch.myev_sentry_mode" to ent("switch.myev_sentry_mode", "on", "Sentry mode"),
            "device_tracker.myev_location" to ent("device_tracker.myev_location", "home", "Location", mapOf("latitude" to -33.86, "longitude" to 151.20)),
            "sensor.myev_inside_temperature" to ent("sensor.myev_inside_temperature", "21.5", "Inside temp", mapOf("unit_of_measurement" to "°C")),
            "climate.myev_climate" to ent("climate.myev_climate", "off", "Climate", mapOf("temperature" to 21.0)),
            "button.myev_wake" to ent("button.myev_wake", "unknown", "Wake"),
            "select.myev_seat_heater_front_left" to ent("select.myev_seat_heater_front_left", "off", "Seat heater front left", mapOf("options" to listOf("off", "low", "medium", "high"))),
        )

        // 1. Parked at home -> uses parked render
        val parked = VehicleDiscovery.discover(cfg, baseEntities).single()
        assertEquals(VehicleMotionState.PARKED_HOME, parked.motionState)
        assertEquals("/local/vehicles/myev_parked.jpg", parked.activeImageUrl)
        assertEquals(72, parked.batteryPct)
        assertEquals(345, parked.rangeKm)
        assertEquals(42.1, parked.tireFL!!.pressure!!, 0.01)
        assertEquals(1, parked.seatHeaters.size)

        // 2. Charging -> switches automatically to charging render
        val chargingMap = baseEntities + mapOf(
            "sensor.myev_charging" to ent("sensor.myev_charging", "charging", "Charging"),
            "sensor.myev_charger_power" to ent("sensor.myev_charger_power", "7.4", "Charger power", mapOf("unit_of_measurement" to "kW")),
        )
        val charging = VehicleDiscovery.discover(cfg, chargingMap).single()
        assertEquals(VehicleMotionState.CHARGING, charging.motionState)
        assertEquals("/local/vehicles/myev_charging.jpg", charging.activeImageUrl)

        // 3. Driving -> switches automatically to driving render
        val drivingMap = baseEntities + mapOf(
            "sensor.myev_speed" to ent("sensor.myev_speed", "64.0", "Speed", mapOf("unit_of_measurement" to "km/h")),
            "device_tracker.myev_location" to ent("device_tracker.myev_location", "not_home", "Location", mapOf("latitude" to -33.90, "longitude" to 151.25)),
        )
        val driving = VehicleDiscovery.discover(cfg, drivingMap).single()
        assertEquals(VehicleMotionState.DRIVING, driving.motionState)
        assertEquals("/local/vehicles/myev_driving.jpg", driving.activeImageUrl)

        // 4. Deep asleep (all telemetry unknown) -> marks ASLEEP cleanly without crashing
        val asleepMap = mapOf(
            "sensor.myev_battery_level" to ent("sensor.myev_battery_level", "unknown", "Battery level"),
            "sensor.myev_battery_range" to ent("sensor.myev_battery_range", "unknown", "Battery range"),
            "button.myev_wake" to ent("button.myev_wake", "unknown", "Wake"),
        )
        val asleep = VehicleDiscovery.discover(cfg, asleepMap).single()
        assertEquals(VehicleMotionState.ASLEEP, asleep.motionState)
        assertTrue(asleep.asleep)
        assertEquals("/local/vehicles/myev_parked.jpg", asleep.activeImageUrl)
        assertNull(asleep.batteryPct)
    }

    @Test
    fun networkDiscoveryGroupsGatewaySwitchAccessPointsSsidsPoeAndClients() {
        val entities = mapOf(
            // Gateway
            "sensor.udm_pro_state" to ent("sensor.udm_pro_state", "connected", "UDM Pro State"),
            "sensor.udm_pro_cpu_utilization" to ent("sensor.udm_pro_cpu_utilization", "18.5", "UDM Pro CPU utilization", mapOf("unit_of_measurement" to "%")),
            "sensor.udm_pro_memory_utilization" to ent("sensor.udm_pro_memory_utilization", "61.0", "UDM Pro Memory utilization", mapOf("unit_of_measurement" to "%")),
            "sensor.udm_pro_uptime" to ent("sensor.udm_pro_uptime", "2026-11-15T00:00:00+00:00", "UDM Pro Uptime", mapOf("device_class" to "timestamp")),
            "button.udm_pro_restart" to ent("button.udm_pro_restart", "unknown", "UDM Pro Restart"),
            "update.udm_pro" to ent("update.udm_pro", "off", "UDM Pro Firmware", mapOf("installed_version" to "6.0.19", "latest_version" to "6.0.19")),
            // Area-prefixed duplicate uplink-only sensor should NOT create a phantom node
            "sensor.rack_udm_pro_uplink_mac" to ent("sensor.rack_udm_pro_uplink_mac", "unknown", "UDM Pro Uplink MAC"),
            // Switch + active PoE port + unavailable PoE port
            "sensor.usw_16_poe_state" to ent("sensor.usw_16_poe_state", "connected", "USW-16-PoE State"),
            "sensor.usw_16_poe_cpu_utilization" to ent("sensor.usw_16_poe_cpu_utilization", "12.0", "USW-16-PoE CPU utilization"),
            "button.usw_16_poe_port_1_power_cycle" to ent("button.usw_16_poe_port_1_power_cycle", "unknown", "Port 1 Power cycle"),
            "sensor.usw_16_poe_port_1_poe_power" to ent("sensor.usw_16_poe_port_1_poe_power", "8.4", "Port 1 PoE power", mapOf("unit_of_measurement" to "W")),
            "button.usw_16_poe_port_2_power_cycle" to ent("button.usw_16_poe_port_2_power_cycle", "unavailable", "Port 2 Power cycle"),
            // Access point with LED
            "sensor.u7_pro_state" to ent("sensor.u7_pro_state", "connected", "U7 Pro State"),
            "sensor.u7_pro_cpu_utilization" to ent("sensor.u7_pro_cpu_utilization", "7.2", "U7 Pro CPU utilization"),
            "light.u7_pro_led" to ent("light.u7_pro_led", "off", "U7 Pro LED"),
            // Wi-Fi SSIDs (including unavailable duplicate)
            "sensor.home_wifi_clients" to ent("sensor.home_wifi_clients", "24", "Home WiFi Clients"),
            "switch.home_wifi_enabled" to ent("switch.home_wifi_enabled", "on", "Home WiFi Enabled"),
            "sensor.home_wifi" to ent("sensor.home_wifi", "unavailable", "Home WiFi Clients"),
            "sensor.iot_wifi_clients" to ent("sensor.iot_wifi_clients", "18", "IoT WiFi Clients"),
            "switch.iot_wifi_enabled" to ent("switch.iot_wifi_enabled", "on", "IoT WiFi Enabled"),
            // WAN latency
            "sensor.udm_pro_cloudflare_wan_latency" to ent("sensor.udm_pro_cloudflare_wan_latency", "11", "UDM Pro Cloudflare WAN Latency", mapOf("unit_of_measurement" to "ms")),
            // Clients
            "device_tracker.laptop" to ent("device_tracker.laptop", "home", "Work Laptop", mapOf("source_type" to "router", "ip" to "192.168.1.42", "mac" to "aa:bb:cc:dd:ee:01", "oui" to "Apple")),
            "device_tracker.old_sensor" to ent("device_tracker.old_sensor", "not_home", "Old Sensor", mapOf("source_type" to "router", "mac" to "aa:bb:cc:dd:ee:02")),
            // Non-router tracker (e.g. GPS) should be ignored
            "device_tracker.car_gps" to ent("device_tracker.car_gps", "home", "Car GPS", mapOf("source_type" to "gps")),
        )

        val snap = NetworkDiscovery.discover(entities)

        // Exactly 3 hardware nodes ordered: Gateway -> Switch -> Access Point
        assertEquals(3, snap.nodes.size)
        assertEquals(NetworkNodeKind.GATEWAY, snap.nodes[0].kind)
        assertEquals("UDM Pro", snap.nodes[0].name)
        assertEquals(NetworkNodeKind.SWITCH, snap.nodes[1].kind)
        assertEquals(NetworkNodeKind.ACCESS_POINT, snap.nodes[2].kind)
        assertNotNull(snap.nodes[2].ledLight)
        assertEquals(3, snap.onlineNodes)

        // 2 Wi-Fi SSIDs totaling 42 clients
        assertEquals(2, snap.ssids.size)
        assertEquals(42, snap.totalWifiClients)

        // Only the available PoE port (Port 1) with 8.4 W
        assertEquals(1, snap.poePorts.size)
        assertEquals(8.4, snap.totalPoeWatts!!, 0.01)

        // WAN latency metric discovered
        assertEquals(1, snap.wanMetrics.size)
        assertEquals("11", snap.wanMetrics[0].value)

        // Only router clients included, online sorted first
        assertEquals(2, snap.clients.size)
        assertEquals("Work Laptop", snap.clients[0].name)
        assertTrue(snap.clients[0].online)
        assertFalse(snap.clients[1].online)
    }

    @Test
    fun `extractHaImageId parses HA image serve URLs and ignores non-managed URLs`() {
        val id = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        assertEquals(id, HaSocket.extractHaImageId("/api/image/serve/$id/original"))
        assertEquals(id, HaSocket.extractHaImageId("https://example.local/api/image/serve/$id/512x512-car.jpg"))
        assertEquals(id, HaSocket.extractHaImageId(id))
        assertNull(HaSocket.extractHaImageId("/local/vehicles/car.jpg"))
        assertNull(HaSocket.extractHaImageId("media-source://media_source/local/car.jpg"))
        assertNull(HaSocket.extractHaImageId("file:///data/user/0/app/car.jpg"))
        assertNull(HaSocket.extractHaImageId(""))
    }

    @Test
    fun `toSharedHomeConfig strips device-local file URIs while keeping HA image URLs`() {
        val cfg = AppConfig(
            entities = EntityConfig(
                evImageUrl = "/api/image/serve/a1b2c3d4e5f60718293a4b5c6d7e8f90/original",
                evDrivingImageUrl = "file:///data/user/0/com.example/files/vehicles/local.jpg",
                evChargingImageUrl = "media-source://media_source/local/charging.jpg",
                evs = listOf(
                    EvConfig(
                        name = "EV",
                        imageUrl = "/api/image/serve/a1b2c3d4e5f60718293a4b5c6d7e8f90/original",
                        drivingImageUrl = "file:///data/local/driving.jpg",
                        chargingImageUrl = "https://cdn.example.com/charging.jpg",
                    ),
                ),
            ),
        )
        val shared = cfg.toSharedHomeConfig(updatedAt = 1234L)
        assertEquals("/api/image/serve/a1b2c3d4e5f60718293a4b5c6d7e8f90/original", shared.entities.evImageUrl)
        assertEquals("", shared.entities.evDrivingImageUrl)
        assertEquals("media-source://media_source/local/charging.jpg", shared.entities.evChargingImageUrl)
        assertEquals("/api/image/serve/a1b2c3d4e5f60718293a4b5c6d7e8f90/original", shared.entities.evs[0].imageUrl)
        assertEquals("", shared.entities.evs[0].drivingImageUrl)
        assertEquals("https://cdn.example.com/charging.jpg", shared.entities.evs[0].chargingImageUrl)
    }

    @Test
    fun `unifi topology links nodes by uplink mac, attributes clients to APs, and excludes hw trackers`() {
        val entities = mapOf(
            "sensor.udm_pro_state" to ent("sensor.udm_pro_state", "connected", "UDM Pro State"),
            "device_tracker.udm_pro" to ent("device_tracker.udm_pro", "home", "UDM Pro", mapOf("source_type" to "router", "mac" to "aa:00:00:00:00:01", "ip" to "10.0.0.1")),
            "sensor.usw_16_poe_state" to ent("sensor.usw_16_poe_state", "connected", "USW-16-PoE State"),
            "sensor.usw_16_poe_uplink_mac" to ent("sensor.usw_16_poe_uplink_mac", "aa:00:00:00:00:01", "USW-16-PoE Uplink MAC"),
            "device_tracker.usw_16_poe" to ent("device_tracker.usw_16_poe", "home", "USW-16-PoE", mapOf("source_type" to "router", "mac" to "aa:00:00:00:00:02", "ip" to "10.0.0.2")),
            "sensor.u7_pro_state" to ent("sensor.u7_pro_state", "connected", "U7 Pro State"),
            "sensor.u7_pro_uplink_mac" to ent("sensor.u7_pro_uplink_mac", "aa:00:00:00:00:02", "U7 Pro Uplink MAC"),
            "device_tracker.u7_pro" to ent("device_tracker.u7_pro", "home", "U7 Pro", mapOf("source_type" to "router", "mac" to "aa:00:00:00:00:03", "ip" to "10.0.0.3")),
            // Clients: 1 on 5GHz Wi-Fi (attached to U7 Pro), 1 on 2.4GHz Wi-Fi, 1 wired
            "device_tracker.phone" to ent("device_tracker.phone", "home", "Phone", mapOf("source_type" to "router", "mac" to "bb:00:00:00:00:01", "ap_mac" to "aa:00:00:00:00:03", "radio" to "na", "radio_proto" to "ax", "essid" to "Home", "oui" to "Apple, Inc.")),
            "device_tracker.plug" to ent("device_tracker.plug", "home", "Smart Plug", mapOf("source_type" to "router", "mac" to "bb:00:00:00:00:02", "ap_mac" to "aa:00:00:00:00:03", "radio" to "ng", "radio_proto" to "ng", "essid" to "IoT", "oui" to "Espressif Inc.")),
            "device_tracker.nas" to ent("device_tracker.nas", "home", "Home NAS", mapOf("source_type" to "router", "mac" to "bb:00:00:00:00:03", "ip" to "10.0.0.50")),
        )

        val snap = NetworkDiscovery.discover(entities)

        // Hardware trackers excluded from clients list
        assertEquals(3, snap.clients.size)
        val sw = snap.nodes.first { it.slug == "usw_16_poe" }
        val ap = snap.nodes.first { it.slug == "u7_pro" }
        assertEquals("udm_pro", sw.parentSlug)
        assertEquals("usw_16_poe", ap.parentSlug)
        assertEquals(2, ap.trackedClientCount)
        assertEquals(1, sw.trackedClientCount)

        val phone = snap.clients.first { it.entityId == "device_tracker.phone" }
        assertEquals("U7 Pro", phone.apName)
        assertEquals(RadioBand.WIFI_5, phone.radioBand)
        assertEquals("Wi-Fi 6", phone.radioProto)

        val nas = snap.clients.first { it.entityId == "device_tracker.nas" }
        assertEquals(RadioBand.WIRED, nas.radioBand)
        assertEquals(3, snap.bandBreakdown.size)
    }

    @Test
    fun `mergeLovelaceConfigDoc preserves unknown future keys across mixed-version saves`() {
        val existing = kotlinx.serialization.json.buildJsonObject {
            put("title", JsonPrimitive("House Console Config"))
            put(
                "house_console_config",
                kotlinx.serialization.json.buildJsonObject {
                    put("updatedAt", JsonPrimitive(100L))
                    put(
                        "entities",
                        kotlinx.serialization.json.buildJsonObject {
                            put("evName", JsonPrimitive("EV"))
                            put("futureCustomField", JsonPrimitive("keep-me"))
                        },
                    )
                },
            )
        }
        val incoming = AppConfig.buildLovelaceConfigDoc(
            AppConfig(entities = EntityConfig(evName = "EV Updated")).toSharedHomeConfig(updatedAt = 200L),
        )
        val merged = AppConfig.mergeLovelaceConfigDoc(existing, incoming)
        val mergedEntities = merged["house_console_config"] as JsonObject
        val entsObj = mergedEntities["entities"] as JsonObject
        assertEquals(JsonPrimitive("EV Updated"), entsObj["evName"])
        assertEquals(JsonPrimitive("keep-me"), entsObj["futureCustomField"])
    }

    @Test
    fun `vehicle discovery ignores update entity_picture brand logos as fallback hero`() {
        val cfg = AppConfig(entities = EntityConfig(evName = "EV", evPrefix = "ev_"))
        val entities = mapOf(
            "sensor.ev_battery_level" to ent("sensor.ev_battery_level", "50"),
            "update.ev_software_update" to ent("update.ev_software_update", "off", attrs = mapOf("entity_picture" to "/api/brands/integration/tesla/icon.png")),
        )
        val snap = VehicleDiscovery.discover(cfg, entities).single()
        assertNull(snap.activeImageUrl)
    }

    @Test
    fun `network discovery resolves live WAN throughput, per-client bandwidth, link speeds, and history`() {
        val entities = mapOf(
            "sensor.udm_pro_state" to ent("sensor.udm_pro_state", "connected", "UDM Pro State"),
            "sensor.udm_pro_wan_download_rate" to ent(
                "sensor.udm_pro_wan_download_rate",
                "12.5",
                "UDM Pro WAN Download Rate",
                mapOf("unit_of_measurement" to "MB/s", "device_class" to "data_rate"),
            ),
            "sensor.udm_pro_wan_upload_rate" to ent(
                "sensor.udm_pro_wan_upload_rate",
                "4500",
                "UDM Pro WAN Upload Rate",
                mapOf("unit_of_measurement" to "kbit/s", "device_class" to "data_rate"),
            ),
            "sensor.udm_pro_sfp_1_link_speed" to ent(
                "sensor.udm_pro_sfp_1_link_speed",
                "10000",
                "UDM Pro SFP 1 Link speed",
                mapOf("unit_of_measurement" to "Mbit/s"),
            ),
            "sensor.speedtest_download" to ent(
                "sensor.speedtest_download",
                "940",
                "Speedtest Download",
                mapOf("unit_of_measurement" to "Mbit/s"),
            ),
            "sensor.speedtest_upload" to ent(
                "sensor.speedtest_upload",
                "48",
                "Speedtest Upload",
                mapOf("unit_of_measurement" to "Mbit/s"),
            ),
            "device_tracker.media_box" to ent(
                "device_tracker.media_box",
                "home",
                "Media Box",
                mapOf("source_type" to "router", "ip" to "192.168.1.20", "mac" to "cc:00:00:00:00:01"),
            ),
            "sensor.media_box_rx" to ent(
                "sensor.media_box_rx",
                "64.2",
                "Media Box RX",
                mapOf("unit_of_measurement" to "Mbit/s", "device_class" to "data_rate"),
            ),
            "sensor.media_box_tx" to ent(
                "sensor.media_box_tx",
                "2.1",
                "Media Box TX",
                mapOf("unit_of_measurement" to "Mbit/s", "device_class" to "data_rate"),
            ),
            "sensor.media_box_link_speed" to ent(
                "sensor.media_box_link_speed",
                "1000",
                "Media Box Link speed",
                mapOf("unit_of_measurement" to "Mbit/s"),
            ),
        )

        val snap = NetworkDiscovery.discover(entities)

        // 12.5 MB/s = 100.0 Mbps download; 4500 kbit/s = 4.5 Mbps upload
        assertTrue(snap.throughput.isLiveRate)
        assertEquals(100.0, snap.throughput.downloadMbps!!, 0.05)
        assertEquals(4.5, snap.throughput.uploadMbps!!, 0.05)
        assertEquals("sensor.udm_pro_wan_download_rate", snap.throughput.downloadEntityId)
        assertEquals("sensor.udm_pro_wan_upload_rate", snap.throughput.uploadEntityId)
        assertEquals(940.0, snap.throughput.speedtestDownMbps!!, 0.05)
        assertEquals(48.0, snap.throughput.speedtestUpMbps!!, 0.05)

        // Gateway node picks up 10 Gbps link speed & live throughput
        val gw = snap.nodes.first { it.slug == "udm_pro" }
        assertEquals(10000, gw.maxLinkSpeedMbps)
        assertEquals(100.0, gw.rxMbps!!, 0.05)

        // Client picks up live RX/TX + 1 Gbps link speed and ranks in topTalkers
        val box = snap.clients.first { it.entityId == "device_tracker.media_box" }
        assertEquals(64.2, box.rxMbps!!, 0.05)
        assertEquals(2.1, box.txMbps!!, 0.05)
        assertEquals(1000, box.linkSpeedMbps)
        assertEquals(listOf("device_tracker.media_box"), snap.topTalkers.map { it.entityId })

        // Unit formatting & history parsing
        assertEquals("1.42" to "Gbps", formatThroughput(1420.0))
        assertEquals("14.6" to "Mbps", formatThroughput(14.6))
        assertEquals("500" to "kbps", formatThroughput(0.5))
        assertEquals("10 Gbps", formatLinkSpeed(10000))

        val hist = parseThroughputHistory(
            downRaw = listOf(
                JsonObject(mapOf("s" to JsonPrimitive("10"), "lu" to JsonPrimitive(1000.0))),
                JsonObject(mapOf("s" to JsonPrimitive("20"), "lu" to JsonPrimitive(1060.0))),
            ),
            upRaw = listOf(
                JsonObject(mapOf("s" to JsonPrimitive("2"), "lu" to JsonPrimitive(1000.0))),
                JsonObject(mapOf("s" to JsonPrimitive("4"), "lu" to JsonPrimitive(1060.0))),
            ),
            downUnit = "MB/s",
            upUnit = "Mbit/s",
            maxPoints = 10,
        )
        assertEquals(10, hist.size)
        assertEquals(80.0, hist.first().downloadMbps, 0.05) // 10 MB/s = 80 Mbps
        assertEquals(160.0, hist.last().downloadMbps, 0.05) // 20 MB/s = 160 Mbps
        assertEquals(4.0, hist.last().uploadMbps, 0.05)
    }
}
