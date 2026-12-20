package uz.tingeai.argon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uz.tingeai.argon.ui.components.AvatarCacheStore
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class Milestone4LifecycleAndCacheStressTest {

    private data class PixelBuffer(val id: String, val width: Int, val height: Int) {
        val byteCount: Int get() = width * height * 4
    }

    private fun newProductionSizedStore(): AvatarCacheStore<PixelBuffer> =
        AvatarCacheStore(
            maxCroppedBudget = 1024 * 16,
            maxFullBudget = 1024 * 12,
            sizeOf = { buf -> (buf.byteCount / 1024).coerceAtLeast(1) }
        )

    @Test
    fun avatarCacheStoreRespects16MibBudgetAndEvictsLruEntries() {
        val store = newProductionSizedStore()

        for (i in 1..100) {
            val loaded = store.getOrLoad(
                cacheKey = "avatar_$i",
                assetPath = "sheet_small.png",
                loadFull = { PixelBuffer("sheet_small", 256, 256) },
                crop = { PixelBuffer("avatar_$i", 100, 100) }
            )
            assertNotNull(loaded)
        }
        for (i in 1..100) {
            assertNotNull(
                "avatar_$i must remain cached within 16 MiB budget",
                store.getCached("avatar_$i", "sheet_small.png")
            )
        }

        for (i in 1..20) {
            val large = store.getOrLoad(
                cacheKey = "large_$i",
                assetPath = "large_sheet_$i.png",
                loadFull = { PixelBuffer("full_$i", 512, 512) },
                crop = { it }
            )
            assertNotNull(large)
        }

        assertNull(
            "large_1 should be evicted once 20 MiB exceeds 16 MiB budget",
            store.getCached("large_1", "large_sheet_1.png")
        )
        assertNull(
            "large_2 should be evicted once 20 MiB exceeds 16 MiB budget",
            store.getCached("large_2", "large_sheet_2.png")
        )
        assertNotNull(
            "large_20 (MRU) must remain cached",
            store.getCached("large_20", "large_sheet_20.png")
        )
        assertNotNull(
            "large_19 must remain cached",
            store.getCached("large_19", "large_sheet_19.png")
        )

        val remainingLarge = (1..20).count { i ->
            store.getCached("large_$i", "large_sheet_$i.png") != null
        }
        assertTrue(
            "At most 16 x 1 MiB entries may stay cached inside 16 MiB budget, found $remainingLarge",
            remainingLarge in 1..16
        )
    }

    @Test
    fun avatarCacheStoreEvictsSingleOversizedEntryAndPreservesTinyEntries() {
        val store = newProductionSizedStore()

        val tiny = store.getOrLoad(
            cacheKey = "tiny",
            assetPath = "tiny.png",
            loadFull = { PixelBuffer("tiny", 1, 1) },
            crop = { it }
        )
        assertNotNull(tiny)
        assertNotNull("Tiny 1x1 item must remain cached", store.getCached("tiny", "tiny.png"))

        val giant = store.getOrLoad(
            cacheKey = "giant",
            assetPath = "giant.png",
            loadFull = { PixelBuffer("giant", 2500, 2500) },
            crop = { it }
        )
        assertNotNull("Caller still receives the decoded oversized buffer", giant)
        assertNull(
            "Oversized buffer (> 16 MiB) must not stay resident in cropped cache",
            store.getCached("giant", "giant.png")
        )
    }

    @Test
    fun avatarCacheStoreRespectsLruAccessOrderOnTouch() {
        val store = AvatarCacheStore<String>(
            maxCroppedBudget = 30,
            maxFullBudget = 100,
            sizeOf = { 10 }
        )

        store.getOrLoad("k1", "sheet.png", loadFull = { "SHEET" }, crop = { "v1" })
        store.getOrLoad("k2", "sheet.png", loadFull = { "SHEET" }, crop = { "v2" })
        store.getOrLoad("k3", "sheet.png", loadFull = { "SHEET" }, crop = { "v3" })

        assertEquals("v1", store.getCached("k1", "sheet.png"))

        store.getOrLoad("k4", "sheet.png", loadFull = { "SHEET" }, crop = { "v4" })

        assertNull("k2 (LRU) must be evicted", store.getCached("k2", "sheet.png"))
        assertEquals("v1", store.getCached("k1", "sheet.png"))
        assertEquals("v3", store.getCached("k3", "sheet.png"))
        assertEquals("v4", store.getCached("k4", "sheet.png"))
    }

    @Test
    fun avatarCacheStoreNegativeCachesMissingAssetsAndResetsOnClear() {
        val store = newProductionSizedStore()
        val ioAttempts = AtomicInteger(0)

        repeat(5) {
            val result = store.getOrLoad(
                cacheKey = "missing.png:0:0:1:1",
                assetPath = "missing.png",
                loadFull = {
                    ioAttempts.incrementAndGet()
                    throw FileNotFoundException("missing.png")
                },
                crop = { it }
            )
            assertNull(result)
        }
        assertTrue(store.isMissingCached("missing.png"))
        assertEquals("Missing asset loader must run only once", 1, ioAttempts.get())

        val nullAttempts = AtomicInteger(0)
        repeat(3) {
            assertNull(
                store.getOrLoad(
                    cacheKey = "corrupt.png:0:0:1:1",
                    assetPath = "corrupt.png",
                    loadFull = {
                        nullAttempts.incrementAndGet()
                        null
                    },
                    crop = { it }
                )
            )
        }
        assertTrue(store.isMissingCached("corrupt.png"))
        assertEquals(1, nullAttempts.get())

        val cropNull = store.getOrLoad(
            cacheKey = "valid.png:badcrop",
            assetPath = "valid.png",
            loadFull = { PixelBuffer("valid", 64, 64) },
            crop = { null }
        )
        assertNull(cropNull)
        assertFalse("Crop failure must not mark valid asset as missing", store.isMissingCached("valid.png"))

        store.clear()
        assertFalse(store.isMissingCached("missing.png"))
        assertFalse(store.isMissingCached("corrupt.png"))
        val recovered = store.getOrLoad(
            cacheKey = "missing.png:0:0:1:1",
            assetPath = "missing.png",
            loadFull = { PixelBuffer("recovered", 32, 32) },
            crop = { it }
        )
        assertNotNull("Asset must load cleanly after clear()", recovered)
    }

    @Test
    fun avatarCacheStoreIsThreadSafeUnderConcurrentMultiThreadedAccess() {
        val store = newProductionSizedStore()
        val threadCount = 10
        val opsPerThread = 120
        val startGate = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)

        val threads = (1..threadCount).map { threadId ->
            Thread {
                try {
                    startGate.await(5, TimeUnit.SECONDS)
                    for (i in 0 until opsPerThread) {
                        val key = "item_${threadId}_$i"
                        val sheet = "sheet_${i % 4}.png"
                        val loaded = store.getOrLoad(
                            cacheKey = key,
                            assetPath = sheet,
                            loadFull = { PixelBuffer(sheet, 128, 128) },
                            crop = { PixelBuffer(key, 32, 32) }
                        )
                        assertNotNull("getOrLoad must return non-null buffer for $key", loaded)
                        assertEquals(key, loaded!!.id)
                        store.getCached(key, sheet)

                        if (i % 25 == 0) {
                            assertNull(
                                store.getOrLoad(
                                    cacheKey = "absent_${i % 3}:0",
                                    assetPath = "absent_${i % 3}.png",
                                    loadFull = { null },
                                    crop = { it }
                                )
                            )
                            assertTrue(store.isMissingCached("absent_${i % 3}.png"))
                        }
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                }
            }
        }

        threads.forEach { it.start() }
        startGate.countDown()
        threads.forEach { it.join(15_000) }

        val thrown = failure.get()
        if (thrown != null) {
            throw AssertionError("Concurrent AvatarCacheStore access failed", thrown)
        }

        assertNotNull(store.getCached("item_1_${opsPerThread - 1}", "sheet_${(opsPerThread - 1) % 4}.png"))
        assertTrue(store.isMissingCached("absent_0.png"))
    }
}
