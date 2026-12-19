package com.local.hive.mobile.playback

import android.app.PendingIntent
import android.content.Context
import com.local.hive.mobile.data.LibraryDao
import com.local.hive.mobile.data.PlayRecorder
import com.local.hive.mobile.data.RemoteMediaSource
import com.local.hive.mobile.data.StreamLoveState
import com.local.hive.mobile.data.SyncBridge
import com.local.hive.mobile.data.LinkStore
import com.local.hive.mobile.data.PodcastStorePort
import com.local.hive.mobile.data.ScrobblerPort
import com.local.hive.mobile.data.YouTubeMusicPort
import kotlinx.coroutines.flow.StateFlow

/**
 * Everything the playback service needs from the rest of the app, as one narrow contract the
 * composition root (HiveApp) implements. The service casts applicationContext to this instead of
 * reaching into HiveApp, so :playback depends only on :core — never on :streaming or :sync.
 * The paired-PC pieces come in through the :core contracts (RemoteMediaSource / SyncBridge /
 * StreamLoveState), which :sync's classes implement.
 */
interface PlaybackHost {
    val youTubeMusic: YouTubeMusicPort
    val scrobbler: ScrobblerPort
    val podcastStore: PodcastStorePort
    val equaliser: EqualiserStore
    val linkStore: LinkStore
    val dao: LibraryDao
    val playRecorder: PlayRecorder
    val stopsAtSongEnd: Boolean
    val remoteMedia: RemoteMediaSource
    val sync: SyncBridge
    val streamLoves: StreamLoveState
    /** The live theme accent as an ARGB int, for the home-screen widget. */
    val accentArgb: StateFlow<Int>
}

/**
 * The app-level UI the playback service touches (the launcher Activity and the lock-screen player),
 * behind a contract so :playback need not see MainActivity / LockPlayerActivity, which stay in :app.
 */
interface PlaybackUiBridge {
    /** A PendingIntent that opens the app on the now-playing screen (the media session's activity). */
    fun sessionActivityIntent(context: Context): PendingIntent
    /** Whether the app's own UI was the foreground app just before the screen locked. */
    fun wasRecentlyForeground(): Boolean
    /**
     * Show Hive's lock-screen player if it's enabled and wanted. [bypassShowCooldown] is set for an
     * authoritative broadcast wake (ACTION_SCREEN_ON / ACTION_DREAMING_STOPPED), which carries the launch
     * grant the card needs on Android 14+: it must raise the card even when a non-broadcast DisplayListener
     * wake moments earlier already set the show cooldown with a launch the OS silently dropped.
     */
    fun showLockPlayerIfWanted(context: Context, hiveForeground: Boolean, bypassShowCooldown: Boolean = false)
    /**
     * Hold (or release) the tiny invisible SYSTEM_ALERT_WINDOW overlay that keeps Hive's background
     * launch of the lock card allowed on Android 14+ (BAL_ALLOW_SAW_PERMISSION instead of BAL_BLOCK).
     * Held only while the card is [wanted] AND the phone is locked; released on unlock. The app-side
     * implementation additionally requires the card to be enabled and the draw-over-apps permission granted.
     */
    fun holdLockPlayerLaunchOverlay(wanted: Boolean)
    /**
     * The screen went off or came on while locked. [realDisplayOff] is true only for a genuine
     * Display-0 power-off (STATE_ON -> off, seen via the DisplayListener), NOT the spurious
     * ACTION_SCREEN_OFF / "dreaming" broadcasts that fire while Display 0 stays on (e.g. the AOD flap a
     * secure camera triggers over the lock screen). A real power-off is the only signal that clears the
     * "yielded to a foreground app" state so the player can come back on the next wake.
     */
    fun lockScreenChanged(realDisplayOff: Boolean = false)
    /** An alarm started ringing or firing: immediately step the lock-screen player aside. */
    fun dismissLockPlayerForAlarm()
}
