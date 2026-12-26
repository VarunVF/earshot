package io.github.varunvf.player.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.metadata.id3.InternalFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.Heard
import io.github.varunvf.player.data.HeardTrack
import io.github.varunvf.player.data.ListeningStats
import io.github.varunvf.player.data.QueueRepository
import io.github.varunvf.player.data.SteadyBeat
import io.github.varunvf.player.data.track
import io.github.varunvf.player.playback.PracticeController.Companion.endingAt
import io.github.varunvf.player.playback.PracticeController.Companion.sensible
import io.github.varunvf.player.playback.PracticeController.Companion.startingAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(UnstableApi::class)
@RunWith(AndroidJUnit4::class)
class PlaybackLogicTest {
    @Test
    fun readsReplayGainFromEveryKindOfTag() {
        val id3 = TextInformationFrame("TXXX", "replaygain_track_gain", listOf("-6.50 dB"))
        assertEquals(-6.5f, ReplayGain.parse(listOf(id3)).trackDb)
        val vorbis = listOf(VorbisComment("REPLAYGAIN_ALBUM_GAIN", "+2,1 dB"), VorbisComment("REPLAYGAIN_ALBUM_PEAK", "0.5"))
        assertEquals(GainTags(albumDb = 2.1f, albumPeak = 0.5f), ReplayGain.parse(vorbis))
        val mp4 = InternalFrame("com.apple.iTunes", "replaygain_track_gain", "-3 dB")
        assertEquals(-3f, ReplayGain.parse(listOf(mp4)).trackDb)
        assertEquals(4f, ReplayGain.parse(listOf(VorbisComment("R128_TRACK_GAIN", "-256"))).trackDb)
        assertEquals(GainTags(), ReplayGain.parse(listOf(VorbisComment("REPLAYGAIN_TRACK_GAIN", "loud"))))
    }

    @Test
    fun turnsSongsDownFreelyButUpOnlyAsFarAsTheyDoNotDistort() {
        val tags = GainTags(trackDb = -6.0206f, albumDb = 5f, albumPeak = 0.7079f)
        assertEquals(0.5f, ReplayGain.gainFor(tags, GainMode.Track).volume, 0.001f)
        assertEquals(300f, ReplayGain.gainFor(tags, GainMode.Album).boostMillibels.toFloat(), 1f)
        assertEquals(Gain(), ReplayGain.gainFor(tags, GainMode.Off))
        assertEquals(Gain(), ReplayGain.gainFor(GainTags(), GainMode.Track))
        assertEquals(1200, ReplayGain.gainFor(GainTags(trackDb = 40f), GainMode.Track).boostMillibels)
    }

    @Test
    fun sleepTimerFadesOutAtTheEnd() {
        var now = 0L
        val timer = SleepTimer { now }
        assertNull(timer.remainingMs())
        assertEquals(1f, timer.fade())
        timer.startMinutes(1)
        now = 30_000
        assertEquals(1f, timer.fade())
        now = 52_500
        assertEquals(0.5f, timer.fade())
        now = 70_000
        assertEquals(0L to 0f, timer.remainingMs() to timer.fade())
        timer.startEndOfSong()
        assertEquals(1f, timer.fade())
    }

    @Test
    fun trainerSpeedsUpToItsTarget() {
        val practice = Practice(1, speed = 60, trainer = true, trainerTarget = 72, trainerStep = 5, trainerRepeats = 2)
        assertEquals(listOf(60, 60, 65, 65, 70, 70, 72, 72), (0..7).map(practice::speedAfter))
        assertEquals(60, practice.copy(trainer = false).speedAfter(9))
        assertEquals(60, practice.copy(trainerTarget = 50).speedAfter(9))
    }

