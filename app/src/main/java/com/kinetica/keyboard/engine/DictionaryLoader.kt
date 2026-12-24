package com.kinetica.keyboard.engine

import java.io.BufferedReader
import kotlin.math.max

/** One display spelling of a folded trie word, with its own quantized frequency. */
data class WordForm(val display: String, val freqByte: Int)

/**
 * A trie over folded keys plus, for keys whose spelling differs from the key or that several
 * spellings share ("po" vs "pò", "senti" vs "sentì"), the display variants ordered by frequency.
 * English produces an empty map; accented languages populate it.
 */
class LoadedDictionary(
    val trie: Trie,
    val forms: Map<Int, List<WordForm>>,
    /** Lower-case learned spellings in the trie that no bundled list holds: the user's own words. */
    val ownWords: Set<String> = emptySet(),
) {
    /** Upstream Kinetica's name for [ownWords]. */
    val learned: Set<String> get() = ownWords
}

/**
 * Parses the bundled text assets into the runtime structures. Runs once on a
 * background thread at IME startup (~300 ms for 47k words + 100k bigrams).
 */
object DictionaryLoader {

    /**
     * The capital a learned word is written with, and its votes (`UserWord.caseVotes`). A case set
     * by hand is [locked]; its display may be the lowercase word, which then leads over any capital.
     */
    data class LearnedCase(val display: String, val votes: Int) {
        val locked: Boolean get() = votes == KineticaConstants.CASE_VOTES_LOCKED

        /**
         * Where [display] stands against its word's other spellings (upstream Kinetica 4.0). A word
         * the bundled list holds lowercase ([listWord]) needs more votes to lead, and is offered second
         * below that: one stray capital pair (a label, a title) must not capitalize a common word.
         */
        fun tier(listWord: Boolean): CapitalTier = when {
            locked -> CapitalTier.LEADS
            votes >= if (listWord) KineticaConstants.LEARNED_CAPITAL_LIST_MIN_VOTES else KineticaConstants.LEARNED_CAPITAL_MIN_VOTES ->
                CapitalTier.LEADS
            listWord && votes >= KineticaConstants.LEARNED_CAPITAL_MIN_VOTES -> CapitalTier.SECOND
            else -> CapitalTier.NONE
        }
    }

    /** A learned capital leads its word, is offered behind its lowercase, or is not offered. */
    enum class CapitalTier { LEADS, SECOND, NONE }

    /** Stored votes read back from a file: a lock kept, anything else clamped to the range. */
    fun storedCaseVotes(votes: Int): Int =
        if (votes == KineticaConstants.CASE_VOTES_LOCKED) votes else votes.coerceIn(KineticaConstants.CASE_VOTES_LOW, KineticaConstants.CASE_VOTES_HIGH)

