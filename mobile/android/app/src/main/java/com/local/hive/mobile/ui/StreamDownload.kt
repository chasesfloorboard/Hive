package com.local.hive.mobile.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.local.hive.mobile.data.StreamTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "Download streamed songs" action for one collection (a playlist, or Favorites), shared by the
 * playlist and collection screens so the behaviour is identical and defined once.
 *
 * Call it from a screen's body; it owns the confirm and Soulseek-sign-in dialogs, which must live at
 * screen scope — a dropdown menu disposes its own contents the moment it closes, so a dialog declared
 * inside a menu item would never show. The returned lambda is what a menu item calls: it scopes the
 * download to exactly the songs handed in (never the whole library), drops the ones already on the phone,
 * and either confirms the rest or says there's nothing to fetch.
 */
@Composable
fun rememberStreamDownloader(vm: MainViewModel): (List<StreamTrack>) -> Unit {
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf<List<StreamTrack>?>(null) }
    var signIn by remember { mutableStateOf<List<StreamTrack>?>(null) }

    confirm?.let { todo ->
        ConfirmDialog(
            title = "Download ${countOf(todo.size, "song")}?",
            body = "${if (todo.size == 1) "This streamed song isn't" else "These ${todo.size} streamed songs aren't"} on this device. " +
                "Hive downloads ${if (todo.size == 1) "it" else "them"} with Soulseek and adds ${if (todo.size == 1) "it" else "them"} to your music.",
            confirm = "Download",
            onDismiss = { confirm = null },
        ) {
            confirm = null
            if (soulseekConfigured(context)) downloadStreams(context, todo, toast) else signIn = todo
        }
    }
    signIn?.let { todo ->
        SoulseekSignInDialog(onDismiss = { signIn = null }, onSignedIn = { signIn = null; downloadStreams(context, todo, toast) })
    }

    return { streams ->
        // Off the main thread: on a large library, matching every song against the files can take a moment.
        scope.launch {
            val todo = withContext(Dispatchers.Default) { vm.streamsNotOnDevice(streams) }
            if (todo.isEmpty()) toast("Every streamed song here is already on your phone") else confirm = todo
        }
    }
}
