package io.github.varunvf.player.data

import java.util.Locale

/**
 * Groups found audio by folder and guesses which folders hold things that aren't music:
 * voice notes, call recordings, ringtones and other short sounds. Every phone has these,
 * and Android's media index lists them all as songs. A guess only changes which folders
 * start unticked; the user always decides.
 */
object FolderClassifier {
    const val SHORT_CLIP_MS = 30_000L

    private val notMusicHint = Regex(
        "whatsapp|telegram|recorder|recordings?|voice|\\bcall|ringtones?|notifications?|alarms?|\\bsounds?\\b",
        RegexOption.IGNORE_CASE,
    )
    private val storagePrefix = Regex("^(/storage/emulated/\\d+/|/storage/[^/]+/|/sdcard/)")

    /**
     * The folder a user chooses to include or not. Usually the top-level folder ("Music"),
     * but app folders under Android/media are kept apart ("Android/media/com.whatsapp").
     */
    fun root(folder: String): String {
        val parts = folder.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        val depth = if (parts[0].equals("Android", ignoreCase = true)) 3 else 1
        return parts.take(depth).joinToString("/")
    }

    fun looksLikeNotMusic(root: String, count: Int, shortCount: Int): Boolean =
        notMusicHint.containsMatchIn(root) || (count >= 3 && shortCount * 2 > count)

    /** Turns "/storage/emulated/0/Music/Album/01.mp3" into "Music/Album". */
    fun folderFromAbsolutePath(path: String?): String {
        if (path.isNullOrEmpty()) return ""
        val dir = path.substringBeforeLast('/', missingDelimiterValue = "")
        return (dir + "/").replace(storagePrefix, "").trim('/')
    }
}

fun formatDuration(ms: Long): String {
    if (ms <= 0) return "–"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.ROOT, "%d:%02d", m, s)
    }
}
