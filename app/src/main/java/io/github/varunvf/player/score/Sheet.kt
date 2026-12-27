package io.github.varunvf.player.score

import alphaTab.LayoutMode
import alphaTab.LogLevel
import alphaTab.Logger
import alphaTab.NotationElement
import alphaTab.Settings
import alphaTab.StaveProfile
import alphaTab.TabRhythmMode
import alphaTab.collections.DoubleList
import alphaTab.core.ecmaScript.Uint8Array
import alphaTab.importer.ScoreLoader
import alphaTab.midi.AlphaSynthMidiFileHandler
import alphaTab.midi.IMidiFileHandler
import alphaTab.midi.MidiFile
import alphaTab.midi.MidiFileGenerator
import alphaTab.model.Color
import alphaTab.model.FlatSyncPoint
import alphaTab.model.Score
import alphaTab.rendering.ScoreRenderer
import alphaTab.synth.AlphaSynthAudioExporter
import alphaTab.synth.AudioExportOptions
import android.content.Context
import android.graphics.Bitmap
import io.github.varunvf.player.data.Section
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong
import alphaTab.collections.List as TabList
import alphaTab.core.ecmaScript.Set as TabSet

/** How a part is written down. */
enum class Notation { Tab, Both, Notes }

/** One instrument in a score. */
data class Part(val index: Int, val name: String, val hasTab: Boolean, val isDrums: Boolean)

/** A note as it's played. [key] is its number on a MIDI keyboard, or null for a drum. */
data class SheetNote(val part: Int, val startMs: Double, val endMs: Double, val key: Int?)

/** Colours for drawing a score, as Android colour numbers. */
data class SheetColours(val notes: Int, val lines: Int, val quiet: Int)

/** alphaTab couldn't read or play something. */
class ScoreException(cause: Throwable) : Exception(cause)

/** What alphaTab throws is neither an [Exception] nor an [Error], so it would get past everything that expects one of those. */
private inline fun <T> catchable(work: () -> T): T = try {
    work()
} catch (e: Throwable) {
    throw if (e is Exception || e is Error) e else ScoreException(e)
}

/** A tab or score. Not for use from several threads at once, apart from what's read when it's made. */
class Sheet private constructor(private val score: Score) {
    val title: String = score.title
    val artist: String = score.artist
    val bpm: Double = score.tempo
    val parts: List<Part> = score.tracks.toList().map { track ->
        val drums = track.staves.any { it.isPercussion }
        val tabbed = track.staves.filter { it.isStringed && it.showTablature }
        // So that either can be shown, whichever the file asks for.
        if (!drums) tabbed.forEach { it.showStandardNotation = true }
        Part(track.index.toInt(), track.name.trim(), tabbed.any() && !drums, drums)
    }.let { parts ->
        // Every part needs a name to be picked by, and a band can have two of the same instrument.
        val names = parts.map { it.name.ifEmpty { "Part ${it.index + 1}" } }
        parts.mapIndexed { i, part ->
            val same = names.take(i).count { it == names[i] }
            part.copy(name = if (same == 0) names[i] else "${names[i]} ${same + 1}")
        }
    }

    /** What the file itself calls the part that starts at each bar, if anything. The score says these already. */
    private val headings: List<String?> = score.masterBars.toList().map { it.section?.text?.trim() }

    /** What's played, with repeats written out. */
    val bars: List<PlayedBar>

    /** Every note, in order, going by the score's own tempo. */
    val notes: List<SheetNote>

    /** How long it takes to play at its own tempo. */
    val lengthMs: Long get() = bars.last().endMs.roundToLong()

    private val ticks: Ticks
    private val beats = generate(MidiFile()).tickLookup

