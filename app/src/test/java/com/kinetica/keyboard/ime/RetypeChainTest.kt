package com.kinetica.keyboard.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Retype again deletes the word before (upstream Kinetica 4.0's retype chain), off by default. */
class RetypeChainTest {

    @Test
    fun aChainGoesOnOnlyWhileTheTextIsWhatTheLastRetypeLeft() {
        val tail = retypeTailAfter("I went home ", "home ".length, 64)
        assertEquals("I went ", tail)
        assertTrue(retypeChains("I went ", tail))
        // A letter typed since, or nothing deleted last time, ends it.
        assertFalse(retypeChains("I went x", tail))
        assertFalse(retypeChains("I went ", null))
        assertFalse(retypeChains(null, tail))
    }

    @Test
    fun theWordBeforeWinsOverTheCommitButNotOverAWordInHand() {
        assertEquals(5, retypeSpan(tentativeLength = 0, commitSpan = 3, wordUnderCursor = "", wordBefore = 5))
        assertEquals("before", retypeSource(tentativeLength = 0, commitSpan = 3, wordBefore = 5))
        assertEquals(2, retypeSpan(tentativeLength = 2, commitSpan = 3, wordUnderCursor = "", wordBefore = 5))
        assertEquals(3, retypeSpan(tentativeLength = 0, commitSpan = 3, wordUnderCursor = ""))
        assertEquals("commit", retypeSource(tentativeLength = 0, commitSpan = 3))
    }

    @Test
    fun theSwitchStartsOff() {
        assertFalse(com.kinetica.keyboard.settings.Prefs.DEFAULT_RETYPE_CHAIN)
    }
}
