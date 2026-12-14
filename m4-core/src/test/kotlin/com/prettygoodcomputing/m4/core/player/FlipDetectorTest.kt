package com.prettygoodcomputing.m4.core.player

import com.prettygoodcomputing.m4.testing.Covers
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * K4's FlipDetector on scripted accelerometer readings, 200 ms apart as SENSOR_DELAY_NORMAL's: each is made from its
 * angle off flat face down (0 face down, 90 on an edge, 180 face up) at gravity's strength unless a case says otherwise.
 */
class FlipDetectorTest {
    private val told = mutableListOf<String>()
    private var now = 5_000_000_000L
    private val detector = FlipDetector(
        object : FlipListener {
            override fun onFaceDown() {
                told += DOWN
            }

            override fun onFaceUp() {
                told += UP
            }

            override fun onFaceEdge() {
                told += EDGE
            }

            override fun onFaceEdgeUnconfirmed() {
                told += EDGE_AGAIN
            }

            override fun onNotFaceDown() {
                told += NOT_DOWN
            }

            override fun onNotFaceUp() {
                told += NOT_UP
            }
        },
        now,
    )

    private fun read(angle: Double, times: Int = 1, strength: Float = FlipDetector.GRAVITY_EARTH, gap: Long = STEP) {
        val radians = Math.toRadians(angle)
        repeat(times) {
            now += gap
            detector.onReading(0f, (strength * sin(radians)).toFloat(), (-strength * cos(radians)).toFloat(), now)
        }
    }

    private fun flips() = told.filter { it == DOWN || it == UP }

    private fun takeTold(): List<String> = told.toList().also { told.clear() }

    @Test
    @Covers(282)
    fun faceDownWithin23DegreesOfFlatForFiveReadingsInARowIsAFlip() {
        read(FACE_DOWN, times = 4)
        assertEquals(emptyList<String>(), told)
        read(FACE_DOWN)
        assertEquals(listOf(DOWN), flips())
    }

    @Test
    @Covers(282)
    fun faceUpWithin23DegreesOfFlatForFiveReadingsInARowIsAFlip() {
        read(FACE_UP, times = 4)
        assertEquals(emptyList<String>(), told)
        read(FACE_UP)
        assertEquals(listOf(UP), flips())
    }

    @Test
    @Covers(282)
    fun beyond23DegreesIsNoFlipAndBreaksTheRun() {
        read(25.0, times = 10)
        read(155.0, times = 10)
        assertEquals(emptyList<String>(), flips())

        read(FACE_DOWN, times = 4)
        read(30.0)
        read(FACE_DOWN, times = 4)
        assertEquals("a reading past 23° starts the count again", emptyList<String>(), flips())
        read(FACE_DOWN)
        assertEquals(listOf(DOWN), flips())
    }

    @Test
    @Covers(282)
    fun aFlipIsToldOnceUntilThePhoneIsSeenAwayFromThatSideForFiveReadings() {
        read(FACE_DOWN, times = 5)
        read(FACE_DOWN, times = 20)
        assertEquals("lying on, it isn't told again", listOf(DOWN), flips())

        read(45.0, times = 10)
        read(FACE_DOWN, times = 5)
        assertEquals("tilted less than 60°, it isn't away", listOf(DOWN), flips())

        read(70.0, times = 4)
        read(FACE_DOWN, times = 5)
        assertEquals("4 readings away aren't enough", listOf(DOWN), flips())

        read(70.0, times = 5)
        read(FACE_DOWN, times = 5)
        assertEquals(listOf(DOWN, DOWN), flips())
    }

    @Test
    @Covers(282)
    fun turnedStraightFromFaceDownToFaceUpEachSideIsAFlip() {
        read(FACE_DOWN, times = 5)
        read(FACE_UP, times = 5)
        read(FACE_DOWN, times = 5)
        assertEquals(listOf(DOWN, UP, DOWN), flips())
    }

    @Test
    @Covers(282)
    fun awayFromASideIsToldAtEveryReadingFromTheFifth() {
        read(125.0, times = 4)
        assertEquals(emptyList<String>(), takeTold())
        read(125.0)
        assertEquals("125° is away from face down, not from face up", listOf(NOT_DOWN), takeTold())
        read(125.0, times = 2)
        assertEquals(listOf(NOT_DOWN, NOT_DOWN), takeTold())

        read(65.0, times = 5)
        assertEquals("65° is away from both", listOf(NOT_DOWN, NOT_DOWN, NOT_DOWN, NOT_DOWN, NOT_DOWN, NOT_UP), takeTold())
    }

