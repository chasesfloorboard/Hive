package com.local.hive.mobile.wear

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * The four transport glyphs, hand-built from Material's standard 24dp path data, so the watch app needs
 * no icon library (material-icons-core lacks Pause/Skip; the extended set would bloat the APK). The [Icon]
 * composable tints them with the content colour, so the fill here is just a placeholder.
 */
private fun mediaIcon(pathData: String): ImageVector =
    ImageVector.Builder(
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = PathParser().parsePathString(pathData).toNodes(),
        fill = SolidColor(Color.White),
    ).build()

val IconPlay: ImageVector = mediaIcon("M8 5v14l11-7z")
val IconPause: ImageVector = mediaIcon("M6 19h4V5H6v14zm8-14v14h4V5h-4z")
val IconSkipNext: ImageVector = mediaIcon("M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z")
val IconSkipPrevious: ImageVector = mediaIcon("M6 6h2v12H6zm3.5 6l8.5 6V6z")
