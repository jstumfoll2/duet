package com.kinetica.keyboard.engine

/**
 * Tunable constants for the gesture and prediction core.
 *
 * All geometric values are in key-width units (kw): pixel distances divided by
 * the current key width. This keeps thresholds meaningful across densities,
 * keyboard heights, and layout modes. Time values are milliseconds.
 */
object KineticaConstants {
    // Tap vs swipe classification.
    const val TAP_MAX_MS = 150L
    const val TAP_MAX_DISP_DP = 12f

    /**
     * Drift a held chord trigger may make once its chord labels show, before it counts as
     * moved. Twice [TAP_MAX_DISP_DP], so a resting thumb keeps them; under the 30 dp `?123`
     * slide, so that slide still reads as one. Reasoned, not measured: a moved trigger was not
     * traced before this value.
     */
    const val CHORD_HOLD_WIGGLE_DP = 24f

    /**
     * A touch held still this long while the other thumb typed is a resting finger, dropped at
     * its lift instead of joining the word as a letter. Four times a typing tap's ~100 ms, and
     * past the 150 ms of [TAP_MAX_MS] that marks a deliberate press. Reasoned, not measured.
     */
    const val RESTING_FINGER_MIN_MS = 400L

    /**
     * The arc a swipe piece must carry before it has to spell two letters; a shorter piece, such
     * as a flick, spells one (`Matcher.buildSegment`).
     *
     * 1.8 is a peak: corpus top-1 is 149 at 1.5, 159 at 1.8 and 152 at 2.2, where two goldens
     * fail. 48 of 9 408 captured leads change, none to empty, nineteen of them `keys` no longer
     * losing to names the finger never touched (`kyra`, `jessy`). Equal to R_INNER_KW by
     * coincidence, not derivation.
     */
    const val MIN_SWIPE_ARC_KW = 1.8f

    // Path matching.
    const val RESAMPLE_N = 32
    const val DTW_BAND_R = 4
    const val DTW_ENDPOINT_WEIGHT = 2f

    // Candidate pruning. The endpoint radius covers the key and its neighbours; the inner radius
    // is looser because mid-gesture accuracy is lower.
    // Do not widen the endpoint radius: at 1.8 it turns 149 empty decodes into words but top-1
    // falls 246 -> 183 and five goldens fail, because the intended words are found and then
    // buried under new competitors.
    const val R_ENDPOINT_KW = 1.4f
    const val R_INNER_KW = 1.8f
    // How far the path must leave a key and come back for the return to count as a second visit
    // (Matcher.collectPasses). Leaving R_INNER_KW alone misses every out-and-back to an adjacent
    // key (1.0 kw), and `vedere` decoded empty on 2 of 3 real gestures.
    // 0.7 is the 1.0 kw hop minus 0.3 kw for resampling, which finds an apex only to within half
    // a step, and for a finger rounding its turns; at 2.3x DWELL_RADIUS_KW jitter cannot make a
    // pass. On the top 20k words per language it recovers 112 / 87 / 105 of 114 / 87 / 108
    // unspellable it / en / es words for +2.8% passes. 0.9 loses the clean `vedere` path; 0.5
    // recovers four more words but nearly doubles the added passes.
    const val PASS_SPLIT_PROMINENCE_KW = 0.7f
    // How far back along the path a segment's next letter may be found, in resample indices out
    // of RESAMPLE_N, so a fraction of the piece whatever its length. A segment's lastIdx starts
    // at -MONOTONE_SLACK, so this governs consecutive letters only.
    // `here` needs it: `r` is 1.0 kw from `e`, inside R_INNER_KW, so the path never leaves `e`'s
    // disc, `e` gets one pass at its closest approach, and the second `e` must be found before
    // `r`'s index. Corpus top-1 is 236 at 8 and 246 at 18, flat up to 32; 73 of 4 722 leads
    // change, none to empty, mostly `he` -> `here` and `the` -> `there`. No golden moves at any
    // value. p99 decode 1.20 -> 1.43 ms.
    // Lowering PASS_SPLIT_PROMINENCE_KW instead breaks
    // PassRunSplitTest.preciseShortReversalKeepsOnePassPerVisit at every value from 0.5 down.
    const val MONOTONE_SLACK = 18
    // The longest word learned, decoded or held in a trie, in letters. German compounds in
    // ordinary writing run into the high 30s. At 40, 203 learned words of 16 to 40 letters all lead
    // from taps and from pieces of up to 12 letters; at 24 none past 24 did. The trie's field holds
    // 63. The asset generator and DictionaryMerger keep their own 20.
    const val MAX_WORD_LEN = 40
    // The most words an on-device import adds to a bundled list, the strongest kept (upstream 4.0).
    // A load's peak runs 3-5x what it keeps: a German list of 120 000 rows beside bundled it and en
    // reloads in 84.5 MB (upstream HeapProbe), a third of a 256 MB heap; 400 000 rows need 283 MB.
    const val IMPORT_MAX_ADDED_ROWS = 70_000
    // Candidate budget per Search pass, counting words that reach the heap. It feeds the
    // root-fairness slicing in WordPredictor.descend: the nearest-start subtree gets half and the
    // other admissible starts share the rest, so a deep word behind a frequent sibling (`cuñado`
    // behind co-/con-) is not starved. 800 keeps the nearest share at the old whole budget of 400.
    // Counting words walked instead spent 499 of 533 units on `parlare`'s path on words the DTW
    // abandon rejected, and `parlare` itself, at d=0.000, was never reached.
    const val MAX_CANDIDATES = 800
    // Ceiling on search work: one unit per emit call, whether or not the word survives the
    // abandon prunes, so MAX_CANDIDATES counts candidates only.
    // 4000 is a runaway backstop, not a tuning knob: the `parlare` search exhausts the admissible
    // trie by itself after 853 attempts. Refused: an even share per sibling prefix starves deep
    // words (`computer`, `interessante`, `cuñado`), and a seed pass per second letter costs +16%
    // emits and fixes nothing, since a deep word needs breadth at every level.
    const val MAX_EMIT_ATTEMPTS = 4000
    // Decode heap size: two suggestion-bar pages of 5 zones. A larger K lowers the heap minimum
    // and weakens the DTW early-abandon budget, so re-check decodeLatencyIsBounded when it moves.
    const val TOP_K = 10

    /**
     * What a reading WITHOUT an apostrophe keeps of its score when the word was marked as
     * wanting one: the swipe went out to the apostrophe key, or that key was tapped while
     * the word was being swiped (WordPredictor.preferApostrophe). Low enough that "we're"
     * at its corpus frequency clears "were" at 3x its frequency; not zero, so a mark on a
     * word with no apostrophe spelling leaves the list in its old order.
     */
    const val APOSTROPHE_MISS_KEEP = 0.1f

    /**
     * A doubled letter held on mid-swipe (see [HeldDoubles]): a contact this long on an
     * interior key, or [HELD_DOUBLE_END_MS] on the swipe's last key, marks that letter as
     * doubled, and each reading that doubles it scores [HELD_DOUBLE_BOOST] times. Readings that
     * double nothing held keep their score; a reading one letter short of a doubled word also
     * offers that word. A boost of 1 turns it off.
     *
     * Replay of the developer's four batches (4,127 labelled words, 620 with a double, 2026-10-08):
     * boost 2 gained `weed` and lost `dance` (to `darkness`); 3 also lost `matter` to `marr`;
     * a last-key 120 ms gained `uhh` but lost three words. Charging unheld doubles 0.5 took the
     * double-letter bucket from 496 to 268 top-1, so a missing hold is never charged.
     */
    const val HELD_DOUBLE_MS = 250L
    const val HELD_DOUBLE_END_MS = 150L
    const val HELD_DOUBLE_BOOST = 2f

    /**
     * A stop on a key while the other thumb is down counts only for the time the other thumb was
     * up. Before, any overlap disqualified it, so "starring" (r held 240 ms, then 210 ms more
     * while the right thumb drew "in") read as "staring" four times on 2026-10-19. Replay over
     * all nine batches (5,385 words, 2026-10-19): +6 (starring twice, filled, lobby, deeper,
     * off) and -3 (passion, period, crying), double-letter bucket 77.8% to 78.3%.
     */
    const val HELD_DOUBLE_FREE_TIME = true

    /**
     * Share of the learned per-thumb, per-key touch offset ([TouchModel]) applied to a tap before
     * decoding. Swept on the developer's traces with the model learning online, line by line.
     */
    const val TOUCH_MODEL_STRENGTH = 1f

    /**
     * Share of the learned per-key aim offset ([AimModel]) the decoder's board is moved by; 0 is
     * off. Learning online over all 17 trace batches (2026-11-10), on the lines with a true
     * label (practice prompts and words the user corrected): top-1 59.3% off, 61.4% at 0.5,
     * 63.1% at 1; practice prompts alone 70.1 to 72.3%. The all-lines figure is level (81.0 to
     * 80.9%), as it must be when three labels in four are the decoder's own commits.
     */
    const val AIM_MODEL_STRENGTH = 1f

    /**
     * Whether two-thumb overlapped input is decoded on one timeline
     * ([Interleave]). Measured end to end on the developer's practice traces
     * (replay harness, 2026-10-02): words with two swipes overlapping in time
     * went from 38.7% to 77.4% top-1 on the tuning batch and from 51.4% to
     * 80.0% on the held-out batch; all words 55.3% to 66.8% and 61.3% to
     * 74.2%. Single-swipe words are untouched (the reading needs two swipes).
     */
    const val INTERLEAVE_ENABLED = true