    /**
     * Lines of "word&lt;TAB&gt;count". Invalid lines are skipped, not fatal.
     *
     * [blocked] holds lower-cased spellings the user never wants offered. They are dropped before
     * folding and before the trie is built, so a blocked word leaves no node and cannot be decoded,
     * completed or suggested. The block covers [extraWords] too, since a word typed often enough
     * comes back through them.
     *
     * [spellingSwaps] maps a spelling to the one the user prefers, US to UK for British English.
     * Both spellings are in the list, so their counts are exchanged. A swap, not a multiplier: the
     * measured ratios run 1.0x to 4.2x, so no one constant serves both "realise" and "catalogue",
     * and an exchange leaves the frequency distribution that cross-language auto-detect compares
     * untouched.
     */
    fun load(
        reader: BufferedReader,
        extraWords: List<Pair<String, Int>> = emptyList(),
        blocked: Set<String> = emptySet(),
        spellingSwaps: Map<String, String> = emptyMap(),
        alphabet: Alphabet = Alphabet.LATIN,
        newWordMinWeight: Int = 0,
        cases: Map<String, LearnedCase> = emptyMap(),
        vocabulary: Collection<String> = emptyList(),
    ): LoadedDictionary {
        // Duplicate displays (corpus word also in the user dictionary) merge
        // by summing counts, so personal use adds to corpus evidence.
        val countByDisplay = LinkedHashMap<String, Int>(50_000 + extraWords.size)
        reader.forEachLine { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) return@forEachLine
            val count = line.substring(tab + 1).trim().toIntOrNull() ?: return@forEachLine
            val word = line.substring(0, tab)
            if (word.lowercase() in blocked) return@forEachLine
            countByDisplay[word] = (countByDisplay[word] ?: 0) + count
        }
        // A learned spelling that only leaves the accents off a bundled word is not merged: as a
        // form it would outrank the word it misspells, and the bundled lists drop theirs for the
        // same reason. Rows learned earlier stay in the database and no longer reach the trie.
        // Likewise a learned contraction with its apostrophe left off ("dont", "cant") when the
        // bundled list holds the contraction and not the plain spelling: merged, it would stop the
        // typed letters from being corrected to the contraction.
        val bundledSpellings = HashSet<String>()
        val bundledKeys = HashSet<String>()
        val bundledUnapostrophed = HashSet<String>()
        // Each lowercase spelling's bundled spellings, `haus` -> [Haus], for the capital rules.
        val bundledCases = HashMap<String, MutableList<String>>()
        if (extraWords.isNotEmpty()) {
            for (w in countByDisplay.keys) {
                val lower = w.lowercase()
                bundledSpellings.add(lower)
                bundledKeys.add(AccentFolder.fold(w))
                if ('\'' in lower) bundledUnapostrophed.add(lower.replace("'", ""))
                bundledCases.getOrPut(lower) { ArrayList(1) }.add(w)
            }
        }
        val ownWords = HashSet<String>()
        // The bundled list's largest count, before personal counts join it, for the capital rule.
        val bundledMax = if (extraWords.isEmpty()) 1L else (countByDisplay.values.maxOrNull() ?: 1).toLong()
        for ((word, count) in extraWords) {
            val lower = word.lowercase()
            if (lower in blocked) continue
            if (AccentFolder.fold(lower) == lower && lower !in bundledSpellings && lower in bundledKeys) continue
            if (lower !in bundledSpellings && lower in bundledUnapostrophed) continue
            // A spelling the list lacks is a new word: it waits for [newWordMinWeight].
            if (count < newWordMinWeight && lower !in bundledSpellings) continue
            if (lower !in bundledSpellings) ownWords.add(lower)
            val variants = bundledCases[lower].orEmpty()
            val case = cases[lower]?.takeIf {
                it.display.lowercase() == lower && (it.locked || !commonLowercase(countByDisplay[lower], bundledMax))
            }
            val tier = case?.tier(listWord = lower in variants) ?: CapitalTier.NONE
            val target = when {
                // The user's settled capital leads: one count above the strongest spelling of the
                // word, which stays behind it as a form, so `mark` is still offered under `Mark`.
                tier == CapitalTier.LEADS && case != null -> {
                    val strongest = variants.maxOfOrNull { countByDisplay[it] ?: 0 } ?: 0
                    val lead = maxOf(countByDisplay[case.display] ?: 0, strongest) + count
                    countByDisplay[case.display] = lead
                    // On a list's scale one learned count is no frequency byte: `Will` would tie
                    // `will`. The other spellings go behind it, as a second capital goes behind.
                    val behind = (lead * KineticaConstants.LEARNED_CAPITAL_SECOND_SHARE).toInt()
                    for (v in variants) if (v != case.display) countByDisplay[v] = minOf(countByDisplay[v] ?: 0, behind)
                    continue
                }
                // A list word's capital short of its bar: the count stays on the lowercase, the
                // capital goes in behind it, so a pick of either is a vote that moves them.
                tier == CapitalTier.SECOND && case != null -> {
                    val lowercase = (countByDisplay[lower] ?: 0) + count
                    countByDisplay[lower] = lowercase
                    val second = (lowercase * KineticaConstants.LEARNED_CAPITAL_SECOND_SHARE).toInt()
                    countByDisplay[case.display] = maxOf(countByDisplay[case.display] ?: 0, second)
                    continue
                }
                // Learned lowercase, held only with a capital, a German noun: the count goes to
                // the capital. As a lowercase form of its own, two commits put `mitwirkung`
                // ahead of `Mitwirkung`.
                variants.isNotEmpty() && lower !in variants -> variants.maxBy { countByDisplay[it] ?: 0 }
                else -> word
            }
            countByDisplay[target] = (countByDisplay[target] ?: 0) + count
        }

