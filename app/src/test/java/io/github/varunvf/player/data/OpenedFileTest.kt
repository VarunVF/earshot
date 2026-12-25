package io.github.varunvf.player.data

import android.net.Uri
import android.os.Environment
import androidx.core.net.toUri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** The ways file managers say which file they mean. */
@RunWith(AndroidJUnit4::class)
class OpenedFileTest {
    private val storage = Environment.getExternalStorageDirectory().path
    private val library = listOf(song(1, "Tide", "Music/Kavi"), song(2, "Lune", "Music/Mira"), song(3, "Lune", "Download"))

    private fun song(id: Long, title: String, folder: String) = track(
        id, title, folder = folder, path = "$storage/$folder/$title.mp3", uri = "content://media/external/audio/media/${id + 40}",
        sizeBytes = if (title == "Lune") 500 else 900,
    ).copy(mediaStoreId = id + 40)

    private fun find(uri: String, name: String? = null, size: Long = 0) = OpenedFile(uri.toUri(), name, size).findIn(library)?.id

    @Test
    fun findsSongsByTheirNumberInTheMediaIndex() {
        assertEquals(1L, find("content://media/external/audio/media/41"))
        assertEquals(1L, find("content://media/external/file/41", "Tide.mp3", 900))
        assertEquals(1L, find("content://0@media/external_primary/audio/media/41"))
        assertEquals(1L, find("content://com.android.providers.media.documents/document/audio%3A41"))
        assertEquals(1L, find("content://com.android.providers.downloads.documents/document/msf%3A41"))
        // Its details were edited, which changed its size.
        assertEquals(1L, find("content://media/external/audio/media/41", "Tide.mp3", 950))
    }

    @Test
    fun doesNotTakeAnotherFileForTheSong() {
        // The number has gone to another file since.
        assertEquals(null, find("content://media/external/audio/media/41", "Memo.m4a", 77))
        // Android's own sounds are numbered separately.
        assertEquals(null, find("content://media/internal/audio/media/41"))
        assertEquals(null, find("content://files/41", "Tide.mp3", 77))
        assertEquals(null, find("content://files/41"))
    }

    @Test
    fun findsSongsByWhereTheyAre() {
        assertEquals(3L, find("content://com.android.externalstorage.documents/document/primary%3ADownload%2FLune.mp3", "Lune.mp3", 500))
        val inDownloads = "content://com.android.providers.downloads.documents/document/"
        assertEquals(2L, find(inDownloads + Uri.encode("raw:$storage/Music/Mira/Lune.mp3")))
        assertEquals(1L, find("file://$storage/Music/Kavi/Tide.mp3", "Tide.mp3", 900))
    }

    @Test
    fun findsSongsByNameAndSizeWhenTheAddressSaysNothing() {
        assertEquals(1L, find("content://com.example.files/12345", "Tide.mp3", 900))
        // Two copies of the same file.
        assertEquals(2L, find("content://com.example.files/storage/Music/Mira/Lune.mp3", "Lune.mp3", 500))
        assertEquals(3L, find("content://com.example.files/storage/Download/Lune.mp3", "Lune.mp3", 500))
    }

    @Test
    fun leavesOutSongsWhoseFileIsGone() {
        val gone = library.map { it.copy(uri = "$MISSING_PREFIX${it.id}") }
        assertEquals(null, OpenedFile("content://files/1".toUri(), "Tide.mp3", 900).findIn(gone))
    }
}
