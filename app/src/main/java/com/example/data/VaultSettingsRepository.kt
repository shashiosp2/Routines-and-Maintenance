package com.example.data

import android.content.Context
import android.os.Environment
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(name = "routinary_vault_prefs")

enum class StorageMode {
    INTERNAL_SAMPLE,
    EXTERNAL_VAULT
}

enum class ThemePreference {
    SYSTEM,
    LIGHT,
    DARK
}

data class VaultSettings(
    val storageMode: StorageMode = StorageMode.INTERNAL_SAMPLE,
    val vaultRootPath: String = "${Environment.getExternalStorageDirectory().absolutePath}/Documents/Obsidian",
    val maintenanceFilePath: String = "maintenance-tasks-01.md",
    val historyFilePath: String = "maintenance-tasks-01.history.md",
    val routinesFilePath: String = "routines.md",
    val maintenanceUri: String? = null,
    val historyUri: String? = null,
    val routinesUri: String? = null,
    val overtimeSoundEnabled: Boolean = true,
    val overtimeVibrateEnabled: Boolean = true,
    val themePreference: ThemePreference = ThemePreference.SYSTEM,
    val promptedVersionCode: Int = 0,
    val morningReminderEnabled: Boolean = true,
    val morningReminderHour: Int = 6,
    val morningReminderMinute: Int = 0,
    val nightReminderEnabled: Boolean = true,
    val nightReminderHour: Int = 21,
    val nightReminderMinute: Int = 0
)

class VaultSettingsRepository(private val context: Context) {

    private object Keys {
        val STORAGE_MODE = stringPreferencesKey("storage_mode")
        val VAULT_ROOT_PATH = stringPreferencesKey("vault_root_path")
        val MAINTENANCE_PATH = stringPreferencesKey("maintenance_file_path")
        val HISTORY_PATH = stringPreferencesKey("history_file_path")
        val ROUTINES_PATH = stringPreferencesKey("routines_file_path")
        val MAINTENANCE_URI = stringPreferencesKey("maintenance_uri")
        val HISTORY_URI = stringPreferencesKey("history_uri")
        val ROUTINES_URI = stringPreferencesKey("routines_uri")
        val OVERTIME_SOUND = booleanPreferencesKey("overtime_sound_enabled")
        val OVERTIME_VIBRATE = booleanPreferencesKey("overtime_vibrate_enabled")
        val THEME_PREFERENCE = stringPreferencesKey("theme_preference")
        val MIGRATED_VERSION_CODE = intPreferencesKey("migrated_version_code")
        val PROMPTED_VERSION_CODE = intPreferencesKey("prompted_version_code")
        val MORNING_REMINDER_ENABLED = booleanPreferencesKey("morning_reminder_enabled")
        val MORNING_REMINDER_HOUR = intPreferencesKey("morning_reminder_hour")
        val MORNING_REMINDER_MINUTE = intPreferencesKey("morning_reminder_minute")
        val NIGHT_REMINDER_ENABLED = booleanPreferencesKey("night_reminder_enabled")
        val NIGHT_REMINDER_HOUR = intPreferencesKey("night_reminder_hour")
        val NIGHT_REMINDER_MINUTE = intPreferencesKey("night_reminder_minute")
    }

