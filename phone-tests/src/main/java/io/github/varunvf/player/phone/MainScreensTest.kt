package io.github.varunvf.player.phone

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.phone.Phone.Companion.LONG_MS
import io.github.varunvf.player.phone.Phone.Companion.containing
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opens the rest of Earshot's screens, and tries what they're mainly for. */
@RunWith(AndroidJUnit4::class)
class MainScreensTest {
    @get:Rule
    val phone = Phone()

    @Test
    fun looksThroughTheLibrary() = with(phone) {
        openWithSongs()
        picture("library")
        tap("Albums")
        tap("First Songs")
        see("Night Ferry")
        back()
        tap("Artists")
        see("Test Band")
        tap("Genres")
        see("Folk")
        tap("Folders")
        see(containing("Music"))
        tap("Songs")
        tap("Search")
        type("ferry")
        seeNo("Paper Boats")
        see("Night Ferry")
        back()
        back()
    }

    @Test
    fun playsASong() = with(phone) {
        openWithSongs()
        openPlayer()
        picture("player")
        tap("Pause")
        see("Play")
        tap("Play")
        tap("Add to favourites")
        see("Remove from favourites")
        tap("Shuffle")
        tap("Repeat off")
        see("Repeating all")

        // On a slow simulated phone, the song would end during the next steps and take its lyrics with it.
        tap("Pause")
        see("Play")
        tap("Add note")
        type("Capo on the second fret")
        tap("Save")
        see("1 note")

        tap("Lyrics")
        tap("Type or paste lyrics")
        copy("[00:01.00]Fold the morning into sails\n[00:03.50]Let the river take it")
        tap("Paste")
        tap("Save")
        see("Let the river take it")
        picture("lyrics")
        menu("Options for the lyrics", "Edit lyrics")
        tap("Let the river take it")
        see("When this line starts: more")
        back()
        back()
        see("Position in the song")
        tap("Play")

        tap("Queue")
        see("Night Ferry")
        back()
        tap("Next song")
        see("Night Ferry")
        menu("More options", "Sleep timer")
        tap("30 minutes")
        tap("Sleep timer is on")
        tap("Close")
        menu("More options", "Song info")
        scrollTo("First Songs")
        see("First Songs")
        checkRunning()
    }

    @Test
    fun keepsPlayingInTheBackground() = with(phone) {
        openWithSongs()
        openPlayer()
        device.pressHome()
        pause(5_000)
        check("state=PLAYING" in shell("dumpsys media_session") || "state=3" in shell("dumpsys media_session")) { "The music stopped" }
        checkRunning()
        open()
        see("Pause")
        turnSideways()
        see("Pause")
        see("Position in the song")
        picture("sideways")
        turnBack()
        see("Position in the song")
    }

    @Test
    fun goesOnStage() = with(phone) {
        openWithSongs()
        tap("Playlists")
        tap("New playlist")
        type("Gig")
        tap("Create")
        tap("Add songs")
        tap("Paper Boats")
        tap("Night Ferry")
        tap("Add 2 songs")
        tap("Stage mode")
        tap("Got it")
        see("1 of 2")
        tap("Play")
        see("Pause")
        picture("stage")
        tap("Next song")
        see("2 of 2")
        tap("Leave stage mode")
        see("Stage mode")
        back()
        tap("Not heard in a while")
        back()
        checkRunning()
    }

    @Test
    fun changesSettings() = with(phone) {
        openWithSongs()
        openPlayer()
        pause(3_000)
        back()
        tap("Settings")
        picture("settings")
        tap("Listening stats")
        see("Your year in music")
        back()
        tap("Equaliser")
        tap("More bass")
        pause(1_000)
        picture("equaliser")
        back()
        tap("What Earshot can do")
        see("Practise a song")
        back()
        tap("Music folders")
        see("Audio found in these folders", LONG_MS)
        back()
        tap("Scan for new music")
        pause(3_000)
        back()
        scrollTo("Tabs and scores")
        checkRunning()
    }
}
