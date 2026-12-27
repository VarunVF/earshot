package io.github.varunvf.player.data

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import io.github.varunvf.player.EarshotApp
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Why the last automatic backup couldn't be saved. */
enum class BackupProblem { FolderGone, StorageFull, Other }

/** Where automatic backups go, and how they've been going. */
data class AutoBackupState(
    /** The folder, as the system's folder picker gave it. */
    val folder: String,
    /** What to call the folder, such as "Documents/Earshot". */
    val folderName: String,
    val savedAt: Long? = null,
    /** When Earshot last looked for something new to save, whether or not that worked. */
    val checkedAt: Long? = null,
    val problem: BackupProblem? = null,
    /** Tells whether anything has changed since the last backup. */
    val fingerprint: String? = null,
    /** The backups Earshot has saved in the folder, oldest first. It never deletes any others. */
    val files: List<String> = emptyList(),
    /** A backup being written. If it's still here next time, it was cut short. */
    val unfinished: String? = null,
) {
    fun toJson(): String = JSONObject().put("folder", folder).put("folderName", folderName)
        .putOpt("savedAt", savedAt).putOpt("checkedAt", checkedAt).putOpt("problem", problem?.name)
        .putOpt("fingerprint", fingerprint).put("files", JSONArray(files)).putOpt("unfinished", unfinished).toString()

    companion object {
        fun parse(text: String): AutoBackupState? = runCatching {
            val o = JSONObject(text)
            val files = o.getJSONArray("files")
            AutoBackupState(
                folder = o.getString("folder"),
                folderName = o.getString("folderName"),
                savedAt = if (o.has("savedAt")) o.getLong("savedAt") else null,
                checkedAt = if (o.has("checkedAt")) o.getLong("checkedAt") else null,
                problem = BackupProblem.entries.firstOrNull { it.name == o.optString("problem") },
                fingerprint = if (o.has("fingerprint")) o.getString("fingerprint") else null,
                files = List(files.length(), files::getString),
                unfinished = if (o.has("unfinished")) o.getString("unfinished") else null,
            )
        }.getOrNull()
    }
}

/**
 * Saves a backup to a folder the user picked, about once a day if something has changed. Android
 * runs it in the background, and opening Earshot catches up if that hasn't happened for a while.
 */
