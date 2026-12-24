package com.kinetica.keyboard.ui

import kotlin.math.E
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rhythm meter: a beat lifts it, it releases like a VU needle, a steady cadence holds it up. */
class RhythmMeterTest {

    @Test
    fun aBeatLiftsTheLevelAndItReleasesByE() {
        val m = RhythmMeter()
        assertEquals(0f, m.level(0L), 0f)
        assertFalse(m.alive(0L))
        m.beat(1_000L)
        assertEquals(RhythmMeter.BEAT, m.level(1_000L), 1e-6f)
        assertEquals(RhythmMeter.BEAT / E.toFloat(), m.level(1_000L + RhythmMeter.RELEASE_TAU_MS.toLong()), 1e-4f)
        assertTrue(m.alive(1_200L))
    }

    @Test
    fun aSteadyCadenceHoldsTheBandHigherThanASlowOne() {
        val fast = RhythmMeter()
        val slow = RhythmMeter()
        for (k in 0 until 12) fast.beat(k * 300L)
        for (k in 0 until 12) slow.beat(k * 1_200L)
        val f = fast.level(11 * 300L)
        val s = slow.level(11 * 1_200L)
        assertTrue("$f > $s", f > s)
        assertEquals("settles near 0.8", 0.78f, f, 0.03f)
        assertEquals("settles near 0.4", 0.38f, s, 0.03f)
    }

    @Test
    fun theLevelNeverPassesTheTop() {
        val m = RhythmMeter()
        for (k in 0 until 20) m.beat(k * 10L)
        assertEquals(1f, m.level(190L), 1e-6f)
        assertEquals(1f, m.peak(190L), 1e-6f)
    }

    @Test
    fun thePeakHoldsThenFallsSlowerThanTheBand() {
        val m = RhythmMeter()
        m.beat(0L)
        val held = (RhythmMeter.PEAK_HOLD_MS - 1).toLong()
        assertEquals(RhythmMeter.BEAT, m.peak(held), 1e-6f)
        assertTrue(m.peak(held) > m.level(held))
        assertTrue(m.peak(held + 100L) < RhythmMeter.BEAT)
        assertEquals(0f, m.peak(10_000L), 0f)
    }

    @Test
    fun theBurstEnds() {
        val m = RhythmMeter()
        m.beat(0L)
        assertFalse(m.alive(5_000L))
        m.beat(5_000L)
        m.clear()
        assertFalse(m.alive(5_000L))
    }

    @Test
    fun timesFollowTheAnimatorScale() {
        val m = RhythmMeter()
        m.timeScale = 2f
        m.beat(0L)
        assertEquals(RhythmMeter.BEAT / E.toFloat(), m.level((2 * RhythmMeter.RELEASE_TAU_MS).toLong()), 1e-4f)
    }

    @Test
    fun aBeatSwellsInsteadOfJumping() {
        // The band jumped a third of its width in one frame.
        val m = RhythmMeter()
        m.beat(1_000L)
        assertEquals(0f, m.shown(1_000L), 1e-6f)
        val mid = m.shown(1_000L + (RhythmMeter.ATTACK_MS / 2).toLong())
        assertTrue("$mid", mid > 0.5f * RhythmMeter.BEAT && mid < m.level(1_030L))
        val end = 1_000L + RhythmMeter.ATTACK_MS.toLong()
        assertEquals(m.level(end), m.shown(end), 1e-6f)
    }

    @Test
    fun aSecondBeatSwellsFromWhereTheBandWas() {
        val m = RhythmMeter()
        m.beat(0L)
        val before = m.shown(300L)
        m.beat(300L)
        assertEquals(before, m.shown(300L), 1e-6f)
    }
}
