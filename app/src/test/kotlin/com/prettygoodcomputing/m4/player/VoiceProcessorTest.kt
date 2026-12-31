package com.prettygoodcomputing.m4.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import com.google.common.collect.ImmutableList
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.testing.Covers
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The voice processor inside Media3's own processing pipeline, at 1000 Hz, where the 100 ms fade is 100 frames. */
class VoiceProcessorTest {
    private val logged = mutableListOf<String>()
    private val voice = VoiceProcessor(M4Log({ _, tag, message, _ -> logged += "$tag $message" }, true, ErrorReporter { _, _ -> }, { 0L }))
    private val pipeline = AudioProcessingPipeline(ImmutableList.of(voice))

    private fun start(format: AudioFormat = FORMAT_51) {
        pipeline.configure(format)
        pipeline.flush(StreamMetadata.DEFAULT)
    }

    private fun play(samples: ShortArray): ShortArray {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        input.asShortBuffer().put(samples)
        pipeline.queueInput(input)
        assertFalse("all input taken", input.hasRemaining())
        val output = pipeline.output
        val played = ShortArray(output.remaining() / 2) { output.short }
        assertFalse("one buffer out for one in", pipeline.output.hasRemaining())
        return played
    }

    private fun frames(count: Int, sample: Int = 10_000) = ShortArray(count * 6) { sample.toShort() }

    private fun frame(centre: Int, others: Int) = ShortArray(6) { (if (it == 2) centre else others).toShort() }

    // one frame per value in [others], the centre at 10000
    private fun fade(others: Iterable<Int>) = others.flatMap { frame(10_000, it).asIterable() }.toShortArray()

    @Test
    @Covers(417)
    fun offPassesEverySampleThroughUnchanged() {
        start()
        val samples = ShortArray(6 * 500) { (it * 7919 % 65536 - 32768).toShort() }
        assertArrayEquals(samples, play(samples))
        assertTrue("in the chain, so a switch needs no new one", voice.isActive)
    }

    @Test
    @Covers(417)
    fun onFromTheFirstBufferPlaysTheCentreInFullAndTheOtherFiveAt15Percent() {
        voice.on = true
        start()
        for ((full, lowered) in listOf(10_000 to 1_500, -10_000 to -1_500, 32_767 to 4_915, -32_768 to -4_915, 0 to 0)) {
            assertArrayEquals("$full", frame(full, lowered), play(frames(1, full)))
        }
    }

    @Test
    @Covers(417)
    fun aSwitchWhilePlayingFadesOver100msAcrossBuffers() {
        start()
        play(frames(10))
        voice.on = true
        val played = play(frames(30)) + play(frames(1)) + play(frames(119))
        assertArrayEquals(fade((1..150).map { 10_000 - 85 * minOf(it, 100) }), played)
        assertEquals("halfway", 5_750, played[49 * 6].toInt())

        voice.on = false
        assertArrayEquals(fade((1..120).map { 1_500 + 85 * minOf(it, 100) }), play(frames(120)))
    }

    @Test
    @Covers(417)
    fun aSwitchBackMidFadeGoesOnFromTheLevelItWasAt() {
        start()
        play(frames(1))
        voice.on = true
        assertArrayEquals(fade((1..40).map { 10_000 - 85 * it }), play(frames(40)))
        voice.on = false
        assertArrayEquals(fade((1..50).map { 6_600 + 85 * minOf(it, 40) }), play(frames(50)))
    }

    @Test
    @Covers(417)
    fun afterAFlushTheModeAtTheFirstBufferPlaysWithNoFade() {
        start()
        play(frames(10))
        pipeline.flush(StreamMetadata.DEFAULT)
        assertFalse("nothing to play yet", pipeline.output.hasRemaining())
        voice.on = true
        assertArrayEquals(frame(10_000, 1_500), play(frames(1)))

        pipeline.flush(StreamMetadata.DEFAULT)
        voice.on = false
        assertArrayEquals(frames(1), play(frames(1)))
    }

    @Test
    fun aResetKeepsTheMode() {
        voice.on = true
        start()
        pipeline.reset()
        assertTrue(voice.on)
        start()
        assertArrayEquals(frame(10_000, 1_500), play(frames(1)))
    }

    @Test
    fun theNextFilesFormatChangesNothingUntilItsFlush() {
        start()
        play(frames(1))
        voice.on = true
        play(frames(20))
        pipeline.configure(AudioFormat(4_000, 6, C.ENCODING_PCM_16BIT))
        assertArrayEquals(fade((21..60).map { 10_000 - 85 * it }), play(frames(40)))
        pipeline.configure(AudioFormat(1_000, 2, C.ENCODING_PCM_16BIT))
        assertArrayEquals(fade((61..90).map { 10_000 - 85 * it }), play(frames(30)))
        pipeline.flush(StreamMetadata.DEFAULT)
        assertFalse(pipeline.isOperational)
    }

    @Test
    fun theFadeLasts100msAtTheFilesOwnRate() {
        start(AudioFormat(48_000, 6, C.ENCODING_PCM_16BIT))
        play(frames(1))
        voice.on = true
        val played = play(frames(4_801))
        assertEquals(5_750, played[2_399 * 6].toInt())
        assertTrue("still fading a frame before the end", played[4_798 * 6] > 1_500)
        assertEquals(1_500, played[4_799 * 6].toInt())
        assertEquals(1_500, played[4_800 * 6].toInt())
    }

    @Test
    @Covers(417)
    fun everyOtherFormatStaysOutOfTheProcessor() {
        voice.on = true
        val others = listOf(1, 2, 8).map { AudioFormat(48_000, it, C.ENCODING_PCM_16BIT) } + AudioFormat(48_000, 6, C.ENCODING_PCM_FLOAT)
        for (format in others) {
            assertEquals("unchanged", format, pipeline.configure(format))
            pipeline.flush(StreamMetadata.DEFAULT)
            assertFalse("$format", pipeline.isOperational)
        }
    }

    @Test
    fun everyFormatIsLogged() {
        start(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        start(AudioFormat(44_100, 6, C.ENCODING_PCM_16BIT))
        assertEquals(
            listOf(
                "VoiceProcessor onConfigure() sampleRate = 48000, channels = 2, encoding = 2",
                "VoiceProcessor onConfigure() sampleRate = 44100, channels = 6, encoding = 2",
            ),
            logged,
        )
    }

    private companion object {
        val FORMAT_51 = AudioFormat(1_000, 6, C.ENCODING_PCM_16BIT)
    }
}
