package app.rimokon.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import app.rimokon.MainActivity
import app.rimokon.Player
import app.rimokon.PlayerWidget
import app.rimokon.R
import app.rimokon.Settings
import app.rimokon.Updates
import app.rimokon.core.Donation
import app.rimokon.core.FolderSetup
import app.rimokon.core.LibraryInfo
import app.rimokon.core.Outputs
import app.rimokon.core.Palette
import app.rimokon.core.Release
import java.util.Locale

class SettingsScreen(activity: MainActivity) : Screen(activity) {
    private val server = RowView(activity)
    private val output = RowView(activity)
    private val preview = CoverView(activity)
    private val cornersText = activity.label(13f, R.color.text_dim)
    private val artwork = RowView(activity, hasIcon = false).apply { subtitle.maxLines = 3 }
    private val folders = RowView(activity, hasIcon = false).apply { subtitle.maxLines = 12 }
    private val startTab = RowView(activity, hasIcon = false)
    private val darkColors = RowView(activity, hasIcon = false)
    private val lightColors = RowView(activity, hasIcon = false)

    /** Bring the switches and radio buttons in line with the settings. */
    private val refreshers = ArrayList<() -> Unit>()
    private var outputs: Outputs? = null

    /** Whether the player finds the pictures of folders itself, or null if that isn't known. */
    private var foldersBuiltIn: Boolean? = null

    enum class Section(val icon: Int, val title: Int, val help: Int) {
        PLAYER(R.drawable.ic_computer, R.string.player, R.string.player_help),
        APPEARANCE(R.drawable.ic_palette, R.string.appearance, R.string.appearance_help),
        ARTWORK(R.drawable.ic_album, R.string.album_artwork, R.string.album_artwork_help),
        BAR(R.drawable.ic_bar, R.string.bar, R.string.bar_section_help),
        STARTUP(R.drawable.ic_home, R.string.startup, R.string.startup_help),
        PLAYBACK(R.drawable.ic_queue, R.string.playback, R.string.playback_help),
        DISPLAY(R.drawable.ic_phone, R.string.display, R.string.display_help),
        LEFT_HANDED(R.drawable.ic_hand, R.string.left_handed, R.string.left_handed_help),
        UPDATE(R.drawable.ic_update, R.string.update, R.string.update_help),
        DONATE(R.drawable.ic_heart, R.string.donate, R.string.donate_help),
        ABOUT(R.drawable.ic_info, R.string.about, R.string.about_help)
    }

    /** The section which is open, or null for the list of them. Takes effect with [show]. */
    var section: Section? = null

    private val title = activity.label(20f, bold = true)
    private val backButton = activity.iconButton(R.drawable.ic_back, R.string.back) { goBack() }
    private val index = activity.column { for (s in Section.values()) put(entry(s), FILL) }
    private val pages = Section.values().associateWith { s -> activity.column { fill(s); put(View(context), FILL, 24) } }
    private val scroll = ScrollView(activity)

    override val view: View = activity.column {
        val c = activity
        put(c.row {
            setPadding(0, c.dp(8), c.dp(MARGIN), c.dp(8))
            put(backButton, 48, 48)
            put(title, 0, WRAP, 1f).setPadding(c.dp(MARGIN), 0, 0, 0)
        }, FILL)
        put(scroll, FILL, 0, 1f)
    }

    private fun goBack() { if (!back()) activity.closePage() }

    override fun toTop() {
        section = null
        scroll.scrollTo(0, 0)
    }

    override fun back(): Boolean {
        if (section == null) return false
        section = null
        showSection()
        return true
    }

    private fun showSection() {
        // The bar may have changed
        refreshOptions()
        title.setText(section?.title ?: R.string.settings)
        // A tab has nothing to go back to
        backButton.visibility = if (section == null && activity.hasSettingsTab) View.GONE else View.VISIBLE
        activity.showBar()
        val page = pages[section] ?: index
        if (scroll.getChildAt(0) === page) return
        scroll.removeAllViews()
        scroll.addView(page)
        scroll.scrollTo(0, 0)
    }

