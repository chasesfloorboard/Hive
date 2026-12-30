package com.local.hive.mobile.playback

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.Wearable
import com.local.hive.mobile.wearlink.WearSyncPolicy
import com.local.hive.mobile.wearlink.WearUpdateLink
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Keeps Hive on the watch up to date from the phone. When the watch says which version it runs (it does each
 * time Hive opens there) and GitHub's hive-mobile release has a newer watch build, the phone downloads it
 * (checked against the published size and SHA-256) and sends it to the watch, which installs it. Hive Mobile
 * only: Hive Clean (Google Play) neither fetches nor hands on app builds.
 */
class WatchAppUpdater(private val context: Context) {
    private val prefs = context.getSharedPreferences("watch-updates", Context.MODE_PRIVATE)

    /** Blocking (network and transfer): call off the main thread. */
    fun onWatchVersion(nodeId: String, watchCode: Long) {
        if (context.packageName != MOBILE_PACKAGE) return
        log("watch has build $watchCode")
        // Gentle watch sync: don't stream the whole watch APK over the link automatically — a multi-MB
        // transfer over a fragile Bluetooth link can take the connection down (see WearSyncPolicy). Skip
        // before even reaching the network, so a flapping watch never triggers a big transfer.
        if (!WearSyncPolicy.AUTO_PUSH_WATCH_APK) { log("watch-app auto-update is paused (gentle watch sync)"); return }
        val latest = runCatching { JSONObject(fetchText("$ONLINE/HiveWear.json")) }.onFailure { log("couldn't read GitHub's watch build: ${it.message}") }.getOrNull() ?: return
        val apk = WearUpdateLink.Apk(latest.optLong("versionCode"), latest.optLong("size"), latest.optString("sha256").lowercase())
        if (apk.code <= 0 || apk.size <= 0 || apk.sha256.length != 64) return
        val now = System.currentTimeMillis()
        if (!WearUpdateLink.shouldSend(watchCode, apk.code, prefs.getLong("sent", 0), prefs.getLong("sentAt", 0), now)) { log("newest is ${apk.code}: nothing to send now"); return }
        val file = download(apk) ?: run { log("couldn't download build ${apk.code}"); return }
        val client = Wearable.getChannelClient(context)
        val channel = runCatching { Tasks.await(client.openChannel(nodeId, WearUpdateLink.apkPath(apk))) }
            .onFailure { log("couldn't open a channel to the watch: ${it.message}") }.getOrNull() ?: return
        log("sending build ${apk.code} (${file.length()} bytes)")
        runCatching {
            Tasks.await(client.getOutputStream(channel)).use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
            prefs.edit().putLong("sent", apk.code).putLong("sentAt", now).apply()
            log("sent build ${apk.code}")
        }.onFailure { log("sending build ${apk.code} failed: ${it.message}") }
    }

    /** The build, kept until a newer one replaces it; null if it can't be fetched whole. */
    private fun download(apk: WearUpdateLink.Apk): File? {
        val dir = File(context.cacheDir, "watch-update").apply { mkdirs() }
        val file = File(dir, "HiveWear-${apk.code}.apk")
        if (file.length() == apk.size && sha256(file) == apk.sha256) return file
        dir.listFiles()?.forEach { it.delete() }
        val part = File(dir, file.name + ".part")
        runCatching {
            open("$ONLINE/HiveWear.apk").let { c ->
                try { if (c.responseCode == 200) c.inputStream.use { input -> part.outputStream().use { input.copyTo(it, 1 shl 16) } } } finally { c.disconnect() }
            }
        }
        if (part.length() != apk.size || sha256(part) != apk.sha256) { part.delete(); return null }
        part.renameTo(file)
        return file
    }

    private fun fetchText(url: String): String {
        val c = open(url)
        try {
            if (c.responseCode != 200) throw java.io.IOException("GitHub answered ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 120_000; instanceFollowRedirects = true
    }

    /** The phone's watch-update log (Android/data/.../files/watch-update-log.txt), every step. */
    private fun log(msg: String) {
        runCatching {
            val f = File(context.getExternalFilesDir(null) ?: return, "watch-update-log.txt")
            if (f.length() > 200_000) f.writeText(f.readLines().takeLast(500).joinToString("\n", postfix = "\n"))
            f.appendText("${java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())} $msg\n")
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input -> val buf = ByteArray(1 shl 16); while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MOBILE_PACKAGE = "com.local.hive.mobile"
        /** Hive's GitHub release (tag "hive-mobile"), where the watch build is published as HiveWear.apk/.json. */
        private const val ONLINE = "https://github.com/chasesfloorboard/Hive/releases/download/hive-mobile"
    }
}
