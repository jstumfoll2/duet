package com.kinetica.keyboard.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.PopupWindow
import com.kinetica.keyboard.engine.Alphabet
import com.kinetica.keyboard.engine.DecodeTrace
import com.kinetica.keyboard.engine.GestureEngine
import com.kinetica.keyboard.engine.KeyboardGeometry
import com.kinetica.keyboard.engine.KineticaConstants
import com.kinetica.keyboard.layout.Key
import com.kinetica.keyboard.layout.KeyType
import com.kinetica.keyboard.layout.KeyboardLayout
import com.kinetica.keyboard.layout.LayoutMode
import com.kinetica.keyboard.layout.LayoutMutations
import com.kinetica.keyboard.layout.LandscapeArrangement
import com.kinetica.keyboard.layout.LayoutTransforms
import com.kinetica.keyboard.layout.SymbolRows
import com.kinetica.keyboard.engine.models.StreamId
import com.kinetica.keyboard.keys.ActionRow
import com.kinetica.keyboard.keys.BackspaceController
import com.kinetica.keyboard.keys.ChordTrigger
import com.kinetica.keyboard.keys.DeleteSpan
import com.kinetica.keyboard.keys.EdgeSwipeBinding
import com.kinetica.keyboard.keys.EdgeSwipeBindings
import com.kinetica.keyboard.keys.EdgeSwipeDetector
import com.kinetica.keyboard.keys.EditPage
import com.kinetica.keyboard.keys.EditorAction
import com.kinetica.keyboard.keys.HoldRepeat
import com.kinetica.keyboard.keys.SpacebarCursorController
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The keyboard surface: a plain custom View (the framework KeyboardView is
 * deprecated), hardware-accelerated Canvas rendering.
 *
 * Two rendering layers: a static bitmap (key backgrounds and labels,
 * re-rendered only on size/layout/shift changes) plus a dynamic overlay for
 * pressed keys, hue-cycling swipe trails, and key-contact bursts. A single
 * Choreographer callback drives frames only while something animates; at rest
 * there are zero invalidations. Zen mode gates all animation at enqueue time.
 *
 * Touch routing per pointer-down: letter keys stream to the GestureEngine,
 * the spacebar and backspace go to their slide controllers, and everything
 * else dispatches as a tap on lift.
 */
class KeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Listener {
        /** Tap on a non-letter key (space, enter, shift, modes, punctuation). */
        fun onKeyTap(key: Key)

        /** Letter-key geometry changed (size or layout swap). */
        fun onGeometryChanged(geometry: KeyboardGeometry)

        /** Spacebar slide: one cursor step left (-1) or right (+1), a whole word when [byWord]. */
        fun onCursorMove(direction: Int, byWord: Boolean)

        /** Backspace deletes; [repeat] for a hold-repeat step, false for a tap. */
        fun onDeleteChar(repeat: Boolean)

        /**
         * Backspace slide staged [units] units for deletion (0 = retracted to
         * nothing), where a unit is a single character when [chars] is true and a
         * whole word otherwise. Nothing is deleted yet; the service computes the
         * span and feeds the preview back via [setDeletePreview].
         */
        fun onStageDelete(units: Int, granularity: DeleteSpan.Granularity)

        /** Backspace slide lifted with a staged span: commit its deletion. */
        fun onCommitStagedDelete()

        /** Edge-swipe shortcut output; "emoji" is a reserved value. */
        fun onEdgeSwipe(output: String)

        /** Alternate chosen from a long-press popup (plain lift = default). */
        fun onKeyAlternate(key: Key, text: String)

        /** Horizontal slide on a mode/enter key requesting a layer switch. */
        fun onModeSlide(target: KeyType)

        /** Gear selected in the ?123 hold popup: open the settings screen. */
        fun onSettingsRequested()

        /** A letter's long-press menu was held still: open its list in settings (#8). */
        fun onEditAlternates(letter: Char) = Unit

        /** A symbol page key's held menu: open its long-press list in settings (#120). */
        fun onEditSymbolAlternates(symbol: String) = Unit

        /** A different board went up: the editing page's Select ends on any other. */
        fun onBoardShown(name: String) = Unit

        /**
         * A cell of the ?123 hold menu was chosen, by its index into [modeMenuCells].
         * The bar's vocabulary, but its own list: the two surfaces hold separate sets.
         */
        fun onMenuAction(index: Int)

        /** Synchronous query: does [key] have a chord under [trigger]? */
        fun hasChord(trigger: ChordTrigger, key: Char): Boolean

        /** A resting finger was dropped at its lift; the word may want its autospace now. */
        fun onRestingFingerDropped() = Unit

        /**
         * A spacebar touch rose onto the letters at a word's start and became a stroke: the word
         * before it, if one is still in hand, ends as at a space tap.
         */
        fun onSpaceStartsWord() = Unit

        /** What [key] shows of its chord under [trigger] while the trigger is held, or null. */
        fun chordLabel(trigger: ChordTrigger, key: Char): String? = null

        /** [trigger] held [heldMs] and a chord-assigned key tapped: fire it. */
        fun onChordTriggered(trigger: ChordTrigger, key: Char, heldMs: Long)

        /** A chord key typed instead of firing, for the trace: the trigger lifted, or it moved. */
        fun onChordMissed(trigger: ChordTrigger, key: Char, reason: String) = Unit

        /** Any key-down; the service decides whether to vibrate. */
        fun onKeyPressFeedback(key: Key)

        /** A swipe crossed into a new key: the service decides whether to tick. */
        fun onSwipeKeyCrossed() = Unit

        /**
         * Spacebar tapped inside its spaceless zone: end the word, write no space. Its own
         * callback, not a flag on [onKeyTap]: only the service knows what ending a word means.
         */
        fun onSpacelessSpace()

        /** Spacebar tapped twice in quick succession: end the sentence. Sent only while the setting is on. */
        fun onDoubleSpace()

