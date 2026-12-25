package com.caminata.domain.model

enum class WalkMode(
    val displayName: String,
    val description: String,
    val targetCadenceMinSpm: Int,
    val targetCadenceMaxSpm: Int,
    val gpsIntervalMs: Long,
    val minUpdateIntervalMs: Long
) {
    WEIGHT_LOSS(
        displayName = "Perder peso",
        description = "Ritmo aeróbico sostenible (Zona 2 aproximada) con avisos suaves.",
        targetCadenceMinSpm = 108,
        targetCadenceMaxSpm = 122,
        gpsIntervalMs = 2_000L,
        minUpdateIntervalMs = 1_500L
    ),
    PACE_PROGRESSION(
        displayName = "Subir media",
        description = "Control de parciales por km para sostener y mejorar el ritmo.",
        targetCadenceMinSpm = 118,
        targetCadenceMaxSpm = 136,
        gpsIntervalMs = 2_000L,
        minUpdateIntervalMs = 1_500L
    ),
    RELAX(
        displayName = "Relax",
        description = "Cadencia cómoda y constante, sin alertas de rendimiento.",
        targetCadenceMinSpm = 90,
        targetCadenceMaxSpm = 108,
        gpsIntervalMs = 4_000L,
        minUpdateIntervalMs = 2_500L
    );

    companion object {
        fun fromStored(value: String?): WalkMode =
            entries.firstOrNull { it.name == value } ?: WEIGHT_LOSS
    }
}
