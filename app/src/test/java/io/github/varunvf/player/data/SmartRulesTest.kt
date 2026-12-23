package io.github.varunvf.player.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmartRulesTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1000 * day
    private val songs = listOf(
        track(1, "Tide", "Kavi", favourite = true, playCount = 5, lastPlayedAt = now - day, year = 2020, durationMs = 185_000),
        track(2, "Lune", "Mira", playCount = 1, lastPlayedAt = now - 40 * day, year = 1999, durationMs = 600_000),
        track(3, "Harbour", null, dateAddedSec = (now - day) / 1000),
    )

    private fun fit(vararg rules: SmartRule, all: Boolean = true) =
        SmartRules(rules.toList(), all).apply(songs, tracksWithNotes = setOf(2), now = now).map { it.title }

    @Test
    fun eachKindOfRule() {
        assertEquals(listOf("Tide"), fit(SmartRule(SmartField.Artist, SmartOp.Contains, "kav")))
        assertEquals(listOf("Harbour", "Lune"), fit(SmartRule(SmartField.Artist, SmartOp.NotContains, "kav")))
        assertEquals(listOf("Tide"), fit(SmartRule(SmartField.Favourite, SmartOp.Yes)))
        assertEquals(listOf("Lune"), fit(SmartRule(SmartField.HasNotes, SmartOp.Yes)))
        assertEquals(listOf("Harbour", "Lune"), fit(SmartRule(SmartField.PlayCount, SmartOp.AtMost, "1")))
        assertEquals(listOf("Tide"), fit(SmartRule(SmartField.Length, SmartOp.Is, "3")).filter { it != "Harbour" })
        assertEquals(listOf("Lune"), fit(SmartRule(SmartField.Length, SmartOp.AtLeast, "10")))
        assertEquals(listOf("Lune"), fit(SmartRule(SmartField.Year, SmartOp.AtMost, "2000")))
        assertEquals(listOf("Harbour"), fit(SmartRule(SmartField.Added, SmartOp.InLast, "7")))
        // A song that was never played hasn't been played lately.
        assertEquals(listOf("Harbour", "Lune"), fit(SmartRule(SmartField.LastPlayed, SmartOp.NotInLast, "30")))
    }

    @Test
    fun combinesRulesAndLimits() {
        val favourite = SmartRule(SmartField.Favourite, SmartOp.Yes)
        val old = SmartRule(SmartField.Year, SmartOp.AtMost, "2000")
        assertEquals(emptyList<String>(), fit(favourite, old))
        assertEquals(listOf("Lune", "Tide"), fit(favourite, old, all = false))
        val top = SmartRules(emptyList(), sort = SortOrder(SongSort.MostPlayed, descending = true), limit = 1)
        assertEquals(listOf("Tide"), top.apply(songs, emptySet(), now).map { it.title })
    }

    @Test
    fun readyMadePlaylists() {
        fun fit(playlist: ReadyMade, at: Long = now) = playlist.rules.apply(songs, tracksWithNotes = setOf(2), now = at).map { it.title }
        assertEquals(listOf("Tide", "Lune"), fit(ReadyMade.MostPlayed))
        assertEquals(listOf("Harbour"), fit(ReadyMade.RecentlyAdded))
        assertEquals(listOf("Lune"), fit(ReadyMade.HasNotes))
        // Longest ago first, without the song that was never played.
        assertEquals(emptyList<String>(), fit(ReadyMade.NotHeardLately))
        assertEquals(listOf("Lune", "Tide"), fit(ReadyMade.NotHeardLately, now + 100 * day))
        assertEquals(ReadyMade.HasNotes, ReadyMade.withId(ReadyMade.HasNotes.id))
        assertTrue(ReadyMade.entries.all { it.id < 0 })
    }

    @Test
    fun savesAndReadsBack() {
        val rules = SmartRules(
            listOf(SmartRule(SmartField.Artist, SmartOp.Contains, "a \"b\""), SmartRule(SmartField.HasNotes, SmartOp.No)),
            matchAll = false,
            sort = SortOrder(SongSort.DateAdded, descending = true),
            limit = 25,
        )
        assertEquals(rules, SmartRules.fromJson(rules.toJson()))
        assertEquals(SmartRules(emptyList()), SmartRules.fromJson("nonsense"))
        val fromNewer = rules.toJson().replace("HasNotes", "Mood")
        assertEquals(rules.copy(rules = rules.rules.take(1)), SmartRules.fromJson(fromNewer))
    }

    @Test
    fun knowsWhenARuleIsUnfinished() {
        assertFalse(SmartRule(SmartField.Artist, SmartOp.Contains, " ").isComplete)
        assertFalse(SmartRule(SmartField.Year, SmartOp.Is, "abc").isComplete)
        assertTrue(SmartRule(SmartField.Year, SmartOp.Is, "1999").isComplete)
        assertTrue(SmartRule(SmartField.Favourite, SmartOp.Yes).isComplete)
    }
}
