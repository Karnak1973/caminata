package com.caminata.data.local

import com.caminata.data.local.entity.AudioTrackEntity
import com.caminata.data.local.entity.CachedRoutePoiEntity
import com.caminata.data.local.entity.MlModelStateEntity
import com.caminata.data.local.entity.OfflineRegionEntity
import com.caminata.data.local.entity.SessionAudioEventEntity
import com.caminata.data.local.entity.UserProfileEntity
import com.caminata.data.local.entity.WalkKmSplitEntity
import com.caminata.data.local.entity.WalkSessionEntity
import com.caminata.data.local.entity.WalkTrackPointEntity
import com.caminata.domain.model.AudioArmBucket
import com.caminata.domain.model.AudioCategory
import com.caminata.domain.model.AudioTrack
import com.caminata.domain.model.BpmSource
import com.caminata.domain.model.CachedRoutePoi
import com.caminata.domain.model.KmSplit
import com.caminata.domain.model.MlModelState
import com.caminata.domain.model.OfflineRegion
import com.caminata.domain.model.PoiSource
import com.caminata.domain.model.PoiType
import com.caminata.domain.model.SessionAudioEvent
import com.caminata.domain.model.TrackPoint
import com.caminata.domain.model.TrackingSource
import com.caminata.domain.model.UserProfile
import com.caminata.domain.model.WalkMode
import com.caminata.domain.model.WalkSession

fun UserProfileEntity.toDomain(): UserProfile = UserProfile(
    id = id,
    heightCm = heightCm,
    weightKg = weightKg,
    ageYears = ageYears,
    maxHrBpm = maxHrBpm,
    preferredMode = WalkMode.fromStored(preferredMode),
    preferredTtsIntervalSec = preferredTtsIntervalSec,
    updatedAtMs = updatedAtMs
)

fun UserProfile.toEntity(): UserProfileEntity = UserProfileEntity(
    id = id,
    heightCm = heightCm,
    weightKg = weightKg,
    ageYears = ageYears,
    maxHrBpm = maxHrBpm,
    preferredMode = preferredMode.name,
    preferredTtsIntervalSec = preferredTtsIntervalSec,
    updatedAtMs = updatedAtMs
)

fun WalkSessionEntity.toDomain(): WalkSession = WalkSession(
    sessionId = sessionId,
    profileId = profileId,
    mode = WalkMode.fromStored(mode),
    trackingSource = TrackingSource.fromStored(trackingSource),
    startTimeMs = startTimeMs,
    endTimeMs = endTimeMs,
    totalDistanceM = totalDistanceM,
    movingDurationSec = movingDurationSec,
    avgCadenceSpm = avgCadenceSpm,
    elevationGainM = elevationGainM,
    elevationLossM = elevationLossM,
    perceivedEffort = perceivedEffort,
    audioRating = audioRating,
    fatigue7dSnapshot = fatigue7dSnapshot,
    notes = notes
)

fun WalkSession.toEntity(): WalkSessionEntity = WalkSessionEntity(
    sessionId = sessionId,
    profileId = profileId,
    mode = mode.name,
    trackingSource = trackingSource.name,
    startTimeMs = startTimeMs,
    endTimeMs = endTimeMs,
    totalDistanceM = totalDistanceM,
    movingDurationSec = movingDurationSec,
    avgCadenceSpm = avgCadenceSpm,
    elevationGainM = elevationGainM,
    elevationLossM = elevationLossM,
    perceivedEffort = perceivedEffort,
    audioRating = audioRating,
    fatigue7dSnapshot = fatigue7dSnapshot,
    notes = notes
)

fun WalkTrackPointEntity.toDomain(): TrackPoint = TrackPoint(
    pointId = pointId,
    sessionId = sessionId,
    timestampMs = timestampMs,
    source = TrackingSource.fromStored(source),
    lat = lat,
    lon = lon,
    accuracyM = accuracyM,
    relXM = relXM,
    relYM = relYM,
    speedMps = speedMps,
    altitudeM = altitudeM,
    headingDeg = headingDeg,
    cadenceSpm = cadenceSpm,
    heartRateBpm = heartRateBpm,
    rejectedOutlier = rejectedOutlier != 0
)

fun TrackPoint.toEntity(): WalkTrackPointEntity = WalkTrackPointEntity(
    pointId = pointId,
    sessionId = sessionId,
    timestampMs = timestampMs,
    source = source.name,
    lat = lat,
    lon = lon,
    accuracyM = accuracyM,
    relXM = relXM,
    relYM = relYM,
    speedMps = speedMps,
    altitudeM = altitudeM,
    headingDeg = headingDeg,
    cadenceSpm = cadenceSpm,
    heartRateBpm = heartRateBpm,
    rejectedOutlier = if (rejectedOutlier) 1 else 0
)

fun WalkKmSplitEntity.toDomain(): KmSplit = KmSplit(
    splitId = splitId,
    sessionId = sessionId,
    kmIndex = kmIndex,
    durationSec = durationSec,
    avgSpeedMps = avgSpeedMps,
    avgCadenceSpm = avgCadenceSpm,
    elevGainM = elevGainM,
    elevLossM = elevLossM,
    avgGrade = avgGrade,
    avgHrBpm = avgHrBpm
)

