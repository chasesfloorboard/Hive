package com.local.hive.mobile.wear.tile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.LayoutElementBuilders.Box
import androidx.wear.protolayout.LayoutElementBuilders.Column
import androidx.wear.protolayout.LayoutElementBuilders.Image
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import androidx.wear.protolayout.LayoutElementBuilders.Row
import androidx.wear.protolayout.LayoutElementBuilders.Spacer
import androidx.wear.protolayout.ModifiersBuilders.Background
import androidx.wear.protolayout.ModifiersBuilders.Clickable
import androidx.wear.protolayout.ModifiersBuilders.Corner
import androidx.wear.protolayout.ModifiersBuilders.Modifiers
import androidx.wear.protolayout.ModifiersBuilders.Semantics
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import com.local.hive.mobile.wear.R
import com.local.hive.mobile.wear.data.WearStateStore
import com.local.hive.mobile.wearlink.WearState
import java.nio.ByteBuffer

/**
 * The Hive media Tile's layout and resources, kept separate from the [HiveTileService] plumbing so the
 * same code renders the live tile and the debug preview. Full-bleed cover art + a scrim, the song, and
 * round prev / play-pause / next buttons whose taps carry a clickable id back to the service.
 */
object HiveTileLayout {
    const val CLICK_TOGGLE = "hive_toggle"
    const val CLICK_NEXT = "hive_next"
    const val CLICK_PREV = "hive_prev"

    private const val IC_PREV = "ic_prev"
    private const val IC_PLAY = "ic_play"
    private const val IC_PAUSE = "ic_pause"
    private const val IC_NEXT = "ic_next"
    private const val IC_HIVE = "ic_hive"
    private const val ART = "art"

    private const val COLOR_BG = 0xFF000000.toInt()
    private const val COLOR_SCRIM = 0x80000000.toInt()
    private const val COLOR_AMBER = 0xFFE6A52C.toInt()
    private const val COLOR_CHARCOAL = 0xCC26262B.toInt()
    private const val COLOR_TEXT = 0xFFFFFFFF.toInt()
    private const val COLOR_TEXT_DIM = 0xB3FFFFFF.toInt()

    /** Changes when the song or its art changes, so the renderer re-requests resources. */
    fun resourcesVersion(context: Context, state: WearState): String =
        if (!state.hasSong) "none"
        else "${state.title}|${state.artist}|${WearStateStore.artFile(context)?.length() ?: 0}"

    fun resources(context: Context, version: String): ResourceBuilders.Resources {
        val res = ResourceBuilders.Resources.Builder().setVersion(version)
        res.addIdToImageMapping(IC_PREV, drawableResource(R.drawable.ic_tile_prev))
        res.addIdToImageMapping(IC_PLAY, drawableResource(R.drawable.ic_tile_play))
        res.addIdToImageMapping(IC_PAUSE, drawableResource(R.drawable.ic_tile_pause))
        res.addIdToImageMapping(IC_NEXT, drawableResource(R.drawable.ic_tile_next))
        res.addIdToImageMapping(IC_HIVE, drawableResource(R.drawable.ic_hive_mono))
        artResource(context)?.let { res.addIdToImageMapping(ART, it) }
        return res.build()
    }

    fun layout(context: Context, state: WearState): LayoutElement {
        if (!state.hasSong) return messageLayout(context)
        val root = Box.Builder()
            .setWidth(expand()).setHeight(expand())
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(background(COLOR_BG, 0f))
        if (WearStateStore.artFile(context) != null) {
            root.addContent(
                Image.Builder().setResourceId(ART)
                    .setWidth(expand()).setHeight(expand())
                    .setContentScaleMode(LayoutElementBuilders.CONTENT_SCALE_MODE_CROP)
                    .build(),
            )
            root.addContent(
                Box.Builder().setWidth(expand()).setHeight(expand())
                    .setModifiers(background(COLOR_SCRIM, 0f)).build(),
            )
        }
        val column = Column.Builder()
            .setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(centeredText(context, state.title.ifBlank { "Playing" }, Typography.TYPOGRAPHY_TITLE3, COLOR_TEXT, 2))
            .addContent(Spacer.Builder().setHeight(dp(2f)).build())
            .addContent(centeredText(context, state.artist, Typography.TYPOGRAPHY_CAPTION1, COLOR_TEXT_DIM, 1))
            .addContent(Spacer.Builder().setHeight(dp(10f)).build())
            .addContent(
                Row.Builder()
                    .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                    .addContent(transportButton(context, CLICK_PREV, IC_PREV, "Previous", COLOR_CHARCOAL, COLOR_TEXT, 40f))
                    .addContent(Spacer.Builder().setWidth(dp(8f)).build())
                    .addContent(transportButton(context, CLICK_TOGGLE, if (state.isPlaying) IC_PAUSE else IC_PLAY, if (state.isPlaying) "Pause" else "Play", COLOR_AMBER, COLOR_BG, 52f))
                    .addContent(Spacer.Builder().setWidth(dp(8f)).build())
                    .addContent(transportButton(context, CLICK_NEXT, IC_NEXT, "Next", COLOR_CHARCOAL, COLOR_TEXT, 40f))
                    .build(),
            )
            .build()
        root.addContent(column)
        return root.build()
    }

