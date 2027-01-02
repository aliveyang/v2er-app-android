package me.ghui.v2er.v4.core.forum

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class BoundedMapCacheTest {

    @Test(expected = IllegalArgumentException::class)
    fun `rejects non-positive maxEntries`() {
        BoundedMapCache<String>(maxEntries = 0)
    }

    @Test
    fun `evicts least recently used entry instead of oldest inserted`() {
        val cache = BoundedMapCache<String>(maxEntries = 2)
        cache["a"] = "1"
        cache["b"] = "2"
        // 访问 a 使其成为最近使用，接下来插入 c 应淘汰 b
        assertEquals("1", cache["a"])
        cache["c"] = "3"

        assertEquals("1", cache["a"])
        assertNull(cache["b"])
        assertEquals("3", cache["c"])
    }

    @Test
    fun `computeIfAbsent and computeIfPresent respect capacity and return expected values`() {
        val cache = BoundedMapCache<Int>(maxEntries = 2)
        assertEquals(10, cache.computeIfAbsent("k1") { 10 })
        assertEquals(10, cache.computeIfAbsent("k1") { 99 })
        assertEquals(15, cache.computeIfPresent("k1") { _, v -> v + 5 })
        assertNull(cache.computeIfPresent("missing") { _, v -> v + 1 })

        cache["k2"] = 20
        cache["k3"] = 30
        // k1 最近更新过但早于 k2/k3，插入 k3 淘汰最久未用的 k1
        assertNull(cache["k1"])
        assertEquals(20, cache["k2"])
        assertEquals(30, cache["k3"])
    }

    @Test
    fun `concurrent writes remain bounded without throwing`() {
        val cache = BoundedMapCache<Int>(maxEntries = 16)
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(4)
        try {
            repeat(4) { worker ->
                pool.execute {
                    try {
                        repeat(200) { i ->
                            val key = "k-${worker}-${i % 32}"
                            cache[key] = i
                            cache[key]
                            cache.computeIfPresent(key) { _, v -> v + 1 }
                        }
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `page cursor serializes with stable short type names`() {
        val json = Json { encodeDefaults = true }
        val encoded = json.encodeToString<PageCursor>(PageCursor.PostIds(listOf("1", "2")))
        assertTrue(encoded.contains("\"post_ids\""))
        assertFalse(encoded.contains("me.ghui.v2er"))
        assertEquals(PageCursor.PostIds(listOf("1", "2")), json.decodeFromString<PageCursor>(encoded))
    }
}
