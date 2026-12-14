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
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.coroutines.CoroutineContext

/**
 * K4's ThumbnailLoader.bind and createThumbnail over a fake frame source, a fake clock and test dispatchers that
 * share one scheduler, and K4's decode loop over a fake codec. File names are synthetic.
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
            retrieve = { _, _ -> null },
            findFace = { null },
        )
        val thumbnail = thumbnails.create("http://probe/x/clip.mp4", 180_000L, rotated = false, width = 96)!!
        assertEquals(96, thumbnail.width)
        assertEquals(72, thumbnail.height)
        assertEquals(listOf("http://probe/x/clip.mp4?resolved"), resolved)
    }

    @Test
    fun theRetrieverStandsInWhenTheDecoderGivesNoFrameAndAPortraitFrameSkipsTheFace() {
        var faceAsked = false
        val retrieved = mutableListOf<String>()
        val thumbnails = FrameThumbnails(
            context, log,
            resolve = { it },
            decode = { _, _, _ -> null },
            retrieve = { url, timeMs ->
                retrieved += "$url@$timeMs"
                Bitmap.createBitmap(288, 512, Bitmap.Config.ARGB_8888)
            },
            findFace = { faceAsked = true; null },
        )
        val thumbnail = thumbnails.create("content://probe/document/x%2Fclip.mp4", 10_000L, rotated = false, width = 96)!!
        assertEquals(listOf("content://probe/document/x%2Fclip.mp4@10000"), retrieved)
        assertEquals(96, thumbnail.width)
        assertEquals(72, thumbnail.height)
        assertEquals(false, faceAsked)

        val none = FrameThumbnails(context, log, { it }, { _, _, _ -> null }, { _, _ -> null }, { null })
        assertNull(none.create("content://probe/document/x%2Fclip.mp4", 0L, rotated = false, width = 96))
    }

    @Test
    fun aFrameThatRunsOutOfMemoryGivesNoThumbnail() {
        val thumbnails = FrameThumbnails(context, log, { it }, { _, _, _ -> throw OutOfMemoryError() }, { _, _ -> null }, { null })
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
        fun thumbnail(face: FrameThumbnails.Face?) = FrameThumbnails(context, log, { it }, frame, { _, _ -> null }, { face })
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
    @Covers(16)
    fun decodingGivesUpAfterFiveSeconds() {
        var clock = 0L
        val codec = FakeCodec(outputs = emptyList(), onCall = { clock += 10L })
        assertNull(VideoFrameDecoder.decodeUntilFrame(codec, syncTimeUs = 0L, now = { clock }))
        assertTrue(clock in 5_000L..5_020L)
        assertTrue(codec.inputDone)
    }

    @Test
    fun theFirstPictureAtOrAfterTheSyncFrameIsTakenAndTheEndOfTheStreamStops() {
        val leading = FrameCodec.Output(0, 900L, 10, false)
        val empty = FrameCodec.Output(1, 1_000L, 0, false)
        val sync = FrameCodec.Output(2, 1_000L, 10, false)
        val picked = FakeCodec(outputs = listOf(leading, empty, sync))
        assertEquals("frame@1000", VideoFrameDecoder.decodeUntilFrame(picked, syncTimeUs = 1_000L, now = { 0L }))
        assertEquals(listOf(0, 1, 2), picked.released)

        val ended = FakeCodec(outputs = listOf(leading, FrameCodec.Output(3, 950L, 0, true), sync))
        assertNull(VideoFrameDecoder.decodeUntilFrame(ended, syncTimeUs = 1_000L, now = { 0L }))
        assertEquals(listOf(0, 3), ended.released)
    }

    private class FakeCodec(outputs: List<FrameCodec.Output>, private val onCall: () -> Unit = {}) : FrameCodec<String> {
        private val queue = ArrayDeque(outputs)
        private var fed = 0
        var inputDone = false
        val released = mutableListOf<Int>()

        override fun feed(): Boolean {
            fed++
            inputDone = fed >= 3
            return inputDone
        }

        override fun nextOutput(): FrameCodec.Output? {
            onCall()
            return queue.removeFirstOrNull()
        }

        override fun frame(output: FrameCodec.Output): String = "frame@${output.timeUs}"

        override fun release(output: FrameCodec.Output) {
            released += output.index
        }
    }

    private class CountingDispatcher(private val inner: CoroutineDispatcher) : CoroutineDispatcher() {
        var dispatches = 0

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            dispatches++
            inner.dispatch(context, block)
        }
    }
}