        /**
         * A word is being typed and not yet ended: a touch now adds to it. While one is, a touch
         * deep in the space-row gap stays the letter above ([TouchRules.gapTouchTypesSpace]).
         */
        fun wordInProgress(): Boolean = true
    }

    var listener: Listener? = null
    var engine: GestureEngine? = null

    /** Disables all animation work (trails, bursts) at enqueue time. */
    var zenMode = false

    /** Extra trail gate: also cleared in private (password) fields. Covers the lit keys too. */
    var trailsEnabled = true

    /** The trail, the keys a swipe crosses lit, or both. */
    var swipeLook = SwipeLook.TRAIL
        set(value) {
            if (field == value) return
            field = value
            keyWake.clear()
        }

    var trailBaseHue: Float
        get() = trailRenderer.baseHue
        set(value) {
            trailRenderer.baseHue = value
        }

    /** The line round each key in dp, 0 = off; drawn in the theme's hint colour. */
    var keyBorderDp = 0
        set(value) {
            if (field == value) return
            field = value
            updateBorderWidth()
            if (width > 0 && height > 0) renderStaticLayer()
            invalidate()
        }

    /** Saturation and value of the trail, from a typed colour or the presets'. */
    fun setTrailTone(saturation: Float, value: Float) {
        trailRenderer.saturation = saturation
        trailRenderer.value = value
        burstRenderer.saturation = saturation
        burstRenderer.value = value
        sparkRenderer.saturation = saturation
        sparkRenderer.value = value
    }

    /** How the swipe trail is drawn. */
    var trailStyle: TrailStyle
        get() = trailRenderer.style
        set(value) {
            if (trailRenderer.style == value) return
            trailRenderer.style = value
            sparkRenderer.clear()
        }

    /** A fresh trail's width, dp ([TrailLook]). */
    var trailWidthDp: Int = TrailLook.WIDTH_DEFAULT
        set(value) {
            field = value
            trailRenderer.widthScale = TrailLook.widthScale(value)
        }

    /** The trail's opacity, percent ([TrailLook]). */
    var trailAlphaPct: Int = TrailLook.ALPHA_DEFAULT
        set(value) {
            field = value
            trailRenderer.opacityPct = value
        }

    /** What a key shows when a thumb lands on it or a swipe crosses it. */
    var pressEffect: PressEffect
        get() = burstRenderer.effect
        set(value) {
            burstRenderer.effect = value
        }

    /** Arm delay for backspace hold-repeat. */
    var backspaceHoldArmMs = 500L

    /** Backspace slide stages single characters instead of whole words. */
    var backspaceCharSlide: Boolean
        get() = backspaceController.charMode
        set(value) { backspaceController.charMode = value }

    /** A word on the backspace slide stops at punctuation (Prefs.BACKSPACE_PUNCTUATION_STOPS). */
    var backspacePunctuationStops: Boolean
        get() = backspaceController.stopsAtPunctuation
        set(value) { backspaceController.stopsAtPunctuation = value }

    /**
     * A held shift swaps the space and backspace slide steps (Prefs.SHIFT_SWAPS_SLIDES, upstream
     * Kinetica 3.0). Once a step ran under it, the shift is spent: no case menu, and its lift
     * changes no case.
     */
    var shiftSwapsSlides = false
        set(value) {
            field = value
            applySlideFlip()
        }

    /** Travel per staged word on the backspace slide; lower is more sensitive. */
    var backspaceStepDp: Float
        get() = backspaceController.stepDp
        set(value) { backspaceController.stepDp = value }

    /** Travel that advances the spacebar's cursor slide by one step; lower is faster. */
    var spacebarStepDp: Float
        get() = spaceController.stepDp
        set(value) { spaceController.stepDp = value }

    /** Spacebar slide moves whole words instead of single characters. */
    var spacebarWordSlide: Boolean
        get() = spaceController.wordMode
        set(value) { spaceController.wordMode = value }

    /** A second spacebar tap inside the double-tap window ends the sentence. */
    var doubleSpacePeriod: Boolean
        get() = spaceController.doubleSpacePeriod
        set(value) { spaceController.doubleSpacePeriod = value }

    /** Left 30% of the spacebar ends the word without writing a space. */
    var spacelessSpace: Boolean
        get() = spaceController.spacelessZone
        set(value) {
            if (spaceController.spacelessZone != value) {
                spaceController.spacelessZone = value
                renderStaticLayer()
                invalidate()
            }
        }

    /** Active edge-swipe shortcut set; swapped live on preference changes. */
    var edgeSwipeBindings: EdgeSwipeBindings = EdgeSwipeBindings.DEFAULTS
        set(value) {
            field = value
            spaceController.verticalSwipeBound =
                value.outputFor("space", EdgeSwipeBinding.Direction.UP) != null ||
                value.outputFor("space", EdgeSwipeBinding.Direction.DOWN) != null
        }

    /**
     * Cells for the ?123 hold menu, ordered and filtered by the service. Empty falls back to
     * the gear, so the hold is never a dead gesture.
     */
    var modeMenuCells: List<String> = emptyList()

    /** Threshold for long-press alternates on tap-dispatched keys. */
    var longPressMs = 500L

    /**
     * The long-press menu opens at the lift of an armed hold and stays open for a tap
     * ([LiftMenu], upstream Kinetica 3.2); never elevated above the view, since a tap must reach it.
     */
    var holdMenuOnLift = false
        set(value) {
            field = value
            if (!value) liftMenu.clear()
        }

    private val liftMenu = LiftMenu()

    // A menu opened at a lift, waiting for a tap: the route and key its touch takes over.
    private var stickyPopup = false
    private var stickyRoute = ROUTE_NONE
    private var stickyKeyIdx = -1

    /** ?123 lead-in before a letter tap counts as a chord. See the interaction table. */
    var chordArmMs = CHORD_ARM_MS_DEFAULT

    /** The spacebar's own lead-in, longer: it is pressed every word. */
    var spaceChordArmMs = SPACE_CHORD_ARM_MS_DEFAULT

    var layoutMode: LayoutMode = LayoutMode.FULL
        set(value) {
            if (field != value) {
                field = value
                cancelActivePointers()
                if (width > 0 && height > 0) rebuild()
            }
        }

    /**
     * Side inset in dp, from the setting. Applied to the key block only: the background still
     * paints edge to edge, so the inset reads as a margin around the keys, not a smaller keyboard.
     *
     * Declared above the init block because rebuild reads it: InitOrderTest fails a property
     * that a running init block would read as null.
     */
    var sidePadDp: Int = 0
        set(value) {
            val clamped = value.coerceIn(0, LayoutTransforms.MAX_SIDE_PAD_DP)
            if (field == clamped) return
            field = clamped
            if (width > 0 && height > 0) rebuild()
        }

    /**
     * The landscape arrangement, or null in portrait. Only the full layout mode takes it; the
     * others keep their own projection in both orientations.
     */
    var landscapeArrangement: LandscapeArrangement? = null
        set(value) {
            if (field == value) return
            field = value
            cancelActivePointers()
            if (width > 0 && height > 0) rebuild()
        }

    /**
     * Long-press grid width in cells (#8), or 0 for the strip above the key. The strip holds
     * [STRIP_MAX_CELLS] and wraps into a second row past that.
     */
    var popupColumns: Int = 0

    /**
     * Drawn spacing between keys, percent of the stock [KEY_GAP_DP]; set by the service. Only
     * the drawing: hit areas and the decoder's geometry keep the full key rects.
     */
    var keyGapPct: Int = 100
        set(value) {
            if (field == value) return
            field = value
            keyGapPx = KEY_GAP_DP * density * value / 100f
            if (width > 0 && height > 0) rebuild()
        }

    /** Landscape split gap, percent of the view width between the halves; set by the service. */
    var landscapeSplitGapPct: Int = 0
        set(value) {
            if (field == value) return
            field = value
            if (width > 0 && height > 0 && landscapeArrangement == LandscapeArrangement.SPLIT) rebuild()
        }

    /** Gap of the Split layout mode, percent of the view width; set by the service. */
    var splitGapPct: Int = LayoutTransforms.DEFAULT_SPLIT_GAP_PCT
        set(value) {
            if (field == value) return
            field = value
            if (width > 0 && height > 0 && layoutMode == LayoutMode.SPLIT) rebuild()
        }

    /** Small dot on the spacebar while autospace is enabled. */
    var autospaceDot = false
        set(value) {
            if (field != value) {
                field = value
                renderStaticLayer()
                invalidate()
            }
        }

    /**
     * Status text at the spacebar's bottom-center (active language code, mode
     * markers); null hides it. Drawn at the 40%-alpha hint convention so it
     * reads as ambient state, not a key label. The service owns the content
     * (language is otherwise invisible until cycled).
     */
    var languageLabel: String? = null
        set(value) {
            if (field != value) {
                field = value
                renderStaticLayer()
                invalidate()
            }
        }

    /**
     * Transient text across the spacebar after a shortcut, or null. The service owns the
     * timer and this only draws it: centred at the label size, where the spacebar has no
     * label of its own, so the dot and the language code keep their places.
     */
    var spacebarNotice: String? = null
        set(value) {
            if (field != value) {
                field = value
                renderStaticLayer()
                invalidate()
            }
        }

    /**
     * The action enter runs in this field, as a word on the key (Search, Send), or null for
     * the key's own glyph. The service owns it, per field.
     */
    var enterLabel: String? = null
        set(value) {
            if (field != value) {
                field = value
                renderStaticLayer()
                invalidate()
            }
        }

    /**
     * The word a swipe in progress reads as so far, across the spacebar, or null (#140). The
     * overlay draws it, so it changes mid-swipe without redrawing every key.
     */
    var previewLabel: String? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /**
     * Words per minute at the spacebar's bottom-right, or null. The overlay draws it, not the
     * static layer, so it changes at every commit without redrawing every key.
     */
    var speedLabel: String? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** True when enter runs an action, so its hold adds [LayoutMutations.NEWLINE_ALTERNATE] as the last cell. */
    var enterNewlineCell = false

    /** Enter's hold runs the field's action, where a tap writes the newline: its cell comes first. */
    var enterActionCell = false

    private var layout: KeyboardLayout? = null

    /**
     * The page as given. [layout] is what is drawn and touched: the same, or under the landscape
     * split the numpad and editing page twice, once in each half ([LayoutTransforms.twinsPad]).
     */
    private var sourceLayout: KeyboardLayout? = null
    private val keyRects = ArrayList<RectF>()

    // The strip between the numbers row's digits and the top letter row, in view pixels, or
    // empty (top >= bottom) when the row is off or has no gap. See [letterUnderGap].
    private var numberGapTop = 0f
    /** The narrowest letter key's width, the kw unit; zero before the first layout. */
    private var letterWidthPx = 0f
    private var numberGapBottom = 0f

    // The strip between the bottom letter row and the space row, likewise. See [letterUnderGap].
    private var spaceGapTop = 0f
    private var spaceGapBottom = 0f

    private val keyInsets = ArrayList<RectF>()
    private var uppercase = false
    private var staticLayer: Bitmap? = null
    private var engineActive = false

    private val density = resources.displayMetrics.density
    private var keyGapPx = KEY_GAP_DP * density
    private val cornerPx = 7f * density

    private val trailRenderer = TrailRenderer(density)
    private val burstRenderer = BurstRenderer(density)
    private val trailLeadIn = TrailLeadIn(MAX_POINTERS, TRAIL_LEAD_IN_POINTS, density)
    private val sparkRenderer = SparkRenderer(density).also { trailRenderer.sparks = it }
    private val keyWake = KeyWake()

    /** The phone's animator duration scale, read per field and watched: 0 turns every Motion effect off. */
    var animatorScale = 1f
        set(value) {
            field = value
            keySprings.timeScale = value
            touchPills.timeScale = value
            rhythm.timeScale = value
        }

    /** The Keyboard look > Motion switches (upstream Kinetica 4.0). */
    var motion = Motion()
        set(value) {
            if (field == value) return
            field = value
            keySprings.clear()
            touchPills.clear()
            rhythm.clear()
            invalidate()
        }

    private fun motionRuns(switchOn: Boolean): Boolean = MotionGate.runs(switchOn, animatorScale, zenMode, trailsEnabled)

    private val keySprings = KeySprings()
    private val touchPills = TouchPills()
    private val pillBox = FloatArray(4)
    private val pillRect = RectF()
    private val pillEdgePx = PILL_EDGE_DP * density
    private val pillEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.BLACK
    }
    private val rhythm = RhythmMeter()
    private val meterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val meterRect = RectF()
    private var meterColor = 0

    // The thumb whose lift came last: the meter beats in its trail colour.
    private var lastLiftStream = StreamId.LEFT
    private val wakePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val wakeRect = RectF()
    private var animating = false
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            val now = SystemClock.uptimeMillis()
            val alive = trailRenderer.prune(now) or burstRenderer.prune(now) or sparkRenderer.prune(now) or
                keyWake.anyLit(now) or keySprings.anyMoving(now) or touchPills.anyMoving(now) or rhythm.alive(now)
            invalidate()
            if (alive) {
                Choreographer.getInstance().postFrameCallback(this)
            } else {
                animating = false
            }
        }
    }

    // Sized for the widest alphabet, indexed by the board's own letter codes.
    private val letterCenterX = FloatArray(Alphabet.MAX_SIZE)
    private val letterCenterY = FloatArray(Alphabet.MAX_SIZE)
    private val keyOfCode = IntArray(Alphabet.MAX_SIZE) { -1 }

    private val spaceController = SpacebarCursorController(density) { dir, byWord ->
        spendShift()
        listener?.onCursorMove(dir, byWord)
    }
    private val backspaceController = BackspaceController(
        density,
        Handler(Looper.getMainLooper()),
        onDeleteChar = { repeat -> listener?.onDeleteChar(repeat) },
        onStageUnits = { units, granularity ->
            if (units > 0) spendShift()
            listener?.onStageDelete(units, granularity)
        },
        onCommitStaged = { listener?.onCommitStagedDelete() },
    )
    private var spacePointer = -1
    private var backspacePointer = -1

    // A held arrow, word move or Del sends its key again at backspace's pace (EditPage.repeats).
    private var repeatPointer = -1
    private var repeatKey: Key? = null
    private var repeatLeft = false
    private val keyRepeat = HoldRepeat(Handler(Looper.getMainLooper())) { repeatKey?.let { listener?.onKeyTap(it) } }

    // The shift held while shiftSwapsSlides is on, or -1.
    private var shiftPointer = -1

    // A touch on shift that may turn out to be a word started low (ShiftSwipe).
    private val shiftSwipe = ShiftSwipe()

    // A touch on backspace that may be a word started on it, or part of a two-thumb word (BackspaceSwipe).
    private val backspaceSwipe = BackspaceSwipe()

    private val bgPaint = Paint()
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val specialKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val borderRect = RectF()
    private var narrowestKeySidePx = 0f

    /** Resolved color roles; the setter restains every paint and re-renders. */
    var theme: KeyboardTheme = KeyboardTheme.fromResources(context)
        set(value) {
            field = value
            applyThemePaints()
            if (width > 0 && height > 0) renderStaticLayer()
            invalidate()
        }

    /** A background image shows through: no board fill, keys at [keyAlpha]. */
    private var overBackdrop = false
    private var keyAlpha = 255

    /** Draws the board for a background image underneath, or back to its own fill. */
    fun setBackdropLook(on: Boolean, keyAlpha: Int) {
        val alpha = if (on) keyAlpha.coerceIn(0, 255) else 255
        if (on == overBackdrop && alpha == this.keyAlpha) return
        overBackdrop = on
        this.keyAlpha = alpha
        applyThemePaints()
        if (width > 0 && height > 0) renderStaticLayer()
        invalidate()
    }

    private fun applyThemePaints() {
        bgPaint.color = theme.background
        keyPaint.color = theme.key
        specialKeyPaint.color = theme.keySpecial
        // After the colours, which carry their own alpha; the image's opacity scales it.
        keyPaint.alpha = Color.alpha(theme.key) * keyAlpha / 255
        specialKeyPaint.alpha = Color.alpha(theme.keySpecial) * keyAlpha / 255
        pressedPaint.color = theme.keyPressed
        labelPaint.color = theme.keyText
        hintPaint.color = theme.keyHint
        borderPaint.color = theme.keyHint
        popupBgPaint.color = theme.popupBg
        popupSelectedPaint.color = theme.accent
        deletePreviewPaint.color = theme.keyText
        chordFillPaint.color = theme.popupBg
        chordLabelPaint.color = theme.accent
    }

    private val routeByPointer = IntArray(MAX_POINTERS) { ROUTE_NONE }
    private val downKeyByPointer = IntArray(MAX_POINTERS) { -1 }
    private val downXByPointer = FloatArray(MAX_POINTERS)
    private val downYByPointer = FloatArray(MAX_POINTERS)
    // Displacement at the furthest sample from the down point, per pointer. Read only by
    // EdgeSwipeDetector: a flick off the top row is short and curves back before the lift.
    private val peakDxByPointer = FloatArray(MAX_POINTERS)
    private val peakDyByPointer = FloatArray(MAX_POINTERS)
    private val downTimeByPointer = LongArray(MAX_POINTERS)
    private val pressedKeys = LinkedHashSet<Int>()
    // Whether another stream was down at any time during this pointer's: a resting finger is
    // one held still while the other thumb typed (TouchRules.isRestingFinger).
    private val overlappedByPointer = BooleanArray(MAX_POINTERS)
    // A numbers-row digit pressed while the other thumb was drawing a swipe.
    private val digitDuringSwipe = BooleanArray(MAX_POINTERS)
    // The digit a touch began on before it was handed to the engine, or -1.
    private val handoverFrom = IntArray(MAX_POINTERS) { -1 }

    // ------------------------------------------------------------ key popups
    //
    // One popup at a time, drawn above its anchor key and owned by one pointer: the ?123 hold
    // menu and long-press alternates. Hold detection runs on a timer so it fires mid-press;
    // 12dp of travel (the swipe threshold) cancels it, so it never steals a tap (a lift under
    // 150 ms beats the timer) or a swipe.
    //
    // A strip that would clamp onto its own row (top row, or a very short keyboard) renders in
    // a non-touchable PopupWindow above the keyboard edge, not under the thumb. Touch stays
    // view-local: PopupState.rect keeps view coordinates, so both paths select the same way.
    // The gear popup needs a lift inside its rect and never elevates (its anchor is on the
    // bottom row); a window failure falls back to the clamped canvas strip.

    private class PopupState(
        val cells: List<String>,
        val rect: RectF,
        val cellW: Float,
        var selected: Int,
        /** True: commit only when the pointer lifts inside the popup rect. */
        val requireInside: Boolean,
        /** Pointer x when the popup appeared; selection follows x only after
         *  the finger slides away from here, so a plain long-press lift
         *  commits the pre-selected default. */
        val originX: Float = 0f,
        var engaged: Boolean = false,
        /** True: the strip renders in the elevated window, not on the canvas. */
        val elevated: Boolean = false,
        /** Cell layout for the long-press grid; null for the one-row strip. */
        val grid: PopupGrid? = null,
        val cellH: Float = 0f,
        val originY: Float = 0f,
    )

    private var popup: PopupState? = null
    private var popupPointer = -1
    private var pendingHoldPid = -1
    /** When a pointer that typed into the engine last lifted; see [letterHoldAllowed]. */
    private var lastEngineUpTime = Long.MIN_VALUE / 2

    // When the spacebar last typed something: a space after the last letter ended its word.
    private var lastSpaceTime = Long.MIN_VALUE / 2
    private var pendingHoldKeyIdx = -1
    private var popupWindow: PopupWindow? = null
    private var popupStrip: PopupStripView? = null

    /** Render surface for elevated popups: draws the canvas path's strip, translated to the
     *  window's origin, so the two cannot drift apart. */
    private inner class PopupStripView(context: Context) : View(context) {
        override fun onDraw(canvas: Canvas) {
            val p = popup ?: return
            canvas.save()
            canvas.translate(-p.rect.left, -p.rect.top)
            drawPopup(canvas, p)
            canvas.restore()
        }
    }

    // ---------------------------------------------------- ?123 interactions
    //
    // Four gestures share the mode key, told apart by time and travel:
    //  tap        lift before longPressMs, <12dp travel        -> symbols
    //  slide      >=30dp travel, dominant horizontal           -> numpad
    //  hold       >=longPressMs stationary, no other key       -> gear popup
    //  chord      held >=CHORD_ARM_MS and a chord key tapped   -> its chord
    // chordArmMs (150 ms default, settable 0-300) stops a two-thumb typist who brushes ?123
    // with a letter from firing a chord. Every chord pays it as a lead-in and a letter inside
    // it types normally; it is not measured, so it is a setting. A chord consumes both
    // touches: the letter never reaches the engine and the ?123 lift switches no layer. Only
    // assigned keys chord (none by default).
    //
    // The spacebar is a trigger too, held still past spaceChordArmMs; a slide or 12dp of
    // travel ends it as one. Both decide at the chord key's lift: a key that lands while a
    // trigger is armed and has a chord there is a candidate, and fires only if the trigger is
    // still held and unmoved and the key did not travel. Otherwise it types, so a thumb that
    // leaves the trigger first loses nothing; a letter candidate stays on the gesture path for
    // that reason. A fired chord consumes the trigger's lift: no layer switch, no space.
    private var modeHoldPointer = -1
    private var modeHoldDownTime = 0L
    private var modeHoldMoved = false
    private var modeChordFired = false
    private var spaceHoldDownTime = 0L
    private var spaceHoldMoved = false
    private var spaceChordFired = false
    /** The held space was already typed when the next letter landed; see [rollSpace]. */
    private var spaceRolled = false

    // The spacebar touch landed mid-word: it cannot slide the cursor (TouchRules.locksSpaceSlide).
    private var spaceSlideLocked = false
    private val chordTriggerByPointer = arrayOfNulls<ChordTrigger>(MAX_POINTERS)
    private val holdHandler = Handler(Looper.getMainLooper())
    private val holdRunnable = Runnable { onHoldTimerFired() }

    /** Keys show their chords while `?123` or the spacebar is held still past its label delay. */
    var chordLabelsEnabled = true

    // Each key's chord label by key index while a trigger is held, built once per change so a
    // frame allocates nothing; null when none are shown.
    private var chordLabels: Array<String?>? = null
    // Whether each trigger has been held still long enough for its labels.
    private var modeLabelsDue = false
    private var spaceLabelsDue = false
    private val modeLabelRunnable = Runnable {
        modeLabelsDue = modeHoldPointer != -1 && !modeHoldMoved
        refreshChordLabels()
    }
    private val spaceLabelRunnable = Runnable {
        spaceLabelsDue = spacePointer != -1 && !spaceHoldMoved
        refreshChordLabels()
    }
    private val chordFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chordLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }

    /**
     * Labels each key from the first due trigger with a chord there, `?123` before the spacebar,
     * the order a chord key fires in. Called whenever a trigger's state changes, so letting go of
     * one leaves the other's labels up.
     */
    private fun refreshChordLabels() {
        val triggers = chordLabelTriggers(chordLabelsEnabled && modeLabelsDue, chordLabelsEnabled && spaceLabelsDue)
        val l = layout
        var labels: Array<String?>? = null
        if (triggers.isNotEmpty() && l != null) {
            val built = arrayOfNulls<String>(l.keys.size)
            var any = false
            for (i in l.keys.indices) {
                val c = l.keys[i].chordChar ?: continue
                for (trigger in triggers) {
                    built[i] = listener?.chordLabel(trigger, c) ?: continue
                    any = true
                    break
                }
            }
            if (any) labels = built
        }
        if (labels == null && chordLabels == null) return
        chordLabels = labels
        invalidate()
    }

    /** [trigger]'s hold ended or moved: its labels go, the other trigger's stay. */
    private fun dropChordLabels(trigger: ChordTrigger) {
        when (trigger) {
            ChordTrigger.MODE -> {
                holdHandler.removeCallbacks(modeLabelRunnable)
                modeLabelsDue = false
            }
            ChordTrigger.SPACE -> {
                holdHandler.removeCallbacks(spaceLabelRunnable)
                spaceLabelsDue = false
            }
        }
        refreshChordLabels()
    }

    /** Each chord's label over its key; the pressed keys draw on top, so a press still shows. */
    private fun drawChordLabels(canvas: Canvas) {
        val labels = chordLabels ?: return
        for (i in labels.indices) {
            val s = labels[i] ?: continue
            if (i !in keyInsets.indices) continue
            val inset = keyInsets[i]
            canvas.drawRoundRect(inset, cornerPx, cornerPx, chordFillPaint)
            chordLabelPaint.textSize = if (s.length > 1) inset.height() * 0.32f else inset.height() * 0.45f
            val baseline = inset.centerY() - (chordLabelPaint.descent() + chordLabelPaint.ascent()) / 2f
            canvas.drawText(s, inset.centerX(), baseline, chordLabelPaint)
        }
    }

    /** Whether holding a letter's menu still opens its list in settings (#8); off unless chosen. */
    var editFromMenu = false
    private var editPid = -1
    private var editLetter = ' '

    /** The symbol whose list the held menu opens, or null for a letter's. */
    private var editSymbol: String? = null
    private var editX = 0f
    private var editY = 0f
    private val editRunnable = Runnable {
        val pid = editPid
        editPid = -1
        if (pid == -1 || pid != popupPointer) return@Runnable
        dismissPopup()
        // The lift that follows must type nothing.
        routeByPointer[pid] = ROUTE_NONE
        val symbol = editSymbol
        if (symbol != null) listener?.onEditSymbolAlternates(symbol) else listener?.onEditAlternates(editLetter)
    }

    private fun cancelEditHold() {
        if (editPid != -1) {
            holdHandler.removeCallbacks(editRunnable)
            editPid = -1
        }
    }
    private val holdSlopPx = KineticaConstants.TAP_MAX_DISP_DP * density

    private val popupBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val popupSelectedPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // ------------------------------------------------ staged-delete preview
    //
    // The backspace slide touches the editor only at lift; until then the staged span shows
    // struck through in a chip above the backspace key. Drawn in the IME's own window, not as
    // a composing region, so it renders the same in every app: the text model is commit-only
    // and some editors drop or restyle composing spans.
    private var deletePreview: String? = null
    private val deletePreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        flags = flags or Paint.STRIKE_THRU_TEXT_FLAG
    }

    /** Staged-deletion span to preview; null hides the chip. */
    fun setDeletePreview(text: String?) {
        if (deletePreview != text) {
            deletePreview = text
            invalidate()
        }
    }

    // The tutor's ghost path (GhostPath), drawn over the letters.
    private val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val ghostDot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ghostLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val ghostPath = android.graphics.Path()

    /** The editing page's Select is on: its key is drawn pressed until it ends. */
    var selectLit = false
        set(value) {
            if (field != value) {
                field = value
                renderStaticLayer()
                invalidate()
            }
        }

    init {
        applyThemePaints()
    }

    /** Whether the board on screen is a letters page: the symbol pages and the numpad have none. */
    val showsLetters: Boolean get() = layout?.keys?.any { it.isLetter } == true

    /** The name of the board on screen: the editing page's action closes it when it is up. */
    val shownBoard: String? get() = layout?.name

    fun setKeyboardLayout(l: KeyboardLayout) {
        cancelActivePointers()
        val before = layout?.name
        sourceLayout = l
        layout = l
        if (width > 0 && height > 0) {
            rebuild()
        }
        // After the rebuild: a listener that redraws (Select's light going out) reads the new board's rects.
        if (l.name != before) listener?.onBoardShown(l.name)
    }

    /** Whether the letters are drawn as capitals: the shift the user sees; for tests. */
    internal val shiftShown: Boolean get() = uppercase

    fun setShiftUppercase(value: Boolean) {
        if (uppercase != value) {
            uppercase = value
            renderStaticLayer()
            invalidate()
        }
    }

    /** Swipe path entered a new key: cycle the trail hue and burst the key. */
    fun onEngineKeyTransition(streamId: StreamId, code: Int) {
        // Felt, not drawn: the tick does not wait on the trail, the look or zen.
        listener?.onSwipeKeyCrossed()
        if (zenMode || !trailsEnabled) return
        // Stepped with the trail hidden too: the lit keys take their colour from it.
        trailRenderer.bumpHue(streamId)
        if (code !in letterCenterX.indices) return
        val now = SystemClock.uptimeMillis()
        if (swipeLook.drawsTrail) {
            burstRenderer.spawn(letterCenterX[code], letterCenterY[code], now, trailRenderer.hueOf(streamId))
        }
        if (swipeLook.drawsKeys) keyWake.mark(keyOfCode[code], trailRenderer.hueOf(streamId), now)
        ensureAnimating()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            rebuild()
            claimEdgeGestures(w, h)
        }
    }

    /**
     * Asks the system not to read a swipe from this view's left or right edge as the back gesture.
     *
     * With gesture navigation on, the bottom row's outer keys otherwise need aiming away from the
     * edges. Unlike the side margin it costs no width, so it is always on and not a setting.
     *
     * Unverified: the platform caps the exclusion per edge (documented as 200dp), so a tall
     * keyboard may be covered only in part, and whether it applies to an IME window has not been
     * observed on a device. Asking for more than the cap is safe: the system clamps it.
     */
    private fun claimEdgeGestures(w: Int, h: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        systemGestureExclusionRects = listOf(Rect(0, 0, w, h))
        // What the system reserves for its own swipes at each edge, for a batch to compare with
        // where strokes start and where whole gestures were taken back (touch cancel-all).
        post { DecodeTrace.log { gestureInsetsLine(w, h) } }
    }

    private fun gestureInsetsLine(w: Int, h: Int): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return "  touch insets n/a"
        val insets = rootWindowInsets ?: return "  touch insets none w=$w h=$h"
        val g = insets.systemGestureInsets
        val m = insets.mandatorySystemGestureInsets
        return "  touch insets w=$w h=$h gesture=${g.left},${g.top},${g.right},${g.bottom} " +
            "mandatory=${m.left},${m.top},${m.right},${m.bottom} kwPx=${letterWidthPx.toInt()}"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        GhostPath.attach(this)
        ViewProbe.keyboard = java.lang.ref.WeakReference(this)
    }

    /**
     * Each key's centre in screen pixels, by key id ("q", "space", "shift"...). For the
     * instrumented screenshot tour only (see [ViewProbe]); call on the main thread.
     */
    fun keyCentersOnScreen(): Map<String, android.graphics.PointF> {
        val l = layout ?: return emptyMap()
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val out = LinkedHashMap<String, android.graphics.PointF>()
        for (i in l.keys.indices) {
            val r = keyRects.getOrNull(i) ?: continue
            out[l.keys[i].id] = android.graphics.PointF(loc[0] + r.centerX(), loc[1] + r.centerY())
        }
        return out
    }

    override fun onDetachedFromWindow() {
        cancelActivePointers()
        GhostPath.detach(this)
        super.onDetachedFromWindow()
    }

    private fun rebuild() {
        val src = sourceLayout ?: return
        keyRects.clear()
        keyInsets.clear()
        val w = width.toFloat()
        val h = height.toFloat()
        val sidePad = LayoutTransforms.sidePadPx(sidePadDp, density, w)
        // Split mode leaves the numpad whole (upstream Kinetica 3.0).
        val mode = LayoutTransforms.modeFor(layoutMode, src.name)
        val arrangement = landscapeArrangement
            ?.takeIf { it != LandscapeArrangement.STRETCH && mode == LayoutMode.FULL }
        // Landscape split: the numpad and the editing page whole in each half (upstream 3.3), and the
        // symbol pages split on the letters' block.
        val twinned = LayoutTransforms.twinsPad(src.name, mode, arrangement)
        val l = if (twinned) LayoutTransforms.twinPad(src) else src
        layout = l
        val letter = LayoutTransforms.blockReference(l, twinned)
        val minKeyPx = LayoutTransforms.LANDSCAPE_MIN_KEY_DP * density
        val blockPx = when {
            arrangement == null || letter == null -> 0f
            arrangement == LandscapeArrangement.SPLIT -> LayoutTransforms.splitBlockPx(
                w, sidePad, landscapeSplitGapPct / 100f, letter.w, minKeyPx,
            )
            else -> LayoutTransforms.landscapeBlockPx(w, h, sidePad, letter.w, letter.h, minKeyPx)
        }
        for (k in l.keys) {
            val rect = if (arrangement != null && blockPx > 0f) {
                LayoutTransforms.applyLandscape(k, w, h, sidePad, arrangement, blockPx, bridge = !twinned)
            } else {
                LayoutTransforms.apply(mode, k, w, h, sidePad, splitGapPct / 100f)
            }
            keyRects.add(rect)
            keyInsets.add(insetRect(rect))
        }
        measureNumberRowGap(l)
        measureSpaceRowGap(l)
        keyWake.resize(l.keys.size)
        keySprings.resize(l.keys.size)
        narrowestKeySidePx = 0f
        for (i in l.keys.indices) {
            if (l.keys[i].chromeless) continue
            val side = minOf(keyInsets[i].width(), keyInsets[i].height())
            if (side > 0f && (narrowestKeySidePx == 0f || side < narrowestKeySidePx)) narrowestKeySidePx = side
        }
        updateBorderWidth()
        buildGeometry(l)
        renderStaticLayer()
        invalidate()
    }

    private fun measureNumberRowGap(l: KeyboardLayout) {
        var digitsBottom = -1f
        var lettersTop = Float.MAX_VALUE
        for (i in l.keys.indices) {
            val k = l.keys[i]
            when {
                LayoutMutations.isNumberRowKey(k) -> digitsBottom = maxOf(digitsBottom, keyRects[i].bottom)
                k.isLetter -> lettersTop = minOf(lettersTop, keyRects[i].top)
            }
        }
        numberGapTop = digitsBottom
        numberGapBottom = if (digitsBottom >= 0f && lettersTop != Float.MAX_VALUE) lettersTop else digitsBottom
    }

    private fun measureSpaceRowGap(l: KeyboardLayout) {
        var lettersBottom = -1f
        for (i in l.keys.indices) {
            if (l.keys[i].isLetter) lettersBottom = maxOf(lettersBottom, keyRects[i].bottom)
        }
        var rowTop = Float.MAX_VALUE
        if (lettersBottom >= 0f) {
            for (i in l.keys.indices) {
                val r = keyRects[i]
                if (!l.keys[i].isLetter && r.top >= lettersBottom - 0.5f) rowTop = minOf(rowTop, r.top)
            }
        }
        spaceGapTop = lettersBottom
        spaceGapBottom = if (rowTop != Float.MAX_VALUE) rowTop else lettersBottom
    }

    /**
     * [y], or the nearest letter row when [y] lands in a gap: under the numbers row
     * ([LayoutMutations.withNumberRow]) it is the top letters' margin, so a thumb reaching high
     * for `o` types `o`; over the space row ([LayoutMutations.withSpaceRowGap]) it is the bottom
     * letters' margin, so a thumb aiming low for `b` types `b`, not a space. Neither the letter
     * keys nor the decoder's geometry move.
     */
    private fun letterUnderGap(y: Float): Float = when {
        y >= numberGapTop && y < numberGapBottom -> numberGapBottom
        y >= spaceGapTop && y < spaceGapBottom -> spaceGapTop - 0.5f
        else -> y
    }

    /**
     * The y on the space row for a touch at [touchY] deep in the space-row gap that starts a
     * word ([TouchRules.gapTouchTypesSpace]), or null when it stays the letter above.
     */
    private fun spaceUnderGap(touchX: Float, touchY: Float): Float? {
        val gap = spaceGapBottom - spaceGapTop
        if (gap <= 0f || touchY < spaceGapTop || touchY >= spaceGapBottom) return null
        val depth = (touchY - spaceGapTop) / gap
        val otherOnLetters = (0 until MAX_POINTERS).any { routeByPointer[it] == ROUTE_ENGINE }
        if (!TouchRules.gapTouchTypesSpace(depth, otherOnLetters, listener?.wordInProgress() != false)) return null
        val y = spaceGapBottom + 0.5f
        val l = layout ?: return null
        val i = keyIndexAt(touchX, y)
        if (i == -1 || l.keys[i].type != KeyType.SPACE) return null
        DecodeTrace.log { "  touch gap-space depth=${"%.2f".format(depth)}" }
        return y
    }

    /** The space-row gap's top and bottom in view pixels, equal when there is none; for tests. */
    internal fun spaceGapSpan(): Pair<Float, Float> = spaceGapTop to spaceGapBottom

    private fun buildGeometry(l: KeyboardLayout) {
        val rects = ArrayList<FloatArray>()
        val codes = ArrayList<Int>()
        var minLetterW = Float.MAX_VALUE
        keyOfCode.fill(-1)
        for (i in l.keys.indices) {
            val k = l.keys[i]
            if (!k.isLetter) continue
            val r = keyRects[i]
            rects.add(floatArrayOf(r.left, r.top, r.right, r.bottom))
            val code = k.letterCode
            codes.add(code)
            letterCenterX[code] = r.centerX()
            letterCenterY[code] = r.centerY()
            keyOfCode[code] = i
            if (r.width() < minLetterW) minLetterW = r.width()
        }
        engineActive = rects.isNotEmpty()
        letterWidthPx = if (engineActive) minLetterW else 0f
        if (!engineActive || minLetterW <= 0f) return
        // The stream-split line is the centre of the letter block, not of the view: with a side
        // inset, half the view width would put the divider off centre and misassign a thumb.
        var blockLeft = Float.MAX_VALUE
        var blockRight = 0f
        for (r in rects) {
            if (r[0] < blockLeft) blockLeft = r[0]
            if (r[2] > blockRight) blockRight = r[2]
        }
        // The main-page apostrophe key rides along under its own code, after the block
        // above was measured from the letters alone. Not a letter to the engine: it only
        // lets a swipe that went out to it and back be read as an apostrophe.
        val apos = l.keys.indexOfFirst { it.id == LayoutMutations.APOSTROPHE_KEY_ID }
        if (apos != -1 && l.alphabet.apostrophe >= 0) {
            val r = keyRects[apos]
            rects.add(floatArrayOf(r.left, r.top, r.right, r.bottom))
            codes.add(l.alphabet.apostrophe)
        }
        val letters = KeyboardGeometry.fromPx(
            minLetterW, (blockLeft + blockRight) / 2f, rects, codes.toIntArray(), l.alphabet,
        )
        // The spacebar rides along too, for a stroke that dips to it between words (SpaceDip).
        val space = l.keys.indexOfFirst { it.type == KeyType.SPACE }
        val g = if (space == -1) {
            letters
        } else {
            val r = keyRects[space]
            letters.withSpace(floatArrayOf(r.left / minLetterW, r.top / minLetterW, r.right / minLetterW, r.bottom / minLetterW))
        }
        engine?.setGeometry(g, KineticaConstants.TAP_MAX_DISP_DP * density)
        listener?.onGeometryChanged(g)
    }

    private fun renderStaticLayer() {
        if (width <= 0 || height <= 0) return
        val l = layout ?: return
        val bmp = staticLayer?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { staticLayer = it }
        val c = Canvas(bmp)
        if (overBackdrop) {
            bmp.eraseColor(Color.TRANSPARENT)
        } else {
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        }
        for (i in l.keys.indices) {
            drawKey(c, l.keys[i], keyInsets[i])
        }
    }

    private fun drawKey(c: Canvas, key: Key, inset: RectF) {
        // Chromeless keys (apostrophe) paint no background, only the glyph, so they blend in
        // Nintype-style.
        if (!key.chromeless) {
            val paint = when {
                selectLit && key.output == EditorAction.SELECT_MODE.output -> pressedPaint
                key.type == KeyType.CHAR -> keyPaint
                else -> specialKeyPaint
            }
            c.drawRoundRect(inset, cornerPx, cornerPx, paint)
            drawBorder(c, inset)
        }

        val action = if (key.type == KeyType.ENTER) enterLabel else null
        if (action != null) {
            // Shrunk to fit like the spacebar notice: an app's own label has no length bound.
            drawSpacebarNotice(c, action, inset)
        }
        val label = when {
            key.type == KeyType.SPACE -> ""
            action != null -> ""
            key.isLetter && uppercase -> key.label.uppercase()
            else -> key.label
        }
        if (label.isNotEmpty()) {
            labelPaint.textSize = if (label.length > 1) inset.height() * 0.32f else inset.height() * 0.45f
            val baseline = inset.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
            c.drawText(label, inset.centerX(), baseline, labelPaint)
        }
        key.hintChar?.let {
            // 40% alpha: visible enough to advertise the long-press default
            // without competing with the main label.
            hintPaint.alpha = 102
            hintPaint.textSize = inset.height() * 0.24f
            c.drawText(it, inset.right - 3f * density, inset.top + hintPaint.textSize + 2f * density, hintPaint)
        }
        // A line at the spaceless zone's edge, since the zone has no other visible boundary.
        // Ambient alpha, not the dot's: it is a standing affordance, not a state.
        if (key.type == KeyType.SPACE && spaceController.spacelessZone) {
            hintPaint.alpha = 102
            val edge = inset.left + inset.width() * SpacebarCursorController.SPACELESS_FRACTION
            c.drawLine(edge, inset.top + inset.height() * 0.30f, edge, inset.bottom - inset.height() * 0.30f, hintPaint)
        }
        if (key.type == KeyType.SPACE && autospaceDot) {
            hintPaint.alpha = 255
            c.drawCircle(inset.centerX(), inset.top + inset.height() * 0.22f, 2.5f * density, hintPaint)
        }
        if (key.type == KeyType.SPACE) {
            spacebarNotice?.let { drawSpacebarNotice(c, it, inset) }
            languageLabel?.let {
                // Bottom-center so it coexists with the autospace dot (top) and
                // never collides with the cursor-slide affordance. Brighter than the other
                // hints: typing a whole sentence in the wrong language went unnoticed at 40%.
                hintPaint.alpha = 170
                hintPaint.textSize = inset.height() * 0.26f
                hintPaint.textAlign = Paint.Align.CENTER
                c.drawText(it, inset.centerX(), inset.bottom - 4f * density, hintPaint)
                hintPaint.textAlign = Paint.Align.RIGHT
            }
        }
    }

    /**
     * [text] centred on the spacebar, shrunk to fit its width. Measured, unlike the key labels:
     * a notice can be a language name or a layout mode, which nothing bounds at three characters.
     */
    private fun drawSpacebarNotice(c: Canvas, text: String, inset: RectF) {
        labelPaint.textSize = inset.height() * 0.32f
        val maxW = inset.width() * 0.9f
        val w = labelPaint.measureText(text)
        if (w > maxW) labelPaint.textSize *= maxW / w
        val baseline = inset.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
        c.drawText(text, inset.centerX(), baseline, labelPaint)
    }

    /** Each lit key's edge, in the hue it was crossed in, narrowing and fading as it ages. */
    private fun drawWake(canvas: Canvas, now: Long) {
        if (!keyWake.anyLit(now)) return
        for (i in 0 until minOf(keyWake.size, keyInsets.size)) {
            val b = keyWake.lightAt(i, now)
            if (b <= 0f) continue
            val w = KeyWake.widthDp(b) * density
            val d = w / 2f
            val inset = keyInsets[i]
            wakeRect.set(inset.left + d, inset.top + d, inset.right - d, inset.bottom - d)
            wakePaint.strokeWidth = w
            wakePaint.color = Hsv.toColor(keyWake.hueOf(i), trailRenderer.saturation, trailRenderer.value)
            wakePaint.alpha = (255 * b).toInt()
            val r = (cornerPx - d).coerceAtLeast(0f)
            canvas.drawRoundRect(wakeRect, r, r, wakePaint)
        }
    }

    private fun updateBorderWidth() {
        borderPaint.strokeWidth = KeyBorder.widthPx(keyBorderDp, density, narrowestKeySidePx)
    }

    /** The key's line, inside its fill so the gap between keys is unchanged. */
    private fun drawBorder(c: Canvas, inset: RectF) {
        val w = borderPaint.strokeWidth
        if (keyBorderDp <= 0 || w <= 0f) return
        val d = KeyBorder.inset(w)
        borderRect.set(inset.left + d, inset.top + d, inset.right - d, inset.bottom - d)
        val r = (cornerPx - d).coerceAtLeast(0f)
        c.drawRoundRect(borderRect, r, r, borderPaint)
    }

    private fun insetRect(rect: RectF): RectF = RectF(
        rect.left + keyGapPx, rect.top + keyGapPx,
        rect.right - keyGapPx, rect.bottom - keyGapPx,
    )

    /**
     * Key [idx] drawn pressed at [scale] of its size round its centre, its fill at [share] of the
     * pressed alpha: a released spring key fades back into the static layer as it sinks.
     */
    private fun drawPressed(canvas: Canvas, l: KeyboardLayout, idx: Int, scale: Float, share: Float) {
        if (idx !in l.keys.indices || idx !in keyInsets.indices) return
        val key = l.keys[idx]
        if (key.chromeless) return
        // Insets are immutable between rebuilds; reusing them avoids a
        // RectF allocation on every animation frame while a key is held.
        val inset = keyInsets[idx]
        val saved = if (scale != 1f) canvas.save() else -1
        if (saved != -1) canvas.scale(scale, scale, inset.centerX(), inset.centerY())
        val fillAlpha = pressedPaint.alpha
        val textAlpha = labelPaint.alpha
        if (share < 1f) {
            pressedPaint.alpha = (fillAlpha * share).toInt()
            labelPaint.alpha = (textAlpha * share).toInt()
        }
        canvas.drawRoundRect(inset, cornerPx, cornerPx, pressedPaint)
        if (share >= 1f) drawBorder(canvas, inset)
        val label = if (key.isLetter && uppercase) key.label.uppercase() else key.label
        if (label.isNotEmpty() && key.type == KeyType.CHAR) {
            labelPaint.textSize = if (label.length > 1) inset.height() * 0.32f else inset.height() * 0.45f
            val baseline = inset.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(label, inset.centerX(), baseline, labelPaint)
        }
        pressedPaint.alpha = fillAlpha
        labelPaint.alpha = textAlpha
        if (saved != -1) canvas.restoreToCount(saved)
    }

    /** A word ended: the rhythm meter takes its beat, in the colour of the thumb that lifted last. */
    fun meterBeat() {
        if (!motionRuns(motion.meter)) return
        meterColor = Hsv.toColor(trailRenderer.hueOf(lastLiftStream), trailRenderer.saturation, trailRenderer.value)
        rhythm.beat(SystemClock.uptimeMillis())
        ensureAnimating()
    }

    /**
     * The meter's band along the spacebar's top edge, centred, as wide as the level, with a peak mark
     * either side; in the trail's colour. Not while the spacebar is held.
     */
    private fun drawMeter(canvas: Canvas, l: KeyboardLayout?, now: Long) {
        if (l == null || !motionRuns(motion.meter) || !rhythm.alive(now)) return
        val idx = l.keys.indexOfFirst { it.type == KeyType.SPACE }
        if (idx < 0 || idx !in keyInsets.indices || idx in pressedKeys) return
        val inset = keyInsets[idx]
        val full = inset.width() * METER_WIDTH_SHARE
        val cx = inset.centerX()
        val top = inset.top + METER_GAP_DP * density
        val bottom = top + METER_HEIGHT_DP * density
        val radius = METER_HEIGHT_DP * density / 2f
        meterPaint.color = meterColor
        meterPaint.alpha = METER_ALPHA
        val half = full * rhythm.shown(now) / 2f
        if (half > 0f) {
            meterRect.set(cx - half, top, cx + half, bottom)
            canvas.drawRoundRect(meterRect, radius, radius, meterPaint)
        }
        val peak = full * rhythm.peak(now) / 2f
        if (peak > radius) {
            val w = radius * 2f
            meterRect.set(cx - peak, top, cx - peak + w, bottom)
            canvas.drawRoundRect(meterRect, radius, radius, meterPaint)
            meterRect.set(cx + peak - w, top, cx + peak, bottom)
            canvas.drawRoundRect(meterRect, radius, radius, meterPaint)
        }
    }

    /** [pid]'s pill fades from now; nothing when it has none. */
    private fun liftPill(pid: Int) {
        if (!touchPills.up(pid, SystemClock.uptimeMillis())) return
        invalidate()
        ensureAnimating()
    }

    /** The pill follows [pid]; a letter key under it swaps in, any other key leaves the last letter. */
    private fun pillMove(pid: Int, x: Float, y: Float, t: Long) {
        if (!motionRuns(motion.pill)) return
        val l = layout ?: return
        val idx = keyIndexAt(x, y)
        val letter = if (idx in l.keys.indices && l.keys[idx].isLetter) idx else TouchPills.NONE
        if (touchPills.move(pid, letter, x, y, t)) {
            invalidate()
            if (touchPills.anyMoving(SystemClock.uptimeMillis())) ensureAnimating()
        }
    }

    /**
     * Each thumb's pill: the letter under it on the popup's background, magnified, over the key or
     * beside it on the top row. A swap draws the old letter fading under the new.
     */
    private fun drawPills(canvas: Canvas, l: KeyboardLayout?, now: Long) {
        if (l == null || !motionRuns(motion.pill)) return
        val bgAlpha = popupBgPaint.alpha
        val textAlpha = labelPaint.alpha
        for (i in 0 until TouchPills.SLOTS) {
            if (!touchPills.shown(i, now)) continue
            val idx = touchPills.key(i)
            if (idx !in l.keys.indices || idx !in keyRects.indices) continue
            val key = keyRects[idx]
            TouchPills.place(pillBox, touchPills.x(i), key.top, key.width(), key.height(), width.toFloat(), keyGapPx)
            pillRect.set(pillBox[0], pillBox[1], pillBox[2], pillBox[3])
            val shrink = (1f - touchPills.scale(i, now)) / 2f
            pillRect.inset(pillRect.width() * shrink, pillRect.height() * shrink)
            val a = touchPills.alpha(i, now)
            // A darker edge a dp below: the pill reads as lifted off the keys, with no blur.
            pillRect.offset(0f, pillEdgePx)
            pillEdgePaint.alpha = (PILL_EDGE_ALPHA * a).toInt()
            canvas.drawRoundRect(pillRect, cornerPx, cornerPx, pillEdgePaint)
            pillRect.offset(0f, -pillEdgePx)
            popupBgPaint.alpha = (bgAlpha * a).toInt()
            canvas.drawRoundRect(pillRect, cornerPx, cornerPx, popupBgPaint)
            val swap = touchPills.swap(i, now)
            val prior = touchPills.priorKey(i)
            if (swap < 1f && prior in l.keys.indices) drawPillLetter(canvas, l.keys[prior], a * (1f - swap), textAlpha)
            drawPillLetter(canvas, l.keys[idx], a * swap, textAlpha)
        }
        popupBgPaint.alpha = bgAlpha
        labelPaint.alpha = textAlpha
    }

    private fun drawPillLetter(canvas: Canvas, key: Key, share: Float, fullAlpha: Int) {
        if (share <= 0f) return
        val label = if (key.isLetter && uppercase) key.label.uppercase() else key.label
        labelPaint.alpha = (fullAlpha * share).toInt()
        labelPaint.textSize = if (label.length > 1) pillRect.height() * 0.32f else pillRect.height() * 0.45f
        val baseline = pillRect.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
        canvas.drawText(label, pillRect.centerX(), baseline, labelPaint)
    }

    /** [idx] is down: drawn pressed, and with the spring on it pops. */
    private fun pressKey(idx: Int) {
        if (!pressedKeys.add(idx) || !motionRuns(motion.spring)) return
        keySprings.press(idx, SystemClock.uptimeMillis())
        ensureAnimating()
    }

    /** [idx] is up: a springing key sinks back from where it was. */
    private fun releaseKey(idx: Int) {
        if (!pressedKeys.remove(idx)) return
        keySprings.release(idx, SystemClock.uptimeMillis())
        if (keySprings.settling(idx, SystemClock.uptimeMillis())) ensureAnimating()
    }

    override fun onDraw(canvas: Canvas) {
        staticLayer?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        drawChordLabels(canvas)
        val l = layout
        val springs = motionRuns(motion.spring)
        val now = SystemClock.uptimeMillis()
        if (pressedKeys.isNotEmpty() && l != null) {
            for (idx in pressedKeys) drawPressed(canvas, l, idx, if (springs) keySprings.scale(idx, now) else 1f, 1f)
        }
        if (springs && l != null && keySprings.anyMoving(now)) {
            for (idx in 0 until minOf(keySprings.size, l.keys.size)) {
                if (idx in pressedKeys || !keySprings.settling(idx, now)) continue
                drawPressed(canvas, l, idx, keySprings.scale(idx, now), keySprings.held(idx, now))
            }
        }
        if (!zenMode) {
            drawWake(canvas, now)
            if (swipeLook.drawsTrail) {
                sparkRenderer.draw(canvas, now)
                trailRenderer.draw(canvas, now)
                burstRenderer.draw(canvas, now)
            }
            drawPills(canvas, l, now)
            drawMeter(canvas, l, now)
        }
        drawSpeed(canvas)
        drawPreview(canvas)
        drawGhost(canvas)
        popup?.let { if (!it.elevated) drawPopup(canvas, it) }
        deletePreview?.let { drawDeletePreview(canvas, it) }
    }

    /** The live word across the spacebar's free middle; not while a notice is there. */
    private fun drawPreview(canvas: Canvas) {
        val text = previewLabel ?: return
        if (spacebarNotice != null) return
        val l = layout ?: return
        val idx = l.keys.indexOfFirst { it.type == KeyType.SPACE }
        if (idx < 0 || idx !in keyInsets.indices) return
        drawSpacebarNotice(canvas, text, keyInsets[idx])
    }

    /** The speed in the spacebar's free corner; not while it is held or a notice covers it. */
    private fun drawSpeed(canvas: Canvas) {
        val text = speedLabel ?: return
        if (spacebarNotice != null) return
        val l = layout ?: return
        val idx = l.keys.indexOfFirst { it.type == KeyType.SPACE }
        if (idx < 0 || idx !in keyInsets.indices || idx in pressedKeys) return
        val inset = keyInsets[idx]
        hintPaint.alpha = 102
        hintPaint.textSize = inset.height() * 0.22f
        hintPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(text, inset.right - 6f * density, inset.bottom - 4f * density, hintPaint)
    }

    /**
     * The tutor's word drawn over the letters, one colour per thumb and numbered in writing
     * order, a tap as a ring; only while the letters are on screen.
     */
    private fun drawGhost(canvas: Canvas) {
        val strokes = GhostPath.strokes
        // The tutor's words are English, so its ghost is drawn on a Latin board only.
        if (strokes.isEmpty() || !engineActive || layout?.alphabet != Alphabet.LATIN) return
        ghostPaint.strokeWidth = 5f * density
        ghostLabel.textSize = 9f * density
        for ((i, s) in strokes.withIndex()) {
            val pts = s.letters.mapNotNull { c ->
                val code = Alphabet.LATIN.codeOf(c)
                if (code in 0 until Alphabet.LETTERS) letterCenterX[code] to letterCenterY[code] else null
            }
            if (pts.isEmpty()) continue
            val color = if (s.left) theme.accent else theme.suggestionPrimary
            ghostPaint.color = color
            // Faint, so the letter reads through it.
            ghostPaint.alpha = 90
            if (pts.size == 1) {
                canvas.drawCircle(pts[0].first, pts[0].second, 9f * density, ghostPaint)
            } else {
                ghostPath.reset()
                ghostPath.moveTo(pts[0].first, pts[0].second)
                for (p in pts.drop(1)) ghostPath.lineTo(p.first, p.second)
                canvas.drawPath(ghostPath, ghostPaint)
            }
            // The order badge beside the first key, up and left, never on its letter.
            val bx = pts[0].first - 12f * density
            val by = pts[0].second - 12f * density
            ghostDot.color = color
            canvas.drawCircle(bx, by, 6f * density, ghostDot)
            ghostLabel.color = theme.background
            val base = by - (ghostLabel.descent() + ghostLabel.ascent()) / 2f
            canvas.drawText("${i + 1}", bx, base, ghostLabel)
        }
    }


    private fun drawDeletePreview(canvas: Canvas, text: String) {
        val l = layout ?: return
        var anchor: RectF? = null
        for (i in l.keys.indices) {
            if (l.keys[i].type == KeyType.BACKSPACE) {
                anchor = keyRects[i]
                break
            }
        }
        val a = anchor ?: return
        val margin = 4f * density
        val pad = 10f * density
        val h = maxOf(a.height() * 0.8f, 40f * density)
        deletePreviewPaint.textSize = h * 0.42f
        // Newlines flatten so the chip stays one line; the head ellipsizes
        // because the words nearest the cursor (span tail) matter most.
        var shown = text.replace('\n', '⏎')
        val maxW = width - 2f * margin - 2f * pad
        if (deletePreviewPaint.measureText(shown) > maxW) {
            while (shown.length > 1 && deletePreviewPaint.measureText("…$shown") > maxW) {
                shown = shown.substring(1)
            }
            shown = "…$shown"
        }
        val w = deletePreviewPaint.measureText(shown) + 2f * pad
        val right = minOf(a.right, width - margin)
        val left = maxOf(margin, right - w)
        val top = maxOf(margin, a.top - h - 8f * density)
        val rect = RectF(left, top, left + w, top + h)
        canvas.drawRoundRect(rect, cornerPx, cornerPx, popupBgPaint)
        val baseline = rect.centerY() - (deletePreviewPaint.descent() + deletePreviewPaint.ascent()) / 2f
        canvas.drawText(shown, rect.centerX(), baseline, deletePreviewPaint)
    }

    private fun drawPopup(canvas: Canvas, p: PopupState) {
        val g = p.grid
        if (g != null) {
            drawPopupGrid(canvas, p, g)
            return
        }
        canvas.drawRoundRect(p.rect, cornerPx, cornerPx, popupBgPaint)
        labelPaint.textSize = p.rect.height() * 0.45f
        val baseline = p.rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) / 2f
        for (i in p.cells.indices) {
            val cx = p.rect.left + p.cellW * (i + 0.5f)
            if (i == p.selected) {
                val inset = 2f * density
                canvas.drawRoundRect(
                    p.rect.left + p.cellW * i + inset, p.rect.top + inset,
                    p.rect.left + p.cellW * (i + 1) - inset, p.rect.bottom - inset,
                    cornerPx, cornerPx, popupSelectedPaint,
                )
            }
            canvas.drawText(p.cells[i], cx, baseline, labelPaint)
        }
    }

    /** Each filled cell on its own background, so a partial row reads as a shape, not a hole. */
    private fun drawPopupGrid(canvas: Canvas, p: PopupState, g: PopupGrid) {
        labelPaint.textSize = p.cellH * 0.45f
        val inset = 2f * density
        val gap = 1f * density
        for (i in p.cells.indices) {
            val l = p.rect.left + p.cellW * g.colOf(i)
            val t = p.rect.top + p.cellH * g.rowOf(i)
            canvas.drawRoundRect(
                l + gap, t + gap, l + p.cellW - gap, t + p.cellH - gap,
                cornerPx, cornerPx, popupBgPaint,
            )
            if (i == p.selected) {
                canvas.drawRoundRect(
                    l + inset, t + inset, l + p.cellW - inset, t + p.cellH - inset,
                    cornerPx, cornerPx, popupSelectedPaint,
                )
            }
            val baseline = t + p.cellH / 2f - (labelPaint.descent() + labelPaint.ascent()) / 2f
            canvas.drawText(p.cells[i], l + p.cellW / 2f, baseline, labelPaint)
        }
    }

    private fun ensureAnimating() {
        if (zenMode || animating) return
        animating = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    // ------------------------------------------------------------- touch

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = ev.actionIndex
                val pid = ev.getPointerId(idx)
                if (pid in 0 until MAX_POINTERS) {
                    handleDown(pid, ev.getX(idx), ev.getY(idx), ev.eventTime)
                }
            }
            MotionEvent.ACTION_MOVE -> handleMove(ev)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = ev.actionIndex
                val pid = ev.getPointerId(idx)
                if (pid in 0 until MAX_POINTERS) {
                    // Android 13+ lifts a touch it has judged accidental (a palm, the edge of the
                    // other thumb) with FLAG_CANCELED: its whole stroke must be undone, not typed.
                    // Older releases never set the flag.
                    if ((ev.flags and MotionEvent.FLAG_CANCELED) != 0) {
                        cancelPointer(pid, ev.eventTime)
                    } else {
                        handleUp(pid, ev.getX(idx), ev.getY(idx), ev.eventTime)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                // The system took the whole gesture back (a back swipe from the screen edge, a
                // palm, a window on top): every thumb's stroke is dropped. Logged with where each
                // pointer was, so a batch can tell this from touches the phone never delivered.
                DecodeTrace.log { cancelLine(ev) }
                cancelActivePointers()
            }
        }
        return true
    }

    private fun cancelLine(ev: MotionEvent): String {
        val sb = StringBuilder("  touch cancel-all pointers=").append(ev.pointerCount)
        for (i in 0 until ev.pointerCount) {
            val pid = ev.getPointerId(i)
            val route = if (pid in 0 until MAX_POINTERS) routeByPointer[pid] else -1
            sb.append(' ').append(pid).append('@').append(tracePos(ev.getX(i), ev.getY(i)))
                .append(" route=").append(route)
        }
        return sb.toString()
    }

    private fun handleDown(pid: Int, touchX: Float, touchY: Float, t: Long) {
        val l = layout ?: return
        if (stickyPopup && takeStickyTouch(pid, touchX, touchY)) return
        val spaceY = spaceUnderGap(touchX, touchY)
        val y = spaceY ?: letterUnderGap(touchY)
        var x = touchX
        var keyIdx = keyIndexAt(x, y)
        if (keyIdx == -1) {
            keyIdx = edgeLetterAt(x, y)
            // The engine starts a stream only on a letter's rect, so the first sample moves onto
            // the key's near edge; every later sample is where the thumb really is.
            if (keyIdx != -1) {
                val r = keyRects[keyIdx]
                x = x.coerceIn(r.left, r.right - 1f)
                DecodeTrace.log { "  touch edge-start key=${l.keys[keyIdx].output} gap=${((touchX - x) / letterWidthPx).fmtKw()}kw" }
            } else if (engineActive) {
                // Upstream 3.0 snaps a touch in the split gap or a row's open end to the nearest
                // letter; Duet drops it. Logged so a batch can count how often that happens (#114).
                val near = engine?.letterNear(x, y) ?: -1
                if (near != -1) {
                    DecodeTrace.log {
                        "  touch nokey near=${keyOfCode.getOrNull(near)?.let { l.keys.getOrNull(it)?.output }} " +
                            "at=${tracePos(touchX, touchY)}"
                    }
                }
            }
        }
        downKeyByPointer[pid] = keyIdx
        downXByPointer[pid] = x
        downYByPointer[pid] = y
        peakDxByPointer[pid] = 0f
        peakDyByPointer[pid] = 0f
        downTimeByPointer[pid] = t
        val key = if (keyIdx != -1) l.keys[keyIdx] else null
        overlappedByPointer[pid] = false
        handoverFrom[pid] = -1
        val fromNumberRow = key != null && LayoutMutations.isNumberRowKey(key)
        digitDuringSwipe[pid] = fromNumberRow && engine?.otherSwipeCommitted(pid) == true

        if (TouchRules.ignoresExtraFinger(key?.isLetter == true, engineActive && engine?.atCapacity() == true)) {
            routeByPointer[pid] = ROUTE_NONE
            downKeyByPointer[pid] = -1
            DecodeTrace.log { "  touch ignored reason=extra-finger key=${key?.output}" }
            return
        }

        if (key != null) listener?.onKeyPressFeedback(key)

        // The symbol pages arm from their page key, as the letters do from ?123.
        if ((key?.type == KeyType.MODE_SYMBOLS || key?.type == KeyType.MODE_SYMBOLS2) && modeHoldPointer == -1) {
            modeHoldPointer = pid
            modeHoldDownTime = t
            modeHoldMoved = false
            modeChordFired = false
            if (chordLabelsEnabled) {
                holdHandler.postDelayed(modeLabelRunnable, maxOf(chordArmMs, CHORD_LABEL_MIN_DELAY_MS))
            }
        }

        // Decided here, fired or typed at the lift: see the interaction table.
        val chord = key?.chordChar?.let { c ->
            armedTriggers(t).firstOrNull { listener?.hasChord(it, c) == true }
        }
        chordTriggerByPointer[pid] = chord
        if (chord == null && key?.isLetter == true) rollSpace(pid, t)
        routeByPointer[pid] = when {
            // The engine never takes a symbol or a digit, so those wait for their lift here.
            chord != null && key?.isLetter != true -> ROUTE_CHORD
            engineActive && engine?.onPointerDown(pid, x, y, t) == true -> {
                markOverlap(pid)
                val stream = engine?.streamIdOf(pid)
                if (stream != null && !zenMode && trailsEnabled && chord == null) {
                    trailRenderer.startStream(stream)
                    trailLeadIn.begin(pid, x, y, t)
                    // The board's own letter code: a Cyrillic key's char minus 'a' runs past the array.
                    val code = key?.letterCode?.takeIf { it in letterCenterX.indices }
                    if (code != null) {
                        if (swipeLook.drawsTrail) {
                            burstRenderer.spawn(letterCenterX[code], letterCenterY[code], t, trailRenderer.hueOf(stream))
                        }
                        if (swipeLook.drawsKeys) keyWake.mark(keyOfCode[code], trailRenderer.hueOf(stream), t)
                        ensureAnimating()
                    }
                }
                if (key?.isLetter == true && motionRuns(motion.pill) && touchPills.down(pid, keyIdx, x, y, t)) invalidate()
                ROUTE_ENGINE
            }
            chord != null -> ROUTE_CHORD
            key?.type == KeyType.SPACE && spacePointer == -1 -> {
                spacePointer = pid
                spaceHoldDownTime = t
                spaceHoldMoved = false
                spaceChordFired = false
                spaceRolled = false
                spaceSlideLocked = TouchRules.locksSpaceSlide(
                    otherSwiping = (0 until MAX_POINTERS).any { it != pid && routeByPointer[it] == ROUTE_ENGINE },
                    sinceLetterLiftMs = t - lastEngineUpTime,
                    spacedSinceLetter = lastSpaceTime > lastEngineUpTime,
                )
                if (spaceSlideLocked) DecodeTrace.log { "  space slide locked mid-word since=${t - lastEngineUpTime}ms" }
                val r = keyRects.getOrNull(keyIdx)
                spaceController.onDown(x, r?.left ?: 0f, r?.width() ?: 0f, spaceSlideLocked, y)
                if (chordLabelsEnabled) {
                    holdHandler.postDelayed(spaceLabelRunnable, maxOf(spaceChordArmMs, SPACE_LABEL_MIN_DELAY_MS))
                }
                ROUTE_SPACE
            }
            key?.type == KeyType.BACKSPACE && backspacePointer == -1 -> {
                backspacePointer = pid
                backspaceController.onDown(x, backspaceHoldArmMs, t)
                val locked = BackspaceSwipe.locks(
                    otherSwiping = (0 until MAX_POINTERS).any { it != pid && routeByPointer[it] == ROUTE_ENGINE },
                    sinceLetterLiftMs = t - lastEngineUpTime,
                )
                backspaceSwipe.begin(pid, x, y, t, locked)
                if (locked) DecodeTrace.log { "  backspace slide locked mid-word since=${t - lastEngineUpTime}ms" }
                ROUTE_BACKSPACE
            }
            key?.type == KeyType.CHAR && EditPage.repeats(key.output) && repeatPointer == -1 -> {
                repeatPointer = pid
                repeatKey = key
                repeatLeft = false
                keyRepeat.onDown(backspaceHoldArmMs)
                ROUTE_REPEAT
            }
            else -> ROUTE_SPECIAL
        }
        // Every landing, with where it was and what took it: a touch the phone delivered shows
        // here even when it types nothing, so "my thumb did not register" can be told apart from
        // a touch the system never passed on (no line at all).
        DecodeTrace.log {
            "  touch down pid=$pid at=${tracePos(touchX, touchY)} key=${key?.output ?: "-"} route=${routeByPointer[pid]}"
        }
        if (key?.type == KeyType.SHIFT && routeByPointer[pid] == ROUTE_SPECIAL && engineActive) {
            shiftSwipe.begin(pid, x, y, t)
        }
        if (shiftSwapsSlides && key?.type == KeyType.SHIFT && routeByPointer[pid] == ROUTE_SPECIAL && shiftPointer == -1) {
            shiftPointer = pid
            applySlideFlip()
        }
        // A second thumb landing mid-hold means the first is parked inside a word, not asking
        // for its accents: the menu would cancel that thumb's letters.
        if (pendingHoldPid != -1 && pendingHoldPid != pid && routeByPointer[pendingHoldPid] == ROUTE_ENGINE) {
            cancelHold()
        }
        val holdCapable = key != null &&
            (key.type == KeyType.MODE_SYMBOLS || key.alternates.isNotEmpty()) &&
            (routeByPointer[pid] != ROUTE_ENGINE || letterHoldAllowed(pid, t))
        // A chord candidate's own menu would open mid-chord and cancel the key.
        if (holdCapable && chord == null && popup == null && pendingHoldPid == -1) {
            scheduleHold(pid, keyIdx)
        }
        if (keyIdx != -1) {
            pressKey(keyIdx)
            invalidate()
        }
    }

    /** Marks [pid] and every other stream as having shared the keys, when another is down. */
    private fun markOverlap(pid: Int) {
        if (engine?.otherTracking(pid) != true) return
        overlappedByPointer[pid] = true
        for (q in 0 until MAX_POINTERS) if (routeByPointer[q] == ROUTE_ENGINE) overlappedByPointer[q] = true
    }

    /**
     * A touch that began on a numbers-row digit and has slid onto a letter starts its swipe
     * there, as if it had landed on that letter.
     */
    private fun maybeHandOverDigit(pid: Int, x: Float, y: Float, t: Long) {
        if (routeByPointer[pid] != ROUTE_SPECIAL || !engineActive) return
        val from = keyAtDown(pid) ?: return
        if (!LayoutMutations.isNumberRowKey(from)) return
        // A swipe down bound on the digit is the user's, and the handover would take it.
        if (edgeSwipeBindings.outputFor(from, EdgeSwipeBinding.Direction.DOWN) != null) return
        val l = layout ?: return
        val idx = keyIndexAt(x, y)
        val onLetter = idx in l.keys.indices && l.keys[idx].isLetter
        val dx = x - downXByPointer[pid]
        val dy = y - downYByPointer[pid]
        if (!TouchRules.handsOverToSwipe(LayoutMutations.isNumberRowKey(from), dx * dx + dy * dy, holdSlopPx * holdSlopPx, onLetter)) return
        if (engine?.onPointerDown(pid, x, y, t) != true) return
        if (pid == pendingHoldPid) cancelHold()
        releaseKey(downKeyByPointer[pid])
        pressKey(idx)
        invalidate()
        DecodeTrace.log { "  touch handover from=${from.output} to=${l.keys[idx].output}" }
        routeByPointer[pid] = ROUTE_ENGINE
        handoverFrom[pid] = downKeyByPointer[pid]
        downKeyByPointer[pid] = idx
        downXByPointer[pid] = x
        downYByPointer[pid] = y
        peakDxByPointer[pid] = 0f
        peakDyByPointer[pid] = 0f
        downTimeByPointer[pid] = t
        digitDuringSwipe[pid] = false
        markOverlap(pid)
        engine?.streamIdOf(pid)?.let {
            if (!zenMode && trailsEnabled) {
                trailRenderer.startStream(it)
                trailLeadIn.begin(pid, x, y, t)
            }
        }
    }

    /**
     * A touch that began on shift and went on across the letters is a word started low, not a
     * case flick ([ShiftSwipe]): it becomes a stroke from the first letter it reached, with the
     * samples since replayed, so the word is typed and the word before it keeps its case.
     */
    private fun maybeHandOverShift(pid: Int, x: Float, y: Float, t: Long) {
        if (!shiftSwipe.isTracking(pid) || routeByPointer[pid] != ROUTE_SPECIAL || !engineActive) return
        val l = layout ?: return
        val idx = keyIndexAt(x, y)
        val onLetter = idx in l.keys.indices && l.keys[idx].isLetter
        if (!shiftSwipe.onMove(pid, x, y, t, idx, onLetter, letterWidthPx)) return
        val stroke = shiftSwipe.stroke()
        if (!replayStroke(pid, stroke)) return
        shiftSwipe.end(pid)
        if (pid == shiftPointer) {
            shiftPointer = -1
            applySlideFlip()
        }
        finishHandover(pid, stroke, idx, "shift")
    }

    /**
     * A touch on backspace that was refused as a slide ([BackspaceSwipe]) and reached a letter is
     * a word that started on backspace: it becomes a stroke from its first letter, like shift's.
     */
    private fun moveBackspace(pid: Int, x: Float, y: Float, t: Long) {
        if (!backspaceSwipe.isTracking(pid)) {
            backspaceController.onMove(x, t)
            return
        }
        val l = layout
        val idx = keyIndexAt(x, y)
        val onLetter = l != null && idx in l.keys.indices && l.keys[idx].isLetter
        val wasRefused = backspaceSwipe.refusal != null
        val verdict = backspaceSwipe.onMove(
            pid, x, y, t, idx, onLetter, letterWidthPx, holdSlopPx, backspaceController.staging,
        )
        if (!wasRefused && backspaceSwipe.refusal != null) {
            // Drops anything staged and the hold-repeat; the lift is then decided here.
            backspaceController.cancel()
            DecodeTrace.log {
                "  backspace slide refused reason=${backspaceSwipe.refusal} " +
                    "d=${((downXByPointer[pid] - x) / letterWidthPx.coerceAtLeast(1f)).fmtKw()}," +
                    "${((y - downYByPointer[pid]) / letterWidthPx.coerceAtLeast(1f)).fmtKw()}kw"
            }
        }
        when (verdict) {
            BackspaceSwipe.Verdict.SLIDE -> backspaceController.onMove(x, t)
            BackspaceSwipe.Verdict.REFUSED -> Unit
            BackspaceSwipe.Verdict.HANDOVER -> if (engineActive && l != null) {
                val stroke = backspaceSwipe.stroke()
                if (!replayStroke(pid, stroke)) return
                backspaceSwipe.end(pid)
                backspacePointer = -1
                finishHandover(pid, stroke, idx, "backspace")
            }
        }
    }

    /** Starts [pid] in the engine at the stroke's first sample and replays the rest; false if refused. */
    private fun replayStroke(pid: Int, stroke: List<Triple<Float, Float, Long>>): Boolean {
        val first = stroke.firstOrNull() ?: return false
        val e = engine ?: return false
        if (!e.onPointerDown(pid, first.first, first.second, first.third)) return false
        for (i in 1 until stroke.size) e.onPointerMove(pid, stroke[i].first, stroke[i].second, stroke[i].third)
        return true
    }

    /** Moves [pid], already replayed into the engine, from the key it landed on to the engine route. */
    private fun finishHandover(pid: Int, stroke: List<Triple<Float, Float, Long>>, idx: Int, from: String) {
        val l = layout ?: return
        val first = stroke.first()
        if (pid == pendingHoldPid) cancelHold()
        if (pid == popupPointer) dismissPopup()
        val startKey = keyIndexAt(first.first, first.second).takeIf { it != -1 } ?: idx
        releaseKey(downKeyByPointer[pid])
        pressKey(idx)
        invalidate()
        DecodeTrace.log {
            "  touch handover from=$from to=${l.keys.getOrNull(idx)?.output} start=${l.keys.getOrNull(startKey)?.output} samples=${stroke.size}"
        }
        routeByPointer[pid] = ROUTE_ENGINE
        handoverFrom[pid] = -1
        downKeyByPointer[pid] = startKey
        downXByPointer[pid] = first.first
        downYByPointer[pid] = first.second
        peakDxByPointer[pid] = 0f
        peakDyByPointer[pid] = 0f
        downTimeByPointer[pid] = first.third
        markOverlap(pid)
        engine?.streamIdOf(pid)?.let {
            if (!zenMode && trailsEnabled) {
                trailRenderer.startStream(it)
                trailLeadIn.begin(pid, first.first, first.second, first.third)
            }
        }
    }

    /**
     * A mid-word spacebar touch that moved well onto a letter becomes a stroke of the word, as a
     * digit does above: the thumb landed low, and its letters belong to the word.
     */
    private fun maybeHandOverSpace(pid: Int, x: Float, y: Float, t: Long) {
        if (routeByPointer[pid] != ROUTE_SPACE || pid != spacePointer || !engineActive) return
        if (spaceChordFired) return
        val l = layout ?: return
        val idx = keyIndexAt(x, y)
        val onLetter = idx in l.keys.indices && l.keys[idx].isLetter
        val dx = x - downXByPointer[pid]
        val dy = y - downYByPointer[pid]
        val travel = kotlin.math.sqrt(dx * dx + dy * dy)
        val rose = -dy > kotlin.math.abs(dx)
        if (!TouchRules.spaceHandsOverToSwipe(
                spaceSlideLocked, travel, spaceController.driftLimitPx(), onLetter, rose, spaceController.sliding,
            )
        ) {
            return
        }
        // A roll already typed this touch's space, so it lifts as whatever the engine makes of it.
        val rolled = spaceRolled
        // At a word's start the touch still ends the word before it, as the space it began as.
        if (!spaceSlideLocked && !rolled) {
            lastSpaceTime = t
            listener?.onSpaceStartsWord()
        }
        val spaced = !spaceSlideLocked || rolled
        if (engine?.onPointerDown(pid, x, y, t) != true) return
        spaceController.consume()
        spacePointer = -1
        spaceHoldMoved = false
        spaceSlideLocked = false
        spaceRolled = false
        dropChordLabels(ChordTrigger.SPACE)
        releaseKey(downKeyByPointer[pid])
        pressKey(idx)
        invalidate()
        DecodeTrace.log {
            "  touch handover from=space to=${l.keys[idx].output} rose=$rose rolled=$rolled " +
                "dx=${(dx / density).toInt()}dp dy=${(dy / density).toInt()}dp"
        }
        routeByPointer[pid] = ROUTE_ENGINE
        // Lifted before it drew a swipe, it is the space it began as (see the lift), unless
        // that space was typed already.
        handoverFrom[pid] = if (spaced) -1 else downKeyByPointer[pid]
        downKeyByPointer[pid] = idx
        downXByPointer[pid] = x
        downYByPointer[pid] = y
        peakDxByPointer[pid] = 0f
        peakDyByPointer[pid] = 0f
        downTimeByPointer[pid] = t
        markOverlap(pid)
        engine?.streamIdOf(pid)?.let {
            if (!zenMode && trailsEnabled) {
                trailRenderer.startStream(it)
                trailLeadIn.begin(pid, x, y, t)
            }
        }
    }

    /** The triggers armed at [t], `?123` first: each rests in place past its own lead-in. */
    private fun armedTriggers(t: Long): List<ChordTrigger> = armedChordTriggers(
        modeArmed = chordArms(modeHoldPointer != -1, modeHoldMoved, t - modeHoldDownTime, chordArmMs),
        spaceArmed = chordArms(spacePointer != -1, spaceHoldMoved, t - spaceHoldDownTime, spaceChordArmMs),
    )

    private fun triggerHeld(trigger: ChordTrigger): Boolean = when (trigger) {
        ChordTrigger.MODE -> modeHoldPointer != -1
        ChordTrigger.SPACE -> spacePointer != -1
    }

    private fun triggerMoved(trigger: ChordTrigger): Boolean = when (trigger) {
        ChordTrigger.MODE -> modeHoldMoved
        ChordTrigger.SPACE -> spaceHoldMoved
    }

    /** What a chord candidate's lift does, and the trace line when it types instead. */
    private fun chordLift(pid: Int, dx: Float, dy: Float): ChordLift? {
        val trigger = chordTriggerByPointer[pid] ?: return null
        val c = keyAtDown(pid)?.chordChar ?: return null
        val lift = chordAtLift(triggerHeld(trigger), triggerMoved(trigger), dx * dx + dy * dy, holdSlopPx * holdSlopPx)
        if (lift != ChordLift.FIRE) listener?.onChordMissed(trigger, c, lift.name.lowercase())
        return lift
    }

    private fun fireChord(pid: Int, t: Long) {
        val trigger = chordTriggerByPointer[pid] ?: return
        val c = keyAtDown(pid)?.chordChar ?: return
        when (trigger) {
            ChordTrigger.MODE -> {
                modeChordFired = true
                // The gear popup (if it already appeared) yields to the chord; further keys
                // can chord in this hold.
                cancelHold()
                dismissPopup()
                listener?.onChordTriggered(trigger, c, t - modeHoldDownTime)
            }
            ChordTrigger.SPACE -> {
                spaceChordFired = true
                listener?.onChordTriggered(trigger, c, t - spaceHoldDownTime)
            }
        }
    }

    /**
     * Whether a letter pressed at [t] may open its alternates menu: only when it starts a hold
     * on its own, with no other thumb down and none lifted from a letter in the last
     * [ALT_HOLD_IDLE_MS]. A two-thumb typist rests one thumb on a letter while the other swipes
     * (owner traces, 2026-10-13), and the menu opening there cancelled the resting thumb's
     * letters and wrecked the word. A deliberate accent is a lone, unhurried hold.
     */
    private fun letterHoldAllowed(pid: Int, t: Long): Boolean {
        if (t - lastEngineUpTime < ALT_HOLD_IDLE_MS) return false
        for (other in 0 until MAX_POINTERS) {
            if (other != pid && routeByPointer[other] != ROUTE_NONE) return false
        }
        return true
    }

    /**
     * Types a held space the moment the other thumb lands a letter, instead of at the space's
     * own lift. Two thumbs roll: the next word's first letter often goes down, and even lifts,
     * before the space thumb is up, and a space sent at its lift then arrives after that letter,
     * so the letter joined the word before it and the space felt late (owner report,
     * 2026-10-13). Only a space still a plain tap rolls: one that is sliding the cursor, or has
     * fired a chord, keeps its own lift. A letter that is itself a chord candidate does not
     * roll the space either; [handleDown] checks that before calling.
     */
    private fun rollSpace(pid: Int, t: Long) {
        val sp = spacePointer
        if (sp == -1 || sp == pid || spaceRolled || spaceChordFired || spaceController.sliding) return
        spaceRolled = true
        spaceController.onUp(t).let { lift ->
            when (lift) {
                SpacebarCursorController.Lift.SPACE -> dispatchTap(sp, t)
                SpacebarCursorController.Lift.SPACELESS -> {
                    lastSpaceTime = t
                    listener?.onSpacelessSpace()
                }
                SpacebarCursorController.Lift.DOUBLE -> {
                    lastSpaceTime = t
                    listener?.onDoubleSpace()
                }
                SpacebarCursorController.Lift.SLIDE -> Unit
            }
        }
    }

    private fun scheduleHold(pid: Int, keyIdx: Int) {
        pendingHoldPid = pid
        pendingHoldKeyIdx = keyIdx
        // A hold that sends is worse than a stray accent: the long-press setting goes down to
        // 25 ms, where an ordinary enter tap would open the popup on its pre-selected action.
        val sends = enterActionCell && layout?.keys?.getOrNull(keyIdx)?.type == KeyType.ENTER
        holdHandler.postDelayed(holdRunnable, if (sends) maxOf(longPressMs, ENTER_SEND_HOLD_MIN_MS) else longPressMs)
    }

    private fun cancelHold() {
        if (pendingHoldPid != -1) {
            holdHandler.removeCallbacks(holdRunnable)
            pendingHoldPid = -1
            pendingHoldKeyIdx = -1
        }
    }

    private fun onHoldTimerFired() {
        val pid = pendingHoldPid
        val keyIdx = pendingHoldKeyIdx
        cancelHold()
        if (pid == -1 || keyIdx == -1) return
        val l = layout ?: return
        if (keyIdx !in l.keys.indices) return
        val key = l.keys[keyIdx]
        val route = routeByPointer[pid]
        if (route == ROUTE_ENGINE && !TouchRules.holdOpensMenu(engine?.otherTracking(pid) == true)) {
            DecodeTrace.log { "  touch hold refused reason=other-thumb key=${key.output}" }
            return
        }
        if (holdMenuOnLift) {
            liftMenu.arm(pid, keyIdx, downXByPointer[pid], downYByPointer[pid])
            DecodeTrace.log { "  touch hold armed key=${key.output}" }
            return
        }
        openHoldMenu(pid, keyIdx)
    }

    /**
     * An armed hold lifted: its menu opens and stays for a tap. False when nothing opened (a
     * swipe after all), and the lift goes on as one.
     */
    private fun openAtLift(pid: Int, keyIdx: Int): Boolean {
        openHoldMenu(pid, keyIdx)
        val p = popup
        if (p == null || popupPointer != pid) return false
        // The thumb is up: no cell is chosen until a tap, and the hold that edits a list cannot run.
        cancelEditHold()
        p.selected = -1
        stickyPopup = true
        stickyRoute = routeByPointer[pid]
        stickyKeyIdx = keyIdx
        popupPointer = -1
        routeByPointer[pid] = ROUTE_NONE
        DecodeTrace.log { "  touch hold opened on lift key=${layout?.keys?.getOrNull(keyIdx)?.output}" }
        invalidate()
        return true
    }

    /**
     * A touch while a menu opened at a lift is up. Inside it, the touch picks as a slide does: its
     * lift sends the cell. Outside, the menu closes and the touch does nothing else.
     */
    private fun takeStickyTouch(pid: Int, x: Float, y: Float): Boolean {
        val p = popup
        stickyPopup = false
        if (p == null) return false
        if (!p.rect.contains(x, y)) {
            dismissPopup()
            routeByPointer[pid] = ROUTE_NONE
            downKeyByPointer[pid] = -1
            DecodeTrace.log { "  touch hold menu closed by a touch outside" }
            return true
        }
        routeByPointer[pid] = stickyRoute
        popupPointer = pid
        downKeyByPointer[pid] = stickyKeyIdx
        downXByPointer[pid] = x
        downYByPointer[pid] = y
        updatePopupSelection(x, y)
        return true
    }

    private fun openHoldMenu(pid: Int, keyIdx: Int) {
        val l = layout ?: return
        if (keyIdx !in l.keys.indices) return
        val key = l.keys[keyIdx]
        val route = routeByPointer[pid]
        when {
            key.type == KeyType.MODE_SYMBOLS && route == ROUTE_SPECIAL -> {
                routeByPointer[pid] = ROUTE_MODE_HOLD
                popupPointer = pid
                // requireInside stays: the finger has to travel into the strip, so a hold that
                // lifts without moving does nothing and a menu of several cells is safe. With chord
                // labels on it sits on the spacebar: above ?123 it would hide the bottom letter row's.
                val space = if (chordLabelsEnabled) l.keys.indexOfFirst { it.type == KeyType.SPACE } else -1
                showPopup(
                    keyIdx, modeMenuCells.ifEmpty { listOf(GEAR_GLYPH) },
                    selected = -1, requireInside = true, overIdx = space,
                )
            }
            key.type == KeyType.ENTER && key.alternates.isNotEmpty() && route == ROUTE_SPECIAL -> {
                // Enter's popup shows only its alternates: the base glyph would commit "⏎"
                // through onKeyAlternate. The primary (first alternate) sits over the key as
                // the rightmost cell, pre-selected, so a plain hold-and-lift commits it and
                // sliding left reaches the others.
                routeByPointer[pid] = ROUTE_ALT_POPUP
                popupPointer = pid
                val cells = enterCells(key, hold = true)
                showPopup(
                    keyIdx, cells, selected = cells.lastIndex,
                    requireInside = false, originX = downXByPointer[pid],
                    anchorRightCell = true,
                )
            }
            key.type == KeyType.SHIFT && key.alternates.isNotEmpty() && route == ROUTE_SPECIAL -> {
                // Shift's popup shows only its cells, like enter's: the base glyph would be a
                // fourth cell committing "⇧" as text. Centred, not right-anchored: shift is the
                // leftmost key and a strip hung off its right edge clamps against the screen.
                // Nothing is pre-selected: the cells re-case text that already exists, so a hold
                // that lifts without sliding leaves the word alone. Enter pre-selects because
                // its popup has a primary the key already advertises.
                routeByPointer[pid] = ROUTE_ALT_POPUP
                popupPointer = pid
                showPopup(
                    keyIdx, key.alternates, selected = -1,
                    requireInside = false, originX = downXByPointer[pid],
                )
            }
            key.alternates.isNotEmpty() && (route == ROUTE_ENGINE || route == ROUTE_SPECIAL) -> {
                if (route == ROUTE_ENGINE) {
                    // Travel past the tap threshold cancels the hold timer, so a committed swipe
                    // cannot get here; the check guards against event-order races.
                    if (engine?.isSwipeCommitted(pid) == true) return
                    engine?.cancelPointer(pid)
                }
                routeByPointer[pid] = ROUTE_ALT_POPUP
                popupPointer = pid
                // The menu shows the letter and its choices where the pill sits: the pill fades now.
                liftPill(pid)
                val base = if (uppercase && key.isLetter) key.label.uppercase() else key.label
                val alts = if (uppercase && key.isLetter) {
                    key.alternates.map(ActionRow::shifted)
                } else {
                    key.alternates
                }
                // Base char first, then the alternates; the first alternate is
                // pre-selected so a plain lift commits it immediately.
                val cells = listOf(base) + alts
                // Any letter has a list to edit, in any script, and so does a numbers-row digit
                // and a symbol page's key.
                val symbolList = SymbolRows.carriesList(layout?.name, key)
                if ((key.isLetter || LayoutMutations.isNumberRowKey(key) || symbolList) && editFromMenu) {
                    cancelEditHold()
                    editPid = pid
                    editLetter = key.output[0]
                    editSymbol = key.output.takeIf { symbolList }
                    editX = downXByPointer[pid]
                    editY = downYByPointer[pid]
                    holdHandler.postDelayed(editRunnable, EDIT_HOLD_MS)
                }
                when {
                    popupColumns > 0 -> showGridPopup(
                        keyIdx, cells, selected = 1,
                        originX = downXByPointer[pid], originY = downYByPointer[pid],
                        columns = popupColumns,
                    )
                    cells.size > STRIP_MAX_CELLS -> showGridPopup(
                        keyIdx, cells, selected = 1,
                        originX = downXByPointer[pid], originY = downYByPointer[pid],
                        columns = 0,
                    )
                    else -> showPopup(
                        keyIdx, cells, selected = 1,
                        requireInside = false, originX = downXByPointer[pid],
                    )
                }
            }
        }
    }

    private fun showPopup(
        anchorIdx: Int,
        cells: List<String>,
        selected: Int,
        requireInside: Boolean,
        originX: Float = 0f,
        anchorRightCell: Boolean = false,
        overIdx: Int = -1,
    ) {
        if (anchorIdx !in keyRects.indices || cells.isEmpty()) return
        val anchor = keyRects[anchorIdx]
        val margin = 4f * density
        // Drawn on another key instead of above the anchor, in that key's row and at its height.
        keyRects.getOrNull(overIdx)?.let { over ->
            val cell = stripCellOver(over.width(), cells.size, 48f * density, width.toFloat(), margin)
            val left = popupLeft(over.left, cell * cells.size, width.toFloat(), margin)
            popup = PopupState(
                cells, RectF(left, over.top, left + cell * cells.size, over.bottom), cell, selected,
                requireInside, originX,
            )
            invalidate()
            return
        }
        val cellW = maxOf(anchor.width(), 48f * density)
            .coerceAtMost((width - 8f * density) / cells.size)
        val w = cellW * cells.size
        val h = maxOf(anchor.height(), 48f * density)
        // anchorRightCell puts the last cell over the anchor and extends the strip left, so
        // enter's primary sits on the key and the alternates are a slide left. Otherwise it centres.
        val rawLeft = if (anchorRightCell) {
            anchor.centerX() - w + cellW / 2f
        } else {
            anchor.centerX() - w / 2f
        }
        val left = popupLeft(rawLeft, w, width.toFloat(), margin)
        // Above the key when there is room. Otherwise (top row, or a very short keyboard) the
        // strip would clamp onto its own row under the thumb, so an alternates popup renders in
        // the elevated window at the unclamped position. The state rect stays clamped and
        // view-local, because selection reads it. Gear popups (requireInside) never elevate:
        // their commit test is a lift inside this rect.
        val desiredTop = anchor.top - h - 8f * density
        val top = desiredTop.coerceAtLeast(margin)
        val elevated = desiredTop < margin && !requireInside && !holdMenuOnLift &&
            showElevatedPopup(left, desiredTop, w, h)
        popup = PopupState(
            cells, RectF(left, top, left + w, top + h), cellW, selected,
            requireInside, originX, elevated = elevated,
        )
        popupStrip?.invalidate()
        invalidate()
    }

    /**
     * A long-press grid. With [columns] it rises from the pressed key, the letter's cell over the
     * key so the thumb starts on it; with 0 it is the strip wrapped into rows, placed where the
     * strip is. Its rect is where it is drawn, on the canvas or in the elevated window, because
     * selection reads both axes and a finger may leave the view upward to reach the top row.
     */
    private fun showGridPopup(
        anchorIdx: Int,
        cells: List<String>,
        selected: Int,
        originX: Float,
        originY: Float,
        columns: Int,
    ) {
        if (anchorIdx !in keyRects.indices || cells.isEmpty()) return
        val anchor = keyRects[anchorIdx]
        val margin = 4f * density
        val wide = if (columns > 0) columns else minOf(cells.size, STRIP_MAX_CELLS)
        val cell = maxOf(anchor.width(), 48f * density).coerceAtMost((width - 2f * margin) / wide)
        val grid = if (columns > 0) {
            val col = PopupGrid.letterColumn(columns, anchor.centerX(), cell, width.toFloat(), margin)
            PopupGrid.rising(cells.size, columns, col)
        } else {
            PopupGrid.wrapped(cells.size, STRIP_MAX_CELLS)
        }
        val w = cell * grid.cols
        val h = cell * grid.rows
        val rawLeft: Float
        val rawTop: Float
        if (columns > 0) {
            rawLeft = anchor.centerX() - cell * (grid.colOf(0) + 0.5f)
            rawTop = anchor.centerY() - cell * (grid.rowOf(0) + 0.5f)
        } else {
            rawLeft = anchor.centerX() - w / 2f
            rawTop = anchor.top - h - 8f * density
        }
        // Held inside the view on the sides and the bottom, which the IME window ends at; only
        // the top may leave it, into the elevated window.
        val left = rawLeft.coerceIn(margin, (width - w - margin).coerceAtLeast(margin))
        val desiredTop = rawTop.coerceAtMost(height - h - margin)
        val elevated = desiredTop < margin && !holdMenuOnLift && showElevatedPopup(left, desiredTop, w, h)
        val top = if (elevated) desiredTop else desiredTop.coerceAtLeast(margin)
        popup = PopupState(
            cells, RectF(left, top, left + w, top + h), cell, selected,
            requireInside = false, originX = originX, elevated = elevated,
            grid = grid, cellH = cell, originY = originY,
        )
        popupStrip?.invalidate()
        invalidate()
    }

    /**
     * Shows the render-only window for a strip whose unclamped position extends above the view.
     * Non-touchable and non-focusable, so all input stays on this view; clipping disabled so it
     * may leave the IME window; placed in window coordinates so a negative top is legal. Returns
     * false, for the canvas fallback, when the window cannot be shown (a detached view or dead
     * token, both seen in IME teardown races).
     */
    private fun showElevatedPopup(left: Float, top: Float, w: Float, h: Float): Boolean {
        if (windowToken == null) return false
        return try {
            popupWindow?.dismiss()
            val strip = popupStrip ?: PopupStripView(context).also { popupStrip = it }
            val win = PopupWindow(strip, w.toInt(), h.toInt()).apply {
                isTouchable = false
                isFocusable = false
                isClippingEnabled = false
                inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            }
            val loc = IntArray(2)
            getLocationInWindow(loc)
            win.showAtLocation(
                this, Gravity.NO_GRAVITY,
                loc[0] + left.toInt(), loc[1] + top.toInt(),
            )
            popupWindow = win
            true
        } catch (e: RuntimeException) {
            popupWindow = null
            false
        }
    }

    private fun dismissPopup() {
        stickyPopup = false
        cancelEditHold()
        popupWindow?.dismiss()
        popupWindow = null
        if (popup != null) {
            popup = null
            popupPointer = -1
            invalidate()
        }
    }

    private fun updatePopupSelection(x: Float, y: Float) {
        val p = popup ?: return
        val g = p.grid
        if (g != null) {
            // Engaged by travel in any direction: the grid's cells lie on both axes.
            if (!p.engaged) {
                if (hypot(x - p.originX, y - p.originY) < holdSlopPx) return
                p.engaged = true
            }
            val sel = g.itemUnder(x, y, p.rect.left, p.rect.top, p.cellW, p.cellH)
            if (sel != p.selected) {
                p.selected = sel
                if (p.elevated) popupStrip?.invalidate()
                invalidate()
            }
            return
        }
        if (!p.requireInside && !p.engaged) {
            if (abs(x - p.originX) < holdSlopPx) return
            p.engaged = true
        }
        val idx = ((x - p.rect.left) / p.cellW).toInt().coerceIn(0, p.cells.size - 1)
        val newSel = if (p.requireInside && !p.rect.contains(x, y)) -1 else idx
        if (newSel != p.selected) {
            p.selected = newSel
            if (p.elevated) popupStrip?.invalidate()
            invalidate()
        }
    }

    private fun handleMove(ev: MotionEvent) {
        val e = engine
        for (h in 0 until ev.historySize) {
            for (p in 0 until ev.pointerCount) {
                val pid = ev.getPointerId(p)
                if (pid !in 0 until MAX_POINTERS) continue
                if (routeByPointer[pid] == ROUTE_ENGINE && e != null) {
                    val hx = ev.getHistoricalX(p, h)
                    val hy = ev.getHistoricalY(p, h)
                    val ht = ev.getHistoricalEventTime(h)
                    e.onPointerMove(pid, hx, hy, ht)
                    addTrailPoint(e, pid, hx, hy, ht)
                }
            }
        }
        for (p in 0 until ev.pointerCount) {
            val pid = ev.getPointerId(p)
            if (pid !in 0 until MAX_POINTERS) continue
            val x = ev.getX(p)
            val y = ev.getY(p)
            trackPeak(pid, x, y)
            if (pid == pendingHoldPid || (pid == modeHoldPointer && !modeHoldMoved) ||
                (pid == spacePointer && !spaceHoldMoved)
            ) {
                val dx = x - downXByPointer[pid]
                val dy = y - downYByPointer[pid]
                if (dx * dx + dy * dy > holdSlopPx * holdSlopPx) {
                    if (pid == pendingHoldPid) cancelHold()
                    if (pid == modeHoldPointer) {
                        modeHoldMoved = true
                        dropChordLabels(ChordTrigger.MODE)
                    }
                    if (pid == spacePointer) {
                        spaceHoldMoved = true
                        dropChordLabels(ChordTrigger.SPACE)
                    }
                }
            }
            if (liftMenu.onMove(pid, x, y, holdSlopPx)) DecodeTrace.log { "  touch hold disarmed, slid off" }
            maybeHandOverDigit(pid, x, y, ev.eventTime)
            maybeHandOverShift(pid, x, y, ev.eventTime)
            maybeHandOverSpace(pid, x, y, ev.eventTime)
            when (routeByPointer[pid]) {
                ROUTE_ENGINE -> if (e != null) {
                    e.onPointerMove(pid, x, y, ev.eventTime)
                    addTrailPoint(e, pid, x, y, ev.eventTime)
                    pillMove(pid, x, y, ev.eventTime)
                }
                // After a spacebar chord the touch is spent: it neither slides nor arms again.
                ROUTE_SPACE -> if (!spaceChordFired && !spaceRolled) {
                    spaceController.onMove(x, y)
                    if (spaceController.sliding && !spaceHoldMoved) {
                        spaceHoldMoved = true
                        dropChordLabels(ChordTrigger.SPACE)
                    }
                }
                ROUTE_BACKSPACE -> moveBackspace(pid, x, y, ev.eventTime)
                // Off the key, the hold stops and the lift sends nothing, as a press slid away.
                ROUTE_REPEAT -> if (!repeatLeft && keyRects.getOrNull(downKeyByPointer[pid])?.contains(x, y) == false) {
                    repeatLeft = true
                    keyRepeat.cancel()
                }
                ROUTE_SPECIAL -> maybeArmEnterPopup(pid, x, y)
                ROUTE_MODE_HOLD, ROUTE_ALT_POPUP -> if (pid == popupPointer) {
                    // Choosing a cell is not holding still.
                    if (pid == editPid) {
                        val ex = x - editX
                        val ey = y - editY
                        if (ex * ex + ey * ey > holdSlopPx * holdSlopPx) cancelEditHold()
                    }
                    updatePopupSelection(x, y)
                }
            }
        }
    }

    /**
     * Keeps the displacement at this pointer's furthest sample from its down point. Radial, so
     * one pair of values serves all four directions; compared squared, so the move path takes no roots.
     */
    private fun trackPeak(pid: Int, x: Float, y: Float) {
        val dx = x - downXByPointer[pid]
        val dy = y - downYByPointer[pid]
        val px = peakDxByPointer[pid]
        val py = peakDyByPointer[pid]
        if (dx * dx + dy * dy > px * px + py * py) {
            peakDxByPointer[pid] = dx
            peakDyByPointer[pid] = dy
        }
    }

    private fun addTrailPoint(e: GestureEngine, pid: Int, x: Float, y: Float, t: Long) {
        if (zenMode || !trailsEnabled || !swipeLook.drawsTrail) return
        if (!e.isSwipeCommitted(pid)) {
            // Not a swipe yet, and it may stay a tap: held, drawn from touch-down once it is one
            // (upstream Kinetica 3.2).
            trailLeadIn.hold(pid, x, y, t)
            return
        }
        val stream = e.streamIdOf(pid) ?: return
        trailLeadIn.drain(pid) { hx, hy, ht -> trailRenderer.addPoint(stream, hx, hy, ht) }
        trailRenderer.addPoint(stream, x, y, t)
        ensureAnimating()
    }

    private fun handleUp(pid: Int, x: Float, y: Float, t: Long) {
        if (pid == pendingHoldPid) cancelHold()
        val key = keyAtDown(pid)
        val dx = x - downXByPointer[pid]
        val dy = y - downYByPointer[pid]
        trackPeak(pid, x, y)
        val shortcut = key?.let {
            // Read before the stream is cancelled or finished below; after that the engine no
            // longer knows where this pointer has been.
            EdgeSwipeDetector.detect(
                it, dx, dy, peakDxByPointer[pid], peakDyByPointer[pid], density,
                edgeSwipeBindings,
                // Shift is no letter, so the engine never counted its contacts: the letters
                // a touch on it crossed stand in (ShiftSwipe).
                when {
                    shiftSwipe.isTracking(pid) -> 1 + shiftSwipe.lettersCrossed
                    backspaceSwipe.isTracking(pid) -> 1 + backspaceSwipe.lettersCrossed
                    else -> engine?.contactCount(pid) ?: 1
                },
            )
        }
        // An armed hold's lift opens its menu instead of typing; the route is then spent, so the
        // switch below runs nothing and the clean-up after it still does.
        liftMenu.takeAtLift(pid).takeIf { it != -1 }?.let { openAtLift(pid, it) }

        when (routeByPointer[pid]) {
            ROUTE_ENGINE -> {
                if (handoverFrom[pid] != -1 && engine?.isSwipeCommitted(pid) == false) {
                    // Handed over from a digit or the spacebar and lifted without drawing a
                    // swipe: a tap that drifted onto a letter, so the key it began on is what it types.
                    engine?.cancelPointer(pid)
                    releaseKey(downKeyByPointer[pid])
                    downKeyByPointer[pid] = handoverFrom[pid]
                    DecodeTrace.log { "  touch handover undone, a tap" }
                    dispatchTap(pid, t)
                } else if (chordLift(pid, dx, dy) == ChordLift.FIRE) {
                    // The letter was a chord after all: it never becomes a token.
                    engine?.cancelPointer(pid)
                    fireChord(pid, t)
                } else if (shortcut != null) {
                    // A designated edge swipe wins over gesture decoding.
                    engine?.cancelPointer(pid)
                    listener?.onEdgeSwipe(shortcut)
                } else if (TouchRules.isRestingFinger(
                        stationary = engine?.isSwipeCommitted(pid) == false,
                        heldMs = t - downTimeByPointer[pid],
                        overlapped = overlappedByPointer[pid],
                    )
                ) {
                    engine?.cancelPointer(pid)
                    DecodeTrace.log { "  touch ignored reason=resting held=${t - downTimeByPointer[pid]}ms key=${key?.output}" }
                    listener?.onRestingFingerDropped()
                } else {
                    engine?.streamIdOf(pid)?.let { lastLiftStream = it }
                    engine?.onPointerUp(pid, x, y, t)
                }
                trailLeadIn.drop(pid)
                lastEngineUpTime = t
            }
            ROUTE_SPACE -> {
                if (spaceRolled) {
                    Unit
                } else if (spaceChordFired) {
                    spaceController.consume()
                } else if (shortcut != null && !spaceController.sliding) {
                    // A bound swipe up or down on the spacebar (upstream Kinetica 3.2): no space, no
                    // double-space window. A slide already moved the cursor, so a sideways binding
                    // never fires.
                    spaceController.consume()
                    listener?.onEdgeSwipe(shortcut)
                } else when (spaceController.onUp(t)) {
                    SpacebarCursorController.Lift.SPACE -> dispatchTap(pid, t)
                    SpacebarCursorController.Lift.SPACELESS -> {
                        lastSpaceTime = t
                        listener?.onSpacelessSpace()
                    }
                    SpacebarCursorController.Lift.DOUBLE -> {
                        lastSpaceTime = t
                        listener?.onDoubleSpace()
                    }
                    SpacebarCursorController.Lift.SLIDE -> Unit
                }
                spacePointer = -1
                spaceHoldMoved = false
                spaceChordFired = false
                spaceRolled = false
                spaceSlideLocked = false
                dropChordLabels(ChordTrigger.SPACE)
            }
            ROUTE_BACKSPACE -> {
                if (shortcut != null) {
                    backspaceController.cancel()
                    listener?.onEdgeSwipe(shortcut)
                } else if (backspaceSwipe.isTracking(pid) && backspaceSwipe.spent) {
                    // Refused as a slide and never a word: a stroke that did not reach the letters
                    // deletes nothing.
                    backspaceController.cancel()
                    DecodeTrace.log { "  backspace lift ignored reason=${backspaceSwipe.refusal}" }
                } else {
                    backspaceController.onUp(t)
                }
                backspacePointer = -1
            }
            ROUTE_REPEAT -> {
                if (!keyRepeat.onUp() && !repeatLeft) dispatchTap(pid, t)
                repeatPointer = -1
                repeatKey = null
            }
            ROUTE_SPECIAL -> {
                val modeSlide = detectModeSlide(key, dx, dy)
                when {
                    // A fired chord consumes the ?123 lift entirely.
                    modeChordFired && (key?.type == KeyType.MODE_SYMBOLS || key?.type == KeyType.MODE_SYMBOLS2) -> Unit
                    shortcut != null -> listener?.onEdgeSwipe(shortcut)
                    modeSlide != null -> listener?.onModeSlide(modeSlide)
                    TouchRules.dropsDigitTap(
                        fromNumberRow = key != null && LayoutMutations.isNumberRowKey(key),
                        otherSwiping = digitDuringSwipe[pid],
                        plainTap = true,
                    ) -> DecodeTrace.log { "  touch ignored reason=digit-mid-swipe key=${key?.output}" }
                    else -> dispatchTap(pid, t)
                }
            }
            ROUTE_MODE_HOLD -> {
                // Snapshot before dismissing, as the alternates branch does: dismissPopup nulls
                // the state this reads.
                val p = popup
                dismissPopup()
                if (p != null && p.selected in p.cells.indices && !modeChordFired) {
                    if (modeMenuCells.isEmpty()) {
                        listener?.onSettingsRequested()
                    } else {
                        listener?.onMenuAction(p.selected)
                    }
                }
            }
            ROUTE_ALT_POPUP -> {
                val p = popup
                dismissPopup()
                if (p != null && p.selected in p.cells.indices) {
                    keyAtDown(pid)?.let { listener?.onKeyAlternate(it, p.cells[p.selected]) }
                }
            }
            ROUTE_CHORD -> {
                // A trigger let go first means the key was typed, not chorded: it types now.
                if (chordLift(pid, dx, dy) == ChordLift.FIRE) fireChord(pid, t) else dispatchTap(pid, t)
            }
        }
        // Every route: a hold's menu moved the pointer off the engine, and its lift still ends the pill.
        liftPill(pid)
        val keyIdx = downKeyByPointer[pid]
        if (keyIdx != -1) {
            releaseKey(keyIdx)
            invalidate()
        }
        if (pid == modeHoldPointer) {
            modeHoldPointer = -1
            modeHoldMoved = false
            modeChordFired = false
            dropChordLabels(ChordTrigger.MODE)
        }
        if (pid == shiftPointer) {
            shiftPointer = -1
            applySlideFlip()
        }
        shiftSwipe.end(pid)
        backspaceSwipe.end(pid)
        routeByPointer[pid] = ROUTE_NONE
        chordTriggerByPointer[pid] = null
        downKeyByPointer[pid] = -1
    }

    /**
     * A decisive up-slide on enter, before the hold timer, opens its alternates with "?"
     * pre-selected; a sideways slide then picks "!" or "," through [updatePopupSelection], and a
     * straight-up lift keeps "?". Skipped when enter-up is rebound to anything but "?", so that
     * edge swipe still fires on lift. The 30dp vertical gate mirrors [detectModeSlide]'s
     * horizontal one; dominance keeps it clear of enter's slide-left mode switch.
     */
    private fun maybeArmEnterPopup(pid: Int, x: Float, y: Float) {
        if (popup != null) return
        val key = keyAtDown(pid) ?: return
        if (key.type != KeyType.ENTER || key.alternates.isEmpty()) return
        val up = edgeSwipeBindings.outputFor("enter", EdgeSwipeBinding.Direction.UP)
        if (up != null && up != "?") return
        val dx = x - downXByPointer[pid]
        val dy = y - downYByPointer[pid]
        val minTravel = 30f * density
        if (-dy < minTravel || -dy < 1.5f * abs(dx)) return
        cancelHold()
        routeByPointer[pid] = ROUTE_ALT_POPUP
        popupPointer = pid
        // Primary on top of the key, alternates to the left (see onHoldTimerFired).
        val cells = enterCells(key, hold = false)
        showPopup(
            downKeyByPointer[pid], cells, selected = cells.lastIndex,
            requireInside = false, originX = downXByPointer[pid],
            anchorRightCell = true,
        )
    }

    /**
     * Enter's popup cells, primary last so it sits on the key. The newline goes furthest
     * from it: the primary stays what the user set, and the newline is one slide away. Where the
     * hold runs the field's action, a [hold] puts the action on the key, so a hold and lift
     * sends; the quick up-slide keeps the symbol and offers the action furthest away.
     */
    private fun enterCells(key: Key, hold: Boolean): List<String> {
        val action = LayoutMutations.ACTION_ALTERNATE
        val cells = when {
            enterActionCell && hold -> listOf(action) + key.alternates
            enterActionCell -> key.alternates + action
            enterNewlineCell -> key.alternates + LayoutMutations.NEWLINE_ALTERNATE
            else -> key.alternates
        }
        return cells.reversed()
    }

    /**
     * Slide right on a symbols key (`?123`, `=\<`) opens the numpad; slide left on enter returns
     * to alpha. Both page keys, because the symbol pages carry no numpad key of their own.
     */
    private fun detectModeSlide(key: Key?, dx: Float, dy: Float): KeyType? {
        if (key == null) return null
        val minTravel = 30f * density
        if (abs(dx) < minTravel || abs(dx) < 1.5f * abs(dy)) return null
        return when {
            (key.type == KeyType.MODE_SYMBOLS || key.type == KeyType.MODE_SYMBOLS2) && dx > 0 ->
                KeyType.MODE_NUMPAD
            key.type == KeyType.ENTER && dx < 0 -> KeyType.MODE_ALPHA
            else -> null
        }
    }

    private fun keyAtDown(pid: Int): Key? {
        val l = layout ?: return null
        val keyIdx = downKeyByPointer[pid]
        return if (keyIdx in l.keys.indices) l.keys[keyIdx] else null
    }

    private fun dispatchTap(pid: Int, upTime: Long) {
        // Long presses are consumed by the hold timer before the lift, so
        // everything arriving here is a plain tap.
        val key = keyAtDown(pid) ?: return
        if (key.type == KeyType.SPACE) lastSpaceTime = upTime
        listener?.onKeyTap(key)
    }

    /**
     * One touch the system cancelled while others may carry on: whatever it started ends as
     * nothing, as [cancelActivePointers] does for all of them.
     */
    private fun cancelPointer(pid: Int, t: Long) {
        if (pid == pendingHoldPid) cancelHold()
        if (pid == liftMenu.armedPid) liftMenu.clear()
        DecodeTrace.log { "  touch ignored reason=system-cancelled route=${routeByPointer[pid]} key=${keyAtDown(pid)?.output}" }
        when (routeByPointer[pid]) {
            ROUTE_ENGINE -> {
                engine?.cancelPointer(pid)
                listener?.onRestingFingerDropped()
                lastEngineUpTime = t
            }
            ROUTE_SPACE -> {
                spaceController.consume()
                spacePointer = -1
                spaceHoldMoved = false
                spaceChordFired = false
                spaceRolled = false
                spaceSlideLocked = false
                dropChordLabels(ChordTrigger.SPACE)
            }
            ROUTE_BACKSPACE -> {
                backspaceController.cancel()
                backspacePointer = -1
            }
            ROUTE_REPEAT -> {
                keyRepeat.cancel()
                repeatPointer = -1
                repeatKey = null
            }
            ROUTE_MODE_HOLD, ROUTE_ALT_POPUP -> dismissPopup()
        }
        // Every route: a hold's menu moved the pointer off the engine, and its lift still ends the pill.
        liftPill(pid)
        val keyIdx = downKeyByPointer[pid]
        if (keyIdx != -1) {
            releaseKey(keyIdx)
            invalidate()
        }
        if (pid == modeHoldPointer) {
            modeHoldPointer = -1
            modeHoldMoved = false
            modeChordFired = false
            dropChordLabels(ChordTrigger.MODE)
        }
        if (pid == shiftPointer) {
            shiftPointer = -1
            applySlideFlip()
        }
        shiftSwipe.end(pid)
        backspaceSwipe.end(pid)
        routeByPointer[pid] = ROUTE_NONE
        chordTriggerByPointer[pid] = null
        downKeyByPointer[pid] = -1
    }

    /** The centre of the key that types [output], or null when none is laid out; for tests that drive touches. */
    internal fun keyCenter(output: String): android.graphics.PointF? {
        val l = layout ?: return null
        val i = l.keys.indexOfFirst { it.output == output }
        if (i !in keyRects.indices) return null
        return android.graphics.PointF(keyRects[i].centerX(), keyRects[i].centerY())
    }

    private fun cancelActivePointers() {
        liftMenu.clear()
        engine?.cancelAll()
        backspaceController.cancel()
        keyRepeat.cancel()
        repeatPointer = -1
        repeatKey = null
        cancelHold()
        dismissPopup()
        modeHoldPointer = -1
        modeHoldMoved = false
        modeChordFired = false
        holdHandler.removeCallbacks(modeLabelRunnable)
        holdHandler.removeCallbacks(spaceLabelRunnable)
        modeLabelsDue = false
        spaceLabelsDue = false
        refreshChordLabels()
        spacePointer = -1
        spaceHoldMoved = false
        spaceChordFired = false
        spaceRolled = false
        spaceSlideLocked = false
        backspacePointer = -1
        shiftPointer = -1
        applySlideFlip()
        shiftSwipe.reset()
        backspaceSwipe.reset()
        java.util.Arrays.fill(routeByPointer, ROUTE_NONE)
        java.util.Arrays.fill(chordTriggerByPointer, null)
        java.util.Arrays.fill(downKeyByPointer, -1)
        pressedKeys.clear()
        trailRenderer.clear()
        for (pid in 0 until MAX_POINTERS) trailLeadIn.drop(pid)
        burstRenderer.clear()
        sparkRenderer.clear()
        keyWake.clear()
        keySprings.clear()
        touchPills.clear()
        invalidate()
    }

    /**
     * The letter beside [x], [y] when the touch missed every key: the empty margin left of `a`
     * or right of `l`, or a spacing gap in a letter row. The nearest key in the row band decides,
     * so a margin beside shift or backspace stays theirs, and only within
     * [KineticaConstants.START_EDGE_ZONE_MAX_KW] of it. -1 elsewhere. Idea from the srwi/kinetica
     * fork (072d95a): a swipe that began in the margin was dropped.
     */
    private fun edgeLetterAt(x: Float, y: Float): Int {
        val l = layout ?: return -1
        if (letterWidthPx <= 0f) return -1
        val best = TouchRules.nearestInRow(
            keyRects.size, { keyRects[it].left }, { keyRects[it].top }, { keyRects[it].right }, { keyRects[it].bottom },
            x, y, KineticaConstants.START_EDGE_ZONE_MAX_KW * letterWidthPx,
        )
        return if (best != -1 && l.keys[best].isLetter) best else -1
    }

    private fun Float.fmtKw(): String = "%.2f".format(this)

    /** A view point for the decode trace: key widths on a letter page, pixels elsewhere. */
    private fun tracePos(x: Float, y: Float): String =
        if (letterWidthPx > 0f) "${(x / letterWidthPx).fmtKw()},${(y / letterWidthPx).fmtKw()}kw"
        else "${x.toInt()},${y.toInt()}px"

    /** Both slides step the other way while the shift slot is held. */
    private fun applySlideFlip() {
        val flipped = shiftSwapsSlides && shiftPointer != -1
        spaceController.flipped = flipped
        backspaceController.flipped = flipped
    }

    /**
     * A slide stepped while shift was held: the shift was a modifier, not a case key. Its case
     * menu is cancelled or closed and its lift does nothing.
     */
    private fun spendShift() {
        val pid = shiftPointer
        if (pid == -1 || routeByPointer[pid] == ROUTE_NONE) return
        if (pid == pendingHoldPid) cancelHold()
        if (pid == popupPointer) dismissPopup()
        routeByPointer[pid] = ROUTE_NONE
    }

    private fun keyIndexAt(x: Float, y: Float): Int {
        for (i in keyRects.indices) {
            if (keyRects[i].contains(x, y)) return i
        }
        return -1
    }

    private companion object {
        /** The strip's width in cells; it wraps into a second row past this (#8). */
        const val STRIP_MAX_CELLS = 9
        /** The stock spacing drawn on each side of a key, in dp; [keyGapPct] scales it. */
        const val KEY_GAP_DP = 2.5f
        const val MAX_POINTERS = 64

        /** Samples a touch holds before the engine calls it a swipe ([TrailLeadIn]). */
        const val TRAIL_LEAD_IN_POINTS = 64

        /** The pill's edge: how far below it, and how dark at full alpha (of 255). Set by eye upstream. */
        const val PILL_EDGE_DP = 1f
        const val PILL_EDGE_ALPHA = 64

        // The rhythm meter: a thin band inside the spacebar's top edge, 80% of its width at full.
        const val METER_HEIGHT_DP = 3f
        const val METER_GAP_DP = 3f
        const val METER_WIDTH_SHARE = 0.8f
        const val METER_ALPHA = 200
        const val ROUTE_NONE = 0
        const val ROUTE_ENGINE = 1
        const val ROUTE_SPECIAL = 2
        const val ROUTE_SPACE = 3
        const val ROUTE_BACKSPACE = 4
        const val ROUTE_MODE_HOLD = 5
        const val ROUTE_ALT_POPUP = 6
        const val ROUTE_CHORD = 7
        const val ROUTE_REPEAT = 8
        const val GEAR_GLYPH = "⚙"

        /** How long a letter's menu rests still before it opens for editing: well past a slow pick. */
        const val EDIT_HOLD_MS = 1200L
        /** How long after a letter lifts before a held letter may open its accents again. */
        const val ALT_HOLD_IDLE_MS = 400L

        /**
         * The chord labels never appear sooner than this, whatever the lead-in: a tap on ?123 to
         * change page is shorter, and a lead-in set to 0 would flash them on every one.
         */
        const val CHORD_LABEL_MIN_DELAY_MS = 150L

        /**
         * The spacebar's labels wait longer: it is pressed after every word and its tap lasts
         * about a ?123 tap, so its own 50 ms lead-in would flash them during ordinary typing.
         * Reasoned, not measured.
         */
        const val SPACE_LABEL_MIN_DELAY_MS = 300L

        /** The shortest hold that sends from enter, whatever the long-press setting. */
        const val ENTER_SEND_HOLD_MIN_MS = 300L

    }
}