    /** Interleaved hits kept by fit and frequency before bigram and personal boosts rerank them. */
    const val INTERLEAVE_KEEP = 60

    /**
     * Interleaved scores times this compete with cut-and-merge scores word by
     * word. 0.5 was best of 0.3/0.5/1/2 on the tuning batch and held out.
     */
    const val INTERLEAVE_WEIGHT = 0.5f

    // Ideal-path length band relative to the observed arc length L:
    // accepted words satisfy 0.5*L - 1 <= idealLen <= 1.5*L + 1 (kw).
    const val LEN_BAND_LO = 0.5f
    const val LEN_BAND_HI = 1.5f
    const val LEN_BAND_MARGIN_KW = 1.0f

    /**
     * A long one-piece stroke read as a word whose ideal path covers only part of it: the band's
     * lower edge as a charge. Below UNCUT_SHORT_RATIO of the arc the reading keeps
     * (ratio / UNCUT_SHORT_RATIO) ^ UNCUT_SHORT_POWER; under UNCUT_SHORT_ARC_KW nothing is
     * charged, since a short word drawn short sits under the ratio as often as not.
     * Words of 10+ letters in one stroke, replayed: first try 6 to 22 of 43 rebuilt through key
     * centres, 8 to 14 of 18 drawn from their own points, no row lost; 206 of 12 396 corpus
     * leads move, none to a shorter word. Targets drawn over 18 kw keep at least 0.87.
     */
    // Duet: named UNCUT_* because Duet's own [shortReadingKeep] (12 kw, cut pieces too) kept its
    // name. Both stay on: without this one the long-stroke cap lets `connie` lead `computer`.
    const val UNCUT_SHORT_ARC_KW = 18f
    const val UNCUT_SHORT_RATIO = 0.9f
    const val UNCUT_SHORT_POWER = 2f

    /** Score factor for a reading of ideal length [idealKw] over a piece of [arcKw]. */
    fun uncutShortKeep(idealKw: Float, arcKw: Float): Float {
        if (arcKw < UNCUT_SHORT_ARC_KW) return 1f
        val r = idealKw / arcKw / UNCUT_SHORT_RATIO
        return if (r >= 1f) 1f else Math.pow(r.toDouble(), UNCUT_SHORT_POWER.toDouble()).toFloat()
    }

    // Fuzzy tap fallback (adjacent-key typos) and transposition alternatives.
    // Radius: a tap on the next key lands past 1 kw on the phone's board; three traced
    // two-thumb rows need 1.01-1.03 and move no corpus lead. 1.25 loses a traced row.
    const val FUZZY_TAP_RADIUS_KW = 1.1f

    // Tap calibration (upstream Kinetica 3.3, TapCalibration).
    /** Taps a key's own offset is weighed against its thumb's mean: a key typed three times keeps 60% of its own. */
    const val TAP_CALIBRATION_PRIOR_TAPS = 2f

    /** Largest offset a tap calibration gives a key, kw: a moved key never covers its neighbour's centre. */
    const val TAP_CALIBRATION_CAP_KW = 0.5f

    /** A calibration press that slid no further than this, kw, counts as a tap where it landed. */
    const val TAP_CALIBRATION_SLIDE_KW = 0.5f

    /** How far a letter's centre may move, kw, and a calibration made on the board still be read. */
    const val TAP_CALIBRATION_BOARD_KW = 0.1f

    /** How much the key width in dp may change and a calibration still be read. */
    const val TAP_CALIBRATION_BOARD_WIDTH_RATIO = 0.1f

    /** Kept taps per bucket of the live check that stops a calibration losing taps on real typing. */
    const val TAP_CALIBRATION_CHECK_TAPS = 200
    const val FUZZY_TAP_LAMBDA = 0.15f
    const val TRANSPOSE_PENALTY = 0.15f

    /**
     * A tap whose neighbour's centre is at most this much farther than its own key's also
     * reads as that neighbour, at the fuzzy charge, even when the heap is full. 0 is off.
     */
    const val EDGE_TAP_GAP_KW = 0.3f

    /**
     * A tapped word followed by a swipe ends at the swipe when the two words read this many
     * times better than the one word (see PeckSplit), unless the swipe followed the taps at
     * once ([PECK_SPLIT_QUICK_GAP_MS]). Twelve batches (2026-10-20), with the space after a
     * tapped word left out of 646 pairs and 881 real tap-then-swipe words: one ratio of 2
     * split 466 pairs right and lost 21 real words; 1.25 here and 3 for a quick swipe split
     * 495 and lose the same 21. Owner report: two words were still read as one too often.
     * With [BoundaryModel] on, its fitted model decides instead (#67).
     */
    const val PECK_SPLIT_RATIO = 1.25f

    /**
     * The ratio for a swipe that began less than [PECK_SPLIT_QUICK_GAP_MS] after the last tap
     * lifted. Real tap-then-swipe words begin their swipe a median 51 ms after the last tap
     * (three quarters within 117 ms); the pairs a space was left out of, at least 200 ms in
     * nine out of ten.
     */
    const val PECK_SPLIT_QUICK_RATIO = 3f
    const val PECK_SPLIT_QUICK_GAP_MS = 100L

    /**
     * The most a tapped word's score counts for in [PECK_SPLIT_RATIO]'s test. Eleven batches:
     * the cap keeps `a` plus `low` as `allow` (all 3 cases from Jason's phone, where `a`
     * scored 1.5 to 4.0), splits 451 of the 595 left-out spaces against 466 without it, and
     * loses 20 of 809 real tap-then-swipe words against 22.
     */
    const val PECK_SPLIT_TAP_CAP = 1f

    /**
     * How many times one word's score two words must beat when an automatic space was taken
     * back and the word ends (PeckSplit.readRejoin). Twelve batches (2026-10-21), each word with
     * the next word's tokens typed onto its seeded taps (5,801 that should split), and each
     * tapped word cut where its head is a word (1,537 that should join): 1.25 keeps 1,517 joins
     * and splits 1,552 of 1,703 tapped and 4,003 of 4,098 swiped next words. At 1 it keeps 1,487
     * joins; at 1.5, 1,529 joins and 3,959 swiped splits. Retraction alone joined all of them.
     * With [BoundaryModel] on, its fitted model decides instead (#67).
     */
    const val REJOIN_SPLIT_RATIO = 1.25f

    /**
     * How strongly the bundled pairs must hold two words as following one another for tapped
     * letters with no space to be split into them (WordPredictor.spaceSplit). Eleven batches
     * hold five such commits that split at all: `howto` 255, `aslong` 199, `tofeel` 142 (three
     * times), `readme` 130 and `couldthat` 126. Between `tofeel` and `readme`, which was meant.
     */
    const val SPACE_SPLIT_MIN_PAIR_BYTE = 136

    /**
     * A pause before a letter of tapped letters with no space that marks a new word there
     * (WordPredictor.spaceSplit, issue #64): at least this long, and
     * [SPACE_SPLIT_PAUSE_FACTOR] times the median of the word's other pauses. Thirteen batches
     * (2026-10-21): committed as one word and split on a pause, `crookedbe` (850 ms against a
     * median 92), `googlephotos` and `orswipe`; none that was meant as one word. The buffers
     * dropped unfinished add `peckor`, and `tyer`, `revan` and `minmona`, pauses mid-word, which
     * the short-piece rule below refuses.
     */
    const val SPACE_SPLIT_PAUSE_MS = 250L
    const val SPACE_SPLIT_PAUSE_FACTOR = 3f

    /**
     * A piece of a cut made on a pause alone shorter than [SPACE_SPLIT_PAUSE_SHORT_LEN] letters
     * must be at least this common (frequency byte): `or` 208, `be` 226, `the` 251 pass; `ty`
     * 130, `re` 149, `min` 129, `bit` 185 do not.
     */
    const val SPACE_SPLIT_PAUSE_SHORT_LEN = 4
    const val SPACE_SPLIT_PAUSE_SHORT_MIN_FREQ_BYTE = 200

    /** Pauses this short are seeded taps of a reopened word, not the user's timing. */
    const val SPACE_SPLIT_SEEDED_MS = 3L

    /**
     * Tap charge, in kw, for a skipped stray tap or an untapped letter. 0.5 fixes 1 035 of
     * 2 008 dropped taps and 1 764 of 2 008 stray ones and changes no captured commit or lead
     * but 19 empty decodes; 0.25 cost three autocorrections. Negative: off.
     */
    const val TAP_EDIT_PEN_KW = 0.5f

    /** Fewest taps before one may be skipped or a letter added: a short word has too many neighbours. Reasoned, not swept. */
    const val TAP_EDIT_MIN_TAPS = 5

