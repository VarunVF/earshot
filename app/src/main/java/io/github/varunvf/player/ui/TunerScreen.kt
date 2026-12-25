@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.varunvf.player.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.varunvf.player.data.SettingsStore
import io.github.varunvf.player.data.SongTuning
import io.github.varunvf.player.tuner.Heard
import io.github.varunvf.player.tuner.Instrument
import io.github.varunvf.player.tuner.Microphone
import io.github.varunvf.player.tuner.Notes
import io.github.varunvf.player.tuner.PitchSmoother
import io.github.varunvf.player.tuner.Reading
import io.github.varunvf.player.tuner.TunerSettings
import io.github.varunvf.player.tuner.Transposition
import io.github.varunvf.player.tuner.Tuning
import java.util.Locale
import kotlinx.coroutines.flow.Flow

/**
 * Listens to an instrument and says how far each note is from being in tune. For a song, [songId], it starts with the
 * strings of the song's own tuning, if it has one.
 */
@SuppressLint("MissingPermission") // Only listens once it's allowed to.
@Composable
fun TunerScreen(vm: MainViewModel, songId: Long?, onBack: () -> Unit, listen: (() -> Flow<Heard>)? = null) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, MICROPHONE) == PackageManager.PERMISSION_GRANTED) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        allowed = ok
        refused = !ok
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        // Music would be heard as if it were the instrument.
        vm.player.pause()
        if (!allowed && !refused) launcher.launch(MICROPHONE)
        // The user may have allowed it in Android's settings and come back.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            allowed = ContextCompat.checkSelfPermission(context, MICROPHONE) == PackageManager.PERMISSION_GRANTED
        }
    }
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    val saved by vm.tuner.collectAsStateWithLifecycle()

    val settings = saved
    if (allowed && settings != null) Tuner(vm, songId, settings, onBack) { strings, a -> listen?.invoke() ?: Microphone(context).listen(strings, a) }
    else TunerPage(onBack) { if (refused && !allowed) MicrophoneRefused { launcher.launch(MICROPHONE) } }
}

@Composable
private fun TunerPage(onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, content: @Composable () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("Tuner") }, navigationIcon = { BackButton(onBack) }, actions = actions) }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.TopCenter) { content() }
    }
}

