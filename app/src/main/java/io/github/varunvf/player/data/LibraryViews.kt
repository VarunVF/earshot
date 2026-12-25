package io.github.varunvf.player.data

import java.text.CollationKey
import java.text.Collator
import java.text.Normalizer

enum class SongSort(val label: String, val startsDescending: Boolean = false) {
    Title("Title"),
    Artist("Artist"),
    Album("Album"),
    Duration("Length"),
    DateAdded("Date added", startsDescending = true),
    MostPlayed("Times played", startsDescending = true),
    LastPlayed("Last played", startsDescending = true),
}

enum class GroupSort(val label: String, val startsDescending: Boolean = false) {
    Name("Name"),
    Artist("Artist"),
    Year("Year", startsDescending = true),
    SongCount("Number of songs", startsDescending = true),
    DateAdded("Date added", startsDescending = true),
}

data class SortOrder<S : Enum<S>>(val by: S, val descending: Boolean = false) {
    override fun toString() = "${by.name}:${if (descending) "desc" else "asc"}"

    companion object {
        /** Reads what [toString] wrote, or returns null if it isn't a known order. */
        inline fun <reified S : Enum<S>> parse(text: String?): SortOrder<S>? {
            val by = enumValues<S>().firstOrNull { it.name == text?.substringBefore(':') } ?: return null
            return SortOrder(by, descending = text?.substringAfter(':') == "desc")
        }
    }
}

/** An album, artist, genre or folder, with its songs in playing order. */
data class TrackGroup(
    val key: String,
    val title: String,
    /** The artist of an album, or where a folder is. */
    val subtitle: String?,
    val year: Int?,
    val tracks: List<Track>,
) {
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
}

/** Sorts the library and groups it into albums, artists, genres and folders. */
object LibraryViews {
    const val UNKNOWN_ALBUM = "Unknown album"
    const val UNKNOWN_ARTIST = "Unknown artist"
    const val UNKNOWN_GENRE = "No genre"
    const val VARIOUS_ARTISTS = "Various artists"

    private val discFolder = Regex("(cd|dis[ck])[ _-]*\\d+", RegexOption.IGNORE_CASE)

    fun sortSongs(tracks: List<Track>, order: SortOrder<SongSort>): List<Track> {
        val text = TextKeys()
        val desc = order.descending
        val byTitle = compareWithMissingLast<Track, CollationKey>(false) { text[it.title] }
        val byAlbum = compareWithMissingLast<Track, CollationKey>(false) { text[it.album] }
        val comparator = when (order.by) {
            SongSort.Title -> compareWithMissingLast<Track, CollationKey>(desc) { text[it.title] }
            SongSort.Artist ->
                compareWithMissingLast<Track, CollationKey>(desc) { text[it.artist] }
                    .then(byAlbum).then(byTrackNumber).then(byTitle)
            SongSort.Album ->
                compareWithMissingLast<Track, CollationKey>(desc) { text[it.album] }
                    .then(byTrackNumber).then(byTitle)
            SongSort.Duration -> compareWithMissingLast<Track, Long>(desc) { it.durationMs }.then(byTitle)
            SongSort.DateAdded -> compareWithMissingLast<Track, Long>(desc) { it.dateAddedSec }.then(byTitle)
            SongSort.MostPlayed -> compareWithMissingLast<Track, Int>(desc) { it.playCount }.then(byTitle)
            SongSort.LastPlayed -> compareWithMissingLast<Track, Long>(desc) { it.lastPlayedAt }.then(byTitle)
        }
        return tracks.sortedWith(comparator)
    }

    fun sortGroups(groups: List<TrackGroup>, order: SortOrder<GroupSort>): List<TrackGroup> {
        val text = TextKeys()
        val desc = order.descending
        fun name(desc: Boolean) = compareWithMissingLast<TrackGroup, CollationKey>(desc) {
            if (it.isUnknown) null else text[it.title]
        }
        val comparator = when (order.by) {
            GroupSort.Name -> name(desc)
            GroupSort.Artist ->
                compareWithMissingLast<TrackGroup, CollationKey>(desc) { text[it.subtitle] }.then(name(false))
            GroupSort.Year -> compareWithMissingLast<TrackGroup, Int>(desc) { it.year }.then(name(false))
            GroupSort.SongCount -> compareWithMissingLast<TrackGroup, Int>(desc) { it.tracks.size }.then(name(false))
            GroupSort.DateAdded ->
                compareWithMissingLast<TrackGroup, Long>(desc) { g -> g.tracks.maxOf { it.dateAddedSec } }.then(name(false))
        }
        return groups.sortedWith(comparator)
    }

    private val TrackGroup.isUnknown get() = title == UNKNOWN_ALBUM || title == UNKNOWN_ARTIST || title == UNKNOWN_GENRE

    /** The letter a song is under in this order, or null if the order isn't by name or the song has none. */
    fun letterOf(track: Track, by: SongSort): String? = when (by) {
        SongSort.Title -> firstLetter(track.title)
        SongSort.Artist -> firstLetter(track.artist)
        SongSort.Album -> firstLetter(track.album)
        else -> null
    }