    // Live tap-typing completions (pick-only): once the exact all-anchor pass has consumed every
    // tapped letter, the search keeps descending and emits longer words as Source.COMPLETION.
    // Only the exact pass completes: completing fuzzy or transposed prefixes would dress typos up
    // as confident words.
    // Below 2 tapped letters a prefix matches too much of the dictionary to rank; one tap would
    // complete to thousands of words and bury the one-letter words.
    const val COMPLETION_MIN_PREFIX = 2
    // 8 extra letters on a 2-letter prefix reaches 10-letter words; longer completions are rarely
    // picked before the user types on, and subtree fan-out grows with every level
    // (MAX_CANDIDATES still bounds emission per pass). A learned word past it is walked on its
    // own, without the fan-out: one typed at least PERSONAL_MERGE_MIN_COUNT times completes at
    // any length.
    const val COMPLETION_MAX_EXTRA = 8
    // Additive dTotal per completed letter. Any positive value keeps a typed word ahead of its own
    // extensions; 0.25 is above a worst-case fuzzy substitution (FUZZY_TAP_LAMBDA * 1.1 kw = 0.165),
    // so an adjacent-key correction of similar frequency outranks a completion of the same length
    // and only much more frequent words complete past it.
    const val COMPLETION_PENALTY_PER_LETTER = 0.25f

    // Dual-stream merge ambiguity generators. Two thumbs starting closer than this are read in
    // either order. Two-letter words typed a thumb each start 78-110 ms apart; at 100 those
    // 100 ms or more apart keep their time order: scripted rows +4 -0 (`who`, `di`, `ma` x2),
    // 45 of 12 396 corpus leads move, 14 to the word kept, 1 away. At 90 and below a 93 ms
    // `ne` (a tap, then a press that drifted) reads `me`; 120 left `who` as `how`.
    const val ORDER_AMBIG_MS = 100L
    const val SPLIT_MARGIN_MS = 80L
    /** A swipe still within this of its first sample is parked on its first key. */
    const val PARK_RADIUS_KW = 0.35f
    /** How long a thumb must rest on its first key for a tap during the rest to cut the swipe. */
    const val PARK_MIN_MS = 150L

    // "Suggest less" on the bar's word menu: each step multiplies the word's score by this, so
    // two steps quarter it. Capped so a word can always be brought back with a few "more"s.
    const val DOWNRANK_FACTOR = 0.5f
    const val DOWNRANK_MAX_STEPS = 6
    const val MIN_SPLIT_HALF_ARC_KW = 0.5f
    // Head trim for the second half of a split swipe, two roles:
    //   1. Fallback trim when the resume is one straight leg to the end: the half starts this far
    //      past the cut, so the tapped letter is consumed once, by the anchor (swipe h-e-l-o +
    //      tap l gives hel+l+o, not hel+l+lo).
    //   2. Travel a distance peak must clear to count as the first resumed letter, so the rest
    //      cluster at the cut is never read as a letter. splitSwipe resumes at the first interior
    //      distance-from-cut peak when there is one, which lets that letter pass the segment
    //      start-letter gate, and falls back to this trim otherwise.
    // Device sample jitter, which synthetic fixtures lack, may move the effective peak threshold.
    const val SPLIT_HEAD_TRIM_KW = 0.6f
    // Endpoint-trimmed resume (split variants V2/V3): a tap that lands before the intended letter
    // boundary leaves the second half several kw of repositioning travel (the reversal leg in
    // `quindi`), whose arc forces minLetters=2 and kills a single trailing letter. A no-turn
    // resume's letters are at its end, so these variants keep only the final approach: under
    // MIN_SWIPE_ARC_KW so one letter may close the half, and at least a key hop so DTW still sees
    // an approach direction.
    const val SPLIT_RESUME_TAIL_KW = 1.2f
    // Sequence budget for one buffer. A (tap, swipe) pair emits up to three split variants, so a
    // small cap can truncate the one carrying the word. Wrong variants find no words and cost
    // microseconds; the cap bounds worst-case decode work, so re-check decodeLatencyIsBounded
    // when it moves.
    // 14 is the bottom of a plateau: swipe+tap empty decodes read 23/405 at 12 and 20/405 from 14
    // to 24. Worst decode 1.32 ms.
    // Do not reallocate it per generator: generators fill in turn, and every reallocation tried
    // buys two or three multi-swipe buffers and loses four to seven swipes-only ones, whose
    // cross-swipe generator needs most of the budget.
    const val MAX_ALT_SEQUENCES = 14

    // Cross-stream boundaries one swipe may be cut at at once: 3 cuts = 4 pieces, enough for an
    // 8-letter word with letters alternating between thumbs. With one anchor per sequence a swipe
    // interrupted twice was cut once, and `cuando` could only spell c,u,n,a,d,o. Each cut
    // multiplies pieces and DTW work per candidate; the *LatencyIsBounded goldens gate a change.
    const val MAX_SPLIT_ANCHORS = 3

    /**
     * Cuts one search branch may hold open at once when the search places its own; distinct from
     * MAX_SPLIT_ANCHORS, which bounds what MergeAlternatives builds before anything knows the word.
     * A resumed tail can be cut too, so one swipe can give three pieces.
     *
     * Corpus top-1 is 236 at 1 and 247 at 2, 3 and 4: with one cut only one swipe per buffer can
     * be read in two pieces, and these words need both. 3 changes six leads instead of two, one of
     * them an empty decode turned into the proper noun `couwenberg`. Empty five-token decodes read
     * 81% at 2, 3 and 4 alike: admissibility stops them, not this bound. p99 decode 1.29 ms.
     */
    const val MAX_SEARCH_CUTS = 2

    /**
     * Where inside a held key a letter is timed when thumbs hand over: 0 at entry, 1 at exit.
     * Exit, because a thumb often reaches its next key before the other thumb has left the letter
     * that comes first: of 173 fully contacted two-thumb rows, exit puts 55 in order at 0 ms of
     * allowance and 111 at 50 ms, entry 53 and 90.
     */
    const val HANDOVER_CONTACT_FRACTION = 1.0f

    /**
     * A single sample step this long is traced as a pointer jump, diagnostic only. At about
     * 250 Hz a fast thumb moves under 0.1 kw per sample; a jump of this size means the pointer
     * changed finger or two touches merged. None occur in the captured corpus.
     */
    const val TELEPORT_STEP_KW = 1.5f

    /**
     * How far back in time the stream pass lets a hand-over between thumbs step, in ms. A
     * thumb often reaches its next letter before the other has left the one that comes
     * first. Corpus top-1 by allowance: 0 -> 277, 100 -> 286, 150 -> 299, 200 -> 315,
     * 300 -> 320; 200 is where the gain stops being mostly target words.
     */
    const val HANDOVER_ALLOWANCE_MS = 200L

    /**
     * The beam's hand-over past HANDOVER_ALLOWANCE_MS: charged instead of refused, up to this. A
     * thumb tapping beside a long stroke lands its letter well before the stroke reaches the one
     * before it. Traced two-thumb long words, first try: 39 of 69 refused, 43 at 400, 46 at 800,
     * flat past it. The stream pass keeps 200: 300 there loses rows.
     */
    const val HANDOVER_CHARGE_MAX_MS = 800L

    /**
     * Beam priority, in kw, per 100 ms a hand-over steps back past the allowance. 2.0 and 3.0
     * lose two traced gains; a flat charge for any step past it loses `improvvisamente`. Under
     * HANDOVER_KEEP_FLOOR, 1.0 held two traced `improvvisamente` behind the width at an early tap
     * though each outscored its lead: 0.9 reads them (+2 -0); 0.85 reads a third but drops a
     * corpus target from the list, 0.5 loses a corpus row. A reading pays at most
     * HANDOVER_CHARGE_CAP_KW in all.
     */
    const val HANDOVER_CHARGE_KW = 0.9f

    /**
     * Score factor per 100 ms a hand-over steps back past the allowance. Without it `who` reads
     * `how`, its tap 300 ms early; 0.8 loses a hand row, 0.5 four traced gains.
     */
    const val HANDOVER_CHARGE_KEEP = 0.6f

    /**
     * The least a reading's hand-overs keep of its score, together, however far back they step.
     * In a long two-thumb word a tap often lands 400-800 ms before the other thumb's stroke reaches
     * the letter before it, and the keep per 100 ms left such words 0.01-0.1 of their score. Traced
     * rows 547 to 575 (+28 -0), polyline 451 to 471 (+20 -0), corpus 432 to 433, hand rows and prose
     * kept words unchanged but one more kept; 0.6 on one hand-over loses a kept `praticamente`.
     */
    const val HANDOVER_KEEP_FLOOR = 0.5f

    /**
     * The most a reading's hand-overs add to its beam priority, together. Past HANDOVER_KEEP_FLOOR a far
     * step no longer costs score, but its charge still cut a reading that outscored its lead 2 to 1
     * (`improvvisamente`, a tap 768 ms back). Traced rows +3 -0, polyline +1 -0, corpus and hand rows
     * unchanged; 2.0 drops a corpus target from its list, 2.75 and up add no traced row.
     */
    const val HANDOVER_CHARGE_CAP_KW = 2.5f

    /** Hundreds of ms a hand-over steps back past HANDOVER_ALLOWANCE_MS, 0 inside it. */
    fun handoverExcess(backMs: Long): Float =
        if (backMs <= HANDOVER_ALLOWANCE_MS) 0f else (backMs - HANDOVER_ALLOWANCE_MS) / 100f

    /** Score factor for a hand-over stepping back [backMs]: 1 inside the allowance. */
    fun handoverKeep(backMs: Long): Float {
        val n = backMs - HANDOVER_ALLOWANCE_MS
        if (n <= 0L) return 1f
        if (n < HANDOVER_KEEPS.size) return HANDOVER_KEEPS[n.toInt()]
        return handoverKeepFormula(backMs)
    }

