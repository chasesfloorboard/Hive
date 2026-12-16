package com.local.hive.mobile.wear.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The newest watch build as [WearUpdater.ONLINE]'s HiveWear.json describes it. */
data class WearUpdate(val versionCode: Long, val versionName: String, val size: Long, val sha256: String)

/**
 * The pure, device-free bits of the watch updater, so they can be unit-tested: parse the release's
 * JSON and decide whether it's newer than what's installed. Everything that touches the network,
 * the filesystem or the package installer lives in [WearUpdater].
 */
object WearUpdateCheck {
    /** Parses HiveWear.json; null if it isn't the expected shape (so a stray 404 page can't crash a check). */
    fun parse(json: String): WearUpdate? = runCatching {
        val o = JSONObject(json)
        WearUpdate(o.getLong("versionCode"), o.optString("versionName"), o.optLong("size"), o.optString("sha256"))
    }.getOrNull()?.takeIf { it.versionCode > 0 && it.size > 0 && it.sha256.isNotBlank() }

    fun isNewer(installed: Long, remote: Long): Boolean = remote > installed
}

/**
 * Keeps the watch app up to date on its own, the way the phone app does — but without adb, a cable
 * or Wi-Fi pairing. On launch it asks Hive's GitHub release what the newest watch build is (reachable
 * over the watch's ordinary connection, including cellular or Bluetooth-tethered through the phone);
 * a newer one is downloaded, checked against the published size + SHA-256, and handed to Android's
 * package installer. The watch app isn't built by the Play Store or carried by the phone app, so
 * before this nothing ever updated it — a sideload was the only way. From the first build that
 * carries this, it updates itself.
 */
class WearUpdater(private val context: Context) {
    private val dir get() = File(context.cacheDir, "updates").apply { mkdirs() }
    private val installedVersion: Long
        get() = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /** Looks for a newer watch build and installs it, off the main thread; safe to call on every launch (throttled). */
    fun checkInBackground() {
        Thread({ runCatching { check() }.onFailure { log("check failed: ${it.message}") } }, "hive-wear-updater")
            .apply { isDaemon = true }.start()
    }

    private fun check() {
        val stamp = File(dir, "last-check")
        val now = System.currentTimeMillis()
        if (stamp.exists() && now - stamp.lastModified() < CHECK_EVERY_MS) return
        val info = WearUpdateCheck.parse(fetchText("$ONLINE/HiveWear.json")) ?: run { log("no HiveWear.json yet"); return }
        stamp.writeText(""); stamp.setLastModified(now)
        if (!WearUpdateCheck.isNewer(installedVersion, info.versionCode)) { log("up to date (${info.versionCode} vs $installedVersion)"); clearStale(null); return }
        val apk = File(dir, "HiveWear-${info.versionCode}.apk")
        if (!(apk.exists() && apk.length() == info.size && sha256(apk) == info.sha256)) {
            log("downloading ${info.versionName} (${info.versionCode})")
            val part = File(dir, apk.name + ".part"); part.delete()
            part.outputStream().use { out -> download("$ONLINE/HiveWear.apk", out) }
            if (part.length() != info.size || sha256(part) != info.sha256) { part.delete(); log("download didn't arrive whole"); return }
            part.renameTo(apk)
        }
        clearStale(apk)
        install(apk, info.versionName)
    }

    private fun clearStale(keep: File?) { dir.listFiles()?.forEach { if (it.name.startsWith("HiveWear-") && it != keep) it.delete() } }

    /** Installs [apk] (already checked against its size and SHA-256), from GitHub or sent by the phone. */
    internal fun install(apk: File, versionName: String) {
        // The first time, Android needs the user to allow Hive to install apps (a one-off grant on the watch).
        if (!context.packageManager.canRequestPackageInstalls()) {
            log("asking to allow installs")
            val allow = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(allow) }
            // From the background (an update the phone sent) Android doesn't open screens: ask with a notification.
            notifyUser(context, "Allow Hive to update itself", "Tap, then allow Hive. Updates from your phone install on their own after that.", allow)
            return
        }
        log("installing $versionName")
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out, 1 shl 16) }; session.fsync(out) }
            val callback = PendingIntent.getBroadcast(
                context, id, Intent(context, InstallResult::class.java).setPackage(context.packageName),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            session.commit(callback.intentSender)
        }
    }

    private fun fetchText(url: String): String {
        val c = open(url)
        try {
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun download(url: String, out: OutputStream) {
        val c = open(url)
        try {
            if (c.responseCode != 200) throw IOException("GitHub answered ${c.responseCode}")
            c.inputStream.use { it.copyTo(out, 1 shl 16) }
        } finally {
            c.disconnect()
        }
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000; readTimeout = 120_000; instanceFollowRedirects = true
    }

    private fun log(msg: String) = log(context, msg)


    /** Android's package-installer callback: show its confirm screen if it wants the user, else just note the result. */
    class InstallResult : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                @Suppress("DEPRECATION")
                val confirm = (
                    if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                    ) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                // Hive isn't on screen (an update the phone sent): Android won't open the confirm screen from the
                // background, so it waits behind a notification. Only the first update asks; later ones don't.
                notifyUser(context, "Hive update ready", "Tap to install the new version of Hive.", confirm)
            } else {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                log(context, "install result $status $message")
            }
        }
    }

    companion object {
        /** The watch's update log (files/wear-update-log.txt): every step, so a stuck update can be read. */
        fun log(context: Context, msg: String) {
            runCatching { File(context.filesDir, "wear-update-log.txt").appendText("${java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date())} $msg\n") }
        }

        private const val CHECK_EVERY_MS = 6 * 60 * 60_000L // at most every 6 hours, on launch
        /** Hive's GitHub release (tag "hive-mobile"): HiveWear.json + HiveWear.apk, replaced on each watch build. */
        const val ONLINE = "https://github.com/chasesfloorboard/Hive/releases/download/hive-mobile"

        private const val UPDATE_CHANNEL = "hive-updates"

        /** A notification that opens [intent] when tapped: how the watch asks for the one tap an update needs. */
        fun notifyUser(context: Context, title: String, text: String, intent: Intent) = runCatching {
            val nm = context.getSystemService(android.app.NotificationManager::class.java)
            if (nm.getNotificationChannel(UPDATE_CHANNEL) == null) {
                nm.createNotificationChannel(android.app.NotificationChannel(UPDATE_CHANNEL, "Hive updates", android.app.NotificationManager.IMPORTANCE_HIGH))
            }
            val open = PendingIntent.getActivity(context, 7, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = android.app.Notification.Builder(context, UPDATE_CHANNEL)
                .setSmallIcon(com.local.hive.mobile.wear.R.drawable.ic_hive_mono)
                .setContentTitle(title).setContentText(text)
                .setContentIntent(open).setAutoCancel(true)
                .build()
            nm.notify(7, n)
        }

        internal fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
