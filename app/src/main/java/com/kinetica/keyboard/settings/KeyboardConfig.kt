package com.kinetica.keyboard.settings

import android.content.SharedPreferences
import com.kinetica.keyboard.engine.Alphabet
import com.kinetica.keyboard.engine.KineticaConstants
import com.kinetica.keyboard.ime.TriggerCase
import com.kinetica.keyboard.ime.singleLetterDelayMs
import com.kinetica.keyboard.keys.ActionRow
import com.kinetica.keyboard.keys.DeleteSpan
import com.kinetica.keyboard.keys.EdgeSwipeBindings
import com.kinetica.keyboard.keys.EditPage
import com.kinetica.keyboard.keys.SpacebarCursorController
import com.kinetica.keyboard.layout.LandscapeArrangement
import com.kinetica.keyboard.layout.LayoutMode
import com.kinetica.keyboard.layout.LayoutTransforms
import com.kinetica.keyboard.layout.SymbolRows
import com.kinetica.keyboard.ui.BackdropFit
import com.kinetica.keyboard.ui.BarMetrics
import com.kinetica.keyboard.ui.Hsv
import com.kinetica.keyboard.ui.TrailLook
import com.kinetica.keyboard.ui.KeyBorder
import com.kinetica.keyboard.ui.KeyboardTheme
import com.kinetica.keyboard.ui.Motion
import com.kinetica.keyboard.ui.PressEffect
import com.kinetica.keyboard.ui.SwipeLook
import com.kinetica.keyboard.ui.TrailStyle

/**
 * Immutable snapshot of all preferences the keyboard consumes, rebuilt on any preference change
 * and pushed into the views. Views never read SharedPreferences directly.
 */
