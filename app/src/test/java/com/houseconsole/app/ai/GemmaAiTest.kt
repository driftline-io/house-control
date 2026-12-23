package com.houseconsole.app.ai

import com.houseconsole.app.core.AppConfig
import com.houseconsole.app.core.EvConfig
import com.houseconsole.app.ha.Area
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GemmaAiTest {

    private fun ent(id: String, name: String, state: String, deviceClass: String? = null) = Entity(
        id = id,
        state = state,
        attrs = buildJsonObject {
            put("friendly_name", JsonPrimitive(name))
            if (deviceClass != null) put("device_class", JsonPrimitive(deviceClass))
        },
        lastChanged = 1_700_000_000.0,
    )

    @Test
    fun flowPromptExcludesEvEntitiesAndParsesValidGemmaJson() {
        val entities = mapOf(
            "binary_sensor.front_door" to ent("binary_sensor.front_door", "Front Door", "off", "door"),
            "binary_sensor.ev_front_door" to ent("binary_sensor.ev_front_door", "Car Front Door", "off", "door"),
            "light.porch" to ent("light.porch", "Porch Light", "off"),
        )
        val cfg = AppConfig(entities = com.houseconsole.app.core.EntityConfig(evs = listOf(EvConfig(name = "Car", prefix = "ev_"))))
        val prompt = GemmaPrompts.buildFlowPrompt("Notify me when front door opens if nobody is home", entities, listOf(Area("entry", "Entry", null, null, 0)), cfg)
        assertTrue("House door must be included", "binary_sensor.front_door" in prompt)
        assertFalse("EV door must be excluded from flow prompt", "binary_sensor.ev_front_door" in prompt)

        val gemmaOutput = """
            ```json
            {
              "name": "Front door away alert",
              "triggerKind": "entity_state",
              "triggerEntityId": "binary_sensor.front_door",
              "triggerValue": "on",
              "conditionKind": "everyone_away",
              "actionKind": "notify",
              "actionValue": "Front door opened while away"
            }
            ```
        """.trimIndent()

        val flow = GemmaPrompts.parseFlowJson(gemmaOutput, "Notify me when front door opens", entities, emptyList())
        assertNotNull(flow)
        assertEquals("entity_state", flow!!.triggerKind)
        assertEquals("binary_sensor.front_door", flow.triggerEntityId)
        assertEquals("everyone_away", flow.conditionKind)
        assertEquals("notify", flow.actionKind)
        assertEquals("Front door opened while away", flow.actionValue)
    }

    @Test
    fun flowParserRejectsHallucinatedEntityIds() {
        val entities = mapOf("light.living" to ent("light.living", "Living Light", "off"))
        val badOutput = """
            {
              "name": "Fake trigger",
              "triggerKind": "entity_state",
              "triggerEntityId": "binary_sensor.nonexistent_door",
              "conditionKind": "none",
              "actionKind": "notify",
              "actionValue": "Alert"
            }
        """.trimIndent()
        assertNull(GemmaPrompts.parseFlowJson(badOutput, "Fake", entities, emptyList()))
    }

    @Test
    fun houseQueryParserAllowsSafeActionsAndBlocksUnlockOrHallucinatedEntities() {
        val entities = mapOf(
            "light.living" to ent("light.living", "Living Light", "on"),
            "cover.study_blind" to ent("cover.study_blind", "Study Blind", "open"),
            "lock.front_door" to ent("lock.front_door", "Front Door Lock", "locked"),
        )
        val raw = """
            {
              "answer": "Living Light is on and Study Blind is open. I can dim the light and lower the blind.",
              "actions": [
                { "label": "Dim Living Light to 30%", "domain": "light", "service": "turn_on", "entityId": "light.living", "brightnessPct": 30 },
                { "label": "Lower Study Blind", "domain": "cover", "service": "set_cover_position", "entityId": "cover.study_blind", "position": 25 },
                { "label": "Unlock Front Door", "domain": "lock", "service": "unlock", "entityId": "lock.front_door" },
                { "label": "Lock Front Door", "domain": "lock", "service": "lock", "entityId": "lock.front_door" },
                { "label": "Hallucinated switch", "domain": "switch", "service": "turn_off", "entityId": "switch.does_not_exist" }
              ]
            }
        """.trimIndent()

        val parsed = GemmaPrompts.parseHouseQueryJson(raw, entities)
        assertTrue(parsed.answer.contains("Living Light"))
        // Unlock and hallucinated entity must be filtered out; safe turn_on, set_cover_position, and lock remain
        assertEquals(3, parsed.actions.size)
        assertEquals(listOf("light.living", "cover.study_blind", "lock.front_door"), parsed.actions.map { it.call.entityId })
        assertTrue(parsed.actions.none { it.call.service == "unlock" })
    }

    @Test
    fun modelCatalogProvidesUngatedGemma4MultimodalUrls() {
        assertTrue(GemmaModelCatalog.MODELS.size >= 2)
        GemmaModelCatalog.MODELS.forEach { m ->
            assertTrue(m.downloadUrl.startsWith("https://huggingface.co/litert-community/"))
            assertTrue(m.fileName.endsWith(".litertlm"))
            assertTrue(m.supportsVision)
        }
        assertFalse(GemmaSettings().enabled)
    }
}
