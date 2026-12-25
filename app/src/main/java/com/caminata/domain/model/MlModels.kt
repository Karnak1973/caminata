package com.caminata.domain.model

enum class AudioCategory(val displayName: String) {
    MUSIC("Música"),
    PODCAST("Podcast"),
    AMBIENT("Ambiental");

    companion object {
        fun fromStored(value: String?): AudioCategory =
            entries.firstOrNull { it.name == value } ?: MUSIC
    }
}

enum class BpmSource {
    ID3_TAG,
    PCM_AUTO,
    USER_MANUAL,
    UNKNOWN;

    companion object {
        fun fromStored(value: String?): BpmSource =
            entries.firstOrNull { it.name == value } ?: UNKNOWN
    }
}

enum class AudioArmBucket(val displayName: String) {
    MUSIC_100_115("Música 100-115 BPM"),
    MUSIC_116_128("Música 116-128 BPM"),
    MUSIC_129_142("Música 129-142 BPM"),
    MUSIC_143_PLUS("Música 143+ BPM"),
    PODCAST_VOICE("Podcasts / Voz"),
    AMBIENT_NATURE("Audio ambiental");

    companion object {
        fun fromStored(value: String?): AudioArmBucket =
            entries.firstOrNull { it.name == value } ?: MUSIC_116_128

        fun classify(category: AudioCategory, bpm: Int?): AudioArmBucket = when (category) {
            AudioCategory.PODCAST -> PODCAST_VOICE
            AudioCategory.AMBIENT -> AMBIENT_NATURE
            AudioCategory.MUSIC -> when {
                bpm == null || bpm < 116 -> MUSIC_100_115
                bpm <= 128 -> MUSIC_116_128
                bpm <= 142 -> MUSIC_129_142
                else -> MUSIC_143_PLUS
            }
        }
    }
}

data class MlModelState(
    val modelKey: String,
    val schemaVersion: Int,
    val featureDim: Int,
    val forgettingFactor: Double?,
    val weightsBytes: ByteArray,
    val covMatrixBytes: ByteArray,
    val extraStatsBytes: ByteArray? = null,
    val updateCount: Int = 0,
    val lastUpdatedMs: Long = System.currentTimeMillis()
)

data class AudioTrack(
    val trackId: String,
    val mediaUri: String,
    val title: String,
    val artist: String? = null,
    val durationSec: Int,
    val category: AudioCategory,
    val bpm: Int? = null,
    val bpmSource: BpmSource = BpmSource.UNKNOWN,
    val armBucket: AudioArmBucket = AudioArmBucket.classify(category, bpm),
    val userExcluded: Boolean = false,
    val lastPlayedMs: Long? = null
)

data class SessionAudioEvent(
    val eventId: Long = 0L,
    val sessionId: String,
    val trackId: String,
    val armBucket: AudioArmBucket,
    val contextVecBytes: ByteArray,
    val completionRatio: Float = 0f,
    val cadenceAdherence: Float = 0f,
    val computedReward: Float? = null,
    val startedAtMs: Long
)

data class PaceProgressionPlan(
    val fatigueDropKm: Int?,
    val baselineSpeedMps: Float?,
    val strategyTitle: String,
    val strategySummary: String,
    val recommendedNegativeSplitFirstHalfPaceSec: Int? = null,
    val recommendedSecondHalfPaceSec: Int? = null
)

data class MlDashboardSummary(
    val effortModelUpdates: Int = 0,
    val speedModelUpdates: Int = 0,
    val strideModelUpdates: Int = 0,
    val banditTotalUpdates: Int = 0,
    val fatiguePlan: PaceProgressionPlan = PaceProgressionPlan(
        fatigueDropKm = null,
        baselineSpeedMps = null,
        strategyTitle = "Calibración inicial",
        strategySummary = "Completa 2 o 3 caminatas con parciales para detectar tu kilómetro de fatiga."
    )
)

data class BleDeviceInfo(
    val address: String,
    val name: String,
    val rssi: Int? = null
)