    private fun messageLayout(context: Context): LayoutElement =
        Box.Builder()
            .setWidth(expand()).setHeight(expand())
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(background(COLOR_BG, 0f))
            .addContent(
                Column.Builder()
                    .setWidth(expand())
                    .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                    .addContent(Image.Builder().setResourceId(IC_HIVE).setWidth(dp(28f)).setHeight(dp(28f)).build())
                    .addContent(Spacer.Builder().setHeight(dp(8f)).build())
                    .addContent(centeredText(context, "Nothing playing", Typography.TYPOGRAPHY_BUTTON, COLOR_TEXT, 1))
                    .addContent(centeredText(context, "Start a song in Hive", Typography.TYPOGRAPHY_CAPTION2, COLOR_TEXT_DIM, 2))
                    .build(),
            )
            .build()

    private fun centeredText(context: Context, text: String, typography: Int, color: Int, maxLines: Int): LayoutElement =
        Text.Builder(context, text)
            .setTypography(typography)
            .setColor(argb(color))
            .setMaxLines(maxLines)
            .setMultilineAlignment(LayoutElementBuilders.TEXT_ALIGN_CENTER)
            .build()

    private fun transportButton(context: Context, clickId: String, iconId: String, desc: String, bg: Int, tint: Int, size: Float): LayoutElement {
        val mods = Modifiers.Builder()
            .setBackground(Background.Builder().setColor(argb(bg)).setCorner(Corner.Builder().setRadius(dp(size / 2f)).build()).build())
            .setClickable(Clickable.Builder().setId(clickId).setOnClick(ActionBuilders.LoadAction.Builder().build()).build())
            .setSemantics(Semantics.Builder().setContentDescription(desc).build())
            .build()
        return Box.Builder()
            .setWidth(dp(size)).setHeight(dp(size))
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setModifiers(mods)
            .addContent(
                Image.Builder().setResourceId(iconId)
                    .setWidth(dp(size * 0.46f)).setHeight(dp(size * 0.46f))
                    .setColorFilter(LayoutElementBuilders.ColorFilter.Builder().setTint(argb(tint)).build())
                    .build(),
            )
            .build()
    }

    private fun background(color: Int, radius: Float): Modifiers =
        Modifiers.Builder()
            .setBackground(Background.Builder().setColor(argb(color)).setCorner(Corner.Builder().setRadius(dp(radius)).build()).build())
            .build()

    private fun drawableResource(resId: Int): ResourceBuilders.ImageResource =
        ResourceBuilders.ImageResource.Builder()
            .setAndroidResourceByResId(ResourceBuilders.AndroidImageResourceByResId.Builder().setResourceId(resId).build())
            .build()

    private fun artResource(context: Context): ResourceBuilders.ImageResource? {
        val file = WearStateStore.artFile(context) ?: return null
        val decoded = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() ?: return null
        val size = 160
        val scaled = Bitmap.createScaledBitmap(decoded, size, size, true).copy(Bitmap.Config.RGB_565, false)
        val buffer = ByteBuffer.allocate(scaled.byteCount)
        scaled.copyPixelsToBuffer(buffer)
        return ResourceBuilders.ImageResource.Builder()
            .setInlineResource(
                ResourceBuilders.InlineImageResource.Builder()
                    .setData(buffer.array())
                    .setWidthPx(size).setHeightPx(size)
                    .setFormat(ResourceBuilders.IMAGE_FORMAT_RGB_565)
                    .build(),
            )
            .build()
    }
}
