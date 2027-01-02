package app.rimokon.core

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Base64
import kotlin.math.abs
import kotlin.random.Random

/** Beefweb isn't set up to serve this file. */
class NotServedException(message: String) : IOException(message)

/** The pictures of a folder can't be used. */
class UnreadableException(message: String) : IOException(message)

class TooBigException : IOException("The answer is too big")

class ApiException(val status: Int, message: String) : IOException(message)

/** Blocking client for the beefweb HTTP API. Never call it on the main thread. */
class BeefwebClient(val server: Server) {

    // --- Player ---

    fun query(player: Boolean, playlists: Boolean, queue: Boolean): Update {
        val params = ArrayList<Pair<String, String>>()
        if (player) { params += "player" to "true"; params += "trcolumns" to columns(ACTIVE_COLUMNS) }
        if (playlists) params += "playlists" to "true"
        if (queue) { params += "playQueue" to "true"; params += "qcolumns" to columns(QUEUE_COLUMNS) }
        return Parse.update(getJson("api/query", params))
    }

    fun playerState(): PlayerState = Parse.player(getJson("api/player").getJSONObject("player"))

    /** Facts about the current track, or null if there is none. */
    fun currentDetails(): TrackDetails? {
        val player = getJson("api/player", listOf("columns" to columns(TrackDetails.COLUMNS))).getJSONObject("player")
        return Parse.player(player).item?.let { TrackDetails.of(it.columns) }
    }

    fun playlistDetails(playlist: String, index: Int): TrackDetails? = Parse.page(
        getJson("api/playlists/${path(playlist)}/items/$index:1", listOf("columns" to columns(TrackDetails.COLUMNS))).getJSONObject("playlistItems")
    ).tracks.firstOrNull()?.let { TrackDetails.of(it.columns) }

    /** Null if it isn't in the library, or if the server is too old to tell. */
    fun libraryDetails(ref: LibraryRef): TrackDetails? {
        if (LibraryInfo.TRACK_INFO !in features()) return null
        val answer = try {
            getJson("api/library/track-info", listOf("path" to ref.path, "subsong" to ref.subsong.toString(), "columns" to columns(TrackDetails.COLUMNS)))
        } catch (e: ApiException) {
            if (e.status == 400) return null else throw e
        }
        val a = answer.getJSONObject("trackInfo").getJSONArray("columns")
        return TrackDetails.of(List(a.length()) { a.getString(it) })
    }

    fun playPause() = post("api/player/play-pause")
    fun play() = post("api/player/play")
    fun pause() = post("api/player/pause")
    fun stop() = post("api/player/stop")
    fun next() = post("api/player/next")
    fun previous() = post("api/player/previous")
    /** Plays a track the user picked, which makes a return to the previous one pointless. */
    fun playItem(playlist: String, index: Int, known: ReturnPoint?) {
        playItem(playlist, index)
        dropReturn(known)
    }

    private fun dropReturn(known: ReturnPoint?) {
        if (known == null) return
        val queue = query(player = false, playlists = false, queue = true).queue.orEmpty()
        if (queue.size == 1 && known.matches(queue[0])) removeFromQueue(0)
    }

    fun playItem(playlist: String, index: Int) = post("api/player/play/${path(playlist)}/$index")

    fun seek(seconds: Double) = post("api/player", JSONObject().put("position", seconds))
    fun setVolume(value: Double) = post("api/player", JSONObject().put("volume", value))
    fun setMuted(muted: Boolean) = post("api/player", JSONObject().put("isMuted", muted))
    fun volumeUp() = post("api/player/volume/up")
    fun volumeDown() = post("api/player/volume/down")

    /**
     * Brings a stepped volume to [target] with single steps, each confirmed before the next, so that a slow
     * device never ends up louder than asked. [target] may change on the way; null stops.
     */
    fun stepVolume(target: () -> Double?) {
        var volume = playerState().volume
        var step = 0.0
        repeat(MAX_STEPS) {
            val before = volume.value
            val distance = (target() ?: return) - before
            if (!volume.isStepped || abs(distance) <= step / 2) return
            if (distance > 0) volumeUp() else volumeDown()
            val deadline = System.nanoTime() + STEP_TIMEOUT
            while (true) {
                volume = playerState().volume
                if (volume.value != before) break
                if (System.nanoTime() > deadline) return
                Thread.sleep(30)
            }
            step = abs(volume.value - before)
        }
    }

    fun setOption(option: PlayerOption, value: Int) {
        if (option.id == Parse.LEGACY_MODE) return post("api/player", JSONObject().put("playbackMode", value))
        val o = JSONObject().put("id", option.id)
        if (option.enumNames == null) o.put("value", value != 0) else o.put("value", value)
        post("api/player", JSONObject().put("options", JSONArray().put(o)))
    }