@Composable
private fun MicrophoneRefused(onAsk: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.widthIn(max = 560.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("The tuner needs the microphone", style = MaterialTheme.typography.titleLarge)
        Text(
            "It listens to your instrument only while the tuner is open. Nothing is recorded, and it can't be sent " +
                "anywhere because Earshot has no internet permission.",
        )
        MainButton("Ask again", onAsk, Modifier.fillMaxWidth())
        QuietButton(
            "Open app settings",
            onClick = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.fromParts("package", context.packageName, null)),
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Tuner(vm: MainViewModel, songId: Long?, saved: TunerSettings, onBack: () -> Unit, listen: (Tuning?, Int) -> Flow<Heard>) {
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val song = songId?.let { id -> tracks.firstOrNull { it.id == id } }
    val songTuning by remember(songId) { vm.tuningFor(songId ?: 0) }.collectAsStateWithLifecycle(null)
    // The song's tuning comes first, until the user picks something else. This is the one it had then, so that giving the
    // song another brings that one in.
    var changedFrom by rememberSaveable { mutableStateOf<String?>(null) }
    val settings = songTuning?.tuning?.takeIf { changedFrom != songTuning?.strings }?.let { saved.copy(guitar = true, tuning = it) } ?: saved
    fun change(new: TunerSettings) {
        changedFrom = songTuning?.strings
        vm.setTuner(new)
    }
    val a by vm.tuningHz.collectAsStateWithLifecycle()

    // The string whose note is playing, or any number when it's not for a guitar. Null when nothing is.
    var sounding by remember { mutableStateOf<Int?>(null) }
    val playing = sounding != null
    val soundingNote = sounding?.let { if (settings.guitar) settings.tuning.strings.getOrElse(it) { settings.tuning.strings.last() } else A }
    LaunchedEffect(soundingNote, a) {
        if (soundingNote == null) return@LaunchedEffect vm.referenceTone.stop()
        vm.referenceTone.start(Notes.toHz(soundingNote, a))
        if (!vm.referenceTone.playing.value) sounding = null
    }
    LifecycleResumeEffect(Unit) {
        onPauseOrDispose {
            sounding = null
            vm.referenceTone.stop()
        }
    }

    // The pitch in semitones. It stays for a moment after the note has gone, so that there's time to read it.
    var pitch by remember { mutableStateOf<Double?>(null) }
    var fresh by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    // Where the string's pitch has been lately, in cents from its note. The newest is first, and null is silence.
    var trail by remember { mutableStateOf(emptyList<Float?>()) }
    // How many readings the string has been in tune for, up to when it counts as tuned.
    var held by remember { mutableIntStateOf(0) }
    // Whether to find the string that's played, or else to wait for the one the user picked.
    var auto by rememberSaveable { mutableStateOf(saved.auto) }
    var picked by rememberSaveable(settings.tuning) { mutableIntStateOf(0) }
    val pinned = picked.takeIf { settings.guitar && !auto }
    var tuned by rememberSaveable(settings.tuning, a) { mutableStateOf(emptyList<Int>()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(settings.tuning, settings.guitar, a, pinned, playing) {
        pitch = null
        fresh = false
        trail = emptyList()
        held = 0
        if (playing) return@LaunchedEffect // It would only hear itself.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val smoother = PitchSmoother()
            var quietFor = 0
            var lastString = -1
            listen(settings.tuning.takeIf { settings.guitar }, a).collect { heard ->
                blocked = heard == Heard.Blocked
                val note = smoother.next((heard as? Heard.Pitch)?.let { Notes.fromHz(it.hz, a) })
                fresh = note != null
                if (note == null) {
                    if (trail.isNotEmpty()) trail = (listOf(null) + trail).take(TRAIL_READINGS).takeIf { it.any { cents -> cents != null } }.orEmpty()
                    if (++quietFor > KEPT_READINGS) pitch = null
                    held = (held - 3).coerceAtLeast(0)
                    return@collect
                }
                quietFor = 0
                pitch = note
                if (!settings.guitar) return@collect
                val string = pinned ?: settings.tuning.nearest(note)
                val now = Reading.of(note, settings.tuning.strings[string])
                if (string != lastString) {
                    held = 0
                    trail = emptyList()
                }
                lastString = string
                trail = (listOf(now.cents.toFloat()) + trail).take(TRAIL_READINGS)
                // A string wavers, so one reading that's off only sets it back a little.
                held = if (now.inTune) (held + 1).coerceAtMost(STEADY_READINGS) else (held - 3).coerceAtLeast(0)
                if (held == STEADY_READINGS && string !in tuned) tuned = tuned + string
            }
        }
    }

    val string = if (settings.guitar) sounding?.coerceAtMost(settings.tuning.strings.lastIndex) ?: pinned ?: pitch?.let(settings.tuning::nearest) else null
    val reading = pitch?.let { if (string == null) Reading.of(it) else Reading.of(it, settings.tuning.strings[string]) }

    // What the dial names: the note that's playing, or else the one that's heard.
    val named = soundingNote?.let { Reading(it, 0.0) } ?: reading

    val dial = @Composable { modifier: Modifier ->
        val waiting = when {
            playing && string != null -> "Playing the ${settings.tuning.names[string]} string"
            playing -> "Playing the note"
            blocked -> "Can't hear anything. Check that the microphone is on in Android's quick settings, and that no other app is using it"
            pinned != null -> "Play the ${settings.tuning.names[pinned]} string"
            settings.guitar && tuned.size == settings.tuning.strings.size -> "Every string is in tune"
            settings.guitar -> "Play a string"
            else -> "Play a note"
        }
        val name = when {
            named == null -> null
            string != null -> settings.tuning.names[string]
            else -> Notes.name(named.note + settings.transposition.semitones)
        }
        val details = details(named, settings, a)
        if (settings.guitar) StringMeter(reading, held / STEADY_READINGS.toFloat(), details, waiting, trail, modifier)
        else Dial(reading, name, details, waiting, fresh, modifier)
    }
    val count = settings.tuning.strings.size
    val oneSided = settings.tuning.canBeOneSided && count in saved.oneSided
    val controls = @Composable {
        Column(
            Modifier.widthIn(max = 560.dp).padding(horizontal = 16.dp).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (settings.guitar) {
                Pegs(settings.tuning, string?.let(settings.tuning.names::get), oneSided, string, pinned, sounding, tuned) {
                    // Picking a string turns Auto off, but only until the tuner's next opened.
                    picked = it
                    auto = false
                    if (playing) sounding = if (sounding == it) null else it
                }
                Text(
                    when {
                        playing -> "Tap another string to hear it, or this one to stop"
                        auto -> "Auto finds the string you play. Tap one to tune only that"
                        else -> "Tap the string you want to tune"
                    },
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
            }
            val target = pinned ?: string ?: 0
            val label = if (settings.guitar) "Hear the ${settings.tuning.names[target]} string" else "Hear the A"
            QuietButton(
                if (playing) "Stop the note" else label,
                { sounding = if (playing) null else target },
                Modifier.fillMaxWidth(),
                EarshotIcons.Volume,
            )
            Spacer(Modifier.height(8.dp))
            if (settings.guitar) {
                TuningPicker(settings.tuning, { it?.let { new -> change(settings.copy(tuning = new)) } })
                if (settings.tuning.canBeOneSided) {
                    val sides = "${count / 2} on each side"
                    val side = "$count on one side"
                    Choice(
                        "Tuning pegs",
                        if (oneSided) side else sides,
                        listOf(
                            Triple(sides, null) { vm.setTuner(saved.copy(oneSided = saved.oneSided - count)) },
                            Triple(side, null) { vm.setTuner(saved.copy(oneSided = saved.oneSided + count)) },
                        ),
                    )
                }
            } else {
                Choice(
                    "Show notes for",
                    settings.transposition.label,
                    Transposition.entries.map { Triple(it.label, it.instruments) { change(settings.copy(transposition = it)) } },
                )
            }
            Stepper("Pitch of A", a, SettingsStore.TUNINGS, { vm.setTuningHz(a + it, retune = false) }, { vm.setTuningHz(it, retune = false) }, "$a Hz", "Hz")
        }
    }
    var settingSong by rememberSaveable { mutableStateOf(false) }
    if (settingSong && song != null) SongTuningDialog(vm, song, songTuning) { settingSong = false }
    val header = @Composable {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val instrument = settings.tuning.instrument.takeIf { settings.guitar }
            ChipRow(listOf(null) + Instrument.entries, instrument, { it?.name ?: "Any instrument" }, {
                val tuning = if (it == null || it == settings.tuning.instrument) settings.tuning else it.presets.first().tuning
                change(settings.copy(guitar = it != null, tuning = tuning))
            })
            if (song != null) {
                SongRow(
                    song.title,
                    songTuning,
                    settings.tuning.takeIf { settings.guitar },
                    onChange = { settingSong = true },
                    onBack = { changedFrom = null },
                    onSave = { vm.setSongTuning(SongTuning(song.id, settings.tuning.toString(), songTuning?.capo ?: 0)) },
                )
            }
        }
    }

    val switch: @Composable RowScope.() -> Unit = {
        if (settings.guitar) {
            AutoSwitch(auto) {
                if (!it) picked = string ?: picked
                auto = it
                vm.setTuner(saved.copy(auto = it))
            }
        }
    }

    TunerPage(onBack, switch) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // Side by side on a phone held sideways, or a tablet.
            if (maxWidth >= 600.dp && maxWidth > maxHeight) {
                Row(Modifier.fillMaxSize()) {
                    dial(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.Center) {
                        header()
                        Spacer(Modifier.height(12.dp))
                        controls()
                    }
                }
            } else {
                val room = maxHeight
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    header()
                    Spacer(Modifier.height(8.dp))
                    // A long message, or large text, makes the dial taller.
                    dial(Modifier.fillMaxWidth().run { if (settings.guitar) height((room * 0.34f).coerceAtLeast(220.dp)) else heightIn(min = (room * 0.45f).coerceAtLeast(260.dp)) })
                    controls()
                }
            }
        }
    }
}

