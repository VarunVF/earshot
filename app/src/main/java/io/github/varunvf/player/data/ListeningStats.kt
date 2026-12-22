package io.github.varunvf.player.data

/** Something listened to, and for how long. */
data class Heard<T>(val what: T, val heardMs: Long, val plays: Int)

data class ListeningStats(
    val heardMs: Long,
    val plays: Int,
    val songs: List<Heard<Track>>,
    val artists: List<Heard<String>>,
    val albums: List<Heard<String>>,
) {
    companion object {
        /** Adds up what was heard, most listened to first. */
        fun of(heard: List<HeardTrack>): ListeningStats {
            fun by(name: (Track) -> String?) = heard.filter { name(it.track) != null }
                .groupBy { name(it.track)!! }
                .map { (key, songs) -> Heard(key, songs.sumOf { it.heardMs }, songs.sumOf { it.plays }) }
                .sortedByDescending { it.heardMs }
            return ListeningStats(
                heardMs = heard.sumOf { it.heardMs },
                plays = heard.sumOf { it.plays },
                songs = heard.sortedByDescending { it.heardMs }.map { Heard(it.track, it.heardMs, it.plays) },
                artists = by { it.artist },
                albums = by { it.album },
            )
        }
    }
}
