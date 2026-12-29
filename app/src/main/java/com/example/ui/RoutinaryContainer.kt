package com.example.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.data.VaultFileStore
import com.example.data.VaultSettingsRepository
import com.example.platform.OvertimeAlertPlayer
import com.example.ui.maintenance.MaintenanceViewModel
import com.example.ui.routines.RoutineViewModel
import com.example.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

data class RoutinePauseSnapshot(
    val routineName: String,
    val taskName: String,
    val taskIndex: Int,
    val pausedElapsedSeconds: Int
)

data class RoutineFinishedEvent(
    val routineName: String,
    val taskCount: Int,
    val totalMinutes: Int
)

class RoutinaryContainer private constructor(context: Context) {
    val appContext: Context = context.applicationContext
    val settingsRepository = VaultSettingsRepository(appContext)
    val vaultFileStore = VaultFileStore(appContext)
    val overtimeAlertPlayer = OvertimeAlertPlayer(appContext)

    // Shared runtime pause state so notification actions and UI stay in sync
    private val _pausedSession = MutableStateFlow<RoutinePauseSnapshot?>(null)
    val pausedSession: StateFlow<RoutinePauseSnapshot?> = _pausedSession.asStateFlow()

    private val _routineFinishedEvents = MutableSharedFlow<RoutineFinishedEvent>(extraBufferCapacity = 4)
    val routineFinishedEvents: SharedFlow<RoutineFinishedEvent> = _routineFinishedEvents.asSharedFlow()

    fun setPausedSession(snapshot: RoutinePauseSnapshot?) {
        _pausedSession.value = snapshot
    }

    fun emitRoutineFinished(event: RoutineFinishedEvent) {
        _routineFinishedEvents.tryEmit(event)
    }

    val viewModelFactory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return when {
                modelClass.isAssignableFrom(MaintenanceViewModel::class.java) ->
                    MaintenanceViewModel(appContext, settingsRepository, vaultFileStore) as T
                modelClass.isAssignableFrom(RoutineViewModel::class.java) ->
                    RoutineViewModel(appContext, this@RoutinaryContainer) as T
                modelClass.isAssignableFrom(SettingsViewModel::class.java) ->
                    SettingsViewModel(appContext, settingsRepository, vaultFileStore) as T
                else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }

    companion object {
        @Volatile
        private var instance: RoutinaryContainer? = null

        fun getInstance(context: Context): RoutinaryContainer {
            return instance ?: synchronized(this) {
                instance ?: RoutinaryContainer(context.applicationContext).also { instance = it }
            }
        }
    }
}
