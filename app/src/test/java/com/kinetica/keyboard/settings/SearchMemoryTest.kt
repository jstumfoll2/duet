package com.kinetica.keyboard.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings search keeps its query, and Back from a result opened from it goes back to the results. */
class SearchMemoryTest {

    @Test
    fun theCollapseKeepsTheQuery() {
        val m = SearchMemory()
        m.typed("azerty", collapsing = false)
        m.typed("", collapsing = true)
        assertEquals("azerty", m.query)
    }

    @Test
    fun aFieldClearedByHandForgetsIt() {
        val m = SearchMemory()
        m.typed("azerty", collapsing = false)
        m.typed("", collapsing = false)
        assertEquals("", m.query)
        m.opened(searchAt = 0, resultAt = 1)
        assertFalse(m.backReturns(1))
    }

    @Test
    fun backFromTheResultGoesBackToTheResults() {
        val m = SearchMemory()
        m.typed("trail", collapsing = false)
        m.opened(searchAt = 0, resultAt = 2)
        assertTrue(m.backReturns(2))
        assertEquals(0, m.returnDepth(2))
        // A screen opened from the result is left by Back as any other.
        assertFalse(m.backReturns(3))
        m.settle()
        assertFalse(m.backReturns(2))
        assertEquals("trail", m.query)
    }

    @Test
    fun aResultOnTheHomeScreenComesBackWhereItIs() {
        // Searched from a subscreen, the result on the home screen: Back there shows the results again.
        val m = SearchMemory()
        m.typed("height", collapsing = false)
        m.opened(searchAt = 2, resultAt = 0)
        assertTrue(m.backReturns(0))
        assertEquals(0, m.returnDepth(0))
    }

    @Test
    fun aRotationKeepsWhatWasSaved() {
        val m = SearchMemory("trail", 1, 2)
        assertTrue(m.backReturns(2))
        assertEquals(1, m.returnDepth(2))
    }
}
