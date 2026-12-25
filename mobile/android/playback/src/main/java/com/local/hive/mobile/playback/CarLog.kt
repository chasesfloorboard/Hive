package com.local.hive.mobile.playback

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The last drive, kept until the next one: what Android Auto asked of Hive,
 * what Hive's lock-screen player did, one line each (car-log.txt), and
 * Android Auto's own system log for the whole drive (car-logcat.txt). A new
 * drive (Android Auto connecting after a while away) starts both afresh, so
 * only the latest drive is ever kept. In the app's external files folder,
 * readable over USB; Android's own log forgets within hours, these don't.
 */
object CarLog {
    private const val TAG = "HiveCar"
    private const val MAX_BYTES = 512 * 1024L
    private const val MAX_CAPTURE_BYTES = 8 * 1024 * 1024L
    const val ANDROID_AUTO = "com.google.android.projection.gearhead"
    /** Android Auto connecting this long after the last car line is a new drive. */
    private const val NEW_DRIVE_MS = 15 * 60_000L
    /** The system log capture stops this long after Android Auto leaves (or after 4 hours). */
    private const val AFTER_DRIVE_MS = 2 * 60_000L
    private const val LONGEST_DRIVE_MS = 4 * 60 * 60_000L
    @Volatile private var capturing = false
    /** When Android Auto last left (0: not this time the app has run). */
    @Volatile var disconnectedAt = 0L; private set

    private fun file(context: Context, name: String) = context.getExternalFilesDir(null)?.let { File(it, name) }

    /** A new drive: the last drive's logs go, this one's start. */
    private fun startDrive(context: Context) {
        listOf("car-log.txt", "car-logcat.txt", "car-logcat-previous.txt").forEach { name -> file(context, name)?.delete() }
        write(context, "drive starts")
    }

    /**
     * Android Auto's own log for the whole drive, into car-logcat.txt, so the reason
     * it won't show Hive is kept after the drive. Needs READ_LOGS, granted over USB
     * (adb shell pm grant com.local.hive.mobile android.permission.READ_LOGS); Android may ask once.
     */
    private fun captureCarLog(context: Context) {
        if (capturing || context.checkSelfPermission(android.Manifest.permission.READ_LOGS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val out = file(context, "car-logcat.txt") ?: return
        capturing = true
        Thread {
            runCatching {
                val proc = ProcessBuilder("logcat", "-v", "threadtime", "-T", "1").redirectErrorStream(true).start()
                val started = System.currentTimeMillis()
                // Ends a while after Android Auto leaves, at the longest drive, or when the file is full.
                Thread {
                    while (proc.isAlive) {
                        Thread.sleep(30_000)
                        val now = System.currentTimeMillis()
                        val gone = !carConnected && disconnectedAt > 0 && now - disconnectedAt > AFTER_DRIVE_MS
                        if (gone || now - started > LONGEST_DRIVE_MS || out.length() > MAX_CAPTURE_BYTES) proc.destroy()
                    }
                }.apply { isDaemon = true }.start()
                java.io.FileWriter(out, true).buffered().use { w ->
                    proc.inputStream.bufferedReader().useLines { lines ->
                        for (line in lines) if (KEEP.containsMatchIn(line)) { w.write(line); w.newLine(); w.flush() }
                    }
                }
            }
            capturing = false
        }.apply { isDaemon = true }.start()
    }
    private val KEEP = Regex("GH\\.|CAR\\.|gearhead|HiveCar|com\\.local\\.hive|MediaBrowser|MediaSession|AndroidRuntime")

    /** Android Auto is connected to Hive's session: the phone is in the car. */
    @Volatile var carConnected = false; private set

    /** Whether Android Auto is among the given connected-controller package names. */
    fun anyAndroidAuto(connectedPackages: Collection<String>): Boolean = connectedPackages.any { it == ANDROID_AUTO }

    /** The new car state and whether this is the moment the last Android Auto controller left. */
    data class CarTransition(val connected: Boolean, val becameDisconnected: Boolean)
    fun carTransition(wasConnected: Boolean, androidAutoNow: Boolean): CarTransition =
        CarTransition(androidAutoNow, wasConnected && !androidAutoNow)

    /** The phone is in the car: Android Auto connected to Hive, car mode, or car audio. */
    fun inCar(context: Context): Boolean {
        if (carConnected) return true
        if (context.getSystemService(android.app.UiModeManager::class.java)?.currentModeType == android.content.res.Configuration.UI_MODE_TYPE_CAR) return true
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        if (audioManager != null) {
            val devices = audioManager.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
            for (d in devices) {
                if (d.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) {
                    val name = d.productName?.toString().orEmpty().lowercase()
                    if (name.contains("car") || name.contains("sync") || name.contains("uconnect") ||
                        name.contains("ford") || name.contains("honda") || name.contains("toyota") ||
                        name.contains("mazda") || name.contains("bmw") || name.contains("audi")
                    ) {
                        return true
                    }
                }
            }
        }
        return false
    }

    /**
     * Android Auto (wired) is only there while the phone is plugged in. Its connection to Hive can
     * outlive the drive (Android Auto stays running after the cable comes out), and taking that for
     * "in the car" kept the lock player from going when Home was pressed at home.
     */
    private fun pluggedIn(context: Context): Boolean {
        val battery = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED)) ?: return false
        return battery.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    /**
     * Set from the session's LIVE controller list (self-healing), not a running +1/-1 tally. Android Auto
     * opens several controllers and reconnects them without always delivering a clean onDisconnected, so a
     * counter drifts upward and latches "in the car" on forever (seen in a real car-log: 20 connects, 2
     * disconnects, stuck connected for ~20 h). Reading the current controllers each time cannot drift.
     * Logs a disconnect only at the moment the last Android Auto controller actually leaves.
     */
    fun car(context: Context, androidAutoConnected: Boolean) {
        val t = carTransition(carConnected, androidAutoConnected)
        carConnected = t.connected
        if (t.becameDisconnected) { disconnectedAt = System.currentTimeMillis(); note(context, ANDROID_AUTO, "disconnect") }
    }

    /** What Hive's lock-screen player did, and the phone's lock state then, for when it doesn't stay up. */
    fun lockPlayer(context: Context, event: String) {
        val km = context.getSystemService(android.app.KeyguardManager::class.java)
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? android.hardware.display.DisplayManager
        val d0State = dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.state
        val screenLabel = if (d0State != null) LockPlayerPolicy.displayStateName(d0State)
            else if (context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true) "on" else "off"
        write(context, "lock player $event (keyguard ${if (km?.isKeyguardLocked == true) "up" else "down"}, ${if (km?.isDeviceLocked == true) "locked" else "unlocked"}, screen $screenLabel, car ${inCar(context)})")
    }

    fun note(context: Context, caller: String, event: String) {
        // Hive's own screens and the system UI connect all the time; only other apps are worth keeping.
        if (caller == context.packageName) return
        if (caller == ANDROID_AUTO && event.startsWith("connect")) {
            val last = file(context, "car-log.txt")?.takeIf { it.exists() }?.lastModified() ?: 0L
            if (!carConnected && System.currentTimeMillis() - last > NEW_DRIVE_MS) startDrive(context)
            captureCarLog(context)
        }
        write(context, "$caller $event")
    }

    private fun write(context: Context, what: String) {
        val line = "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} $what"
        Log.i(TAG, line)
        runCatching {
            val file = file(context, "car-log.txt") ?: return
            if (file.length() > MAX_BYTES) file.writeText(file.readLines().takeLast(2000).joinToString("\n", postfix = "\n"))
            file.appendText(line + "\n")
        }
    }
}