    private fun handoverKeepFormula(backMs: Long): Float =
        Math.pow(HANDOVER_CHARGE_KEEP.toDouble(), handoverExcess(backMs).toDouble()).toFloat()

    /**
     * [handoverKeep] per ms past the allowance, up to HANDOVER_CHARGE_MAX_MS, which the beam never
     * passes: read per child state, 0.6 ns on the JVM against 19 ns for `Math.pow` (upstream
     * Kinetica 3.2). Filled from the formula itself, so every entry is bit-identical to it.
     */
    private val HANDOVER_KEEPS = FloatArray((HANDOVER_CHARGE_MAX_MS - HANDOVER_ALLOWANCE_MS + 1).toInt()) { n ->
        if (n == 0) 1f else handoverKeepFormula(HANDOVER_ALLOWANCE_MS + n)
    }

    /**
     * The rescue pass runs when the lead's distance is over this, or nothing was
     * found. Infinite turns it off. The beam's dropped-tap run opens on the same lead
     * ([DROPPED_TAP_COST_KW]). 1.0 until the 20-batch replay of 2026-11-12: of 437 true-label
     * words the list never held, 55 would have scored into the first ten, most read only by
     * this pass. At 0.5: label in the first ten +21 -4 rows, lead +5 -3, all lines flat,
     * p95 +1 ms. 0.35 gains nothing more and loses 3 more rows. A var for the replay's --rescued.
     */
    @JvmField var RESCUE_MIN_LEAD_D = 0.5f

    /**
     * A list only the rescue pass found commits its lead when it fits within this. On the phone,
     * four right words sat pick-only at 0.48-0.63 and one wrong at 0.56; the corpus commits
     * nothing up to 0.8, and past 0.94 about as many wrong words as right.
     */
    const val RESCUE_COMMIT_D = 0.65f

    /**
     * And the lead is alone, or scores this many times the next word. 1.5 commits `minute` for
     * `minutes` at d 0.27; the phone's `improvvisamente` led its rival 2.5 to 1.
     */
    const val RESCUE_COMMIT_CLEAR = 2f

    /**
     * Score factor per gate the rescue relaxes. A factor, not a distance: past GEO_SATURATION_KW
     * a distance charge is flattened to nothing. Flat from 0.3 to 0.8; 0.6 keeps both gains on
     * the hand-checked rows.
     */
    const val RESCUE_GATE_KEEP = 0.6f

    /**
     * Descend steps for the rescue pass. 15 000 is the smallest budget that keeps every labelled
     * and hand-checked gain; the slowest phone decodes walked 20 000 on top of a full stream pass.
     */
    const val RESCUE_STEP_BUDGET = 15_000

    /**
     * Which search reads a swipe buffer: 1 the DFS passes, 2 the thumb-cursor beam
     * ([ThumbBeam]) alone, 3 the passes then the beam. 3 takes labelled top-1 336 -> 416 and
     * hand-checked 46 -> 64 with no golden moved; 2 alone is six times faster but empties 91 leads.
     */
    const val SEARCH_ENGINE = 3

    /** States the beam keeps per letter. */
    const val BEAM_WIDTH = 128

    /** Readings the beam may score, each a DTW over every swipe. */
    const val BEAM_MAX_ATTEMPTS = 300

    /** Beam priority per unit of -ln(best frequency below): pulls common subtrees forward. */
    const val BEAM_FREQ_WEIGHT = 0.5f

    /** Beam priority charge, in kw, for a DFS gate the reading breaks (start or end radius). */
    const val BEAM_GATE_COST = 0.5f

    /** Score factor per broken gate on a finished beam reading, as the rescue's. */
    const val BEAM_GATE_KEEP = 0.6f

    /**
     * Beam priority, in kw, for a tap read as no letter: a stray tap inside a long two-thumb word, read
     * in a run of its own when the lead fits worse than RESCUE_MIN_LEAD_D. Traced rows +11 -0, polyline
     * +8 -0, corpus +1 -0; prose kept words +3, rejected -3, fixed +1. Inside the one beam it lost rows
     * at every charge; on its own run 1.0 kw (keep 0.5) loses a polyline and a corpus row, 3.0 kw (keep
     * 0.1) gives up a traced row; a lead over 0.6 adds two traced rows and fires more often.
     */
    const val DROPPED_TAP_COST_KW = 2.0f

    /** Score factor on a reading that drops a tap, so it leads only a word the strokes fit far better. */
    const val DROPPED_TAP_KEEP = 0.25f

    /** New words the beam may add to the passes' list; the rest of the list keeps its order. */
    const val BEAM_MAX_NEW = 2

    /** Whether a beam reading is judged by the geometric term without its floor. */
    const val BEAM_UNSATURATED = true

    /**
     * Whether a beam letter whose earliest pass is too far back for the hand-over takes the next
     * pass of its key that is in time. A long stroke passes a key early and again later; the
     * earliest alone left 34 of 73 traced two-thumb long words with no reading at all. Traced rows
     * +8 -0, scripted +22 -0, corpus and hand unchanged; one polyline replay of a traced miss lost.
     */
    const val BEAM_PASS_IN_TIME = true

    /** Scoring attempts for the rescue pass, each one a DTW. 200 moves no labelled row; the slowest phone decode spent 800. */
    const val RESCUE_MAX_ATTEMPTS = 200

    /**
     * Descend steps the stream pass may take before it stops. 100 000 is the smallest budget
     * that moves no labelled row: JVM worst decode 18.5 -> 8.0 ms, one lead of 6 939 changed, a
     * garbage `cistifellea` to empty; 50 000 starts changing real words.
     */
    const val STREAM_SEARCH_STEP_BUDGET = 100_000

    /**
     * Skip a trie subtree whose longest word is shorter than the letters the unconsumed input
     * must still spell. Exact: the candidates are byte-identical either way.
     */
    const val LENGTH_BOUND_PRUNE = true

    /**
     * What a single tap costs when it stands for a doubled letter, in kw added to the reading's
     * distance; negative turns the allowance off. A tap consumes one letter, so without it
     * `ottima` from one `t` and `tutti` from two cannot be read at all. At 0.1 hand-checked
     * leads go 26 -> 34 and labelled top-1 321 -> 324, no word to empty; 0 doubles short tapped
     * words (`trace` -> `tracce` x18) and 0.3 gives the gain back.
     */
    const val DOUBLE_TAP_PEN_KW = 0.1f

    /**
     * Row pitch the centred landscape block is held at, the 1.50 kw of `TestData.qwertyGeometry`.
     * Pitch is not what costs a landscape decode under a real hand, key size is. The
     * split takes its width from the gap slider instead.
     */
    const val LANDSCAPE_ROW_PITCH_KW = 1.5f

    /**
     * Frequency bytes by which one lexicon must out-rank the other before a shared word is filed
     * there on frequency alone; closer than this the surrounding words decide. 18 is the lowest
     * value on the 18-25 plateau, 135 of 139 hand-labelled commits.
     */
    const val SHARED_WORD_FREQ_MARGIN = 18

    /**
     * When the stream pass runs: 0 never, 1 when the heap still has room, 3 always. Always
     * evicts good leads the way the cut pass did ungated: top-1 251 against 268 and
     * `keys` 45 -> 25.
     */
    @JvmField var STREAM_SEARCH_GATE = 1

    /**
     * Cuts one reading of the stream pass may place, over all its swipes together. 3 is the
     * smallest value holding the gain: top-1 291 at 2, 299 at 3, 300 at 4 (at 150 ms).
     */
    const val STREAM_SEARCH_MAX_CUTS = 3

    /**
     * The stream pass may also cut a thumb at its own key boundaries, where one of its letters
     * ends. The other thumb's events alone cannot separate `happens`' left-thumb `pp` from the
     * travel toward its `n`, and the lower length band then refuses the head: without these
     * cuts the pass lifts top-1 by 3, with them by 23.
     */
    const val STREAM_SEARCH_OWN_CUTS = true

    /**
     * A head cut at the end of one of the thumb's own keys must close on that key's letter:
     * the cut says that key was the thumb's last letter before the hand-over. It halves the
     * worst decode (54 -> 22 ms on the corpus) for 5 top-1 at 3 cuts.
     */
    const val STREAM_SEARCH_OWN_CUT_CLOSES_ON_KEY = true

    /**
     * ...or on any letter matched while the thumb was still on that key. A thumb turning at `o`
     * for `happens`' `pp` never touches `p`; the letter is read at the turn, inside `o`'s
     * contact, and the strict rule refused it on all three captured attempts.
     */
    const val STREAM_SEARCH_CLOSE_INSIDE_LAST_KEY = true

    /**
     * Cut times offered per swipe when the search places its own cuts: the other stream's events
     * inside the swipe, so on a two-thumb buffer one per contact the other thumb made. A tail is
     * offered the same list, filtered to its own span. Each is a branch walked, so this is the
     * latency knob of the pair; top-1 is 245 at 4 with one golden failing, 247 at 8 and 12.
     */
    const val MAX_SEARCH_CUT_TIMES = 8

    // Key-contact extraction hysteresis: the current key keeps ownership until
    // the pointer leaves its bounds inflated by this much (kills border jitter).
    const val STICKY_INFLATE_KW = 0.2f

