package io.github.varunvf.player.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Earshot's own icons, drawn with one round line so they look like a set. The heart is the notification's. */
object EarshotIcons {
    val Library by lined("M4 4v16M9 4v16M14 5l5 15")
    val Playlists by lined("M4 6h9M4 12h9M4 18h4M12 17.5a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0M17 17.5V6l3.5 2")
    val PlaylistAdd by lined("M4 6h12M4 12h12M4 18h8M18 15v6M15 18h6")
    val Heart by solid(HEART + HEART_HOLE)
    val HeartFilled by solid(HEART)
    val Search by lined("M5 11a6 6 0 1 0 12 0a6 6 0 1 0-12 0M20 20l-4.5-4.5")
    val Close by lined("M6 6l12 12M18 6L6 18")
    val Tick by lined("M5 12.5l4.5 4.5L19 7.5")
    val Plus by lined("M12 5v14M5 12h14")
    val Minus by lined("M5 12h14")
    val More by lined("M12 5h.01M12 12h.01M12 19h.01", width = 3.2f)
    val Back by lined("M15 6l-6 6 6 6")
    val Forward by lined("M9 6l6 6-6 6")
    val Down by lined("M6 9l6 6 6-6")
    val Up by lined("M6 15l6-6 6 6")
    val Edit by lined("M4 20l1-4.5L16 4.5l3.5 3.5L8.5 19zM13.5 7l3.5 3.5")
    val Bin by lined("M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13")
    val Note by lined("M5 4h10l4 4v12H5zM9 12h6M9 16h4")
    val NoteAdd by lined("M19 11V8l-4-4H5v16h6M9 12h4M17 14v6M14 17h6")
    val Lyrics by lined("M4 5h16v11h-9l-4 4v-4H4zM8 9h8M8 12h5")
    val Shuffle by lined("M4 7h3l10 10h3M4 17h3l3-3M14 10l3-3h3M18 4l2 3-2 3M18 14l2 3-2 3")
    val Repeat by lined("M4 12a6 6 0 0 1 6-6h8l-3-3M20 12a6 6 0 0 1-6 6H6l3 3")
    val RepeatOne by lined("M4 12a6 6 0 0 1 6-6h8l-3-3M20 12a6 6 0 0 1-6 6H6l3 3M11 10.5l1.5-1v5")
    val Timer by lined("M5 13a7 7 0 1 0 14 0a7 7 0 1 0-14 0M12 9v4l2 2M10 3h4")
    val Queue by lined("M4 6h16M4 12h16M4 18h10")
    val Metronome by lined("M9 4h6l4 16H5zM6.4 14.5h11.2M12 14.5L20 6.5")
    val Practice by lined("M2.5 17.5h2.5M9 17.5h6M19 17.5h2.5M5 17.5a2 2 0 1 0 4 0a2 2 0 1 0-4 0M15 17.5a2 2 0 1 0 4 0a2 2 0 1 0-4 0M17 11a5 5 0 0 0-10 0M4.5 8.5L7 11l2.5-2.5")
    val Folder by lined("M3 6h6l2 2h10v11H3z")
    val File by lined("M6 3h8l4 4v14H6zM12 11v6M9 14h6")
    val Picture by lined("M4 5h16v14H4zM4 16l4.5-4.5 3.5 3.5 3-3 5 5M15.5 9h.01")
    val Star by lined("M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z")
    val Clock by lined("M4 12a8 8 0 1 0 16 0a8 8 0 1 0-16 0M12 8v4l3 2")
    val Added by lined("M12 4v10M8 10l4 4 4-4M5 19h14")
    val Scan by lined("M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M4 12h16")
    val Artist by lined("M8 8a4 4 0 1 0 8 0a4 4 0 1 0-8 0M5 20a7 7 0 0 1 14 0")
    val Genre by lined("M9 18V5l10-2v13M4 18a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0M14 16a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0")
    val Score get() = Genre
    val Chords by lined("M5 4h14M5 4v16M19 4v16M5 20h14M5 12h4.5M14.5 12h4.5M12 4v5.5M12 14.5v5.5M9.5 12a2.5 2.5 0 1 0 5 0a2.5 2.5 0 1 0-5 0")
    val Smart by lined("M11 4l1.8 5.2L18 11l-5.2 1.8L11 18l-1.8-5.2L4 11l5.2-1.8zM18.5 16v4M16.5 18h4")
    val Tuner by lined("M8 3v7a4 4 0 0 0 8 0V3M12 14v7")
    val Stage by lined("M9 6a3 3 0 0 1 6 0v5a3 3 0 0 1-6 0zM6 11a6 6 0 0 0 12 0M12 17v4M8 21h8")
    val Settings by lined("M4 7h9M17 7h3M13 7a2 2 0 1 0 4 0a2 2 0 1 0-4 0M4 17h3M11 17h9M7 17a2 2 0 1 0 4 0a2 2 0 1 0-4 0")
    val Stats by lined("M5 20v-7M12 20V4M19 20v-11")
    val Refresh by lined("M20 12a8 8 0 1 1-2.5-5.8L20 8.5M20 4v4.5h-4.5")
    val FolderAdd by lined("M3 6h6l2 2h10v11H3zM12 10.5v6M9 13.5h6")
    val Removed by lined("M4 12a8 8 0 1 0 16 0a8 8 0 1 0-16 0M8.5 12h7")
    val Colour by lined("M12 3.5l5 5.5a7 7 0 1 1-10 0z")
    val Equaliser by lined("M6 4v8M6 16v4M4 14h4M12 4v2M12 10v10M10 8h4M18 4v9M18 17v3M16 15h4")
    val Volume by lined("M4 9.5h3.5L12 5.5v13l-4.5-4H4zM15.5 9.5a4 4 0 0 1 0 5M18 7a7.5 7.5 0 0 1 0 10")
    val Pedal by lined("M7 3h10v18H7zM10 7h4M10 16h4")
    val Headset by lined("M4 15v-3a8 8 0 0 1 16 0v3M4 14h3v6H4zM17 14h3v6h-3z")
    val Save by lined("M12 15V4M8 8l4-4 4 4M5 19h14")
    val Restore by lined("M4 12a8 8 0 1 0 2.5-5.8L4 8.5M4 4v4.5h4.5M12 8v4l3 2")
    val Back5 by lined("M4 12a8 8 0 1 0 2.5-5.8L4 8.5M4 4v4.5h4.5M13.8 9.2h-3.3l-.2 3c2.2-1 3.9-.2 3.9 1.4c0 1.8-2.4 2.5-4 1.3")
    val Forward5 by lined("M20 12a8 8 0 1 1-2.5-5.8L20 8.5M20 4v4.5h-4.5M13.8 9.2h-3.3l-.2 3c2.2-1 3.9-.2 3.9 1.4c0 1.8-2.4 2.5-4 1.3")
    val Battery by lined("M3 8h15v8H3zM21 11v2M6 11v2M9.5 11v2")
    val Share by lined("M12 14V4M8.5 7.5L12 4l3.5 3.5M7 11H5v9h14v-9h-2")
    val Warning by lined("M12 4l9 16H3zM12 10v4.5M12 17.2h.01")
    val Code by lined("M8 7l-5 5 5 5M16 7l5 5-5 5")
    val Info by lined("M4 12a8 8 0 1 0 16 0a8 8 0 1 0-16 0M12 11.5v4M12 8.5h.01")
    val Play by lined("M8 5l11 7-11 7z", filled = true)
    val Pause by lined("M8 5.5v13M16 5.5v13", width = 4f)
    val Stop by lined("M7 7h10v10H7z", filled = true)
    val Next by lined("M5 5l10 7-10 7zM19 5v14", filled = true)
    val Previous by lined("M19 5L9 12l10 7zM5 5v14", filled = true)

