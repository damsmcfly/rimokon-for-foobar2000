package app.rimokon.core

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Playback { STOPPED, PLAYING, PAUSED }

/** Player volume. Percentages use the same dB curve as beefweb's own web UI. */
data class Volume(
    val type: String,
    val min: Double,
    val max: Double,
    val value: Double,
    val isMuted: Boolean
) {
    /** The device behind the output (UPnP for example) has its own volume, which only goes up and down in steps. */
    val isStepped get() = type == "upDown"

    /** Same, and it doesn't tell its range either, so there is no level to show. */
    val isStepOnly get() = isStepped && max <= min

    val percent: Int
        get() = when {
            isStepOnly -> 0
            type == "db" -> if (value <= min) 0 else (100 * 2.0.pow(value / 10)).roundToInt().coerceIn(0, 100)
            max <= min -> 0
            else -> (100 * (value - min) / (max - min)).roundToInt().coerceIn(0, 100)
        }

    fun valueForPercent(percent: Int): Double {
        val p = percent.coerceIn(0, 100)
        return when {
            // These devices count in whole numbers
            isStepped -> (min + (max - min) * p / 100.0).roundToInt().toDouble()
            type != "db" -> min + (max - min) * p / 100.0
            p == 0 -> min
            else -> (10 * ln(p / 100.0) / ln(2.0)).coerceIn(min, max)
        }
    }
}

data class ActiveItem(
    val playlistId: String,
    val playlistIndex: Int,
    val index: Int,
    val position: Double,
    val duration: Double,
    val columns: List<String>
) {
    val title get() = columns.column(0)
    val artist get() = columns.column(1)
    val album get() = columns.column(2)
    val year get() = yearOf(columns.column(3))

    /** The codec, and then what says most about the quality. Anything unknown is left out. */
    val format: List<String>
        get() {
            val bits = bitsOf(columns.column(7))
            val rate = sampleRateOf(columns.column(6))
            // Only without loss there is a number of bits
            return listOfNotNull(columns.column(4).ifEmpty { null }) +
                if (bits != null) listOfNotNull(rate, bits) else listOfNotNull(bitrateOf(columns.column(5)), rate)
        }

    /** Identifies the track, but not the position inside it. The bitrate may change while it plays. */
    val key get() = "$playlistId/$index/${columns.take(4).joinToString("\u0000")}"
}

/** Something like shuffle, repeat or "stop after current". [enumNames] is null for on/off options. */
data class PlayerOption(val id: String, val name: String, val enumNames: List<String>?, val value: Int) {
    /** False if this makes the player choose tracks in another order than that of the playlist. */
    val isInOrder get() = when (id) {
        "playbackOrder", Parse.LEGACY_MODE -> value <= 1
        // DeaDBeeF
        "playbackMode" -> value <= 2
        "shuffle" -> value == 0
        else -> true
    }

    val repeatsPlaylist get() = when (id) {
        "playbackOrder", Parse.LEGACY_MODE -> value == 1
        "playbackMode", "repeat" -> value == 2
        else -> false
    }

    val repeatsTrack get() = when (id) {
        "playbackOrder", Parse.LEGACY_MODE -> value == 2
        // DeaDBeeF
        "playbackMode", "repeat" -> value == 1
        else -> false
    }

    val valueName get() = if (enumNames == null) (if (value != 0) "On" else "Off") else enumNames.getOrElse(value) { "" }
}

/** What the options come down to, for showing it as one icon. */
enum class PlayMode {
    IN_ORDER, REPEAT_ALL, REPEAT_TRACK, SHUFFLE;

    companion object {
        fun of(options: List<PlayerOption>) = when {
            options.any { it.repeatsTrack } -> REPEAT_TRACK
            options.any { !it.isInOrder } -> SHUFFLE
            options.any { it.repeatsPlaylist } -> REPEAT_ALL
            else -> IN_ORDER
        }
    }
}

