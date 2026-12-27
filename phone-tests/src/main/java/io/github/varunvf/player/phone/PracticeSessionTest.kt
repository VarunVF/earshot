package io.github.varunvf.player.phone

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.phone.Phone.Companion.DOWNLOADS
import io.github.varunvf.player.phone.Phone.Companion.LONG_MS
import io.github.varunvf.player.phone.Phone.Companion.containing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What someone does when they sit down to practise a song, from tuning up to playing along with a score. */
@RunWith(AndroidJUnit4::class)
class PracticeSessionTest {
    @get:Rule
    val phone = Phone()

    @Test
    fun tunesUp() = with(phone) {
        openWithSongs()
        tap("Tuner")
        allow()
        see("Pitch of A, 440 Hz")
        pause(3_000) // Listens for a while.
        picture("tuner")
        tap("Any instrument")
        see("Hear the A")
        tap("Bass")
        tap("Guitar")
        tap("Hear the E string")
        pause(1_000)
        tap("Stop the note")
        tap("Pitch of A: less")
        see("Pitch of A, 439 Hz")
        back()

        tap("Metronome")
        tap("Start")
        pause(3_000)
        tap("Tempo: more")
        tap("Triplets")
        tap("Beat 2")
        picture("metronome")
        tap("Stop")
        see("Start")
        checkRunning()
    }

    @Test
    fun loopsAPartSlowly() = with(phone) {
        openWithSongs()
        openPlayer()
        tap("Practice")
        see("Repeating the whole song", LONG_MS)
        tap("Start here (A)")
        pause(3_000)
        tap("End here (B)")
        see("Looping your part")
        see(containing("Repeat 2"), LONG_MS)
        picture("loop")

        tap("Save the loop as a section")
        type("Intro")
        tap("Save")
        see("Looping Intro")
        tap("Speed: less")
        see("Speed, 95%")
        flip("Speed trainer")
        scrollTo("Up to: more")
        see("Up to: more")
        tap("Key: less")
        scrollTo("Key, −1")
        see("Key, −1")
        flip("Count-in")
        scrollTo("Clicks: more")
        see("Clicks: more")
        see("Pause")
        pause(5_000)
        picture("settings")

        // It's all still there after a while away.
        back()
        back()
        openPlayer("Night Ferry")
        back()
        openPlayer()
        tap("Practice")
        see("Looping Intro", LONG_MS)
        checkRunning()
    }

    @Test
    fun setsASongsTuning() = with(phone) {
        openWithSongs()
        openPlayer()
        tap("Practice")
        tap("Add a tuning or capo")
        tap("Capo: more")
        tap("Not set")
        tap("Drop D")
        tap("Save")
        see(containing("capo 1"))
        tap("Tune")
        allow()
        see("Tune first, then put the capo on")
        picture("tuner")
        back()
        see(containing("capo 1"))
    }

    @Test
    fun followsAPastedTab() = with(phone) {
        openWithSongs()
        openPlayer()
        tap("Score")
        copy(TAB)
        tap("Paste a tab") // It starts with the tab that's been copied.
        tap("Add")
        see("Score", LONG_MS)
        see("Loop this bar", LONG_MS)
        seeItsDone() // Lining the tab up moves its bars, and a loop stays where it is in the song.
        pause(2_000)
        picture("tab")
        tap("Loop this bar")
        see("Bars in the loop: more")
        tap("Bars in the loop: more")
        see("2 bars")
        tap("Speed, 100%")
        tap("70%")
        tap("Speed, 70%")
        tap("Speed: less")
        see("Type the speed, 65%")
        picture("speeds")
        back()
        see("Speed, 65%")

        // Straight to the tuner and back.
        tap("Tuner")
        allow()
        see(containing("Hear the "))
        back()
        see("Looping 2 bars")
        tap("Stop looping")
        holdAndDrag("Score")
        see("Stop looping")
        picture("dragged")
        tap("Notation: Tab")
        tap("Tab and notes")
        see("Notation: Tab and notes")

        // Earshot plays the tab itself.
        tap("Hear: the recording")
        tapLowest("Guitar")
        pause(8_000)
        picture("hearing")
        back() // The menu stays open, to pick more instruments.
        turnSideways()
        see("Score", LONG_MS)
        turnBack()
        see("Score", LONG_MS)

        menu("More options", "Edit this tab")
        see("Edit this tab")
        tap("Cancel")
        checkRunning()
    }

