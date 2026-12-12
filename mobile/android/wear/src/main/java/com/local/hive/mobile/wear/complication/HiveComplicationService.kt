package com.local.hive.mobile.wear.complication

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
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
 * Pins Hive to the watch face: the Hive mark (and the playing track's title where the slot shows text),
 * tapping it opens Hive's Now Playing. The user adds it from their watch-face editor's complication slots.
 * It's a push source — [com.local.hive.mobile.wear.link.HiveWearListenerService] asks it to refresh when
 * the phone publishes new now-playing state, so the text follows the music without polling.
 */
class HiveComplicationService : SuspendingComplicationDataSourceService() {

    private fun hiveIcon() = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_hive_mono)).build()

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
                SmallImage.Builder(Icon.createWithResource(this, R.drawable.ic_hive_mono), SmallImageType.ICON).build(), hive
            ).build()
            else -> null
        }
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val state = WearStateStore.load(this)
        val tap = openHive()
        val hive = PlainComplicationText.Builder("Hive").build()
        val label = if (state.hasSong && state.title.isNotBlank()) state.title else "Hive"
        return when (request.complicationType) {
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                PlainComplicationText.Builder(label).build(),
                PlainComplicationText.Builder(label).build()
            ).setMonochromaticImage(hiveIcon()).setTapAction(tap).build()
            ComplicationType.MONOCHROMATIC_IMAGE -> MonochromaticImageComplicationData.Builder(hiveIcon(), hive).setTapAction(tap).build()
            ComplicationType.SMALL_IMAGE -> SmallImageComplicationData.Builder(
                SmallImage.Builder(Icon.createWithResource(this, R.drawable.ic_hive_mono), SmallImageType.ICON).build(), hive
            ).setTapAction(tap).build()
            else -> null
        }
    }
}