    private fun entry(s: Section) = RowView(activity).apply {
        bind(activity.getString(s.title), activity.getString(s.help), "", s.icon)
        background = activity.rowBackground()
        setOnClickListener { section = s; showSection() }
    }

    private fun LinearLayout.fill(s: Section) {
        val c = activity
        when (s) {
            Section.PLAYER -> {
                server.setOnClickListener { c.openServers() }
                server.background = c.rowBackground()
                put(server, FILL)
                output.setOnClickListener { chooseOutput() }
                output.background = c.rowBackground()
                put(output, FILL)
            }
            Section.STARTUP -> {
                option(R.string.fixed_tab, R.string.fixed_tab_help, RadioButton(c), { !Settings.resumeTab }) { Settings.resumeTab = false }
                startTab.setOnClickListener { chooseStartTab() }
                startTab.background = c.rowBackground()
                startTab.put(c.icon(R.drawable.ic_expand, R.color.text_dim), 32, 32)
                // Further in, as it belongs to the option above
                startTab.setPadding(c.dp(MARGIN + 24), startTab.paddingTop, startTab.paddingRight, startTab.paddingBottom)
                put(startTab, FILL)
                option(R.string.resume_tab, R.string.resume_tab_help, RadioButton(c), { Settings.resumeTab }) { Settings.resumeTab = true }
            }
            Section.BAR -> put(BarEditor(c), FILL)
            Section.DISPLAY -> {
                switch(R.string.keep_screen_on, R.string.keep_screen_on_help, { Settings.keepScreenOn }) {
                    Settings.keepScreenOn = it
                    c.applyKeepScreenOn()
                }
                switch(R.string.show_volume, R.string.show_volume_help, { Settings.showVolume }) { Settings.showVolume = it }
                switch(R.string.show_format, R.string.show_format_help, { Settings.showFormat }) {
                    Settings.showFormat = it
                    c.showMiniPlayer()
                }
                switch(R.string.playlist_numbers, R.string.playlist_numbers_help, { Settings.playlistNumbers }) { Settings.playlistNumbers = it }
                if (PlayerWidget.canBeAdded(c)) {
                    val widget = RowView(c, hasIcon = false)
                    widget.bind(c.getString(R.string.add_widget), c.getString(R.string.add_widget_help))
                    widget.subtitle.maxLines = 3
                    widget.background = c.rowBackground()
                    widget.setOnClickListener { PlayerWidget.add(c) }
                    put(widget, FILL)
                }
                heading(R.string.alphabet)
                switch(R.string.show_index, R.string.show_index_help, { Settings.showIndex }) { Settings.showIndex = it }
                val scripts = listOf(
                    option(R.string.index_all, R.string.index_all_help, RadioButton(c), { Settings.indexAllScripts }) { Settings.indexAllScripts = true },
                    option(R.string.index_latin, R.string.index_latin_help, RadioButton(c), { !Settings.indexAllScripts }) { Settings.indexAllScripts = false }
                )
                for (row in scripts) {
                    row.setPadding(c.dp(MARGIN + 24), row.paddingTop, row.paddingRight, row.paddingBottom)
                    refreshers += { row.visibility = if (Settings.showIndex) View.VISIBLE else View.GONE }
                }
            }
            Section.LEFT_HANDED -> {
                put(c.label(13f, R.color.text_dim, lines = 4).apply { setText(R.string.left_intro) }, FILL).setPadding(c.dp(MARGIN), c.dp(4), c.dp(MARGIN), c.dp(8))
                switch(R.string.alphabet, R.string.left_index_help, { Settings.indexLeft }) { Settings.indexLeft = it }
                switch(R.string.left_rows, R.string.left_rows_help, { Settings.rowButtonsLeft }) { Settings.rowButtonsLeft = it }
                switch(R.string.left_player, R.string.left_player_help, { Settings.smallPlayerLeft }) { Settings.smallPlayerLeft = it }
            }
            Section.UPDATE -> {
                val check = RowView(c, hasIcon = false)
                fun show(text: String) = check.bind(c.getString(R.string.check_now), text)
                show(c.getString(R.string.version, Updates.installed(c)))
                check.subtitle.maxLines = 3
                check.background = c.rowBackground()
                check.setOnClickListener {
                    show(c.getString(R.string.loading))
                    Updates.check(c) { release, text ->
                        show(c.getString(R.string.version_state, c.getString(R.string.version, Updates.installed(c)), c.getString(text)))
                        if (release != null) Updates.offer(c, release)
                    }
                }
                put(check, FILL)
                switch(R.string.auto_update, R.string.auto_update_help, { Settings.checkUpdates }) { Settings.checkUpdates = it }
                link(R.string.all_versions, 0, "${Release.PROJECT}/releases")
            }
            Section.DONATE -> {
                text(R.string.donate_text)
                link(R.string.kofi, R.string.kofi_help, Donation.KOFI)
                link(R.string.paypal, R.string.paypal_help, Donation.paypal(Locale.getDefault()))
            }
            Section.ABOUT -> {
                put(c.label(24f, bold = true).apply { setText(R.string.app_name); gravity = Gravity.CENTER }, FILL).setPadding(0, c.dp(12), 0, 0)
                put(c.label(13f, R.color.text_dim).apply { text = c.getString(R.string.version, Updates.installed(c)); gravity = Gravity.CENTER }, FILL)
                text(R.string.about_tagline)
                text(R.string.copyright)
                link(R.string.project, R.string.project_help, Release.PROJECT)
                link(R.string.rimokon_server, R.string.rimokon_server_help, Release.SERVER)
                link(R.string.website, 0, "https://www.sweeep.fr")
                heading(R.string.built_on)
                link(R.string.beefweb, R.string.beefweb_help, "https://github.com/hyperblast/beefweb")
                link(R.string.foobar, R.string.foobar_help, "https://www.foobar2000.org")
                heading(R.string.color_themes)
                link(R.string.monokai, R.string.monokai_help, "https://monokai.pro")
                link(R.string.gruvbox, R.string.gruvbox_help, "https://github.com/morhetz/gruvbox")
                text(R.string.unofficial)
            }
            Section.PLAYBACK -> {
                switch(R.string.return_after_queue, R.string.return_after_queue_help, { Settings.returnAfterQueue }) { Settings.returnAfterQueue = it }
                switch(R.string.keep_ahead, R.string.keep_ahead_help, { Settings.keepQueuedAhead }) { Settings.keepQueuedAhead = it }
            }
            Section.ARTWORK -> {
                switch(R.string.show_artwork, R.string.show_artwork_help, { Settings.showArtwork }) {
                    Settings.showArtwork = it
                    Thumbnails.playlistsChanged()
                    showArtwork()
                }
                folders.setOnClickListener { explainFolders() }
                folders.background = c.rowBackground()
                put(folders, FILL)
                artwork.setOnClickListener {
                    c.confirm(c.getString(R.string.delete_artwork_question), R.string.delete) { Thumbnails.deleteAll { showArtwork() } }
                }
                artwork.background = c.rowBackground()
                put(artwork, FILL)
                heading(R.string.corners)
                corners(this)
                heading(R.string.artwork_padding)
                padding(this)
            }
            Section.APPEARANCE -> {
                heading(R.string.theme)
                segments(Settings.Brightness.values().map { it.title }, { Settings.brightness.ordinal }) {
                    val b = Settings.Brightness.values()[it]
                    if (b != Settings.brightness) {
                        Settings.brightness = b
                        // Android 12 and later start the activity again by themselves if necessary
                        if (Build.VERSION.SDK_INT >= 31) Settings.applyBrightness(c) else c.recreate()
                    }
                }
                heading(R.string.text_size)
                segments(Settings.TextSize.values().map { it.title }, { Settings.textSize.ordinal }) {
                    val size = Settings.TextSize.values()[it]
                    if (size != Settings.textSize) {
                        Settings.textSize = size
                        c.recreate()
                    }
                }
                heading(R.string.colors)
                for ((row, night) in listOf(darkColors to true, lightColors to false)) {
                    row.background = c.rowBackground()
                    row.put(c.icon(R.drawable.ic_expand, R.color.text_dim), 32, 32)
                    row.setOnClickListener { chooseColors(night) }
                    put(row, FILL)
                }
                heading(R.string.accent)
                accents(this)
            }
        }
    }

