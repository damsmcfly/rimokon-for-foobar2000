package app.rimokon

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.TouchDelegate
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import app.rimokon.core.ApiException
import app.rimokon.core.BeefwebClient
import app.rimokon.core.FsEntry
import app.rimokon.core.LibraryFilter
import app.rimokon.core.Playback
import app.rimokon.core.Playlist
import app.rimokon.core.Server
import app.rimokon.core.TrackDetails
import app.rimokon.ui.BadgesView
import app.rimokon.ui.BarItem
import app.rimokon.ui.BarsDrawable
import app.rimokon.ui.CoverView
import app.rimokon.ui.DetailsView
import app.rimokon.ui.FILL
import app.rimokon.ui.FilesScreen
import app.rimokon.ui.LibraryScreen
import app.rimokon.ui.MARGIN
import app.rimokon.ui.PlayingScreen
import app.rimokon.ui.PlaylistsScreen
import app.rimokon.ui.QueueScreen
import app.rimokon.ui.Screen
import app.rimokon.ui.ServerScreen
import app.rimokon.ui.SettingsScreen
import app.rimokon.ui.TopFrame
import app.rimokon.ui.WRAP
import app.rimokon.ui.applyLook
import app.rimokon.ui.ask
import app.rimokon.ui.badge
import app.rimokon.ui.choose
import app.rimokon.ui.color
import app.rimokon.ui.column
import app.rimokon.ui.confirm
import app.rimokon.ui.dp
import app.rimokon.ui.icon
import app.rimokon.ui.iconButton
import app.rimokon.ui.isLandscape
import app.rimokon.ui.label
import app.rimokon.ui.marquee
import app.rimokon.ui.menu
import app.rimokon.ui.put
import app.rimokon.ui.rounded
import app.rimokon.ui.row
import app.rimokon.ui.rowBackground
import app.rimokon.ui.show
import app.rimokon.ui.tabBackground
import app.rimokon.ui.tint
import java.io.IOException

class MainActivity : Activity(), Player.Listener {
    /** An item of the bottom bar. */
    private class Tab(val item: BarItem, val image: ImageView, val text: TextView, val button: View)

    private var tabs = emptyList<Tab>()
    private lateinit var playingScreen: PlayingScreen
    private lateinit var playlistsScreen: PlaylistsScreen
    private lateinit var queueScreen: QueueScreen
    /** Those which were opened so far. Each one keeps its place. */
    private val mediaScreens = HashMap<BarItem, Screen>()
    private lateinit var serverScreen: ServerScreen
    private lateinit var settingsScreen: SettingsScreen
    private lateinit var content: FrameLayout
    private lateinit var status: TextView
    private lateinit var light: GradientDrawable
    private lateinit var retry: View
    private lateinit var sleepButton: ImageView
    private lateinit var sleepText: TextView
    private lateinit var miniPlayer: LinearLayout
    private lateinit var hint: View
    private var hasHint = false
    private lateinit var work: View
    private lateinit var workText: TextView
    private val revealWork = Runnable { work.visibility = View.VISIBLE }
    private var isMiniLeft = false
    private lateinit var miniCover: CoverView
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniFormat: BadgesView
    private lateinit var miniButton: ImageView
    private lateinit var topBar: View
    private lateinit var topFrame: TopFrame
    private lateinit var settingsButton: View
    private lateinit var tabBar: LinearLayout
    private var selected = BarItem.PLAYING
    /** Where to go back to from a screen which isn't in the bar. */
    private var previous: BarItem? = null
    /** Where the small player was tapped, and what was open there on top of the tab. */
    private var origin: Pair<BarItem, Screen?>? = null
    private var started = false

    /** The one whose view is there right now. */
    private var shownScreen: Screen? = null

    /** A full-size screen on top of the tabs: the settings, the choice of a player, or nothing. */
    private var page: Screen? = null
    private var serversFromSettings = false

    /** Without an answer from the player for some time, which brings the line at the top back. */
    private var isLost = false
    private var isWaiting = false

    /** The height of the status bar, which lists go on behind. */
    var insetTop = 0; private set