        if (vocabulary.isNotEmpty()) addVocabulary(countByDisplay, vocabulary, blocked)

        // After both sources are counted, so a personal commit of either spelling is exchanged
        // too. Only when the preferred spelling trails: four pairs already have it ahead
        // ("dialogue" 5 975 against "dialog" 399), and swapping those would demote it.
        for ((from, to) in spellingSwaps) {
            val fromCount = countByDisplay[from] ?: continue
            val toCount = countByDisplay[to] ?: continue
            if (fromCount <= toCount) continue
            countByDisplay[from] = toCount
            countByDisplay[to] = fromCount
        }

        val byFolded = LinkedHashMap<String, ArrayList<Pair<String, Int>>>(countByDisplay.size)
        for ((word, count) in countByDisplay) {
            byFolded.getOrPut(AccentFolder.fold(word)) { ArrayList(1) }.add(word to count)
        }

        // The trie node carries the strongest variant's count; weaker variants
        // keep their own quantized frequency in the forms table.
        var maxCount = 1L
        val trieInput = ArrayList<Pair<String, Int>>(byFolded.size)
        for ((folded, variants) in byFolded) {
            val top = variants.maxOf { it.second }
            trieInput.add(folded to top)
            maxCount = max(maxCount, top.toLong())
        }
        val trie = Trie.build(trieInput, alphabet)