    init {
        ticks = Ticks(beats.masterBars.toList().flatMap { bar -> bar.tempoChanges.toList().map { it.tick to it.tempo } })
        val passes = HashMap<Int, Int>()
        bars = beats.masterBars.toList().map { played ->
            val bar = played.masterBar.index.toInt()
            val pass = passes.merge(bar, 1, Int::plus)!! - 1
            PlayedBar(bar, pass, ticks.toMs(played.start), ticks.toMs(played.end))
        }
        val found = ArrayList<SheetNote>()
        MidiFileGenerator(score, null, object : IMidiFileHandler by AlphaSynthMidiFileHandler(MidiFile()) {
            override fun addNote(track: Double, start: Double, length: Double, key: Double, velocity: Double, channel: Double) {
                val part = parts[track.toInt()]
                found += SheetNote(part.index, ticks.toMs(start), ticks.toMs(start + length), key.toInt().takeIf { !part.isDrums })
            }
        }).generate()
        notes = found.sortedBy { it.startMs }
    }

    private fun generate(into: MidiFile, wrap: (IMidiFileHandler) -> IMidiFileHandler = { it }) =
        MidiFileGenerator(score, null, wrap(AlphaSynthMidiFileHandler(into))).apply { generate() }

    /**
     * Lays out one part to fit [widthPx]. The pictures are drawn later, as they're needed. With [labelled], there's room
     * above each line for the names of the song's sections.
     */
    fun layOut(
        context: Context, part: Int, notation: Notation, widthPx: Int, density: Float, colours: SheetColours, labelled: Boolean = false,
    ): SheetLayout = catchable {
        SheetCanvas.register(context)
        val settings = Settings()
        settings.core.engine = SheetCanvas.ENGINE
        settings.core.enableLazyLoading = true
        settings.display.layoutMode = LayoutMode.Page
        settings.display.scale = density.toDouble()
        settings.display.barCountPerPartial = 4.0
        // In pixels, unlike the rest. A line's bar number is centred on its left end, so it needs room beside it.
        settings.display.padding = DoubleList(NUMBER_ROOM * density, 4.0 * density, 8.0 * density, 8.0 * density)
        if (labelled) {
            settings.display.firstSystemPaddingTop += LABEL_ROOM
            settings.display.systemPaddingTop += LABEL_ROOM
            settings.display.systemPaddingBottom = 0.0
        }
        settings.display.staveProfile = when {
            !parts[part].hasTab -> StaveProfile.Score
            notation == Notation.Tab -> StaveProfile.Tab
            notation == Notation.Notes -> StaveProfile.Score
            else -> StaveProfile.ScoreTab
        }
        if (notation == Notation.Tab) settings.notation.rhythmMode = TabRhythmMode.ShowWithBars
        // Earshot says these above the score.
        for (said in listOf(
            NotationElement.ScoreTitle, NotationElement.ScoreSubTitle, NotationElement.ScoreArtist, NotationElement.ScoreAlbum,
            NotationElement.ScoreWords, NotationElement.ScoreMusic, NotationElement.ScoreWordsAndMusic, NotationElement.TrackNames,
        )) settings.notation.elements.set(said, false)
        with(settings.display.resources) {
            mainGlyphColor = colours.notes.asColor()
            scoreInfoColor = colours.notes.asColor()
            secondaryGlyphColor = colours.quiet.asColor()
            barNumberColor = colours.quiet.asColor()
            staffLineColor = colours.lines.asColor()
            barSeparatorColor = colours.lines.asColor()
        }
        val renderer = ScoreRenderer(settings)
        renderer.width = widthPx.toDouble()
        val pieces = ArrayList<SheetPiece>()
        var height = 0.0
        var problem: Throwable? = null
        renderer.error.on { problem = it }
        renderer.partialLayoutFinished.on { pieces += SheetPiece(it.id, it.x.toInt(), it.y.toInt(), it.width.toInt(), it.height.toInt()) }
        renderer.renderFinished.on { height = it.totalHeight }
        renderer.renderScore(score, DoubleList(part.toDouble()), null)
        problem?.let { throw it }
        val bounds = checkNotNull(renderer.boundsLookup) { "Nothing was laid out" }

        fun box(bar: Int) = bounds.findMasterBarByIndex(bar.toDouble())?.visualBounds?.let { b -> Box(b.x, b.y, b.x + b.w, b.y + b.h) }
        val boxes = score.masterBars.toList().indices.map(::box)
        val shown = TabSet<Double>(listOf(part.toDouble()))
        val stops = ArrayList<Stop>()
        beats.masterBars.toList().forEachIndexed { played, bar ->
            val box = boxes[bar.masterBar.index.toInt()] ?: return@forEachIndexed
            val here = stops.size
            var slice = bar.firstBeat
            while (slice != null) {
                val x = slice.getVisibleBeatAtStart(shown)?.let(bounds::findBeat)?.onNotesX
                // Voices written together can be a little out of order.
                if (x != null && (stops.size == here || x > stops.last().x)) stops += Stop(ticks.toMs(bar.start + slice.start), x, played)
                slice = slice.nextBeat
            }
            if (stops.size == here) stops += Stop(bars[played].startMs, box.left, played)
        }
        SheetLayout(renderer, widthPx, height.toInt(), pieces.sortedBy { it.y }, boxes, stops, bars, headings)
    }

