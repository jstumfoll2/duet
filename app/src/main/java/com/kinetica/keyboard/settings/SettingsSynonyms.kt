package com.kinetica.keyboard.settings

/**
 * The words people use for a setting that the setting is not called.
 *
 * Curated, because the useful entries are the ones no rule would produce: "dark" for the theme
 * mode, "size" for the height, "tall" and "short" for the same row, "swipe" for gesture typing.
 * A row whose title already holds the obvious word gets nothing here.
 *
 * Every term is a word a user might type, not a description of the feature, and [SettingsIndex]
 * ranks synonym hits below title and summary hits so a generous entry cannot push a better row
 * down.
 */
object SettingsSynonyms {

    /**
     * Settings with no row in `keyboard_prefs.xml` at all, so no walk of the preference
     * tree can find them.
     *
     * Both lead-ins live in [ChordSettingsActivity], which holds every chord setting on one
     * screen, and the trigger case in [ExpansionSettingsActivity], beside the triggers. They are
     * still preferences someone would search for, so the index adds them by hand. An entry here
     * with no terms is unreachable, which `SettingsSynonymsTest` pins.
     */
    val EXTRA_KEYS: List<String> = listOf(
        Prefs.CHORD_ARM_MS,
        Prefs.SPACE_CHORD_ARM_MS,
        Prefs.TRIGGER_CASE,
    )

    /** Extra words that should find the row [key], or an empty list. */
    fun termsFor(key: String): List<String> = TERMS[key] ?: emptyList()

    /** The row key of the expansions screen; it is an intent row, not a preference. */
    const val EXPANSIONS_ROW = "pref_expansions_screen"

    /** The changed-settings screen ([ChangedSettings]); its rows are built in code. */
    const val CHANGED_SCREEN = "pref_group_changed"

    /** The long-press screen; its per-letter rows are built in code and are not searchable. */
    const val LONGPRESS_GROUP = "pref_group_longpress"
    const val SYMBOL_PAGES_GROUP = "pref_group_symbol_pages"