    /** Cover of the current track, or null if there is none. */
    fun currentArtwork(): ByteArray? = image("api/artwork/current")

    /**
     * Cover of a track in a playlist, or null if there is none. [size] is how many pixels are enough for the shorter side;
     * only Rimokon Server makes use of it.
     */
    fun artwork(playlist: String, index: Int, size: Int = 0): ByteArray? = image("api/artwork/${path(playlist)}/$index?size=$size")

    private fun image(path: String): ByteArray? = try {
        val c = open(path)
        try {
            checkStatus(c)
            readAll(c.inputStream, MAX_ARTWORK, c.contentLength)
        } finally {
            c.disconnect()
        }
    } catch (e: ApiException) {
        if (e.status == 404) null else throw e
    }

    // --- Playlists ---

    fun tracks(playlist: String, offset: Int, count: Int): TrackPage = Parse.page(
        getJson("api/playlists/${path(playlist)}/items/$offset:$count", listOf("columns" to columns(TRACK_COLUMNS)))
            .getJSONObject("playlistItems")
    )

    /** Smaller chunks with a [pause] in milliseconds between them leave the player time for other things. */
    fun allTracks(playlist: String, chunk: Int = 2000, pause: Long = 0): List<Track> {
        val tracks = ArrayList<Track>()
        do {
            val page = tracks(playlist, tracks.size, chunk)
            tracks += page.tracks
            val more = page.tracks.isNotEmpty() && tracks.size < page.totalCount
            if (more && pause > 0) Thread.sleep(pause)
        } while (more)
        return tracks
    }

    /** Filters [tracks], which are all of this playlist. Rimokon Server finds them by any tag, or by a query of foobar2000. */
    fun searchPlaylist(playlist: String, tracks: List<Track>, text: String): List<Track> {
        val words = Search.fold(text).split(' ').filter { it.isNotEmpty() }
        val found = HashSet<Int>()
        if (LibraryInfo.PLAYLIST_SEARCH in features()) {
            val a = getJson("api/playlists/${path(playlist)}/search", listOf("search" to Search.query(text)))
                .getJSONObject("playlistSearch").getJSONArray("indexes")
            for (i in 0 until a.length()) found += a.getInt(i)
        }
        return tracks.filter { it.index in found || it.matches(words) }
    }

    fun addPlaylist(title: String): Playlist =
        Parse.playlist(JSONObject(request("api/playlists/add", emptyList(), JSONObject().put("title", title), true)))

    fun renamePlaylist(id: String, title: String) = post("api/playlists/${path(id)}", JSONObject().put("title", title))
    fun removePlaylist(id: String) = post("api/playlists/remove/${path(id)}")
    fun clearPlaylist(id: String) = post("api/playlists/${path(id)}/clear")
    fun sortPlaylist(id: String, by: String) = post("api/playlists/${path(id)}/items/sort", JSONObject().put("by", by))
    fun shufflePlaylist(id: String) = post("api/playlists/${path(id)}/items/sort", JSONObject().put("random", true))
    fun removeTrack(playlist: String, index: Int) =
        post("api/playlists/${path(playlist)}/items/remove", JSONObject().put("items", JSONArray().put(index)))

    /** If it is going to [play], that ends the return to [known] as well. */
    fun addFiles(playlist: String, path: String, replace: Boolean, play: Boolean, known: ReturnPoint? = null, wait: Boolean = false) {
        if (play) dropReturn(known)
        post(
            "api/playlists/${path(playlist)}/items/add",
            // Adding a big folder takes a while: let the player finish in the background, unless we have to [wait] for it
            JSONObject().put("items", JSONArray().put(path)).put("replace", replace).put("play", play).put("async", !wait),
            if (wait) WORK_TIMEOUT else READ_TIMEOUT
        )
    }

    /**
     * Moves a track inside of a playlist. Returns where [known] is afterwards.
     * Players do this by removing it and adding it again, and then they have forgotten that it is playing or queued.
     * So if it is, the tracks in between are moved to its other side instead, which comes to the same.
     */
    fun moveTrack(playlist: String, from: Int, to: Int, known: ReturnPoint? = null): ReturnPoint? {
        if (from == to) return known
        val now = query(player = true, playlists = false, queue = true)
        val isBusy = now.player?.item?.let { it.playlistId == playlist && it.index == from } == true ||
            now.queue.orEmpty().any { it.playlistId == playlist && it.itemIndex == from }
        val items = when {
            !isBusy -> listOf(from)
            from < to -> (from + 1..to).toList()
            else -> (to until from).toList()
        }
        // Counted before anything is removed
        val target = if (isBusy) (if (from < to) from else from + 1) else if (from < to) to + 1 else to
        post("api/playlists/${path(playlist)}/items/move", JSONObject().put("items", JSONArray(items)).put("targetIndex", target))
        return known?.let { if (it.playlistId == playlist) it.copy(index = movedIndex(it.index, from, to)) else it }
    }

