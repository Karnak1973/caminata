package com.caminata.ui.profile

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.caminata.data.local.preferences.CaminataPreferences
import com.caminata.data.map.OfflineMapConfigProvider
import com.caminata.domain.model.BleDeviceInfo
import com.caminata.domain.model.ThemeMode
import com.caminata.domain.model.UserProfile
import com.caminata.domain.model.WalkMode
import com.caminata.domain.repository.UserProfileRepository
import com.caminata.service.BleHeartRateSource
import com.caminata.service.OfflineTtsCoach
import com.caminata.service.TtsVoiceOption
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class ProfileUiState(
    val profile: UserProfile = UserProfile(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val autoPauseEnabled: Boolean = true,
    val ttsVoiceName: String? = null,
    val availableSpainVoices: List<TtsVoiceOption> = emptyList(),
    val selectedVoiceName: String? = null,
    val pmtilesFilePath: String? = null,
    val pmtilesSizeMb: Float? = null,
    val bleDeviceAddress: String? = null,
    val bleDeviceName: String? = null,
    val bleConnected: Boolean = false,
    val bleScanning: Boolean = false,
    val bleDiscovered: List<BleDeviceInfo> = emptyList(),
    val profileSaveMessage: String? = null,
    val profileSaveIsError: Boolean = false,
    val statusMessage: String? = null
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val userProfileRepository: UserProfileRepository,
    private val preferences: CaminataPreferences,
    private val offlineMapConfigProvider: OfflineMapConfigProvider,
    private val bleHeartRateSource: BleHeartRateSource,
    private val offlineTtsCoach: OfflineTtsCoach
) : ViewModel() {

    private val statusMessage = MutableStateFlow<String?>(null)
    private val profileSaveStatus = MutableStateFlow<Pair<String, Boolean>?>(null)

    init {
        offlineTtsCoach.warmUp()
    }

    val uiState: StateFlow<ProfileUiState> = combine(
        userProfileRepository.observeProfile(),
        preferences.preferencesFlow,
        combine(
            bleHeartRateSource.isConnected,
            bleHeartRateSource.isScanning,
            bleHeartRateSource.discoveredDevices
        ) { conn, scan, list -> Triple(conn, scan, list) },
        combine(statusMessage, profileSaveStatus) { msg, saveMsg -> msg to saveMsg },
        combine(
            offlineTtsCoach.availableSpainVoices,
            offlineTtsCoach.selectedVoiceName
        ) { voices, selected -> voices to selected }
    ) { profile, prefs, (bleConn, bleScan, bleList), (msg, saveMsg), (voices, selectedVoice) ->
        val sizeMb = prefs.pmtilesFilePath?.let { path ->
            val f = File(path)
            if (f.exists()) f.length() / (1024f * 1024f) else null
        }
        ProfileUiState(
            profile = profile,
            themeMode = prefs.themeMode,
            autoPauseEnabled = prefs.autoPauseEnabled,
            ttsVoiceName = prefs.ttsVoiceName,
            availableSpainVoices = voices,
            selectedVoiceName = selectedVoice ?: prefs.ttsVoiceName,
            pmtilesFilePath = prefs.pmtilesFilePath,
            pmtilesSizeMb = sizeMb,
            bleDeviceAddress = prefs.bleHrDeviceAddress,
            bleDeviceName = prefs.bleHrDeviceName,
            bleConnected = bleConn,
            bleScanning = bleScan,
            bleDiscovered = bleList,
            profileSaveMessage = saveMsg?.first,
            profileSaveIsError = saveMsg?.second == true,
            statusMessage = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ProfileUiState()
    )

    fun saveProfile(
        heightCm: Float,
        weightKg: Float?,
        ageYears: Int?,
        maxHrBpm: Int?,
        preferredMode: WalkMode
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                userProfileRepository.saveProfile(
                    UserProfile(
                        id = 1,
                        heightCm = heightCm.coerceIn(120f, 220f),
                        weightKg = weightKg,
                        ageYears = ageYears,
                        maxHrBpm = maxHrBpm,
                        preferredMode = preferredMode,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                preferences.setLastWalkMode(preferredMode)
            }.onSuccess {
                profileSaveStatus.value = "Perfil guardado correctamente." to false
            }.onFailure { err ->
                profileSaveStatus.value = "Error al guardar perfil: ${err.localizedMessage ?: err.javaClass.simpleName}" to true
            }
        }
    }

    fun importPmTiles(uri: Uri) {
        viewModelScope.launch {
            statusMessage.value = "Copiando archivo .pmtiles..."
            offlineMapConfigProvider.importPmTilesFromUri(uri)
                .onSuccess { file ->
                    preferences.setPmTilesFilePath(file.absolutePath)
                    statusMessage.value = "Mapa offline cargado (${String.format("%.1f", file.length() / (1024f * 1024f))} MB)."
                }
                .onFailure { error ->
                    statusMessage.value = "Error al importar: ${error.localizedMessage}"
                }
        }
    }

    fun removePmTiles() {
        viewModelScope.launch {
            offlineMapConfigProvider.clearImportedPmTiles()
            preferences.setPmTilesFilePath(null)
            statusMessage.value = "Mapa .pmtiles eliminado. Volviendo al estilo base."
        }
    }

    fun toggleBleScan() {
        if (bleHeartRateSource.isScanning.value) {
            bleHeartRateSource.stopScan()
            statusMessage.value = "Escaneo BLE detenido."
        } else {
            bleHeartRateSource.startScan()
            statusMessage.value = "Buscando sensores BLE Heart Rate (0x180D)..."
        }
    }

    fun pairBleDevice(device: BleDeviceInfo) {
        viewModelScope.launch {
            preferences.setBleHeartRateDevice(device.address, device.name)
            bleHeartRateSource.connect(device.address)
            statusMessage.value = "Vinculado con ${device.name}."
        }
    }

    fun unpairBleDevice() {
        viewModelScope.launch {
            bleHeartRateSource.disconnect()
            preferences.setBleHeartRateDevice(null, null)
            statusMessage.value = "Sensor BLE desvinculado."
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            preferences.setThemeMode(mode)
        }
    }

    fun setAutoPauseEnabled(enabled: Boolean) {
        viewModelScope.launch {
            preferences.setAutoPauseEnabled(enabled)
        }
    }

    fun selectTtsVoice(voiceName: String?) {
        viewModelScope.launch {
            preferences.setTtsVoiceName(voiceName)
            offlineTtsCoach.applyPreferredVoice(voiceName)
            offlineTtsCoach.speakSample()
        }
    }

    fun testTtsVoice() {
        offlineTtsCoach.applyPreferredVoice(uiState.value.ttsVoiceName)
        offlineTtsCoach.speakSample()
    }
}
