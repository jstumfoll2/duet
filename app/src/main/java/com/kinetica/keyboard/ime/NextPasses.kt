package com.kinetica.keyboard.ime

import com.kinetica.keyboard.engine.AccentFolder

// The idle bar's next-word passes (upstream Kinetica 4.0): a bundled pair the user never types
// stops leading once they keep writing something else after the same word.

/** The idle bar's first next word, as offered after [prev]: both folded, the word's language. */
internal data class NextOffer(val prev: String, val word: String, val lang: String)

/** What a commit does to the passes: [passed] gains one in [lang], [taken] loses its own. */
internal data class PassStep(val passed: Pair<String, String>?, val lang: String, val taken: Pair<String, String>)

/**
 * The passes a commit of [word] after [prev] makes of [offer]. Null when the offer was made after
 * another word: the cursor moved, or a new field. The word written is always taken, offered or not,
 * so a pair the user types holds its place; the offer is passed only when another word followed.
 */
internal fun passStep(offer: NextOffer?, prev: String?, word: String): PassStep? {
    if (offer == null || prev == null) return null
    val p = AccentFolder.fold(prev.lowercase())
    if (p != offer.prev) return null
    val w = AccentFolder.fold(word.lowercase())
    return PassStep(if (w == offer.word) null else p to offer.word, offer.lang, p to w)
}

/**
 * Whether the text [before] a committed word joins it to [prev] as a phrase, as the bar reads one
 * ([previousWordForPrediction]): [prev] then spaces, or an elision's apostrophe. A line break or
 * punctuation between them is no pair. Text that could not be read ([before] null) keeps the pair.
 */
internal fun pairJoins(before: CharSequence?, prev: String): Boolean {
    if (before == null) return true
    if (prev.isEmpty()) return false
    var end = before.length
    if (end > 0 && (before[end - 1] == '\'' || before[end - 1] == '’')) {
        end--
    } else {
        var spaces = 0
        while (end > 0 && before[end - 1] == ' ') {
            end--
            spaces++
        }
        if (spaces == 0) return false
    }
    val start = end - prev.length
    if (start < 0) return false
    if (start > 0 && before[start - 1].isLetter()) return false
    for (i in prev.indices) {
        val c = before[start + i].let { if (it == '’') '\'' else it }
        if (!c.equals(prev[i], ignoreCase = true)) return false
    }
    return true
}
