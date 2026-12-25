package com.caminata.domain.routing

import com.caminata.domain.ar.ArOverlayProjector
import com.caminata.domain.model.CoachingCue
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.PlannedRoute
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class TurnDirection(val labelEs: String, val speechEs: String) {
    SLIGHT_LEFT("Ligera izquierda", "gira ligeramente a la izquierda"),
    LEFT("Gira a la izquierda", "gira a la izquierda"),
    SHARP_LEFT("Giro cerrado izq.", "haz un giro cerrado a la izquierda"),
    SLIGHT_RIGHT("Ligera derecha", "gira ligeramente a la derecha"),
    RIGHT("Gira a la derecha", "gira a la derecha"),
    SHARP_RIGHT("Giro cerrado der.", "haz un giro cerrado a la derecha"),
    U_TURN("Cambio de sentido", "da media vuelta"),
    ARRIVE("Llegada", "has llegado al final de la ruta")
}

data class RouteTurn(
    val index: Int,
    val coordinateIndex: Int,
    val latLon: LatLon,
    val direction: TurnDirection,
    val distanceFromStartM: Double,
    val turnAngleDeg: Double
)

data class NavigationProgress(
    val routeName: String,
    val nextTurn: RouteTurn?,
    val distanceToNextTurnM: Float,
    val remainingRouteDistanceM: Float,
    val distanceFromRouteM: Float,
    val isOffRoute: Boolean,
    val arrived: Boolean,
    val instructionText: String
)

data class NavigationEvaluation(
    val progress: NavigationProgress,
    val cue: CoachingCue?
)

/**
 * Pure Kotlin offline turn-by-turn navigation engine for planned OSM or imported GPX routes.
 * - Extracts crisp street turns using smoothed lookback/lookahead bearings.
 * - Tracks progress along a forward sliding window so circular loops never jump to the end.
 * - Emits two-stage Castilian Spanish (es-ES) voice prompts ("En 40 metros, gira a la derecha"
 *   and "Ahora, gira a la derecha") plus off-route / back-on-route alerts with hysteresis.
 */