    private fun LinearLayout.text(text: Int) {
        put(context.label(15f, lines = 30).apply { setText(text) }, FILL)
            .setPadding(context.dp(MARGIN), context.dp(12), context.dp(MARGIN), context.dp(12))
    }

    /** A row which opens a page in the browser. */
    private fun LinearLayout.link(title: Int, help: Int, url: String) {
        val row = RowView(context, hasIcon = false)
        row.bind(context.getString(title), if (help == 0) "" else context.getString(help))
        row.subtitle.maxLines = 3
        row.background = context.rowBackground()
        row.put(context.icon(R.drawable.ic_open, R.color.text_dim), 32, 32)
        row.setOnClickListener { activity.openLink(url) }
        put(row, FILL)
    }

    private fun LinearLayout.heading(text: Int) {
        put(context.label(14f, R.color.accent, bold = true).apply { setText(text) }, FILL)
            .setPadding(context.dp(MARGIN), context.dp(20), context.dp(MARGIN), context.dp(8))
    }

    /** A row with a switch or radio button at its end. The whole row can be tapped. */
    private fun LinearLayout.option(title: Int, help: Int, control: CompoundButton, isOn: () -> Boolean, tapped: () -> Unit): RowView {
        val row = RowView(context, hasIcon = false)
        row.subtitle.maxLines = 5
        row.bind(context.getString(title), if (help == 0) "" else context.getString(help))
        row.background = context.rowBackground()
        control.isClickable = false
        control.tintIfCustom()
        control.isFocusable = false
        row.put(control)
        row.setOnClickListener { tapped(); refreshOptions() }
        refreshers += { control.isChecked = isOn() }
        return put(row, FILL)
    }

