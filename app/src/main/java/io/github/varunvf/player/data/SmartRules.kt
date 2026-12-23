package io.github.varunvf.player.data

import org.json.JSONArray
import org.json.JSONObject

enum class SmartOp(val label: String, val needsValue: Boolean = true) {
    Contains("contains"),
    NotContains("doesn't contain"),
    Is("is"),
    AtLeast("is at least"),
    AtMost("is at most"),
    InLast("in the last"),
    NotInLast("not in the last"),
    Yes("yes", needsValue = false),
    No("no", needsValue = false),
}

private val textOps = listOf(SmartOp.Contains, SmartOp.NotContains, SmartOp.Is)
private val numberOps = listOf(SmartOp.AtLeast, SmartOp.AtMost, SmartOp.Is)
private val dateOps = listOf(SmartOp.InLast, SmartOp.NotInLast)
private val yesNoOps = listOf(SmartOp.Yes, SmartOp.No)

/** What a rule looks at. [unit] follows the value, as in "in the last 30 days". */
enum class SmartField(val label: String, val ops: List<SmartOp>, val unit: String? = null) {
    Title("Title", textOps),
    Artist("Artist", textOps),
    Album("Album", textOps),
    Genre("Genre", textOps),
    Folder("Folder", textOps),
    Favourite("Favourite", yesNoOps),
    HasNotes("Has notes", yesNoOps),
    PlayCount("Times played", numberOps),
    Length("Length", numberOps, "minutes"),
    Year("Year", numberOps),
    Added("Added", dateOps, "days"),
    LastPlayed("Last played", dateOps, "days"),
    ;

    val isNumeric: Boolean get() = ops === numberOps || ops === dateOps
}

data class SmartRule(val field: SmartField, val op: SmartOp, val value: String = "") {
    /** False while the user still has something to fill in. */
    val isComplete: Boolean
        get() = when {
            !op.needsValue -> true
            this.field.isNumeric -> value.trim().toIntOrNull()?.let { it >= 0 } ?: false
            else -> value.isNotBlank()
        }

    fun matches(track: Track, tracksWithNotes: Set<Long>, now: Long): Boolean = when (field) {
        SmartField.Title -> text(track.title)
        SmartField.Artist -> text(track.artist)
        SmartField.Album -> text(track.album)
        SmartField.Genre -> genre(track.genre)
        SmartField.Folder -> text(track.folder)
        SmartField.Favourite -> track.favourite == (op == SmartOp.Yes)
        SmartField.HasNotes -> (track.id in tracksWithNotes) == (op == SmartOp.Yes)
        SmartField.PlayCount -> number(track.playCount.toLong(), 1)
        SmartField.Length -> number(track.durationMs, 60_000)
        SmartField.Year -> track.year != null && number(track.year.toLong(), 1)
        SmartField.Added -> date(track.dateAddedSec * 1000, now)
        SmartField.LastPlayed -> date(track.lastPlayedAt, now)
    }

    private fun text(actual: String?): Boolean {
        val wanted = value.trim()
        return when (op) {
            SmartOp.Contains -> actual.orEmpty().contains(wanted, ignoreCase = true)
            SmartOp.NotContains -> !actual.orEmpty().contains(wanted, ignoreCase = true)
            else -> actual.orEmpty().equals(wanted, ignoreCase = true)
        }
    }

    /** "Genre is Jazz" fits a song that's in both Jazz and Blues. */
    private fun genre(actual: String?): Boolean =
        if (op == SmartOp.Is) LibraryViews.splitGenres(actual).any(::text) else text(actual)

    private fun number(actual: Long, scale: Long): Boolean {
        val wanted = (value.trim().toLongOrNull() ?: return false) * scale
        return when (op) {
            SmartOp.AtLeast -> actual >= wanted
            SmartOp.AtMost -> actual <= wanted
            else -> actual / scale == wanted / scale
        }
    }

    /** Something that never happened isn't in the last few days either. */
    private fun date(actual: Long?, now: Long): Boolean {
        val days = value.trim().toLongOrNull() ?: return false
        val recent = actual != null && actual >= now - days * DAY_MS
        return recent == (op == SmartOp.InLast)
    }

    override fun toString() = when {
        !op.needsValue -> "${field.label}: ${op.label}"
        else -> listOfNotNull(field.label, op.label, value.trim(), field.unit).joinToString(" ")
    }

    private companion object {
        const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}

data class SmartRules(
    val rules: List<SmartRule>,
    /** Whether a song has to fit every rule, or just one. */
    val matchAll: Boolean = true,
    val sort: SortOrder<SongSort> = SortOrder(SongSort.Title),
    val limit: Int? = null,
) {
    fun apply(tracks: List<Track>, tracksWithNotes: Set<Long>, now: Long = System.currentTimeMillis()): List<Track> {
        val fitting = tracks.filter { track ->
            when {
                rules.isEmpty() -> true
                matchAll -> rules.all { it.matches(track, tracksWithNotes, now) }
                else -> rules.any { it.matches(track, tracksWithNotes, now) }
            }
        }
        return LibraryViews.sortSongs(fitting, sort).let { if (limit != null) it.take(limit) else it }
    }

    fun describe(): String =
        if (rules.isEmpty()) "Every song" else rules.joinToString(if (matchAll) " and " else " or ")

    fun toJson(): String = JSONObject()
        .put("matchAll", matchAll)
        .put("sort", sort.toString())
        .put("limit", limit ?: JSONObject.NULL)
        .put(
            "rules",
            JSONArray(rules.map { JSONObject().put("field", it.field.name).put("op", it.op.name).put("value", it.value) }),
        )
        .toString()

    companion object {
        /** Skips rules this version doesn't know, such as ones restored from a newer Earshot. */
        fun fromJson(text: String): SmartRules {
            val json = runCatching { JSONObject(text) }.getOrElse { return SmartRules(emptyList()) }
            val rules = json.optJSONArray("rules") ?: JSONArray()
            return SmartRules(
                rules = (0 until rules.length()).mapNotNull { i ->
                    val rule = rules.optJSONObject(i) ?: return@mapNotNull null
                    val field = SmartField.entries.firstOrNull { it.name == rule.optString("field") }
                    val op = SmartOp.entries.firstOrNull { it.name == rule.optString("op") }
                    if (field == null || op == null || op !in field.ops) null else SmartRule(field, op, rule.optString("value"))
                },
                matchAll = json.optBoolean("matchAll", true),
                sort = SortOrder.parse<SongSort>(json.optString("sort")) ?: SortOrder(SongSort.Title),
                limit = json.optInt("limit", 0).takeIf { it > 0 },
            )
        }
    }
}
