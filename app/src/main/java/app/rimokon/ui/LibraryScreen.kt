package app.rimokon.ui

import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import app.rimokon.MainActivity
import app.rimokon.Player
import app.rimokon.R
import app.rimokon.Settings
import app.rimokon.core.ApiException
import app.rimokon.core.BeefwebClient
import app.rimokon.core.LibraryFilter
import app.rimokon.core.LibraryGroup
import app.rimokon.core.LibraryInfo
import app.rimokon.core.LibraryKind
import app.rimokon.core.LibraryTrack
import app.rimokon.core.Release
import app.rimokon.core.Search
import app.rimokon.core.alphabet
import app.rimokon.core.formatTime
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Browses or searches the media library of the player. [kind] is any of [BarItem.media] except folders.
 * With [start] it only shows what belongs to one artist or album, and [leave] is for the back button.
 */
class LibraryScreen(
    activity: MainActivity, private val kind: BarItem, private val start: LibraryFilter? = null, private val leave: () -> Unit = {}
) : Screen(activity) {
    private sealed class Row {
        class Header(val title: String) : Row()
        class Group(val kind: LibraryKind, val group: LibraryGroup) : Row()
        class Song(val track: LibraryTrack, val showAlbum: Boolean) : Row()
    }

    /**
     * A list on the way to the current one. [kind] is null for a list of tracks. [search] is for the results of a search,
     * and [recent] for the newest albums.
     */
    private class Level(
        val title: String, val kind: LibraryKind?, val filter: LibraryFilter, val search: Boolean = false, val recent: Boolean = false
    ) {
        val rows = ArrayList<Row>()
        var isLoaded = false
        var isLoading = false
        var place = Place()
    }

    /** The kinds of search results in the order of their tabs, and how many of them are shown together with the others. */
    private enum class Tab(val title: Int, val kind: LibraryKind?, val count: Int) {
        ARTISTS(R.string.artists, LibraryKind.ARTISTS, 10),
        ALBUMS(R.string.albums, LibraryKind.ALBUMS, 30),
        TRACKS(R.string.tracks, null, 200),
        LABELS(R.string.labels, LibraryKind.LABELS, 10),
        GENRES(R.string.genres, LibraryKind.GENRES, 10),
        COMPOSERS(R.string.composers, LibraryKind.COMPOSERS, 10)
    }

    private class Part(val tab: Tab, val filter: LibraryFilter, val total: Int, val rows: List<Row>)

    private val title = activity.label(20f, bold = true)
    private val count = activity.label(13f, R.color.text_dim)
    private val up = activity.iconButton(R.drawable.ic_back, R.string.back) { if (!back()) leave() }
    private val add = activity.iconButton(R.drawable.ic_add, R.string.add_to_playlist) { showMenu(level.title, level.filter) }
    /** Keeps [random] away from the edge where there is no [add]. */
    private val addSpace = View(activity)
    private val random = activity.randomBadge { activity.playRandomAlbum(level.filter) }
    private val clear = activity.iconButton(R.drawable.ic_close, R.string.clear_search) {
        clearSearch()
        search.requestFocus()
        activity.getSystemService(InputMethodManager::class.java).showSoftInput(search, 0)
    }.apply { visibility = View.GONE }
    private val search: EditText = activity.input(R.string.search_hint).apply { setPadding(paddingLeft, 0, activity.dp(48), 0) }
    private val searchBox = FrameLayout(activity).apply {
        addView(search, FrameLayout.LayoutParams(FILL, FILL))
        addView(clear, FrameLayout.LayoutParams(activity.dp(48), FILL, Gravity.END))
    }
    private val breadcrumb = Breadcrumb(activity, ::backTo)
    private val content = IndexedList(activity)
    private val list get() = content.list
    private val empty get() = content.empty
    private val adapter = RowAdapter()
    private val tabs = TabsView(activity, ::choose)
    private var parts = emptyList<Part>()
    /** Null for everything. */
    private var tab: Tab? = null
    private val levels = ArrayList<Level>()
    private val level get() = levels.last()

    /** The one the list shows right now. */
    private var shown: Level? = null
    private var info: LibraryInfo? = null

    /** Changes whenever running requests are of no use anymore. */
    private var generation = 0
    private val searching = Runnable { search() }

    override val view: View = HeaderFrame(activity, activity.column {
        val c = activity
        put(breadcrumb, FILL)
        put(c.row {
            setPadding(0, c.dp(8), 0, c.dp(8))
            minimumHeight = c.dp(64)
            put(up, 48, 48)
            put(c.column {
                setPadding(c.dp(MARGIN), 0, c.dp(8), 0)
                put(title, FILL)
                put(count, FILL)
                put(searchBox, FILL, 52)
            }, 0, WRAP, 1f)
            put(random, WRAP, 40)
            put(add, 48, 48)
            put(addSpace, MARGIN, 1)
        }, FILL)
        put(tabs, FILL)
    }, content, list, { levels.lastOrNull()?.search == true }, content::setTopSpace)

    init {
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ -> adapter.getItem(i)?.let(::open) }
        list.setOnItemLongClickListener { _, _, i, _ -> adapter.getItem(i)?.let(::showMenu); true }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                Player.main.removeCallbacks(searching)
                Player.main.postDelayed(searching, 350)
            }
        })
    }

    // --- Screen ---

    override fun toTop() {
        generation++
        levels.clear()
        levels += topLevel()
        clearSearch()
        adapter.notifyDataSetChanged()
    }

    private fun topLevel(): Level {
        if (start != null) return Level(start.album ?: start.artist.orEmpty(), if (start.album == null) LibraryKind.ALBUMS else null, start)
        val name = activity.getString(kind.title)
        return when (kind) {
            BarItem.ARTISTS -> Level(name, LibraryKind.ARTISTS, LibraryFilter())
            BarItem.GENRES -> Level(name, LibraryKind.GENRES, LibraryFilter())
            BarItem.COMPOSERS -> Level(name, LibraryKind.COMPOSERS, LibraryFilter())
            BarItem.LABELS -> Level(name, LibraryKind.LABELS, LibraryFilter())
            BarItem.SEARCH -> Level(name, null, LibraryFilter(), search = true)
            BarItem.RECENT -> Level(name, LibraryKind.ALBUMS, LibraryFilter(), recent = true)
            else -> Level(name, LibraryKind.ALBUMS, LibraryFilter())
        }
    }

    override fun show() {
        if (levels.isEmpty()) toTop()
        display()
        check()
    }

    override fun update(change: Player.Change) {
        if (change == Player.Change.CONNECTION && Player.connection == Player.Connection.ON) check()
    }

    override fun reset() {
        generation++
        info = null
        levels.clear()
        clearSearch()
        adapter.notifyDataSetChanged()
    }

    override fun back(): Boolean {
        if (levels.size > 1) backTo(levels.size - 2)
        else if (levels.lastOrNull()?.search != true) return false
        // The app stays in memory, so that leaving it with a search would mean to find it again the next time
        else if (tab != null) choose(0)
        else if (search.text.isNotEmpty()) clearSearch()
        else return false
        return true
    }

    /** As if nothing had ever been searched. */
    private fun clearSearch() {
        generation++
        search.setText("")
        Player.main.removeCallbacks(searching)
        parts = emptyList()
        tab = null
        levels.lastOrNull()?.takeIf { it.search }?.let { it.rows.clear(); it.isLoaded = false }
        showTabs()
        adapter.notifyDataSetChanged()
        // Shows what can be searched instead of the last message
        search()
    }

    /** Tracks have no index, because they are in the order of their albums, and neither have the newest albums. */
    private fun showIndex(l: Level) = content.setLetters(
        if (l.kind == null || l.recent) emptyList()
        else alphabet(l.rows.map { (it as? Row.Group)?.group?.name.orEmpty() }, Settings.indexAllScripts)
    )

    private fun backTo(index: Int) {
        generation++
        while (levels.size > index + 1) levels.removeAt(levels.lastIndex)
        display()
        load()
    }

    private fun open(next: Level) {
        generation++
        level.place = list.place
        levels += next
        display()
        load()
    }

    private fun display() {
        val l = level
        // Coming from another tab
        if (shown === l && l.rows.isNotEmpty()) l.place = list.place
        shown = l
        up.visibility = if (levels.size > 1 || start != null) View.VISIBLE else View.GONE
        random.visibility = if (l.kind == LibraryKind.ALBUMS) View.VISIBLE else View.GONE
        title.visibility = if (l.search) View.GONE else View.VISIBLE
        searchBox.visibility = if (l.search) View.VISIBLE else View.GONE
        // Adding the whole library by accident would be no fun
        add.visibility = if (levels.size > 1 || start != null) View.VISIBLE else View.GONE
        addSpace.visibility = if (add.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        title.text = l.title.ifEmpty { activity.getString(R.string.unknown) }
        breadcrumb.show(levels.map { it.title.ifEmpty { activity.getString(R.string.unknown) } })
        showIndex(l)
        showTabs()
        adapter.notifyDataSetChanged()
        header?.reset()
        list.restore(l.place)
        showCount()
        val keyboard = activity.getSystemService(InputMethodManager::class.java)
        if (l.search && l.rows.isEmpty()) {
            search.requestFocus()
            keyboard.showSoftInput(search, 0)
        } else {
            keyboard.hideSoftInputFromWindow(list.windowToken, 0)
        }
    }

    private fun showCount() {
        val l = level
        // Only for whole lists: an artist or album has so few that everybody can see it
        count.visibility = if (levels.size > 1 || start != null || l.search || l.recent || l.rows.isEmpty()) View.GONE else View.VISIBLE
        count.text = if (l.isLoaded) l.rows.size.toString() else activity.getString(R.string.loading)
    }

    // --- Loading ---

    /** Finds out whether there is a library, and whether it has changed since we last looked. */
    private fun check() {
        if (info == null) empty.show(activity.getString(R.string.loading))
        Player.load({ c ->
            try {
                c.libraryInfo()
            } catch (e: ApiException) {
                if (e.status == 404) null else throw e
            }
        }, { found ->
            val old = info
            info = found
            when {
                found == null -> empty.show(activity.getString(R.string.library_missing), serverButton())
                !found.isAvailable -> empty.show(activity.getString(R.string.library_disabled))
                !found.isReady -> {
                    empty.show(activity.getString(R.string.library_starting), isBusy = true)
                    Player.main.postDelayed({ if (view.isShown && info?.isReady == false) check() }, 2000)
                }
                else -> {
                    if (old != null && old.revision != found.revision) {
                        generation++
                        for (l in levels) { l.isLoaded = false; l.isLoading = false }
                    }
                    load()
                }
            }
        }) { empty.show(it) }
    }

    private fun serverButton() = activity.button(R.string.get_server) { activity.openLink(Release.SERVER) }

    private fun load() {
        val l = levels.lastOrNull() ?: return
        if (info?.isReady != true) return
        if (l.isLoaded) {
            // Opening one of the results has interrupted the others
            if (l.search) parts.find { it.tab == tab }?.let { loadRest(l, it) }
            return
        }
        if (l.search) return search()
        if (l.recent) return loadRecent(l)
        if (l.kind == LibraryKind.LABELS && LibraryInfo.LABELS !in info?.features.orEmpty())
            return empty.show(activity.getString(R.string.recent_missing), serverButton())
        generation++
        l.isLoading = true
        empty.show(activity.getString(R.string.loading))
        loadPart(l, 0, ArrayList())
    }

    private fun loadRecent(l: Level) {
        if (LibraryInfo.RECENT_ALBUMS !in info?.features.orEmpty()) return empty.show(activity.getString(R.string.recent_missing), serverButton())
        val g = ++generation
        if (l.rows.isEmpty()) empty.show(activity.getString(R.string.loading))
        Player.load({ it.recentAlbums(RECENT) }, { found ->
            if (g == generation) {
                if (found.percent != null) {
                    empty.show(activity.getString(R.string.reading_dates, found.percent), isBusy = true)
                    Player.main.postDelayed({ if (g == generation && view.isShown) loadRecent(l) }, 1500)
                } else {
                    l.rows.clear()
                    var last = ""
                    for (album in found.items) {
                        val period = periodOf(album.added)
                        if (period != last) l.rows += Row.Header(period)
                        last = period
                        l.rows += Row.Group(LibraryKind.ALBUMS, album)
                    }
                    l.isLoaded = true
                    empty.show(activity.getString(R.string.nothing_here))
                    adapter.notifyDataSetChanged()
                }
            }
        }) { if (g == generation) empty.show(it) }
    }

    private fun periodOf(seconds: Long): String {
        if (seconds <= 0) return activity.getString(R.string.unknown)
        val day = Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).toLocalDate()
        val today = LocalDate.now()
        return when {
            day >= today -> activity.getString(R.string.today)
            day > today.minusDays(7) -> activity.getString(R.string.last_days)
            else -> day.format(DateTimeFormatter.ofPattern("LLLL yyyy")).replaceFirstChar { it.uppercase() }
        }
    }

    /** Loads the list in parts, and shows the first one while the others are on their way. */
    private fun loadPart(l: Level, offset: Int, rows: ArrayList<Row>) {
        val g = generation
        Player.load({ c -> fetch(c, l, offset) }, { (total, part) ->
            if (g == generation) {
                rows += part
                val done = part.isEmpty() || rows.size >= total
                // A reload replaces the old list at the end only
                if (done || l.rows.size < rows.size) {
                    l.rows.clear()
                    l.rows += rows
                }
                if (done) {
                    l.isLoaded = true
                    l.isLoading = false
                    if (l.rows.isNotEmpty() && (l.kind == LibraryKind.ALBUMS || l.kind == LibraryKind.ARTISTS)) activity.explainCovers()
                    showIndex(l)
                    empty.show(activity.getString(if (l.kind == LibraryKind.LABELS) R.string.no_labels else R.string.nothing_here))
                } else {
                    loadPart(l, rows.size, rows)
                }
                adapter.notifyDataSetChanged()
                showCount()
            }
        }) { message -> if (g == generation) { l.isLoading = false; empty.show(message) } }
    }

    private fun fetch(c: BeefwebClient, l: Level, offset: Int): Pair<Int, List<Row>> {
        val kind = l.kind
        if (kind != null) {
            val page = c.libraryGroups(kind, l.filter, offset, PART)
            return page.totalCount to page.items.map { Row.Group(kind, it) }
        }
        val page = c.libraryTracks(l.filter, offset, PART)
        return page.totalCount to page.items.map { Row.Song(it, showAlbum = l.filter.album == null) }
    }

    private fun search() {
        val l = levels.lastOrNull()?.takeIf { it.search } ?: return
        if (info?.isReady != true) return
        val hasTags = LibraryInfo.SEARCH in info?.features.orEmpty()
        val hasLabels = LibraryInfo.LABELS in info?.features.orEmpty()
        val g = ++generation
        val query = search.text.toString().trim()
        if (query.isEmpty()) {
            l.rows.clear()
            parts = emptyList()
            tab = null
            showTabs()
            adapter.notifyDataSetChanged()
            if (hasTags) empty.show(activity.getString(R.string.search_library))
            else empty.show(activity.getString(R.string.search_library_old), serverButton())
            return
        }
        val names = LibraryFilter(query = query)
        val tags = if (hasTags) LibraryFilter(search = Search.query(query)) else names
        if (l.rows.isEmpty()) empty.show(activity.getString(R.string.loading))
        Player.load({ c ->
            Tab.values().filter { it != Tab.LABELS || hasLabels }.map { tab ->
                val part = find(c, tab, if (tab == Tab.TRACKS) tags else names, 0, tab.count)
                // If no album has this name, those of the tracks are the next best
                if (tab == Tab.ALBUMS && part.total == 0 && hasTags) find(c, tab, tags, 0, tab.count) else part
            }.filter { it.total > 0 }
        }, { found ->
            if (g == generation) {
                parts = found
                if (found.none { it.tab == tab }) tab = null
                l.isLoaded = true
                empty.show(activity.getString(R.string.no_results))
                showPart()
            }
        }) { if (g == generation) empty.show(it) }
    }

    private fun find(c: BeefwebClient, tab: Tab, filter: LibraryFilter, offset: Int, count: Int): Part {
        if (tab.kind == null) return c.libraryTracks(filter, offset, count).let { page -> Part(tab, filter, page.totalCount, page.items.map { Row.Song(it, showAlbum = true) }) }
        return c.libraryGroups(tab.kind, filter, offset, count).let { page -> Part(tab, filter, page.totalCount, page.items.map { Row.Group(tab.kind, it) }) }
    }

    private fun showTabs() {
        // With only one kind of results there is nothing to choose
        val shown = if (levels.lastOrNull()?.search == true && parts.size > 1) parts else emptyList()
        tabs.show(
            if (shown.isEmpty()) emptyList() else listOf(activity.getString(R.string.everything) to null) + shown.map { activity.getString(it.tab.title) to it.total },
            shown.indexOfFirst { it.tab == tab } + 1
        )
    }

    private fun choose(index: Int) {
        tab = parts.getOrNull(index - 1)?.tab
        showPart()
    }

    /** Shows the results of the chosen tab, or the best of all. */
    private fun showPart() {
        val l = levels.lastOrNull()?.takeIf { it.search } ?: return
        val part = parts.find { it.tab == tab }
        l.rows.clear()
        if (part != null) l.rows += part.rows
        // There may be very many tracks, so they come last
        else for (p in parts.sortedBy { it.tab == Tab.TRACKS }) {
            l.rows += Row.Header(activity.getString(p.tab.title))
            l.rows += p.rows.take(p.tab.count)
        }
        showTabs()
        adapter.notifyDataSetChanged()
        list.restore(Place())
        if (part != null) loadRest(l, part)
    }

    private fun loadRest(l: Level, part: Part) {
        val offset = part.rows.size
        if (offset >= minOf(part.total, MAX_RESULTS)) return
        val g = generation
        Player.load({ find(it, part.tab, part.filter, offset, PART) }, { more ->
            // Switching between tabs may have asked for the same twice
            if (g == generation && more.rows.isNotEmpty() && parts.any { it === part }) {
                val longer = Part(part.tab, part.filter, more.total, part.rows + more.rows)
                parts = parts.map { if (it === part) longer else it }
                if (tab == part.tab && levels.lastOrNull() === l) {
                    l.rows += more.rows
                    adapter.notifyDataSetChanged()
                    loadRest(l, longer)
                }
            }
        })
    }

    // --- Actions ---

    private fun filterOf(row: Row.Group): LibraryFilter {
        val g = row.group
        return when (row.kind) {
            LibraryKind.ALBUMS -> LibraryFilter(artist = g.artist, album = g.name)
            LibraryKind.ARTISTS -> LibraryFilter(artist = g.name)
            LibraryKind.GENRES -> LibraryFilter(genre = g.name)
            LibraryKind.COMPOSERS -> LibraryFilter(composer = g.name)
            LibraryKind.LABELS -> LibraryFilter(label = g.name)
        }
    }

    private fun open(row: Row) {
        when (row) {
            is Row.Header -> {}
            is Row.Song -> showMenu(row)
            is Row.Group -> {
                // Straight to the tracks if there are no albums to choose from
                val kind = if (row.kind == LibraryKind.ALBUMS || row.group.albumCount == 0) null else LibraryKind.ALBUMS
                open(Level(row.group.name, kind, filterOf(row)))
            }
        }
    }

    private fun showMenu(row: Row) {
        when (row) {
            is Row.Header -> {}
            is Row.Song -> showMenu(row.track.title, LibraryFilter(ref = row.track.ref))
            is Row.Group -> showMenu(row.group.name, filterOf(row), row.group.artist.takeIf { row.kind == LibraryKind.ALBUMS })
        }
    }

    /** [artist] is who an album is by. */
    private fun showMenu(name: String, filter: LibraryFilter, artist: String? = null) {
        // The tracks of an artist can be reached this way too, without going through the albums
        val all = if (filter.album == null && filter.ref == null && level.kind != null)
            arrayOf(R.string.show_tracks to { showTracks(name, filter) }) else emptyArray()
        // Unless this is the page of the artist already
        val toArtist = if (!artist.isNullOrEmpty() && level.filter != LibraryFilter(artist = artist))
            arrayOf(R.string.go_to_artist to { open(Level(artist, LibraryKind.ALBUMS, LibraryFilter(artist = artist))) }) else emptyArray()
        val details = if (filter.ref != null && LibraryInfo.TRACK_INFO in info?.features.orEmpty())
            arrayOf(R.string.track_info to { activity.showDetails { it.libraryDetails(filter.ref) } }) else emptyArray()
        activity.chooseAction(
            name,
            { c, playlist, replace, play, _ -> c.addFromLibrary(playlist, filter, replace, play, Settings.returnPoint) },
            { next, done -> Player.enqueueFromLibrary(filter, next, done) },
            *all,
            *toArtist,
            *details
        )
    }

    private fun showTracks(name: String, filter: LibraryFilter) {
        open(Level(name, null, filter))
    }

    private inner class RowAdapter : BaseAdapter() {
        private val rows get() = levels.lastOrNull()?.rows.orEmpty()

        override fun getCount() = rows.size
        override fun getItem(position: Int): Row? = rows.getOrNull(position)
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 1 else 0
        override fun areAllItemsEnabled() = false
        override fun isEnabled(position: Int) = rows.getOrNull(position) !is Row.Header

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = rows[position]
            if (row is Row.Header) {
                val header = convertView as? android.widget.TextView ?: activity.label(14f, R.color.accent, bold = true).apply {
                    setPadding(activity.dp(MARGIN), activity.dp(16), activity.dp(MARGIN), activity.dp(8))
                }
                header.text = row.title
                return header
            }
            val view = convertView as? RowView ?: RowView(activity, R.drawable.ic_add, artwork = true)
            when (row) {
                is Row.Group -> bind(view, row)
                is Row.Song -> bind(view, row)
                is Row.Header -> {}
            }
            view.icon.invalidateOutline()
            view.button?.contentDescription = activity.getString(R.string.add_to_playlist)
            view.button?.setOnClickListener { showMenu(row) }
            return view
        }

        private fun bind(view: RowView, row: Row.Group) {
            val g = row.group
            val r = activity.resources
            val tracks = r.getQuantityString(R.plurals.tracks, g.trackCount, g.trackCount)
            val details = if (row.kind == LibraryKind.ALBUMS) listOf(g.artist, g.year)
                else listOf(if (g.albumCount > 0) r.getQuantityString(R.plurals.albums, g.albumCount, g.albumCount) else "", tracks)
            val icon = when (row.kind) {
                LibraryKind.ALBUMS -> R.drawable.ic_album
                LibraryKind.ARTISTS -> R.drawable.ic_person
                LibraryKind.GENRES -> R.drawable.ic_genres
                LibraryKind.COMPOSERS -> R.drawable.ic_composer
                LibraryKind.LABELS -> R.drawable.ic_label
            }
            view.bind(g.name.ifEmpty { activity.getString(R.string.unknown) }, details.filter { it.isNotEmpty() }.joinToString(" · "), "", icon)
            if (Settings.showArtwork && (row.kind == LibraryKind.ALBUMS || row.kind == LibraryKind.ARTISTS))
                Thumbnails.showLibrary(view.icon, g.artist.ifEmpty { g.name }, if (row.kind == LibraryKind.ALBUMS) g.name else "", g.firstTrack)
            else Thumbnails.cancel(view.icon)
        }

        private fun bind(view: RowView, row: Row.Song) {
            val t = row.track
            val number = if (!row.showAlbum && t.trackNumber > 0) (if (t.discNumber > 1) "${t.discNumber}." else "") + "${t.trackNumber}. " else ""
            val details = if (row.showAlbum) listOf(t.artist, t.album) else listOf(if (t.artist == t.albumArtist) "" else t.artist)
            view.bind(number + t.title, details.filter { it.isNotEmpty() }.joinToString(" · "), if (t.duration > 0) formatTime(t.duration) else "", R.drawable.ic_note)
            if (Settings.showArtwork) Thumbnails.showLibrary(view.icon, t.albumArtist, t.album.ifEmpty { t.title }, t.ref)
            else Thumbnails.cancel(view.icon)
        }
    }

    private companion object {
        const val PART = 1000
        /** More search results than this are of no use to anybody. */
        const val MAX_RESULTS = 5000
        /** How many of the newest albums are shown. */
        const val RECENT = 300
    }
}