    val settingsFlow: Flow<VaultSettings> = context.vaultDataStore.data.map { prefs ->
        val defaultSettings = VaultSettings()
        val mode = prefs[Keys.STORAGE_MODE]?.let {
            runCatching { StorageMode.valueOf(it) }.getOrNull()
        } ?: StorageMode.INTERNAL_SAMPLE
        val themePref = prefs[Keys.THEME_PREFERENCE]?.let {
            runCatching { ThemePreference.valueOf(it) }.getOrNull()
        } ?: ThemePreference.SYSTEM

        VaultSettings(
            storageMode = mode,
            vaultRootPath = prefs[Keys.VAULT_ROOT_PATH] ?: defaultSettings.vaultRootPath,
            maintenanceFilePath = prefs[Keys.MAINTENANCE_PATH] ?: defaultSettings.maintenanceFilePath,
            historyFilePath = prefs[Keys.HISTORY_PATH] ?: defaultSettings.historyFilePath,
            routinesFilePath = prefs[Keys.ROUTINES_PATH] ?: defaultSettings.routinesFilePath,
            maintenanceUri = prefs[Keys.MAINTENANCE_URI]?.takeIf { it.isNotBlank() },
            historyUri = prefs[Keys.HISTORY_URI]?.takeIf { it.isNotBlank() },
            routinesUri = prefs[Keys.ROUTINES_URI]?.takeIf { it.isNotBlank() },
            overtimeSoundEnabled = prefs[Keys.OVERTIME_SOUND] ?: true,
            overtimeVibrateEnabled = prefs[Keys.OVERTIME_VIBRATE] ?: true,
            themePreference = themePref,
            promptedVersionCode = prefs[Keys.PROMPTED_VERSION_CODE] ?: 0,
            morningReminderEnabled = prefs[Keys.MORNING_REMINDER_ENABLED] ?: defaultSettings.morningReminderEnabled,
            morningReminderHour = (prefs[Keys.MORNING_REMINDER_HOUR] ?: defaultSettings.morningReminderHour).coerceIn(0, 23),
            morningReminderMinute = (prefs[Keys.MORNING_REMINDER_MINUTE] ?: defaultSettings.morningReminderMinute).coerceIn(0, 59),
            nightReminderEnabled = prefs[Keys.NIGHT_REMINDER_ENABLED] ?: defaultSettings.nightReminderEnabled,
            nightReminderHour = (prefs[Keys.NIGHT_REMINDER_HOUR] ?: defaultSettings.nightReminderHour).coerceIn(0, 23),
            nightReminderMinute = (prefs[Keys.NIGHT_REMINDER_MINUTE] ?: defaultSettings.nightReminderMinute).coerceIn(0, 59)
        )
    }

    suspend fun migrateForAppUpdate(currentVersionCode: Int) {
        context.vaultDataStore.edit { prefs ->
            val migratedVersion = prefs[Keys.MIGRATED_VERSION_CODE] ?: 0
            if (migratedVersion < currentVersionCode) {
                if (migratedVersion < 2) {
                    prefs[Keys.MAINTENANCE_PATH]?.let { oldPath ->
                        if (oldPath.startsWith("notes/")) {
                            prefs[Keys.MAINTENANCE_PATH] = oldPath.removePrefix("notes/")
                        }
                    }
                    prefs[Keys.HISTORY_PATH]?.let { oldPath ->
                        if (oldPath.startsWith("notes/")) {
                            prefs[Keys.HISTORY_PATH] = oldPath.removePrefix("notes/")
                        }
                    }
                    prefs[Keys.ROUTINES_PATH]?.let { oldPath ->
                        if (oldPath.startsWith("notes/")) {
                            prefs[Keys.ROUTINES_PATH] = oldPath.removePrefix("notes/")
                        }
                    }
                    prefs.remove(Keys.MAINTENANCE_URI)
                    prefs.remove(Keys.HISTORY_URI)
                    prefs.remove(Keys.ROUTINES_URI)
                }
                prefs[Keys.MIGRATED_VERSION_CODE] = currentVersionCode
            }
        }
    }