/**
 * Default `?123` lead-in, in ms. Mirrors `Prefs.DEFAULT_CHORD_ARM_MS`, the fresh-install value;
 * `ChordArmTest` keeps the two equal.
 */
internal const val CHORD_ARM_MS_DEFAULT = 150L

/** Default spacebar lead-in, in ms; mirrors `Prefs.DEFAULT_SPACE_CHORD_ARM_MS` (`ChordArmTest`). */
internal const val SPACE_CHORD_ARM_MS_DEFAULT = 50L

/**
 * A popup's left edge: [rawLeft] kept inside the view's margins. When the strip's cells are capped
 * to fit the width, `viewW - w - margin` equals `margin` in exact arithmetic and float rounding can
 * put it a hair below, an empty range that `coerceIn` throws on, so the bound never drops under
 * the margin.
 */
internal fun popupLeft(rawLeft: Float, w: Float, viewW: Float, margin: Float): Float =
    rawLeft.coerceIn(margin, (viewW - w - margin).coerceAtLeast(margin))

/**
 * A cell of a strip drawn on a key of width [keyW]: the key shared out, never under [minCell], a
 * thumb's width, and never so wide that [cells] of them leave the view.
 */
internal fun stripCellOver(keyW: Float, cells: Int, minCell: Float, viewW: Float, margin: Float): Float =
    maxOf(keyW / cells, minCell).coerceAtMost((viewW - 2f * margin) / cells)

