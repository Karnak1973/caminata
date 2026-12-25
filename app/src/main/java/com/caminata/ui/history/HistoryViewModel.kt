package com.caminata.ui.history

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.caminata.data.share.ShareCardGenerator
import com.caminata.domain.model.WalkSession
import com.caminata.domain.model.WalkSessionDetail
import com.caminata.domain.repository.WalkRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val walkRepository: WalkRepository,
    private val shareCardGenerator: ShareCardGenerator
) : ViewModel() {

    private val _shareMessage = MutableStateFlow<String?>(null)
    val shareMessage: StateFlow<String?> = _shareMessage.asStateFlow()

    val sessions: StateFlow<List<WalkSession>> = walkRepository.observeSessions()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyList()
        )

    private val selectedSessionId = MutableStateFlow<String?>(null)

    val selectedDetail: StateFlow<WalkSessionDetail?> = selectedSessionId
        .flatMapLatest { id ->
            if (id == null) flowOf(null) else walkRepository.observeSessionDetail(id)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = null
        )

    fun selectSession(sessionId: String) {
        _shareMessage.value = null
        selectedSessionId.value = sessionId
    }

    fun clearSelection() {
        _shareMessage.value = null
        selectedSessionId.value = null
    }

    fun clearShareMessage() {
        _shareMessage.value = null
    }

    fun exportGpx(detail: WalkSessionDetail, onReady: (Uri) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            shareCardGenerator.writeGpxFile(detail)
                .onSuccess { file ->
                    val uri = shareCardGenerator.getShareUri(file)
                    withContext(Dispatchers.Main) {
                        _shareMessage.value = null
                        onReady(uri)
                    }
                }
                .onFailure { err ->
                    _shareMessage.value = err.localizedMessage ?: "No se pudo exportar GPX."
                }
        }
    }

    fun shareSummaryCard(detail: WalkSessionDetail, onReady: (Uri) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            shareCardGenerator.generateSummaryCardFile(detail)
                .onSuccess { file ->
                    val uri = shareCardGenerator.getShareUri(file)
                    withContext(Dispatchers.Main) {
                        _shareMessage.value = null
                        onReady(uri)
                    }
                }
                .onFailure { err ->
                    _shareMessage.value = err.localizedMessage ?: "No se pudo generar la tarjeta."
                }
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            walkRepository.deleteSession(sessionId)
            if (selectedSessionId.value == sessionId) {
                selectedSessionId.value = null
            }
        }
    }
}
