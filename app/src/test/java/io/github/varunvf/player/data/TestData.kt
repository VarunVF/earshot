package io.github.varunvf.player.data

import androidx.media3.inspector.MetadataRetriever

fun track(
    id: Long = 0,
    title: String = "Song $id",
    artist: String? = null,
    album: String? = null,
    folder: String = "Music",
    path: String? = "/storage/emulated/0/$folder/$title.mp3",
    uri: String = "content://media/$id",
    source: String = SOURCE_MEDIASTORE,
    durationMs: Long = 200_000 + id * 1000,
    sizeBytes: Long = 1_000_000 + id,
    dateAddedSec: Long = 1000,
    favourite: Boolean = false,
    playCount: Int = 0,
    lastPlayedAt: Long? = null,
    trackNumber: Int? = null,
    albumArtist: String? = null,
    year: Int? = null,
    genre: String? = null,
) = Track(
    id, uri, source, null, title, artist, album, durationMs, folder, "audio/mpeg", sizeBytes, dateAddedSec,
    favourite, playCount, lastPlayedAt, path, trackNumber, albumArtist, year, genre,
)

fun found(
    id: Long,
    title: String = "Song $id",
    folder: String = "Music",
    path: String? = "/storage/emulated/0/$folder/$title.mp3",
    durationMs: Long = 200_000 + id * 1000,
    sizeBytes: Long = 1_000_000 + id,
    trackNumber: Int? = null,
) = FoundAudio(
    id, "content://media/$id", title, null, null, durationMs, folder, "audio/mpeg", sizeBytes, 1000,
    path, trackNumber, null, null,
)

/**
 * For tests that wait for a song's tags, as turning practice mode on does. Only a few files are read at
 * once, and a test that ends while one is being read keeps its place, so enough of those would block every later read.
 */
fun allowManyTagReads() = MetadataRetriever.setMaximumParallelRetrievals(1_000)