        val forms = HashMap<Int, List<WordForm>>()
        for ((folded, variants) in byFolded) {
            if (variants.size == 1 && variants[0].first == folded) continue
            val node = trie.nodeFor(folded)
            if (node == -1) continue    // dropped at build (length/charset)
            forms[node] = variants
                .sortedByDescending { it.second }
                .map { WordForm(it.first, Trie.freqByteFor(it.second, maxCount)) }
        }
        return LoadedDictionary(trie, forms, ownWords)
    }

    /**
     * Words from outside the keyboard (the phone's user dictionary, contact names) that no list
     * spells yet, each at [KineticaConstants.SYSTEM_WORD_WEIGHT]: decodable from the first
     * swipe, ranked like a word typed a few times. A spelling the lists already hold in any
     * case is left alone, so "Will" in an address book never shadows "will", and the accent and
     * apostrophe rules for learned words apply here too.
     */
    private fun addVocabulary(counts: LinkedHashMap<String, Int>, vocabulary: Collection<String>, blocked: Set<String>) {
        val spellings = HashSet<String>(counts.size * 2)
        val keys = HashSet<String>(counts.size * 2)
        val unapostrophed = HashSet<String>()
        for (w in counts.keys) {
            val lower = w.lowercase()
            spellings.add(lower)
            keys.add(AccentFolder.fold(lower))
            if ('\'' in lower) unapostrophed.add(lower.replace("'", ""))
        }
        for (word in vocabulary) {
            val lower = word.lowercase()
            if (lower in blocked || lower in spellings || lower in unapostrophed) continue
            if (AccentFolder.fold(lower) == lower && lower in keys) continue
            spellings.add(lower)
            counts[word] = KineticaConstants.SYSTEM_WORD_WEIGHT
        }
    }

    /**
     * Lines of "from<TAB>to", the spelling pair list for [load]'s spellingSwaps. Invalid lines are
     * skipped, not fatal, as in the wordlist parser.
     */
    fun loadSpellingSwaps(reader: BufferedReader): Map<String, String> {
        val out = LinkedHashMap<String, String>(200)
        reader.forEachLine { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0 || tab == line.length - 1) return@forEachLine
            val from = line.substring(0, tab).trim()
            val to = line.substring(tab + 1).trim()
            if (from.isEmpty() || to.isEmpty() || from == to) return@forEachLine
            out[from] = to
        }
        return out
    }

    /**
     * Whether a bundled lowercase spelling counted [count] of [maxCount] is too common to take a
     * learned capital ([KineticaConstants.LEARNED_CAPITAL_MAX_FREQ_BYTE]).
     */
    private fun commonLowercase(count: Int?, maxCount: Long): Boolean =
        count != null && Trie.freqByteFor(count, maxCount) >= KineticaConstants.LEARNED_CAPITAL_MAX_FREQ_BYTE

    /**
     * The learned capitals among user rows (word, display, votes), keyed by the lowercase word,
     * for [load]'s cases. A row with no capital is left out.
     */
    fun learnedCases(rows: List<Triple<String, String?, Int>>): Map<String, LearnedCase> {
        val out = HashMap<String, LearnedCase>()
        for ((word, display, votes) in rows) if (display != null) out[word] = LearnedCase(display, votes)
        return out
    }

    /**
     * Raw per-user commit counts (word -> count) filtered by the personal merge floor and scaled
     * for [load]'s extraWords. Rows below PERSONAL_MERGE_MIN_COUNT, including rows de-reinforced
     * to zero, never reach the trie; see the constant's rationale.
     */
    /**
     * [load]'s newWordMinWeight for [userWordsForMerge] rows: a learned word no bundled list
     * spells merges only at [KineticaConstants.NEW_WORD_MERGE_MIN_COUNT] commits.
     */
    const val NEW_WORD_MIN_WEIGHT = KineticaConstants.NEW_WORD_MERGE_MIN_COUNT * KineticaConstants.USER_FREQ_SCALE

    fun userWordsForMerge(rows: List<Pair<String, Int>>): List<Pair<String, Int>> =
        rows.filter { it.second >= KineticaConstants.PERSONAL_MERGE_MIN_COUNT }
            .map { it.first to it.second * KineticaConstants.USER_FREQ_SCALE }

    /** Legacy entry point for callers that only need the trie. */
    fun loadWordlist(
        reader: BufferedReader,
        extraWords: List<Pair<String, Int>> = emptyList(),
        blocked: Set<String> = emptySet(),
    ): Trie = load(reader, extraWords, blocked).trie

    /**
     * Lines of "w1&lt;TAB&gt;w2&lt;TAB&gt;count". Counts exceed Int range ("of the" in a
     * web corpus), hence Long. Pairs with endpoints missing from [trie] are
     * dropped: the table is keyed on trie node ids. Endpoints fold like
     * wordlist entries so accented Italian bigrams resolve; [BigramTable]
     * combines counts for spellings that resolve to the same pair.
     */
    fun loadBigrams(reader: BufferedReader, trie: Trie): BigramTable {
        val entries = ArrayList<Triple<Int, Int, Long>>(100_000)
        reader.forEachLine { line ->
            val t1 = line.indexOf('\t')
            if (t1 <= 0) return@forEachLine
            val t2 = line.indexOf('\t', t1 + 1)
            if (t2 <= t1 + 1) return@forEachLine
            val count = line.substring(t2 + 1).trim().toLongOrNull() ?: return@forEachLine
            val prevId = trie.nodeFor(AccentFolder.fold(line.substring(0, t1)))
            if (prevId == -1) return@forEachLine
            val nextId = trie.nodeFor(AccentFolder.fold(line.substring(t1 + 1, t2)))
            if (nextId == -1) return@forEachLine
            entries.add(Triple(prevId, nextId, count))
        }
        return BigramTable.build(entries)
    }

    /**
     * Lines of "w1&lt;TAB&gt;w2&lt;TAB&gt;w3&lt;TAB&gt;count", keyed and folded like [loadBigrams];
     * triples with any word missing from [trie] are dropped.
     */
    fun loadTrigrams(reader: BufferedReader, trie: Trie): TrigramTable {
        val entries = ArrayList<IntArray>(120_000)
        val counts = ArrayList<Long>(120_000)
        reader.forEachLine { line ->
            val f = line.split('\t')
            if (f.size != 4) return@forEachLine
            val count = f[3].trim().toLongOrNull() ?: return@forEachLine
            val ids = IntArray(3) { trie.nodeFor(AccentFolder.fold(f[it])) }
            if (ids.any { it == -1 }) return@forEachLine
            entries.add(ids)
            counts.add(count)
        }
        return TrigramTable.build(entries, counts.toLongArray())
    }
}
