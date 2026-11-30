package com.kinetica.keyboard.ime

import com.kinetica.keyboard.keys.ShiftState
import com.kinetica.keyboard.keys.ShiftState.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Upstream Kinetica 3.1: with the reset switch on, caps lock ends with the field it was set in. A
 * restart is the same field. `onStartInput` needs a live editor, so its call is a source scan.
 */
class CapsLockOnNewFieldTest {

    private var now = 10_000L
    private val shift = ShiftState { now }

    private fun lockCaps() {
        shift.onShiftKey()
        now += 120
        shift.onShiftKey()
        assertEquals(State.CAPS_LOCK, shift.state)
    }

    @Test
    fun capsLockEndsInANewFieldWithTheResetOn() {
        lockCaps()
        assertTrue(endsCapsLockOnStart(restarting = false, enabled = true, capsLock = true))
        shift.endCapsLock()
        assertEquals(State.NONE, shift.state)
    }

    @Test
    fun aRestartedFieldKeepsCapsLock() {
        assertFalse(endsCapsLockOnStart(restarting = true, enabled = true, capsLock = true))
    }

    @Test
    fun theResetOffKeepsCapsLock() {
        assertFalse(endsCapsLockOnStart(restarting = false, enabled = false, capsLock = true))
    }

    @Test
    fun aSentenceShiftIsNotCapsLock() {
        assertFalse(endsCapsLockOnStart(restarting = false, enabled = true, capsLock = false))
        shift.autoShift(true)
        shift.endCapsLock()
        assertEquals(State.SHIFT, shift.state)
    }

    @Test
    fun aShiftTapAfterTheResetIsASingleTap() {
        // The lock's last tap must not pair with the first tap in the new field.
        shift.onShiftKey()
        now += 120
        shift.onShiftKey()
        shift.endCapsLock()
        now += 100
        shift.onShiftKey()
        assertEquals(State.SHIFT, shift.state)
    }

    @Test
    fun onStartInputEndsCapsLockBeforeAutoShift() {
        val body = ImeSourceText.body("override fun onStartInput(")
        val call = body.indexOf("endsCapsLockOnStart(restarting, config.lettersOnNewField,")
        assertTrue("onStartInput never asks endsCapsLockOnStart with the switch", call >= 0)
        val end = body.indexOf("shift.endCapsLock()", call)
        assertTrue("onStartInput never ends caps lock", end > call)
        assertTrue("caps lock ended after auto-shift", end < body.indexOf("updateAutoShift()"))
    }
}
