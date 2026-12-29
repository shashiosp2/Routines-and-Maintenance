package com.example.platform

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.ui.RoutinaryContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class RoutineReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appContext = context.applicationContext
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val container = RoutinaryContainer.getInstance(appContext)
                val settings = container.settingsRepository.settingsFlow.first()

                when (action) {
                    RoutineReminderKind.MORNING.action -> {
                        if (settings.morningReminderEnabled) {
                            showReminderNotification(appContext, RoutineReminderKind.MORNING)
                            RoutineReminderScheduler.syncSingle(
                                context = appContext,
                                kind = RoutineReminderKind.MORNING,
                                enabled = true,
                                hour = settings.morningReminderHour,
                                minute = settings.morningReminderMinute
                            )
                        }
                    }
                    RoutineReminderKind.NIGHT.action -> {
                        if (settings.nightReminderEnabled) {
                            showReminderNotification(appContext, RoutineReminderKind.NIGHT)
                            RoutineReminderScheduler.syncSingle(
                                context = appContext,
                                kind = RoutineReminderKind.NIGHT,
                                enabled = true,
                                hour = settings.nightReminderHour,
                                minute = settings.nightReminderMinute
                            )
                        }
                    }
                    Intent.ACTION_BOOT_COMPLETED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED -> {
                        RoutineReminderScheduler.syncAll(appContext, settings)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun showReminderNotification(context: Context, kind: RoutineReminderKind) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                REMINDER_CHANNEL_ID,
                context.getString(R.string.notif_channel_reminder_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.notif_channel_reminder_desc)
                enableVibration(true)
            }
            notificationManager.createNotificationChannel(channel)
        }

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            kind.requestCode,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val titleRes = if (kind == RoutineReminderKind.MORNING) {
            R.string.notif_morning_title
        } else {
            R.string.notif_night_title
        }
        val bodyRes = if (kind == RoutineReminderKind.MORNING) {
            R.string.notif_morning_body
        } else {
            R.string.notif_night_body
        }

        val notification = NotificationCompat.Builder(context, REMINDER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_timer)
            .setContentTitle(context.getString(titleRes))
            .setContentText(context.getString(bodyRes))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(contentPendingIntent)
            .build()

        notificationManager.notify(kind.notificationId, notification)
    }

    companion object {
        private const val REMINDER_CHANNEL_ID = "routinary_daily_reminders"
    }
}