data class KeyboardConfig(
    val heightPct: Int,
    val heightPctLandscape: Int,
    val landscapeArrangement: LandscapeArrangement,
    /** The arrangement applies in portrait too on a wide screen (LandscapeArrangement.appliesTo). */
    val wideArrangement: Boolean,
    val landscapeSplitGapPct: Int,
    /** Gap between the halves of the portrait Split layout mode, percent of the width. */
    val splitGapPct: Int,
    /** Suggestion-strip height in dp; its text and ornaments scale off it. */
    val suggestionBarDp: Int,
    /** Draw the resize handle strip above the suggestion bar. */
    val dragHandleDp: Int,
    val layoutMode: LayoutMode,
    /** Letter arrangement: qwerty | qwertz | qzerty. */
    val keyArrangement: String,
    val autospace: Boolean,
    /** Capitalize the first word of a sentence. */
    val autoCapitalize: Boolean,
    /** The English pronoun as `I`; see [Prefs.CAPITALIZE_I]. */
    val capitalizeI: Boolean = Prefs.DEFAULT_CAPITALIZE_I,
    /** A shift tap re-cases the word the cursor is in, or the selection; see [Prefs.SHIFT_TAP_RECASES]. */
    val shiftTapRecases: Boolean = Prefs.DEFAULT_SHIFT_TAP_RECASES,
    /** The long-press menu opens at the lift; see [Prefs.HOLD_MENU_ON_LIFT]. */
    val holdMenuOnLift: Boolean = Prefs.DEFAULT_HOLD_MENU_ON_LIFT,
    val autospaceDelayMs: Long,
    val autospaceTapDelayMs: Long,
    /** The tap delay, floored so one letter never spaces quicker than a whole word. */
    val autospaceSingleLetterDelayMs: Long,
    /** The one-letter floor itself ([Prefs.AUTOSPACE_LETTER_DELAY_MS]), for smart timing. */
    val autospaceLetterFloorMs: Long = Prefs.DEFAULT_AUTOSPACE_LETTER_DELAY_MS.toLong(),
    /** The delays follow the typing pace ([Prefs.AUTOSPACE_ADAPTIVE]). */
    val autospaceAdaptive: Boolean = Prefs.DEFAULT_AUTOSPACE_ADAPTIVE,
    val autospaceRetractMs: Long,

    /** The word ends at a delimiter only, never on the autospace timer. */
    val wordEndsOnSpace: Boolean,

    /** Autospace an all-tap word whose letters spell a dictionary word. */
    val autospaceTappedWords: Boolean,
    /** The tapped word's wait follows how likely it is complete ([Prefs.AUTOSPACE_SMART]). */
    val autospaceSmart: Boolean,
    val zenMode: Boolean,
    val vibration: Boolean,
    val vibrationIntensity: Int,
    /** A tick for each key a swipe crosses ([com.kinetica.keyboard.ime.SwipeTicks]), its strength and gap. */
    val swipeTicks: Boolean = Prefs.DEFAULT_SWIPE_TICKS,
    /** When Enter lets a tapped word's correction in ([EnterCorrects]). */
    val enterCorrects: EnterCorrects = EnterCorrects.ALWAYS,
    val swipeTickStrength: Int = com.kinetica.keyboard.ime.SwipeTicks.DEFAULT_STRENGTH,
    val swipeTickGapMs: Int = com.kinetica.keyboard.ime.SwipeTicks.DEFAULT_GAP_MS,
    val trailBaseHue: Float,
    /** Saturation and brightness the trail and press effects draw at; an exact colour sets both. */
    val trailSaturation: Float,
    /** The Keyboard look > Motion switches (upstream 4.0), each off by default. */
    val motion: Motion = Motion(),
    /** The background image's pick stamp, empty for none ([Prefs.BACKDROP]). */
    val backdropStamp: String,
    /** Image opacity over the theme background, and the keys' over the image, in percent. */
    val backdropAlphaPct: Int,
    val keyAlphaPct: Int,
    /** The stored cuts of the image, portrait and landscape ([com.kinetica.keyboard.ui.BackdropCrop]); blank for centred. */
    val backdropCrop: String,
    val backdropCropLandscape: String,
    val trailValue: Float,
    val longPressMs: Long,
    val chordArmMs: Long,
    /** The spacebar's own lead-in before a tap is a spacebar chord. */
    val spaceChordArmMs: Long,
    val retypeAvoidsRejected: Boolean,
    /** Retype again right after a retype deletes the word before ([Prefs.RETYPE_CHAIN]). */
    val retypeChain: Boolean = Prefs.DEFAULT_RETYPE_CHAIN,
    /** Use the learned thumb positions ([Prefs.FINGER_OFFSETS]). */
    val fingerOffsets: Boolean,
    val autocorrectConfidence: Float?,   // null = autocorrect off
    /** Short-word and numbers-row slips are fixed too, while autocorrect is on ([Prefs.SLIP_CORRECTION]). */
    val slipCorrection: Boolean = Prefs.DEFAULT_SLIP_CORRECTION,
    val language: String,
    val reinforceIncrement: Int,
    val emojiKey: Boolean,
    /** Digits/symbols before accents in long-press popups and key hints. */
    val numberPriority: Boolean,
    /** Accented letters removed from the letter keys' long-press popups. */
    val plainLetterAlternates: Boolean,
    /** Long-press grid width in cells, 0 for the strip. */
    val popupColumns: Int,
    /** Implicit directional alternate swipes on the letter rows. */
    val alternateSwipes: Boolean,
    /** Backspace slide stages single characters instead of whole words. */
    val backspaceCharSlide: Boolean,
    /** A word on the backspace slide stops at punctuation; see [Prefs.BACKSPACE_PUNCTUATION_STOPS]. */
    val backspacePunctuationStops: Boolean,
    /** A held shift swaps the space and backspace slide steps; see [Prefs.SHIFT_SWAPS_SLIDES]. */
    val shiftSwapsSlides: Boolean,
    /** One backspace tap after a swiped word deletes the whole word. */
    val backspaceWholeWord: Boolean,
    /** A backspace tap mid-word takes back the word's last tap or swipe. */
    val backspaceUndo: Boolean,
    /** Backspace slide travel per staged word; a letter step is a fixed share of it. */
    val backspaceStepDp: Float,
    /** Suggestion bar reserves its right edge for a retype button. */
    val retypeButton: Boolean,
    /** Width of that button in dp, clamped to BarMetrics' settable range. */
    val retypeButtonDp: Int,
    /** Suggestion bar reserves its left edge for a button that opens the shortcut row. */
    val barMenuButton: Boolean = Prefs.DEFAULT_BAR_MENU_BUTTON,
    /** Side inset around the key block, per side, in dp. */
    val sidePadDp: Int,
    /** How far the middle letter row spreads toward the edges, 0 to 100%. */
    val homeRowSpreadPct: Int,
    /** Gap below the keyboard in dp; added height, not smaller keys. */
    val bottomPadDp: Int,
    /** Travel that moves the spacebar's cursor slide one step; lower is faster. */
    val spacebarStepDp: Float,
    /** Travel per weight-slide step on the suggestion bar. */
    val reinforceStepDp: Float,
    /** Rank badges appear only on the word a slide is adjusting. */
    val badgesWhileAdjusting: Boolean,
    /** Spacebar cursor slide moves whole words instead of single characters. */
    val spacebarWordSlide: Boolean,
    /** Left 30% of the spacebar ends the word without writing a space. */
    val spacelessSpace: Boolean,
    val doubleSpacePeriod: Boolean,
    /** No double spaces, no autospace before a closer. */
    val tidySpaces: Boolean,
    /** Punctuation that takes back an automatic space, and that tidy spaces never put one before. */
    val noSpaceBefore: String,
    /** The autospace wait drawn on the suggestion bar. */
    val autospaceTimer: Boolean,
    /** The bar's word size as a multiplier, from the percentage setting. */
    val barTextScale: Float,
    /** The recent-word columns' text size as a multiplier, set apart from the live words'. */
    val recentTextScale: Float,
    /** The bar's words at their own width with a small gap. */
    val barCompact: Boolean,
    /** Upstream 3.0 bar options (#115), all off by default. */
    val barMiddleCut: Boolean = Prefs.DEFAULT_BAR_MIDDLE_CUT,
    val barSpaceBold: Boolean = Prefs.DEFAULT_BAR_SPACE_BOLD,
    val barWordMarks: Boolean = Prefs.DEFAULT_BAR_WORD_MARKS,
    /** Recent-word columns swap up for the word above. */
    val recentSwipeReversed: Boolean,
    /** Keys show their ?123 chords while it is held. */
    val chordLabels: Boolean,
    /** How an expansion trigger's case is read. */
    val triggerCase: TriggerCase,
    /** A block from the bar also deletes the word at the cursor. */
    val deleteOnBlock: Boolean,
    /** Enter runs the field's action unless the app asks for none (EnterBehavior). */
    val enterAction: Boolean,
    /** Enter: a tap writes a newline, a hold runs the field's action (EnterBehavior.holdAction). */
    val enterHoldSends: Boolean,
    /** A new field opens on the letters page. */
    val lettersOnNewField: Boolean,
    /** A space on a symbol page goes back to the letters (lettersAfterSpace). */
    val lettersAfterSpace: Boolean,
    /** The comma key fits email and web-address fields. */
    val fieldKeys: Boolean,
    /** A number field opens on the number pad. */
    val numpadForNumbers: Boolean,
    /** How the date, time and stamp actions write the moment (Settings > Date and time formats). */
    val dateFormat: NowFormat = NowFormat.Phone,
    val timeFormat: NowFormat = NowFormat.Phone,
    val stampFormat: NowFormat = NowPreset.Kind.STAMP.resolve(null, null),
    /** Words per minute on the spacebar (TypingSpeed). */
    val typingSpeed: Boolean,
    /** Up to three languages decode as equals, weighted by what is being typed (LanguageMomentum). */
    val noPrimary: Boolean,
    /** A letter's menu held still opens its list in settings. */
    val editFromMenu: Boolean,
    /** Learn word pairs from this user's own typing; opt-in, on-device only. */
    val learnPhrases: Boolean,
    /** Enter popup symbols; first is the primary. Never empty. */
    val enterAlternates: List<String>,
    /** Period long-press alternates; empty keeps the layout's own list. */
    val periodAlternates: List<String>,
    /** Comma long-press alternates; empty keeps the layout's own list. */
    val commaAlternates: List<String>,
    /** The user's long-press list per letter; a letter absent keeps the layout's own. */
    val letterAlternates: Map<Char, List<String>>,
    /** Optional apostrophe key in the home-row right padding. */
    val apostropheKey: Boolean,
    /** Its width as a percent of a letter key, 50 to 100. */
    val apostropheWidthPct: Int = Prefs.DEFAULT_APOSTROPHE_WIDTH_PCT,
    /** Comma-key role (pre-coerced: char/text without a custom fall to keep). */
    val commaMode: String,
    val commaCustom: String,
    val periodMode: String,
    val periodCustom: String,
    val themeMode: String,
    val themeColor: Int,
    /** dark | light | system; resolved against the configuration at use. */
    val themeBrightness: String,
    /** Raw trail selection; "theme" resolves against the active theme accent. */
    val trailColorMode: String,
    val trailStyle: TrailStyle,
    /** A fresh trail's width, dp ([com.kinetica.keyboard.ui.TrailLook]). */
    val trailWidthDp: Int,
    /** Taps are read through this phone's calibration where one applies ([Prefs.TAP_CALIBRATION]). */
    val tapCalibration: Boolean,
    /** The trail's opacity, percent. */
    val trailAlphaPct: Int,
    val pressEffect: PressEffect,
    /** The trail, the keys a swipe crosses lit, or both. */
    val swipeLook: SwipeLook,
    /** The line round each key in dp, 0 = off. */
    val keyBorderDp: Int,
    val edgeSwipes: EdgeSwipeBindings,
    val dictionaryGeneration: Int,
    /** Bumped by the expansion editor; a change reloads the trigger table. */
    val expansionGeneration: Int,
    /** Shortcut actions offered in the suggestion bar, by [EditorAction] name. */
    val barActions: Set<String>,
    /** Shortcut actions offered in the ?123 hold menu, by [EditorAction] name. */
    val menuActions: Set<String>,
    /** The user's order for [barActions] and [menuActions] (ActionRow.ordered). */
    val barActionOrder: List<String>,
    val menuActionOrder: List<String>,
    /** Next-word predictions in the idle bar. */
    val nextWord: Boolean,
    /** One-time codes from text messages on the bar in a code field ([Prefs.SMS_CODES]). */
    val smsCodes: Boolean = Prefs.DEFAULT_SMS_CODES,
    /** Codes also in plain fields that do not ask for one ([Prefs.SMS_CODES_ANY_FIELD]). */
    val smsCodesAnyField: Boolean = Prefs.DEFAULT_SMS_CODES_ANY_FIELD,
    /** Contact names as dictionary words ([Prefs.CONTACT_NAMES]). */
    val contactNames: Boolean = Prefs.DEFAULT_CONTACT_NAMES,
    /** Recent words and their alternatives on a taller bar. */
    val recentWords: Boolean,
    /** Digits in their own row above the letters. */
    val numberRow: Boolean,
    /** The gap under the digits, percent of a letter row, given to the letters below, 0 to 50. */
    val numberRowGapPct: Int = Prefs.DEFAULT_NUMBER_ROW_GAP_PCT,
    /** The gap above the bottom row, percent of a letter row, given to the letters above, 0 to 50. */
    val spaceRowGapPct: Int = Prefs.DEFAULT_SPACE_ROW_GAP_PCT,
    /** The digits' height, percent of a letter key, 50 to 150. */
    val numberRowSizePct: Int = Prefs.DEFAULT_NUMBER_ROW_SIZE_PCT,
    /** The bottom row's (space, comma, enter) height, percent of a letter key, 50 to 150. */
    val bottomRowSizePct: Int = Prefs.DEFAULT_BOTTOM_ROW_SIZE_PCT,
    /** Drawn spacing between keys, percent of the stock spacing, 0 to 300. */
    val keyGapPct: Int = Prefs.DEFAULT_KEY_GAP_PCT,
    /** Enabled languages in canonical cycle order; always contains [language]. */
    val enabledLanguages: List<String>,
    /** "Mix enabled languages": swiped and tapped words also decode against a second one. */
    val autoDetectLanguage: Boolean,
    /** Android's selected subtype decides the language at input start. */
    val syncSystemLanguage: Boolean,
    /** Prefer British spellings in English; ignored for every other language. */
    val britishSpelling: Boolean,
    /** Peck-type mode: swipes/predictions off, taps commit literally. */
    val peckMode: Boolean,
    /** Incognito: every field is treated as asking for no learning. */
    val incognito: Boolean = false,
    /** The system key click on each key press. */
    val keySound: Boolean = false,
    /** Harper's grammar problems underlined through Duet's spell checker (English only). */
    val harperGrammar: Boolean = false,
    /** Doubled words, split contractions, `I are` and `tobe` fixed as they land (English only). */
    val grammarAutoFix: Boolean = Prefs.DEFAULT_GRAMMAR_AUTOFIX,
    /** Emoji for the word before the cursor in the suggestion bar. */
    val emojiSuggestions: Boolean = false,
    /** The floating keyboard, its width as a percent of the screen, and where it sits. */
    val floating: Boolean = false,
    val floatWidthPct: Int = Prefs.DEFAULT_FLOAT_WIDTH_PCT,
    val floatLeftPct: Int = Prefs.DEFAULT_FLOAT_LEFT_PCT,
    val floatLiftDp: Int = Prefs.DEFAULT_FLOAT_LIFT_DP,
    /** The editing page's keys, opened by a slide up on `?123` (upstream Kinetica 3.0). */
    val editPage: EditPage = EditPage.DEFAULT,
    /** The symbol pages' edited rows, page 1's three then page 2's; null keeps a built-in row. */
    val symbolRowLines: List<String?> = emptyList(),
    /** The user's long-press list per symbol-page key; a symbol absent keeps its built-in one. */
    val symbolAlternates: Map<String, List<String>> = emptyMap(),
) {
    /** Page [page]'s three rows, for SymbolRows.apply. */
    fun symbolRows(page: Int): List<String?> =
        List(SymbolRows.ROWS) { symbolRowLines.getOrNull((page - 1) * SymbolRows.ROWS + it) }

    companion object {
        /**
         * The snapshot of [stored]. With [systemNight] and the day and night themes on
         * ([LookSets]), the theme rows are the night theme's.
         */
        /**
         * The config [stored] describes. A value of the wrong type (a hand-edited or old backup,
         * #H4 of the 2026-11-18 review) reads as its default instead of throwing, and is removed
         * so the settings screens that bind it do not throw either: one bad key must never
         * crash-loop the keyboard.
         */
        fun from(stored: SharedPreferences, systemNight: Boolean = false): KeyboardConfig {
            val safe = TypeSafePrefs(stored)
            val config = read(safe, systemNight)
            safe.removeMistyped()
            return config
        }

        private fun read(stored: SharedPreferences, systemNight: Boolean): KeyboardConfig {
            val prefs = LookSets.view(stored, LookSets.nightDrawn(stored, systemNight))
            // Read once: the tap delay defaults to it and the retraction window to twice the tap
            // delay, so an untouched keyboard keeps the single-slider behaviour.
            val swipeDelay = prefs.getInt(
                Prefs.AUTOSPACE_DELAY_MS, Prefs.DEFAULT_AUTOSPACE_DELAY_MS,
            ).coerceIn(Prefs.AUTOSPACE_DELAY_MIN_MS, Prefs.AUTOSPACE_DELAY_MAX_MS).toLong()
            val letterFloor = prefs.getInt(
                Prefs.AUTOSPACE_LETTER_DELAY_MS, Prefs.DEFAULT_AUTOSPACE_LETTER_DELAY_MS,
            ).coerceIn(Prefs.AUTOSPACE_DELAY_MIN_MS, Prefs.AUTOSPACE_DELAY_MAX_MS).toLong()
            return KeyboardConfig(
            heightPct = prefs.getInt(Prefs.KEYBOARD_HEIGHT_PCT, Prefs.DEFAULT_HEIGHT_PCT)
                .coerceIn(Prefs.MIN_HEIGHT_PCT, Prefs.MAX_HEIGHT_PCT),
            heightPctLandscape = prefs.getInt(
                Prefs.KEYBOARD_HEIGHT_PCT_LANDSCAPE, Prefs.DEFAULT_HEIGHT_PCT_LANDSCAPE,
            ).coerceIn(Prefs.MIN_HEIGHT_PCT, Prefs.MAX_HEIGHT_PCT),
            landscapeArrangement = LandscapeArrangement.fromPref(
                prefs.getString(Prefs.LANDSCAPE_ARRANGEMENT, Prefs.DEFAULT_LANDSCAPE_ARRANGEMENT),
            ),
            wideArrangement = prefs.getBoolean(Prefs.WIDE_ARRANGEMENT, Prefs.DEFAULT_WIDE_ARRANGEMENT),
            landscapeSplitGapPct = prefs.getInt(
                Prefs.LANDSCAPE_SPLIT_GAP_PCT, Prefs.DEFAULT_LANDSCAPE_SPLIT_GAP_PCT,
            ).coerceIn(0, Prefs.MAX_LANDSCAPE_SPLIT_GAP_PCT),
            splitGapPct = prefs.getInt(
                Prefs.SPLIT_GAP_PCT, Prefs.DEFAULT_SPLIT_GAP_PCT,
            ).coerceIn(0, Prefs.MAX_SPLIT_GAP_PCT),
            suggestionBarDp = prefs.getInt(
                Prefs.SUGGESTION_BAR_DP, Prefs.DEFAULT_SUGGESTION_BAR_DP,
            ).coerceIn(BarMetrics.MIN_DP.toInt(), BarMetrics.MAX_DP.toInt()),
            dragHandleDp = KeyboardHeights.handleDp(
                if (prefs.contains(Prefs.DRAG_HANDLE_DP)) {
                    prefs.getInt(Prefs.DRAG_HANDLE_DP, KeyboardHeights.MAX_HANDLE_DP)
                } else {
                    null
                },
                legacyHandleOn = prefs.getBoolean(Prefs.DRAG_HANDLE, Prefs.DEFAULT_DRAG_HANDLE),
            ),
            layoutMode = LayoutMode.fromPref(
                prefs.getString(Prefs.LAYOUT_MODE, Prefs.DEFAULT_LAYOUT_MODE),
            ),
            keyArrangement = prefs.getString(
                Prefs.KEY_ARRANGEMENT, Prefs.DEFAULT_KEY_ARRANGEMENT,
            ) ?: Prefs.DEFAULT_KEY_ARRANGEMENT,
            autospace = prefs.getBoolean(Prefs.AUTOSPACE, Prefs.DEFAULT_AUTOSPACE),
            autoCapitalize = prefs.getBoolean(
                Prefs.AUTO_CAPITALIZE, Prefs.DEFAULT_AUTO_CAPITALIZE,
            ),
            capitalizeI = prefs.getBoolean(Prefs.CAPITALIZE_I, Prefs.DEFAULT_CAPITALIZE_I),
            shiftTapRecases = prefs.getBoolean(Prefs.SHIFT_TAP_RECASES, Prefs.DEFAULT_SHIFT_TAP_RECASES),
            holdMenuOnLift = prefs.getBoolean(Prefs.HOLD_MENU_ON_LIFT, Prefs.DEFAULT_HOLD_MENU_ON_LIFT),
            autospaceDelayMs = swipeDelay,
            // Defaults to the swipe delay, not a literal, so a user who moved the old single
            // slider and never touches the new one sees no change.
            autospaceTapDelayMs = prefs.getInt(
                Prefs.AUTOSPACE_TAP_DELAY_MS, swipeDelay.toInt(),
            ).coerceIn(Prefs.AUTOSPACE_DELAY_MIN_MS, Prefs.AUTOSPACE_DELAY_MAX_MS).toLong(),
            autospaceSingleLetterDelayMs = singleLetterDelayMs(
                prefs.getInt(Prefs.AUTOSPACE_TAP_DELAY_MS, swipeDelay.toInt())
                    .coerceIn(Prefs.AUTOSPACE_DELAY_MIN_MS, Prefs.AUTOSPACE_DELAY_MAX_MS).toLong(),
                letterFloor,
            ),
            autospaceLetterFloorMs = letterFloor,
            autospaceAdaptive = prefs.getBoolean(Prefs.AUTOSPACE_ADAPTIVE, Prefs.DEFAULT_AUTOSPACE_ADAPTIVE),
            // Ceiling is above 2 * 800 so the derived default is always reachable.
            autospaceRetractMs = prefs.getInt(
                Prefs.AUTOSPACE_RETRACT_MS,
                Prefs.DEFAULT_AUTOSPACE_RETRACT_MULTIPLE * prefs.getInt(
                    Prefs.AUTOSPACE_TAP_DELAY_MS,
                    prefs.getInt(Prefs.AUTOSPACE_DELAY_MS, Prefs.DEFAULT_AUTOSPACE_DELAY_MS),
                ),
            ).coerceIn(Prefs.AUTOSPACE_RETRACT_MIN_MS, Prefs.AUTOSPACE_RETRACT_MAX_MS).toLong(),
            wordEndsOnSpace = prefs.getBoolean(
                Prefs.WORD_ENDS_ON_SPACE,
                Prefs.DEFAULT_WORD_ENDS_ON_SPACE,
            ),
            autospaceTappedWords = prefs.getBoolean(
                Prefs.AUTOSPACE_TAPPED_WORDS,
                Prefs.DEFAULT_AUTOSPACE_TAPPED_WORDS,
            ),
            autospaceSmart = prefs.getBoolean(Prefs.AUTOSPACE_SMART, Prefs.DEFAULT_AUTOSPACE_SMART),
            zenMode = prefs.getBoolean(Prefs.ZEN_MODE, Prefs.DEFAULT_ZEN),
            motion = Motion(
                spring = prefs.getBoolean(Prefs.MOTION_SPRING, Prefs.DEFAULT_MOTION),
                pill = prefs.getBoolean(Prefs.MOTION_PILL, Prefs.DEFAULT_MOTION),
                meter = prefs.getBoolean(Prefs.MOTION_METER, Prefs.DEFAULT_MOTION),
            ),
            vibration = prefs.getBoolean(Prefs.VIBRATION, Prefs.DEFAULT_VIBRATION),
            vibrationIntensity = prefs.getInt(
                Prefs.VIBRATION_INTENSITY, Prefs.DEFAULT_VIBRATION_INTENSITY,
            ).coerceIn(1, 3),
            swipeTicks = prefs.getBoolean(Prefs.SWIPE_TICKS, Prefs.DEFAULT_SWIPE_TICKS),
            enterCorrects = EnterCorrects.fromPref(prefs.getString(Prefs.ENTER_CORRECTS, Prefs.DEFAULT_ENTER_CORRECTS)),
            swipeTickStrength = prefs.getInt(Prefs.SWIPE_TICK_STRENGTH, com.kinetica.keyboard.ime.SwipeTicks.DEFAULT_STRENGTH)
                .coerceIn(com.kinetica.keyboard.ime.SwipeTicks.STRENGTH_MIN, com.kinetica.keyboard.ime.SwipeTicks.STRENGTH_MAX),
            swipeTickGapMs = prefs.getInt(Prefs.SWIPE_TICK_GAP_MS, com.kinetica.keyboard.ime.SwipeTicks.DEFAULT_GAP_MS)
                .coerceIn(com.kinetica.keyboard.ime.SwipeTicks.GAP_MIN_MS, com.kinetica.keyboard.ime.SwipeTicks.GAP_MAX_MS),
            trailBaseHue = trailHue(prefs),
            trailSaturation = trailTone(prefs).first,
            backdropStamp = prefs.getString(Prefs.BACKDROP, "") ?: "",
            backdropAlphaPct = prefs.getInt(Prefs.BACKDROP_ALPHA, BackdropFit.IMAGE_ALPHA_DEFAULT).coerceIn(0, 100),
            keyAlphaPct = prefs.getInt(Prefs.KEY_ALPHA, BackdropFit.KEY_ALPHA_DEFAULT)
                .coerceIn(BackdropFit.KEY_ALPHA_MIN, 100),
            backdropCrop = prefs.getString(Prefs.BACKDROP_CROP, "") ?: "",
            backdropCropLandscape = prefs.getString(Prefs.BACKDROP_CROP_LANDSCAPE, "") ?: "",
            trailValue = trailTone(prefs).second,
            longPressMs = prefs.getInt(Prefs.LONG_PRESS_MS, Prefs.DEFAULT_LONG_PRESS_MS)
                .coerceIn(Prefs.LONG_PRESS_MIN_MS, Prefs.LONG_PRESS_MAX_MS).toLong(),
            chordArmMs = prefs.getInt(Prefs.CHORD_ARM_MS, Prefs.DEFAULT_CHORD_ARM_MS)
                .coerceIn(0, CHORD_ARM_MAX_MS).toLong(),
            spaceChordArmMs = prefs.getInt(Prefs.SPACE_CHORD_ARM_MS, Prefs.DEFAULT_SPACE_CHORD_ARM_MS)
                .coerceIn(0, SPACE_CHORD_ARM_MAX_MS).toLong(),
            retypeAvoidsRejected = prefs.getBoolean(
                Prefs.RETYPE_AVOIDS_REJECTED, Prefs.DEFAULT_RETYPE_AVOIDS_REJECTED,
            ),
            retypeChain = prefs.getBoolean(Prefs.RETYPE_CHAIN, Prefs.DEFAULT_RETYPE_CHAIN),
            fingerOffsets = prefs.getBoolean(Prefs.FINGER_OFFSETS, Prefs.DEFAULT_FINGER_OFFSETS),
            autocorrectConfidence = when (
                prefs.getString(Prefs.AUTOCORRECT_LEVEL, Prefs.DEFAULT_AUTOCORRECT_LEVEL)
            ) {
                "off" -> null
                "aggressive" -> KineticaConstants.AUTOCORRECT_CONF_AGGRESSIVE
                else -> KineticaConstants.AUTOCORRECT_CONF_NORMAL
            },
            language = prefs.getString(Prefs.LANGUAGE, Prefs.DEFAULT_LANGUAGE)
                ?: Prefs.DEFAULT_LANGUAGE,
            reinforceIncrement = when (
                prefs.getString(Prefs.REINFORCE_INCREMENT, Prefs.DEFAULT_REINFORCE_INCREMENT)
            ) {
                "small" -> 1
                "large" -> 10
                else -> 5
            },
            emojiKey = prefs.getBoolean(Prefs.EMOJI_KEY, Prefs.DEFAULT_EMOJI_KEY),
            numberPriority = prefs.getBoolean(
                Prefs.NUMBER_PRIORITY, Prefs.DEFAULT_NUMBER_PRIORITY,
            ),
            plainLetterAlternates = prefs.getBoolean(
                Prefs.PLAIN_LETTER_ALTERNATES, Prefs.DEFAULT_PLAIN_LETTER_ALTERNATES,
            ),
            popupColumns = popupColumns(
                prefs.getString(Prefs.POPUP_SHAPE, null),
                prefs.getBoolean(Prefs.POPUP_GRID, false),
            ),
            alternateSwipes = prefs.getBoolean(
                Prefs.ALTERNATE_SWIPES, Prefs.DEFAULT_ALTERNATE_SWIPES,
            ),
            backspaceCharSlide = prefs.getBoolean(
                Prefs.BACKSPACE_CHAR_SLIDE, Prefs.DEFAULT_BACKSPACE_CHAR_SLIDE,
            ),
            backspacePunctuationStops = prefs.getBoolean(
                Prefs.BACKSPACE_PUNCTUATION_STOPS, Prefs.DEFAULT_BACKSPACE_PUNCTUATION_STOPS,
            ),
            shiftSwapsSlides = prefs.getBoolean(Prefs.SHIFT_SWAPS_SLIDES, Prefs.DEFAULT_SHIFT_SWAPS_SLIDES),
            backspaceWholeWord = prefs.getBoolean(
                Prefs.BACKSPACE_WHOLE_WORD, Prefs.DEFAULT_BACKSPACE_WHOLE_WORD,
            ),
            backspaceUndo = prefs.getBoolean(Prefs.BACKSPACE_UNDO, Prefs.DEFAULT_BACKSPACE_UNDO),
            backspaceStepDp = prefs.getInt(
                Prefs.BACKSPACE_STEP_DP, Prefs.DEFAULT_BACKSPACE_STEP_DP,
            ).coerceIn(
                DeleteSpan.MIN_WORD_STEP_DP.toInt(),
                DeleteSpan.MAX_WORD_STEP_DP.toInt(),
            ).toFloat(),
            retypeButton = prefs.getBoolean(Prefs.RETYPE_BUTTON, Prefs.DEFAULT_RETYPE_BUTTON),
            barMenuButton = prefs.getBoolean(Prefs.BAR_MENU_BUTTON, Prefs.DEFAULT_BAR_MENU_BUTTON),
            sidePadDp = prefs.getInt(Prefs.SIDE_PAD_DP, Prefs.DEFAULT_SIDE_PAD_DP)
                .coerceIn(0, LayoutTransforms.MAX_SIDE_PAD_DP),
            homeRowSpreadPct = prefs.getInt(Prefs.HOME_ROW_SPREAD_PCT, Prefs.DEFAULT_HOME_ROW_SPREAD_PCT)
                .coerceIn(0, 100),
            bottomPadDp = prefs.getInt(Prefs.BOTTOM_PAD_DP, Prefs.DEFAULT_BOTTOM_PAD_DP)
                .coerceIn(0, LayoutTransforms.MAX_BOTTOM_PAD_DP),
            retypeButtonDp = BarMetrics.retypeDp(
                prefs.getInt(Prefs.RETYPE_BUTTON_DP, Prefs.DEFAULT_RETYPE_BUTTON_DP),
            ),
            // Clamped here as well as in the controller: the slider's bounds are what a user sees,
            // and this is the value the view is handed.
            reinforceStepDp = prefs.getInt(Prefs.REINFORCE_STEP_DP, Prefs.DEFAULT_REINFORCE_STEP_DP)
                .coerceIn(REINFORCE_STEP_MIN_DP, REINFORCE_STEP_MAX_DP).toFloat(),
            badgesWhileAdjusting = prefs.getBoolean(Prefs.BADGES_WHILE_ADJUSTING, Prefs.DEFAULT_BADGES_WHILE_ADJUSTING),
            spacebarStepDp = prefs.getInt(
                Prefs.SPACEBAR_STEP_DP, Prefs.DEFAULT_SPACEBAR_STEP_DP,
            ).coerceIn(
                SpacebarCursorController.ENTER_SLIDE_DP.toInt(),
                SpacebarCursorController.MAX_STEP_DP.toInt(),
            ).toFloat(),
            spacebarWordSlide = prefs.getBoolean(
                Prefs.SPACEBAR_WORD_SLIDE, Prefs.DEFAULT_SPACEBAR_WORD_SLIDE,
            ),
            spacelessSpace = prefs.getBoolean(
                Prefs.SPACELESS_SPACE, Prefs.DEFAULT_SPACELESS_SPACE,
            ),
            tidySpaces = prefs.getBoolean(Prefs.TIDY_SPACES, Prefs.DEFAULT_TIDY_SPACES),
            noSpaceBefore = parseNoSpaceBefore(prefs.getString(Prefs.NO_SPACE_BEFORE, null)),
            autospaceTimer = prefs.getBoolean(Prefs.AUTOSPACE_TIMER, Prefs.DEFAULT_AUTOSPACE_TIMER),
            barTextScale = BarMetrics.textScale(prefs.getInt(Prefs.BAR_TEXT_PCT, BarMetrics.TEXT_PCT_DEFAULT)),
            recentTextScale = BarMetrics.recentTextScale(
                prefs.getInt(Prefs.RECENT_TEXT_PCT, BarMetrics.RECENT_PCT_DEFAULT),
            ),
            barCompact = prefs.getBoolean(Prefs.BAR_COMPACT, Prefs.DEFAULT_BAR_COMPACT),
            barMiddleCut = prefs.getBoolean(Prefs.BAR_MIDDLE_CUT, Prefs.DEFAULT_BAR_MIDDLE_CUT),
            barSpaceBold = prefs.getBoolean(Prefs.BAR_SPACE_BOLD, Prefs.DEFAULT_BAR_SPACE_BOLD),
            barWordMarks = prefs.getBoolean(Prefs.BAR_WORD_MARKS, Prefs.DEFAULT_BAR_WORD_MARKS),
            chordLabels = prefs.getBoolean(Prefs.CHORD_LABELS, Prefs.DEFAULT_CHORD_LABELS),
            triggerCase = TriggerCase.fromPref(prefs.getString(Prefs.TRIGGER_CASE, Prefs.DEFAULT_TRIGGER_CASE)),
            deleteOnBlock = prefs.getBoolean(Prefs.DELETE_ON_BLOCK, Prefs.DEFAULT_DELETE_ON_BLOCK),
            recentSwipeReversed = prefs.getBoolean(
                Prefs.RECENT_SWIPE_REVERSED, Prefs.DEFAULT_RECENT_SWIPE_REVERSED,
            ),
            enterAction = prefs.getBoolean(Prefs.ENTER_ACTION, Prefs.DEFAULT_ENTER_ACTION),
            enterHoldSends = prefs.getBoolean(Prefs.ENTER_HOLD_SENDS, Prefs.DEFAULT_ENTER_HOLD_SENDS),
            lettersOnNewField = prefs.getBoolean(
                Prefs.LETTERS_ON_NEW_FIELD, Prefs.DEFAULT_LETTERS_ON_NEW_FIELD,
            ),
            lettersAfterSpace = prefs.getBoolean(Prefs.LETTERS_AFTER_SPACE, Prefs.DEFAULT_LETTERS_AFTER_SPACE),
            fieldKeys = prefs.getBoolean(Prefs.FIELD_KEYS, Prefs.DEFAULT_FIELD_KEYS),
            numpadForNumbers = prefs.getBoolean(Prefs.NUMPAD_FOR_NUMBERS, Prefs.DEFAULT_NUMPAD_FOR_NUMBERS),
            dateFormat = NowPreset.Kind.DATE.resolve(
                prefs.getString(Prefs.DATE_STYLE, Prefs.DEFAULT_DATE_STYLE),
                prefs.getString(Prefs.DATE_PATTERN, null),
            ),
            timeFormat = NowPreset.Kind.TIME.resolve(
                prefs.getString(Prefs.TIME_STYLE, Prefs.DEFAULT_TIME_STYLE),
                prefs.getString(Prefs.TIME_PATTERN, null),
            ),
            stampFormat = NowPreset.Kind.STAMP.resolve(
                prefs.getString(Prefs.STAMP_STYLE, Prefs.DEFAULT_STAMP_STYLE),
                prefs.getString(Prefs.STAMP_PATTERN, null),
            ),
            typingSpeed = prefs.getBoolean(Prefs.TYPING_SPEED, Prefs.DEFAULT_TYPING_SPEED),
            noPrimary = prefs.getBoolean(Prefs.NO_PRIMARY, Prefs.DEFAULT_NO_PRIMARY),
            editFromMenu = prefs.getBoolean(Prefs.EDIT_FROM_MENU, Prefs.DEFAULT_EDIT_FROM_MENU),
            doubleSpacePeriod = prefs.getBoolean(
                Prefs.DOUBLE_SPACE_PERIOD, Prefs.DEFAULT_DOUBLE_SPACE_PERIOD,
            ),
            learnPhrases = prefs.getBoolean(
                Prefs.LEARN_PHRASES, Prefs.DEFAULT_LEARN_PHRASES,
            ),
            enterAlternates = parseEnterAlternates(
                prefs.getString(Prefs.ENTER_ALTERNATES, Prefs.DEFAULT_ENTER_ALTERNATES),
            ),
            periodAlternates = parseAlternates(
                prefs.getString(Prefs.PERIOD_ALTERNATES, null), MAX_PUNCTUATION_ALTERNATES,
            ),
            commaAlternates = parseAlternates(
                prefs.getString(Prefs.COMMA_ALTERNATES, null), MAX_PUNCTUATION_ALTERNATES,
            ),
            letterAlternates = letterAlternatesFrom { prefs.getString(it, null) },
            apostropheKey = prefs.getBoolean(
                Prefs.APOSTROPHE_KEY, Prefs.DEFAULT_APOSTROPHE_KEY,
            ),
            apostropheWidthPct = prefs.getInt(Prefs.APOSTROPHE_WIDTH_PCT, Prefs.DEFAULT_APOSTROPHE_WIDTH_PCT)
                .coerceIn(50, 100),
            commaMode = punctuationMode(prefs, Prefs.COMMA_MODE, Prefs.COMMA_CUSTOM),
            commaCustom = punctuationCustom(prefs, Prefs.COMMA_CUSTOM),
            periodMode = punctuationMode(prefs, Prefs.PERIOD_MODE, Prefs.PERIOD_CUSTOM),
            periodCustom = punctuationCustom(prefs, Prefs.PERIOD_CUSTOM),
            themeMode = prefs.getString(Prefs.THEME_MODE, Prefs.DEFAULT_THEME_MODE)
                ?: Prefs.DEFAULT_THEME_MODE,
            themeColor = themePrimary(prefs),
            themeBrightness = prefs.getString(
                Prefs.THEME_BRIGHTNESS, Prefs.DEFAULT_THEME_BRIGHTNESS,
            ) ?: Prefs.DEFAULT_THEME_BRIGHTNESS,
            trailColorMode = prefs.getString(Prefs.TRAIL_COLOR, Prefs.DEFAULT_TRAIL_COLOR)
                ?: Prefs.DEFAULT_TRAIL_COLOR,
            trailStyle = TrailStyle.fromPref(prefs.getString(Prefs.TRAIL_STYLE, Prefs.DEFAULT_TRAIL_STYLE)),
            tapCalibration = prefs.getBoolean(Prefs.TAP_CALIBRATION, Prefs.DEFAULT_TAP_CALIBRATION),
            trailWidthDp = prefs.getInt(Prefs.TRAIL_WIDTH, TrailLook.WIDTH_DEFAULT)
                .coerceIn(TrailLook.WIDTH_MIN, TrailLook.WIDTH_MAX),
            trailAlphaPct = prefs.getInt(Prefs.TRAIL_ALPHA, TrailLook.ALPHA_DEFAULT)
                .coerceIn(TrailLook.ALPHA_MIN, TrailLook.ALPHA_MAX),
            pressEffect = PressEffect.fromPref(prefs.getString(Prefs.PRESS_EFFECT, Prefs.DEFAULT_PRESS_EFFECT)),
            swipeLook = SwipeLook.fromPref(prefs.getString(Prefs.SWIPE_LOOK, Prefs.DEFAULT_SWIPE_LOOK)),
            keyBorderDp = if (prefs.getBoolean(Prefs.KEY_BORDERS, Prefs.DEFAULT_KEY_BORDERS)) {
                prefs.getInt(Prefs.KEY_BORDER_WIDTH, Prefs.DEFAULT_KEY_BORDER_WIDTH)
                    .coerceIn(KeyBorder.MIN_DP, KeyBorder.MAX_DP)
            } else {
                0
            },
            edgeSwipes = EdgeSwipeBindings.parse(prefs.getString(Prefs.EDGE_SWIPES, null)),
            dictionaryGeneration = prefs.getInt(Prefs.DICT_GENERATION, 0),
            expansionGeneration = prefs.getInt(Prefs.EXPANSION_GENERATION, 0),
            barActions = prefs.getStringSet(Prefs.BAR_ACTIONS, null) ?: ActionRow.DEFAULT,
            menuActions = prefs.getStringSet(Prefs.MENU_ACTIONS, null) ?: ActionRow.DEFAULT,
            barActionOrder = ActionRow.decodeOrder(prefs.getString(Prefs.BAR_ACTIONS_ORDER, null)),
            menuActionOrder = ActionRow.decodeOrder(prefs.getString(Prefs.MENU_ACTIONS_ORDER, null)),
            nextWord = prefs.getBoolean(Prefs.NEXT_WORD, Prefs.DEFAULT_NEXT_WORD),
            smsCodes = prefs.getBoolean(Prefs.SMS_CODES, Prefs.DEFAULT_SMS_CODES),
            smsCodesAnyField = prefs.getBoolean(Prefs.SMS_CODES_ANY_FIELD, Prefs.DEFAULT_SMS_CODES_ANY_FIELD),
            contactNames = prefs.getBoolean(Prefs.CONTACT_NAMES, Prefs.DEFAULT_CONTACT_NAMES),
            recentWords = prefs.getBoolean(Prefs.RECENT_WORDS, Prefs.DEFAULT_RECENT_WORDS),
            numberRow = prefs.getBoolean(Prefs.NUMBER_ROW, Prefs.DEFAULT_NUMBER_ROW),
            numberRowGapPct = prefs.getInt(Prefs.NUMBER_ROW_GAP_PCT, Prefs.DEFAULT_NUMBER_ROW_GAP_PCT)
                .coerceIn(0, 50),
            spaceRowGapPct = prefs.getInt(Prefs.SPACE_ROW_GAP_PCT, Prefs.DEFAULT_SPACE_ROW_GAP_PCT)
                .coerceIn(0, 50),
            numberRowSizePct = prefs.getInt(Prefs.NUMBER_ROW_SIZE_PCT, Prefs.DEFAULT_NUMBER_ROW_SIZE_PCT)
                .coerceIn(50, 150),
            bottomRowSizePct = prefs.getInt(Prefs.BOTTOM_ROW_SIZE_PCT, Prefs.DEFAULT_BOTTOM_ROW_SIZE_PCT)
                .coerceIn(50, 150),
            keyGapPct = prefs.getInt(Prefs.KEY_GAP_PCT, Prefs.DEFAULT_KEY_GAP_PCT).coerceIn(0, 300),
            slipCorrection = prefs.getBoolean(Prefs.SLIP_CORRECTION, Prefs.DEFAULT_SLIP_CORRECTION),
            enabledLanguages = enabledLanguages(prefs),
            britishSpelling = prefs.getBoolean(
                Prefs.BRITISH_SPELLING, Prefs.DEFAULT_BRITISH_SPELLING,
            ),
            autoDetectLanguage = prefs.getBoolean(
                Prefs.AUTO_DETECT_LANGUAGE, Prefs.DEFAULT_AUTO_DETECT_LANGUAGE,
            ),
            syncSystemLanguage = prefs.getBoolean(
                Prefs.SYNC_SYSTEM_LANGUAGE, Prefs.DEFAULT_SYNC_SYSTEM_LANGUAGE,
            ),
            peckMode = prefs.getBoolean(Prefs.PECK_MODE, Prefs.DEFAULT_PECK_MODE),
            incognito = prefs.getBoolean(Prefs.INCOGNITO, Prefs.DEFAULT_INCOGNITO),
            keySound = prefs.getBoolean(Prefs.KEY_SOUND, Prefs.DEFAULT_KEY_SOUND),
            harperGrammar = prefs.getBoolean(Prefs.HARPER_GRAMMAR, Prefs.DEFAULT_HARPER_GRAMMAR),
            grammarAutoFix = prefs.getBoolean(Prefs.GRAMMAR_AUTOFIX, Prefs.DEFAULT_GRAMMAR_AUTOFIX),
            emojiSuggestions = prefs.getBoolean(Prefs.EMOJI_SUGGESTIONS, Prefs.DEFAULT_EMOJI_SUGGESTIONS),
            floating = prefs.getBoolean(Prefs.FLOATING, Prefs.DEFAULT_FLOATING),
            floatWidthPct = prefs.getInt(Prefs.FLOAT_WIDTH_PCT, Prefs.DEFAULT_FLOAT_WIDTH_PCT),
            floatLeftPct = prefs.getInt(Prefs.FLOAT_LEFT_PCT, Prefs.DEFAULT_FLOAT_LEFT_PCT),
            floatLiftDp = prefs.getInt(Prefs.FLOAT_LIFT_DP, Prefs.DEFAULT_FLOAT_LIFT_DP),
            editPage = EditPage.parse(prefs.getString(Prefs.EDIT_PAGE, null)),
            symbolRowLines = (1..2).flatMap { page ->
                (1..SymbolRows.ROWS).map { row -> prefs.getString(Prefs.symbolRowKey(page, row), null) }
            },
            symbolAlternates = symbolAlternatesFrom(prefs.all),
        )
        }

        private val PUNCTUATION_MODES =
            setOf("keep", "remove", "char", "text", "paste", "select_all", "emoji")

        /**
         * A char/text mode without usable custom content degrades to "keep" (never a blank key),
         * and so do unknown values from stale prefs. Shared by the comma and the period, which
         * have the same six modes and both default to "keep".
         */
        private fun punctuationMode(
            prefs: SharedPreferences,
            modeKey: String,
            customKey: String,
        ): String {
            val mode = prefs.getString(modeKey, Prefs.DEFAULT_COMMA_MODE)
                ?.takeIf { it in PUNCTUATION_MODES } ?: Prefs.DEFAULT_COMMA_MODE
            return when {
                (mode == "char" || mode == "text") &&
                    punctuationCustom(prefs, customKey).isEmpty() -> "keep"
                else -> mode
            }
        }

        private fun punctuationCustom(prefs: SharedPreferences, customKey: String): String =
            (prefs.getString(customKey, Prefs.DEFAULT_COMMA_CUSTOM) ?: "")
                .trim().take(MAX_PUNCTUATION_TEXT)

        // A short-text insertion, not a chord expansion: keep it key-sized.
        private const val MAX_PUNCTUATION_TEXT = 16

        /** Enter popup can host at most three cells (see the popup strip). */
        private const val MAX_ENTER_ALTERNATES = 3

        /**
         * Punctuation popups may be longer than enter's. Not a renderer limit (showPopup divides
         * the width by the cell count, and English "a" ships nine), but past this the cells are
         * too narrow to hit.
         */
        private const val MAX_PUNCTUATION_ALTERNATES = 8

        /**
         * The grid width a stored shape asks for, 0 for the strip. With no shape stored the older
         * on/off grid switch decides, so a grid turned on there stays a 3 x 3 grid.
         */
        fun popupColumns(shape: String?, legacyGrid: Boolean): Int = when (shape) {
            "3" -> 3
            "4" -> 4
            "5" -> 5
            null -> if (legacyGrid) 3 else 0
            else -> 0
        }

        /** A grid holds 14 around the letter at 5 x 3; #8's longest list is 10. */
        const val MAX_LETTER_ALTERNATES = 14

        /** The weight slide's step range: under 8 dp a tremor steps; over 48 a slide runs off the screen. */
        const val REINFORCE_STEP_MIN_DP = 8
        const val REINFORCE_STEP_MAX_DP = 48

        /** Above this a `?123` lead-in stops helping: the hold reads as a slow press. */
        const val CHORD_ARM_MAX_MS = 300

        /** The spacebar's reach is longer: a fast typist's thumb rests on it for a while. */
        const val SPACE_CHORD_ARM_MAX_MS = 600

        /** Every letter the user gave a list, read through [get] so a test needs no prefs. */
        fun letterAlternatesFrom(get: (String) -> String?): Map<Char, List<String>> {
            val out = HashMap<Char, List<String>>()
            // Every board's letters, not a-z alone: a Cyrillic `й` has a list too. And the
            // numbers row's digits.
            for (c in LIST_LETTERS + LIST_DIGITS) {
                val list = parseAlternates(get(Prefs.letterAlternatesKey(c)), MAX_LETTER_ALTERNATES)
                if (list.isNotEmpty()) out[c] = list
            }
            return out
        }
        /** Every symbol the user gave a list, from every stored setting; a blank one is none. */
        fun symbolAlternatesFrom(all: Map<String, *>): Map<String, List<String>> {
            val out = HashMap<String, List<String>>()
            for ((key, value) in all) {
                val symbol = Prefs.symbolOfAlternatesKey(key) ?: continue
                val list = parseAlternates(value as? String, MAX_LETTER_ALTERNATES)
                if (list.isNotEmpty()) out[symbol] = list
            }
            return out
        }

        /** The letters a list can be written for: every letter of every alphabet, once. */
        val LIST_LETTERS: List<Char> = Alphabet.ALL.flatMap { it.letters.toList() }.distinct()

        /** The numbers row's keys, in the row's order, which a list can be written for too. */
        val LIST_DIGITS: List<Char> = "1234567890".toList()

        private val DEFAULT_ENTER_ALTERNATES_LIST = listOf("?", "!", ",")

        /**
         * Space-separated symbols for enter's slide-up popup; the first is the primary (committed on
         * a straight up-slide). Whitespace-split so a literal comma is a valid symbol; capped at
         * three cells; a blank value falls back to the built-in default.
         */
        fun parseEnterAlternates(raw: String?): List<String> =
            parseAlternates(raw, MAX_ENTER_ALTERNATES).ifEmpty { DEFAULT_ENTER_ALTERNATES_LIST }

        /**
         * The no-space-before list as one string of characters, spaces dropped. Blank is the
         * default: a cleared field would otherwise leave every mark after a space.
         */
        fun parseNoSpaceBefore(raw: String?): String {
            val chars = raw.orEmpty().filterNot { it.isWhitespace() }
            return chars.ifEmpty { Prefs.DEFAULT_NO_SPACE_BEFORE }
        }

        /**
         * Whitespace-split symbol list, capped at [max]. Empty for a blank value, which every caller
         * reads as "no opinion": enter substitutes its built-in default, the punctuation keys keep
         * the layout's own list.
         */
        fun parseAlternates(raw: String?, max: Int): List<String> =
            raw.orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(max)

        /**
         * The custom-theme primary, from the hue slider. When THEME_HUE has never been written, the
         * hue comes from the THEME_COLOR picked from the retired thirteen-colour list, so no
         * keyboard changes colour on upgrade.
         */
        private fun themePrimary(prefs: SharedPreferences): Int {
            exactColor(prefs.getString(Prefs.THEME_COLOR_HEX, null))?.let { return it }
            val stored = prefs.getInt(Prefs.THEME_HUE, -1)
            val hue = if (stored in 0..360) {
                stored.toFloat()
            } else {
                KeyboardTheme.hueOf(
                    parseColorOr(prefs.getString(Prefs.THEME_COLOR, Prefs.DEFAULT_THEME_COLOR)),
                )
            }
            return KeyboardTheme.primaryForHue(hue)
        }

        private fun parseColorOr(value: String?): Int = try {
            android.graphics.Color.parseColor(value ?: Prefs.DEFAULT_THEME_COLOR)
        } catch (e: IllegalArgumentException) {
            android.graphics.Color.parseColor(Prefs.DEFAULT_THEME_COLOR)
        }

        /**
         * Enabled set in canonical order; the active language is always a member so the cycle
         * cannot strand the keyboard on a language disabled while it was active.
         */
        private fun enabledLanguages(prefs: SharedPreferences): List<String> {
            val active = prefs.getString(Prefs.LANGUAGE, Prefs.DEFAULT_LANGUAGE)
                ?: Prefs.DEFAULT_LANGUAGE
            val set = prefs.getStringSet(Prefs.ENABLED_LANGUAGES, null)
                ?: Prefs.DEFAULT_ENABLED_LANGUAGES.toSet()
            val ordered = Prefs.ALL_LANGUAGES.filter { it in set || it == active }
            return ordered.ifEmpty { listOf(active) }
        }

        private fun trailHue(prefs: SharedPreferences): Float = trailHueFor(
            prefs.getString(Prefs.TRAIL_COLOR, Prefs.DEFAULT_TRAIL_COLOR),
            prefs.getInt(Prefs.TRAIL_COLOR_CUSTOM_HUE, 200),
            prefs.getString(Prefs.TRAIL_COLOR_HEX, null),
        )

        private fun trailTone(prefs: SharedPreferences): Pair<Float, Float> = trailToneFor(
            prefs.getString(Prefs.TRAIL_COLOR, Prefs.DEFAULT_TRAIL_COLOR),
            prefs.getString(Prefs.TRAIL_COLOR_HEX, null),
        )

        /** A typed `#RRGGBB`, or null when blank or not a colour. */
        fun exactColor(hex: String?): Int? = (HexColor.parse(hex) as? HexColor.Result.Valid)?.color

        /**
         * Saturation and brightness of the trail: an exact colour keeps its own, everything else
         * is the bright tone the trail always drew. A grey or black exact colour is honoured too.
         */
        fun trailToneFor(mode: String?, hex: String?): Pair<Float, Float> {
            val c = if (mode == TRAIL_EXACT) exactColor(hex) else null
            return if (c == null) DEFAULT_TRAIL_SAT to 1f else Hsv.saturationOf(c) to Hsv.valueOf(c)
        }

        const val TRAIL_EXACT = "exact"
        const val DEFAULT_TRAIL_SAT = 0.85f

        /** Base trail hue for a trail selection; shared with the settings swatch. */
        fun trailHueFor(mode: String?, customHue: Int, hex: String? = null): Float =
            when (mode) {
                TRAIL_EXACT -> exactColor(hex)?.let { Hsv.hueOf(it) } ?: customHue.coerceIn(0, 360).toFloat()
                "red" -> 0f
                "orange" -> 30f
                "green" -> 120f
                "cyan" -> 180f
                "violet" -> 275f
                "custom" -> customHue.coerceIn(0, 360).toFloat()
                else -> 0f   // rainbow: base 0, the per-key cycling does the rest
            }
    }
}
