package com.example

import com.example.platform.OvertimeAlertScheduler
import com.example.platform.RoutineReminderScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class RoutineOvertimeAlertTest {

    @Test
    fun `does not alert before or exactly at scheduled duration`() {
        assertNull(OvertimeAlertScheduler.nextOvertimeMinuteToAlert(0, 60, -1))
        assertNull(OvertimeAlertScheduler.nextOvertimeMinuteToAlert(59, 60, -1))
        assertNull(OvertimeAlertScheduler.nextOvertimeMinuteToAlert(60, 60, -1))
    }

    @Test
    fun `alerts once when entering overtime and once per minute counted up`() {
        val duration = 120

        // Enter overtime at +1s -> minute bucket 0 fires
        assertEquals(0, OvertimeAlertScheduler.nextOvertimeMinuteToAlert(121, duration, -1))
        // Still in first overtime minute (+2s..+59s) -> no repeat
        assertNull(OvertimeAlertScheduler.nextOvertimeMinuteToAlert(122, duration, 0))
        assertNull(OvertimeAlertScheduler.nextOvertimeMinuteToAlert(179, duration, 0))

        // 1 full minute counted up (+60s) -> minute bucket 1 fires
        assertEquals(1, OvertimeAlertScheduler.nextOvertimeMinuteToAlert(180, duration, 0))
        assertNull(OvertimeAlertScheduler.nextOvertimeMinuteToAlert(239, duration, 1))

        // Even if a tick skips 2:00 to 2:02 (+122s) -> minute bucket 2 still fires
        assertEquals(2, OvertimeAlertScheduler.nextOvertimeMinuteToAlert(242, duration, 1))
        assertNull(OvertimeAlertScheduler.nextOvertimeMinuteToAlert(243, duration, 2))
    }

    @Test
    fun `reminder scheduler picks today when future and tomorrow when past`() {
        val base = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 29, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nightMs = RoutineReminderScheduler.nextTriggerEpochMillis(21, 0, base.timeInMillis)
        val nightCal = Calendar.getInstance().apply { timeInMillis = nightMs }
        assertEquals(29, nightCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(21, nightCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, nightCal.get(Calendar.MINUTE))

        val morningMs = RoutineReminderScheduler.nextTriggerEpochMillis(6, 0, base.timeInMillis)
        val morningCal = Calendar.getInstance().apply { timeInMillis = morningMs }
        assertEquals(30, morningCal.get(Calendar.DAY_OF_MONTH))
        assertEquals(6, morningCal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, morningCal.get(Calendar.MINUTE))
        assertTrue(morningMs > base.timeInMillis)
    }

    @Test
    fun `reminder defaults are 6 AM and 9 PM and format cleanly`() {
        val defaults = com.example.data.VaultSettings(vaultRootPath = "/storage/emulated/0/Documents/Obsidian")
        assertTrue(defaults.morningReminderEnabled)
        assertEquals(6, defaults.morningReminderHour)
        assertEquals(0, defaults.morningReminderMinute)
        assertTrue(defaults.nightReminderEnabled)
        assertEquals(21, defaults.nightReminderHour)
        assertEquals(0, defaults.nightReminderMinute)

        assertEquals("12:05 AM", RoutineReminderScheduler.formatTime12Hour(0, 5))
        assertEquals("06:00 AM", RoutineReminderScheduler.formatTime12Hour(6, 0))
        assertEquals("12:00 PM", RoutineReminderScheduler.formatTime12Hour(12, 0))
        assertEquals("09:00 PM", RoutineReminderScheduler.formatTime12Hour(21, 0))
    }
}
