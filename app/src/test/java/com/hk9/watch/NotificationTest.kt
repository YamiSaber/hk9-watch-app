package com.hk9.watch

import android.service.notification.NotificationListenerService as N
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTest {
    @Test fun doNotDisturbOnlyStopsWhatThePhoneStops() {
        assertFalse(NotificationForwarder.dndBlocks(N.INTERRUPTION_FILTER_ALL, false))
        assertFalse(NotificationForwarder.dndBlocks(N.INTERRUPTION_FILTER_UNKNOWN, false))
        assertTrue(NotificationForwarder.dndBlocks(N.INTERRUPTION_FILTER_PRIORITY, false))
        assertFalse(NotificationForwarder.dndBlocks(N.INTERRUPTION_FILTER_PRIORITY, true))
        assertTrue(NotificationForwarder.dndBlocks(N.INTERRUPTION_FILTER_NONE, false))
    }

    @Test fun newIconsAreOnlyUsedOnceSwitchedOn() {
        assertEquals(Protocol.SRC_MESSAGE, Protocol.sourceFor("org.telegram.messenger"))
        assertEquals(Protocol.SRC_WHATSAPP, Protocol.sourceFor("com.whatsapp.w4b"))
        assertEquals(0x18, Protocol.sourceFor("org.telegram.messenger", setOf("TELEGRAM")))
        assertEquals(Protocol.SRC_MESSAGE, Protocol.sourceFor("com.google.android.gm", setOf("TELEGRAM")))
        assertEquals(Protocol.SRC_MESSENGER, Protocol.sourceFor("com.facebook.orca"))
        assertEquals(Protocol.SRC_FACEBOOK, Protocol.sourceFor("com.facebook.orca", swapFacebook = true))
        assertEquals(Protocol.SRC_MESSENGER, Protocol.sourceFor("com.facebook.katana", swapFacebook = true))
        assertEquals(Protocol.SRC_WHATSAPP, Protocol.sourceFor("com.whatsapp", swapFacebook = true))
    }
}
