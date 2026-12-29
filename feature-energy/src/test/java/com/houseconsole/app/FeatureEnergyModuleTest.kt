package com.houseconsole.app

import com.houseconsole.app.core.VirtualPowerEngine
import com.houseconsole.app.core.VirtualPowerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureEnergyModuleTest {
    @Test
    fun virtualPowerEstimatesStandbyRollupsAndCosts() {
        val lamp = VirtualPowerProfile("light.lamp", VirtualPowerProfile.STRATEGY_LIGHT_LINEAR, standbyWatts = 0.5, minWatts = 2.0, maxWatts = 12.0, category = VirtualPowerProfile.CAT_LIGHTING, roomId = "living")
        val fan = VirtualPowerProfile("fan.bed", VirtualPowerProfile.STRATEGY_FAN_LINEAR, standbyWatts = 1.0, minWatts = 10.0, maxWatts = 50.0, category = VirtualPowerProfile.CAT_CLIMATE, roomId = "bedroom")
        val tv = VirtualPowerProfile("media_player.tv", VirtualPowerProfile.STRATEGY_MEDIA_PLAYER, standbyWatts = 2.0, minWatts = 20.0, maxWatts = 120.0, category = VirtualPowerProfile.CAT_MEDIA, roomId = "living")
        val rLamp = VirtualPowerEngine.estimateWatts(lamp, "on", levelFraction = 0.5)
        assertEquals(7.0, rLamp.watts, 0.01)
        assertFalse(rLamp.isStandby)
        val rFanOff = VirtualPowerEngine.estimateWatts(fan, "off")
        assertEquals(1.0, rFanOff.watts, 0.01)
        assertTrue(rFanOff.isStandby)
        val rTvPlay = VirtualPowerEngine.estimateWatts(tv, "playing", levelFraction = 0.5)
        assertEquals(70.0, rTvPlay.watts, 0.01)
        val rTvIdle = VirtualPowerEngine.estimateWatts(tv, "paused")
        assertEquals(20.0, rTvIdle.watts, 0.01)

        val summary = VirtualPowerEngine.summarize(listOf(rLamp, rFanOff, rTvPlay), wholeHomeWatts = 200.0, measuredSubMeterWatts = 50.0)
        assertEquals(78.0, summary.totalEstimatedWatts, 0.01)
        assertEquals(1.0, summary.standbyWatts, 0.01)
        assertEquals(72.0, summary.unaccountedWatts, 0.01)
        assertEquals(77.0, summary.byRoom["living"] ?: 0.0, 0.01)
        assertEquals("$0.72/day", VirtualPowerEngine.formatCostBadge(100.0, 0.30, "$", monthly = false))
        assertEquals("$21.60/mo", VirtualPowerEngine.formatCostBadge(100.0, 0.30, "$", monthly = true))
    }
}
