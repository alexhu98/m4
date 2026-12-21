package com.prettygoodcomputing.m4.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.container.NalUnitUtil
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DecoderReuseEvaluation.DISCARD_REASON_MAX_INPUT_SIZE_EXCEEDED
import androidx.media3.exoplayer.DecoderReuseEvaluation.DISCARD_REASON_WORKAROUND
import androidx.media3.exoplayer.DecoderReuseEvaluation.REUSE_RESULT_NO
import androidx.media3.exoplayer.DecoderReuseEvaluation.REUSE_RESULT_YES_WITHOUT_RECONFIGURATION
import androidx.media3.exoplayer.DecoderReuseEvaluation.REUSE_RESULT_YES_WITH_RECONFIGURATION
import androidx.test.core.app.ApplicationProvider
import com.prettygoodcomputing.m4.core.ErrorReporter
import com.prettygoodcomputing.m4.core.M4Log
import com.prettygoodcomputing.m4.core.playback.PlaylistEndCloser
import com.prettygoodcomputing.m4.core.store.FileItemStore
import com.prettygoodcomputing.m4.core.store.FolderSettings
import com.prettygoodcomputing.m4.store.SharedPreferencesStores
import com.prettygoodcomputing.m4.testing.Covers
import com.prettygoodcomputing.m4.testing.FakeTimers
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The decoder reuse rule on 1080p High-profile H.264 formats whose SPS bytes are built here, progressive and
 * interlaced MBAFF like the two files of P8-D27.
 */
@RunWith(RobolectricTestRunner::class)
class ScanSwitchVideoRendererTest {
    private val progressive = avc(sps(interlaced = false))
    private val interlaced = avc(sps(interlaced = true))

    @Test
    fun builtSpsBytesParseAsProgressiveAndInterlaced1080p() {
        for ((bytes, frameMbsOnly) in listOf(sps(interlaced = false) to true, sps(interlaced = true) to false)) {
            for (startCode in listOf(NalUnitUtil.NAL_START_CODE, byteArrayOf(0, 0, 1))) {
                val nal = startCode + bytes
                val parsed = NalUnitUtil.parseSpsNalUnit(nal, startCode.size, nal.size)
                assertEquals(frameMbsOnly, parsed.frameMbsOnlyFlag)
                assertEquals(1920, parsed.width)
                assertEquals(1080, parsed.height)
            }
        }
    }

    @Test
    @Covers(124)
    fun progressiveToInterlacedAndBackOpensANewDecoder() {
        for ((old, new) in listOf(progressive to interlaced, interlaced to progressive)) {
            val decided = ScanSwitchVideoRenderer.decide(media3(old, new, REUSE_RESULT_YES_WITH_RECONFIGURATION))
            assertEquals(REUSE_RESULT_NO, decided.result)
            assertEquals(DISCARD_REASON_WORKAROUND, decided.discardReasons)
            assertEquals("c2.test.avc.decoder", decided.decoderName)
            assertSame(old, decided.oldFormat)
            assertSame(new, decided.newFormat)
        }
    }

    @Test
    @Covers(124)
    fun theSwitchFoundWithA3ByteStartCodeOpensANewDecoder() {
        val old = avc(sps(interlaced = false), byteArrayOf(0, 0, 1))
        val new = avc(sps(interlaced = true), byteArrayOf(0, 0, 1))
        assertEquals(REUSE_RESULT_NO, ScanSwitchVideoRenderer.decide(media3(old, new, REUSE_RESULT_YES_WITHOUT_RECONFIGURATION)).result)
    }

    @Test
    @Covers(124)
    fun theSameScanKeepsMedia3sAnswer() {
        for (format in listOf(progressive, interlaced)) {
            val media3 = media3(format, avc(sps(interlaced = format === interlaced)), REUSE_RESULT_YES_WITH_RECONFIGURATION)
            assertSame(media3, ScanSwitchVideoRenderer.decide(media3))
        }
    }

    @Test
    @Covers(124)
    fun media3sNoKeepsItsOwnReasons() {
        val media3 = DecoderReuseEvaluation("c2.test.avc.decoder", progressive, interlaced, REUSE_RESULT_NO, DISCARD_REASON_MAX_INPUT_SIZE_EXCEEDED)
        assertSame(media3, ScanSwitchVideoRenderer.decide(media3))
    }

