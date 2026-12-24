package com.kinetica.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A touch on shift that goes on across the letters is a word, not a case flick (2026-12-24). */
class ShiftSwipeTest {

    private val kw = 100f

    @Test
    fun aShortFlickOffShiftStaysAFlick() {
        // Up from shift onto the key above it, and a little further: the case swipe.
        assertFalse(ShiftSwipe.handsOver(letters = 1, travelKw = 0.9f))
        assertFalse(ShiftSwipe.handsOver(letters = 2, travelKw = 1.8f))
        // Still on shift: nothing to hand over yet.
        assertFalse(ShiftSwipe.handsOver(letters = 0, travelKw = 3f))
    }

    @Test
    fun aLongOrWideStrokeIsAWord() {
        assertTrue("three letters crossed", ShiftSwipe.handsOver(letters = 3, travelKw = 1.5f))
        assertTrue("two rows up and over", ShiftSwipe.handsOver(letters = 2, travelKw = 2.6f))
    }

    @Test
    fun theStrokeStartsAtTheFirstLetterReached() {
        val s = ShiftSwipe()
        s.begin(7, 50f, 450f, 1000)
        // Still on shift (key 30), then onto letters 11, 12, 2.
        assertFalse(s.onMove(7, 60f, 430f, 1008, keyIdx = 30, onLetter = false, letterWidthPx = kw))
        assertFalse(s.onMove(7, 80f, 380f, 1016, keyIdx = 11, onLetter = true, letterWidthPx = kw))
        assertFalse(s.onMove(7, 120f, 330f, 1024, keyIdx = 12, onLetter = true, letterWidthPx = kw))
        assertTrue(s.onMove(7, 170f, 230f, 1032, keyIdx = 2, onLetter = true, letterWidthPx = kw))
        val stroke = s.stroke()
        assertEquals(3, stroke.size)
        assertEquals(Triple(80f, 380f, 1016L), stroke.first())
        assertEquals(3, s.lettersCrossed)
    }

    @Test
    fun anotherPointerIsNotTracked() {
        val s = ShiftSwipe()
        s.begin(1, 0f, 0f, 0)
        assertFalse(s.onMove(2, 500f, 0f, 10, keyIdx = 4, onLetter = true, letterWidthPx = kw))
        s.end(1)
        assertFalse(s.isTracking(1))
        assertEquals(0, s.lettersCrossed)
    }
}
