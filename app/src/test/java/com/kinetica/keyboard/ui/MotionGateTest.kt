package com.kinetica.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A Look > Motion effect: its switch, the phone's animations, zen mode and private fields. */
class MotionGateTest {

    @Test
    fun anEffectRunsOnlyWithEverythingAllowingIt() {
        assertTrue(MotionGate.runs(switchOn = true, animatorScale = 1f, zen = false, trailsEnabled = true))
        assertFalse(MotionGate.runs(switchOn = false, animatorScale = 1f, zen = false, trailsEnabled = true))
        assertFalse(MotionGate.runs(switchOn = true, animatorScale = 1f, zen = true, trailsEnabled = true))
        assertFalse("a private field", MotionGate.runs(switchOn = true, animatorScale = 1f, zen = false, trailsEnabled = false))
    }

    @Test
    fun animationsOffTurnsEveryEffectOff() {
        assertFalse(MotionGate.runs(switchOn = true, animatorScale = 0f, zen = false, trailsEnabled = true))
        assertEquals(0L, MotionGate.scaled(300L, 0f))
    }

    @Test
    fun anEffectsTimeFollowsTheAnimatorScale() {
        assertEquals(300L, MotionGate.scaled(300L, 1f))
        assertEquals(150L, MotionGate.scaled(300L, 0.5f))
        assertEquals(3_000L, MotionGate.scaled(300L, 10f))
        assertEquals("a life still ends", 1L, MotionGate.scaled(1L, 0.1f))
    }
}
