package com.houseconsole.core.ha

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreAttentionDismissalSyncTest {

    @Test
    fun entityBackedDismissalHidesSameCycleAndReappearsOnNewCycle() {
        val dismissals = mapOf(
            "appliance_done:washer" to CoreAttentionDismissalSync.AttentionDismissalEntry(
                id = "appliance_done:washer",
                dismissedAtMs = 1_000_500L,
                dismissedBy = "Alex",
                entityChangedMs = 1_000_000L,
            ),
        )
        // Same cycle (exact match and within 2s clock skew)
        assertTrue(
            CoreAttentionDismissalSync.isDismissed(
                id = "appliance_done:washer",
                occurredAtMs = 1_000_000L,
                stickyUntilResolved = false,
                localDismissedIds = emptySet(),
                householdDismissals = dismissals,
                nowMs = 1_010_000L,
            ),
        )
        assertTrue(
            CoreAttentionDismissalSync.isDismissed(
                id = "appliance_done:washer",
                occurredAtMs = 1_001_500L,
                stickyUntilResolved = false,
                localDismissedIds = emptySet(),
                householdDismissals = dismissals,
                nowMs = 1_010_000L,
            ),
        )
        // New wash cycle after dismissal reappears automatically
        assertFalse(
            CoreAttentionDismissalSync.isDismissed(
                id = "appliance_done:washer",
                occurredAtMs = 1_005_000L,
                stickyUntilResolved = false,
                localDismissedIds = emptySet(),
                householdDismissals = dismissals,
                nowMs = 1_010_000L,
            ),
        )
    }

    @Test
    fun nonEntityTtlStickyImmunityAndLocalOnlyWanNoticeWork() {
        val now = 100_000_000L
        val dismissals = mapOf(
            "weather:rain" to CoreAttentionDismissalSync.AttentionDismissalEntry(
                id = "weather:rain",
                dismissedAtMs = now - 6 * 3_600_000L,
            ),
            "car_rem:0_EV:SERVICE" to CoreAttentionDismissalSync.AttentionDismissalEntry(
                id = "car_rem:0_EV:SERVICE",
                dismissedAtMs = now - 18 * 3_600_000L,
            ),
            "alarm:alarm_control_panel.home" to CoreAttentionDismissalSync.AttentionDismissalEntry(
                id = "alarm:alarm_control_panel.home",
                dismissedAtMs = now - 1_000L,
            ),
            "wan:offline" to CoreAttentionDismissalSync.AttentionDismissalEntry(
                id = "wan:offline",
                dismissedAtMs = now - 1_000L,
            ),
        )
        assertTrue(CoreAttentionDismissalSync.isDismissed("weather:rain", 0L, false, emptySet(), dismissals, now))
        assertFalse(CoreAttentionDismissalSync.isDismissed("weather:rain", 0L, false, emptySet(), dismissals, now + 7 * 3_600_000L))
        assertTrue(CoreAttentionDismissalSync.isDismissed("car_rem:0_EV:SERVICE", 0L, false, emptySet(), dismissals, now))
        assertFalse(CoreAttentionDismissalSync.isDismissed("car_rem:0_EV:SERVICE", 0L, false, emptySet(), dismissals, now + 7 * 3_600_000L))
        // Sticky alerts ignore both local and household dismissals
        assertFalse(CoreAttentionDismissalSync.isDismissed("alarm:alarm_control_panel.home", 0L, true, setOf("alarm:alarm_control_panel.home"), dismissals, now))
        // wan:offline is device-local only
        assertFalse(CoreAttentionDismissalSync.isHouseholdSyncable("wan:offline"))
        assertFalse(CoreAttentionDismissalSync.isDismissed("wan:offline", 0L, false, emptySet(), dismissals, now))
        assertTrue(CoreAttentionDismissalSync.isDismissed("wan:offline", 0L, false, setOf("wan:offline"), dismissals, now))
    }

    @Test
    fun protocolParsesStateSnapshotAndAppliesAttentionDismissalDelta() {
        val snapJson = Json.parseToJsonElement(
            """
            {
              "version": 4,
              "updated_at_ms": 5000,
              "attention_dismissals": {
                "appliance_done:washer": {
                  "id": "appliance_done:washer",
                  "dismissed_at_ms": 5000,
                  "dismissed_by": "Sam",
                  "entity_changed_ms": 4000
                }
              }
            }
            """.trimIndent(),
        ).jsonObject
        val snap = HouseControlProtocol.parseStateSnapshot(snapJson)
        assertEquals(4000L, snap.attentionDismissals["appliance_done:washer"]?.entityChangedMs)
        assertEquals("Sam", snap.attentionDismissals["appliance_done:washer"]?.dismissedBy)

        val deltaJson = Json.parseToJsonElement(
            """
            {
              "version": 5,
              "updated_at_ms": 6000,
              "changed": ["attention_dismissals"],
              "attention_dismissals": {
                "appliance_done:dishwasher": {
                  "id": "appliance_done:dishwasher",
                  "dismissed_at_ms": 6000,
                  "dismissed_by": "Alex",
                  "entity_changed_ms": 5500
                }
              }
            }
            """.trimIndent(),
        ).jsonObject
        val delta = HouseControlProtocol.parseDeltaEvent(deltaJson)
        assertTrue("attention_dismissals" in delta.changed)
        val merged = HouseControlProtocol.applyDelta(snap, delta)
        assertEquals(5L, merged.version)
        assertFalse("appliance_done:washer" in merged.attentionDismissals)
        assertEquals("Alex", merged.attentionDismissals["appliance_done:dishwasher"]?.dismissedBy)

        val payload = CoreAttentionDismissalSync.dismissAttentionPayload("appliance_done:washer", "Alex", 4000L)
        assertEquals("\"appliance_done:washer\"", payload["attention_id"].toString())
        assertEquals("4000", payload["entity_changed_ms"].toString())
    }
}
