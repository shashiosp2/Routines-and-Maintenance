package com.example.platform

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.example.data.VaultSettings
import java.util.Calendar
import java.util.Locale

enum class RoutineReminderKind(
    val action: String,
    val requestCode: Int,
    val notificationId: Int
) {
    MORNING(
        action = "com.example.action.MORNING_ROUTINE_REMINDER",
        requestCode = 5101,
        notificationId = 5201
    ),
    NIGHT(
        action = "com.example.action.NIGHT_ROUTINE_REMINDER",
        requestCode = 5102,
        notificationId = 5202
    )
}

object RoutineReminderScheduler {

    fun nextTriggerEpochMillis(
        hour: Int,
        minute: Int,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMillis) {
            cal.add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    fun formatTime12Hour(hour: Int, minute: Int): String {
        val h24 = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val suffix = if (h24 >= 12) "PM" else "AM"
        val h12 = when {
            h24 == 0 -> 12
            h24 > 12 -> h24 - 12
            else -> h24
        }
        return String.format(Locale.US, "%02d:%02d %s", h12, m, suffix)
    }

    fun syncAll(context: Context, settings: VaultSettings) {
        syncSingle(
            context = context,
            kind = RoutineReminderKind.MORNING,
            enabled = settings.morningReminderEnabled,
            hour = settings.morningReminderHour,
            minute = settings.morningReminderMinute
        )
        syncSingle(
            context = context,
            kind = RoutineReminderKind.NIGHT,
            enabled = settings.nightReminderEnabled,
            hour = settings.nightReminderHour,
            minute = settings.nightReminderMinute
        )
    }

    fun syncSingle(
        context: Context,
        kind: RoutineReminderKind,
        enabled: Boolean,
        hour: Int,
        minute: Int
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildPendingIntent(context, kind)

        if (!enabled) {
            alarmManager.cancel(pendingIntent)
            return
        }

        val triggerAtMillis = nextTriggerEpochMillis(hour, minute)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        }
    }

    private fun buildPendingIntent(context: Context, kind: RoutineReminderKind): PendingIntent {
        val intent = Intent(context, RoutineReminderReceiver::class.java).apply {
            action = kind.action
        }
        return PendingIntent.getBroadcast(
            context,
            kind.requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
