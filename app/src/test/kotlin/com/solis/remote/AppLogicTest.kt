package com.solis.remote

import com.solis.remote.net.DiscoveredTv
import com.solis.remote.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogicTest {
    @Test fun airtelBoxesAreRecognisedByAdvertisedName() {
        assertTrue(DiscoveredTv("Airtel Xstream", "192.168.1.5", 6466).looksLikeAirtel)
        assertTrue(DiscoveredTv("XstreamIPTV1-VT", "192.168.1.5", 6466).looksLikeAirtel)
        assertFalse(DiscoveredTv("Living Room TV", "192.168.1.6", 6466).looksLikeAirtel)
    }

    @Test fun appTitlesAreReadableWithoutLookup() {
        assertEquals("Netflix · ninja", MainViewModel.appTitle("com.netflix.ninja"))
        assertEquals("YouTube · tv", MainViewModel.appTitle("com.google.android.youtube.tv"))
        assertEquals("Launcher", MainViewModel.appTitle("com.example.launcher"))
    }
}
