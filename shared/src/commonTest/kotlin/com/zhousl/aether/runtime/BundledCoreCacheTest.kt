package com.zhousl.aether.runtime

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class BundledCoreCacheTest {
    @Test fun concurrentStartsReadOnlyOneCopyOfThePackagedCode() = runTest {
        val cache = BundledCoreCache()
        var loads = 0
        val bundles = List(32) {
            async {
                cache.get {
                    loads++
                    delay(5)
                    FreeHandEngine.Core("launch", "base", byteArrayOf(10))
                }
            }
        }.awaitAll()
        assertEquals(1, loads)
        assertTrue(bundles.all { it === bundles.first() })
    }

    @Test fun transientFailureDoesNotPoisonTheNextTurn() = runTest {
        val cache = BundledCoreCache()
        assertFailsWith<IllegalStateException> { cache.get { error("missing") } }
        val actual = cache.get { FreeHandEngine.Core("ok", "base", byteArrayOf()) }
        assertEquals("ok", actual.launch)
    }
}
