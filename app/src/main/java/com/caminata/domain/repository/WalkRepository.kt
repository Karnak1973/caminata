package com.caminata.domain.repository

import com.caminata.domain.model.KmSplit
import com.caminata.domain.model.TrackPoint
import com.caminata.domain.model.WalkSession
import com.caminata.domain.model.WalkSessionDetail
import kotlinx.coroutines.flow.Flow

interface WalkRepository {
    suspend fun createSession(session: WalkSession)
    suspend fun updateSession(session: WalkSession)
    suspend fun insertTrackPoint(point: TrackPoint)
    suspend fun insertTrackPoints(points: List<TrackPoint>)
    suspend fun insertKmSplit(split: KmSplit)
    suspend fun finalizeSessionFeedback(
        sessionId: String,
        perceivedEffort: Int?,
        audioRating: Int?,
        notes: String?
    )
    suspend fun deleteSession(sessionId: String)
    suspend fun computeFatigue7dSnapshot(referenceTimeMs: Long): Float
    suspend fun getRecentSplits(limit: Int = 80): List<KmSplit>
    fun observeSessions(): Flow<List<WalkSession>>
    fun observeSessionDetail(sessionId: String): Flow<WalkSessionDetail?>
}
