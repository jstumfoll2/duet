package com.kinetica.keyboard.ime

import com.kinetica.keyboard.engine.DictionaryLoader.CapitalTier
import com.kinetica.keyboard.engine.DictionaryLoader.LearnedCase
import com.kinetica.keyboard.engine.KineticaConstants
import com.kinetica.keyboard.keys.AutoCapitalization
import com.kinetica.keyboard.keys.WordCase

/** One commit's say on how a learned word is capitalized: up, down, or nothing. */
internal data class CaseVote(val vote: Int, val display: String?) {
    companion object {
        val NONE = CaseVote(0, null)
    }
}

/**
 * Whether [committed] says the user writes it with a capital (#28): `Dennis`, `GitHub`.
 *
 * Only a choice against the keyboard counts. Committing what it proposed, [proposal], says
 * nothing, or a learned capital would vote for itself on every commit and could never be
 * talked out of. So: up, with the capital to store, for a capital the user wrote over a
 * lowercase proposal; down for a lowercase word written over the proposed [learned] capital.
 *
 * Only mid-sentence: at a sentence start, or the start of a field, a capital is the shift's.
 * [before] is the text before the word, null when it could not be read. Neither a word written
 * in capitals, nor English `I`, nor a spelling the dictionary holds as written ([held]: German
 * `Haus`, `Sie` beside `sie`) is the user's capital. Nor is one of the language's most common
 * words ([common], see [KineticaConstants.LEARNED_CAPITAL_MAX_FREQ_BYTE]): `Is` mid-sentence is
 * a slip.
 */
internal fun caseVote(
    committed: String,
    proposal: String?,
    held: Boolean,
    before: CharSequence?,
    learned: String?,
    lang: String,
    common: Boolean = false,
): CaseVote {
    if (before == null || committed.length < 2 || startsNewSentence(before)) return CaseVote.NONE
    if (common && committed != committed.lowercase()) return CaseVote.NONE
    val lower = committed.lowercase()
    if (committed == lower) {
        return if (learned != null && proposal == learned) CaseVote(-1, null) else CaseVote.NONE
    }
    if (committed.count { it.isLetter() } > 1 && committed.none { it.isLowerCase() }) return CaseVote.NONE
    if (AutoCapitalization.forWord(lower, lang) == committed) return CaseVote.NONE
    if (held || committed == proposal) return CaseVote.NONE
    return CaseVote(1, committed)
}

/**
 * A learned capital after [case], or null when nothing changes. A new spelling contests a
 * settled one instead of replacing it, one vote down per commit: one shift slip, `MArk`, must
 * not take the lead from `Mark`. An unsettled one is replaced.
 */
internal fun nextCase(old: LearnedCase?, case: CaseVote): LearnedCase? {
    val low = KineticaConstants.CASE_VOTES_LOW
    val high = KineticaConstants.CASE_VOTES_HIGH
    // A case set by hand takes no vote: only the hand that set it changes it.
    if (old != null && old.locked) return null
    return when {
        case.vote == 0 -> null
        case.vote < 0 -> old?.copy(votes = (old.votes - 1).coerceIn(low, high))
        case.display == null -> old?.copy(votes = (old.votes + 1).coerceIn(low, high))
        old == null -> LearnedCase(case.display, 1)
        old.display == case.display -> old.copy(votes = (old.votes + 1).coerceIn(low, high))
        settled(old) -> old.copy(votes = (old.votes - 1).coerceIn(low, high))
        else -> LearnedCase(case.display, 1)
    }
}

/**
 * Whether [word] is a spelling the dictionary holds as written, for [caseVote]: [holdsExactly]
 * asks the trie, which also holds the word's [learned] capital as a form. That one is the user's,
 * so picking it from behind its lowercase is a vote (upstream Kinetica 4.0).
 */
internal fun heldAsWritten(word: String, holdsExactly: Boolean, learned: String?): Boolean =
    holdsExactly && word != learned

/** Whether a learned capital has standing: it leads a new word, or is offered behind a list word. */
internal fun settled(case: LearnedCase?): Boolean =
    case != null && case.votes >= KineticaConstants.LEARNED_CAPITAL_MIN_VOTES

/** [case]'s tier; none for no capital. */
internal fun tierOf(case: LearnedCase?, listWord: Boolean): CapitalTier = case?.tier(listWord) ?: CapitalTier.NONE

/**
 * Whether the load would place [old] and [new] differently, for a list word or a new one alike:
 * the vote does not know which the word is, and a reload too many is cheap.
 */
internal fun leadChanged(old: LearnedCase?, new: LearnedCase?): Boolean =
    tierOf(old, false) != tierOf(new, false) || tierOf(old, true) != tierOf(new, true) ||
        (tierOf(new, true) != CapitalTier.NONE && new?.display != old?.display)

/**
 * The learned capital a tapped [word] takes, or null: written all lowercase, and its capital
 * settled. A word typed with its own capital, or a capital still unsettled, keeps the letters,
 * and so does one of the language's most common words ([common]), whatever votes it holds from
 * before the rule.
 */
internal fun learnedCapital(word: String, learned: LearnedCase?, common: Boolean = false, listWord: Boolean = false): String? {
    if (learned == null || (common && !learned.locked) || learned.tier(listWord) != CapitalTier.LEADS) return null
    if (word != word.lowercase() || learned.display.lowercase() != word || learned.display == word) return null
    return learned.display
}