/** The triggers whose labels show, in the order a chord key fires them: `?123` first. */
internal fun chordLabelTriggers(modeDue: Boolean, spaceDue: Boolean): List<ChordTrigger> =
    listOfNotNull(ChordTrigger.MODE.takeIf { modeDue }, ChordTrigger.SPACE.takeIf { spaceDue })

/** The triggers armed, in the order a chord key asks them: `?123` first. */
internal fun armedChordTriggers(modeArmed: Boolean, spaceArmed: Boolean): List<ChordTrigger> = when {
    modeArmed && spaceArmed -> listOf(ChordTrigger.MODE, ChordTrigger.SPACE)
    modeArmed -> listOf(ChordTrigger.MODE)
    spaceArmed -> listOf(ChordTrigger.SPACE)
    else -> emptyList()
}

/** What a chord candidate's lift does: fire, or type for the reason named. */
internal enum class ChordLift { FIRE, LIFTED, MOVED, SWIPED }

/**
 * A candidate fires only while its trigger is still held and unmoved and the key itself was a
 * tap. That settles rollover: a thumb that leaves the trigger before the other lifts was typing,
 * not chording.
 */
internal fun chordAtLift(triggerHeld: Boolean, triggerMoved: Boolean, travelSq: Float, slopSq: Float): ChordLift = when {
    !triggerHeld -> ChordLift.LIFTED
    triggerMoved -> ChordLift.MOVED
    travelSq > slopSq -> ChordLift.SWIPED
    else -> ChordLift.FIRE
}

/**
 * Whether a trigger is armed: held, unmoved, and down for at least [armMs]. A free function
 * because the view has no JVM test harness.
 *
 * Evaluated once at the chord key's down, so a key that lands early is never promoted later
 * however long it is held. [heldMs] is how long the trigger has been down; [modeMoved] latches
 * once it travels past the slop, so a slide cannot also fire a chord.
 */
internal fun chordArms(
    modeHeld: Boolean,
    modeMoved: Boolean,
    heldMs: Long,
    armMs: Long,
): Boolean = modeHeld && !modeMoved && heldMs >= armMs
