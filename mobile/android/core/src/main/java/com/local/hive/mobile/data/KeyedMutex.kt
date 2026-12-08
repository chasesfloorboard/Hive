package com.local.hive.mobile.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * One [Mutex] per key: work under the same key runs one-at-a-time, while different keys run freely.
 *
 * [TagWriter] uses it keyed by a song's id so two writers (a user's tag edit and a background Love/rating
 * pass — both reach [TagWriter.write]) can never be inside the same file's edit at once. They share fixed
 * working-copy paths, so without this a collision could clobber one another's temp/backup files; with it the
 * second writer waits for the first to finish and the original is only ever replaced by one verified copy.
 */
class KeyedMutex<K : Any> {
    private val locks = ConcurrentHashMap<K, Mutex>()

    suspend fun <T> withLock(key: K, action: suspend () -> T): T =
        locks.computeIfAbsent(key) { Mutex() }.withLock { action() }
}
