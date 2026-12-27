package io.github.varunvf.player.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.varunvf.player.chords.ChordShape
import io.github.varunvf.player.tuner.Tuning

const val SOURCE_MEDIASTORE = "mediastore"
const val SOURCE_PICKED = "picked"

/** A score that has no recording. Earshot plays its notes instead. */
const val SOURCE_SCORE = "score"

/** Stands in for the address of a song whose file isn't there. */
const val MISSING_PREFIX = "missing:"

/** Begins the address of a score without a recording. What comes after it is made up, and only tells it from the others. */
const val SCORE_PREFIX = "score:"

/** One song in the library: found by a scan, picked by hand, or only a score. */
@Entity(
    tableName = "tracks",
    indices = [Index(value = ["uri"], unique = true), Index(value = ["folder"])],
)
data class Track(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uri: String,
    val source: String,
    val mediaStoreId: Long?,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationMs: Long,
    val folder: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val favourite: Boolean = false,
    val playCount: Int = 0,
    val lastPlayedAt: Long? = null,
    /** Full path for scanned songs, just the file name for picked ones. Null if not known. */
    val path: String? = null,
    /** Disc number × 1000 + track number, as Android's media index gives it. */
    val trackNumber: Int? = null,
    val albumArtist: String? = null,
    val year: Int? = null,
    /** As the file has it. A song in several genres has them separated by semicolons. */
    val genre: String? = null,
    /** When the user took the song out of the library. Null while it's in it. Everything about the song is kept. */
    val removedAt: Long? = null,
    /** The image the user chose as its cover, as [CustomCovers] names it. Null to use the one in the file. */
    val cover: String? = null,
    /**
     * Set for a song that left along with its folder, or because its file was gone, rather than by itself.
     * Its file is offered like a new one, and adding it brings the song back with all that was kept.
     */
    @ColumnInfo(defaultValue = "0") val comesBack: Boolean = false,
) {
    val isRemoved: Boolean get() = removedAt != null

    /** A file opened from another app, which plays without being in the library. */
    val isOutside: Boolean get() = id == 0L

    /** The song is remembered, but its file isn't on the phone as far as Earshot knows. */
    val isMissing: Boolean get() = uri.startsWith(MISSING_PREFIX)

    /** There's no recording, only a score, which [io.github.varunvf.player.score.ScoreSounds] plays. Its size is the score's. */
    val isScoreOnly: Boolean get() = source == SOURCE_SCORE
}

/** Whether the user chose to include a top-level folder found by a scan. */
@Entity(tableName = "folders")
data class FolderChoice(
    @PrimaryKey val path: String,
    val included: Boolean,
)

/** A scanned file the user chose to leave out, so later scans don't offer it again. */
@Entity(tableName = "ignored_files")
data class IgnoredFile(
    @PrimaryKey val path: String,
    val folder: String,
)

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long,
)

/** One song in a playlist. Removing the song or the playlist removes the entry. */
@Entity(
    tableName = "playlist_entries",
    foreignKeys = [
        ForeignKey(Playlist::class, ["id"], ["playlistId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["playlistId", "position"]), Index(value = ["trackId"])],
)
data class PlaylistEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val playlistId: Long,
    val trackId: Long,
    val position: Int,
    /** Where stage mode starts the song. */
    @ColumnInfo(defaultValue = "0") val startMs: Long = 0,
    /** How much louder or quieter stage mode plays it, in decibels. */
    @ColumnInfo(defaultValue = "0") val trimDb: Int = 0,
    /** Whether stage mode goes straight on to the next song. Null to do as the setting says. */
    val playsOn: Boolean? = null,
)

/** Something the user wrote about a song, either in general or about one moment in it. */
@Entity(
    tableName = "notes",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["trackId"])],
)
data class Note(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: Long,
    /** Where in the song this is about. Null for a note about the whole song. */
    val positionMs: Long?,
    val text: String,
    val createdAt: Long,
)

