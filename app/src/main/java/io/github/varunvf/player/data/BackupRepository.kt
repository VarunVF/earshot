package io.github.varunvf.player.data

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.room.withTransaction
import io.github.varunvf.player.score.Clicks
import io.github.varunvf.player.score.ScoreShelf
import io.github.varunvf.player.score.ScoreShelf.Companion.arePictures
import io.github.varunvf.player.score.ScoreShelf.Companion.isPaged
import io.github.varunvf.player.score.moved
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** How a restore went. */
data class RestoreResult(
    val songs: Int,
    /** Songs from the backup whose files Earshot hasn't found on this phone yet. */
    val missing: Int,
    val playlists: Int,
    val notes: Int,
)

/** The file isn't an Earshot backup, or this version can't read it. The message is for the user. */
class NotABackupException(message: String) : IOException(message)

/**
 * Saves everything the user has made in Earshot to one file, and brings it back. The music
 * itself isn't included: songs are recorded by their details and matched up with files later.
 *
 * The file is a line of JSON, then a line for each cover the user has chosen, with the songs it's
 * on and the image, then a line for each PDF, starting with "pdf", or for the pictures that are a
 * song's score, starting with "pictures". These are handled one at a time,
 * as together they might not fit in memory. Versions of Earshot from before covers could be chosen
 * stop after the first line, and ones from before PDFs or pictures skip their lines.
 *
 * Automatic backups keep several of these, so big PDFs and pictures are left out. Their page turns still go in.
 */
class BackupRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val settings: SettingsStore,
    private val covers: CustomCovers,
    private val scores: ScoreShelf,
) {
    /** Everything that goes in a backup, except the images of the covers and the PDFs and pictures themselves. */
    class Contents(val json: ByteArray, val covers: Map<String, List<Long>>, val paged: List<String>, val fingerprint: String)

    /** The PDFs and pictures that backups have room for, and the ones that they don't. */
    private suspend fun sortPaged(): Pair<List<String>, List<String>> {
        val sizes = database.scoreDao().filesInUse().filter(ScoreShelf::isPagedName).mapNotNull { name -> scores.fileBytes(name)?.let { name to it } }
        var total = 0L
        // The smallest first, so that as many as possible fit.
        return sizes.sortedWith(compareBy({ it.second }, { it.first })).partition { (_, size) ->
            (size <= MAX_PAGED_BYTES && total + size <= MAX_ALL_PAGED_BYTES).also { if (it) total += size }
        }.let { (fit, left) -> fit.map { it.first } to left.map { it.first } }
    }

    /** How many PDF and picture scores are too big for backups. */
    suspend fun scoresLeftOut(): Int = withContext(Dispatchers.IO) { sortPaged().second.size }

    suspend fun backUp(uri: Uri) = write(contents(), uri)

    /** Gathers what the user has made. The fingerprint only changes when that does. */
    suspend fun contents(): Contents = withContext(Dispatchers.IO) {
        val json = export()
        val covers = LinkedHashMap<String, List<Long>>()
        for ((cover, songs) in database.trackDao().getAll().groupBy { it.cover }) {
            if (cover != null) covers[cover] = songs.map { it.id }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(json.toString().toByteArray())
        val fingerprint = digest.digest(covers.toString().toByteArray()).joinToString("") { "%02x".format(it) }
        Contents(json.put("createdAt", System.currentTimeMillis()).toString().toByteArray(), covers, sortPaged().first, fingerprint)
    }

    suspend fun write(contents: Contents, uri: Uri) = withContext(Dispatchers.IO) {
        // "wt" empties the file first, in case the user chose to replace a longer one.
        val file = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Couldn't open the file")
        GZIPOutputStream(file).buffered().use { out ->
            out.write(contents.json)
            for ((cover, songs) in contents.covers) {
                val image = covers.bytes(cover) ?: continue
                out.write("\n${songs.joinToString(",")} ".toByteArray())
                out.write(Base64.encode(image, Base64.NO_WRAP))
            }
            for (name in contents.paged) {
                val pages = scores.paged(name) ?: continue
                out.write("\n${if (ScoreShelf.arePictures(name)) PICTURES_LINE else PDF_LINE}".toByteArray())
                out.write(Base64.encode(pages, Base64.NO_WRAP))
            }
        }
    }

    /** Reads a backup through to the end, and throws if any of it is damaged or missing. */
    suspend fun check(uri: Uri) = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Couldn't open the file")
        GZIPInputStream(input).use { file ->
            val buffer = ByteArray(64 * 1024)
            while (file.read(buffer) >= 0) ensureActive()
        }
    }

    /**
     * Adds what's in the backup to what's already here. Nothing is removed, and restoring the
     * same backup twice changes nothing the second time.
     */
    suspend fun restore(uri: Uri): RestoreResult = withContext(Dispatchers.IO) {
        try {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Couldn't open the file")
            GZIPInputStream(input).buffered().use { file ->
                val json = readFirstLine(file)
                covers.change { scores.change { import(json, readFiles(file)) } }
            }
        } catch (_: java.util.zip.ZipException) {
            throw NotABackupException("That file isn't an Earshot backup")
        } catch (_: java.io.EOFException) {
            throw NotABackupException("That backup is cut short, so it can't be restored")
        } catch (_: JSONException) {
            throw NotABackupException("That backup is damaged, so nothing was restored")
        }
    }

    /** Everything but the covers, PDFs and pictures. */
    private fun readFirstLine(file: InputStream): JSONObject {
        val json = try {
            JSONObject(String(file.readLine(MAX_BACKUP_BYTES) ?: ByteArray(0)))
        } catch (_: JSONException) {
            throw NotABackupException("That file isn't an Earshot backup")
        }
        if (json.optString("app") != APP) throw NotABackupException("That file isn't an Earshot backup")
        if (json.optInt("format") > FORMAT) {
            throw NotABackupException("That backup is from a newer version of Earshot. Update Earshot, then try again")
        }
        return json
    }

    /**
     * Saves the covers, PDFs and pictures from the rest of the file. Returns the name of each song's cover, by the song's id in
     * the backup. PDFs and pictures are found by what's in them.
     */
    private fun readFiles(file: InputStream): Map<Long, String> {
        val names = HashMap<Long, String>()
        val kinds = listOf(PDF_LINE.toByteArray() to scores::addPdf, PICTURES_LINE.toByteArray() to scores::addPictures)
        while (true) {
            val bytes = file.readLine(MAX_LINE_BYTES) ?: return names
            val kind = kinds.find { (start, _) -> bytes.size > start.size && start.indices.all { bytes[it] == start[it] } }
            if (kind != null) {
                val (start, add) = kind
                runCatching { Base64.decode(bytes, start.size, bytes.size - start.size, Base64.NO_WRAP) }.getOrNull()?.let(add)
                continue
            }
            val line = String(bytes, Charsets.ISO_8859_1)
            val image = runCatching { Base64.decode(line.substringAfter(' ', ""), Base64.NO_WRAP) }.getOrNull() ?: continue
            val name = covers.add(image) ?: continue
            for (id in line.substringBefore(' ').split(',')) id.toLongOrNull()?.let { names[it] = name }
        }
    }

    private suspend fun export(): JSONObject {
        val json = JSONObject().put("app", APP).put("format", FORMAT)
        database.withTransaction {
            // Songs are saved as their files describe them, which is how a restore recognises them.
            val songs = database.trackDao().getAll()
            val alone = songs.filter { it.isScoreOnly }.mapTo(HashSet()) { it.id }
            json.put(
                "songs",
                database.asInFiles(songs).zip(songs).toJson { (inFile, song) ->
                    songToJson(inFile).putOpt("edits", editsToJson(inFile.details, song.details))
                },
            )
            json.put(
                "folders",
                database.folderDao().getAll().toJson { JSONObject().put("path", it.path).put("included", it.included) },
            )
            json.put(
                "leftOut",
                database.folderDao().getIgnored().toJson { JSONObject().put("path", it.path).put("folder", it.folder) },
            )
            val entries = database.playlistDao().getAllEntries().groupBy { it.playlistId }
            json.put(
                "playlists",
                database.playlistDao().getAll().toJson { playlist ->
                    JSONObject().put("name", playlist.name).put("createdAt", playlist.createdAt)
                        .put("songs", JSONArray(entries[playlist.id].orEmpty().map { it.trackId }))
                        .put("stageOptions", JSONArray(entries[playlist.id].orEmpty().map(::stageOptionsToJson)))
                },
            )
            json.put(
                "smartPlaylists",
                database.smartPlaylistDao().getAll().toJson {
                    JSONObject().put("name", it.name).put("rules", it.rules).put("createdAt", it.createdAt)
                },
            )
            json.put(
                "notes",
                database.noteDao().getAll().toJson {
                    JSONObject().put("song", it.trackId).putOpt("positionMs", it.positionMs)
                        .put("text", it.text).put("createdAt", it.createdAt)
                },
            )
            json.put(
                "lyrics",
                database.lyricsDao().getAll().toJson {
                    JSONObject().put("song", it.trackId).put("text", it.text).apply { if (it.typed) put("typed", true) }
                },
            )
            json.put(
                "sections",
                database.practiceDao().getAllSections().toJson {
                    JSONObject().put("song", it.trackId).put("name", it.name).put("startMs", it.startMs).put("endMs", it.endMs)
                },
            )
            json.put("practice", database.practiceDao().getAll().toJson(::practiceToJson))
            json.put(
                "scores",
                database.scoreDao().getAll().mapNotNull { score ->
                    val saved = JSONObject().put("song", score.trackId).put("marks", score.marks).putOpt("part", score.part).putOpt("notation", score.notation)
                    if (score.prefersSongTuning) saved.put("prefersSongTuning", true)
                    saved.putOpt("clicks", score.clicks)
                    // PDFs and pictures come later in the file, if they aren't too big.
                    if (score.isPaged) saved.put(if (score.arePictures) "pictures" else "pdf", score.file)
                    else scores.packed(score.file)?.let { saved.put("file", Base64.encodeToString(it, Base64.NO_WRAP)) }
                        // It's all there is of a score without a recording, which should still be listed as missing its file.
                        ?: score.file.takeIf { score.trackId in alone }?.let { saved.put("missing", it) }
                }.toJson { it },
            )
            json.put(
                "tunings",
                database.tuningDao().getAll().toJson {
                    JSONObject().put("song", it.trackId).putOpt("strings", it.strings).put("capo", it.capo)
                },
            )
            json.put(
                "chords",
                database.chordsDao().getAll().toJson {
                    JSONObject().put("song", it.trackId).put("sheet", it.sheet).put("shapes", it.shapes).put("hidesShapes", it.hidesShapes)
                },
            )
            json.put(
                "listens",
                database.listenDao().getAll().toJson {
                    JSONObject().put("song", it.trackId).put("at", it.startedAt).put("ms", it.heardMs).put("counted", it.counted)
                },
            )
        }
        return json.put("settings", settings.export())
    }

    private suspend fun import(json: JSONObject, covers: Map<Long, String>): RestoreResult {
        val result = database.withTransaction {
            val (songs, missing) = importSongs(json)
            importFolders(json)
            moveToBeatsHere(json, songs)
            val playlists = importPlaylists(json, songs)
            importSmartPlaylists(json)
            val notes = importNotes(json, songs)
            importLyrics(json, songs)
            importPractice(json, songs)
            importScores(json, songs)
            importTunings(json, songs)
            importChords(json, songs)
            for ((backupId, cover) in covers) songs[backupId]?.let { database.trackDao().setCoverIfNone(it, cover) }
            database.listenDao().insertAll(
                json.objects("listens").mapNotNull { o ->
                    songs[o.getLong("song")]?.let { Listen(it, o.getLong("at"), o.getLong("ms"), o.getBoolean("counted")) }
                },
            )
            RestoreResult(songs.size, missing, playlists, notes)
        }
        json.optJSONObject("settings")?.let { settings.import(it) }
        return result
    }

    /** Pairs each song in the backup with one in the library. Returns backup id to library id. */
    private suspend fun importSongs(json: JSONObject): Pair<Map<Long, Long>, Int> {
        val dao = database.trackDao()
        val library = dao.getAll()
        val finder = SongFinder(database.asInFiles(library.filterNot { it.isScoreOnly }))
        val scoresAlone = findScoresAlone(json, library.filter { it.isScoreOnly })
        val ids = HashMap<Long, Long>()
        val editor = SongEditor(database)
        val edited = database.fileDetailsDao().getAll().mapTo(HashSet()) { it.trackId }
        var missing = 0
        val inBackup = json.objects("songs")
        val fromBackup = inBackup.map(::songFromJson)
        val songsHere = finder.find(fromBackup.filterNot { it.isScoreOnly }).iterator()
        val found = fromBackup.zip(inBackup) { song, saved -> if (song.isScoreOnly) scoresAlone[saved.getLong("id")] else songsHere.next() }
        for ((i, song) in inBackup.withIndex()) {
            val saved = fromBackup[i]
            val backupId = song.getLong("id")
            val existing = found[i]
            if (existing != null) {
                dao.setHistory(
                    existing.id,
                    favourite = existing.favourite || saved.favourite,
                    playCount = maxOf(existing.playCount, saved.playCount),
                    lastPlayedAt = listOfNotNull(existing.lastPlayedAt, saved.lastPlayedAt).maxOrNull(),
                )
                // It was still in the library when the backup was made, so it comes back.
                if (existing.isRemoved && !saved.isRemoved) dao.setRemoved(listOf(existing.id), null)
                ids[backupId] = existing.id
                if (existing.isMissing) missing++
            } else if (saved.isScoreOnly) {
                ids[backupId] = dao.insert(saved)
            } else {
                // Kept without a file. The next scan recognises the file and fills in its address.
                ids[backupId] = dao.insert(
                    saved.copy(uri = "$MISSING_PREFIX${UUID.randomUUID()}", source = SOURCE_MEDIASTORE, mediaStoreId = null),
                )
                missing++
            }
            val id = ids.getValue(backupId)
            val edits = song.optJSONObject("edits")
            // A song that has been changed here too stays as it is here.
            if (edits != null && id !in edited) dao.get(id)?.let { editor.save(id, editsFromJson(edits, it.details)) }
        }
        return ids to missing
    }

    /**
     * The library's own for scores in the backup that have no recording, by their ids in the backup. Their addresses never
     * change, but one that was added on each of two phones is only the same by its file, as when it's added twice on one.
     */
    private suspend fun findScoresAlone(json: JSONObject, library: List<Track>): Map<Long, Track> {
        val saved = json.objects("songs").filter { songFromJson(it).isScoreOnly }
        if (saved.isEmpty() || library.isEmpty()) return emptyMap()
        val byAddress = library.associateBy { it.uri }
        val found = saved.mapNotNull { song -> byAddress[song.getString("uri")]?.let { song.getLong("id") to it } }.toMap(HashMap())
        val taken = found.values.mapTo(HashSet()) { it.id }
        val files = database.scoreDao().getAll().associate { it.trackId to it.file }
        val byFile = library.filter { it.id !in taken && !it.isRemoved }.groupBy { files[it.id] }
        val fresh = saved.mapTo(HashSet()) { it.getLong("id") } - found.keys
        for (score in json.objects("scores")) {
            val id = score.getLong("song")
            if (id !in fresh) continue
            val here = byFile[fileOf(score) ?: continue]?.firstOrNull { it.id !in taken } ?: continue
            found[id] = here
            taken += here.id
        }
        return found
    }

    /** Keeps the file of a score in the backup, and returns its name. If the backup is without the file, it's only the name. */
    private fun fileOf(score: JSONObject): String? {
        score.optString("missing").takeIf(ScoreShelf::isSheetName)?.let { return it }
        score.optString("pdf").ifEmpty { score.optString("pictures") }.takeIf(ScoreShelf::isPagedName)?.let { return it }
        return runCatching { Base64.decode(score.getString("file"), Base64.NO_WRAP) }.getOrNull()?.let(scores::unpack)
    }

    /**
     * The metronome of a PDF or pictures may have been changed since the backup, or set to something else on this phone. What the
     * backup has for them then goes to the same beats, where it's also seen to be here already.
     */
    private suspend fun moveToBeatsHere(json: JSONObject, songs: Map<Long, Long>) {
        val here = database.scoreDao().getAll().associateBy { it.trackId }
        val changed = HashMap<Long, Pair<Clicks, Clicks>>()
        for (score in json.objects("scores")) {
            val before = Clicks.read(score.textOrNull("clicks")) ?: continue
            val same = here[songs[score.getLong("song")]]?.takeIf { it.file == fileOf(score) } ?: continue
            val now = Clicks.read(same.clicks) ?: continue
            if (now != before) changed[score.getLong("song")] = before to now
        }
        if (changed.isEmpty()) return
        fun each(name: String, move: (JSONObject, Long, Clicks, Clicks) -> Unit) {
            for (saved in json.objects(name)) {
                val (before, now) = changed[saved.getLong("song")] ?: continue
                move(saved, songs.getValue(saved.getLong("song")), before, now)
            }
        }
        // After several changes, what's here can be a few milliseconds off.
        fun near(a: Long?, b: Long) = a != null && abs(a - b) <= SAME_BEAT_MS
        val notes = database.noteDao().getAll()
        each("notes") { note, trackId, before, now ->
            val at = note.longOrNull("positionMs")?.let { before.moved(it, now) } ?: return@each
            val same = notes.firstOrNull { it.trackId == trackId && it.text == note.getString("text") && near(it.positionMs, at) }
            note.put("positionMs", same?.positionMs ?: at)
        }
        val sections = database.practiceDao().getAllSections()
        each("sections") { section, trackId, before, now ->
            val range = before.moved(section.getLong("startMs")..section.getLong("endMs"), now)
            val same = sections.firstOrNull { it.trackId == trackId && it.name == section.getString("name") && near(it.startMs, range.first) && near(it.endMs, range.last) }
            section.put("startMs", same?.startMs ?: range.first).put("endMs", same?.endMs ?: range.last)
        }
        each("practice") { practice, trackId, before, now ->
            val moved = practiceToJson(practiceFromJson(practice, trackId).moved(before, now))
            for (name in listOf("loopStartMs", "loopEndMs", "parts", "bpm", "beatAtMs")) practice.put(name, moved.opt(name))
        }
        each("lyrics") { lyrics, trackId, before, now ->
            val moved = SavedLyrics(trackId, lyrics.getString("text"), lyrics.optBoolean("typed")).moved(trackId) { before.moved(it, now) }
            if (moved != null) lyrics.put("text", moved.text).put("typed", true)
        }
        each("chords") { chords, trackId, before, now ->
            SavedChords(trackId, chords.getString("sheet")).moved(trackId) { before.moved(it, now) }?.let { chords.put("sheet", it.sheet) }
        }
        for (playlist in json.objects("playlists")) {
            val ids = playlist.getJSONArray("songs")
            val options = playlist.optJSONArray("stageOptions") ?: continue
            for (i in 0 until ids.length()) {
                val (before, now) = changed[ids.getLong(i)] ?: continue
                val option = options.optJSONObject(i) ?: continue
                option.put("startMs", before.moved(option.optLong("startMs"), now))
            }
        }
    }

    private suspend fun importFolders(json: JSONObject) {
        val dao = database.folderDao()
        val chosen = dao.getAll().mapTo(HashSet()) { it.path }
        dao.upsertAll(
            json.objects("folders").map { FolderChoice(it.getString("path"), it.getBoolean("included")) }
                .filter { it.path !in chosen },
        )
        dao.ignore(json.objects("leftOut").map { IgnoredFile(it.getString("path"), it.getString("folder")) })
    }

    private suspend fun importPlaylists(json: JSONObject, songs: Map<Long, Long>): Int {
        val dao = database.playlistDao()
        val present = dao.getAll().map { it.name to dao.trackIds(it.id) }
        val names = present.mapTo(ArrayList()) { it.first }
        var added = 0
        for (playlist in json.objects("playlists")) {
            val name = playlist.getString("name")
            val backupIds = playlist.getJSONArray("songs")
            val options = playlist.optJSONArray("stageOptions")
            val saved = (0 until backupIds.length()).mapNotNull { i ->
                val option = options?.optJSONObject(i)
                songs[backupIds.getLong(i)]?.let {
                    PlaylistEntry(
                        playlistId = 0,
                        trackId = it,
                        position = i,
                        startMs = option?.optLong("startMs") ?: 0,
                        trimDb = option?.optInt("trimDb") ?: 0,
                        playsOn = if (option?.has("playsOn") == true) option.getBoolean("playsOn") else null,
                    )
                }
            }
            val trackIds = saved.map { it.trackId }
            // An earlier restore may already have added it under a new name.
            if (present.any { (n, ids) -> ids == trackIds && (n == name || n.startsWith("$name (")) }) continue
            val unique = PlaylistRepository.uniqueName(name, names)
            dao.createWithEntries(Playlist(name = unique, createdAt = playlist.getLong("createdAt")), saved)
            names += unique
            added++
        }
        return added
    }

    private suspend fun importSmartPlaylists(json: JSONObject) {
        val dao = database.smartPlaylistDao()
        val present = dao.getAll().mapTo(HashSet()) { it.name to it.rules }
        val names = present.mapTo(ArrayList()) { it.first }
        for (playlist in json.objects("smartPlaylists")) {
            val name = playlist.getString("name")
            val rules = playlist.getString("rules")
            if (present.any { (n, r) -> r == rules && (n == name || n.startsWith("$name (")) }) continue
            val unique = PlaylistRepository.uniqueName(name, names)
            dao.save(SmartPlaylist(name = unique, rules = rules, createdAt = playlist.getLong("createdAt")))
            names += unique
        }
    }

    private suspend fun importNotes(json: JSONObject, songs: Map<Long, Long>): Int {
        val dao = database.noteDao()
        val present = dao.getAll().mapTo(HashSet()) { Triple(it.trackId, it.positionMs, it.text) }
        var added = 0
        suspend fun add(note: Note) {
            if (!present.add(Triple(note.trackId, note.positionMs, note.text))) return
            dao.save(note)
            added++
        }
        for (note in json.objects("notes")) {
            val trackId = songs[note.getLong("song")] ?: continue
            add(Note(trackId = trackId, positionMs = note.longOrNull("positionMs"), text = note.getString("text"), createdAt = note.getLong("createdAt")))
        }
        // Before 0.8.5, playlists had notes of their own for stage mode: one for each song, or empty.
        for (playlist in json.objects("playlists")) {
            val stageNotes = playlist.optJSONArray("stageNotes") ?: continue
            val backupIds = playlist.getJSONArray("songs")
            for (i in 0 until backupIds.length()) {
                val trackId = songs[backupIds.getLong(i)] ?: continue
                val text = stageNotes.optString(i).trim()
                if (text.isNotEmpty()) add(Note(trackId = trackId, positionMs = null, text = text, createdAt = json.optLong("createdAt")))
            }
        }
        return added
    }

    private suspend fun importLyrics(json: JSONObject, songs: Map<Long, Long>) {
        val dao = database.lyricsDao()
        val present = dao.getAll().mapTo(HashSet()) { it.trackId }
        dao.saveAll(
            json.objects("lyrics").mapNotNull { saved ->
                songs[saved.getLong("song")]?.takeIf(present::add)?.let { SavedLyrics(it, saved.getString("text"), saved.optBoolean("typed")) }
            },
        )
    }

    private suspend fun importPractice(json: JSONObject, songs: Map<Long, Long>) {
        val dao = database.practiceDao()
        val sections = dao.getAllSections().mapTo(HashSet()) { it.copy(id = 0) }
        for (saved in json.objects("sections")) {
            val trackId = songs[saved.getLong("song")] ?: continue
            val section = Section(0, trackId, saved.getString("name"), saved.getLong("startMs"), saved.getLong("endMs"))
            if (sections.add(section)) dao.saveSection(section)
        }
        val present = dao.getAll().mapTo(HashSet()) { it.trackId }
        for (saved in json.objects("practice")) {
            val trackId = songs[saved.getLong("song")] ?: continue
            if (present.add(trackId)) dao.save(practiceFromJson(saved, trackId))
        }
    }

    private suspend fun importScores(json: JSONObject, songs: Map<Long, Long>) {
        val dao = database.scoreDao()
        val present = dao.getAll().mapTo(HashSet()) { it.trackId }
        val withoutFile = dao.getAll().filter { !it.isPaged && scores.fileBytes(it.file) == null }.mapTo(HashSet()) { it.trackId }
        for (saved in json.objects("scores")) {
            val trackId = songs[saved.getLong("song")] ?: continue
            if (trackId in withoutFile) {
                // Android's own backup leaves files out. If this isn't the same one, it's cleared away afterwards.
                runCatching { Base64.decode(saved.getString("file"), Base64.NO_WRAP) }.getOrNull()?.let(scores::unpack)
            }
            if (trackId in present) {
                // Before 0.24.0, Earshot restored PDFs and pictures without their metronome.
                val clicks = Clicks.read(saved.textOrNull("clicks"))
                val here = dao.get(trackId)
                if (clicks != null && here?.isPaged == true && here.clicks == null && database.trackDao().get(trackId)?.isScoreOnly == true) {
                    scores.saveClicks(trackId, clicks)
                }
                continue
            }
            val paged = saved.optString("pdf").ifEmpty { saved.optString("pictures") }
            if (ScoreShelf.isPagedName(paged)) {
                dao.save(SavedScore(trackId, paged, saved.optString("marks"), clicks = Clicks.read(saved.textOrNull("clicks"))?.write()))
                present += trackId
                continue
            }
            val file = fileOf(saved) ?: continue
            dao.save(
                SavedScore(trackId, file, saved.optString("marks"), saved.longOrNull("part")?.toInt(), saved.textOrNull("notation"), saved.optBoolean("prefersSongTuning")),
            )
            present += trackId
        }
    }

    private suspend fun importTunings(json: JSONObject, songs: Map<Long, Long>) {
        val dao = database.tuningDao()
        val present = dao.getAll().mapTo(HashSet()) { it.trackId }
        for (saved in json.objects("tunings")) {
            val trackId = songs[saved.getLong("song")] ?: continue
            if (present.add(trackId)) dao.save(SongTuning(trackId, saved.textOrNull("strings"), saved.optInt("capo")))
        }
    }

    private suspend fun importChords(json: JSONObject, songs: Map<Long, Long>) {
        val dao = database.chordsDao()
        val present = dao.getAll().mapTo(HashSet()) { it.trackId }
        for (saved in json.objects("chords")) {
            val trackId = songs[saved.getLong("song")] ?: continue
            if (present.add(trackId)) dao.save(SavedChords(trackId, saved.getString("sheet"), saved.optString("shapes"), saved.optBoolean("hidesShapes")))
        }
    }

    private fun stageOptionsToJson(entry: PlaylistEntry) = JSONObject()
        .put("startMs", entry.startMs)
        .put("trimDb", entry.trimDb)
        .putOpt("playsOn", entry.playsOn)

    private fun practiceToJson(p: Practice) = JSONObject()
        .put("song", p.trackId)
        .put("speed", p.speed)
        .put("semitones", p.semitones)
        .putOpt("loopStartMs", p.loopStartMs)
        .putOpt("loopEndMs", p.loopEndMs)
        .put("countInBeats", p.countInBeats)
        .put("bpm", p.bpm)
        .put("trainer", p.trainer)
        .put("trainerTarget", p.trainerTarget)
        .put("trainerStep", p.trainerStep)
        .put("trainerRepeats", p.trainerRepeats)
        .put("cents", p.cents)
        .put("gapMs", p.gapMs)
        .putOpt("parts", p.parts)
        .put("bpmChosen", p.bpmChosen)
        .put("repeatsDone", p.repeatsDone)
        .putOpt("beatAtMs", p.beatAtMs)

    private fun practiceFromJson(o: JSONObject, trackId: Long) = Practice(
        trackId = trackId,
        speed = o.getInt("speed"),
        semitones = o.getInt("semitones"),
        loopStartMs = o.longOrNull("loopStartMs"),
        loopEndMs = o.longOrNull("loopEndMs"),
        countInBeats = o.getInt("countInBeats"),
        bpm = o.getInt("bpm"),
        trainer = o.getBoolean("trainer"),
        trainerTarget = o.getInt("trainerTarget"),
        trainerStep = o.getInt("trainerStep"),
        trainerRepeats = o.getInt("trainerRepeats"),
        cents = o.optInt("cents"),
        gapMs = o.optInt("gapMs"),
        parts = o.textOrNull("parts"),
        bpmChosen = o.optBoolean("bpmChosen", o.getInt("bpm") != Practice.USUAL_BPM),
        repeatsDone = o.optInt("repeatsDone"),
        beatAtMs = o.longOrNull("beatAtMs"),
    )

    private fun songToJson(t: Track) = JSONObject()
        .put("id", t.id)
        .put("uri", t.uri)
        .put("title", t.title)
        .putOpt("artist", t.artist)
        .putOpt("album", t.album)
        .put("durationMs", t.durationMs)
        .put("folder", t.folder)
        .putOpt("mimeType", t.mimeType)
        .put("sizeBytes", t.sizeBytes)
        .put("dateAddedSec", t.dateAddedSec)
        .put("favourite", t.favourite)
        .put("playCount", t.playCount)
        .putOpt("lastPlayedAt", t.lastPlayedAt)
        .putOpt("path", t.path)
        .putOpt("trackNumber", t.trackNumber)
        .putOpt("albumArtist", t.albumArtist)
        .putOpt("year", t.year)
        .putOpt("genre", t.genre)
        .putOpt("removedAt", t.removedAt)
        .put("comesBack", t.comesBack)
        .putOpt("source", t.source.takeIf { t.isScoreOnly })

    private fun songFromJson(o: JSONObject) = Track(
        uri = o.getString("uri"),
        source = if (o.optString("source") == SOURCE_SCORE && o.getString("uri").startsWith(SCORE_PREFIX)) SOURCE_SCORE else SOURCE_MEDIASTORE,
        mediaStoreId = null,
        title = o.getString("title"),
        artist = o.textOrNull("artist"),
        album = o.textOrNull("album"),
        durationMs = o.getLong("durationMs"),
        folder = o.getString("folder"),
        mimeType = o.textOrNull("mimeType"),
        sizeBytes = o.getLong("sizeBytes"),
        dateAddedSec = o.getLong("dateAddedSec"),
        favourite = o.getBoolean("favourite"),
        playCount = o.getInt("playCount"),
        lastPlayedAt = o.longOrNull("lastPlayedAt"),
        path = o.textOrNull("path"),
        trackNumber = o.longOrNull("trackNumber")?.toInt(),
        albumArtist = o.textOrNull("albumArtist"),
        year = o.longOrNull("year")?.toInt(),
        genre = o.textOrNull("genre"),
        removedAt = o.longOrNull("removedAt"),
        comesBack = o.optBoolean("comesBack"),
    )

    /** Only what the user changed. Null if that's nothing. */
    private fun editsToJson(inFile: SongDetails, mine: SongDetails): JSONObject? {
        if (mine == inFile) return null
        val o = JSONObject()
        fun put(name: String, part: SongDetails.() -> Any?) {
            if (mine.part() != inFile.part()) o.putOpt(name, mine.part())
        }
        put("title") { title }
        put("artist") { artist }
        put("album") { album }
        put("albumArtist") { albumArtist }
        put("trackNumber") { trackNumber }
        put("year") { year }
        put("genre") { genre }
        return o
    }

    private fun editsFromJson(o: JSONObject, inFile: SongDetails) = SongDetails(
        title = o.textOrNull("title") ?: inFile.title,
        artist = o.textOrNull("artist") ?: inFile.artist,
        album = o.textOrNull("album") ?: inFile.album,
        albumArtist = o.textOrNull("albumArtist") ?: inFile.albumArtist,
        trackNumber = o.longOrNull("trackNumber")?.toInt() ?: inFile.trackNumber,
        year = o.longOrNull("year")?.toInt() ?: inFile.year,
        genre = o.textOrNull("genre") ?: inFile.genre,
    )

    /** Finds a backed-up song in the library, even if its file has moved since. Each is found once. */
    private class SongFinder(library: List<Track>) {
        private val free = library.associateByTo(HashMap()) { it.id }
        private val byPath = library.filter { it.path?.startsWith("/") == true }.associateBy { it.path }
        private val byFile = library.groupBy(::fileKey)

        /**
         * The library's song for each of these, if it has one. Songs whose file is still in the same place go first,
         * so that a copy can't take their file. The place alone isn't enough, as another song may have its name now.
         */
        fun find(saved: List<Track>): List<Track?> {
            val unmoved = saved.map { song -> samePlace(song) { fileKey(it) == fileKey(song) } }
            return saved.zip(unmoved) { song, found -> found ?: samePlace(song) { true } ?: sameFile(song) }
        }

        private fun samePlace(saved: Track, fits: (Track) -> Boolean): Track? =
            byPath[saved.path]?.takeIf { it.id in free && fits(it) }?.also { free.remove(it.id) }

        private fun sameFile(saved: Track): Track? = byFile[fileKey(saved)]?.filter { it.id in free }
            ?.let { same -> same.firstOrNull { it.uri == saved.uri } ?: same.singleOrNull() }
            ?.also { free.remove(it.id) }

        private fun fileKey(t: Track) = Triple(t.sizeBytes, t.durationMs, t.title)
    }

    private fun <T> List<T>.toJson(item: (T) -> JSONObject) = JSONArray(map(item))

    private fun JSONObject.objects(name: String): List<JSONObject> =
        optJSONArray(name)?.let { a -> (0 until a.length()).map(a::getJSONObject) }.orEmpty()

    private fun JSONObject.textOrNull(name: String) = if (isNull(name)) null else getString(name)
    private fun JSONObject.longOrNull(name: String) = if (isNull(name)) null else getLong(name)

    companion object {
        /** A plain type, so the system's file picker doesn't add an ending of its own. */
        const val MIME_TYPE = "application/octet-stream"

        private const val APP = "earshot"

        /** Goes up only if older versions of Earshot couldn't read the file. Extra parts are fine. */
        private const val FORMAT = 1
        private const val MAX_BACKUP_BYTES = 256 * 1024 * 1024
        private const val MAX_LINE_BYTES = 16 * 1024 * 1024
        private const val PDF_LINE = "pdf "
        private const val PICTURES_LINE = "pictures "
        private const val SAME_BEAT_MS = 10

        /** The biggest PDF, or pictures for one song, that goes in a backup, and the most that all of them can come to. */
        const val MAX_PAGED_BYTES = 10L * 1024 * 1024
        const val MAX_ALL_PAGED_BYTES = 50L * 1024 * 1024
    }
}
