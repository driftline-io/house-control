package com.houseconsole.app.core

/**
 * Pure offline synthetic household ("Oakridge Sample Home") for zero-setup trial mode.
 * Contains zero credentials, zero network calls, and never mutates real HA configuration.
 */
object SampleHomeCatalog {
    data class SampleLight(
        val id: String,
        val name: String,
        val on: Boolean,
        val brightnessPct: Int,
    )

    data class SampleRoom(
        val id: String,
        val name: String,
        val tempC: Double,
        val lights: List<SampleLight>,
        val perimeterNote: String = "All closed",
    )

    data class SampleHomeState(
        val homeName: String = "Oakridge Sample Home",
        val weatherSummary: String = "23°C · Partly cloudy",
        val solarKw: Double = 3.4,
        val homeLoadKw: Double = 1.6,
        val batteryPct: Int = 78,
        val frontDoorLocked: Boolean = true,
        val activeProfile: String = "Home",
        val rooms: List<SampleRoom> = defaultRooms(),
        val bedtimeChecked: Boolean = false,
    ) {
        val lightsOnCount: Int get() = rooms.sumOf { r -> r.lights.count { it.on } }
        val totalLightsCount: Int get() = rooms.sumOf { it.lights.size }
        val bedtimeSummary: String
            get() = buildString {
                append(if (frontDoorLocked) "Front Door locked" else "Front Door unlocked")
                append(" · ")
                append(if (lightsOnCount == 0) "All lights off" else "$lightsOnCount light(s) still on")
                append(" · Climate set to $activeProfile")
            }
    }

    fun defaultRooms(): List<SampleRoom> = listOf(
        SampleRoom(
            id = "living",
            name = "Living Room",
            tempC = 21.5,
            lights = listOf(
                SampleLight("sample.living_main", "Main Ceiling", on = true, brightnessPct = 70),
                SampleLight("sample.living_lamp", "Floor Lamp", on = true, brightnessPct = 45),
            ),
            perimeterNote = "Patio door closed",
        ),
        SampleRoom(
            id = "kitchen",
            name = "Kitchen",
            tempC = 22.0,
            lights = listOf(
                SampleLight("sample.kitchen_island", "Island Pendants", on = true, brightnessPct = 85),
                SampleLight("sample.kitchen_strip", "Under-Cabinet Strip", on = false, brightnessPct = 0),
            ),
        ),
        SampleRoom(
            id = "bedroom",
            name = "Main Bedroom",
            tempC = 20.5,
            lights = listOf(
                SampleLight("sample.bed_left", "Bedside Lamp", on = false, brightnessPct = 0),
            ),
            perimeterNote = "Window closed",
        ),
        SampleRoom(
            id = "entry",
            name = "Entry",
            tempC = 21.0,
            lights = listOf(
                SampleLight("sample.entry_porch", "Porch Light", on = true, brightnessPct = 60),
            ),
            perimeterNote = "Front Door locked",
        ),
    )

    fun toggleLight(state: SampleHomeState, lightId: String): SampleHomeState = state.copy(
        rooms = state.rooms.map { room ->
            room.copy(
                lights = room.lights.map { light ->
                    if (light.id != lightId) light
                    else {
                        val nextOn = !light.on
                        light.copy(on = nextOn, brightnessPct = if (nextOn) 70 else 0)
                    }
                },
            )
        },
        bedtimeChecked = false,
    )

    fun setLightBrightness(state: SampleHomeState, lightId: String, pct: Int): SampleHomeState {
        val clamped = pct.coerceIn(0, 100)
        return state.copy(
            rooms = state.rooms.map { room ->
                room.copy(
                    lights = room.lights.map { light ->
                        if (light.id != lightId) light
                        else light.copy(on = clamped > 0, brightnessPct = clamped)
                    },
                )
            },
            bedtimeChecked = false,
        )
    }

    fun nudgeRoomTemp(state: SampleHomeState, roomId: String, deltaC: Double): SampleHomeState = state.copy(
        rooms = state.rooms.map { room ->
            if (room.id != roomId) room
            else {
                val next = ((room.tempC + deltaC) * 2.0).toInt() / 2.0
                room.copy(tempC = next.coerceIn(16.0, 28.0))
            }
        },
        bedtimeChecked = false,
    )

    fun applyProfile(state: SampleHomeState, profile: String): SampleHomeState = when (profile) {
        "Night" -> state.copy(
            activeProfile = "Night",
            frontDoorLocked = true,
            rooms = state.rooms.map { room ->
                room.copy(
                    lights = room.lights.map { l ->
                        val keepPorch = l.id == "sample.entry_porch"
                        l.copy(on = keepPorch, brightnessPct = if (keepPorch) 25 else 0)
                    },
                )
            },
            bedtimeChecked = true,
        )
        "Eco" -> state.copy(
            activeProfile = "Eco",
            rooms = state.rooms.map { room ->
                room.copy(
                    lights = room.lights.map { l ->
                        if (l.on) l.copy(brightnessPct = l.brightnessPct.coerceAtMost(40)) else l
                    },
                )
            },
            bedtimeChecked = false,
        )
        else -> state.copy(activeProfile = "Home", bedtimeChecked = false)
    }

    fun toggleFrontDoorLock(state: SampleHomeState): SampleHomeState = state.copy(
        frontDoorLocked = !state.frontDoorLocked,
        bedtimeChecked = false,
    )

    fun runBedtimeCheck(state: SampleHomeState): SampleHomeState =
        applyProfile(state, "Night")
}