    // --- Queue, files, outputs ---

    fun enqueue(playlist: String, index: Int) =
        post("api/playqueue/add", JSONObject().put("plref", playlist).put("itemIndex", index))
    /**
     * Plays a track of the queue and takes it out, together with the ones before it unless [keepAhead].
     * Starting a track may empty the queue or leave it alone, depending on the player. So this looks at the
     * outcome and corrects it, instead of relying on either. [expected] is what the user saw at [position].
     */
    fun playFromQueue(position: Int, expected: QueueItem, keepAhead: Boolean) {
        val before = queue()
        val item = before.getOrNull(position)
        if (item == null || !item.isSame(expected)) throw IOException("The queue has just changed. Please try again.")
        if (item.playlistId.isEmpty() || item.itemIndex < 0) throw IOException("This track is no longer in a playlist")
        val wanted = if (keepAhead) before.filterIndexed { i, _ -> i != position } else before.drop(position + 1)
        playItem(item.playlistId, item.itemIndex)
        repeat(4) {
            Thread.sleep(250)
            if (!correctQueue(wanted)) return
        }
    }

    /**
     * Moves a track inside of the queue, where players can only add to the end. So everything from the first change on
     * is added again. [expected] is what the user saw.
     */
    fun moveInQueue(from: Int, to: Int, expected: List<QueueItem>) {
        val before = queue()
        if (before.size < expected.size || expected.indices.any { !before[it].isSame(expected[it]) })
            throw IOException("The queue has just changed. Please try again.")
        val wanted = before.toMutableList().apply { add(to, removeAt(from)) }
        replaceQueue(before, wanted, minOf(from, to))
    }

    /** Both have to be the same before position [first]. */
    private fun replaceQueue(before: List<QueueItem>, wanted: List<QueueItem>, first: Int) {
        val changed = wanted.drop(first)
        checkQueue(changed)
        for (i in before.lastIndex downTo first) removeFromQueue(i)
        for (item in changed) enqueue(item.playlistId, item.itemIndex)
    }

    private fun checkQueue(items: List<QueueItem>) {
        if (items.any { it.playlistId.isEmpty() || it.itemIndex < 0 }) throw IOException("The queue contains a track which is no longer in a playlist")
    }

    /** Puts tracks in front of the others in the queue. */
    fun enqueueNext(tracks: List<QueueItem>) = synchronized(queueLock) {
        val before = queue()
        replaceQueue(before, tracks + before, 0)
    }

    fun enqueueNext(playlist: String, index: Int) = enqueueNext(listOf(QueueItem(playlist, index, emptyList())))

    /** Longer operations on the queue must not get mixed up. */
    private val queueLock = Any()

    /**
     * Queues tracks which aren't in any playlist yet, which the player needs. So [add] puts them into the one called
     * [helper]; it gets its id, and whether to replace what is in there, as that isn't needed anymore.
     * For [next] and [decided] see [enqueueAndReturn]; without [goBack] the playlist isn't returned to.
     */
    fun enqueueNew(
        helper: String, next: Boolean, goBack: Boolean, known: ReturnPoint?, decided: (ReturnPoint?) -> Unit,
        add: (BeefwebClient, String, Boolean) -> Unit
    ): Int = synchronized(queueLock) {
        val now = query(player = true, playlists = true, queue = true)
        val playlist = now.playlists.orEmpty().find { it.title == helper } ?: playlistNamed(helper)
        val isBusy = now.player?.item?.playlistId == playlist.id || now.queue.orEmpty().any { it.playlistId == playlist.id }
        val before = if (isBusy) playlist.itemCount else 0
        add(this, playlist.id, !isBusy)
        val after = query(player = false, playlists = true, queue = false).playlists.orEmpty().find { it.id == playlist.id }?.itemCount ?: 0
        val count = after - before
        if (count <= 0) throw IOException("No music found here")
        if (count > MAX_QUEUED) {
            post("api/playlists/${path(playlist.id)}/items/remove", JSONObject().put("items", JSONArray((before until after).toList())))
            throw IOException("$count tracks are too many for the queue. It takes up to $MAX_QUEUED at once.")
        }
        val tracks = (before until after).map { QueueItem(playlist.id, it, emptyList()) }
        when {
            goBack -> enqueueAndReturn(tracks, known, next, isElsewhere = true, decided = decided)
            next -> enqueueNext(tracks)
            else -> for (t in tracks) enqueue(t.playlistId, t.itemIndex)
        }
        count
    }

    /** What [insertNext] has added, and the title of the playlist it is in. */
    class Inserted(val count: Int, val playlist: String)