    private val TERMS: Map<String, List<String>> = mapOf(
        EXPANSIONS_ROW to listOf(
            "expand", "expandify", "shortcut", "macro", "snippet", "abbreviation",
            "replace", "template", "autotext",
        ),
        Prefs.EDIT_PAGE to listOf(
            "arrow", "arrows", "cursor", "d-pad", "dpad", "navigation", "select", "selection", "home", "end",
        ),
        // Look
        Prefs.THEME_MODE to listOf("dark", "light", "night", "colour", "color", "material"),
        Prefs.THEME_BRIGHTNESS to listOf("dark", "light", "contrast", "dim"),
        Prefs.THEME_HUE to listOf("colour", "color", "accent", "tint"),
        Prefs.THEME_COLOR_HEX to listOf("colour", "color", "hex", "rgb", "code", "exact", "picker"),
        Prefs.LOOK_SETS to listOf(
            "night", "day", "dark mode", "dark theme", "evening", "automatic", "schedule", "two themes",
            "notte", "giorno", "tema scuro",
        ),
        Prefs.nightTwin(Prefs.THEME_MODE) to listOf("night", "dark mode", "evening", "notte", "tema scuro"),
        Prefs.TRAIL_COLOR_HEX to listOf("trail", "swipe", "hex", "rgb", "exact", "picker"),
        Prefs.TRAIL_COLOR to listOf("swipe", "gesture", "line", "path", "rainbow"),
        Prefs.TAP_CALIBRATION_SCREEN to listOf("calibrate", "accuracy", "offset", "thumb", "miss", "fat finger", "precisione"),
        Prefs.TAP_CALIBRATION to listOf("calibrate", "accuracy", "offset", "thumb", "precisione"),
        Prefs.TRAIL_WIDTH to listOf("swipe", "trail", "line", "thick", "thin", "size", "stroke"),
        Prefs.TRAIL_ALPHA to listOf("swipe", "trail", "opacity", "transparent", "alpha", "faint"),
        Prefs.TRAIL_STYLE to listOf("swipe", "trail", "glow", "neon", "dots", "comet", "sparkle", "effect"),
        Prefs.PRESS_EFFECT to listOf("tap", "press", "flash", "ripple", "sparkle", "pulse", "effect", "animation"),
        Prefs.SWIPE_LOOK to listOf("swipe", "trail", "keys", "light", "glow", "highlight"),
        "pref_backdrop_image" to listOf("wallpaper", "photo", "picture", "background", "image"),
        Prefs.BACKDROP_ALPHA to listOf("wallpaper", "photo", "picture", "transparency", "alpha", "fade"),
        Prefs.KEY_ALPHA to listOf("wallpaper", "photo", "transparency", "alpha", "see-through"),
        Prefs.KEY_BORDERS to listOf("border", "outline", "edge", "line", "keys"),
        Prefs.KEY_BORDER_WIDTH to listOf("border", "outline", "width", "thickness"),
        Prefs.ZEN_MODE to listOf("minimal", "clean", "hide", "distraction", "plain"),
        Prefs.RETYPE_CHAIN to listOf("retype", "again", "previous", "delete", "word"),
        Prefs.MOTION_SPRING to listOf("bounce", "pop", "press", "spring", "animation", "motion"),
        Prefs.MOTION_PILL to listOf("preview", "magnify", "bubble", "popup", "letter", "motion"),
        Prefs.MOTION_METER to listOf("rhythm", "meter", "vu", "cadence", "level", "pulse", "motion"),
        Prefs.VIBRATION to listOf("haptic", "buzz", "feedback"),
        Prefs.VIBRATION_INTENSITY to listOf("haptic", "buzz", "strength"),
        Prefs.KEY_SOUND to listOf("click", "audio", "noise", "feedback", "tick"),

        // Size, keys and the bar
        Prefs.KEYBOARD_HEIGHT_PCT to listOf("size", "tall", "short", "big", "small", "bigger"),
        Prefs.KEYBOARD_HEIGHT_PCT_LANDSCAPE to
            listOf("landscape", "rotate", "rotated", "sideways", "horizontal", "size", "tall"),
        Prefs.LANDSCAPE_SPLIT_GAP_PCT to
            listOf("gap", "apart", "space", "split", "landscape", "rotate", "sideways", "wider", "bigger"),
        Prefs.SPLIT_GAP_PCT to
            listOf("gap", "apart", "split", "middle", "centre", "center", "closer", "halves"),
        Prefs.LANDSCAPE_ARRANGEMENT to
            listOf("landscape", "rotate", "rotated", "sideways", "horizontal", "split", "centre", "center"),
        Prefs.BAR_ACTIONS to listOf(
            "toolbar", "shortcut", "button", "undo", "clipboard", "one handed",
            "menu", "action", "language",
        ),
        Prefs.FLOATING to listOf("float", "move", "undock", "window", "drag", "small"),
        Prefs.FLOAT_WIDTH_PCT to listOf("float", "narrow", "wide", "size"),
        Prefs.EMOJI_SUGGESTIONS to listOf("emoji", "emoticon", "smiley", "suggest", "icon"),
        Prefs.LIVE_PREVIEW to listOf("preview", "live", "while swiping", "mid swipe", "spacebar", "word"),
        Prefs.NEXT_WORD to listOf("predict", "prediction", "next word", "suggest", "autocomplete", "context"),
        Prefs.EDIT_FROM_MENU to listOf("long press", "long-press", "menu", "edit", "alternates", "accents"),
        Prefs.NO_PRIMARY to listOf("language", "languages", "mix", "multilingual", "primary", "equal", "detect"),
        Prefs.TYPING_SPEED to listOf("wpm", "speed", "words per minute", "typing speed", "fast"),
        Prefs.ENTER_ACTION to listOf("enter", "return", "search", "send", "go", "newline", "action"),
        Prefs.ENTER_HOLD_SENDS to listOf("enter", "return", "send", "hold", "newline", "chat", "action"),
        Prefs.FIELD_KEYS to listOf("email", "url", "address", "at", "@", "comma", "field", "web"),
        Prefs.NUMPAD_FOR_NUMBERS to listOf("numpad", "number pad", "numbers", "phone", "digits", "field"),
        Prefs.LETTERS_ON_NEW_FIELD to listOf("symbols", "numbers", "numpad", "page", "field", "reset", "abc"),
        Prefs.SHIFT_SWAPS_SLIDES to listOf("shift", "cursor", "delete", "word", "letter", "slide"),
        Prefs.BACKSPACE_PUNCTUATION_STOPS to listOf("link", "url", "path", "punctuation", "piece", "delete"),
        Prefs.LETTERS_AFTER_SPACE to listOf("symbols", "space", "page", "abc", "letters", "back", "return"),
        Prefs.NO_SPACE_BEFORE to listOf("punctuation", "space", "autospace", "colon", "semicolon", "exclamation", "question"),
        Prefs.BAR_TEXT_PCT to listOf("font", "text size", "size", "bigger", "larger", "suggestions", "words"),
        Prefs.RECENT_TEXT_PCT to listOf("font", "text size", "size", "bigger", "larger", "recent", "history"),
        Prefs.WIDE_ARRANGEMENT to listOf("foldable", "fold", "unfolded", "tablet", "wide", "split", "landscape"),
        Prefs.DATE_STYLE to listOf("date", "iso", "format", "today", "calendar", "yyyy-mm-dd", "shortcut"),
        Prefs.TIME_STYLE to listOf("time", "clock", "hour", "format", "24", "seconds", "shortcut"),
        Prefs.STAMP_STYLE to listOf("timestamp", "stamp", "date", "time", "iso", "log", "file name", "shortcut"),
        Prefs.SQUARE_AS_LANDSCAPE to listOf("foldable", "fold", "unfolded", "square", "landscape", "size", "height"),
        Prefs.DELETE_ON_BLOCK to listOf("block", "ban", "delete", "remove", "typo", "misspelled", "erase"),
        Prefs.TRIGGER_CASE to listOf("expansion", "expandify", "trigger", "case", "capital", "capitals", "uppercase"),
        Prefs.CHORD_LABELS to listOf("chord", "chords", "labels", "glyphs", "show", "hold", "shortcut"),
        Prefs.RECENT_SWIPE_REVERSED to listOf("scroll", "direction", "reverse", "invert", "natural", "recent", "wheel"),
        Prefs.BAR_COMPACT to listOf("spacing", "gap", "dense", "compact", "suggestions", "words", "closer"),
        Prefs.BAR_MIDDLE_CUT to listOf("ellipsis", "truncate", "long words", "middle", "cut", "ending", "elide"),
        Prefs.BAR_WORD_MARKS to listOf("mark", "icon", "plus", "unknown", "custom", "learned", "new word", "dictionary"),
        Prefs.BAR_SPACE_BOLD to listOf("bold", "highlight", "space", "typed", "literal", "first page", "commit"),
        Prefs.AUTOSPACE_TIMER to listOf("autospace", "timer", "countdown", "progress", "delay", "wait"),
        Prefs.TIDY_SPACES to listOf("space", "spaces", "double space", "compress", "quote", "autospace"),
        Prefs.NUMBER_ROW to listOf("digits", "numbers", "number row", "numeric", "1234"),
        Prefs.RECENT_WORDS to listOf("thicc", "thick", "multi-row", "rows", "history", "previous word", "topbar", "swap"),
        Prefs.MENU_ACTIONS to listOf(
            "?123", "123", "hold", "long press", "shortcut", "gear", "undo", "menu",
            "action", "popup",
        ),
        Prefs.BADGES_WHILE_ADJUSTING to listOf("badge", "rank", "dots", "tier", "weight", "clean"),
        Prefs.SUGGESTION_BAR_DP to listOf("size", "topbar", "toolbar", "candidates", "strip"),
        Prefs.HOME_ROW_SPREAD_PCT to listOf("home row", "asdf", "spread", "wider", "edge", "indent"),
        Prefs.SIDE_PAD_DP to listOf("margin", "gap", "inset", "narrow", "edge", "width"),
        Prefs.BOTTOM_PAD_DP to listOf("margin", "gap", "inset", "navigation", "thumb"),
        Prefs.DRAG_HANDLE_DP to listOf("handle", "grip", "resize"),
        Prefs.KEY_ARRANGEMENT to listOf("qwerty", "qwertz", "qzerty", "azerty", "french", "german"),
        Prefs.LAYOUT_MODE to listOf("split", "one handed", "onehanded", "thumb", "compact"),
        Prefs.PLAIN_LETTER_ALTERNATES to listOf("accent", "long press", "popup", "alternates"),
        Prefs.POPUP_SHAPE to
            listOf("grid", "square", "3x3", "4x3", "5x3", "shape", "row", "long press", "popup", "menu", "accent"),
        SYMBOL_PAGES_GROUP to listOf(
            "symbols", "numbers", "punctuation", "custom", "layout", "123", "long press", "hold", "currency",
        ),
        LONGPRESS_GROUP to listOf(
            "accent", "accents", "diacritics", "long press", "hold", "secondary", "corner", "hint",
            "popup", "symbols",
        ),
        Prefs.NUMBER_PRIORITY to listOf("digits", "number row", "top row", "swipe", "1234", "accent"),
        Prefs.EMOJI_KEY to listOf("smiley", "emoticon"),
        Prefs.APOSTROPHE_KEY to listOf("quote", "contraction"),
        Prefs.COMMA_MODE to listOf("punctuation", "remove", "rebind", "replace"),
        Prefs.COMMA_ALTERNATES to listOf("punctuation", "long press", "popup"),
        Prefs.PERIOD_MODE to listOf("full stop", "dot", "punctuation", "remove", "rebind", "replace"),
        Prefs.PERIOD_ALTERNATES to listOf("full stop", "dot", "punctuation", "long press"),
        Prefs.ENTER_ALTERNATES to listOf("return", "newline", "long press"),
        Prefs.LONG_PRESS_MS to listOf("hold", "popup", "delay", "accent"),
        Prefs.HOLD_MENU_ON_LIFT to listOf("hold", "long press", "popup", "menu", "lift", "release", "accent"),
        Prefs.SHIFT_TAP_RECASES to listOf("case", "uppercase", "lowercase", "title case", "capitals", "shift"),

        // Spacing
        Prefs.AUTOSPACE to listOf("space", "automatic", "gap between words"),
        Prefs.AUTOSPACE_DELAY_MS to listOf("space", "timing", "wait", "pause"),
        Prefs.AUTOSPACE_TAP_DELAY_MS to listOf("space", "timing", "wait", "pause", "typing"),
        Prefs.AUTOSPACE_LETTER_DELAY_MS to listOf("space", "timing", "wait", "one letter", "pecking", "single letter"),
        Prefs.AUTOSPACE_ADAPTIVE to listOf("space", "timing", "speed", "wpm", "adaptive", "fast", "slow"),
        Prefs.AUTOSPACE_RETRACT_MS to listOf("space", "undo", "take back", "timing"),
        Prefs.AUTOSPACE_TAPPED_WORDS to listOf("space", "typing", "pecking"),
        Prefs.AUTOSPACE_SMART to listOf("space", "timing", "pecking", "short words", "smart"),
        Prefs.WORD_ENDS_ON_SPACE to listOf("space", "commit", "finish"),
        Prefs.SPACELESS_SPACE to listOf("space", "no space", "compound", "join"),
        Prefs.DOUBLE_SPACE_PERIOD to listOf("space", "full stop", "period", "dot", "double", "sentence"),

        // Typing
        Prefs.AUTOCORRECT_LEVEL to listOf("correction", "spelling", "fix", "aggressive"),
        Prefs.HARPER_GRAMMAR to listOf("grammar", "harper", "proofread", "check", "fix", "sentence"),
        Prefs.GRAMMAR_AUTOFIX to listOf("grammar", "fix", "double", "repeat", "contraction", "apostrophe", "split"),
        Prefs.AUTO_CAPITALIZE to listOf("capital", "uppercase", "shift", "sentence"),
        Prefs.CAPITALIZE_I to listOf("capital", "uppercase", "pronoun", "lowercase", "english"),
        Prefs.LANGUAGE to listOf("dictionary", "locale", "keyboard language"),
        Prefs.SYNC_SYSTEM_LANGUAGE to listOf("android", "subtype", "locale", "globe", "picker"),
        Prefs.BRITISH_SPELLING to listOf("uk", "gb", "english", "colour", "spelling"),
        Prefs.ENABLED_LANGUAGES to listOf("multilingual", "bilingual", "dictionary", "locale"),
        Prefs.AUTO_DETECT_LANGUAGE to listOf("multilingual", "bilingual", "switch"),
        Prefs.REINFORCE_INCREMENT to listOf("learn", "weight", "boost", "personal"),
        Prefs.LEARN_PHRASES to listOf("bigram", "context", "pairs", "personal"),
        Prefs.PHRASE_CHIP to listOf("phrase", "completion", "sentence", "predict", "next word", "autocomplete"),
        Prefs.CONTACT_NAMES to listOf("contacts", "names", "people", "address book", "vocabulary"),
        Prefs.FIELD_LEARNING to listOf("app", "field", "chat", "email", "search", "code", "terminal", "context", "adapt", "personal"),
        Prefs.RETYPE_AVOIDS_REJECTED to listOf("retype", "again", "reject"),
        Prefs.SHAPE_TEMPLATES to listOf("shape", "path", "template", "swipe", "gesture", "personal", "learn"),
        Prefs.RETYPE_PENALTIES to listOf("retype", "mistake", "confuse", "wrong word", "penalty", "learn"),
        Prefs.SPACE_DIP to listOf("space", "spacebar", "dip", "phrase", "without lifting", "swipe", "word break"),
        Prefs.USAGE_STATS to listOf("accuracy", "statistics", "stats", "wpm", "words per minute", "speed", "count"),
        "pref_usage_screen" to listOf("accuracy", "statistics", "stats", "wpm", "words per minute", "speed", "report"),
        Prefs.FINGER_OFFSETS to listOf("offset", "finger", "thumb", "aim", "touch", "calibrate", "position"),
        Prefs.FINGER_OFFSETS_RESET_ROW to listOf("offset", "finger", "thumb", "aim", "touch", "calibrate", "clear", "forget", "reset"),
        Prefs.RETYPE_BUTTON to listOf("redo", "again", "undo", "try again"),
        Prefs.BAR_MENU_BUTTON to listOf("menu", "paste", "shortcuts", "toolbar", "actions"),
        Prefs.RETYPE_BUTTON_DP to listOf("redo", "again", "size", "width"),
        Prefs.PECK_MODE to listOf("literal", "no prediction", "raw", "typing"),
        Prefs.INCOGNITO to listOf("private", "privacy", "learning", "forget", "history"),

        // Gestures
        Prefs.ALTERNATE_SWIPES to listOf("flick", "up", "accent", "gesture"),
        Prefs.BACKSPACE_CHAR_SLIDE to listOf("delete", "slide", "erase"),
        Prefs.BACKSPACE_WHOLE_WORD to listOf("delete", "erase", "word", "undo"),
        Prefs.BACKSPACE_UNDO to listOf("delete", "undo", "swipe", "tap", "gesture"),
        Prefs.BACKSPACE_STEP_DP to listOf("delete", "slide", "erase", "speed", "sensitivity"),
        Prefs.SPACEBAR_WORD_SLIDE to listOf("cursor", "slide", "move", "arrow"),
        Prefs.SPACEBAR_STEP_DP to listOf("cursor", "slide", "speed", "sensitivity"),

        // Rows that open another screen
        "pref_chords" to listOf("shortcut", "expansion", "macro", "abbreviation", "language switch", "peck", "spacebar"),
        "pref_edge_swipes_screen" to listOf("shortcut", "edge", "border", "gesture"),
        "pref_dictionary_screen" to listOf("words", "learned", "personal", "export", "import", "blocked"),
        "pref_backup_screen" to listOf("backup", "export", "import", "restore", "undo", "snapshot", "phone", "move"),
        "pref_licenses_screen" to listOf("legal", "attribution", "open source", "credits"),
        "pref_traces_screen" to listOf("trace", "traces", "practice", "export", "record", "recording", "neural", "rerank", "dev"),
        "pref_contribute_screen" to listOf("donate", "donation", "coffee", "ko-fi", "kofi", "tip", "support"),
        CHANGED_SCREEN to listOf("reset", "default", "defaults", "restore", "undo", "factory", "modified", "changed"),
        "pref_setup_again" to listOf("setup", "set up", "wizard", "onboarding", "first run", "start over", "welcome"),
        "pref_group_learn" to listOf("help", "tutorial", "how to", "practice", "practise", "tips"),
        "pref_group_bar" to listOf("topbar", "toolbar", "candidates", "strip", "bar"),
        "pref_group_about" to listOf("info", "version", "credits", "legal", "donate"),
        "pref_group_learning" to listOf("learn", "privacy", "dictionary", "words"),

        // The two that have no row of their own
        Prefs.CHORD_ARM_MS to listOf("chord", "lead in", "timing", "delay", "shortcut"),
        Prefs.SPACE_CHORD_ARM_MS to listOf("chord", "spacebar", "space", "lead in", "timing", "delay", "shortcut"),
    )
}
