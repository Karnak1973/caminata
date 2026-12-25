package com.caminata.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.caminata.domain.model.WalkSession
import com.caminata.domain.model.WalkSessionDetail
import com.caminata.domain.repository.WalkRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val walkRepository: WalkRepository
) : ViewModel() {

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
        selectedSessionId.value = sessionId
    }

    fun clearSelection() {
        selectedSessionId.value = null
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
