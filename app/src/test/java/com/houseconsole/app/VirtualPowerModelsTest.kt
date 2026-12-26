package com.houseconsole.app

import com.houseconsole.app.core.VirtualPowerEngine
import com.houseconsole.app.core.VirtualPowerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualPowerModelsTest {

    @Test
    fun virtualPowerEngine_estimatesDynamicStandbyRollupsMysteryLoadAndCost() {
        val light = VirtualPowerProfile(
            entityId = "light.kitchen",
            strategy = VirtualPowerProfile.STRATEGY_LIGHT_LINEAR,
            standbyWatts = 0.5,
            minWatts = 2.0,
            maxWatts = 12.0,
            category = VirtualPowerProfile.CAT_LIGHTING,
            roomId = "kitchen",
        )
        val tv = VirtualPowerProfile(
            entityId = "media_player.living_tv",
            strategy = VirtualPowerProfile.STRATEGY_MEDIA_PLAYER,
            standbyWatts = 4.0,
            minWatts = 35.0,
            maxWatts = 115.0,
            category = VirtualPowerProfile.CAT_MEDIA,
            roomId = "living",
        )

        val rLight = VirtualPowerEngine.estimateWatts(light, "on", levelFraction = 0.5)
        assertEquals(7.0, rLight.watts, 0.01)

        val rTvOff = VirtualPowerEngine.estimateWatts(tv, "standby")
        assertEquals(4.0, rTvOff.watts, 0.01)
        assertTrue(rTvOff.isStandby)

        val summary = VirtualPowerEngine.summarize(
            readings = listOf(rLight, rTvOff),
            wholeHomeWatts = 500.0,
            measuredSubMeterWatts = 100.0,
        )
        assertEquals(11.0, summary.totalEstimatedWatts, 0.01)
        assertEquals(4.0, summary.standbyWatts, 0.01)
        assertEquals(7.0, summary.byRoom["kitchen"] ?: 0.0, 0.01)
        assertEquals(389.0, summary.unaccountedWatts, 0.01)

        assertEquals("$0.72/day", VirtualPowerEngine.formatCostBadge(100.0, 0.30, "$", monthly = false))
        assertEquals("$21.60/mo", VirtualPowerEngine.formatCostBadge(100.0, 0.30, "$", monthly = true))
    }
}