    /**
     * Plays some of the [parts], by their numbers, on a synthesizer into a WAV file, lined up so that it can take the
     * recording's place.
     */
    fun play(context: Context, parts: Set<Int>, timing: ScoreTiming, into: File, onProgress: (Float) -> Unit = {}, checkActive: () -> Unit = {}) = catchable {
        // A mark at every bar, counted from the first one: the synthesizer always starts there.
        val startsAt = timing.songMs(bars.first().startMs)
        val marks = TabList<FlatSyncPoint>()
        for (bar in bars) marks.push(FlatSyncPoint(bar.bar.toDouble(), 0.0, bar.pass.toDouble(), timing.songMs(bar.startMs) - startsAt))
        val last = bars.last()
        marks.push(FlatSyncPoint(last.bar.toDouble(), 1.0, last.pass.toDouble(), timing.songMs(last.endMs) - startsAt))
        score.applyFlatSyncPoints(marks)

        val midi = MidiFile()
        val made = generate(midi) { all ->
            object : IMidiFileHandler by all {
                override fun addNote(track: Double, start: Double, length: Double, key: Double, velocity: Double, channel: Double) {
                    if (track.toInt() in parts) all.addNote(track, start, length, key, velocity, channel)
                }
            }
        }
        val options = AudioExportOptions().apply {
            sampleRate = SAMPLE_RATE.toDouble()
            useSyncPoints = true
        }
        val synth = AlphaSynthAudioExporter(options)
        synth.loadMidiFile(midi)
        synth.updateSyncPoints(made.syncPoints)
        synth.applyTranspositionPitches(made.transpositionPitches)
        synth.loadSoundFont(Uint8Array(context.assets.open(SOUNDS).use { it.readBytes() }.asUByteArray()))
        synth.setup()

        val total = timing.songMs(last.endMs)
        WavWriter(into, SAMPLE_RATE).use { wav ->
            // Negative if the recording starts partway through the score.
            var skip = -(startsAt * SAMPLE_RATE / 1000).toLong()
            if (skip < 0) wav.silence(-skip)
            while (true) {
                checkActive()
                val chunk = synth.render(CHUNK_MS) ?: break
                val samples = chunk.samples.data
                val frames = chunk.samples.length.toInt() / 2
                val from = skip.coerceIn(0, frames.toLong()).toInt()
                if (skip > 0) skip -= from
                wav.write(samples, from, frames)
                onProgress(((startsAt + chunk.currentTime) / total).toFloat().coerceIn(0f, 1f))
            }
        }
    }

    /** Turns places in the score, counted in ticks, into milliseconds at the score's own tempo. */
    private class Ticks(changes: List<Pair<Double, Double>>) {
        private val changes = changes.sortedBy { it.first }.distinct()
        private val at = DoubleArray(this.changes.size)

        init {
            for (i in 1 until at.size) {
                val (tick, tempo) = this.changes[i - 1]
                at[i] = at[i - 1] + ms(this.changes[i].first - tick, tempo)
            }
        }

        fun toMs(tick: Double): Double {
            val i = changes.indexOfLast { it.first <= tick }.coerceAtLeast(0)
            return at[i] + ms(tick - changes[i].first, changes[i].second)
        }

