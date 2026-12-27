package io.github.varunvf.player.data

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.varunvf.player.playback.EqualiserCurve
import io.github.varunvf.player.playback.EqualiserSettings
import io.github.varunvf.player.playback.GainMode
import io.github.varunvf.player.playback.HeadsetButton
import io.github.varunvf.player.playback.MetronomeSettings
import io.github.varunvf.player.playback.Pedal
import io.github.varunvf.player.playback.PedalAction
import io.github.varunvf.player.tuner.TunerSettings
import io.github.varunvf.player.tuner.Transposition
import io.github.varunvf.player.tuner.Tuning
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private val setupDoneKey = booleanPreferencesKey("setup_done")

/**
 * If the file is damaged, such as by a phone that ran out of power, the settings start again. Otherwise the app could never open.
 * Setup stays done, as its welcome and its scan would look as if the library were gone.
 */
internal fun settingsFile() = preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { preferencesOf(setupDoneKey to true) },
)

private val Context.dataStore by settingsFile()

/** The library lists made of groups, each with its own saved order. */
enum class GroupKind(val sorts: List<GroupSort>) {
    Albums(listOf(GroupSort.Name, GroupSort.Artist, GroupSort.Year, GroupSort.DateAdded)),
    Artists(listOf(GroupSort.Name, GroupSort.SongCount, GroupSort.DateAdded)),
    Genres(listOf(GroupSort.Name, GroupSort.SongCount, GroupSort.DateAdded)),
    Folders(listOf(GroupSort.Name, GroupSort.SongCount, GroupSort.DateAdded)),
}

class SettingsStore(private val context: Context) {
    private val skipShortKey = booleanPreferencesKey("skip_short_clips")
    private val checkOnOpenKey = booleanPreferencesKey("check_for_new_on_open")
    private val dismissedUntilKey = longPreferencesKey("new_files_dismissed_until")
    private val detailsFilledKey = booleanPreferencesKey("track_details_v3_filled")
    private val gainModeKey = stringPreferencesKey("replay_gain")
    private val resumeMinutesKey = intPreferencesKey("resume_from_minutes")
    private val equaliserOnKey = booleanPreferencesKey("equaliser_on")
    private val equaliserLevelsKey = stringPreferencesKey("equaliser_levels")
    private val stageAutoKey = booleanPreferencesKey("stage_plays_on")
    private val stageExplainedKey = booleanPreferencesKey("stage_explained")
    private val wallpaperColoursKey = booleanPreferencesKey("wallpaper_colours")
    private val closedPracticeGroupsKey = stringSetPreferencesKey("practice_groups_closed")
    private val tuningKey = intPreferencesKey("tuning_a_hz")
    private val tunerStringsKey = booleanPreferencesKey("tuner_for_strings")
    private val tunerAutoKey = booleanPreferencesKey("tuner_auto")
    private val tunerTuningKey = stringPreferencesKey("tuner_tuning")
    private val tunerTranspositionKey = stringPreferencesKey("tuner_transposition")
    private val tunerOneSidedKey = stringPreferencesKey("tuner_pegs_on_one_side")
    private val metronomeBpmKey = intPreferencesKey("metronome_bpm")
    private val metronomeBarKey = stringPreferencesKey("metronome_bar")
    private val metronomeClicksKey = intPreferencesKey("metronome_clicks")
    private val turnEarlyKey = intPreferencesKey("turn_pages_early_ms")
    private val chordsSizeKey = intPreferencesKey("chords_text_size")
    private val autoBackupKey = stringPreferencesKey("automatic_backups")
    private fun headsetKey(button: HeadsetButton) = stringPreferencesKey("headset_${button.name.lowercase()}")
    private fun pedalKey(pedal: Pedal) = stringPreferencesKey("pedal_${pedal.name.lowercase()}")
    private val songSortKey = stringPreferencesKey("sort_songs")
    private val scoreSortKey = stringPreferencesKey("sort_scores")
    private fun groupSortKey(kind: GroupKind) = stringPreferencesKey("sort_${kind.name.lowercase()}")

