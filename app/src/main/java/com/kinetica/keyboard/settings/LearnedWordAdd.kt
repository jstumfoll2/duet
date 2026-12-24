package com.kinetica.keyboard.settings

import com.kinetica.keyboard.data.UserWordDao
import com.kinetica.keyboard.engine.KineticaConstants
import com.kinetica.keyboard.ime.learnable

/**
 * A word added by hand on Learned words (upstream Kinetica 4.0): its spelling as typed and a
 * count. Pure apart from the write, which goes through [UserWordDao.addTyped], so the rules are
 * testable off the phone.
 *
 * The count defaults to the merge floor, so the word is suggested at the next load instead of
 * waiting out the gate a commit must pass. A spelling with a capital is stored as the row's
 * capital, set by hand and locked.
 */
internal object LearnedWordAdd {

    enum class Problem { BLANK, NOT_A_WORD, COUNT }

    /** A row to write: [word] the lowercase key, [display] the typed capital or null. */
    data class Add(val word: String, val display: String?, val count: Int)

    /** The count when none is given. */
    val DEFAULT_COUNT: Int = KineticaConstants.PERSONAL_MERGE_MIN_COUNT

    /** The add [typed] and [countText] ask for, or the problem shown under the field. */
    fun read(typed: String, countText: String = ""): Pair<Add?, Problem?> {
        val spelled = typed.trim()
        if (spelled.isEmpty()) return null to Problem.BLANK
        val word = spelled.lowercase()
        if (!learnable(word)) return null to Problem.NOT_A_WORD
        val count = if (countText.isBlank()) DEFAULT_COUNT else countText.trim().toIntOrNull()
        if (count == null || count < 1) return null to Problem.COUNT
        return Add(word, spelled.takeIf { it != word }, count.coerceAtMost(BackupRun.MAX_IMPORT_COUNT)) to null
    }

    /** Writes [add] into [lang]: a count already higher is kept, a capital typed is set by hand, locked. */
    fun write(dao: UserWordDao, lang: String, add: Add, now: Long) {
        dao.addTyped(add.word, lang, add.count, add.display, KineticaConstants.CASE_VOTES_LOCKED, now)
    }
}
