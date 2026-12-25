package com.caminata.data.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.caminata.domain.ml.PcmBpmEstimator
import com.caminata.domain.model.BpmSource
import com.caminata.domain.repository.AudioRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.nio.ByteOrder
import kotlin.math.min

@EntryPoint
@InstallIn(SingletonComponent::class)
interface BpmWorkerEntryPoint {
    fun audioRepository(): AudioRepository
}

/**
 * Background WorkManager job that decodes a short central PCM window (~20 s) of local music
 * files lacking BPM metadata and estimates tempo offline via PcmBpmEstimator.
 */
class BpmAnalysisWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            BpmWorkerEntryPoint::class.java
        )
        val audioRepository = entryPoint.audioRepository()
        val pending = audioRepository.getTracksNeedingBpm()

        for (track in pending.take(25)) {
            if (isStopped) break
            val decoded = decodeCentralPcmWindow(Uri.parse(track.mediaUri), windowSec = 20) ?: continue
            val (samples, sampleRate) = decoded
            val estimatedBpm = PcmBpmEstimator.estimateBpm(samples, sampleRateHz = sampleRate)
            if (estimatedBpm != null) {
                audioRepository.updateTrackBpm(track.trackId, estimatedBpm, BpmSource.PCM_AUTO)
            }
        }
        return Result.success()
    }

    private fun decodeCentralPcmWindow(uri: Uri, windowSec: Int): Pair<ShortArray, Int>? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(applicationContext, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44_100
            }
            val channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                2
            }
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }

            extractor.selectTrack(audioTrackIndex)
            if (durationUs > 25_000_000L) {
                extractor.seekTo(durationUs / 3L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            // Downsample on-the-fly to ~11 kHz mono to keep memory minimal
            val downsampleStep = (sampleRate / 11_025).coerceAtLeast(1)
            val targetSampleRate = sampleRate / downsampleStep
            val maxSamples = targetSampleRate * windowSec
            val output = ShortArray(maxSamples)
            var outCount = 0

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var iterations = 0

            while (!outputDone && outCount < maxSamples && iterations < 1_500) {
                iterations++
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx) ?: continue
                        val read = extractor.readSampleData(buf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 5_000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && bufferInfo.size > 0) {
                        outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        val shortBuf = outBuf.asShortBuffer()
                        val frameCount = shortBuf.remaining() / channels.coerceAtLeast(1)
                        var i = 0
                        while (i < frameCount && outCount < maxSamples) {
                            var sum = 0
                            for (c in 0 until channels.coerceAtLeast(1)) {
                                sum += shortBuf.get(i * channels + c).toInt()
                            }
                            output[outCount++] = (sum / channels.coerceAtLeast(1)).toShort()
                            i += downsampleStep
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }

            if (outCount < targetSampleRate * 4) return null
            output.copyOf(min(outCount, maxSamples)) to targetSampleRate
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "caminata_bpm_analysis"

        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<BpmAnalysisWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