    // A touch that misses every key but lands in a letter row's margin (left of `a`, right of
    // `l`) or spacing gap starts on the nearest key in that row when it is a letter within this
    // many kw. Covers the full-mode home-row margin (0.5 kw) with room for a side inset.
    const val START_EDGE_ZONE_MAX_KW = 1.0f

    // Intra-stream dwell detection (GestureStream.addPoint): a run of samples within
    // DWELL_RADIUS_KW of its first sample for at least DWELL_MIN_MS is a pause, and the thumb has
    // stopped producing letters. A dwell is only a secondary cut source in MergeAlternatives,
    // admitted for a swipe the other stream is active in.
    // 150 ms catches the one real letter boundary in a device capture, the rest inside
    // `interessante` at 159 ms. Duration cannot separate rests from hesitations (158, 164 and
    // 213 ms in the same capture); co-occurrence did, since every hesitation sat on a single-thumb
    // swipe, hence the cross-stream gate in MergeAlternatives. Real rests are about 160 ms, so
    // TestData.dwellSwipe's 400 ms fixtures are the generous case.
    const val DWELL_MIN_MS = 150L
    // 0.3 kw is reasoned, not measured: above the jitter STICKY_INFLATE_KW already absorbs, so
    // noise cannot break a run, and well under a 1.0 kw key hop, so a drift across a key stays
    // travel. The trace prints each dwell's peak displacement and sample count to settle it.
    // Caution: a parked thumb in `sempre` produced no dwell over 316 ms, so either it kept moving
    // or 0.3 kw is too tight for real thumb drift.
    const val DWELL_RADIUS_KW = 0.3f
    // Path pieces one gesture may be cut into, so MAX_DWELL_SEGMENTS - 1 dwells are kept (the
    // longest) and a jittery slow gesture cannot fan out. Four legs per thumb covers an 8-letter
    // alternated word; two streams give 8 pattern pieces, inside MAX_WORD_LEN and bounded for DTW.
    const val MAX_DWELL_SEGMENTS = 4

    // Scoring.
    const val FREQ_WEIGHT_FLOOR = 0.25f

    // Bigram context boost: BigramTable.multiplier returns 1 + BIGRAM_BOOST_MAX * byte/255, so the
    // range is [1.0, 2.0], conditioned on the fit through appliedBoost like the personal boost.
    // The byte is normalised per previous word against its own maximum, so the top continuation of
    // every word earns the full boost; unconditioned, it took two `mujer` gestures to `me`
    // (d=0.90 bm=1.96 against d=0.40).
    // 1.0 is the top of a plateau: on 219 final-buffer rows every cap from 0.5 to 1.0 moves one
    // top-1, `here` over `her` (d 0.31 against 0.54). Below 0.5 rows regress (3 at 0.25, 5 at 0);
    // above 1.0 `her` keeps the row.
    // A fade, not a hard gate past the cap: a hard gate loses a real `sempre` at d=0.55 carried by
    // bm=1.91. boostWeight keeps 0.79 of the boost there and none past one key, so an
    // all-saturated row falls to fw (`nosotros`). The fade only ever moves a contest toward the
    // better fit (ScoreWeightingTest.theBoostConditionNeverFavoursTheWorseFit). Compressing the
    // boost everywhere (bm^b) reaches two rows only at b ~ 0.1, which deletes context prediction.
    const val BIGRAM_BOOST_MAX = 1.0f

    // Two-word context boost (TrigramTable, English only, from Tatoeba sentences): the same
    // shape as the bigram, 1 + TRIGRAM_BOOST_MAX * byte/255 normalised per word pair, applied on
    // top of it after the search and faded by the fit through appliedBoost.
    const val TRIGRAM_BOOST_MAX = 0.5f

    // GrammarCheck's confusion sets (your/you're, its/it's, there/their...). Boost bytes are log
    // counts against the previous word's commonest pair, so a byte gap is a count ratio. Set on
    // the Tatoeba table and the 2,131 sentence-internal words of the owner's 2026-10 traces: at
    // 40/40 it rewrote five, all right (`but its rare`, `its the`, `its like`, `its a`,
    // `there whole`), and fixed `your going`, `its raining`, `their going`, `loose weight` in the
    // unit cases while leaving `its own`, `better then i`, `me too when` (to/too is not a set).
    const val GRAMMAR_MIN_PAIR_BYTE = 40
    const val GRAMMAR_PAIR_GAP = 40

    /**
     * The pair a confusion-set swap needs with the next word when the word before has no pair
     * with either spelling (#55). Thirteen batches: `there whole` -> `their whole` (103) stays,
     * `gets off or` -> `of or` (92) goes.
     */
    const val GRAMMAR_SILENT_LEFT_MIN_PAIR_BYTE = 100

    /**
     * The commonest a word may be and still be cut into `to` and a word by the grammar auto-fix
     * ([GrammarAutoFix.joinedTo]): `tobe` (rare) is `to be`, `today` and `token` stay.
     */
    const val AUTOFIX_JOINED_MAX_FREQ_BYTE = 90

    /**
     * Score kept per letter a swipe segment consumed that the finger was never measurably on.
     *
     * A segment admits any key whose centre is within R_INNER_KW of the path, so every neighbour
     * of every key crossed is admissible: `keys`, all four letters contacted, lost to `kyra`,
     * which takes `r` and `a` from neighbours. On 447 device decodes 48% of winners need at least
     * one such letter, so this is a charge, not a veto: contact detection misses fast crossings,
     * and `held`'s own `l` was never contacted either.
     *
     * A factor, not a distance: past GEO_SATURATION_KW a distance charge moves neither the
     * geometric term nor the boost. 0.85 is the plateau top: 0.80 loses the `sarei` golden, whose
     * `a` was not crossed either, while `keys` on device wants 0.80 or below.
     */
    const val UNCONTACTED_LETTER_KEEP = 0.85f

    /**
     * Score kept by a reading much shorter than the swipe it closes.
     *
     * A long swipe that crosses the board is evidence of a long word, but the
     * geometric term saturates at [GEO_SATURATION_KW], so past it a short
     * frequent word a whole key off the path scores like the long word drawn
     * almost exactly. The developer's 2026-10-06 one-finger traces: "did" over
     * "respond" (arc 18.9 kw; ideal paths 9.4 vs 18.3), "come" over "continue"
     * (23.8 kw; 13.7 vs 23.5), "don" over "section", "hard" over "updates".
     * The intended word's centre-to-centre length was 0.84-1.09 of the arc on
     * every labelled swipe longer than 10 kw; the winners
     * were 0.49-0.63.
     *
     * Keeps 1.0 while the reading's ideal length [idealKw] is at least
     * [SHORT_READING_FRACTION] of the arc, then falls in proportion. Only on
     * pieces longer than [SHORT_READING_ARC_KW]: on shorter swipes jitter and
     * endpoint wiggle inflate the arc (correct words down to 0.48 of it - a
     * slow 1.5 s "are" travelled 8.8 kw), so the ratio stops meaning anything.
     * Leaves the score shape, and so every saturation golden, untouched.
     */
    fun shortReadingKeep(idealKw: Float, arcKw: Float): Float {
        if (arcKw < SHORT_READING_ARC_KW) return 1f
        val r = idealKw / (SHORT_READING_FRACTION * arcKw)
        return if (r >= 1f) 1f else r
    }

    @JvmStatic var SHORT_READING_ARC_KW = 12f
    const val SHORT_READING_FRACTION = 0.75f

    /**
     * [shortReadingKeep] for one stroke of an interleaved two-thumb reading ([Interleave]),
     * whose cost is the mean thumb-to-key distance at the letters' moments and so never
     * notices a stroke that travels far past its few letters. On the developer's
     * 2026-10-19 practice traces "starring" (left swipe 11.4 kw) read as "sing" (s..g on it,
     * 4 kw of letters), "guaranteed" as "haunted". Applied per stroke with an arc of at least
     * [INTERLEAVE_SHORT_ARC_KW]: two thumbs split a word, so each stroke is shorter than a
     * one-finger swipe of the same word. Eight batches, top-1 by label length: 7-9 letters
     * 75.1 -> 76.4%, 10+ 56.8 -> 67.8%, 3-6 unchanged, all 81.3 -> 81.9%.
     */
    fun interleavedShortKeep(idealKw: Float, arcKw: Float): Float {
        if (arcKw < INTERLEAVE_SHORT_ARC_KW) return 1f
        val r = idealKw / (SHORT_READING_FRACTION * arcKw)
        return if (r >= 1f) 1f else r
    }

    const val INTERLEAVE_SHORT_ARC_KW = 8f

    // Geometric term of the candidate score:
    //   score = fw * geometricTerm(dTotal) * bigram * personalBoost
    // A bare 1/(1+d) spans 1.0 -> 0.4 over the useful range while fw*bm*pb spans ~3x, so a
    // frequent word with a mediocre shape beat a near-perfect fit (`the` d=0.56 over `there`
    // d=0.22). Sharpening alone cannot fix it: `sarei` (d=1.06) must keep beating `sergei`
    // (d=0.59) on frequency, which caps any 1/(1+d)^g at g < 1.06, and the `sudare` row needs
    // g >= 1.44. So the term is steep for good fits and saturates at GEO_SATURATION_KW, past
    // which a fit carries no information and frequency decides.
    // 3.75 / 0.50 sits inside a regression-free plateau (0.45-0.60 x 2.5-4.0) and fixes 13 of 42
    // measured contests; steeper values gain only on reconstructed paths. 0.50 kw is still inside
    // the intended key.
    // GEO_SATURATION_KW also bounds WordComposer.merge rule 2b and the boostWeight fade. A long
    // stroke moves the score's cap alone (GEO_SATURATION_LONG_KW): on the probes both others
    // left every row where it was.
    const val GEO_EXPONENT = 3.75f
    const val GEO_SATURATION_KW = 0.5f