    /**
     * Puts music into the playlist which is playing, right after the current track. [add] appends it to the playlist with the given
     * id, and waits for that. Returns null without an effect if only the queue can make it play next: with shuffle, if there
     * are tracks in the queue, which come first, in the playlist called [helper], and if the playlist can't be changed.
     */
    fun insertNext(helper: String, add: (BeefwebClient, String) -> Unit): Inserted? = synchronized(queueLock) {
        val now = query(player = true, playlists = true, queue = true)
        val item = now.player?.item?.takeIf { it.index >= 0 } ?: return@synchronized null
        if (now.queue.orEmpty().isNotEmpty() || !now.player?.options.orEmpty().all { it.isInOrder }) return@synchronized null
        val playlist = now.playlists.orEmpty().find { it.id == item.playlistId && it.title != helper } ?: return@synchronized null
        add(this, playlist.id)
        val after = query(player = true, playlists = true, queue = false)
        val before = playlist.itemCount
        // The player doesn't say so if a playlist is locked, such as an autoplaylist
        val count = (after.playlists.orEmpty().find { it.id == playlist.id }?.itemCount ?: 0) - before
        if (count <= 0) return@synchronized null
        // It may be at another track by now
        val target = after.player?.item?.takeIf { it.playlistId == playlist.id && it.index >= 0 }?.let { it.index + 1 } ?: before
        if (target < before) post(
            "api/playlists/${path(playlist.id)}/items/move",
            JSONObject().put("items", JSONArray((before until before + count).toList())).put("targetIndex", target)
        )
        Inserted(count, playlist.title)
    }

    /** Appends music to a playlist with [add], which has to wait for it. Returns the number of tracks. */
    fun addCounted(playlist: String, add: (BeefwebClient, String) -> Unit): Int {
        fun count() = query(player = false, playlists = true, queue = false).playlists.orEmpty().find { it.id == playlist }?.itemCount ?: 0
        val before = count()
        add(this, playlist)
        val added = count() - before
        if (added <= 0) throw IOException("Nothing was added. Maybe this playlist can’t be changed, or there is no music in here.")
        return added
    }

    fun enqueueFolder(path: String, helper: String, next: Boolean, goBack: Boolean, known: ReturnPoint?, decided: (ReturnPoint?) -> Unit) =
        enqueueNew(helper, next, goBack, known, decided) { c, id, replace -> c.addFiles(id, path, replace, play = false, wait = true) }

    fun enqueueFromLibrary(filter: LibraryFilter, helper: String, next: Boolean, goBack: Boolean, known: ReturnPoint?, decided: (ReturnPoint?) -> Unit): Int {
        val count = if (filter.ref == null) libraryTracks(filter, 0, 1).totalCount else 1
        if (count > MAX_QUEUED) throw IOException("$count tracks are too many for the queue. It takes up to $MAX_QUEUED at once.")
        return enqueueNew(helper, next, goBack, known, decided) { c, id, replace -> c.addFromLibrary(id, filter, replace, play = false) }
    }

    /** Whether the next track belongs to another album, or there is none. False if that can't be known. */
    fun isEndOfAlbum(): Boolean {
        val now = query(player = true, playlists = false, queue = true)
        val item = now.player?.item ?: return false
        val next = now.queue.orEmpty().firstOrNull()?.let { it.playlistId to it.itemIndex }
            ?: if (item.index >= 0 && now.player.options.all { it.isInOrder }) item.playlistId to item.index + 1 else return false
        if (next.first.isEmpty() || next.second < 0) return false
        val track = tracks(next.first, next.second, 1).tracks.firstOrNull() ?: return true
        return track.album != item.album
    }

    private fun queue() = query(player = false, playlists = false, queue = true).queue.orEmpty()

    /** Returns false if there was nothing to do. */
    private fun correctQueue(wanted: List<QueueItem>): Boolean {
        val now = queue()
        var found = 0
        val extra = now.indices.filter { i ->
            val keep = found < wanted.size && now[i].isSame(wanted[found])
            if (keep) found++
            !keep
        }
        if (found == wanted.size) {
            extra.asReversed().forEach(::removeFromQueue)
            return extra.isNotEmpty()
        }
        clearQueue()
        for (item in wanted) if (item.playlistId.isNotEmpty() && item.itemIndex >= 0) enqueue(item.playlistId, item.itemIndex)
        return true
    }

    /**
     * Adds a track to the queue, and makes the playlist go on afterwards where the queue interrupted it.
     * Players carry on from the last queued track instead, so the track to return to becomes the last one of
     * the queue. [known] is the result of the previous call; the new one is null if there is nowhere to return.
     * [decided] gets it before the queue changes. With [next] the track goes in front of the others.
     */
    fun enqueueAndReturn(playlist: String, index: Int, known: ReturnPoint?, next: Boolean = false, decided: (ReturnPoint?) -> Unit = {}) =
        enqueueAndReturn(listOf(QueueItem(playlist, index, emptyList())), known, next, false, decided)