    fun letterOf(group: TrackGroup, by: GroupSort): String? = when (by) {
        GroupSort.Name -> firstLetter(group.title.takeUnless { group.isUnknown })
        GroupSort.Artist -> firstLetter(group.subtitle)
        else -> null
    }

    /** A capital without its accent, as they're sorted together, or # for a number or a sign. */
    private fun firstLetter(text: String?): String? {
        val start = text?.trim()?.ifEmpty { null } ?: return null
        val first = Normalizer.normalize(start, Normalizer.Form.NFD).codePointAt(0)
        return if (Character.isLetter(first)) String(Character.toChars(Character.toUpperCase(first))) else "#"
    }

    /**
     * Albums are told apart by name and album artist. Without an album artist tag, songs count
     * as one album if they share a name and a folder, so compilations stay whole and two
     * different albums called "Greatest Hits" stay apart.
     */
    fun albums(tracks: List<Track>): List<TrackGroup> {
        val songOrder = compareBy<Track> { it.discFolder() }.then(byTrackNumber).thenBy { it.title.lowercase() }
        return tracks.groupBy { t ->
            val album = t.album ?: return@groupBy ""
            val owner = t.albumArtist?.lowercase() ?: "/${t.albumFolder()}"
            "${album.lowercase()}\n$owner"
        }.map { (key, songs) ->
            val artist = songs.firstNotNullOfOrNull { it.albumArtist }
                ?: songs.mapNotNull { it.artist }.distinctBy { it.lowercase() }
                    .let { if (it.size > 1) VARIOUS_ARTISTS else it.singleOrNull() }
            TrackGroup(
                key = key,
                title = songs.first().album ?: UNKNOWN_ALBUM,
                subtitle = artist.takeIf { key.isNotEmpty() },
                year = songs.mapNotNull { it.year }.maxOrNull().takeIf { key.isNotEmpty() },
                tracks = songs.sortedWith(songOrder),
            )
        }
    }

    fun artists(tracks: List<Track>): List<TrackGroup> =
        tracks.groupBy { it.artist?.lowercase().orEmpty() }.map { (key, songs) ->
            TrackGroup(
                key = key,
                title = songs.first().artist ?: UNKNOWN_ARTIST,
                subtitle = null,
                year = null,
                tracks = sortSongs(songs, SortOrder(SongSort.Album)),
            )
        }

    /** A song tagged with several genres is in each of them. */
    fun genres(tracks: List<Track>): List<TrackGroup> =
        tracks.flatMap { track -> splitGenres(track.genre).ifEmpty { listOf("") }.map { it to track } }
            .groupBy({ it.first.lowercase() }, { it })
            .map { (key, songs) ->
                TrackGroup(
                    key = key,
                    title = songs.first().first.ifEmpty { UNKNOWN_GENRE },
                    subtitle = null,
                    year = null,
                    tracks = sortSongs(songs.map { it.second }, SortOrder(SongSort.Artist)),
                )
            }

    /** Only semicolons separate genres. A slash is part of names like "Hip-Hop/Rap". */
    fun splitGenres(genre: String?): List<String> =
        genre.orEmpty().split(';', '\u0000').map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

    fun folders(tracks: List<Track>): List<TrackGroup> =
        tracks.groupBy { it.folder }.map { (folder, songs) ->
            TrackGroup(
                key = folder,
                title = folder.substringAfterLast('/'),
                subtitle = folder.substringBeforeLast('/', "").replace("/", " › ").ifEmpty { null },
                year = null,
                // File names usually start with the track number, so this keeps albums in order.
                tracks = songs.sortedBy { (it.path?.substringAfterLast('/') ?: it.title).lowercase() },
            )
        }

    private val byTrackNumber = compareWithMissingLast<Track, Int>(false) { it.trackNumber }

    /** "Album/CD 2" belongs with "Album/CD 1". */
    private fun Track.albumFolder(): String = if (discFolder().isEmpty()) folder else folder.substringBeforeLast('/', "")

    private fun Track.discFolder(): String =
        folder.substringAfterLast('/').lowercase().takeIf { discFolder.matches(it) }.orEmpty()

    /** Songs without a value go last whichever way the list is sorted. */
    private fun <T, C : Comparable<C>> compareWithMissingLast(descending: Boolean, value: (T) -> C?): Comparator<T> =
        Comparator { a, b ->
            val x = value(a)
            val y = value(b)
            when {
                x == null && y == null -> 0
                x == null -> 1
                y == null -> -1
                descending -> y.compareTo(x)
                else -> x.compareTo(y)
            }
        }

    /** Sorts text the way the phone's language does: "É" next to "E", and capitals ignored. */
    private class TextKeys {
        private val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
        private val cache = HashMap<String, CollationKey>()

        operator fun get(text: String?): CollationKey? =
            text?.let { cache.getOrPut(it) { collator.getCollationKey(it) } }
    }
}