    /** Buttons in one piece, of which one is chosen. */
    private fun LinearLayout.segments(titles: List<Int>, selected: () -> Int, tapped: (Int) -> Unit) {
        val buttons = titles.mapIndexed { i, title ->
            context.label(14f).apply {
                setText(title)
                gravity = Gravity.CENTER
                setOnClickListener { tapped(i); refreshOptions() }
            }
        }
        val group = context.row {
            background = context.rounded(R.color.surface, 8)
            setPadding(context.dp(3), context.dp(3), context.dp(3), context.dp(3))
            for (b in buttons) put(b, 0, 42, 1f)
        }
        refreshers += {
            buttons.forEachIndexed { i, b ->
                val isSelected = i == selected()
                b.isSelected = isSelected
                b.background = if (isSelected) context.rounded(R.color.accent, 6) else null
                b.setTextColor(context.color(if (isSelected) R.color.on_accent else R.color.text))
            }
        }
        put(group, FILL)
        (group.layoutParams as LinearLayout.LayoutParams).setMargins(context.dp(MARGIN), context.dp(4), context.dp(MARGIN), context.dp(4))
    }

    private fun LinearLayout.switch(title: Int, help: Int, isOn: () -> Boolean, changed: (Boolean) -> Unit) =
        option(title, help, Switch(context), isOn) { changed(!isOn()) }

    private fun refreshOptions() {
        refreshers.forEach { it() }
        showFolders()
        startTab.bind(activity.getString(R.string.start_tab), activity.getString(Settings.startTab.title))
        showColors()
        startTab.visibility = if (Settings.resumeTab) View.GONE else View.VISIBLE
    }

