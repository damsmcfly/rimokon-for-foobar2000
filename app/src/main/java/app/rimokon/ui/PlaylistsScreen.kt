package app.rimokon.ui

import android.text.Editable
import android.text.TextWatcher
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import app.rimokon.MainActivity
import app.rimokon.Player
import app.rimokon.R
import app.rimokon.Settings
import app.rimokon.core.Playlist
import app.rimokon.core.Track

class PlaylistsScreen(activity: MainActivity) : Screen(activity) {
    private val name = activity.label(20f, bold = true)
    private val count = activity.label(13f, R.color.text_dim)
    private val search = activity.input(R.string.search_hint)
    private val searchBar = activity.row()
    private val list = activity.list()
    private val empty = EmptyView(activity)
    private val adapter = TrackAdapter()
    private val frame = DragFrame(activity, list, ::move)
    private val moveBar = activity.row()

    /** Whether the tracks have handles for dragging them. */
    private var moving = false

    /** null follows the playlist which is selected in the player */
    private var chosenId: String? = null

    /** Chosen by its name instead, as it may not be there yet. */
    private var chosenTitle: String? = null
    private var shownId: String? = null

    /** Tracks load in pages while scrolling. Pages of a changed playlist stay visible until replaced. */
    private class Tracks(var total: Int) {
        val pages = HashMap<Int, List<Track>>()
        var place = Place()
    }

    private var tracks = Tracks(0)
    private val pages get() = tracks.pages
    private val stale = HashSet<Int>()
    private val loading = HashSet<Int>()
    private var generation = 0
    private var error: String? = null

    /** Track to scroll to as soon as it is loaded. */
    private var jumpTo: Int? = null
    private val refreshing = Runnable { refresh() }

    // Searching needs the whole playlist
    private var all: List<Track>? = null
    private var loadingAll = false
    private var results: List<Track>? = null

    override val view: View = build()

    private val playlist: Playlist?
        get() = Player.playlists.let { all -> chosenTitle?.let { t -> all.find { it.title == t } } ?: all.find { it.id == chosenId } ?: all.find { it.isCurrent } ?: all.firstOrNull() }

    private fun choose(id: String?) {
        chosenId = id
        chosenTitle = null
    }

    /** Shows the playlist called [title] from now on, because something of it was started. */
    fun follow(title: String) {
        chosenTitle = title
        showPlaylist()
    }

