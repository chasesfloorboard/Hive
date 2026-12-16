package com.local.hive.mobile.wear

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.local.hive.mobile.wear.link.PhoneReach
import com.local.hive.mobile.wearlink.WearCovers
import com.local.hive.mobile.wearlink.WearLink
import com.local.hive.mobile.wearlink.WearState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The watch's live link to Hive on the phone, over the Wearable Data Layer.
 *
 * Hive on the phone publishes a [WearState] (+ cover art) DataItem at [WearLink.STATE_PATH] whenever playback
 * changes; [state] and [artwork] mirror it. Transport taps go back as one-word messages to the phone, which
 * drives the player. When no phone (or no Hive on it) is reachable, [reachable] is false.
 */
class PhoneLink(context: Context) {
    private val app = context.applicationContext
    private val dataClient = Wearable.getDataClient(app)
    private val messageClient = Wearable.getMessageClient(app)
    private val capabilityClient = Wearable.getCapabilityClient(app)

    private val _state = MutableStateFlow(WearState.NONE)
    val state: StateFlow<WearState> = _state

    private val _artwork = MutableStateFlow<Bitmap?>(null)
    val artwork: StateFlow<Bitmap?> = _artwork

    // The NEXT song's cover, prefetched by the phone, so a skip can show the right art instantly.
    private val _nextArtwork = MutableStateFlow<Bitmap?>(null)
    val nextArtwork: StateFlow<Bitmap?> = _nextArtwork

    private val _reachable = MutableStateFlow(true) // optimistic until checks say otherwise
    val reachable: StateFlow<Boolean> = _reachable

    // "Phone out of reach" used to stick: one missed check set it, and nothing looked again until the phone
    // changed song. Now the watch keeps checking while the phone looks away, and listens for Hive's phone
    // appearing, so the message clears by itself.
    private val reach = PhoneReach()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var started = false
    private val recheck = Runnable { if (started) send(WearLink.CMD_REFRESH) }

    private fun heard() {
        reach.heard()
        handler.removeCallbacks(recheck)
        _reachable.value = true
    }

    private fun missed() {
        reach.missed()
        _reachable.value = reach.reachable
        handler.removeCallbacks(recheck)
        if (started) reach.recheckInMs()?.let { handler.postDelayed(recheck, it) }
    }

    private val capabilityListener = CapabilityClient.OnCapabilityChangedListener { info ->
        phoneNode = (info.nodes.firstOrNull { it.isNearby } ?: info.nodes.firstOrNull())?.id
        if (info.nodes.isNotEmpty()) {
            heard()
            send(WearLink.CMD_REFRESH)
        } else {
            missed()
        }
    }

    // Only reload the cover when the song actually changes, not on every play/pause or position tick.
    private var lastSongKey: String? = null
    // Which song the prefetched next cover belongs to, so it can stand in when the phone sends a new song
    // a moment before its cover.
    private var nextSongKey: String? = null

    // The phone running Hive, once found. Taps go straight to it instead of asking Play services which
    // phone has Hive before every single tap (that lookup is what made each tap wait).
    @Volatile private var phoneNode: String? = null

    private val listener = DataClient.OnDataChangedListener { events ->
        for (event in events) {
            // A full-quality cover arriving while Hive is open: shown at once if it's the current or next song's.
            val coverKey = WearCovers.keyOf(event.dataItem.uri.path)
            if (coverKey != null && event.type == DataEvent.TYPE_CHANGED) {
                val asset = runCatching { DataMapItem.fromDataItem(event.dataItem).dataMap.getAsset(WearCovers.ART_KEY) }.getOrNull()
                if (asset != null) covers.execute { fullCoverArrived(coverKey, asset) }
                continue
            }
            if (event.type == DataEvent.TYPE_CHANGED && event.dataItem.uri.path == WearLink.STATE_PATH) {
                heard()
                apply(event.dataItem)
            }
        }
        events.release()
    }