    @Test
    fun keepsPracticeSettingsInRange() {
        val odd = Practice(1, speed = 5, semitones = 40, loopStartMs = -5, loopEndMs = 100, bpm = 5000, trainerRepeats = 0).sensible()
        assertEquals(Practice(1, speed = 25, semitones = 12, loopStartMs = 0, loopEndMs = null, bpm = 300, trainerRepeats = 1), odd)
        assertEquals(900L, Practice(1, loopEndMs = 900).sensible().loopEndMs)
    }

    @Test
    fun theTrainerAlwaysHasRoomToClimb() {
        fun target(speed: Int, target: Int) = Practice(1, speed = speed, trainer = true, trainerTarget = target).sensible().trainerTarget
        assertEquals(listOf(120, 90, 200, 200), listOf(target(100, 100), target(70, 90), target(190, 100), target(200, 200)))
        assertEquals(100, Practice(1, trainerTarget = 100).sensible().trainerTarget)
    }

    @Test
    fun movingOneEndOfTheLoopStopsShortOfTheOther() {
        val practice = Practice(1, loopStartMs = 10_000, loopEndMs = 20_000)
        assertEquals(19_500L, practice.startingAt(25_000, 100_000).loopStartMs)
        assertEquals(0L, practice.startingAt(-100, 100_000).loopStartMs)
        assertEquals(99_500L, practice.copy(loopEndMs = null).startingAt(100_000, 100_000).loopStartMs)
        assertEquals(10_500L, practice.endingAt(3_000, 60_000).loopEndMs)
        assertEquals(60_000L, practice.endingAt(70_000, 60_000).loopEndMs)
    }

    @Test
    fun aBeatIsBrightAndThenFades() {
        val beats = SteadyBeat.through(bpm = 120, throughMs = 1_200).times(3_000)
        assertEquals(listOf(200L, 700L, 1_200L, 1_700L, 2_200L, 2_700L), beats)
        fun strengths(speed: Int, vararg at: Long) = at.map { Beats.strength(beats, it, speed) }
        assertEquals(listOf(0f, 1f, 1f, 0.5f, 0f, 0f, 1f), strengths(100, 100, 200, 250, 375, 500, 699, 2_700))
        // At half speed, 25 ms of the song takes 50.
        assertEquals(listOf(1f, 0f), strengths(50, 225, 350))
        assertEquals(0f, Beats.strength(emptyList(), 700, 100))
        // Fast beats still go dark in between.
        assertEquals(0f, Beats.strength(sinceMs = 180f, gapMs = 250f))
    }

    @Test
    fun everyFlashIsTheSameHoweverThePlayerReportsItsPosition() {
        val random = java.util.Random(3)
        val beats = SteadyBeat.through(bpm = 112, throughMs = 300).times(60_000)
        for (speed in listOf(50, 100, 130)) for (reportEveryMs in listOf(16, 64, 320)) {
            val name = "$speed%, every $reportEveryMs ms"
            val clock = SongClock()
            val flashes = ArrayList<ArrayList<Float>>()
            val starts = ArrayList<Long>()
            var reported = 0L
            var before = 0f
            for (now in 0L until 30_000 step 16) {
                // Up to 30 ms old, so sometimes slipping back, and standing still in between.
                if (now % reportEveryMs == 0L) reported = (now * speed / 100 - random.nextInt(30)).coerceAtLeast(0)
                val strength = Beats.strength(beats, clock.read(reported, now, speed), speed)
                if (strength > 0 && before == 0f) { flashes += ArrayList<Float>(); starts += now }
                if (strength > 0) flashes.last() += strength
                before = strength
            }
            val gap = 60_000.0 / 112 * 100 / speed
            assertEquals(name, 30_000 / gap, flashes.size.toDouble(), 1.0)
            for (between in starts.zipWithNext { a, b -> b - a }) assertEquals(name, gap, between.toDouble(), 40.0)
            for (flash in flashes.dropLast(1)) {
                assertEquals(name, 1f, flash.first())
                // Fades all the way, never brightening again or dropping by much at once.
                for ((a, b) in (flash + 0f).zipWithNext()) assertTrue("$name: $flash", b <= a && a - b < 0.2f)
            }
        }
    }