fun KmSplit.toEntity(): WalkKmSplitEntity = WalkKmSplitEntity(
    splitId = splitId,
    sessionId = sessionId,
    kmIndex = kmIndex,
    durationSec = durationSec,
    avgSpeedMps = avgSpeedMps,
    avgCadenceSpm = avgCadenceSpm,
    elevGainM = elevGainM,
    elevLossM = elevLossM,
    avgGrade = avgGrade,
    avgHrBpm = avgHrBpm
)

fun MlModelStateEntity.toDomain(): MlModelState = MlModelState(
    modelKey = modelKey,
    schemaVersion = schemaVersion,
    featureDim = featureDim,
    forgettingFactor = forgettingFactor,
    weightsBytes = weightsBytes,
    covMatrixBytes = covMatrixBytes,
    extraStatsBytes = extraStatsBytes,
    updateCount = updateCount,
    lastUpdatedMs = lastUpdatedMs
)

fun MlModelState.toEntity(): MlModelStateEntity = MlModelStateEntity(
    modelKey = modelKey,
    schemaVersion = schemaVersion,
    featureDim = featureDim,
    forgettingFactor = forgettingFactor,
    weightsBytes = weightsBytes,
    covMatrixBytes = covMatrixBytes,
    extraStatsBytes = extraStatsBytes,
    updateCount = updateCount,
    lastUpdatedMs = lastUpdatedMs
)

fun AudioTrackEntity.toDomain(): AudioTrack = AudioTrack(
    trackId = trackId,
    mediaUri = mediaUri,
    title = title,
    artist = artist,
    durationSec = durationSec,
    category = AudioCategory.fromStored(category),
    bpm = bpm,
    bpmSource = BpmSource.fromStored(bpmSource),
    armBucket = AudioArmBucket.fromStored(armBucket),
    userExcluded = userExcluded != 0,
    lastPlayedMs = lastPlayedMs
)

fun AudioTrack.toEntity(): AudioTrackEntity = AudioTrackEntity(
    trackId = trackId,
    mediaUri = mediaUri,
    title = title,
    artist = artist,
    durationSec = durationSec,
    category = category.name,
    bpm = bpm,
    bpmSource = bpmSource.name,
    armBucket = armBucket.name,
    userExcluded = if (userExcluded) 1 else 0,
    lastPlayedMs = lastPlayedMs
)

fun SessionAudioEventEntity.toDomain(): SessionAudioEvent = SessionAudioEvent(
    eventId = eventId,
    sessionId = sessionId,
    trackId = trackId,
    armBucket = AudioArmBucket.fromStored(armBucket),
    contextVecBytes = contextVecBytes,
    completionRatio = completionRatio,
    cadenceAdherence = cadenceAdherence,
    computedReward = computedReward,
    startedAtMs = startedAtMs
)

fun SessionAudioEvent.toEntity(): SessionAudioEventEntity = SessionAudioEventEntity(
    eventId = eventId,
    sessionId = sessionId,
    trackId = trackId,
    armBucket = armBucket.name,
    contextVecBytes = contextVecBytes,
    completionRatio = completionRatio,
    cadenceAdherence = cadenceAdherence,
    computedReward = computedReward,
    startedAtMs = startedAtMs
)

fun OfflineRegionEntity.toDomain(): OfflineRegion = OfflineRegion(
    regionId = regionId,
    displayName = displayName,
    minLat = minLat,
    minLon = minLon,
    maxLat = maxLat,
    maxLon = maxLon,
    pmtilesPath = pmtilesPath,
    graphhopperDir = graphhopperDir,
    demDir = demDir,
    sizeBytes = sizeBytes,
    installedAtMs = installedAtMs
)

fun OfflineRegion.toEntity(): OfflineRegionEntity = OfflineRegionEntity(
    regionId = regionId,
    displayName = displayName,
    minLat = minLat,
    minLon = minLon,
    maxLat = maxLat,
    maxLon = maxLon,
    pmtilesPath = pmtilesPath,
    graphhopperDir = graphhopperDir,
    demDir = demDir,
    sizeBytes = sizeBytes,
    installedAtMs = installedAtMs
)

fun CachedRoutePoiEntity.toDomain(): CachedRoutePoi = CachedRoutePoi(
    poiId = poiId,
    regionId = regionId,
    poiType = PoiType.fromStored(poiType),
    name = name,
    lat = lat,
    lon = lon,
    latBucket = latBucket,
    lonBucket = lonBucket,
    estDistanceM = estDistanceM,
    source = PoiSource.fromStored(source),
    geometryGeoJson = geometryGeoJson,
    cachedAtMs = cachedAtMs,
    expiresAtMs = expiresAtMs
)

fun CachedRoutePoi.toEntity(): CachedRoutePoiEntity = CachedRoutePoiEntity(
    poiId = poiId,
    regionId = regionId,
    poiType = poiType.name,
    name = name,
    lat = lat,
    lon = lon,
    latBucket = latBucket,
    lonBucket = lonBucket,
    estDistanceM = estDistanceM,
    source = source.name,
    geometryGeoJson = geometryGeoJson,
    cachedAtMs = cachedAtMs,
    expiresAtMs = expiresAtMs
)
