package io.github.varunvf.player.data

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
