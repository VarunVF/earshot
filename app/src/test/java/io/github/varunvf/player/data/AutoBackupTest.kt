package io.github.varunvf.player.data

import android.app.job.JobScheduler
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.score.ScoreShelf
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutoBackupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settings = SettingsStore(context)
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val repository = BackupRepository(
        context,
        database,
        settings,
        CustomCovers(context, database.trackDao(), File(context.filesDir, "test-covers")),
        ScoreShelf(context, database.scoreDao(), database.tuningDao(), File(context.filesDir, "test-scores")),
    )
    private val storage = FolderProvider(File(context.filesDir, "Earshot"))
    private var time = 1_800_000_000_000
    private val backups = AutoBackup(context, repository, settings) { time }
    private val job get() = context.getSystemService(JobScheduler::class.java).getPendingJob(AutoBackup.JOB)

    @Before
    fun addASong() = runBlocking {
        storage.register(context)
        settings.setAutoBackup(null)
        database.trackDao().insertAll(listOf(track(1, "Tide")))
    }

    @After
    fun close() = database.close()

    private suspend fun state() = checkNotNull(backups.state.first())

    private suspend fun nextDay(note: String? = null) {
        time += TimeUnit.DAYS.toMillis(1)
        if (note != null) database.noteDao().save(Note(trackId = 1, positionMs = null, text = note, createdAt = 1))
    }

    @Test
    fun savesWhenSomethingChangedAndDeletesOnlyItsOwnOlderBackups() = runBlocking {
        File(storage.folder, "earshot-2020-01-01.backup").writeText("the user's own")
        assertNull(backups.turnOn(FolderProvider.TREE))
        assertEquals("Documents/Earshot", state().folderName)
        assertEquals(2, storage.names.size)
        val first = time
        assertTrue(checkNotNull(job).isPersisted)

        nextDay()
        assertNull(backups.run())
        assertEquals(2, storage.names.size)
        assertEquals(first to time, state().savedAt to state().checkedAt)

        repeat(6) {
            nextDay("Note $it")
            assertNull(backups.run())
        }
        assertEquals(AutoBackup.KEEP + 1, storage.names.size)
        assertTrue("earshot-2020-01-01.backup" in storage.names)
        assertEquals(time, state().savedAt)

        // The newest has everything in it.
        database.noteDao().getAll().forEach { database.noteDao().delete(it.id) }
        assertEquals(6, repository.restore(Uri.parse(state().files.last())).notes)

        // One that the user deleted is made again.
        File(storage.folder, storage.names.last()).delete()
        nextDay()
        assertNull(backups.run())
        assertEquals(time, state().savedAt)
        assertEquals(AutoBackup.KEEP + 1, storage.names.size)

        backups.turnOff()
        assertNull(backups.state.first())
        assertNull(job)
        assertEquals(AutoBackup.KEEP + 1, storage.names.size)
    }

    @Test
    fun saysWhenABackupFailsAndKeepsTheEarlierOnes() = runBlocking {
        backups.turnOn(FolderProvider.TREE)
        val good = storage.names
        val savedAt = state().savedAt

        // The file comes out empty, so it doesn't count and doesn't stay.
        storage.broken = true
        nextDay("Capo 2")
        assertEquals(BackupProblem.Other, backups.run())
        assertEquals(BackupProblem.Other to savedAt, state().problem to state().savedAt)
        assertEquals(good, storage.names)
        assertNull(state().unfinished)

        // Opening Earshot tries again, even on the same day.
        storage.broken = false
        backups.catchUp()
        assertNull(state().problem)
        assertEquals(2, storage.names.size)

        storage.folder.deleteRecursively()
        assertEquals(BackupProblem.FolderGone, backups.run())
        storage.folder.mkdirs()
        assertNull(backups.run())
        assertEquals(1, storage.names.size)
    }

    @Test
    fun clearsAwayABackupThatWasCutShort() = runBlocking {
        backups.turnOn(FolderProvider.TREE)
        val whole = storage.names.single()
        File(storage.folder, "earshot-auto-cut.backup").writeText("half")
        val cut = state().files.single().replace(whole, "earshot-auto-cut.backup")
        settings.setAutoBackup(state().copy(unfinished = cut))
        assertNull(backups.run())
        assertEquals(listOf(whole), storage.names)
        assertNull(state().unfinished)
    }

    @Test
    fun openingEarshotCatchesUpOnlyAfterADay() = runBlocking {
        backups.catchUp()
        assertNull(job)
        backups.turnOn(FolderProvider.TREE)
        database.noteDao().save(Note(trackId = 1, positionMs = null, text = "Capo 2", createdAt = 1))
        backups.catchUp()
        assertEquals(1, storage.names.size)
        nextDay()
        backups.catchUp()
        assertEquals(2, storage.names.size)
        assertNotNull(job)
    }

    /** Android's own backup brings the settings back without the scores, which only the earlier backups have. */
    @Test
    fun keepsTheBackupsFromBeforeEarshotWasPutBack() = runBlocking {
        backups.turnOn(FolderProvider.TREE)
        val before = storage.names.single()
        context.contentResolver.releasePersistableUriPermission(
            FolderProvider.TREE,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        nextDay()
        assertNull(backups.turnOn(FolderProvider.TREE))
        assertTrue(context.contentResolver.persistedUriPermissions.any { it.uri == FolderProvider.TREE && it.isWritePermission })
        repeat(6) {
            nextDay("Note $it")
            assertNull(backups.run())
        }
        assertTrue(before in storage.names)
    }

    @Test
    fun theFolderStaysOutOfBackups() = runBlocking {
        backups.turnOn(FolderProvider.TREE)
        val file = Uri.parse(state().files.single())
        backups.turnOff()
        repository.restore(file)
        assertNull(backups.state.first())
    }
}