    /** [isElsewhere] is for tracks of a playlist which should never go on by itself, not even with shuffle. */
    private fun enqueueAndReturn(
        tracks: List<QueueItem>, known: ReturnPoint?, next: Boolean, isElsewhere: Boolean, decided: (ReturnPoint?) -> Unit
    ): ReturnPoint? = synchronized(queueLock) {
        val now = query(player = true, playlists = true, queue = true)
        val queue = now.queue.orEmpty()
        val old = known?.takeIf { it.matches(queue.lastOrNull()) }
        val waiting = if (old == null) queue else queue.dropLast(1)
        val isFirst = next && waiting.isNotEmpty()
        val real = if (isFirst) tracks + waiting else waiting + tracks
        if (isFirst) checkQueue(real)
        val point = returnPoint(now, old, real, isElsewhere)
        decided(point)
        if (isFirst) {
            replaceQueue(queue, real + listOfNotNull(point?.let { QueueItem(it.playlistId, it.index, emptyList()) }), 0)
            return@synchronized point
        }
        if (old != null) removeFromQueue(queue.lastIndex)
        for (t in tracks) enqueue(t.playlistId, t.itemIndex)
        if (point != null) enqueue(point.playlistId, point.index)
        point
    }

    private fun returnPoint(now: Update, old: ReturnPoint?, queue: List<QueueItem>, isElsewhere: Boolean): ReturnPoint? {
        val options = now.player?.options.orEmpty()
        val item = now.player?.item
        // With shuffle there is no particular track to go back to, but it has to be the right playlist
        if (old == null && !options.all { it.isInOrder }) {
            val size = now.playlists?.find { it.id == item?.playlistId }?.itemCount ?: 0
            if (!isElsewhere || item == null || item.index < 0 || size == 0 || queue.any { it.playlistId == item.playlistId }) return null
            return ReturnPoint(item.playlistId, if (options.any { it.repeatsTrack }) item.index else Random.nextInt(size))
        }
        val start = old ?: item?.takeIf { it.index >= 0 }?.let { ReturnPoint(it.playlistId, it.index + 1) } ?: return null
        val count = now.playlists?.find { it.id == start.playlistId }?.itemCount ?: return null
        var next = start.index
        // What was queued on purpose doesn't need to be played twice
        while (queue.any { it.playlistId == start.playlistId && it.itemIndex == next }) next++
        if (next >= count) {
            if (count == 0 || options.none { it.repeatsPlaylist }) return null
            next = 0
        }
        // The player gets there by itself
        if (queue.last().let { it.playlistId == start.playlistId && it.itemIndex == next - 1 }) return null
        return ReturnPoint(start.playlistId, next)
    }

    /** Empties the queue, but still returns to the playlist if a queued track is playing right now. */
    fun clearQueueAndReturn(known: ReturnPoint?) {
        val now = query(player = true, playlists = false, queue = true)
        val item = now.player?.item
        clearQueue()
        if (known != null && known.matches(now.queue?.lastOrNull()) && item != null &&
            !(item.playlistId == known.playlistId && item.index == known.index - 1)
        ) enqueue(known.playlistId, known.index)
    }

    fun removeFromQueue(queueIndex: Int) = post("api/playqueue/remove", JSONObject().put("queueIndex", queueIndex))
    fun clearQueue() = post("api/playqueue/clear")

    fun roots(): List<FsEntry> = Parse.entries(getJson("api/browser/roots").optJSONArray("roots"))
    fun entries(path: String): List<FsEntry> =
        Parse.entries(getJson("api/browser/entries", listOf("path" to path)).optJSONArray("entries"))

    /** Like [playRandomAlbum], for a folder with music somewhere inside of [start], or of all roots. */
    fun playRandomFolder(start: FsEntry?, playlist: String, known: ReturnPoint?): FsEntry {
        val album = randomAlbumFolder(start) ?: throw IOException("No music found here")
        addFiles(playlistNamed(playlist).id, album.path, replace = false, play = true, known = known)
        return album
    }

    /** Goes down a random way until there are only songs, or the discs of an album. */
    private fun randomAlbumFolder(start: FsEntry?): FsEntry? {
        var visited = 0
        fun search(folder: FsEntry?): FsEntry? {
            if (++visited > 40) return null
            val entries = if (folder == null) roots() else entries(folder.path)
            val folders = entries.filter { it.isDirectory && it.name.firstOrNull() !in listOf('@', '#', '$') && it.name.lowercase() !in EXTRAS }
            val hasSongs = entries.any { !it.isDirectory && it.name.substringAfterLast('.', "").lowercase() in SONGS }
            if (folder != null && if (folders.isEmpty()) hasSongs else folders.all { DISC.matches(it.name) }) return folder
            // An artist may have loose songs besides the albums
            val choices = if (hasSongs && folder != null) folders + folder else folders
            for (next in choices.shuffled()) (if (next === folder) folder else search(next))?.let { return it }
            return null
        }
        return search(start)
    }

