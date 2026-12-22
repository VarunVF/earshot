package io.github.varunvf.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderClassifierTest {
    @Test
    fun rootIsTopLevelFolder() {
        assertEquals("Music", FolderClassifier.root("Music/Kavi/Low Pressure"))
        assertEquals("Download", FolderClassifier.root("Download"))
        assertEquals("", FolderClassifier.root(""))
    }

    @Test
    fun appFoldersUnderAndroidMediaStayApart() {
        assertEquals(
            "Android/media/com.whatsapp",
            FolderClassifier.root("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio"),
        )
    }

    @Test
    fun flagsCommonNonMusicFolders() {
        assertTrue(FolderClassifier.looksLikeNotMusic("Android/media/com.whatsapp", 10, 0))
        assertTrue(FolderClassifier.looksLikeNotMusic("Recordings", 10, 0))
        assertTrue(FolderClassifier.looksLikeNotMusic("Call recordings", 10, 0))
        assertTrue(FolderClassifier.looksLikeNotMusic("Ringtones", 10, 0))
        assertFalse(FolderClassifier.looksLikeNotMusic("Music", 100, 3))
        assertFalse(FolderClassifier.looksLikeNotMusic("Download", 20, 2))
    }

    @Test
    fun flagsFoldersOfMostlyShortClips() {
        assertTrue(FolderClassifier.looksLikeNotMusic("Misc", 10, 8))
        assertFalse(FolderClassifier.looksLikeNotMusic("Misc", 2, 2)) // Too few files to judge.
    }

    @Test
    fun folderFromAbsolutePathStripsStorageAndFileName() {
        assertEquals("Music/Album", FolderClassifier.folderFromAbsolutePath("/storage/emulated/0/Music/Album/01.mp3"))
        assertEquals("Music", FolderClassifier.folderFromAbsolutePath("/storage/1A2B-3C4D/Music/song.flac"))
        assertEquals("", FolderClassifier.folderFromAbsolutePath("/storage/emulated/0/song.mp3"))
        assertEquals("", FolderClassifier.folderFromAbsolutePath(null))
    }

    @Test
    fun formatsDurations() {
        assertEquals("3:05", formatDuration(185_000))
        assertEquals("1:02:03", formatDuration(3_723_000))
        assertEquals("–", formatDuration(0))
    }
}