    val setupDone: Flow<Boolean?> = context.dataStore.data.map { it[setupDoneKey] ?: false }
    val skipShortClips: Flow<Boolean> = context.dataStore.data.map { it[skipShortKey] ?: true }

    /** Whether opening the app looks for new files. It only ever offers them. */
    val checkOnOpen: Flow<Boolean> = context.dataStore.data.map { it[checkOnOpenKey] ?: true }

    val songSort: Flow<SortOrder<SongSort>> =
        context.dataStore.data.map { SortOrder.parse<SongSort>(it[songSortKey]) ?: SortOrder(SongSort.Title) }

    /** Scores use the same orders as songs, starting with the ones that were practised last. */
    val scoreSort: Flow<SortOrder<SongSort>> =
        context.dataStore.data.map { SortOrder.parse<SongSort>(it[scoreSortKey]) ?: SortOrder(SongSort.LastPlayed, descending = true) }

    fun groupSort(kind: GroupKind): Flow<SortOrder<GroupSort>> =
        context.dataStore.data.map { SortOrder.parse<GroupSort>(it[groupSortKey(kind)]) ?: SortOrder(GroupSort.Name) }

    val gainMode: Flow<GainMode> = context.dataStore.data.map { prefs ->
        GainMode.entries.firstOrNull { it.name == prefs[gainModeKey] } ?: GainMode.Off
    }

    /** Songs at least this many minutes long carry on where they stopped. 0 turns that off. */
    val resumeFromMinutes: Flow<Int> = context.dataStore.data.map { it[resumeMinutesKey] ?: 20 }

    /** Whether the equaliser is on, and how it's set, from low to high. */
    val equaliser: Flow<EqualiserSettings> = context.dataStore.data.map { prefs ->
        EqualiserSettings(
            on = prefs[equaliserOnKey] ?: false,
            curve = prefs[equaliserLevelsKey]?.let(EqualiserCurve::parse) ?: EqualiserCurve.Flat,
        )
    }

    /** Whether stage mode starts the next song by itself. */
    val stagePlaysOn: Flow<Boolean> = context.dataStore.data.map { it[stageAutoKey] ?: false }

    /** Whether the user has read what stage mode is for. */
    val stageExplained: Flow<Boolean> = context.dataStore.data.map { it[stageExplainedKey] ?: false }

    fun pedalAction(pedal: Pedal): Flow<PedalAction> = context.dataStore.data.map { prefs ->
        PedalAction.entries.firstOrNull { it.name == prefs[pedalKey(pedal)] } ?: pedal.usual
    }

    /** What a headset button does in stage mode. */
    fun headsetAction(button: HeadsetButton): Flow<PedalAction> = context.dataStore.data.map { prefs ->
        PedalAction.entries.firstOrNull { it.name == prefs[headsetKey(button)] } ?: button.usual
    }

    /** Whether Earshot takes its colours from the wallpaper instead of using its own. */
    val wallpaperColours: Flow<Boolean> = context.dataStore.data.map { it[wallpaperColoursKey] ?: false }

    /** The pitch of the A in the reference tone. */
    val tuningHz: Flow<Int> = context.dataStore.data.map { it[tuningKey] ?: 440 }

    /** How long before the music gets there the pages of a score turn. */
    val turnEarlyMs: Flow<Int> = context.dataStore.data.map { it[turnEarlyKey] ?: TURN_EARLY_MS[1] }

    /** How big the words of a chord sheet are, in sp. */
    val chordsSize: Flow<Int> = context.dataStore.data.map { it[chordsSizeKey] ?: CHORDS_SIZES[1] }

