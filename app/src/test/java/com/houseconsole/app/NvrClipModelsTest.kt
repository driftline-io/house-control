package com.houseconsole.app

import com.houseconsole.app.core.FrigateApiParser
import com.houseconsole.app.core.NvrClipRepository
import com.houseconsole.app.core.NvrEventKind
import com.houseconsole.app.core.NvrTimelineMath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NvrClipModelsTest {

    @Test
    fun timelineMathScrubAndBucketDensityCover24Hours() {
        val nowMs = 1_700_000_000_000L
        assertEquals(nowMs - NvrTimelineMath.WINDOW_MS, NvrTimelineMath.fractionToEpochMs(0f, nowMs))
        assertEquals(nowMs, NvrTimelineMath.fractionToEpochMs(1f, nowMs))
        assertEquals(nowMs - 12 * 3_600_000L, NvrTimelineMath.fractionToEpochMs(0.5f, nowMs))

        val json = """
            [
              {
                "id": "evt1",
                "camera": "front_door",
                "label": "person",
                "start_time": ${(nowMs - 3_600_000L) / 1000.0},
                "end_time": ${(nowMs - 3_570_000L) / 1000.0},
                "has_clip": true,
                "top_score": 0.91,
                "zones": ["porch"]
              }
            ]
        """.trimIndent()
        val clips = FrigateApiParser.parseEventsJson(json, "camera.front_door", "https://ha.local:8123", nowMs = nowMs)
        assertEquals(1, clips.size)
        val buckets = NvrTimelineMath.bucketDensity(clips, nowMs, buckets = 24)
        assertEquals(1, buckets.sumOf { it.count })
        val found = NvrTimelineMath.clipNearEpoch(clips, nowMs - 3_590_000L)
        assertNotNull(found)
        assertEquals("evt1", found?.id)
        assertEquals(NvrEventKind.PERSON, found?.kind)
    }

    @Test
    fun normalizeClipUrlRejectsSsrfCrossOriginFileAndUserinfoUrls() {
        val ha = "https://home.example.com:8123"
        assertEquals(
            "https://home.example.com:8123/api/frigate/notifications/abc/clip.mp4",
            FrigateApiParser.normalizeClipUrl("/api/frigate/notifications/abc/clip.mp4", ha),
        )
        assertNull(FrigateApiParser.normalizeClipUrl("file:///etc/passwd", ha))
        assertNull(FrigateApiParser.normalizeClipUrl("content://media/external/video/1", ha))
        assertNull(FrigateApiParser.normalizeClipUrl("https://evil.example.com/clip.mp4", ha))
        assertNull(FrigateApiParser.normalizeClipUrl("https://user:pass@home.example.com:8123/api/clip.mp4", ha))
        assertNull(FrigateApiParser.normalizeClipUrl("http://frigate.public.com/api/events/1/clip.mp4", ha, "http://frigate.public.com"))
        assertNotNull(FrigateApiParser.normalizeClipUrl("http://192.168.1.40:5000/api/events/1/clip.mp4", ha, "http://192.168.1.40:5000"))
    }

    @Test
    fun frigateJsonFiltersOtherCamerasAndMediaSourceCollectsBoundedItems() {
        val nowMs = 1_700_000_000_000L
        val tSec = (nowMs - 120_000L) / 1000.0
        val raw = """
            [
              {"id":"cam_front_1","camera":"front_door","label":"package","start_time":$tSec,"end_time":${tSec + 10},"has_clip":true},
              {"id":"cam_back_1","camera":"backyard","label":"car","start_time":$tSec,"end_time":${tSec + 10},"has_clip":true},
              {"id":"bad_noclip","camera":"front_door","label":"dog","start_time":$tSec,"end_time":${tSec + 10},"has_clip":false}
            ]
        """.trimIndent()
        val parsed = FrigateApiParser.parseEventsJson(raw, "camera.front_door", "https://ha.example.com", nowMs = nowMs)
        assertEquals(1, parsed.size)
        assertEquals("cam_front_1", parsed.first().id)
        assertEquals(NvrEventKind.PACKAGE, parsed.first().kind)

        val browseObj = Json.parseToJsonElement(
            """
            {
              "title": "Frigate",
              "media_content_id": "media-source://frigate",
              "can_play": false,
              "children": [
                {
                  "title": "Front Door · Person",
                  "media_content_id": "media-source://frigate/clips/front_door/person_1.mp4",
                  "media_content_type": "video/mp4",
                  "can_play": true,
                  "thumbnail": "/api/frigate/notifications/1/thumbnail.jpg"
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val collected = mutableListOf<Triple<String, String, String?>>()
        FrigateApiParser.collectMediaSourceItems(browseObj, "front_door", "Front Door", 0, collected)
        assertEquals(1, collected.size)
        assertTrue(collected.first().first.contains("front_door"))
        NvrClipRepository.clearCaches()
        assertEquals(0, NvrClipRepository.snapshotCacheSize())

        // Exact slug matching rejects substring collisions like "door" in "back_door" and "cam1" in "cam10"
        assertTrue(com.houseconsole.core.ha.CoreFrigateParser.matchesCameraSlug("front_door", "front_door_hd"))
        assertFalse(com.houseconsole.core.ha.CoreFrigateParser.matchesCameraSlug("door", "back_door"))
        assertFalse(com.houseconsole.core.ha.CoreFrigateParser.matchesCameraSlug("cam1", "cam10"))

        // Unknown media_source timestamp returns 0 and displays clean fallback label
        assertEquals(0L, com.houseconsole.core.ha.CoreFrigateParser.extractMediaSourceEpochMs("media-source://camera/front_door/latest", "Motion"))
        assertEquals("Recorded · recent", NvrTimelineMath.formatClockTime(0L))
        val untimed = com.houseconsole.app.core.NvrEventClip(
            id = com.houseconsole.core.ha.CoreFrigateParser.stableMediaSourceClipId("media-source://camera/front_door/latest"),
            cameraEntityId = "camera.front_door",
            frigateCamera = "front_door",
            label = "Recorded Clip",
            kind = NvrEventKind.MOTION,
            startMs = 0L,
            endMs = 0L,
            clipUrl = "https://ha.example.com/media/clip.mp4",
            snapshotUrl = "",
            source = "media_source",
        )
        assertTrue(NvrTimelineMath.bucketDensity(listOf(untimed), nowMs).all { it.count == 0 })
    }
}
