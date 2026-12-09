package com.kinetica.keyboard.engine

import com.kinetica.keyboard.engine.TapCalibration.LabelledTap
import com.kinetica.keyboard.engine.models.StreamId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream Kinetica 3.3's per-key tap calibration, as Duet carries it. */
class TapCalibrationTest {

    private val g = TestData.qwertyGeometry()

    private fun code(c: Char) = g.alphabet.codeOf(c)

    // Just past the line between `u` and the `j` below it: raw, such a tap reads `j`.
    private val pastLine = (g.centerY(code('j')) - g.centerY(code('u'))) / 2f + 0.05f

    /** Taps on [c] that all land [dy] kw below its centre, one word each. */
    private fun lowTaps(c: Char, dy: Float, n: Int, from: Int = 0): List<LabelledTap> =
        (0 until n).map { LabelledTap(StreamId.RIGHT, g.centerX(code(c)), g.centerY(code(c)) + dy, code(c), from + it) }

    @Test
    fun noFitReadsEveryTapWhereItLanded() {
        val j = code('j')
        assertEquals(j, TapCalibration.tapCode(null, StreamId.RIGHT, g.centerX(j), g.centerY(j), j, g))
    }

    @Test
    fun aKeyTappedLowReadsALowTapAsItself() {
        // A thumb that lands under `u`, just over the line to `j`, every time.
        val taps = lowTaps('u', pastLine, 12)
        val fit = TapCalibration.fit(taps, g)
        assertTrue(fit.dy(StreamId.RIGHT, code('u')) > 0.25f)
        val u = code('u')
        val x = g.centerX(u)
        val y = g.centerY(u) + pastLine
        assertEquals(code('j'), g.letterNear(x, y))
        assertEquals(u, TapCalibration.tapCode(fit, StreamId.RIGHT, x, y, code('j'), g))
        // The other thumb has no habit of its own: its taps read as drawn.
        val l = TapCalibration.fit(taps, g)
        assertEquals(0f, l.dy(StreamId.LEFT, u), 0f)
    }

    @Test
    fun theOffsetIsCapped() {
        val fit = TapCalibration.fit(lowTaps('u', 0.9f, 40), g)
        val dy = fit.dy(StreamId.RIGHT, code('u'))
        assertTrue(dy <= KineticaConstants.TAP_CALIBRATION_CAP_KW + 1e-4f)
    }

    @Test
    fun aHeldOutCheckCountsWhatTheFitGains() {
        val taps = lowTaps('u', pastLine, 10)
        val check = TapCalibration.heldOut(taps, g)
        assertEquals(10, check.taps)
        assertEquals(0, check.rawHits)
        assertEquals(10, check.fitHits)
        assertTrue(check.netGain)
    }

    @Test
    fun aBoardWithMovedKeysIsAnotherBoard() {
        val board = TapCalibration.Board.of(g, 36f)
        assertTrue(board.matches(g, 36f))
        assertTrue(!board.matches(g, 50f))
        assertNull(TapCalibration.label("abc", emptyList(), g, 0).taps)
    }
}
