package com.prettygoodcomputing.m4.list

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.library.FileItem
import com.prettygoodcomputing.m4.testing.Covers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.coroutines.CoroutineContext

/**
 * K4's ThumbnailLoader.bind and createThumbnail over a fake frame source, a fake clock and test dispatchers that
 * share one scheduler, and the retriever's 5 s limit over a fake retriever. File names are synthetic.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ThumbnailLoaderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L })
    private val scheduler = TestCoroutineScheduler()
    private val local = CountingDispatcher(StandardTestDispatcher(scheduler))
    private val streaming = CountingDispatcher(StandardTestDispatcher(scheduler))
    private var now = 1_000L
    private val made = mutableListOf<String>()
    private var frames: (String) -> Bitmap? = { Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888) }
    private val loader = ThumbnailLoader(
        source = { url, timeMs, rotated, width ->
            made += "$url@$timeMs,$rotated,$width"
            frames(url)
        },
        now = { now },
        localDispatcher = local,
        streamingDispatcher = streaming,
        mainDispatcher = StandardTestDispatcher(scheduler),
        cacheBytes = 1 shl 20,
    )

    private val localItem = FileItem("content://probe/document/x%2Fclip.mp4", position = 240_000L, duration = 600_000L)
    private val streamingItem = FileItem(
        "content://probe/document/x%2Fclip.streaming", duration = 600_000L, streamingUrl = "http://probe/x/clip.mp4",
    )

    @Test
    @Covers(14)
    fun aLocalFrameIsMadeOnceOnTheLocalThreadThenComesFromTheCache() {
        val loaded = mutableListOf<Bitmap>()
        val request = loader.request(localItem, 96) { loaded += it }
        assertTrue(request != null)
        assertEquals(0, loaded.size)
        scheduler.advanceUntilIdle()
        assertEquals(listOf("${localItem.url}@240000,false,96"), made)
        assertEquals(1, loaded.size)
        assertTrue(local.dispatches > 0)
        assertEquals(0, streaming.dispatches)

        val again = mutableListOf<Bitmap>()
        assertNull(loader.request(localItem, 96) { again += it })
        assertSame(loaded.single(), again.single())
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)
    }

    @Test
    fun aStreamingFileIsMadeFromItsLinkOnTheStreamingThread() {
        val loaded = mutableListOf<Bitmap>()
        loader.request(streamingItem.copy(rotated = true), 96) { loaded += it }
        scheduler.advanceUntilIdle()
        assertEquals(listOf("http://probe/x/clip.mp4@180000,true,96"), made)
        assertEquals(1, loaded.size)
        assertEquals(0, local.dispatches)
        assertTrue(streaming.dispatches > 0)
    }

    @Test
    @Covers(16)
    fun aLocalFailureIsNeverTriedAgain() {
        frames = { null }
        val loaded = mutableListOf<Bitmap>()
        loader.request(localItem, 96) { loaded += it }
        scheduler.advanceUntilIdle()
        now += 24 * 3_600_000L
        assertNull(loader.request(localItem, 96) { loaded += it })
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)
        assertEquals(0, loaded.size)
    }

    @Test
    @Covers(16)
    fun aStreamingFailureIsTriedAgainAfterAMinute() {
        frames = { null }
        loader.request(streamingItem, 96) {}
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)

        now += 59_999L
        assertNull(loader.request(streamingItem, 96) {})
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)

        now += 1L
        frames = { Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888) }
        val loaded = mutableListOf<Bitmap>()
        loader.request(streamingItem, 96) { loaded += it }
        scheduler.advanceUntilIdle()
        assertEquals(2, made.size)
        assertEquals(1, loaded.size)
    }

    @Test
    @Covers(16)
    fun aLocalFrameThatTimesOutIsTriedAgainAfterAMinute() {
        frames = { throw TimeoutException() }
        loader.request(localItem, 96) {}
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)

        now += 59_999L
        assertNull(loader.request(localItem, 96) {})
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)

        now += 1L
        frames = { Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888) }
        val loaded = mutableListOf<Bitmap>()
        loader.request(localItem, 96) { loaded += it }
        scheduler.advanceUntilIdle()
        assertEquals(2, made.size)
        assertEquals(1, loaded.size)
    }

    @Test
    fun aFileWithoutItsDurationOrWithAnErrorMakesNothing() {
        assertNull(loader.request(localItem.copy(duration = 0L), 96) {})
        assertNull(loader.request(localItem.copy(error = true), 96) {})
        scheduler.advanceUntilIdle()
        assertEquals(0, made.size)
    }

    @Test
    fun aRequestCancelledBeforeItsTurnMakesNothing() {
        val loaded = mutableListOf<Bitmap>()
        loader.request(localItem, 96) { loaded += it }!!.cancel()
        scheduler.advanceUntilIdle()
        assertEquals(0, made.size)
        assertEquals(0, loaded.size)

        // nothing was cached or marked failed, so the next row to show it asks again
        loader.request(localItem, 96) { loaded += it }
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)
        assertEquals(1, loaded.size)
    }

    @Test
    fun aRequestCancelledWhileItsFrameIsMadeGetsNothingButTheFrameIsCached() {
        val loaded = mutableListOf<Bitmap>()
        lateinit var request: ThumbnailLoader.Request
        frames = {
            request.cancel()
            Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        }
        request = loader.request(localItem, 96) { loaded += it }!!
        scheduler.advanceUntilIdle()
        assertEquals(0, loaded.size)

        assertNull(loader.request(localItem, 96) { loaded += it })
        assertEquals(1, loaded.size)
        assertEquals(1, made.size)
    }

    @Test
    fun twoRequestsForAFrameBeingMadeBothGetItFromOneDecode() {
        val first = mutableListOf<Bitmap>()
        val second = mutableListOf<Bitmap>()
        loader.request(localItem, 96) { first += it }
        loader.request(localItem, 96) { second += it }
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)
        assertEquals(1, first.size)
        assertEquals(1, second.size)
    }

    // a row prepared off screen for the same frame (the pager's next lap of a two-folder list) and dropped again
    // leaves the row on screen its frame
    @Test
    fun aSecondRequestCancelledLeavesTheFirstItsFrame() {
        val first = mutableListOf<Bitmap>()
        val second = mutableListOf<Bitmap>()
        loader.request(localItem, 96) { first += it }
        loader.request(localItem, 96) { second += it }!!.cancel()
        scheduler.advanceUntilIdle()
        assertEquals(1, made.size)
        assertEquals(1, first.size)
        assertEquals(0, second.size)
    }

    @Test
    fun aLandscapeFrameIsCroppedFourByThreeAndScaledToTheRow() {
        val resolved = mutableListOf<String>()
        val thumbnails = FrameThumbnails(
            context, log,
            resolve = { "$it?resolved".also { url -> resolved += url } },
            decode = { _, _, _ -> Bitmap.createBitmap(512, 288, Bitmap.Config.ARGB_8888) },
            findFace = { null },
        )
        val thumbnail = thumbnails.create("http://probe/x/clip.mp4", 180_000L, rotated = false, width = 96)!!
        assertEquals(96, thumbnail.width)
        assertEquals(72, thumbnail.height)
        assertEquals(listOf("http://probe/x/clip.mp4?resolved"), resolved)
    }

    @Test
    fun aPortraitFrameSkipsTheFaceAndNoFrameGivesNoThumbnail() {
        var faceAsked = false
        val decoded = mutableListOf<String>()
        val thumbnails = FrameThumbnails(
            context, log,
            resolve = { it },
            decode = { url, timeMs, size ->
                decoded += "$url@$timeMs,$size"
                Bitmap.createBitmap(288, 512, Bitmap.Config.ARGB_8888)
            },
            findFace = { faceAsked = true; null },
        )
        val thumbnail = thumbnails.create("content://probe/document/x%2Fclip.mp4", 10_000L, rotated = false, width = 96)!!
        assertEquals(listOf("content://probe/document/x%2Fclip.mp4@10000,512"), decoded)
        assertEquals(96, thumbnail.width)
        assertEquals(72, thumbnail.height)
        assertEquals(false, faceAsked)

        val none = FrameThumbnails(context, log, { it }, { _, _, _ -> null }, { null })
        assertNull(none.create("content://probe/document/x%2Fclip.mp4", 0L, rotated = false, width = 96))
    }

    @Test
    fun aFrameThatTimesOutIsPassedOnToTheLoader() {
        val thumbnails = FrameThumbnails(context, log, { it }, { _, _, _ -> throw TimeoutException() }, { null })
        assertThrows(TimeoutException::class.java) {
            thumbnails.create("content://probe/document/x%2Fclip.mp4", 0L, rotated = false, width = 96)
        }
    }

    @Test
    fun aFrameThatRunsOutOfMemoryGivesNoThumbnail() {
        val thumbnails = FrameThumbnails(context, log, { it }, { _, _, _ -> throw OutOfMemoryError() }, { null })
        assertNull(thumbnails.create("content://probe/document/x%2Fclip.mp4", 0L, rotated = false, width = 96))
    }

    @Test
    @Covers(15)
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aFaceZoomsTheLandscapeCropIn() {
        // red left half, blue right half: the normal crop (128..384) spans both, the face's (0..128) only the red
        val frame = { _: String, _: Long, _: Int ->
            Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888).apply {
                for (x in 0 until 512) for (y in 0 until 256) setPixel(x, y, if (x < 256) Color.RED else Color.BLUE)
            }
        }
        fun thumbnail(face: FrameThumbnails.Face?) = FrameThumbnails(context, log, { it }, frame, { face })
            .create("content://probe/document/x%2Fclip.mp4", 0L, rotated = false, width = 96)!!

        val normal = thumbnail(null)
        assertEquals(96 to 72, normal.width to normal.height)
        assertEquals(Color.RED, normal.getPixel(2, 36))
        assertEquals(Color.BLUE, normal.getPixel(93, 36))

        val zoomed = thumbnail(FrameThumbnails.Face(60.0f, 90.0f, 20.0f))
        assertEquals(96 to 72, zoomed.width to zoomed.height)
        assertEquals(Color.RED, zoomed.getPixel(2, 36))
        assertEquals(Color.RED, zoomed.getPixel(93, 36))
    }

    @Test
    fun theFrameComesFromTheRetrieverOnItsOwnThreadAtTheFileTimeAndSize() {
        val asked = mutableListOf<String>()
        var thread: Thread? = null
        val frame = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        val decoder = VideoFrameDecoder(context, log, retrieve = { url, timeMs, size ->
            thread = Thread.currentThread()
            asked += "$url@$timeMs,$size"
            frame
        })
        assertSame(frame, decoder.decodeFrame("content://probe/document/x%2Fclip.mp4", 180_000L, 512))
        assertEquals(listOf("content://probe/document/x%2Fclip.mp4@180000,512"), asked)
        assertNotSame(Thread.currentThread(), thread)
    }

    @Test
    @Covers(16)
    fun decodingGivesUpAfterFiveSeconds() {
        val stuck = CountDownLatch(1)
        var limit = 0L
        var waited: Future<Bitmap?>? = null
        val decoder = VideoFrameDecoder(
            context, log,
            retrieve = { _, _, _ ->
                stuck.await(5, TimeUnit.SECONDS)
                Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
            },
            await = { future, timeoutMs ->
                waited = future
                limit = timeoutMs
                throw TimeoutException()
            },
        )
        assertThrows(TimeoutException::class.java) { decoder.decodeFrame("content://probe/document/x%2Fclip.mp4", 0L, 512) }
        assertEquals(5_000L, limit)
        assertTrue(waited!!.isCancelled)
        stuck.countDown()
    }

    @Test
    fun aStuckRetrieverKeepsItsThreadAndTheNextFileGetsAnother() {
        val stuck = CountDownLatch(1)
        val frame = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        var first = true
        val decoder = VideoFrameDecoder(
            context, log,
            retrieve = { url, _, _ ->
                if (url.endsWith("stuck.mp4")) {
                    stuck.await(5, TimeUnit.SECONDS)
                }
                frame
            },
            await = { future, _ ->
                when (first) {
                    true -> {
                        first = false
                        throw TimeoutException()
                    }
                    false -> future.get(5, TimeUnit.SECONDS)
                }
            },
        )
        assertThrows(TimeoutException::class.java) { decoder.decodeFrame("content://probe/document/x%2Fstuck.mp4", 0L, 512) }
        assertSame(frame, decoder.decodeFrame("content://probe/document/x%2Fclip.mp4", 0L, 512))
        stuck.countDown()
    }

    @Test
    fun atMostTwoRetrieversOfAKindRunAndAFileWaitingForOneNeverReachesTheRetrieverAfterItsFiveSeconds() {
        val stuck = CountDownLatch(1)
        val running = Semaphore(0)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val frame = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        var calls = 0
        val decoder = VideoFrameDecoder(
            context, log,
            retrieve = { url, _, _ ->
                asked += url
                running.release()
                if (url.contains("stuck")) {
                    stuck.await(5, TimeUnit.SECONDS)
                }
                frame
            },
            await = { future, _ ->
                calls++
                when {
                    calls <= 2 -> {
                        assertTrue(running.tryAcquire(5, TimeUnit.SECONDS))
                        throw TimeoutException()
                    }
                    calls == 3 -> {
                        assertFalse(running.tryAcquire(200, TimeUnit.MILLISECONDS))
                        throw TimeoutException()
                    }
                    calls == 4 -> future.get(1, TimeUnit.SECONDS)
                    else -> future.get(5, TimeUnit.SECONDS)
                }
            },
        )
        try {
            for (i in 0 until 2) {
                assertThrows(TimeoutException::class.java) {
                    decoder.decodeFrame("content://probe/document/x%2Fstuck$i.mp4", 0L, 512)
                }
            }
            assertThrows(TimeoutException::class.java) {
                decoder.decodeFrame("content://probe/document/x%2Fwaiting.mp4", 0L, 512)
            }
            assertSame(frame, decoder.decodeFrame("http://probe/x/clip.mp4", 0L, 512))
        } finally {
            stuck.countDown()
        }
        assertSame(frame, decoder.decodeFrame("content://probe/document/x%2Fclip.mp4", 0L, 512))
        assertEquals(
            (0 until 2).map { "content://probe/document/x%2Fstuck$it.mp4" } +
                listOf("http://probe/x/clip.mp4", "content://probe/document/x%2Fclip.mp4"),
            asked,
        )
    }

    @Test
    fun aFrameThatComesAfterItsTimeOutGoesToTheFileNextRequestOnce() {
        val stuck = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val running = Semaphore(0)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val url = "content://probe/document/x%2Fslow.mp4"
        var calls = 0
        val pool = object : ThreadPoolExecutor(2, 2, 60L, TimeUnit.SECONDS, LinkedBlockingQueue<Runnable>()) {
            override fun afterExecute(r: Runnable?, t: Throwable?) {
                ended.countDown()
            }
        }
        val decoder = VideoFrameDecoder(
            context, log,
            retrieve = { retrieved, _, _ ->
                asked += retrieved
                running.release()
                stuck.await(5, TimeUnit.SECONDS)
                Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
            },
            localExecutor = pool,
            await = { future, _ ->
                calls++
                when (calls) {
                    1 -> {
                        assertTrue(running.tryAcquire(5, TimeUnit.SECONDS))
                        throw TimeoutException()
                    }
                    else -> future.get(5, TimeUnit.SECONDS)
                }
            },
        )
        try {
            assertThrows(TimeoutException::class.java) { decoder.decodeFrame(url, 0L, 512) }
            stuck.countDown()
            assertTrue(ended.await(5, TimeUnit.SECONDS))
            val late = decoder.decodeFrame(url, 0L, 512)
            assertEquals(64 to 48, late!!.width to late.height)
            assertEquals(listOf(url), asked)
            assertEquals(1, calls)

            val again = decoder.decodeFrame(url, 0L, 512)
            assertNotSame(late, again)
            assertEquals(listOf(url, url), asked)
        } finally {
            stuck.countDown()
            pool.shutdown()
        }
    }

    @Test
    fun theLateFramesOfManySlowFilesAreAllKeptForTheirNextRequests() {
        val stuck = CountDownLatch(1)
        val ended = CountDownLatch(6)
        val running = Semaphore(0)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val urls = (0 until 6).map { "content://probe/document/x%2Fslow$it.mp4" }
        var calls = 0
        val pool = object : ThreadPoolExecutor(6, 6, 60L, TimeUnit.SECONDS, LinkedBlockingQueue<Runnable>()) {
            override fun afterExecute(r: Runnable?, t: Throwable?) {
                ended.countDown()
            }
        }
        val decoder = VideoFrameDecoder(
            context, log,
            retrieve = { retrieved, _, _ ->
                asked += retrieved
                running.release()
                stuck.await(5, TimeUnit.SECONDS)
                Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
            },
            localExecutor = pool,
            await = { future, _ ->
                calls++
                when {
                    calls <= urls.size -> {
                        assertTrue(running.tryAcquire(5, TimeUnit.SECONDS))
                        throw TimeoutException()
                    }
                    else -> future.get(5, TimeUnit.SECONDS)
                }
            },
            lateBytes = 1 shl 20,
        )
        try {
            urls.forEach { url -> assertThrows(TimeoutException::class.java) { decoder.decodeFrame(url, 0L, 512) } }
            stuck.countDown()
            assertTrue(ended.await(5, TimeUnit.SECONDS))
            urls.forEach { url -> assertEquals(64 to 48, decoder.decodeFrame(url, 0L, 512)!!.let { it.width to it.height }) }
            assertEquals(urls, asked)
            assertEquals(urls.size, calls)
        } finally {
            stuck.countDown()
            pool.shutdown()
        }
    }

    @Test
    fun aFileStillBeingRetrievedTimesOutAtOnceAndIsRetrievedAgainOnceItsRetrieverEnds() {
        val stuck = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val running = Semaphore(0)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val frame = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        val url = "content://probe/document/x%2Fstuck.mp4"
        var calls = 0
        val pool = object : ThreadPoolExecutor(2, 2, 60L, TimeUnit.SECONDS, LinkedBlockingQueue<Runnable>()) {
            override fun afterExecute(r: Runnable?, t: Throwable?) {
                ended.countDown()
            }
        }
        val decoder = VideoFrameDecoder(
            context, log,
            retrieve = { retrieved, _, _ ->
                asked += retrieved
                running.release()
                stuck.await(5, TimeUnit.SECONDS)
                frame
            },
            localExecutor = pool,
            await = { future, _ ->
                calls++
                when (calls) {
                    1 -> {
                        assertTrue(running.tryAcquire(5, TimeUnit.SECONDS))
                        throw TimeoutException()
                    }
                    else -> future.get(5, TimeUnit.SECONDS)
                }
            },
        )
        try {
            assertThrows(TimeoutException::class.java) { decoder.decodeFrame(url, 0L, 512) }
            assertThrows(TimeoutException::class.java) { decoder.decodeFrame(url, 10_000L, 512) }
            assertEquals(1, calls)
            assertEquals(listOf(url), asked)
            stuck.countDown()
            assertTrue(ended.await(5, TimeUnit.SECONDS))
            assertSame(frame, decoder.decodeFrame(url, 10_000L, 512))
            assertEquals(listOf(url, url), asked)
        } finally {
            stuck.countDown()
            pool.shutdown()
        }
    }

    @Test
    fun aFrameThatComesJustAsItsTimeOutRunsOutGoesToThatRequestOnly() {
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val frame = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        val url = "content://probe/document/x%2Fclip.mp4"
        val decoder = VideoFrameDecoder(
            context, log,
            retrieve = { retrieved, _, _ ->
                asked += retrieved
                frame
            },
            await = { future, _ ->
                future.get(5, TimeUnit.SECONDS)
                throw TimeoutException()
            },
        )
        assertSame(frame, decoder.decodeFrame(url, 0L, 512))
        assertSame(frame, decoder.decodeFrame(url, 0L, 512))
        assertEquals(listOf(url, url), asked)
    }

    @Test
    fun aRetrieverThatThrowsGivesNoFrame() {
        val decoder = VideoFrameDecoder(context, log, retrieve = { _, _, _ -> throw IllegalStateException("probe") })
        assertNull(decoder.decodeFrame("content://probe/document/x%2Fclip.mp4", 0L, 512))
    }

    private class CountingDispatcher(private val inner: CoroutineDispatcher) : CoroutineDispatcher() {
        var dispatches = 0

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatches++
            inner.dispatch(context, block)
        }
    }
}
