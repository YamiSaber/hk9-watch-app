package com.hk9.watch

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.StringWriter

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BackupTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val samples = listOf(Sample(3_000, 12, 70, 97, "210/120", true), Sample(2_000, null, 231), Sample(1_000, null, null, 71))
    private val sleep = listOf(SleepSeg(500, 2, 40), SleepSeg(900, 7, 5))

    private fun text(settings: Map<String, Any> = emptyMap()) =
        StringWriter().also { Backup.write(it, Backup.Content(99, samples, sleep, "5-9", settings)) }.toString()
    private fun refused(s: String): String = try { Backup.read(s.reader()); fail("accepted: ${s.take(40)}"); "" } catch (e: Backup.Unreadable) { e.message!! }

    @Test fun everythingComesBack() {
        val prefs = Prefs(ctx)
        prefs.stepGoal = 9500; prefs.weatherLat = 12.5f; prefs.followDnd = false; prefs.allowedApps = setOf("a.b", "c.d")
        prefs.weatherCity = "مدينة \"X\""; prefs.saveAlarm(Alarm(2, true, 391, 0x80))
        prefs.deviceAddress = "AA:BB:CC:DD:EE:FF"; prefs.lastHrSample = 77; prefs.healthConnect = true
        val exported = prefs.exportSettings()
        for (k in listOf("addr", "last_hr", "health_connect")) assertFalse(k, k in exported)
        val c = Backup.read(text(exported).reader())
        assertEquals(samples, c.samples); assertEquals(sleep, c.sleep); assertEquals("5-9", c.tableWindows)
        assertEquals(exported, c.settings)
        ctx.getSharedPreferences("hk9", 0).edit().clear().commit()
        assertEquals(exported.size, prefs.importSettings(c.settings))
        assertEquals(exported, prefs.exportSettings())
        assertEquals(391, prefs.alarm(2).minutes)
    }

    @Test fun badSettingsAreLeftOut() {
        val prefs = Prefs(ctx)
        val n = prefs.importSettings(mapOf("theme" to 99, "goal" to "lots", "addr" to "x", "nonsense" to 1, "age" to 40))
        assertEquals(1, n); assertEquals(40, prefs.age); assertEquals(8000, prefs.stepGoal); assertEquals(1, prefs.themeMode)
    }

    @Test fun damagedOrWrongFilesAreRefused() {
        val good = text()
        for (i in good.indices step 7) refused(good.take(i))
        assertTrue("damaged" in refused(good.dropLast(1)))
        assertTrue("damaged" in refused("$good{}"))
        assertTrue("isn't" in refused("time,steps\n1,2"))
        assertTrue("isn't" in refused("{}"))
        assertTrue("newer" in refused(good.replace("\"format\":1", "\"format\":2")))
    }

    @Test fun restoreOnlyAdds() {
        val mine = listOf(Sample(5_000, null, 66), Sample(2_000, null, 80))
        WatchState.ui.value = UiState(history = mine, sleep = listOf(SleepSeg(500, 2, 40)))
        assertEquals(3 to 1, WatchState.restore(samples, sleep))
        assertTrue(WatchState.ui.value.history.containsAll(mine + samples))
        assertEquals(0 to 0, WatchState.restore(samples, sleep))
    }
}
