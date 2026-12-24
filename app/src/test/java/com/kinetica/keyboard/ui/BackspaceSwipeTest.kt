package com.kinetica.keyboard.ui

import com.kinetica.keyboard.ui.BackspaceSwipe.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The backspace slide has to be horizontal, on its row and alone (owner report, 2026-12-24). */
class BackspaceSwipeTest {

    private val kw = 100f
    private val slop = 30f

    @Test
    fun aLevelSlideLeftStillDeletes() {
        assertNull(BackspaceSwipe.refuses(locked = false, staged = false, leftKw = 1.5f, dyKw = 0f, pastSlop = true))
        // A thumb arcs a little as it sweeps: 30 degrees up is still a slide.
        assertNull(BackspaceSwipe.refuses(locked = false, staged = false, leftKw = 1.0f, dyKw = -0.55f, pastSlop = true))
        // Staged and drifting less than a row up across several words.
        assertNull(BackspaceSwipe.refuses(locked = false, staged = true, leftKw = 5f, dyKw = -0.8f, pastSlop = true))
    }

    @Test
    fun aStrokeUpTheBoardIsNoSlide() {
        assertEquals("steep", BackspaceSwipe.refuses(false, false, leftKw = 0.8f, dyKw = -0.8f, pastSlop = true))
        assertEquals("steep", BackspaceSwipe.refuses(false, false, leftKw = 0.1f, dyKw = -1.2f, pastSlop = true))
        // Too close to the down to judge yet.
        assertNull(BackspaceSwipe.refuses(false, false, leftKw = 0.2f, dyKw = -0.3f, pastSlop = true))
        // Along the row first, then a full row up: the word after all.
        assertEquals("rose", BackspaceSwipe.refuses(false, staged = true, leftKw = 3f, dyKw = -1.3f, pastSlop = true))
    }

    @Test
    fun aTouchDuringATwoThumbWordNeverSlides() {
        assertTrue(BackspaceSwipe.locks(otherSwiping = true, sinceLetterLiftMs = 5_000))
        assertTrue(BackspaceSwipe.locks(otherSwiping = false, sinceLetterLiftMs = 80))
        assertFalse(BackspaceSwipe.locks(otherSwiping = false, sinceLetterLiftMs = 400))
        assertEquals("twothumb", BackspaceSwipe.refuses(locked = true, staged = false, leftKw = 2f, dyKw = 0f, pastSlop = true))
        // Still a tap while it stays on the key.
        assertNull(BackspaceSwipe.refuses(locked = true, staged = false, leftKw = 0.1f, dyKw = 0f, pastSlop = false))
    }

    @Test
    fun aRefusedTouchBecomesAStrokeFromItsFirstLetter() {
        val s = BackspaceSwipe()
        s.begin(3, 900f, 300f, 1000, locked = false)
        // Up and left off backspace (key 40), onto letters 25, 17 and 8.
        assertEquals(Verdict.SLIDE, s.onMove(3, 895f, 290f, 1008, 40, false, kw, slop, staged = false))
        assertEquals(Verdict.REFUSED, s.onMove(3, 860f, 230f, 1016, 40, false, kw, slop, staged = false))
        assertEquals("steep", s.refusal)
        assertTrue(s.spent)
        assertEquals(Verdict.REFUSED, s.onMove(3, 840f, 200f, 1024, 25, true, kw, slop, staged = false))
        assertEquals(Verdict.REFUSED, s.onMove(3, 780f, 160f, 1032, 17, true, kw, slop, staged = false))
        assertEquals(Verdict.HANDOVER, s.onMove(3, 700f, 100f, 1040, 8, true, kw, slop, staged = false))
        val stroke = s.stroke()
        assertEquals(3, stroke.size)
        assertEquals(Triple(840f, 200f, 1024L), stroke.first())
        assertEquals(3, s.lettersCrossed)
    }

    @Test
    fun aFlickUpOntoTheKeyAboveStaysBackspacesShortcut() {
        // Owner report after PR #201: swipe up on backspace for `?` went to the letters.
        val s = BackspaceSwipe()
        s.begin(4, 900f, 300f, 1000, locked = false)
        assertEquals(Verdict.REFUSED, s.onMove(4, 898f, 240f, 1010, 40, false, kw, slop, staged = false))
        assertEquals(Verdict.REFUSED, s.onMove(4, 895f, 190f, 1020, 19, true, kw, slop, staged = false))
        assertEquals(Verdict.REFUSED, s.onMove(4, 893f, 120f, 1030, 9, true, kw, slop, staged = false))
        assertEquals(2, s.lettersCrossed)
        assertFalse(BackspaceSwipe.handsOver(letters = 2, travelKw = 1.8f))
        assertTrue(BackspaceSwipe.handsOver(letters = 2, travelKw = 2.6f))
    }

    @Test
    fun aLevelSlideAcrossTheRowStaysTheSlide() {
        val s = BackspaceSwipe()
        s.begin(1, 900f, 300f, 1000, locked = false)
        // Along the bottom row over m and n: letters, but level, so it deletes.
        assertEquals(Verdict.SLIDE, s.onMove(1, 850f, 305f, 1010, 30, true, kw, slop, staged = false))
        assertEquals(Verdict.SLIDE, s.onMove(1, 760f, 290f, 1020, 29, true, kw, slop, staged = true))
        assertEquals(Verdict.SLIDE, s.onMove(1, 600f, 280f, 1030, 28, true, kw, slop, staged = true))
        assertNull(s.refusal)
        assertFalse(s.spent)
    }

    @Test
    fun aLockedTapIsStillATap() {
        val s = BackspaceSwipe()
        s.begin(2, 900f, 300f, 1000, locked = true)
        assertEquals(Verdict.SLIDE, s.onMove(2, 905f, 302f, 1010, 40, false, kw, slop, staged = false))
        assertFalse(s.spent)
        assertEquals(Verdict.REFUSED, s.onMove(2, 850f, 300f, 1020, 40, false, kw, slop, staged = false))
        assertTrue(s.spent)
    }
}
