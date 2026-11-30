package com.kinetica.keyboard.settings

import com.kinetica.keyboard.engine.AccentFolder
import com.kinetica.keyboard.engine.KineticaConstants

/**
 * Ordering and classification for the per-word personal-dictionary list.
 *
 * Pure so it can be tested; the activity around it is Android-only.
 *
 * A learned word can be harmful: a misfire gets committed, learned, and then wins the same
 * gesture again ("cuñado" at 6, Italian "sonore" in the Spanish rows, "quinndi", "qd"). This
 * screen removes one word without resetting the language.
 */
object PersonalWordRows {

    /**
     * True when this row reaches the decoder. Counts below
     * [KineticaConstants.PERSONAL_MERGE_MIN_COUNT] are recorded but never merged into the trie,
     * and a de-reinforced row sits at 0 while still existing.
     *
     * Shown in the UI because it is invisible otherwise: a count-1 row cannot cause a bad decode,
     * and a count-0 row is already inert.
     */
    fun isInDecode(count: Int): Boolean = count >= KineticaConstants.PERSONAL_MERGE_MIN_COUNT

    /** What a row's count means, for its label (the old one said only "merge floor"). */
    enum class RowState { SUGGESTED, BELOW_FLOOR, TAKEN_BACK }

    fun rowState(count: Int): RowState = when {
        isInDecode(count) -> RowState.SUGGESTED
        count > 0 -> RowState.BELOW_FLOOR
        else -> RowState.TAKEN_BACK
    }

    /**
     * Highest count first, then alphabetical.
     *
     * Not the DAO's alphabetical order: the word being hunted is the one distorting the ranking,
     * and count measures influence (`PERSONAL_BOOST * ln(1 + count)`). Alphabetical order hides a
     * self-reinforced misfire among harmless rows.
     */
    fun sortedForDisplay(rows: List<Pair<String, Int>>): List<Pair<String, Int>> =
        rows.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

    /** The list's orders, in the order the picker shows them. [MOST_USED] first: it finds a misfire. */
    enum class Order { MOST_USED, A_TO_Z, ADDED, USED }

    /**
     * One learned word: its shown spelling, its count, when it was first learned and last learned,
     * and the capital spelling stored for it, settled or not (null when it has none). Upstream
     * Kinetica 3.2.
     */
    data class Row(
        val word: String,
        val count: Int,
        val addedAt: Long = 0,
        val usedAt: Long = 0,
        val capital: String? = null,
    ) {
        val pair: Pair<String, Int> get() = word to count
    }

    /**
     * The rows that hold a stored capital, each shown by it. Unsettled ones too: a capital
     * learned from a few sentence starts is the one to clean, and it may settle later.
     */
    fun capitalsOnly(rows: List<Row>): List<Row> =
        rows.mapNotNull { row -> row.capital?.let { row.copy(word = it) } }

    /** [learnedOnly] for [Row]s. */
    fun learnedOnlyRows(rows: List<Row>, dictionary: Set<String>): List<Row> =
        rows.filter { it.word.lowercase() !in dictionary }

    /**
     * [rows] in [order]: [Order.MOST_USED] by count; [Order.ADDED] and [Order.USED] the newest
     * first, to review what was learned lately. Ties go alphabetical in every order, so the list
     * never reshuffles between two opens.
     */
    fun ordered(rows: List<Row>, order: Order): List<Row> {
        val byWord = compareBy<Row> { it.word }
        return when (order) {
            Order.MOST_USED -> rows.sortedWith(compareByDescending<Row> { it.count }.then(byWord))
            Order.A_TO_Z -> rows.sortedWith(byWord)
            Order.ADDED -> rows.sortedWith(compareByDescending<Row> { it.addedAt }.then(byWord))
            Order.USED -> rows.sortedWith(compareByDescending<Row> { it.usedAt }.then(byWord))
        }
    }

    /** The date a row shows in [order]: none for the count and word orders, or for a row with no date. */
    fun shownDate(row: Row, order: Order): Long? = when (order) {
        Order.ADDED -> row.addedAt.takeIf { it > 0 }
        Order.USED -> row.usedAt.takeIf { it > 0 }
        else -> null
    }

    /**
     * The rows for words the language's dictionary does not hold: the ones the keyboard learned.
     *
     * Every committed word gets a row, dictionary words included, because the count is what ranks
     * a word the user writes above one they do not (`PERSONAL_BOOST * ln(1 + count)`). So the
     * table is mostly common words and the list showed all of them; the new words are what a
     * user looking at "learned words" means. [dictionary] is the base list's words, lowercase.
     */
    fun learnedOnly(rows: List<Pair<String, Int>>, dictionary: Set<String>): List<Pair<String, Int>> =
        rows.filter { it.first.lowercase() !in dictionary }

    /** The base wordlist's words from its lines (`word<TAB>count`), lowercase, for [learnedOnly]. */
    fun dictionaryWords(lines: Sequence<String>): Set<String> {
        val out = HashSet<String>()
        for (line in lines) {
            val tab = line.indexOf('\t')
            val word = if (tab < 0) line.trim() else line.substring(0, tab)
            if (word.isNotEmpty()) out.add(word.lowercase())
        }
        return out
    }

    /**
     * Rows of [rows] whose word contains [query], in the order [rows] already has: count order,
     * so the most influential row stays first, as [sortedForDisplay] intends.
     *
     * Matching folds accents and case through [AccentFolder], the decoder's fold, so "perche"
     * finds "perché". A blank or whitespace-only query, which the field produces mid-edit, is the
     * whole list.
     *
     * Substring, not prefix: the words worth hunting are the ones remembered partially, and a
     * linear scan per keystroke is cheap at this size (the caller holds every row in memory).
     */
    fun filtered(rows: List<Pair<String, Int>>, query: String): List<Pair<String, Int>> {
        val q = AccentFolder.fold(query.trim().lowercase())
        if (q.isEmpty()) return rows
        return rows.filter { AccentFolder.fold(it.first.lowercase()).contains(q) }
    }

    /**
     * Which of [shown] carry a tick, given the set of ticked WORDS.
     *
     * The selection is held as words, not list positions: a position is in the filtered list, so
     * after the query changes position 0 is a different word, and reading positions back would
     * delete whatever moved under the tick. The test
     * `tappingAFilteredRowResolvesToTheWordUnderTheFinger` pins the same defect for a single tap.
     *
     * Ticks on words the query hides are kept, so a user can filter, tick, filter again, tick
     * more, and delete the lot in one action.
     */
    fun checkedPositions(shown: List<Pair<String, Int>>, checked: Set<String>): List<Int> =
        shown.indices.filter { shown[it].first in checked }

    /**
     * The words a batch delete should remove: everything ticked, in the order [rows] holds,
     * and nothing that is not a row.
     *
     * Filtered through [rows], not returned as the raw tick set, because a tick can outlive its
     * row (the list is rebuilt after every delete), and asking the DAO to drop a missing word is
     * a silent no-op.
     */
    fun wordsToDelete(rows: List<Pair<String, Int>>, checked: Set<String>): List<String> =
        rows.map { it.first }.filter { it in checked }
}
