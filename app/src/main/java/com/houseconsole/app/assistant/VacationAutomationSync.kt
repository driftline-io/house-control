package com.houseconsole.app.assistant

import com.houseconsole.app.core.EntityResolver
import com.houseconsole.app.core.VacationConfig
import com.houseconsole.app.ha.Entity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * Compiles a day's learned [VacationSimulator.SchedulePreview] into a single self-contained native
 * Home Assistant automation (`automation.house_console_vacation_lights`).
 */
object VacationAutomationSync {
    const val AUTOMATION_ID = "house_console_vacation_lights"
    const val AUTOMATION_ENTITY_ID = "automation.house_console_vacation_lights"
    const val ALIAS = "House Console: Vacation Lights Replay"

    data class SyncPlan(
        val targetDateIso: String,
        val signature: String,
        val payload: JsonObject,
        val activeNowTurnOnIds: List<String>,
        val scheduledLightIds: List<String>,
        val summary: String,
    )

    fun targetScheduleDate(cfg: VacationConfig, now: ZonedDateTime): LocalDate {
        val untilH = cfg.activeUntilHour.coerceIn(1, 24)
        return if (now.hour >= untilH) now.toLocalDate().plusDays(1) else now.toLocalDate()
    }

    internal fun formatHms(minuteOfDay: Int): String {
        val clamped = minuteOfDay.coerceIn(0, 1439)
        return "%02d:%02d:00".format(Locale.US, clamped / 60, clamped % 60)
    }

    internal fun triggerIdForMinute(minuteOfDay: Int): String {
        val clamped = minuteOfDay.coerceIn(0, 1439)
        return "slot_%02d%02d".format(Locale.US, clamped / 60, clamped % 60)
    }

    private fun jsonStringList(values: Collection<String>): JsonArray =
        JsonArray(values.map { JsonPrimitive(it) })

    private fun awayCondition(): JsonObject = buildJsonObject {
        put("condition", "numeric_state")
        put("entity_id", "zone.home")
        put("below", 1)
    }

    private fun vacationModeCondition(vacEntity: Entity?): JsonObject? {
        if (vacEntity == null) return null
        return when (vacEntity.domain) {
            "input_boolean", "switch", "binary_sensor" -> buildJsonObject {
                put("condition", "state")
                put("entity_id", vacEntity.id)
                put("state", "on")
            }
            "input_select", "select" -> {
                val activeState = vacEntity.state.trim().takeIf { EntityResolver.isVacationModeEntityActive(vacEntity) } ?: return null
                buildJsonObject {
                    put("condition", "state")
                    put("entity_id", vacEntity.id)
                    put("state", activeState)
                }
            }
            else -> null
        }
    }

    private fun lightCallAction(service: String, entityIds: List<String>): JsonObject = buildJsonObject {
        put("action", "light.$service")
        put("target", buildJsonObject { put("entity_id", jsonStringList(entityIds)) })
    }

