package com.local.hive.mobile.wear.update

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.local.hive.mobile.wearlink.WearUpdateLink
import java.io.File

/**
 * Updates the phone sends (see WearUpdateLink): the watch says which version it runs, and installs a newer one
 * the phone sends once its size and SHA-256 check out. The phone fetches it from GitHub, so the watch needs
 * no Wi-Fi or download of its own.
 */
object PhoneSentUpdate {
    /** Tells the phone this watch's version; written each time Hive opens, so the phone checks then. */
    fun reportVersion(context: Context) {
        val code = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrNull() ?: return
        WearUpdater.log(context, "told the phone: build $code")
        val request = PutDataMapRequest.create(WearUpdateLink.VERSION_PATH).apply {
            dataMap.putLong(WearUpdateLink.VERSION_KEY, code)
            dataMap.putLong("at", System.currentTimeMillis()) // a change every time, so the phone hears it
        }
        runCatching { Wearable.getDataClient(context).putDataItem(request.asPutDataRequest().setUrgent()) }
    }

    /** Receives a build the phone opened a channel for, checks it, and installs it. Blocking: a service thread. */
    fun receive(context: Context, channel: ChannelClient.Channel) {
        val apk = WearUpdateLink.parseApkPath(channel.path) ?: return
        val client = Wearable.getChannelClient(context)
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrDefault(0)
        WearUpdater.log(context, "phone sends build ${apk.code} (have $installed)")
        if (apk.code <= installed) { runCatching { client.close(channel) }; return }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val part = File(dir, "HiveWear-${apk.code}.apk.part")
        val file = File(dir, "HiveWear-${apk.code}.apk")
        runCatching {
            Tasks.await(client.getInputStream(channel)).use { input -> part.outputStream().use { input.copyTo(it, 1 shl 16) } }
        }
        runCatching { client.close(channel) }
        if (part.length() != apk.size || WearUpdater.sha256(part) != apk.sha256) {
            WearUpdater.log(context, "build ${apk.code} arrived incomplete (${part.length()} of ${apk.size} bytes); the phone sends it again")
            part.delete(); return
        }
        file.delete(); part.renameTo(file)
        WearUpdater.log(context, "build ${apk.code} received and checked; installing")
        // Kept until it's installed: if Android needs a tap and Hive isn't on screen, it's installed the next time
        // Hive opens (installStaged), where Android lets the Install prompt show.
        WearUpdater(context).install(file, "build ${apk.code}")
    }

    private val STAGED = Regex("HiveWear-(\\d+)\\.apk")

    /** A received build not installed yet (Android wanted a tap while Hive was closed): installed now, on screen. */
    fun installStaged(context: Context) {
        val installed = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode }.getOrDefault(0)
        val dir = File(context.cacheDir, "updates")
        val staged = dir.listFiles()?.mapNotNull { f -> STAGED.matchEntire(f.name)?.groupValues?.get(1)?.toLongOrNull()?.let { it to f } }
            ?.maxByOrNull { it.first } ?: return
        if (staged.first <= installed) { staged.second.delete(); return }
        WearUpdater.log(context, "installing waiting build ${staged.first} now Hive is open")
        WearUpdater(context).install(staged.second, "build ${staged.first}")
    }
}
