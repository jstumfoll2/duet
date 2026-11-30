package com.kinetica.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The samples a touch gives before it is a swipe: the trail drew from where the swipe was
 * recognised, a few millimetres after the thumb went down.
 */
class TrailLeadInTest {

    private fun held(lead: TrailLeadIn, pid: Int): List<Triple<Float, Float, Long>> {
        val out = ArrayList<Triple<Float, Float, Long>>()
        lead.drain(pid) { x, y, t -> out.add(Triple(x, y, t)) }
        return out
    }

    @Test
    fun theDownPointComesFirst() {
        val lead = TrailLeadIn(4, 16, 2f)
        lead.begin(1, 10f, 20f, 100L)
        lead.hold(1, 15f, 20f, 108L)
        lead.hold(1, 20f, 20f, 116L)
        assertEquals(listOf(Triple(10f, 20f, 100L), Triple(15f, 20f, 108L), Triple(20f, 20f, 116L)), held(lead, 1))
        // Drained: nothing twice.
        assertEquals(0, lead.heldCount(1))
    }

    @Test
    fun aRestingThumbHoldsOnePoint() {
        val lead = TrailLeadIn(4, 16, 2f)
        lead.begin(0, 10f, 10f, 0L)
        for (i in 1..200) lead.hold(0, 10f + (i % 2) * 0.5f, 10f, i * 4L)
        assertEquals(listOf(Triple(10f, 10f, 0L)), held(lead, 0))
    }

    @Test
    fun aSlowStartMovesItsLastPointUntilItIsAStepAway() {
        val lead = TrailLeadIn(4, 16, 2f)
        lead.begin(0, 0f, 0f, 0L)
        lead.hold(0, 3f, 0f, 8L)
        lead.hold(0, 4f, 0f, 16L)
        lead.hold(0, 6f, 0f, 24L)
        assertEquals(listOf(Triple(0f, 0f, 0L), Triple(4f, 0f, 16L), Triple(6f, 0f, 24L)), held(lead, 0))
    }

    @Test
    fun aFullBufferMovesItsLastPoint() {
        val lead = TrailLeadIn(1, 3, 1f)
        lead.begin(0, 0f, 0f, 0L)
        for (i in 1..10) lead.hold(0, i * 5f, 0f, i * 8L)
        assertEquals(listOf(Triple(0f, 0f, 0L), Triple(5f, 0f, 8L), Triple(50f, 0f, 80L)), held(lead, 0))
    }

    @Test
    fun aSampleWithNoTouchBegunIsDropped() {
        val lead = TrailLeadIn(2, 8, 1f)
        lead.hold(0, 5f, 5f, 0L)
        lead.begin(1, 0f, 0f, 0L)
        lead.drop(1)
        lead.hold(1, 9f, 9f, 8L)
        assertEquals(0, lead.heldCount(0))
        assertEquals(0, lead.heldCount(1))
        // Out of range: ignored, not thrown.
        lead.begin(7, 0f, 0f, 0L)
        assertEquals(0, lead.heldCount(7))
    }
}
