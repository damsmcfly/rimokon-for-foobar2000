package app.rimokon

import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import app.rimokon.core.BarItems
import app.rimokon.core.Colors
import app.rimokon.core.Palette
import app.rimokon.core.ReturnPoint
import app.rimokon.core.Tone
import app.rimokon.ui.BarItem
import app.rimokon.ui.MARGIN

/** How the app looks and behaves. The computers to connect to are kept by [Player]. */
object Settings {
    /** Every accent but [CUSTOM] is a theme overlay, so that dialogs and text fields follow it too. */
    enum class Accent(val style: Int, val color: Int, val title: Int) {
        RED(R.style.Accent_Red, R.color.accent_red, R.string.red),
        ORANGE(R.style.Accent_Orange, R.color.accent_orange, R.string.orange),
        YELLOW(R.style.Accent_Yellow, R.color.accent_yellow, R.string.yellow),
        GREEN(R.style.Accent_Green, R.color.accent_green, R.string.green),
        TEAL(R.style.Accent_Teal, R.color.accent_teal, R.string.teal),
        BLUE(R.style.Accent_Blue, R.color.accent_blue, R.string.blue),
        PURPLE(R.style.Accent_Purple, R.color.accent_purple, R.string.purple),
        PINK(R.style.Accent_Pink, R.color.accent_pink, R.string.pink),
        WALLPAPER(R.style.Accent_Wallpaper, R.color.accent_wallpaper, R.string.wallpaper),
        CUSTOM(0, 0, R.string.custom);

        /** Its name in the palettes; null for the wallpaper's and the user's own color. */
        val tone get() = Tone.values().find { it.name == name }

        companion object {
            /** Android only shares the wallpaper's colors since version 12. */
            val available get() = values().filter { it != WALLPAPER || Build.VERSION.SDK_INT >= 31 }
            private val fixed = values().filter { it != WALLPAPER && it != CUSTOM }

            /** Themes can't have any color, so the few things we can't color ourselves get the most similar one. */
            fun similar(context: Context, color: Int) = fixed[Colors.nearest(color, fixed.map { context.getColor(it.color) })]
        }
    }

    /** Android's own setting is followed unless the user chooses otherwise. */
    enum class Brightness(val title: Int) {
        SYSTEM(R.string.theme_system),
        DARK(R.string.theme_dark),
        LIGHT(R.string.theme_light)
    }

    /** On top of Android's own font size. */
    enum class TextSize(val factor: Float, val title: Int) {
        SMALL(.87f, R.string.text_small),
        NORMAL(1f, R.string.text_normal),
        LARGE(1.15f, R.string.text_large),
        LARGEST(1.3f, R.string.text_largest)
    }

