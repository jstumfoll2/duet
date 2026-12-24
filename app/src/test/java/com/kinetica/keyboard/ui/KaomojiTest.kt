package com.kinetica.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The kaomoji tab's data: upstream Kinetica 4.0's hand-written set, its parse and search. */
class KaomojiTest {

    @Test
    fun aGroupLineMayNameItsColumns() {
        val c = EmojiCatalog.parse(sequenceOf("@Wide\t(^_^)\t3", "(^_^)\tsmile", "@Plain\t→", "→\trightwards arrow"))
        assertEquals(listOf(3, EmojiCatalog.COLUMNS), c.groups.map { it.columns })
        assertEquals(listOf("(^_^)", "→"), c.groups.map { it.icon })
        // The emoji file names none: its grid stays eight wide.
        assertTrue(EmojiAssetFiles.catalog.groups.all { it.columns == EmojiCatalog.COLUMNS })
    }

    @Test
    fun ownWordsAreTheNameThenTheGroup() {
        val c = EmojiCatalog.parse(sequenceOf("@Happy\t(^_^)\t3", "(^_^)\tsmile content", "(^o^)\tcheer"))
        val w = c.ownWords()
        assertEquals(listOf("smile", "content", "happy"), w[0].other)
        // A line the font cannot draw keeps its slot, so the next line's words stay its own.
        val skipped = EmojiCatalog.parse(sequenceOf("@G\ta\t3", "a\tfirst", "b\tsecond", "c\tthird")) { it != "b" }
        assertEquals(listOf("third", "g"), skipped.ownWords()[skipped.entries.last().index].other)
    }

    @Test
    fun theKaomojiAreAboutTwoHundredInSevenGroupsThreeToARow() {
        val k = EmojiAssetFiles.kaomoji
        assertEquals(listOf("Happy", "Love", "Sad", "Angry", "Surprise", "Animals", "Actions"), k.groups.map { it.name })
        assertTrue("about 200, found ${k.entries.size}", k.entries.size in 180..240)
        val dupes = k.entries.groupBy { it.ch }.filterValues { it.size > 1 }.keys
        assertTrue("duplicated kaomoji: $dupes", dupes.isEmpty())
        assertTrue(k.groups.all { it.columns == 3 })
        // None is also an emoji, so the picker can tell a recorded pick's set by its text.
        val emoji = EmojiAssetFiles.catalog.texts
        assertTrue(k.entries.none { it.ch in emoji })
    }

    /** The phone's font check as it answers: one character (plus a selector) true, a run false. */
    private fun hasGlyph(text: String): Boolean =
        text.codePoints().toArray().count { it !in 0xFE00..0xFE0F } == 1

    @Test
    fun everyKaomojiPassesTheFontCheckAsText() {
        val raw = EmojiAssetFiles.lines("kaomoji.tsv").asSequence()
        // Asked whole, as the emoji are, every kaomoji would be dropped.
        assertTrue(EmojiCatalog.parse(raw, ::hasGlyph).entries.isEmpty())
        val checked = EmojiCatalog.parse(raw) { EmojiCatalog.drawsAsText(it, ::hasGlyph) }
        assertEquals(EmojiAssetFiles.kaomoji.entries.size, checked.entries.size)
        assertFalse(EmojiCatalog.drawsAsText("(^\u2028^)") { it != "\u2028" })
        assertFalse(EmojiCatalog.drawsAsText("\u200D\uFE0F ") { true })
    }

    @Test
    fun kaomojiAreFoundByTheirWords() {
        assertEquals("¯\\_(ツ)_/¯", EmojiAssetFiles.kaomojiTop("shrug").first())
        assertEquals("(╯°□°)╯︵ ┻━┻", EmojiAssetFiles.kaomojiTop("table flip").first())
        val happy = EmojiAssetFiles.kaomoji.groups.first { it.name == "Happy" }.entries.map { it.ch }.toSet()
        assertTrue("happy finds its whole group", EmojiAssetFiles.kaomojiTop("happy", n = 500).containsAll(happy))
    }
}