/** What the info panel shows. Anything unknown is empty. */
data class TrackDetails(
    val title: String,
    val artist: String,
    /** Only if it differs from the artist */
    val albumArtist: String,
    val album: String,
    val track: String,
    val disc: String,
    val year: String,
    val genre: String,
    val publisher: String,
    val specs: String,
    /** Where it is on the computer */
    val file: String = ""
) {
    companion object {
        internal val COLUMNS = listOf(
            "%title%", "%artist%", "%album artist%", "%album%", "%tracknumber%", "%totaltracks%", "%discnumber%",
            "%totaldiscs%", "%date%", "%genre%", "%codec%", "%bitrate%", "%samplerate%", "%__bitspersample%",
            // The same thing, depending on the file format and the tagger
            "%publisher%", "%label%", "%organization%", "%path%"
        )

        internal fun of(c: List<String>): TrackDetails {
            fun number(value: String, total: String) = if (value.isEmpty() || total.isEmpty()) value else "$value / $total"
            val specs = listOfNotNull(
                c.column(10),
                bitrateOf(c.column(11)),
                sampleRateOf(c.column(12)),
                bitsOf(c.column(13))
            )
            return TrackDetails(
                c.column(0), c.column(1), c.column(2).takeIf { it != c.column(1) }.orEmpty(), c.column(3),
                number(c.column(4), c.column(5)), number(c.column(6), c.column(7)), yearOf(c.column(8)), c.column(9),
                (14..16).map { c.column(it) }.firstOrNull { it.isNotEmpty() }.orEmpty(),
                specs.filter { it.isNotEmpty() }.joinToString(" · "), c.column(17)
            )
        }
    }
}

data class PlayerState(
    val playerTitle: String,
    val playback: Playback,
    val volume: Volume,
    val item: ActiveItem?,
    val options: List<PlayerOption>
)

data class Playlist(
    val id: String,
    val index: Int,
    val title: String,
    val isCurrent: Boolean,
    val itemCount: Int,
    val totalTime: Double
)

data class Track(val index: Int, val columns: List<String>) {
    val title get() = columns.column(0)
    val artist get() = columns.column(1)
    val album get() = columns.column(2)
    val length get() = columns.column(3)

    private val folded by lazy(LazyThreadSafetyMode.NONE) { columns.map(Search::fold) }

    /** [words] have to be folded, see [Search.fold]. */
    fun matches(words: List<String>) = words.all { w -> folded.any { w in it } }
}

data class TrackPage(val offset: Int, val totalCount: Int, val tracks: List<Track>)

data class QueueItem(val playlistId: String, val itemIndex: Int, val columns: List<String>) {
    fun isSame(other: QueueItem) = playlistId == other.playlistId && itemIndex == other.itemIndex

    val title get() = columns.column(0)
    val artist get() = columns.column(1)
}

/** Where a playlist goes on once the queue has been played. */
data class ReturnPoint(val playlistId: String, val index: Int) {
    fun matches(item: QueueItem?) = item != null && item.playlistId == playlistId && item.itemIndex == index
}

data class FsEntry(val name: String, val path: String, val isDirectory: Boolean)

data class OutputDevice(val typeId: String, val typeName: String, val id: String, val name: String)

data class Outputs(val devices: List<OutputDevice>, val activeIndex: Int)

/** Partial answer: anything that was not asked for is null. */
data class Update(val player: PlayerState?, val playlists: List<Playlist>?, val queue: List<QueueItem>?)

/** Dates come as "2021", "2021-05-07" or "07/05/2021". */
internal fun yearOf(date: String) = Regex("\\d{4}").find(date)?.value.orEmpty()

private fun bitrateOf(value: String) = value.toIntOrNull()?.takeIf { it > 0 }?.let { "$it kbps" }

private fun bitsOf(value: String) = value.toIntOrNull()?.takeIf { it > 0 }?.let { "$it bit" }

/** "44.1 kHz", or "2.8 MHz" for DSD. */
private fun sampleRateOf(value: String): String? {
    val hertz = value.toIntOrNull()?.takeIf { it > 0 } ?: return null
    if (hertz >= 1_000_000) return "${hertz / 100_000 / 10.0} MHz"
    return "${if (hertz % 1000 == 0) (hertz / 1000).toString() else (hertz / 1000.0).toString()} kHz"
}