    private fun showColors() {
        fun name(id: String, night: Boolean) = if (id == Palette.TINTED) activity.getString(R.string.accent) else Palette.find(id, night).name
        darkColors.bind(activity.getString(R.string.dark_colors), name(Settings.darkPalette, true))
        lightColors.bind(activity.getString(R.string.light_colors), name(Settings.lightPalette, false))
        // Android's setting may change at any time, so both matter then
        darkColors.visibility = if (Settings.brightness == Settings.Brightness.LIGHT) View.GONE else View.VISIBLE
        lightColors.visibility = if (Settings.brightness == Settings.Brightness.DARK) View.GONE else View.VISIBLE
    }

    private fun chooseColors(night: Boolean) = activity.choosePalette(if (night) R.string.dark_colors else R.string.light_colors, night) {
        if (night) Settings.darkPalette = it.id else Settings.lightPalette = it.id
        if (night == activity.isNight) activity.recreate() else showColors()
    }

    /** There is nothing to set up with Rimokon Server. */
    private fun showFolders() {
        folders.visibility = if (foldersBuiltIn == false) View.VISIBLE else View.GONE
        folders.bind(
            activity.getString(R.string.folder_covers),
            activity.getString(if (Settings.foldersServed) R.string.folder_covers_on else R.string.folder_covers_off)
        )
    }

    /** Beefweb needs a few lines in its configuration, which depend on the music folders. */
    private fun explainFolders() = Player.load({ it.roots() }, { roots ->
        if (roots.isEmpty()) activity.toast(R.string.no_roots)
        else {
            val config = FolderSetup.config(roots.map { it.path })
            activity.explain(R.string.folder_covers, activity.getString(R.string.folder_setup, config), R.string.send_text) { activity.share(config) }
        }
    })

    private fun chooseStartTab() {
        val menu = PopupMenu(activity, startTab, Gravity.END)
        for (item in Settings.barItems) if (item != BarItem.SETTINGS) menu.menu.add(Menu.NONE, item.ordinal, Menu.NONE, item.title)
        menu.setOnMenuItemClickListener { Settings.startTab = BarItem.values()[it.itemId]; refreshOptions(); true }
        menu.show()
    }

    private fun accents(parent: LinearLayout) {
        val c = activity
        // A grid of five columns lines up on narrow screens as well
        for (line in Settings.Accent.available.filter(c::offers).chunked(COLUMNS)) parent.put(c.row {
            for (accent in line) put(c.column {
                gravity = Gravity.CENTER
                val selected = c.isChosen(accent)
                val custom = accent == Settings.Accent.CUSTOM
                val color = when {
                    !custom -> c.colorOf(accent)
                    else -> Settings.customAccent ?: c.color(R.color.text_faint)
                }
                val dot = c.icon(if (selected || !custom) R.drawable.ic_check else R.drawable.ic_palette).apply {
                    imageTintList = ColorStateList.valueOf(if (selected || custom) contrasting(color) else 0)
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
                }
                put(dot, 40, 40)
                put(c.label(12f, if (selected) R.color.text else R.color.text_dim).apply { setText(accent.title); gravity = Gravity.CENTER }, FILL)
                    .setPadding(0, c.dp(4), 0, 0)
                setPadding(0, c.dp(8), 0, c.dp(8))
                isSelected = selected
                background = c.rowBackground()
                setOnClickListener {
                    if (custom) c.pickColor(
                        R.string.accent, Settings.customAccent ?: c.color(R.color.accent),
                        reset = if (Settings.customAccent == null) null else ({ Settings.resetCustomAccent(); c.recreate() })
                    ) {
                        Settings.useCustomAccent(it)
                        c.recreate()
                    } else if (accent != Settings.accent) {
                        Settings.accent = accent
                        c.recreate()
                    }
                }
            }, 0, WRAP, 1f)
            repeat(COLUMNS - line.size) { put(View(c), 0, 1, 1f) }
        }, FILL)
    }

