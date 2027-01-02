package app.rimokon.ui

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import app.rimokon.MainActivity
import app.rimokon.Player
import app.rimokon.R
import app.rimokon.Settings
import app.rimokon.core.FsEntry
import app.rimokon.core.LibraryRef
import app.rimokon.core.alphabet

/** Browses the music folders which are set up in beefweb's own settings. */
class FilesScreen(activity: MainActivity) : Screen(activity) {
    /** A folder on the way to the current one, with its scroll position. [entry] is null for the list of roots. */
    private class Level(val entry: FsEntry?) {
        var entries: List<FsEntry>? = null
        var place = Place()
        /** To notice when music was added meanwhile. */
        var loadedAt = 0L
        val isOld get() = entries != null && SystemClock.elapsedRealtime() - loadedAt > MAX_AGE
    }

    private val title = activity.label(20f, bold = true)
    private val up = activity.iconButton(R.drawable.ic_back, R.string.back) { back() }
    private val random = activity.randomBadge { activity.playRandomFolder(level.entry) }
    private val breadcrumb = Breadcrumb(activity, ::backTo)
    private val content = IndexedList(activity)
    private val list get() = content.list
    private val empty get() = content.empty
    private val adapter = FileAdapter()
    private val levels = arrayListOf(Level(null))
    private val level get() = levels.last()

    /** The one the list shows right now. */
    private var shown: Level? = null

    /** Where browsing starts: in the list of roots or, if there is only one, right inside it. */
    private val first get() = if (levels[0].entries?.size == 1) 1 else 0

    override val view: View = HeaderFrame(activity, activity.column {
        val c = activity
        put(breadcrumb, FILL)
        put(c.row {
            setPadding(0, c.dp(8), 0, c.dp(8))
            minimumHeight = c.dp(64)
            put(up, 48, 48)
            put(title, 0, WRAP, 1f).setPadding(c.dp(MARGIN), 0, c.dp(8), 0)
            put(random, WRAP, 40)
            put(View(c), MARGIN, 1)
        }, FILL)
    }, content, list, setTopSpace = content::setTopSpace)

    init {
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ ->
            val entry = adapter.getItem(i)
            if (entry.isDirectory) open(entry) else showMenu(entry)
        }
        list.setOnItemLongClickListener { _, _, i, _ -> showMenu(adapter.getItem(i)); true }
    }

    override fun show() = display()

    override fun update(change: Player.Change) {
        // The first attempt may have been made before the player was reachable
        if (change == Player.Change.CONNECTION && Player.connection == Player.Connection.ON) {
            Thumbnails.retryFolders()
            if (level.entries == null) load(level)
            else {
                adapter.notifyDataSetChanged()
                loadCovers()
            }
        }
    }

    override fun reset() {
        levels.clear()
        levels += Level(null)
        display()
    }

    override fun toTop() {
        if (levels.size <= first + 1) {
            // Nothing to leave, so it goes to the top of the list
            level.place = Place()
            shown = null
            Thumbnails.retryFolders()
            for (l in levels) l.loadedAt = -MAX_AGE
        }
        while (levels.size > first + 1) levels.removeAt(levels.lastIndex)
    }

    override fun back(): Boolean {
        if (levels.size <= first + 1) return false
        levels.removeAt(levels.lastIndex)
        display()
        return true
    }

    private fun backTo(index: Int) {
        while (levels.size > first + index + 1) levels.removeAt(levels.lastIndex)
        display()
    }

    private fun open(entry: FsEntry) {
        level.place = list.place
        levels += Level(entry)
        display()
    }

    private fun display() {
        if (first == 1 && levels.size == 1) levels += Level(levels[0].entries!![0])
        // Coming from another tab
        if (shown === level && level.entries?.isNotEmpty() == true) level.place = list.place
        shown = level
        up.visibility = if (levels.size > first + 1) View.VISIBLE else View.GONE
        title.text = level.entry?.name ?: activity.getString(R.string.folders)
        breadcrumb.show(levels.drop(first).map { it.entry?.name ?: activity.getString(R.string.folders) })
        showIndex()
        showRandom()
        if (level.entries == null) load(level) else loadCovers()
        adapter.notifyDataSetChanged()
        header?.reset()
        list.restore(level.place)
        if (level.isOld) load(level)
        // The list of roots isn't shown if there is only one, but there may be more by now
        if (level !== levels[0] && levels.size == first + 1 && levels[0].isOld) load(levels[0])
    }

    private fun load(target: Level) {
        if (target.entries == null) empty.show(activity.getString(R.string.loading))
        Player.load({ if (target.entry == null) it.roots() else it.entries(target.entry.path) }, { entries ->
            val before = first
            target.loadedAt = SystemClock.elapsedRealtime()
            val isSame = target.entries == entries
            target.entries = entries
            if (isSame) {
                // Nothing new
            } else if (target === levels[0]) {
                if (target === level) empty.show(activity.getString(R.string.no_roots))
                // Keeps the place in the list if nothing changes
                if (target === level || first != before) display()
            } else if (target === level) {
                empty.show(activity.getString(R.string.empty_folder))
                showIndex()
                showRandom()
                adapter.notifyDataSetChanged()
                loadCovers()
            }
        }) { message -> if (target === level) empty.show(message) }
    }

    /** Inside an album there is nothing to choose from. */
    private fun showRandom() {
        random.visibility = if (level.entries.orEmpty().any { it.isDirectory }) View.VISIBLE else View.GONE
    }

    /** Folders and files are sorted separately, so the index is for the one there is more of. */
    private fun showIndex() {
        val (folders, files) = level.entries.orEmpty().partition { it.isDirectory }
        content.setLetters(
            if (folders.size >= files.size) alphabet(folders.map { it.name }, Settings.indexAllScripts)
            else alphabet(files.map { it.name }, Settings.indexAllScripts).map { (letter, i) -> letter to i + folders.size }
        )
    }

    private fun loadCovers() {
        val folders = level.entries.orEmpty().filter { it.isDirectory }
        val root = levels.getOrNull(1)?.entry
        // Inside an album, those of the list we came from may go on
        if (Settings.showArtwork && root != null && folders.isNotEmpty()) {
            activity.explainCovers()
            list.post { Thumbnails.loadFolders(root, folders) }
        }
    }

    private fun showMenu(entry: FsEntry) {
        activity.chooseAction(
            entry.name,
            { c, playlist, replace, play, wait -> c.addFiles(playlist, entry.path, replace, play, Settings.returnPoint, wait) },
            { next, done -> Player.enqueueFolder(entry.path, next, done) },
            *if (entry.isDirectory) emptyArray()
            else arrayOf(R.string.track_info to { activity.showDetails { it.libraryDetails(LibraryRef("file://" + entry.path, 0)) } })
        )
    }

    private inner class FileAdapter : BaseAdapter() {
        override fun getCount() = level.entries?.size ?: 0
        override fun getItem(position: Int) = level.entries!![position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? RowView ?: RowView(activity, R.drawable.ic_add, artwork = true)
            val entry = getItem(position)
            row.bind(entry.name, "", "", if (entry.isDirectory) R.drawable.ic_folder else R.drawable.ic_note)
            if (entry.isDirectory && Settings.showArtwork) Thumbnails.showFolder(row.icon, levels.getOrNull(1)?.entry ?: entry, entry)
            else Thumbnails.cancel(row.icon)
            row.icon.invalidateOutline()
            row.button?.contentDescription = activity.getString(R.string.add_to_playlist)
            row.button?.setOnClickListener { showMenu(entry) }
            return row
        }
    }

    private companion object {
        const val MAX_AGE = 15_000L
    }
}
