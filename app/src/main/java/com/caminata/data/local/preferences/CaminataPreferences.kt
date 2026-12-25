package com.caminata.data.local.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.caminata.domain.model.ThemeMode
import com.caminata.domain.model.WalkMode
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.caminataDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "caminata_prefs"
)

data class AppPreferences(
    val ttsEnabled: Boolean = true,
    val autoPauseEnabled: Boolean = true,
    val ttsVoiceName: String? = null,
    val lastWalkMode: WalkMode = WalkMode.WEIGHT_LOSS,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val pmtilesFilePath: String? = null,
    val bleHrDeviceAddress: String? = null,
    val bleHrDeviceName: String? = null
)

@Singleton
class CaminataPreferences @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val preferencesFlow: Flow<AppPreferences> = context.caminataDataStore.data.map { prefs ->
        AppPreferences(
            ttsEnabled = prefs[KEY_TTS_ENABLED] ?: true,
            autoPauseEnabled = prefs[KEY_AUTO_PAUSE_ENABLED] ?: true,
            ttsVoiceName = prefs[KEY_TTS_VOICE_NAME],
            lastWalkMode = WalkMode.fromStored(prefs[KEY_LAST_MODE]),
            themeMode = ThemeMode.fromStored(prefs[KEY_THEME_MODE]),
            pmtilesFilePath = prefs[KEY_PMTILES_PATH],
            bleHrDeviceAddress = prefs[KEY_BLE_HR_ADDRESS],
            bleHrDeviceName = prefs[KEY_BLE_HR_NAME]
        )
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        context.caminataDataStore.edit { it[KEY_TTS_ENABLED] = enabled }
    }

    suspend fun setAutoPauseEnabled(enabled: Boolean) {
        context.caminataDataStore.edit { it[KEY_AUTO_PAUSE_ENABLED] = enabled }
    }

    suspend fun setTtsVoiceName(voiceName: String?) {
        context.caminataDataStore.edit { prefs ->
            if (voiceName.isNullOrBlank()) {
                prefs.remove(KEY_TTS_VOICE_NAME)
            } else {
                prefs[KEY_TTS_VOICE_NAME] = voiceName
            }
        }
    }

    suspend fun setLastWalkMode(mode: WalkMode) {
        context.caminataDataStore.edit { it[KEY_LAST_MODE] = mode.name }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.caminataDataStore.edit { it[KEY_THEME_MODE] = mode.name }
    }

    suspend fun setPmTilesFilePath(path: String?) {
        context.caminataDataStore.edit { prefs ->
            if (path == null) {
                prefs.remove(KEY_PMTILES_PATH)
            } else {
                prefs[KEY_PMTILES_PATH] = path
            }
        }
    }

    suspend fun setBleHeartRateDevice(address: String?, name: String?) {
        context.caminataDataStore.edit { prefs ->
            if (address == null) {
                prefs.remove(KEY_BLE_HR_ADDRESS)
                prefs.remove(KEY_BLE_HR_NAME)
            } else {
                prefs[KEY_BLE_HR_ADDRESS] = address
                if (name != null) prefs[KEY_BLE_HR_NAME] = name else prefs.remove(KEY_BLE_HR_NAME)
            }
        }
    }

    companion object {
        private val KEY_TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        private val KEY_AUTO_PAUSE_ENABLED = booleanPreferencesKey("auto_pause_enabled")
        private val KEY_TTS_VOICE_NAME = stringPreferencesKey("tts_voice_name")
        private val KEY_LAST_MODE = stringPreferencesKey("last_walk_mode")
        private val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        private val KEY_PMTILES_PATH = stringPreferencesKey("pmtiles_file_path")
        private val KEY_BLE_HR_ADDRESS = stringPreferencesKey("ble_hr_address")
        private val KEY_BLE_HR_NAME = stringPreferencesKey("ble_hr_name")
    }
}
