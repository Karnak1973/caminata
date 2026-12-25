package com.caminata.domain.model

enum class TrackingSource {
    GPS,
    PDR,
    HYBRID;

    companion object {
        fun fromStored(value: String?): TrackingSource =
            entries.firstOrNull { it.name == value } ?: GPS
    }
}

enum class SessionStatus {
    IDLE,
    TRACKING,
    PAUSED,
    FINISHED
}
