package com.kinetica.keyboard.ime

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.view.WindowInsetsControllerCompat
import androidx.preference.PreferenceManager
import com.kinetica.keyboard.R
import com.kinetica.keyboard.data.DictionaryStore
import com.kinetica.keyboard.data.KineticaDb
import com.kinetica.keyboard.data.NextPass
import com.kinetica.keyboard.data.UserBigram
import com.kinetica.keyboard.data.UserWord
import com.kinetica.keyboard.engine.AccentFolder
import com.kinetica.keyboard.engine.ApostropheJoin
import com.kinetica.keyboard.engine.DecodeTrace
import com.kinetica.keyboard.engine.Alphabet
import com.kinetica.keyboard.engine.DecoderConfig
import com.kinetica.keyboard.engine.DictionaryLoader
import com.kinetica.keyboard.engine.DigitSlips
import com.kinetica.keyboard.engine.GestureEngine
import com.kinetica.keyboard.engine.GrammarAutoFix
import com.kinetica.keyboard.engine.GrammarCheck
import com.kinetica.keyboard.engine.HarperLints
import com.kinetica.keyboard.engine.KeyboardGeometry
import com.kinetica.keyboard.engine.KineticaConstants
import com.kinetica.keyboard.engine.LanguageMomentum
import com.kinetica.keyboard.engine.FieldClass
import com.kinetica.keyboard.engine.FieldWords
import com.kinetica.keyboard.engine.LanguageStreak
import com.kinetica.keyboard.engine.PreviousWordFix
import com.kinetica.keyboard.engine.RetypePenalties
import com.kinetica.keyboard.engine.UsageStats
import com.kinetica.keyboard.engine.SentenceFix
import com.kinetica.keyboard.engine.ShapeTemplates
import com.kinetica.keyboard.engine.SharedWordFiling
import com.kinetica.keyboard.engine.ShortSlips
import com.kinetica.keyboard.engine.SpellLexicon
import com.kinetica.keyboard.engine.WordComposer
import com.kinetica.keyboard.engine.WordPenalties
import com.kinetica.keyboard.engine.WordPredictor
import com.kinetica.keyboard.engine.models.InputToken
import com.kinetica.keyboard.engine.models.StreamId
import com.kinetica.keyboard.engine.models.SwipeToken
import com.kinetica.keyboard.engine.models.TapToken
import com.kinetica.keyboard.engine.models.WordCandidate
import com.kinetica.keyboard.grammar.HarperGrammar
import com.kinetica.keyboard.keys.ActionRow
import com.kinetica.keyboard.keys.AutoCapitalization
import com.kinetica.keyboard.keys.ChordKey
import com.kinetica.keyboard.keys.ChordLabels
import com.kinetica.keyboard.keys.ChordTrigger
import com.kinetica.keyboard.keys.DeleteSpan
import com.kinetica.keyboard.keys.EditorAction
import com.kinetica.keyboard.keys.EdgeSwipeBindings
import com.kinetica.keyboard.keys.EditPage
import com.kinetica.keyboard.keys.KeyCombo
import com.kinetica.keyboard.keys.SelectMode
import com.kinetica.keyboard.keys.ShiftState
import com.kinetica.keyboard.keys.SpecialKeys
import com.kinetica.keyboard.keys.StandaloneLetters
import com.kinetica.keyboard.keys.WordCase
import com.kinetica.keyboard.layout.Key
import com.kinetica.keyboard.layout.KeyType
import com.kinetica.keyboard.layout.KeyboardLayout
import com.kinetica.keyboard.layout.LandscapeArrangement
import com.kinetica.keyboard.layout.LayoutLoader
import com.kinetica.keyboard.layout.LayoutMutations
import com.kinetica.keyboard.layout.SymbolRows
import com.kinetica.keyboard.settings.ActionLabels
import com.kinetica.keyboard.settings.ChordDefaults
import com.kinetica.keyboard.settings.EdgeSwipeDefaults
import com.kinetica.keyboard.settings.ExpansionRows
import com.kinetica.keyboard.settings.KeyboardConfig
import com.kinetica.keyboard.settings.LearningPrefs
import com.kinetica.keyboard.settings.KeyboardHeights
import com.kinetica.keyboard.settings.LookSets
import com.kinetica.keyboard.settings.NowFormat
import com.kinetica.keyboard.settings.Prefs
import com.kinetica.keyboard.settings.ScreenOrientation
import com.kinetica.keyboard.settings.SettingsActivity
import com.kinetica.keyboard.settings.SettingsSynonyms
import com.kinetica.keyboard.ui.BackdropCrop
import com.kinetica.keyboard.ui.BackdropFit
import com.kinetica.keyboard.ui.EmojiPickerView
import com.kinetica.keyboard.ui.EmojiSuggest
import com.kinetica.keyboard.ui.FloatingFrame
import com.kinetica.keyboard.ui.BarAdjust
import com.kinetica.keyboard.ui.BarMark
import com.kinetica.keyboard.ui.InputContainerView
import com.kinetica.keyboard.ui.NavInsets
import com.kinetica.keyboard.ui.Hsv
import com.kinetica.keyboard.ui.KeyboardTheme
import com.kinetica.keyboard.ui.KeyboardView
import com.kinetica.keyboard.ui.ProofreadStripView
import com.kinetica.keyboard.ui.SuggestionBarView
import java.io.IOException
import kotlin.math.roundToInt
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kinetica input method service.
 *
 * Text model: commit-only, no composing region. Tap letters commit
 * immediately; the word in progress is tracked as [tentativeLength] committed
 * chars, and swipe decodes replace that span in a single batch edit. This
 * avoids the composing-region state machine and its OEM quirks entirely.
 */
class KineticaIME : InputMethodService(), GestureEngine.Listener, WordComposer.Callbacks {

    internal val mainHandler = Handler(Looper.getMainLooper())

    // Developer options > Animator duration scale, watched: a change reaches the open keyboard at once.
    private val animatorScaleObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            keyboardView?.animatorScale =
                Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }
    private val backdrop by lazy { BackdropLoader(this, mainHandler) }

    /** The spacebar's words per minute (TypingSpeed), and the touch span of the word in hand. */
    private val typingSpeed = TypingSpeed()
    private val autospacePace = AutospacePace()
    private var wordStartMs = -1L
    private var wordEndMs = -1L
    private val speedHideRunnable = Runnable { keyboardView?.speedLabel = null }
    private val inputMethodManager by lazy { getSystemService(InputMethodManager::class.java) }
    /**
     * This IME's own entry in the system list, or null if the system does not report it.
     *
     * Nullable, not `first { }`: it is read from `onStartInput`, where a throw kills the
     * keyboard instead of one feature. Language synchronisation becomes a no-op.
     */
    private val inputMethodInfo by lazy {
        inputMethodManager.inputMethodList.firstOrNull { it.packageName == packageName }
    }
    private val mainExecutor = Executor { mainHandler.post(it) }
    private val decodeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kinetica-decode").apply { priority = Thread.NORM_PRIORITY + 1 }
    }

    // The live word preview (#140) decodes here with a predictor of its own, below the real
    // decodes' priority, so a preview never stands in a commit's way.
    private val previewExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kinetica-preview").apply { priority = Thread.NORM_PRIORITY - 1 }
    }

    // The second language's decode runs here, beside the first.
    private val alternateDecodeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kinetica-decode-alt").apply { priority = Thread.NORM_PRIORITY + 1 }
    }
    // A third language's decode, with no primary language: its own thread, its own predictor.
    private val extraDecodeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kinetica-decode-extra").apply { priority = Thread.NORM_PRIORITY + 1 }
    }
    private val dbExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kinetica-db")
    }
    // Dictionary loads, one at a time: a newer load queued behind an older one makes the older
    // one's install a no-op (loadGeneration), so a stale parse can never win.
    private val loadExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "kinetica-dict-load")
    }
    private val loadGeneration = AtomicInteger()

    /** Set first in onDestroy; a load or held install that finishes later does nothing. */
    @Volatile private var destroyed = false

    // Copied images, read from other apps' providers. Their own thread, so a provider that
    // stalls can hold up nothing but the next image (ClipImages cuts it off at a deadline).
    private val clipExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "duet-clip-images")
    }
    // Harper's grammar check for the proofread strip, off the main thread.
    private val proofExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "duet-proofread")
    }

    /** The text the proofread strip's result was read from, and the editor offset it ended at. */
    private class ProofState(val text: String, val cursorAt: Int, val proof: HarperLints.Proof)
    private var proofState: ProofState? = null
    private var proofGeneration = 0
    private val proofRunnable = Runnable { runProofread() }

    /** Resident emoji pick counts, so the picker fills without touching Room. */
    private val emojiStore by lazy { EmojiStore(this, dbExecutor, mainHandler) }
    private val learnedStore by lazy { LearnedStore(this, dbExecutor) }

    private val ich = InputConnectionHelper(connection = { currentInputConnection }, raw = { editorState.raw })
    internal val engine = GestureEngine(this)

    /** Tap calibration (upstream Kinetica 3.3): applies a fit, runs the calibration screen's words, checks live. */
    internal val tapCalibrator = TapCalibrator(this)
    private val shift = ShiftState()

    // Populated asynchronously once the dictionary is parsed.
    @Volatile
    private var predictor: WordPredictor? = null
    private var composer: WordComposer? = null

    // Other-language predictor for the experimental per-word auto-detect;
    // null unless the setting is on and a second language is enabled.
    private var secondaryPredictor: WordPredictor? = null

    // Personal commit counts, mirrored from user_words. Main thread writes, the decode thread
    // reads through the predictor: concurrent map. One map per resident predictor, because
    // user_words and the boost are keyed by language.
    private var personalCounts = ConcurrentHashMap<String, Int>()

    // Learned spellings the active dictionary holds only because the user typed them.
    @Volatile
    private var mergedOwnWords: Set<String> = emptySet()
    // Learned word pairs, keyed "prev\u0000next", same concurrent contract as the counts
    // above. Empty and never written unless the phrase setting is on.
    private var personalPairs = ConcurrentHashMap<String, Int>()
    private var secondaryPairs = ConcurrentHashMap<String, Int>()
    private var secondaryCounts = ConcurrentHashMap<String, Int>()
    private var secondaryLanguage: String? = null

    // Whether the loaded trie had blocked words removed; only the word trace reads it.
    private var blockedLoaded = false

    // The third resident, only with no primary language (Prefs.NO_PRIMARY). Same contract as the
    // secondary fields above.
    private var extraPredictor: WordPredictor? = null
    private var extraCounts = ConcurrentHashMap<String, Int>()
    private var extraPairs = ConcurrentHashMap<String, Int>()
    private var extraLanguage: String? = null

    // The enabled languages no predictor holds (Mix off), bundled lists only. Nothing decodes
    // from them: they say which language a typed word belongs to, so English tapped with
    // Spanish active is learned as English and the spacebar can say so (LanguageStreak).
    private var otherLexicon = SpellLexicon(emptyList())
    private val languageStreak = LanguageStreak()

    /** Which resident language is being typed, with no primary language. Main thread. */
    private val momentum = LanguageMomentum()

    /**
     * Where this user's thumbs land against the keys they mean, learned from tapped words and
     * kept on the device only. It applies itself only once it beats the raw key on the user's
     * own taps (see TouchModel).
     */
    private val touchModel = com.kinetica.keyboard.engine.TouchModel()
    private var touchModelSaved = 0

    // Where the thumbs aim for each key; the decoder reads touches against the board moved there.
    private val aimModel = com.kinetica.keyboard.engine.AimModel()
    private var aimModelSaved = 0

    // Language of each candidate currently on offer, keyed by its display form
    // (lowercased). The bar and the commit path work in strings, so this is how
    // a picked or committed word finds the dictionary it came from.
    private var candidateLanguages: Map<String, String> = emptyMap()

    // Same map, snapshotted at commit time: the correction strip outlives
    // lastCandidates, and a correction pick is a real commit that must learn
    // into the right language too.
    private var correctionLanguages: Map<String, String> = emptyMap()

    // (trigger, key character) -> expansion, mirrored from chord_shortcuts. Read on the UI
    // thread at pointer-down; refreshed on every input start so edits made in
    // settings apply as soon as the keyboard regains focus.
    @Volatile
    private var chordMap: Map<ChordKey, String> = emptyMap()

    // trigger -> targets, mirrored from `expansions`. Read on the main thread when the
    // expandify action fires. Unlike chordMap it is not re-read at every input start: the
    // table may hold hundreds of rows, so it reloads on Prefs.EXPANSION_GENERATION.
    @Volatile
    private var expansionTable: ExpansionTable = ExpansionTable.EMPTY

    /**
     * Several targets for one trigger, offered on the bar until one is picked (#19).
     * [trigger] is what was typed, [stored] the trigger it matched, which differ in case only.
     */
    private class ExpansionChoice(
        val trigger: String,
        val stored: String,
        val targets: List<String>,
        val shown: List<String>,
    )

    private var expansionChoice: ExpansionChoice? = null

    /**
     * A whole phrase offered as one zone of the idle bar (#137): [text] is the zone, [words] what
     * a pick commits one by one, [shown] the bar it sits on.
     */
    private class PhraseOffer(val text: String, val words: List<String>, val shown: List<String>)

    private var phraseOffer: PhraseOffer? = null

    /** Prefs.PHRASE_CHIP. Counts only with phrase learning on, where the pairs come from. */
    private var phraseChipOn = false

    /**
     * Clips or one-time codes on the bar, until one is picked or the bar moves on. [texts] is
     * what a pick writes, [shown] the labels, one per text.
     */
    /** [images] runs beside [texts]: an entry is the image a pick commits instead of its text. */
    private class BarOffer(
        val kind: Kind,
        val texts: List<String>,
        val shown: List<String>,
        val images: List<ClipboardHistory.Image?> = emptyList(),
    ) {
        enum class Kind { CLIPS, FRESH_CLIP, CODES, GOLD, SENTENCE }
    }

    // The commits the keyboard may still revise: the last decoded one for the previous-word fix,
    // and the sentence so far for "fix this sentence" ([CommitRevision]). A new field starts the
    // sentence again.
    private val revision = CommitRevision()

    /** Whether a dictionary is installed and words can be composed; for tests that wait on the load. */
    internal val wordsReady: Boolean get() = composer != null
    private val sentenceWords: MutableList<SentenceFix.Word> get() = revision.sentence

    // The fix a SENTENCE offer is showing, until it is answered or the bar moves on.
    private var sentencePlan: SentenceFix.Plan? = null

    // The retype a GOLD offer asks about: the word committed first and the word typed instead.
    private var goldAsked: Pair<String, String>? = null

    private var barOffer: BarOffer? = null

    /** The clips this process saw copied, in memory only ([ClipboardHistory]). */
    private val clipboardHistory = ClipboardHistory()
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private val clipImages by lazy { ClipImages(this) }
    private val smsCodes by lazy { SmsCodes(this, mainHandler) }

    /** SMS codes on the bar, every gate in one place ([CodeOffers]). */
    private val codeOffers by lazy {
        CodeOffers(
            source = object : CodeOffers.Source {
                override fun allowed() = smsCodes.allowed()
                override fun read(nowMs: Long) = smsCodes.read(nowMs)
                override fun watch(callback: () -> Unit) = smsCodes.watch(callback)
                override fun unwatch() = smsCodes.unwatch()
            },
            host = object : CodeOffers.Host {
                override fun locked() = clipsHidden()
                override fun busy() = tentativeLength > 0 || composer?.hasPendingWord == true
                override fun fieldEmpty() = this@KineticaIME.fieldEmpty()
                override fun show(codes: List<String>) = showBarOffer(BarOffer.Kind.CODES, codes)
            },
            io = dbExecutor,
            main = mainExecutor,
        )
    }

    /** Bumped per autofill response, so a slow inflation of an old one cannot replace a newer strip. */
    private var inlineGeneration = 0

    // The shortcut rows, resolved once per config change, so the index a surface reports and
    // the row it drew cannot disagree.
    private var barActions: List<EditorAction> = emptyList()
    private var menuActions: List<EditorAction> = emptyList()

    private var keyboardView: KeyboardView? = null
    private var suggestionBar: SuggestionBarView? = null
    private var containerView: InputContainerView? = null

    /** Floats [containerView] when the setting is on. */
    private val floating = FloatingKeyboard(this)
    private var emojiPicker: EmojiPickerView? = null
    internal var currentGeometry: KeyboardGeometry? = null

    /** The letters of the board on screen: a tap's code is a code of this alphabet. */
    private val boardAlphabet: Alphabet get() = currentGeometry?.alphabet ?: Alphabet.LATIN
    private val layouts = HashMap<String, KeyboardLayout>()
    private var vibrator: Vibrator? = null
    private var audioManager: AudioManager? = null
    private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    // Held here: SharedPreferences keeps its listeners weakly.
    private var touchResetListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    /** The open field and its privacy ([FieldSession]). */
    private val fieldSession = FieldSession()

    internal val editorState: EditorState get() = fieldSession.state

    internal lateinit var config: KeyboardConfig
        private set

    // Word-in-progress bookkeeping (main thread only).
    private val tentative = TentativeText()
    private var tentativeLength by tentative::length
    private var tentativeWord by tentative::word
    private var wordShift = ShiftState.State.NONE
    private var lastCandidates: List<WordCandidate> = emptyList()
    // The candidate the merge cleared to lead, the only one that may autocorrect a tapped
    // word. Not the list head: when the active language decoded nothing the head is a word
    // the merge refused.
    private var lastTentative: WordCandidate? = null
    private var lastLiteral = ""
    private val selectionLedger = SelectionLedger()
    /** This field's commits and their bars' words, for an offer inside one of them. */
    private val commitHistory = CommitHistory()
    /**
     * Every blocked spelling, any language, lowercased. The trie never holds one, but the typed
     * letters, the correction strip, the recent columns and the mid-word history are kept
     * strings, and a blocked word could come back through them (`anb` for `and`).
     */
    @Volatile private var blockedSpellings: Set<String> = emptySet()

    // The undo records ([CommitUndo.kt]). The autocorrect's lasts until anything else is typed.
    private var autocorrectUndo: AutocorrectUndo? = null
    // The grammar pass's last rewrite ([undoGrammarFix]). Cleared by the next commit.
    private var grammarFix: GrammarFix? = null
    // The last grammar auto-fix ([autoFixGrammar]). Cleared when an autocorrect's undo would be.
    private var autoFixUndo: AutoFixUndo? = null

    // The last commit's re-case by a shift swipe, which one backspace right after puts back.
    private var recaseUndo: AutoFixUndo? = null

    // The last decoded commit's readings ([CommitRevision]); null after a word the user chose.
    private var revisable by revision::revisable
    private val reviseGeneration: Int get() = revision.generation
    // Auto-fixes the user took back (`to to`): not made again while the keyboard runs.
    private val rejectedAutoFixes = RecentRejections(REJECTED_CORRECTIONS_MAX)

    /**
     * The autocorrect the last commit made, for the strip: unlike [autocorrectUndo] it outlives
     * the next token, because the strip does. Cleared by any other commit.
     */
    private var lastAutocorrect: AutocorrectUndo? = null

    /**
     * Whether the user chose the last commit's spelling themselves (a bar or strip pick, or letters
     * kept after an undone correction), which the grammar pass then leaves alone; and the same for
     * the commit in progress.
     */
    private var lastCommitDeliberate = false
    private var nextCommitDeliberate = false
    private var midWordHistory: CommitHistory.Record? = null
    // The word reloadWordUnderCursor seeded back from the editor, if any. Read
    // once at commit to keep a re-commit of unchanged text from being learned
    // twice; see learnsOnCommit.
    private var reloadedWord: String? = null
    // Whether that reload came from the user's own editing (a backspace or a cursor placed at a
    // word's end) rather than an autospace taken back. A word edited by hand keeps its letters.
    private var reloadedByHand = false
    // What the bar showed when the reloaded word was committed, while the reload is untouched.
    private var reloadHistory: CommitHistory.Record? = null
    /**
     * Typed letters whose autocorrect the user took back with a backspace, lowercased, oldest
     * first. They are not corrected again while the keyboard runs, so an acronym or a name
     * undone once is not rewritten at every delimiter after it.
     */
    private val rejectedCorrections = RecentRejections(REJECTED_CORRECTIONS_MAX)
    // What the last commit taught, so a take-back takes back exactly that ([LearnedTakeBack]).
    private val takeBack = LearnedTakeBack()
    // The last commit, lowercased, while the +1 it earned can still be taken back by deleting it.
    private var lastCommitLearned by takeBack::commit

    // The one-shot Ctrl: set by CTRL_NEXT, spent by the next key.
    private var ctrlPending = false

    // Select on the editing page: moves extend the selection (SelectMode). Lit on its key.
    private var selecting = false

    private fun setSelecting(on: Boolean) {
        if (selecting == on) return
        selecting = on
        keyboardView?.selectLit = on
        DecodeTrace.log { "  select=$on" }
    }

    // Home or End pressed again goes on a line (LineEdgeRepeat).
    private val lineEdges = LineEdgeRepeat()

    // The word the cursor was parked inside when the bar was filled for it. It is not a word
    // in progress, so a letter typed there is an ordinary insertion. A pick re-reads both
    // halves before it rewrites anything.
    private var midWordOffer: WordAround? = null

    // The editor's selection, normalized so start <= end; equal means a plain cursor.
    // Insertions do not need it, since commitText replaces a selection itself. Backspace does:
    // deleteSurroundingText works relative to the selection and leaves it standing, so it
    // would delete a character beside the selection.
    private var selStart = 0
    private var selEnd = 0
    // Set when the latest decode of a swipe-bearing word returned no candidates:
    // the visible tentative is then a stale earlier partial decode that must not
    // be autospaced or learned.
    private var swipeDecodeEmpty = false

    private val sharedFiling = SharedWordFiling()
    private val lastCommit = CommitMemory()

    // The last commit while backspace eats into it, for the trace only. Kept apart
    // from lastCommit because the first backspace's abandonWord clears that.
    private var backspaceTarget: String? = null

    // True while the space directly before the cursor is one autospace put there,
    // not one the user typed. Only an automatic space is taken back by punctuation:
    // a deliberate space before a dash is the user's own and stays.
    private var autospaceInserted = false

    // The word the last retype rejected, armed for one decode. Behind its own setting, and
    // it demotes, not drops: the wanted word was among the alternates in only 5 of 12 chains,
    // and a retype aimed at a space must still reach the word it had.
    private var retypeRejected: String? = null

    // What the editor held before the cursor after the last retype that deleted, so the next
    // can go on to the word before it (retypeChains). Null after a retype that deleted nothing.
    private var retypeTail: String? = null

    // Where the last swiped word starts in the editor, while one backspace tap may still take
    // the whole of it (Prefs.BACKSPACE_WHOLE_WORD); -1 when disarmed. A start, not an end, so
    // a correction pick that rewrites the word keeps the arm. Spent by the next backspace press
    // whatever it deletes, and dropped when the user moves the cursor.
    private var wholeWordArmStart = -1

    // A word learned this session is not in the trie until a dictionary load merges it,
    // and nothing else triggers one mid-session.
    private var userDictReloadPending = false
    private val userDictReloadRunnable = Runnable {
        userDictReloadPending = false
        // Never swap the predictor mid-word: the candidates under a buffer already being
        // composed would change beneath it. Unlike the language-change path this must not
        // abandonWord either, so it waits instead.
        if (composer?.hasPendingWord == true) {
            scheduleUserDictReload()
        } else {
            DecodeTrace.log { "  userdict reload fire" }
            loadDictionaryAsync()
        }
    }

    // A parsed dictionary waiting for the word in progress to end (see loadDictionaryAsync),
    // checked again every HELD_INSTALL_POLL_MS until it installs. Main thread only, the same
    // thread touches arrive on, so no word can start between the check and the install.
    private val heldInstall = HeldInstall()
    private val heldInstallRunnable: Runnable = object : Runnable {
        override fun run() {
            // A held install never outlives the service: it would keep polling, holding the
            // dead service and its tries, and hand decodes to shut executors.
            if (destroyed) return
            if (heldInstall.release(installWaits())) {
                DecodeTrace.log { "  userdict install run" }
            } else if (heldInstall.isHeld) {
                mainHandler.postDelayed(this, HELD_INSTALL_POLL_MS)
            }
        }
    }

    /** The autocorrect confidence in this field: null (off) where the app asks for no suggestions. */
    private val autocorrectThreshold: Float?
        get() = if (editorState.noSuggestions) null else config.autocorrectConfidence

    private fun installWaits(): Boolean =
        holdsDictionaryInstall(tentativeLength, composer?.hasPendingWord == true)

    // Clears the spacebar's shortcut notice; the label has no timer of its own. See
    // showSpacebarNotice.
    private val spacebarNoticeRunnable = Runnable { keyboardView?.spacebarNotice = null }

    // A buffer whose decode came back empty is closed after a pause instead of
    // being left open. See staleBufferRunnable.
    private var stalePending = false
    private val staleBufferRunnable = Runnable {
        stalePending = false
        when (staleStep(literalGuess != null, lastCandidates.isNotEmpty())) {
            // The guess stays the word in hand, for a space to keep; the next gesture replaces it.
            StaleStep.OPEN -> {
                guessOpen = true
                DecodeTrace.log { "  literal guess open" }
            }
            StaleStep.KEEP_BAR -> closeBufferKeepBar()
            StaleStep.ABANDON -> abandonWord()
        }
    }

    /**
     * The keys a swipe buffer that decoded nothing wrote as its word ([writesGuess], upstream
     * Kinetica 3.3), or null. A space keeps and learns it; backspace takes it back whole.
     */
    private var literalGuess: String? = null

    /** Set once the stale pause passed with a guess on screen: the next gesture replaces it. */
    private var guessOpen = false

    // Set while the bar shows candidates of a buffer the stale timeout already closed:
    // the earlier decode still on screen, and what the editor held when the buffer closed, so
    // a pick can prove nothing moved since. Null otherwise.
    private var keptBar: KeptBar? = null

    /**
     * Taps go in letter by letter, never through the composer: peck mode, and a raw field (input
     * class 0, as in terminal apps), which reads key events and cannot take a rewritten word back.
     */
    private val literalOnly: Boolean get() = config.peckMode || editorState.raw

    private class KeptBar(val staleWord: String, val tailAtClose: String)

    // True while the space before the cursor is an autospace that followed a tapped word.
    // Only that kind is provisional: a swipe's space follows a finished gesture, so a letter
    // after it starts a new word.
    private var autospaceFromTaps = false

    // True when the word committed last was a lower-case `i` the pronoun rule capitalized.
    private var pronounCapital = false
    private var autospaceAt = 0L

    /**
     * Where a held autospace is owed, or -1. Mid-paragraph the editor often already has what
     * follows the word (`cats|.`, `word| next`), so [autospaceRunnable] writes no space there;
     * the space goes in front of the next word that starts at this offset instead. Without it
     * every inserted word after the first glued on (`triedto`): 59 of 132 autospaces in one
     * capture were held and none paid.
     */
    private var spaceOwedAt = -1
    private var spaceOwedFromTaps = false

    // True while the composer holds a word reloaded from the editor that has received no
    // token since. A reload is not a finished word: the user parked the cursor in it or a
    // delete laid it bare. WordComposer.seed decodes, and without this flag that decode
    // armed the autospace timer like a thumb's and put a second space in.
    private var seededWithoutTokens = false

    // The word as it stood before each of its gestures, for Prefs.BACKSPACE_UNDO.
    private val gestureUndo = GestureUndo()

    private var autospacePending = false
    private val autospaceRunnable = Runnable {
        autospacePending = false
        suggestionBar?.clearAutospaceTimer()
        val comp = composer
        val hasSwipe = comp?.hasSwipeToken() == true
        // The text preceding the word being written, i.e. the word's own letters dropped
        // off the end of what the editor holds. Read once: both questions below are about
        // its last character.
        val wokeJoiner =
            ich.textBeforeCursor(tentativeLength + 1)?.dropLast(tentativeLength) ?: ""
        val taps = autospacesTappedWord(
            enabled = config.autospaceTappedWords,
            hasSwipeToken = hasSwipe,
            literal = autospaceLiteral(lastLiteral),
            literalIsWord = predictor?.isWord(autospaceLiteral(lastLiteral)) == true || ownSpelling(autospaceLiteral(lastLiteral), whole = true),
            literalIsStandaloneLetter = standaloneLetter(autospaceLiteral(lastLiteral)),
            addressField = editorState.addressField,
            // Re-read when the timer fires, not at scheduling: this site inserts the space,
            // and the text can have moved since.
            joinedToWhatPrecedes = joinsPrecedingToken(wokeJoiner),
            joinedTokenIsWord = joinedTokenIsWord(),
            joinedByApostrophe = joinedByApostrophe(wokeJoiner),
            carriesNoToken = seededWithoutTokens,
        )
        val swipes = autospacesSwipedWord(
            hasSwipeToken = hasSwipe,
            addressField = editorState.addressField,
            carriesNoToken = seededWithoutTokens,
        )
        DecodeTrace.log {
            "  autospace wake lit=$lastLiteral pending=${comp?.hasPendingWord} " +
                "taps=$taps swipes=$swipes"
        }
        if (comp?.hasPendingWord == true && (swipes || taps)) {
            // Read before the word is finalized, which can rewrite it but never what follows.
            val after = if (config.tidySpaces) ich.textAfterCursor(2) else null
            if (!autospaceWanted(config.tidySpaces, after, config.noSpaceBefore)) {
                // The word still ends; the editor already has what should follow it.
                if (finalizePendingWord()) {
                    spaceOwedAt = cursorExpected()
                    spaceOwedFromTaps = taps
                    autospaceAt = SystemClock.uptimeMillis()
                    DecodeTrace.log {
                        "  autospace held before=${after?.firstOrNull()?.code} owed=$spaceOwedAt"
                    }
                    updateAutoShift()
                    refreshPredictions()
                }
                return@Runnable
            }
            if (finalizePendingWord()) {
                commitTracked(" ")
                autospaceInserted = true
                // Recorded after commitTracked, which clears the flag it sets.
                autospaceFromTaps = taps
                autospaceAt = SystemClock.uptimeMillis()
                DecodeTrace.log { "  autospace fire" }
                updateAutoShift()
                refreshPredictions()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        contentResolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, animatorScaleObserver,
        )
        touchModel.restore(getSharedPreferences(TOUCH_MODEL_PREFS, MODE_PRIVATE).getString(TOUCH_MODEL_KEY, null))
        touchModelSaved = touchModel.learned
        aimModel.restore(getSharedPreferences(TOUCH_MODEL_PREFS, MODE_PRIVATE).getString(AIM_MODEL_KEY, null))
        aimModelSaved = aimModel.learned
        // Settings > Dictionary and learning > Reset learned thumb positions bumps this counter.
        val touchFile = getSharedPreferences(TOUCH_MODEL_PREFS, MODE_PRIVATE)
        val resetListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == Prefs.TOUCH_MODEL_RESET) forgetThumbPositions()
        }
        touchResetListener = resetListener
        touchFile.registerOnSharedPreferenceChangeListener(resetListener)
        // Decode tracing, developer build only. Two-thumb gestures cannot be reproduced on
        // the JVM, so a capture of the real token buffer is the evidence for them. The
        // release source set's TraceRecorder is a stub that installs nothing.
        TraceRecorder.install(this)
        TraceRecorder.attachEngine(
            engine,
            TraceInfo(
                language = { config.language },
                alternate = { secondaryLanguage },
                britishSpelling = { config.britishSpelling },
                personal = {
                    personalCounts.isNotEmpty() || personalPairs.isNotEmpty() || blockedLoaded ||
                        secondaryCounts.isNotEmpty() || secondaryPairs.isNotEmpty() ||
                        extraCounts.isNotEmpty() || extraPairs.isNotEmpty()
                },
                dictOverride = { DictionaryStore.opensOverride(this, config.language) },
                suppressed = { editorState.teachesNothing },
            ),
        )
        // The developer build's switchable neural rerank; the release stub has none.
        // A switch on its screen rebuilds the predictors the way a dictionary change does.
        NeuralRerank.install(this) {
            loadDictionaryAsync()
            applyViewConfig()
        }
        // Lengths and flags only, never text: what a crash line records about the word in hand.
        TraceRecorder.crashState = {
            "tentative=$tentativeLength tokens=${composer?.tokenCount} offer=${midWordOffer != null} " +
                "kept=${keptBar != null} sel=$selStart,$selEnd field=${editorState.fieldKind}"
        }
        engine.maxPointers = 2
        @Suppress("DEPRECATION")
        vibrator = getSystemService(VIBRATOR_SERVICE) as? Vibrator
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        EdgeSwipeDefaults.applyTo(prefs)
        FieldWords.enabled = prefs.getBoolean(Prefs.FIELD_LEARNING, Prefs.DEFAULT_FIELD_LEARNING)
        config = KeyboardConfig.from(prefs, systemNight())
        RetypePenalties.enabled = prefs.getBoolean(Prefs.RETYPE_PENALTIES, Prefs.DEFAULT_RETYPE_PENALTIES)
        phraseChipOn = prefs.getBoolean(Prefs.PHRASE_CHIP, Prefs.DEFAULT_PHRASE_CHIP)
        usageOn = prefs.getBoolean(Prefs.USAGE_STATS, Prefs.DEFAULT_USAGE_STATS)
        engine.spaceDip = prefs.getBoolean(Prefs.SPACE_DIP, Prefs.DEFAULT_SPACE_DIP)
        applyFingerOffsets()
        livePreviewOn = prefs.getBoolean(Prefs.LIVE_PREVIEW, Prefs.DEFAULT_LIVE_PREVIEW)
        ShapeTemplates.enabled = prefs.getBoolean(Prefs.SHAPE_TEMPLATES, Prefs.DEFAULT_SHAPE_TEMPLATES)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ ->
            livePreviewOn = p.getBoolean(Prefs.LIVE_PREVIEW, Prefs.DEFAULT_LIVE_PREVIEW)
            ShapeTemplates.enabled = p.getBoolean(Prefs.SHAPE_TEMPLATES, Prefs.DEFAULT_SHAPE_TEMPLATES)
            val previous = config
            FieldWords.enabled = p.getBoolean(Prefs.FIELD_LEARNING, Prefs.DEFAULT_FIELD_LEARNING)
            config = KeyboardConfig.from(p, systemNight())
            RetypePenalties.enabled = p.getBoolean(Prefs.RETYPE_PENALTIES, Prefs.DEFAULT_RETYPE_PENALTIES)
            phraseChipOn = p.getBoolean(Prefs.PHRASE_CHIP, Prefs.DEFAULT_PHRASE_CHIP)
            usageOn = p.getBoolean(Prefs.USAGE_STATS, Prefs.DEFAULT_USAGE_STATS)
            engine.spaceDip = p.getBoolean(Prefs.SPACE_DIP, Prefs.DEFAULT_SPACE_DIP)
            // What decides the automatic space, whenever any of it changes and from wherever.
            if (config.autospace != previous.autospace || config.tidySpaces != previous.tidySpaces ||
                config.wordEndsOnSpace != previous.wordEndsOnSpace ||
                config.doubleSpacePeriod != previous.doubleSpacePeriod
            ) {
                DecodeTrace.log {
                    "config autospace=${config.autospace} tidy=${config.tidySpaces} " +
                        "wordEnds=${config.wordEndsOnSpace} doubleSpace=${config.doubleSpacePeriod}"
                }
            }
            applyViewConfig()
            if (config.fingerOffsets != previous.fingerOffsets) applyFingerOffsets()
            if (config.enabledLanguages != previous.enabledLanguages) syncEnabledSubtypes()
            // Its own branch: an expansion edit touches no dictionary or layout, and folding
            // it into the chain below would rebuild one.
            if (config.expansionGeneration != previous.expansionGeneration) {
                reloadExpansions()
            }
            if (config.incognito != previous.incognito) {
                // Applies to the field already open, not only the next one.
                fieldSession.setIncognito(config.incognito)
            }
            if (config.emojiSuggestions != previous.emojiSuggestions) refreshEmojiOffer()
            if (config.tapCalibration != previous.tapCalibration) tapCalibrator.apply("switch")
            if (config.peckMode != previous.peckMode) {
                // Entering or leaving literal mode mid-word would leave a
                // half-tracked tentative; settle it as plain text first.
                abandonWord()
            }
            if (config.language != previous.language) {
                // Before the layout is built, so the board comes out of the arrangement
                // the language asked for, not the one it replaces.
                applyArrangementForLanguage(p, config.language)
                // Swap layout immediately; predictions swap when the new
                // dictionary finishes parsing (the old one keeps serving).
                abandonWord()
                keyboardView?.setKeyboardLayout(alphaLayout())
                loadDictionaryAsync()
                requestLanguageSubtype(config.language)
            } else if (config.dictionaryGeneration != previous.dictionaryGeneration ||
                config.autoDetectLanguage != previous.autoDetectLanguage ||
                config.noPrimary != previous.noPrimary ||
                config.enabledLanguages != previous.enabledLanguages ||
                config.learnPhrases != previous.learnPhrases ||
                config.contactNames != previous.contactNames ||
                // British spelling is applied while the trie is built, so it
                // needs the same reload a stored-data change needs.
                config.britishSpelling != previous.britishSpelling
            ) {
                // Stored dictionary data changed, or the secondary-language
                // predictor must be loaded or dropped: reload in place.
                loadDictionaryAsync()
            } else if (config.keyArrangement != previous.keyArrangement ||
                config.homeRowSpreadPct != previous.homeRowSpreadPct ||
                // The apostrophe key reshapes the home row too.
                config.apostropheKey != previous.apostropheKey ||
                config.apostropheWidthPct != previous.apostropheWidthPct ||
                config.numberRowGapPct != previous.numberRowGapPct ||
                config.spaceRowGapPct != previous.spaceRowGapPct ||
                config.numberRowSizePct != previous.numberRowSizePct ||
                config.bottomRowSizePct != previous.bottomRowSizePct ||
                config.letterAlternates != previous.letterAlternates ||
                config.emojiKey != previous.emojiKey ||
                config.numberPriority != previous.numberPriority ||
                config.numberRow != previous.numberRow ||
                config.plainLetterAlternates != previous.plainLetterAlternates ||
                config.commaMode != previous.commaMode ||
                config.commaCustom != previous.commaCustom ||
                config.fieldKeys != previous.fieldKeys ||
                config.periodMode != previous.periodMode ||
                config.periodCustom != previous.periodCustom ||
                config.periodAlternates != previous.periodAlternates ||
                config.commaAlternates != previous.commaAlternates
            ) {
                closeEmojiPicker()
                keyboardView?.setKeyboardLayout(alphaLayout())
            } else if (config.symbolRowLines != previous.symbolRowLines || config.symbolAlternates != previous.symbolAlternates) {
                // An edit made with a symbol page up shows at once; otherwise the next page switch reads it.
                val shown = keyboardView?.shownBoard
                if (shown != null && shown in SymbolRows.PAGES) keyboardView?.setKeyboardLayout(symbolLayout(shown))
            } else if (config.editPage != previous.editPage && keyboardView?.shownBoard == EditPage.NAME) {
                keyboardView?.setKeyboardLayout(config.editPage.layout())
            }
        }
        prefListener = listener
        prefs.registerOnSharedPreferenceChangeListener(listener)
        loadDictionaryAsync()
        reloadExpansions()
        getSystemService(ClipboardManager::class.java)?.let { cm ->
            val l = ClipboardManager.OnPrimaryClipChangedListener { mainHandler.post { onClipChanged(cm) } }
            cm.addPrimaryClipChangedListener(l)
            clipListener = l
        }
        // The history is in memory, so images a previous process copied are no one's now.
        clipExecutor.execute { clipImages.sweep(emptySet()) }
    }

    override fun onDestroy() {
        destroyed = true
        contentResolver.unregisterContentObserver(animatorScaleObserver)
        loadGeneration.incrementAndGet()
        backdrop.shutdown()
        prefListener?.let {
            PreferenceManager.getDefaultSharedPreferences(this)
                .unregisterOnSharedPreferenceChangeListener(it)
        }
        NeuralRerank.detach()
        clipListener?.let { getSystemService(ClipboardManager::class.java)?.removePrimaryClipChangedListener(it) }
        clipListener = null
        smsCodes.unwatch()
        cancelUserDictReload()
        // Every posted callback goes before the executors shut: one running after would hand
        // work to a closed executor and throw on the main thread.
        mainHandler.removeCallbacksAndMessages(null)
        decodeExecutor.shutdown()
        previewExecutor.shutdown()
        alternateDecodeExecutor.shutdown()
        extraDecodeExecutor.shutdown()
        dbExecutor.shutdown()
        loadExecutor.shutdownNow()
        clipExecutor.shutdownNow()
        proofExecutor.shutdown()
        super.onDestroy()
    }

    private fun loadDictionaryAsync() {
        val lang = config.language
        // Auto-detect is pairwise: one resident secondaryPredictor, so with 3+ enabled
        // languages only the first non-active one participates (ADDING_A_LANGUAGE.md).
        // Lifting it costs a resident predictor per language and an N-way vote in WordComposer.
        // Same script only: another script's words cannot be drawn on this board, and its
        // codes would read this board's keys as its own letters.
        val sameScript = config.enabledLanguages.filter { it != lang && Alphabet.forLanguage(it) == Alphabet.forLanguage(lang) }
        val detectLang = if (config.autoDetectLanguage || config.noPrimary) sameScript.firstOrNull() else null
        // With no primary language, a third resident: the next enabled one in the same script.
        val extraLang = if (config.noPrimary && KineticaConstants.MAX_RESIDENT_LANGUAGES > 2) sameScript.getOrNull(1) else null
        if (destroyed) return
        val generation = loadGeneration.incrementAndGet()
        // True once a newer load (or onDestroy) has superseded this one.
        val stale = { destroyed || generation != loadGeneration.get() }
        loadExecutor.execute {
            // A load queued behind another that a newer one has already replaced: skip the parse.
            if (stale()) return@execute
            try {
                val loaded = DictionaryLoad(this).run(
                    DictionaryLoad.Plan(
                        lang = lang,
                        detect = detectLang,
                        extra = extraLang,
                        others = sameScript.filter { it != detectLang && it != extraLang },
                        learnPhrases = config.learnPhrases,
                        britishSpelling = config.britishSpelling,
                        contactNames = config.contactNames,
                    ),
                )
                // Parsed here, not in the install on the main thread (audit #180).
                val neural = NeuralRerank.prepare()
                val userRows = loaded.primary.rows
                val pairRows = loaded.primary.pairRows
                val blocked = loaded.blocked
                val allBlocked = loaded.allBlocked
                val dict = loaded.primary.dict
                val bigrams = loaded.primary.bigrams
                val trigrams = loaded.trigrams
                val alt = loaded.detect?.let { it.dict to it.bigrams }
                val altRows = loaded.detect?.rows.orEmpty()
                val altPairRows = loaded.detect?.pairRows.orEmpty()
                val extra = loaded.extra?.let { it.dict to it.bigrams }
                val extraRows = loaded.extra?.rows.orEmpty()
                val extraPairRows = loaded.extra?.pairRows.orEmpty()
                val others = loaded.others
                if (stale()) return@execute
                mainHandler.post {
                    // Checked again on the main thread, where installs and new loads both start.
                    if (stale()) return@post
                    blockedSpellings = allBlocked
                    // Installing replaces the composer, so a word typed while the parse ran would
                    // lose its tokens and fuse with the next one: wait for it to end (upstream 2.1.3).
                    val held = heldInstall.offer(installWaits()) install@{
                        // The user may have toggled languages again mid-parse, or while it was held,
                        // or a newer load may have started since.
                        if (lang != config.language || stale()) return@install
                        otherLexicon = SpellLexicon(others)
                        languageStreak.reset()
                        val counts = ConcurrentHashMap<String, Int>(userRows.size * 2)
                        for (row in userRows) counts[row.word] = row.frequency
                        personalCounts = counts
                        mergedOwnWords = dict.ownWords
                        blockedLoaded = blocked.isNotEmpty()
                        learnedCases[lang] = ConcurrentHashMap(casesOf(userRows))
                        detectLang?.let { learnedCases[it] = ConcurrentHashMap(casesOf(altRows)) }
                        extraLang?.let { learnedCases[it] = ConcurrentHashMap(casesOf(extraRows)) }
                        val pairs = pairMap(pairRows)
                        personalPairs = pairs
                        val passes = passMap(loaded.primary.passRows + loaded.detect?.passRows.orEmpty() + loaded.extra?.passRows.orEmpty())
                        nextPasses = passes
                        val p = NeuralRerank.primary(neural) { reranker, depth ->
                            WordPredictor(
                                dict.trie, bigrams, currentGeometry, dict.forms, counts, pairs, lang,
                                reranker = reranker, rerankDepth = depth, learnedOnly = dict.ownWords,
                                nextPasses = passes,
                            )
                        }
                        p.touchModel = touchModel
                        p.aimModel = aimModel
                        p.trigrams = trigrams
                        predictor = p
                        // No reranker and no touch or aim model: a preview is a first reading,
                        // and those models are written on the decode thread.
                        previewPredictor = WordPredictor(
                            dict.trie, bigrams, currentGeometry, dict.forms, counts, pairs, lang,
                            learnedOnly = dict.ownWords,
                        ).also { it.trigrams = trigrams }
                        val altCounts = ConcurrentHashMap<String, Int>(altRows.size * 2)
                        for (row in altRows) altCounts[row.word] = row.frequency
                        secondaryCounts = altCounts
                        val altPairs = pairMap(altPairRows)
                        secondaryPairs = altPairs
                        secondaryLanguage = detectLang
                        // WordComposer.merge tells the two lists apart by the language stamp.
                        secondaryPredictor = alt?.let { (d, b) ->
                            WordPredictor(
                                d.trie, b, currentGeometry, d.forms, altCounts, altPairs,
                                language = detectLang ?: "", learnedOnly = d.ownWords, nextPasses = passes,
                            )
                        }
                        val xCounts = ConcurrentHashMap<String, Int>(extraRows.size * 2)
                        for (row in extraRows) xCounts[row.word] = row.frequency
                        extraCounts = xCounts
                        val xPairs = pairMap(extraPairRows)
                        extraPairs = xPairs
                        extraLanguage = if (extra != null) extraLang else null
                        // A language that left (a switch from Polish) must not keep its standing.
                        momentum.retain(residentLanguages())
                        extraPredictor = extra?.let { (d, b) ->
                            WordPredictor(
                                d.trie, b, currentGeometry, d.forms, xCounts, xPairs,
                                language = extraLang ?: "", learnedOnly = d.ownWords, nextPasses = passes,
                            )
                        }
                        applyWordPenalties()
                        applyRetypePenalties(reload = true)
                        applyShapeTemplates(reload = true)
                        applySessionWords()
                        applyFieldWords(reload = true)
                        composer = WordComposer(
                            p, decodeExecutor, mainExecutor, this, alternateDecodeExecutor, extraDecodeExecutor,
                        ).also {
                            secondaryPredictor?.touchModel = touchModel
                            secondaryPredictor?.aimModel = aimModel
                            extraPredictor?.touchModel = touchModel
                            extraPredictor?.aimModel = aimModel
                            it.touchModel = touchModel
                            it.alternatePredictor = secondaryPredictor
                            TraceRecorder.attachComposer(it)
                            it.extraPredictor = extraPredictor
                            it.languageWeights = equalWeights()
                            it.oneLetterWord = { c -> StandaloneLetters.isWord(c, config.language) }
                            it.teachesNothing = { editorState.teachesNothing }
                        }
                        Log.i(
                            TAG,
                            "dictionary ready [$lang]: ${dict.trie.wordCount} words, " +
                                "${bigrams.size} bigrams (${bigrams.contextSize} behind the boost), ${dict.forms.size} display forms" +
                                (detectLang?.let { d -> ", auto-detect vs $d" } ?: "") +
                                (extraLanguage?.let { x -> " and $x" } ?: "") +
                                (if (config.noPrimary) ", no primary" else ""),
                        )
                    }
                    if (held) {
                        DecodeTrace.log { "  userdict install held lang=$lang" }
                        mainHandler.removeCallbacks(heldInstallRunnable)
                        mainHandler.postDelayed(heldInstallRunnable, HELD_INSTALL_POLL_MS)
                    }
                }
            } catch (e: IOException) {
                Log.e(TAG, "dictionary load failed for $lang", e)
            } catch (e: RuntimeException) {
                // On its own thread an exception kills the keyboard; the dictionary already
                // loaded keeps serving instead.
                Log.e(TAG, "dictionary load failed for $lang", e)
            }
        }
    }

    // Bundled layout names, listed once. The alpha layer falls back to plain qwerty when no
    // qwerty_<lang>.json is bundled, so a new language never inherits another language's
    // accent alternates.
    private val bundledLayouts: Set<String> by lazy {
        (assets.list("layouts") ?: emptyArray())
            .map { it.removeSuffix(".json") }
            .toSet()
    }

    /** Alpha layout with settings-driven mutations applied; the chain is [AlphaLayouts]. */
    // The field kind the letters on screen were built for: a new field of another kind
    // rebuilds them, so an email field's `@` does not follow the user into a message.
    private var layoutFieldKind = FieldKind.TEXT

    // The number pad was put up by a number field, not chosen: the next field takes it down.
    private var numpadAuto = false

    private fun alphaLayout(): KeyboardLayout =
        AlphaLayouts.build(layoutFor(AlphaLayouts.name(config, bundledLayouts)), config, editorState.fieldKind)
            .also {
                layoutFieldKind = editorState.fieldKind
                digitLetters = LayoutMutations.digitLetters(it)
            }

    // The letter under each numbers-row digit on the letters last built, for [fixDigitSlip].
    private var digitLetters: Map<Char, Char> = emptyMap()

    // ------------------------------------------------------------------ views

    override fun onCreateInputView(): View {
        val bar = SuggestionBarView(this)
        bar.listener = suggestionListener
        bar.flickEnabled = true

        val kv = KeyboardView(this)
        kv.engine = engine
        kv.listener = keyboardListener
        kv.setKeyboardLayout(alphaLayout())
        kv.setShiftUppercase(shift.isShifted)

        suggestionBar = bar
        keyboardView = kv
        emojiPicker = null

        val container = InputContainerView(
            this, bar, kv,
            barHeightPx = dpToPx(barHeightDp()),
            keyboardHeightPx = keyboardHeightPx(),
            minKeyboardPx = minKeyboardPx(),
            maxKeyboardPx = maxKeyboardPx(),
            onHeightCommitted = { px -> persistHeightPct(px) },
            handleHeightPx = dpToPx(config.dragHandleDp.toFloat()),
            bottomGapPx = dpToPx(config.bottomPadDp.toFloat()),
        )
        containerView = container
        container.followNavigationBarInset(edgeToEdge())
        container.proofStrip.listener = proofListener
        val frame = FloatingFrame(this, container)
        floating.frame = frame
        applyViewConfig()
        return frame
    }

    private fun applyFloating() {
        val container = containerView ?: return
        floating.apply(config, container) { dpToPx(it) }
    }

    /**
     * Floating, the app keeps the whole screen: it is not resized for the keyboard, and only
     * the keyboard's own rectangle takes touches, so the empty frame around it passes them on.
     */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        floating.computeInsets(outInsets, isInputViewShown)
    }

    private fun openEmojiPicker() {
        val container = containerView ?: return
        cancelAutospace()
        finalizePendingWord()
        // Built lazily and guarded: a throw from the picker's construction on this key path
        // kills the service. An optional panel that does not open is the right failure.
        val picker = emojiPicker ?: try {
            EmojiPickerView(
                this,
                assets = emojiStore.assets,
                languages = { (listOf(config.language) + config.enabledLanguages).distinct() },
                onEmoji = { recordEmojiUse(it); commitTracked(it) },
                onBackspace = { onBackspace() },
                onClose = { closeEmojiPicker() },
                onTones = { emojiStore.setTones(it) },
            ).also { emojiPicker = it }
        } catch (e: RuntimeException) {
            Log.w(TAG, "emoji picker unavailable", e)
            return
        }
        // Built lazily, so it misses the applyViewConfig that ran at startup.
        picker.theme = KeyboardTheme.resolve(
            this, config.themeMode, config.themeColor, config.themeBrightness,
        )
        // On open, not on every pick: the panel stays up while the user taps, and
        // re-ordering the first tab under a moving finger would shift the next cell.
        picker.recents = emojiStore.recents()
        picker.tones = emojiStore.tones
        picker.reset()
        container.showEmojiPicker(picker)
    }

    private fun closeEmojiPicker() {
        containerView?.hideEmojiPicker(emojiPicker)
    }

    /** Set when Back closed a panel, so its key-up is eaten too and never reaches the app. */
    private var backClosedPanel = false

    /**
     * Back closes what the keyboard has open (the emoji panel, the bar's word menu, Select)
     * before it closes the keyboard, as in other keyboards; a second Back hides it.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && event.repeatCount == 0 && isInputViewShown && closeOpenPanel()) {
            backClosedPanel = true
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && backClosedPanel) {
            backClosedPanel = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    /** Closes the innermost open panel; false when none was open. */
    private fun closeOpenPanel(): Boolean {
        if (emojiPicker?.visibility == View.VISIBLE) {
            closeEmojiPicker()
            DecodeTrace.log { "  back closed=emoji" }
            return true
        }
        if (suggestionBar?.wordMenuOpen == true) {
            suggestionBar?.closeWordMenu()
            DecodeTrace.log { "  back closed=word_menu" }
            return true
        }
        if (selecting) {
            setSelecting(false)
            DecodeTrace.log { "  back closed=select" }
            return true
        }
        return false
    }

    private fun layoutFor(name: String): KeyboardLayout =
        layouts.getOrPut(name) { LayoutLoader.load(assets, "layouts/$name.json") }

    /**
     * Symbol page `symbols` or `symbols2` with the user's rows over the bundled ones, and the
     * user's long-press lists over theirs; an action written by name in a list runs, as in a
     * letter's (#120).
     */
    private fun symbolLayout(name: String): KeyboardLayout {
        val page = SymbolRows.pageOf(name)
        val rows = SymbolRows.apply(layoutFor(name), page, config.symbolRows(page))
        val lists = config.symbolAlternates.mapValues { (_, list) -> list.map(AlphaLayouts::cell) }
        return SymbolRows.withLists(rows, lists)
    }

    // Bounds arithmetic lives in KeyboardHeights, which is pure and testable: an inverted
    // min..max range once made coerceIn throw and crashed the process.
    private fun minKeyboardPx(): Int = numberRowPx(
        KeyboardHeights.minPx(resources.displayMetrics.heightPixels, resources.displayMetrics.density),
    )

    private fun maxKeyboardPx(): Int =
        numberRowPx(KeyboardHeights.maxPx(resources.displayMetrics.heightPixels))

    /**
     * The board's height for a letter area of [letterPx]: grown for the numbers row and the
     * outer rows' gaps and sizes, so the height setting and its bounds keep meaning the letters.
     */
    private fun numberRowPx(letterPx: Int): Int = KeyboardHeights.boardPx(letterPx, KeyboardHeights.growth(config))

    private fun persistHeightPct(px: Int) {
        val letterPx = KeyboardHeights.letterPx(px, KeyboardHeights.growth(config))
        val pct = KeyboardHeights.pctFor(letterPx, resources.displayMetrics.heightPixels)
        val key = if (isLandscape()) Prefs.KEYBOARD_HEIGHT_PCT_LANDSCAPE else Prefs.KEYBOARD_HEIGHT_PCT
        PreferenceManager.getDefaultSharedPreferences(this)
            .edit().putInt(key, pct).apply()
    }

    /** The installed predictor's decoder switches (#184), or the global ones before an install. */
    private fun decoder(): DecoderConfig = predictor?.config ?: DecoderConfig.global

    private fun edgeToEdge(): Boolean =
        NavInsets.edgeToEdge(Build.VERSION.SDK_INT, applicationInfo.targetSdkVersion)

    /** Landscape sizes: the phone turned, or an unfolded foldable's near-square screen ([ScreenOrientation]). */
    private fun isLandscape(): Boolean =
        ScreenOrientation.landscape(resources.configuration, PreferenceManager.getDefaultSharedPreferences(this))

    /** Pushes the current [config] and editor-derived flags into the views. */
    private fun applyViewConfig() {
        val kv = keyboardView ?: return
        kv.zenMode = config.zenMode
        kv.motion = config.motion
        kv.animatorScale = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        kv.holdMenuOnLift = config.holdMenuOnLift
        // A swipe trail visually leaks what was typed, so a password field never draws
        // one. A no-learning field does: the trail shows the user their own thumb and is
        // gone in 250 ms. In peck mode swipes do nothing, so a trail would advertise a
        // gesture that has no effect.
        kv.trailsEnabled = !editorState.privateMode && !literalOnly
        // Per field: the key names the action enter will run, and its hold offers a newline
        // whenever enter itself will not write one.
        kv.enterNewlineCell =
            EnterBehavior.tap(editorState, config.enterAction, config.enterHoldSends) is EnterBehavior.Result.Action
        kv.enterActionCell = EnterBehavior.holdAction(editorState, config.enterHoldSends) != null
        kv.enterLabel = EnterBehavior.labelKind(editorState, config.enterAction, config.enterHoldSends)
            ?.let { enterLabelText(it) }
        if (!config.typingSpeed || editorState.privateMode) kv.speedLabel = null
        val theme = KeyboardTheme.resolve(
            this, config.themeMode, config.themeColor, config.themeBrightness,
        )
        kv.theme = theme
        suggestionBar?.theme = theme
        containerView?.applyTheme(theme)
        emojiPicker?.theme = theme
        backdrop.refresh(config.backdropStamp) { applyBackdrop() }
        applyBackdrop()
        applyNavigationBarColor(theme)
        kv.trailBaseHue =
            if (config.trailColorMode == "theme") theme.accentHue else config.trailBaseHue
        kv.setTrailTone(config.trailSaturation, config.trailValue)
        kv.trailStyle = config.trailStyle
        kv.trailWidthDp = config.trailWidthDp
        kv.trailAlphaPct = config.trailAlphaPct
        kv.pressEffect = config.pressEffect
        kv.swipeLook = config.swipeLook
        kv.keyBorderDp = config.keyBorderDp
        kv.longPressMs = config.longPressMs
        kv.chordArmMs = config.chordArmMs
        kv.chordLabelsEnabled = config.chordLabels
        kv.spaceChordArmMs = config.spaceChordArmMs
        kv.layoutMode = config.layoutMode
        kv.landscapeSplitGapPct = config.landscapeSplitGapPct
        kv.splitGapPct = config.splitGapPct
        kv.keyGapPct = config.keyGapPct
        val arranged = LandscapeArrangement.appliesTo(
            isLandscape(), resources.configuration.screenWidthDp, config.wideArrangement,
        )
        kv.landscapeArrangement = if (arranged) config.landscapeArrangement else null
        kv.popupColumns = config.popupColumns
        kv.autospaceDot = config.autospace
        kv.backspaceCharSlide = config.backspaceCharSlide
        kv.backspacePunctuationStops = config.backspacePunctuationStops
        kv.shiftSwapsSlides = config.shiftSwapsSlides
        kv.backspaceStepDp = config.backspaceStepDp
        kv.spacebarStepDp = config.spacebarStepDp
        kv.spacebarWordSlide = config.spacebarWordSlide
        kv.spacelessSpace = config.spacelessSpace
        kv.doubleSpacePeriod = config.doubleSpacePeriod
        kv.editFromMenu = config.editFromMenu
        kv.languageLabel = spacebarLabel()
        // When enabled, layer the layout-derived implicit alternate
        // swipes under the user/built-in bindings (explicit shadows implicit).
        // Synthesized from the active-language alpha layout, so qwerty_es "n"
        // yields "!" and each language's digits/symbols follow its own keys.
        kv.edgeSwipeBindings = if (config.alternateSwipes) {
            // And both symbol pages: up on their top row, down on their lowest symbol row (upstream 3.0.2).
            EdgeSwipeBindings.withImplicitAlternates(
                alphaLayout(), config.edgeSwipes, listOf(symbolLayout("symbols"), symbolLayout("symbols2")),
            )
        } else {
            config.edgeSwipes
        }
        suggestionBar?.reinforceIncrement = config.reinforceIncrement
        suggestionBar?.reinforceStepDp = config.reinforceStepDp
        suggestionBar?.badgesWhileAdjusting = config.badgesWhileAdjusting
        suggestionBar?.textScale = config.barTextScale
        suggestionBar?.recentTextScale = config.recentTextScale
        suggestionBar?.compactWords = config.barCompact
        suggestionBar?.middleCut = config.barMiddleCut
        suggestionBar?.recentSwipeReversed = config.recentSwipeReversed
        suggestionBar?.retypeButton = config.retypeButton
        suggestionBar?.retypeButtonDp = config.retypeButtonDp
        suggestionBar?.menuButton = config.barMenuButton
        // Resolved here, not in the views, so the language cell drops out below two enabled
        // languages on both surfaces alike.
        barActions = ActionRow.resolve(
            config.barActions, config.enabledLanguages.size, ActionRow.ALL.size, config.barActionOrder,
        )
        menuActions = ActionRow.resolve(
            config.menuActions, config.enabledLanguages.size, ActionRow.ALL.size, config.menuActionOrder,
        )
        suggestionBar?.actions = barActions.map { ActionRow.glyph(it) }
        kv.modeMenuCells = menuActions.map { ActionRow.glyph(it) }
        keyboardView?.sidePadDp = config.sidePadDp
        containerView?.setBottomGap(dpToPx(config.bottomPadDp.toFloat()))
        containerView?.setBarHeight(dpToPx(barHeightDp()))
        containerView?.setProofreadHeight(if (proofreadOn()) dpToPx(PROOF_STRIP_DP) else 0)
        containerView?.setHeightBounds(minKeyboardPx(), maxKeyboardPx())
        suggestionBar?.tallFactor = if (config.recentWords) KeyboardHeights.RECENT_BAR_TALL else 1f
        applyFloating()
        val targetH = keyboardHeightPx()
        val lp = kv.layoutParams
        if (lp != null && lp.height != targetH) {
            lp.height = targetH
            kv.requestLayout()
        }
    }

    /** The background image under the bar and keys, or each view's own fill when there is none. */
    private fun applyBackdrop() {
        val image = backdrop.bitmap
        val on = image != null
        val cut = if (isLandscape()) config.backdropCropLandscape else config.backdropCrop
        containerView?.setBackdrop(image, BackdropFit.alpha255(config.backdropAlphaPct), BackdropCrop.parse(cut))
        keyboardView?.setBackdropLook(on, BackdropFit.alpha255(config.keyAlphaPct))
        suggestionBar?.overBackdrop = on
    }

    /**
     * Paints the system navigation bar to match the keyboard; left alone it is a black band
     * under a themed keyboard.
     *
     * Icon contrast comes from the background's luminance, so it holds for a custom hue too.
     * Edge-to-edge (targetSdk 35 on Android 15) ignores navigationBarColor: there the container
     * pads itself by the bar's inset and its gap paints the band ([NavInsets], #186).
     */
    private fun applyNavigationBarColor(theme: KeyboardTheme) {
        val w = window?.window ?: return
        if (!edgeToEdge()) {
            @Suppress("DEPRECATION")
            w.navigationBarColor = theme.background
        }
        val lightBackground = Hsv.luminance(theme.background) > 0.5
        WindowInsetsControllerCompat(w, w.decorView)
            .isAppearanceLightNavigationBars = lightBackground
    }

    /**
     * Spacebar status text. The language code shows only with several languages enabled,
     * since alone it carries no information. Peck mode appends a TAP marker so the disabled
     * gesture engine is visible at a glance.
     */
    private fun spacebarLabel(): String? {
        val parts = ArrayList<String>(2)
        if (config.enabledLanguages.size > 1) parts.add(config.language.uppercase())
        if (config.peckMode) parts.add("TAP")
        if (config.incognito) parts.add(INCOGNITO_TAG)
        NeuralRerank.spacebarTag()?.let { parts.add(it) }
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The phone going into or out of dark mode switches between the day and night themes.
        val night = LookSets.systemNight(newConfig.uiMode)
        if (night != configNight) {
            configNight = night
            config = KeyboardConfig.from(PreferenceManager.getDefaultSharedPreferences(this), night)
        }
        if (keyboardView != null) {
            setInputView(onCreateInputView())
        }
    }

    /** The night state [config] was last read for. */
    private var configNight = false

    /** Whether the phone is in dark mode now; remembered, so a change of it is noticed. */
    private fun systemNight(): Boolean =
        LookSets.systemNight(resources.configuration.uiMode).also { configNight = it }

    private fun keyboardHeightPx(): Int = numberRowPx(
        KeyboardHeights.targetPx(
            resources.displayMetrics.heightPixels,
            resources.displayMetrics.density,
            if (isLandscape()) config.heightPctLandscape else config.heightPct,
        ),
    )

    private fun dpToPx(dp: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics,
    ).toInt()

    // ------------------------------------------------------------- lifecycle

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        // Ctrl held for the next key, and Select, belong to the field they were set in.
        if (!restarting) {
            dipWords.clear()
            ctrlPending = false
            setSelecting(false)
            lineEdges.clear()
        }
        // An app's restartInput lands here too and clears the bar with it.
        DecodeTrace.log {
            "  start restarting=$restarting pending=${tentativeLength > 0 || composer?.hasPendingWord == true}"
        }
        // The old field's word ends under the old field's privacy. A restart (restarting=true)
        // skips onFinishInput, and abandoning after the new state is set would let a password
        // field's buffer reach the DEV trace once the same view turns into a plain field.
        fieldSession.start(
            EditorState.from(attribute, packageName),
            FieldClass.of(attribute?.inputType ?: 0, attribute?.imeOptions ?: 0),
            config.incognito,
        ) {
            abandonWord()
            composer?.reset()
            ich.invalidate()
        }
        synchronizeLanguageOnStart()
        sentenceWords.clear()
        sentencePlan = null
        applyFieldWords(reload = false)
        applySessionWords()
        backspaceTarget = null
        spaceOwedAt = -1
        abandonWord()
        composer?.reset()
        recentWords.clear()
        typingSpeed.clear()
        autospacePace.clear()
        mainHandler.removeCallbacks(speedHideRunnable)
        keyboardView?.speedLabel = null
        selectionLedger.clear()
        commitHistory.clear()
        autocorrectUndo = null
        autoFixUndo = null
        recaseUndo = null
        // A field can open with text already selected, so seed from the editor. Either offset
        // is -1 when the editor did not report one, which means no selection.
        val s = attribute?.initialSelStart ?: -1
        val e = attribute?.initialSelEnd ?: -1
        setSelectionCache(s, e)
        // Reset the keyboard in every new field: caps lock ends with the field it was set in
        // (upstream Kinetica 3.1). Off, caps lock is the user's and stays.
        if (endsCapsLockOnStart(restarting, config.lettersOnNewField, shift.state == ShiftState.State.CAPS_LOCK)) {
            shift.endCapsLock()
            keyboardView?.setShiftUppercase(shift.isShifted)
            DecodeTrace.log { "  caps lock ended src=field" }
        }
        // A field that asks for no sentence caps, an address above all, must not inherit the
        // capital the last field armed.
        if (!editorState.capSentences && shift.state == ShiftState.State.SHIFT) {
            shift.autoShift(false)
            keyboardView?.setShiftUppercase(shift.isShifted)
        }
        updateAutoShift()
        reloadChords()
        emojiStore.reload()
        // The calibration field reads taps raw; every other field reads them through the fit.
        tapCalibrator.onStart()
        writeDictation(attribute)
    }

    /** Writes what the speech recognizer heard, once the field it was asked in is back. */
    private fun writeDictation(info: EditorInfo?) {
        val text = VoiceInput.take(info?.packageName, info?.fieldId ?: 0, SystemClock.uptimeMillis()) ?: return
        val written = VoiceInput.joined(ich.textBeforeCursor(1), text)
        DecodeTrace.log { "  voice wrote chars=${written.length}" }
        commitTracked(written)
        updateAutoShift()
    }

    /** Mirrors the expansion table into memory, on the database thread. */
    private fun reloadExpansions() {
        dbExecutor.execute {
            val rows = try {
                KineticaDb.get(this).expansions().all()
            } catch (e: RuntimeException) {
                Log.w(TAG, "expansion table unavailable", e)
                emptyList()
            }
            // Every target, in position order: a trigger with several offers them on the bar.
            expansionTable = ExpansionTable(
                rows.filter { it.trigger.isNotEmpty() }
                    .groupBy { it.trigger }
                    .mapValues { (_, r) -> r.sortedBy { it.position }.map { it.target } },
            )
        }
    }

    private fun reloadChords() {
        dbExecutor.execute {
            val rows = try {
                // First, so the old reserved keys are rows before the map is built.
                ChordDefaults.applyTo(this)
                KineticaDb.get(this).chordShortcuts().all()
            } catch (e: RuntimeException) {
                Log.w(TAG, "chord table unavailable", e)
                emptyList()
            }
            val map = HashMap<ChordKey, String>(rows.size * 2)
            for (row in rows) {
                val key = ChordKey.decode(row.chord) ?: continue
                if (row.expansion.isNotEmpty()) map[key] = row.expansion
            }
            chordMap = map
        }
    }

    override fun onStartInputView(editorInfo: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(editorInfo, restarting)
        suggestionBar?.clearSuggestions()
        suggestionBar?.closeMenu()
        suggestionBar?.closeWordMenu()
        updateBarWordPending()
        keyboardView?.setShiftUppercase(shift.isShifted)
        closeEmojiPicker()
        val onLetters = keyboardView?.showsLetters ?: true
        // Left by hand in the meantime, the pad is no longer the field's to take down.
        if (onLetters) numpadAuto = false
        when {
            opensOnNumpad(restarting, config.numpadForNumbers, editorState.fieldKind == FieldKind.NUMERIC) -> {
                keyboardView?.setKeyboardLayout(layoutFor("numpad"))
                numpadAuto = true
            }
            // A pad a number field put up goes with it, whatever the letters setting, and so does
            // the editing page: it is for the field it was opened in.
            opensOnLetters(
                restarting,
                config.lettersOnNewField || numpadAuto || keyboardView?.shownBoard == EditPage.NAME,
                onLetters,
            ) -> {
                keyboardView?.setKeyboardLayout(alphaLayout())
                numpadAuto = false
            }
            onLetters && !restarting && editorState.fieldKind != layoutFieldKind ->
                keyboardView?.setKeyboardLayout(alphaLayout())
        }
        applyViewConfig()
        watchCodes(editorInfo)
        scheduleProofread()
    }

    override fun onFinishInput() {
        codeOffers.fieldFinished()
        containerView?.hideInlineStrip()
        mainHandler.removeCallbacks(proofRunnable)
        proofGeneration++
        proofState = null
        containerView?.proofStrip?.show(null)
        abandonWord()
        composer?.reset()
        saveShapeTemplates()
        saveTouchModel()
        saveFieldWords()
        saveRetypePenalties()
        saveUsage()
        // A notice belongs to the field it was shown in, not to the next one.
        clearSpacebarNotice()
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd,
        )
        // The text around the cursor may have changed with it, by the app's hand or ours.
        ich.invalidate()
        // Recorded on every update, including the ones this service caused: after
        // its own edit the cursor is where the editor says it is, and the delete
        // paths read these offsets.
        setSelectionCache(newSelStart, newSelEnd)
        scheduleProofread()
        // A report is the keyboard's own only when it lands where one of its edits put the
        // cursor; counting reports drifted and swallowed the user's moves.
        val verdict = selectionLedger.judge(newSelStart, newSelEnd, SystemClock.uptimeMillis())
        if (verdict == SelectionLedger.Verdict.USER) {
            autocorrectUndo = null
            autoFixUndo = null
            recaseUndo = null
            wholeWordArmStart = -1
            lineEdges.onUserMove(SystemClock.uptimeMillis())
        }
        if (verdict != SelectionLedger.Verdict.USER) {
            DecodeTrace.log {
                val kind = if (verdict == SelectionLedger.Verdict.OWN) "own" else "mismatch"
                "  selection $kind old=$oldSelStart,$oldSelEnd new=$newSelStart,$newSelEnd left=${selectionLedger.pending}"
            }
            return
        }
        // The user moved the cursor themselves: the pending word is no longer under
        // the cursor, abandon it.
        if (tentativeLength > 0 || composer?.hasPendingWord == true) {
            // Printed because it clears a live bar: an editor that reports a move the user
            // never made shows up here.
            DecodeTrace.log {
                "  selection user old=$oldSelStart,$oldSelEnd new=$newSelStart,$newSelEnd abandon len=$tentativeLength"
            }
            abandonWord()
        }
        // ...and if they parked it at the end of a word, reopen that one so it can be extended
        // and the bar offers alternatives for it. reloadWordUnderCursor refuses when a letter
        // follows the cursor, and re-seeds the word as tap anchors: WordComposer.seed decodes,
        // so the alternatives arrive through the ordinary candidates path.
        // The word comes back as letters, not as its gesture, so the alternatives are spelling
        // neighbours of what is written, not the original decode's list.
        if (reopensWordUnderCursor(selectionLength(), newSelStart, newSelEnd)) {
            // Inside a word, the whole word is offered; only at its end is it reopened. The
            // reload alone would have reopened `don` out of `don|'t`, whose guard asks for a
            // letter after the cursor and an apostrophe is none.
            if (!offerMidWord()) reloadWordUnderCursor()
        }
        // The correction strip names the text before the cursor, which a selection is not. A
        // pick would delete text beside the selection and replace the selection too. Only the
        // selection case: a plain cursor move already clears the strip through abandonWord,
        // and widening this would lose the strip in any editor the ledger misjudges.
        if (selectionLength() > 0) clearCorrection()
        // The shift was decided for the old cursor position: after a period, a cursor moved back
        // into the sentence would capitalize the next letter.
        if (selectionLength() == 0) updateAutoShift()
        refreshPredictions()
        refreshEmojiOffer()
    }

    /** Normalized selection; -1 from the editor means "unknown", i.e. none. */
    private fun setSelectionCache(start: Int, end: Int) {
        if (start < 0 || end < 0) {
            selStart = 0
            selEnd = 0
            return
        }
        selStart = minOf(start, end)
        selEnd = maxOf(start, end)
    }

    private fun selectionLength(): Int = selEnd - selStart

    // -------------------------------------------------- engine listener (UI)

    /**
     * The words still owed from a stroke that dipped to the spacebar ([Prefs.SPACE_DIP]). Each
     * waits for the decode of the word before it, because a space ends a word with what its
     * decode wrote, and that arrives after the lift.
     */
    private val dipWords = ArrayDeque<InputToken>()
    private var payingDip = false

    private val payDip = Runnable {
        val next = dipWords.removeFirstOrNull() ?: return@Runnable
        if (composer?.hasPendingWord != true) {
            // The word before the dip is gone (a field change, a cursor move): so is the rest.
            dipWords.clear()
            return@Runnable
        }
        DecodeTrace.log { "  space dip pays space, left=${dipWords.size}" }
        TraceRecorder.key("space", SystemClock.uptimeMillis())
        payingDip = true
        try {
            onSpace()
            onTokenFinalized(next)
        } finally {
            payingDip = false
        }
    }

    override fun onSpaceDip(words: List<InputToken>) {
        // Peck mode ignores swipes, and with no dictionary there is no decode to wait for.
        if (literalOnly || composer == null) {
            words.forEach { onTokenFinalized(it) }
            return
        }
        onTokenFinalized(words[0])
        dipWords.addAll(words.subList(1, words.size))
    }

    override fun onTokenFinalized(token: InputToken) {
        endPreview()
        if (editorState.calibrationWord != null) tapCalibrator.runToken(token)
        // A new touch while a dip's words are still owed: the user has moved on.
        if (!payingDip && dipWords.isNotEmpty()) {
            mainHandler.removeCallbacks(payDip)
            dipWords.clear()
        }
        shift.onOtherKey()
        autocorrectUndo = null
        autoFixUndo = null
        recaseUndo = null
        cancelAutospace()
        clearCorrection()
        // A tapped letter under the one-shot Ctrl is a key combination, not a letter; a swipe
        // is a word and lets Ctrl go.
        if (ctrlPending) {
            if (token is TapToken && consumeCtrl(boardAlphabet.charOf(token.code).toString())) return
            if (token is SwipeToken) {
                ctrlPending = false
                DecodeTrace.log { "  ctrl dropped src=swipe" }
            }
        }
        // After the stale pause a guess is replaced, not added to: the gesture starts the word again.
        if (guessOpen) dropGuess("gesture")
        // A new gesture starts a new word; a kept bar belongs to the one before it.
        keptBar = null
        if (wordStartMs < 0) wordStartMs = token.tStart
        wordEndMs = token.tEnd
        // Peck-type mode: pure literal insertion. Taps commit their letter
        // (shift-aware) and never feed the composer, so there is no pending
        // word, no suggestions, no autocorrect, and no learning; swipes are
        // ignored outright. For out-of-dictionary text the engine mangles.
        if (literalOnly) {
            if (token is TapToken) {
                val ch = shift.apply(boardAlphabet.charOf(token.code))
                commitTracked(ch.toString())
                if (shift.state == ShiftState.State.SHIFT) {
                    shift.onLetterCommitted()
                    keyboardView?.setShiftUppercase(shift.isShifted)
                }
            }
            return
        }
        val comp = composer
        when (token) {
            is TapToken -> {
                // Long presses never reach here: the view's hold timer cancels the engine
                // pointer and opens the alternates popup.
                //
                // A space held after the last word is written first, so the state below is the
                // one a fired autospace leaves, retraction included.
                if (tentativeLength == 0 && comp?.hasPendingWord != true) payOwedSpace()
                // Before anything is committed, because commitTracked clears the flag this
                // reads: a letter straight after a tapped word's autospace says the word was
                // not over, so the space goes and the word comes back. An early space costs
                // no backspace.
                val fusedBase = wordBeforeAutospace(
                    ich.textBeforeCursor(KineticaConstants.MAX_WORD_LEN + 2) ?: "",
                )
                if (retractsAutospace(
                        fromTappedWord = autospaceFromTaps && autospaceInserted,
                        tentativeLength = tentativeLength,
                        elapsedMs = SystemClock.uptimeMillis() - autospaceAt,
                        windowMs = config.autospaceRetractMs,
                        // The word this letter would rejoin, asked of the dictionary, not the
                        // clock. Read from the editor, not lastLiteral, so it agrees with what
                        // reloadWordUnderCursor puts back.
                        fusedIsPrefix = fuseIsLivePrefix(fusedBase, boardAlphabet.charOf(token.code)),
                        swipeStartedFirst = engine.swipeHeldSince(token.tStart),
                    )
                ) {
                    // The letter that caused this: the reopened word must land before it.
                    retractAutospace(token.tStart)
                }
                rememberWordBeforeGesture()
                if (tentativeLength == 0) wordShift = shift.state
                val ch = shift.apply(boardAlphabet.charOf(token.code))
                commitTracked(ch.toString())
                tentativeLength += 1
                tentativeWord += ch
                if (shift.state == ShiftState.State.SHIFT) {
                    shift.onLetterCommitted()
                    keyboardView?.setShiftUppercase(shift.isShifted)
                }
                // Cleared here, not at the top of this method: retractAutospace above reloads
                // the word inside this call, so an earlier clear would be undone by the
                // reload and the token's decode would stay suppressed.
                seededWithoutTokens = false
                if (token is TapToken) tapCalibrator.noteTap(token)
                comp?.onToken(token)
            }
            is SwipeToken -> {
                // Only for the word's first token. A two-thumb word whose first stroke lifted
                // while the other thumb was still down shows nothing yet, and that first
                // stroke has already spent the auto-shift: `trying` after `example. `.
                if (tentativeLength == 0 && comp?.hasPendingWord != true) {
                    payOwedSpace()
                    wordShift = shift.state
                }
                if (comp == null) {
                    Log.w(TAG, "swipe before dictionary ready, dropped")
                    return
                }
                rememberWordBeforeGesture()
                seededWithoutTokens = false
                comp.peckSplit = comp.hasPendingWord && (peckSplitAllowed() || latticeAllowed())
                comp.onToken(token)
                if (shift.state == ShiftState.State.SHIFT) {
                    shift.onLetterCommitted()
                    keyboardView?.setShiftUppercase(shift.isShifted)
                }
            }
        }
    }

    /** The word as it stands before the gesture about to join it; see [undoLastGesture]. */
    private fun rememberWordBeforeGesture() {
        if (!config.backspaceUndo) return
        val comp = composer ?: return
        gestureUndo.push(
            GestureUndo.State(tentativeWord, comp.tokenCount, shift.state, wordShift, swipeDecodeEmpty),
        )
    }

    /**
     * Takes the word's last tap or swipe back (upstream Kinetica 2.1.2): the editor shows the
     * word as it stood before it and the composer decodes the tokens before it again, so the
     * bar comes back as it was. Until the next gesture the word stays open: no automatic space
     * arms on the decode.
     */
    private fun undoLastGesture(): Boolean {
        val comp = composer ?: return false
        val state = gestureUndo.pop() ?: return false
        val from = comp.tokenCount
        if (state.tokens >= from) {
            gestureUndo.clear()
            return false
        }
        DecodeTrace.log { "  backspace undo tokens=$from->${state.tokens} text=${state.text}" }
        replaceTentative(state.text)
        if (state.tokens == 0) {
            abandonWord()
        } else {
            wordShift = state.wordShift
            swipeDecodeEmpty = state.decodeEmpty
            // The decode of the tokens kept writes a guess again if it finds nothing.
            literalGuess = null
            guessOpen = false
            seededWithoutTokens = true
            lastCandidates = emptyList()
            lastTentative = null
            lastLiteral = ""
            suggestionBar?.clearSuggestions()
            comp.truncate(state.tokens)
            updateBarWordPending()
        }
        // A capital the undone letter spent comes back with it.
        if (state.shift == ShiftState.State.SHIFT && shift.state == ShiftState.State.NONE) {
            shift.autoShift(true)
            keyboardView?.setShiftUppercase(shift.isShifted)
        }
        return true
    }

    override fun onKeyTransition(streamId: StreamId, code: Int) {
        keyboardView?.onEngineKeyTransition(streamId, code)
        requestPreview()
    }

    override fun onAllPointersUp() = endPreview()

    // The live word preview (#140): the word the swipe in progress reads as so far, on the
    // spacebar. Asked for at every key a swipe enters; one decode at a time, and a request
    // that arrives during one is run once after it. Main thread only.
    private var previewPredictor: WordPredictor? = null
    private var livePreviewOn = false
    private var previewRunning = false
    private var previewPending = false
    private var previewGeneration = 0

    private fun requestPreview() {
        if (!livePreviewOn || editorState.privateMode) return
        if (previewRunning) {
            previewPending = true
            return
        }
        val p = previewPredictor ?: return
        val live = engine.previewTokens()
        if (live.isEmpty()) return
        // The taps and swipes of this word already lifted, then the ones still down.
        val tokens = (composer?.tokensSnapshot().orEmpty() + live).sortedBy { it.tStart }
        val context = composer?.contextSnapshot().orEmpty()
        val generation = previewGeneration
        previewRunning = true
        previewExecutor.execute {
            val lead = try {
                // Held and dropped: a preview's lines would read as real decodes in the trace.
                DecodeTrace.holding { p.decode(tokens, context) }.first.firstOrNull()?.word
            } catch (e: RuntimeException) {
                null
            }
            mainHandler.post {
                previewRunning = false
                if (generation != previewGeneration) return@post
                keyboardView?.previewLabel = lead?.let { displayWord(it) }
                if (previewPending) {
                    previewPending = false
                    requestPreview()
                }
            }
        }
    }

    /** The swipe ended or was dropped: the preview goes, and a decode still running shows nothing. */
    private fun endPreview() {
        previewGeneration++
        previewPending = false
        keyboardView?.previewLabel = null
    }

    // -------------------------------------------------- composer callbacks

    override fun onCandidates(
        candidates: List<WordCandidate>,
        tentative: WordCandidate?,
        literal: String,
        generation: Int,
    ) {
        val rejected = retypeRejected
        val ranked = demoteRejected(candidates, rejected)
        // Spent on the first decode that has anything to say, so an empty one in between
        // does not waste it.
        if (candidates.isNotEmpty()) retypeRejected = null
        if (ranked !== candidates) DecodeTrace.log { "  retype demote word=$rejected" }
        // The tentative is what reaches the editor, so demoting the list alone would leave
        // a swiped word still committing the rejected one.
        val lead = if (
            rejected != null && tentative != null && tentative.word.equals(rejected, true)
        ) {
            ranked.firstOrNull()
        } else {
            tentative
        }
        onCandidatesRanked(ranked, lead, literal)
        // The word before a spacebar dip has its decode: the space and the next word follow.
        if (dipWords.isNotEmpty()) {
            mainHandler.removeCallbacks(payDip)
            mainHandler.post(payDip)
        }
    }

    // True while finalizeSplitHead commits the tapped head, which goes through
    // finalizePendingWord itself.
    private var splitting = false

    /**
     * Ends the tapped word at the head of the buffer in hand as a word of its own, then a space,
     * and leaves the swipe after it as the word in hand ([com.kinetica.keyboard.engine.PeckSplit]):
     * `to` pecked and `help` swiped with no space between, which decoded as `othello`. The head
     * is committed as a delimiter would commit those taps alone, autocorrect included; the
     * caller then finishes the swipe's word as usual.
     */
    private fun finalizeSplitHead(comp: WordComposer) {
        // Read before splitHead clears it: a word reopened by a retraction keeps its own case.
        val rejoined = reloadedWord?.takeIf { comp.rejoinHead > 0 }
        val shown = tentativeWord
        val s = comp.splitHead() ?: return
        splitting = true
        try {
            // A head the lattice cut off may be swiped: it has no letters as tapped, and the
            // word is the one the lattice's path read for it.
            val swipedHead = s.lattice && comp.hasSwipeToken()
            val literal = if (swipedHead) "" else comp.literal()
            DecodeTrace.log { "  ${if (s.lattice) "lattice" else "peck"} split commit head=${if (swipedHead) s.tapWord else literal} shown=$shown" }
            // What the editor would hold had the swipe not come: the letters as tapped, with
            // the taps' own decode behind them for autocorrect.
            replaceTentative(
                if (swipedHead) displayWord(s.tapWord ?: return)
                else rejoined?.takeIf { it.equals(literal, ignoreCase = true) } ?: displayWord(literal),
            )
            lastCandidates = s.tap
            lastTentative = s.tap.firstOrNull()
            lastLiteral = literal
            candidateLanguages = provenanceOf(s.tap)
            finalizePendingWord()
            commitTracked(" ")
            if (wordShift == ShiftState.State.SHIFT) wordShift = ShiftState.State.NONE
            comp.rejoinTail(s)
            // Tapped letters reach the editor one at a time, and the head's commit took them
            // with it: they go back as typed, after the space.
            if (rejoined != null && !comp.hasSwipeToken() && shown.length > rejoined.length &&
                shown.startsWith(rejoined, ignoreCase = true)
            ) {
                replaceTentative(shown.substring(rejoined.length))
            }
        } finally {
            splitting = false
        }
    }

    /**
     * Whether a swipe may end the tapped word in hand ([com.kinetica.keyboard.engine.PeckSplit]):
     * only where a swiped word earns an automatic space, and only for a word of its own, not
     * the tail of `don't` or a word reopened from the editor.
     */
    /**
     * Whether the lattice may end a word inside the buffer in hand
     * ([com.kinetica.keyboard.engine.LatticeDecoder], decoder rework step 10): the developer
     * switch, the language-model score, and a word of its own. Unlike the peck split it does not
     * wait for automatic spaces to be on: the lattice is what stands in for them.
     */
    private fun latticeAllowed(): Boolean {
        if (!decoder().lattice || !decoder().logLinear) return false
        if (config.wordEndsOnSpace || editorState.privateMode || editorState.raw) return false
        if (editorState.addressField || reloadedWord != null) return false
        val joiner = ich.textBeforeCursor(tentativeLength + 1)?.dropLast(tentativeLength) ?: ""
        return !joinsPrecedingToken(joiner)
    }

    private fun peckSplitAllowed(): Boolean {
        if (!config.autospace || config.wordEndsOnSpace || editorState.privateMode || editorState.raw) return false
        if (editorState.addressField || reloadedWord != null) return false
        val joiner = ich.textBeforeCursor(tentativeLength + 1)?.dropLast(tentativeLength) ?: ""
        return !joinsPrecedingToken(joiner)
    }

    private fun onCandidatesRanked(
        decoded: List<WordCandidate>,
        decodedLead: WordCandidate?,
        literal: String,
    ) {
        // A word blocked a moment ago is still in the trie until the reload: it must not be
        // written or offered meanwhile.
        val blocked = blockedSpellings
        val candidates = if (blocked.isEmpty()) decoded else decoded.filter { it.word.lowercase() !in blocked }
        // A blocked lead leaves the word pick-only: the next head may be a word the merge refused
        // to lead with, another language's.
        val tentative = if (decodedLead != null && decodedLead.word.lowercase() in blocked) null else decodedLead
        lastCandidates = candidates
        lastTentative = tentative
        lastLiteral = literal
        candidateLanguages = provenanceOf(candidates)
        // A pick from a reopened word's old bar is learned where that spelling came from.
        if (seededWithoutTokens) reloadHistory?.let { candidateLanguages = it.languages + candidateLanguages }
        if (!editorState.privateMode) {
            pushSuggestions()
        }
        val comp = composer ?: return
        // Swipe-bearing words are tentative: the editor shows the candidate the
        // merge cleared for auto-commit. All-tap words keep the literal text.
        if (!comp.hasSwipeToken()) {
            // Every tapped letter looks like the middle of a longer word, so an all-tap word
            // gets a timer only behind its own setting and only when its letters spell a
            // dictionary word. See autospacesTappedWord for the cost and why the space is
            // retractable.
            val joiner =
                ich.textBeforeCursor(tentativeLength + 1)?.dropLast(tentativeLength) ?: ""
            // A word reopened by a retraction and read as two is judged by its second word.
            val spaced = autospaceLiteral(literal)
            // `I'` waits for the rest of its word (#164).
            if (!tentativeWord.endsWith("'") && autospacesTappedWord(
                    enabled = config.autospaceTappedWords,
                    hasSwipeToken = false,
                    literal = spaced,
                    literalIsWord = predictor?.isWord(spaced) == true || ownSpelling(spaced, whole = true),
                    literalIsStandaloneLetter = standaloneLetter(spaced),
                    addressField = editorState.addressField,
                    // The word's own letters are already committed, so the character
                    // before it sits one further back than the word itself.
                    joinedToWhatPrecedes = joinsPrecedingToken(joiner),
                    joinedTokenIsWord = joinedTokenIsWord(),
                    joinedByApostrophe = joinedByApostrophe(joiner),
                    carriesNoToken = seededWithoutTokens,
                ) && !engine.hasActivePointers()
            ) {
                scheduleAutospace()
            }
            return
        }
        if (comp.hasSwipeToken()) {
            guessOpen = false
            if (tentative != null) {
                swipeDecodeEmpty = false
                literalGuess = null
                replaceTentative(displayWord(tentative.word))
                // Autospace arms only once both thumbs are up; any new touch
                // cancels it via onKeyPressFeedback. What else arms it is
                // autospacesSwipedWord's decision, read here and again at the wake.
                if (!engine.hasActivePointers() &&
                    autospacesSwipedWord(
                        hasSwipeToken = true,
                        addressField = editorState.addressField,
                        carriesNoToken = seededWithoutTokens,
                    )
                ) {
                    scheduleAutospace()
                }
            } else {
                // Nothing has earned the editor: the full buffer has no decode (the visible
                // tentative is a stale partial one), or only a non-active language explains
                // it, which WordComposer.merge reads as undecodable. Flag the word so a
                // delimiter neither autospaces nor learns it. The bar keeps whatever
                // candidates exist, still pickable.
                swipeDecodeEmpty = true
                cancelAutospace()
                // No word at all: the keys the thumbs touched go in as the word in hand, so a
                // word the lists lack can still be swiped. It waits for no space; space keeps it.
                val guess = comp.guessLiteral()
                if (!editorState.privateMode && writesGuess(lastCandidates.size, guess, engine.hasActivePointers(), comp.apostropheMarked)) {
                    replaceTentative(displayWord(guess))
                    literalGuess = guess
                    DecodeTrace.log { "  literal guess word=$guess tokens=${comp.tokenCount}" }
                } else {
                    literalGuess = null
                }
                if (!engine.hasActivePointers()) scheduleStaleTimeout()
            }
        }
    }

    /**
     * Ends a buffer that decodes to nothing, once the user has paused.
     *
     * An empty decode cancels the autospace and cannot re-arm it, so without this the next
     * gesture appends to a dead buffer and fails too: 41% of captured empty decodes contain a
     * pause over 600 ms, against 2% of working ones.
     *
     * Nothing is committed or learned; this clears the composer so the next gesture starts a
     * word. A bar that still has candidates keeps them: see [closeBufferKeepBar].
     *
     * The pause ends it, not the emptiness: a long word typed in pieces decodes to nothing in
     * between. Working decodes have a median inter-token gap of 0 ms and a p90 of 415 ms, so
     * twice the autospace delay (600 ms by default) sits above continuations and below retries.
     */
    private fun scheduleStaleTimeout() {
        if (editorState.privateMode || editorState.raw || config.wordEndsOnSpace) return
        cancelStaleTimeout()
        stalePending = true
        // Follows the swipe delay: the buffer this ends is a swipe buffer.
        mainHandler.postDelayed(staleBufferRunnable, staleTimeoutMs(config.autospaceDelayMs))
    }

    private fun cancelStaleTimeout() {
        if (stalePending) {
            mainHandler.removeCallbacks(staleBufferRunnable)
            stalePending = false
        }
    }

    private fun scheduleUserDictReload() {
        cancelUserDictReload()
        userDictReloadPending = true
        mainHandler.postDelayed(userDictReloadRunnable, USER_DICT_RELOAD_DELAY_MS)
    }

    private fun cancelUserDictReload() {
        if (userDictReloadPending) {
            mainHandler.removeCallbacks(userDictReloadRunnable)
            userDictReloadPending = false
        }
    }

    /**
     * Whether [base] plus [next] could still become a word, asked of the whole run and then
     * of the tail after its last apostrophe.
     *
     * The tail makes an elision retractable: `dell'ann` earns a space because `ann` is an
     * entry, and the `o` that follows must take it back, but the wordlists hold no elided
     * forms, so only `anno` answers yes. The whole run is asked first and wins, so `don't`
     * and `it's` keep their retraction.
     */
    private fun fuseIsLivePrefix(base: String, next: Char): Boolean {
        val p = predictor ?: return false
        if (base.isEmpty()) return false
        if (p.isLivePrefix(base + next)) return true
        // A name the lists lack but the user has typed before is still being spelled.
        if (ownSpelling(base + next, whole = false) || ownSpelling(base + next, whole = true)) return true
        val tail = tailAfterLastApostrophe(base)
        return tail.isNotEmpty() && p.isLivePrefix(tail + next)
    }

    /**
     * The letters an automatic space is judged by: [literal], or only those after the head when
     * a word an autospace ended was reopened and now reads better as two words
     * ([com.kinetica.keyboard.engine.PeckSplit.readRejoin]): `to` then `a` waits for the space
     * after `a`, not after the non-word `toa`.
     */
    private fun autospaceLiteral(literal: String): String {
        val comp = composer ?: return literal
        val s = comp.split ?: return literal
        // On the way to a word of the user's own (`googlephoto` to `googlephotos`), the letters
        // are one word, however well the tail reads alone.
        if (comp.rejoinHead > 0 && (ownSpelling(literal, whole = false) || ownSpelling(literal, whole = true))) return literal
        return if (comp.rejoinHead > 0 && s.head < literal.length) literal.substring(s.head) else literal
    }

    /** [isOwnSpelling] against the active language's personal counts and dictionary. */
    private fun ownSpelling(letters: String, whole: Boolean): Boolean {
        val p = predictor ?: return false
        val own = mergedOwnWords
        return isOwnSpelling(personalCounts, letters, whole) { it !in own && p.isWord(it) }
    }

    /** Whether [literal] is one letter that is a word by itself in the active language. */
    private fun standaloneLetter(literal: String): Boolean =
        literal.length == 1 && StandaloneLetters.isWord(literal[0], config.language)

    /**
     * Whether the whole editor token this word belongs to is a word, which lets `don't`
     * autospace although the composer only saw `t`. `isWord` folds accents and checks
     * spellings, so `perche` does not pass as `perché`.
     */
    private fun joinedTokenIsWord(): Boolean {
        val p = predictor ?: return false
        val before = ich.textBeforeCursor(2 * KineticaConstants.MAX_WORD_LEN) ?: return false
        val token = joinedTokenForAutospace(before)
        return token.isNotEmpty() && p.isWord(token)
    }

    /**
     * Arms the automatic space, on the delay belonging to the kind of word in hand.
     *
     * Swipe and tap delays are separate because their mid-word silences differ: the gap
     * between tokens runs to p99 878 ms while swiping against 569 ms while tapping. Both
     * default to 300 ms, since the middles barely differ; the sliders let a thumb find the rest.
     */
    private fun scheduleAutospace() {
        // The word whose candidates arrived is being committed right now.
        if (splitting) return
        if (!config.autospace || editorState.privateMode || editorState.raw || config.wordEndsOnSpace) {
            // Traced so a capture can say why no space came.
            DecodeTrace.log {
                "  autospace off autospace=${config.autospace} wordEnds=${config.wordEndsOnSpace} " +
                    "private=${editorState.privateMode}"
            }
            return
        }
        cancelAutospace()
        autospacePending = true
        val swipe = composer?.hasSwipeToken() == true
        val lit = autospaceLiteral(lastLiteral)
        val letter = !swipe && lit.length == 1
        // Smart timing reads the letters themselves, so it replaces the one-letter floor too.
        val share = if (!swipe && config.autospaceSmart) predictor?.endShare(lit) else null
        val gap = if (share != null) medianLetterGap(composer?.tapStarts().orEmpty()) else -1L
        val now = SystemClock.uptimeMillis()
        // The sliders' values at an ordinary pace, moved with the pace of the moment.
        val pace = when {
            !config.autospaceAdaptive -> 1f
            swipe -> autospacePace.swipeFactor(now)
            else -> autospacePace.tapFactor(now)
        }
        val swipeBase = pacedDelay(config.autospaceDelayMs, pace, Prefs.AUTOSPACE_DELAY_MIN_MS.toLong(), Prefs.AUTOSPACE_DELAY_MAX_MS.toLong())
        val tapBase = pacedDelay(config.autospaceTapDelayMs, pace, Prefs.AUTOSPACE_DELAY_MIN_MS.toLong(), Prefs.AUTOSPACE_DELAY_MAX_MS.toLong())
        val delay = when {
            swipe -> swipeBase
            share != null && letter -> maxOf(smartTapDelay(tapBase, share, gap), config.autospaceLetterFloorMs)
            share != null -> smartTapDelay(tapBase, share, gap)
            letter -> singleLetterDelayMs(tapBase, config.autospaceLetterFloorMs)
            else -> tapBase
        }
        val kind = if (swipe) "swipe" else if (letter) "letter" else "tap"
        val wait = autospaceWait(delay, composer?.lastTokenEnd ?: -1L, now)
        DecodeTrace.log {
            "  autospace arm kind=$kind delay=$delay wait=$wait lit=$lit pace=${"%.2f".format(pace)}" +
                (if (share != null) " share=${"%.2f".format(share)} gap=$gap" else "")
        }
        mainHandler.postDelayed(autospaceRunnable, wait)
        if (config.autospaceTimer) suggestionBar?.showAutospaceTimer(now - (delay - wait), delay)
    }

    private fun cancelAutospace() {
        cancelStaleTimeout()
        if (autospacePending) {
            mainHandler.removeCallbacks(autospaceRunnable)
            autospacePending = false
        }
        suggestionBar?.clearAutospaceTimer()
    }

    // -------------------------------------------------------- key handling

    private val keyboardListener = object : KeyboardView.Listener {
        override fun onKeyTap(key: Key) {
            if (key.type != KeyType.SHIFT) shift.onOtherKey()
            when (key.type) {
                KeyType.SPACE -> "space"
                KeyType.BACKSPACE -> "backspace"
                KeyType.ENTER -> "enter"
                // An editing page command is no punctuation: the trace logs typed keys only.
                KeyType.CHAR -> "punct".takeIf { EditorAction.of(key.output) == null && KeyCombo.parse(key.output) == null }
                else -> null
            }?.let { TraceRecorder.key(it, android.os.SystemClock.uptimeMillis()) }
            when (key.type) {
                KeyType.CHAR -> if (!markApostrophe(key) && !joinApostrophe(key)) onPunctuation(key.output)
                KeyType.SPACE -> {
                    if (editorState.calibrationWord != null) tapCalibrator.runWordEnd()
                    onSpace()
                    if (lettersAfterSpace(config.lettersAfterSpace, keyboardView?.shownBoard)) {
                        keyboardView?.setKeyboardLayout(alphaLayout())
                    }
                }
                KeyType.BACKSPACE -> onBackspace()
                KeyType.ENTER -> onEnter()
                KeyType.SHIFT -> {
                    // Under its switch, a tap in a word or on a selection re-cases it instead.
                    if (config.shiftTapRecases && recaseOnShiftTap()) return
                    shift.onShiftKey()
                    keyboardView?.setShiftUppercase(shift.isShifted)
                }
                // ?123 always lands on page 1, so leaving and re-entering the
                // symbols layer resets any page-2 state.
                KeyType.MODE_SYMBOLS -> keyboardView?.setKeyboardLayout(symbolLayout("symbols"))
                KeyType.MODE_SYMBOLS2 -> keyboardView?.setKeyboardLayout(symbolLayout("symbols2"))
                KeyType.MODE_ALPHA -> keyboardView?.setKeyboardLayout(alphaLayout())
                KeyType.MODE_NUMPAD -> keyboardView?.setKeyboardLayout(layoutFor("numpad"))
                KeyType.EMOJI -> openEmojiPicker()
            }
        }

        override fun onGeometryChanged(geometry: KeyboardGeometry) {
            currentGeometry = geometry
            tapCalibrator.apply("board")
            predictor?.geometry = geometry
            previewPredictor?.geometry = geometry
            secondaryPredictor?.geometry = geometry
            extraPredictor?.geometry = geometry
        }

        override fun onCursorMove(direction: Int, byWord: Boolean) {
            // The ledger does not expect the resulting selection change, so onUpdateSelection
            // abandons the pending word.
            if (byWord) {
                // The letter step below moves visually; the word step moves in text order, so
                // in right-to-left text it has to be turned round to go the same way.
                val dir = wordStepDirection(
                    direction,
                    ich.textBeforeCursor(WORD_STEP_LOOK_CHARS) ?: "",
                    ich.textAfterCursor(WORD_STEP_LOOK_CHARS) ?: "",
                )
                if (moveCursorByWord(dir)) return
            }
            sendDownUpKeyEvents(
                if (direction > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT,
            )
        }

        override fun onDeleteChar(repeat: Boolean) {
            TraceRecorder.key("backspace", android.os.SystemClock.uptimeMillis())
            onBackspace(tap = !repeat)
        }

        override fun onStageDelete(units: Int, granularity: DeleteSpan.Granularity) = stageDeletion(units, granularity)

        override fun onCommitStagedDelete() = commitStagedDeletion()

        override fun onEdgeSwipe(output: String) {
            cancelAutospace()
            if (output == "emoji") {
                // Always available: the secondary trigger independent of the
                // comma long-press opt-in.
                openEmojiPicker()
                return
            }
            // The binding editor is a free text field, so a reserved output can be typed into
            // it. It runs here as it does on the chord path, instead of being inserted.
            if (performIfAction(output)) return
            // A shortcut placed first in a letter's list is also its up-swipe.
            ActionRow.actionForGlyph(output)?.let {
                performShortcut(it)
                return
            }
            finalizeThenCommitText(output)
            updateAutoShift()
        }

        override fun onKeyAlternate(key: Key, text: String) {
            if (key.type != KeyType.SHIFT) shift.onOtherKey()
            cancelAutospace()
            if (text.isEmpty()) return
            // Shift's cells are labels, not text: the key is the command and the cell its
            // argument. So they need no reserved prefix, and this branch must come before
            // every commit path below.
            if (key.type == KeyType.SHIFT) {
                this@KineticaIME.recaseWordInHand(text)
                return
            }
            if (text == LayoutMutations.EMOJI_ALTERNATE) {
                openEmojiPicker()
                return
            }
            // Enter's hold where a tap writes the newline: the field's action.
            if (key.type == KeyType.ENTER && text == LayoutMutations.ACTION_ALTERNATE) {
                EnterBehavior.holdAction(editorState, config.enterHoldSends)?.let {
                    finalizePendingWord(EnterKind.ACTION)
                    DecodeTrace.log { "  enter action=${it.id} src=hold" }
                    ich.performEditorAction(it.id)
                    updateAutoShift()
                    return
                }
            }
            // Enter's hold, where enter runs the app's action: the one way left to a newline.
            if (key.type == KeyType.ENTER && text == LayoutMutations.NEWLINE_ALTERNATE) {
                finalizePendingWord(EnterKind.NEWLINE)
                commitTracked("\n")
                updateAutoShift()
                return
            }
            // A shortcut's symbol in any key's list runs the shortcut; a key combination or a
            // target written out (`combo:ctrl+a`) runs as it would from a chord.
            ActionRow.actionForGlyph(text)?.let {
                performShortcut(it)
                return
            }
            if (performIfAction(text)) return
            // A repurposed key's own cell is its label, `⎘` or `ALL`: it does what a tap does.
            if (!key.isLetter && text == key.label && key.output != text && performIfAction(key.output)) {
                return
            }
            // A held letter's accent reaches the composer folded, so without this line a capture
            // cannot tell a long-press from a tap.
            DecodeTrace.log { "  alternate key=${key.output} out=$text" }
            if (!composeAccentedLetter(text)) finalizeThenCommitText(text)
            if (shift.state == ShiftState.State.SHIFT) {
                shift.onLetterCommitted()
                keyboardView?.setShiftUppercase(shift.isShifted)
            }
            updateAutoShift()
        }

        override fun onModeSlide(target: KeyType) {
            when (target) {
                KeyType.MODE_NUMPAD -> keyboardView?.setKeyboardLayout(layoutFor("numpad"))
                KeyType.MODE_ALPHA -> keyboardView?.setKeyboardLayout(alphaLayout())
                else -> Unit
            }
        }

        override fun onSettingsRequested() = openSettings()

        // Select is the editing page's: any other board ends it.
        override fun onBoardShown(name: String) {
            if (name != EditPage.NAME) setSelecting(false)
        }

        override fun onEditAlternates(letter: Char) {
            vibrateForKeyPress()
            openSettings(SettingsSynonyms.LONGPRESS_GROUP, Prefs.letterAlternatesKey(letter))
        }

        override fun onEditSymbolAlternates(symbol: String) {
            vibrateForKeyPress()
            openSettings(SettingsSynonyms.SYMBOL_PAGES_GROUP, Prefs.symbolAlternatesKey(symbol))
        }

        override fun onMenuAction(index: Int) = this@KineticaIME.performMenuAction(index)

        override fun onSpaceStartsWord() {
            if (composer?.hasPendingWord != true) return
            TraceRecorder.key("space", android.os.SystemClock.uptimeMillis())
            onSpace()
        }

        override fun onRestingFingerDropped() {
            if (!engine.hasActivePointers()) composer?.redecode()
        }

        override fun wordInProgress(): Boolean = tentativeLength > 0 || composer?.hasPendingWord == true

        override fun hasChord(trigger: ChordTrigger, key: Char): Boolean =
            chordMap.containsKey(ChordKey(trigger, key))

        override fun chordLabel(trigger: ChordTrigger, key: Char): String? =
            chordMap[ChordKey(trigger, key)]?.let { ChordLabels.of(it) }

        override fun onChordTriggered(trigger: ChordTrigger, key: Char, heldMs: Long) {
            val expansion = chordMap[ChordKey(trigger, key)] ?: return
            DecodeTrace.log { "  chord fired trigger=${trigger.name.lowercase()} key=$key held=${heldMs}ms" }
            cancelAutospace()
            // A command goes the shortcut row's way, so it says what it did on the spacebar;
            // anything else inserts as before. A misspelt `action:` is swallowed, never typed.
            val action = EditorAction.of(expansion)
            when {
                action != null -> performShortcut(action)
                !performIfAction(expansion) -> finalizeThenCommitText(expansion)
            }
            updateAutoShift()
        }

        override fun onChordMissed(trigger: ChordTrigger, key: Char, reason: String) {
            // The rollover measurement: a chord candidate that typed instead, and why.
            DecodeTrace.log { "  chord missed trigger=${trigger.name.lowercase()} key=$key reason=$reason" }
        }

        override fun onSwipeKeyCrossed() = tickForSwipeKey(SystemClock.uptimeMillis())

        override fun onKeyPressFeedback(key: Key) {
            cancelAutospace()
            // Any key but Home or End ends a run of them (LineEdgeRepeat).
            if (LineEdgeRepeat.edgeOf(key.output) == null) lineEdges.clear()
            // Any key ends the offer before it acts: the word around the cursor was never in
            // progress, and a letter, a delete or a space at the cursor is not a pick.
            if (midWordOffer != null) {
                DecodeTrace.log { "  midword drop src=key" }
                abandonWord()
            }
            vibrateForKeyPress()
        }

        override fun onDoubleSpace() {
            this@KineticaIME.onDoubleSpace()
        }

        override fun onSpacelessSpace() {
            this@KineticaIME.onSpacelessSpace()
        }
    }

    private val suggestionListener = object : SuggestionBarView.Listener {
        override fun onSuggestionPicked(word: String) =
            this@KineticaIME.onSuggestionPicked(word)

        override fun onCorrectionPicked(replacement: String) =
            this@KineticaIME.onCorrectionPicked(replacement)

        override fun onSuggestionReinforced(word: String, delta: Int) =
            this@KineticaIME.onSuggestionReinforced(word, delta)

        override fun onReinforceStep() {
            if (!expansionsOnBar()) vibrateForKeyPress()
        }

        override fun onSuggestionBlocked(word: String, source: BarAdjust.BlockSource) =
            this@KineticaIME.onSuggestionBlocked(word, source)

        override fun onRetype() {
            vibrateForKeyPress()
            // Through the shared action: the bar button and a ?123 chord are two triggers for
            // one implementation.
            performIfAction(EditorAction.RETYPE.output)
        }

        override fun onBarAction(index: Int) = this@KineticaIME.performBarAction(index)

        override fun onRecentPicked(back: Int, word: String) {
            vibrateForKeyPress()
            this@KineticaIME.onRecentPicked(back, word)
        }

        override fun onEmojiPicked(emoji: String) {
            vibrateForKeyPress()
            this@KineticaIME.onEmojiSuggestionPicked(emoji)
        }

        override fun onMenuToggled(open: Boolean) = vibrateForKeyPress()

        override fun onWordMenu(word: String, action: BarAdjust.WordMenuAction, source: BarAdjust.BlockSource) {
            vibrateForKeyPress()
            this@KineticaIME.onWordMenu(word, action, source)
        }
    }

    /**
     * Tells the bar whether a word is in progress, which suppresses the shortcut row. Called
     * from the paths that move word state, not inferred from which setter ran last: a state
     * machine built from setter side effects breaks when the setters reorder.
     */
    private fun updateBarWordPending() {
        suggestionBar?.wordPending =
            tentativeLength > 0 || composer?.hasPendingWord == true
        refreshPredictions()
        refreshEmojiOffer()
    }

    /**
     * Offers emoji for the word right before the cursor, a word in progress or one just
     * committed with its space, when the setting is on. Read from the editor, not from word
     * state, so a cursor move or an emoji already added takes the offer down by itself.
     */
    private fun refreshEmojiOffer() {
        val bar = suggestionBar ?: return
        val index = if (config.emojiSuggestions) emojiStore.index((listOf(config.language) + config.enabledLanguages).distinct()) { refreshEmojiOffer() } else null
        if (!config.emojiSuggestions || editorState.privateMode || editorState.raw || index == null) {
            bar.emoji = emptyList()
            return
        }
        val before = ich.textBeforeCursor(EmojiSuggest.MAX_WORD + 2)
        val word = before?.let { EmojiSuggest.wordBeforeCursor(it) }
        bar.emoji = if (word == null) {
            emptyList()
        } else {
            emojiStore.lookup(index, word)
        }
    }

    /**
     * A bar emoji goes in after its word, which stays: a word in progress is finished as it
     * stands, a space separates the two, and the emoji's own space is the keyboard's, so
     * punctuation takes it back as it does an autospace.
     */
    private fun onEmojiSuggestionPicked(emoji: String) {
        cancelAutospace()
        finalizePendingWord()
        val last = ich.textBeforeCursor(1)?.lastOrNull()
        if (last != null && !last.isWhitespace()) commitTracked(" ")
        recordEmojiUse(emoji)
        commitTracked(emoji)
        commitTracked(" ")
        autospaceInserted = true
        DecodeTrace.log { "  emoji pick" }
        updateAutoShift()
        updateBarWordPending()
    }

    /** What the idle bar is offering as next-word predictions; empty when it offers none. */
    private var barPredictions: List<WordPredictor.NextWord> = emptyList()

    /** The bar's height: one row, or taller while recent words share it. */
    private fun barHeightDp(): Float = KeyboardHeights.barDp(config.suggestionBarDp, config.recentWords)

    /** The last few commits and what each beat, for the recent-words bar. */
    private val recentWords = RecentWords(RECENT_WORDS_KEPT)

    /**
     * Puts the recent words the editor still holds on the bar, oldest first, or takes them
     * down. The correction strip already shows the newest commit, so that one is left out
     * while it is up.
     */
    private fun pushRecent() {
        val bar = suggestionBar ?: return
        val entries = recentWords.entries()
        // With a selection up, the text before the cursor is not what the columns name, and a
        // rewrite would replace the selection too (the reason the strip clears there).
        if (!config.recentWords || editorState.privateMode || editorState.raw || entries.isEmpty() || selectionLength() != 0) {
            bar.recent = emptyList()
            return
        }
        val before = ich.textBeforeCursor(RECENT_TAIL_CHARS) ?: ""
        val aligned = alignRecent(before, tentativeLength, entries.map { it.word })
        val skip = if (lastCommit.stripWord != null) 1 else 0
        val cols = ArrayList<SuggestionBarView.RecentColumn>(RECENT_BAR_COLUMNS)
        for (back in skip until minOf(aligned.size, skip + RECENT_BAR_COLUMNS)) {
            val e = entries[entries.size - 1 - back]
            val shown = before.subSequence(before.length - aligned[back], before.length - aligned[back] + e.word.length)
            val alts = notBlocked(sameLanguage(e.alternatives, e.languages, e.word, config.language), blockedSpellings)
            cols.add(
                0,
                SuggestionBarView.RecentColumn(
                    shown.toString(),
                    alts.getOrNull(0)?.let { recentAlternate(shown, it, e.languages) },
                    alts.getOrNull(1)?.let { recentAlternate(shown, it, e.languages) },
                    back,
                    // The counts behind the badges and the slide, each in its own language.
                    listOf(alts.getOrNull(0), e.word, alts.getOrNull(1)).map { w ->
                        if (w == null) 0 else countsFor(e.languages[w.lowercase()] ?: languageOf(w))[w.lowercase()] ?: 0
                    },
                ),
            )
        }
        bar.recent = cols
    }

    /** A recent word's alternative as its column shows it: cased like the word, then the pronoun rule. */
    private fun recentAlternate(written: CharSequence, alt: String, languages: Map<String, String>): String =
        AutoCapitalization.forWord(matchCase(written, alt), config.language, languages[alt.lowercase()] ?: config.language, config.capitalizeI)

    /**
     * Swaps a recent word for one it beat, where the editor still holds it: the text from the
     * word to the cursor is rewritten with the word replaced, as a correction pick rewrites the
     * last one. The word in progress, if any, is part of that tail and comes back unchanged.
     */
    private fun onRecentPicked(back: Int, word: String) {
        if (selectionLength() != 0) {
            pushRecent()
            return
        }
        val entries = recentWords.entries()
        val before = ich.textBeforeCursor(RECENT_TAIL_CHARS) ?: ""
        val aligned = alignRecent(before, tentativeLength, entries.map { it.word })
        if (back !in aligned.indices) {
            DecodeTrace.log { "  recent refused back=$back" }
            pushRecent()
            return
        }
        val entry = entries[entries.size - 1 - back]
        val span = aligned[back]
        val start = before.length - span
        val replacement = matchCase(before.subSequence(start, start + entry.word.length), word)
        val rewritten = recentRewrite(before, span, entry.word.length, replacement)
        commitHistory.replaced(cursorExpected() - span, entry.word, replacement)
        ich.replaceBeforeCursor(span, rewritten)
        expectAfter(span, rewritten.length, rewritesWord = true)
        recentWords.onReplaced(back, replacement)
        if (back == 0) lastCommit.onReplaced(replacement)
        composer?.replaceCommit(back, entry.word.lowercase(), replacement.lowercase())
        DecodeTrace.log { "  recent pick back=$back old=${entry.word} new=$replacement" }
        // The swap is the user's correction, so the weight moves as a correction pick's does,
        // and the pairs with its neighbours move with it.
        val lang = filingLanguage(replacement, entry.languages[word.lowercase()] ?: languageOf(replacement))
        learnWord(replacement, lang = lang)
        if (!entry.word.equals(replacement, ignoreCase = true)) {
            unlearnWord(entry.word)
            learnRetype(entry.word, replacement, lang)
        }
        // A neighbour counts only across whitespace: `end. Next` is no pair, as learnPair agrees.
        val prev = if (back + 1 < aligned.size) {
            val p = entries[entries.size - 2 - back].word
            val gap = before.subSequence(before.length - aligned[back + 1] + p.length, start)
            p.takeIf { gap.isNotEmpty() && gap.all { it == ' ' } }
        } else {
            null
        }
        val next = if (back >= 1) {
            val nextStart = before.length - aligned[back - 1]
            val gap = before.subSequence(start + entry.word.length, nextStart)
            entries[entries.size - back].word.takeIf { gap.isNotEmpty() && gap.all { it == ' ' } }
        } else {
            null
        }
        // The pairs taken back were learned with the old word, in its language.
        val oldLang = entry.languages[entry.word.lowercase()] ?: languageOf(entry.word)
        for (m in recentPairMoves(prev, entry.word, replacement, next)) {
            adjustPair(m.prev, m.word, pairMoveLanguage(m, oldLang, lang), m.delta)
        }
        pushRecent()
    }

    /**
     * Fills the idle bar with what usually follows the word before the cursor, or takes the
     * predictions down once the bar is not idle. A word in progress, its candidates, the
     * correction strip and a kept bar all come first, in that order.
     */
    private fun refreshPredictions() {
        // An offer of expansion targets lasts while the bar shows it, not until a pick.
        expansionChoice?.let { if (suggestionBar?.showsWords(it.shown) != true) expansionChoice = null }
        barOffer?.let { if (suggestionBar?.showsWords(it.shown) != true) dropBarOffer() }
        pushRecent()
        val bar = suggestionBar ?: return
        val quiet = lastCandidates.isEmpty() && lastCommit.stripWord == null && keptBar == null &&
            expansionChoice == null && barOffer == null
        if (quiet && tentativeLength == 0 && composer?.hasPendingWord != true && offerGold()) return
        if (quiet && tentativeLength == 0 && composer?.hasPendingWord != true && offerFreshClip()) return
        val idle = quiet && config.nextWord && !editorState.privateMode && !editorState.raw && tentativeLength == 0 &&
            composer?.hasPendingWord != true
        if (!idle) {
            if (barPredictions.isNotEmpty() || phraseOffer != null) {
                barPredictions = emptyList()
                phraseOffer = null
                if (quiet) bar.clearSuggestions()
            }
            return
        }
        val prev = previousWordForPrediction(ich.textBeforeCursor(PREDICT_TAIL_CHARS))
        val found = if (prev == null) emptyList() else predictNext(prev).filter { it.word.lowercase() !in blockedSpellings }
        // The offer the next commit judges ([notePass]): the first word shown after prev.
        val first = found.firstOrNull()
        if (prev != null && first != null) {
            nextOffer = NextOffer(AccentFolder.fold(prev.lowercase()), AccentFolder.fold(first.word.lowercase()), first.language)
        }
        // The pronoun's own capital, which a prediction never went through displayWord for.
        val words = found.map { AutoCapitalization.forWord(it.word, config.language, it.language.ifEmpty { config.language }, config.capitalizeI) }
        val phrase = if (prev == null) emptyList() else phraseAfter(prev)
        val phraseText = phrase.joinToString(" ")
        // After the likeliest single word, which is most often the phrase's own first word.
        val shown = if (phrase.isEmpty()) words else words.take(1) + phraseText + words.drop(1)
        val offer = if (phrase.isEmpty()) null else PhraseOffer(phraseText, phrase, shown)
        // Against what the bar shows now: it can be cleared behind these predictions' back.
        if (shown.isNotEmpty() && bar.showsWords(shown)) {
            barPredictions = found
            phraseOffer = offer
            return
        }
        barPredictions = found
        phraseOffer = offer
        if (shown.isEmpty()) {
            bar.clearSuggestions()
            return
        }
        candidateLanguages = found.filter { it.language.isNotEmpty() }
            .associate { it.word.lowercase() to it.language }
        bar.setSuggestions(shown.map { if (it == offer?.text) SuggestionBarView.Suggestion(it, 0) else barSuggestion(it) })
        DecodeTrace.log { "  predict next prev=$prev n=${found.size} first=${found.firstOrNull()?.word} phrase=${phrase.size}" }
    }

    /**
     * The phrase chip's words after [prev], or none: the switch is on, pairs are being learned,
     * and this field may show what was learned. The typing language's own pairs only.
     */
    private fun phraseAfter(prev: String): List<String> {
        if (!phraseChipOn || !config.learnPhrases || editorState.teachesNothing) return emptyList()
        return predictor?.phraseAfter(prev) { it.lowercase() !in blockedSpellings }.orEmpty()
            .map { AutoCapitalization.forWord(it, config.language, config.language, config.capitalizeI) }
    }

    /**
     * Commits a picked phrase one word at a time, each as a pick of a predicted word: every
     * word and pair is learned as itself, and one backspace run takes the words back singly.
     */
    private fun pickPhrase(offer: PhraseOffer) {
        DecodeTrace.log { "  phrase pick words=${offer.words.size}" }
        for (w in offer.words) {
            // Each word follows the one on screen, as a predicted word does.
            previousWordForPrediction(ich.textBeforeCursor(PREDICT_TAIL_CHARS))
                ?.let { composer?.anchorContext(it) }
            barPredictions = emptyList()
            phraseOffer = null
            onSuggestionPicked(w)
        }
    }

    /**
     * Both resident languages, strongest first. A learned pair only counts where the field
     * allows learning at all, so an app that asks not to be learned from never sees one.
     */
    private fun predictNext(prev: String): List<WordPredictor.NextWord> {
        val personal = !editorState.teachesNothing
        val two = mergeNextWords(
            predictor?.nextWords(prev, KineticaConstants.TOP_K, personal).orEmpty(),
            secondaryPredictor?.nextWords(prev, KineticaConstants.TOP_K, personal).orEmpty(),
            KineticaConstants.TOP_K,
        )
        val third = extraPredictor ?: return two
        return mergeNextWords(two, third.nextWords(prev, KineticaConstants.TOP_K, personal), KineticaConstants.TOP_K)
    }

    /** Current candidates -> suggestion bar, with personal-weight badges. */
    private fun pushSuggestions() {
        // Typing takes the bar back from the autofill chips; the service offers them again
        // in the next field.
        containerView?.hideInlineStrip()
        // The all-tap literal rides along as a last zone, the one-tap way to commit an
        // out-of-dictionary word verbatim (as commitWordInternal does in correction mode). A
        // pick goes through onSuggestionPicked, which bypasses finalizePendingWord, so
        // autocorrect never touches it.
        // The literal is rebuilt from folded key codes, so it would offer "matador" for a
        // typed "matadór". When the two agree up to folding, what the user typed wins.
        val typed = when {
            composer?.hasSwipeToken() == true -> ""
            tentativeLength > 0 &&
                AccentFolder.fold(tentativeWord.lowercase()) == lastLiteral -> tentativeWord
            else -> displayWord(lastLiteral)
        }
        val literal = literalZone(
            typed,
            autocorrects = autocorrectThreshold != null,
            leavesAccentsOff = predictor?.leavesAccentsOff(typed) == true,
            blocked = typed.lowercase() in blockedSpellings,
        )
        val decoded = lastCandidates.map { displayWord(it.word) }.let {
            if (seededWithoutTokens) reloadWords(it, reloadHistory, tentativeWord) else it
        }
        val spaceBold = config.barSpaceBold
        val words = suggestionZoneWords(
            notBlocked(midWordWords(decoded, midWordHistory, midWordOffer), blockedSpellings),
            literal,
            literalSecond = spaceBold,
        )
        val bold = if (spaceBold) boldIndex(words, spaceWord()) else 0
        suggestionBar?.setSuggestions(words.map { barSuggestion(it) }, bold)
        updateBarWordPending()
    }

    /**
     * What a space would write now, or null for nothing or for a commit the bar cannot name (a
     * pecked head split off the word): [finalizePendingWord]'s choice, read before it, for the
     * space-bold switch (#115). Keep the two in step.
     */
    private fun spaceWord(): String? {
        if (midWordOffer != null) return null
        val comp = composer ?: return null
        if (!comp.hasPendingWord) return null
        val ownWord = comp.rejoinHead > 0 && !comp.hasSwipeToken() && ownSpelling(tentativeWord, whole = true)
        if (!splitting && !ownWord && comp.split != null &&
            (comp.rejoinHead > 0 || peckSplitAllowed() || (comp.split?.lattice == true && latticeAllowed()))
        ) {
            return null
        }
        val dangling = !comp.hasSwipeToken() && tentativeWord.length > 1 && tentativeWord.endsWith("'")
        val tentative = if (dangling) tentativeWord.dropLast(1) else tentativeWord
        val p = predictor
        val threshold = autocorrectThreshold
        val keeps = keepsTypedLetters(
            editedByHand = reloadedWord != null && reloadedByHand,
            rejected = lastLiteral.lowercase() in rejectedCorrections,
            literal = lastLiteral,
        )
        return spaceCommitWord(
            tentative = tentative,
            hasSwipe = comp.hasSwipeToken(),
            mayCorrect = p != null && threshold != null && lastLiteral.isNotEmpty() &&
                !editorState.privateMode && !dangling,
        ) {
            val target = if (!keeps) {
                p!!.tapAutocorrect(lastLiteral, lastTentative, threshold!!, lastCandidates)
                    ?.takeUnless { heldOutsideActive(lastLiteral) }
            } else {
                null
            }
            val slip = if (target == null && !keeps && config.slipCorrection) shortSlip(lastLiteral) else null
            when {
                target != null -> displayWord(target.word)
                slip != null -> displayWord(slip)
                // A put-back space writes two words, which no bar zone shows.
                !keeps && !editorState.addressField &&
                    p!!.spaceSplit(tentativeWord, pausesMs = comp.tapPauses()?.takeIf { it.size == tentativeWord.length }) != null -> ""
                else -> null
            }
        }.takeIf { it.isNotEmpty() }
    }

    private fun barSuggestion(display: String): SuggestionBarView.Suggestion {
        val count = countsFor(languageOf(display))[display.lowercase()] ?: 0
        return SuggestionBarView.Suggestion(
            display,
            tier = KineticaConstants.personalTier(count),
            count = count,
            mark = if (config.barWordMarks) markOf(display) else BarMark.NONE,
        )
    }

    /** [display]'s mark, read across every resident list; none before any list is loaded (#115). */
    private fun markOf(display: String): BarMark {
        val langs = residentLanguages()
        val lexicons = langs.mapNotNull { predictorFor(it) }
        if (lexicons.isEmpty()) return BarMark.NONE
        val w = display.lowercase()
        return wordMark(
            inList = lexicons.any { it.holdsListSpelling(display) },
            // A learned-only spelling is in the trie but not the list; a count below the merge
            // floor is in the counts only.
            personal = langs.any { (countsFor(it)[w] ?: 0) > 0 } || lexicons.any { it.holdsSpelling(display) },
            learnable = learnable(w),
            teachesNothing = editorState.teachesNothing,
            blocked = w in blockedSpellings,
        )
    }

    /**
     * True while the bar shows expansion targets: they are not dictionary words, so the weight
     * slide and the block have nothing to act on there.
     */
    private fun expansionsOnBar(): Boolean =
        expansionChoice?.let { suggestionBar?.showsWords(it.shown) == true } == true ||
            barOffer?.let { suggestionBar?.showsWords(it.shown) == true } == true

    /**
     * Puts back the letters an autocorrect replaced, when the backspace comes right after it: the
     * corrected word and at most the space or mark that followed. The corrected word's +1 is
     * taken back, as a retype does.
     */
    private fun undoAutocorrect(): Boolean {
        val undo = autocorrectUndo ?: return false
        autocorrectUndo = null
        if (selectionLength() != 0) return false
        val after = cursorExpected() - undo.end
        val before = ich.textBeforeCursor(undo.corrected.length + 1) ?: return false
        val span = autocorrectUndoSpan(before, undo.corrected, after)
        if (span < 0) return false
        abandonWord()
        ich.replaceBeforeCursor(span, undo.typed)
        expectAfter(span, undo.typed.length)
        autospaceInserted = false
        unlearnWord(undo.corrected)
        lastCommitLearned = null
        acceptTypedLetters(undo.typed)
        // Backspace taking a learned capital off the letters typed says the lowercase was meant.
        if (undo.corrected != undo.typed && undo.corrected.equals(undo.typed, ignoreCase = true)) {
            voteCase(undo.typed, languageOf(undo.typed), CaseVote(-1, null))
        }
        DecodeTrace.log { "  autocorrect undo word=${undo.corrected} typed=${undo.typed}" }
        updateAutoShift()
        return true
    }

    /**
     * Puts back the two words a tapped word and a swipe were joined from, when the backspace
     * comes right after the joined word: `to` tapped and `feel` swiped, committed as `toddle`,
     * becomes `to feel`. The same for a swiped word the next swipe joined before its automatic
     * space: `changes` then `the`, read as `cheated`, becomes `changes the`. A joined word still
     * in hand (automatic spaces off) is committed first. The joined word's +1 is taken back, as
     * an autocorrect undo does.
     */
    private fun splitJoinedCommit(): Boolean {
        if (tentativeLength > 0 && selectionLength() == 0 && swipeJoin(composer ?: return false, tentativeWord) != null) {
            finalizePendingWord()
        }
        val joined = joinedCommit ?: return false
        if (selectionLength() != 0 || joined.rest == null) return false
        val before = ich.textBeforeCursor(joined.word.length + 1) ?: return false
        val (span, text) = joined.splitBefore(before, cursorExpected()) ?: return false
        joinedCommit = null
        abandonWord()
        ich.replaceBeforeCursor(span, text)
        expectAfter(span, text.length)
        unlearnWord(joined.word)
        lastCommitLearned = null
        composer?.splitLastCommit(joined.first, joined.rest)
        DecodeTrace.log { "  joined split word=${joined.word} -> ${text.trimEnd()}" }
        updateAutoShift()
        return true
    }

    /**
     * An autocorrect the user reverted: the letters are not corrected again while the keyboard
     * runs. Nothing is learned here. A backspace that undoes a correction is as often the start
     * of fixing a typo as a vote for it (`today` undone back to `tosay`, 2026-10-18), so the
     * letters earn weight only as any word does, by being committed.
     */
    private fun acceptTypedLetters(typed: String) {
        rememberRejectedCorrection(typed)
    }

    private fun rememberRejectedCorrection(typed: String) {
        rejectedCorrections.add(typed)
    }

    /**
     * Whether tapped letters the active dictionary holds as a rare word are more than that
     * elsewhere: a common word in another resident language (`dir` is rare English, common
     * Spanish), or a word the user has committed in any language as often as the merge floor
     * asks (one commit can be the uncorrected typo itself). No tap autocorrect fires on either,
     * whether or not the active list holds the letters.
     */
    /**
     * The word a short tapped [literal] was meant to be ([ShortSlips]), or null. Each resident
     * language may offer it, the active one first, so `going ti` typed in Spanish mode still
     * reaches English `to`. Letters the user commits in any language are kept, and so are letters
     * another resident language pairs with the word before them.
     */
    private fun standaloneLetters(lang: String): Set<Char> =
        ('a'..'z').filterTo(HashSet()) { StandaloneLetters.isWord(it, lang) }

    private fun shortSlip(literal: String): String? {
        val g = currentGeometry ?: return null
        val prev = composer?.contextSnapshot()?.lastOrNull()
        val w = literal.lowercase()
        // A lone letter's count is its own uncorrected slips (ShortSlips), so only longer
        // letters are kept for being committed.
        if (w.length > 1 &&
            listOf(personalCounts, secondaryCounts, extraCounts).any { (it[w] ?: 0) >= KineticaConstants.SLIP_KEEP_COUNT }
        ) return null
        val predictors = listOfNotNull(predictor, secondaryPredictor, extraPredictor)
        for (p in predictors) {
            val fix = ShortSlips.correction(p, g, literal, prev, standaloneLetters(p.language.ifEmpty { config.language })) ?: continue
            if (prev != null && predictors.any { it !== p && it.contextPairByte(prev, w) >= KineticaConstants.SLIP_MIN_PAIR_BYTE }) return null
            return fix
        }
        return null
    }

    /**
     * A numbers-row digit typed inside a word, where the letter below it was meant: `t9` becomes
     * `to` before the delimiter lands ([DigitSlips]). The run is the letters and digits before
     * the cursor, the pending tapped word included; a fix replaces it in place and backspace
     * takes it back as it does an autocorrect.
     */
    private fun fixDigitSlip() {
        if (!config.numberRow || !config.slipCorrection || autocorrectThreshold == null) return
        if (editorState.privateMode || editorState.addressField || editorState.fieldKind != FieldKind.TEXT) return
        if (digitLetters.isEmpty() || selectionLength() != 0) return
        if (composer?.hasSwipeToken() == true) return
        val p = predictor ?: return
        val before = ich.textBeforeCursor(KineticaConstants.MAX_WORD_LEN + 1)?.toString() ?: return
        val run = before.takeLastWhile { it.isLetterOrDigit() }
        if (run.length == before.length && before.length > KineticaConstants.MAX_WORD_LEN) return
        if (run.none { it.isDigit() }) return
        val fix = listOfNotNull(p, secondaryPredictor, extraPredictor)
            .firstNotNullOfOrNull { DigitSlips.correction(it, run, digitLetters) } ?: return
        abandonWord()
        ich.replaceBeforeCursor(run.length, fix)
        expectAfter(run.length, fix.length)
        learnWord(fix)
        autocorrectUndo = AutocorrectUndo(run, fix, cursorExpected())
        lastAutocorrect = AutocorrectUndo(run, fix, cursorExpected())
        DecodeTrace.log { "  digit slip typed=$run -> $fix" }
    }

    private fun heldOutsideActive(literal: String): Boolean {
        val w = literal.lowercase()
        val floor = KineticaConstants.PERSONAL_MERGE_MIN_COUNT
        if (listOf(personalCounts, secondaryCounts, extraCounts).any { (it[w] ?: 0) >= floor }) return true
        return listOfNotNull(secondaryPredictor, extraPredictor).any {
            it.frequencyByte(w) > KineticaConstants.REAL_WORD_MAX_FREQ_BYTE
        }
    }

    /**
     * The weight slide travelled past the bottom of its scale: block [word].
     *
     * - One row per enabled language: a word held by two dictionaries otherwise came back
     *   from the other. The table stays per language so blocking a
     *   junk English name keeps a real Italian word spelled the same.
     * - The user_words row goes too, or it would restore the weight on an unblock.
     * - Gated on [EditorState.teachesNothing] like every learning path: a word written to the
     *   database from a password field is a disclosure.
     */
    /**
     * The words the user asked to see less of. Read from the preference on every load, so a
     * restored backup or a second keyboard instance agrees with what is stored.
     */
    private var wordPenalties = WordPenalties.EMPTY

    /** This session's recent commits, memory only (see [RecentWords]). */
    private val sessionWords = com.kinetica.keyboard.engine.SessionWords()

    /** Hands each resident predictor the session's words. */
    private fun applySessionWords() {
        val r = if (editorState.noRecent) emptySet() else sessionWords.snapshot()
        predictor?.sessionWords = r
        secondaryPredictor?.sessionWords = r
        extraPredictor?.sessionWords = r
    }

    /** Hands each resident predictor its language's downranks. */
    private fun applyWordPenalties() {
        wordPenalties = WordPenalties.parse(
            PreferenceManager.getDefaultSharedPreferences(this).getString(Prefs.WORD_PENALTIES, null),
        )
        predictor?.penalties = wordPenalties.forLanguage(config.language)
        secondaryLanguage?.let { secondaryPredictor?.penalties = wordPenalties.forLanguage(it) }
        extraLanguage?.let { extraPredictor?.penalties = wordPenalties.forLanguage(it) }
    }

    // Per-field learning (#136): where each word was typed, the class of the field at hand, and
    // whether the counts have changed since they were stored. Main thread only; the predictors
    // read the same store, which is safe to read while it is written.
    private var fieldWords = FieldWords()
    private val fieldClass: FieldClass get() = fieldSession.fieldClass
    private var fieldWordsDirty = false

    /**
     * Hands each resident predictor the per-field counts and this field's class. With [reload]
     * the counts are read from the preference first, so a restored backup is picked up, unless
     * this instance holds counts it has not stored yet.
     */
    private fun applyFieldWords(reload: Boolean) {
        if (reload && !fieldWordsDirty) {
            fieldWords = FieldWords.parse(
                LearningPrefs.get(this).getString(Prefs.FIELD_COUNTS, null),
            )
        }
        for (p in listOfNotNull(predictor, secondaryPredictor, extraPredictor)) {
            p.fieldWords = fieldWords
            p.fieldClass = fieldClass
        }
    }

    private fun saveFieldWords() {
        if (!fieldWordsDirty) return
        fieldWordsDirty = false
        LearningPrefs.get(this).edit()
            .putString(Prefs.FIELD_COUNTS, fieldWords.serialize()).apply()
    }

    /** A learned commit of [word], counted for this field's class. Stored when the field is left. */
    private fun noteFieldCommit(word: String) {
        if (!FieldWords.enabled || config.incognito || editorState.teachesNothing) return
        fieldWords.add(word, fieldClass)
        fieldWordsDirty = true
    }

    // Retype penalties (decoder rework step 8, #131): the "decoded Y, meant X" counts, the
    // commit a retype has just taken back (the Y of the next commit, if that one is close to
    // it), and whether the counts have changed since they were stored. Main thread only.
    private var retypePenalties = RetypePenalties.EMPTY
    private var retypeTakenBack: String? = null
    private var retypePenaltiesDirty = false

    /**
     * Hands each resident predictor its language's retype counts. With [reload] they are read
     * from the preference first, so a restored backup is picked up, unless this instance holds
     * counts it has not stored yet.
     */
    private fun applyRetypePenalties(reload: Boolean) {
        if (reload && !retypePenaltiesDirty) {
            retypePenalties = RetypePenalties.parse(
                LearningPrefs.get(this).getString(Prefs.RETYPE_COUNTS, null),
            )
        }
        predictor?.retypeCounts = retypePenalties.forLanguage(config.language)
        secondaryLanguage?.let { secondaryPredictor?.retypeCounts = retypePenalties.forLanguage(it) }
        extraLanguage?.let { extraPredictor?.retypeCounts = retypePenalties.forLanguage(it) }
    }

    private fun saveRetypePenalties() {
        if (!retypePenaltiesDirty) return
        retypePenaltiesDirty = false
        LearningPrefs.get(this).edit()
            .putString(Prefs.RETYPE_COUNTS, retypePenalties.serialize()).apply()
    }

    // ------------------------------------------------------------ usage counts (#135)

    /** Whether typing is counted for the accuracy screen ([Prefs.USAGE_STATS]). */
    private var usageOn = false

    /** Counts added since the preference was last written; null when there are none. */
    private var usagePending: UsageStats? = null
    private var usageLastCommitMs = -1L
    private var usageTakenBack: String? = null
    private var usagePicked = false

    /** Never in a private or no-learning field, and never in incognito ([EditorState.withIncognito]). */
    private val usageCounts: Boolean get() = usageOn && !config.incognito && !editorState.teachesNothing

    private fun usageDay(): Int {
        val now = System.currentTimeMillis()
        return ((now + java.util.TimeZone.getDefault().getOffset(now)) / 86_400_000L).toInt()
    }

    /** The counts as stored, with what this instance has not written yet on top. */
    private fun usageNow(): UsageStats = usagePending ?: UsageStats.parse(
        LearningPrefs.get(this).getString(Prefs.USAGE_COUNTS, null),
    )

    /** A word was committed: counted with whether it was picked and whether it replaced a deleted one. */
    private fun noteUsageCommit(word: String) {
        val picked = usagePicked
        val back = usageTakenBack
        usagePicked = false
        usageTakenBack = null
        val letters = word.count { it.isLetterOrDigit() }
        if (letters == 0) return
        val now = android.os.SystemClock.uptimeMillis()
        val since = if (usageLastCommitMs < 0) -1L else now - usageLastCommitMs
        usageLastCommitMs = now
        if (!usageCounts) return
        usagePending = usageNow().withCommit(
            usageDay(), letters, since, picked, retyped = back != null && back != word.lowercase(),
        )
    }

    private fun noteUsageCorrection() {
        if (usageCounts) usagePending = usageNow().withCorrection(usageDay())
    }

    /** Written when the field is left, not on every word. */
    private fun saveUsage() {
        usageLastCommitMs = -1L
        usageTakenBack = null
        val pending = usagePending ?: return
        usagePending = null
        LearningPrefs.get(this).edit()
            .putString(Prefs.USAGE_COUNTS, pending.serialize()).apply()
    }

    // Shape templates (#138): the user's own swipe paths for the words they swipe, bound to the
    // layout they were drawn on, whether they changed since they were stored, and how many
    // swipes in a row were drawn on some other layout. Main thread only.
    private var shapeTemplates: ShapeTemplates? = null
    private var shapeTemplatesDirty = false
    private var shapeMisfits = 0

    /**
     * Hands each resident predictor the stored paths. With [reload] they are read from the
     * preference first, so a restored backup is picked up, unless this instance holds paths it
     * has not stored yet.
     */
    private fun applyShapeTemplates(reload: Boolean) {
        if (reload && !shapeTemplatesDirty) {
            val stored = LearningPrefs.get(this).getString(Prefs.SHAPE_PATHS, null)
            // Under the stored layout, whatever it is: a store for another layout waits its turn.
            shapeTemplates = stored?.let { ShapeTemplates.parse(it, it.substringBefore(',')) }
        }
        for (p in listOfNotNull(predictor, secondaryPredictor, extraPredictor)) p.shapeTemplates = shapeTemplates
    }

    private fun saveShapeTemplates() {
        if (!shapeTemplatesDirty) return
        shapeTemplatesDirty = false
        val s = shapeTemplates ?: return
        LearningPrefs.get(this).edit().putString(Prefs.SHAPE_PATHS, s.serialize()).apply()
    }

    /**
     * The path of the word in hand when it is one whole swipe, for [noteShapeTemplate]. Read
     * before the commit empties the composer.
     */
    private fun shapePathInHand(): FloatArray? {
        if (!ShapeTemplates.enabled || config.incognito || editorState.teachesNothing) return null
        val t = composer?.tokensSnapshot()?.singleOrNull() as? SwipeToken ?: return null
        return if (t.softStart || t.softEnd || t.apostrophe) null else t.resampled
    }

    /**
     * A learned commit of [word], drawn as [path]: kept as one of its templates. A store drawn
     * on another layout is left alone until [SHAPE_MISFITS_TO_RESTART] swipes in a row say this
     * layout is the one in use now, so a turn of the phone does not cost the paths.
     */
    private fun noteShapeTemplate(word: String, path: FloatArray?) {
        if (path == null) return
        val g = currentGeometry ?: return
        var store = shapeTemplates ?: ShapeTemplates.empty(ShapeTemplates.layoutOf(g))
        if (!store.fits(g)) {
            if (!store.isEmpty && ++shapeMisfits < SHAPE_MISFITS_TO_RESTART) return
            store = ShapeTemplates.empty(ShapeTemplates.layoutOf(g))
        }
        shapeMisfits = 0
        shapeTemplates = store.with(AccentFolder.fold(word.lowercase()), path)
        shapeTemplatesDirty = true
        applyShapeTemplates(reload = false)
    }

    /** [word]'s paths go, or only the newest when [lastOnly] (its commit was taken back). */
    private fun dropShapeTemplates(word: String, lastOnly: Boolean) {
        val store = shapeTemplates ?: return
        val key = AccentFolder.fold(word.lowercase())
        val next = if (lastOnly) store.withoutLast(key) else store.without(key)
        if (next === store) return
        shapeTemplates = next
        shapeTemplatesDirty = true
        applyShapeTemplates(reload = false)
    }

    /** A retype took the commit [word] back: the next commit may say what it was meant as. */
    private fun noteRetypeTakenBack(word: String?) {
        if (word != null) dropShapeTemplates(word, lastOnly = true)
        usageTakenBack = word?.lowercase()
        retypeTakenBack = if (RetypePenalties.enabled && !editorState.teachesNothing) word?.lowercase() else null
    }

    /** The keyboard committed [decoded] and the user made it [meant]: counted when the two are close. */
    private fun learnRetype(decoded: String, meant: String, lang: String) {
        if (!RetypePenalties.enabled || editorState.teachesNothing) return
        if (!RetypePenalties.closeRetype(decoded, meant)) return
        val next = retypePenalties.with(lang, decoded, meant)
        if (next === retypePenalties) return
        retypePenalties = next
        retypePenaltiesDirty = true
        DecodeTrace.log {
            "  retype pair decoded=${decoded.lowercase()} meant=${meant.lowercase()} lang=$lang " +
                "n=${next.count(lang, decoded, meant)} seen=${next.seen(lang, decoded)}"
        }
        saveRetypePenalties()
        applyRetypePenalties(reload = false)
    }

    /**
     * [word] was committed, [decoded] when the keyboard proposed it: settles a retype waiting
     * on this commit, and counts the commit for a word that has pairs. The count is stored
     * when the field is left, not on every word.
     */
    private fun noteRetypeCommit(word: String, lang: String, decoded: Boolean) {
        val back = retypeTakenBack
        retypeTakenBack = null
        if (!RetypePenalties.enabled || editorState.teachesNothing || word.isEmpty()) return
        if (back != null) learnRetype(back, word, lang)
        if (!decoded) return
        val next = retypePenalties.withCommit(lang, word)
        if (next === retypePenalties) return
        retypePenalties = next
        retypePenaltiesDirty = true
        applyRetypePenalties(reload = false)
    }

    /** The bar's "forget": every retype pair naming [word] goes. */
    private fun forgetRetypes(word: String, lang: String) {
        val next = retypePenalties.without(lang, word)
        if (next.size == retypePenalties.size) return
        retypePenalties = next
        retypePenaltiesDirty = true
        saveRetypePenalties()
        applyRetypePenalties(reload = false)
    }

    private fun setWordPenalty(word: String, lang: String, steps: Int) {
        if (!WordPenalties.storable(word)) return
        val next = WordPenalties.parse(
            PreferenceManager.getDefaultSharedPreferences(this).getString(Prefs.WORD_PENALTIES, null),
        ).with(word, lang, steps)
        PreferenceManager.getDefaultSharedPreferences(this).edit()
            .putString(Prefs.WORD_PENALTIES, next.serialize()).apply()
        DecodeTrace.log { "  downrank word=${word.lowercase()} lang=$lang steps=${next.steps(word, lang)}" }
        applyWordPenalties()
    }

    /**
     * One cell of the bar's hold menu. Never is the slide's block; less and more step the
     * downrank first and the personal count second, so "more" undoes a "less" before it
     * boosts; forget clears both; why answers on the bar.
     */
    private fun onWordMenu(word: String, action: BarAdjust.WordMenuAction, source: BarAdjust.BlockSource) {
        val lang = recentWords.languageOf(word) ?: languageOf(word)
        if (action == BarAdjust.WordMenuAction.WHY) {
            suggestionBar?.showWordNote(explainWord(word, lang))
            return
        }
        // A phrase chip is not a word: nothing to weigh, block or forget.
        if (' ' in word) return
        if (editorState.teachesNothing) {
            DecodeTrace.log { "  word menu refused word=$word action=$action src=teaches-nothing" }
            return
        }
        val lower = word.lowercase()
        val steps = wordPenalties.steps(word, lang)
        val count = countsFor(lang)[lower] ?: 0
        when (action) {
            BarAdjust.WordMenuAction.NEVER -> onSuggestionBlocked(word, source)
            BarAdjust.WordMenuAction.LESS -> setWordPenalty(word, lang, steps + 1)
            BarAdjust.WordMenuAction.MORE -> if (steps > 0) {
                setWordPenalty(word, lang, steps - 1)
            } else {
                onSuggestionReinforced(word, BarAdjust.delta(count, 1, config.reinforceIncrement))
            }
            BarAdjust.WordMenuAction.FORGET -> {
                if (steps > 0) setWordPenalty(word, lang, 0)
                if (count > 0) learnWord(word, -count, lang)
                forgetRetypes(word, lang)
                dropShapeTemplates(word, lastOnly = false)
                if (fieldWords.remove(word)) fieldWordsDirty = true
            }
            BarAdjust.WordMenuAction.WHY -> Unit
        }
        pushSuggestions()
        pushRecent()
    }

    /** Where [word]'s place on the bar comes from, in a line short enough for it. */
    private fun explainWord(word: String, lang: String): String {
        val parts = ArrayList<String>(4)
        val name = java.util.Locale(lang).getDisplayLanguage(java.util.Locale.getDefault()).ifEmpty { lang }
        val freq = predictorFor(lang)?.frequencyByte(word) ?: -1
        parts.add(
            if (freq >= 0) getString(R.string.bar_why_dictionary, name, freq) else getString(R.string.bar_why_unknown, name),
        )
        val count = countsFor(lang)[word.lowercase()] ?: 0
        if (count > 0) parts.add(getString(R.string.bar_why_picked, count))
        val steps = wordPenalties.steps(word, lang)
        if (steps > 0) parts.add(getString(R.string.bar_why_less, steps))
        return "$word: " + parts.joinToString(" · ")
    }

    private fun onSuggestionBlocked(word: String, source: BarAdjust.BlockSource) {
        if (editorState.teachesNothing || word.isEmpty()) return
        if (expansionsOnBar() || ' ' in word) {
            DecodeTrace.log { "  weight refused word=$word src=expansion" }
            return
        }
        val lower = word.lowercase()
        val langs = (config.enabledLanguages + config.language).distinct()
        val now = System.currentTimeMillis()
        // Drop it from the live count maps now, so the badge and any personal boost stop
        // before the trie is rebuilt. Only resident languages have a live map.
        for (lang in langs) countsFor(lang).remove(lower)
        blockedSpellings = blockedSpellings + lower
        lastCandidates = lastCandidates.filterNot { it.word.lowercase() == lower }
        DecodeTrace.log { "  block word=$lower langs=${langs.joinToString(",")}" }
        vibrateForKeyPress()
        dbExecutor.execute {
            try {
                val db = KineticaDb.get(this)
                for (lang in langs) {
                    db.blockedWords().block(lower, lang, now)
                    db.userWords().delete(lower, lang)
                }
            } catch (e: RuntimeException) {
                Log.w(TAG, "could not block a word", e)
                return@execute
            }
            // Queued behind the write on the same executor: a reload that overtakes
            // its write rebuilds the trie from stale rows and the word comes back.
            mainHandler.post { loadDictionaryAsync() }
        }
        if (config.deleteOnBlock && deleteBlockedWord(word, source)) return
        pushSuggestions()
    }

    /**
     * Takes a just-blocked [word] out of the text when it is the word at the cursor: the word
     * just committed, held on its chip or the newest recent column, or the word in progress,
     * held on a live zone. The bar then offers the gesture's other readings. Anything else is
     * blocked and left where it is. True when the text was changed.
     */
    private fun deleteBlockedWord(word: String, source: BarAdjust.BlockSource): Boolean {
        val after = ich.textAfterCursor(1)
        val committed = lastCommit.retypeWord
        val read = if (committed == null) "" else ich.textBeforeCursor(committed.length + COMMIT_TAIL_CHARS) ?: ""
        val committedSpan = if (committed == null) -1 else commitSpan(read, committed, COMMIT_TAIL_CHARS)
        val tailIsSpace = committed != null && committedSpan >= committed.length &&
            read.takeLast(committedSpan - committed.length).all { it == ' ' }
        val what = blockDelete(
            source = source,
            word = word,
            tentativeWord = tentativeWord.takeIf { tentativeLength > 0 },
            otherPending = (tentativeLength == 0 && composer?.hasPendingWord == true) ||
                midWordOffer != null || keptBar != null,
            selected = selectionLength() > 0,
            letterAfter = after != null && after.isNotEmpty() && after[0].isLetter(),
            committed = committed,
            committedSpan = committedSpan,
            tailIsSpace = tailIsSpace,
        )
        DecodeTrace.log { "  block delete word=$word src=${source.name.lowercase()} -> ${what.name.lowercase()}" }
        when (what) {
            BlockDelete.NONE -> return false
            BlockDelete.COMMIT -> {
                cancelAutospace()
                val offer = notBlocked(lastCommit.offerAfterRetype(committed!!, KineticaConstants.TOP_K), blockedSpellings)
                val languages = lastCommit.languages
                unlearnLastPair()
                noteRetypeTakenBack(committed)
                ich.deleteBeforeCursor(committedSpan)
                expectAfter(committedSpan, 0)
                recentWords.dropNewest()
                abandonWord()
                forgetAutospace()
                updateAutoShift()
                if (offer.isNotEmpty() && !editorState.privateMode) showRetypeOffer(offer, languages) else refreshPredictions()
            }
            BlockDelete.TENTATIVE -> {
                // Cancelled first: a stale timeout left armed would clear the offer below.
                cancelAutospace()
                val offer = notBlocked(lastCandidates.map { displayWord(it.word) }, blockedSpellings).distinct()
                val languages = candidateLanguages
                val span = tentativeLength
                ich.deleteBeforeCursor(span)
                expectAfter(span, 0)
                abandonWord()
                forgetAutospace()
                updateAutoShift()
                if (offer.isNotEmpty() && !editorState.privateMode) showRetypeOffer(offer, languages) else refreshPredictions()
            }
        }
        return true
    }

    /** Long-press weight adjustment from the bar: signed, scaled by config. */
    private fun onSuggestionReinforced(word: String, delta: Int) {
        if (editorState.teachesNothing || delta == 0) return
        if (expansionsOnBar() || ' ' in word) {
            DecodeTrace.log { "  weight refused word=$word src=expansion" }
            return
        }
        // A recent word learns in the language it was decoded in, as its swap does.
        val lang = recentWords.languageOf(word) ?: languageOf(word)
        DecodeTrace.log { "  weight slide word=$word delta=$delta lang=$lang" }
        learnWord(word, delta, lang)
        vibrateForKeyPress()
        // Redraw so the adjusted badge appears under the finger, on the columns too.
        pushSuggestions()
        pushRecent()
    }

    /**
     * Runs [text] as an editor command when it names one, and reports whether it did. Every
     * surface that can hold a command goes through here, so none inserts "action:paste" as text.
     *
     * The pending word is settled first so the command applies to finished content. A string
     * with the reserved prefix but no command is swallowed: it is a typo in an expansion, and
     * typing it is the worse answer. RETYPE runs before the settling, since the pending word
     * is what it aims at.
     */
    private fun performIfAction(text: String): Boolean {
        val edge = LineEdgeRepeat.edgeOf(text)
        if (lineEdges.press(edge, SystemClock.uptimeMillis()) && edge != null) stepPastLineEdge(edge)
        // Under Select a move holds Shift, so the selection grows from the cursor.
        if (selecting) {
            val shifted = SelectMode.withShift(text)
            if (shifted != text) {
                KeyCombo.parse(shifted)?.let {
                    sendKeyCombo(it)
                    return true
                }
            }
        }
        // A key combination is a target too, wherever an action name is.
        KeyCombo.parse(text)?.let {
            sendKeyCombo(it)
            return true
        }
        val action = EditorAction.of(text)
        if (action == null) return EditorAction.isUnknownAction(text)
        // performContextMenuAction reports delivery, not effect, so an editor that ignores the
        // command is a silent no-op.
        val menuId = when (action) {
            EditorAction.PASTE -> android.R.id.paste
            EditorAction.COPY -> android.R.id.copy
            EditorAction.CUT -> android.R.id.cut
            EditorAction.SELECT_ALL -> android.R.id.selectAll
            EditorAction.UNDO, EditorAction.REDO,
            EditorAction.RETYPE, EditorAction.EXPANDIFY, EditorAction.SETTINGS,
            EditorAction.NEXT_LANGUAGE, EditorAction.TOGGLE_AUTOSPACE,
            EditorAction.ONE_HANDED, EditorAction.DATE, EditorAction.TIME, EditorAction.STAMP,
            EditorAction.ENTER, EditorAction.COPY_LINE, EditorAction.CLEAN_LINKS, EditorAction.FIX_SENTENCE,
            EditorAction.TOGGLE_NEXT_WORD,
            EditorAction.TOGGLE_RECENT_WORDS, EditorAction.TOGGLE_NUMBER_ROW,
            EditorAction.TOGGLE_TIDY_SPACES, EditorAction.TOGGLE_TYPING_SPEED,
            EditorAction.TOGGLE_PECK_MODE, EditorAction.TOGGLE_INCOGNITO,
            EditorAction.TAB, EditorAction.ESCAPE, EditorAction.FORWARD_DELETE, EditorAction.HOME,
            EditorAction.END, EditorAction.ARROW_UP, EditorAction.ARROW_DOWN, EditorAction.ARROW_LEFT,
            EditorAction.ARROW_RIGHT, EditorAction.PAGE_UP, EditorAction.PAGE_DOWN,
            EditorAction.BACKSPACE, EditorAction.CTRL_NEXT, EditorAction.CLIPBOARD, EditorAction.VOICE,
            EditorAction.CASE_LOWER, EditorAction.CASE_TITLE, EditorAction.CASE_UPPER,
            EditorAction.TOGGLE_FLOATING, EditorAction.CUT_LINE_AFTER, EditorAction.CUT_LINE_BEFORE,
            EditorAction.EDIT_PAGE, EditorAction.SELECT_MODE,
            -> null
        }
        if (menuId == null) {
            performLocalAction(action)
            return true
        }
        finalizePendingWord()
        ich.performContextMenuAction(menuId)
        selectionLedger.expectAny(SystemClock.uptimeMillis())
        if (SelectMode.clearsAfter(action)) setSelecting(false)
        return true
    }

    /**
     * One arrow past the line edge the cursor sits on, so the edge sent next lands on the line
     * before or after. Under Select it holds Shift as any move does. Not under a pending Ctrl:
     * Ctrl+Home is the text's start, and the arrow would spend the Ctrl.
     */
    private fun stepPastLineEdge(edge: EditorAction) {
        if (ctrlPending) return
        val step = LineEdgeRepeat.stepPast(
            edge,
            ich.textBeforeCursor(WORD_STEP_LOOK_CHARS) ?: "",
            ich.textAfterCursor(WORD_STEP_LOOK_CHARS) ?: "",
        )
        DecodeTrace.log { "  line edge again edge=${edge.name} step=${step.name}" }
        val shifted = if (selecting) KeyCombo.parse(SelectMode.withShift(step.output)) else null
        if (shifted != null) sendKeyCombo(shifted) else sendSpecialKey(step)
    }

    /** The editing page, or back to the letters when it is up: one action opens and closes it. */
    private fun toggleEditPage() {
        if (keyboardView?.shownBoard == EditPage.NAME) {
            keyboardView?.setKeyboardLayout(alphaLayout())
            return
        }
        closeEmojiPicker()
        cancelAutospace()
        finalizePendingWord()
        keyboardView?.setKeyboardLayout(config.editPage.layout())
    }

    /**
     * The actions the keyboard carries out itself instead of asking the app.
     *
     * RETYPE owns the pending word, so it runs before the word is settled; EXPANDIFY reads
     * what the editor holds, so it settles first. The toggles change the keyboard, not the
     * text: each is a preference write, and the listener rebuilds the config.
     */
    private fun performLocalAction(action: EditorAction) {
        when (action) {
            EditorAction.RETYPE -> retypeCurrentWord()
            EditorAction.EXPANDIFY -> expandifyAtCursor()
            EditorAction.SETTINGS -> openSettings()
            EditorAction.NEXT_LANGUAGE -> cycleLanguage()
            EditorAction.TOGGLE_AUTOSPACE -> toggleAutospace()
            EditorAction.ONE_HANDED -> toggleOneHanded()
            EditorAction.DATE -> insertNow(EditorAction.DATE)
            EditorAction.TIME -> insertNow(EditorAction.TIME)
            EditorAction.STAMP -> insertNow(EditorAction.STAMP)
            EditorAction.ENTER -> onEnter()
            EditorAction.COPY_LINE -> copyLine()
            EditorAction.CUT_LINE_AFTER -> cutLine(newlineAfter = true)
            EditorAction.CUT_LINE_BEFORE -> cutLine(newlineAfter = false)
            EditorAction.EDIT_PAGE -> toggleEditPage()
            EditorAction.SELECT_MODE -> setSelecting(!selecting)
            EditorAction.CLEAN_LINKS -> cleanLinks()
            EditorAction.FIX_SENTENCE -> fixSentence()
            EditorAction.TOGGLE_NEXT_WORD -> togglePref(Prefs.NEXT_WORD, !config.nextWord)
            EditorAction.TOGGLE_RECENT_WORDS -> togglePref(Prefs.RECENT_WORDS, !config.recentWords)
            EditorAction.TOGGLE_NUMBER_ROW -> togglePref(Prefs.NUMBER_ROW, !config.numberRow)
            EditorAction.TOGGLE_TIDY_SPACES -> togglePref(Prefs.TIDY_SPACES, !config.tidySpaces)
            EditorAction.TOGGLE_TYPING_SPEED -> togglePref(Prefs.TYPING_SPEED, !config.typingSpeed)
            EditorAction.TOGGLE_PECK_MODE -> togglePeckMode()
            EditorAction.TOGGLE_INCOGNITO -> togglePref(Prefs.INCOGNITO, !config.incognito)
            EditorAction.TOGGLE_FLOATING -> togglePref(Prefs.FLOATING, !config.floating)
            EditorAction.TAB, EditorAction.ESCAPE, EditorAction.FORWARD_DELETE, EditorAction.HOME,
            EditorAction.END, EditorAction.ARROW_UP, EditorAction.ARROW_DOWN, EditorAction.ARROW_LEFT,
            EditorAction.ARROW_RIGHT, EditorAction.PAGE_UP, EditorAction.PAGE_DOWN,
            -> sendSpecialKey(action)
            EditorAction.BACKSPACE -> onBackspace()
            EditorAction.UNDO, EditorAction.REDO -> sendUndoKey(action)
            EditorAction.CLIPBOARD -> offerClipboard()
            EditorAction.VOICE -> switchToVoice()
            EditorAction.CTRL_NEXT -> {
                ctrlPending = !ctrlPending
                DecodeTrace.log { "  ctrl pending=$ctrlPending" }
            }
            // The word in hand, not after it: like RETYPE, it runs before anything is settled.
            EditorAction.CASE_LOWER -> recaseWordInHand(WordCase.LOWER)
            EditorAction.CASE_TITLE -> recaseWordInHand(WordCase.TITLE)
            EditorAction.CASE_UPPER -> recaseWordInHand(WordCase.UPPER)
            // Every context-menu action is handled by the caller.
            else -> Unit
        }
    }

    /**
     * Undo and redo as Ctrl+Z and Ctrl+Shift+Z: the app does the work and the keyboard keeps no
     * history. Not the undo context-menu command, which Compose and Chrome/WebView fields
     * ignore (2026-10-21: both buttons did nothing); the key shortcut reaches TextView, Compose
     * and web editors alike. Where the cursor lands is the editor's call.
     */
    private fun sendUndoKey(action: EditorAction) {
        val combo = SpecialKeys.comboFor(action) ?: return
        sendKeyCombo(combo)
        selectionLedger.expectAny(SystemClock.uptimeMillis())
    }

    /** A key with modifiers, as a hardware keyboard sends it, once the word is settled. */
    private fun sendKeyCombo(combo: KeyCombo) {
        cancelAutospace()
        finalizePendingWord()
        DecodeTrace.log { "  combo sent keys=${combo.encode()}" }
        ich.sendKey(combo.keyCode(), combo.metaState())
        updateAutoShift()
    }

    /**
     * The one-shot Ctrl: when it is held, [key] goes out as Ctrl+key instead of being typed.
     * True when it went, false when Ctrl was not held or the key has no code to send.
     */
    private fun consumeCtrl(key: String): Boolean {
        if (!ctrlPending) return false
        ctrlPending = false
        val combo = KeyCombo.ctrlOf(key)
        if (combo == null) {
            DecodeTrace.log { "  ctrl dropped key=$key" }
            return false
        }
        sendKeyCombo(combo)
        return true
    }

    /**
     * A key the keyboard has no key for, as a key event, after the word is settled so the event
     * lands behind it. A cursor the event moves reaches onUpdateSelection as the user's own move.
     */
    private fun sendSpecialKey(action: EditorAction) {
        SpecialKeys.comboKeyFor(action)?.let { if (consumeCtrl(it)) return }
        val code = SpecialKeys.keyCodeFor(action) ?: return
        cancelAutospace()
        finalizePendingWord()
        DecodeTrace.log { "  special key action=${action.name}" }
        sendDownUpKeyEvents(code)
        updateAutoShift()
    }

    /**
     * Today's date or the time, in the format the phone is set to, so a 24-hour phone
     * gets 24-hour time without a setting of our own.
     */
    /**
     * Today's date, the time or both, as Settings > Date and time formats chooses (upstream
     * Kinetica 3.1). The phone's format by default, so a 24-hour phone gets 24-hour time with no
     * setting of ours; a pattern otherwise, read on one clock reading so the date and time of a
     * stamp never straddle midnight.
     */
    private fun insertNow(action: EditorAction) {
        cancelAutospace()
        finalizePendingWord()
        val now = java.util.Date()
        val format = when (action) {
            EditorAction.DATE -> config.dateFormat
            EditorAction.TIME -> config.timeFormat
            else -> config.stampFormat
        }
        val text = when (format) {
            is NowFormat.Pattern ->
                format.format(java.time.LocalDateTime.ofInstant(now.toInstant(), java.time.ZoneId.systemDefault()))
            NowFormat.Phone -> if (action == EditorAction.TIME) {
                android.text.format.DateFormat.getTimeFormat(this).format(now)
            } else {
                android.text.format.DateFormat.getDateFormat(this).format(now)
            }
        }
        commitTracked(text)
        updateAutoShift()
    }

    /**
     * The line the cursor is on, onto the clipboard (#19). Read out of the editor in this
     * call and handed to the clipboard, so nothing is selected and no remembered offset is
     * trusted. A line longer than the read is refused, not half copied, and a private field
     * is never read for it.
     */
    private fun copyLine() {
        cancelAutospace()
        finalizePendingWord()
        if (editorState.privateMode) return
        val before = ich.textBeforeCursor(COPY_LINE_READ_CHARS) ?: return
        val after = ich.textAfterCursor(COPY_LINE_READ_CHARS) ?: return
        val selected = if (selectionLength() > 0) ich.selectedText() ?: return else ""
        val line = lineAroundCursor(before, selected, after, COPY_LINE_READ_CHARS)
        DecodeTrace.log { "  copy line len=${line?.length ?: "refused"}" }
        if (line.isNullOrBlank()) {
            vibrateForKeyPress()
            return
        }
        getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(getString(R.string.clip_label_line), line))
    }

    /**
     * The line the cursor is on and one newline, onto the clipboard and out of the text
     * ([lineCut]). Placed from the editor's own selection in this call, so no remembered offset
     * places it; refused where a line copy is, and in a private field. Upstream Kinetica 3.0.
     *
     * The span is selected, then written over with nothing, as the backspace on a selection
     * does: a WebView editor dropped a surrounding delete across the line break and left the
     * span selected. Deleted only when the editor holds exactly the cut text.
     */
    private fun cutLine(newlineAfter: Boolean) {
        cancelAutospace()
        finalizePendingWord()
        if (editorState.privateMode) return
        val live = ich.liveSelection() ?: return
        val before = ich.textBeforeCursor(COPY_LINE_READ_CHARS) ?: return
        val after = ich.textAfterCursor(COPY_LINE_READ_CHARS) ?: return
        val selected = if (live.second > live.first) ich.selectedText() ?: return else ""
        // A selection the editor cannot hand over whole would be cut as something else.
        val cut = if (selected.length == live.second - live.first) {
            lineCut(before, selected, after, COPY_LINE_READ_CHARS, newlineAfter)
        } else {
            null
        }
        DecodeTrace.log { "  cut line after=$newlineAfter len=${cut?.text?.length ?: "refused"}" }
        if (cut == null) {
            vibrateForKeyPress()
            return
        }
        // A WebView editor snaps a span ending inside a paragraph break back one: the second
        // newline is taken on a retry, only once the first span came back changed.
        val taken = sequenceOf(cut) + listOfNotNull(widenedAcrossBreak(before, selected, after, cut))
        val span = taken.firstOrNull { c ->
            ich.setSelection(live.first - c.back, live.second + c.ahead)
            expectAt(live.first - c.back, live.second + c.ahead)
            ich.selectedText()?.toString() == c.text
        }
        if (span == null) {
            DecodeTrace.log { "  cut line stale len=${cut.text.length}" }
            ich.setSelection(live.first, live.second)
            expectAt(live.first, live.second)
            vibrateForKeyPress()
            return
        }
        if (span !== cut) DecodeTrace.log { "  cut line widened len=${span.text.length}" }
        val start = live.first - span.back
        val end = live.second + span.ahead
        getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(getString(R.string.clip_label_line), cut.text))
        ich.deleteLiveSelection()
        commitHistory.onEdit(end, span.text.length, 0)
        expectAt(start)
        updateAutoShift()
    }

    /**
     * Tracking parameters out of the selection's links, or out of the link just before the
     * cursor, as after a paste (upstream Kinetica 2.1.2). Nothing to clean buzzes, as a refused
     * line copy does. A private field is never read for it.
     */
    private fun cleanLinks() {
        cancelAutospace()
        finalizePendingWord()
        if (editorState.privateMode) return
        if (selectionLength() > 0) {
            val text = ich.selectedText()?.toString() ?: return
            val cleaned = if (text.length > CLEAN_LINKS_READ_CHARS) text else LinkCleaner.clean(text)
            DecodeTrace.log { "  clean links src=selection len=${text.length}->${cleaned.length}" }
            if (cleaned == text) {
                vibrateForKeyPress()
                return
            }
            val at = ich.liveSelection()?.first ?: minOf(selStart, selEnd)
            ich.replaceSelection(at, cleaned)
            // The length changes, unlike a re-case: the words recorded after it move.
            commitHistory.onEdit(at + text.length, text.length, cleaned.length)
            expectAt(at, at + cleaned.length)
            return
        }
        val before = ich.textBeforeCursor(CLEAN_LINKS_READ_CHARS) ?: return
        val found = LinkCleaner.cleanLastLink(before)
        DecodeTrace.log { "  clean links src=cursor changed=${found != null}" }
        if (found == null) {
            vibrateForKeyPress()
            return
        }
        ich.replaceBeforeCursor(found.span, found.text)
        expectAfter(found.span, found.text.length)
        updateAutoShift()
    }

    // ------------------------------------------------------------------ clipboard, voice, codes

    /** A new primary clip, into the history; offered by itself on the idle bar for a short while. */
    private fun onClipChanged(cm: ClipboardManager) {
        // A copy made in a password field stays out, whatever the copying app says, and so does
        // every copy while incognito is on.
        if (config.incognito || (isInputViewShown && editorState.privateMode)) return
        val clip = try {
            cm.primaryClip
        } catch (e: SecurityException) {
            null
        } ?: return
        if (clip.itemCount == 0) return
        // ClipDescription.EXTRA_IS_SENSITIVE (Android 13), by value so older phones read it too.
        val sensitive = clip.description?.extras?.getBoolean(EXTRA_IS_SENSITIVE) == true
        val now = System.currentTimeMillis()
        // An image's text form is its content URI: kept as the image, never as that text.
        if (keepImage(clip, now, sensitive, fresh = true)) return
        // Only the clip's own text. coerceToText would open a URI item's provider and read it
        // whole on the main thread, which any app can make hang or run out of memory.
        val text = clipText(clip) ?: return
        clipboardHistory.add(text, now, sensitive)
        DecodeTrace.log { "  clip copied sensitive=$sensitive" }
        if (!sensitive && isInputViewShown) refreshPredictions()
    }

    /** The text of [clip]'s first item, never read through a URI; null when it has none. */
    private fun clipText(clip: ClipData): CharSequence? =
        clip.getItemAt(0).text?.takeIf { it.isNotEmpty() }

    /**
     * When [clip] is an image, copies it into the cache off the main thread and adds it to the
     * history, then runs [then]; true when it is an image, kept or not (a sensitive one never is).
     */
    private fun keepImage(clip: ClipData, now: Long, sensitive: Boolean, fresh: Boolean, then: () -> Unit = {}): Boolean {
        val desc = clip.description ?: return false
        val mime = RichContent.imageMime((0 until desc.mimeTypeCount).map { desc.getMimeType(it) }) ?: return false
        val uri = clip.getItemAt(0).uri ?: return false
        if (sensitive) return true
        clipExecutor.execute {
            val image = clipImages.copy(uri, mime)
            mainHandler.post {
                DecodeTrace.log { "  clip image copied kept=${image != null}" }
                if (image != null && !config.incognito) {
                    clipboardHistory.addImage(image, now)
                    if (!fresh) clipboardHistory.markFreshUsed()
                    sweepImages()
                    if (fresh && isInputViewShown) refreshPredictions()
                }
                then()
            }
        }
        return true
    }

    /** Deletes the image files the history no longer holds. */
    private fun sweepImages() {
        val keep = clipboardHistory.imageNames(System.currentTimeMillis())
        clipExecutor.execute { clipImages.sweep(keep) }
    }

    /** True when the open field takes an image of type [mime] (EditorInfo.contentMimeTypes). */
    private fun fieldTakes(mime: String): Boolean =
        RichContent.accepts(currentInputEditorInfo?.contentMimeTypes, mime)

    /** The images the open field cannot take stay off the bar. */
    private fun offerable(clip: ClipboardHistory.Clip): Boolean =
        clip.image == null || fieldTakes(clip.image.mime)

    /**
     * True while the lock screen shows. The keyboard there serves whoever holds the phone, so
     * the clips copied before it locked stay off the bar until it is unlocked.
     */
    private fun clipsHidden(): Boolean =
        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    /** The clipboard action: the recent clips on the bar, newest first, a tap pastes one. */
    private fun offerClipboard(seed: Boolean = true) {
        cancelAutospace()
        finalizePendingWord()
        if (clipsHidden()) {
            DecodeTrace.log { "  clipboard offer refused=locked" }
            Toast.makeText(this, R.string.clipboard_locked, Toast.LENGTH_SHORT).show()
            return
        }
        val now = System.currentTimeMillis()
        if (clipboardHistory.recent(now).isEmpty()) {
            // What was copied before the keyboard started; not offered as fresh.
            getSystemService(ClipboardManager::class.java)?.let { cm ->
                val clip = try { cm.primaryClip } catch (e: SecurityException) { null }
                if (seed && clip != null && clip.itemCount > 0 &&
                    clip.description?.extras?.getBoolean(EXTRA_IS_SENSITIVE) != true
                ) {
                    // An image is copied first; the offer opens once it is in (seed = false: once).
                    if (keepImage(clip, now, sensitive = false, fresh = false) { offerClipboard(seed = false) }) return
                    clipText(clip)?.let { clipboardHistory.add(it, now) }
                    clipboardHistory.markFreshUsed()
                }
            }
        }
        val kept = clipboardHistory.recent(now)
        if (kept.any { it.image != null }) sweepImages()
        val clips = kept.filter(::offerable)
        DecodeTrace.log { "  clipboard offer n=${clips.size} images_refused=${kept.size - clips.size}" }
        if (clips.isEmpty()) {
            val msg = if (kept.isEmpty()) R.string.clipboard_empty else R.string.clipboard_images_refused
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }
        showBarOffer(BarOffer.Kind.CLIPS, clips.map { it.text }, clips.map { it.image })
    }

    /** The clip copied a moment ago, alone on the idle bar; true when it is shown. */
    private fun offerFreshClip(): Boolean {
        if (clipsHidden()) return false
        val clip = clipboardHistory.fresh(System.currentTimeMillis()) ?: return false
        // Left unused, not spent: a field that takes images, opened next, still gets it.
        if (!offerable(clip)) return false
        showBarOffer(BarOffer.Kind.FRESH_CLIP, listOf(clip.text), listOf(clip.image))
        return true
    }

    /**
     * The developer build's question after a retype (decoder rework step 2, #125): was the word
     * committed first meant as the one typed instead? One tap answers into the word trace, so
     * replay gets confirmed labels instead of guesses. The release build never has one to ask.
     */
    private fun offerGold(): Boolean {
        if (editorState.privateMode) return false
        val bar = suggestionBar ?: return false
        val (from, to) = TraceRecorder.takeGoldOffer() ?: return false
        val shown = listOf(getString(R.string.gold_prompt_yes, from, to), getString(R.string.gold_prompt_no))
        DecodeTrace.log { "  gold prompt from=$from to=$to" }
        goldAsked = from to to
        barOffer = BarOffer(BarOffer.Kind.GOLD, listOf("yes", "no"), shown)
        barPredictions = emptyList()
        containerView?.hideInlineStrip()
        bar.setSuggestions(shown.map { SuggestionBarView.Suggestion(it, 0) })
        return true
    }

    private fun showBarOffer(kind: BarOffer.Kind, texts: List<String>, images: List<ClipboardHistory.Image?> = emptyList()) {
        val bar = suggestionBar ?: return
        val imageLabel = "🖼 " + getString(R.string.clip_image)
        val labels = texts.mapIndexed { i, t ->
            val preview = if (images.getOrNull(i) != null) imageLabel else ClipboardHistory.preview(t)
            when (kind) {
                BarOffer.Kind.CLIPS -> preview
                BarOffer.Kind.FRESH_CLIP -> "📋 " + preview
                BarOffer.Kind.CODES, BarOffer.Kind.GOLD, BarOffer.Kind.SENTENCE -> t
            }
        }
        val shown = ExpansionRows.distinctLabels(labels)
        barOffer = BarOffer(kind, texts, shown, images)
        barPredictions = emptyList()
        containerView?.hideInlineStrip()
        bar.setSuggestions(shown.map { SuggestionBarView.Suggestion(it, 0) })
    }

    /** The bar moved on from an offer; a fresh clip left unpicked is not offered by itself again. */
    /**
     * The "fix this sentence" action ([SentenceFix], #139): reads the sentence before the cursor
     * again from the readings kept for its words and offers the words that change on the bar,
     * with a way to keep the sentence as it is. Nothing is written until the offer is picked.
     * Only under the log-linear score, whose scores add up; a private field keeps no readings.
     */
    private fun fixSentence() {
        val bar = suggestionBar ?: return
        val p = predictor
        val plan = if (p == null || !decoder().logLinear || editorState.privateMode || selectionLength() != 0 ||
            tentativeLength > 0 || composer?.hasPendingWord == true
        ) {
            null
        } else {
            ich.textBeforeCursor(SENTENCE_TAIL_CHARS)?.toString()
                ?.let { tail -> SentenceFix.plan(tail, sentenceWords) { w, prev -> p.lmOf(w, prev) } }
        }
        DecodeTrace.log { "  fix sentence words=${sentenceWords.size} changes=${plan?.changes?.size ?: 0}" }
        if (plan == null) {
            bar.showWordNote(getString(R.string.fix_sentence_none))
            return
        }
        sentencePlan = plan
        val shown = listOf(plan.label, getString(R.string.fix_sentence_keep))
        barOffer = BarOffer(BarOffer.Kind.SENTENCE, listOf(plan.text, ""), shown)
        barPredictions = emptyList()
        containerView?.hideInlineStrip()
        bar.setSuggestions(shown.map { SuggestionBarView.Suggestion(it, 0) })
    }

    /**
     * Writes [plan] over the end of the text, where it still stands as it was read: the first
     * changed word and everything after it up to the cursor, as a proofread fix is written.
     * Each changed word moves its learned count to the word it became.
     */
    private fun applySentenceFix(plan: SentenceFix.Plan) {
        if (selectionLength() != 0 || tentativeLength > 0 || composer?.hasPendingWord == true) return
        val span = plan.span.length
        if (ich.textBeforeCursor(span)?.toString() != plan.span) {
            DecodeTrace.log { "  fix sentence refused" }
            return
        }
        ich.replaceBeforeCursor(span, plan.text)
        expectAfter(span, plan.text.length, rewritesWord = true)
        for ((i, c) in plan.changes.withIndex()) {
            val back = plan.backs[i]
            val old = c.from.lowercase()
            val new = c.to.lowercase()
            composer?.replaceCommit(back, old, new)
            // Now a word the user chose: not read again, and its neighbours read after it.
            val at = sentenceWords.size - 1 - back
            if (at in sentenceWords.indices) sentenceWords[at] = SentenceFix.Word(c.to)
            if (!editorState.teachesNothing) {
                unlearnWord(old)
                learnWord(new)
            }
        }
        clearCorrection()
        autocorrectUndo = null
        autoFixUndo = null
        recaseUndo = null
        wholeWordArmStart = -1
        revisable = null
        updateAutoShift()
        DecodeTrace.log { "  fix sentence applied changes=${plan.changes.size}" }
    }

    private fun dropBarOffer() {
        if (barOffer?.kind == BarOffer.Kind.FRESH_CLIP) clipboardHistory.markFreshUsed()
        barOffer = null
    }

    private fun pickBarOffer(offer: BarOffer, index: Int) {
        if (offer.kind == BarOffer.Kind.FRESH_CLIP) clipboardHistory.markFreshUsed()
        suggestionBar?.clearSuggestions()
        if (offer.kind == BarOffer.Kind.SENTENCE) {
            val plan = sentencePlan
            sentencePlan = null
            if (index == 0 && plan != null) applySentenceFix(plan)
            refreshPredictions()
            return
        }
        if (offer.kind == BarOffer.Kind.GOLD) {
            // An answer, not text: nothing is written to the field.
            goldAsked?.let { (from, to) -> TraceRecorder.goldAnswer(from, to, index == 0) }
            goldAsked = null
            refreshPredictions()
            return
        }
        val text = offer.texts[index]
        // A code picked once is not offered again in a field that never asked for one.
        if (offer.kind == BarOffer.Kind.CODES) codeOffers.picked(text)
        DecodeTrace.log { "  bar offer pick kind=${offer.kind} len=${text.length}" }
        // Written as is, never learned: a clip or a code is not something the user typed.
        abandonWord()
        val image = offer.images.getOrNull(index)
        if (image != null) {
            commitImage(image)
            return
        }
        commitTracked(text)
        updateAutoShift()
    }

    /**
     * Hands [image] to the field as rich content (InputConnection.commitContent), with a read
     * grant for that one URI; the app decides what a pasted image becomes (an attachment, inline).
     */
    private fun commitImage(image: ClipboardHistory.Image) {
        val ic = currentInputConnection ?: return
        ich.invalidate()
        val file = clipImages.file(image)
        val ok = file != null && try {
            val info = InputContentInfo(
                clipImages.uri(file),
                ClipDescription(getString(R.string.clip_image), arrayOf(image.mime)),
            )
            ic.commitContent(info, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
        } catch (e: RuntimeException) {
            Log.w(TAG, "image paste failed", e)
            false
        }
        DecodeTrace.log { "  clip image paste ok=$ok" }
        if (!ok) Toast.makeText(this, R.string.clipboard_image_failed, Toast.LENGTH_SHORT).show()
    }

    /**
     * Hands input to the user's voice typing keyboard (FUTO Voice Input, Google voice typing,
     * any input method with a voice subtype); it returns to this keyboard when it is done.
     * With no such keyboard on, the phone's speech recognizer is asked instead (VoiceActivity).
     * Kinetica itself never listens. With neither, the input method settings open.
     */
    private fun switchToVoice() {
        cancelAutospace()
        finalizePendingWord()
        val imm = getSystemService(InputMethodManager::class.java) ?: return
        val target = VoiceInput.target(imm, packageName, VoiceInput.chosen(this))
        DecodeTrace.log { "  voice switch to=${target?.first ?: "none"}" }
        // Gboard's own voice typing, and most phones', is no keyboard of its own: ask the
        // speech recognizer instead, and write what it heard when the field is back.
        if (target == null && VoiceInput.hasRecognizer(this)) {
            DecodeTrace.log { "  voice recognizer" }
            val info = currentInputEditorInfo
            VoiceInput.expect(info?.packageName, info?.fieldId ?: 0, SystemClock.uptimeMillis())
            requestHideSelf(0)
            startActivity(
                Intent(this, VoiceActivity::class.java)
                    .putExtra(VoiceActivity.EXTRA_LANGUAGE, config.language)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
            return
        }
        if (target == null) {
            Toast.makeText(this, R.string.voice_none, Toast.LENGTH_LONG).show()
            requestHideSelf(0)
            startActivity(
                Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            return
        }
        val (id, subtype) = target
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (subtype != null) switchInputMethod(id, subtype) else switchInputMethod(id)
        } else {
            val token = window?.window?.attributes?.token ?: return
            @Suppress("DEPRECATION")
            imm.setInputMethodAndSubtype(token, id, subtype)
        }
    }

    /**
     * With the opt-in on, offers the codes of recent messages in a field that may take one, and
     * again whenever a message arrives while the field is open. A field that asks for a code gets
     * every code of the last ten minutes; any other plain single-line field (with
     * [KeyboardConfig.smsCodesAnyField]) only fresh ones not picked yet, and only while empty
     * ([OneTimeCodes.offer]).
     */
    private fun watchCodes(info: EditorInfo?) {
        codeOffers.fieldStarted(SmsCodes.fieldKind(info, config.smsCodesAnyField), config.smsCodes)
    }

    /** Whether the field holds no text around the cursor; unknown counts as not empty. */
    private fun fieldEmpty(): Boolean {
        val ic = currentInputConnection ?: return false
        val before = ic.getTextBeforeCursor(1, 0) ?: return false
        val after = ic.getTextAfterCursor(1, 0) ?: return false
        return before.isEmpty() && after.isEmpty()
    }

    // ------------------------------------------------------------------ inline autofill

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (suggestionBar == null) return null
        return InlineAutofill.request(this, inlineChipHeightPx(), suggestionBar?.theme?.suggestionText ?: 0)
    }

    /**
     * Autofill chips from the password manager, in the bar's place until typing starts or the
     * field changes. An empty response takes them down.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val container = containerView ?: return false
        val generation = ++inlineGeneration
        val list = response.inlineSuggestions
        DecodeTrace.log { "  autofill chips n=${list.size}" }
        if (list.isEmpty()) {
            container.hideInlineStrip()
            return true
        }
        InlineAutofill.inflate(this, response, inlineChipHeightPx()) { chips ->
            if (generation == inlineGeneration) showInlineChips(chips)
        }
        return true
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun showInlineChips(chips: List<View>) {
        val container = containerView ?: return
        if (chips.isEmpty()) {
            container.hideInlineStrip()
            return
        }
        container.showInlineStrip(InlineAutofill.strip(this, chips, suggestionBar?.theme?.suggestionBg ?: 0))
    }

    private fun inlineChipHeightPx(): Int = (dpToPx(barHeightDp()) * INLINE_CHIP_FRACTION).roundToInt()

    /** Opens settings, at [screen] with [reveal] scrolled to and flashed when given. */
    private fun openSettings(screen: String? = null, reveal: String? = null) {
        cancelAutospace()
        finalizePendingWord()
        requestHideSelf(0)
        startActivity(
            Intent(this@KineticaIME, SettingsActivity::class.java).apply {
                // A service context has no activity task to attach to.
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (screen != null) putExtra(SettingsActivity.EXTRA_SCREEN, screen)
                if (reveal != null) putExtra(SettingsActivity.EXTRA_REVEAL, reveal)
            },
        )
    }

    /** A shortcut chosen from the suggestion bar's row, by its index into [barActions]. */
    private fun performBarAction(index: Int) = performShortcut(barActions.getOrNull(index))

    /** A shortcut chosen from the ?123 hold menu, by its index into [menuActions]. */
    private fun performMenuAction(index: Int) = performShortcut(menuActions.getOrNull(index))

    private fun performShortcut(action: EditorAction?) {
        if (action == null) return
        // Decided before the action runs: the toggles write a preference, and the notice
        // says what that write leaves behind.
        val notice = ActionRow.notice(action, shortcutState())
        // No buzz here: the actions that change the keyboard buzz themselves, and the editor
        // commands are silent on every other route, so paste feels the same from the row.
        performIfAction(action.output)
        notice?.let { noticeText(it) }?.let { showSpacebarNotice(it) }
    }

    private fun shortcutState(): ActionRow.KeyboardState {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        return ActionRow.KeyboardState(
            autospace = config.autospace,
            languages = config.enabledLanguages,
            language = config.language,
            layoutMode = prefs.getString(Prefs.LAYOUT_MODE, Prefs.DEFAULT_LAYOUT_MODE)
                ?: Prefs.DEFAULT_LAYOUT_MODE,
            rememberedOneHanded = prefs.getString(Prefs.LAYOUT_MODE_ONE_HANDED, null),
            nextWord = config.nextWord,
            recentWords = config.recentWords,
            numberRow = config.numberRow,
            tidySpaces = config.tidySpaces,
            typingSpeed = config.typingSpeed,
            peckMode = config.peckMode,
            incognito = config.incognito,
            floating = config.floating,
            ctrlPending = ctrlPending,
            selecting = selecting,
        )
    }

    /**
     * Shows [text] on the spacebar for [SPACEBAR_NOTICE_MS]. A second notice replaces the
     * first and restarts the clock, so two quick taps never leave a stale one behind.
     */
    internal fun showSpacebarNotice(text: String) {
        mainHandler.removeCallbacks(spacebarNoticeRunnable)
        keyboardView?.spacebarNotice = text
        mainHandler.postDelayed(spacebarNoticeRunnable, SPACEBAR_NOTICE_MS)
    }

    private fun clearSpacebarNotice() {
        mainHandler.removeCallbacks(spacebarNoticeRunnable)
        keyboardView?.spacebarNotice = null
    }

    /** A boolean setting written from the keyboard; the preference listener does the rest. */
    private fun togglePref(key: String, value: Boolean) {
        vibrateForKeyPress()
        PreferenceManager.getDefaultSharedPreferences(this).edit().putBoolean(key, value).apply()
    }

    /** Autospace on or off for good. The spacebar dot follows through applyViewConfig. */
    private fun toggleAutospace() {
        vibrateForKeyPress()
        PreferenceManager.getDefaultSharedPreferences(this)
            .edit().putBoolean(Prefs.AUTOSPACE, !config.autospace).apply()
    }

    /**
     * One-handed on or off, remembering which side.
     *
     * Toggling to a fixed mode would take a left-hander back to the right-hand default every
     * time, so the mode being left is stored and handed back. The hand is part of LayoutMode's
     * value, so remembering it takes a second preference.
     */
    private fun toggleOneHanded() {
        vibrateForKeyPress()
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val current = prefs.getString(Prefs.LAYOUT_MODE, Prefs.DEFAULT_LAYOUT_MODE)
            ?: Prefs.DEFAULT_LAYOUT_MODE
        val remembered = prefs.getString(Prefs.LAYOUT_MODE_ONE_HANDED, null)
        val next = ActionRow.oneHandedToggle(current, remembered)
        val edit = prefs.edit().putString(Prefs.LAYOUT_MODE, next.mode)
        if (next.remember != null) edit.putString(Prefs.LAYOUT_MODE_ONE_HANDED, next.remember)
        edit.apply()
    }

    /**
     * Replaces the trigger at the cursor with its stored expansion (expandify).
     *
     * The word in progress is settled first and the trigger is read from the editor, so the
     * whole span comes from one read. A target may itself be a trigger, so firing
     * again continues a chain, and a chain back to its start is a loop; neither needs code here.
     */
    private fun expandifyAtCursor() {
        cancelAutospace()
        finalizePendingWord()
        val before = ich.textBeforeCursor(MAX_TRIGGER_CHARS + 2) ?: ""
        val found = triggerAtCursor(before, MAX_TRIGGER_CHARS)
        val table = expansionTable
        val stored = table.storedFor(found.trigger, config.triggerCase)
        val targets = stored?.let { table.byTrigger[it] }
        if (found.trigger.isEmpty() || stored == null || targets.isNullOrEmpty()) {
            // Nothing is typed for a miss: an unset trigger is the commonest case while the
            // user learns the feature, and inserting something is the worse answer.
            DecodeTrace.log { "  expandify miss trigger=${found.trigger}" }
            vibrateForKeyPress()
            return
        }
        if (targets.size > 1) {
            offerExpansions(found.trigger, stored, targets)
            return
        }
        applyExpansion(found, before, targets[0], stored)
    }

    /** [target] as it would be written for [typed]: carried case on text, actions untouched. */
    private fun casedTarget(typed: String, stored: String, target: String): String =
        if (expansionEffect(target) is ExpansionEffect.Text) carryCase(typed, stored, target, config.triggerCase) else target

    /**
     * The targets of one trigger, on the bar, for a tap to choose (#19). The
     * trigger stays written until then, so a choice left unpicked costs nothing.
     */
    private fun offerExpansions(trigger: String, stored: String, targets: List<String>) {
        val shown = ExpansionRows.distinctLabels(
            targets.map { t ->
                ExpansionRows.shown(casedTarget(trigger, stored, t), EXPANSION_PICK_CHARS) { getString(ActionLabels.labelRes(it)) }
            },
        )
        expansionChoice = ExpansionChoice(trigger, stored, targets, shown)
        suggestionBar?.setSuggestions(shown.map { SuggestionBarView.Suggestion(it, 0) })
        DecodeTrace.log { "  expandify offer trigger=$trigger n=${targets.size}" }
    }

    /** A pick from [offerExpansions]: applied only while the editor still ends in the trigger. */
    private fun pickExpansion(choice: ExpansionChoice, index: Int) {
        val before = ich.textBeforeCursor(MAX_TRIGGER_CHARS + 2) ?: ""
        val found = triggerAtCursor(before, MAX_TRIGGER_CHARS)
        suggestionBar?.clearSuggestions()
        if (found.trigger != choice.trigger) {
            DecodeTrace.log { "  expandify pick refused trigger=${choice.trigger}" }
            return
        }
        applyExpansion(found, before, choice.targets[index], choice.stored)
    }

    /**
     * Replaces the trigger [found] in [before] with [target], or runs it when it is an action.
     * [stored] is the trigger [target] belongs to, which [found] may match in another case.
     */
    private fun applyExpansion(found: TriggerSpan, before: CharSequence, target: String, stored: String) {
        val text = when (val effect = expansionEffect(target)) {
            is ExpansionEffect.Refused -> {
                // Refused before anything is deleted, so the trigger is still there to fix.
                DecodeTrace.log { "  expandify refused trigger=${found.trigger} why=${effect.why}" }
                vibrateForKeyPress()
                return
            }
            is ExpansionEffect.Action -> {
                // The trigger and its space go, then the action runs where the trigger was.
                ich.deleteBeforeCursor(found.span)
                expectAfter(found.span, 0)
                DecodeTrace.log {
                    "  expandify trigger=${found.trigger} span=${found.span} action=${effect.action.name}"
                }
                abandonWord()
                forgetAutospace()
                performIfAction(effect.action.output)
                updateAutoShift()
                return
            }
            is ExpansionEffect.Combo -> {
                ich.deleteBeforeCursor(found.span)
                expectAfter(found.span, 0)
                DecodeTrace.log {
                    "  expandify trigger=${found.trigger} span=${found.span} combo=${effect.combo.encode()}"
                }
                abandonWord()
                forgetAutospace()
                sendKeyCombo(effect.combo)
                updateAutoShift()
                return
            }
            is ExpansionEffect.Text ->
                expansionForField(carryCase(found.trigger, stored, effect.text, config.triggerCase), editorState.multiline)
        }
        val tail = before.subSequence(
            before.length - found.span + found.trigger.length, before.length,
        )
        ich.replaceBeforeCursor(found.span, text + tail)
        expectAfter(found.span, text.length + tail.length)
        DecodeTrace.log {
            "  expandify trigger=${found.trigger} span=${found.span} len=${text.length}"
        }
        // The expansion is finished text, not a word in progress: nothing may autocorrect
        // it, autospace after it or learn it.
        abandonWord()
        forgetAutospace()
        updateAutoShift()
    }

    /**
     * Deletes the word in progress, or else the word just committed with what the keyboard put
     * after it, or else the letters before the cursor, and leaves the cursor in place so the
     * word can be gestured again.
     *
     * The commit case is the common one: autospace commits fast, so a wrong word is usually
     * finished by the time it is noticed. `retypeSpan` decides which, purely.
     */
    private fun retypeCurrentWord() {
        cancelAutospace()
        // The bar's button, which no key touch precedes: the offer goes first, so the retype
        // sees the cursor as it would have without one.
        if (midWordOffer != null) abandonWord()
        // The button is the user saying the last commit was wrong, the only correctness
        // signal this keyboard gets. A pair learned from that commit comes back out.
        unlearnLastPair()
        // The same guard the reload uses: with a letter after the cursor the user is parked
        // inside a word, and nothing here should guess which half they meant.
        val after = ich.textAfterCursor(1)
        val midWord = after != null && after.isNotEmpty() && after[0].isLetter()
        val run = if (midWord) {
            ""
        } else {
            trailingLetterRun(ich.textBeforeCursor(KineticaConstants.MAX_WORD_LEN + 1) ?: "")
        }
        // Same read as the recase and for the same reason: a remembered length deleted
        // into the word instead of past it.
        val committed = lastCommit.retypeWord
        val offer = if (committed == null) emptyList() else lastCommit.offerAfterRetype(committed, KineticaConstants.TOP_K)
        val offerLanguages = lastCommit.languages
        val committedSpan = if (committed == null) {
            -1
        } else {
            val before = ich.textBeforeCursor(committed.length + COMMIT_TAIL_CHARS) ?: ""
            commitSpan(before, committed, COMMIT_TAIL_CHARS)
        }
        val wordBefore = retypeWordBefore(midWord)
        val span = retypeSpan(tentativeLength, committedSpan, run, wordBefore)
        val src = retypeSource(tentativeLength, committedSpan, wordBefore)
        DecodeTrace.log {
            "  retype span=$span src=$src" + (if (midWord) " midword" else "")
        }
        // ...and the same for the word. A rejected commit that keeps its weight unit makes the
        // word the user fights stronger with each attempt: `biologa` climbed pb 1.10 -> 1.24
        // while retyped, against `biologia`, thirteen times more frequent.
        // Only the commit case, 37 of 41 retypes in that capture: the other cases have no
        // committed word, and 85% of retypes reject the word itself.
        if (src == "commit") committed?.let {
            unlearnWord(it)
            lastCommitLearned = null
            noteRetypeTakenBack(it)
        }
        // Armed only for a commit retype: the tentative and cursor cases have no committed
        // word the user can be said to have rejected.
        retypeRejected = if (config.retypeAvoidsRejected && src == "commit") {
            committed
        } else {
            null
        }
        if (span <= 0) {
            retypeTail = null
            abandonWord()
            return
        }
        // From the text before the delete, not a read after it: a WebView editor may apply the
        // delete late, and the chain would read the word still there.
        retypeTail = ich.textBeforeCursor(KEPT_BAR_TAIL_CHARS + span)?.let { retypeTailAfter(it, span, KEPT_BAR_TAIL_CHARS) }
        ich.deleteBeforeCursor(span)
        expectAfter(span, 0)
        if (src == "commit") recentWords.dropNewest()
        abandonWord()
        // The word is gone, so the space that followed it is not the keyboard's any more
        // and nothing is left for punctuation to eat or a letter to retract.
        forgetAutospace()
        updateAutoShift()
        if (src == "commit" && offer.isNotEmpty() && !editorState.privateMode) {
            showRetypeOffer(offer, offerLanguages)
        }
    }

    /**
     * The span of the word before the cursor when this retype goes on from the last one, else -1.
     * Its own switch, off: a retype with nothing in hand otherwise deletes nothing. One word with
     * the spaces after it, as a word-unit backspace step takes it.
     */
    private fun retypeWordBefore(midWord: Boolean): Int {
        if (!config.retypeChain || midWord || tentativeLength > 0) return -1
        val before = ich.textBeforeCursor(KEPT_BAR_TAIL_CHARS) ?: return -1
        if (!retypeChains(before, retypeTail)) return -1
        return DeleteSpan.words(before, 1).takeIf { it > 0 } ?: -1
    }

    /**
     * The rejected gesture's other candidates, left on the bar as a kept bar: a pick
     * inserts at the cursor once the editor is proved unchanged, and is learned into the
     * language it came from. Any gesture or tap replaces it, as a kept bar always has.
     */
    private fun showRetypeOffer(words: List<String>, languages: Map<String, String>) {
        val tail = ich.textBeforeCursor(KEPT_BAR_TAIL_CHARS)?.toString() ?: return
        keptBar = KeptBar("", tail)
        candidateLanguages = languages
        suggestionBar?.setSuggestions(words.map { barSuggestion(it) })
        updateBarWordPending()
        DecodeTrace.log { "  retype offer n=${words.size} first=${words.first()}" }
    }

    /**
     * Traces how often a commit is backspaced away and how far, to price taking a word's weight
     * back on backspace as a retype does: `left=0` is the whole word gone.
     */
    private fun traceBackspaceInto(word: String, src: String) {
        val before = ich.textBeforeCursor(word.length + COMMIT_TAIL_CHARS) ?: ""
        val left = backspaceLeft(before, word, COMMIT_TAIL_CHARS)
        backspaceTarget = if (left == null || left == 0) null else word
        if (left != null && left >= 0) DecodeTrace.log { "  backspace into commit word=$word left=$left src=$src" }
        if (left == 0) undoGrammarFix(word)
        // Deleting into the word just committed rejects it: the +1 that commit earned goes
        // back, once, so a junk decode deleted on sight is not left in the learned list.
        val learned = lastCommitLearned
        if (learned != null && learned == word.lowercase() && deleteTakesBackCommit(left, word.length)) {
            lastCommitLearned = null
            unlearnWord(word)
            if (takeBack.pairEndsWith(learned)) unlearnLastPair()
            DecodeTrace.log { "  unlearn word=$word src=$src" }
        }
    }

    /**
     * Removes an automatically inserted space when [text] is punctuation that hugs the word
     * before it. No-op for a space the user typed, and once anything else has been committed:
     * every other path through commitTracked clears the flag.
     */
    private fun eatAutospaceBefore(text: String): Boolean {
        if (!autospaceInserted || !hugsPreviousWord(text, config.noSpaceBefore)) return false
        if (ich.textBeforeCursor(1)?.toString() != " ") return false
        ich.deleteBeforeCursor(1)
        expectAfter(1, 0)
        autospaceInserted = false
        autospaceFromTaps = false
        DecodeTrace.log { "  autospace eat punct=$text" }
        return true
    }

    /**
     * Moves the word's space to after the mark just written, when [ended] says the word had
     * earned one: its autospace was eaten, or a swipe's was still on the timer. Owed, not
     * written, so a space the user types settles it and a mark at the end of the text gains
     * nothing; the next word that starts here pays it (`easier.This` in batch 13).
     */
    private fun oweSpaceAfterPunct(text: String, ended: Boolean) {
        if (!ended || !owesSpaceAfter(text, ich.textBeforeCursor(text.length + 2) ?: "")) return
        spaceOwedAt = cursorExpected()
        spaceOwedFromTaps = false
        DecodeTrace.log { "  autospace owed after punct=$text at=$spaceOwedAt" }
    }

    /**
     * Removes an automatic space that followed a tapped word, and reopens that word.
     *
     * The edit [eatAutospaceBefore] makes for punctuation, then [reloadWordUnderCursor]
     * re-seeds the word from the editor, as after a deleted space. So `car`, pause, space,
     * `pet` reaches the composer as one word, as tap anchors like the taps that wrote it.
     */
    private fun retractAutospace(beforeTime: Long) {
        if (ich.textBeforeCursor(1)?.toString() != " ") return
        ich.deleteBeforeCursor(1)
        expectAfter(1, 0)
        autospaceInserted = false
        autospaceFromTaps = false
        DecodeTrace.log { "  autospace retract" }
        val pronoun = pronounCapital
        reloadWordUnderCursor(beforeTime, byHand = false)
        // `i`, a pause, then `s`: the pronoun rule wrote `I`, and the word going on is `is`, not
        // `Is` (20 of 59 retractions in five captures left a capital mid-sentence this way).
        // A word that ends as `i` again gets its capital back at the commit.
        if (pronoun && reloadedWord == "I") {
            replaceTentative("i")
            reloadedWord = "i"
            wordShift = ShiftState.State.NONE
            DecodeTrace.log { "  autospace retract pronoun lowered" }
        }
        // The space is gone, not the question: the word and what follows are weighed against one
        // word as typing goes on, and the better reading is applied when the word ends.
        if (reloadedWord != null) composer?.markRejoin()
    }

    /**
     * Forgets the automatic space this keyboard put before the cursor, because a backspace
     * or a slide has just deleted it.
     *
     * Only the two flags that describe that space. Nothing records what the user meant by
     * deleting it: such a flag outlives its word and silences correct spaces on later ones.
     */
    private fun forgetAutospace() {
        autospaceInserted = false
        autospaceFromTaps = false
    }

    /**
     * Writes the space [autospaceRunnable] held mid-paragraph, now that a new word starts where
     * it was owed. Flagged like a fired autospace, so punctuation eats it and a letter that
     * continues a tapped word retracts it.
     */
    private fun payOwedSpace() {
        val at = spaceOwedAt
        if (at < 0) return
        spaceOwedAt = -1
        if (!paysOwedSpace(at, cursorExpected(), ich.textBeforeCursor(1))) return
        commitTracked(" ")
        autospaceInserted = true
        autospaceFromTaps = spaceOwedFromTaps
        DecodeTrace.log { "  autospace paid at=$at" }
    }

    private fun finalizeThenCommitText(text: String) {
        val ending = swipeAutospacePending() || markOwesSpace()
        val ate = eatAutospaceBefore(text)
        finalizePendingWord()
        commitTracked(text)
        oweSpaceAfterPunct(text, ate || ending)
    }

    /**
     * A mark right where a space is owed after another (`...`, `?!`): the run passes it on.
     * Only a mark: a word starting there pays it first.
     */
    private fun markOwesSpace(): Boolean = spaceOwedAt >= 0 && spaceOwedAt == cursorExpected()

    /** A swiped word whose autospace timer has not fired yet: punctuation will end it. */
    private fun swipeAutospacePending(): Boolean =
        autospacePending && composer?.let { it.hasPendingWord && it.hasSwipeToken() } == true

    /**
     * An accented letter chosen from a long-press popup extends the word being written
     * instead of ending it. Returns false when [text] is not one, so the caller falls back
     * to commit-then-insert.
     *
     * Long presses never reach onTokenFinalized (the hold timer cancels the engine pointer),
     * so this is the only way in. A digit, symbol or emoji ends a word; an accent is a letter
     * of it, so tap-typing "matadór" must not commit "matad" at the accent. The apostrophe
     * key still breaks the word, since "nell'immagine" is no dictionary word.
     *
     * The token carries the folded base key the trie is keyed on, while the editor and
     * [tentativeWord] carry the accented glyph, as reloadWordUnderCursor does: the decode
     * keeps composing and the user's accent stays on screen.
     */
    private fun composeAccentedLetter(text: String): Boolean {
        if (literalOnly || editorState.privateMode) return false
        val comp = composer ?: return false
        val g = currentGeometry ?: return false
        // One code for `ó`, two for `ß` (s s) and `œ` (o e): the letter stays in the word as the
        // taps its fold spells (upstream Kinetica 3.0).
        val codes = AccentFolder.accentedLetterCodes(text, boardAlphabet) ?: return false
        if (codes.any { !g.hasKey(it) }) return false
        if (comp.tokenCount + codes.size > KineticaConstants.MAX_WORD_LEN) return false
        clearCorrection()
        rememberWordBeforeGesture()
        if (tentativeLength == 0) wordShift = shift.state
        // The popup already applied the layout's case to its cells, so the glyph goes in
        // as chosen, not through shift.apply again.
        commitTracked(text)
        tentativeLength += text.length
        tentativeWord += text
        val now = SystemClock.uptimeMillis()
        for ((i, code) in codes.withIndex()) {
            comp.onToken(
                TapToken(
                    StreamId.LEFT, code, g.centerX(code), g.centerY(code),
                    longPress = false, tStart = now + i, tEnd = now + i + 1,
                ),
            )
        }
        return true
    }

    // Reversible backspace slide: [stagedDeletion] is the span that would be deleted,
    // previewed struck-through above the backspace key. Nothing is deleted until the finger
    // lifts with a non-empty stage; sliding back retracts unit by unit down to a no-op. A
    // unit is a word, or a character when the char-slide preference is on.
    private var stagedDeletion = ""
    private var stagedDeletionLength = 0
    // The last commit when it was two words read as one (`to` tapped and `feel` swiped, shown
    // as `toddle`): where it ends and how many of its letters came before the join. A backspace
    // slide from right after it stops at the join first. Checked against the text when used.
    private var joinedCommit: JoinedCommit? = null
    // The characters the slide's first unit takes when it stops at that join, or 0.
    private var stageJoinCut = 0
    // Cursor offset the staged span is measured back from, captured once when staging
    // starts. selStart/selEnd follow every selection made below, so re-reading them
    // mid-slide would walk this backwards a span at a time. -1 means nothing is staged.
    private var stageAnchor = -1
    // The rest of the snapshot taken when staging starts: the text before the
    // anchor, and any selection the user already had (its length and its text).
    private var stageBefore = ""
    private var stageSelected = 0
    private var stageSelectedText = ""


    private fun stageDeletion(units: Int, granularity: DeleteSpan.Granularity) {
        val chars = granularity == DeleteSpan.Granularity.CHARS
        if (units <= 0) {
            if (stagedDeletionLength > 0) clearStagedDeletion(restoreCursor = true)
            return
        }
        cancelAutospace()
        // One tick per unit: BackspaceController reports only a changed count, so this fires
        // on each threshold crossing and never while the finger sits still. Retractions tick
        // too, or a slide deletes less than intended unnoticed. Honours the vibration setting.
        vibrateForKeyPress()
        if (composer?.hasPendingWord == true || tentativeLength > 0) abandonWord()

        // Snapshot the editor once, when staging starts. From the first highlight on, the
        // live selection is one this method made, and reading it as the user's would grow the
        // span by a unit per crossing, retractions included.
        if (stagedDeletionLength == 0) {
            // Read from the editor, not the cache: the highlight below is placed by it, and
            // the cache can lag the editor (upstream 2.2.0 fix).
            val live = ich.liveSelection()
            stageAnchor = live?.second ?: -1
            // A selection the user had when the slide began is the first staged unit
            // (DeleteSpan.staged); its text is captured for the chip while still readable.
            stageSelected = live?.let { it.second - it.first } ?: selectionLength()
            stageBefore = ich.textBeforeCursor(STAGE_FETCH_CHARS)?.toString() ?: ""
            stageSelectedText = if (stageSelected > 0) {
                ich.selectedText()?.toString()?.takeIf { it.length == stageSelected }
                    ?: UNREADABLE_CHAR.repeat(stageSelected)
            } else {
                ""
            }
        }
        val before = stageBefore
        if (stagedDeletionLength == 0) {
            stageJoinCut = if (chars || stageSelected > 0) 0 else joinedCommit?.cutBefore(before, if (stageAnchor >= 0) stageAnchor else selEnd) ?: 0
        }
        val span = if (stageJoinCut > 0 && !chars && stageSelected == 0) {
            DeleteSpan.wordsFromJoin(before, units, stageJoinCut)
        } else {
            DeleteSpan.staged(stageSelected, before, units, granularity)
        }
        stagedDeletionLength = span
        val tail = (span - stageSelected).coerceIn(0, before.length)
        stagedDeletion =
            before.substring(before.length - tail) + stageSelectedText
        // Highlight what would go in the text itself. The chip stays, because the text may
        // have scrolled out of view or be a password field. Presentation only: the span
        // deleted on lift is the same either way.
        if (stageAnchor >= span) {
            ich.setSelection(stageAnchor - span, stageAnchor)
            expectAt(stageAnchor - span, stageAnchor)
        }
        keyboardView?.setDeletePreview(
            when {
                span <= 0 -> null
                // Never echo password characters into the preview chip.
                editorState.privateMode -> "\u2022".repeat(span.coerceAtMost(24))
                else -> stagedDeletion
            },
        )
    }

    /** Drops the staged span, optionally putting the cursor back where it was. */
    private fun clearStagedDeletion(restoreCursor: Boolean) {
        if (restoreCursor && stageAnchor >= 0) {
            ich.setSelection(stageAnchor, stageAnchor)
            expectAt(stageAnchor)
        }
        stagedDeletion = ""
        stagedDeletionLength = 0
        stageJoinCut = 0
        stageAnchor = -1
        stageSelected = 0
        stageBefore = ""
        stageSelectedText = ""
        keyboardView?.setDeletePreview(null)
    }

    private fun commitStagedDeletion() {
        val span = stagedDeletionLength
        val anchor = stageAnchor
        val staged = stagedDeletion
        val selectedPart = stageSelected
        val placeholder = selectedPart > 0 && stageSelectedText.startsWith(UNREADABLE_CHAR)
        val atJoin = stageJoinCut > 0 && span == stageJoinCut
        // No cursor restore here: the span is about to go, and collapsing the selection
        // first would make the delete flicker.
        clearStagedDeletion(restoreCursor = false)
        if (span <= 0) return
        // The span is highlighted by now, so delete back from the anchor, or relative to the
        // cursor when no anchor was captured.
        // Whether the span holds the keyboard's own space is decided before the delete, as
        // onBackspace does: afterwards the evidence is gone.
        val deletedAutospace = autospaceInserted && staged.endsWith(" ")
        val eating = lastCommit.retypeWord ?: backspaceTarget
        if (anchor >= span) {
            // The span is highlighted by now. What goes is the editor's live selection, and
            // only when it is still the staged text: a selection moved meanwhile is left alone.
            val live = ich.selectedText()?.toString()
            if (!stagedStillSelected(live, staged, if (placeholder) selectedPart else 0)) {
                // Nothing is deleted, so the highlight this slide put up must not outlive it:
                // some editors (OnePlus Notes) report another selection while still showing it
                // (upstream Kinetica 3.2).
                ich.setSelection(anchor, anchor)
                expectAt(anchor)
                DecodeTrace.log { "  backspace stage stale span=$span live=${live?.length} collapsed=$anchor" }
                return
            }
            ich.deleteLiveSelection()
            selectionLedger.expectAny(SystemClock.uptimeMillis())
        } else {
            ich.deleteBeforeCursor(span)
            expectAfter(span, 0)
        }
        if (eating != null) traceBackspaceInto(eating, "slide")
        abandonWord()
        if (atJoin) {
            // Back to the word before the join, and the space a word gets, so the next word
            // is typed as one of its own: `to ` and then `feel` again.
            joinedCommit = null
            DecodeTrace.log { "  backspace slide stopped at join cut=$span" }
            commitTracked(" ")
            autospaceInserted = true
        } else if (deletedAutospace) {
            forgetAutospace()
            DecodeTrace.log { "  autospace refuse src=slide" }
        }
        updateAutoShift()
    }

    /**
     * Moves the cursor one word in [direction], returning false when the editor's text does
     * not allow it; the caller then falls back to the arrow key.
     *
     * Uses the backspace slide's walk (`DeleteSpan.words` and its forward mirror), so "one
     * word" means the same on both gestures: punctuation and whitespace go with the word, and
     * `word,` is one step. The read is bounded, so a word longer than the window falls back
     * instead of jumping somewhere wrong. A selection collapses to the edge the movement heads for.
     */
    private fun moveCursorByWord(direction: Int): Boolean {
        if (direction > 0) {
            val after = ich.textAfterCursor(CURSOR_WORD_WINDOW) ?: return false
            if (after.isEmpty()) return false
            val n = DeleteSpan.wordsForward(after, 1)
            if (n <= 0) return false
            // From the live cursor: the cached offsets lag a tap in the text.
            val to = (ich.liveSelection() ?: return false).second + n
            ich.setSelection(to, to)
        } else {
            val before = ich.textBeforeCursor(CURSOR_WORD_WINDOW) ?: return false
            if (before.isEmpty()) return false
            val n = DeleteSpan.words(before, 1)
            if (n <= 0) return false
            val to = ((ich.liveSelection() ?: return false).first - n).coerceAtLeast(0)
            ich.setSelection(to, to)
        }
        return true
    }

    private val swipeTicks = SwipeTicks()

    /** A swipe crossed into a new key at [now]: one short tick, unless inside the gap or off (upstream 4.0). */
    private fun tickForSwipeKey(now: Long) {
        if (!config.swipeTicks) return
        swipeTicks.gapMs = config.swipeTickGapMs
        if (!swipeTicks.fires(now)) return
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val amplitude = if (v.hasAmplitudeControl()) SwipeTicks.amplitude(config.swipeTickStrength) else VibrationEffect.DEFAULT_AMPLITUDE
        v.vibrate(VibrationEffect.createOneShot(SwipeTicks.TICK_MS, amplitude))
    }

    private fun vibrateForKeyPress() {
        if (config.keySound) clickForKeyPress()
        if (!config.vibration) return
        val amplitude = when (config.vibrationIntensity) {
            1 -> 60
            3 -> 255
            else -> 140
        }
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val effect = if (v.hasAmplitudeControl()) {
            VibrationEffect.createOneShot(12, amplitude)
        } else {
            VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE)
        }
        v.vibrate(effect)
    }

    /**
     * The system key click. At the phone's own touch-sound volume (-1), and silent when the
     * ringer is on vibrate or silent, as the stock keyboards are.
     */
    private fun clickForKeyPress() {
        val am = audioManager ?: getSystemService(AudioManager::class.java)?.also { audioManager = it } ?: return
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        am.playSoundEffect(AudioManager.FX_KEY_CLICK, -1f)
    }

    private fun onSpace() {
        if (consumeCtrl("space")) return
        // A raw field gets the space key, nothing read back: tidy spaces and the full stop need
        // the text before the cursor, which such a field may not give.
        if (editorState.raw) {
            commitTracked(" ")
            updateAutoShift()
            return
        }
        fixDigitSlip()
        // Read before anything below clears it: the space before the cursor is the keyboard's.
        val keyboardSpace = autospaceInserted
        if (config.tidySpaces && composer?.hasPendingWord != true) {
            when (tidySpaceTap(ich.textBeforeCursor(2) ?: "", config.doubleSpacePeriod, keyboardSpace)) {
                SpaceTap.SENTENCE_END -> {
                    onDoubleSpace()
                    return
                }
                SpaceTap.SWALLOW -> {
                    // Never two spaces in a row: the one there already is the space.
                    // A pending word that finishes now still gets its own.
                    cancelAutospace()
                    if (finalizePendingWord() && ich.textBeforeCursor(1)?.lastOrNull() != ' ') {
                        commitTracked(" ")
                    } else {
                        // The tap confirms the keyboard's space: from here it is the user's, so
                        // punctuation leaves it and the next tap ends the sentence.
                        if (keyboardSpace) forgetAutospace()
                        DecodeTrace.log { "  space swallowed adopted=$keyboardSpace" }
                    }
                    updateAutoShift()
                    refreshPredictions()
                    return
                }
                SpaceTap.WRITE -> Unit
            }
        }
        cancelAutospace()
        finalizePendingWord()
        commitTracked(" ")
        updateAutoShift()
        refreshPredictions()
    }

    /**
     * Second spacebar tap of a double: the space it wrote becomes a sentence end.
     *
     * [doubleSpaceEndsSentence] refuses more than it accepts: at the start of a field, after a
     * run of spaces and after punctuation there is no word for a period to close, and `e.g.. `
     * is worse than nothing. A refusal falls through to an ordinary space. The trailing space
     * is the keyboard's own, like an autospace, so punctuation can still take it back.
     */
    private fun onDoubleSpace() {
        if (editorState.raw) {
            onSpace()
            return
        }
        val before = ich.textBeforeCursor(2) ?: ""
        // A full stop takes two spaces the user tapped: the keyboard's own space is not the first.
        if (autospaceInserted || !doubleSpaceEndsSentence(before)) {
            onSpace()
            return
        }
        cancelAutospace()
        ich.deleteBeforeCursor(1)
        expectAfter(1, 0)
        commitTracked(". ")
        autospaceInserted = true
        updateAutoShift()
    }

    /**
     * Spacebar tapped in its spaceless zone: end the word, write no space.
     *
     * [onSpace] without its space, except that an autospace already on screen comes back off,
     * before the commit clears the flags it reads. The word is committed, not abandoned, so
     * the next word's autospace is decided by joinedTokenIsWord: `key` + `board` spaces after
     * `keyboard` because that is a word, and an invented compound does not.
     */
    private fun onSpacelessSpace() {
        // No word is in hand in a raw field and no space of the keyboard's to take back.
        if (editorState.raw) return
        cancelAutospace()
        eatSpacelessAutospace()
        finalizePendingWord()
        updateAutoShift()
    }

    /**
     * The [eatAutospaceBefore] edit with no punctuation to judge, for the spaceless zone.
     *
     * Separate because the reasons differ: punctuation eats a space it would look wrong
     * beside, and this eats one the user has just asked not to have.
     */
    private fun eatSpacelessAutospace() {
        if (!autospaceInserted) return
        if (ich.textBeforeCursor(1)?.toString() != " ") return
        ich.deleteBeforeCursor(1)
        expectAfter(1, 0)
        autospaceInserted = false
        autospaceFromTaps = false
        DecodeTrace.log { "  autospace eat spaceless" }
    }

    /** Shift's popup cell, by its place in [LayoutMutations.SHIFT_CASE_CELLS]. */
    private fun recaseWordInHand(cell: String) {
        val idx = LayoutMutations.SHIFT_CASE_CELLS.indexOf(cell)
        recaseWordInHand(WordCase.entries.getOrNull(idx) ?: return)
    }

    /**
     * Re-cases the word in hand, or the one just finished, from shift's popup or a shortcut.
     *
     * The span is [retypeSpan]'s: the word being written, else the last commit with what the
     * editor holds after it ([commitSpan]), else the letters under the cursor. The last case
     * is common here, since a re-case comes after the word is settled and the stale-buffer
     * timeout has cleared the other two.
     *
     * - No learning: [learnWord] lowercases, and a cosmetic edit must not earn a weight unit.
     * - No re-commit, which would clear the candidates and the correction strip.
     * - No abandon, so a re-cased word in progress stays writable.
     */
    private fun recaseWordInHand(want: WordCase) {
        if (selectionLength() != 0 && recaseSelection(want)) return
        if (tentativeLength == 0 && recaseAroundCursor(want)) return
        // The guard the retype and the reload share. Inside a word was answered above; a
        // letter after the cursor here starts the next word.
        val after = ich.textAfterCursor(1)
        if (after != null && after.isNotEmpty() && after[0].isLetter()) return

        // The last commit's span is read from the editor, not a remembered length: a stale
        // length ate the word it meant to re-case.
        val committed = lastCommit.retypeWord
        val before = if (committed == null) {
            ""
        } else {
            ich.textBeforeCursor(committed.length + COMMIT_TAIL_CHARS) ?: ""
        }
        val span = if (committed == null) -1 else commitSpan(before, committed, COMMIT_TAIL_CHARS)
        DecodeTrace.log {
            "  recase to=$want src=${retypeSource(tentativeLength, span)} span=$span"
        }
        when {
            tentativeLength > 0 -> {
                val recased = want.applyTo(tentativeWord)
                if (recased == tentativeWord) return
                replaceTentative(recased)
                // Written as well as the text, or the next decode's displayWord re-applies
                // the old wordShift over the top and the re-case silently undoes itself.
                wordShift = when (want) {
                    WordCase.LOWER -> ShiftState.State.NONE
                    WordCase.TITLE -> ShiftState.State.SHIFT
                    WordCase.UPPER -> ShiftState.State.CAPS_LOCK
                }
            }
            committed != null && span >= 0 -> {
                val recased = want.applyTo(committed)
                if (recased == committed) return
                // onCorrectionPicked's edit and none of its tail: whatever the editor holds
                // after the word goes back untouched, so an automatic space or a
                // punctuation mark is neither eaten nor re-cased.
                val tailAt = before.length - span + committed.length
                val tail = before.subSequence(tailAt, before.length)
                ich.replaceBeforeCursor(span, recased + tail)
                expectAfter(span, recased.length + tail.length, rewritesWord = true)
                lastCommit.onReplaced(recased)
                // Set after the edit, whose own selection report must not clear it.
                recaseUndo = AutoFixUndo(before.subSequence(before.length - span, before.length).toString(), recased.toString() + tail, cursorExpected(), null)
            }
            else -> {
                val run = trailingLetterRun(
                    ich.textBeforeCursor(KineticaConstants.MAX_WORD_LEN + 1) ?: "",
                )
                if (run.isEmpty()) return
                val recased = want.applyTo(run)
                if (recased == run) return
                ich.replaceBeforeCursor(run.length, recased)
                expectAfter(run.length, recased.length, rewritesWord = true)
                recaseUndo = AutoFixUndo(run.toString(), recased.toString(), cursorExpected(), null)
            }
        }
        updateAutoShift()
    }

    /**
     * Re-cases the selected text and leaves it selected. True when a selection was there
     * to act on, changed or not.
     */
    /**
     * A shift tap under its switch (upstream Kinetica 3.2): the selection, or the word the cursor
     * is parked inside, to its next case ([WordCase.nextOnTap]). True when it acted, so the tap
     * sets no shift. Anywhere else, the word in hand included, the tap is shift's as before.
     */
    private fun recaseOnShiftTap(): Boolean {
        if (selectionLength() != 0) {
            val text = ich.selectedText()?.toString()
            if (!text.isNullOrEmpty()) return recaseSelection(WordCase.nextOnTap(text))
        }
        if (tentativeLength != 0) return false
        val read = KineticaConstants.MAX_WORD_LEN + 1
        val before = ich.textBeforeCursor(read) ?: return false
        val after = ich.textAfterCursor(read) ?: return false
        if (!cursorInsideWord(before, after)) return false
        val word = wordAroundCursor(before, after, KineticaConstants.MAX_WORD_LEN) ?: return false
        return recaseAroundCursor(WordCase.nextOnTap(word.head + word.tail))
    }

    private fun recaseSelection(want: WordCase): Boolean {
        val text = ich.selectedText()?.toString() ?: return false
        if (text.isEmpty()) return false
        if (text.length > SELECTION_RECASE_MAX_CHARS) {
            DecodeTrace.log { "  recase selection refused len=${text.length}" }
            return true
        }
        val recased = want.applyToText(text)
        DecodeTrace.log { "  recase selection to=$want len=${text.length}" }
        if (recased == text) return true
        val at = ich.liveSelection()?.first ?: minOf(selStart, selEnd)
        ich.replaceSelection(at, recased)
        expectAt(at, at + recased.length)
        return true
    }

    /**
     * Re-cases the whole word the cursor is parked inside and leaves the cursor where it was.
     * True when the cursor was inside a word, changed or not, so the caller never
     * falls through and re-cases the half before the cursor.
     */
    private fun recaseAroundCursor(want: WordCase): Boolean {
        val read = KineticaConstants.MAX_WORD_LEN + 1
        val before = ich.textBeforeCursor(read) ?: return false
        val after = ich.textAfterCursor(read) ?: return false
        if (!cursorInsideWord(before, after)) return false
        // A selection is a range the user chose; re-casing that is its own request.
        if (selectionLength() > 0) return true
        val word = wordAroundCursor(before, after, KineticaConstants.MAX_WORD_LEN)
        DecodeTrace.log {
            val span = word?.let { "${it.head.length}+${it.tail.length}" } ?: "refused"
            "  recase to=$want src=inside span=$span"
        }
        if (word == null) return true
        val (head, tail) = want.applyAround(word.head, word.tail)
        if (head == word.head && tail == word.tail) return true
        ich.replaceAroundCursor(word.head.length, word.tail.length, head, tail)
        expectAfter(word.head.length, head.length, rewritesWord = true)
        updateAutoShift()
        return true
    }

    /**
     * A tap on the main-page apostrophe key while a word is being swiped marks that word
     * as wanting its apostrophe spelling ("we're") instead of ending it, which is how
     * Nintype reads it: one thumb swipes, the other taps ' mid-word. True when the tap was
     * taken that way.
     *
     * Only for a word with a swipe in it, or while a thumb is down on the letters. A word
     * typed by taps already sits in the editor letter by letter, so the apostrophe goes in
     * as text where it was tapped, exactly as before.
     */
    private fun markApostrophe(key: Key): Boolean {
        if (key.id != LayoutMutations.APOSTROPHE_KEY_ID || literalOnly) return false
        val comp = composer ?: return false
        if (!comp.hasSwipeToken() && !engine.hasActivePointers()) return false
        cancelAutospace()
        comp.markApostrophe()
        DecodeTrace.log { "  apostrophe mark" }
        return true
    }

    /**
     * A tap on the apostrophe key after a pecked word joins that word when a contraction can
     * follow ([ApostropheJoin], #164, after upstream Kinetica 3.0.2): `I` `'` `d` stays one word,
     * `I'd`, so learning, autocorrect and reopening see it whole. The apostrophe goes on screen
     * where it was tapped and the word stays in hand, marked ([WordComposer.markApostrophe]), so
     * the decode offers the apostrophe spellings (`i'd`, not `id`). A tapped word whose automatic
     * space already went in is reopened first, as a letter would reopen it. True when the tap
     * was taken that way; anywhere else the apostrophe ends the word as punctuation.
     */
    private fun joinApostrophe(key: Key): Boolean {
        if (key.id != LayoutMutations.APOSTROPHE_KEY_ID || literalOnly || editorState.privateMode) return false
        val comp = composer ?: return false
        if (comp.hasSwipeToken() || comp.apostropheMarked || engine.hasActivePointers()) return false
        if (tentativeLength == 0 && !comp.hasPendingWord) {
            // `I`, its automatic space, then the apostrophe: the space goes and the word comes back.
            if (!autospaceFromTaps || !autospaceInserted) return false
            if (SystemClock.uptimeMillis() - autospaceAt > config.autospaceRetractMs) return false
            val base = wordBeforeAutospace(ich.textBeforeCursor(KineticaConstants.MAX_WORD_LEN + 2) ?: "")
            if (!apostropheJoins(base)) return false
            retractAutospace(SystemClock.uptimeMillis())
        }
        if (tentativeLength == 0 || !comp.hasPendingWord || !apostropheJoins(tentativeWord)) return false
        cancelAutospace()
        clearCorrection()
        commitTracked("'")
        tentativeLength += 1
        tentativeWord += "'"
        comp.markApostrophe()
        DecodeTrace.log { "  apostrophe join word=$tentativeWord" }
        return true
    }

    private fun apostropheJoins(word: String): Boolean =
        ApostropheJoin.joins(word, config.language) { prefix ->
            predictor?.isLivePrefix(prefix) == true || secondaryPredictor?.isLivePrefix(prefix) == true
        }

    private fun onPunctuation(text: String) {
        // A comma or period key set to the picker: its output is the picker's own cell, one
        // character, so it goes before Ctrl could take it.
        if (text == LayoutMutations.EMOJI_ALTERNATE) {
            DecodeTrace.log { "  emoji picker src=key" }
            openEmojiPicker()
            return
        }
        if (text.length == 1 && consumeCtrl(text.lowercase())) return
        // Read before cancelAutospace and commitTracked clear them.
        val ending = swipeAutospacePending() || markOwesSpace()
        cancelAutospace()
        // Reserved action outputs never reach the editor as text.
        if (performIfAction(text)) return
        // "Hi" + autospace + "!" should read "Hi!", not "Hi !".
        val ate = eatAutospaceBefore(text)
        if (text.none { it.isLetterOrDigit() }) fixDigitSlip()
        finalizePendingWord()
        commitTracked(text)
        // ... and "Hi!" + a swipe should read "Hi! There", not "Hi!There".
        oweSpaceAfterPunct(text, ate || ending)
        updateAutoShift()
    }

    /**
     * What one backspace tap takes from [before]: a run of spaces down to one with tidy spaces on,
     * otherwise the last whole character, an emoji never cut in half (upstream 3.0.2). At least 1,
     * so an editor that reports no text still gets its delete.
     */
    private fun tapSpan(before: CharSequence): Int {
        if (config.tidySpaces) backspaceSpan(before).let { if (it > 1) return it }
        return DeleteSpan.grapheme(before).coerceAtLeast(1)
    }

    /**
     * [tap] is a lone press of the backspace key itself, the one press whole-word backspace
     * acts on; hold-repeat and the other routes here (emoji panel, shortcuts) delete letters.
     */
    private fun onBackspace(tap: Boolean = false) {
        // Any delete in the calibration field starts its word again.
        if (editorState.calibrationWord != null) tapCalibrator.runReset()
        if (consumeCtrl("backspace")) return
        // A raw field: one delete key per press, as AOSP's keyboard sends there. Nothing is read
        // back, no word is in hand, and the selection is the app's to delete.
        if (editorState.raw) {
            ich.sendKey(RawKeys.DELETE_KEY, 0)
            DecodeTrace.log { "  backspace raw" }
            return
        }
        val armedStart = wholeWordArmStart
        wholeWordArmStart = -1
        cancelAutospace()
        if (undoRecase()) return
        // In a one-line field (a name, a form entry), a backspace right after the space behind a
        // finished word takes that space and nothing else: no split, no undo, no other reading.
        val spaceOnly = backspaceTakesOnlySpace(
            multiline = editorState.multiline,
            tentativeLength = tentativeLength,
            selected = selectionLength(),
            before = ich.textBeforeCursor(2),
        )
        if (spaceOnly) {
            autoFixUndo = null
            autocorrectUndo = null
            joinedCommit = null
            DecodeTrace.log { "  backspace space only (one-line field)" }
        }
        if (undoAutoFix()) return
        if (undoAutocorrect()) return
        // Before the gesture undo, and whatever its setting: a guess goes whole, not by its last stroke.
        if (removesGuess(literalGuess, selectionLength())) {
            dropGuess("backspace")
            return
        }
        if (undoesGesture(tap, config.backspaceUndo, tentativeLength, selectionLength(), gestureUndo.size) &&
            undoLastGesture()
        ) {
            return
        }
        if (splitJoinedCommit()) return
        if (tap && !spaceOnly && config.backspaceWholeWord && deleteSwipedWord(armedStart)) return
        val eating = lastCommit.retypeWord ?: backspaceTarget
        // Whether this delete is aimed at the keyboard's own space, decided before the
        // deletion because afterwards the evidence is gone. Deleting the space itself makes
        // the flags describing it stale; deleting a letter says nothing about it.
        val deletedAutospace = autospaceInserted && ich.textBeforeCursor(1)?.toString() == " "
        // Selected text is what backspace deletes, and only the whole of it: the
        // standard editing contract, and the one case where deleting a single
        // character would destroy text the user did not point at.
        val selected = selectionLength()
        val before = if (selected == 0) ich.textBeforeCursor(TAP_READ_CHARS) ?: "" else ""
        val span = if (selected == 0) tapSpan(before) else 1
        if (selected > 0) {
            // The editor's live selection, never the cached offsets: a cache behind the editor
            // put this delete somewhere else in the text. An editor that cannot report its
            // selection gets the key instead, which deletes what it holds selected itself.
            val live = ich.deleteLiveSelection()
            if (live == 0) ich.sendKey(KeyEvent.KEYCODE_DEL, 0)
            DecodeTrace.log { "  selection delete cached=$selected live=$live" }
            selectionLedger.expectAny(SystemClock.uptimeMillis())
        } else {
            ich.deleteBeforeCursor(span)
            expectAfter(span, 0)
        }
        if (span > 1) {
            val deleted = before.takeLast(span)
            DecodeTrace.log {
                if (deleted.isBlank()) "  backspace collapsed spaces=${span + 1}" else "  backspace whole char=$span"
            }
        }
        if (eating != null) traceBackspaceInto(eating, "key")
        // Editing inside a decoded word invalidates gesture tracking; the
        // remaining text becomes plain committed text, then reloads as exact
        // anchors so continued typing corrects the word instead of starting a
        // disconnected fragment.
        abandonWord()
        if (deletedAutospace && selected == 0) {
            forgetAutospace()
            DecodeTrace.log { "  autospace refuse src=backspace" }
        }
        reloadWordUnderCursor()
        // The shift was decided for the text before this delete: a period taken back takes its
        // capital with it, or `great. ` minus two taps gives `greatEst` (upstream Kinetica 3.1).
        // Own edits skip onUpdateSelection's re-read, so it is asked here.
        updateAutoShift()
    }

    /**
     * Whole-word backspace: one tap takes the swiped word in hand, or the swiped word just
     * committed with the spaces after it, as Gboard does. It is the retype, so the word's +1
     * comes back out and the bar offers the gesture's other readings, which is what a delete
     * aimed at a misdecode wants next. False leaves the press to delete a letter: a tapped
     * word, punctuation typed after the word, or a cursor moved away from it.
     */
    private fun deleteSwipedWord(armedStart: Int): Boolean {
        if (selectionLength() != 0) return false
        val after = ich.textAfterCursor(1)
        if (after != null && after.isNotEmpty() && after[0].isLetter()) return false
        val src = if (tentativeLength > 0) {
            if (composer?.hasSwipeToken() != true) return false
            "tentative"
        } else {
            val committed = lastCommit.retypeWord ?: return false
            val before = ich.textBeforeCursor(committed.length + COMMIT_TAIL_CHARS) ?: return false
            if (wholeWordBackspaceSpan(before, committed, cursorExpected(), armedStart, COMMIT_TAIL_CHARS) < 0) return false
            "commit"
        }
        DecodeTrace.log { "  backspace whole word src=$src" }
        retypeCurrentWord()
        return true
    }

    /**
     * If the cursor now sits at the end of a word (letters immediately before
     * it, none after, no trailing delimiter), reload that word into the
     * composer as synthetic tap anchors at the key centers. Letters are
     * accent-folded onto their base keys, so an Italian "perch" continues to
     * "perché"; apostrophes are skipped (the trie search re-inserts
     * dictionary apostrophes for free).
     */
    private fun reloadWordUnderCursor(beforeTime: Long = SystemClock.uptimeMillis(), byHand: Boolean = true) {
        if (editorState.privateMode) return
        // Peck mode has no prediction to re-seed; reloading would resurrect
        // the suggestion pipeline through the backspace path.
        if (literalOnly) return
        val comp = composer ?: return
        val g = currentGeometry ?: return
        val after = ich.textAfterCursor(1)
        if (after != null && after.isNotEmpty() && after[0].isLetter()) return
        val before = ich.textBeforeCursor(KineticaConstants.MAX_WORD_LEN + 1) ?: return
        val fragment = trailingLetterRun(before)
        if (fragment.isEmpty() || fragment.length > KineticaConstants.MAX_WORD_LEN) return
        val taps = tapAnchors(fragment, g, beforeTime) ?: return
        wordShift = shiftOf(fragment)
        tentativeLength = fragment.length
        tentativeWord = fragment
        reloadedWord = fragment
        gestureUndo.clear()
        reloadedByHand = byHand
        // The word this keyboard committed here, if it is still that word: its bar comes back.
        reloadHistory = commitHistory.at(cursorExpected() - fragment.length, fragment)
        if (reloadHistory != null) DecodeTrace.log { "  reload word=$fragment from=history" }
        // Whatever the timer was armed for, it is not what the composer holds now.
        cancelAutospace()
        // The last commit taken up again is not the previous word of its own decode.
        val context = comp.contextSnapshot()
        if (reopensLastCommit(context, fragment, wordBefore(before, fragment)) && comp.reopenLastCommit(context.last())) {
            DecodeTrace.log { "  reopen commit word=${context.last()} left=${fragment.length}" }
        }
        comp.seed(taps)
        // After seed, not before: the decode runs on decodeExecutor and its callback
        // cannot reach onCandidates until this method returns, so the flag is up before
        // either arm site reads it.
        seededWithoutTokens = true
        // In the same message as the abandon that emptied the bar, so no frame draws the
        // shortcut row between the delete and the decode.
        updateBarWordPending()
    }

    /**
     * Fills the bar for the word the cursor is parked inside, as the end-of-word reload does,
     * without reopening it. The word is seeded as taps, so the alternatives are its spelling
     * neighbours, through the ordinary candidates path.
     *
     * True when the cursor was inside a word at all, offered or not, so the caller never
     * reloads the half before the cursor.
     */
    private fun offerMidWord(): Boolean {
        val read = KineticaConstants.MAX_WORD_LEN + 1
        val before = ich.textBeforeCursor(read) ?: return false
        val after = ich.textAfterCursor(read) ?: return false
        if (!cursorInsideWord(before, after)) return false
        if (editorState.privateMode || literalOnly) return true
        val comp = composer ?: return true
        val g = currentGeometry ?: return true
        val word = wordAroundCursor(before, after, KineticaConstants.MAX_WORD_LEN) ?: return true
        val whole = word.head + word.tail
        val taps = tapAnchors(whole, g, SystemClock.uptimeMillis()) ?: return true
        wordShift = shiftOf(whole)
        midWordOffer = word
        // A word this keyboard wrote here offers what its bar had then.
        midWordHistory = commitHistory.at(selStart - word.head.length, whole)
        cancelAutospace()
        DecodeTrace.log {
            "  midword offer head=${word.head} tail=${word.tail} from=${if (midWordHistory != null) "history" else "letters"}"
        }
        // The decode follows the word before this one, not the commits made since, which can
        // include the word itself.
        comp.reset()
        gestureUndo.clear()
        wordBefore(before, word.head)?.let { comp.anchorContext(it) }
        comp.seed(taps)
        seededWithoutTokens = true
        updateBarWordPending()
        return true
    }

    /**
     * Puts [word] in place of the whole word the offer was made for, and the cursor after it.
     * Both halves are read again first: a pick against text that changed is refused, never
     * guessed.
     */
    private fun pickMidWord(offer: WordAround, word: String) {
        val read = KineticaConstants.MAX_WORD_LEN + 1
        val before = ich.textBeforeCursor(read) ?: ""
        val after = ich.textAfterCursor(read) ?: ""
        val old = offer.head + offer.tail
        val history = midWordHistory
        abandonWord()
        if (!midWordStillThere(before, after, offer)) {
            DecodeTrace.log { "  midword refused word=$word old=$old" }
            return
        }
        DecodeTrace.log { "  midword pick word=$word old=$old" }
        val start = cursorExpected() - offer.head.length
        if (!commitHistory.replaced(start, old, word)) commitHistory.onEdit(start + old.length, old.length, word.length)
        ich.replaceAroundCursor(offer.head.length, offer.tail.length, word, "")
        expectAfter(offer.head.length, word.length, rewritesWord = true)
        // The next word follows the one picked.
        composer?.anchorContext(word)
        // Learned as a pick is, the old word left alone: nothing says this keyboard wrote it.
        if (!word.equals(old, ignoreCase = true)) {
            val from = history?.languages?.get(word.lowercase()) ?: languageOf(word)
            learnWord(word, lang = filingLanguage(word, from))
        }
        updateAutoShift()
        refreshPredictions()
    }

    private fun onEnter() {
        if (consumeCtrl("enter")) return
        cancelAutospace()
        fixDigitSlip()
        // The symbol pages and the numpad have no enter hold, so their tap keeps the action.
        val holdSends = config.enterHoldSends && keyboardView?.showsLetters != false
        val tap = EnterBehavior.tap(editorState, config.enterAction, holdSends)
        finalizePendingWord(if (tap is EnterBehavior.Result.Action) EnterKind.ACTION else EnterKind.NEWLINE)
        when (val r = tap) {
            EnterBehavior.Result.Newline -> commitTracked("\n")
            is EnterBehavior.Result.Action -> {
                DecodeTrace.log { "  enter action=${r.id}" }
                ich.performEditorAction(r.id)
            }
        }
        updateAutoShift()
    }

    /** The resident languages in load order: active, second, third. */
    private fun residentLanguages(): List<String> =
        listOfNotNull(config.language, secondaryLanguage?.takeIf { secondaryPredictor != null }, extraLanguage)

    /** Weights for the composer with no primary language, or null for the pairwise merge. */
    private fun equalWeights(): Map<String, Float>? =
        if (config.noPrimary && secondaryPredictor != null) momentum.weightsFor(residentLanguages()) else null

    /**
     * Moves each resident language's standing toward the word just committed, and hands the
     * composer the new weights. A word a language does not hold scores zero there.
     */
    private fun noteLanguageMomentum(word: String) {
        if (!config.noPrimary || word.isEmpty() || editorState.teachesNothing) return
        val scores = HashMap<String, Float>(3)
        for ((lang, p) in listOf(config.language to predictor, secondaryLanguage to secondaryPredictor, extraLanguage to extraPredictor)) {
            if (lang == null || p == null) continue
            // A spelling only the user's learning put in this trie scores 0 (upstream 3.0): a word
            // filed here by mistake must not pull the momentum here too.
            scores[lang] = p.momentumScore(word)
        }
        if (scores.size < 2) return
        momentum.observe(scores)
        val weights = momentum.weightsFor(residentLanguages())
        composer?.languageWeights = weights
        DecodeTrace.log { "  momentum word=$word front=${momentum.front(residentLanguages())} w=${weights.entries.joinToString(",") { "${it.key}:${"%.2f".format(it.value)}" }}" }
    }

    /**
     * Feeds the spacebar's speed with the word just committed. Only a word with real touches
     * behind it counts: a pick of a predicted word has none, and its time would be the
     * user's reading, not their typing.
     */
    private fun recordTypingSpeed(word: String) {
        val start = wordStartMs
        wordStartMs = -1L
        // Kept apart from the spacebar's readout, which is a display setting: the autospace
        // pace needs no number on screen.
        if (start >= 0 && word.isNotEmpty()) {
            autospacePace.onWord(start, wordEndMs, word.length, composer?.tapStarts().orEmpty())
        }
        if (!config.typingSpeed || editorState.privateMode || start < 0 || word.isEmpty()) return
        val wpm = typingSpeed.logWord(start, wordEndMs, word.length)
        DecodeTrace.log { "  wpm display=${wpm?.let { "%.1f".format(it) }} rate=${typingSpeed.rate()?.let { "%.1f".format(it) }} letters=${word.length}" }
        val kv = keyboardView ?: return
        kv.speedLabel = wpm?.let { getString(R.string.typing_speed_label, it.roundToInt()) }
        mainHandler.removeCallbacks(speedHideRunnable)
        mainHandler.postDelayed(speedHideRunnable, TypingSpeed.IDLE_BREAK_MS)
    }

    private fun enterLabelText(label: EnterBehavior.Label): String = when (label) {
        is EnterBehavior.Label.Custom -> label.text
        EnterBehavior.Label.SEARCH -> getString(R.string.enter_label_search)
        EnterBehavior.Label.SEND -> getString(R.string.enter_label_send)
        EnterBehavior.Label.GO -> getString(R.string.enter_label_go)
        EnterBehavior.Label.NEXT -> getString(R.string.enter_label_next)
        EnterBehavior.Label.DONE -> getString(R.string.enter_label_done)
        EnterBehavior.Label.PREVIOUS -> getString(R.string.enter_label_previous)
    }

    private fun onSuggestionPicked(word: String) {
        cancelAutospace()
        midWordOffer?.let {
            pickMidWord(it, word)
            return
        }
        val offer = barOffer
        if (offer != null) {
            barOffer = null
            val i = offer.shown.indexOf(word)
            if (i >= 0 && suggestionBar?.showsWords(offer.shown) == true) {
                pickBarOffer(offer, i)
                return
            }
        }
        val choice = expansionChoice
        if (choice != null) {
            expansionChoice = null
            val i = choice.shown.indexOf(word)
            if (i >= 0 && suggestionBar?.showsWords(choice.shown) == true) {
                pickExpansion(choice, i)
                return
            }
        }
        val phrase = phraseOffer
        if (phrase != null) {
            phraseOffer = null
            if (word == phrase.text && keptBar == null && tentativeLength == 0 &&
                suggestionBar?.showsWords(phrase.shown) == true
            ) {
                pickPhrase(phrase)
                return
            }
        }
        if (barPredictions.isNotEmpty() && keptBar == null && tentativeLength == 0) {
            // The pair is learned from the word on screen, not from whatever the composer last
            // committed: a cursor move can put a prediction after any word.
            previousWordForPrediction(ich.textBeforeCursor(PREDICT_TAIL_CHARS))
                ?.let { composer?.anchorContext(it) }
            barPredictions = emptyList()
            DecodeTrace.log { "  predict pick word=$word" }
        }
        val kept = keptBar
        if (kept != null) {
            keptBar = null
            val now = ich.textBeforeCursor(KEPT_BAR_TAIL_CHARS)?.toString() ?: ""
            val span = keptBarPickSpan(now, kept.tailAtClose, kept.staleWord)
            DecodeTrace.log { "  stale pick word=$word span=${if (span < 0) "refused" else span}" }
            if (span < 0) {
                abandonWord()
                return
            }
            // What replaceTentative replaces: the earlier decode the closed buffer left on
            // screen, re-proved against the editor, not remembered.
            tentativeLength = span
            tentativeWord = kept.staleWord
        }
        lastAutocorrect = null
        nextCommitDeliberate = true
        // Picked over the decode's first choice: worth more than a commit (PICK_LEARN_UNITS).
        val outranked = lastCandidates.size > 1 &&
            !displayWord(lastCandidates[0].word).equals(word, ignoreCase = true) &&
            lastCandidates.any { displayWord(it.word).equals(word, ignoreCase = true) }
        replaceTentative(word)
        TraceRecorder.label("picked")
        usagePicked = true
        commitWordInternal(word)
        if (outranked && lastCommitLearned == word.lowercase()) {
            learnWord(word, KineticaConstants.PICK_LEARN_UNITS - 1, takeBack.wordLanguage ?: languageOf(word))
        }
        // Tidy spaces holds a pick's space as it holds the autospace: a word picked in front of
        // `!` gains no space before it.
        val after = if (config.tidySpaces) ich.textAfterCursor(2) else null
        if (spacesAfterPick(editorState.addressField) && autospaceWanted(config.tidySpaces, after, config.noSpaceBefore)) {
            commitTracked(" ")
            // A picked word's space is the keyboard's own, like the autospace, so punctuation
            // takes it back. commitTracked clears the flag, so this comes after it.
            autospaceInserted = true
        }
        updateAutoShift()
        // After the space, so the next word's predictions have a word to follow.
        refreshPredictions()
    }

    private fun onCorrectionPicked(replacement: String) {
        val current = lastCommit.stripWord ?: return
        // The strip outlives the commit it names, and commitWordInternal records the
        // commit inside its own learning guard, so the editor can have moved on
        // from the word this is about. A refusal costs one tap; counting back a remembered
        // length ate real text.
        val before = ich.textBeforeCursor(current.length + COMMIT_TAIL_CHARS) ?: ""
        val span = commitSpan(before, current, COMMIT_TAIL_CHARS)
        if (span < 0) {
            DecodeTrace.log { "  correction refused word=$current" }
            return
        }
        cancelAutospace()
        TraceRecorder.correction(current, replacement)
        val tail = before.subSequence(before.length - span + current.length, before.length)
        commitHistory.replaced(cursorExpected() - span, current, replacement)
        ich.replaceBeforeCursor(span, replacement + tail)
        expectAfter(span, replacement.length + tail.length, rewritesWord = true)
        lastCommit.onReplaced(replacement)
        // The taps meant the word picked.
        tapCalibrator.retarget(current, replacement)
        recentWords.onReplaced(0, replacement)
        learnRetype(current, replacement, languageOf(replacement))
        noteUsageCorrection()
        // Same transfer the unigram counts get below: the pair the wrong commit recorded
        // is taken back and the corrected one recorded in its place.
        val prevForPair = composer?.contextSnapshot()?.getOrNull(
            (composer?.contextSnapshot()?.size ?: 0) - 2,
        )
        unlearnLastPair()
        composer?.replaceLastCommit(replacement.lowercase())
        val replacementLang = filingLanguage(replacement, languageOf(replacement))
        if (prevForPair != null) {
            learnPair(listOf(prevForPair, replacement.lowercase()), replacement, replacementLang)
        }
        // The tapped word is the real final commit: it earns the weight, and
        // the replaced word hands back the count the unwanted commit earned.
        learnWord(replacement, lang = replacementLang)
        lastCommitLearned = replacement.lowercase()
        if (!current.equals(replacement, ignoreCase = true)) {
            unlearnWord(current)
        } else if (current != replacement) {
            // A case-only pick is a choice of case: down for the lowercase, up for a capital the
            // dictionary does not hold as written.
            val held = predictorFor(replacementLang)?.holdsExactSpelling(replacement) == true
            val vote = when {
                replacement == replacement.lowercase() -> CaseVote(-1, null)
                held || replacement.none { it.isLowerCase() } -> CaseVote.NONE
                else -> CaseVote(1, replacement)
            }
            voteCase(replacement, replacementLang, vote)
        }
        lastCommitDeliberate = true
        val corrected = lastAutocorrect
        lastAutocorrect = null
        if (corrected != null && revertsAutocorrect(corrected.typed, corrected.corrected, current, replacement)) {
            DecodeTrace.log { "  autocorrect reverted word=$current typed=$replacement src=strip" }
            acceptTypedLetters(replacement)
        }
        takeBack.learnedWord(replacement, replacementLang)
    }

    // ---------------------------------------------------------- word state

    /**
     * Called before any delimiter. Applies tap autocorrect when the literal
     * word is unknown and the best candidate is geometrically confident.
     * Returns true when a pending word was committed.
     */
    private fun finalizePendingWord(enter: EnterKind = EnterKind.NONE): Boolean {
        // The offer's seeded word is not a word in progress and must never be committed.
        if (midWordOffer != null) {
            abandonWord()
            return false
        }
        val comp = composer ?: run {
            abandonWord()
            return false
        }
        if (!comp.hasPendingWord) {
            // A delimiter says the user has moved on from a kept bar's words.
            if (keptBar != null) abandonWord()
            return false
        }

        // A reopened word that spells one of the user's own words stays one word.
        val ownWord = comp.rejoinHead > 0 && !comp.hasSwipeToken() && ownSpelling(tentativeWord, whole = true)
        if (ownWord) DecodeTrace.log { "  rejoin kept own word=$tentativeWord" }
        if (!splitting && !ownWord && comp.split != null &&
            (comp.rejoinHead > 0 || peckSplitAllowed() || (comp.split?.lattice == true && latticeAllowed()))
        ) {
            finalizeSplitHead(comp)
        }

        // A joined apostrophe with nothing after it (`I'` then a space): the word ends as it would
        // have, with the apostrophe typed after it. Its decode was marked, so autocorrect is off
        // for it: the marked list would turn `I` into `I'm` (#164).
        val dangling = !comp.hasSwipeToken() && tentativeWord.length > 1 && tentativeWord.endsWith("'")
        if (dangling) replaceTentative(tentativeWord.dropLast(1))
        var finalWord = tentativeWord
        var how = if (comp.hasSwipeToken()) "tentative" else "typed"
        lastAutocorrect = null
        val p = predictor
        val threshold = autocorrectThreshold
        // Enter lets the correction in by the setting, so a search can run on the letters typed.
        val enterAllows = enterMayCorrect(config.enterCorrects, enter)
        if (!enterAllows && !comp.hasSwipeToken()) {
            DecodeTrace.log { "  commit as written reason=enter-${enter.name.lowercase()} choice=${config.enterCorrects.value}" }
        }
        if (p != null && !comp.hasSwipeToken() && lastLiteral.isNotEmpty() &&
            !editorState.privateMode && !dangling && enterAllows
        ) {
            val keeps = keepsTypedLetters(
                editedByHand = reloadedWord != null && reloadedByHand,
                rejected = lastLiteral.lowercase() in rejectedCorrections,
                literal = lastLiteral,
            )
            val target = if (threshold != null && !keeps) {
                p.tapAutocorrect(lastLiteral, lastTentative, threshold, lastCandidates)
                    // Also for letters the active list lacks: the English list no longer holds
                    // Spanish `el` or `esta`, and a bilingual user's peck must stay.
                    ?.takeUnless { heldOutsideActive(lastLiteral) }
            } else {
                null
            }
            // A short word one key off, which the decode cannot offer back (tapped `ti` lists `tie`,
            // never `to`): built from the board and decided by the word before it.
            val slip = if (target == null && threshold != null && !keeps && config.slipCorrection) {
                shortSlip(lastLiteral)
            } else {
                null
            }
            // Two words with the space left out (`tofeel`): the space goes back. Letters typed
            // onto a reopened word are cut only where the reopened word ended. A clear pause
            // between the two stands in for a pair the bundled list lacks (`crooked be`).
            val spaced = if (target == null && slip == null && threshold != null && !editorState.addressField) {
                when {
                    !keeps -> p.spaceSplit(tentativeWord, pausesMs = comp.tapPauses()?.takeIf { it.size == tentativeWord.length })
                    reloadedWord != null && reloadedByHand && lastLiteral.lowercase() !in rejectedCorrections ->
                        p.spaceSplit(tentativeWord, reloadedWord!!.length)
                    else -> null
                }
            } else {
                null
            }
            if (keeps && spaced == null) nextCommitDeliberate = true
            if (spaced != null) {
                val display = "${spaced.first} ${spaced.second}"
                val typed = tentativeWord
                DecodeTrace.log { "  space split typed=$typed -> $display" }
                replaceTentative(display)
                finalWord = display
                how = "autocorrect"
                autocorrectUndo = AutocorrectUndo(typed, display, cursorExpected())
                lastAutocorrect = AutocorrectUndo(typed, display, cursorExpected())
            } else if (keeps && threshold != null) {
                DecodeTrace.log {
                    "  autocorrect kept typed=$lastLiteral " +
                        when {
                            reloadedWord != null && reloadedByHand -> "src=edit"
                            peckedLetter(lastLiteral) -> "src=letter"
                            else -> "src=undone"
                        }
                }
            }
            if (target != null || slip != null) {
                val display = displayWord(target?.word ?: slip!!)
                val typed = tentativeWord
                if (slip != null) DecodeTrace.log { "  slip typed=$typed -> $display" }
                replaceTentative(display)
                finalWord = display
                how = "autocorrect"
                autocorrectUndo = AutocorrectUndo(typed, display, cursorExpected())
                lastAutocorrect = AutocorrectUndo(typed, display, cursorExpected())
            } else if (threshold != null && !editorState.addressField) {
                // A learned capital, as autocorrect gives a German noun its own: the letters
                // spell a word, so autocorrect leaves them, and the capital is the user's.
                val capLang = languageOf(finalWord)
                learnedCapital(
                    finalWord, casesFor(capLang)[finalWord.lowercase()], commonWord(finalWord, capLang),
                    listWord = predictorFor(capLang)?.listHoldsLowercase(finalWord.lowercase()) == true,
                )?.let { capital ->
                    val typed = tentativeWord
                    replaceTentative(capital)
                    finalWord = capital
                    autocorrectUndo = AutocorrectUndo(typed, capital, cursorExpected())
                    lastAutocorrect = AutocorrectUndo(typed, capital, cursorExpected())
                    DecodeTrace.log { "  learned capital typed=$typed -> $capital" }
                }
            }
        }
        // A word marked by a tap on the apostrophe key that has no apostrophe spelling
        // ("dogs" swiped, then ') still gets the apostrophe the user tapped, at the end,
        // where a tap after the word would have put it.
        if (comp.apostropheMarked && !dangling && finalWord.none { it == '\'' || it == '\u2019' }) {
            val withApostrophe = "$finalWord'"
            replaceTentative(withApostrophe)
            finalWord = withApostrophe
        }
        // English's lone "i". Nothing upstream can reach it: letters are
        // committed one at a time before there is a word to look at, so the
        // shift state is positional only, and autocorrect never rewrites a word
        // the dictionary already has. Applies to the tap path here and to
        // decoded words through displayWord.
        val cased = AutoCapitalization.forWord(finalWord, config.language, languageOf(finalWord), config.capitalizeI)
        // Remembered for retractAutospace: a lone `i` capitalized here was typed lower-case, and
        // is only the pronoun while it stays alone.
        pronounCapital = isPronounCapital(finalWord, cased)
        if (cased != finalWord) {
            replaceTentative(cased)
            finalWord = cased
        }
        TraceRecorder.label(how)
        val joinedAt = joinPoint(comp, finalWord)
        // How the swipe after the tapped word read on its own, for a backspace that splits the
        // commit: only a tapped head that stands as a word, and never a word reopened by hand.
        val rest = comp.twoWords?.takeIf { !it.swipeHead && (reloadedWord == null || comp.rejoinHead > 0) && it.tapWord != null }?.restWord
        val swiped = swipeJoin(comp, finalWord)
        commitWordInternal(finalWord)
        if (dangling) commitTracked("'")
        if (joinedAt > 0 && autoFixUndo == null) {
            joinedCommit = JoinedCommit(finalWord, joinedAt, cursorExpected(), rest)
            DecodeTrace.log { "  joined word=$finalWord head=${finalWord.take(joinedAt)} rest=${rest ?: "-"}" }
        } else if (swiped != null && autoFixUndo == null) {
            joinedCommit = JoinedCommit(finalWord, 0, cursorExpected(), swiped.second, lead = swiped.first)
            DecodeTrace.log { "  joined word=$finalWord lead=${swiped.first} rest=${swiped.second}" }
        }
        return true
    }

    /**
     * The swiped word and the swipe after it that [word], about to be committed from [comp],
     * was read from instead ([com.kinetica.keyboard.engine.PeckSplit.readSwipe]), or null when
     * the buffer was not two swipes with a pause between them, the reading is not of the whole
     * buffer, or [word] is either of them.
     */
    private fun swipeJoin(comp: WordComposer, word: String): Pair<String, String>? {
        val two = comp.twoWords?.takeIf { it.swipeHead && it.total == comp.tokenCount } ?: return null
        if (reloadedWord != null || word.any { it == ' ' }) return null
        val lead = two.tapWord ?: return null
        val rest = two.restWord ?: return null
        if (word.equals(lead, ignoreCase = true) || word.equals(rest, ignoreCase = true)) return null
        return AutoCapitalization.forWord(lead, config.language, languageOf(lead), config.capitalizeI) to rest
    }

    /**
     * Where [word], about to be committed from [comp], joins two words the user typed as two:
     * after the tapped letters a swipe followed (`to` and a swiped `feel`, read as `toddle`), or
     * after a reopened word the user typed more onto (`to`, then `feel` tapped onto it). The
     * part before must be a word, the part after at least two letters, and the committed word
     * must still start with it. 0 when it is one word.
     */
    private fun joinPoint(comp: WordComposer, word: String): Int {
        if (word.any { it == ' ' }) return 0
        val head = when {
            reloadedWord != null -> reloadedWord!!
            comp.hasSwipeToken() -> comp.tapHeadLiteral()
            else -> ""
        }
        if (head.isEmpty() || word.length - head.length < 2) return 0
        if (!word.startsWith(head, ignoreCase = true)) return 0
        if (predictor?.isWordIgnoringCase(head) != true) return 0
        return head.length
    }

    /**
     * Adaptive weighting: every final commit adds [amount] (default 1) to the
     * word's personal count, in the live map (ranking reacts immediately) and
     * in Room (survives restarts, merges into the trie at the next load).
     * [amount] may be negative (slide-to-de-reinforce); both the live map here
     * and the DAO (`MAX(0, ...)`) clamp at zero so a downgrade can never drive
     * a count negative.
     */
    private fun learnWord(word: String, amount: Int = 1, lang: String = languageOf(word)) {
        if (editorState.teachesNothing) return
        val w = word.lowercase()
        if (w.length > KineticaConstants.MAX_WORD_LEN || !WORD_RE.matches(w)) return
        // A lone `s` is a slip for `a` wherever it stands; counting it would rank it above `a`.
        if (amount > 0 && w.length == 1 && ShortSlips.isStrayLetter(w[0], standaloneLetters(lang))) {
            DecodeTrace.log { "  learn refused word=$w stray-letter" }
            return
        }
        // A blocked word is not learned back: its row would count up again behind the block.
        if (amount > 0 && w in blockedSpellings) {
            DecodeTrace.log { "  learn refused word=$w blocked" }
            return
        }
        // Traced, or the dictionary a word is filed under shows only in the learned-words
        // list.
        DecodeTrace.log { "  learn word=$w lang=$lang amount=$amount" }
        // One commit is one recent word; the extra units of a bar pick are not another.
        if (editorState.noRecent) Unit else if (amount == 1) sessionWords.add(w) else if (amount < 0) sessionWords.remove(w)
        applySessionWords()
        var before = 0
        val after = countsFor(lang).compute(w) { _, v ->
            before = v ?: 0
            (before + amount).coerceAtLeast(0)
        } ?: 0
        val now = System.currentTimeMillis()
        // Behind the write: the reload reads userWords itself, and out of order it would miss
        // the count this call is adding and drop the word again.
        learnedStore.addWord(w, lang, amount, now, "learn failed") {
            mainHandler.post {
                askUserDictReload(w, lang, before, after)
                // A demoted learned word keeps its merged trie frequency (count x 1000) until the
                // next load, so a slide down would barely move it: reload behind the write.
                if (userDictDemoted(before, after)) {
                    DecodeTrace.log { "  userdict stale word=$w count=$after lang=$lang src=demote" }
                    scheduleUserDictReload()
                }
            }
        }
    }

    /**
     * One vote on how [word] is capitalized in [lang] (`caseVote`). Decided against the live
     * mirror and written whole, behind the count the same commit queued, so the row exists; a
     * capital that now leads, or no longer does, needs a load to show.
     */
    private fun voteCase(word: String, lang: String, case: CaseVote) {
        if (case.vote == 0 || editorState.teachesNothing) return
        val w = word.lowercase()
        val map = casesFor(lang)
        val old = map[w]
        val next = nextCase(old, case) ?: return
        map[w] = next
        val reload = leadChanged(old, next)
        DecodeTrace.log { "  learn capital word=$w display=${next.display} votes=${next.votes} lang=$lang" }
        learnedStore.setCase(w, lang, next.display, next.votes) {
            if (reload) mainHandler.post { scheduleUserDictReload() }
        }
    }

    /** The predictor serving [lang]: the active one, the second or the third. */
    private fun predictorFor(lang: String): WordPredictor? = when {
        lang == secondaryLanguage && lang != config.language -> secondaryPredictor
        lang == extraLanguage && lang != config.language -> extraPredictor
        else -> predictor
    }

    /**
     * Arms the reload that makes a word just learned searchable.
     *
     * [unlearnWord] has no counterpart: a word pushed back below the merge floor keeps its
     * trie entry until the next load, but its ranking multiplier drops with the count.
     */
    private fun askUserDictReload(word: String, lang: String, before: Int, after: Int) {
        // Not resident: its next load reads the database row anyway.
        if (lang !in residentLanguages()) return
        val p = predictorFor(lang)
        // No predictor yet means the first load has not finished; it will merge this word.
        if (!userDictNeedsReload(before, after, p?.isWordIgnoringCase(word) ?: true)) return
        DecodeTrace.log { "  userdict stale word=$word count=$after lang=$lang" }
        scheduleUserDictReload()
    }

    /**
     * One more pick recorded for [emoji]. Same shape as [learnWord]: the resident
     * map is updated synchronously so the panel is right the next time it opens,
     * and Room is written on [dbExecutor].
     */
    private fun recordEmojiUse(emoji: String) {
        // A field that must not teach the dictionary must not populate a visible list
        // of what was typed in it either.
        if (editorState.teachesNothing || emoji.isEmpty()) return
        emojiStore.record(emoji)
    }

    /** Peck-type on or off; the pref listener applies the state change. */
    private fun togglePeckMode() {
        vibrateForKeyPress()
        PreferenceManager.getDefaultSharedPreferences(this)
            .edit().putBoolean(Prefs.PECK_MODE, !config.peckMode).apply()
    }

    @Suppress("DEPRECATION") // method.xml declares legacy imeSubtypeLocale values.
    private fun subtypeLanguage(subtype: InputMethodSubtype?): String? =
        kineticaLanguageOf(subtype?.locale?.substringBefore('_'))

    override fun onCurrentInputMethodSubtypeChanged(newSubtype: InputMethodSubtype?) {
        // Inbound only: with the sync off, Android may still change its own subtype but
        // it no longer decides what Kinetica types.
        if (!config.syncSystemLanguage) return
        val language = subtypeLanguage(newSubtype) ?: return
        acceptSubtypeLanguage(language)
    }

    private fun acceptSubtypeLanguage(language: String) {
        // A subtype locale this build has no dictionary for must never reach the
        // preference: the load throws, the previous predictor keeps serving, and the
        // settings row shows nothing selected. kineticaLanguageOf already folds the known
        // spellings, so anything left over is a language we do not ship.
        if (language !in Prefs.ALL_LANGUAGES) return
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        // Called from onStartInput: asking first avoids opening a preference editor at every
        // field focus when everything already agrees.
        if (!languageSyncNeedsWrite(
                prefs.getString(Prefs.LANGUAGE, null),
                prefs.getString(Prefs.SYNCED_LANGUAGE, null),
                language,
            )
        ) {
            return
        }
        prefs.edit()
            .putString(Prefs.LANGUAGE, language)
            .putString(Prefs.SYNCED_LANGUAGE, language)
            .apply()
    }

    /**
     * Writes [arrangementOnLanguageChange]'s answer, or nothing when there is nothing to
     * write. Cheap enough to ask on every input start, so an existing French user gets
     * AZERTY without re-selecting the language.
     *
     * A write re-enters the preference listener once, harmlessly: the nested call sees the
     * language unchanged and builds the same board the caller is about to build.
     */
    private fun applyArrangementForLanguage(prefs: SharedPreferences, language: String) {
        val stored = config.keyArrangement
        val auto = prefs.getBoolean(
            Prefs.ARRANGEMENT_AUTO_APPLIED, Prefs.DEFAULT_ARRANGEMENT_AUTO_APPLIED,
        )
        val change = arrangementOnLanguageChange(stored, auto, language)
        if (change.arrangement == null && change.autoApplied == auto) return
        val edit = prefs.edit()
        change.arrangement?.let { edit.putString(Prefs.KEY_ARRANGEMENT, it) }
        edit.putBoolean(Prefs.ARRANGEMENT_AUTO_APPLIED, change.autoApplied)
        edit.apply()
    }

    /** The subtype set last handed to Android, so an unchanged one is not sent again. */
    private var enabledSubtypeHashes: IntArray? = null

    /**
     * Enables in Android the subtypes of the languages enabled here, so the picker names the
     * language being typed, not the system default (`English (US)` with English off). API
     * 34 is the first with a public call for it; earlier releases keep the system's choice.
     */
    private fun syncEnabledSubtypes() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        val info = inputMethodInfo ?: return
        val subtypes = (0 until info.subtypeCount).map { info.getSubtypeAt(it) }
        val hashes = subtypesFor(subtypes.map { it.locale }, config.enabledLanguages)
            .map { subtypes[it].hashCode() }.toIntArray()
        if (hashes.isEmpty() || hashes.contentEquals(enabledSubtypeHashes)) return
        try {
            inputMethodManager.setExplicitlyEnabledInputMethodSubtypes(info.id, hashes)
            enabledSubtypeHashes = hashes
            DecodeTrace.log { "  subtypes enabled=${config.enabledLanguages}" }
        } catch (e: RuntimeException) {
            // Refused by the system: its own choice stays, as before API 34.
            DecodeTrace.log { "  subtypes refused ${e.javaClass.simpleName}" }
        }
    }

    private fun synchronizeLanguageOnStart() {
        syncEnabledSubtypes()
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)
        val systemLanguage = subtypeLanguage(inputMethodManager.currentInputMethodSubtype)
        val language = languageOnInputStart(
            prefs.getString(Prefs.LANGUAGE, null),
            prefs.getString(Prefs.SYNCED_LANGUAGE, null),
            systemLanguage,
            config.syncSystemLanguage,
        )
        if (language == systemLanguage) {
            acceptSubtypeLanguage(language)
        } else {
            requestLanguageSubtype(language)
        }
        applyArrangementForLanguage(prefs, language)
    }

    private fun requestLanguageSubtype(language: String) {
        val info = inputMethodInfo ?: return
        // A Settings edit can arrive while another IME is selected. Keep the
        // local choice unacknowledged until this IME is active again.
        if (Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) !=
            info.id
        ) return
        val subtype = (0 until info.subtypeCount).asSequence()
            .map { info.getSubtypeAt(it) }
            .firstOrNull { subtypeLanguage(it) == language } ?: return
        if (subtype == inputMethodManager.currentInputMethodSubtype) {
            acceptSubtypeLanguage(language)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            switchInputMethod(info.id, subtype)
        } else {
            // The service overload was added in API 28; the IME token supplies
            // the same authority through InputMethodManager on Android 8.
            val token = window.window?.attributes?.token ?: return
            @Suppress("DEPRECATION")
            inputMethodManager.setInputMethodAndSubtype(token, info.id, subtype)
        }
    }

    /** ?123-chord language switch: next enabled language in canonical order. */
    private fun cycleLanguage() {
        // Shared with the shortcut notice, so the name it shows is the language this picks.
        val next = ActionRow.nextLanguage(config.enabledLanguages, config.language) ?: return
        vibrateForKeyPress()
        // The preference listener does the rest: layout swap now, predictions
        // when the new dictionary finishes parsing.
        PreferenceManager.getDefaultSharedPreferences(this)
            .edit().putString(Prefs.LANGUAGE, next).apply()
    }

    /** Learned pairs for [lang], or none when the store is unavailable. */
    private fun pairMap(rows: List<UserBigram>): ConcurrentHashMap<String, Int> {
        val out = ConcurrentHashMap<String, Int>(rows.size * 2 + 1)
        // Folded keys, so two spellings of one pair add up instead of overwriting.
        for (r in rows) out.merge(pairKey(r.prev, r.next), r.count, Int::plus)
        return out
    }

    /** The idle bar's next-word passes, one map for every resident language, folded keys. */
    private fun passMap(rows: List<NextPass>): ConcurrentHashMap<String, Int> {
        val out = ConcurrentHashMap<String, Int>(rows.size * 2 + 1)
        for (r in rows) out.merge(pairKey(r.prev, r.next), r.passes, ::maxOf)
        return out
    }

    /**
     * Live next-word passes shared by the resident predictors ([WordPredictor.nextWords]); written
     * by [notePass]. Empty with phrase learning off.
     */
    private var nextPasses = ConcurrentHashMap<String, Int>()

    /**
     * The first next word the bar last offered, kept past the gesture that clears [barPredictions]:
     * the commit after it says whether it was taken ([passStep]). One commit reads it, then it goes.
     */
    private var nextOffer: NextOffer? = null

    /**
     * The idle bar's offer judged by the commit of [word]: passed over when another word followed
     * the same one, taken when this word was it ([passStep]). Under [learnPair]'s guards: a pass
     * needs phrase learning on (upstream Kinetica 4.0).
     */
    private fun notePass(context: List<String>?, word: String) {
        val offer = nextOffer.also { nextOffer = null }
        if (offer == null || !config.learnPhrases || editorState.teachesNothing) return
        val step = passStep(offer, context?.getOrNull(context.size - 2), word) ?: return
        val passes = nextPasses
        val taken = pairKey(step.taken.first, step.taken.second)
        val hadPasses = passes.remove(taken) != null
        val passed = step.passed
        val count = passed?.let { (p, w) ->
            passes.compute(pairKey(p, w)) { _, v -> ((v ?: 0) + 1).coerceAtMost(KineticaConstants.NEXT_PASS_MAX) }
        }
        DecodeTrace.log {
            "  next pass prev=${step.taken.first} offered=${offer.word} typed=${step.taken.second}" +
                (if (count != null) " passes=$count" else " taken") + (if (hadPasses) " cleared" else "")
        }
        val now = System.currentTimeMillis()
        dbExecutor.execute {
            try {
                val dao = KineticaDb.get(this).nextPasses()
                if (hadPasses) dao.clear(step.taken.first, step.taken.second)
                if (passed != null) dao.pass(passed.first, passed.second, step.lang, KineticaConstants.NEXT_PASS_MAX, now)
            } catch (e: RuntimeException) {
                Log.w(TAG, "next pass failed", e)
            }
        }
    }

    /** Live pair map backing [lang]'s predictor; the active one by default. */
    private fun pairsFor(lang: String): ConcurrentHashMap<String, Int> = when {
        lang == secondaryLanguage && lang != config.language -> secondaryPairs
        lang == extraLanguage && lang != config.language -> extraPairs
        lang != config.language -> ConcurrentHashMap()
        else -> personalPairs
    }

    /** Key for the pair store; the separator cannot occur in a word. */
    private fun pairKey(prev: String, next: String): String = WordPredictor.pairKey(prev, next)

    /**
     * The resident languages whose lexicon holds [word], each with its frequency byte there.
     * Empty with one language resident, which leaves every filing to provenance. With no primary
     * language only the bundled lists count (upstream 3.0, `holdsListSpelling`): the active
     * language says nothing about the text there, and a learned copy may be a misfiling that
     * would otherwise claim every later commit of the word.
     */
    private fun heldBy(word: String): Map<String, Int> {
        val listsOnly = config.noPrimary
        val second = secondaryPredictor ?: return emptyMap()
        val secondLang = secondaryLanguage ?: return emptyMap()
        val out = HashMap<String, Int>(3)
        // Held means this exact spelling: `è` is Italian's, not English's through its `e`.
        fun held(p: WordPredictor, lang: String) {
            val holds = if (listsOnly) p.holdsListSpelling(word) else p.holdsSpelling(word)
            if (holds) p.frequencyByte(word).takeIf { it >= 0 }?.let { out[lang] = it }
        }
        predictor?.let { held(it, config.language) }
        held(second, secondLang)
        val third = extraPredictor
        val thirdLang = extraLanguage
        if (third != null && thirdLang != null) held(third, thirdLang)
        return out
    }

    /**
     * The language to learn [word] into, from where the decode said it came from
     * ([provenance]). A word both resident lexicons hold goes by [SharedWordFiling]. A word no
     * resident lexicon holds goes to the other enabled language that spells it, if one does:
     * with Mix off, English tapped in Spanish mode was learned into Spanish, typos and all
     * (batch 7, 2026-10-18).
     */
    private fun filingLanguage(word: String, provenance: String): String {
        val held = heldBy(word)
        val shared = sharedFiling.languageFor(held, provenance)
        if (held.isNotEmpty() || predictor?.holdsSpelling(word) != false) return shared
        return otherLexicon.languageHolding(word) ?: shared
    }

    /**
     * Counts [word], just learned into [filed], toward [LanguageStreak]; at the third word in a
     * row only a non-resident language holds, the spacebar asks whether the user is typing in
     * that language. Resident languages are already decoded (Mix), so they never count.
     */
    private fun noticeWrongLanguage(word: String, filed: String) {
        val foreign = filed.takeIf { it !in residentLanguages() }
        val suggest = languageStreak.onCommit(foreign, predictor?.holdsSpelling(word) == true) ?: return
        DecodeTrace.log { "  wrong language word=$word suggest=$suggest active=${config.language}" }
        val name = entryFor(R.array.language_values, R.array.language_entries, suggest)
        mainHandler.removeCallbacks(spacebarNoticeRunnable)
        keyboardView?.spacebarNotice = getString(R.string.notice_wrong_language, name)
        mainHandler.postDelayed(spacebarNoticeRunnable, WRONG_LANGUAGE_NOTICE_MS)
    }

    /**
     * The dictionary a word on offer came from, defaulting to the active language for anything
     * not in the current candidate list (a typed literal, a correction never a candidate).
     */
    private fun languageOf(word: String): String {
        val w = word.lowercase()
        return candidateLanguages[w] ?: correctionLanguages[w] ?: config.language
    }

    // Each language's learned capitals, lowercase word -> capital and votes, mirrored from
    // user_words at load and kept by learnWord, so a commit knows a capital it has learned.
    private val learnedCases = ConcurrentHashMap<String, ConcurrentHashMap<String, DictionaryLoader.LearnedCase>>()

    /** Whether [word] is one of [lang]'s most common words, which never take a learned capital. */
    private fun commonWord(word: String, lang: String): Boolean =
        (predictorFor(lang)?.frequencyByte(word.lowercase()) ?: -1) >= KineticaConstants.LEARNED_CAPITAL_MAX_FREQ_BYTE

    private fun casesFor(lang: String): ConcurrentHashMap<String, DictionaryLoader.LearnedCase> =
        learnedCases.getOrPut(lang) { ConcurrentHashMap() }

    private fun casesOf(rows: List<UserWord>): Map<String, DictionaryLoader.LearnedCase> = DictionaryLoad.casesOf(rows)

    /** Live count map backing [lang]'s predictor; the active one by default. */
    private fun countsFor(lang: String): ConcurrentHashMap<String, Int> = when {
        lang == secondaryLanguage && lang != config.language -> secondaryCounts
        lang == extraLanguage && lang != config.language -> extraCounts
        // A word filed into a language no predictor holds has no live map; the database row
        // is all it gets, and the active language's ranking must not see it.
        lang != config.language -> ConcurrentHashMap()
        else -> personalCounts
    }

    /**
     * Records that [word] followed its predecessor, for this user, in this language.
     *
     * Off unless the phrase setting is on. The pair comes from the composer's context deque,
     * not the editor, so it never spans two fields: `onStartInput` resets the composer.
     *
     * A commit is not proof: the most repeated pairs in one capture were `world -> word`,
     * `held -> glee` and `keys -> myers`, all decodes the user then retyped. [retypeCurrentWord]
     * takes the last pair back so the store does not learn the errors it exists to fix.
     */
    private fun learnPair(context: List<String>?, word: String, lang: String) {
        if (!config.learnPhrases || editorState.teachesNothing) return
        val prev = context?.getOrNull((context.size) - 2) ?: return
        val w = word.lowercase()
        val p = prev.lowercase()
        if (!WORD_RE.matches(w) || !WORD_RE.matches(p)) return
        if (w.length > KineticaConstants.MAX_WORD_LEN || p.length > KineticaConstants.MAX_WORD_LEN) return
        takeBack.learnedPair(p, w, lang)
        pairsFor(lang).compute(pairKey(p, w)) { _, v -> (v ?: 0) + 1 }
        val now = System.currentTimeMillis()
        learnedStore.addPair(p, w, lang, 1, now, "phrase learn failed")
    }

    /**
     * One learned pair up or down by [delta], under [learnPair]'s guards. A pair is only taken
     * down where it exists, so the store never holds a negative row.
     */
    private fun adjustPair(prev: String, word: String, lang: String, delta: Int) {
        if (!config.learnPhrases || editorState.teachesNothing || delta == 0) return
        val w = word.lowercase()
        val p = prev.lowercase()
        if (!WORD_RE.matches(w) || !WORD_RE.matches(p)) return
        if (w.length > KineticaConstants.MAX_WORD_LEN || p.length > KineticaConstants.MAX_WORD_LEN) return
        val key = pairKey(p, w)
        if (delta < 0) {
            if ((pairsFor(lang)[key] ?: 0) <= 0) return
            pairsFor(lang).computeIfPresent(key) { _, v -> (v + delta).coerceAtLeast(0) }
        } else {
            pairsFor(lang).compute(key) { _, v -> (v ?: 0) + delta }
        }
        val now = System.currentTimeMillis()
        if (delta > 0) {
            learnedStore.addPair(p, w, lang, delta, now, "phrase adjust failed")
        } else {
            learnedStore.takePair(key, lang, -delta, now)
        }
    }

    /** Takes back the pair [learnPair] last recorded: the retype says that commit was wrong. */
    private fun unlearnLastPair() {
        val (pair, lang) = takeBack.takePair() ?: return
        val key = pairKey(pair.first, pair.second)
        pairsFor(lang).computeIfPresent(key) { _, v -> (v - 1).coerceAtLeast(0) }
        val now = System.currentTimeMillis()
        learnedStore.addPair(pair.first, pair.second, lang, -1, now, "phrase unlearn failed")
    }

    /** Inverse of [learnWord] for commits the user explicitly took back. */
    private fun unlearnWord(word: String) {
        if (editorState.teachesNothing) return
        val w = word.lowercase()
        if (w.length > KineticaConstants.MAX_WORD_LEN || !WORD_RE.matches(w)) return
        val lang = takeBack.languageOf(w) ?: languageOf(word)
        countsFor(lang).computeIfPresent(w) { _, v -> (v - 1).coerceAtLeast(0) }
        sessionWords.remove(w)
        applySessionWords()
        val now = System.currentTimeMillis()
        learnedStore.addWord(w, lang, -1, now, "unlearn failed")
    }

    private fun commitWordInternal(word: String) {
        joinedCommit = null
        if (word.isNotEmpty()) keyboardView?.meterBeat()
        // Read before composer.commitWord empties the tokens.
        val shapePath = shapePathInHand()
        wholeWordArmStart = if (word.isNotEmpty() && composer?.hasSwipeToken() == true) cursorExpected() - word.length else -1
        val previousDeliberate = lastCommitDeliberate
        lastCommitDeliberate = nextCommitDeliberate
        nextCommitDeliberate = false
        recordTypingSpeed(word)
        noteUsageCommit(word)
        noteLanguageMomentum(word)
        // Correction options, each a tappable zone: the committed word, the other ranked
        // candidates, then the literal tap string (the way back from a wrong autocorrect).
        val corrections = correctionOptions(word, lastCandidates.map { it.word }, lastLiteral, blockedSpellings, ::displayWord)
        val options = corrections.options
        val lang = languageOf(word)
        if (word.isNotEmpty()) {
            commitHistory.record(cursorExpected() - word.length, word, corrections.alternatives(), corrections.languages(candidateLanguages, lang))
        }
        // Read before the candidates go: what the keyboard proposed for these letters, and the
        // text before the word (the editor holds the word, so it is cut off the read).
        val proposal = lastCandidates.firstOrNull { it.word.equals(word, ignoreCase = true) }?.word
        noteRetypeCommit(word, lang, proposal != null)
        val textBefore = if (editorState.addressField || editorState.teachesNothing) {
            null
        } else {
            ich.textBeforeCursor(word.length + CAPS_LOOKBACK_CHARS)?.toString()
                ?.takeIf { it.endsWith(word) }?.dropLast(word.length)
        }
        // Read before composer.commitWord empties the tokens and before the candidates go.
        val reviseTokens = if (decoder().previousWordFix) composer?.tokensSnapshot() else null
        val reviseNext = lastCandidates
        val revisePrev = revision.onCommit(word, lastCandidates, lastCommitDeliberate, decoder().previousWordFix)
        // The taps, for the calibration's live check, read before the commit clears them.
        val tapped = if (tapCalibrator.watching) composer?.tokensSnapshot() else null
        composer?.commitWord(word.lowercase())
        grammarFix = null
        if (!previousDeliberate) fixPreviousWord(word)
        if (grammarFix == null && revisePrev != null && reviseTokens != null) {
            reviseFromNextWord(revisePrev, word, reviseTokens, reviseNext)
        }
        tentativeLength = 0
        tentativeWord = ""
        lastCandidates = emptyList()
        lastTentative = null
        keptBar = null
        // The strip outlives the candidate list, so provenance is snapshotted, not cleared:
        // a correction pick is a real commit.
        correctionLanguages = candidateLanguages
        candidateLanguages = emptyMap()
        lastLiteral = ""
        suggestionBar?.clearSuggestions()
        lastCommitLearned = null
        var calibrationLearned = false
        if (word.isNotEmpty() && !editorState.teachesNothing) {
            // Every commit (top prediction, tapped correction or manual typing) is one unit of
            // personal evidence, filed to the dictionary the word came from by its per-word
            // provenance. The one commit that learns nothing is a swipe whose full-buffer
            // decode gave no auto-committable word: the screen then shows a stale partial decode.
            if (learnsAtCommit(swipeDecodeEmpty, literalGuess) && learnsOnCommit(word, reloadedWord)) {
                val filed = filingLanguage(word, lang)
                learnWord(word, lang = filed)
                noteShapeTemplate(word, shapePath)
                noteFieldCommit(word)
                noticeWrongLanguage(word, filed)
                lastCommitLearned = word.lowercase()
                val learnedCase = casesFor(filed)[word.lowercase()]?.display
                val held = heldAsWritten(word, predictorFor(filed)?.holdsExactSpelling(word) == true, learnedCase)
                voteCase(
                    word, filed,
                    caseVote(word, proposal, held, textBefore, learnedCase, filed, commonWord(word, filed)),
                )
                takeBack.learnedWord(word, filed)
                calibrationLearned = true
                // The pair is learned from the same evidence as the word, under the same
                // guards. composer.commitWord has already pushed, so the predecessor is the
                // second-from-last context entry; lastCommit is emptied on every field change.
                // The context runs on through a line break or a full stop, the text does not: a
                // pair (and a pass) only where the text joins the two words (upstream Kinetica 4.0).
                val context = composer?.contextSnapshot()
                val prevWord = context?.getOrNull(context.size - 2)
                val joined = prevWord == null || pairJoins(textBefore, prevWord)
                if (!joined) DecodeTrace.log { "  learn pair refused prev=$prevWord word=${word.lowercase()} why=gap" }
                val phrase = if (joined) context else null
                learnPair(phrase, word, filed)
                // The bar's offer before this word: taken, or passed over for it.
                notePass(phrase, word)
            }
        }
        // Not under the learning guard above, and not the same condition: see
        // showsCorrectionStrip. With recent words on, the alternatives are already in the
        // word's column, so the strip gives the bar back to next-word predictions.
        if (word.isNotEmpty()) tapCalibrator.committed(word, tapped, calibrationLearned)
        val strip = showsCorrectionStrip(word, editorState.offersCorrections, options.size) && !config.recentWords
        if (word.isNotEmpty()) lastCommit.onCommit(word, strip, options.drop(1), correctionLanguages)
        // The letters as typed lead a corrected word's column: the strip's way back from a wrong
        // autocorrect, which the recent column replaces when it is on.
        if (word.isNotEmpty()) {
            recentWords.onCommit(word, corrections.alternatives(), corrections.languages(correctionLanguages, lang))
        }
        backspaceTarget = null
        if (strip) {
            suggestionBar?.showCorrection(
                options.take(KineticaConstants.TOP_K).map { barSuggestion(it) },
                selected = 0,
            )
        }
        swipeDecodeEmpty = false
        literalGuess = null
        guessOpen = false
        reloadedWord = null
        reloadedByHand = false
        reloadHistory = null
        gestureUndo.clear()
        updateBarWordPending()
        autoFixGrammar(word)
    }

    /**
     * The grammar auto-fixes ([GrammarAutoFix]) on [word], which has just gone on screen: `to to`
     * loses its second `to`, `isn t` becomes `isn't`, `I are` becomes `I am`, `tobe` becomes
     * `to be`. English only, under autocorrect and the auto-fix setting, never in private or
     * address fields, never on a word the user picked, and never where the grammar pass has just
     * rewritten. One backspace right after takes it back ([undoAutoFix]).
     */
    private fun autoFixGrammar(word: String) {
        autoFixUndo = null
        recaseUndo = null
        if (!config.grammarAutoFix || autocorrectThreshold == null || !editorState.offersCorrections) return
        if (editorState.addressField || word.isEmpty() || lastCommitDeliberate || grammarFix != null) return
        if (config.language != "en" || languageOf(word) != "en" || selectionLength() != 0) return
        val p = predictor ?: return
        val w = word.lowercase()
        // This commit's +1 is not the user writing the word.
        val own = if (lastCommitLearned == w) 1 else 0
        val lex = object : GrammarAutoFix.Lexicon {
            override fun isWord(word: String) = p.isWordIgnoringCase(word)
            override fun frequencyByte(word: String) = p.frequencyByte(word)
            override fun pairByte(prev: String, next: String) = p.pairByte(prev, next)
            override fun learned(word: String) =
                (personalCounts[word] ?: 0) - (if (word == w) own else 0) >= KineticaConstants.PERSONAL_MERGE_MIN_COUNT
        }
        val tail = ich.textBeforeCursor(GRAMMAR_TAIL_CHARS)?.toString() ?: return
        val edit = grammarAutoFix(tail, word, lex) ?: return
        if (edit.shown.lowercase() in rejectedAutoFixes) return
        val context = composer?.contextSnapshot()
        ich.replaceBeforeCursor(edit.span, edit.text)
        expectAfter(edit.span, edit.text.length)
        composer?.let { c ->
            when (edit.kind) {
                AutoFixKind.DOUBLED -> c.dropLastCommit()
                AutoFixKind.CONTRACTION -> {
                    c.dropLastCommit()
                    c.replaceLastCommit(edit.text.lowercase())
                }
                AutoFixKind.AFTER_I -> c.replaceLastCommit(edit.text.lowercase())
                AutoFixKind.JOINED -> {
                    val (first, second) = edit.text.lowercase().split(' ', limit = 2)
                    c.splitLastCommit(first, second)
                }
            }
        }
        recentWords.dropNewest()
        if (edit.kind != AutoFixKind.DOUBLED) {
            if (edit.kind == AutoFixKind.CONTRACTION) recentWords.onReplaced(0, edit.text)
            else recentWords.onCommit(edit.text, emptyList(), mapOf(edit.text.lowercase() to "en"))
        }
        if (lastCommitLearned == w) {
            unlearnWord(word)
            lastCommitLearned = null
        }
        clearCorrection()
        autocorrectUndo = null
        wholeWordArmStart = -1
        autoFixUndo = AutoFixUndo(edit.shown, edit.text, cursorExpected(), context)
        DecodeTrace.log { "  grammar autofix kind=${edit.kind.name.lowercase()} shown=${edit.shown} fixed=${edit.text}" }
    }

    /**
     * Puts back the case the last commit had before a shift swipe re-cased it, when the backspace
     * comes right after: a word swiped from shift once did this by mistake, and the backspace
     * that follows must not then eat the word's letters (2026-12-24 batch).
     */
    private fun undoRecase(): Boolean {
        val undo = recaseUndo ?: return false
        recaseUndo = null
        if (selectionLength() != 0 || tentativeLength > 0) return false
        if (cursorExpected() != undo.end) return false
        val before = ich.textBeforeCursor(undo.fixed.length)?.toString() ?: return false
        if (before != undo.fixed) return false
        ich.replaceBeforeCursor(undo.fixed.length, undo.shown)
        expectAfter(undo.fixed.length, undo.shown.length, rewritesWord = true)
        if (lastCommit.retypeWord != null) lastCommit.onReplaced(undo.shown.trimEnd { !it.isLetterOrDigit() && it != '\'' })
        DecodeTrace.log { "  recase undo back=${undo.shown.trim()}" }
        updateAutoShift()
        return true
    }

    /**
     * Puts back what the last grammar auto-fix replaced, when the backspace comes right after it:
     * the fixed text and at most the space after it. The fix is not made again.
     */
    private fun undoAutoFix(): Boolean {
        val undo = autoFixUndo ?: return false
        autoFixUndo = null
        recaseUndo = null
        if (selectionLength() != 0) return false
        val after = cursorExpected() - undo.end
        val before = ich.textBeforeCursor(undo.fixed.length + 1) ?: return false
        val span = autocorrectUndoSpan(before, undo.fixed, after)
        if (span < 0) return false
        abandonWord()
        ich.replaceBeforeCursor(span, undo.shown)
        expectAfter(span, undo.shown.length)
        autospaceInserted = false
        undo.context?.let { composer?.restoreContext(it) }
        rejectedAutoFixes.add(undo.shown)
        DecodeTrace.log { "  grammar autofix undo fixed=${undo.fixed} back=${undo.shown}" }
        updateAutoShift()
        return true
    }

    /**
     * The previous-word fix ([PreviousWordFix], decoder rework step 7): [word] has just been
     * committed after [prev], and may say [prev] was read wrong. [word]'s gesture is decoded
     * again after each close runner-up of [prev], on the decode thread, and when a runner-up
     * and its best next word beat the committed pair clearly, [prev] is rewritten in place.
     * Only under the log-linear score, in the active language, never in private or address
     * fields, and never on a word the user chose. One backspace right after takes it back
     * ([undoAutoFix]), and a revision taken back is not made again.
     */
    private fun reviseFromNextWord(
        prev: Revisable,
        word: String,
        tokens: List<InputToken>,
        next: List<WordCandidate>,
    ) {
        if (!decoder().logLinear || !editorState.offersCorrections || editorState.addressField) return
        if (word.isEmpty() || tokens.isEmpty() || next.isEmpty() || lastCommitDeliberate) return
        if (languageOf(word) != config.language || languageOf(prev.word) != config.language) return
        val p = predictor ?: return
        val context = composer?.contextSnapshot() ?: return
        // The composer has both words now: [..., prev, word].
        if (context.size < 2 || context[context.size - 2] != prev.word) return
        val alternates = PreviousWordFix.candidates(prev.readings, prev.word)
        if (alternates.isEmpty()) return
        val before = context.subList(0, context.size - 2).toList()
        val generation = reviseGeneration
        decodeExecutor.execute {
            // The committed pair is decoded the same way as the runners-up, so the two sides
            // of the comparison come from one function.
            val given = p.decode(tokens, before + prev.word).map { PreviousWordFix.Reading(it.word, it.score) }
            val byAlternate = HashMap<String, List<PreviousWordFix.Reading>>()
            for (a in alternates) {
                if (generation != reviseGeneration) return@execute
                byAlternate[a.word] = p.decode(tokens, before + a.word.lowercase())
                    .map { PreviousWordFix.Reading(it.word, it.score) }
            }
            val flip = PreviousWordFix.decide(prev.readings, prev.word, given, byAlternate) ?: return@execute
            mainHandler.post { applyRevision(generation, prev.word, word, flip) }
        }
    }

    private fun applyRevision(generation: Int, prev: String, word: String, flip: String) {
        if (generation != reviseGeneration || !decoder().previousWordFix) return
        // Nothing may have happened since the commit but its own space.
        if (selectionLength() != 0 || tentativeLength > 0 || composer?.hasPendingWord == true || midWordOffer != null) return
        val tail = ich.textBeforeCursor(GRAMMAR_TAIL_CHARS)?.toString() ?: return
        val after = ich.textAfterCursor(1)
        if (after != null && after.isNotEmpty() && after[0].isLetter()) return
        val edit = previousWordEdit(tail, prev, word, flip) ?: return
        if (rejectedAutoFixes.any { it.trim() == edit.shown.trim().lowercase() }) return
        val context = composer?.contextSnapshot()
        val start = cursorExpected() - edit.span
        ich.replaceBeforeCursor(edit.span, edit.text)
        commitHistory.replaced(start, edit.shown.substringBefore(' '), edit.text.substringBefore(' '))
        expectAfter(edit.span, edit.text.length, rewritesWord = true)
        composer?.replaceCommit(1, prev, flip.lowercase())
        recentWords.onReplaced(1, edit.text.substringBefore(' '))
        if (!editorState.teachesNothing) {
            unlearnWord(prev)
            learnWord(flip.lowercase())
        }
        clearCorrection()
        autocorrectUndo = null
        wholeWordArmStart = -1
        revisable = null
        autoFixUndo = AutoFixUndo(edit.shown, edit.text, cursorExpected(), context)
        DecodeTrace.log { "  previous word=$prev revised=$flip next=${word.lowercase()}" }
    }

    /**
     * The grammar pass ([GrammarCheck]) over the word before [word], which has just gone on screen
     * right after it and a single space: `your going` becomes `you're going`, `a apple` becomes
     * `an apple`. English only, under autocorrect, never in private fields, and never on a word
     * the user picked. The original stays on the word's bar: a tap on the word reopens it.
     */
    private fun fixPreviousWord(word: String) {
        if (autocorrectThreshold == null || !editorState.offersCorrections) return
        if (config.language != "en" || languageOf(word) != "en") return
        val p = predictor ?: return
        val tail = ich.textBeforeCursor(GRAMMAR_TAIL_CHARS)?.toString() ?: return
        val words = grammarWords(tail, word) ?: return
        val (before, shown) = words
        val prev = shown.lowercase()
        if (composer?.contextSnapshot()?.let { it.size >= 2 && it[it.size - 2] == prev } != true) return
        val lm = if (GrammarCheck.USE_LM) p.grammarLm() else null
        val fixed = GrammarCheck.fixPrevious(before?.lowercase(), prev, word.lowercase(), { a, b -> p.pairByte(a, b) }, lm)
            ?: return
        val replacement = GrammarCheck.inCaseOf(shown, fixed)
        val span = shown.length + 1 + word.length
        val prevStart = cursorExpected() - span
        ich.replaceBeforeCursor(span, "$replacement $word")
        commitHistory.replaced(prevStart, shown, replacement)
        expectAfter(span, replacement.length + 1 + word.length, rewritesWord = true)
        composer?.replaceCommit(1, prev, fixed)
        recentWords.onReplaced(1, replacement)
        if (!editorState.teachesNothing) {
            unlearnWord(prev)
            learnWord(fixed, lang = "en")
        }
        grammarFix = GrammarFix(shown, replacement, word)
        DecodeTrace.log { "  grammar word=$prev fixed=$fixed next=${word.lowercase()}" }
    }

    /**
     * Puts back the word the grammar pass rewrote once [deleted], the word that made it rewrite,
     * is gone: `a thea` with `thea` deleted is `an` again. Only while the rewritten word still
     * ends the text, alone or with the space after it.
     */
    private fun undoGrammarFix(deleted: String) {
        val fix = grammarFix ?: return
        grammarFix = null
        if (!fix.next.equals(deleted, ignoreCase = true)) return
        val tail = ich.textBeforeCursor(fix.replacement.length + 2)?.toString() ?: return
        val span = when {
            tail.endsWith(" ${fix.replacement} ") || tail == "${fix.replacement} " -> fix.replacement.length + 1
            tail.endsWith(" ${fix.replacement}") || tail == fix.replacement -> fix.replacement.length
            else -> return
        }
        val trailing = if (span > fix.replacement.length) " " else ""
        val start = cursorExpected() - span
        ich.replaceBeforeCursor(span, fix.shown + trailing)
        commitHistory.replaced(start, fix.replacement, fix.shown)
        expectAfter(span, fix.shown.length + trailing.length, rewritesWord = true)
        val prev = fix.shown.lowercase()
        val fixed = fix.replacement.lowercase()
        composer?.let { c ->
            c.replaceCommit(0, fixed, prev)
            c.replaceCommit(1, fixed, prev)
        }
        if (!editorState.teachesNothing) {
            unlearnWord(fixed)
            learnWord(prev, lang = "en")
        }
        DecodeTrace.log { "  grammar undone word=$fixed back=$prev src=deleted next=${deleted.lowercase()}" }
    }

    /** The proofread strip is up: Harper grammar on and English typed. */
    private fun proofreadOn(): Boolean = config.harperGrammar && config.language == "en"

    /** Checks the sentence again once the editor has been still for [PROOF_DELAY_MS]. */
    private fun scheduleProofread() {
        if (!proofreadOn()) return
        mainHandler.removeCallbacks(proofRunnable)
        mainHandler.postDelayed(proofRunnable, PROOF_DELAY_MS)
    }

    /**
     * Hands the text before the cursor to Harper on [proofExecutor] and puts the sentence being
     * written on the proofread strip with its problems underlined. Private fields show nothing.
     */
    private fun runProofread() {
        val strip = containerView?.proofStrip ?: return
        if (!proofreadOn()) return
        if (editorState.privateMode || !editorState.offersCorrections || selectionLength() != 0) {
            proofState = null
            strip.show(null)
            return
        }
        val tail = ich.textBeforeCursor(PROOF_TAIL_CHARS)?.toString() ?: return
        val text = tail.substring(HarperLints.windowStart(tail, tail.length >= PROOF_TAIL_CHARS))
        val at = cursorExpected()
        val gen = ++proofGeneration
        val dialect = if (config.britishSpelling) 1 else 0
        proofExecutor.execute {
            val started = System.nanoTime()
            val encoded = if (text.isBlank()) "" else HarperGrammar.lint(text, dialect)
            val marks = if (encoded == null) {
                emptyList()
            } else {
                HarperLints.marks(HarperLints.parse(encoded), text, PROOF_FIXES)
            }
            val proof = HarperLints.proof(text, marks)
            val ms = (System.nanoTime() - started) / 1_000_000
            mainHandler.post {
                if (gen != proofGeneration) return@post
                DecodeTrace.log {
                    "  proofread chars=${text.length} ms=$ms lib=${encoded != null} marks=${proof.marks.size}"
                }
                proofState = ProofState(text, at, proof)
                containerView?.proofStrip?.show(proof)
            }
        }
    }

    private val proofListener = object : ProofreadStripView.Listener {
        override fun onProofFix(proof: HarperLints.Proof, mark: HarperLints.Mark, fix: String) {
            applyProofFix(proof, mark, fix)
        }
    }

    /**
     * Writes [fix] over [mark], where the text the check read still stands: the problem is
     * rewritten together with everything after it up to the cursor, as a recent-word swap is.
     */
    private fun applyProofFix(proof: HarperLints.Proof, mark: HarperLints.Mark, fix: String) {
        val state = proofState?.takeIf { it.proof == proof } ?: return
        if (selectionLength() != 0) return
        if (tentativeLength > 0 || composer?.hasPendingWord == true) abandonWord()
        val problem = proof.sentence.substring(mark.start, mark.start + mark.length)
        val start = state.cursorAt - state.text.length + proof.start + mark.start
        val back = cursorExpected() - start
        val before = if (back > 0) ich.textBeforeCursor(back)?.toString() else null
        if (before == null || before.length != back || !before.startsWith(problem)) {
            DecodeTrace.log { "  proofread fix refused" }
            scheduleProofread()
            return
        }
        val rewritten = fix + before.substring(problem.length)
        ich.replaceBeforeCursor(back, rewritten)
        expectAfter(back, rewritten.length)
        DecodeTrace.log { "  proofread fix len=${problem.length}->${fix.length}" }
        updateAutoShift()
        scheduleProofread()
    }

    /** Takes the guess on screen back whole, and the buffer that wrote it. */
    private fun dropGuess(src: String) {
        DecodeTrace.log { "  literal guess dropped src=$src word=$literalGuess" }
        if (tentativeLength > 0) replaceTentative("")
        abandonWord()
    }

    private fun abandonWord() {
        endPreview()
        keptBar = null
        midWordOffer = null
        midWordHistory = null
        wordStartMs = -1L
        expansionChoice = null
        if (barOffer != null) {
            // Its labels must not stay up as words: a tap would write the label.
            dropBarOffer()
            suggestionBar?.clearSuggestions()
        }
        composer?.clear()
        reloadedWord = null
        reloadedByHand = false
        reloadHistory = null
        gestureUndo.clear()
        seededWithoutTokens = false
        tentativeLength = 0
        tentativeWord = ""
        lastCandidates = emptyList()
        lastTentative = null
        candidateLanguages = emptyMap()
        lastLiteral = ""
        swipeDecodeEmpty = false
        literalGuess = null
        guessOpen = false
        suggestionBar?.clearSuggestions()
        clearCorrection()
        updateBarWordPending()
    }

    /**
     * Ends the buffer as the stale timeout always has, but leaves its candidates up.
     *
     * A populated bar with nothing auto-committed is merge's `no-native` return: the active
     * language decoded nothing and another did. Those are the words the user is reading, so
     * they stay pickable. The buffer still closes, so the next gesture starts a word,
     * and provenance stays, so a pick is learned into the language it came from.
     */
    private fun closeBufferKeepBar() {
        val tail = ich.textBeforeCursor(KEPT_BAR_TAIL_CHARS)?.toString()
        if (tail == null) {
            abandonWord()
            return
        }
        keptBar = KeptBar(tentativeWord, tail)
        composer?.clear()
        reloadedWord = null
        reloadedByHand = false
        reloadHistory = null
        gestureUndo.clear()
        seededWithoutTokens = false
        tentativeLength = 0
        tentativeWord = ""
        lastTentative = null
        lastLiteral = ""
        swipeDecodeEmpty = false
        literalGuess = null
        guessOpen = false
        clearCorrection()
        updateBarWordPending()
        DecodeTrace.log { "  stale keep n=${lastCandidates.size} staleLen=${keptBar?.staleWord?.length}" }
    }

    private fun clearCorrection() {
        val stripUp = lastCommit.stripWord != null
        lastCommit.clear()
        if (stripUp) suggestionBar?.clearCorrection()
    }

    /**
     * Records where an own edit leaves the cursor: [deleted] characters before it (or before the
     * selection, which a write replaces) gone and [inserted] written. Chained edits start from the
     * last position expected, since the editor's reports lag behind them.
     */
    private fun expectAfter(deleted: Int, inserted: Int, rewritesWord: Boolean = false) {
        val start = cursorExpected()
        // A rewrite of a recorded word updates its record itself; any other edit moves the records
        // after it and drops one it cuts into.
        if (!rewritesWord) commitHistory.onEdit(start, deleted, inserted)
        expectAt((start - deleted).coerceAtLeast(0) + inserted)
    }

    /** Where the cursor is once the edits made so far land. */
    private fun cursorExpected(): Int = selectionLedger.lastExpected()?.first ?: selStart

    private fun expectAt(start: Int, end: Int = start) {
        selectionLedger.expect(start, end, SystemClock.uptimeMillis())
    }

    private fun replaceTentative(word: String) {
        // An app that changed the word since it went in keeps its text: the buffer is dropped.
        if (!tentative.stillInField { ich.textBeforeCursor(it) }) {
            DecodeTrace.log { "  tentative changed by editor len=$tentativeLength; abandoned" }
            abandonWord()
            return
        }
        ich.replaceBeforeCursor(tentativeLength, word)
        expectAfter(tentativeLength, word.length)
        tentative.set(word)
    }

    private fun commitTracked(text: String) {
        ich.commitText(text)
        expectAfter(0, text.length)
        // Anything written after a held space settles it: punctuation needs none, a typed
        // space is the space.
        spaceOwedAt = -1
        // Cleared here so the flags only describe the space written last. The callers that
        // write an automatic space set them again right after.
        autospaceInserted = false
        autospaceFromTaps = false
    }

    /**
     * A decoded word as it should appear: the captured shift state applied,
     * then any language-mandated capitalization on top (idempotent, so a word
     * already upper-cased by SHIFT or CAPS_LOCK is unaffected).
     */
    private fun displayWord(word: String): String {
        val shifted = when (wordShift) {
            ShiftState.State.NONE -> word
            ShiftState.State.SHIFT -> word.replaceFirstChar { it.uppercaseChar() }
            ShiftState.State.CAPS_LOCK -> word.uppercase()
        }
        return AutoCapitalization.forWord(shifted, config.language, languageOf(word), config.capitalizeI)
    }

    private fun updateAutoShift() {
        if (!config.autoCapitalize) {
            // Drop out of any auto-shift already applied, or turning the setting
            // off mid-sentence leaves the keyboard stuck in the shifted state it
            // happened to be in.
            if (shift.state == ShiftState.State.SHIFT) {
                shift.autoShift(false)
                keyboardView?.setShiftUppercase(shift.isShifted)
            }
            return
        }
        if (!editorState.capSentences) return
        // Decided from the text, not asked of the editor: see startsNewSentence. A null read
        // is a connection that cannot answer, not an empty field, so the shift state stays.
        val before = ich.textBeforeCursor(CAPS_LOOKBACK_CHARS) ?: return
        shift.autoShift(startsNewSentence(before))
        keyboardView?.setShiftUppercase(shift.isShifted)
    }

    /** Both thumb-position models back to nothing learned; their file was cleared by Settings. */
    private fun forgetThumbPositions() {
        aimModel.reset()
        touchModel.reset()
        aimModelSaved = aimModel.learned
        touchModelSaved = touchModel.learned
    }

    /** The switch: off, nothing learned moves a key or hints a tap; both models go on learning. */
    private fun applyFingerOffsets() {
        aimModel.strength = if (config.fingerOffsets) KineticaConstants.AIM_MODEL_STRENGTH else 0f
        touchModel.off = !config.fingerOffsets
    }

    /** Writes the touch model to its own private file when it learned since the last write. */
    private fun saveTouchModel() {
        if (aimModel.learned != aimModelSaved) {
            aimModelSaved = aimModel.learned
            getSharedPreferences(TOUCH_MODEL_PREFS, MODE_PRIVATE).edit().putString(AIM_MODEL_KEY, aimModel.save()).apply()
        }
        if (touchModel.learned == touchModelSaved) return
        touchModelSaved = touchModel.learned
        getSharedPreferences(TOUCH_MODEL_PREFS, MODE_PRIVATE).edit().putString(TOUCH_MODEL_KEY, touchModel.save()).apply()
    }

    private companion object {
        const val TAG = "KineticaIME"

        /** On the spacebar while incognito is on: the shortcut's own glyph. */
        val INCOGNITO_TAG = ActionRow.glyph(EditorAction.TOGGLE_INCOGNITO)

        // Its own file, not the settings: per-key averages, kept out of a settings backup.
        const val TOUCH_MODEL_PREFS = Prefs.TOUCH_MODEL_FILE
        const val TOUCH_MODEL_KEY = Prefs.TOUCH_MODEL_KEY

        /** Commits kept with their readings for the "fix this sentence" action. */

        /** Text read before the cursor to find the sentence to fix. */
        const val SENTENCE_TAIL_CHARS = 300
        /** Swipes in a row on another layout before the stored shape templates start again for it. */
        const val SHAPE_MISFITS_TO_RESTART = 30
        const val AIM_MODEL_KEY = Prefs.AIM_MODEL_KEY
        const val USER_DICT_LIMIT = DictionaryLoad.USER_DICT_LIMIT
        const val USER_PAIR_LIMIT = DictionaryLoad.USER_PAIR_LIMIT
        // Undone autocorrects remembered at once: more distinct words than one session undoes.
        const val REJECTED_CORRECTIONS_MAX = 64
        // A learned word only becomes searchable at a dictionary load, and a load parses
        // 49k words plus 100k bigrams. 1500 ms lets a burst of new words in one sentence
        // cost one parse, and still has the word usable while the user is typing the
        // thing they added it for.
        const val USER_DICT_RELOAD_DELAY_MS = 1500L

        /** How often a held dictionary install checks whether the word under it has ended. */
        const val HELD_INSTALL_POLL_MS = 200L
        // How long a shortcut's notice stays on the spacebar. Chosen, not measured: long
        // enough to read two words, gone before the next word is typed.
        const val SPACEBAR_NOTICE_MS = 1500L
        // Long enough to read mid-sentence.
        const val WRONG_LANGUAGE_NOTICE_MS = 4000L
        // How much editor text a kept bar compares to prove nothing changed before a pick.
        // Longer than any word, so a space or a deleted letter after the stale text shows.
        const val KEPT_BAR_TAIL_CHARS = 64

        /** Characters of an expansion target shown on the bar when several are offered. */
        const val EXPANSION_PICK_CHARS = 24

        /** Editor text read to find the word a prediction follows: one long word and its space. */
        const val PREDICT_TAIL_CHARS = 48

        /** Editor text read for the grammar pass: two words back from the word just committed. */
        const val GRAMMAR_TAIL_CHARS = 64

        /** The proofread strip's height; slim, as it holds one line of the sentence. */
        const val PROOF_STRIP_DP = 28f

        /** Editor text handed to Harper for the strip: the sentence and some context before it. */
        const val PROOF_TAIL_CHARS = 300

        /** Quiet time before the sentence is checked again; one check per pause, not per key. */
        const val PROOF_DELAY_MS = 250L

        /** Fixes offered for one problem. */
        const val PROOF_FIXES = 3

        /**
         * Text read back for one backspace tap: a run of spaces to collapse (a longer one in
         * steps), and the longest emoji, a subdivision flag at 14 chars.
         */
        const val TAP_READ_CHARS = 32

        /** Longest selection the shift popup re-cases: a long document is not one tap's work. */
        const val SELECTION_RECASE_MAX_CHARS = 5000

        /** Commits the recent-words bar remembers: one more than it shows, for the strip's. */
        const val RECENT_WORDS_KEPT = 3

        /** Recent-word columns on the bar; two leave three fifths of it to the live words. */
        const val RECENT_BAR_COLUMNS = 2

        /** Editor text read to find the recent words again: three long words and their gaps. */
        const val RECENT_TAIL_CHARS = 96

        // How far each way COPY_LINE reads for the line's ends. A longer line is refused,
        // not half copied.
        const val COPY_LINE_READ_CHARS = 2000

        // How far back the clean-links action reads for the link before the cursor.
        const val CLEAN_LINKS_READ_CHARS = 4000

        /** ClipDescription.EXTRA_IS_SENSITIVE, which Android 13 added and password managers set. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

        /** Autofill chip height as a share of the bar's, so a chip never touches its edges. */
        const val INLINE_CHIP_FRACTION = 0.8f

        // Backspace slide: how much text to fetch for word-span staging.
        const val STAGE_FETCH_CHARS = 256
        // Spacebar word slide: how far to read for one word boundary. Smaller than the staging
        // window because it is one step, not a span, and the walk falls back to the arrow key
        // when the window holds no boundary.
        const val CURSOR_WORD_WINDOW = 64
        // Sentence caps: enough tail to skip closing punctuation and walk one
        // word back for the abbreviation check.
        const val CAPS_LOOKBACK_CHARS = 48
        // How far past a committed word [commitSpan] looks for the marks the editor put after
        // it. Nothing the keyboard writes after a word is longer, and `going...` needs three;
        // past this the word is not where the caller thinks, and the span is refused.
        const val COMMIT_TAIL_CHARS = 8
    }
}