    /** Half the width of the artwork, which makes it a circle. */
    const val MAX_CORNERS = 50
    private const val DEFAULT_CORNERS = 4

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) { prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE) }

    var brightness: Brightness
        get() = Brightness.values().find { it.name == prefs.getString("brightness", null) } ?: Brightness.SYSTEM
        set(value) = prefs.edit().putString("brightness", value.name).apply()

    /** Since version 12, Android does this itself, also for the screen it shows while the app starts. */
    fun applyBrightness(context: Context) {
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(UiModeManager::class.java).setApplicationNightMode(when (brightness) {
            Brightness.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
            Brightness.DARK -> UiModeManager.MODE_NIGHT_YES
            Brightness.LIGHT -> UiModeManager.MODE_NIGHT_NO
        })
    }

    var textSize: TextSize
        get() = TextSize.values().find { it.name == prefs.getString("text_size", null) } ?: TextSize.NORMAL
        set(value) = prefs.edit().putString("text_size", value.name).apply()

    /** What has to change in the configuration of an activity or, without [withText], of the widget; null for nothing. */
    fun override(base: Configuration, withText: Boolean = true): Configuration? {
        // Newer versions know the brightness already, see [applyBrightness]
        val ownNight = Build.VERSION.SDK_INT < 31 && brightness != Brightness.SYSTEM
        val factor = if (withText) textSize.factor else 1f
        if (!ownNight && factor == 1f) return null
        return Configuration().apply {
            // Zero leaves it as it is, like everything else
            fontScale = if (factor == 1f) 0f else base.fontScale * factor
            if (ownNight) {
                val night = if (brightness == Brightness.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
                uiMode = base.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or night
            }
        }
    }

    var accent: Accent
        get() = Accent.available.find { it.name == prefs.getString("accent", null) } ?: Accent.RED
        set(value) = prefs.edit().putString("accent", value.name).apply()

    /** The color for [Accent.CUSTOM], as chosen; null if there never was one. */
    var customAccent: Int?
        get() = if (prefs.contains("custom_accent")) prefs.getInt("custom_accent", 0) else null
        private set(value) = prefs.edit().apply { if (value == null) remove("custom_accent") else putInt("custom_accent", value) }.apply()

    fun useCustomAccent(color: Int) {
        if (accent != Accent.CUSTOM) prefs.edit().putString("accent_before", accent.name).apply()
        customAccent = color
        accent = Accent.CUSTOM
    }

    /** Forgets the user's own color, and goes back to the accent from before if it was in use. */
    fun resetCustomAccent() {
        customAccent = null
        if (accent == Accent.CUSTOM) accent = Accent.available.find { it.name == prefs.getString("accent_before", null) } ?: Accent.RED
    }

    /** The colors for dark and for light mode, by the id of a [Palette]. */
    var darkPalette: String
        get() = prefs.getString("dark_palette", null) ?: Palette.DEFAULT_DARK
        set(value) = prefs.edit().putString("dark_palette", value).apply()

    var lightPalette: String
        get() = prefs.getString("light_palette", null) ?: Palette.DEFAULT_LIGHT
        set(value) = prefs.edit().putString("light_palette", value).apply()

    /** Space around the artwork on the Playing tab, in dp. */
    var artworkPadding: Int
        get() = prefs.getInt("artwork_padding", MARGIN).coerceIn(0, MARGIN)
        set(value) = prefs.edit().putInt("artwork_padding", value).apply()

    /** Start on the tab which was open last, instead of always on [startTab]. */
    var resumeTab: Boolean
        get() = prefs.getBoolean("resume_tab", true)
        set(value) = prefs.edit().putBoolean("resume_tab", value).apply()

    /** What the bottom bar shows, in this order. There is always at least one. */
    var barItems: List<BarItem>
        get() = BarItems.parse(prefs.getString("bar_items", null), BarItem.values().toList(), BarItem.default)
        set(value) = prefs.edit().putString("bar_items", BarItems.format(value)).apply()

    var startTab: BarItem
        get() = barItem("start_item", "start_tab")
        set(value) = prefs.edit().putString("start_item", value.name).apply()

    var lastTab: BarItem
        get() = barItem("last_item", "last_tab")
        set(value) = prefs.edit().putString("last_item", value.name).apply()

    /** Up to version 2.6 only the position was saved, as [oldKey]. Falls back to the first one in the bar. */
    private fun barItem(key: String, oldKey: String): BarItem {
        val items = barItems
        val name = prefs.getString(key, null) ?: BarItem.default.getOrNull(prefs.getInt(oldKey, 0))?.name
        return items.find { it.name == name } ?: items.find { it != BarItem.SETTINGS } ?: items.first()
    }

    /** What was last chosen from the media menu. */
    var mediaView: BarItem
        get() = BarItem.media.find { it.name == prefs.getString("media_view", null) } ?: BarItem.FOLDERS
        set(value) = prefs.edit().putString("media_view", value.name).apply()

    /** Whether long lists have an alphabetical index at all. */
    var showIndex: Boolean
        get() = prefs.getBoolean("show_index", true)
        set(value) = prefs.edit().putBoolean("show_index", value).apply()

    /** For those who hold the phone in the left hand. */
    var indexLeft: Boolean
        get() = prefs.getBoolean("index_left", false)
        set(value) = prefs.edit().putBoolean("index_left", value).apply()

    var rowButtonsLeft: Boolean
        get() = prefs.getBoolean("row_buttons_left", false)
        set(value) = prefs.edit().putBoolean("row_buttons_left", value).apply()

    var smallPlayerLeft: Boolean
        get() = prefs.getBoolean("small_player_left", false)
        set(value) = prefs.edit().putBoolean("small_player_left", value).apply()

    /** Whether the alphabetical index has an entry for each script besides Latin. */
    var indexAllScripts: Boolean
        get() = prefs.getBoolean("index_all_scripts", false)
        set(value) = prefs.edit().putBoolean("index_all_scripts", value).apply()

    /** Whether the user knows why covers take their time. */
    var coversExplained: Boolean
        get() = prefs.getBoolean("covers_explained", false)
        set(value) = prefs.edit().putBoolean("covers_explained", value).apply()

    /** Whether to look for a new version of the app once a day. */
    var checkUpdates: Boolean
        get() = prefs.getBoolean("check_updates", true)
        set(value) = prefs.edit().putBoolean("check_updates", value).apply()

    var lastUpdateCheck: Long
        get() = prefs.getLong("last_update_check", 0)
        set(value) = prefs.edit().putLong("last_update_check", value).apply()

    /** The version which the user doesn't want to hear about again. */
    var skippedUpdate: String?
        get() = prefs.getString("skipped_update", null)
        set(value) = prefs.edit().putString("skipped_update", value).apply()

    /** The volume bar on the Playing tab. */
    var showVolume: Boolean
        get() = prefs.getBoolean("show_volume", true)
        set(value) = prefs.edit().putBoolean("show_volume", value).apply()

    /** Badges with the codec, sample rate and so on of what is playing. */
    var showFormat: Boolean
        get() = prefs.getBoolean("show_format", false)
        set(value) = prefs.edit().putBoolean("show_format", value).apply()

    /** Whether tracks in playlists have their position in front of the title. */
    var playlistNumbers: Boolean
        get() = prefs.getBoolean("playlist_numbers", false)
        set(value) = prefs.edit().putBoolean("playlist_numbers", value).apply()

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("keep_screen_on", false)
        set(value) = prefs.edit().putBoolean("keep_screen_on", value).apply()

    /** Whether playing a track from the queue spares the ones before it. */
    var keepQueuedAhead: Boolean
        get() = prefs.getBoolean("keep_queued_ahead", false)
        set(value) = prefs.edit().putBoolean("keep_queued_ahead", value).apply()

    /** Whether the playlist goes on after the queue where it was interrupted. */
    var returnAfterQueue: Boolean
        get() = prefs.getBoolean("return_after_queue", true)
        set(value) = prefs.edit().putBoolean("return_after_queue", value).apply()

    /** The track which was added to the end of the queue for that. */
    var returnPoint: ReturnPoint?
        get() = prefs.getString("return_playlist", null)?.let { ReturnPoint(it, prefs.getInt("return_index", 0)) }
        set(value) = prefs.edit().putString("return_playlist", value?.playlistId).putInt("return_index", value?.index ?: 0).apply()

    /** Covers in playlists. The one of the current track is always shown. */
    var showArtwork: Boolean
        get() = prefs.getBoolean("artwork", true)
        set(value) = prefs.edit().putBoolean("artwork", value).apply()

    /** Whether the player was last seen serving pictures from the music folders. */
    var foldersServed: Boolean
        get() = prefs.getBoolean("folders_served", false)
        set(value) = prefs.edit().putBoolean("folders_served", value).apply()

    /** Corner radius of artwork, in percent of its size. */
    var corners: Int
        get() = prefs.getInt("corners", DEFAULT_CORNERS).coerceIn(0, MAX_CORNERS)
        set(value) = prefs.edit().putInt("corners", value).apply()
}