class AutoBackup(
    private val context: Context,
    private val backup: BackupRepository,
    private val settings: SettingsStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Held while saving or changing the folder, so that two backups never run at once. */
    private val lock = Mutex()

    /** Null while automatic backups are off. */
    val state: Flow<AutoBackupState?> = settings.autoBackup

    /** Saves backups to [folder] from now on, starting with one right away. */
    suspend fun turnOn(folder: Uri) = withContext(Dispatchers.IO) {
        lock.withLock {
            val before = state.first()
            val hadAccess = context.contentResolver.persistedUriPermissions.any { it.uri == folder && it.isWritePermission }
            context.contentResolver.takePersistableUriPermission(folder, READ_AND_WRITE)
            // Backups in another folder stay there, and are the user's from then on.
            // So do those from before Android put Earshot back, as they can have scores that this phone doesn't.
            if (before?.folder != folder.toString() || !hadAccess) {
                before?.takeIf { it.folder != folder.toString() }?.let(::letGo)
                settings.setAutoBackup(AutoBackupState(folder.toString(), nameOf(folder)))
            }
        }
        schedule()
        run(always = true)
    }

    /** Backups that are already saved stay in the folder. */
    suspend fun turnOff() = withContext(Dispatchers.IO) {
        lock.withLock {
            context.getSystemService(JobScheduler::class.java).cancel(JOB)
            state.first()?.let(::letGo)
            settings.setAutoBackup(null)
        }
    }

    /** Makes up for backups that Android didn't get to, and tries again after one that failed. */
    suspend fun catchUp() {
        val state = state.first() ?: return
        schedule()
        val checked = state.checkedAt
        if (state.problem != null || checked == null || now() - checked !in 0 until DAY_MS) run()
    }

    /** Saves a backup if anything has changed, or [always]. Returns what went wrong, if anything did. */
    suspend fun run(always: Boolean = false): BackupProblem? = withContext(Dispatchers.IO) {
        lock.withLock {
            val before = state.first() ?: return@withLock null
            val time = now()
            val after = try {
                save(before, always, time)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Running out of memory isn't an Exception, but it isn't a reason to close the app either.
                if (e !is Exception && e !is OutOfMemoryError) throw e
                Log.w("AutoBackup", "Couldn't save a backup", e)
                // Read again, as a backup may have been left unfinished.
                (state.first() ?: before).copy(problem = problemFrom(e))
            }
            settings.setAutoBackup(after.copy(checkedAt = time))
            after.problem
        }
    }

    private suspend fun save(before: AutoBackupState, always: Boolean, time: Long): AutoBackupState {
        val folder = Uri.parse(before.folder)
        val present = filesIn(folder)
        before.unfinished?.let { if (it in present) delete(it) }
        val mine = before.files.filter { it in present }
        val contents = backup.contents()
        if (!always && contents.fingerprint == before.fingerprint && before.files.lastOrNull() in present) {
            return before.copy(files = mine, problem = null, unfinished = null)
        }

        val top = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val name = "earshot-auto-${NAME_TIME.format(Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()))}.backup"
        val file = DocumentsContract.createDocument(context.contentResolver, top, BackupRepository.MIME_TYPE, name)
            ?: throw IOException("Couldn't make the file")
        val started = before.copy(files = mine, unfinished = file.toString())
        try {
            settings.setAutoBackup(started)
            backup.write(contents, file)
            backup.check(file)
        } catch (e: Throwable) {
            withContext(NonCancellable) {
                // If this can't be saved either, the first problem is the one that matters.
                if (delete(file.toString())) runCatching { settings.setAutoBackup(started.copy(unfinished = null)) }
            }
            throw e
        }
        // Older ones only go once the new one is safe.
        val files = mine + file.toString()
        val kept = files.takeLast(KEEP)
        val stuck = files.dropLast(KEEP).filterNot(::delete)
        return started.copy(
            savedAt = time,
            fingerprint = contents.fingerprint,
            files = stuck + kept,
            unfinished = null,
            problem = null,
        )
    }

    /** What's in the folder. Throws if it can't be reached, such as when an SD card is out. */
    private fun filesIn(folder: Uri): Set<String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val found = try {
            context.contentResolver.query(children, arrayOf(Document.COLUMN_DOCUMENT_ID), Bundle.EMPTY, null)?.use { c ->
                buildSet<String> { while (c.moveToNext()) add(DocumentsContract.buildDocumentUriUsingTree(folder, c.getString(0)).toString()) }
            }
        } catch (e: Exception) {
            throw FolderGoneException(e)
        }
        return found ?: throw FolderGoneException(null)
    }

    private fun delete(file: String): Boolean =
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(file)) }.getOrDefault(false)

    private fun problemFrom(e: Throwable): BackupProblem = when {
        e is FolderGoneException || e is SecurityException || e is FileNotFoundException -> BackupProblem.FolderGone
        generateSequence<Throwable>(e) { it.cause }.any { (it as? ErrnoException)?.errno == OsConstants.ENOSPC } -> BackupProblem.StorageFull
        else -> BackupProblem.Other
    }

    /** Reading stays allowed, as the user's music may be in the same folder. */
    private fun letGo(state: AutoBackupState) {
        try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(state.folder), Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: SecurityException) {
            // Earshot had lost access already.
        }
    }

    private fun nameOf(folder: Uri): String {
        val id = DocumentsContract.getTreeDocumentId(folder)
        // Phone storage and SD card ids look like "primary:Documents/Earshot". Others mean nothing to people.
        // Some versions of Android call the Documents folder "home:".
        val path = when {
            folder.authority != PHONE_STORAGE -> ""
            id.startsWith("home:") -> "Documents/${id.substringAfter(':')}".trim('/')
            else -> id.substringAfter(':', "").trim('/')
        }
        if (path.isNotEmpty()) return path
        return runCatching {
            val top = DocumentsContract.buildDocumentUriUsingTree(folder, id)
            context.contentResolver.query(top, arrayOf(Document.COLUMN_DISPLAY_NAME), Bundle.EMPTY, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: "the folder you picked"
    }

    private fun schedule() {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(context, AutoBackupService::class.java))
                .setPeriodic(DAY_MS)
                .setPersisted(true)
                .setRequiresBatteryNotLow(true)
                .build(),
        )
    }

    private class FolderGoneException(cause: Exception?) : IOException("Couldn't reach the folder", cause)

    companion object {
        const val KEEP = 5
        const val JOB = 1
        private const val PHONE_STORAGE = "com.android.externalstorage.documents"
        private const val READ_AND_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        private val DAY_MS = TimeUnit.DAYS.toMillis(1)
        private val NAME_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmmss", Locale.ROOT)

        /** Where the folder picker opens. */
        val SUGGESTED_FOLDER: Uri = DocumentsContract.buildDocumentUri(PHONE_STORAGE, "primary:Documents")
    }
}

/** Android runs this about once a day while automatic backups are on. */
class AutoBackupService : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as EarshotApp
        work = app.scope.launch {
            try {
                app.autoBackup.run()
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    /** Android needs it to stop. It tries again later. */
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}
