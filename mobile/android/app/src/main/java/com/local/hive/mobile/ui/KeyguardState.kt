package com.local.hive.mobile.ui

import android.app.KeyguardManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Whether the phone is locked right now, observed live. The lock-screen player stays up across a
 * face/fingerprint unlock (see LockPlayerActivity), so a composable showing over the lock screen must
 * know the moment the keyguard opens — not just assume it's still locked because it came up locked.
 *
 * It re-reads on every resume (covers the re-foreground after an unlock, and every API level) and, on
 * API 34+, also listens for the keyguard opening/closing while on screen so the change lands instantly.
 */
@Composable
fun rememberKeyguardLocked(): State<Boolean> {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val km = remember(context) { context.getSystemService(KeyguardManager::class.java) }
    val state = remember { mutableStateOf(km?.isKeyguardLocked ?: false) }

    DisposableEffect(lifecycleOwner, km) {
        // Re-read whenever the player comes back to the front: the unlock backgrounds and re-foregrounds
        // it, so this alone catches the lock→unlock change on any supported Android version.
        val onResume = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) state.value = km?.isKeyguardLocked ?: false
        }
        lifecycleOwner.lifecycle.addObserver(onResume)

        // API 34+: hear the keyguard open/close even without a resume cycle, so hold-to-scrub disarms the
        // instant the phone unlocks while the player is already on screen.
        val liveListener: KeyguardManager.KeyguardLockedStateListener? =
            if (android.os.Build.VERSION.SDK_INT >= 34 && km != null) {
                KeyguardManager.KeyguardLockedStateListener { locked -> state.value = locked }.also {
                    runCatching { km.addKeyguardLockedStateListener(ContextCompat.getMainExecutor(context), it) }
                }
            } else null

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(onResume)
            if (android.os.Build.VERSION.SDK_INT >= 34 && km != null && liveListener != null) {
                runCatching { km.removeKeyguardLockedStateListener(liveListener) }
            }
        }
    }
    return state
}