/** foobar2000 formats missing fields as "?". */
private fun List<String>.column(i: Int) = getOrElse(i) { "" }.trim().let { if (it == "?") "" else it }

fun formatTime(seconds: Double): String {
    if (seconds.isNaN() || seconds < 0) return "0:00"
    val s = seconds.toLong()
    val mm = s / 60 % 60
    val ss = (s % 60).toString().padStart(2, '0')
    return if (s >= 3600) "${s / 3600}:${mm.toString().padStart(2, '0')}:$ss" else "$mm:$ss"
}

internal object Parse {
    fun strings(a: JSONArray?): List<String> =
        if (a == null) emptyList() else List(a.length()) { a.optString(it) }

    fun <T> list(a: JSONArray?, f: (JSONObject) -> T): List<T> =
        if (a == null) emptyList() else List(a.length()) { f(a.getJSONObject(it)) }

    fun player(o: JSONObject): PlayerState {
        val v = o.optJSONObject("volume") ?: JSONObject()
        val item = o.optJSONObject("activeItem")?.let {
            ActiveItem(
                it.optString("playlistId"), it.optInt("playlistIndex", -1), it.optInt("index", -1),
                it.optDouble("position", 0.0), it.optDouble("duration", 0.0), strings(it.optJSONArray("columns"))
            )
        }
        val playback = when (o.optString("playbackState")) {
            "playing" -> Playback.PLAYING
            "paused" -> Playback.PAUSED
            else -> Playback.STOPPED
        }
        return PlayerState(
            playerTitle = o.optJSONObject("info")?.optString("title").orEmpty(),
            playback = playback,
            volume = Volume(
                v.optString("type"), v.optDouble("min", 0.0), v.optDouble("max", 100.0),
                v.optDouble("value", 0.0), v.optBoolean("isMuted")
            ),
            item = item?.takeIf { playback != Playback.STOPPED },
            options = options(o)
        )
    }

    private fun options(o: JSONObject): List<PlayerOption> {
        val options = o.optJSONArray("options")
        if (options != null) return list(options) {
            if (it.optString("type") == "bool")
                PlayerOption(it.getString("id"), it.optString("name"), null, if (it.optBoolean("value")) 1 else 0)
            else
                PlayerOption(it.getString("id"), it.optString("name"), strings(it.optJSONArray("enumNames")), it.optInt("value"))
        }
        // beefweb versions which predate the options list
        val modes = o.optJSONArray("playbackModes") ?: return emptyList()
        return listOf(PlayerOption(LEGACY_MODE, "Playback order", strings(modes), o.optInt("playbackMode")))
    }

    fun playlist(o: JSONObject) = Playlist(
        o.getString("id"), o.optInt("index"), o.optString("title"), o.optBoolean("isCurrent"),
        o.optInt("itemCount"), o.optDouble("totalTime", 0.0)
    )

    fun page(o: JSONObject): TrackPage {
        val offset = o.optInt("offset")
        val items = list(o.optJSONArray("items")) { strings(it.optJSONArray("columns")) }
        return TrackPage(offset, o.optInt("totalCount"), items.mapIndexed { i, c -> Track(offset + i, c) })
    }

    fun update(o: JSONObject) = Update(
        o.optJSONObject("player")?.let(::player),
        o.optJSONArray("playlists")?.let { list(it, ::playlist) },
        o.optJSONArray("playQueue")?.let { a ->
            list(a) { QueueItem(it.optString("playlistId"), it.optInt("itemIndex"), strings(it.optJSONArray("columns"))) }
        }
    )

    /** Folders first, both groups sorted by name, hidden and obviously non-audio files left out. */
    fun entries(a: JSONArray?): List<FsEntry> =
        list(a) { FsEntry(it.optString("name"), it.optString("path"), it.optString("type") == "D") }
            .filter { it.isDirectory || it.name.substringAfterLast('.', "").lowercase() !in NOT_AUDIO }
            .filter { !it.name.startsWith(".") }
            .sortedWith(compareBy<FsEntry> { !it.isDirectory }.thenBy { sortKey(it.name) })

    class Picture(val name: String, val path: String, val size: Long)