    /**
     * The picture which represents a folder, or null if there is none: a file inside it, or the one in the tags of
     * its songs, or else the same in its subfolders and theirs, as in genre/artist/album. Tries another one if [decode] can't use the first.
     * Rimokon Server does all this itself, for a picture of [size] pixels. The official one can list all files, but only serves those in folders which its configuration maps to a URL; see
     * [FolderSetup].
     */
    fun <T : Any> folderArtwork(root: String, folder: String, size: Int = 0, decode: (ByteArray) -> T?): T? {
        if (LibraryInfo.FOLDER_ARTWORK in features()) {
            val bytes = image(folderArtworkPath(folder, size)) ?: return null
            return decode(bytes) ?: throw UnreadableException("$folder: not a usable picture")
        }
        val search = FolderSearch(root, decode)
        search.run(folder, FOLDER_DEPTH)?.let { return it }
        if (search.problem.isEmpty()) return null
        throw if (search.temporary) IOException(search.problem)
        else if (search.served) UnreadableException(search.problem)
        else NotServedException(search.problem)
    }

    private fun folderArtworkPath(folder: String, size: Int) = "api/browser/artwork?path=${encode(folder)}&size=$size"

    private inner class FolderSearch<T : Any>(val root: String, val decode: (ByteArray) -> T?) {
        var problem = ""
        var served = false
        var temporary = false
        private var visited = 0

        fun run(folder: String, depth: Int): T? {
            // Somewhere there has to be an end
            if (++visited > MAX_VISITED) return null
            val answer = getJson("api/browser/entries", listOf("path" to folder))
            val separator = answer.optString("pathSeparator", "/")
            val entries = answer.optJSONArray("entries")
            if (entries == null || entries.length() == 0) {
                // Beefweb doesn't report errors here. A drive which is waking up looks like an empty folder.
                if (visited == 1) throw IOException("$folder: the list of files is empty")
                return null
            }
            val pictures = Parse.folderPictures(entries)
            val songs = Parse.songs(entries)
            // The tags may hold a smaller version, and their first bytes tell its size
            val size = pictures.firstOrNull()?.size ?: 0
            if (size >= Parse.BIG_PICTURE && songs.isNotEmpty())
                attempt(songs[0], separator) { embedded(it, (size / 3).toInt().coerceAtMost(MAX_ARTWORK)) }?.let { return it }
            for (picture in pictures.take(3)) attempt(picture, separator, ::image)?.let { return it }
            for (song in songs.take(if (visited == 1) 2 else 1)) attempt(song, separator) { embedded(it, MAX_ARTWORK) }?.let { return it }
            if (depth > 0) for (sub in Parse.subfolders(entries).take(3)) run(sub, depth - 1)?.let { return it }
            return null
        }

        private fun attempt(file: Parse.Picture, separator: String, load: (String) -> ByteArray?): T? {
            val url = FolderSetup.url(root, file.path, separator) ?: throw NotServedException(file.path)
            try {
                val bytes = load(url)
                if (bytes == null) { problem = "${file.path}: not found"; return null }
                served = true
                // A song without a picture
                if (bytes.isEmpty()) return null
                decode(bytes)?.let { return it }
                problem = "${file.path}: not a usable picture"
            } catch (e: TooBigException) {
                served = true
                problem = "${file.path}: too big"
            } catch (e: ApiException) {
                temporary = true
                problem = "${file.path}: ${e.message} (${e.status})"
            }
            return null
        }
    }

    /** The picture in the tags of a song. Empty if it has none, or only one bigger than [limit]; null if there is no such file. */
    private fun embedded(path: String, limit: Int): ByteArray? {
        val c = open(path)
        // Compressing the song would be a waste of time
        c.setRequestProperty("Accept-Encoding", "identity")
        try {
            checkStatus(c)
            return EmbeddedPicture.find(c.inputStream.buffered(32 * 1024), limit) ?: ByteArray(0)
        } catch (e: ApiException) {
            if (e.status == 404) return null else throw e
        } finally {
            // Ends the download, usually long before the music begins
            c.disconnect()
        }
    }

    fun outputs(): Outputs = Parse.outputs(getJson("api/outputs").getJSONObject("outputs"))
    fun setOutput(device: OutputDevice) =
        post("api/outputs/active", JSONObject().put("typeId", device.typeId).put("deviceId", device.id))

