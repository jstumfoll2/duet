package com.kinetica.keyboard.settings

import com.kinetica.keyboard.engine.KineticaConstants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Learned words can take a word by hand, with its capitals; suggested at once, never a count lowered. */
class LearnedWordAddTest {

    private fun add(typed: String, count: String = "") = LearnedWordAdd.read(typed, count).first!!

    @Test
    fun aTypedCapitalIsKeptAndTheKeyIsLowercase() {
        assertEquals(LearnedWordAdd.Add("pippo", "Pippo", KineticaConstants.PERSONAL_MERGE_MIN_COUNT), add(" Pippo "))
        assertEquals("NASA", add("NASA").display)
        assertNull(add("l'altro").display)
        assertNull(add("pippo").display)
    }

    @Test
    fun theCountDefaultsToTheMergeFloorAndIsBounded() {
        assertEquals(KineticaConstants.PERSONAL_MERGE_MIN_COUNT, LearnedWordAdd.DEFAULT_COUNT)
        assertEquals(7, add("pippo", " 7 ").count)
        assertEquals(BackupRun.MAX_IMPORT_COUNT, add("pippo", "999999").count)
    }

    @Test
    fun whatIsNoWordIsRefused() {
        assertEquals(LearnedWordAdd.Problem.BLANK, LearnedWordAdd.read("  ").second)
        assertEquals(LearnedWordAdd.Problem.NOT_A_WORD, LearnedWordAdd.read("a1").second)
        assertEquals(LearnedWordAdd.Problem.NOT_A_WORD, LearnedWordAdd.read("two words").second)
        assertEquals(LearnedWordAdd.Problem.NOT_A_WORD, LearnedWordAdd.read("a".repeat(KineticaConstants.MAX_WORD_LEN + 1)).second)
        assertEquals(LearnedWordAdd.Problem.COUNT, LearnedWordAdd.read("pippo", "0").second)
    }
}