    /**
     * On a buffer whose strokes add up to LONG_STROKE_KW or more, the fit counts up to this
     * before frequency decides: there a frequent word past half a key beat a better-fitting long
     * one (`particularly` 0.42 against `prosperity` 1.04). Traced rows 404 to 420 of 597,
     * labelled corpus 428 to 432, hand rows and kept words unchanged at 0.8. With
     * HANDOVER_KEEP_FLOOR in, 0.9 adds two traced rows (`significantly`) and loses none; past 1.0
     * prose kept words fall.
     */
    const val GEO_SATURATION_LONG_KW = 0.9f

    /**
     * A buffer's swiped arc, both thumbs summed, from which [GEO_SATURATION_LONG_KW] applies.
     * One cap for every reading of a buffer: a cap by the word's own length lowered a long
     * word's floor below its short rivals (`probabilmente` read `ospedale`). 22 sits inside a
     * range of 21-26 kw that loses no row; at 18 a sloppy `understanding` reads `undertaking`.
     */
    const val LONG_STROKE_KW = 22f

    /** The score's saturation for a buffer whose swipes add up to [arcKw]. */
    fun saturationFor(arcKw: Float): Float =
        if (arcKw >= LONG_STROKE_KW) GEO_SATURATION_LONG_KW else GEO_SATURATION_KW

    /**
     * A swiped word the active language cannot spell at all may still commit from the other
     * language when it fits this closely: below the 0.35 and 0.40 kw fits of the two empty
     * `parlare` decodes that once committed `patéale`. 0.25 and 0.30 both gain 3 of 487 labelled
     * foreign rows with none lost; 0.25 changes 26 of 8 692 captured leads, 0.30 changes 33.
     */
    const val NO_NATIVE_LEAD_KW = 0.25f

    /**
     * With no primary language (the opt-in), how many languages decode at once: the active one
     * and the next two enabled in its script. Each extra resident competes for the others'
     * words: labelled top-1 on the en/it rows is 380 with two, 373 with three, 360 with five and
     * 328 with nine.
     */
    const val MAX_RESIDENT_LANGUAGES = 3

    /**
     * With no primary language, how far each language's standing moves toward a committed
     * word's score in it (LanguageMomentum). Replayed with its own commits, 0.3 and 0.5 give the
     * same labelled rows (210 of 487 foreign, 210 native); 0.3 changes fewer captured leads.
     */
    const val MOMENTUM_STEP = 0.3f

    /**
     * The weight the other languages fall to behind a clear front-runner. Swept 1.0 / 0.8 /
     * 0.6 / 0.4: labelled rows are flat (208-210) and captured lead churn is 385 / 291 / 286 /
     * 351 of 4 527; 0.6 is the bottom.
     */
    const val MOMENTUM_DAMPED_WEIGHT = 0.6f

    /** The front-runner's lead, in score units, at which the others reach [MOMENTUM_DAMPED_WEIGHT]. */
    const val MOMENTUM_FULL_LEAD = 0.2f

    /**
     * [geometricTerm] without the floor, for readings only the thumb-cursor beam can make:
     * they must win on the shape, because past the cap a frequent word would win on nothing.
     */
    fun geometricTermUnsaturated(dTotal: Float): Float = 1f / pow1p(dTotal)

    /** Geometric factor of the score; 1.0 at a perfect fit, floored past saturation at [cap]. */
    fun geometricTerm(dTotal: Float, cap: Float = GEO_SATURATION_KW): Float {
        val d = if (dTotal < cap) dTotal else cap
        return 1f / pow1p(d)
    }

    /**
     * Exact inverse of [geometricTerm] for the DTW early-abandon budget: the largest dTotal at
     * which [numerator] * geometricTerm(d) still beats [minScore]. POSITIVE_INFINITY when even a
     * saturated fit clears it (no useful budget exists), <= 0 when nothing can.
     *
     * Must track [geometricTerm] exactly: a bound too tight drops candidates that would have won,
     * one too loose only costs latency. WordPredictor is the sole caller and ScoreWeightingTest
     * checks the round trip.
     */
    fun maxDTotalForScore(numerator: Float, minScore: Float, cap: Float = GEO_SATURATION_KW): Float {
        if (minScore <= 0f) return Float.POSITIVE_INFINITY
        val ratio = numerator / minScore
        if (ratio <= 1f) return 0f
        val d = Math.pow(ratio.toDouble(), 1.0 / GEO_EXPONENT).toFloat() - 1f
        return if (d >= cap) Float.POSITIVE_INFINITY else d
    }

    /** [geometricTerm] past saturation: the share of a perfect fit's score a
     *  hopeless one still keeps. Used as the normalizer in [boostWeight]. */
    private val SATURATED_TERM = geometricTerm(GEO_SATURATION_KW)

    /**
     * Confidence given to a boost, personal or bigram, on a candidate whose geometric fit is
     * [dGeometric]: 1.0 inside [GEO_SATURATION_KW], then faded continuously to 0.0 by
     * `2 * GEO_SATURATION_KW` = 1.0 kw, one whole key.
     *
     * The fade is [geometricTerm] of the excess, renormalised onto [0, 1], so it has no tunable
     * of its own: at the cap a fit still discriminates and a boost is believed; a key away the
     * gesture is somewhere else and a boost says nothing about it.
     *
     * [dGeometric] is the DTW mean, not dTotal: tap substitution and completion penalties charge
     * letters that were never drawn and say nothing about fit. An all-tap decode has
     * `geoFit = 0f` and keeps weight 1.0, which leaves autocorrect and PersonalWeightTest
     * unchanged.
     *
     * The result is in [0, 1] and non-increasing in [dGeometric]; [appliedBoost]'s guarantees
     * rest on both.
     */
    fun boostWeight(dGeometric: Float): Float {
        val excess = dGeometric - GEO_SATURATION_KW
        if (excess <= 0f) return 1f
        // geometricTerm saturates its own argument, so this reaches 0 at
        // excess >= GEO_SATURATION_KW and stays there.
        return (geometricTerm(excess) - SATURATED_TERM) / (1f - SATURATED_TERM)
    }

    /**
     * A boost, personal or bigram, as applied to a score: [rawBoost] while the candidate's own
     * geometry carries information, faded to 1.0 as it runs out (see PERSONAL_BOOST). One
     * continuous rule for both boosts: an on/off gate stepped at the cap, and 0.03 kw of fit
     * flipped a 1.22x boost on `sempre` four times in one capture.
     *
     * Never exceeds [rawBoost] and never falls below 1.0. WordPredictor.emit's abandon budget
     * uses the raw value and relies on the first bound to stay admissible; ScoreWeightingTest
     * checks both.
     */
    fun appliedBoost(rawBoost: Float, dGeometric: Float): Float =
        1f + (rawBoost - 1f) * boostWeight(dGeometric)

    private fun pow1p(d: Float): Float =
        Math.pow((1f + d).toDouble(), GEO_EXPONENT.toDouble()).toFloat()

    // Personal adaptive weighting:
    //   final_score = base_score * (1 + PERSONAL_BOOST * ln(1 + personalCount))
    // where personalCount counts final commits of the word. A top-frequency word (fw ~0.93) leads
    // a mid-frequency rival (fw ~0.66) by ~1.4x, so the boost must reach that in a realistic
    // number of picks: 20 give 1.46 (a rank flip, `thou` over `you`), 5 give 1.27. The log keeps
    // heavy reinforcement bounded, so bigram context (up to 2.0x) stays competitive.
    // The boost is weighted by the candidate's geometric fit through boostWeight. A ceiling blind
    // to fit cannot work: `mujer` over `me` needs C < 1.234, `keyboard` over `leonard` C < 1.165,
    // and PersonalWeightTest.twentyCommitsFlipTheRanking C > 1.434. A personal count says which
    // of two plausible words was meant, not that a poor fit is what was drawn.
    // The fade ends at 1.0 kw, one key; widths from 0.75 to 2.5 x GEO_SATURATION_KW all clear the
    // four target rows. Its cost is `mo` (d=0.45, pb=1.29) losing to `no` (d=0.68, pb=1.57), the
    // price of winning `sempre` at d=0.60, 0.08 kw away. A reinforced word cannot rescue a
    // gesture a whole key off; if that costs a real word, the lever is the fade width, not a
    // threshold.
    // The bar's badge still shows the raw count, so a reinforced word can show seven dots and not
    // move.
    const val PERSONAL_BOOST = 0.15f

    // Session recency (SessionWords): a word among the last SESSION_WINDOW commits is likely again,
    // the "cache" of a cache language model. Only rarer words of 3+ letters earn it: a common word
    // is already carried by its frequency and the pair tables, and boosting `the` or `there` for
    // having been typed a minute ago only swaps them with each other. Measured on 20 trace
    // batches (free typing only; practice prompts repeat by design and skip it).
    @JvmField var SESSION_BOOST = 1.35f
    const val SESSION_WINDOW = 200
    const val SESSION_MIN_LEN = 3
    /** ln of the frequency weight at or under which a word counts as rare enough to earn [SESSION_BOOST]. */
    @JvmField var SESSION_MAX_LN_FREQ = -0.3f

