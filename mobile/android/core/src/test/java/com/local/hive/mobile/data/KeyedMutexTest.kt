package com.local.hive.mobile.data

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class KeyedMutexTest {
    @Test fun sameKeyRunsOneAtATime() = runTest {
        val km = KeyedMutex<Long>()
        var active = 0
        var maxActive = 0
        val jobs = (1..5).map {
            async {
                km.withLock(42L) {
                    active++
                    maxActive = maxOf(maxActive, active)
                    delay(10)
                    active--
                }
            }
        }
        jobs.forEach { it.await() }
        assertEquals("only one writer for a key may be inside at once", 1, maxActive)
        assertEquals(0, active)
    }

    @Test fun differentKeysRunConcurrently() = runTest {
        val km = KeyedMutex<Long>()
        var active = 0
        var maxActive = 0
        val jobs = (1..5).map { key ->
            async {
                km.withLock(key.toLong()) {
                    active++
                    maxActive = maxOf(maxActive, active)
                    delay(10)
                    active--
                }
            }
        }
        jobs.forEach { it.await() }
        assertEquals("different keys don't block each other", 5, maxActive)
        assertEquals(0, active)
    }

    @Test fun returnsTheActionsResult() = runTest {
        val km = KeyedMutex<String>()
        assertEquals(7, km.withLock("k") { 3 + 4 })
    }
}
