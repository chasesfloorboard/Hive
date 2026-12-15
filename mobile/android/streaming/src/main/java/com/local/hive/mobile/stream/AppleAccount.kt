package com.local.hive.mobile.stream

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Apple Music catalogue-link helpers. Hive no longer signs in to a personal Apple Music library (that
 * unofficial web-player sign-in was removed); what remains are the static helpers the open catalogue uses:
 * mapping a library link to Apple's web player, and reading the web player's public API key from its script.
 */
object AppleAccount {
    const val SONGS_ID = "songs"

    fun libraryUrl(id: String) = "apple-library:$id"
    fun libraryId(url: String) = url.takeIf { it.startsWith("apple-library:") }?.removePrefix("apple-library:")?.ifBlank { null }
    fun isLibrary(url: String) = libraryId(url) != null

    /** Where a library link opens on Apple's web player (any other link as it is). */
    fun webUrl(url: String) = when (val id = libraryId(url)) {
        null -> url
        SONGS_ID -> "https://music.apple.com/library/songs"
        else -> "https://music.apple.com/library/playlist/$id"
    }

    /** The web player's key in its script: the JWT whose issuer is "AMPWebPlay", with its expiry (seconds). */
    fun findWebPlayerKey(script: String): Pair<String, Long>? =
        Regex("""eyJ[A-Za-z0-9_-]+\.([A-Za-z0-9_-]+)\.[A-Za-z0-9_-]+""").findAll(script).firstNotNullOfOrNull { m ->
            val claims = runCatching { Json.parseToJsonElement(String(java.util.Base64.getUrlDecoder().decode(m.groupValues[1]))) as JsonObject }.getOrNull()
            if (claims?.str("iss") == "AMPWebPlay") m.value to claims.long("exp") else null
        }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(key: String): Long = (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0
}
