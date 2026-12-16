package com.local.hive.mobile.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.wear.ambient.AmbientLifecycleObserver

/** Entry point for Hive on Wear OS. */
class WearMainActivity : ComponentActivity() {
    // True while the watch is dozing (always-on / ambient). Drives the stripped-back ambient screen.
    private var ambient by mutableStateOf(false)

    private val ambientObserver = AmbientLifecycleObserver(
        this,
        object : AmbientLifecycleObserver.AmbientLifecycleCallback {
            override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) {
                ambient = true
            }

            override fun onExitAmbient() {
                ambient = false
            }
        },
    )

    override fun onResume() {
        super.onResume()
        // Every time Hive comes on screen, not only when it starts fresh: tell the phone this version (it sends a
        // newer one), and install a build that arrived while Hive was closed (Android shows the prompt now).
        com.local.hive.mobile.wear.update.PhoneSentUpdate.reportVersion(this)
        Thread({ com.local.hive.mobile.wear.update.PhoneSentUpdate.installStaged(this) }, "hive-staged-update").start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep Hive on screen while dozing (always-on), so a glance shows the cover without waking the app.
        lifecycle.addObserver(ambientObserver)
        ensureNotificationPermission()
        // Keep the watch app current on its own (no adb/cable/Wi-Fi pairing): see WearUpdater.
        com.local.hive.mobile.wear.update.WearUpdater(this).checkInBackground()
        // (The phone is told this version every time Hive comes on screen: see onResume.)
        setContent { HiveWearApp(ambient = ambient) }
    }

    /** The Ongoing Activity needs POST_NOTIFICATIONS (Android 13+) to surface Hive on the watch face. */
    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
        }
    }

    private companion object {
        const val REQ_NOTIFICATIONS = 1
    }
}