    // --- Media library (only in Rimokon Server) ---

    fun libraryInfo(): LibraryInfo = ParseLibrary.info(getJson("api/library")).also { features = it.features }

    @Volatile private var features: Set<String>? = null

    /** What the player can do besides the official API. Asked again for every connection, as it may have been updated. */
    fun features(): Set<String> = features ?: try {
        libraryInfo().features
    } catch (e: ApiException) {
        if (e.status != 404) throw e
        emptySet<String>().also { features = it }
    }

    fun recentAlbums(count: Int): RecentAlbums =
        ParseLibrary.recent(getJson("api/library/albums", listOf("sort" to "added") + page(0, count)))

    fun libraryGroups(kind: LibraryKind, filter: LibraryFilter, offset: Int, count: Int): LibraryPage<LibraryGroup> =
        ParseLibrary.groups(getJson("api/library/${kind.path}", filter.parameters() + page(offset, count)))

    fun libraryTracks(filter: LibraryFilter, offset: Int, count: Int): LibraryPage<LibraryTrack> =
        ParseLibrary.tracks(getJson("api/library/tracks", filter.parameters() + page(offset, count)))

    private fun page(offset: Int, count: Int) = listOf("offset" to offset.toString(), "count" to count.toString())

    fun libraryArtwork(ref: LibraryRef, size: Int = 0): ByteArray? =
        image("api/library/artwork?path=${encode(ref.path)}&subsong=${ref.subsong}&size=$size")

    /** The album artist, who is needed to find the album of a track which several artists contributed to. */
    fun albumArtist(playlist: String, index: Int): String = Parse.page(
        getJson("api/playlists/${path(playlist)}/items/$index:1", listOf("columns" to columns(listOf("%album artist%")))).getJSONObject("playlistItems")
    ).tracks.firstOrNull()?.title.orEmpty()

    private val creating = Any()

    /** The playlist with this title, which is created if there is none. */
    fun playlistNamed(title: String): Playlist = synchronized(creating) {
        query(player = false, playlists = true, queue = false).playlists.orEmpty().find { it.title == title } ?: addPlaylist(title)
    }

    /** Adds any album matching [filter] to the playlist called [playlist], which is created if necessary, and plays it. */
    fun playRandomAlbum(filter: LibraryFilter, playlist: String, known: ReturnPoint?): LibraryGroup {
        val total = libraryGroups(LibraryKind.ALBUMS, filter, 0, 1).totalCount
        val album = (if (total > 0) libraryGroups(LibraryKind.ALBUMS, filter, Random.nextInt(total), 1).items.firstOrNull() else null)
            ?: throw IOException("There are no albums")
        addFromLibrary(playlistNamed(playlist).id, LibraryFilter(artist = album.artist, album = album.name), replace = false, play = true, known = known)
        return album
    }

    fun addFromLibrary(playlist: String, filter: LibraryFilter, replace: Boolean, play: Boolean, known: ReturnPoint? = null) {
        if (play) dropReturn(known)
        val body = JSONObject().put("plref", playlist).put("replace", replace).put("play", play)
        for ((name, value) in filter.parameters()) if (name == "subsong") body.put(name, value.toInt()) else body.put(name, value)
        post("api/library/add", body, WORK_TIMEOUT)
    }

    // --- Live events ---

    /**
     * Opens the event stream and blocks, calling [onEvent] with the names of the things which changed.
     * The first event names everything. [onOpen] receives a handle that ends the stream when closed.
     */
    fun listen(onOpen: (AutoCloseable) -> Unit, onEvent: (Set<String>) -> Unit) {
        features = null
        val c = open(
            "api/query/events",
            listOf("player", "playlists", "playlistItems", "playQueue").map { it to "true" }
        )
        c.readTimeout = EVENT_TIMEOUT
        c.setRequestProperty("Accept", "text/event-stream")
        c.setRequestProperty("Accept-Encoding", "identity")
        onOpen(AutoCloseable { c.disconnect() })
        try {
            checkStatus(c)
            val reader = c.inputStream.bufferedReader()
            val data = StringBuilder()
            while (true) {
                val line = reader.readLine() ?: throw IOException("The player closed the connection")
                if (line.startsWith("data:")) {
                    data.append(line, 5, line.length)
                } else if (line.isEmpty() && data.isNotEmpty()) {
                    val o = json(data.toString())
                    data.setLength(0)
                    val names = o.keys().asSequence().filter { o.optBoolean(it) }.toSet()
                    if (names.isNotEmpty()) onEvent(names)
                }
            }
        } finally {
            c.disconnect()
        }
    }

    // --- Plumbing ---

    private fun getJson(path: String, params: List<Pair<String, String>> = emptyList()) =
        json(request(path, params, null, false))