    private fun corners(parent: LinearLayout) {
        val c = activity
        parent.put(c.row {
            setPadding(c.dp(MARGIN), 0, 0, 0)
            put(preview, 96, 96)
            put(c.column {
                put(c.slider(R.string.corners, Settings.MAX_CORNERS).apply {
                    progress = Settings.corners
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                            if (!fromUser) return
                            Settings.corners = progress
                            showCorners()
                        }
                        override fun onStartTrackingTouch(bar: SeekBar) {}
                        override fun onStopTrackingTouch(bar: SeekBar) {}
                    })
                }, FILL)
                put(cornersText).setPadding(c.dp(16), 0, 0, 0)
            }, 0, WRAP, 1f)
        }, FILL)
    }

    private fun padding(parent: LinearLayout) {
        val c = activity
        val text = c.label(13f, R.color.text_dim)
        fun show() {
            text.text = when (val padding = Settings.artworkPadding) {
                0 -> c.getString(R.string.padding_none)
                MARGIN -> c.getString(R.string.padding_full)
                else -> "${padding * 100 / MARGIN} %"
            }
        }
        show()
        parent.put(c.slider(R.string.artwork_padding, MARGIN).apply {
            progress = Settings.artworkPadding
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    Settings.artworkPadding = progress
                    show()
                }
                override fun onStartTrackingTouch(bar: SeekBar) {}
                override fun onStopTrackingTouch(bar: SeekBar) {}
            })
        }, FILL)
        parent.put(text, FILL).setPadding(c.dp(MARGIN), 0, c.dp(MARGIN), 0)
    }

    private fun showCorners() {
        preview.invalidateOutline()
        val corners = Settings.corners
        cornersText.text = when (corners) {
            0 -> activity.getString(R.string.square)
            Settings.MAX_CORNERS -> activity.getString(R.string.circle)
            else -> "$corners %"
        }
    }

    override fun show() {
        showSection()
        preview.show(Player.artwork, 24)
        showCorners()
        showServer()
        refreshOptions()
        Thumbnails.onProgress = ::showArtwork
        showArtwork()
        loadOutputs()
        Player.load({ LibraryInfo.FOLDER_ARTWORK in it.features() }, { foldersBuiltIn = it; showFolders() }) {}
    }

    override fun update(change: Player.Change) {
        when (change) {
            Player.Change.ARTWORK -> preview.show(Player.artwork, 24)
            Player.Change.CONNECTION -> {
                showServer()
                if (outputs == null && Player.connection == Player.Connection.ON) loadOutputs()
            }
            else -> {}
        }
    }

    override fun reset() {
        outputs = null
        foldersBuiltIn = null
    }

    private fun showArtwork() {
        Thumbnails.count {
            val saving = Thumbnails.progress
            val details = if (saving == null) "" else activity.getString(R.string.saving_covers, saving.first, saving.second)
            artwork.bind(
                activity.resources.getQuantityString(R.plurals.covers, it, it),
                listOf(details, activity.getString(R.string.tap_to_delete)).filter { it.isNotEmpty() }.joinToString("\n")
            )
        }
    }

    private fun showServer() = server.bind(
        activity.getString(R.string.connection), Player.server?.displayName ?: activity.getString(R.string.not_connected), "", R.drawable.ic_computer
    )

    private fun showOutput(text: String) = output.bind(activity.getString(R.string.output), text, "", R.drawable.ic_speaker)

    private fun loadOutputs() {
        if (outputs == null) showOutput(activity.getString(R.string.loading))
        Player.load({ it.outputs() }, {
            outputs = it
            showOutput(it.devices.getOrNull(it.activeIndex)?.name ?: activity.getString(R.string.unknown))
        }) { outputs = null; showOutput(it) }
    }

    private fun chooseOutput() {
        val current = outputs ?: return loadOutputs()
        val severalTypes = current.devices.distinctBy { it.typeId }.size > 1
        activity.choose(
            activity.getString(R.string.output),
            current.devices.map { if (severalTypes) "${it.typeName}: ${it.name}" else it.name },
            current.activeIndex
        ) { i -> Player.run({ loadOutputs() }) { it.setOutput(current.devices[i]) } }
    }

    private companion object {
        const val COLUMNS = 5
    }
}
