package com.kinetica.keyboard.engine

import com.kinetica.keyboard.engine.DictionaryLoader.LearnedCase
import java.io.BufferedReader
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Learned capitals at load (#28), and learned lowercase spellings of capitalized words.
 */
class LearnedCapitalLoaderTest {

    // English-sized counts for `the` and `is`, so the common-word rule sees a real list's spread.
    private val list = "the\t22761659\nis\t7400675\ndennis\t11751\nmark\t30000\nHaus\t70976\nMitwirkung\t62\n"

    private fun load(extra: List<Pair<String, Int>>, cases: Map<String, LearnedCase> = emptyMap()) =
        DictionaryLoader.load(BufferedReader(StringReader(list)), extra, cases = cases)

    private fun spellings(d: LoadedDictionary, key: String): List<String> =
        d.forms[d.trie.nodeFor(key)]?.map { it.display } ?: listOf(key)

    @Test
    fun aSettledCapitalLeadsItsWord() {
        val d = load(listOf("dennis" to 2000), mapOf("dennis" to LearnedCase("Dennis", 3)))
        assertEquals("Dennis", spellings(d, "dennis").first())
    }

    @Test
    fun twoVotesOnAListWordOfferItSecond() {
        // One stray pair of capitals (a label, a title) must not capitalize a list word everywhere.
        val d = load(listOf("dennis" to 2000), mapOf("dennis" to LearnedCase("Dennis", 2)))
        assertEquals(listOf("dennis", "Dennis"), spellings(d, "dennis"))
    }

    @Test
    fun twoVotesLeadAWordOnlyLearningHolds() {
        val d = load(listOf("kubectl" to 2000), mapOf("kubectl" to LearnedCase("Kubectl", 2)))
        assertEquals("Kubectl", spellings(d, "kubectl").first())
    }

    @Test
    fun aCaseSetByHandLeadsEvenACommonWord() {
        val d = load(listOf("is" to 5000), mapOf("is" to LearnedCase("Is", KineticaConstants.CASE_VOTES_LOCKED)))
        assertEquals("Is", spellings(d, "is").first())
    }

    @Test
    fun theLowercaseWordStaysOfferedBehindIt() {
        // `mark` is a word as well as a name: the user's capital leads it and does not replace it.
        val d = load(listOf("mark" to 3000), mapOf("mark" to LearnedCase("Mark", 3)))
        assertEquals(listOf("Mark", "mark"), spellings(d, "mark"))
    }

    @Test
    fun anUnsettledCapitalChangesNothing() {
        val d = load(listOf("dennis" to 2000), mapOf("dennis" to LearnedCase("Dennis", 1)))
        assertEquals(listOf("dennis"), spellings(d, "dennis"))
    }

    @Test
    fun aNounLearnedLowercaseFeedsItsCapital() {
        // Committing `Mitwirkung` stores `mitwirkung`; as a form of its own, two commits put it
        // ahead of the noun.
        val d = load(listOf("mitwirkung" to 2000))
        assertEquals(listOf("Mitwirkung"), spellings(d, "mitwirkung"))
        val p = WordPredictor(d.trie, BigramTable.EMPTY, TestData.qwertyGeometry(), d.forms)
        assertFalse(p.isWord("mitwirkung"))
        assertTrue(p.isWordIgnoringCase("mitwirkung"))
        assertTrue(p.frequencyByte("haus") > 0)
    }

    @Test
    fun aCommonWordNeverTakesALearnedCapital() {
        // `Is` settled by stray capitals (a lone `i` capitalised, then a letter took its space
        // back) must not lead every later `is`.
        val d = load(listOf("is" to 5000), mapOf("is" to LearnedCase("Is", 5)))
        assertEquals(listOf("is"), spellings(d, "is"))
    }
}