    /**
     * Commits a word learns when the user picks it from the bar over the decode's first choice
     * (best over beast). One unit, as any commit, barely moved the next contest. Replay of ten
     * trace batches learning in order (`ranks --learn words --pickw N`): 3 units +17/-5 words,
     * 6 units +31/-12, 10 units +33/-16; the losses are short pairs (be/he, it's/its).
     */
    const val PICK_LEARN_UNITS = 3

    /**
     * Personal pair weighting: `1 + PERSONAL_BIGRAM_BOOST * ln(1 + pairCount)`, through the same
     * fade as every other boost. PERSONAL_BOOST's value, as the same shape over the same kind of
     * evidence; the two multiply on a word frequent for this user and after this predecessor.
     */
    const val PERSONAL_BIGRAM_BOOST = 0.15f

    // A learned pair must be seen this many times before it boosts anything, for the reason of
    // PERSONAL_MERGE_MIN_COUNT: a commit is not proof the decode was right. In "i don't oboe
    // know" the wrong word was left in and `don't -> oboe` learned from one commit; the retype
    // button only takes back errors the user retypes.
    const val PERSONAL_PAIR_MIN_COUNT = 2

    /**
     * The idle bar's weight on a learned pair: `bundled + PERSONAL_NEXT_WEIGHT * ln(1 + pairCount)`,
     * added, not multiplied. A pair typed twice scores 1 + 2 ln 3 = 3.2, above any bundled pair, so a
     * user's own phrase leads (upstream Kinetica 4.0: over 2 948 offers top-1 208 to 296). The decode
     * keeps PERSONAL_BIGRAM_BOOST.
     */
    const val PERSONAL_NEXT_WEIGHT = 2.0f

    /**
     * Each time the idle bar's first next word was passed over (another word typed after the same
     * one), that offer keeps this share of its weight above 1: `1 + (score - 1) * NEXT_PASS_FADE^passes`;
     * typing the pair clears its passes. Upstream replay over 2 993 offers: top-1 309 to 344.
     */
    const val NEXT_PASS_FADE = 0.95f

    /** Passes kept per pair: at 0.95^60 an offer holds 5% of its weight, as good as gone. */
    const val NEXT_PASS_MAX = 60

    /**
     * Bundled pairs read per previous word for next-word predictions. The table normalises
     * each context to its own maximum, so the strongest few already carry the ranking.
     */
    const val NEXT_WORD_POOL = 32

    /**
     * Next-word predictions from the million web pairs (#108) instead of the bundled list. On
     * 15,097 free-typed English words of 21 trace files, the word typed next was among the bar's
     * three 14.5% of the time on the web pairs and 12.1% on the bundled list (first: 7.7%, 6.5%).
     */
    @Volatile @JvmField var NEXT_WORD_WIDE = true

    // Personal words merge into the active language's trie at dictionary load, scaled by
    // USER_FREQ_SCALE so a few real uses compete with corpus counts in the millions, once
    // committed PERSONAL_MERGE_MIN_COUNT times. One stray commit (a language-swap misfire, a
    // typo, a garbage merged decode) must not become decodable, or decoding re-commits it and
    // every commit re-learns it. Two commits is the smallest signal distinguishable from one
    // accident. The floor also keeps rows de-reinforced to zero from returning as freqByte-1
    // ghosts through the max(1, ..) quantizer.
    const val PERSONAL_MERGE_MIN_COUNT = 2

    // A learned spelling no bundled list holds needs one commit more: two commits was enough
    // for typos to become decodable. In batch 7 (2026-10-18) English typed with Spanish active
    // and its typos (`tosay`) reached the Spanish trie. A real new word (a name, slang) is typed
    // again; a typo seldom three times.
    const val NEW_WORD_MERGE_MIN_COUNT = 3

    // Commits in a row filed into one other enabled language (words only it holds) before the
    // spacebar asks whether the keyboard is in the wrong language. A third of batch 7's misses
    // were English typed with Spanish left active, Mix off.
    const val WRONG_LANGUAGE_STREAK = 3
    const val USER_FREQ_SCALE = 1000

    // A word from the phone's user dictionary or a contact name (DictionaryLoader vocabulary)
    // counts as one a new word needs to merge: the user wrote it down once on purpose, which is
    // better evidence than a commit, and it should not outrank words they type every day.
    const val SYSTEM_WORD_WEIGHT = NEW_WORD_MERGE_MIN_COUNT * USER_FREQ_SCALE

    /**
     * Votes before a learned capital leads its word: up one for each mid-sentence commit written
     * with it, down one for each without. Two, as for the merge floor, is the smallest signal
     * that is not one accident. A sentence start does not vote: the shift wrote that capital.
     */
    const val LEARNED_CAPITAL_MIN_VOTES = 2

    /**
     * Votes before a learned capital leads a word the bundled list holds lowercase; from
     * [LEARNED_CAPITAL_MIN_VOTES] up to here it is offered second (upstream Kinetica 4.0: on its
     * traces 3 is the smallest bar that takes the lead from every stray capital, `done`, `company`).
     */
    const val LEARNED_CAPITAL_LIST_MIN_VOTES = 3

    /**
     * The spelling behind a learned case, as a share of the leading one's count: a second capital
     * behind its lowercase, or the lowercase behind a capital that leads. Half is about 10
     * frequency bytes behind, so the two never tie and stay side by side on the bar.
     */
    const val LEARNED_CAPITAL_SECOND_SHARE = 0.5

    /**
     * A word whose bundled lowercase spelling has at least this frequency byte never takes a
     * learned capital: about the 140 most common words of a list (English `is`, `it`, `if`, `in`,
     * `will`). Their capitals are the shift's or a slip's, never the user's spelling: a lone `i`
     * capitalised before a letter took its space back wrote `Is` mid-sentence, and two of those
     * settled `Is` for every later `is`. Names that are also such words (`Will`) lose their
     * learned capital.
     */
    const val LEARNED_CAPITAL_MAX_FREQ_BYTE = 200

    /**
     * The votes' range. A settled capital stays at most four lowercase commits from losing the
     * lead, and a word written lowercase four from gaining one, whatever came before.
     */
    const val CASE_VOTES_LOW = -2
    const val CASE_VOTES_HIGH = 5

    /**
     * The votes of a case set by hand: outside the range, so no vote reaches it or moves it. An
     * older build clamps it to the top, still settled.
     */
    const val CASE_VOTES_LOCKED = 9

    // Suggestion-bar badge tiers: 1..7 dots (1 center + up to 6 hexagon corners). Thresholds
    // double per tier, counts 1,2,4,8,16,32,64, so a couple of uses already advance the badge
    // while tier 7 lands at 64 uses, and equal visual steps are equal multiplicative effort, like
    // the ln-shaped boost. Manual reinforcement (+1/+5/+10) feeds the same count.
    const val PERSONAL_TIER_MAX = 7

    fun personalTier(count: Int): Int {
        if (count <= 0) return 0
        var tier = 1
        var threshold = 2
        while (tier < PERSONAL_TIER_MAX && count >= threshold) {
            tier++
            threshold *= 2
        }
        return tier
    }

    // How long after a buffer is abandoned its letters may still be labelled by the next
    // committed word, for the commit-time miss line only; nothing in the decode path reads it.
    // Loose because the line prints its own gap and an unrelated pair is filtered when the
    // capture is read. It covers a delete-and-retype (1 456 and 1 651 ms against a 170 ms median
    // typing gap) plus time spent looking at a wrong word before retyping, 5.7 s once captured.
    const val MAX_RETYPE_GAP_MS = 6000L

    // Autocorrect: geometric confidence 1/(1+dTotal) must exceed this. The levels are
    // off / normal / aggressive (arrays.xml, KeyboardConfig.from).
    const val AUTOCORRECT_CONF_NORMAL = 0.85f
    const val AUTOCORRECT_CONF_AGGRESSIVE = 0.80f

    // Real-word autocorrect (WordPredictor.realWordCorrection): tapped letters that are a rare
    // dictionary word one letter from a common one. A byte is ln(1 + count) on a 0..255 scale
    // against the list's top count, about 0.067 nats per byte on the English list, so 90 is
    // a corpus count near 430 (`iy` 77, `eben` 87) and a gap of 90 is about 400 times the
    // frequency (`it` 243, `even` 200). Four letters at most: past that the list's rare words
    // one key from common ones are mostly real (wafer/water, excise/excuse).
    const val REAL_WORD_MAX_LEN = 4
    const val REAL_WORD_MAX_FREQ_BYTE = 90
    const val REAL_WORD_MIN_FREQ_GAP = 90