    /** How the tuner was left. */
    val tuner: Flow<TunerSettings> = context.dataStore.data.map { prefs ->
        TunerSettings(
            guitar = prefs[tunerStringsKey] ?: false,
            auto = prefs[tunerAutoKey] ?: true,
            tuning = Tuning.read(prefs[tunerTuningKey]) ?: Tuning.Standard,
            transposition = Transposition.entries.firstOrNull { it.name == prefs[tunerTranspositionKey] } ?: Transposition.Concert,
            oneSided = prefs[tunerOneSidedKey].orEmpty().split(' ').mapNotNull(String::toIntOrNull).toSet(),
        )
    }

    suspend fun setTuner(settings: TunerSettings) {
        context.dataStore.edit {
            it[tunerStringsKey] = settings.guitar
            it[tunerAutoKey] = settings.auto
            it[tunerTuningKey] = settings.tuning.toString()
            it[tunerTranspositionKey] = settings.transposition.name
            it[tunerOneSidedKey] = settings.oneSided.joinToString(" ")
        }
    }

    /** How the metronome was left. */
    val metronome: Flow<MetronomeSettings> =
        context.dataStore.data.map { MetronomeSettings.read(it[metronomeBpmKey], it[metronomeBarKey], it[metronomeClicksKey]) }.distinctUntilChanged()

    suspend fun setMetronome(settings: MetronomeSettings) {
        context.dataStore.edit {
            it[metronomeBpmKey] = settings.bpm
            it[metronomeBarKey] = settings.bar.joinToString("") { stress -> stress.letter.toString() }
            it[metronomeClicksKey] = settings.clicks
        }
    }

    val closedPracticeGroups: Flow<Set<String>> = context.dataStore.data.map { it[closedPracticeGroupsKey] ?: emptySet() }

    suspend fun setPracticeGroupClosed(group: String, closed: Boolean) {
        context.dataStore.edit {
            val before = it[closedPracticeGroupsKey] ?: emptySet()
            it[closedPracticeGroupsKey] = if (closed) before + group else before - group
        }
    }

    /** Null while automatic backups are off. */
    val autoBackup: Flow<AutoBackupState?> =
        context.dataStore.data.map { prefs -> prefs[autoBackupKey]?.let(AutoBackupState::parse) }.distinctUntilChanged()

    suspend fun setAutoBackup(state: AutoBackupState?) {
        context.dataStore.edit { if (state == null) it.remove(autoBackupKey) else it[autoBackupKey] = state.toJson() }
    }

    /** Files added to the phone up to this time (in seconds) were offered and dismissed. */
    suspend fun newFilesDismissedUntil(): Long = context.dataStore.data.first()[dismissedUntilKey] ?: 0L

    /** Whether songs imported by older versions have had the details added since then filled in. */
    suspend fun trackDetailsFilled(): Boolean = context.dataStore.data.first()[detailsFilledKey] ?: false

    suspend fun setSetupDone(done: Boolean) {
        context.dataStore.edit { it[setupDoneKey] = done }
    }

    suspend fun setSkipShortClips(skip: Boolean) {
        context.dataStore.edit { it[skipShortKey] = skip }
    }

    suspend fun setCheckOnOpen(check: Boolean) {
        context.dataStore.edit { it[checkOnOpenKey] = check }
    }

    suspend fun setGainMode(mode: GainMode) {
        context.dataStore.edit { it[gainModeKey] = mode.name }
    }

    suspend fun setResumeFromMinutes(minutes: Int) {
        context.dataStore.edit { it[resumeMinutesKey] = minutes }
    }

    suspend fun setEqualiser(settings: EqualiserSettings) {
        context.dataStore.edit {
            it[equaliserOnKey] = settings.on
            it[equaliserLevelsKey] = settings.curve.toString()
        }
    }

    suspend fun setStagePlaysOn(on: Boolean) {
        context.dataStore.edit { it[stageAutoKey] = on }
    }

    suspend fun setStageExplained() {
        context.dataStore.edit { it[stageExplainedKey] = true }
    }

    suspend fun setPedalAction(pedal: Pedal, action: PedalAction) {
        context.dataStore.edit { it[pedalKey(pedal)] = action.name }
    }

