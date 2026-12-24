package com.kinetica.keyboard.ime

import com.kinetica.keyboard.engine.WordPredictor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which word the idle bar predicts from, and how two languages' predictions share it. */
class NextWordBarTest {

    @Test
    fun aFinishedWordAndItsSpaceArePredictedFrom() {
        assertEquals("think", previousWordForPrediction("I think "))
        assertEquals("think", previousWordForPrediction("I think  "))
        assertEquals("don't", previousWordForPrediction("I don't "))
        assertEquals("perché", previousWordForPrediction("non so perché "))
        assertEquals("hello", previousWordForPrediction("hello "))
        assertEquals("quote", previousWordForPrediction("a \"quote "))
    }

    @Test
    fun nothingIsPredictedMidWordOrAfterPunctuation() {
        assertNull("mid-word, the user is still writing it", previousWordForPrediction("I think"))
        assertNull("a sentence end has no pair across it", previousWordForPrediction("Done. "))
        assertNull(previousWordForPrediction("ok, "))
        assertNull(previousWordForPrediction("really? "))
        assertNull("the last piece of an address is not a word", previousWordForPrediction("name@mail.com "))
        assertNull(previousWordForPrediction("a-b "))
        assertNull(previousWordForPrediction(" "))
        assertNull(previousWordForPrediction(""))
        assertNull(previousWordForPrediction(null))
        assertNull("a new line is a new start", previousWordForPrediction("line\n"))
    }

    private fun nw(word: String, score: Float, lang: String) = WordPredictor.NextWord(word, score, lang)

    @Test
    fun anOfferIsPassedWhenAnotherWordFollowsAndTakenWhenItDoes() {
        val offer = NextOffer("the", "new", "en")
        assertEquals(PassStep("the" to "new", "en", "the" to "keyboard"), passStep(offer, "the", "keyboard"))
        assertEquals("the pick or the typed word", PassStep(null, "en", "the" to "new"), passStep(offer, "The", "New"))
        assertEquals("folded as the pairs are", PassStep("perche" to "no", "it", "perche" to "citta"),
            passStep(NextOffer("perche", "no", "it"), "perché", "città"))
    }

    @Test
    fun anOfferMadeAfterAnotherWordIsNotJudged() {
        assertNull("the cursor moved", passStep(NextOffer("the", "new", "en"), "a", "keyboard"))
        assertNull("a field's first word", passStep(NextOffer("the", "new", "en"), null, "keyboard"))
        assertNull("nothing offered", passStep(null, "the", "keyboard"))
    }

    @Test
    fun aPairJoinsOnlyAcrossSpaces() {
        assertTrue(pairJoins("the ", "the"))
        assertTrue(pairJoins("I said the  ", "the"))
        assertTrue("case aside", pairJoins("The ", "the"))
        assertTrue("a word that opened a line", pairJoins("one\nthe ", "the"))
    }

    @Test
    fun aLineBreakEndsThePhrase() {
        // `the keyboard`, Enter, `the keyboard`: the context held `keyboard the`, the text does not.
        assertFalse(pairJoins("the keyboard\n", "keyboard"))
        assertFalse(pairJoins("the keyboard \n", "keyboard"))
        assertFalse(pairJoins("grazie marco\n\n", "marco"))
    }

    @Test
    fun punctuationEndsThePhrase() {
        assertFalse(pairJoins("the end. ", "end"))
        assertFalse(pairJoins("the end, ", "end"))
        assertFalse(pairJoins("a \"quote\" ", "quote"))
        assertFalse("no space at all", pairJoins("keyboard", "keyboard"))
        assertFalse("another word's tail", pairJoins("blend ", "end"))
        assertFalse("another word", pairJoins("the house ", "home"))
    }

    @Test
    fun anElisionJoinsAcrossItsApostrophe() {
        assertTrue(pairJoins("dell'", "dell"))
        assertTrue(pairJoins("nell’", "nell"))
        assertTrue("an elided word", pairJoins("I'd ", "i'd"))
        assertTrue("I’d as written", pairJoins("I’d ", "i'd"))
    }

    @Test
    fun unreadTextKeepsThePair() {
        assertTrue(pairJoins(null, "the"))
        assertFalse(pairJoins("the ", ""))
    }

    @Test
    fun aPassIsLearnedOnlyWherePairsAre() {
        // The same guards and the same moment as learnPair: one commit judges the bar's offer once.
        val learner = source("ime/Learner.kt").substringAfter("fun notePass(").substringBefore("\n    }\n")
        assertTrue(learner.contains("!config().learnPhrases || editorState().teachesNothing"))
        val commit = source("ime/CommitPath.kt").substringAfter("private fun learnOne(").substringBefore("return CommitLesson(")
        assertTrue(commit.indexOf("learner.learnPair(") < commit.indexOf("learner.notePass(phrase, word, ime.barContents.takeOffer())"))
        // Both read the context only where the text joins the two words.
        assertTrue(commit.contains("val joined = prev == null || pairJoins(textBefore, prev)"))
        assertTrue(commit.contains("ime.learner.learnPair(phrase, word, filed)"))
        assertTrue(source("ime/BarContents.kt").contains("fun takeOffer(): NextOffer? = nextOffer.also { nextOffer = null }"))
    }

    private fun source(rel: String): String {
        val direct = java.nio.file.Paths.get("src/main/java/com/kinetica/keyboard/$rel")
        val p = if (java.nio.file.Files.exists(direct)) direct else java.nio.file.Paths.get("app/src/main/java/com/kinetica/keyboard/$rel")
        return java.nio.file.Files.newBufferedReader(p).use { it.readText() }
    }

    @Test
    fun twoLanguagesShareTheBarStrongestFirstWithOneEntryPerWord() {
        val it = listOf(nw("che", 1.9f, "it"), nw("non", 1.5f, "it"))
        val en = listOf(nw("the", 1.8f, "en"), nw("non", 1.7f, "en"))
        assertEquals(listOf("che", "the", "non"), mergeNextWords(it, en, 10).map { it.word })
        assertEquals("the stronger reading of a shared word wins", "en", mergeNextWords(it, en, 10)[2].language)
        assertEquals(listOf("che", "the"), mergeNextWords(it, en, 2).map { it.word })
    }
}