/**
 * The song that the tuner was opened from, and what it's [saved] to be tuned to. While the tuner is set to something
 * else, [now], it says so and offers to go back or to keep that for the song.
 */
@Composable
private fun SongRow(title: String, saved: SongTuning?, now: Tuning?, onChange: () -> Unit, onBack: () -> Unit, onSave: () -> Unit) {
    val colours = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    val songs = saved?.tuning
    val differs = songs != null && now != null && now != songs
    Column(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(shape)
            .background(colours.surfaceContainer)
            .then(if (differs) Modifier else Modifier.clickable(role = Role.Button, onClick = onChange))
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        differs -> "Song uses ${songs.name}. You're in ${now.name}."
                        saved == null -> "No tuning set"
                        else -> listOfNotNull(songs?.name, "Capo ${saved.capo}".takeIf { saved.capo > 0 }).joinToString(" · ")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (differs) colours.secondary else if (saved == null) colours.onSurfaceVariant else colours.onSurface,
                )
                if ((saved?.capo ?: 0) > 0) {
                    Text("Tune first, then put the capo on", style = MaterialTheme.typography.bodySmall, color = colours.onSurfaceVariant)
                }
            }
            if (!differs) Text(if (saved == null) "Set tuning" else "Change", style = MaterialTheme.typography.titleSmall, color = colours.primary)
        }
        if (differs) {
            FlowRow {
                TextButton(onClick = onBack, contentPadding = PaddingValues(end = 16.dp)) { Text("Back to ${songs.name}") }
                TextButton(onClick = onSave, contentPadding = PaddingValues(end = 16.dp)) { Text("Save ${now.name}") }
            }
        }
    }
}