        private fun ms(ticks: Double, tempo: Double) = ticks * 60_000 / (tempo * TICKS_PER_BEAT)
    }

    companion object {
        const val SAMPLE_RATE = 44_100

        /** How much is left above a line for names, in dp. */
        const val LABEL_ROOM = 22.0
        private const val NUMBER_ROOM = 12.0
        private const val TICKS_PER_BEAT = 960

        /** GeneralUser GS by S. Christian Collins, cut down to the usual instruments by alphaTab. It isn't in alphaTab 1.9 itself. */
        private const val SOUNDS = "sounds/instruments.sf3"
        private const val CHUNK_MS = 500.0

        /** Reads a Guitar Pro, MusicXML or text tab file. Throws if it isn't one. */
        fun read(bytes: ByteArray, text: () -> String? = { null }): Sheet = catchable {
            Logger.logLevel = LogLevel.None
            val known = runCatching { ScoreLoader.loadScoreFromBytes(Uint8Array(bytes.asUByteArray())) }
            val score = known.getOrElse { problem -> ScoreLoader.loadAlphaTex(text() ?: throw problem) }
            require(score.tracks.length > 0 && score.masterBars.length > 0) { "Nothing to show" }
            Sheet(score)
        }

        private fun Int.asColor() = Color(
            (this shr 16 and 255).toDouble(), (this shr 8 and 255).toDouble(), (this and 255).toDouble(), (this ushr 24).toDouble(),
        )
    }
}

/** A place on the drawn score. */
data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double)

/** A stretch of the score that's drawn in one go. */
data class SheetPiece(val id: String, val x: Int, val y: Int, val width: Int, val height: Int)

/** Where the cursor is at one moment in the score. */
data class Stop(val scoreMs: Double, val x: Double, val played: Int)

/** Where the cursor should be drawn. */
data class CursorAt(val x: Float, val top: Float, val bottom: Float, val played: Int)

/**
 * The name of a section of the song, or more than one if they start at the same place. It goes above [top]. [text] is empty
 * if the score says the name itself.
 */
data class SheetLabel(val text: String, val x: Float, val top: Float, val sections: List<Section>)