class TurnByTurnNavigator(
    private val offRouteThresholdM: Double = 35.0,
    private val backOnRouteThresholdM: Double = 22.0,
    private val offRouteConfirmSamples: Int = 2,
    private val offRouteCooldownMs: Long = 45_000L,
    private val approachMinM: Double = 30.0,
    private val approachMaxM: Double = 65.0,
    private val immediateTurnM: Double = 18.0,
    private val arriveThresholdM: Double = 25.0
) {
    private var activeRoute: PlannedRoute? = null
    private var cumulativeDistM: DoubleArray = DoubleArray(0)
    private var totalRouteDistM: Double = 0.0
    private var turns: List<RouteTurn> = emptyList()

    private var currentCoordIndex: Int = 0
    private var nextTurnIdx: Int = 0
    private var approachAnnouncedForTurn: Int = -1
    private var immediateAnnouncedForTurn: Int = -1
    private var arrivedAnnounced: Boolean = false
    private var isOffRoute: Boolean = false
    private var consecutiveOffRouteSamples: Int = 0
    private var lastOffRouteCueMs: Long = 0L

    fun hasActiveRoute(): Boolean = activeRoute != null

    fun startRoute(route: PlannedRoute) {
        if (route.coordinates.size < 2) {
            clear()
            return
        }
        activeRoute = route
        cumulativeDistM = buildCumulativeDistances(route.coordinates)
        totalRouteDistM = cumulativeDistM.lastOrNull() ?: 0.0
        turns = extractTurns(route.coordinates)
        currentCoordIndex = 0
        nextTurnIdx = 0
        approachAnnouncedForTurn = -1
        immediateAnnouncedForTurn = -1
        arrivedAnnounced = false
        isOffRoute = false
        consecutiveOffRouteSamples = 0
        lastOffRouteCueMs = 0L
    }

    fun clear() {
        activeRoute = null
        cumulativeDistM = DoubleArray(0)
        totalRouteDistM = 0.0
        turns = emptyList()
        currentCoordIndex = 0
        nextTurnIdx = 0
        approachAnnouncedForTurn = -1
        immediateAnnouncedForTurn = -1
        arrivedAnnounced = false
        isOffRoute = false
        consecutiveOffRouteSamples = 0
        lastOffRouteCueMs = 0L
    }

    fun evaluate(
        userLocation: LatLon,
        timestampMs: Long,
        ttsEnabled: Boolean
    ): NavigationEvaluation? {
        val route = activeRoute ?: return null
        val coords = route.coordinates
        if (coords.size < 2) return null

        // Forward sliding window search prevents circular loops from snapping prematurely to end
        val searchStart = (currentCoordIndex - 2).coerceAtLeast(0)
        val searchEnd = (currentCoordIndex + 30).coerceAtMost(coords.lastIndex - 1)
        var bestSegIdx = currentCoordIndex.coerceAtMost(coords.lastIndex - 1)
        var bestDistM = Double.POSITIVE_INFINITY
        var bestProjDistAlongSegM = 0.0

        for (i in searchStart..searchEnd) {
            val (distM, projM) = pointToSegmentDistance(userLocation, coords[i], coords[i + 1])
            if (distM < bestDistM) {
                bestDistM = distM
                bestSegIdx = i
                bestProjDistAlongSegM = projM
            }
        }
        // If user wandered far off the local window, widen search across full route except final leg early
        if (bestDistM > offRouteThresholdM * 1.5) {
            val maxGlobal = if (totalRouteDistM > 300.0 && currentCoordIndex < coords.size / 3) {
                (coords.size * 2 / 3).coerceAtMost(coords.lastIndex - 1)
            } else {
                coords.lastIndex - 1
            }
            for (i in 0..maxGlobal) {
                val (distM, projM) = pointToSegmentDistance(userLocation, coords[i], coords[i + 1])
                if (distM < bestDistM) {
                    bestDistM = distM
                    bestSegIdx = i
                    bestProjDistAlongSegM = projM
                }
            }
        }

        if (bestSegIdx > currentCoordIndex && bestDistM <= offRouteThresholdM) {
            currentCoordIndex = bestSegIdx
        }

        val progressedDistM = (cumulativeDistM.getOrElse(currentCoordIndex) { 0.0 } + bestProjDistAlongSegM)
            .coerceIn(0.0, totalRouteDistM)
        val remainingRouteM = (totalRouteDistM - progressedDistM).coerceAtLeast(0.0)

        // Advance passed non-arrival turns
        while (nextTurnIdx < turns.size - 1) {
            val turn = turns[nextTurnIdx]
            val directToTurn = PersonalizedEtaEstimator.haversineMeters(
                userLocation.lat, userLocation.lon, turn.latLon.lat, turn.latLon.lon
            )
            if (currentCoordIndex > turn.coordinateIndex + 1 ||
                (progressedDistM > turn.distanceFromStartM + 20.0 && directToTurn > 18.0)
            ) {
                nextTurnIdx++
            } else {
                break
            }
        }

        // Check arrival (require >= 60% route progress for loops so start != instant arrival)
        val finishPt = coords.last()
        val distToFinishM = PersonalizedEtaEstimator.haversineMeters(
            userLocation.lat, userLocation.lon, finishPt.lat, finishPt.lon
        )
        val progressRatio = if (totalRouteDistM > 0.0) progressedDistM / totalRouteDistM else 1.0
        val hasArrived = arrivedAnnounced || (progressRatio >= 0.60 && distToFinishM <= arriveThresholdM)

        if (hasArrived) {
            val cue = if (ttsEnabled && !arrivedAnnounced) {
                arrivedAnnounced = true
                CoachingCue(timestampMs, "Has llegado al final de la ruta.", "nav_arrive")
            } else {
                null
            }
            val progress = NavigationProgress(
                routeName = route.name,
                nextTurn = turns.lastOrNull(),
                distanceToNextTurnM = 0f,
                remainingRouteDistanceM = 0f,
                distanceFromRouteM = bestDistM.toFloat(),
                isOffRoute = false,
                arrived = true,
                instructionText = "Has llegado al final de la ruta"
            )
            return NavigationEvaluation(progress, cue)
        }

        // Off-route detection with confirmation hysteresis
        var cue: CoachingCue? = null
        if (bestDistM > offRouteThresholdM) {
            consecutiveOffRouteSamples++
            if (consecutiveOffRouteSamples >= offRouteConfirmSamples) {
                val shouldAnnounce = !isOffRoute || (timestampMs - lastOffRouteCueMs) >= offRouteCooldownMs
                isOffRoute = true
                if (ttsEnabled && shouldAnnounce) {
                    lastOffRouteCueMs = timestampMs
                    val roundedOff = roundToFive(bestDistM)
                    cue = CoachingCue(
                        timestampMs,
                        "Te has salido de la ruta unos $roundedOff metros. Vuelve hacia el trazado.",
                        "nav_off_route"
                    )
                }
            }
        } else if (bestDistM <= backOnRouteThresholdM) {
            consecutiveOffRouteSamples = 0
            if (isOffRoute) {
                isOffRoute = false
                if (ttsEnabled) {
                    cue = CoachingCue(timestampMs, "De vuelta en la ruta.", "nav_back_on_route")
                }
            }
        } else {
            consecutiveOffRouteSamples = 0
        }

        val nextTurn = turns.getOrNull(nextTurnIdx)
        val distToNextTurnM = if (nextTurn != null) {
            max(
                0.0,
                if (nextTurn.distanceFromStartM > progressedDistM) {
                    nextTurn.distanceFromStartM - progressedDistM
                } else {
                    PersonalizedEtaEstimator.haversineMeters(
                        userLocation.lat, userLocation.lon, nextTurn.latLon.lat, nextTurn.latLon.lon
                    )
                }
            )
        } else {
            remainingRouteM
        }

        // Two-stage turn voice prompt when on route
        if (!isOffRoute && cue == null && ttsEnabled && nextTurn != null && nextTurn.direction != TurnDirection.ARRIVE) {
            val roundedDist = roundToFive(distToNextTurnM)
            if (distToNextTurnM <= immediateTurnM && immediateAnnouncedForTurn != nextTurn.index) {
                immediateAnnouncedForTurn = nextTurn.index
                approachAnnouncedForTurn = nextTurn.index
                cue = CoachingCue(
                    timestampMs,
                    "Ahora, ${nextTurn.direction.speechEs}.",
                    "nav_turn_now_${nextTurn.index}"
                )
            } else if (distToNextTurnM in approachMinM..approachMaxM && approachAnnouncedForTurn != nextTurn.index) {
                approachAnnouncedForTurn = nextTurn.index
                cue = CoachingCue(
                    timestampMs,
                    "En $roundedDist metros, ${nextTurn.direction.speechEs}.",
                    "nav_turn_approach_${nextTurn.index}"
                )
            }
        }

        val instruction = when {
            isOffRoute -> "Fuera de ruta · ${roundToFive(bestDistM)} m"
            nextTurn == null -> "Sigue el trazado"
            nextTurn.direction == TurnDirection.ARRIVE ->
                "Meta en ${ArOverlayProjector.formatDistanceShort(distToNextTurnM.toFloat())}"
            distToNextTurnM <= immediateTurnM ->
                "Ahora · ${nextTurn.direction.labelEs}"
            else ->
                "En ${ArOverlayProjector.formatDistanceShort(distToNextTurnM.toFloat())} · ${nextTurn.direction.labelEs}"
        }

        val progress = NavigationProgress(
            routeName = route.name,
            nextTurn = nextTurn,
            distanceToNextTurnM = distToNextTurnM.toFloat(),
            remainingRouteDistanceM = remainingRouteM.toFloat(),
            distanceFromRouteM = bestDistM.toFloat(),
            isOffRoute = isOffRoute,
            arrived = false,
            instructionText = instruction
        )
        return NavigationEvaluation(progress, cue)
    }

    private fun roundToFive(meters: Double): Int =
        (((meters / 5.0).roundToInt()) * 5).coerceAtLeast(5)

    private fun pointToSegmentDistance(p: LatLon, a: LatLon, b: LatLon): Pair<Double, Double> {
        val cosLat = cos(Math.toRadians(a.lat)).coerceAtLeast(1e-6)
        val ax = 0.0
        val ay = 0.0
        val bx = Math.toRadians(b.lon - a.lon) * EARTH_RADIUS_M * cosLat
        val by = Math.toRadians(b.lat - a.lat) * EARTH_RADIUS_M
        val px = Math.toRadians(p.lon - a.lon) * EARTH_RADIUS_M * cosLat
        val py = Math.toRadians(p.lat - a.lat) * EARTH_RADIUS_M

        val segLenSq = bx * bx + by * by
        if (segLenSq < 1e-6) {
            return hypot(px - ax, py - ay) to 0.0
        }
        val t = (((px - ax) * bx + (py - ay) * by) / segLenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * bx
        val projY = ay + t * by
        val dist = hypot(px - projX, py - projY)
        val segLen = hypot(bx, by)
        return dist to (t * segLen)
    }

    companion object {
        private const val EARTH_RADIUS_M = 6_371_000.0
        private const val LOOK_DISTANCE_M = 20.0
        private const val MIN_TURN_ANGLE_DEG = 32.0
        private const val MIN_TURN_SPACING_M = 35.0

        fun buildCumulativeDistances(coordinates: List<LatLon>): DoubleArray {
            if (coordinates.isEmpty()) return DoubleArray(0)
            val cum = DoubleArray(coordinates.size)
            for (i in 1 until coordinates.size) {
                cum[i] = cum[i - 1] + PersonalizedEtaEstimator.haversineMeters(
                    coordinates[i - 1].lat, coordinates[i - 1].lon,
                    coordinates[i].lat, coordinates[i].lon
                )
            }
            return cum
        }

        fun extractTurns(coordinates: List<LatLon>): List<RouteTurn> {
            if (coordinates.size < 2) return emptyList()
            val cum = buildCumulativeDistances(coordinates)
            val rawPeaks = mutableListOf<Triple<Int, Double, Double>>() // idx, cumDist, signedDelta

            for (i in 1 until coordinates.lastIndex) {
                var backIdx = i - 1
                while (backIdx > 0 && cum[i] - cum[backIdx] < LOOK_DISTANCE_M) {
                    backIdx--
                }
                var fwdIdx = i + 1
                while (fwdIdx < coordinates.lastIndex && cum[fwdIdx] - cum[i] < LOOK_DISTANCE_M) {
                    fwdIdx++
                }
                val inBearing = ArOverlayProjector.bearingDegrees(coordinates[backIdx], coordinates[i])
                val outBearing = ArOverlayProjector.bearingDegrees(coordinates[i], coordinates[fwdIdx])
                val delta = ArOverlayProjector.normalizeAngle180(outBearing - inBearing)
                if (abs(delta) >= MIN_TURN_ANGLE_DEG) {
                    val last = rawPeaks.lastOrNull()
                    if (last != null && cum[i] - last.second < MIN_TURN_SPACING_M) {
                        // Keep the sharpest vertex inside this rounded corner cluster
                        if (abs(delta) > abs(last.third)) {
                            rawPeaks[rawPeaks.lastIndex] = Triple(i, cum[i], delta)
                        }
                    } else {
                        rawPeaks.add(Triple(i, cum[i], delta))
                    }
                }
            }

            val result = rawPeaks.mapIndexed { turnIdx, (coordIdx, distM, delta) ->
                RouteTurn(
                    index = turnIdx,
                    coordinateIndex = coordIdx,
                    latLon = coordinates[coordIdx],
                    direction = classifyTurn(delta),
                    distanceFromStartM = distM,
                    turnAngleDeg = delta
                )
            }.toMutableList()

            result.add(
                RouteTurn(
                    index = result.size,
                    coordinateIndex = coordinates.lastIndex,
                    latLon = coordinates.last(),
                    direction = TurnDirection.ARRIVE,
                    distanceFromStartM = cum.last(),
                    turnAngleDeg = 0.0
                )
            )
            return result
        }

        private fun classifyTurn(signedDeltaDeg: Double): TurnDirection {
            val mag = abs(signedDeltaDeg)
            val right = signedDeltaDeg >= 0.0
            return when {
                mag >= 150.0 -> TurnDirection.U_TURN
                mag >= 115.0 -> if (right) TurnDirection.SHARP_RIGHT else TurnDirection.SHARP_LEFT
                mag >= 55.0 -> if (right) TurnDirection.RIGHT else TurnDirection.LEFT
                else -> if (right) TurnDirection.SLIGHT_RIGHT else TurnDirection.SLIGHT_LEFT
            }
        }
    }
}
