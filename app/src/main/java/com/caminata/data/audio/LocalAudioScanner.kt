package com.caminata.data.audio

import android.content.ContentUris
import android.content.Context
import android.provider.MediaStore
import com.caminata.domain.model.AudioArmBucket
import com.caminata.domain.model.AudioCategory
import com.caminata.domain.model.AudioTrack
import com.caminata.domain.model.BpmSource
import com.caminata.domain.repository.AudioRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Indexes local audio files via MediaStore without any network access.
 * Infers initial category (MUSIC / PODCAST / AMBIENT) from MediaStore flags and folder/title keywords.
 */
@Singleton
class LocalAudioScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioRepository: AudioRepository
) {
    suspend fun scanAndIndex(): Int = withContext(Dispatchers.IO) {
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.IS_PODCAST,
            MediaStore.Audio.Media.RELATIVE_PATH,
            MediaStore.Audio.Media.DISPLAY_NAME
        )

        val discovered = mutableListOf<AudioTrack>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                "${MediaStore.Audio.Media.DURATION} >= 15000",
                null,
                "${MediaStore.Audio.Media.TITLE} ASC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val podCol = cursor.getColumnIndex(MediaStore.Audio.Media.IS_PODCAST)
                val pathCol = cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                val nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = cursor.getString(titleCol).orEmpty().ifBlank { "Pista $id" }
                    val artist = cursor.getString(artistCol)?.takeIf { it != "<unknown>" && it.isNotBlank() }
                    val durationSec = (cursor.getLong(durCol) / 1000L).toInt().coerceAtLeast(15)
                    val isPodcastFlag = podCol >= 0 && cursor.getInt(podCol) != 0
                    val relPath = if (pathCol >= 0) cursor.getString(pathCol).orEmpty() else ""
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""

                    val category = classifyCategory(isPodcastFlag, title, relPath, displayName, durationSec)
                    val contentUri = ContentUris.withAppendedId(collection, id)

                    val track = AudioTrack(
                        trackId = "ms_$id",
                        mediaUri = contentUri.toString(),
                        title = title,
                        artist = artist,
                        durationSec = durationSec,
                        category = category,
                        bpm = null,
                        bpmSource = BpmSource.UNKNOWN,
                        armBucket = AudioArmBucket.classify(category, null)
                    )
                    discovered.add(track)
                }
            }
        }

        if (discovered.isNotEmpty()) {
            audioRepository.upsertTracks(discovered)
        }
        discovered.size
    }

    private fun classifyCategory(
        isPodcastFlag: Boolean,
        title: String,
        relPath: String,
        displayName: String,
        durationSec: Int
    ): AudioCategory {
        val haystack = "$title $relPath $displayName".lowercase()
        return when {
            isPodcastFlag || haystack.contains("podcast") || haystack.contains("episodio") ||
                haystack.contains("audiobook") || durationSec >= 18 * 60 -> AudioCategory.PODCAST
            haystack.contains("ambient") || haystack.contains("lluvia") || haystack.contains("rain") ||
                haystack.contains("bosque") || haystack.contains("forest") || haystack.contains("naturaleza") ||
                haystack.contains("nature") -> AudioCategory.AMBIENT
            else -> AudioCategory.MUSIC
        }
    }
}
