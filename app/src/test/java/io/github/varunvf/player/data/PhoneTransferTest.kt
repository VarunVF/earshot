package io.github.varunvf.player.data

import android.content.Context
import android.content.res.XmlResourceParser
import androidx.annotation.XmlRes
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.R
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Moves the library to a new phone the way that Android's own transfer does, which copies only the files that the rules name. */
@RunWith(AndroidJUnit4::class)
class PhoneTransferTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** The database files that a transfer takes. The tag [within] holds the rules, on Android 12 and newer. */
    private fun databaseFiles(@XmlRes rules: Int, within: String): List<String> = buildList {
        var inside = false
        context.resources.getXml(rules).use { xml ->
            while (xml.next() != XmlResourceParser.END_DOCUMENT) {
                if (xml.name == within) inside = xml.eventType == XmlResourceParser.START_TAG
                if (!inside || xml.eventType != XmlResourceParser.START_TAG || xml.name != "include") continue
                if (xml.getAttributeValue(null, "domain") == "database") add(xml.getAttributeValue(null, "path"))
            }
        }
    }

    private fun move(@XmlRes rules: Int, within: String) = runBlocking {
        context.deleteDatabase(AppDatabase.FILE_NAME)
        val old = AppDatabase.build(context)
        old.trackDao().insertAll(listOf(track(1, "Tide")))
        old.noteDao().save(Note(trackId = 1, positionMs = null, text = "Capo 2", createdAt = 1))
        old.playlistDao().create(Playlist(name = "Evening", createdAt = 1), listOf(1))

        // Android ends the app before it copies anything, so the database is never closed.
        val folder = context.getDatabasePath(AppDatabase.FILE_NAME).parentFile!!
        val copies = databaseFiles(rules, within).map { File(folder, it) }.filter { it.exists() }.associate { it.name to it.readBytes() }
        old.close()
        context.deleteDatabase(AppDatabase.FILE_NAME)
        for ((name, bytes) in copies) File(folder, name).writeBytes(bytes)

        val new = AppDatabase.build(context)
        assertEquals(listOf("Capo 2"), new.noteDao().getAll().map { it.text })
        assertEquals(listOf("Evening"), new.playlistDao().getAll().map { it.name })
        new.close()
    }

    @Test
    fun everythingMovesOnAndroid12AndNewer() = move(R.xml.data_extraction_rules, "device-transfer")

    @Test
    fun everythingMovesOnOlderAndroid() = move(R.xml.backup_rules, "full-backup-content")
}
