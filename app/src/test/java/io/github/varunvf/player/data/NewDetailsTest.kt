package io.github.varunvf.player.data

import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NewDetailsTest {
    @Test
    fun aSongIsInEachOfItsGenres() {
        val groups = LibraryViews.genres(
            listOf(track(1, "Tide", genre = "Indie; Folk"), track(2, "Lune", genre = "indie"), track(3, "Dusk", genre = "Hip-Hop/Rap"), track(4, "Memo")),
        )
        assertEquals(
            mapOf("Indie" to listOf("Lune", "Tide"), "Folk" to listOf("Tide"), "Hip-Hop/Rap" to listOf("Dusk"), "No genre" to listOf("Memo")),
            groups.associate { g -> g.title to g.tracks.map { it.title }.sorted() },
        )
        assertEquals("No genre", LibraryViews.sortGroups(groups, SortOrder(GroupSort.Name)).last().title)
    }

    @Test
    fun aGenreRuleFitsAnyOfASongsGenres() {
        val rule = SmartRule(SmartField.Genre, SmartOp.Is, "folk")
        assertEquals(true, rule.matches(track(1, genre = "Indie; Folk"), emptySet(), 0))
        assertEquals(false, rule.matches(track(1, genre = "Folk rock"), emptySet(), 0))
    }

    @Test
    fun readsKeys() {
        fun key(text: String) = MusicalKey.parse(text)?.toString()
        assertEquals("A minor", key("Am"))
        assertEquals("E♭", key("Eb"))
        assertEquals("F♯ minor", key("F# minor"))
        assertEquals("A minor", key("8A"))
        assertEquals("C", key("8B"))
        assertEquals("E♭ minor", key("2A"))
        assertEquals("B", key("1B"))
        assertEquals("C", key("CM"))
        assertNull(key("o"))
        assertNull(key("Unknown"))
        assertEquals("E♭", MusicalKey.parse("E")!!.shifted(-1).toString())
    }

    @Test
    fun readsTempoAndKeyFromEitherKindOfTag() {
        val id3 = listOf(TextInformationFrame("TBPM", null, listOf("127.6")), TextInformationFrame("TKEY", null, listOf("Ebm")))
        assertEquals(TempoAndKey(128, MusicalKey(3, minor = true)), TempoAndKey.from(id3))
        assertEquals(TempoAndKey(null, null), TempoAndKey.from(listOf(VorbisComment("bpm", "NaN"))))
        val vorbis = listOf(VorbisComment("bpm", "0"), VorbisComment("INITIALKEY", "G"))
        assertEquals(TempoAndKey(null, MusicalKey(7, minor = false)), TempoAndKey.from(vorbis))
    }

    @Test
    fun drawsLoudPartsTaller() {
        val builder = WaveformBuilder(bars = 4, durationUs = 4_000)
        for (us in 0L until 4_000 step 10) builder.add(us, if (us < 1_000) 0f else if (us < 3_000) 0.25f else -0.5f)
        builder.add(9_000, 1f) // Past the end, so it's left out.
        assertArrayEquals(byteArrayOf(0, 50, 50, 100), builder.build())
    }

    @Test
    fun drawsTheFinishedPartOfASongThatsBeingRead() {
        val builder = WaveformBuilder(bars = 4, durationUs = 4_000)
        assertEquals(0, builder.soFar().size)
        fun read(us: IntProgression, level: Float) = us.forEach { builder.add(it.toLong(), level) }
        read(0 until 1_500 step 10, 0.1f)
        assertArrayEquals(byteArrayOf(50), builder.soFar()) // Quiet so far, and may get louder.
        read(1_500 until 2_000 step 10, 0.1f)
        read(2_000 until 3_100 step 10, 0.4f)
        assertArrayEquals(byteArrayOf(25, 25, 100), builder.soFar())
    }

    @Test
    fun looksBackOverAYear() {
        fun at(month: Int, day: Int) = LocalDate.of(2026, month, day).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val tide = track(1, "Tide", "Kavi")
        val lune = track(2, "Lune", "Mira")
        val heard = listOf(
            HeardOnce(tide, at(1, 1) - 24 * 3_600_000, 900_000, true), // The year before.
            HeardOnce(tide, at(3, 1), 100_000, true),
            HeardOnce(tide, at(3, 2), 100_000, false),
            HeardOnce(lune, at(3, 3), 150_000, true),
            HeardOnce(lune, at(12, 31), 20_000, true),
        )
        val review = YearReview.of(2026, heard, ZoneOffset.UTC)!!
        assertEquals(370_000L, review.totals.heardMs)
        assertEquals(listOf("Tide", "Lune"), review.totals.songs.map { it.what.title })
        assertEquals(350_000L to 20_000L, review.monthsMs[2] to review.monthsMs[11])
        assertEquals(LocalDate.of(2026, 3, 3), review.busiestDay)
        assertEquals(3 to 4, review.longestStreak to review.days)
        assertNull(YearReview.of(2024, heard, ZoneOffset.UTC))
    }
}