    // Short-word slips (ShortSlips): one key off in a tapped word of at most three letters, decided
    // by the previous word. A neighbour is a key that touches the typed one: within 1.05 kw in its own
    // row, or within 0.8 kw across in the row above or below (the two keys a row step overlaps). The typed letters may be a word up to byte 125 (`ti`
    // at 110; `so` is 200, `in` 230), the replacement must be 60 bytes more frequent, and the pair
    // with the previous word must be at least byte 100 and 60 above the pair as typed. On Jason's
    // traces (1,643 tapped English commits) this fires 40 times, among them `going ti`, `need ti`,
    // `in tbe`, `instead og`, `but iy` and `this s`.
    // Since #105 the pairs come from the million web pairs behind the decoder boost, whose bytes run
    // higher (a context there has hundreds of followers, and the log scale lifts the middle ones),
    // so the pair floor rose from 100 to 140. On 3,894 tapped English commits (17 batches): 85 -> 99
    // retyped as the fix, 39 -> 43 left as typed (most of the new ones plain typos: `generate iy`,
    // `happens wr`, `roll ro`; `the oop` -> `pop` is a real loss). Floors 100/120/160 gave
    // 106/53, 102/49, 95/40 right/left as typed. The pair gap does not bind at 40-80.
    // Vars so replay can sweep them (slips --pair, --pairgap).
    const val SLIP_MAX_LEN = 3
    const val SLIP_ROW_NEIGHBOUR_KW = 1.05f
    const val SLIP_DIAGONAL_NEIGHBOUR_KW = 0.8f
    const val SLIP_MAX_TYPED_BYTE = 125
    const val SLIP_MIN_FREQ_GAP = 60
    @JvmStatic var SLIP_MIN_PAIR_BYTE = 140
    @JvmStatic var SLIP_MIN_PAIR_GAP = 60
    // Commits that make two or three letters a word the user means. Above the merge floor of 2:
    // until this fix shipped, every slip was committed and counted (`ti`, `tbe`).
    const val SLIP_KEEP_COUNT = 5
    // A second tier for typed letters that are a fairly common word themselves (`di` 133, `id`
    // 144, `yo` 159; above SLIP_MAX_TYPED_BYTE, at most SLIP_COMMON_MAX_TYPED_BYTE): replaced only
    // when neither the bundled pairs nor the user's own have ever seen them after the previous
    // word, and the replacement is at least as common and pairs with it at SLIP_COMMON_PAIR_BYTE.
    // On 3,894 tapped English commits (17 batches) it fires 15 times: 5 the user retyped as the
    // fix (`let's di`, `program id`, `take yo`), 8 more left as plain typos (`tried yo`, `it id`),
    // 2 doubtful (`conference id`, `our dig`). Without the byte cap it also reached `go`, `if`
    // and `or` and turned `support or` into `support of`: 30 right against 46 left as typed.
    // On the web pairs (#105) the pair floor is 170 (was 150), as SLIP_MIN_PAIR_BYTE rose: at 150 it
    // also made `figured id` (meant `i'd`) `figured if`; 6 right, 9 left as typed, 0 other.
    // Vars so replay can sweep them (slips --common, --commonmax, --commongap).
    @JvmStatic var SLIP_COMMON_PAIR_BYTE = 170
    @JvmStatic var SLIP_COMMON_MAX_TYPED_BYTE = 160
    @JvmStatic var SLIP_COMMON_FREQ_GAP = 0

    // Numbers-row slips (DigitSlips): at most two digits in the run, and the word they spell as
    // letters at byte 160 or more (a corpus count near 45 000). `to` 247, `of` 237, `with` 224 and
    // `or` 208 qualify; `3d` read as `ed` (150) and `m8` as `mi` (134) do not.
    const val DIGIT_SLIP_MAX_DIGITS = 2
    const val DIGIT_SLIP_MIN_BYTE = 160

    // Per-word cross-language ranking (WordComposer.merge) has no constants of its own:
    // - No cross-dictionary frequency normalisation is needed. Each asset is log-quantised
    //   against its own maximum, and fw at matched rank percentiles agrees within 1.04-1.07x
    //   across en/it/es/pl/cs, worth under 0.025 kw of distance. Across the nine shipped assets
    //   the p50 spread is 1.20x, Norwegian the outlier at 0.456, not yet priced. An AOSP-merged
    //   import (DictionaryStore.wordlistOverride) is the one path that can build a different one.
    // - Any normalisation would have to be a per-language factor: the score is a product, so a
    //   percentile or z-score remap reorders words within a language and moves the goldens.
    // - The one bound the merge uses is GEO_SATURATION_KW, borrowed from the score.
    // A whole-list language swap was removed with its two thresholds: on device geometry the
    // same-language and foreign confidence ratios overlap in [1.000, 1.095], so no threshold on
    // a single gesture separates two Romance languages.
}

/**
 * The letters one language's trie and board are spelled in, as compact codes.
 *
 * A language declares the characters it uses and each gets a small code, so the trie is as
 * wide as the language needs. Codes are the letters' order in [letters], then the apostrophe
 * when the language keeps one. Latin is `a`..`z` = 0..25 and the apostrophe 26, the codes
 * every earlier build used, so a Latin trie, geometry and decode are unchanged. The companion
 * keeps Latin's constants for the code that only ever meant Latin.
 *
 * A character outside [letters] has no code. Accented and alternate forms reach a code
 * through [AccentFolder] first, and come back through a word's display forms.
 */
class Alphabet private constructor(
    /** The script's name, as a layout declares it (`"script"`). */
    val script: String,
    /** The letters in code order. One contiguous Unicode run per script keeps [codeOf] a table. */
    val letters: String,
    hasApostrophe: Boolean,
) {
    val letterCount: Int = letters.length

    /** Codes in use: the letters, then the apostrophe if kept. */
    val size: Int = letterCount + if (hasApostrophe) 1 else 0

    /** The apostrophe's code, or -1 where the language writes none. */
    val apostrophe: Int = if (hasApostrophe) letterCount else -1

    private val base: Int = letters.minOf { it.code }
    private val table = IntArray(letters.maxOf { it.code } - base + 1) { -1 }.also { t ->
        for ((i, c) in letters.withIndex()) t[c.code - base] = i
    }

    init {
        require(size <= MAX_SIZE) { "$script needs $size codes, the trie holds $MAX_SIZE" }
    }

    fun codeOf(c: Char): Int {
        if (c == '\'') return apostrophe
        val i = c.code - base
        return if (i >= 0 && i < table.size) table[i] else -1
    }

    fun charOf(code: Int): Char = if (code == apostrophe) '\'' else letters[code]

    /** True for a letter of this alphabet, not the apostrophe. */
    fun isLetter(c: Char): Boolean {
        val code = codeOf(c)
        return code in 0 until letterCount
    }

    fun encode(word: CharSequence): IntArray? {
        val out = IntArray(word.length)
        for (i in word.indices) {
            val c = codeOf(word[i])
            if (c < 0) return null
            out[i] = c
        }
        return out
    }

    override fun toString(): String = script

    companion object {
        /** The widest alphabet the trie's 6-bit letter and child-count fields hold. */
        const val MAX_SIZE = 63

        val LATIN = Alphabet("latin", "abcdefghijklmnopqrstuvwxyz", hasApostrophe = true)

        /** Russian: `ё` folds onto `е`, as its keyboard puts it there. No apostrophe. */
        val CYRILLIC = Alphabet("cyrillic", "абвгдежзийклмнопрстуфхцчшщъыьэюя", hasApostrophe = false)

        /**
         * Ukrainian: its own alphabet order, without ъ ы э and with є і ї, and the apostrophe,
         * which is part of a word (`п'ять`). `ґ` folds onto `г`, as its keyboard puts it there.
         * Not Russian's codes: a Russian trie on a Ukrainian board would read wrong keys.
         */
        val UKRAINIAN = Alphabet("ukrainian", "абвгдеєжзиіїйклмнопрстуфхцчшщьюя", hasApostrophe = true)

        /**
         * Hebrew: 22 letters and the five final forms, each a key of its own, in Unicode order.
         * The apostrophe stays: transliterated sounds are written with one (`צ'יפס`).
         */
        val HEBREW = Alphabet("hebrew", "אבגדהוזחטיךכלםמןנסעףפץצקרשת", hasApostrophe = true)

        /**
         * Arabic: the 28 letters with hamza, hamza on waw and on yeh, taa marbuta and alef
         * maqsura, each a key. The alef-hamza forms fold onto alef (AccentFolder).
         */
        val ARABIC = Alphabet("arabic", "ءؤئابةتثجحخدذرزسشصضطظعغفقكلمنهوىي", hasApostrophe = false)

        /** Every alphabet a board can be in. */
        val ALL: List<Alphabet> = listOf(LATIN, CYRILLIC, UKRAINIAN, HEBREW, ARABIC)

        private val BY_SCRIPT = ALL.associateBy { it.script }

        /** The alphabet a layout names, Latin when it names none or an unknown one. */
        fun forScript(script: String?): Alphabet = BY_SCRIPT[script] ?: LATIN

        /** The alphabet a language's dictionary is spelled in. */
        fun forLanguage(lang: String): Alphabet = when (lang) {
            "ru" -> CYRILLIC
            "uk" -> UKRAINIAN
            "he" -> HEBREW
            "ar" -> ARABIC
            else -> LATIN
        }

        // Latin's own codes, for the code that has only ever meant Latin.
        const val SIZE = 27
        const val LETTERS = 26
        const val APOSTROPHE = 26

        fun codeOf(c: Char): Int = LATIN.codeOf(c)
        fun charOf(code: Int): Char = LATIN.charOf(code)
        fun encode(word: CharSequence): IntArray? = LATIN.encode(word)
    }
}