    /**
     * Pictures which can represent a folder, the best ones first: cover, folder, front, names which contain one
     * of these, and then any other. Between the first three a much smaller file wins, as they show the same.
     */
    fun folderPictures(a: JSONArray?): List<Picture> {
        fun rank(name: String): Int {
            val base = name.substringBeforeLast('.').lowercase()
            val exact = COVER_NAMES.indexOf(base)
            if (exact >= 0) return exact
            val part = COVER_NAMES.indexOfFirst { it in base }
            if (part >= 0) return COVER_NAMES.size + part
            // Rather anything else than the back or a photo of the disc
            return COVER_NAMES.size * if (NOT_FRONT.any { it in base }) 3 else 2
        }
        val sorted = list(a) { it }
            .filter { it.optString("type") != "D" }
            .map { Picture(it.optString("name"), it.optString("path"), it.optLong("size")) }
            .filter { !it.name.startsWith(".") && it.name.substringAfterLast('.', "").lowercase() in IMAGES }
            // Such as the empty AlbumArtSmall.jpg of Windows Media Player
            .filter { it.size >= TINY_PICTURE || it.size <= 0L && !a!!.hasSizes() }
            .sortedWith(compareBy<Picture> { rank(it.name) }.thenBy { it.name.lowercase() })
        val best = sorted.firstOrNull() ?: return sorted
        if (best.size < BIG_PICTURE) return sorted
        val smaller = sorted.filter { rank(it.name) < COVER_NAMES.size && it.size in 1..best.size / 3 }.minByOrNull { it.size }
        return if (smaller == null) sorted else listOf(smaller) + (sorted - smaller)
    }

    private fun JSONArray.hasSizes() = (0 until length()).any { getJSONObject(it).optLong("size", 0) > 0 }

    /** Songs which can contain a picture that [EmbeddedPicture] understands. */
    fun songs(a: JSONArray?): List<Picture> = list(a) { it }
        .filter { it.optString("type") != "D" && it.optString("name").substringAfterLast('.', "").lowercase() in WITH_PICTURE }
        .map { Picture(it.optString("name"), it.optString("path"), it.optLong("size")) }
        .filter { !it.name.startsWith(".") }
        .sortedBy { it.name.lowercase() }

    /** Subfolders to search if a folder has no picture itself: those for artwork, then the others, such as discs. */
    fun subfolders(a: JSONArray?): List<String> {
        val names = listOf("cover", "art", "scan", "front", "image")
        return list(a) { FsEntry(it.optString("name"), it.optString("path"), it.optString("type") == "D") }
            // Those with @ and # belong to the NAS
            .filter { it.isDirectory && it.name.firstOrNull() !in listOf('.', '@', '#', '$') }
            .sortedWith(compareBy<FsEntry> { e -> names.none { it in e.name.lowercase() } }.thenBy { it.name.lowercase() })
            .map { it.path }
    }

    fun outputs(o: JSONObject): Outputs {
        val devices = list(o.optJSONArray("types")) { t ->
            list(t.optJSONArray("devices")) { d ->
                OutputDevice(t.optString("id"), t.optString("name"), d.optString("id"), d.optString("name"))
            }
        }.flatten()
        val active = o.optJSONObject("active")
        return Outputs(devices, devices.indexOfFirst {
            it.typeId == active?.optString("typeId") && it.id == active.optString("deviceId")
        })
    }

    const val LEGACY_MODE = "\u0000playbackMode"

    const val BIG_PICTURE = 600_000L
    private const val TINY_PICTURE = 1_500L
    private val WITH_PICTURE = setOf("mp3", "flac", "m4a", "m4b", "mp4", "ogg", "oga", "opus")
    private val NOT_FRONT = listOf("back", "cd", "disc", "disk", "inlay", "inside", "tray", "matrix", "label", "small")
    private val COVER_NAMES = listOf("cover", "folder", "front")
    private val IMAGES = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")

    private val NOT_AUDIO = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "pdf", "txt", "log", "nfo", "ini", "db", "md5", "sfv",
        "accurip", "htm", "html", "url", "lnk", "doc", "docx", "zip", "rar", "7z", "exe", "lrc"
    )
}
