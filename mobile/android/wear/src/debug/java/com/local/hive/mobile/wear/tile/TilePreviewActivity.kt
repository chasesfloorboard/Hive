package com.local.hive.mobile.wear.tile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.tiles.renderer.TileRenderer
import com.local.hive.mobile.wear.data.WearStateStore
import com.local.hive.mobile.wear.ongoing.HiveOngoing
import com.local.hive.mobile.wearlink.WearSong
import com.local.hive.mobile.wearlink.WearState
import java.io.ByteArrayOutputStream

/**
 * Debug-only: seeds a sample now-playing (with a bright stand-in cover) and renders the real
 * [HiveTileLayout] with [TileRenderer] into a full-screen view, so the Hive Tile can be screenshotted
 * on the emulator. `adb shell am start -n com.local.hive.mobile/.tile.TilePreviewActivity`.
 */
class TilePreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WearStateStore.save(this, SAMPLE, sampleArtJpeg())
        val state = WearStateStore.load(this)
        HiveOngoing.update(this, state) // also exercise the Ongoing Activity for verification

        val parent = FrameLayout(this)
        setContentView(parent)

        val renderer = TileRenderer(this, { it.run() }, { /* load action: ignored in preview */ })
        val layout = LayoutElementBuilders.Layout.fromLayoutElement(HiveTileLayout.layout(this, state))
        val resources = HiveTileLayout.resources(this, HiveTileLayout.resourcesVersion(this, state))
        renderer.inflateAsync(layout, resources, parent)
    }

    private fun sampleArtJpeg(): ByteArray {
        val n = 240
        val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFF2D94E.toInt())
        c.drawRect(
            0f, 0f, n.toFloat(), n.toFloat(),
            Paint().apply {
                shader = LinearGradient(
                    0f, 0f, n.toFloat(), n * 1.4f,
                    intArrayOf(0xFFFF5EA8.toInt(), 0xFF7A4CE0.toInt(), 0xFF18C2C2.toInt()),
                    floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
                )
                alpha = 210
            },
        )
        return ByteArrayOutputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it); it.toByteArray() }
    }

    private companion object {
        val SAMPLE = WearState(
            hasSong = true, title = "Nikes", artist = "Frank Ocean", isPlaying = true,
            positionMs = 78_000, durationMs = 314_000,
            upNext = listOf(WearSong("Ivy", "Frank Ocean"), WearSong("Pink + White", "Frank Ocean")),
        )
    }
}
