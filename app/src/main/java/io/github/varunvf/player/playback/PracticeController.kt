package io.github.varunvf.player.playback

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import io.github.varunvf.player.data.Onsets
import io.github.varunvf.player.data.Practice
import io.github.varunvf.player.data.PracticeDao
import io.github.varunvf.player.data.SteadyBeat
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PracticeState(
    val practice: Practice,
    /** The speed now, which the speed trainer raises as it goes. */
    val speed: Int,
    val repeatsDone: Int = 0,
    /** Between repeats: in the gap, or counting in. */
    val countingIn: Boolean = false,
    /** The beats being counted, or null outside the count-in. */
    val countIn: CountInBeats? = null,
    /** Where the song's beats fall, or empty if that isn't known. */
    val beats: List<Long> = emptyList(),
    /** The tempo Earshot heard in the song. Null until it has listened, or if it couldn't tell. */
    val heardBpm: Int? = null,
    val tempoFrom: TempoFrom = TempoFrom.Nowhere,
)

/** Where the tempo for practising a song came from. */
enum class TempoFrom { User, File, Song, Nowhere, StillListening }

/**
 * Practice mode for the song that's playing: its own speed and key, and a part that repeats.
 * The next song plays normally. Runs on the main thread, like the player.
 */
@OptIn(UnstableApi::class)
class PracticeController(
    private val dao: PracticeDao,
    private val scope: CoroutineScope,
    private val clicker: Clicker = AudioClicker(),
    /** Reads the tempo from a song's tags. */
    private val taggedBpm: suspend (trackId: Long) -> Int? = { null },
    /** Listens to a song for its beat, which can take a few seconds. */
    private val onsets: suspend (trackId: Long) -> Onsets? = { null },
    looper: Looper = Looper.getMainLooper(),
) : Player.Listener {
    private val _state = MutableStateFlow<PracticeState?>(null)

    /** Null when practice mode is off. */
    val state: StateFlow<PracticeState?> = _state.asStateFlow()

    /** Whether songs stop at their end when practice mode is off, as the sleep timer can ask for. */
    var stopAfterSong = false
        set(value) {
            field = value
            if (_state.value == null) player?.pauseAtEndOfMediaItems = value else prepareJumps()
        }

    /** Whether the sleep timer has run out, asked when the music would go on by itself. Asking also turns the timer off. */
    var isTimeToSleep: () -> Boolean = { false }

    /** Whether the music should stop instead of repeating, as the user wants it to at the end of the song. Asking also turns that off. */
    var isLastRepeat: () -> Boolean = { false }

    /** Keeps the phone awake with the screen off. The player only does so while it plays, not in the wait before a loop. */
    var stayAwake: (Boolean) -> Unit = {}

    private val handler = Handler(looper)
    private var player: ExoPlayer? = null
    private var smooth: SmoothLoops? = null

    /** The jump that makes a repeat, rather than going on to the next part. */
    private var jumpBack: SmoothLoops.Jump? = null
    private val partEnds = ArrayList<PlayerMessage>()
    private var heard: Onsets? = null
    private var starting: Job? = null
    private var listening: Job? = null
    private var findingBeats: Job? = null

    /** How long the song was when its beats were worked out. */
    private var beatsForMs = 0L
    private var saving: Job? = null

    /** While [hear] has both of a song's sounds in the queue. */
    private var swapping = false
    private val startMusic = Runnable {
        setCountingIn(false)
        if (!isTimeToSleep()) startPlayer()
    }
    private val startCountIn = Runnable { countIn() }
    private val repeatIfPassed = Runnable {
        val end = _state.value?.practice?.loopEndMs ?: return@Runnable
        if ((player?.currentPosition ?: 0) <= end) return@Runnable
        endLoop()
        // The player may be about to tell of the end after all, which would make a second repeat.
        watchLoopEnd()
    }

    /** With [smooth], loops go back to their start without a pause. */
    fun attach(player: ExoPlayer, smooth: SmoothLoops? = null) {
        this.player = player
        this.smooth = smooth
        smooth?.onMissed = { if (it == jumpBack) repeat() else jumpTo(it.startMs) }
        player.addListener(this)
    }

    fun detach() {
        stop()
        player?.removeListener(this)
        player = null
        smooth = null
    }

    /**
     * Turns practice mode on for the current song, set up as it was last time, without moving the song or starting
     * it. With [fresh], only the tempo is kept. The job ends once practice mode is on.
     */
    fun start(fresh: Boolean = false): Job? {
        val trackId = currentTrackId() ?: return null
        starting?.cancel()
        return scope.launch {
            val saved = (last(trackId) ?: Practice(trackId))
                .let { if (fresh) Practice(trackId, bpm = it.bpm, bpmChosen = it.bpmChosen, beatAtMs = it.beatAtMs) else it.sensible() }
            val tagged = if (saved.bpmChosen) null else taggedBpm(trackId)
            if (currentTrackId() != trackId) return@launch
            val practice = saved.copy(bpm = tagged ?: saved.bpm)
            val from = if (saved.bpmChosen) TempoFrom.User else if (tagged != null) TempoFrom.File else TempoFrom.StillListening
            val repeats = if (practice.trainer) practice.repeatsDone else 0
            _state.value = PracticeState(practice, practice.speedAfter(repeats), repeats, tempoFrom = from)
            if (fresh) save(practice)
            player?.pauseAtEndOfMediaItems = true
            applySpeed()
            watchLoopEnd()
            listen(trackId)
        }.also { starting = it }
    }

    /** How the song was set up the last time it was practised, or null if it never was. */
    suspend fun last(trackId: Long): Practice? {
        saving?.join()
        return dao.get(trackId)
    }

    /** One after the other, so that the latest change is the one that's kept. */
    private fun save(practice: Practice) {
        val before = saving
        saving = scope.launchSave {
            before?.join()
            dao.save(practice)
        }
    }

    /** Finds the beat, and the tempo too unless something better says what it is. */
    private fun listen(trackId: Long) {
        listening?.cancel()
        heard = null
        listening = scope.launch {
            val found = onsets(trackId)
            val bpm = found?.let { withContext(Dispatchers.Default) { it.tempo() } }
            val state = _state.value?.takeIf { it.practice.trackId == trackId } ?: return@launch
            heard = found
            _state.value = when {
                state.tempoFrom != TempoFrom.StillListening -> state.copy(heardBpm = bpm)
                bpm == null -> state.copy(tempoFrom = TempoFrom.Nowhere)
                else -> state.copy(heardBpm = bpm, tempoFrom = TempoFrom.Song, practice = state.practice.copy(bpm = bpm))
            }
            findBeats()
        }
    }

    /** Works out where the beats fall at the tempo that's set. */
    private fun findBeats() {
        findingBeats?.cancel()
        val state = _state.value ?: return
        val practice = state.practice
        val onsets = heard
        val duration = player?.duration?.takeIf { it != C.TIME_UNSET } ?: 0
        beatsForMs = duration
        findingBeats = scope.launch {
            val beats = when {
                state.tempoFrom == TempoFrom.Nowhere || state.tempoFrom == TempoFrom.StillListening -> emptyList()
                // Without the sound to go by, the start of the loop is on a beat, as the count-in leads into it.
                else -> withContext(Dispatchers.Default) {
                    val steady = onsets?.steadyBeat(practice.bpm, practice.beatAtMs)
                        ?: SteadyBeat.through(practice.bpm, practice.beatAtMs ?: practice.loopStartMs ?: 0)
                    steady.times(duration)
                }
            }
            _state.value = _state.value?.copy(beats = beats)
        }
    }

    /** Turns practice mode off and lets the song carry on, even if it was waiting to repeat. */
    fun close() {
        val waiting = _state.value?.countingIn == true
        stop()
        if (waiting && !isTimeToSleep()) player?.play()
    }

    fun stop() {
        starting?.cancel()
        if (_state.value == null) return
        cancelCountIn()
        listening?.cancel()
        findingBeats?.cancel()
        heard = null
        _state.value = null
        hear(null)
        forgetPartEnds()
        smooth?.set(emptyList())
        player?.playbackParameters = PlaybackParameters.DEFAULT
        player?.pauseAtEndOfMediaItems = stopAfterSong
    }

    fun change(edit: (Practice) -> Practice) {
        val old = _state.value ?: return
        val edited = edit(old.practice).sensible()
        val tapped = edited.beatAtMs != old.practice.beatAtMs
        val newTempo = edited.bpm != old.practice.bpm || tapped
        // Changing the speed or the loop starts the trainer over.
        val restart = listOf<(Practice) -> Any?>({ it.speed }, { it.loopStartMs }, { it.loopEndMs }, { it.parts }, { it.trainer })
            .any { it(old.practice) != it(edited) }
        val repeats = if (restart) 0 else old.repeatsDone
        val new = edited.copy(repeatsDone = repeats, bpmChosen = edited.bpmChosen || newTempo)
        _state.value = old.copy(
            practice = new,
            repeatsDone = repeats,
            speed = new.speedAfter(repeats),
            tempoFrom = if (newTempo) TempoFrom.User else old.tempoFrom,
        )
        applySpeed()
        save(new) // Going back below saves the repeat that it counts, which has to come after this.
        // The player only tells of an end that's still to come. One that's set where the music is now can be behind it
        // already, and the song would play on to its very end.
        val end = new.loopEndMs?.takeIf { it != old.practice.loopEndMs }
        val past = if (end == null) null else player?.let { it.currentPosition - end }
        // It has just been played once, unless it's another part altogether.
        val samePart = new.loopStartMs == old.practice.loopStartMs && new.parts == old.practice.parts
        if (past != null && past in 0..JUST_PASSED_MS) if (samePart) endLoop() else goToLoopStart()
        watchLoopEnd()
        if (past != null && past in -NEARLY_THERE_MS until 0) handler.postDelayed(repeatIfPassed, NEARLY_THERE_MS)
        if (newTempo || heard == null && new.loopStartMs != old.practice.loopStartMs) findBeats()
    }

    /** Takes the speed trainer back to the speed it starts from. */
    fun restartTrainer() {
        val state = _state.value ?: return
        val practice = state.practice.copy(repeatsDone = 0)
        _state.value = state.copy(practice = practice, repeatsDone = 0, speed = practice.speedAfter(0))
        applySpeed()
        prepareJumps()
        save(practice)
    }

    /** Moves to the start of the part that repeats. */
    fun goToLoopStart() {
        val practice = _state.value?.practice ?: return
        player?.seekTo(practice.loopStartMs ?: 0)
    }

    /**
     * Plays [sound] in place of the song's recording, from the same moment. Null brings the recording back. It takes a
     * while to make a sound, so another song than [trackId] may be on by now. If the new one isn't as long, [place] says
     * where a moment has gone.
     */
    fun hear(sound: Uri?, trackId: Long? = null, place: (Long) -> Long = { it }) {
        if (trackId != null && trackId != currentTrackId()) return
        val player = player ?: return
        val item = player.currentMediaItem ?: return
        val uri = sound ?: item.requestMetadata.mediaUri ?: return
        val before = player.currentPosition
        val position = place(before)
        if (item.localConfiguration?.uri == uri) {
            // The same sound can be for something else now, such as pages in another order.
            if (position != before) player.seekTo(position)
            return
        }
        val index = player.currentMediaItemIndex
        smooth?.set(emptyList()) // The loop's start was prepared from the other sound.
        swapping = true
        // Replacing the item would move the player to the next song for a moment, which loses this one's place in a shuffled queue.
        player.addMediaItem(index + 1, item.buildUpon().setUri(uri).build())
        player.seekTo(index + 1, position)
        player.removeMediaItem(index)
        swapping = false
        smooth?.set(emptyList()) // It may have started on the other sound again while both were in the queue.
        if (_state.value != null) watchLoopEnd()
    }

    /**
     * Shows the current song's new details while [hear] has another sound in the recording's place, which plays on.
     * Returns false if it's the recording that plays, whose details can be changed the usual way.
     */
    fun showChanges(changed: MediaItem): Boolean {
        val player = player ?: return false
        val item = player.currentMediaItem?.takeIf { it.mediaId == changed.mediaId } ?: return false
        val sound = item.localConfiguration?.uri ?: return false
        if (sound == item.requestMetadata.mediaUri) return false
        player.replaceMediaItem(player.currentMediaItemIndex, changed.buildUpon().setUri(sound).build())
        return true
    }

    /** Songs that were left while a part of them played would still have its sound when the queue comes back to them. */
    private fun bringRecordingsBack() {
        val player = player ?: return
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            val recording = item.requestMetadata.mediaUri ?: continue
            if (i == player.currentMediaItemIndex || item.localConfiguration?.uri == recording) continue
            player.replaceMediaItem(i, item.buildUpon().setUri(recording).build())
        }
    }

    /** Starts the music, after the count-in if there is one. */
    fun play() {
        isTimeToSleep() // A timer that ran out while nothing played shouldn't stop it now.
        playOn()
    }

    private fun playOn() {
        val state = _state.value
        if (state == null || state.practice.countInBeats == 0) {
            startPlayer()
            return
        }
        cancelCountIn()
        countIn()
    }

    /** By itself, the player does nothing once its last song is over, or after one that it couldn't play. */
    private fun startPlayer() {
        val player = player ?: return
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(_state.value?.practice?.loopStartMs ?: 0)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    /** Goes back for another try, without counting the repeat that went wrong. */
    fun again() {
        if (_state.value == null) return
        cancelCountIn()
        player?.pause()
        goToLoopStart()
        play()
    }

    private fun countIn() {
        val state = _state.value ?: return
        if (state.practice.countInBeats == 0) {
            startMusic.run()
            return
        }
        val beatMs = CountIn.beatMs(state.practice.bpm, state.speed)
        setCountingIn(true, CountInBeats(SystemClock.uptimeMillis(), state.practice.countInBeats, beatMs))
        clicker.play(state.practice.countInBeats, beatMs)
        handler.postDelayed(startMusic, beatMs * state.practice.countInBeats)
    }

    fun cancelCountIn() {
        handler.removeCallbacks(startMusic)
        handler.removeCallbacks(startCountIn)
        clicker.stop()
        setCountingIn(false)
    }

    private fun setCountingIn(on: Boolean, beats: CountInBeats? = null) {
        _state.value = _state.value?.copy(countingIn = on, countIn = beats)
        stayAwake(on)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        if (mediaItem?.mediaId?.toLongOrNull() != _state.value?.practice?.trackId) stop()
        if (!swapping) bringRecordingsBack()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) repeat()
        if (!playWhenReady && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) smooth?.letGo()
        // Something else started the music, such as a headset button.
        if (playWhenReady && _state.value?.countingIn == true) cancelCountIn()
    }

    /** A call or another app can silence the player without pausing it. */
    override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
        if (playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) smooth?.letGo()
    }

    /** The song's length may be known now. That of a score's sound isn't until it has been made. */
    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        prepareJumps()
        val duration = player?.duration ?: return
        if (duration != C.TIME_UNSET && duration != beatsForMs) findBeats()
    }

    /** Goes back to the start of the loop. */
    private fun repeat() {
        val state = _state.value ?: return
        val player = player ?: return
        val repeats = state.repeatsDone + 1
        val practice = state.practice.copy(repeatsDone = repeats)
        _state.value = state.copy(practice = practice, repeatsDone = repeats, speed = practice.speedAfter(repeats))
        applySpeed()
        if (practice.trainer) save(practice)
        val gapMs = state.practice.gapMs
        val sleeps = isTimeToSleep() || isLastRepeat()
        if (sleeps || state.practice.countInBeats > 0 || gapMs > 0) player.pause()
        jumpTo(state.practice.loopStartMs ?: 0)
        prepareJumps()
        if (sleeps) return
        if (gapMs > 0) {
            setCountingIn(true)
            handler.postDelayed(startCountIn, gapMs.toLong())
        } else {
            playOn()
        }
    }

    private fun forgetPartEnds() {
        handler.removeCallbacks(repeatIfPassed)
        partEnds.forEach { it.cancel() }
        partEnds.clear()
    }

    /**
     * Asks the player to say when it reaches the end of the loop, or of each part of it. The end
     * of the song is reported anyway.
     */
    private fun watchLoopEnd() {
        forgetPartEnds()
        prepareJumps()
        val player = player ?: return
        val practice = _state.value?.practice ?: return
        val parts = joined(practice.partList)
        for ((part, next) in parts.zipWithNext()) tellMeAt(player, part.last) { jumpTo(next.first) }
        val end = parts.lastOrNull()?.last ?: practice.loopEndMs ?: return
        if (player.duration != C.TIME_UNSET && end >= player.duration) return
        tellMeAt(player, end) { endLoop() }
    }

    private fun endLoop() {
        // Someone may have paused the music at the very moment that it got there.
        if (player?.playWhenReady == true) repeat() else goToLoopStart()
    }

    private fun jumpTo(positionMs: Long) {
        smooth?.jumpTo(positionMs) ?: player?.seekTo(positionMs)
    }

    /** Gets the sound ready for each jump that should be heard without a pause. */
    private fun prepareJumps() {
        val smooth = smooth ?: return
        val player = player ?: return
        val state = _state.value ?: return
        val practice = state.practice
        val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        val parts = joined(practice.partList).ifEmpty { listOf((practice.loopStartMs ?: 0)..(practice.loopEndMs ?: Long.MAX_VALUE)) }
        fun end(part: LongRange) = part.last.takeIf { it < duration }
        val jumps = parts.zipWithNext { part, next -> SmoothLoops.Jump(end(part), next.first, end(next)) }
        val pauses = practice.gapMs > 0 || practice.countInBeats > 0
        val last = end(parts.last())
        val back = SmoothLoops.Jump(last, parts.first().first, end(parts.first()), parametersFor(practice, practice.speedAfter(state.repeatsDone + 1)))
        jumpBack = back
        // The sleep timer may want to stop here.
        smooth.set(if (pauses || stopAfterSong) jumps else jumps + back)
    }

    private fun tellMeAt(player: ExoPlayer, positionMs: Long, action: () -> Unit) {
        partEnds += player.createMessage { _, _ -> action() }
            .setLooper(handler.looper)
            .setPosition(player.currentMediaItemIndex, positionMs)
            .setDeleteAfterDelivery(false)
            .send()
    }

    private fun applySpeed() {
        val state = _state.value ?: return
        player?.playbackParameters = parametersFor(state.practice, state.speed)
    }

    private fun parametersFor(practice: Practice, speed: Int) =
        PlaybackParameters(speed / 100f, 2f.pow((practice.semitones + practice.cents / 100f) / 12f))

    private fun currentTrackId(): Long? = player?.currentMediaItem?.mediaId?.toLongOrNull()

    companion object {
        val SPEEDS = 25..200
        val TEMPOS = 30..300
        val TRAINER_STEPS = 1..50
        val TRAINER_REPEATS = 1..50

        /** How much faster than the starting speed the trainer aims for, until the user says. */
        const val USUAL_CLIMB = 20
        val SEMITONES = -12..12
        val CENTS = -50..50
        const val LONGEST_GAP_MS = 4000
        const val SHORTEST_LOOP_MS = 500L

        /** Runs parts together where one starts before, or just as, the last one ends. */
        fun joined(parts: List<LongRange>): List<LongRange> = parts.fold(emptyList()) { done, part ->
            val last = done.lastOrNull()
            if (last != null && part.first <= last.last + TOUCHING_MS) done.dropLast(1) + listOf(last.first..maxOf(last.last, part.last))
            else done + listOf(part)
        }

        private const val TOUCHING_MS = 50

        /** How far behind the music the end of the loop can be set for the music to go back at once. */
        private const val JUST_PASSED_MS = 2_000L

        /** When the end is set only just ahead of the music, how long the player gets to notice that it's there. */
        private const val NEARLY_THERE_MS = 100L

        /** Moves the start of the loop, but no further than just before its end. A song of 0 ms is one whose length isn't known. */
        fun Practice.startingAt(ms: Long, durationMs: Long): Practice =
            copy(loopStartMs = ms.coerceAtMost((loopEndMs ?: durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE) - SHORTEST_LOOP_MS).coerceAtLeast(0))

        /** Moves the end of the loop, but no further back than just after its start. */
        fun Practice.endingAt(ms: Long, durationMs: Long): Practice =
            copy(loopEndMs = ms.coerceAtMost(durationMs).coerceAtLeast((loopStartMs ?: 0) + SHORTEST_LOOP_MS))

        /**
         * Keeps every value in range, drops a loop end that isn't after its start, and gives the
         * speed trainer somewhere to go.
         */
        fun Practice.sensible(): Practice {
            val start = loopStartMs?.coerceAtLeast(0)
            // Moving either end by hand leaves a plain loop.
            val sameParts = partList.let { it.firstOrNull()?.first == loopStartMs && it.maxOfOrNull { p -> p.last } == loopEndMs }
            val from = speed.coerceIn(SPEEDS)
            val to = trainerTarget.coerceIn(SPEEDS)
            return copy(
                parts = parts.takeIf { sameParts },
                cents = cents.coerceIn(CENTS),
                gapMs = gapMs.coerceIn(0, LONGEST_GAP_MS),
                speed = from,
                semitones = semitones.coerceIn(SEMITONES),
                loopStartMs = start,
                loopEndMs = loopEndMs?.takeIf { it >= (start ?: 0) + SHORTEST_LOOP_MS },
                bpm = bpm.coerceIn(TEMPOS),
                trainerTarget = if (trainer && to <= from) (from + USUAL_CLIMB).coerceAtMost(SPEEDS.last) else to,
                trainerStep = trainerStep.coerceIn(TRAINER_STEPS),
                trainerRepeats = trainerRepeats.coerceIn(TRAINER_REPEATS),
            )
        }
    }
}
