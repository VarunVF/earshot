package io.github.varunvf.player.data

import android.content.Context
import android.media.MediaScannerConnection
import androidx.core.net.toUri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.jaudiotagger.audio.AudioFile
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton

/** The tags people can change. Empty means the file doesn't have it. */
data class Tags(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArtist: String = "",
    val trackNumber: String = "",
    val year: String = "",
    val genre: String = "",
) {
    fun trimmed() = Tags(
        title.trim(), artist.trim(), album.trim(), albumArtist.trim(), trackNumber.trim(), year.trim(), genre.trim(),
    )
}

/** Something about the file means its tags can't be changed. [message] is for the user. */
class CannotEditException(override val message: String) : Exception()

/**
 * Changes the tags in song files. Works on a copy and checks it before the real file is touched,
 * and puts the original back if it can't be written in full.
 */
class TagEditor(private val context: Context, private val tracks: TrackDao) {

    suspend fun read(track: Track): Tags = withContext(Dispatchers.IO) { onCopy(track) { readTags(open(it)) } }

    /** Returns the song as it is now. Throws a [SecurityException] if Android wants the user asked first. */
    suspend fun write(track: Track, tags: Tags): Track {
        val wanted = tags.trimmed()
        val updated = withContext(Dispatchers.IO + NonCancellable) {
            onCopy(track) { original ->
                val edited = File(original.parentFile, "edited.${original.extension}")
                try {
                    original.copyTo(edited, overwrite = true)
                    change(edited, wanted)
                    replace(track, original, edited)
                    track.copy(
                        title = wanted.title.ifEmpty { track.title },
                        artist = wanted.artist.ifEmpty { null },
                        album = wanted.album.ifEmpty { null },
                        albumArtist = wanted.albumArtist.ifEmpty { null },
                        trackNumber = wanted.trackNumber.substringBefore('/').trim().toIntOrNull()?.let { number ->
                            // Keeps the disc, which is stored in the thousands.
                            (track.trackNumber ?: 0) / 1000 * 1000 + number
                        },
                        year = wanted.year.take(4).toIntOrNull(),
                        genre = wanted.genre.ifEmpty { null },
                        sizeBytes = edited.length(),
                    )
                } finally {
                    edited.delete()
                }
            }
        }
        tracks.updateTags(
            updated.id, updated.title, updated.artist, updated.album, updated.albumArtist,
            updated.trackNumber, updated.year, updated.genre, updated.sizeBytes,
        )
        // Tells Android's own index, which other apps and the next scan read.
        updated.path?.takeIf { it.startsWith("/") }?.let { MediaScannerConnection.scanFile(context, arrayOf(it), null, null) }
        return updated
    }

    private fun <T> onCopy(track: Track, work: (File) -> T): T {
        if (track.isMissing) throw CannotEditException("This song's file is missing")
        val ending = ending(track)
        val folder = File(context.cacheDir, "tags-${System.nanoTime()}").apply { mkdirs() }
        try {
            val copy = File(folder, "original.$ending")
            val input = context.contentResolver.openInputStream(track.uri.toUri()) ?: throw IOException("Couldn't open the song")
            input.use { from -> copy.outputStream().use { from.copyTo(it) } }
            return work(copy)
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun replace(track: Track, original: File, edited: File) {
        val uri = track.uri.toUri()
        fun put(file: File) {
            val pipe = context.contentResolver.openFileDescriptor(uri, "rwt") ?: throw IOException("Couldn't open the song")
            pipe.use { descriptor ->
                FileOutputStream(descriptor.fileDescriptor).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    descriptor.fileDescriptor.sync()
                }
            }
        }
        try {
            put(edited)
        } catch (e: IOException) {
            // Out of space, most likely. The original is known to fit.
            put(original)
            throw e
        }
    }

    companion object {
        private val endings = mapOf(
            "audio/mpeg" to "mp3",
            "audio/mp4" to "m4a",
            "audio/x-m4a" to "m4a",
            "audio/m4a" to "m4a",
            "audio/flac" to "flac",
            "audio/x-flac" to "flac",
            "audio/ogg" to "ogg",
            "application/ogg" to "ogg",
        )

        init {
            TagOptionSingleton.getInstance().isAndroid = true
            Logger.getLogger("org.jaudiotagger").level = Level.OFF
        }

        private fun ending(track: Track): String {
            val fromName = track.path?.substringAfterLast('.', "")?.lowercase()
            return fromName?.takeIf { it in endings.values } ?: endings[track.mimeType]
                ?: throw CannotEditException("Earshot can change tags in MP3, M4A, FLAC and Ogg Vorbis files, not this kind")
        }

        private fun open(file: File): AudioFile = try {
            AudioFileIO.read(file)
        } catch (e: Exception) {
            throw CannotEditException("This file's tags can't be read, so Earshot won't change them")
        }

        fun readTags(file: AudioFile): Tags {
            val tag = file.tag ?: return Tags()
            fun text(key: FieldKey) = runCatching { tag.getFirst(key) }.getOrNull().orEmpty()
            return Tags(
                title = text(FieldKey.TITLE),
                artist = text(FieldKey.ARTIST),
                album = text(FieldKey.ALBUM),
                albumArtist = text(FieldKey.ALBUM_ARTIST),
                trackNumber = text(FieldKey.TRACK),
                year = text(FieldKey.YEAR),
                genre = text(FieldKey.GENRE),
            )
        }

        /** Changes [file], leaving tags that stay the same alone, then reads it back to check. */
        fun change(file: File, wanted: Tags) {
            val audio = open(file)
            val before = readTags(audio)
            val seconds = audio.audioHeader.trackLength
            val tag = audio.tagOrCreateAndSetDefault
            fun set(key: FieldKey, old: String, new: String) {
                if (old.trim() == new) return
                if (new.isEmpty()) tag.deleteField(key) else tag.setField(key, new)
            }
            set(FieldKey.TITLE, before.title, wanted.title)
            set(FieldKey.ARTIST, before.artist, wanted.artist)
            set(FieldKey.ALBUM, before.album, wanted.album)
            set(FieldKey.ALBUM_ARTIST, before.albumArtist, wanted.albumArtist)
            set(FieldKey.TRACK, before.trackNumber, wanted.trackNumber)
            set(FieldKey.YEAR, before.year, wanted.year)
            set(FieldKey.GENRE, before.genre, wanted.genre)
            audio.commit()

            val after = open(file)
            val same = readTags(after).trimmed().let { it.title == wanted.title && it.artist == wanted.artist && it.album == wanted.album }
            if (!same || after.audioHeader.trackLength != seconds) {
                throw CannotEditException("The changed file didn't come out right, so the song was left as it was")
            }
        }
    }
}
