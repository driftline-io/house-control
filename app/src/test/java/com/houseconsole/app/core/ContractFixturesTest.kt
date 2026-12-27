package com.houseconsole.app.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File

class ContractFixturesTest {
    @Test
    fun sharedCoreContractsMatchAndroidImplementation() {
        val candidates = listOf(
            File("../shared-contracts/fixtures/core_contracts.json"),
            File("shared-contracts/fixtures/core_contracts.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
        assertNotNull("Expected shared-contracts/fixtures/core_contracts.json relative to ${File(".").absolutePath}", file)

        val root = Json.parseToJsonElement(file!!.readText()).jsonObject

        val fade = root["fadePresetsSeconds"]!!.jsonArray.map { it.jsonPrimitive.int }
        assertEquals(fade, LightDynamics.FADE_PRESETS_SEC)

        val units = root["unitConversion"]!!.jsonArray
        units.forEach { el ->
            val obj = el.jsonObject
            val c = obj["valueC"]!!.jsonPrimitive.double
            val wantF = obj["expectedF"]!!.jsonPrimitive.double
            assertEquals("cToF($c)", wantF, HouseUnits.cToF(c), 0.05)
        }

        val trusted = root["trustedOrigins"]!!.jsonObject
        Endpoints.setTestConfig(
            AppConfig(
                haRemoteUrl = trusted["haRemoteUrl"]!!.jsonPrimitive.content,
            ),
        )
        try {
            trusted["cases"]!!.jsonArray.forEach { el ->
                val obj = el.jsonObject
                val url = obj["url"]!!.jsonPrimitive.content
                val want = obj["trusted"]!!.jsonPrimitive.boolean
                assertEquals("trustedOrigin($url)", want, Endpoints.isTrustedCompanionOrigin(url))
            }
        } finally {
            Endpoints.setTestConfig(null)
        }

        val countdowns = root["alarmCountdown"]!!.jsonArray
        countdowns.forEach { el ->
            val obj = el.jsonObject
            assertEquals(obj["expected"]!!.jsonPrimitive.content, AlarmAndTimerPolicy.formatCountdown(obj["totalSec"]!!.jsonPrimitive.int))
        }

        val vpc = root["virtualPowerCost"]!!.jsonArray
        vpc.forEach { el ->
            val obj = el.jsonObject
            val w = obj["watts"]!!.jsonPrimitive.double
            val rate = obj["ratePerKwh"]!!.jsonPrimitive.double
            val hrs = obj["hours"]!!.jsonPrimitive.double
            val want = obj["expected"]!!.jsonPrimitive.double
            assertEquals(want, (w / 1000.0) * hrs * rate, 0.001)
        }

        val brain = root["haBrainContract"]!!.jsonObject
        val allowed = brain["allowedPromiseDomains"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
        val blocked = brain["blockedPromiseDomains"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
        assertEquals(0, allowed.intersect(blocked).size)
        assertEquals(4, brain["claimTtlHours"]!!.jsonPrimitive.int)

        val migCases = root["spaceMigration"]!!.jsonObject["cases"]!!.jsonArray
        migCases.forEach { el ->
            val obj = el.jsonObject
            val input = obj["input"]!!.jsonPrimitive.content
            val wantSpace = obj["expectedSpace"]?.let { if (it is kotlinx.serialization.json.JsonNull) null else it.jsonPrimitive.content }
            val wantSub = obj["expectedSubViews"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
            assertEquals("migrateTabKey($input)", wantSpace, com.houseconsole.core.ha.SpaceMigration.migrateTabKey(input))
            assertEquals("resolveAllowedSubViews($input)", wantSub, com.houseconsole.core.ha.SpaceMigration.resolveAllowedSubViews(listOf(input)))
        }
    }
}