    suspend fun setHeadsetAction(button: HeadsetButton, action: PedalAction) {
        context.dataStore.edit { it[headsetKey(button)] = action.name }
    }

    suspend fun setWallpaperColours(on: Boolean) {
        context.dataStore.edit { it[wallpaperColoursKey] = on }
    }

    suspend fun setTuningHz(hz: Int) {
        context.dataStore.edit { it[tuningKey] = hz.coerceIn(TUNINGS) }
    }

    suspend fun setTurnEarlyMs(ms: Int) {
        context.dataStore.edit { it[turnEarlyKey] = ms }
    }

    suspend fun setChordsSize(size: Int) {
        context.dataStore.edit { it[chordsSizeKey] = size }
    }

    suspend fun dismissNewFilesUntil(seconds: Long) {
        context.dataStore.edit { it[dismissedUntilKey] = seconds }
    }

    suspend fun setTrackDetailsFilled() {
        context.dataStore.edit { it[detailsFilledKey] = true }
    }

    suspend fun setSongSort(order: SortOrder<SongSort>) {
        context.dataStore.edit { it[songSortKey] = order.toString() }
    }

    suspend fun setScoreSort(order: SortOrder<SongSort>) {
        context.dataStore.edit { it[scoreSortKey] = order.toString() }
    }

    suspend fun setGroupSort(kind: GroupKind, order: SortOrder<GroupSort>) {
        context.dataStore.edit { it[groupSortKey(kind)] = order.toString() }
    }

    /** The user's preferences, for a backup. Leaves out what only makes sense on this phone. */
    suspend fun export(): JSONObject {
        val json = JSONObject()
        for ((key, value) in context.dataStore.data.first().asMap()) {
            if (key !in notBackedUp) json.put(key.name, value)
        }
        return json
    }

    /** Takes on preferences from a backup, skipping any this version doesn't have. */
    suspend fun import(json: JSONObject) {
        context.dataStore.edit { prefs ->
            for (key in switches) if (json.has(key.name)) prefs[key] = json.optBoolean(key.name)
            for ((key, isKnown) in numbers) {
                // A backup that was edited by hand, or is from a newer version, could have one that nothing here can use.
                if (json.has(key.name)) json.optInt(key.name).takeIf(isKnown)?.let { prefs[key] = it }
            }
            for (key in choices) if (json.has(key.name)) prefs[key] = json.optString(key.name)
        }
    }

    private val notBackedUp: Set<Preferences.Key<*>> = setOf(setupDoneKey, dismissedUntilKey, detailsFilledKey, autoBackupKey)
    private val switches = listOf(skipShortKey, checkOnOpenKey, equaliserOnKey, stageAutoKey, stageExplainedKey, wallpaperColoursKey, tunerStringsKey, tunerAutoKey)
    private val choices = GroupKind.entries.map(::groupSortKey) + songSortKey + scoreSortKey + gainModeKey + equaliserLevelsKey + tunerTuningKey + tunerTranspositionKey + tunerOneSidedKey + metronomeBarKey +
        Pedal.entries.map(::pedalKey) + HeadsetButton.entries.map(::headsetKey)
    private val numbers = mapOf<Preferences.Key<Int>, (Int) -> Boolean>(
        resumeMinutesKey to { it in RESUME_FROM_MINUTES },
        tuningKey to { it in TUNINGS },
        turnEarlyKey to { it in TURN_EARLY_MS },
        // These two are checked whenever they're read.
        metronomeBpmKey to { true },
        metronomeClicksKey to { true },
        chordsSizeKey to { it in CHORDS_SIZES },
    )

    companion object {
        val TUNINGS = 400..480

        /** How long songs are that carry on from where they stopped. 0 turns that off. */
        val RESUME_FROM_MINUTES = listOf(0, 10, 20, 30, 60)

        /** The choices for how early to turn a page. */
        val TURN_EARLY_MS = listOf(0, 1000, 2000, 3000)
        val CHORDS_SIZES = listOf(15, 18, 23, 29)
    }
}
