package com.kinetica.keyboard.ime

import com.kinetica.keyboard.keys.AutoCapitalization
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Upstream Kinetica 3.2: every place the IME shows or writes a word asks the pronoun rule with
 * Capitalize English I, so the switch off leaves `i` as typed. The case vote (LearnedCapitals) is
 * the one caller without it: a pronoun capital is never the user's own, whatever the switch.
 */
class PronounCapitalSourceTest {

    @Test
    fun everyShownWordAsksWithTheSwitch() {
        val src = ImeSourceText.read()
        val calls = Regex("""AutoCapitalization\.forWord\(""").findAll(src).toList()
        assertEquals(6, calls.size)
        for (m in calls) {
            val line = src.substring(m.range.first).substringBefore('\n')
            assertTrue(line, line.contains("config.capitalizeI)"))
        }
    }

    @Test
    fun theSwitchOffLeavesTheWordAsWritten() {
        assertEquals("I", AutoCapitalization.forWord("i", "en"))
        assertEquals("I'm", AutoCapitalization.forWord("i'm", "en"))
        assertEquals("i", AutoCapitalization.forWord("i", "en", on = false))
        assertEquals("i'm", AutoCapitalization.forWord("i'm", "en", on = false))
    }
}