/** Lyrics the user added, from a file or by typing. Lyrics inside the song itself are read when needed. */
@Entity(
    tableName = "lyrics",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class SavedLyrics(
    @PrimaryKey val trackId: Long,
    /** A file's text as it was, or else what [TypedLyrics] writes. */
    val text: String,
    /** Whether the user typed, pasted or timed these, rather than just adding a file. */
    @ColumnInfo(defaultValue = "0") val typed: Boolean = false,
) {
    fun read(): Lyrics? = if (typed) TypedLyrics.read(text) else Lyrics.parse(text)
}

/** A tab, score, PDF or pictures to follow while practising a song. */
@Entity(
    tableName = "scores",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class SavedScore(
    @PrimaryKey val trackId: Long,
    /** Earshot's copy of the file, as [io.github.varunvf.player.score.ScoreShelf] names it. */
    val file: String,
    /**
     * Where bars start in the song, as [io.github.varunvf.player.score.BarMark.write] puts it. For a PDF or
     * pictures, when the pages turn, as [io.github.varunvf.player.score.PageTurns] writes them.
     */
    val marks: String = "",
    /** What was shown last: which instrument, and how it's written. Null until the user picks. */
    val part: Int? = null,
    val notation: String? = null,
    /** For a text tab: whether to use the song's tuning, even though the letters beside the strings say another. */
    @ColumnInfo(defaultValue = "0") val prefersSongTuning: Boolean = false,
    /** For a PDF or pictures without a song: the metronome in its place, as [io.github.varunvf.player.score.Clicks] writes it. */
    val clicks: String? = null,
)

/** How an instrument is set up for a song. */
@Entity(
    tableName = "song_tunings",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class SongTuning(
    @PrimaryKey val trackId: Long,
    /** The notes of the strings, as [Tuning] writes them. Null if the user only gave a capo. */
    val strings: String? = null,
    /** The fret that the capo is on. 0 for none. */
    val capo: Int = 0,
) {
    val tuning: Tuning? get() = Tuning.read(strings)

    val isEmpty: Boolean get() = tuning == null && capo == 0

    /** Such as "Drop D, capo 2". */
    override fun toString(): String {
        val name = tuning?.let { if (it == Tuning.Standard) "Standard tuning" else it.name }
        val fret = "capo $capo".takeIf { capo > 0 }
        return if (name == null) fret.orEmpty().replaceFirstChar(Char::uppercase) else listOfNotNull(name, fret).joinToString(", ")
    }

    companion object {
        val CAPOS = 0..12
    }
}

/** Words with chords above them, to play along with a song. */
@Entity(
    tableName = "chord_sheets",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class SavedChords(
    @PrimaryKey val trackId: Long,
    /** What [io.github.varunvf.player.chords.ChordSheet.write] writes. */
    val sheet: String,
    /** The shapes the user picked in place of the usual ones, such as "G 3-2-0-0-3-3", with a line for each. */
    @ColumnInfo(defaultValue = "") val shapes: String = "",
    /** Whether to show just the names of the chords, once the user knows the song. */
    @ColumnInfo(defaultValue = "0") val hidesShapes: Boolean = false,
) {
    /** By the chord's name. */
    val pickedShapes: Map<String, ChordShape>
        get() = shapes.lines().mapNotNull { line -> ChordShape.read(line.substringAfter(' '))?.let { line.substringBefore(' ') to it } }.toMap()

    /** With a shape for a chord, or the usual one again if [shape] is null. */
    fun withShape(name: String, shape: ChordShape?): SavedChords {
        val picked = if (shape == null) pickedShapes - name else pickedShapes + (name to shape)
        return copy(shapes = picked.entries.joinToString("\n") { (chord, frets) -> "$chord $frets" })
    }
}

/** A playlist that fills itself. [rules] is what [SmartRules.toJson] writes. */
@Entity(tableName = "smart_playlists")
data class SmartPlaylist(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val rules: String,
    val createdAt: Long,
)

/** A named part of a song, such as the bridge, to practise on its own. */
@Entity(
    tableName = "sections",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["trackId"])],
)
data class Section(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: Long,
    val name: String,
    val startMs: Long,
    val endMs: Long,
)

/** How the user last practised a song. */
@Entity(
    tableName = "practice",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class Practice(
    @PrimaryKey val trackId: Long,
    /** Percent of the song's own speed. */
    val speed: Int = 100,
    val semitones: Int = 0,
    /** The part that repeats. A missing end means the start or end of the song. */
    val loopStartMs: Long? = null,
    val loopEndMs: Long? = null,
    /** Clicks before each repeat. 0 for none. */
    val countInBeats: Int = 0,
    /** The song's tempo at full speed, for the count-in. */
    val bpm: Int = USUAL_BPM,
    /** Whether to speed up from [speed] to [trainerTarget] as the loop repeats. */
    val trainer: Boolean = false,
    val trainerTarget: Int = 100,
    val trainerStep: Int = 5,
    val trainerRepeats: Int = 2,
    /** Fine tuning, in hundredths of a semitone. */
    @ColumnInfo(defaultValue = "0") val cents: Int = 0,
    /** Silence between repeats. */
    @ColumnInfo(defaultValue = "0") val gapMs: Int = 0,
    /** Several parts to repeat one after the other, as [withParts] writes them. Null for just the one above. */
    val parts: String? = null,
    /** Whether the user set [bpm], rather than Earshot working it out. */
    @ColumnInfo(defaultValue = "0") val bpmChosen: Boolean = false,
    /** How many repeats the speed trainer has counted, so that it carries on from there next time. */
    @ColumnInfo(defaultValue = "0") val repeatsDone: Int = 0,
    /** A moment in the song that the user tapped as being on a beat. */
    val beatAtMs: Long? = null,
) {
    /** The parts being played one after the other, in order. Empty when it's just the loop. */
    val partList: List<LongRange>
        get() = parts.orEmpty().split(',').mapNotNull { part ->
            val start = part.substringBefore('-').toLongOrNull()
            val end = part.substringAfter('-', "").toLongOrNull()
            if (start != null && end != null && end > start) start..end else null
        }

    /** Plays [ranges] in a row. The loop then runs from the start of the first to the end of the last. */
    fun withParts(ranges: Collection<LongRange>): Practice {
        val sorted = ranges.distinct().sortedWith(compareBy({ it.first }, { it.last }))
        return copy(
            loopStartMs = sorted.firstOrNull()?.first,
            loopEndMs = sorted.maxOfOrNull { it.last },
            parts = if (sorted.size > 1) sorted.joinToString(",") { "${it.first}-${it.last}" } else null,
        )
    }

    companion object {
        const val USUAL_BPM = 100
    }

    /** The speed for a repeat of the loop, after [repeatsDone] have finished. */
    fun speedAfter(repeatsDone: Int): Int =
        if (!trainer || trainerTarget <= speed) speed
        else (speed + trainerStep * (repeatsDone / trainerRepeats.coerceAtLeast(1))).coerceAtMost(trainerTarget)
}

/** How far into a long song or recording the user got. */
@Entity(
    tableName = "resume_points",
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
)
data class ResumePoint(
    @PrimaryKey val trackId: Long,
    val positionMs: Long,
)

/** A list of songs being played, and how far it has got. The one used last is the one that's playing. */
@Entity(tableName = "queues")
data class SavedQueue(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val currentIndex: Int = 0,
    val positionMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = 0,
    val lastUsedAt: Long,
    /** Whether the user put it together, so that playing something else shouldn't replace it. */
    @ColumnInfo(defaultValue = "0") val edited: Boolean = false,
)

@Entity(
    tableName = "queue_entries",
    foreignKeys = [
        ForeignKey(SavedQueue::class, ["id"], ["queueId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index(value = ["queueId", "position"]), Index(value = ["trackId"])],
)
data class QueueEntry(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val queueId: Long,
    val trackId: Long,
    val position: Int,
)

/** One time a song was heard, for the listening stats. */
@Entity(
    tableName = "listens",
    primaryKeys = ["trackId", "startedAt"],
    foreignKeys = [ForeignKey(Track::class, ["id"], ["trackId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["startedAt"])],
)
data class Listen(
    val trackId: Long,
    val startedAt: Long,
    val heardMs: Long,
    /** Whether it was heard for long enough to count as played. */
    val counted: Boolean,
)
