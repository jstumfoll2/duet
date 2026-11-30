package com.kinetica.keyboard.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Upstream Kinetica 3.1: a backspace tap that takes a sentence end back takes its capital too:
 * `this is the great. `, two taps and `est` gave `greatEst`. The delete needs a live editor, so
 * the wiring is a source scan; the decision is `startsNewSentence`, pinned on the reported text.
 */
class BackspaceShiftSourceTest {

    @Test
    fun aBackspaceTapRedecidesTheShift() {
        val body = ImeSourceText.body("private fun onBackspace(tap: Boolean")
        val reload = body.lastIndexOf("reloadWordUnderCursor()")
        assertTrue("onBackspace no longer reloads the word", reload >= 0)
        assertTrue("onBackspace's plain delete never calls updateAutoShift", body.indexOf("updateAutoShift()", reload) > reload)
    }

    @Test
    fun aStaleSlideCollapsesItsHighlight() {
        val body = ImeSourceText.body("private fun commitStagedDeletion(")
        val stale = body.indexOf("backspace stage stale")
        assertTrue(stale > 0)
        assertTrue("a stale slide leaves its highlight", body.lastIndexOf("ich.setSelection(anchor, anchor)", stale) > 0)
    }

    @Test
    fun thePeriodTakenBackEndsNoSentence() {
        assertTrue(startsNewSentence("this is the great. "))
        assertTrue(startsNewSentence("this is the great."))
        assertFalse(startsNewSentence("this is the great"))
    }
}
