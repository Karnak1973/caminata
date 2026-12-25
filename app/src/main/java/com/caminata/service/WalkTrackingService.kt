package com.caminata.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.caminata.R
import com.caminata.app.MainActivity
import com.caminata.data.local.preferences.CaminataPreferences
import com.caminata.domain.ml.FatigueCurveAnalyzer
import com.caminata.domain.ml.IncrementalRlsModel
import com.caminata.domain.ml.StrideCalibrator
import com.caminata.domain.ml.StrideCalibrationSegment
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.SessionStatus
import com.caminata.domain.model.TrackPoint
import com.caminata.domain.model.TrackingSource
import com.caminata.domain.model.WalkChallenge
import com.caminata.domain.model.WalkMode
import com.caminata.domain.model.WalkSession
import com.caminata.domain.prescription.ChallengeCoach
import com.caminata.domain.prescription.CoachingEngine
import com.caminata.domain.repository.HeartRateSource
import com.caminata.domain.repository.MlStateRepository
import com.caminata.domain.repository.UserProfileRepository
import com.caminata.domain.repository.WalkRepository
import com.caminata.domain.routing.TurnByTurnNavigator
import com.caminata.domain.telemetry.AutoPauseDetector
import com.caminata.domain.telemetry.AutoPauseTransition
import com.caminata.domain.telemetry.PdrNavigator
import com.caminata.domain.telemetry.SessionMetricsAccumulator
import com.caminata.domain.telemetry.TelemetryFormatter
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class WalkTrackingService : LifecycleService() {

    @Inject lateinit var gpsLocationSource: GpsLocationSource
    @Inject lateinit var auxiliarySensorSource: AuxiliarySensorSource
    @Inject lateinit var imuSensorSource: ImuSensorSource
    @Inject lateinit var heartRateSource: HeartRateSource
    @Inject lateinit var offlineTtsCoach: OfflineTtsCoach
    @Inject lateinit var walkRepository: WalkRepository
    @Inject lateinit var userProfileRepository: UserProfileRepository
    @Inject lateinit var mlStateRepository: MlStateRepository
    @Inject lateinit var preferences: CaminataPreferences
    @Inject lateinit var controller: TrackingSessionController

    private val accumulator = SessionMetricsAccumulator()
    private val autoPauseDetector = AutoPauseDetector()
    private val turnByTurnNavigator = TurnByTurnNavigator()
    private val coachingEngine = CoachingEngine()
    private val challengeCoach = ChallengeCoach()
    private val fatigueCurveAnalyzer = FatigueCurveAnalyzer()
    private val strideCalibrator = StrideCalibrator()
    private val pdrNavigator = PdrNavigator(strideCalibrator = strideCalibrator)
    private var maxHrBpm: Int? = null
    private var currentTrackingSource: TrackingSource = TrackingSource.GPS
    private var activeChallenge: WalkChallenge? = null
    private var currentStrideMeters: Double = 0.72
    private var lastChallengeTickMs: Long = 0L
    private var imuJob: Job? = null
    private var networkJob: Job? = null
    private var lastSpokenCueTimestampMs: Long = 0L

    private var wakeLock: PowerManager.WakeLock? = null
    private var gpsJob: Job? = null
    private var stepJob: Job? = null
    private var baroJob: Job? = null
    private var hrJob: Job? = null
    private var tickerJob: Job? = null

    private var currentSessionId: String? = null
    private var currentMode: WalkMode = WalkMode.WEIGHT_LOSS
    private var currentFatigueSnapshot: Float = 0f
    private var ttsEnabled: Boolean = true
    private var lastDbSyncMs: Long = 0L

    private val pendingPointsBuffer = mutableListOf<TrackPoint>()
    private val bufferLock = Any()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        offlineTtsCoach.warmUp()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> {
                val modeName = intent.getStringExtra(EXTRA_MODE)
                val sourceName = intent.getStringExtra(EXTRA_TRACKING_SOURCE)
                val challengeDistKm = intent.getFloatExtra(EXTRA_CHALLENGE_DIST_KM, -1f)
                val challengeDurMin = intent.getIntExtra(EXTRA_CHALLENGE_DUR_MIN, -1)
                val challenge = if (challengeDistKm > 0f && challengeDurMin > 0) {
                    WalkChallenge(challengeDistKm, challengeDurMin)
                } else {
                    null
                }
                val mode = WalkMode.fromStored(modeName)
                val source = TrackingSource.fromStored(sourceName)
                startNewSession(mode, source, challenge)
            }
            ACTION_PAUSE -> pauseSession()
            ACTION_RESUME -> resumeSession()
            ACTION_STOP -> stopAndSaveSession()
            ACTION_SET_TTS -> {
                val enabled = intent.getBooleanExtra(EXTRA_TTS_ENABLED, true)
                ttsEnabled = enabled
                accumulator.setTtsEnabled(enabled)
                controller.updateTtsEnabled(enabled)
            }
        }
        return START_NOT_STICKY
    }

    private fun startNewSession(mode: WalkMode, source: TrackingSource, challenge: WalkChallenge?) {
        if (currentSessionId != null) return

        currentMode = mode
        currentTrackingSource = source
        activeChallenge = challenge
        lastChallengeTickMs = 0L
        lastSpokenCueTimestampMs = 0L
        val sessionId = UUID.randomUUID().toString()
        currentSessionId = sessionId
        val startMs = System.currentTimeMillis()
        lastDbSyncMs = startMs

        // Start foreground immediately to satisfy Android 8+/14+ timing limits
        val title = if (source == TrackingSource.PDR) "Iniciando PDR (Sin GPS)..." else "Iniciando GPS..."
        val initialNotification = buildNotification(title, "00:00 · 0.00 km", isPaused = false)
        startForegroundCompat(initialNotification, source)
        acquireWakeLock()

        lifecycleScope.launch(Dispatchers.IO) {
            val profile = userProfileRepository.getProfile()
            val prefs = preferences.preferencesFlow.first()
            ttsEnabled = prefs.ttsEnabled
            autoPauseDetector.reset()
            autoPauseDetector.setEnabled(prefs.autoPauseEnabled)
            accumulator.setAutoPauseEnabled(prefs.autoPauseEnabled)
            offlineTtsCoach.applyPreferredVoice(prefs.ttsVoiceName)
            maxHrBpm = profile.maxHrBpm
            currentFatigueSnapshot = walkRepository.computeFatigue7dSnapshot(startMs)

            // Load on-device RLS effort & stride calibration models
            val effortModel = IncrementalRlsModel(
                modelKey = IncrementalRlsModel.KEY_EFFORT,
                dim = IncrementalRlsModel.BIOMETRIC_DIM
            )
            mlStateRepository.getModelState(IncrementalRlsModel.KEY_EFFORT)?.let { effortModel.loadFromState(it) }
            mlStateRepository.getModelState(StrideCalibrator.MODEL_KEY)?.let { strideCalibrator.loadFromState(it) }
            val recentSplits = walkRepository.getRecentSplits(limit = 80)
            val fatiguePlan = fatigueCurveAnalyzer.analyze(recentSplits)

            val pdrAnchor = if (source == TrackingSource.PDR) {
                controller.previewFix.value?.let { LatLon(it.lat, it.lon) }
                    ?: gpsLocationSource.getLastKnownAnchor()
            } else {
                null
            }
            pdrNavigator.reset(heightCm = profile.heightCm)
            accumulator.setLocationProviderName(
                when {
                    source == TrackingSource.PDR && pdrAnchor != null -> "PDR + Red"
                    source == TrackingSource.PDR -> "PDR (IMU)"
                    gpsLocationSource.isPlayServicesAvailable() -> "Fused"
                    else -> "GNSS"
                }
            )
            val baseStride = strideCalibrator.estimateStrideMeters(
                cadenceSpm = 115.0,
                accelStdMps2 = 1.0,
                heightCm = profile.heightCm
            )
            currentStrideMeters = baseStride
            accumulator.startSession(
                sessionId = sessionId,
                mode = mode,
                startTimeMs = startMs,
                baseStrideMeters = baseStride,
                ttsEnabled = ttsEnabled,
                trackingSource = source,
                pdrAnchorLatLon = pdrAnchor
            )
            coachingEngine.reset()
            challengeCoach.reset()
            val plannedRoute = controller.activePlannedRoute.value
            if (plannedRoute != null) {
                turnByTurnNavigator.startRoute(plannedRoute)
            } else {
                turnByTurnNavigator.clear()
            }
            coachingEngine.configureMl(
                effortModel = effortModel,
                fatigueDropKm = fatiguePlan.fatigueDropKm
            )

            walkRepository.createSession(
                WalkSession(
                    sessionId = sessionId,
                    mode = mode,
                    trackingSource = source,
                    startTimeMs = startMs,
                    fatigue7dSnapshot = currentFatigueSnapshot
                )
            )
            val initialTelemetry = withChallengeEvaluation(accumulator.currentTelemetry(), startMs, speakCue = false)
            controller.updateTelemetry(initialTelemetry)
            startCollectors(mode, source)
            if (ttsEnabled && (mode != WalkMode.RELAX || challenge != null)) {
                val label = if (source == TrackingSource.PDR) "sin GPS" else "con GPS"
                val challengePart = challenge?.let {
                    val kmStr = String.format(java.util.Locale("es", "ES"), "%.1f", it.targetDistanceKm)
                    " Reto fijado: $kmStr kilómetros en ${it.targetDurationMin} minutos."
                }.orEmpty()
                speakCoachingCue("Iniciando caminata $label en modo ${mode.displayName}.$challengePart", startMs, bypassGap = true, flush = true)
            }
        }
    }

    private fun startCollectors(mode: WalkMode, source: TrackingSource) {
        gpsJob?.cancel()
        imuJob?.cancel()
        networkJob?.cancel()
        stepJob?.cancel()
        baroJob?.cancel()
        hrJob?.cancel()
        tickerJob?.cancel()

        heartRateSource.start()

        if (source == TrackingSource.PDR) {
            imuJob = lifecycleScope.launch(Dispatchers.Default) {
                imuSensorSource.imuSamples().collect { sample ->
                    val step = pdrNavigator.onImuSample(sample) ?: return@collect
                    handleAutoPauseTransition(
                        autoPauseDetector.onStep(step.timestampMs, accumulator.isCurrentlyAutoPaused()),
                        step.timestampMs
                    )
                    val output = accumulator.onPdrStep(step) ?: return@collect
                    val enriched = withChallengeEvaluation(output.telemetry, step.timestampMs, speakCue = true)
                    controller.updateTelemetry(enriched)

                    synchronized(bufferLock) {
                        pendingPointsBuffer.add(output.trackPoint)
                    }
                    output.newSplit?.let { split ->
                        launch(Dispatchers.IO) { walkRepository.insertKmSplit(split) }
                        coachingEngine.buildKmSplitCue(mode, split, step.timestampMs, ttsEnabled)?.let { cue ->
                            controller.postCueMessage(cue.message)
                            speakCoachingCue(cue.message, step.timestampMs, bypassGap = true)
                        }
                    }
                    if (activeChallenge == null) {
                        coachingEngine.evaluateSample(
                            mode = mode,
                            cadenceSpm = output.telemetry.currentCadenceSpm,
                            timestampMs = step.timestampMs,
                            ttsEnabled = ttsEnabled,
                            heartRateBpm = output.telemetry.currentHeartRateBpm,
                            maxHrBpm = maxHrBpm,
                            fatigue7d = currentFatigueSnapshot.toDouble(),
                            kmAccumulated = output.telemetry.totalDistanceM / 1000.0
                        )?.let { cue ->
                            controller.postCueMessage(cue.message)
                            speakCoachingCue(cue.message, step.timestampMs)
                        }
                    }
                    if (step.timestampMs - lastDbSyncMs >= DB_FLUSH_INTERVAL_MS) {
                        lastDbSyncMs = step.timestampMs
                        flushPointsAndSnapshot()
                    }
                }
            }
            if (gpsLocationSource.hasLocationPermission()) {
                networkJob = lifecycleScope.launch(Dispatchers.Default) {
                    gpsLocationSource.networkTriangulationUpdates().collect { fix ->
                        accumulator.setLocationProviderName("PDR + Red")
                        val output = accumulator.onNetworkTriangulationFix(fix) ?: return@collect
                        val enriched = withChallengeEvaluation(output.telemetry, fix.timestampMs, speakCue = true)
                        controller.updateTelemetry(enriched)
                        synchronized(bufferLock) {
                            pendingPointsBuffer.add(output.trackPoint)
                        }
                        output.newSplit?.let { split ->
                            launch(Dispatchers.IO) { walkRepository.insertKmSplit(split) }
                            coachingEngine.buildKmSplitCue(mode, split, fix.timestampMs, ttsEnabled)?.let { cue ->
                                controller.postCueMessage(cue.message)
                                speakCoachingCue(cue.message, fix.timestampMs, bypassGap = true)
                            }
                        }
                        if (fix.timestampMs - lastDbSyncMs >= DB_FLUSH_INTERVAL_MS) {
                            lastDbSyncMs = fix.timestampMs
                            flushPointsAndSnapshot()
                        }
                    }
                }
            }
        } else {
            gpsJob = lifecycleScope.launch(Dispatchers.Default) {
                gpsLocationSource.locationUpdates(mode).collect { fix ->
                    accumulator.setLocationProviderName(
                        when (fix.provider) {
                            "fused" -> "Fused"
                            "gnss_fallback" -> "GNSS"
                            "network_fallback" -> "Red/GNSS"
                            else -> fix.provider
                        }
                    )
                    val output = accumulator.onLocationFix(fix) ?: return@collect
                    val enriched = withChallengeEvaluation(output.telemetry, fix.timestampMs, speakCue = true)
                    controller.updateTelemetry(enriched)

                    synchronized(bufferLock) {
                        pendingPointsBuffer.add(output.trackPoint)
                    }

                    output.newSplit?.let { split ->
                        launch(Dispatchers.IO) { walkRepository.insertKmSplit(split) }
                        coachingEngine.buildKmSplitCue(mode, split, fix.timestampMs, ttsEnabled)?.let { cue ->
                            controller.postCueMessage(cue.message)
                            speakCoachingCue(cue.message, fix.timestampMs, bypassGap = true)
                        }
                    }

                    if (activeChallenge == null) {
                        coachingEngine.evaluateSample(
                            mode = mode,
                            cadenceSpm = output.telemetry.currentCadenceSpm,
                            timestampMs = fix.timestampMs,
                            ttsEnabled = ttsEnabled,
                            heartRateBpm = output.telemetry.currentHeartRateBpm,
                            maxHrBpm = maxHrBpm,
                            fatigue7d = currentFatigueSnapshot.toDouble(),
                            kmAccumulated = output.telemetry.totalDistanceM / 1000.0
                        )?.let { cue ->
                            controller.postCueMessage(cue.message)
                            speakCoachingCue(cue.message, fix.timestampMs)
                        }
                    }

                    if (fix.timestampMs - lastDbSyncMs >= DB_FLUSH_INTERVAL_MS) {
                        lastDbSyncMs = fix.timestampMs
                        flushPointsAndSnapshot()
                    }
                }
            }
        }

        stepJob = lifecycleScope.launch(Dispatchers.Default) {
            auxiliarySensorSource.stepEvents().collect { timestampMs ->
                handleAutoPauseTransition(
                    autoPauseDetector.onStep(timestampMs, accumulator.isCurrentlyAutoPaused()),
                    timestampMs
                )
                accumulator.onStepDetected(timestampMs)
            }
        }

        baroJob = lifecycleScope.launch(Dispatchers.Default) {
            auxiliarySensorSource.barometerEvents().collect { (ts, hpa) ->
                accumulator.onBarometerSample(hpa, ts)
            }
        }

        hrJob = lifecycleScope.launch(Dispatchers.Default) {
            heartRateSource.heartRateFlow.collect { sample ->
                accumulator.onHeartRateSample(sample.bpm)
            }
        }

        tickerJob = lifecycleScope.launch(Dispatchers.Default) {
            while (true) {
                delay(1_000L)
                val nowMs = System.currentTimeMillis()
                val cur = accumulator.currentTelemetry()
                if (cur.status == SessionStatus.TRACKING || cur.isAutoPaused) {
                    handleAutoPauseTransition(
                        autoPauseDetector.evaluate(
                            timestampMs = nowMs,
                            speedMps = cur.currentSpeedMps,
                            isCurrentlyAutoPaused = cur.isAutoPaused
                        ),
                        nowMs
                    )
                }
                val telemetry = accumulator.onTick(nowMs)
                val shouldSpeakChallenge = (nowMs - lastChallengeTickMs) >= 5_000L
                if (shouldSpeakChallenge) lastChallengeTickMs = nowMs
                val enriched = withChallengeEvaluation(
                    telemetry = telemetry,
                    timestampMs = nowMs,
                    speakCue = shouldSpeakChallenge && telemetry.status == SessionStatus.TRACKING
                )
                controller.updateTelemetry(enriched)
                if (enriched.status == SessionStatus.TRACKING) {
                    updateNotification(
                        title = "${enriched.mode.displayName} · En marcha",
                        text = "${TelemetryFormatter.formatDuration(enriched.movingDurationSec)} · " +
                            "${TelemetryFormatter.formatDistanceKm(enriched.totalDistanceM)} km · " +
                            "${TelemetryFormatter.formatPace(enriched.currentPaceSecPerKm)} /km",
                        isPaused = false
                    )
                } else if (enriched.isAutoPaused) {
                    updateNotification(
                        title = "${enriched.mode.displayName} · Auto-pausa (semáforo)",
                        text = "${TelemetryFormatter.formatDuration(enriched.movingDurationSec)} · " +
                            "${TelemetryFormatter.formatDistanceKm(enriched.totalDistanceM)} km",
                        isPaused = true
                    )
                }
            }
        }
    }

    private fun handleAutoPauseTransition(transition: AutoPauseTransition, timestampMs: Long) {
        when (transition) {
            AutoPauseTransition.AUTO_PAUSE -> {
                accumulator.autoPause(timestampMs)
                controller.updateTelemetry(accumulator.currentTelemetry())
            }
            AutoPauseTransition.AUTO_RESUME -> {
                accumulator.autoResume(timestampMs)
                controller.updateTelemetry(accumulator.currentTelemetry())
            }
            AutoPauseTransition.NONE -> Unit
        }
    }

    private fun withChallengeEvaluation(
        telemetry: com.caminata.domain.model.LiveTelemetry,
        timestampMs: Long,
        speakCue: Boolean
    ): com.caminata.domain.model.LiveTelemetry {
        var result = telemetry

        // Evaluate turn-by-turn navigation when following a planned/imported route
        val loc = telemetry.currentLatLon
        if (loc != null && turnByTurnNavigator.hasActiveRoute()) {
            turnByTurnNavigator.evaluate(
                userLocation = loc,
                timestampMs = timestampMs,
                ttsEnabled = ttsEnabled && speakCue
            )?.let { navEval ->
                result = result.copy(navigationProgress = navEval.progress)
                navEval.cue?.let { cue ->
                    controller.postCueMessage(cue.message)
                    speakCoachingCue(cue.message, timestampMs, bypassGap = true)
                }
            }
        }

        val challenge = activeChallenge ?: return result
        val evaluation = challengeCoach.evaluate(
            challenge = challenge,
            distanceM = result.totalDistanceM,
            elapsedSec = result.movingDurationSec,
            currentSpeedMps = result.currentSpeedMps,
            currentCadenceSpm = result.currentCadenceSpm,
            timestampMs = timestampMs,
            ttsEnabled = ttsEnabled && speakCue,
            baseStrideMeters = currentStrideMeters
        )
        evaluation.cue?.let { cue ->
            controller.postCueMessage(cue.message)
            speakCoachingCue(cue.message, timestampMs)
        }
        return result.copy(
            activeChallenge = challenge,
            challengeProgress = evaluation.progress
        )
    }

    private fun speakCoachingCue(
        message: String,
        timestampMs: Long,
        bypassGap: Boolean = false,
        flush: Boolean = false
    ) {
        if (!ttsEnabled) return
        if (!bypassGap && lastSpokenCueTimestampMs > 0L && (timestampMs - lastSpokenCueTimestampMs) < MIN_SPEECH_GAP_MS) {
            return
        }
        lastSpokenCueTimestampMs = timestampMs
        offlineTtsCoach.speak(message, flush = flush)
    }

    private fun pauseSession() {
        val now = System.currentTimeMillis()
        autoPauseDetector.reset()
        accumulator.pause(now)
        releaseWakeLock()
        val telemetry = accumulator.currentTelemetry()
        controller.updateTelemetry(telemetry)
        lifecycleScope.launch(Dispatchers.IO) { flushPointsAndSnapshot() }
        updateNotification(
            title = "${telemetry.mode.displayName} · En pausa",
            text = "${TelemetryFormatter.formatDuration(telemetry.movingDurationSec)} · " +
                "${TelemetryFormatter.formatDistanceKm(telemetry.totalDistanceM)} km",
            isPaused = true
        )
    }

    private fun resumeSession() {
        val now = System.currentTimeMillis()
        autoPauseDetector.reset()
        accumulator.resume(now)
        acquireWakeLock()
        val telemetry = accumulator.currentTelemetry()
        controller.updateTelemetry(telemetry)
        updateNotification(
            title = "${telemetry.mode.displayName} · En marcha",
            text = "${TelemetryFormatter.formatDuration(telemetry.movingDurationSec)} · " +
                "${TelemetryFormatter.formatDistanceKm(telemetry.totalDistanceM)} km",
            isPaused = false
        )
    }

    private fun stopAndSaveSession() {
        val sessionId = currentSessionId ?: run {
            stopSelf()
            return
        }
        gpsJob?.cancel()
        imuJob?.cancel()
        networkJob?.cancel()
        stepJob?.cancel()
        baroJob?.cancel()
        hrJob?.cancel()
        tickerJob?.cancel()
        heartRateSource.stop()
        releaseWakeLock()

        val finishedSession = accumulator.finishSession(
            endTimeMs = System.currentTimeMillis(),
            fatigue7dSnapshot = currentFatigueSnapshot
        )
        val finishedMode = currentMode
        val finishedSource = currentTrackingSource
        currentSessionId = null

        lifecycleScope.launch(Dispatchers.IO) {
            flushBufferOnly()
            finishedSession?.let {
                walkRepository.updateSession(it)
                // Opportunistic stride calibration from clean GPS walk summary
                if (finishedSource == TrackingSource.GPS && it.totalDistanceM >= 150f && it.movingDurationSec >= 30 && it.avgCadenceSpm > 60f) {
                    val estimatedSteps = ((it.avgCadenceSpm / 60.0) * it.movingDurationSec).toInt()
                    strideCalibrator.observeSegment(
                        StrideCalibrationSegment(
                            gpsDistanceM = it.totalDistanceM.toDouble(),
                            stepCount = estimatedSteps,
                            durationSec = it.movingDurationSec.toDouble(),
                            avgAccuracyM = 6.0,
                            straightnessRatio = 0.95,
                            accelStdMps2 = 1.0
                        )
                    )
                    mlStateRepository.saveModelState(strideCalibrator.toState())
                }
            }
            if (ttsEnabled) {
                offlineTtsCoach.speak("Sesión finalizada y guardada.")
            }
            controller.onSessionFinished(sessionId, finishedMode, finishedSource)
            ServiceCompat.stopForeground(this@WalkTrackingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun flushPointsAndSnapshot() {
        flushBufferOnly()
        accumulator.buildSnapshotSession(currentFatigueSnapshot)?.let { snapshot ->
            walkRepository.updateSession(snapshot)
        }
    }

    private suspend fun flushBufferOnly() {
        val batch: List<TrackPoint>
        synchronized(bufferLock) {
            if (pendingPointsBuffer.isEmpty()) return
            batch = pendingPointsBuffer.toList()
            pendingPointsBuffer.clear()
        }
        walkRepository.insertTrackPoints(batch)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "caminata:WalkTrackingWakeLock").apply {
            setReferenceCounted(false)
            // Bounded 4-hour safety timeout so battery cannot drain if unexpectedly orphaned
            acquire(4 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) runCatching { it.release() }
        }
    }

    private fun startForegroundCompat(notification: Notification, source: TrackingSource) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasLocPerm = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
            val hasHealthPerm = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACTIVITY_RECOGNITION
            ) == PackageManager.PERMISSION_GRANTED

            var serviceType = 0
            if (hasLocPerm) {
                serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && hasHealthPerm) {
                serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH
            } else if (serviceType == 0 && hasLocPerm) {
                serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String, isPaused: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.notify(NOTIFICATION_ID, buildNotification(title, text, isPaused))
    }

    private fun buildNotification(title: String, text: String, isPaused: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val toggleAction = if (isPaused) {
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_play,
                "Reanudar",
                servicePendingIntent(ACTION_RESUME, 1)
            ).build()
        } else {
            NotificationCompat.Action.Builder(
                android.R.drawable.ic_media_pause,
                "Pausar",
                servicePendingIntent(ACTION_PAUSE, 2)
            ).build()
        }

        val stopAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_close_clear_cancel,
            "Finalizar",
            servicePendingIntent(ACTION_STOP, 3)
        ).build()

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_walk)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .addAction(toggleAction)
            .addAction(stopAction)
            .build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, WalkTrackingService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_tracking_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notif_channel_tracking_desc)
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        releaseWakeLock()
        heartRateSource.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    companion object {
        private const val CHANNEL_ID = "caminata_tracking_channel"
        private const val NOTIFICATION_ID = 1001
        private const val DB_FLUSH_INTERVAL_MS = 10_000L
        private const val MIN_SPEECH_GAP_MS = 20_000L

        const val ACTION_START = "com.caminata.action.START"
        const val ACTION_PAUSE = "com.caminata.action.PAUSE"
        const val ACTION_RESUME = "com.caminata.action.RESUME"
        const val ACTION_STOP = "com.caminata.action.STOP"
        const val ACTION_SET_TTS = "com.caminata.action.SET_TTS"

        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_TRACKING_SOURCE = "extra_tracking_source"
        const val EXTRA_TTS_ENABLED = "extra_tts_enabled"
        const val EXTRA_CHALLENGE_DIST_KM = "extra_challenge_dist_km"
        const val EXTRA_CHALLENGE_DUR_MIN = "extra_challenge_dur_min"

        fun startIntent(
            context: Context,
            mode: WalkMode,
            source: TrackingSource = TrackingSource.GPS,
            challenge: WalkChallenge? = null
        ): Intent =
            Intent(context, WalkTrackingService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MODE, mode.name)
                .putExtra(EXTRA_TRACKING_SOURCE, source.name)
                .apply {
                    if (challenge != null) {
                        putExtra(EXTRA_CHALLENGE_DIST_KM, challenge.targetDistanceKm)
                        putExtra(EXTRA_CHALLENGE_DUR_MIN, challenge.targetDurationMin)
                    }
                }

        fun simpleActionIntent(context: Context, action: String): Intent =
            Intent(context, WalkTrackingService::class.java).setAction(action)

        fun ttsIntent(context: Context, enabled: Boolean): Intent =
            Intent(context, WalkTrackingService::class.java)
                .setAction(ACTION_SET_TTS)
                .putExtra(EXTRA_TTS_ENABLED, enabled)
    }
}
