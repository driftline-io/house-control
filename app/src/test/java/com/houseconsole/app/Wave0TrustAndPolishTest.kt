package com.houseconsole.app

import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.houseconsole.app.core.SampleHomeCatalog
import com.houseconsole.app.core.SignOutSweeper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Wave0TrustAndPolishTest {

    @Test
    fun sweepClearsAllSecretsWhileSweepForHomeSwitchPreservesMultiHomeKeyring() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val secrets = ctx.getSharedPreferences("secrets", Context.MODE_PRIVATE)
        secrets.edit {
            clear()
            putString("home-token-primary", "tok-a")
            putString("home-token-cabin", "tok-b")
            putString("home-refresh-cabin", "ref-b")
            putString("ha-llat", "tok-b")
            putString("ha-refresh", "ref-b")
            putString("tls_cert_pins", "{\"ha:8123\":{}}")
            putString("lan_intercom_psk", "psk-123")
            putString("push_e2e_key", "push-key")
            putString("guest_wifi_pass", "secret-wifi")
            putString("ma_token", "ma-tok")
            putString("local_mcp_token", "mcp-tok")
        }
        val handover = ctx.getSharedPreferences("handover_packet", Context.MODE_PRIVATE)
        handover.edit { putString("water", "Garage wall") }
        val assistant = ctx.getSharedPreferences("assistant", Context.MODE_PRIVATE)
        assistant.edit { putString("last_query", "hi") }
        val guard = ctx.getSharedPreferences("account_guard", Context.MODE_PRIVATE)
        guard.edit { putString("active_fingerprint", "abc123") }

        SignOutSweeper.sweepForHomeSwitch(ctx, wipeWebStorage = false)

        assertEquals("tok-a", secrets.getString("home-token-primary", null))
        assertEquals("tok-b", secrets.getString("home-token-cabin", null))
        assertEquals("ref-b", secrets.getString("home-refresh-cabin", null))
        assertEquals("tok-b", secrets.getString("ha-llat", null))
        assertEquals("ref-b", secrets.getString("ha-refresh", null))
        assertEquals("{\"ha:8123\":{}}", secrets.getString("tls_cert_pins", null))
        assertEquals("psk-123", secrets.getString("lan_intercom_psk", null))
        assertEquals("push-key", secrets.getString("push_e2e_key", null))

        assertNull(secrets.getString("guest_wifi_pass", null))
        assertNull(secrets.getString("ma_token", null))
        assertNull(secrets.getString("local_mcp_token", null))
        assertNull(handover.getString("water", null))
        assertNull(assistant.getString("last_query", null))
        assertNull(guard.getString("active_fingerprint", null))

        SignOutSweeper.sweep(ctx, wipeWebStorage = false)
        assertTrue(secrets.all.isEmpty())
    }

    @Test
    fun sampleHomeBrightnessAndTemperatureSteppersClampSafely() {
        val initial = SampleHomeCatalog.SampleHomeState()
        val dimmed = SampleHomeCatalog.setLightBrightness(initial, "sample.living_main", 0)
        val livingMain = dimmed.rooms.first { it.id == "living" }.lights.first { it.id == "sample.living_main" }
        assertFalse(livingMain.on)
        assertEquals(0, livingMain.brightnessPct)

        val bright = SampleHomeCatalog.setLightBrightness(dimmed, "sample.living_main", 140)
        val livingMainBright = bright.rooms.first { it.id == "living" }.lights.first { it.id == "sample.living_main" }
        assertTrue(livingMainBright.on)
        assertEquals(100, livingMainBright.brightnessPct)

        var hot = initial
        repeat(30) { hot = SampleHomeCatalog.nudgeRoomTemp(hot, "living", 0.5) }
        assertEquals(28.0, hot.rooms.first { it.id == "living" }.tempC, 0.001)

        var cold = initial
        repeat(40) { cold = SampleHomeCatalog.nudgeRoomTemp(cold, "living", -0.5) }
        assertEquals(16.0, cold.rooms.first { it.id == "living" }.tempC, 0.001)
    }
}
