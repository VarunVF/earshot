package io.github.varunvf.player.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What someone listened to over one year. */
data class YearReview(
    val year: Int,
    val totals: ListeningStats,
    /** Time listened in each month, January first. */
    val monthsMs: List<Long>,
    val busiestDay: LocalDate,
    val busiestDayMs: Long,
    /** The most days in a row with some listening. */
    val longestStreak: Int,
    val days: Int,
) {
    companion object {
        /** Null if nothing was heard that year. */
        fun of(year: Int, heard: List<HeardOnce>, zone: ZoneId = ZoneId.systemDefault()): YearReview? {
            fun day(h: HeardOnce) = Instant.ofEpochMilli(h.startedAt).atZone(zone).toLocalDate()
            val byDay = heard.filter { day(it).year == year }.groupBy(::day)
            if (byDay.isEmpty()) return null
            val msByDay = byDay.mapValues { (_, listens) -> listens.sumOf { it.heardMs } }
            val busiest = msByDay.maxBy { it.value }
            val songs = byDay.values.flatten().groupBy { it.track.id }.values.map { listens ->
                HeardTrack(listens.first().track, listens.sumOf { it.heardMs }, listens.count { it.counted })
            }
            return YearReview(
                year = year,
                totals = ListeningStats.of(songs),
                monthsMs = (1..12).map { month -> msByDay.filterKeys { it.monthValue == month }.values.sum() },
                busiestDay = busiest.key,
                busiestDayMs = busiest.value,
                longestStreak = longestStreak(byDay.keys),
                days = byDay.size,
            )
        }

        private fun longestStreak(days: Set<LocalDate>): Int =
            days.filter { it.minusDays(1) !in days }
                .maxOf { first -> generateSequence(first) { it.plusDays(1) }.takeWhile { it in days }.count() }

        /** When a year starts and ends, for asking the database about it. */
        fun range(year: Int, zone: ZoneId = ZoneId.systemDefault()): LongRange {
            fun start(y: Int) = LocalDate.of(y, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
            return start(year) until start(year + 1)
        }
    }
}
