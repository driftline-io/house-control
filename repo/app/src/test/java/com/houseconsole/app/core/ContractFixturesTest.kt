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
    }
}
