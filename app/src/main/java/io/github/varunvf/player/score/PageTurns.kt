package io.github.varunvf.player.score

import kotlin.math.abs

/** A moment in the song where the music reaches a page. */
data class PageTurn(
    /** Which page of the score, from 0. */
    val page: Int,
    val songMs: Long,
)

/**
 * When each page of a PDF, or each picture, comes up in the song. A page can come up more than once, for repeats. Unless it's empty,
 * the first turn is at the very start, for the page that the song opens on.
 */
class PageTurns(turns: List<PageTurn> = emptyList()) {
    val turns: List<PageTurn> = turns.filter { it.page >= 0 && it.songMs >= 0 }
        // Of two at the same moment, the later one in the list is what the user said last.
        .associateBy { it.songMs }.values.sortedBy { it.songMs }
        .let { if (it.isEmpty() || it[0].songMs == 0L) it else listOf(PageTurn(0, 0)) + it }

    val isEmpty: Boolean get() = turns.isEmpty()

    /** Which of the turns is on at [songMs]. */
    fun at(songMs: Long): Int = turns.indexOfLast { it.songMs <= songMs }.coerceAtLeast(0)

    /** When [page] comes up: the time nearest to [songMs], if there are several. Null if it never does. */
    fun nearest(page: Int, songMs: Long): PageTurn? = turns.filter { it.page == page }.minByOrNull { abs(it.songMs - songMs) }

    /** Says that a page comes up at [songMs]. It takes the place of any other turn just before or after. */
    fun with(page: Int, songMs: Long) =
        PageTurns(turns.filter { it.songMs == 0L || abs(it.songMs - songMs) > SAME_MS } + PageTurn(page, songMs))

    fun without(index: Int) = PageTurns(turns.filterIndexed { i, _ -> i != index })

    fun changed(index: Int, turn: PageTurn) = PageTurns(turns.filterIndexed { i, _ -> i != index } + turn)

    /** Leaves out pages that a score of [count] pages doesn't have. */
    fun upTo(count: Int) = PageTurns(turns.filter { it.page < count })

    /** For pages in a new order. [order] is where each was before, and turns to any that aren't in it are left out. */
    fun reordered(order: List<Int>) = PageTurns(turns.mapNotNull { turn -> order.indexOf(turn.page).takeIf { it >= 0 }?.let { turn.copy(page = it) } })

    /** What to show for a moment in the song. */
    data class Shown(
        /** Which of the turns this is. */
        val turn: Int,
        val page: Int,
        /** The next page that isn't this one, in the order that they'll be played. Null if there are no more. */
        val next: Int?,
        /** How far through its turn the song is, from 0 to 1. */
        val through: Float,
    )

    /**
     * What to show at [songMs], [aheadMs] before it's needed. The song plays [parts] in a row and over again if there
     * are any, so the page before a jump is followed by the one that it jumps to. Null if no turns have been set.
     */
    fun shown(songMs: Long, aheadMs: Long, parts: List<LongRange>, durationMs: Long): Shown? {
        if (isEmpty) return null
        var at = songMs + aheadMs
        // Past the end of the last part, the song just plays on.
        var part = parts.indexOfFirst { songMs < it.last }
        var jumps = 0
        while (part >= 0 && at >= parts[part].last && jumps++ < MOST_JUMPS) {
            val over = at - parts[part].last
            part = (part + 1) % parts.size
            at = parts[part].first + over
        }
        val turn = turnIn(at, parts.getOrNull(part))
        val start = turns[turn].songMs
        val end = turns.getOrNull(turn + 1)?.songMs ?: durationMs
        val through = if (end > start) ((at - start).toFloat() / (end - start)).coerceIn(0f, 1f) else 0f
        return Shown(turn, turns[turn].page, next(turn, part, parts), through)
    }

    private fun next(from: Int, fromPart: Int, parts: List<LongRange>): Int? {
        var turn = from
        var part = fromPart
        repeat(turns.size + parts.size + 1) {
            val now = parts.getOrNull(part)
            val following = turn + 1
            if (following < turns.size && (now == null || !isBrief(turns[following], now))) {
                turn = following
            } else {
                if (now == null) return null
                part = (part + 1) % parts.size
                turn = turnIn(parts[part].first, parts[part])
            }
            if (turns[turn].page != turns[from].page) return turns[turn].page
        }
        return null
    }

    /** Which turn is on in [part]. A page that would only flash up as the part ends is left out. */
    private fun turnIn(songMs: Long, part: LongRange?): Int {
        var turn = at(songMs)
        while (part != null && turn > 0 && turns[turn].songMs > part.first && isBrief(turns[turn], part)) turn--
        return turn
    }

    /** Neither loops nor turns are set to the exact moment, so one can end a little after the other. */
    private fun isBrief(turn: PageTurn, part: LongRange) = turn.songMs > part.last - BRIEF_MS

    /** For keeping turns in the database: a line for each, as "4 11800". */
    override fun toString(): String = turns.joinToString("\n") { "${it.page} ${it.songMs}" }

    override fun equals(other: Any?) = other is PageTurns && other.turns == turns

    override fun hashCode() = turns.hashCode()

    companion object {
        fun read(text: String) = PageTurns(
            text.lines().mapNotNull { line ->
                PageTurn(line.substringBefore(' ').toIntOrNull() ?: return@mapNotNull null, line.substringAfter(' ', "").toLongOrNull() ?: return@mapNotNull null)
            },
        )

        private const val SAME_MS = 1000L
        private const val BRIEF_MS = 1000L
        private const val MOST_JUMPS = 20
    }
}

/**
 * Two pages side by side. The page being played stays where it is, and the other side changes to the page that comes
 * after it, so nothing moves while it's being read.
 */
data class Spread(val left: Int?, val right: Int?, val onLeft: Boolean = true) {
    fun turn(page: Int, next: Int?): Spread = when (page) {
        left -> Spread(page, next ?: right, onLeft = true)
        right -> Spread(next ?: left, page, onLeft = false)
        else -> Spread(page, next)
    }
}