/** One part, laid out for one width of screen. */
class SheetLayout(
    private val renderer: ScoreRenderer?,
    val width: Int,
    val height: Int,
    val pieces: List<SheetPiece>,
    /** Where each bar on the page is. */
    val boxes: List<Box?>,
    private val stops: List<Stop>,
    private val bars: List<PlayedBar>,
    private val headings: List<String?>,
) {
    /** Draws one piece. Slow, so call it from a background thread, one at a time. */
    fun draw(piece: SheetPiece): Bitmap? {
        val renderer = renderer ?: return null
        var drawn: Bitmap? = null
        val stop = renderer.partialRenderFinished.on { if (it.id == piece.id) drawn = it.renderResult as? Bitmap }
        renderer.renderResult(piece.id)
        stop()
        return drawn
    }

    /** Where the cursor is at [scoreMs]. It glides from each note to the next. */
    fun cursor(scoreMs: Double): CursorAt? {
        if (stops.isEmpty()) return null
        var low = 0
        var high = stops.size
        while (low < high) {
            val middle = (low + high) / 2
            if (stops[middle].scoreMs <= scoreMs) low = middle + 1 else high = middle
        }
        val stop = stops[(low - 1).coerceAtLeast(0)]
        val box = boxes[bars[stop.played].bar] ?: return null
        val next = stops.getOrNull(low)?.takeIf { low > 0 }
        val nextBox = next?.let { boxes[bars[it.played].bar] }
        // Goes to the end of the bar when what's next is on another line, or back at the start of a repeat.
        val along = next != null && nextBox?.top == box.top && next.x > stop.x && next.played - stop.played <= 1
        val toX = if (along) next.x else box.right
        val toMs = next?.scoreMs ?: bars.last().endMs
        val part = if (toMs > stop.scoreMs) ((scoreMs - stop.scoreMs) / (toMs - stop.scoreMs)).coerceIn(0.0, 1.0) else 0.0
        return CursorAt((stop.x + (toX - stop.x) * part).toFloat(), box.top.toFloat(), box.bottom.toFloat(), stop.played)
    }

    /** Where to write the names of the song's sections. Leaves out ones from before or after what's written down. */
    fun labels(sections: List<Section>, timing: ScoreTiming): List<SheetLabel> = sections
        .filter { it.endMs > timing.songMs(bars.first().startMs) && it.startMs < timing.songMs(bars.last().endMs) }
        .mapNotNull { section -> labelAt(section, timing) }
        .groupBy { it.x to it.top }
        .map { (at, same) -> SheetLabel(same.map { it.text }.filter { it.isNotEmpty() }.distinct().joinToString(" · "), at.first, at.second, same.flatMap { it.sections }) }
        .sortedWith(compareBy({ it.top }, { it.x }))

    private fun labelAt(section: Section, timing: ScoreTiming): SheetLabel? {
        val at = timing.scoreMs(section.startMs.toDouble()).coerceAtLeast(bars.first().startMs)
        val near = bars.indexOfLast { it.startMs <= at }
        // Sections are marked by hand as the song plays, so they start a little before or after a bar does.
        val into = (at - bars[near].startMs) / (bars[near].endMs - bars[near].startMs)
        val played = if (into > 1 - LOOSE && near < bars.lastIndex) near + 1 else near
        val bar = bars[played].bar
        val box = boxes[bar] ?: return null
        val atStart = played != near || into < LOOSE
        val said = atStart && headings[bar].equals(section.name.trim(), ignoreCase = true)
        return SheetLabel(if (said) "" else section.name, if (atStart) box.left.toFloat() else cursor(at)?.x ?: return null, box.top.toFloat(), listOf(section))
    }

    /** The bar on the page at a point, or null if there isn't one. */
    fun barAt(x: Float, y: Float): Int? =
        boxes.indexOfFirst { it != null && x >= it.left && x < it.right && y >= it.top - NEAR && y <= it.bottom + NEAR }.takeIf { it >= 0 }

    /** The bar on the page that's nearest to a point. Being on the right line matters most. */
    fun barNear(x: Float, y: Float): Int? = boxes.indices.filter { boxes[it] != null }.minWithOrNull(
        compareBy({ boxes[it]!!.run { maxOf(top - y, y - bottom, 0.0) } }, { boxes[it]!!.run { maxOf(left - x, x - right, 0.0) } }),
    )

    private companion object {
        const val NEAR = 24

        /** How far from the start of a bar still counts as its start. */
        const val LOOSE = 0.2
    }
}

/** Writes sound to a file as it's made. In one channel, as it's one instrument. */
internal class WavWriter(file: File, private val rate: Int) : AutoCloseable {
    private val out = RandomAccessFile(file, "rw").apply {
        setLength(0)
        write(ByteArray(HEADER))
    }
    private var frames = 0L

    fun silence(count: Long) {
        var left = count
        val none = ByteArray(8192)
        while (left > 0) {
            val n = minOf(left, 4096L).toInt()
            out.write(none, 0, n * 2)
            left -= n
        }
        frames += count
    }

    /** Mixes both channels of [samples] into one, from frame [from] up to [to]. */
    fun write(samples: FloatArray, from: Int, to: Int) {
        val bytes = ByteBuffer.allocate((to - from) * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in from until to) {
            val level = (samples[i * 2] + samples[i * 2 + 1]) / 2 * LOUDER
            bytes.putShort((level.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort())
        }
        out.write(bytes.array())
        frames += to - from
    }

    fun write(samples: ShortArray) {
        val bytes = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (sample in samples) bytes.putShort(sample)
        out.write(bytes.array())
        frames += samples.size
    }

    override fun close() {
        val size = (frames * 2).toInt()
        val header = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(HEADER - 8 + size).put("WAVEfmt ".toByteArray()).putInt(16)
        header.putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        header.put("data".toByteArray()).putInt(size)
        out.seek(0)
        out.write(header.array())
        out.close()
    }

    private companion object {
        const val HEADER = 44
        const val LOUDER = 2f
    }
}
