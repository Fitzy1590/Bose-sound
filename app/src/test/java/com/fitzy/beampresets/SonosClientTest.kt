package com.fitzy.beampresets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SonosClientTest {
    @Test fun knownAndUnknownFormats() {
        assertEquals("Dolby Atmos (DD+)", SonosClient.describeFormat(59))
        assertEquals("Unknown format (999)", SonosClient.describeFormat(999))
    }

    @Test fun soundbarNames() {
        assertTrue(SonosClient.isSoundbar("Living Room (Sonos beam)"))
        assertFalse(SonosClient.isSoundbar("Kitchen (Sonos One)"))
    }
}
