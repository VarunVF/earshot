package io.github.varunvf.player.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** Playlists and lyrics are usually UTF-8. Older ones often use the Windows Western encoding. */
fun decodeText(bytes: ByteArray): String {
    val text = when {
        bytes.startsWith(0xFF, 0xFE) || bytes.startsWith(0xFE, 0xFF) -> String(bytes, Charsets.UTF_16)
        else -> try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, charset("windows-1252"))
        }
    }
    return text.removePrefix("\uFEFF")
}

/** What a picked file is called. Null if the app that it's in doesn't say. */
fun fileName(context: Context, uri: Uri): String? =
    if (uri.scheme == ContentResolver.SCHEME_FILE) uri.lastPathSegment
    else runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

private fun ByteArray.startsWith(a: Int, b: Int) = size >= 2 && this[0] == a.toByte() && this[1] == b.toByte()

/** Reads everything, or gives up if there's more than [limit], so a wrong file can't fill the memory. */
fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = read(buffer)
        if (n < 0) return out.toByteArray()
        out.write(buffer, 0, n)
        if (out.size() > limit) throw IOException("The file is too big")
    }
}

/** Reads to the end of the line, or gives up if it's longer than [limit]. Null if there's nothing left. */
fun InputStream.readLine(limit: Int): ByteArray? {
    var next = read()
    if (next < 0) return null
    val out = ByteArrayOutputStream()
    while (next >= 0 && next != '\n'.code) {
        out.write(next)
        if (out.size() > limit) throw IOException("The file is too big")
        next = read()
    }
    return out.toByteArray()
}
