package com.kinetica.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The long-press menu opened at the lift: armed by the hold, cancelled by a slide, opened once. */
class LiftMenuTest {

    @Test
    fun anArmedHoldOpensAtItsLift() {
        val m = LiftMenu()
        m.arm(pid = 2, keyIdx = 7, x = 100f, y = 50f)
        assertFalse(m.onMove(2, 103f, 52f, slopPx = 10f))
        assertEquals(7, m.takeAtLift(2))
        // Once: a second lift opens nothing.
        assertEquals(-1, m.takeAtLift(2))
    }

    @Test
    fun aSlideOffCancels() {
        val m = LiftMenu()
        m.arm(0, 3, 0f, 0f)
        assertTrue(m.onMove(0, 11f, 0f, slopPx = 10f))
        assertEquals(-1, m.takeAtLift(0))
    }

    @Test
    fun anotherPointerNeitherCancelsNorOpens() {
        val m = LiftMenu()
        m.arm(0, 3, 0f, 0f)
        assertFalse(m.onMove(1, 500f, 0f, slopPx = 10f))
        assertEquals(-1, m.takeAtLift(1))
        assertEquals(3, m.takeAtLift(0))
    }

    @Test
    fun aHoldNeverArmedOpensNothing() {
        assertEquals(-1, LiftMenu().takeAtLift(0))
    }
}
