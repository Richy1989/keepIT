package org.hyperstarit.keepitapp.data

import android.app.UiModeManager
import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The theme a user picks in Settings. The keys are the web's (`UserSettings.Theme`), and so are the
 * labels, Auto included, so the two pickers read alike — but the choice is **this device's**: it is
 * never sent to the server, and the web's choice never reaches the phone (ARCHITECTURE.md "UI &
 * design parity").
 */
enum class ThemePref(val key: String, val label: String) {
    Light("light", "Light"),
    Dim("dim", "Dim"),
    Dark("dark", "Dark"),

    /** Follows the phone's dark mode, between Light and Dark. */
    System("system", "Auto");

    /** The `UiModeManager` night mode that matches: Auto leaves it to the phone. */
    val nightMode: Int
        get() = when (this) {
            Light -> UiModeManager.MODE_NIGHT_NO
            Dim, Dark -> UiModeManager.MODE_NIGHT_YES
            System -> UiModeManager.MODE_NIGHT_AUTO
        }

    companion object {
        /** Dim: the look the app had before it had a setting, so an update changes nothing. */
        val Default = Dim

        /** A stored key back to its preference; anything unknown or missing is [Default]. */
        fun fromKey(key: String?): ThemePref = entries.firstOrNull { it.key == key } ?: Default
    }
}

/**
 * How the notes list lays its cards out: side by side in columns, or one under another. Like the
 * theme it is this device's choice, never synced — a phone and a tablet want different ones.
 */
enum class NotesLayout(val key: String) {
    Grid("grid"),
    List("list");

    companion object {
        /** The grid; anything unknown or missing is it. */
        fun fromKey(key: String?): NotesLayout = entries.firstOrNull { it.key == key } ?: Grid
    }
}

/**
 * How large note text is drawn: one scale, two places that each keep their own — the notes inside
 * the app ([Appearance.noteTextSize]) and the home-screen widget ([Appearance.widgetTextSize]).
 * Like the theme it is this device's choice, never synced: a phone and a tablet want different ones.
 *
 * Only a note's own words scale (title, body, checklist items); the app's controls, labels and
 * dates stay as they are, so a larger size never crowds a toolbar. The [scale] multiplies the `sp`
 * values themselves, so the phone's font size — and Android 14's nonlinear curve — still apply on top.
 *
 * The keys are stored: never rename one.
 */
enum class TextSizePref(val key: String, val label: String, val scale: Float) {
    Small("small", "Small", 0.9f),
    Default("default", "Default", 1f),
    Large("large", "Large", 1.15f),
    Larger("larger", "Larger", 1.3f);

    companion object {
        /** Anything unknown or missing is [Default]: the size the app had before the setting existed. */
        fun fromKey(key: String?): TextSizePref = entries.firstOrNull { it.key == key } ?: Default
    }
}

/**
 * Where [ThemePref], [NotesLayout] and the two [TextSizePref]s live: app-private SharedPreferences,
 * read synchronously so the very first frame is already in the right theme and size, and by the
 * widget, which renders with no UI in the process.
 *
 * The choice is also handed to the system as this app's night mode
 * ([UiModeManager.setApplicationNightMode]), which the system keeps across restarts. That is what
 * makes a cold start look right *before* any of our code runs: the launch splash and the window
 * behind the first frame come from `values/` or `values-night/` themes, and without it they would
 * follow the phone — a white flash on every start for someone on Dim with a light phone, and the
 * reverse for Light on a dark one.
 */
class Appearance(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(read(appContext))

    /** The current choice; the theme, the system bars and the widget all follow it. */
    val theme: StateFlow<ThemePref> = _theme

    private val _notesLayout = MutableStateFlow(NotesLayout.fromKey(prefs.getString(KEY_NOTES_LAYOUT, null)))

    /** Columns or a single list, switched from the notes screen's top bar. */
    val notesLayout: StateFlow<NotesLayout> = _notesLayout

    private val _noteTextSize = MutableStateFlow(TextSizePref.fromKey(prefs.getString(KEY_NOTE_TEXT_SIZE, null)))

    /** How large notes' own text is drawn in the app: the cards and the editor. */
    val noteTextSize: StateFlow<TextSizePref> = _noteTextSize

    fun setNoteTextSize(size: TextSizePref) {
        prefs.edit().putString(KEY_NOTE_TEXT_SIZE, size.key).apply()
        _noteTextSize.value = size
    }

    private val _widgetTextSize = MutableStateFlow(readWidgetTextSize(appContext))

    /** How large notes' text is drawn on the home-screen widget; a change re-renders it. */
    val widgetTextSize: StateFlow<TextSizePref> = _widgetTextSize

    fun setWidgetTextSize(size: TextSizePref) {
        prefs.edit().putString(KEY_WIDGET_TEXT_SIZE, size.key).apply()
        _widgetTextSize.value = size
    }

    fun setNotesLayout(layout: NotesLayout) {
        prefs.edit().putString(KEY_NOTES_LAYOUT, layout.key).apply()
        _notesLayout.value = layout
    }

    fun setTheme(pref: ThemePref) {
        prefs.edit().putString(KEY_THEME, pref.key).apply()
        _theme.value = pref
        applyNightMode()
    }

    /**
     * Hands the current choice to the system. Also run at startup, because the system's copy is not
     * part of a backup: a phone restored from one has the preference but not the night mode.
     */
    fun applyNightMode() {
        val manager = appContext.getSystemService(UiModeManager::class.java) ?: return
        runCatching { manager.setApplicationNightMode(_theme.value.nightMode) }
    }

    companion object {
        /** Read by name in `WidgetCompositionSmokeTest`, which writes it as data. */
        const val PREFS_NAME = "keepit_appearance"
        const val KEY_THEME = "theme"
        const val KEY_NOTES_LAYOUT = "notes_layout"

        /** Read by name in `WidgetCompositionSmokeTest`, like [KEY_THEME]. */
        const val KEY_NOTE_TEXT_SIZE = "note_text_size"
        const val KEY_WIDGET_TEXT_SIZE = "widget_text_size"

        /** The stored choice, for callers outside the app's container (the widget). */
        fun read(context: Context): ThemePref = ThemePref.fromKey(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_THEME, null),
        )

        /** The widget's text size, for the widget itself, which renders outside the app's container. */
        fun readWidgetTextSize(context: Context): TextSizePref = TextSizePref.fromKey(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_WIDGET_TEXT_SIZE, null),
        )
    }
}
