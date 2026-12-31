package com.local.hive.mobile.wear.complication

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PhotoImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.local.hive.mobile.wear.R
import com.local.hive.mobile.wear.WearMainActivity
import com.local.hive.mobile.wear.data.WearStateStore

/**
 * Pins Hive to the watch face. In an image slot (SMALL_IMAGE / PHOTO_IMAGE) it shows the playing track's
 * COVER ART; in a text slot it shows the title. Tapping opens Hive's Now Playing. The user adds it from
 * their watch-face editor's complication slots. It's a push source —
 * [com.local.hive.mobile.wear.link.HiveWearListenerService] asks it to refresh when the phone publishes
 * new now-playing state, so the cover/title follow the music without polling.
 */
class HiveComplicationService : SuspendingComplicationDataSourceService() {

    private fun hiveIcon() = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_hive_mono)).build()
    private fun hiveMark() = Icon.createWithResource(this, R.drawable.ic_hive_mono)

    /**
     * The current cover art as an Icon that survives crossing into the watch-face process: the JPEG bytes
     * are embedded in the Icon (createWithData), not a file path the other process couldn't open. Null when
     * nothing is playing / no cover has arrived yet, so callers fall back to the Hive mark.
     */
    private fun coverIcon(): Icon? = WearStateStore.artFile(this)?.let { f ->
        runCatching { val b = f.readBytes(); if (b.isNotEmpty()) Icon.createWithData(b, 0, b.size) else null }.getOrNull()
    }

    private fun openHive(): PendingIntent {
        val intent = Intent(this, WearMainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        val hive = PlainComplicationText.Builder("Hive").build()
        return when (type) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                PlainComplicationText.Builder("Nikes").build(), hive
            ).setMonochromaticImage(hiveIcon()).build()
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(hiveIcon(), hive).build()
            ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
                SmallImage.Builder(hiveMark(), SmallImageType.PHOTO).build(), hive
            ).build()
            ComplicationType.PHOTO_IMAGE -> PhotoImageComplicationData.Builder(hiveMark(), hive).build()
            else -> null
        }
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val state = WearStateStore.load(this)
        val tap = openHive()
        val hive = PlainComplicationText.Builder("Hive").build()
        val label = if (state.hasSong && state.title.isNotBlank()) state.title else "Hive"
        val title = PlainComplicationText.Builder(label).build()
        val cover = coverIcon()
        return when (request.complicationType) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(title, title)
                .setMonochromaticImage(hiveIcon()).setTapAction(tap).build()
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(hiveIcon(), hive).setTapAction(tap).build()
            ComplicationType.SMALL_IMAGE -> {
                val img = if (cover != null) SmallImage.Builder(cover, SmallImageType.PHOTO).build()
                else SmallImage.Builder(hiveMark(), SmallImageType.ICON).build()
                SmallImageComplicationData.Builder(img, title).setTapAction(tap).build()
            }
            ComplicationType.PHOTO_IMAGE ->
                PhotoImageComplicationData.Builder(cover ?: hiveMark(), title).setTapAction(tap).build()
            else -> null
        }
    }
}
