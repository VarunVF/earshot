package io.github.varunvf.player.score

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import java.io.File

/** Pictures with something on them, so that no two are the same. */
object FakePictures {
    fun file(context: Context, name: String, width: Int, height: Int, jpeg: Boolean = false): Uri {
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val ink = Paint().apply { color = Color.BLACK; textSize = height / 4f }
        Canvas(picture).apply { drawColor(Color.WHITE); drawText(name, 10f, height / 2f, ink) }
        val file = File(context.cacheDir, "$name." + if (jpeg) "jpg" else "png")
        file.outputStream().use { picture.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 90, it) }
        return Uri.fromFile(file)
    }
}
