package com.caminata.ui.history

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caminata.domain.model.WalkSession
import com.caminata.domain.model.WalkSessionDetail
import com.caminata.domain.telemetry.TelemetryFormatter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel = hiltViewModel()
) {
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val detail by viewModel.selectedDetail.collectAsStateWithLifecycle()
    val shareMessage by viewModel.shareMessage.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy · HH:mm", Locale("es", "ES")) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = "Historial de caminatas",
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(bottom = 12.dp)
        )

        if (sessions.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Aún no tienes caminatas guardadas.\nEmpieza una sesión en la pestaña Caminar.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(sessions, key = { it.sessionId }) { session ->
                    SessionSummaryCard(
                        session = session,
                        dateText = dateFormat.format(Date(session.startTimeMs)),
                        onClick = { viewModel.selectSession(session.sessionId) },
                        onDelete = { viewModel.deleteSession(session.sessionId) }
                    )
                }
            }
        }
    }

    detail?.let { sessionDetail ->
        SessionDetailSheet(
            detail = sessionDetail,
            dateText = dateFormat.format(Date(sessionDetail.session.startTimeMs)),
            shareMessage = shareMessage,
            onExportGpx = {
                viewModel.exportGpx(sessionDetail) { uri ->
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/gpx+xml"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "Ruta Caminata GPX")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(intent, "Exportar ruta GPX"))
                    }
                }
            },
            onShareCard = {
                viewModel.shareSummaryCard(sessionDetail) { uri ->
                    val dist = TelemetryFormatter.formatDistanceKm(sessionDetail.session.totalDistanceM)
                    val time = TelemetryFormatter.formatDuration(sessionDetail.session.movingDurationSec)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_TEXT, "Caminata · $dist km en $time")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(intent, "Compartir resumen"))
                    }
                }
            },
            onDismiss = { viewModel.clearSelection() }
        )
    }
}

@Composable
private fun SessionSummaryCard(
    session: WalkSession,
    dateText: String,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = session.mode.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = dateText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Eliminar sesión"
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SmallStat("Distancia", "${TelemetryFormatter.formatDistanceKm(session.totalDistanceM)} km")
                SmallStat("Tiempo", TelemetryFormatter.formatDuration(session.movingDurationSec))
                SmallStat("Ritmo", "${TelemetryFormatter.formatPace(session.avgPaceSecPerKm)} /km")
                SmallStat("Desnivel", "+${session.elevationGainM.toInt()} m")
            }
        }
    }
}

@Composable
private fun SmallStat(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionDetailSheet(
    detail: WalkSessionDetail,
    dateText: String,
    shareMessage: String?,
    onExportGpx: () -> Unit,
    onShareCard: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "${detail.session.mode.displayName} · $dateText",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "${TelemetryFormatter.formatDistanceKm(detail.session.totalDistanceM)} km · " +
                    "${TelemetryFormatter.formatDuration(detail.session.movingDurationSec)} · " +
                    "Desnivel +${detail.session.elevationGainM.toInt()} m / -${detail.session.elevationLossM.toInt()} m",
                style = MaterialTheme.typography.bodyMedium
            )
            detail.session.perceivedEffort?.let {
                Text(
                    text = "Esfuerzo percibido: $it / 5",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            detail.session.notes?.let {
                Text(text = "Notas: $it", style = MaterialTheme.typography.bodyMedium)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onExportGpx,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Exportar GPX", maxLines = 1)
                }
                Button(
                    onClick = onShareCard,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Compartir tarjeta", maxLines = 1)
                }
            }
            shareMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            HorizontalDivider()
            Text(
                text = "Parciales por kilómetro (${detail.splits.size})",
                style = MaterialTheme.typography.titleMedium
            )
            if (detail.splits.isEmpty()) {
                Text(
                    text = "Sin kilómetros completos registrados en esta sesión.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("KM", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text("RITMO", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text("CADENCIA", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text("DESNIVEL", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
                detail.splits.forEach { split ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${split.kmIndex}", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${TelemetryFormatter.formatPace(split.paceSecPerKm)} /km",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text("${split.avgCadenceSpm.toInt()} spm", style = MaterialTheme.typography.bodyMedium)
                        Text("+${split.elevGainM.toInt()} m", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
