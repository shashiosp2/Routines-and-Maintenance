package com.example.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.DateUtils
import com.example.data.RoutineMarkdownCodec
import com.example.data.VaultFileKind
import com.example.data.VaultReadResult
import com.example.data.VaultSettings
import com.example.data.VaultWriteResult
import com.example.ui.RoutinaryContainer
import com.example.ui.RoutineFinishedEvent
import com.example.ui.RoutinePauseSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class RoutineTimerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var container: RoutinaryContainer
    private lateinit var notificationManager: NotificationManager

    private var tickerJob: Job? = null
    private var currentRoutineName: String = ""
    private var currentTaskName: String = ""
    private var currentTaskIndex: Int = 0
    private var currentTotalTasks: Int = 1
    private var currentDurationSeconds: Int = 60
    private var currentStartTimeEpochMs: Long = 0L
    private var isRunning: Boolean = false
    private var pausedElapsedSeconds: Int = 0
    private var currentStepKey: String = ""
    private var lastAlertedOvertimeMinute: Int = -1
    private var cachedSettings: VaultSettings = VaultSettings()

    override fun onCreate() {
        super.onCreate()
        container = RoutinaryContainer.getInstance(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureNotificationChannel()
        serviceScope.launch {
            container.settingsRepository.settingsFlow.collect { settings ->
                cachedSettings = settings
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SYNC -> handleSyncIntent(intent)
            ACTION_PAUSE_RESUME -> handlePauseResumeAction()
            ACTION_COMPLETE_STEP -> handleCompleteStepAction()
            ACTION_STOP -> handleStopAction()
            else -> stopSelfCleanly()
        }
        return START_NOT_STICKY
    }

    private fun handleSyncIntent(intent: Intent) {
        val routineName = intent.getStringExtra(EXTRA_ROUTINE_NAME).orEmpty()
        val taskName = intent.getStringExtra(EXTRA_TASK_NAME).orEmpty()
        if (routineName.isBlank() || taskName.isBlank()) {
            stopSelfCleanly()
            return
        }

        val taskIndex = intent.getIntExtra(EXTRA_TASK_INDEX, 0)
        val totalTasks = intent.getIntExtra(EXTRA_TOTAL_TASKS, 1).coerceAtLeast(1)
        val durationSec = intent.getIntExtra(EXTRA_DURATION_SECONDS, 60).coerceAtLeast(1)
        val startTimeMs = intent.getLongExtra(EXTRA_START_TIME_MS, System.currentTimeMillis())
        val running = intent.getBooleanExtra(EXTRA_IS_RUNNING, true)
        val pausedElapsed = intent.getIntExtra(EXTRA_PAUSED_ELAPSED_SECONDS, 0).coerceAtLeast(0)
        val triggerIfAlreadyOvertime = intent.getBooleanExtra(EXTRA_TRIGGER_IF_ALREADY_OVERTIME, false)

        val newStepKey = "$routineName::$taskIndex::$taskName"
        val isNewStep = newStepKey != currentStepKey

        currentRoutineName = routineName
        currentTaskName = taskName
        currentTaskIndex = taskIndex
        currentTotalTasks = totalTasks
        currentDurationSeconds = durationSec
        currentStartTimeEpochMs = startTimeMs
        isRunning = running
        pausedElapsedSeconds = pausedElapsed
        currentStepKey = newStepKey

        if (isNewStep) {
            val initialElapsed = computeElapsedSeconds()
            lastAlertedOvertimeMinute = if (!triggerIfAlreadyOvertime && initialElapsed > durationSec) {
                (initialElapsed - durationSec) / 60
            } else {
                -1
            }
        }

        val notification = buildNotification()
        startAsForeground(notification)

        if (isRunning) {
            startTicker()
        } else {
            stopTicker()
        }
    }

    private fun handlePauseResumeAction() {
        if (currentRoutineName.isBlank() || currentTaskName.isBlank()) {
            stopSelfCleanly()
            return
        }

        if (isRunning) {
            pausedElapsedSeconds = computeElapsedSeconds()
            isRunning = false
            stopTicker()
            container.setPausedSession(
                RoutinePauseSnapshot(
                    routineName = currentRoutineName,
                    taskName = currentTaskName,
                    taskIndex = currentTaskIndex,
                    pausedElapsedSeconds = pausedElapsedSeconds
                )
            )
            updateNotificationOnly()
        } else {
            val adjustedStart = System.currentTimeMillis() - (pausedElapsedSeconds * 1000L)
            currentStartTimeEpochMs = adjustedStart
            isRunning = true
            container.setPausedSession(null)
            serviceScope.launch {
                val settings = container.settingsRepository.settingsFlow.first()
                cachedSettings = settings
                val readRes = container.vaultFileStore.readMarkdown(VaultFileKind.ROUTINES, settings)
                if (readRes is VaultReadResult.Success) {
                    val updated = RoutineMarkdownCodec.updateTaskStartTime(
                        markdown = readRes.content,
                        routineName = currentRoutineName,
                        taskName = currentTaskName,
                        timestampMs = adjustedStart
                    )
                    container.vaultFileStore.writeMarkdown(VaultFileKind.ROUTINES, settings, updated)
                }
            }
            updateNotificationOnly()
            startTicker()
        }
    }

    private fun handleCompleteStepAction() {
        if (currentRoutineName.isBlank()) {
            stopSelfCleanly()
            return
        }
        val activeName = currentRoutineName
        val activeIndex = currentTaskIndex
        stopTicker()
        container.setPausedSession(null)

        serviceScope.launch {
            val settings = container.settingsRepository.settingsFlow.first()
            cachedSettings = settings
            val readRes = container.vaultFileStore.readMarkdown(VaultFileKind.ROUTINES, settings)
            if (readRes !is VaultReadResult.Success) {
                stopSelfCleanly()
                return@launch
            }

            val routine = RoutineMarkdownCodec.parseRoutines(readRes.content, filterByWeekday = true)
                .find { it.name == activeName }
                ?: RoutineMarkdownCodec.parseRoutines(readRes.content, filterByWeekday = false)
                    .find { it.name == activeName }

            if (routine == null) {
                stopSelfCleanly()
                return@launch
            }

            val nextIndex = activeIndex + 1
            if (nextIndex < routine.tasks.size) {
                val nextTask = routine.tasks[nextIndex]
                val now = System.currentTimeMillis()
                val updated = RoutineMarkdownCodec.updateTaskStartTime(
                    markdown = readRes.content,
                    routineName = routine.name,
                    taskName = nextTask.name,
                    timestampMs = now
                )
                val writeRes = container.vaultFileStore.writeMarkdown(VaultFileKind.ROUTINES, settings, updated)
                if (writeRes is VaultWriteResult.Success) {
                    currentRoutineName = routine.name
                    currentTaskName = nextTask.name
                    currentTaskIndex = nextIndex
                    currentTotalTasks = routine.tasks.size
                    currentDurationSeconds = nextTask.durationSeconds
                    currentStartTimeEpochMs = now
                    pausedElapsedSeconds = 0
                    isRunning = true
                    currentStepKey = "${routine.name}::$nextIndex::${nextTask.name}"
                    lastAlertedOvertimeMinute = -1
                    updateNotificationOnly()
                    startTicker()
                }
            } else {
                val resetMd = RoutineMarkdownCodec.resetRoutineTimestamps(readRes.content, routine.name)
                container.vaultFileStore.writeMarkdown(VaultFileKind.ROUTINES, settings, resetMd)
                container.emitRoutineFinished(
                    RoutineFinishedEvent(
                        routineName = routine.name,
                        taskCount = routine.tasks.size,
                        totalMinutes = routine.totalMinutes
                    )
                )
                stopSelfCleanly()
            }
        }
    }

    private fun handleStopAction() {
        val activeName = currentRoutineName
        stopTicker()
        container.setPausedSession(null)

        if (activeName.isNotBlank()) {
            serviceScope.launch {
                val settings = container.settingsRepository.settingsFlow.first()
                val readRes = container.vaultFileStore.readMarkdown(VaultFileKind.ROUTINES, settings)
                if (readRes is VaultReadResult.Success) {
                    val resetMd = RoutineMarkdownCodec.resetRoutineTimestamps(readRes.content, activeName)
                    container.vaultFileStore.writeMarkdown(VaultFileKind.ROUTINES, settings, resetMd)
                }
                stopSelfCleanly()
            }
        } else {
            stopSelfCleanly()
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            while (isActive && isRunning) {
                checkOvertimeMinuteAlert()
                updateNotificationOnly()
                delay(1000L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun computeElapsedSeconds(): Int {
        return if (isRunning) {
            ((System.currentTimeMillis() - currentStartTimeEpochMs) / 1000L).toInt().coerceAtLeast(0)
        } else {
            pausedElapsedSeconds.coerceAtLeast(0)
        }
    }

    private fun checkOvertimeMinuteAlert() {
        if (!isRunning) return
        val elapsedSec = computeElapsedSeconds()
        val minuteToAlert = OvertimeAlertScheduler.nextOvertimeMinuteToAlert(
            elapsedSeconds = elapsedSec,
            durationSeconds = currentDurationSeconds,
            lastAlertedMinute = lastAlertedOvertimeMinute
        )
        if (minuteToAlert != null) {
            lastAlertedOvertimeMinute = minuteToAlert
            container.overtimeAlertPlayer.triggerOvertimeAlert(
                playSound = cachedSettings.overtimeSoundEnabled,
                vibrate = cachedSettings.overtimeVibrateEnabled
            )
        }
    }

    private fun updateNotificationOnly() {
        runCatching {
            notificationManager.notify(NOTIFICATION_ID, buildNotification())
        }
    }

    private fun startAsForeground(notification: Notification) {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
    }

    private fun stopSelfCleanly() {
        stopTicker()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val elapsedSec = computeElapsedSeconds()
        val isOvertime = elapsedSec > currentDurationSeconds
        val targetEndEpochMs = currentStartTimeEpochMs + (currentDurationSeconds * 1000L)
        val displaySeconds = if (isOvertime) {
            elapsedSec - currentDurationSeconds
        } else {
            (currentDurationSeconds - elapsedSec).coerceAtLeast(0)
        }
        val formattedTime = DateUtils.formatDurationMmSs(displaySeconds)
        val stepLabel = "Step ${currentTaskIndex + 1}/$currentTotalTasks"

        val title = when {
            !isRunning -> "PAUSED • $currentTaskName"
            isOvertime -> "OVERTIME • $currentTaskName"
            else -> currentTaskName
        }

        val text = when {
            !isRunning && isOvertime -> "+$formattedTime overtime • $currentRoutineName ($stepLabel)"
            !isRunning -> "$formattedTime remaining • $currentRoutineName ($stepLabel)"
            isOvertime -> "+$formattedTime over • $currentRoutineName ($stepLabel)"
            else -> "$formattedTime left • $currentRoutineName ($stepLabel)"
        }

        val subText = when {
            !isRunning -> "Paused"
            isOvertime -> "Count up"
            else -> "Countdown"
        }

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseResumePendingIntent = createServicePendingIntent(1, ACTION_PAUSE_RESUME)
        val completePendingIntent = createServicePendingIntent(2, ACTION_COMPLETE_STEP)
        val stopPendingIntent = createServicePendingIntent(3, ACTION_STOP)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_timer)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(subText)
            .setContentIntent(contentPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (isRunning) {
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
            builder.setChronometerCountDown(!isOvertime)
            builder.setWhen(targetEndEpochMs)
        } else {
            builder.setShowWhen(false)
            builder.setUsesChronometer(false)
        }

        if (isOvertime) {
            builder.setColor(0xFFDC2626.toInt())
            builder.setProgress(0, 0, false)
        } else {
            builder.setColor(0xFF4338CA.toInt())
            builder.setProgress(
                currentDurationSeconds,
                elapsedSec.coerceIn(0, currentDurationSeconds),
                false
            )
        }

        builder.addAction(
            0,
            getString(if (isRunning) R.string.notif_action_pause else R.string.notif_action_resume),
            pauseResumePendingIntent
        )
        builder.addAction(
            0,
            getString(R.string.notif_action_complete),
            completePendingIntent
        )
        builder.addAction(
            0,
            getString(R.string.notif_action_stop),
            stopPendingIntent
        )

        return builder.build()
    }

    private fun createServicePendingIntent(requestCode: Int, action: String): PendingIntent {
        val intent = Intent(this, RoutineTimerService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_routine_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_routine_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopTicker()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "routinary_live_timer"
        private const val NOTIFICATION_ID = 4101

        private const val ACTION_SYNC = "com.example.action.ROUTINE_TIMER_SYNC"
        private const val ACTION_PAUSE_RESUME = "com.example.action.ROUTINE_TIMER_PAUSE_RESUME"
        private const val ACTION_COMPLETE_STEP = "com.example.action.ROUTINE_TIMER_COMPLETE_STEP"
        private const val ACTION_STOP = "com.example.action.ROUTINE_TIMER_STOP"

        private const val EXTRA_ROUTINE_NAME = "extra_routine_name"
        private const val EXTRA_TASK_NAME = "extra_task_name"
        private const val EXTRA_TASK_INDEX = "extra_task_index"
        private const val EXTRA_TOTAL_TASKS = "extra_total_tasks"
        private const val EXTRA_DURATION_SECONDS = "extra_duration_seconds"
        private const val EXTRA_START_TIME_MS = "extra_start_time_ms"
        private const val EXTRA_IS_RUNNING = "extra_is_running"
        private const val EXTRA_PAUSED_ELAPSED_SECONDS = "extra_paused_elapsed_seconds"
        private const val EXTRA_TRIGGER_IF_ALREADY_OVERTIME = "extra_trigger_if_already_overtime"

        fun sync(
            context: Context,
            routineName: String,
            taskName: String,
            taskIndex: Int,
            totalTasks: Int,
            durationSeconds: Int,
            startTimeEpochMs: Long,
            isRunning: Boolean,
            pausedElapsedSeconds: Int,
            triggerIfAlreadyOvertime: Boolean
        ) {
            val intent = Intent(context, RoutineTimerService::class.java).apply {
                action = ACTION_SYNC
                putExtra(EXTRA_ROUTINE_NAME, routineName)
                putExtra(EXTRA_TASK_NAME, taskName)
                putExtra(EXTRA_TASK_INDEX, taskIndex)
                putExtra(EXTRA_TOTAL_TASKS, totalTasks)
                putExtra(EXTRA_DURATION_SECONDS, durationSeconds)
                putExtra(EXTRA_START_TIME_MS, startTimeEpochMs)
                putExtra(EXTRA_IS_RUNNING, isRunning)
                putExtra(EXTRA_PAUSED_ELAPSED_SECONDS, pausedElapsedSeconds)
                putExtra(EXTRA_TRIGGER_IF_ALREADY_OVERTIME, triggerIfAlreadyOvertime)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, RoutineTimerService::class.java)
            runCatching {
                context.stopService(intent)
            }
        }
    }
}
