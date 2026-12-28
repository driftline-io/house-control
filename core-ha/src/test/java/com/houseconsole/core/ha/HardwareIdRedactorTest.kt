package com.houseconsole.core.ha

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HardwareIdRedactorTest {

    @Test
    fun redactsMacIpAndCoordinatesOnlyWhenEnabled() {
        assertEquals("aa:bb:cc:dd:ee:ff", HardwareIdRedactor.maskMac("aa:bb:cc:dd:ee:ff", redact = false))
        assertEquals("aa:bb:••:••:••:ff", HardwareIdRedactor.maskMac("aa:bb:cc:dd:ee:ff", redact = true))
        assertEquals("11-22-••-••-••-66", HardwareIdRedactor.maskMac("11-22-33-44-55-66", redact = true))

        assertEquals("192.168.1.42", HardwareIdRedactor.maskIp("192.168.1.42", redact = false))
        assertEquals("192.168.•••.•••", HardwareIdRedactor.maskIp("192.168.1.42", redact = true))
        assertEquals("fe80::••••", HardwareIdRedactor.maskIp("fe80::1ff:fe23:4567:890a", redact = true))

        assertEquals("-33.8688, 151.2093", HardwareIdRedactor.maskCoords(-33.8688, 151.2093, redact = false))
        assertEquals("Location hidden", HardwareIdRedactor.maskCoords(-33.8688, 151.2093, redact = true))
        assertNull(HardwareIdRedactor.maskCoords(null, 151.0, redact = true))
    }
}