    /** Whoever lost the connection has to see it. */
    val isHeaderLocked get() = isLost
    private val markLost = Runnable { isWaiting = false; isLost = true; showStatus() }

    /** Whether the settings are a tab right now, rather than a page on top of the tabs. */
    val hasSettingsTab get() = page !== settingsScreen
    private var shownServer: String? = null

    /** The playlist shown on the playlists tab. */

    private val screen get() = page ?: visit ?: screenOf(selected)

    /** An artist or album which was opened from a track, on top of the current tab. */
    private var visit: Screen? = null

    private fun screenOf(item: BarItem): Screen = when (item) {
        BarItem.PLAYING -> playingScreen
        BarItem.PLAYLISTS -> playlistsScreen
        BarItem.QUEUE -> queueScreen
        BarItem.MEDIA -> screenOf(Settings.mediaView)
        BarItem.SETTINGS -> settingsScreen
        else -> mediaScreens.getOrPut(item) { if (item == BarItem.FOLDERS) FilesScreen(this) else LibraryScreen(this, item) }
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        Settings.override(base.resources.configuration)?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyLook()
        playingScreen = PlayingScreen(this)
        playlistsScreen = PlaylistsScreen(this)
        queueScreen = QueueScreen(this)
        serverScreen = ServerScreen(this)
        settingsScreen = SettingsScreen(this)
        val saved = savedInstanceState?.getString("tab")
        selected = BarItem.values().find { it.name == saved } ?: if (Settings.resumeTab) Settings.lastTab else Settings.startTab
        origin = BarItem.values().find { it.name == savedInstanceState?.getString("origin") }?.let { it to null }
        page = when {
            Player.server == null || savedInstanceState?.getString("page") == "servers" -> serverScreen
            savedInstanceState?.getString("page") == "settings" -> settingsScreen
            else -> null
        }
        settingsScreen.section = SettingsScreen.Section.values().getOrNull(savedInstanceState?.getInt("section", -1) ?: -1)
        shownServer = Player.server?.url
        setContentView(build())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("tab", selected.name)
        outState.putString("origin", origin?.first?.name)
        outState.putInt("section", settingsScreen.section?.ordinal ?: -1)
        outState.putString("page", when (page) { serverScreen -> "servers"; settingsScreen -> "settings"; else -> null })
    }

    override fun onStart() {
        super.onStart()
        started = true
        applyKeepScreenOn()
        PlaybackService.dismissed = false
        Player.addListener(this)
        Player.onError = { Toast.makeText(this, it, Toast.LENGTH_LONG).show() }
        Player.acquire(this)
        // Otherwise the first event of the new connection does this
        if (Player.connection == Player.Connection.ON) playlistsScreen.refreshSoon()
        showScreen()
        showWork()
        PlaybackService.startIfUseful(this)
        // Not while everything else is loading
        window.decorView.postDelayed({ if (started) Updates.checkIfDue(this) }, 4000)
    }

    override fun onStop() {
        started = false
        shownScreen?.hide()
        content.removeCallbacks(markLost)
        isWaiting = false
        // For changes of the colors, and if nothing is playing
        PlayerWidget.show(this)
        Player.removeListener(this)
        Player.onError = null
        Player.release(this)
        super.onStop()
    }

