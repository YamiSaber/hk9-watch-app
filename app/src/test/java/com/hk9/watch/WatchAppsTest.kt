package com.hk9.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchAppsTest {
    private fun hex(b: ByteArray) = Protocol.hex(b)

    @Test fun contactsAreSentInTheDocumentedForm() {
        assertEquals("AB 00 05 FF A5 80 01 02", hex(Protocol.contactCount(1, 2)))
        assertEquals("AB 00 06 FF A2 01 41 6C 69", hex(Protocol.contactName(1, "Ali")))
        // "+2012" -> A2 01 20 with the digits of each pair swapped: 2A 10 02, five characters long.
        assertEquals("AB 00 07 FF A3 00 05 2A 10 02", hex(Protocol.contactNumber(0, "+2012")))
        val long = Protocol.contactName(0, "محمد عبد الرحمن السيد إبراهيم")
        assertTrue(long.size <= 36); assertTrue('\uFFFD' !in String(long, 6, long.size - 6))
    }

    @Test fun numbersAreCleaned() {
        assertEquals("+201001234567", WatchContact.number("+20 100 123-4567"))
        assertEquals("01001234567", WatchContact.number("٠١٠٠١٢٣٤٥٦٧"))
        assertNull(WatchContact.number("*100#")); assertNull(WatchContact.number("abc"))
        val list = listOf(WatchContact("A\tB", "12"), WatchContact("", "+34"))
        assertEquals(listOf(WatchContact("A B", "12"), WatchContact("", "+34")), WatchContact.load(WatchContact.save(list)))
        assertEquals(emptyList<WatchContact>(), WatchContact.load(""))
    }

    @Test fun contactsNeverReachThePublicLog() {
        val lines = listOf(Protocol.contactName(0, "Ali"), Protocol.contactNumber(0, "+2012")).map { "10:00:00  TX ${hex(it)}" }
        assertEquals(emptyList<String>(), Feedback.clean(lines))
    }

    @Test fun waterPressureCameraAndVolume() {
        assertEquals("AB 00 09 FF 53 80 01 09 00 15 1E 3C", hex(Protocol.water(true, 9, 0, 21, 30, 60)))
        assertEquals("AB 00 04 FF 31 21 01", hex(Protocol.bloodPressure(true)))
        fun rx(s: String) = Protocol.parse(Protocol.parseHex(s)!!)
        assertEquals(Protocol.Report.BloodPressure(124, 76), rx("AB 00 05 FF 31 21 7C 4C"))
        assertEquals(Protocol.Report.Camera(true), rx("AB 00 04 FF 79 80 01"))
        assertEquals(Protocol.Report.Volume(50), rx("AB 00 05 FF 99 80 A0 32"))
        assertEquals(Protocol.Report.Music(2, 0x99), rx("AB 00 04 FF 99 80 02"))
    }
}