    suspend fun updateSettings(transform: (VaultSettings) -> VaultSettings) {
        context.vaultDataStore.edit { prefs ->
            val currentMode = prefs[Keys.STORAGE_MODE]?.let {
                runCatching { StorageMode.valueOf(it) }.getOrNull()
            } ?: StorageMode.INTERNAL_SAMPLE
            val currentThemePref = prefs[Keys.THEME_PREFERENCE]?.let {
                runCatching { ThemePreference.valueOf(it) }.getOrNull()
            } ?: ThemePreference.SYSTEM
            val defaults = VaultSettings()
            val current = VaultSettings(
                storageMode = currentMode,
                vaultRootPath = prefs[Keys.VAULT_ROOT_PATH] ?: defaults.vaultRootPath,
                maintenanceFilePath = prefs[Keys.MAINTENANCE_PATH] ?: defaults.maintenanceFilePath,
                historyFilePath = prefs[Keys.HISTORY_PATH] ?: defaults.historyFilePath,
                routinesFilePath = prefs[Keys.ROUTINES_PATH] ?: defaults.routinesFilePath,
                maintenanceUri = prefs[Keys.MAINTENANCE_URI]?.takeIf { it.isNotBlank() },
                historyUri = prefs[Keys.HISTORY_URI]?.takeIf { it.isNotBlank() },
                routinesUri = prefs[Keys.ROUTINES_URI]?.takeIf { it.isNotBlank() },
                overtimeSoundEnabled = prefs[Keys.OVERTIME_SOUND] ?: true,
                overtimeVibrateEnabled = prefs[Keys.OVERTIME_VIBRATE] ?: true,
                themePreference = currentThemePref,
                promptedVersionCode = prefs[Keys.PROMPTED_VERSION_CODE] ?: 0,
                morningReminderEnabled = prefs[Keys.MORNING_REMINDER_ENABLED] ?: defaults.morningReminderEnabled,
                morningReminderHour = (prefs[Keys.MORNING_REMINDER_HOUR] ?: defaults.morningReminderHour).coerceIn(0, 23),
                morningReminderMinute = (prefs[Keys.MORNING_REMINDER_MINUTE] ?: defaults.morningReminderMinute).coerceIn(0, 59),
                nightReminderEnabled = prefs[Keys.NIGHT_REMINDER_ENABLED] ?: defaults.nightReminderEnabled,
                nightReminderHour = (prefs[Keys.NIGHT_REMINDER_HOUR] ?: defaults.nightReminderHour).coerceIn(0, 23),
                nightReminderMinute = (prefs[Keys.NIGHT_REMINDER_MINUTE] ?: defaults.nightReminderMinute).coerceIn(0, 59)
            )
            val updated = transform(current)
            prefs[Keys.STORAGE_MODE] = updated.storageMode.name
            prefs[Keys.VAULT_ROOT_PATH] = updated.vaultRootPath
            prefs[Keys.MAINTENANCE_PATH] = updated.maintenanceFilePath
            prefs[Keys.HISTORY_PATH] = updated.historyFilePath
            prefs[Keys.ROUTINES_PATH] = updated.routinesFilePath
            if (updated.maintenanceUri != null) prefs[Keys.MAINTENANCE_URI] = updated.maintenanceUri else prefs.remove(Keys.MAINTENANCE_URI)
            if (updated.historyUri != null) prefs[Keys.HISTORY_URI] = updated.historyUri else prefs.remove(Keys.HISTORY_URI)
            if (updated.routinesUri != null) prefs[Keys.ROUTINES_URI] = updated.routinesUri else prefs.remove(Keys.ROUTINES_URI)
            prefs[Keys.OVERTIME_SOUND] = updated.overtimeSoundEnabled
            prefs[Keys.OVERTIME_VIBRATE] = updated.overtimeVibrateEnabled
            prefs[Keys.THEME_PREFERENCE] = updated.themePreference.name
            prefs[Keys.PROMPTED_VERSION_CODE] = updated.promptedVersionCode
            prefs[Keys.MORNING_REMINDER_ENABLED] = updated.morningReminderEnabled
            prefs[Keys.MORNING_REMINDER_HOUR] = updated.morningReminderHour.coerceIn(0, 23)
            prefs[Keys.MORNING_REMINDER_MINUTE] = updated.morningReminderMinute.coerceIn(0, 59)
            prefs[Keys.NIGHT_REMINDER_ENABLED] = updated.nightReminderEnabled
            prefs[Keys.NIGHT_REMINDER_HOUR] = updated.nightReminderHour.coerceIn(0, 23)
            prefs[Keys.NIGHT_REMINDER_MINUTE] = updated.nightReminderMinute.coerceIn(0, 59)
        }
    }
}