    @Test
    @Covers(124)
    fun otherCodecsAndUnreadableSpsKeepMedia3sAnswer() {
        val hevc = progressive.buildUpon().setSampleMimeType(MimeTypes.VIDEO_H265).build()
        val noInit = interlaced.buildUpon().setInitializationData(emptyList()).build()
        val noStartCode = interlaced.buildUpon().setInitializationData(listOf(sps(interlaced = true))).build()
        val pps = interlaced.buildUpon().setInitializationData(listOf(NalUnitUtil.NAL_START_CODE + byteArrayOf(0x68, 0xEB.toByte()))).build()
        val truncated = interlaced.buildUpon().setInitializationData(listOf(NalUnitUtil.NAL_START_CODE + byteArrayOf(0x67, 100))).build()
        for (new in listOf(hevc, noInit, noStartCode, pps, truncated)) {
            assertNull(ScanSwitchVideoRenderer.frameMbsOnly(new))
            val media3 = media3(progressive, new, REUSE_RESULT_YES_WITH_RECONFIGURATION)
            assertSame(media3, ScanSwitchVideoRenderer.decide(media3))
        }
    }

    @Test
    @Covers(124)
    fun thePlayersVideoRendererIsTheScanSwitchOne() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val stores = SharedPreferencesStores(context)
        val engine = PlayerEngine(
            context,
            FileItemStore(stores, { 1_000L }),
            FolderSettings(stores),
            resolve = { it },
            log = M4Log({ _, _, _, _ -> }, false, ErrorReporter { _, _ -> }, { 0L }),
            endCloser = PlaylistEndCloser(FakeTimers()) {},
        )
        try {
            val video = (0 until engine.player.rendererCount)
                .filter { engine.player.getRendererType(it) == C.TRACK_TYPE_VIDEO }
                .map { engine.player.getRenderer(it)::class }
            assertEquals(listOf(ScanSwitchVideoRenderer::class), video)
        } finally {
            engine.release()
        }
    }

    private fun media3(old: Format, new: Format, result: Int) =
        DecoderReuseEvaluation("c2.test.avc.decoder", old, new, result, 0)

    private fun avc(sps: ByteArray, startCode: ByteArray = NalUnitUtil.NAL_START_CODE): Format = Format.Builder()
        .setSampleMimeType(MimeTypes.VIDEO_H264)
        .setWidth(1920)
        .setHeight(1080)
        .setInitializationData(listOf(startCode + sps, startCode + byteArrayOf(0x68, 0xEB.toByte(), 0xE3.toByte(), 0xCB.toByte(), 0x22, 0xC0.toByte())))
        .build()

    private fun sps(interlaced: Boolean): ByteArray {
        val bits = BitWriter()
        bits.u(8, 0x67)
        bits.u(8, 100)
        bits.u(8, 0)
        bits.u(8, 40)
        bits.ue(0)
        bits.ue(1)
        bits.ue(0)
        bits.ue(0)
        bits.u(1, 0)
        bits.u(1, 0)
        bits.ue(0)
        bits.ue(0)
        bits.ue(0)
        bits.ue(4)
        bits.u(1, 0)
        bits.ue(119)
        bits.ue(if (interlaced) 33 else 67)
        bits.u(1, if (interlaced) 0 else 1)
        if (interlaced) bits.u(1, 1)
        bits.u(1, 1)
        bits.u(1, 1)
        bits.ue(0)
        bits.ue(0)
        bits.ue(0)
        bits.ue(if (interlaced) 2 else 4)
        bits.u(1, 0)
        bits.u(1, 1)
        return bits.escapedBytes()
    }

    private class BitWriter {
        private val bits = mutableListOf<Int>()

        fun u(count: Int, value: Int) {
            for (i in count - 1 downTo 0) bits += (value shr i) and 1
        }

        fun ue(value: Int) {
            val code = value + 1
            val length = 32 - Integer.numberOfLeadingZeros(code)
            u(length - 1, 0)
            u(length, code)
        }

        fun escapedBytes(): ByteArray {
            while (bits.size % 8 != 0) bits += 0
            val out = ByteArrayOutputStream()
            var zeros = 0
            for (start in bits.indices step 8) {
                val byte = bits.subList(start, start + 8).fold(0) { acc, bit -> (acc shl 1) or bit }
                if (zeros >= 2 && byte <= 3) {
                    out.write(3)
                    zeros = 0
                }
                out.write(byte)
                zeros = if (byte == 0) zeros + 1 else 0
            }
            return out.toByteArray()
        }
    }
}
