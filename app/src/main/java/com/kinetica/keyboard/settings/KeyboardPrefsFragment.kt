package com.kinetica.keyboard.settings

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import java.io.IOException
import org.xmlpull.v1.XmlPullParser
import org.json.JSONException
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import androidx.preference.SeekBarPreference
import androidx.preference.SwitchPreferenceCompat
import androidx.recyclerview.widget.RecyclerView
import com.kinetica.keyboard.R
import com.kinetica.keyboard.engine.Alphabet
import com.kinetica.keyboard.ime.AlphaLayouts
import com.kinetica.keyboard.ime.VoiceInput
import com.kinetica.keyboard.keys.ActionRow
import com.kinetica.keyboard.layout.LandscapeArrangement
import com.kinetica.keyboard.layout.LayoutLoader
import com.kinetica.keyboard.layout.LayoutTransforms
import com.kinetica.keyboard.layout.SymbolRows
import com.kinetica.keyboard.ui.Hsv
import com.kinetica.keyboard.ui.KeyboardTheme
import com.kinetica.keyboard.ui.ThemePresets
import com.kinetica.keyboard.ui.SizePreviewView

class KeyboardPrefsFragment : PreferenceFragmentCompat() {

    // The keyboard is a service and cannot ask for a permission, so the switch that needs one
    // asks here; a refusal turns the switch back off rather than leaving it on and doing nothing,
    // and says where the permission is allowed by hand.
    private val smsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) return@registerForActivityResult
        findPreference<SwitchPreferenceCompat>(Prefs.SMS_CODES)?.isChecked = false
        showSmsDenied()
    }

    private val contactsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            // The keyboard reloads on a preference change; the switch was already on, so nudge it.
            findPreference<SwitchPreferenceCompat>(Prefs.CONTACT_NAMES)?.let { it.isChecked = false; it.isChecked = true }
            return@registerForActivityResult
        }
        findPreference<SwitchPreferenceCompat>(Prefs.CONTACT_NAMES)?.isChecked = false
        context?.let { Toast.makeText(it, R.string.pref_contact_names_denied, Toast.LENGTH_LONG).show() }
    }

    // Set when the user leaves for the app's system page from the SMS dialogs: coming back with
    // the permission allowed turns the switch on, as it would have been.
    private var smsAwaitingSettings = false

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        // The changed-settings screen inflates the tree to learn each row's default: rows ask the
        // recorder for their value and write nothing.
        if (rootKey == SettingsSynonyms.CHANGED_SCREEN) preferenceManager.preferenceDataStore = defaultsSeen
        // The guided setup shows a few of these rows through the same wiring, from its own XML.
        setPreferencesFromResource(arguments?.getInt(ARG_XML, 0)?.takeIf { it != 0 } ?: R.xml.keyboard_prefs, rootKey)
        findPreference<SwitchPreferenceCompat>(Prefs.SMS_CODES)?.setOnPreferenceChangeListener { _, on ->
            if (on == true && !smsAllowed()) explainSmsPermission()
            true
        }
        findPreference<SwitchPreferenceCompat>(Prefs.CONTACT_NAMES)?.setOnPreferenceChangeListener { _, on ->
            val ctx = context
            if (on == true && ctx != null &&
                ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
            ) {
                contactsPermission.launch(Manifest.permission.READ_CONTACTS)
            }
            true
        }
        if (rootKey == SettingsSynonyms.LONGPRESS_GROUP) addLetterRows()
        if (rootKey == SettingsSynonyms.SYMBOL_PAGES_GROUP) addSymbolRows()
        wireSymbolRows()
        wireTraceScreen()
        dropIconSpace(preferenceScreen)
        wireThemePreview(night = false)
        wireThemePreview(night = true)
        wireBackdrop()
        wireFingerOffsetsReset()
        wireSizePreview()
        wireNowFormats()
        wireDictationKeyboard()
        showVersion()
    }

    /**
     * Names the screen the user is on.
     *
     * Taken from the inflated root, not tracked in the activity, so it survives a rotation and a
     * Back press with no second copy of the titles.
     */
    /** Each orientation's calibration in the row's summary: none, applied, no gain or stopped, with its numbers. */
    private fun refreshCalibrationRow() {
        val pref = findPreference<Preference>(Prefs.TAP_CALIBRATION_SCREEN) ?: return
        val ctx = context ?: return
        val store = TapCalibrationStore(ctx)
        val records = listOf(false, true).map { it to store.load(it) }
        if (records.all { it.second == null }) {
            pref.setSummary(R.string.pref_tap_calibration_screen_summary)
            return
        }
        pref.summary = records.joinToString("\n") { (landscape, record) ->
            val orientation = getString(if (landscape) R.string.tap_calibration_landscape else R.string.tap_calibration_portrait)
            if (record == null) return@joinToString getString(R.string.tap_calibration_row_none, orientation)
            val line = when (record.state) {
                CalibrationRecord.State.APPLIED -> R.string.tap_calibration_row_applied
                CalibrationRecord.State.NO_GAIN -> R.string.tap_calibration_row_no_gain
                CalibrationRecord.State.STOPPED -> R.string.tap_calibration_row_stopped
            }
            getString(line, orientation, record.run.fitHits, record.run.taps, record.run.rawHits)
        }
    }

    override fun onResume() {
        super.onResume()
        activity?.title = preferenceScreen?.title ?: getString(R.string.settings_title)
        // A search result asks for its row before this fragment has a list to scroll, so
        // the request is held and spent here, once, whichever way it arrived.
        applyReveal()
        refreshBackdropRow()
        refreshDictationKeyboard()
        refreshChangedRows()
        // Back from a calibration run, or the keyboard stopped a fit while away.
        refreshCalibrationRow()
        if (smsAwaitingSettings) {
            smsAwaitingSettings = false
            if (smsAllowed()) findPreference<SwitchPreferenceCompat>(Prefs.SMS_CODES)?.isChecked = true
        }
        if (sizePreview() != null) {
            preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(sizeListener)
            refreshSizePreview()
        }
    }

    /** A Learn Kinetica tip that names a setting opens it. */
    override fun onPreferenceTreeClick(preference: Preference): Boolean {
        val target = LearnTips.TARGETS[preference.key] ?: return super.onPreferenceTreeClick(preference)
        (activity as? SettingsActivity)?.revealSetting(target.screenKey, target.key)
        return true
    }

    override fun onPause() {
        preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(sizeListener)
        super.onPause()
    }

    // ------------------------------------------------------------------ text-message codes

    private fun smsAllowed(): Boolean =
        context?.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /**
     * Says what is about to be asked, and why Android may refuse it without asking. Android 13
     * and later treats reading text messages as a restricted setting for an app installed from
     * a file rather than a store: the request is denied with "App was denied access to SMS", and
     * only the app's own system page, after "Allow restricted settings" in its menu, can allow it.
     */
    private fun explainSmsPermission() {
        val ctx = context ?: return
        val restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        AlertDialog.Builder(ctx)
            .setTitle(R.string.pref_sms_codes_ask_title)
            .setMessage(if (restricted) R.string.pref_sms_codes_ask_restricted else R.string.pref_sms_codes_ask)
            .setPositiveButton(R.string.pref_sms_codes_ask_continue) { _, _ ->
                smsPermission.launch(Manifest.permission.READ_SMS)
            }
            .setNeutralButton(R.string.pref_sms_codes_open_settings) { _, _ -> openAppSettings() }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                findPreference<SwitchPreferenceCompat>(Prefs.SMS_CODES)?.isChecked = false
            }
            .setOnCancelListener {
                if (!smsAllowed()) findPreference<SwitchPreferenceCompat>(Prefs.SMS_CODES)?.isChecked = false
            }
            .show()
    }

    /** After a refusal: the steps to allow it by hand, and a button to the page they start on. */
    private fun showSmsDenied() {
        val ctx = context ?: return
        val restricted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        AlertDialog.Builder(ctx)
            .setTitle(R.string.pref_sms_codes_denied_title)
            .setMessage(if (restricted) R.string.pref_sms_codes_denied_restricted else R.string.pref_sms_codes_denied)
            .setPositiveButton(R.string.pref_sms_codes_open_settings) { _, _ -> openAppSettings() }
            .setNegativeButton(R.string.pref_sms_codes_not_now, null)
            .show()
    }

    /** This app's page in system settings, where its permissions and restricted settings live. */
    private fun openAppSettings() {
        val ctx = context ?: return
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
        try {
            smsAwaitingSettings = true
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            smsAwaitingSettings = false
            Toast.makeText(ctx, R.string.pref_sms_codes_denied, Toast.LENGTH_LONG).show()
        }
    }

    // ------------------------------------------------------------------ size preview

    private val sizeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refreshSizePreview() }

    /** The screen's size preview: Size and layout has one, and the suggestion bar's screen its own. */
    private fun sizePreview(): SizePreviewPreference? =
        SIZE_PREVIEW_KEYS.firstNotNullOfOrNull { findPreference<SizePreviewPreference>(it) }

    /** The three now actions' rows; a pattern row shows only under Custom (upstream Kinetica 3.1). */
    private fun wireNowFormats() {
        val rows = listOf(
            Prefs.DATE_STYLE to Prefs.DATE_PATTERN,
            Prefs.TIME_STYLE to Prefs.TIME_PATTERN,
            Prefs.STAMP_STYLE to Prefs.STAMP_PATTERN,
        )
        for ((listKey, patternKey) in rows) {
            val list = findPreference<ListPreference>(listKey) ?: continue
            val pattern = findPreference<EditTextPreference>(patternKey) ?: continue
            list.setOnPreferenceChangeListener { _, value ->
                pattern.isVisible = value == NowPreset.CUSTOM.value
                true
            }
            pattern.isVisible = list.value == NowPreset.CUSTOM.value
            pattern.summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
                val t = p.text
                if (t.isNullOrEmpty()) getString(R.string.pref_now_pattern_none) else nowPreview(t)
            }
            pattern.setOnBindEditTextListener { edit -> addNowPreview(edit) }
        }
    }

    /** `pattern` written for this moment, and its warning on a second line if it has one. */
    private fun nowPreview(pattern: String): String {
        val problem = NowPattern.problem(pattern)
        val shown = if (problem?.blocking == true) "" else NowPattern.format(pattern, java.time.LocalDateTime.now())
        val lines = listOfNotNull(
            shown.takeIf { it.isNotEmpty() }?.let { getString(R.string.pref_now_pattern_preview, it) },
            problem?.let { getString(nowProblemText(it)) },
        )
        return lines.joinToString("\n")
    }

    private fun nowProblemText(problem: NowPattern.Problem): Int = when (problem) {
        NowPattern.Problem.EMPTY -> R.string.pref_now_problem_empty
        NowPattern.Problem.NO_FIELD -> R.string.pref_now_problem_no_field
        NowPattern.Problem.LETTERS_AS_TEXT -> R.string.pref_now_problem_letters
        NowPattern.Problem.TWELVE_HOUR_NO_MARK -> R.string.pref_now_problem_twelve_hour
        NowPattern.Problem.OPEN_QUOTE -> R.string.pref_now_problem_open_quote
    }

    /** A line under the dialog's field, rewritten on every keystroke. */
    private fun addNowPreview(edit: android.widget.EditText) {
        val box = edit.parent as? ViewGroup ?: return
        val line = TextView(edit.context)
        line.setPadding(edit.paddingLeft, edit.paddingTop, edit.paddingRight, 0)
        box.addView(line, box.indexOfChild(edit) + 1)
        fun show() {
            line.text = nowPreview(edit.text?.toString().orEmpty())
        }
        edit.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = show()
        })
        show()
    }

    /** The size sliders persist while the thumb moves, so the preview follows it. */
    private fun wireSizePreview() {
        if (sizePreview() == null) return
        for (key in SIZE_SLIDERS) findPreference<SeekBarPreference>(key)?.updatesContinuously = true
    }

    /**
     * Rebuilds the picture from the saved settings, through the same height arithmetic and the
     * same layout chain the service uses.
     */
    private fun refreshSizePreview() {
        val preview = sizePreview() ?: return
        val ctx = context ?: return
        val prefs = preferenceManager.sharedPreferences ?: return
        val config = KeyboardConfig.from(prefs)
        val dm = resources.displayMetrics
        val keys = try {
            val bundled = (ctx.assets.list("layouts") ?: emptyArray()).map { it.removeSuffix(".json") }.toSet()
            val base = LayoutLoader.load(ctx.assets, "layouts/${AlphaLayouts.name(config, bundled)}.json")
            AlphaLayouts.build(base, config).keys
        } catch (e: IOException) {
            Log.w(TAG, "size preview layout", e)
            emptyList()
        } catch (e: JSONException) {
            Log.w(TAG, "size preview layout", e)
            emptyList()
        }
        val theme = KeyboardTheme.resolve(ctx, config.themeMode, config.themeColor, config.themeBrightness)
        // Both orientations whichever way the phone is held: each has its own height, and
        // landscape its own arrangement, so split can be on in one and off in the other.
        val short = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val long = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        fun spec(w: Float, h: Float, pct: Int, landscape: Boolean) = SizePreviewView.Spec(
            screenW = w,
            screenH = h,
            barPx = KeyboardHeights.barDp(config.suggestionBarDp, config.recentWords) * dm.density,
            handlePx = config.dragHandleDp * dm.density,
            boardPx = KeyboardHeights.boardPx(KeyboardHeights.targetPx(h.toInt(), dm.density, pct), KeyboardHeights.growth(config)).toFloat(),
            bottomPx = config.bottomPadDp * dm.density,
            sidePadPx = LayoutTransforms.sidePadPx(config.sidePadDp, dm.density, w),
            keys = keys,
            theme = theme,
            mode = config.layoutMode,
            landscapeArrangement = config.landscapeArrangement.takeIf {
                LandscapeArrangement.appliesTo(landscape, (w / dm.density).toInt(), config.wideArrangement)
            },
            splitGapPct = config.landscapeSplitGapPct,
            modeSplitGapPct = config.splitGapPct,
            keyGapPct = config.keyGapPct,
        )
        preview.show(
            spec(short, long, config.heightPct, landscape = false),
            spec(long, short, config.heightPctLandscape, landscape = true),
        )
    }


    // ------------------------------------------------------------------ changed settings

    /** Each row's default as it reported it, while the changed screen inflated the tree. */
    private val defaultsSeen = DefaultsRecorder()

    private val changedRows = ArrayList<Preference>()

    /**
     * One row per setting that differs from its default, read from the store each time the
     * screen shows, so a reset or a change made elsewhere is already reflected. The rows the
     * inflation built hold defaults, so only their titles and places are read.
     */
    private fun refreshChangedRows() {
        if (preferenceScreen?.key != SettingsSynonyms.CHANGED_SCREEN) return
        val ctx = context ?: return
        val screen = preferenceScreen ?: return
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx)
        val changed = ChangedSettings.changed(wholeTree(), withXmlDefaults(ctx), prefs.all)
        changedRows.forEach { screen.removePreference(it) }
        changedRows.clear()
        for ((i, entry) in changed.withIndex()) {
            val row = Preference(ctx).apply {
                order = i + 1
                title = entry.title
                summary = getString(R.string.pref_changed_in, entry.screenTitle)
                isPersistent = false
                isSingleLineTitle = false
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    offerReset(entry)
                    true
                }
            }
            screen.addPreference(row)
            changedRows.add(row)
        }
        findPreference<Preference>(CHANGED_NOTE_KEY)?.apply {
            order = 0
            setSummary(if (changed.isEmpty()) R.string.pref_changed_none else R.string.pref_changed_note_summary)
        }
        val resettable = changed.filter { ChangedSettings.resettable(it.key) }
        findPreference<Preference>(CHANGED_RESET_ALL_KEY)?.apply {
            order = Int.MAX_VALUE - 1
            isEnabled = resettable.isNotEmpty()
            setOnPreferenceClickListener {
                AlertDialog.Builder(ctx)
                    .setTitle(R.string.pref_changed_reset_all_title)
                    .setMessage(resources.getQuantityString(R.plurals.pref_changed_reset_all_message, resettable.size, resettable.size))
                    .setPositiveButton(R.string.pref_changed_reset) { _, _ -> reset(resettable.map { it.key }) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
        }
    }

    /** Open the setting where it lives, or put it back to its default. */
    private fun offerReset(entry: SettingsIndex.Entry) {
        val ctx = context ?: return
        val dialog = AlertDialog.Builder(ctx)
            .setTitle(entry.title)
            .setNeutralButton(R.string.pref_changed_open) { _, _ ->
                (activity as? SettingsActivity)?.revealSetting(entry.screenKey, entry.key)
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (ChangedSettings.resettable(entry.key)) {
            dialog.setPositiveButton(R.string.pref_changed_reset) { _, _ -> reset(listOf(entry.key)) }
        } else {
            dialog.setMessage(R.string.pref_changed_managed)
        }
        dialog.show()
    }

    /** Writes each key's default in one edit, or removes the key when its default is empty. */
    private fun reset(keys: List<String>) {
        val ctx = context ?: return
        val defaults = withXmlDefaults(ctx)
        val edit = androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx).edit()
        for (key in keys) {
            when (val d = ChangedSettings.defaultOf(key, defaults)) {
                is Boolean -> edit.putBoolean(key, d)
                is Int -> edit.putInt(key, d)
                is Long -> edit.putLong(key, d)
                is Float -> edit.putFloat(key, d)
                is String -> edit.putString(key, d)
                is Set<*> -> edit.putStringSet(key, d.filterIsInstance<String>().toSet())
                else -> edit.remove(key)
            }
        }
        edit.apply()
        refreshChangedRows()
    }

    /** The whole settings tree, reached from this screen's root: its rows, titles and screens. */
    private fun wholeTree(): List<SettingsIndex.Entry> {
        var top: PreferenceGroup = preferenceScreen ?: return emptyList()
        while (true) top = top.parent ?: break
        val out = ArrayList<SettingsIndex.Entry>()
        collectEntries(top, null, getString(R.string.settings_title), out)
        // The screen's own rows are not settings.
        return out.filter { it.screenKey != SettingsSynonyms.CHANGED_SCREEN && it.key != SettingsSynonyms.CHANGED_SCREEN }
    }

    /**
     * The recorded defaults of the rows whose XML gives one. A row with none reports its class's
     * fallback (false, 0, empty), which is not a default the keyboard reads.
     */
    private fun withXmlDefaults(ctx: android.content.Context): Map<String, Any?> {
        val keys = HashSet<String>()
        val parser = ctx.resources.getXml(R.xml.keyboard_prefs)
        try {
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG) continue
                val key = parser.getAttributeValue(ANDROID_NS, "key") ?: continue
                if (parser.getAttributeValue(ANDROID_NS, "defaultValue") != null) keys.add(key)
            }
        } catch (e: org.xmlpull.v1.XmlPullParserException) {
            Log.w(TAG, "settings defaults", e)
        } catch (e: IOException) {
            Log.w(TAG, "settings defaults", e)
        } finally {
            parser.close()
        }
        return defaultsSeen.seen.filterKeys { it in keys }
    }

    // ------------------------------------------------------------------ search

    /**
     * Every row of the whole tree, for [SettingsIndex].
     *
     * Read off the inflated screen, not parsed out of the XML: rows whose summary is their
     * selected list entry resolve themselves, a row added to the XML is searchable with no second
     * list to update, and there is no stored index to go stale.
     *
     * Only meaningful on the top-level fragment, where the whole tree is inflated.
     */
    fun searchEntries(): List<SettingsIndex.Entry> {
        val out = ArrayList<SettingsIndex.Entry>()
        val root = preferenceScreen ?: return out
        collectEntries(root, null, getString(R.string.settings_title), out)
        return out
    }

    private fun collectEntries(
        group: PreferenceGroup,
        screenKey: String?,
        screenTitle: String,
        out: MutableList<SettingsIndex.Entry>,
    ) {
        for (i in 0 until group.preferenceCount) {
            val child = group.getPreference(i)
            val key = child.key
            if (key == null) {
                // A heading has no key, but the rows under it are on the same screen.
                if (child is PreferenceGroup) collectEntries(child, screenKey, screenTitle, out)
                continue
            }
            val title = child.title?.toString().orEmpty()
            // The theme swatch is the only row with no title, and a result needs words.
            if (title.isNotEmpty()) {
                out.add(
                    SettingsIndex.Entry(
                        key = key,
                        title = title,
                        summary = child.summary?.toString().orEmpty(),
                        screenKey = screenKey,
                        screenTitle = screenTitle,
                        terms = SettingsSynonyms.termsFor(key),
                    ),
                )
            }
            // A subscreen is both a row you can find and a screen things live on.
            if (child is PreferenceScreen) {
                collectEntries(child, key, title, out)
            } else if (child is PreferenceGroup) {
                collectEntries(child, screenKey, screenTitle, out)
            }
        }
    }

    /**
     * Scrolls to [key] and flashes it, or remembers to once there is a list.
     *
     * The flash is on the row's foreground, so the preference keeps its own background and its
     * ripple: a repainted background would leave the row looking selected.
     */
    fun revealPreference(key: String) {
        revealKey = key
        applyReveal()
    }

    private fun applyReveal() {
        val key = revealKey ?: return
        if (!isAdded || view == null) return
        revealKey = null
        scrollToPreference(key)
        val list = listView ?: return
        list.post { flashRow(list, key) }
    }

    /**
     * The on-screen row for [key], found by its title.
     *
     * androidx maps a key to an adapter position, but `PreferenceGroupAdapter` is `@RestrictTo`
     * and using it is a lint error, which this project keeps at zero. The row has just been
     * scrolled to, so it is among the visible children, and its title is what a public API
     * exposes about it. Cost: of two rows with the same title, the upper one flashes.
     */
    private fun flashRow(list: RecyclerView, key: String) {
        val want = findPreference<Preference>(key)?.title?.toString() ?: return
        for (i in 0 until list.childCount) {
            val row = list.getChildAt(i) ?: continue
            val label = row.findViewById<TextView>(android.R.id.title) ?: continue
            if (label.text?.toString() == want) {
                flash(row)
                return
            }
        }
    }

    private fun flash(row: View) {
        val tv = TypedValue()
        row.context.theme.resolveAttribute(androidx.appcompat.R.attr.colorAccent, tv, true)
        val tint = if (tv.resourceId != 0) {
            androidx.core.content.ContextCompat.getColor(row.context, tv.resourceId)
        } else {
            tv.data
        }
        val wash = ColorDrawable(tint)
        row.foreground = wash
        ObjectAnimator.ofInt(wash, "alpha", FLASH_ALPHA, 0).apply {
            duration = FLASH_MS
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        row.foreground = null
                    }
                },
            )
            start()
        }
    }

    /**
     * One row per letter on the long-press screen (#8). Each shows the letter's built-in list for
     * the active language and opens pre-filled with it, so dropping one accent is one deletion.
     * Built in code because the built-in list is only known at runtime; a failure to read it
     * leaves the rows with nothing pre-filled instead of taking the screen down.
     */
    private fun addLetterRows() {
        val screen = preferenceScreen ?: return
        val ctx = context ?: return
        val perLanguage = try {
            builtInListsPerLanguage()
        } catch (e: IOException) {
            Log.w(TAG, "built-in long-press lists unavailable", e)
            emptyList()
        } catch (e: JSONException) {
            Log.w(TAG, "built-in long-press lists unavailable", e)
            emptyList()
        } catch (e: RuntimeException) {
            Log.w(TAG, "built-in long-press lists unavailable", e)
            emptyList()
        }
        // The names come from the code, so the help can never list fewer than work.
        val note = getString(R.string.pref_letter_alternates_note_summary) + ". " +
            getString(R.string.pref_letter_alternates_names, ActionRow.listTokenNames())
        findPreference<Preference>(LETTER_NOTE_KEY)?.summary = note
        val maps = perLanguage.map { it.second }
        val defaults = LetterDefaults.unionPerLetter(maps, KeyboardConfig.MAX_LETTER_ALTERNATES)
        val rows = ArrayList<EditTextPreference>()
        // A letter's built-in list is the first enabled language's that has the letter, the
        // active one first, so a Latin row still has one with a Cyrillic board active.
        fun builtInFor(c: Char): List<String> = maps.firstOrNull { c in it }?.get(c).orEmpty()
        for (c in 'a'..'z') rows.add(addLetterRow(screen, c, builtInFor(c), defaults[c].orEmpty(), note))
        // Then each enabled board in another script, under its language's name.
        val names = resources.getStringArray(R.array.language_entries)
        val codes = resources.getStringArray(R.array.language_values)
        val shown = ('a'..'z').toHashSet()
        for ((lang, lists) in perLanguage) {
            if (Alphabet.forLanguage(lang) == Alphabet.LATIN) continue
            val letters = lists.keys.filter { shown.add(it) }
            if (letters.isEmpty()) continue
            val group = PreferenceCategory(ctx).apply {
                title = names.getOrNull(codes.indexOf(lang)) ?: lang
                isIconSpaceReserved = false
            }
            screen.addPreference(group)
            for (c in letters) rows.add(addLetterRow(group, c, builtInFor(c), defaults[c].orEmpty(), note))
        }
        // The numbers row's digits, empty until a list is written; used while the row is on.
        val digits = PreferenceCategory(ctx).apply {
            title = getString(R.string.pref_number_row_lists_title)
            isIconSpaceReserved = false
        }
        screen.addPreference(digits)
        for (c in KeyboardConfig.LIST_DIGITS) rows.add(addLetterRow(digits, c, emptyList(), emptyList(), note))
        screen.addPreference(
            Preference(ctx).apply {
                key = RESET_LETTER_LISTS_KEY
                title = getString(R.string.pref_letter_alternates_reset_title)
                isSingleLineTitle = false
                summary = getString(R.string.pref_letter_alternates_reset_summary)
                isPersistent = false
                setOnPreferenceClickListener {
                    AlertDialog.Builder(ctx)
                        .setTitle(R.string.pref_letter_alternates_reset_title)
                        .setMessage(R.string.pref_letter_alternates_reset_message)
                        .setPositiveButton(android.R.string.ok) { _, _ -> rows.forEach { it.text = null } }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                    true
                }
            },
        )
    }

    // ------------------------------------------------------------------ symbol pages (#120)

    /** Each symbol page's row opens its editor and says whether its rows are edited. */
    private fun wireSymbolRows() {
        val prefs = preferenceManager.sharedPreferences ?: return
        for (page in 1..2) {
            val row = findPreference<Preference>("pref_symbol_rows_$page") ?: continue
            val ctx = row.context
            row.summary = SymbolRowsDialog.summary(ctx, prefs, page)
            row.setOnPreferenceClickListener {
                SymbolRowsDialog.show(ctx, prefs, page) { row.summary = SymbolRowsDialog.summary(ctx, prefs, page) }
                true
            }
        }
    }

    /**
     * One symbol per row below the symbol pages' editors, the two pages as they are now,
     * typed rows included; a symbol on both pages once. Each shows its built-in list and opens
     * pre-filled with it. Built in code because the pages are the user's; a page that cannot be
     * read leaves its rows out instead of taking the screen down.
     */
    private fun addSymbolRows() {
        val screen = preferenceScreen ?: return
        val ctx = context ?: return
        val prefs = preferenceManager.sharedPreferences ?: return
        val config = KeyboardConfig.from(prefs)
        val note = getString(R.string.pref_symbol_alternates_note_summary) + ". " +
            getString(R.string.pref_letter_alternates_names, ActionRow.listTokenNames())
        findPreference<Preference>(SYMBOL_NOTE_KEY)?.summary = note
        val shown = HashSet<String>()
        val rows = ArrayList<EditTextPreference>()
        for (page in 1..2) {
            val name = SymbolRows.pageName(page)
            val built = try {
                SymbolRows.apply(LayoutLoader.load(ctx.assets, "layouts/$name.json"), page, config.symbolRows(page))
            } catch (e: IOException) {
                Log.w(TAG, "symbol page $name", e)
                continue
            } catch (e: JSONException) {
                Log.w(TAG, "symbol page $name", e)
                continue
            }
            val group = PreferenceCategory(ctx).apply {
                title = getString(if (page == 2) R.string.pref_symbol_alternates_page2_title else R.string.pref_symbol_alternates_page1_title)
                isIconSpaceReserved = false
            }
            screen.addPreference(group)
            for (symbol in SymbolRows.symbolsOf(built)) {
                if (!shown.add(symbol)) continue
                val own = built.keys.firstOrNull { it.output == symbol }?.alternates.orEmpty()
                rows.add(addSymbolRow(group, symbol, own, note))
            }
        }
        // Last, below the lists; every list goes, those of symbols no longer on a page too.
        val reset = findPreference<Preference>(SYMBOL_RESET_KEY) ?: return
        screen.removePreference(reset)
        screen.addPreference(reset)
        reset.setOnPreferenceClickListener {
            AlertDialog.Builder(ctx)
                .setTitle(R.string.pref_letter_alternates_reset_title)
                .setMessage(R.string.pref_symbol_alternates_reset_message)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    rows.forEach { it.text = null }
                    val e = prefs.edit()
                    for (k in prefs.all.keys) if (Prefs.symbolOfAlternatesKey(k) != null) e.remove(k)
                    e.apply()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
    }

    /**
     * One symbol's row: its built-in list as the summary and the starting text, and a button that
     * fills the built-in list back in. The built-in list typed back, or nothing, is stored as no list.
     */
    private fun addSymbolRow(group: PreferenceGroup, symbol: String, own: List<String>, note: String): EditTextPreference {
        val ownText = own.joinToString(" ")
        val row = EditTextPreference(group.context)
        row.key = Prefs.symbolAlternatesKey(symbol)
        row.title = symbol
        row.isSingleLineTitle = false
        row.dialogTitle = getString(R.string.pref_letter_alternates_dialog_title, symbol)
        row.dialogMessage = note
        row.summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
            val t = p.text
            when {
                !t.isNullOrBlank() -> t
                own.isEmpty() -> getString(R.string.pref_letter_alternates_none)
                else -> getString(R.string.pref_letter_alternates_builtin, ownText)
            }
        }
        row.setOnBindEditTextListener { edit ->
            if (row.text.isNullOrBlank() && ownText.isNotEmpty()) {
                edit.setText(ownText)
                edit.setSelection(ownText.length)
            }
            if (ownText.isNotEmpty()) {
                (edit.parent as? ViewGroup)?.addView(
                    Button(edit.context).apply {
                        text = getString(R.string.pref_symbol_alternates_builtin_button)
                        setOnClickListener {
                            edit.setText(ownText)
                            edit.setSelection(ownText.length)
                        }
                    },
                )
            }
        }
        row.setOnPreferenceChangeListener { _, value ->
            val list = KeyboardConfig.parseAlternates(value as? String, KeyboardConfig.MAX_LETTER_ALTERNATES)
            if (list.isEmpty() || list == own) {
                row.text = null
                false
            } else {
                true
            }
        }
        group.addPreference(row)
        return row
    }

    /** One letter's row: its built-in list as the summary and the starting text, and Default. */
    private fun addLetterRow(
        group: PreferenceGroup,
        c: Char,
        own: List<String>,
        default: List<String>,
        note: String,
    ): EditTextPreference {
        val ownText = own.joinToString(" ")
        val letter = c.uppercaseChar().toString()
        val row = EditTextPreference(group.context)
        row.key = Prefs.letterAlternatesKey(c)
        row.title = letter
        row.isSingleLineTitle = false
        row.dialogTitle = getString(R.string.pref_letter_alternates_dialog_title, letter)
        row.dialogMessage = note
        row.summaryProvider = Preference.SummaryProvider<EditTextPreference> { p ->
            val t = p.text
            when {
                !t.isNullOrBlank() -> t
                own.isEmpty() -> getString(R.string.pref_letter_alternates_none)
                else -> getString(R.string.pref_letter_alternates_builtin, ownText)
            }
        }
        val defaultText = default.joinToString(" ")
        row.setOnBindEditTextListener { edit ->
            if (row.text.isNullOrBlank() && ownText.isNotEmpty()) {
                edit.setText(ownText)
                edit.setSelection(ownText.length)
            }
            // Beside the field, not a dialog button: EditTextPreference owns those.
            if (defaultText.isNotEmpty()) {
                (edit.parent as? ViewGroup)?.addView(
                    Button(edit.context).apply {
                        text = getString(R.string.pref_letter_alternates_default)
                        setOnClickListener {
                            edit.setText(defaultText)
                            edit.setSelection(defaultText.length)
                        }
                    },
                )
            }
        }
        // The built-in list typed back, or nothing, is no override: stored as absent so a
        // later change to the language's own list still reaches this letter.
        row.setOnPreferenceChangeListener { _, value ->
            val list = KeyboardConfig.parseAlternates(value as? String, KeyboardConfig.MAX_LETTER_ALTERNATES)
            if (list.isEmpty() || list == own) {
                row.text = null
                false
            } else {
                true
            }
        }
        group.addPreference(row)
        return row
    }

    /**
     * Each enabled language's long-press lists as the keyboard would build them with no list of
     * the user's, the active language first, keyed by its board's letters.
     */
    private fun builtInListsPerLanguage(): List<Pair<String, Map<Char, List<String>>>> {
        val ctx = context ?: return emptyList()
        val prefs = preferenceManager.sharedPreferences ?: return emptyList()
        val config = KeyboardConfig.from(prefs).copy(letterAlternates = emptyMap())
        val bundled = (ctx.assets.list("layouts") ?: emptyArray()).map { it.removeSuffix(".json") }.toSet()
        val langs = (listOf(config.language) + config.enabledLanguages).distinct()
        return langs.map { lang ->
            val c = config.copy(language = lang)
            val base = LayoutLoader.load(ctx.assets, "layouts/${AlphaLayouts.name(c, bundled)}.json")
            lang to AlphaLayouts.build(base, c).keys
                .filter { it.isLetter }
                .associate { it.output[0] to it.alternates }
        }
    }

    /**
     * No preference on this screen has an icon, so none should reserve the icon gutter, which on
     * a 21:9 phone squeezes the description column.
     *
     * Walked in code, not set per element in the XML: a new row would arrive without the
     * attribute, and this also reaches the categories and the theme preview.
     */
    private fun dropIconSpace(group: PreferenceGroup) {
        group.isIconSpaceReserved = false
        for (i in 0 until group.preferenceCount) {
            val child = group.getPreference(i)
            child.isIconSpaceReserved = false
            if (child is PreferenceGroup) dropIconSpace(child)
        }
    }

    /**
     * Points the traces row at the DEV build's trace screen, or removes it in a build that has
     * none. Removed rather than hidden, so search, which walks every row, cannot find it either.
     */
    private fun wireTraceScreen() {
        // The developer build switches each part of the decoder on the trace screen, so the
        // release build's one decoder switch would do nothing there.
        if (context?.let { TraceScreen.intent(it) } != null) {
            findPreference<Preference>(Prefs.NEURAL_DECODER)?.let { it.parent?.removePreference(it) }
        }
        val pref = findPreference<Preference>(TraceScreen.PREF_KEY) ?: return
        val intent = context?.let { TraceScreen.intent(it) }
        if (intent != null) pref.intent = intent else pref.parent?.removePreference(pref)
    }

    /**
     * The version of the build that is running.
     *
     * Read from the installed package, not a compile-time constant, so the line says which APK is
     * on this phone. The debug build reports its `-dev` suffix, so the row also tells the two
     * installed apps apart.
     */
    private fun showVersion() {
        val pref = findPreference<Preference>(VERSION_KEY) ?: return
        val ctx = context ?: return
        pref.summary = try {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            "${info.versionName} ($code)"
        } catch (e: PackageManager.NameNotFoundException) {
            // Cannot happen for our own package; a blank row is better than a crash.
            ""
        }
    }

    /**
     * Keeps the palette swatch under the hue slider in step with the three preferences that decide
     * it. The change listeners take the new value from the callback: onPreferenceChange runs
     * before the value is persisted, so reading preferences here would show the previous palette.
     */
    private fun wireThemePreview(night: Boolean) {
        // One trail swatch, painted with the day theme's accent.
        if (!night) wireTrailSwatch()
        fun key(k: String) = if (night) Prefs.nightTwin(k) else k
        val preview = findPreference<ThemePreviewPreference>(key(PREVIEW_KEY)) ?: return
        val hue = findPreference<SeekBarPreference>(key(Prefs.THEME_HUE))
        val exact = findPreference<ColorHexPreference>(key(Prefs.THEME_COLOR_HEX))
        val mode = findPreference<ListPreference>(key(Prefs.THEME_MODE))
        val brightness = findPreference<ListPreference>(key(Prefs.THEME_BRIGHTNESS))

        // Repaint while the thumb moves; otherwise the swatch only catches up on release.
        hue?.updatesContinuously = true

        fun refresh(
            newHue: Int? = null,
            newMode: String? = null,
            newBrightness: String? = null,
            newExact: Int? = null,
        ) {
            val prefs = preferenceManager.sharedPreferences ?: return
            // KeyboardConfig owns the migration from the retired colour list, so going through it
            // keeps the swatch correct on first open, before the hue preference is written.
            val config = KeyboardConfig.from(LookSets.view(prefs, night))
            val primary = newExact
                ?: newHue?.let { KeyboardTheme.primaryForHue(it.toFloat()) }
                ?: config.themeColor
            exact?.fallbackColor = primary
            val resolvedMode = newMode ?: config.themeMode
            val theme = KeyboardTheme.resolve(
                requireContext(),
                resolvedMode,
                primary,
                newBrightness ?: config.themeBrightness,
            )
            // The "theme colour" trail follows the accent, so its swatch moves with the theme.
            if (!night) trailSwatch?.themeAccentHue = theme.accentHue
            // Grayed out, not hidden, where the theme ignores them: the rows stay findable and
            // the preview note says why they do nothing.
            hue?.isEnabled = KeyboardTheme.hueAffects(resolvedMode)
            exact?.isEnabled = KeyboardTheme.hueAffects(resolvedMode)
            brightness?.isEnabled = !ThemePresets.isPreset(resolvedMode)
            preview.show(
                theme,
                getString(
                    when {
                        KeyboardTheme.hueAffects(resolvedMode) -> R.string.theme_preview_note_custom
                        ThemePresets.isPreset(resolvedMode) -> R.string.theme_preview_note_preset
                        else -> R.string.theme_preview_note_fixed
                    },
                ),
            )
        }

        hue?.setOnPreferenceChangeListener { _, value ->
            // The slider takes over again: an exact colour would otherwise hide every move.
            exact?.clear()
            refresh(newHue = value as? Int)
            true
        }
        exact?.setOnPreferenceChangeListener { _, value ->
            val c = KeyboardConfig.exactColor(value as? String) ?: return@setOnPreferenceChangeListener false
            // The slider follows, so the two rows never disagree about the hue.
            hue?.value = Math.round(Hsv.hueOf(c)).coerceIn(0, 360)
            refresh(newExact = c)
            true
        }
        mode?.setOnPreferenceChangeListener { _, value ->
            refresh(newMode = value as? String)
            true
        }
        brightness?.setOnPreferenceChangeListener { _, value ->
            refresh(newBrightness = value as? String)
            true
        }
        if (night) wireLookSets(hue, exact, mode, brightness) { refresh() }
        refresh()
    }

    /**
     * The night theme's switch. The first time it is turned on, the night rows start as a copy of
     * the day theme ([LookSets.seed]); the rows were inflated with their defaults, so they are
     * set again from what was stored.
     */
    private fun wireLookSets(
        hue: SeekBarPreference?,
        exact: ColorHexPreference?,
        mode: ListPreference?,
        brightness: ListPreference?,
        refresh: () -> Unit,
    ) {
        findPreference<SwitchPreferenceCompat>(Prefs.LOOK_SETS)?.setOnPreferenceChangeListener { _, on ->
            val prefs = preferenceManager.sharedPreferences
            if (on == true && prefs != null && LookSets.seed(prefs)) {
                val night = LookSets.view(prefs, true)
                mode?.value = night.getString(Prefs.THEME_MODE, Prefs.DEFAULT_THEME_MODE)
                brightness?.value = night.getString(Prefs.THEME_BRIGHTNESS, Prefs.DEFAULT_THEME_BRIGHTNESS)
                // A day hue never written leaves the twin unwritten too; the slider shows the
                // colour KeyboardConfig derives, as the day slider does.
                hue?.value = night.getInt(Prefs.THEME_HUE, Math.round(Hsv.hueOf(KeyboardConfig.from(night).themeColor)))
                // Setting the slider here calls no change listener, so the exact colour the
                // seed copied stays; its row only has to show it.
                exact?.reload()
                refresh()
            }
            true
        }
    }

    /**
     * The trail colour row shows the colour it is set to as a dot in its icon slot: a list
     * summary saying "Custom hue" or "Theme colour" did not show which colour that was. Rainbow
     * is a sweep of every hue. Fed new values from the change callbacks, before they persist.
     */
    private inner class TrailSwatch(private val row: ListPreference) {
        var mode: String? = row.value
            set(v) {
                field = v
                paint()
                customHueRow?.isEnabled = v == TRAIL_CUSTOM
                exactRow?.isEnabled = v == KeyboardConfig.TRAIL_EXACT
            }
        var customHueRow: HueSliderPreference? = null
            set(v) { field = v; v?.isEnabled = mode == TRAIL_CUSTOM }
        var exactRow: ColorHexPreference? = null
            set(v) { field = v; v?.isEnabled = mode == KeyboardConfig.TRAIL_EXACT }
        var exactHex: String? = preferenceManager.sharedPreferences
            ?.getString(Prefs.TRAIL_COLOR_HEX, null)
            set(v) { field = v; paint() }
        var customHue: Int = preferenceManager.sharedPreferences
            ?.getInt(Prefs.TRAIL_COLOR_CUSTOM_HUE, 200) ?: 200
            set(v) { field = v; paint() }
        var themeAccentHue: Float = 0f
            set(v) { field = v; paint() }

        fun paint() {
            val px = (TRAIL_DOT_DP * resources.displayMetrics.density).toInt()
            row.icon = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(px, px)
                when (mode) {
                    "rainbow", null -> {
                        gradientType = GradientDrawable.SWEEP_GRADIENT
                        colors = IntArray(7) { i -> Hsv.toColor(i * 60f % 360f, TRAIL_SAT, 1f) }
                    }
                    "theme" -> setColor(Hsv.toColor(themeAccentHue, TRAIL_SAT, 1f))
                    KeyboardConfig.TRAIL_EXACT -> setColor(
                        KeyboardConfig.exactColor(exactHex)
                            ?: Hsv.toColor(customHue.toFloat(), TRAIL_SAT, 1f),
                    )
                    else -> setColor(
                        Hsv.toColor(KeyboardConfig.trailHueFor(mode, customHue), TRAIL_SAT, 1f),
                    )
                }
            }
        }
    }

    private var trailSwatch: TrailSwatch? = null

    private fun wireTrailSwatch() {
        val row = findPreference<ListPreference>(Prefs.TRAIL_COLOR) ?: return
        val swatch = TrailSwatch(row)
        trailSwatch = swatch
        row.setOnPreferenceChangeListener { _, value ->
            swatch.mode = value as? String
            true
        }
        val customHue = findPreference<HueSliderPreference>(Prefs.TRAIL_COLOR_CUSTOM_HUE)
        customHue?.setOnPreferenceChangeListener { _, value ->
            (value as? Int)?.let { swatch.customHue = it }
            true
        }
        // Only the custom-hue trail reads the slider.
        swatch.customHueRow = customHue
        val exact = findPreference<ColorHexPreference>(Prefs.TRAIL_COLOR_HEX)
        exact?.fallbackColor = Hsv.toColor(swatch.customHue.toFloat(), TRAIL_SAT, 1f)
        exact?.setOnPreferenceChangeListener { _, value ->
            swatch.exactHex = value as? String
            true
        }
        swatch.exactRow = exact
        // Covers screens without the theme rows, where wireThemePreview never sets the accent.
        preferenceManager.sharedPreferences?.let { prefs ->
            val config = KeyboardConfig.from(prefs)
            swatch.themeAccentHue = KeyboardTheme.resolve(
                requireContext(), config.themeMode, config.themeColor, config.themeBrightness,
            ).accentHue
        }
    }

    // ------------------------------------------------------------------ background image

    // The system picker hands back one image the user chose; no storage permission is asked.
    private val pickBackdrop =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importBackdrop(uri)
        }

    /**
     * The reset row bumps a counter in the thumb positions' own file; the keyboard service, in
     * this process, hears it and forgets what it holds in memory too. Clearing the stored text
     * here as well covers a service that is not running.
     */
    private fun wireFingerOffsetsReset() {
        val row = findPreference<Preference>(Prefs.FINGER_OFFSETS_RESET_ROW) ?: return
        row.setOnPreferenceClickListener {
            val ctx = requireContext()
            AlertDialog.Builder(ctx)
                .setTitle(R.string.pref_finger_offsets_reset_title)
                .setMessage(R.string.pref_finger_offsets_reset_message)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    val file = ctx.applicationContext.getSharedPreferences(Prefs.TOUCH_MODEL_FILE, android.content.Context.MODE_PRIVATE)
                    val next = file.getInt(Prefs.TOUCH_MODEL_RESET, 0) + 1
                    file.edit().clear().putInt(Prefs.TOUCH_MODEL_RESET, next).apply()
                    Toast.makeText(ctx, R.string.pref_finger_offsets_reset_done, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            true
        }
    }

    /** The image row picks a picture, or offers another, a new cut or none once one is set. */
    private fun wireBackdrop() {
        val row = findPreference<Preference>(BACKDROP_ROW_KEY) ?: return
        row.setOnPreferenceClickListener {
            val ctx = requireContext()
            val prefs = preferenceManager.sharedPreferences
            if (prefs != null && BackdropStore.isSet(ctx, prefs)) {
                AlertDialog.Builder(ctx)
                    .setTitle(R.string.backdrop_title)
                    .setItems(
                        arrayOf(
                            getString(R.string.backdrop_change), getString(R.string.backdrop_adjust),
                            getString(R.string.backdrop_remove),
                        ),
                    ) { _, which ->
                        when (which) {
                            0 -> pickBackdrop.launch(arrayOf("image/*"))
                            1 -> startActivity(Intent(ctx, BackdropCropActivity::class.java))
                            else -> removeBackdrop()
                        }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            } else {
                pickBackdrop.launch(arrayOf("image/*"))
            }
            true
        }
        refreshBackdropRow()
    }

    /** The row says whether an image is set; its two opacities only act while one is. */
    private fun wireDictationKeyboard() {
        findPreference<Preference>(Prefs.DICTATION_KEYBOARD)?.setOnPreferenceClickListener {
            pickDictationKeyboard()
            true
        }
        refreshDictationKeyboard()
    }

    /**
     * The voice key's keyboard (upstream Kinetica 4.0): automatic, or any keyboard turned on, for one
     * whose own voice button the user prefers. One turned off is not listed.
     */
    private fun pickDictationKeyboard() {
        val ctx = context ?: return
        val keyboards = VoiceInput.keyboards(ctx)
        val rows = listOf(getString(R.string.pref_dictation_keyboard_auto)) +
            keyboards.map { it.loadLabel(ctx.packageManager).toString() }
        AlertDialog.Builder(ctx)
            .setTitle(R.string.pref_dictation_keyboard_title)
            .setItems(rows.toTypedArray()) { _, which ->
                VoiceInput.choose(ctx, if (which == 0) null else keyboards[which - 1].id)
                refreshDictationKeyboard()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refreshDictationKeyboard() {
        val pref = findPreference<Preference>(Prefs.DICTATION_KEYBOARD) ?: return
        val ctx = context ?: return
        val chosen = VoiceInput.chosen(ctx)
        val keyboard = chosen?.let { id -> VoiceInput.keyboards(ctx).firstOrNull { it.id == id } }
        pref.summary = when {
            chosen == null -> getString(R.string.pref_dictation_keyboard_summary_auto)
            keyboard == null -> getString(R.string.pref_dictation_keyboard_summary_off)
            else -> getString(R.string.pref_dictation_keyboard_summary_set, keyboard.loadLabel(ctx.packageManager))
        }
    }

    private fun refreshBackdropRow() {
        val row = findPreference<Preference>(BACKDROP_ROW_KEY) ?: return
        val ctx = context ?: return
        val prefs = preferenceManager.sharedPreferences ?: return
        val set = BackdropStore.isSet(ctx, prefs)
        row.setSummary(if (set) R.string.backdrop_set else R.string.backdrop_none)
        findPreference<Preference>(Prefs.BACKDROP_ALPHA)?.isEnabled = set
        findPreference<Preference>(Prefs.KEY_ALPHA)?.isEnabled = set
    }

    /**
     * Copies the picked image in off the main thread, then opens the crop screen on it; that
     * screen's Save makes it the image and writes the stamp the keyboard watches.
     */
    private fun importBackdrop(uri: Uri) {
        val app = requireContext().applicationContext
        val dm = resources.displayMetrics
        val maxLong = maxOf(dm.widthPixels, dm.heightPixels)
        val main = Handler(Looper.getMainLooper())
        Thread({
            val ok = try {
                BackdropStore.import(app, uri, maxLong)
                true
            } catch (e: IOException) {
                Log.w(TAG, "background image not imported", e)
                false
            } catch (e: SecurityException) {
                Log.w(TAG, "background image not readable", e)
                false
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "background image too large", e)
                false
            }
            main.post {
                val host = activity
                when {
                    !ok -> Toast.makeText(app, R.string.backdrop_failed, Toast.LENGTH_LONG).show()
                    // The settings closed while the copy ran: nothing to fit it in, so it goes.
                    host == null -> BackdropStore.dropPending(app)
                    else -> host.startActivity(
                        Intent(host, BackdropCropActivity::class.java).putExtra(BackdropCropActivity.EXTRA_PENDING, true),
                    )
                }
                refreshBackdropRow()
            }
        }, "duet-backdrop-import").start()
    }

    private fun removeBackdrop() {
        val ctx = requireContext()
        BackdropStore.remove(ctx)
        preferenceManager.sharedPreferences?.edit()
            ?.putString(Prefs.BACKDROP, "")
            ?.remove(Prefs.BACKDROP_CROP)
            ?.remove(Prefs.BACKDROP_CROP_LANDSCAPE)
            ?.apply()
        refreshBackdropRow()
    }

    private var revealKey: String? = null

    internal companion object {
        /** An XML other than the settings tree to inflate, for the guided setup. */
        const val ARG_XML = "com.kinetica.keyboard.settings.XML"

        /** One step of the guided setup: [screen] of setup_prefs.xml. */
        fun forSetup(screen: String): KeyboardPrefsFragment = KeyboardPrefsFragment().apply {
            arguments = Bundle().apply {
                putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, screen)
                putInt(ARG_XML, R.xml.setup_prefs)
            }
        }

        const val CHANGED_NOTE_KEY = "pref_changed_note"
        const val CHANGED_RESET_ALL_KEY = "pref_changed_reset_all"
        const val TAG = "KineticaPrefs"
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val RESET_LETTER_LISTS_KEY = "pref_letter_alternates_reset"
        const val LETTER_NOTE_KEY = "pref_letter_alternates_note"
        const val SYMBOL_NOTE_KEY = "pref_symbol_alternates_note"
        const val SYMBOL_RESET_KEY = "pref_symbol_alternates_reset"
        const val PREVIEW_KEY = "pref_theme_preview"
        const val BACKDROP_ROW_KEY = "pref_backdrop_image"
        const val TRAIL_DOT_DP = 24f
        const val TRAIL_CUSTOM = "custom"
        // TrailRenderer's stroke saturation, so the dot is the colour the trail draws.
        const val TRAIL_SAT = 0.85f
        val SIZE_PREVIEW_KEYS = listOf("pref_size_preview", "pref_bar_preview")
        val SIZE_SLIDERS = listOf(
            Prefs.KEYBOARD_HEIGHT_PCT, Prefs.KEYBOARD_HEIGHT_PCT_LANDSCAPE, Prefs.SUGGESTION_BAR_DP,
            Prefs.SIDE_PAD_DP, Prefs.BOTTOM_PAD_DP, Prefs.DRAG_HANDLE_DP, Prefs.LANDSCAPE_SPLIT_GAP_PCT, Prefs.SPLIT_GAP_PCT,
            Prefs.HOME_ROW_SPREAD_PCT, Prefs.SPACE_ROW_GAP_PCT, Prefs.KEY_GAP_PCT,
            Prefs.NUMBER_ROW_SIZE_PCT, Prefs.BOTTOM_ROW_SIZE_PCT,
        )
        const val VERSION_KEY = "pref_version"
        // Visible enough to find by eye, faint enough not to read as a selection, and long
        // enough to still be fading when the scroll settles.
        const val FLASH_ALPHA = 90
        const val FLASH_MS = 900L
    }
}