    // The fast path: the phone pushes state + art as a message, which arrives far sooner than the DataItem
    // syncs, so the song, cover and colour update near-instantly after a skip.
    // The state shows at once (main thread); covers are decoded and bulged on a background thread, and a cover
    // the watch already has (same bytes) isn't decoded again. Decoding two covers on the main thread for every
    // push made taps and scrolling lag.
    private val pushListener = MessageClient.OnMessageReceivedListener { event ->
        if (event.path == WearLink.PUSH_PATH) {
            val (pushed, cur, next) = WearLink.unpack(event.data)
            applyState(pushed)
            covers.execute {
                // The full-quality cover the phone sent ahead of time, when the watch has it; else the quick one.
                val curArt = (if (pushed.hasSong) cached(WearCovers.key(pushed.title, pushed.artist)) else null) ?: curSlot.decode(cur)
                val nextArt = pushed.upNext.firstOrNull()?.let { cached(WearCovers.key(it.title, it.artist)) } ?: nextSlot.decode(next)
                handler.post { applyCovers(pushed, curArt, nextArt) }
            }
        }
    }
    private val covers = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** The last cover decoded from a push slot, reused when the same bytes come again. */
    private inner class CoverSlot {
        private var bytes: ByteArray? = null
        private var bitmap: Bitmap? = null
        fun decode(art: ByteArray?): Bitmap? {
            if (art == null || art.isEmpty()) return null
            if (bytes?.contentEquals(art) == true) return bitmap
            return decodeArt(art).also { bytes = art; bitmap = it }
        }
    }
    // The last few cached covers read, so a play/pause doesn't read the same file again.
    private val recent = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>) = size > 4
    }
    /** A full-quality cover from the watch's cover cache (fisheye done), or null. Background thread. */
    private fun cached(key: String): Bitmap? =
        synchronized(recent) { recent[key] } ?: com.local.hive.mobile.wear.data.WearStateStore.cover(app, key)?.also { synchronized(recent) { recent[key] = it } }

    private val curSlot = CoverSlot()
    private val nextSlot = CoverSlot()

    fun start() {
        started = true
        capabilityClient.addListener(capabilityListener, WearLink.CAPABILITY_PHONE)
        dataClient.addListener(listener)
        messageClient.addListener(pushListener)
        // The covers the watch already made ready in the background (current and next, fisheye done): shown
        // the moment Hive opens, before anything is asked of the phone.
        covers.execute {
            val saved = com.local.hive.mobile.wear.data.WearStateStore.load(app)
            val cover = com.local.hive.mobile.wear.data.WearStateStore.shownCover(app)
            val next = com.local.hive.mobile.wear.data.WearStateStore.shownNext(app)
            handler.post {
                if (saved.hasSong && _artwork.value == null && cover != null) {
                    if (_state.value == WearState.NONE) _state.value = saved
                    lastSongKey = "${saved.title}\u0000${saved.artist}\u0000${saved.durationMs}"
                    _artwork.value = cover
                }
                if (next != null && _nextArtwork.value == null) {
                    _nextArtwork.value = next
                    nextSongKey = saved.upNext.firstOrNull()?.let { "${it.title}\u0000${it.artist}" }
                }
            }
        }
        // Pick up whatever the phone last published, even if it hasn't changed since the watch app opened.
        dataClient.dataItems.addOnSuccessListener { buffer ->
            try {
                for (i in 0 until buffer.count) {
                    if (buffer[i].uri.path == WearLink.STATE_PATH) apply(buffer[i])
                }
            } finally {
                buffer.release()
            }
        }
        send(WearLink.CMD_REFRESH)
    }

    private fun sameSongAs(a: WearState, b: WearState) = com.local.hive.mobile.wearlink.WearPrediction.sameSong(a, b)

    fun stop() {
        started = false
        handler.removeCallbacks(recheck)
        capabilityClient.removeListener(capabilityListener, WearLink.CAPABILITY_PHONE)
        dataClient.removeListener(listener)
        messageClient.removeListener(pushListener)
    }

    /** A fast message push's state: shown at once. */
    private fun applyState(pushed: WearState) {
        _state.value = pushed
        heard()
    }

    /** Its covers, once decoded (main thread): current art on a song change, next art cached. */
    private fun applyCovers(pushed: WearState, curArt: Bitmap?, nextArt: Bitmap?) {
        if (_state.value != pushed && !sameSongAs(_state.value, pushed)) return // a newer push took over
        val songKey = if (pushed.hasSong) "${pushed.title}\u0000${pushed.artist}\u0000${pushed.durationMs}" else null
        if (songKey != lastSongKey) {
            lastSongKey = songKey
            // The phone sends a new song at once and its cover just after: until then, show the cover the
            // watch already has for it (the prefetched next one) instead of a blank.
            val title = "${pushed.title}\u0000${pushed.artist}"
            _artwork.value = curArt ?: _nextArtwork.value?.takeIf { nextSongKey == title }
        } else if (curArt != null) {
            _artwork.value = curArt
        }
        // A push without the next cover (sent before the phone had it ready) keeps the one already here if
        // it's still for the same song.
        val upcoming = pushed.upNext.firstOrNull()?.let { "${it.title}\u0000${it.artist}" }
        if (nextArt != null || upcoming != nextSongKey) {
            _nextArtwork.value = nextArt
            nextSongKey = upcoming
        }
    }

    /** Background thread: [asset] is the full cover of [key]; if that's the song on screen or next, it replaces the quick one. */
    private fun fullCoverArrived(key: String, asset: com.google.android.gms.wearable.Asset) {
        val now = _state.value
        val isCurrent = now.hasSong && WearCovers.key(now.title, now.artist) == key
        val isNext = now.upNext.firstOrNull()?.let { WearCovers.key(it.title, it.artist) == key } == true
        if (!isCurrent && !isNext) return
        val bytes = runCatching { com.google.android.gms.tasks.Tasks.await(dataClient.getFdForAsset(asset)).inputStream.use { it.readBytes() } }.getOrNull() ?: return
        val bmp = decodeArt(bytes) ?: return
        synchronized(recent) { recent[key] = bmp }
        handler.post {
            if (isCurrent && _state.value.let { it.hasSong && WearCovers.key(it.title, it.artist) == key }) _artwork.value = bmp
            if (isNext) _nextArtwork.value = bmp
        }
    }

    /** A cover as the watch shows it: bulged to fit the round face (see CoverBulge). */
    private fun decodeArt(art: ByteArray?): Bitmap? =
        if (art != null && art.isNotEmpty()) runCatching { BitmapFactory.decodeByteArray(art, 0, art.size) }.getOrNull()?.let(com.local.hive.mobile.wear.data.CoverBulge::warp) else null

    fun toggle() = send(WearLink.CMD_TOGGLE)
    fun next() = send(WearLink.CMD_NEXT)
    fun previous() = send(WearLink.CMD_PREVIOUS)

    /** Jump to the queue item at [index] in the phone player's timeline and play it. */
    fun playAt(index: Int) = send("${WearLink.CMD_PLAY_AT}:$index")

    /** Reads a published DataItem into [state] and [artwork]. */
    private fun apply(item: DataItem) {
        val dataMap = runCatching { DataMapItem.fromDataItem(item).dataMap }.getOrNull() ?: return
        val state = WearLink.decode(dataMap.getString(WearLink.STATE_KEY))
        _state.value = state
        val songKey = if (state.hasSong) "${state.title}\u0000${state.artist}\u0000${state.durationMs}" else null
        if (songKey == lastSongKey && _artwork.value != null) return // same song, already have the cover
        lastSongKey = songKey
        val asset = if (state.hasSong) dataMap.getAsset(WearLink.ART_KEY) else null
        if (asset == null) {
            _artwork.value = null
        } else {
            dataClient.getFdForAsset(asset)
                .addOnSuccessListener { resp ->
                    _artwork.value = runCatching { resp.inputStream.use { BitmapFactory.decodeStream(it) } }.getOrNull()?.let(com.local.hive.mobile.wear.data.CoverBulge::warp)
                }
                .addOnFailureListener { _artwork.value = null }
        }
    }

    /** Sends [command] to the phone node that advertises Hive. Updates [reachable] from the attempt. */
    private fun send(command: String) {
        val known = phoneNode
        if (known != null) {
            messageClient.sendMessage(known, WearLink.CMD_PATH, command.toByteArray())
                .addOnSuccessListener { heard() }
                .addOnFailureListener { phoneNode = null; lookUpAndSend(command) }
            return
        }
        lookUpAndSend(command)
    }

    private fun lookUpAndSend(command: String) {
        capabilityClient.getCapability(WearLink.CAPABILITY_PHONE, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { capability ->
                val node = capability.nodes.firstOrNull { it.isNearby } ?: capability.nodes.firstOrNull()
                if (node == null) {
                    missed()
                } else {
                    heard()
                    phoneNode = node.id
                    messageClient.sendMessage(node.id, WearLink.CMD_PATH, command.toByteArray())
                        .addOnFailureListener { phoneNode = null; missed() }
                }
            }
            .addOnFailureListener { missed() }
    }
}
