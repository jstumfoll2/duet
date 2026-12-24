package com.kinetica.keyboard.ui

import com.kinetica.keyboard.engine.AccentFolder

/**
 * The bundled emoji set, parsed from `assets/emoji/emoji.tsv` as written by
 * `tools/generate_emoji.py`. Pure, so the parser and the search run against the real assets on
 * the JVM, where `org.json` is a stub.
 */
class EmojiCatalog(val groups: List<Group>) {

    /** [index] is the emoji's line among all emoji in the file, the line of its search words. */
    class Entry(val ch: String, val name: String, val index: Int)

    /** [columns] cells to a grid row: eight emoji, three kaomoji, which run wide. */
    class Group(val name: String, val icon: String, val entries: List<Entry>, val columns: Int = COLUMNS)

    /**
     * One emoji's search words in one language, folded: [hand] written for this project,
     * [name] from the CLDR name, [other] the rest of the CLDR keywords.
     */
    class Words(val hand: List<String>, val name: List<String>, val other: List<String>)

    val entries: List<Entry> = groups.flatMap { it.entries }

    /** Every entry's text, so the picker can tell which set a recorded pick came from. */
    val texts: Set<String> by lazy { entries.mapTo(HashSet()) { it.ch } }

    /**
     * Search words from the set's own lines, for a set with no `kw_<lang>.tsv` (the kaomoji):
     * the name field, then the group's name, so `happy` finds the whole Happy group. Indexed by
     * [Entry.index]; a line the font could not draw keeps an empty slot.
     */
    fun ownWords(): List<Words> {
        val out = ArrayList<Words>()
        for (g in groups) {
            val group = fold(g.name)
            for (e in g.entries) {
                while (out.size <= e.index) out.add(NONE)
                out[e.index] = Words(emptyList(), emptyList(), (fold(e.name) + group).distinct())
            }
        }
        return out
    }

    companion object {
        private const val GROUP_MARK = '@'

        /** The emoji grid's width, and any set's that names none. */
        const val COLUMNS = 8

        private val NONE = Words(emptyList(), emptyList(), emptyList())

        private val WORD_SPLIT = Regex("[\\s\\p{Punct}\\p{IsPunctuation}]+")

        private fun fold(text: String): List<String> =
            AccentFolder.fold(text.lowercase()).split(WORD_SPLIT).filter { it.isNotEmpty() }.distinct()

        /**
         * [drawable] decides per emoji and per tab icon, so a set newer than the phone's font
         * loses what it cannot draw and a group left empty loses its tab.
         */
        fun parse(lines: Sequence<String>, drawable: (String) -> Boolean = { true }): EmojiCatalog {
            val groups = ArrayList<Group>()
            var name = ""
            var icon = ""
            var columns = COLUMNS
            var entries = ArrayList<Entry>()
            var index = 0
            fun close() {
                if (entries.isNotEmpty() && drawable(icon)) groups.add(Group(name, icon, entries, columns))
                entries = ArrayList()
            }
            for (line in lines) {
                if (line.isEmpty()) continue
                val tab = line.indexOf('\t')
                if (tab < 0) continue
                if (line[0] == GROUP_MARK) {
                    close()
                    name = line.substring(1, tab)
                    // An optional third field names the group's columns (kaomoji: 3).
                    val colTab = line.indexOf('\t', tab + 1)
                    icon = if (colTab < 0) line.substring(tab + 1) else line.substring(tab + 1, colTab)
                    columns = if (colTab < 0) {
                        COLUMNS
                    } else {
                        line.substring(colTab + 1).toIntOrNull()?.coerceIn(1, COLUMNS) ?: COLUMNS
                    }
                    continue
                }
                val ch = line.substring(0, tab)
                if (drawable(ch)) entries.add(Entry(ch, line.substring(tab + 1), index))
                index++
            }
            close()
            return EmojiCatalog(groups)
        }

        /**
         * Whether [text] drawn as text has a glyph for each character. A kaomoji is a run of
         * glyphs, and the font's one-glyph check answers a run that is no ligature false: asked
         * whole, every kaomoji would go missing. Joiners, variation selectors and spaces draw
         * nothing of their own and are skipped.
         */
        fun drawsAsText(text: String, canDraw: (String) -> Boolean): Boolean {
            var i = 0
            var seen = false
            while (i < text.length) {
                val cp = text.codePointAt(i)
                i += Character.charCount(cp)
                if (cp == ZWJ || cp == ZWNJ || cp in VS_FIRST..VS_LAST ||
                    Character.getType(cp) == Character.SPACE_SEPARATOR.toInt()
                ) {
                    continue
                }
                if (!canDraw(String(Character.toChars(cp)))) return false
                seen = true
            }
            return seen
        }

        private const val ZWJ = 0x200D
        private const val ZWNJ = 0x200C
        private const val VS_FIRST = 0xFE00
        private const val VS_LAST = 0xFE0F

        /** One [Words] per emoji line of `kw_<lang>.tsv`, folded once here, not per keystroke. */
        fun parseWords(lines: Sequence<String>): List<Words> =
            lines.filter { it.isNotEmpty() }.map { line ->
                val f = line.split('\t')
                Words(fields(f, 0), fields(f, 1), fields(f, 2))
            }.toList()

        private fun fields(f: List<String>, i: Int): List<String> {
            val s = f.getOrNull(i) ?: return emptyList()
            if (s.isEmpty()) return emptyList()
            return s.split(' ').filter { it.isNotEmpty() }.map { AccentFolder.fold(it.lowercase()) }
        }
    }
}