    @Test
    @Covers(282)
    fun aGapOfASecondBetweenReadingsStartsTheCountAgain() {
        read(FACE_DOWN, times = 4)
        read(FACE_DOWN, gap = 1_000_000_000L)
        read(FACE_DOWN, times = 3)
        assertEquals(emptyList<String>(), told)
        read(FACE_DOWN)
        assertEquals(listOf(DOWN), flips())

        read(70.0, times = 4)
        read(70.0, gap = 999_999_999L)
        read(FACE_DOWN, times = 5)
        assertEquals("just under a second keeps the run", listOf(DOWN, NOT_DOWN, DOWN), told.filter { it != NOT_UP })
    }

    @Test
    @Covers(284)
    fun aReadingMoreThan1Point5OffGravityResetsTheCount() {
        read(FACE_DOWN, times = 4)
        read(FACE_DOWN, strength = FlipDetector.GRAVITY_EARTH + 1.6f)
        read(FACE_DOWN, times = 4)
        assertEquals("a knock breaks the run", emptyList<String>(), told)
        read(FACE_DOWN)
        assertEquals(listOf(DOWN), flips())
        told.clear()

        read(70.0, times = 4)
        read(70.0, strength = FlipDetector.GRAVITY_EARTH - 1.6f)
        read(FACE_DOWN, times = 5)
        assertEquals("a shake breaks the run away too", emptyList<String>(), flips())
        read(70.0, times = 5)
        read(FACE_DOWN, times = 5)
        assertEquals(listOf(DOWN), flips())
    }

    @Test
    @Covers(284)
    fun aKnockThatLooksLikeAFlipOnZAloneSaysNothing() {
        read(FACE_DOWN, times = 10, strength = FlipDetector.GRAVITY_EARTH + 2f)
        read(FACE_UP, times = 10, strength = FlipDetector.GRAVITY_EARTH - 2f)
        read(EDGE_ANGLE, times = 3, strength = FlipDetector.GRAVITY_EARTH + 2f)
        assertEquals(emptyList<String>(), told)

        read(FACE_DOWN, times = 5, strength = FlipDetector.GRAVITY_EARTH + 1.4f)
        assertEquals("within 1.5 of gravity it counts", listOf(DOWN), flips())
    }

    @Test
    @Covers(285)
    fun onItsEdgeTheFirstReadingIsTheEdgeAndEveryLaterOneUnconfirmed() {
        read(EDGE_ANGLE)
        assertEquals(listOf(EDGE), takeTold())
        read(EDGE_ANGLE + 11, times = 3)
        assertEquals(listOf(EDGE_AGAIN, EDGE_AGAIN, EDGE_AGAIN), takeTold())

        read(EDGE_ANGLE, times = 2)
        assertEquals("from the fifth, away from both sides too", listOf(NOT_DOWN, NOT_UP, EDGE_AGAIN, NOT_DOWN, NOT_UP, EDGE_AGAIN), takeTold())
    }

    @Test
    @Covers(285)
    fun beyond12DegreesOfTheEdgeIsNoEdgeAndAFlipEndsIt() {
        read(EDGE_ANGLE - 13, times = 4)
        assertEquals(emptyList<String>(), told)

        read(EDGE_ANGLE, times = 2)
        assertEquals(listOf(EDGE, EDGE_AGAIN), takeTold().filter { it == EDGE || it == EDGE_AGAIN })
        read(EDGE_ANGLE - 13)
        read(EDGE_ANGLE)
        assertEquals("off the edge and back, it is still unconfirmed", listOf(EDGE_AGAIN), takeTold().filter { it == EDGE || it == EDGE_AGAIN })

        read(FACE_DOWN, times = 5)
        read(EDGE_ANGLE)
        assertEquals("after a flip it is an edge again", listOf(DOWN, EDGE), takeTold().filter { it != NOT_DOWN && it != NOT_UP })
    }

    private companion object {
        const val STEP = 200_000_000L
        const val FACE_DOWN = 10.0
        const val FACE_UP = 170.0
        const val EDGE_ANGLE = 90.0
        const val DOWN = "face down"
        const val UP = "face up"
        const val EDGE = "edge"
        const val EDGE_AGAIN = "edge unconfirmed"
        const val NOT_DOWN = "not face down"
        const val NOT_UP = "not face up"
    }
}
