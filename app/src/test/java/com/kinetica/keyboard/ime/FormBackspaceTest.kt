package com.kinetica.keyboard.ime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Backspace after a form entry's space, and pecked lone letters (2026-12-24). */
class FormBackspaceTest {

    @Test
    fun inAOneLineFieldTheSpaceAfterAWordIsAllThatGoes() {
        assertTrue(backspaceTakesOnlySpace(multiline = false, tentativeLength = 0, selected = 0, before = "o "))
        assertTrue(backspaceTakesOnlySpace(multiline = false, tentativeLength = 0, selected = 0, before = "n' "))
    }

    @Test
    fun elsewhereTheBackspaceKeepsItsOtherReadings() {
        assertFalse("a message box", backspaceTakesOnlySpace(multiline = true, tentativeLength = 0, selected = 0, before = "o "))
        assertFalse("a word in hand", backspaceTakesOnlySpace(multiline = false, tentativeLength = 3, selected = 0, before = "o "))
        assertFalse("a selection", backspaceTakesOnlySpace(multiline = false, tentativeLength = 0, selected = 2, before = "o "))
        assertFalse("no space", backspaceTakesOnlySpace(multiline = false, tentativeLength = 0, selected = 0, before = "lo"))
        assertFalse("after punctuation", backspaceTakesOnlySpace(multiline = false, tentativeLength = 0, selected = 0, before = ". "))
        assertFalse("nothing read", backspaceTakesOnlySpace(multiline = false, tentativeLength = 0, selected = 0, before = null))
    }

    @Test
    fun aLonePeckedLetterKeepsItsLetter() {
        for (c in listOf("a", "s", "d", "k")) assertTrue(c, keepsTypedLetters(editedByHand = false, rejected = false, literal = c))
        assertFalse(keepsTypedLetters(editedByHand = false, rejected = false, literal = "ti"))
        assertFalse(keepsTypedLetters(editedByHand = false, rejected = false, literal = "7"))
        assertFalse(keepsTypedLetters(editedByHand = false, rejected = false))
    }
}