/** What's worth knowing about the note besides its name. */
private fun details(reading: Reading?, settings: TunerSettings, a: Int): String {
    if (reading == null) return ""
    val hz = String.format(Locale.ROOT, "%.1f Hz", Notes.toHz(reading.note, a) * Math.pow(2.0, reading.cents / 1200))
    if (settings.guitar) return hz
    val shift = settings.transposition.semitones
    return listOfNotNull(
        // Written and sounding octaves differ among instruments that share a transposition, so it's left out for them.
        "octave ${Notes.octave(reading.note)}".takeIf { shift == 0 },
        "sounds as ${Notes.name(reading.note)}".takeIf { shift != 0 },
        Notes.otherName(reading.note + shift)?.let { "or $it" },
        hz,
    ).joinToString(" · ")
}

/** The note in large type, over a scale that shows how flat or sharp it is. */
@Composable
private fun Dial(reading: Reading?, name: String?, details: String, waiting: String, fresh: Boolean, modifier: Modifier) {
    val colours = MaterialTheme.colorScheme
    val good = inTuneColour()
    val tint = if (reading?.inTune == true) good else colours.onSurface
    val spot by animateFloatAsState((reading?.cents ?: 0.0).coerceIn(-SCALE_CENTS, SCALE_CENTS).toFloat(), label = "Cents")
    // Bigger on a tablet, which is often further away.
    val large = LocalConfiguration.current.smallestScreenWidthDp >= 600
    Column(
        modifier.padding(horizontal = 24.dp).alpha(if (reading == null || fresh) 1f else 0.6f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(name ?: "–", style = MaterialTheme.typography.displayLarge, fontSize = if (large) 160.sp else 96.sp, lineHeight = if (large) 172.sp else 104.sp, color = tint, maxLines = 1)
        Text(details, style = MaterialTheme.typography.bodyMedium, color = colours.onSurfaceVariant)
        Canvas(Modifier.padding(vertical = 16.dp).widthIn(max = 480.dp).fillMaxWidth().height(56.dp).clearAndSetSemantics {}) {
            fun x(cents: Float) = size.width / 2 + cents / SCALE_CENTS.toFloat() * (size.width / 2 - 14.dp.toPx())
            val wide = x(Reading.IN_TUNE_CENTS.toFloat()) - x(-Reading.IN_TUNE_CENTS.toFloat())
            drawLine(good.copy(alpha = 0.3f), Offset(x(0f), 0f), Offset(x(0f), size.height), wide)
            for (cents in -50..50 step 10) {
                val tall = if (cents == 0) 1f else if (cents % 50 == 0) 0.6f else 0.35f
                val at = x(cents.toFloat())
                drawLine(colours.outline, Offset(at, center.y - size.height * tall / 2), Offset(at, center.y + size.height * tall / 2), 2.dp.toPx(), StrokeCap.Round)
            }
            if (reading != null) drawCircle(if (reading.inTune) good else colours.primary, 13.dp.toPx(), Offset(x(spot), center.y))
        }
        Text(
            when {
                reading == null -> waiting
                reading.inTune -> "In tune"
                else -> reading.words + if (reading.cents < 0) ", tune up" else ", tune down"
            },
            style = if (reading == null && waiting.length > LONG_MESSAGE) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
            color = if (reading == null) colours.onSurfaceVariant else tint,
            textAlign = TextAlign.Center,
        )
    }
}

private const val MICROPHONE = Manifest.permission.RECORD_AUDIO
private const val A = 69
private const val SCALE_CENTS = 50.0
private const val LONG_MESSAGE = 60

/** Readings come about 20 times a second. */
private const val KEPT_READINGS = 50
private const val STEADY_READINGS = 20