    @Test
    fun theSongClockFollowsJumps() {
        val clock = SongClock()
        assertEquals(5_000L, clock.read(5_000, 0, 100))
        assertEquals(5_100L, clock.read(5_100, 100, 100))
        assertEquals(2_000L, clock.read(2_000, 200, 100))
        assertEquals(2_050L, clock.read(2_050, 300, 50))
    }

    @Test
    fun countInMatchesTheTempo() {
        assertEquals(500L, CountIn.beatMs(120, 100))
        assertEquals(1000L, CountIn.beatMs(120, 50))
        val sound = CountIn.render(beats = 3, beatMs = 500)
        val beat = CountIn.SAMPLE_RATE / 2
        assertEquals(beat * 3, sound.size)
        for (b in 0 until 3) assertTrue(sound.slice(b * beat until b * beat + 200).any { it > 5000 })
        assertTrue(sound.slice(beat / 2 until beat).all { it.toInt() == 0 })
    }

    @Test
    fun tapsBecomeATempo() {
        val taps = TapTempo()
        assertNull(taps.tap(0))
        assertEquals(Tapped(120, 0), taps.tap(500))
        assertEquals(Tapped(120, 0), taps.tap(1000))
        assertNull(taps.tap(9000)) // Starts over after a gap.
        assertEquals(Tapped(60, 0), taps.tap(10_000))
        assertEquals(Tapped(57, 17), taps.tap(11_100)) // A little late.
        assertNull(taps.tap(20_000))
        assertEquals(119, taps.tap(20_505)?.bpm) // 118.8
    }

    @Test
    fun aSongCountsAsPlayedOnce() {
        val meter = HeardMeter(0)
        assertFalse(meter.add(29_000, durationMs = 200_000))
        assertTrue(meter.add(1_000, durationMs = 200_000))
        assertFalse(meter.add(60_000, durationMs = 200_000))
        assertTrue(HeardMeter(0).add(5_000, durationMs = 10_000))
    }

    @Test
    fun remembersOnlyPlacesWorthGoingBackTo() {
        assertFalse(QueueRepository.worthResuming(10_000, 3_600_000))
        assertTrue(QueueRepository.worthResuming(1_800_000, 3_600_000))
        assertFalse(QueueRepository.worthResuming(3_590_000, 3_600_000))
    }

    @Test
    fun theEqualiserFitsWhateverBandsThePhoneHas() {
        val curve = EqualiserCurve(listOf(6f, 0f, 0f, 0f, -4f))
        assertEquals(6f, curve.levelAt(31f))
        assertEquals(6f, curve.levelAt(60f))
        assertTrue(curve.levelAt(120f) in 2.5f..3.5f) // Halfway up to 230 Hz, as ears hear it.
        assertEquals(0f, curve.levelAt(1000f))
        assertEquals(-4f, curve.levelAt(16_000f))
        assertEquals(curve, EqualiserCurve.parse(curve.toString()))
        assertNull(EqualiserCurve.parse("1,2"))
        assertEquals(12f, EqualiserCurve.parse("99,0,0,0,0")!!.levels[0])
    }

    @Test
    fun statsAddUpArtistsAndAlbums() {
        val stats = ListeningStats.of(
            listOf(
                HeardTrack(track(1, artist = "Kavi", album = "Low Pressure"), heardMs = 100, plays = 1),
                HeardTrack(track(2, artist = "Mira"), heardMs = 150, plays = 0),
                HeardTrack(track(3, artist = "Kavi"), heardMs = 80, plays = 2),
            ),
        )
        assertEquals(330L to 3, stats.heardMs to stats.plays)
        assertEquals(listOf(2L, 1L, 3L), stats.songs.map { it.what.id })
        assertEquals(listOf(Heard("Kavi", 180, 3), Heard("Mira", 150, 0)), stats.artists)
        assertEquals(listOf(Heard("Low Pressure", 100, 1)), stats.albums)
    }
}