    private fun build(): View {
        val c = activity
        list.adapter = adapter
        list.isFastScrollEnabled = true
        list.setOnItemClickListener { _, _, i, _ -> adapter.getItem(i)?.let { if (moving) showMoveMenu(it) else play(it) } }
        list.setOnItemLongClickListener { _, _, i, _ -> adapter.getItem(i)?.let(::showTrackMenu); true }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = filter()
        })
        searchBar.visibility = View.GONE
        searchBar.setPadding(c.dp(MARGIN), c.dp(4), 0, c.dp(8))
        searchBar.put(search, 0, 52, 1f)
        searchBar.put(c.iconButton(R.drawable.ic_close, R.string.close) { closeSearch() }, 48, 48)
        moveBar.visibility = View.GONE
        moveBar.setPadding(c.dp(MARGIN), c.dp(4), 0, c.dp(4))
        moveBar.put(c.label(13f, R.color.text_dim, lines = 3).apply { setText(R.string.reorder_help) }, 0, WRAP, 1f)
        moveBar.put(c.iconButton(R.drawable.ic_check, R.string.done) { setMoving(false) }, 48, 48)
        frame.addView(empty)
        list.emptyView = empty
        val top = c.column {
            put(c.row {
                setPadding(c.dp(MARGIN), c.dp(8), 0, c.dp(8))
                put(c.column {
                    put(c.row {
                        put(name)
                        put(c.icon(R.drawable.ic_expand, R.color.text_dim), 24, 24)
                    })
                    put(count)
                    setOnClickListener { choosePlaylist() }
                }, 0, WRAP, 1f)
                put(c.iconButton(R.drawable.ic_target, R.string.show_playing) { showPlaying() }, 48, 48)
                put(c.iconButton(R.drawable.ic_search, R.string.search) { openSearch() }, 48, 48)
                put(c.iconButton(R.drawable.ic_more, R.string.more) { showPlaylistMenu() }, 48, 48)
            }, FILL)
            put(searchBar, FILL)
            put(moveBar, FILL)
        }
        return HeaderFrame(c, top, frame, list, { moving || searchBar.visibility == View.VISIBLE }) {
            list.setTopSpace(it)
            empty.setTopSpace(it)
        }.apply {
            hasPosition = true
            onIdle = ::loadArtworkAhead
            frame.covered = { covered }
        }
    }

    /** The playlist and the visible rows when it was left, if the current track was among them. */
    private var left: Pair<String, IntRange>? = null
    private var leftIndex = -1
    private var isBack = false

    override fun show() {
        showPlaylist()
        adapter.notifyDataSetChanged()
        isBack = true
        // Otherwise it isn't known yet what is playing now
        if (Player.connection == Player.Connection.ON) followPlaying()
    }

    override fun hide() {
        isBack = false
        val id = shownId
        val item = Player.state?.item
        val rows = list.firstVisiblePosition..list.lastVisiblePosition
        left = if (id != null && item?.playlistId == id && item.index in rows && results == null && !moving) id to rows else null
        leftIndex = item?.index ?: -1
    }

    /** Whoever left while looking at the current track finds the one which is current now. Everybody else finds their place. */
    private fun followPlaying() {
        val (id, rows) = left ?: return
        left = null
        val item = Player.state?.item ?: return
        if (shownId != id || item.playlistId != id || item.index < 0 || results != null) return
        // Those at the edges may be cut off or covered
        if (item.index > rows.first + 1 && item.index < rows.last - 1) return
        // Not if it is the same one as before
        if (item.index == leftIndex) return
        jumpTo = item.index
        if (item.index / PAGE in pages) jump() else loadPage(item.index / PAGE)
    }

    /** Tapping the tab once more does the same as the button. */
    override fun toTop() = showPlaying()

    /** Also called while another tab is open, so that this one is ready when it is needed. */
    override fun update(change: Player.Change) {
        when (change) {
            Player.Change.PLAYLISTS -> showPlaylist()
            Player.Change.TRACKS -> refreshSoon()
            Player.Change.PLAYER -> {
                adapter.notifyDataSetChanged()
                if (isBack) followPlaying()
            }
            else -> {}
        }
    }

    override fun reset() {
        choose(null)
        shownId = null
        Player.main.removeCallbacks(refreshing)
        known.clear()
        tracks = Tracks(0)
        jumpTo = null
        left = null
        generation++
        closeSearch()
        adapter.notifyDataSetChanged()
    }

    override fun back(): Boolean {
        if (moving) {
            setMoving(false)
            return true
        }
        if (searchBar.visibility != View.VISIBLE) return false
        closeSearch()
        return true
    }

    private fun showPlaylist() {
        val p = playlist
        // On a narrow screen the arrow has to stay visible next to a long name
        name.maxWidth = activity.resources.displayMetrics.widthPixels - activity.dp(200)
        name.text = p?.title ?: activity.getString(R.string.playlists)
        count.text = if (p == null) "" else activity.resources.getQuantityString(R.plurals.tracks, p.itemCount, p.itemCount)
        if (p?.id != shownId) {
            setMoving(false)
            // Not while it shows the results of a search, which are other rows
            if (shownId != null && pages.isNotEmpty() && results == null) tracks.place = list.place
            shownId = p?.id
            // Shows what we already know about this playlist, while loading it again
            tracks = if (p == null) Tracks(0) else known.getOrPut(p.id) { Tracks(p.itemCount) }
            adapter.notifyDataSetChanged()
            header?.reset()
            list.restore(tracks.place)
            refresh(tracks.place.position)
        } else if (p != null && p.itemCount != tracks.total) {
            refreshSoon()
        }
        showEmptyText()
    }

    /** Changes come in groups, and one refresh is enough for all of them. */
    fun refreshSoon() {
        Player.main.removeCallbacks(refreshing)
        Player.main.post(refreshing)
    }

    private fun refresh(first: Int = list.firstVisiblePosition) {
        Player.main.removeCallbacks(refreshing)
        generation++
        stale.clear()
        stale += pages.keys
        loading.clear()
        loadingAll = false
        all = null
        error = null
        if (shownId != null) loadPage((jumpTo ?: first.takeIf { results == null } ?: 0) / PAGE)
        if (searchBar.visibility == View.VISIBLE) loadAll()
        adapter.notifyDataSetChanged()
    }

    private fun loadArtworkAhead() {
        val id = shownId?.takeIf { Settings.showArtwork } ?: return
        val next = list.lastVisiblePosition + 1
        if (next > 0) Thumbnails.loadAhead(id, (next until next + AHEAD).filter { results != null || it / PAGE !in stale }.mapNotNull(adapter::getItem))
    }

    private fun showEmptyText() {
        val message = when {
            error != null -> error!!
            results != null -> activity.getString(if (all == null || isSearching) R.string.loading else R.string.no_results)
            shownId == null -> ""
            pages.isEmpty() && tracks.total > 0 -> activity.getString(R.string.loading)
            else -> activity.getString(R.string.empty_playlist)
        }
        empty.show(message)
    }

    private fun loadPage(page: Int) {
        val id = shownId ?: return
        if (!loading.add(page)) return
        val g = generation
        // The player does one thing at a time, and the tracks matter more than their covers
        Thumbnails.holdOff()
        Player.load({ it.tracks(id, page * PAGE, PAGE) }, { result ->
            if (g == generation) {
                loading -= page
                if (loading.isEmpty()) Thumbnails.resume()
                stale -= page
                pages[page] = result.tracks
                if (tracks.total != result.totalCount) {
                    tracks.total = result.totalCount
                    pages.keys.removeAll { it * PAGE >= tracks.total }
                }
                error = null
                showEmptyText()
                adapter.notifyDataSetChanged()
                jump()
                list.post { loadArtworkAhead() }
            }
        }) { message ->
            // Stays in "loading", so that scrolling doesn't repeat the failure; the next refresh retries
            if (g == generation) { error = message; showEmptyText() }
        }
    }

    // --- Search ---

    private fun openSearch() {
        setMoving(false)
        searchBar.visibility = View.VISIBLE
        search.requestFocus()
        keyboard().showSoftInput(search, 0)
        loadAll()
    }

    private fun closeSearch() {
        search.setText("")
        searchBar.visibility = View.GONE
        keyboard().hideSoftInputFromWindow(search.windowToken, 0)
    }

    private fun keyboard() = activity.getSystemService(InputMethodManager::class.java)

    private fun loadAll() {
        val id = shownId ?: return
        if (all != null || loadingAll) return
        loadingAll = true
        val g = generation
        Player.load({ it.allTracks(id) }, { if (g == generation) { all = it; filter() } }) {
            if (g == generation) { loadingAll = false; error = it; showEmptyText() }
        }
    }

    /** Changes with every search, as older ones are of no use anymore. */
    private var searches = 0
    private var isSearching = false
    private val searching = Runnable { search() }

    private fun filter() {
        Player.main.removeCallbacks(searching)
        searches++
        val isEmpty = search.text.isBlank()
        isSearching = !isEmpty
        val before = results
        if (isEmpty) results = null
        else if (before == null) {
            tracks.place = list.place
            results = emptyList()
        }
        showEmptyText()
        adapter.notifyDataSetChanged()
        if (isEmpty) { if (before != null) list.restore(tracks.place) }
        else Player.main.postDelayed(searching, 250)
    }

    private fun search() {
        val id = shownId ?: return
        // Comes back here as soon as they are loaded
        val tracks = all ?: return
        val text = search.text.toString().trim()
        val s = searches
        Player.load({ it.searchPlaylist(id, tracks, text) }, {
            if (s == searches) {
                isSearching = false
                results = it
                error = null
                showEmptyText()
                adapter.notifyDataSetChanged()
            }
        }) { if (s == searches) { isSearching = false; error = it; showEmptyText() } }
    }

    // --- Actions ---

    private fun play(track: Track) {
        val id = shownId ?: return
        Player.run { it.playItem(id, track.index, Settings.returnPoint) }
    }

    private fun showTrackMenu(track: Track) {
        val id = shownId ?: return
        activity.menu(
            track.title,
            R.string.play to { play(track) },
            R.string.play_next to {
                Player.enqueue(id, track.index, next = true) { activity.toast(R.string.plays_next) }
            },
            R.string.add_to_queue to {
                Player.enqueue(id, track.index) { activity.toast(R.string.added_to_queue) }
            },
            R.string.go_to_album to { goTo(track, album = true) },
            R.string.go_to_artist to { goTo(track, album = false) },
            // Closes a search, so it goes on at the track
            R.string.reorder to {
                val inResults = results != null
                setMoving(true)
                if (inResults) { jumpTo = track.index; if (track.index / PAGE in pages) jump() else loadPage(track.index / PAGE) }
            },
            R.string.remove_from_playlist to { Player.run { it.removeTrack(id, track.index) } },
            R.string.track_info to { activity.showDetails { it.playlistDetails(id, track.index) } }
        )
    }

    private fun goTo(track: Track, album: Boolean) {
        val id = shownId ?: return
        if (album && track.album.isNotEmpty()) Player.load({ it.albumArtist(id, track.index) }, { activity.openAlbum(it.ifEmpty { track.artist }, track.album) })
        else if (!album && track.artist.isNotEmpty()) activity.openArtist(track.artist)
        else activity.toast(R.string.not_in_tags)
    }

    // --- Changing the order ---

    private fun setMoving(value: Boolean) {
        if (moving == value) return
        if (value) closeSearch()
        moving = value
        frame.canDrag = value
        moveBar.visibility = if (value) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun move(from: Int, to: Int) {
        val id = shownId ?: return
        // The player needs a moment, so this shows the result right away
        val range = minOf(from, to) / PAGE..maxOf(from, to) / PAGE
        if (range.all { it in pages }) {
            val first = range.first * PAGE
            val changed = range.flatMap { pages.getValue(it) }.toMutableList()
            if (from - first in changed.indices && to - first in changed.indices) {
                changed.add(to - first, changed.removeAt(from - first))
                changed.mapIndexed { i, t -> t.copy(index = first + i) }.chunked(PAGE).forEachIndexed { i, page -> pages[range.first + i] = page }
                adapter.notifyDataSetChanged()
            }
        }
        Player.run { Settings.returnPoint = it.moveTrack(id, from, to, Settings.returnPoint) }
    }

    private fun showMoveMenu(track: Track) = activity.menu(
        track.title,
        R.string.move_to_top to { move(track.index, 0) },
        R.string.move_to_end to { move(track.index, tracks.total - 1) }
    )

    private fun choosePlaylist() {
        val playlists = Player.playlists
        if (playlists.isEmpty()) return
        activity.choose(activity.getString(R.string.playlists), playlists.map { it.title }, playlists.indexOf(playlist)) {
            closeSearch()
            choose(playlists[it].id)
            showPlaylist()
        }
    }

    private fun showPlaying() {
        val item = Player.state?.item ?: return
        if (item.index < 0 || Player.playlists.none { it.id == item.playlistId }) return
        closeSearch()
        jumpTo = item.index
        choose(item.playlistId)
        showPlaylist()
        if (item.index / PAGE in pages) jump() else loadPage(item.index / PAGE)
    }

    private fun jump() {
        val index = jumpTo ?: return
        if (index / PAGE !in pages) return
        jumpTo = null
        list.post { list.restore(Place(index, list.height / 3)) }
    }

    private fun showPlaylistMenu() {
        val p = playlist
        val create = R.string.new_playlist to {
            activity.ask(R.string.new_playlist, "", R.string.playlist_name) { title ->
                Player.load({ it.addPlaylist(title) }, { choose(it.id); showPlaylist() })
            }
        }
        if (p == null) return activity.menu(activity.getString(R.string.playlists), create)
        activity.menu(
            p.title,
            create,
            R.string.rename to { activity.ask(R.string.rename, p.title, R.string.playlist_name) { title -> Player.run { it.renamePlaylist(p.id, title) } } },
            R.string.reorder to { setMoving(true) },
            R.string.sort to {
                activity.menu(
                    activity.getString(R.string.sort),
                    R.string.sort_title to { Player.run { it.sortPlaylist(p.id, "%title%") } },
                    R.string.sort_artist to { Player.run { it.sortPlaylist(p.id, "%artist%|%album%|%discnumber%|%tracknumber%") } },
                    R.string.sort_album to { Player.run { it.sortPlaylist(p.id, "%album%|%discnumber%|%tracknumber%") } },
                    R.string.sort_random to { Player.run { it.shufflePlaylist(p.id) } }
                )
            },
            R.string.clear to {
                activity.confirm(activity.getString(R.string.clear_question, p.title), R.string.clear) { Player.run { it.clearPlaylist(p.id) } }
            },
            R.string.delete to {
                activity.confirm(activity.getString(R.string.delete_question, p.title), R.string.delete) { Player.run { it.removePlaylist(p.id) } }
            }
        )
    }

    /** The title with the position in the playlist in front of it. */
    private fun numbered(track: Track): CharSequence {
        val number = "${track.index + 1}"
        return SpannableString("$number  ${track.title}").apply {
            setSpan(ForegroundColorSpan(activity.color(R.color.text_dim)), 0, number.length, 0)
        }
    }

    private inner class TrackAdapter : BaseAdapter() {
        // Rows without any text would only be confusing, so nothing is shown before the first page is there
        override fun getCount() = results?.size ?: if (pages.isEmpty()) 0 else tracks.total
        override fun getItemId(position: Int) = position.toLong()

        override fun getItem(position: Int): Track? {
            val found = results
            if (found != null) return found.getOrNull(position)
            return pages[position / PAGE]?.getOrNull(position % PAGE)
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? RowView ?: RowView(activity, artwork = true, hasHandle = true)
            row.handle?.visibility = if (moving) View.VISIBLE else View.GONE
            if (results == null) {
                val page = position / PAGE
                if (page !in pages || page in stale) loadPage(page)
            }
            val track = getItem(position)
            val note = if (Settings.showArtwork) R.drawable.ic_note else 0
            if (track == null) {
                row.bind("…", " ", "", note)
                Thumbnails.cancel(row.icon)
            } else {
                val item = Player.state?.item
                val active = item != null && item.index == track.index && item.playlistId == shownId
                val details = listOf(track.artist, track.album).filter { it.isNotEmpty() }.joinToString(" · ")
                row.bind(if (Settings.playlistNumbers) numbered(track) else track.title, details, track.length, note, active)
                if (Settings.showArtwork) shownId?.let { Thumbnails.show(row.icon, it, track, load = results != null || position / PAGE !in stale) }
                row.icon.invalidateOutline()
            }
            return row
        }
    }

    private companion object {
        const val PAGE = 100

        /** The tracks of all playlists seen so far. Survives turning the phone. */
        val known = HashMap<String, Tracks>()
        const val AHEAD = 40
    }
}