    fun buildSyncPlan(
        preview: VacationSimulator.SchedulePreview,
        vacationModeEntity: Entity?,
        now: ZonedDateTime,
    ): SyncPlan? {
        if (preview.entries.isEmpty()) return null

        val turnOnByMinute = linkedMapOf<Int, MutableSet<String>>()
        val turnOffByMinute = linkedMapOf<Int, MutableSet<String>>()
        val allLightIds = linkedSetOf<String>()

        for (e in preview.entries) {
            val sMin = e.startMinute.coerceIn(0, 1438)
            val eMin = e.endMinute.coerceIn(sMin + 1, 1439)
            turnOnByMinute.getOrPut(sMin) { linkedSetOf() }.add(e.entityId)
            turnOffByMinute.getOrPut(eMin) { linkedSetOf() }.add(e.entityId)
            allLightIds += e.entityId
        }

        val windowEndMinute = (preview.untilHour * 60).coerceIn(1, 1439)
        val allMinutes = (turnOnByMinute.keys + turnOffByMinute.keys)
            .filterNot { it == windowEndMinute && turnOnByMinute[it].isNullOrEmpty() }
            .toSortedSet()
        val sortedAllLights = allLightIds.sorted()

        val triggers = mutableListOf<JsonObject>()
        for (m in allMinutes) {
            triggers += buildJsonObject {
                put("trigger", "time")
                put("at", formatHms(m))
                put("id", triggerIdForMinute(m))
            }
        }
        triggers += buildJsonObject {
            put("trigger", "time")
            put("at", formatHms(windowEndMinute))
            put("id", "window_end")
        }

        val toggleableVac = vacationModeEntity?.takeIf { it.domain in setOf("input_boolean", "switch") }
        if (toggleableVac != null) {
            triggers += buildJsonObject {
                put("trigger", "state")
                put("entity_id", toggleableVac.id)
                put("to", "off")
                put("id", "vacation_off")
            }
            triggers += buildJsonObject {
                put("trigger", "numeric_state")
                put("entity_id", "zone.home")
                put("above", 0)
                put("id", "returned_home")
            }
        }

        val vacCond = vacationModeCondition(vacationModeEntity)
        val choices = mutableListOf<JsonObject>()

        for (m in allMinutes) {
            val onIds = turnOnByMinute[m].orEmpty().sorted()
            val offIds = turnOffByMinute[m].orEmpty().filterNot { it in onIds }.sorted()
            if (onIds.isEmpty() && offIds.isEmpty()) continue

            val conds = buildList<JsonObject> {
                add(buildJsonObject { put("condition", "trigger"); put("id", triggerIdForMinute(m)) })
                add(awayCondition())
                if (vacCond != null && onIds.isNotEmpty()) add(vacCond)
            }
            val seq = buildList<JsonObject> {
                if (onIds.isNotEmpty()) add(lightCallAction("turn_on", onIds))
                if (offIds.isNotEmpty()) add(lightCallAction("turn_off", offIds))
            }
            choices += buildJsonObject {
                put("conditions", JsonArray(conds))
                put("sequence", JsonArray(seq))
            }
        }

        choices += buildJsonObject {
            put("conditions", JsonArray(listOf(
                buildJsonObject { put("condition", "trigger"); put("id", "window_end") },
                awayCondition(),
            )))
            put("sequence", JsonArray(listOf(lightCallAction("turn_off", sortedAllLights))))
        }

        if (toggleableVac != null) {
            choices += buildJsonObject {
                put("conditions", JsonArray(listOf(
                    buildJsonObject { put("condition", "trigger"); put("id", "vacation_off") },
                    awayCondition(),
                )))
                put("sequence", JsonArray(listOf(lightCallAction("turn_off", sortedAllLights))))
            }
            choices += buildJsonObject {
                put("conditions", JsonArray(listOf(
                    buildJsonObject { put("condition", "trigger"); put("id", "returned_home") },
                    buildJsonObject {
                        put("condition", "state")
                        put("entity_id", toggleableVac.id)
                        put("state", "on")
                    },
                )))
                put("sequence", JsonArray(listOf(
                    buildJsonObject {
                        put("action", "${toggleableVac.domain}.turn_off")
                        put("target", buildJsonObject { put("entity_id", toggleableVac.id) })
                    },
                )))
            }
        }

        val targetDate = runCatching { LocalDate.parse(preview.dateIso) }.getOrNull()
        val dowLabel = targetDate?.dayOfWeek?.getDisplayName(TextStyle.SHORT, Locale.US) ?: ""
        val windowStr = "${formatMinute(preview.fromHour * 60)}–${formatMinute(preview.untilHour * 60)}"
        val summary = buildString {
            append(preview.dateIso)
            if (dowLabel.isNotEmpty()) append(" ($dowLabel)")
            append(" · ${sortedAllLights.size} light${if (sortedAllLights.size == 1) "" else "s"} ($windowStr)")
            if (preview.basisSummary.isNotBlank()) append(" · ${preview.basisSummary}")
        }
        val description = "Synced by House Console for $summary. Runs natively in Home Assistant and repeats daily if House Brain is offline."

        val payload = buildJsonObject {
            put("alias", ALIAS)
            put("description", description)
            put("triggers", JsonArray(triggers))
            put("conditions", JsonArray(emptyList()))
            put("actions", JsonArray(listOf(buildJsonObject { put("choose", JsonArray(choices)) })))
            put("mode", "parallel")
            put("max", 10)
        }

        val nowMinute = now.hour * 60 + now.minute
        val activeNowIds = if (now.toLocalDate().toString() == preview.dateIso && now.hour in preview.fromHour until preview.untilHour) {
            preview.entries
                .filter { nowMinute in it.startMinute until it.endMinute }
                .map { it.entityId }
                .distinct()
                .sorted()
        } else {
            emptyList()
        }

        val sigParts = buildList {
            add(preview.dateIso)
            add("${preview.fromHour}-${preview.untilHour}")
            add(vacationModeEntity?.id.orEmpty())
            preview.entries.forEach { add("${it.entityId}@${it.startMinute}-${it.endMinute}") }
        }
        val signature = sigParts.joinToString("|")

        return SyncPlan(
            targetDateIso = preview.dateIso,
            signature = signature,
            payload = payload,
            activeNowTurnOnIds = activeNowIds,
            scheduledLightIds = sortedAllLights,
            summary = summary,
        )
    }
}
