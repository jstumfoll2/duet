package com.kinetica.keyboard.settings

/**
 * What the settings search keeps across a result opened from it: the query, the depth of the
 * screen stack the search ran over and the depth the result opened at. Back from the result's
 * screen goes back to the results, the query still in the field. Pure, so the rules have a test.
 */
internal class SearchMemory(
    query: String = "",
    searchDepth: Int = NONE,
    resultDepth: Int = NONE,
) {
    var query: String = query
        private set
    var searchDepth: Int = searchDepth
        private set
    var resultDepth: Int = resultDepth
        private set

    /** The field's text changed. A collapse blanks the field on its way out: that is no query typed. */
    fun typed(text: String, collapsing: Boolean) {
        if (!collapsing) query = text
    }

    /** A result was opened from a search over the stack at [searchAt], its screen at [resultAt]. */
    fun opened(searchAt: Int, resultAt: Int) {
        searchDepth = searchAt
        resultDepth = resultAt
    }

    /** Whether Back at stack depth [depth] goes back to the results instead of up a screen. */
    fun backReturns(depth: Int): Boolean = query.isNotBlank() && resultDepth != NONE && depth == resultDepth

    /** The screen to pop to on the way back to the results: the search's own, never below the top. */
    fun returnDepth(depth: Int): Int = if (searchDepth in 0..depth) searchDepth else depth

    /** Back went to the results: the next Back is Back again. */
    fun settle() {
        searchDepth = NONE
        resultDepth = NONE
    }

    internal companion object {
        const val NONE = -1
    }
}