    @Test
    fun practisesAScoreWithoutItsSong() = with(phone) {
        openWithSongs()
        tap("Scores")
        see("No scores yet")
        tap("Add a score")
        see(containing("No song needed"))
        copy(TAB)
        tap("Paste a tab")
        type("Morning riff") // The name comes first, above the tab that's been copied.
        tap("Add")
        see("Loop this bar", LONG_MS)
        tap("Play")
        see("Pause", LONG_MS)
        seeNo("Getting its sound ready", LONG_MS)
        pause(3_000)
        picture("alone")
        check("state=PLAYING" in shell("dumpsys media_session") || "state=3" in shell("dumpsys media_session")) { "Earshot isn't playing the score" }
        tap("Loop this bar")
        see("Stop looping")
        tap("More options")
        see("Add its recording")
        see("Remove this score")
        back()
        back()
        see("Morning riff")
        see("No song · Text tab")
        picture("scores")

        // It becomes an ordinary song's score.
        menu("Options for Morning riff", "Add its recording")
        tap("Paper Boats")
        see("Stop looping", LONG_MS) // The loop comes along.
        back()
        see(containing("· Text tab"))
        seeNo("Morning riff")
        checkRunning()
    }

    @Test
    fun followsAScoreFile() = with(phone) {
        put("paper-boats.musicxml", DOWNLOADS)
        openWithSongs()
        openPlayer()
        tap("Score")
        tap("Choose a file")
        pickDownload("paper-boats.musicxml")
        see("Loop this bar", LONG_MS)
        see("Instrument: Guitar")
        pause(2_000)
        picture("score")
        tap("Instrument: Guitar")
        tap("Bass")
        see("Instrument: Bass")
        menu("More options", "Line up with the song")
        pause(1_000)
        picture("lining-up")
        back()
        see("Queue")
    }

    @Test
    fun practisesAPdfWithoutItsSong() = with(phone) {
        put("paper-boats.pdf", DOWNLOADS)
        openWithSongs()
        tap("Scores")
        tap("Add a score")
        tap("Choose a file")
        pickDownload("paper-boats.pdf")
        see("Bars on each page", LONG_MS)
        tap("Bars on each page: more")
        picture("metronome")
        tap("Done")
        tap("Play")
        see("Pause", LONG_MS)
        tap("Loop this page")
        see("Stop looping")
        picture("alone")
        see("Tap tempo")
        checkRunning()
    }

    @Test
    fun followsAPdf() = with(phone) {
        put("paper-boats.pdf", DOWNLOADS)
        openWithSongs()
        openPlayer()
        tap("Score")
        tap("Choose a file")
        pickDownload("paper-boats.pdf")
        see("Page, 1 of 3", LONG_MS)
        pause(2_000)
        picture("pdf")
        tap("Next page")
        see("Page, 2 of 3")
        tap("Previous page")
        tap("Set page turns")
        tap("Page 2 starts now")
        tap("Page 3 starts now")
        tap("Times")
        see("Page turns")
        picture("turns")
        tap("Done")
        tap("Done")
        turnSideways()
        pause(2_000)
        turnBack()
        see(containing("of 3"), LONG_MS)
        checkRunning()
    }

    @Test
    fun followsAChordSheet() = with(phone) {
        openWithSongs()
        openPlayer()
        tap("Chords")
        tap("Paste a chord sheet")
        copy(CHORDS)
        tap("Paste")
        tap("Next")
        see("Preview")
        picture("checking")
        tap("morning")
        type("Am7")
        tap("Add")
        tap("Save")
        see("Sync with song", LONG_MS)
        picture("chords")

        tap("Sync with song")
        repeat(4) {
            tap("This line starts now")
            pause(700)
        }
        tap("Done")
        see("Now", LONG_MS)
        see("Next")
        picture("timed")
        tap("Text size")
        tap("Large")
        tap("Hide shapes")
        tap("Show shapes")

        menu("More options", "Edit as text")
        see("Chord sheet")
        tap("Leave without saving")
        menu("More options", "Move or change chords")
        see("Preview")
        tap("Leave without saving")
        menu("More options", "Remove this chord sheet")
        tap("Remove")
        see("Paste a chord sheet")
        checkRunning()
    }

    private companion object {
        val TAB = """
            e|-3-----3-----|-2-----2-----|-0-----0-----|-0-----0-----|
            B|---3-----3---|---3-----3---|---0-----0---|---1-----1---|
            G|-----0-----0-|-----2-----2-|-----0-----0-|-----0-----0-|
            D|-------------|-0-----------|-2-----------|-2-----------|
            A|-------------|-------------|-2-----------|-3-----------|
            E|-3-----------|-------------|-0-----------|-------------|
        """.trimIndent().let { fourBars -> List(6) { fourBars }.joinToString("\n\n") } // As long as the song.

        val CHORDS = """
            [Verse 1]
            G                D
            Fold the morning into sails
            Em           C
            Let the river take it
            {comment: Chorus}
            [G]Paper boats and [D/F#]paper trails
            [Em7]No one else can [Cadd9]make it
        """.trimIndent()
    }
}