    // The heart that Media3 puts in the notification, so that it's the same one everywhere. Material Symbols, Apache 2.0.
    private const val HEART = "M480,840L422,788Q321,697 255,631Q189,565 150,512.5Q111,460 95.5,416Q80,372 80,326Q80,232 143,169Q206,106 300,106Q352,106 399,128" +
        "Q446,150 480,190Q514,150 561,128Q608,106 660,106Q754,106 817,169Q880,232 880,326Q880,372 864.5,416Q849,460 810,512.5Q771,565 705,631Q639,697 538,788Z"
    private const val HEART_HOLE = "M480,732Q576,646 638,584.5Q700,523 736,477.5Q772,432 786,396.5Q800,361 800,326Q800,266 760,226Q720,186 660,186Q613,186 573,212.5" +
        "Q533,239 518,280L442,280Q427,239 387,212.5Q347,186 300,186Q240,186 200,226Q160,266 160,326Q160,361 174,396.5Q188,432 224,477.5Q260,523 322,584.5Q384,646 480,732Z"

    private fun lined(path: String, filled: Boolean = false, width: Float = 2f): Lazy<ImageVector> = lazy {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(
                addPathNodes(path),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
            .build()
    }

    /** A Material Symbols shape, which is drawn on a grid of 960 and has its line's width in its outline. */
    private fun solid(path: String): Lazy<ImageVector> = lazy {
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 960f, viewportHeight = 960f)
            .addPath(addPathNodes(path), fill = SolidColor(Color.Black))
            .build()
    }
}