    private fun post(path: String, body: JSONObject? = null, timeout: Int = READ_TIMEOUT) { request(path, emptyList(), body, true, timeout) }

    private fun json(text: String) = try {
        JSONObject(text)
    } catch (e: JSONException) {
        throw IOException("This address answers, but it isn't Rimokon Server or Beefweb", e)
    }

    private fun request(path: String, params: List<Pair<String, String>>, body: JSONObject?, post: Boolean, timeout: Int = READ_TIMEOUT): String {
        val c = open(path, params)
        c.readTimeout = timeout
        try {
            if (post) {
                val bytes = body?.toString()?.toByteArray() ?: ByteArray(0)
                c.requestMethod = "POST"
                c.doOutput = true
                // A fixed length also stops HttpURLConnection from silently sending "next track" twice
                c.setFixedLengthStreamingMode(bytes.size)
                if (body != null) c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(bytes) }
            }
            checkStatus(c)
            return String(readAll(c.inputStream, MAX_JSON), Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    private fun open(path: String, params: List<Pair<String, String>> = emptyList()): HttpURLConnection {
        val query = params.joinToString("&") { "${it.first}=${encode(it.second)}" }
        val url = URL(server.url + path + if (query.isEmpty()) "" else "?$query")
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = CONNECT_TIMEOUT
        c.readTimeout = READ_TIMEOUT
        c.useCaches = false
        // Redirects could carry the password to another host
        c.instanceFollowRedirects = false
        if (server.user.isNotEmpty() || server.password.isNotEmpty()) {
            val token = Base64.getEncoder().encodeToString("${server.user}:${server.password}".toByteArray())
            c.setRequestProperty("Authorization", "Basic $token")
        }
        return c
    }

    private fun checkStatus(c: HttpURLConnection) {
        val status = c.responseCode
        if (status in 200..299) return
        if (status in 300..399) {
            throw ApiException(status, "This address redirects to ${c.getHeaderField("Location")}. Use that one instead.")
        }
        val message = try {
            c.errorStream?.let { JSONObject(String(readAll(it, MAX_ERROR), Charsets.UTF_8)) }
                ?.optJSONObject("error")?.optString("message")
        } catch (e: Exception) {
            null
        }
        throw ApiException(status, if (message.isNullOrEmpty()) "The player answered with error $status" else message)
    }

    private fun readAll(input: InputStream, limit: Int, expected: Int = -1): ByteArray = input.use {
        if (expected > limit) throw TooBigException()
        val out = ByteArrayOutputStream(maxOf(expected, 1024))
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = it.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > limit) throw TooBigException()
        }
        out.toByteArray()
    }

    companion object {
        private const val CONNECT_TIMEOUT = 5_000
        private const val READ_TIMEOUT = 20_000
        /** For big folders on a slow drive. */
        private const val WORK_TIMEOUT = 15 * 60_000
        /** The server pings every 15 seconds. */
        private const val EVENT_TIMEOUT = 40_000
        private const val STEP_TIMEOUT = 1_500_000_000L
        private const val MAX_STEPS = 300
        /** Each one takes a request of its own. */
        private const val MAX_QUEUED = 200
        private const val FOLDER_DEPTH = 2
        private const val MAX_VISITED = 13
        private val DISC = Regex("(cd|dvd|disc|disk|disque|vinyl|lp)[ _.-]*(\\d+|[a-d])\\b.*", RegexOption.IGNORE_CASE)
        private val EXTRAS = setOf("artwork", "artworks", "cover", "covers", "scan", "scans", "images", "booklet")
        private val SONGS = setOf(
            "mp3", "flac", "m4a", "m4b", "mp4", "aac", "ogg", "oga", "opus", "wma", "ape", "wv", "mpc", "tak", "tta",
            "aiff", "aif", "wav", "dsf", "dff"
        )
        private const val MAX_JSON = 64 * 1024 * 1024
        private const val MAX_ARTWORK = 32 * 1024 * 1024
        private const val MAX_ERROR = 64 * 1024

        private val ACTIVE_COLUMNS = listOf(
            "%title%", "%artist%", "%album%", "%date%", "%codec%", "%bitrate%", "%samplerate%", "%__bitspersample%"
        )
        private val QUEUE_COLUMNS = listOf("%title%", "%artist%")
        private val TRACK_COLUMNS = listOf("%title%", "%artist%", "%album%", "%length%")

        /** Where the track at [index] is after another one was moved. */
        internal fun movedIndex(index: Int, from: Int, to: Int) = when {
            index == from -> to
            index in from + 1..to -> index - 1
            index in to until from -> index + 1
            else -> index
        }

        internal fun columns(list: List<String>) =
            list.joinToString(",") { it.replace("\\", "\\\\").replace(",", "\\,") }

        private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        private fun path(s: String) = encode(s)
    }
}
