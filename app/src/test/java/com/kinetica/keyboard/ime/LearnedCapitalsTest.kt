package com.kinetica.keyboard.ime

import com.kinetica.keyboard.engine.DictionaryLoader.LearnedCase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a commit says about a word's capital (#28): only a choice against what the keyboard
 * proposed, mid-sentence, and never a capital the dictionary holds as written.
 */
class LearnedCapitalsTest {

    private val mid = "I met "

    private fun vote(
        committed: String,
        proposal: String?,
        held: Boolean = false,
        before: CharSequence? = mid,
        learned: String? = null,
        lang: String = "en",
    ) = caseVote(committed, proposal, held, before, learned, lang)

    @Test
    fun aCapitalWrittenOverALowercaseProposalVotesForIt() {
        assertEquals(CaseVote(1, "Dennis"), vote("Dennis", "dennis"))
        assertEquals(CaseVote(1, "GitHub"), vote("GitHub", "github", before = "on "))
        // Nothing proposed (a pick from an offer): still the user's capital.
        assertEquals(CaseVote(1, "Dennis"), vote("Dennis", null))
    }

    @Test
    fun committingWhatTheKeyboardProposedSaysNothing() {
        // The ratchet: a learned capital, written because it leads, must not vote for itself.
        assertEquals(CaseVote.NONE, vote("Dennis", "Dennis", held = true, learned = "Dennis"))
        assertEquals(CaseVote.NONE, vote("dennis", "dennis"))
    }

    @Test
    fun aLowercaseWordWrittenOverALearnedCapitalVotesAgainstIt() {
        assertEquals(CaseVote(-1, null), vote("dennis", "Dennis", learned = "Dennis"))
        assertEquals(CaseVote.NONE, vote("mark", "mark"))
    }

    @Test
    fun aSentenceStartSaysNothing() {
        assertEquals(CaseVote.NONE, vote("Dennis", "dennis", before = ""))
        assertEquals(CaseVote.NONE, vote("Dennis", "dennis", before = "Hi. "))
        assertEquals(CaseVote.NONE, vote("dennis", "Dennis", before = "Hi. ", learned = "Dennis"))
        assertEquals(CaseVote.NONE, vote("Dennis", "dennis", before = null))
    }

    @Test
    fun capitalsThatAreNotTheUsersChoiceSayNothing() {
        // The dictionary's own spellings: a German noun, and `Sie` beside `sie`.
        assertEquals(CaseVote.NONE, vote("Haus", null, held = true, before = "das ", lang = "de"))
        assertEquals(CaseVote.NONE, vote("Sie", "sie", held = true, before = "dass ", lang = "de"))
        // Shouting, and English I.
        assertEquals(CaseVote.NONE, vote("NASA", "nasa"))
        assertEquals(CaseVote.NONE, vote("I'm", "i'm", before = "so "))
    }

    @Test
    fun aNewSpellingContestsASettledCapitalInsteadOfTakingItsPlace() {
        val mark = LearnedCase("Mark", 3)
        assertEquals(LearnedCase("Mark", 2), nextCase(mark, CaseVote(1, "MArk")))
        // An unsettled one is replaced.
        assertEquals(LearnedCase("GitHub", 1), nextCase(LearnedCase("Github", 1), CaseVote(1, "GitHub")))
        assertEquals(LearnedCase("Dennis", 1), nextCase(null, CaseVote(1, "Dennis")))
        assertEquals(LearnedCase("Dennis", 2), nextCase(LearnedCase("Dennis", 1), CaseVote(1, "Dennis")))
        // A vote against a word with no capital changes nothing.
        assertNull(nextCase(null, CaseVote(-1, null)))
    }

    @Test
    fun theLeadChangesOnlyWhenTheFloorIsCrossedOrTheSpellingMoves() {
        assertTrue(leadChanged(LearnedCase("Dennis", 1), LearnedCase("Dennis", 2)))
        assertTrue(leadChanged(LearnedCase("Dennis", 2), LearnedCase("Dennis", 1)))
        // Three votes take a list word's capital from second to first.
        assertTrue(leadChanged(LearnedCase("Dennis", 2), LearnedCase("Dennis", 3)))
        assertFalse(leadChanged(LearnedCase("Dennis", 3), LearnedCase("Dennis", 4)))
        assertFalse(leadChanged(null, LearnedCase("Dennis", 1)))
    }

    @Test
    fun aTappedWordTakesItsSettledCapital() {
        assertEquals("Dennis", learnedCapital("dennis", LearnedCase("Dennis", 2)))
        assertNull(learnedCapital("dennis", LearnedCase("Dennis", 1)))
        assertNull(learnedCapital("Dennis", LearnedCase("Dennis", 3)))
        assertNull(learnedCapital("dennis", null))
        // A word the bundled list holds lowercase needs three votes.
        assertNull(learnedCapital("dennis", LearnedCase("Dennis", 2), listWord = true))
        assertEquals("Dennis", learnedCapital("dennis", LearnedCase("Dennis", 3), listWord = true))
        // A case set by hand takes no vote.
        val locked = LearnedCase("Dennis", com.kinetica.keyboard.engine.KineticaConstants.CASE_VOTES_LOCKED)
        assertNull(nextCase(locked, CaseVote(-1, null)))
        assertNull(nextCase(locked, CaseVote(1, "DENNIS")))
    }

    @Test
    fun aCommonWordNeitherVotesNorTakesACapital() {
        // A lone `i` capitalised before a letter took its space back wrote `Is` mid-sentence;
        // two of those settled `Is` for every later `is`.
        assertEquals(CaseVote.NONE, caseVote("Is", "is", false, mid, null, "en", common = true))
        assertNull(learnedCapital("is", LearnedCase("Is", 5), common = true))
        // Writing it lowercase still votes a capital learned before the rule down.
        assertEquals(CaseVote(-1, null), caseVote("is", "Is", false, mid, "Is", "en", common = true))
    }
}
