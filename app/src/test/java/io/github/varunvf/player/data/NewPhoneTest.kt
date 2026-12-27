package io.github.varunvf.player.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Android's own backup, or a transfer to a new phone, brings the database but not the songs or anything in the no-backup folder. */
@RunWith(AndroidJUnit4::class)
class NewPhoneTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var noticed = 0

    private fun open(work: suspend (AppDatabase) -> Unit) {
        val db = AppDatabase.build(context) { noticed++ }
        runBlocking { work(db) }
        db.close()
    }

    @Test
    fun `scores without a recording have no file to wait for`() {
        val score = track(1, "Etude", path = null, uri = SCORE_PREFIX + "a", source = SOURCE_SCORE)
        open { db -> db.trackDao().insertAll(listOf(score)) }
        File(context.noBackupFilesDir, "library").delete()
        open { db -> assertEquals(score, db.trackDao().get(1)) }
    }

    @Test
    fun `songs wait for their files on a new phone`() {
        open { db ->
            db.trackDao().insertAll(
                listOf(track(1, "Tide"), track(2, "Lune", path = "Lune.mp3", uri = "content://files/Lune.mp3", source = SOURCE_PICKED)),
            )
            db.noteDao().save(Note(trackId = 1, positionMs = null, text = "Capo 2", createdAt = 1))
        }
        open { db -> assertEquals(listOf(false, false), db.trackDao().getAll().map { it.isMissing }) }
        assertEquals(0, noticed)

        File(context.noBackupFilesDir, "library").delete()
        open { db ->
            assertEquals(listOf(true, true), db.trackDao().getAll().map { it.isMissing })
            // Another song has the address that Tide had. Tide's own file is found by where it is.
            val library = LibraryRepository(context, db) { listOf(found(1, "Harbour"), found(9, "Tide")) }
            library.checkForChanges(skipShortClips = false)
            assertEquals("content://media/9", db.trackDao().get(1)?.uri)
            assertEquals("Capo 2", db.noteDao().getAll().single().text)
        }
        // A widget can open the library before the user opens Earshot, so it keeps saying so until they've been asked.
        open { db -> assertEquals(false, db.trackDao().get(1)?.isMissing) }
        assertEquals(2, noticed)
        AppDatabase.songsToFind(context).delete()
        open { db -> assertEquals(false, db.trackDao().get(1)?.isMissing) }
        assertEquals(2, noticed)
    }
}
