package com.caminata.ui.profile

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caminata.domain.model.ThemeMode
import com.caminata.domain.model.WalkMode
import java.util.Locale

@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current

    var heightText by remember { mutableStateOf(state.profile.heightCm.toInt().toString()) }
    var weightText by remember { mutableStateOf(state.profile.weightKg?.toString().orEmpty()) }
    var ageText by remember { mutableStateOf(state.profile.ageYears?.toString().orEmpty()) }
    var maxHrText by remember { mutableStateOf(state.profile.maxHrBpm?.toString().orEmpty()) }
    var mode by remember { mutableStateOf(state.profile.preferredMode) }

    LaunchedEffect(state.profile.updatedAtMs) {
        heightText = state.profile.heightCm.toInt().toString()
        weightText = state.profile.weightKg?.toString().orEmpty()
        ageText = state.profile.ageYears?.toString().orEmpty()
        maxHrText = state.profile.maxHrBpm?.toString().orEmpty()
        mode = state.profile.preferredMode
    }

    val pmtilesPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.importPmTiles(it) }
    }

    val blePermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyArray()
        }
    }

    val blePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            viewModel.toggleBleScan()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Perfil y mapa offline",
            style = MaterialTheme.typography.headlineMedium
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Apariencia", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ThemeMode.entries.forEach { item ->
                        FilterChip(
                            selected = state.themeMode == item,
                            onClick = { viewModel.setThemeMode(item) },
                            label = { Text(item.displayName) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-pausa en semáforos", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "Pausa tras 6 s parado y reanuda al dar 3 pasos.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                        )
                    }
                    Switch(
                        checked = state.autoPauseEnabled,
                        onCheckedChange = { viewModel.setAutoPauseEnabled(it) }
                    )
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Voz de avisos (Español de España)", style = MaterialTheme.typography.titleMedium)
                if (state.availableSpainVoices.isEmpty()) {
                    Text(
                        text = "No se detectaron voces offline es-ES instaladas. Pulsa Ajustes TTS para descargar el paquete de Español (España).",
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else if (state.availableSpainVoices.size == 1) {
                    Text(
                        text = "Voz activa: ${state.availableSpainVoices.first().label}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Text(
                        text = "Elige la voz en español de España:",
                        style = MaterialTheme.typography.labelMedium
                    )
                    state.availableSpainVoices.chunked(2).forEach { rowVoices ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowVoices.forEach { voice ->
                                FilterChip(
                                    selected = state.selectedVoiceName == voice.name,
                                    onClick = { viewModel.selectTtsVoice(voice.name) },
                                    label = { Text(voice.label, maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowVoices.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { viewModel.testTtsVoice() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Probar voz")
                    }
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Ajustes TTS")
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Datos biométricos (arranque en frío)", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = { heightText = it },
                        label = { Text("Altura (cm)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = weightText,
                        onValueChange = { weightText = it },
                        label = { Text("Peso (kg)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = ageText,
                        onValueChange = { ageText = it },
                        label = { Text("Edad") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = maxHrText,
                        onValueChange = { maxHrText = it },
                        label = { Text("FC máx (opc.)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                Text("Modo predeterminado", style = MaterialTheme.typography.labelMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WalkMode.entries.forEach { item ->
                        FilterChip(
                            selected = mode == item,
                            onClick = { mode = item },
                            label = { Text(item.displayName) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        val parsedHeight = heightText.trim().replace(',', '.').toFloatOrNull() ?: 170f
                        val parsedWeight = weightText.trim().replace(',', '.').takeIf { it.isNotEmpty() }?.toFloatOrNull()
                        val parsedAge = ageText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                        val parsedMaxHr = maxHrText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                        viewModel.saveProfile(
                            heightCm = parsedHeight,
                            weightKg = parsedWeight,
                            ageYears = parsedAge,
                            maxHrBpm = parsedMaxHr,
                            preferredMode = mode
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Guardar perfil")
                }
                state.profileSaveMessage?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.profileSaveIsError) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                    )
                }
                Text(
                    text = String.format(
                        Locale.US,
                        "Zancada base estimada: %.2f m (se calibra automáticamente con tus caminatas GPS)",
                        state.profile.estimatedBaseStrideMeters
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Mapa vectorial offline (.pmtiles)", style = MaterialTheme.typography.titleMedium)
                val mapInfo = if (state.pmtilesSizeMb != null) {
                    "Archivo activo: region.pmtiles (${String.format(Locale.US, "%.1f", state.pmtilesSizeMb)} MB)"
                } else {
                    "Sin mapa regional importado. Se usa OpenFreeMap (con caché local) e importar un .pmtiles permite uso 100% offline."
                }
                Text(mapInfo, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { pmtilesPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Importar .pmtiles")
                    }
                    if (state.pmtilesFilePath != null) {
                        OutlinedButton(
                            onClick = { viewModel.removePmTiles() }
                        ) {
                            Text("Quitar")
                        }
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Pulsómetro BLE (0x180D)", style = MaterialTheme.typography.titleMedium)
                val bleSummary = when {
                    state.bleDeviceAddress == null -> "Ningún reloj o banda vinculado. Sin sensor, Zona 2 usa cadencia y modelo RLS."
                    state.bleConnected -> "Conectado: ${state.bleDeviceName ?: state.bleDeviceAddress}"
                    else -> "Vinculado (desconectado): ${state.bleDeviceName ?: state.bleDeviceAddress}"
                }
                Text(bleSummary, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            if (blePermissions.isEmpty()) viewModel.toggleBleScan()
                            else blePermLauncher.launch(blePermissions)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (state.bleScanning) "Detener escaneo" else "Buscar sensor BLE")
                    }
                    if (state.bleDeviceAddress != null) {
                        OutlinedButton(onClick = { viewModel.unpairBleDevice() }) {
                            Text("Desvincular")
                        }
                    }
                }
                state.bleDiscovered.forEach { device ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.pairBleDevice(device) }
                            .padding(vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(device.name, style = MaterialTheme.typography.bodyMedium)
                        Text(device.rssi?.let { "$it dBm" }.orEmpty(), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        state.statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}