    override fun onDestroy() {
        playingScreen.close()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            screen.back() -> {}
            page != null && Player.server != null -> closePage()
            page == null && visit != null -> leaveVisit()
            page == null && selected == BarItem.PLAYING && origin != null -> leavePlaying()
            page == null && selected !in Settings.barItems -> select(previous?.takeIf { it in Settings.barItems } ?: Settings.startTab)
            page == null && selected == BarItem.SETTINGS && Settings.lastTab != BarItem.SETTINGS -> select(Settings.lastTab)
            // Back to where the app starts, before leaving it
            page == null && !Settings.resumeTab && selected != Settings.startTab -> select(Settings.startTab)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    /** Volume keys control the computer while the app is open, even if nothing is playing yet. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val direction = volumeDirection(keyCode)
        if (direction == 0) return super.onKeyDown(keyCode, event)
        Player.changeVolume(direction)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        if (volumeDirection(keyCode) != 0) true else super.onKeyUp(keyCode, event)

    private fun volumeDirection(keyCode: Int) = when {
        page === serverScreen || Player.connection != Player.Connection.ON -> 0
        keyCode == KeyEvent.KEYCODE_VOLUME_UP -> 1
        keyCode == KeyEvent.KEYCODE_VOLUME_DOWN -> -1
        else -> 0
    }

    fun isShowing(s: Screen) = started && screen === s

    fun toastQueued(count: Int, next: Boolean) {
        toast(getString(if (next) R.string.plays_next else R.string.added_to_queue) + " · " + countOf(count))
    }
    private fun countOf(tracks: Int) = resources.getQuantityString(R.plurals.tracks, tracks, tracks)
    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** Shows the bottom bar as it is in the settings now. */
    fun barChanged() {
        val asTab = BarItem.SETTINGS in Settings.barItems
        // They are open while this happens, and stay open
        if (asTab && page === settingsScreen) {
            page = null
            visit = null
            origin = null
            selected = BarItem.SETTINGS
        } else if (!asTab && page == null && selected == BarItem.SETTINGS) page = settingsScreen
        if (selected !in Settings.barItems) selected = Settings.startTab
        fillBar()
        showScreen()
    }

    fun applyKeepScreenOn() {
        if (Settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** What the library has of [artist]. The back button leads back to where this was called. */
    fun openArtist(artist: String) = visit(BarItem.ARTISTS, LibraryFilter(artist = artist))
    fun openAlbum(artist: String, album: String) = visit(BarItem.ALBUMS, LibraryFilter(artist = artist, album = album))

    private fun visit(kind: BarItem, filter: LibraryFilter) {
        if (isDestroyed) return
        visit = LibraryScreen(this, kind, filter, ::leaveVisit)
        showScreen()
    }

    private fun leaveVisit() {
        visit = null
        showScreen()
    }

    fun playRandomAlbum(filter: LibraryFilter = LibraryFilter()) {
        val playlist = getString(R.string.app_playlist)
        Player.load({ c ->
            try {
                c.playRandomAlbum(filter, playlist, Settings.returnPoint)
            } catch (e: ApiException) {
                // The official version has no library
                if (e.status == 404) throw IOException(getString(R.string.library_missing)) else throw e
            }
        }, {
            playlistsScreen.follow(playlist)
            toast(listOf(it.artist, it.name).filter { s -> s.isNotEmpty() }.joinToString(" – "))
        })
    }

    /** The same for an album somewhere inside of [folder], or of all folders. This doesn't need a library. */
    fun playRandomFolder(folder: FsEntry?) {
        val playlist = getString(R.string.app_playlist)
        Player.load({ it.playRandomFolder(folder, playlist, Settings.returnPoint) }, {
            playlistsScreen.follow(playlist)
            toast(it.name)
        })
    }

    /**
     * What can be done with music which isn't in a playlist. Everything goes to the app's own playlist, unless the user
     * chooses another one. [add] gets the id of the playlist, and whether to replace what is in it, to play, and to wait for the player.
     */
    fun chooseAction(
        name: String, add: (BeefwebClient, String, Boolean, Boolean, Boolean) -> Unit, enqueue: (Boolean, (Int) -> Unit) -> Unit,
        vararg more: Pair<Int, () -> Unit>
    ) {
        val own = getString(R.string.app_playlist)
        fun addToOwn(replace: Boolean, play: Boolean) = Player.work(getString(R.string.adding_to, own), { add(it, it.playlistNamed(own).id, replace, play, true) }, {
            if (play) playlistsScreen.follow(own)
            toast(getString(R.string.added_to, own))
        })
        val append = { c: BeefwebClient, id: String -> add(c, id, false, false, true) }
        fun playNext() = Player.insertNext(append) { inserted ->
            if (inserted == null) enqueue(true) { toastQueued(it, true) }
            else toast(getString(R.string.plays_next_in, inserted.playlist) + " · " + countOf(inserted.count))
        }
        fun addTo(playlist: Playlist) = Player.work(getString(R.string.adding_to, playlist.title), { it.addCounted(playlist.id, append) }, {
            toast(getString(R.string.added_to, playlist.title) + " · " + countOf(it))
        })
        val current = Player.currentPlaylist
        val toCurrent: Array<Pair<Int, () -> Unit>> = if (current == null) emptyArray() else arrayOf(R.string.add_to_current to { addTo(current) })
        // Without the one which would do the same
        val toOwn: Array<Pair<Int, () -> Unit>> =
            if (current?.title == own) emptyArray() else arrayOf(R.string.add_to_own to { addToOwn(replace = false, play = false) })
        menu(
            name.ifEmpty { getString(R.string.unknown) },
            R.string.add_and_play to { addToOwn(replace = false, play = true) },
            R.string.play_next to { playNext() },
            *toCurrent,
            R.string.add_to_queue to { enqueue(false) { toastQueued(it, false) } },
            *toOwn,
            R.string.replace_and_play to { confirm(getString(R.string.replace_question, own), R.string.replace) { addToOwn(replace = true, play = true) } },
            R.string.add_to_other to { chooseOther(::addTo) },
            *more
        )
    }

    private fun chooseOther(chosen: (Playlist) -> Unit) {
        // Those of the app are not meant for this
        val playlists = Player.playlists.filter { it.title != getString(R.string.app_playlist) && it.title != getString(R.string.queued_playlist) }
        choose(getString(R.string.add_to_other), playlists.map { it.title } + getString(R.string.new_playlist_item), -1) { i ->
            val playlist = playlists.getOrNull(i)
            if (playlist != null) chosen(playlist)
            else ask(R.string.new_playlist, "", R.string.playlist_name) { title -> Player.load({ it.addPlaylist(title) }, chosen) }
        }
    }

    fun openServers() {
        serversFromSettings = page === settingsScreen
        page = serverScreen
        showScreen()
    }

    /** Back to the tabs, or from the choice of a player to the settings if they were open before. */
    fun closePage() {
        page = if (page === serverScreen && serversFromSettings) settingsScreen else null
        showScreen()
    }

    /** A player was chosen: show it. */
    fun closeServers() {
        page = null
        if (selected == BarItem.SETTINGS) selected = Settings.lastTab
        showScreen()
    }

    // --- Player ---

    override fun onPlayerChanged(change: Player.Change) {
        if (Player.server?.url != shownServer) {
            shownServer = Player.server?.url
            visit = null
            origin = null
            (listOf(playingScreen, playlistsScreen, queueScreen) + mediaScreens.values).forEach { it.reset() }
            settingsScreen.reset()
            if (shownServer == null && page !== serverScreen) openServers()
        }
        screen.update(change)
        if (screen !== playlistsScreen && (change == Player.Change.PLAYLISTS || change == Player.Change.TRACKS)) playlistsScreen.update(change)
        when (change) {
            Player.Change.CONNECTION -> showStatus()
            Player.Change.PLAYER -> {
                showStatus()
                showMiniPlayer()
                PlaybackService.startIfUseful(this)
            }
            Player.Change.ARTWORK -> showMiniPlayer()
            Player.Change.SLEEP -> showSleep()
            Player.Change.WORK -> showWork()
            else -> {}
        }
    }

    private fun showStatus() {
        val failed = Player.connection == Player.Connection.FAILED
        status.text = when (Player.connection) {
            Player.Connection.ON -> Player.server?.displayName?.removeSuffix(":${Server.DEFAULT_PORT}")?.removeSuffix(":${Server.BEEFWEB_PORT}")
            Player.Connection.CONNECTING -> getString(R.string.connecting)
            Player.Connection.FAILED -> Player.connectionError
            Player.Connection.OFF -> ""
        }
        status.visibility = if (Player.connection == Player.Connection.OFF) View.GONE else View.VISIBLE
        light.setColor(getColor(when (Player.connection) {
            Player.Connection.ON -> R.color.light_on
            Player.Connection.CONNECTING -> R.color.light_wait
            else -> R.color.light_off
        }))
        status.maxLines = if (failed) 4 else 1
        retry.visibility = if (failed) View.VISIBLE else View.GONE
        showTopBar()
        showSleep()
    }

    /** With the settings in the bar, the line at the top only shows up if there is something wrong. */
    private fun showTopBar() {
        when (Player.connection) {
            // Usually takes a moment only, for which nothing should move
            Player.Connection.CONNECTING -> if (!isLost && !isWaiting) {
                isWaiting = true
                content.postDelayed(markLost, 2000)
            }
            else -> {
                content.removeCallbacks(markLost)
                isWaiting = false
                isLost = Player.connection == Player.Connection.FAILED
            }
        }
        if (isLost) screen.header?.reveal()
        val isInBar = BarItem.SETTINGS in Settings.barItems
        topBar.visibility = if (page == null && (isLost || !isInBar)) View.VISIBLE else View.GONE
        settingsButton.visibility = if (isInBar) View.GONE else View.VISIBLE
    }

    private fun showSleep() {
        val visible = Player.connection == Player.Connection.ON && (Player.state?.item != null || SleepTimer.isActive)
        val end = SleepTimer.endsAt
        sleepButton.visibility = if (visible) View.VISIBLE else View.GONE
        sleepText.visibility = if (visible && end != null) View.VISIBLE else View.GONE
        sleepText.show(if (end == null) "" else PlaybackService.clock(this, end))
        sleepButton.tint(if (SleepTimer.isActive) R.color.accent else R.color.text)
        playingScreen.showSleep(visible && topBar.visibility != View.VISIBLE, sleepText.text.toString(), SleepTimer.isActive)
    }

    fun chooseSleep(anchor: View) {
        if (Player.state?.playback != Playback.PLAYING && !SleepTimer.isActive) return toast(R.string.nothing_playing)
        val menu = PopupMenu(this, anchor)
        val actions = ArrayList<() -> Unit>()
        fun add(text: String, action: () -> Unit) {
            menu.menu.add(Menu.NONE, actions.size, Menu.NONE, text)
            actions += action
        }
        if (SleepTimer.isActive) add(getString(R.string.sleep_off)) { SleepTimer.cancel() }
        for (minutes in listOf(15, 30, 45, 60, 90)) add(resources.getQuantityString(R.plurals.minutes, minutes, minutes)) {
            SleepTimer.start(this, minutes)
            keepRunning()
        }
        if (SleepTimer.canStopAfterTrack) {
            add(getString(R.string.sleep_track)) { SleepTimer.stopAfterTrack() }
            add(getString(R.string.sleep_album)) { SleepTimer.stopAfterAlbum(this); keepRunning() }
        }
        menu.setOnMenuItemClickListener { actions.getOrNull(it.itemId)?.invoke(); true }
        menu.show()
    }

    /** The timer needs the service, even if its notification was closed before. */
    private fun keepRunning() {
        PlaybackService.dismissed = false
        PlaybackService.startIfUseful(this)
    }

    /** Called when the first list with covers is opened. Stays until the user has confirmed it. */
    fun explainCovers() {
        if (Settings.coversExplained || !Settings.showArtwork || hasHint) return
        hasHint = true
        showHint()
    }

    private fun showHint() {
        hint.visibility = if (hasHint && page == null) View.VISIBLE else View.GONE
    }

    /** Says what the player is busy with. Most of the time it is done before anybody could read it. */
    private fun showWork() {
        val text = Player.work
        work.removeCallbacks(revealWork)
        if (text == null) work.visibility = View.GONE
        else {
            workText.show(text)
            if (work.visibility != View.VISIBLE) work.postDelayed(revealWork, 400)
        }
    }

    /** The cover and the buttons change sides for the left hand. The buttons keep their order. */
    private fun arrangeMiniPlayer() {
        if (isMiniLeft == Settings.smallPlayerLeft) return
        isMiniLeft = Settings.smallPlayerLeft
        val views = List(miniPlayer.childCount) { miniPlayer.getChildAt(it) }
        val texts = views.first { it is LinearLayout }
        val buttons = views.filter { it !== texts && it !== miniCover }
        miniPlayer.removeAllViews()
        for (v in if (isMiniLeft) buttons + texts + miniCover else listOf(miniCover, texts) + buttons) miniPlayer.addView(v)
        val (near, far) = dp(12) to dp(4)
        texts.setPadding(if (isMiniLeft) far else near, 0, if (isMiniLeft) near else far, 0)
        miniPlayer.setPadding(if (isMiniLeft) 0 else dp(MARGIN), dp(6), if (isMiniLeft) dp(MARGIN) else 0, dp(6))
    }

    fun showMiniPlayer() {
        arrangeMiniPlayer()
        showHint()
        val state = Player.state
        val item = state?.item
        miniPlayer.visibility = if (item != null && (selected != BarItem.PLAYING || visit != null) && page == null) View.VISIBLE else View.GONE
        if (item == null) return
        miniCover.show(Player.smallArtwork, 10)
        // The corners may have been changed in the settings
        miniCover.invalidateOutline()
        miniTitle.show(item.title)
        miniArtist.show(item.artist)
        // There is only room for the codec. The rest is behind it.
        miniFormat.show(if (Settings.showFormat) item.format.take(1) else emptyList())
        val playing = state.playback == Playback.PLAYING
        miniButton.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        miniButton.contentDescription = getString(if (playing) R.string.pause else R.string.play)
    }

    fun showDetails(source: (BeefwebClient) -> TrackDetails? = { it.currentDetails() }) = Player.load(source, { details ->
        if (isFinishing || isDestroyed) return@load
        if (details == null) toast(getString(R.string.no_info))
        else {
            val view = DetailsView(this, isPlain = true).apply { show(details.copy(title = "")) }
            AlertDialog.Builder(this).setTitle(details.title).setView(view).setPositiveButton(R.string.ok, null).show().applyLook()
        }
    })

    // --- Layout ---

    /** The saved players, with the current one in the accent color. */
    private fun chooseServer() {
        val servers = Player.servers
        val menu = PopupMenu(this, status)
        servers.forEachIndexed { i, server ->
            val name = SpannableString(server.displayName)
            val current = server.url == Player.server?.url
            if (current) name.setSpan(ForegroundColorSpan(color(R.color.accent)), 0, name.length, 0)
            val item = menu.menu.add(Menu.NONE, i, Menu.NONE, name)
            if (current) item.contentDescription = getString(R.string.selected, server.displayName)
        }
        menu.menu.add(Menu.NONE, servers.size, Menu.NONE, R.string.manage_players)
        menu.setOnMenuItemClickListener {
            val server = servers.getOrNull(it.itemId)
            when {
                server == null -> openServers()
                server.url != Player.server?.url -> Player.use(server)
                Player.connection == Player.Connection.FAILED -> Player.reconnect()
            }
            true
        }
        menu.show()
    }

    private fun chooseMedia(anchor: View) {
        val menu = PopupMenu(this, anchor)
        for (view in BarItem.media) {
            val item = menu.menu.add(Menu.NONE, view.ordinal, Menu.NONE, view.title)
            item.icon = getDrawable(view.icon)?.mutate()?.apply { setTint(color(R.color.text_dim)) }
        }
        val random = BarItem.values().size
        menu.menu.add(Menu.NONE, random, Menu.NONE, R.string.random_album).icon = getDrawable(R.drawable.ic_dice)?.mutate()?.apply { setTint(color(R.color.text_dim)) }
        if (Build.VERSION.SDK_INT >= 29) menu.setForceShowIcon(true)
        menu.setOnMenuItemClickListener {
            if (it.itemId == random) {
                playRandomAlbum()
                return@setOnMenuItemClickListener true
            }
            Settings.mediaView = BarItem.values()[it.itemId]
            screenOf(BarItem.MEDIA).toTop()
            select(BarItem.MEDIA)
            true
        }
        menu.show()
    }

    private fun select(item: BarItem) {
        if (item !in Settings.barItems) previous = selected
        selected = item
        visit = null
        origin = null
        if (item != BarItem.SETTINGS) Settings.lastTab = item
        page = null
        showScreen()
    }

    /** From the small player. The back button leads back to where it was tapped. */
    private fun openPlaying() {
        // The artist or album was opened from there
        if (selected == BarItem.PLAYING) return leaveVisit()
        val from = selected to visit
        select(BarItem.PLAYING)
        origin = from
    }

    private fun leavePlaying() {
        val (item, opened) = origin ?: return
        // It may have been removed from the bar in the meantime
        select(if (item in Settings.barItems) item else Settings.startTab)
        visit = opened ?: return
        showScreen()
    }

    private fun showScreen() {
        val view = screen.view
        if (content.getChildAt(0) !== view) {
            shownScreen?.hide()
            shownScreen = screen
            content.removeAllViews()
            content.addView(view, FrameLayout.LayoutParams(FILL, FILL))
        }
        screen.header?.reset()
        moveTopBar(0)
        screen.show()
        showBar()
        showStatus()
        showMiniPlayer()
    }

    /** The line at the top goes with the header of a list. */
    fun moveTopBar(offset: Int) { topBar.translationY = -offset.toFloat() }

    /** Also visible while its settings are open, to see what it will look like. */
    fun showBar() {
        tabBar.visibility = if (page == null || (page === settingsScreen && settingsScreen.section == SettingsScreen.Section.BAR)) View.VISIBLE else View.GONE
        for (tab in tabs) {
            val isSelected = tab.item == selected
            val color = if (isSelected) R.color.accent else R.color.text_dim
            tab.image.tint(color)
            tab.text.setTextColor(color(color))
            tab.button.isSelected = isSelected
            tab.button.background = if (isSelected) tabBackground() else null
            // A background may bring its own padding
            tab.button.setPadding(0, 0, 0, 0)
        }
    }

    private fun fillBar() {
        val side = isLandscape
        tabBar.removeAllViews()
        tabs = Settings.barItems.map { item ->
            val image = icon(item.icon)
            // There is little room, so these only follow the chosen size halfway
            val factor = Settings.textSize.factor
            val text = label(12f * (1 + factor) / 2 / factor).apply { setText(item.short); gravity = Gravity.CENTER }
            val button = tabBar.put(column {
                gravity = Gravity.CENTER
                put(image, 24, 24)
                put(text, FILL)
                if (item == BarItem.MEDIA) {
                    setOnClickListener { chooseMedia(this) }
                    // Back to where we left it
                    setOnLongClickListener { select(item); true }
                } else {
                    setOnClickListener {
                        // Tapping it once more leads out of everything that was opened there
                        if (page == null && visit == null && selected == item) screenOf(item).toTop()
                        select(item)
                    }
                }
            }, if (side) FILL else 0, if (side) 0 else 60, 1f)
            Tab(item, image, text, button)
        }
    }

    private fun setInsetTop(height: Int, side: Boolean) {
        insetTop = height
        topFrame.inset = height
        if (side) tabBar.setPadding(0, height, 0, 0)
    }

    private fun build(): View {
        val c = this
        content = FrameLayout(c)
        light = GradientDrawable().apply { shape = GradientDrawable.OVAL; setBounds(0, 0, c.dp(8), c.dp(8)) }
        val arrow = getDrawable(R.drawable.ic_expand)!!.mutate().apply { setTint(color(R.color.text_dim)); setBounds(0, 0, c.dp(18), c.dp(18)) }
        status = label(13f).apply {
            background = badge()
            setPadding(c.dp(10), c.dp(10), c.dp(6), c.dp(10))
            minHeight = c.dp(40)
            gravity = Gravity.CENTER_VERTICAL
            compoundDrawablePadding = c.dp(8)
            setCompoundDrawablesRelative(light, null, arrow, null)
            setOnClickListener { chooseServer() }
        }
        retry = iconButton(R.drawable.ic_refresh, R.string.retry) { Player.reconnect() }
        sleepText = label(13f, R.color.accent)
        sleepButton = iconButton(R.drawable.ic_sleep, R.string.sleep_timer) { chooseSleep(sleepButton) }
        settingsButton = iconButton(R.drawable.ic_settings, R.string.settings) { settingsScreen.section = null; page = settingsScreen; showScreen() }
        topBar = row {
            setPadding(c.dp(MARGIN), c.dp(4), 0, 0)
            // As wide as its text, but never over the buttons
            put(row { put(status) }, 0, WRAP, 1f)
            put(retry, 48, 48)
            put(sleepText)
            put(sleepButton, 48, 48)
            put(settingsButton, 48, 48)
        }
        miniCover = CoverView(c)
        miniTitle = label(15f).marquee()
        miniArtist = label(13f, R.color.text_dim).marquee()
        miniFormat = BadgesView(c, 10f, R.color.background).apply {
            contentDescription = getString(R.string.info)
            setOnClickListener { showDetails() }
        }
        miniButton = iconButton(R.drawable.ic_play, R.string.play) { Player.run { it.playPause() } }
        hint = row {
            setPadding(c.dp(MARGIN), c.dp(8), c.dp(4), c.dp(8))
            put(label(14f, lines = 5).apply { setText(R.string.covers_hint) }, 0, WRAP, 1f)
            put(label(14f, R.color.accent, bold = true).apply {
                setText(R.string.ok)
                gravity = Gravity.CENTER
                background = rowBackground()
                setOnClickListener {
                    Settings.coversExplained = true
                    hasHint = false
                    showHint()
                }
            }, 64, 48)
        }
        // A frame of its own, as the small player below it has the same color
        val hintFrame = FrameLayout(c).apply {
            setPadding(c.dp(MARGIN), c.dp(4), c.dp(MARGIN), c.dp(8))
            hint.background = rounded(R.color.surface, 8)
            addView(hint)
        }
        hint = hintFrame
        showHint()
        workText = label(14f)
        work = row {
            setPadding(c.dp(MARGIN), c.dp(10), c.dp(MARGIN), c.dp(10))
            put(ImageView(c).apply { setImageDrawable(BarsDrawable(c.dp(18), color(R.color.accent), 5, wave = true)) }, 18, 18)
            put(workText, 0, WRAP, 1f).setPadding(c.dp(12), 0, 0, 0)
            visibility = View.GONE
        }
        miniPlayer = row {
            setBackgroundColor(color(R.color.surface))
            setPadding(c.dp(MARGIN), c.dp(6), 0, c.dp(6))
            put(miniCover, 44, 44)
            put(column {
                setPadding(c.dp(12), 0, c.dp(4), 0)
                put(miniTitle, FILL)
                put(row {
                    put(miniArtist, 0, WRAP, 1f)
                    put(miniFormat).setPadding(c.dp(8), 0, 0, 0)
                }, FILL)
            }, 0, WRAP, 1f)
            put(iconButton(R.drawable.ic_previous, R.string.previous) { Player.run { it.previous() } }, 48, 48)
            put(miniButton, 48, 48)
            put(iconButton(R.drawable.ic_next, R.string.next) { Player.run { it.next() } }, 48, 48)
            setOnClickListener { openPlaying() }
        }
        // The badge is too small for a finger
        miniPlayer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val area = Rect(0, 0, miniFormat.width, miniFormat.height)
            miniPlayer.offsetDescendantRectToMyCoords(miniFormat, area)
            area.inset(-c.dp(12), -c.dp(16))
            miniPlayer.touchDelegate = if (miniFormat.visibility == View.VISIBLE) TouchDelegate(area, miniFormat) else null
        }
        // In landscape height is scarce, so the tabs go to the side
        val side = isLandscape
        tabBar = if (side) column() else row()
        fillBar()
        topFrame = TopFrame(c, content, topBar)
        val main = column {
            put(topFrame, FILL, 0, 1f)
            put(hint, FILL)
            put(work, FILL)
            put(miniPlayer, FILL)
        }
        return (if (side) row() else column()).apply {
            setBackgroundColor(color(R.color.background))
            if (side) {
                put(tabBar, 84, FILL)
                put(main, 0, FILL, 1f)
            } else {
                put(main, FILL, 0, 1f)
                put(tabBar, FILL)
            }
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                    v.setPadding(i.left, 0, i.right, i.bottom)
                    setInsetTop(i.top, side)
                    WindowInsets.CONSUMED
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(insets.systemWindowInsetLeft, 0, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                    @Suppress("DEPRECATION")
                    setInsetTop(insets.systemWindowInsetTop, side)
                    @Suppress("DEPRECATION")
                    insets.consumeSystemWindowInsets()
                }
            }
        }
    }
}
