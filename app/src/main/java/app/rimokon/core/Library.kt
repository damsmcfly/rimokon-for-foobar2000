package app.rimokon.core

import org.json.JSONObject

/** The media library, which needs Rimokon Server. */
data class LibraryInfo(val isAvailable: Boolean, val isReady: Boolean, val revision: Long, val features: Set<String> = emptySet()) {
    companion object {
        /** Scales pictures, and gets them in the background. */
        const val ARTWORK_SIZE = "artworkSize"
        const val RECENT_ALBUMS = "recentAlbums"
        const val LABELS = "labels"
        /** In all tags, and with the query language of foobar2000. */
        const val SEARCH = "search"
        /** The same inside a playlist. */
        const val PLAYLIST_SEARCH = "playlistSearch"
        /** Codec, path and so on of tracks which aren't in a playlist. */
        const val TRACK_INFO = "trackInfo"
        /** Finds the picture of a folder itself, so config.json isn't needed. */
        const val FOLDER_ARTWORK = "folderArtwork"
    }
}

/** Identifies a track in the library, whether it is in a playlist or not. */
data class LibraryRef(val path: String, val subsong: Int)

enum class LibraryKind(val path: String) { ALBUMS("albums"), ARTISTS("artists"), GENRES("genres"), COMPOSERS("composers"), LABELS("labels") }

/** null matches everything. */
data class LibraryFilter(
    val artist: String? = null,
    val album: String? = null,
    val genre: String? = null,
    val composer: String? = null,
    /** Who published the music. */
    val label: String? = null,
    /** Words in the name, or in the title, artist or album of a track. */
    val query: String? = null,
    /** Words in any tag of the tracks, or a query of foobar2000. See [LibraryInfo.SEARCH]. */
    val search: String? = null,
    val ref: LibraryRef? = null
) {
    internal fun parameters(): List<Pair<String, String>> = listOf(
        "artist" to artist, "album" to album, "genre" to genre, "composer" to composer, "label" to label, "query" to query, "search" to search,
        "path" to ref?.path, "subsong" to ref?.subsong?.toString()
    ).mapNotNull { (name, value) -> value?.let { name to it } }
}

/** An album, artist, genre, composer or label. [artist] and [date] are only known for albums. */
data class LibraryGroup(
    val name: String,
    val artist: String,
    val date: String,
    val trackCount: Int,
    val albumCount: Int,
    val firstTrack: LibraryRef,
    /** In seconds since 1970; only known in [RecentAlbums]. */
    val added: Long = 0
) {
    val year get() = yearOf(date)
}

data class LibraryTrack(
    val ref: LibraryRef,
    val title: String,
    val artist: String,
    val albumArtist: String,
    val album: String,
    val discNumber: Int,
    val trackNumber: Int,
    val duration: Double
)

class LibraryPage<T>(val totalCount: Int, val items: List<T>)

/** The newest albums first. While the player is still reading the dates there are none, but [percent] isn't null. */
class RecentAlbums(val items: List<LibraryGroup>, val percent: Int?)

internal object ParseLibrary {
    fun info(o: JSONObject) = o.getJSONObject("library").let {
        LibraryInfo(it.optBoolean("isAvailable"), it.optBoolean("isReady"), it.optLong("revision"), Parse.strings(it.optJSONArray("features")).toSet())
    }

    private fun ref(o: JSONObject) = LibraryRef(o.optString("path"), o.optInt("subsong"))

    fun groups(o: JSONObject) = o.getJSONObject("groups").let { page ->
        LibraryPage(page.optInt("totalCount"), Parse.list(page.optJSONArray("items")) {
            LibraryGroup(
                it.optString("name"), it.optString("artist"), it.optString("date"), it.optInt("trackCount"),
                it.optInt("albumCount"), ref(it.getJSONObject("firstTrack")), it.optLong("added")
            )
        })
    }

    fun recent(o: JSONObject): RecentAlbums {
        val pending = o.getJSONObject("groups").optJSONObject("pending")
        return RecentAlbums(groups(o).items, pending?.let { 100 * it.optInt("done") / it.optInt("total").coerceAtLeast(1) })
    }

    fun tracks(o: JSONObject) = o.getJSONObject("tracks").let { page ->
        LibraryPage(page.optInt("totalCount"), Parse.list(page.optJSONArray("items")) {
            LibraryTrack(
                ref(it), it.optString("title"), it.optString("artist"), it.optString("albumArtist"), it.optString("album"),
                it.optInt("discNumber"), it.optInt("trackNumber"), it.optDouble("duration", 0.0)
            )
        })
    }
}
