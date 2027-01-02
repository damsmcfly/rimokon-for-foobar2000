package app.rimokon.core

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class CoreTest {
    private class Reply(val status: Int, val type: String, val body: ByteArray, val chunks: List<String>? = null)

    /** Just enough HTTP to stand in for beefweb. Replies follow the JSON written by beefweb's player_api_json.cpp. */
    private val replies = HashMap<String, Reply>()
    private val hooks = HashMap<String, () -> Unit>()
    private val requests = CopyOnWriteArrayList<String>()
    private val headers = CopyOnWriteArrayList<String>()
    private val socket = ServerSocket(0)

    init {
        thread(isDaemon = true) {
            while (true) {
                val s = try { socket.accept() } catch (e: IOException) { break }
                thread(isDaemon = true) { s.use(::serve) }
            }
        }
    }

    private fun serve(s: Socket) {
        val input = s.getInputStream()
        fun line(): String {
            val b = StringBuilder()
            while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }
            return b.toString()
        }
        val first = line()
        if (first.isEmpty()) return
        var length = 0
        while (true) {
            val h = line()
            if (h.isEmpty()) break
            headers += h
            if (h.startsWith("Content-Length:", true)) length = h.substringAfter(':').trim().toInt()
        }
        val body = String(ByteArray(length) { input.read().toByte() }, Charsets.UTF_8)
        val (method, target) = first.split(' ')
        requests += ("$method ${URLDecoder.decode(target, "UTF-8")} $body").trim()
        hooks["$method ${target.substringBefore('?')}"]?.invoke()
        val r = replies["$method ${target.substringBefore('?')}"] ?: Reply(404, "application/json", """{"error":{"message":"nope"}}""".toByteArray())
        val out = s.getOutputStream()
        val len = if (r.chunks == null) "Content-Length: ${r.body.size}\r\n" else ""
        out.write("HTTP/1.1 ${r.status} X\r\nContent-Type: ${r.type}\r\n${len}Connection: close\r\n\r\n".toByteArray())
        r.chunks?.forEach { out.write(it.toByteArray()); out.flush(); Thread.sleep(20) }
        out.write(r.body)
        out.flush()
    }

    private fun reply(key: String, json: String, status: Int = 200) {
        replies[key] = Reply(status, "application/json", json.toByteArray())
    }

    private fun client(user: String = "", password: String = "") =
        BeefwebClient(Server("http://127.0.0.1:${socket.localPort}/", user, password))

    @After fun stop() = socket.close()

    private val player = """{"info":{"name":"foobar2000","title":"foobar2000","version":"2.1","pluginVersion":"0.10"},
        "playbackState":"playing","volume":{"type":"db","min":-100.0,"max":0.0,"value":-10.0,"isMuted":false},
        "activeItem":{"index":3,"position":12.5,"duration":200.0,"playlistId":"p1","playlistIndex":0,"columns":["Été, encore","?","Disque"]},
        "options":[{"id":"playbackOrder","name":"Playback order","type":"enum","value":1,"enumNames":["Default","Repeat (playlist)"]},
        {"id":"stopAfterCurrentTrack","name":"Stop after current track","type":"bool","value":true}],
        "permissions":{"changePlaylists":true}}"""

    @Test fun addresses() {
        assertEquals("http://192.168.1.5:8890/", Server.normalize(" 192.168.1.5 "))
        assertEquals("http://192.168.1.5:8880/", Server.normalize("192.168.1.5", Server.BEEFWEB_PORT))
        assertEquals("http://mypc:9000/", Server.normalize("mypc:9000", Server.BEEFWEB_PORT))
        assertEquals("http://mypc:9000/", Server.normalize("mypc:9000"))
        assertEquals("http://192.168.1.5:8880/", Server.normalize("http://192.168.1.5:8880/#/playlists"))
        assertEquals("https://music.example.org/beef/", Server.normalize("https://music.example.org/beef"))
        assertEquals("http://[fe80::1]:8890/", Server.normalize("[fe80::1]"))
        for (bad in listOf("", "my pc", "ftp://x", "http://", "http://a:b@host", "pc:99999")) assertNull(bad, Server.normalize(bad))
    }

    @Test fun volumeCurveMatchesWebUi() {
        val v = Volume("db", -100.0, 0.0, -10.0, false)
        assertEquals(50, v.percent)
        assertEquals(-10.0, v.valueForPercent(50), 0.001)
        assertEquals(0.0, v.valueForPercent(100), 0.001)
        assertEquals(-100.0, v.valueForPercent(0), 0.001)
        for (p in 0..100) assertEquals(p, v.copy(value = v.valueForPercent(p)).percent)
        assertEquals(30, Volume("linear", 0.0, 50.0, 15.0, false).percent)
    }

    /** A UPnP device: steps of 2, and it takes a moment to report the new level. */
    @Test fun steppedVolume() {
        var level = 40
        var pending = 40
        val seen = CopyOnWriteArrayList<Int>()
        hooks["POST /api/player/volume/up"] = { pending += 2 }
        hooks["POST /api/player/volume/down"] = { pending -= 2 }
        var polls = 0
        hooks["GET /api/player"] = {
            if (pending != level && ++polls % 3 == 0) { level = pending; seen += level }
            reply("GET /api/player", """{"player":{"playbackState":"playing","volume":{"type":"upDown","min":0,"max":100,"value":$level,"isMuted":false}}}""")
        }
        reply("POST /api/player/volume/up", "", 204)
        reply("POST /api/player/volume/down", "", 204)
        client().stepVolume { 51.0 }
        assertEquals(50, pending)
        assertEquals(50, seen.max())
        // Changing one's mind on the way
        client().stepVolume { if (level >= 54) 46.0 else 60.0 }
        assertEquals(true, pending in 46..54)
        client().stepVolume { 20.0 }
        assertEquals(20, pending)
        val v = client().playerState().volume
        assertEquals(20, v.percent)
        assertEquals(false, v.isStepOnly)
        assertEquals(33.0, v.valueForPercent(33), 0.0)
        assertEquals(true, v.copy(max = 0.0).isStepOnly)
        requests.clear()
        client().stepVolume { null }
        assertEquals(1, requests.size)
    }

    @Test fun trackDetails() {
        fun answer(vararg columns: String) = reply("GET /api/player", """{"player":{"playbackState":"playing","activeItem":{"playlistId":"p1","index":1,"columns":[${columns.joinToString { "\"$it\"" }}]}}}""")
        answer("Night Crusing", "Emapea", "Emapea", "Bees, Trees and Flowers", "15", "16", "1", "?", "2021-05-07", "?", "MP3", "320", "44100", "?", "?", "Cold Busted", "?")
        assertEquals(
            TrackDetails("Night Crusing", "Emapea", "", "Bees, Trees and Flowers", "15 / 16", "1", "2021", "", "Cold Busted", "MP3 · 320 kbps · 44.1 kHz"),
            client().currentDetails()
        )
        answer("T", "A", "Various", "B", "?", "?", "?", "?", "?", "Jazz", "FLAC", "900", "48000", "24")
        assertEquals(TrackDetails("T", "A", "Various", "B", "", "", "", "Jazz", "", "FLAC · 900 kbps · 48 kHz · 24 bit"), client().currentDetails())
        assertEquals("2021", ActiveItem("", 0, 0, 0.0, 0.0, listOf("", "", "", "07/05/2021")).year)
    }

    /** Tries both kinds of players: those which empty the queue when a track is started, and those which don't. */
    @Test fun playFromQueue() {
        val queue = CopyOnWriteArrayList<Int>()
        var flushes = false
        hooks["GET /api/query"] = {
            reply("GET /api/query", """{"playQueue":[${queue.joinToString { """{"playlistId":"p1","itemIndex":$it,"columns":["T$it","A"]}""" }}]}""")
        }
        fun body(name: String) = Regex(""""$name":(\d+)""").find(requests.last())!!.groupValues[1].toInt()
        hooks["POST /api/playqueue/clear"] = { queue.clear() }
        hooks["POST /api/playqueue/add"] = { queue += body("itemIndex") }
        hooks["POST /api/playqueue/remove"] = { queue.removeAt(body("queueIndex")) }
        for (i in 0..9) { reply("POST /api/player/play/p1/$i", "", 204); hooks["POST /api/player/play/p1/$i"] = { if (flushes) queue.clear() } }
        for (path in listOf("clear", "add", "remove")) reply("POST /api/playqueue/$path", "", 204)
        fun item(i: Int) = QueueItem("p1", i, emptyList())
        for (f in listOf(false, true)) {
            flushes = f
            queue.clear(); queue += listOf(1, 2, 3, 2, 5)
            client().playFromQueue(3, item(2), keepAhead = true)
            assertEquals(listOf(1, 2, 3, 5), queue.toList())
            client().playFromQueue(1, item(2), keepAhead = false)
            assertEquals(listOf(3, 5), queue.toList())
            client().playFromQueue(1, item(5), keepAhead = false)
            assertEquals(emptyList<Int>(), queue.toList())
        }
        queue += listOf(7, 8)
        requests.clear()
        try { client().playFromQueue(0, item(8), keepAhead = false); fail() } catch (e: IOException) { }
        assertTrue(requests.none { "play/" in it })
        assertEquals(listOf(7, 8), queue.toList())
    }

    @Test fun returnsToThePlaylist() {
        val queue = CopyOnWriteArrayList<Pair<String, Int>>()
        var playing = "p1" to 2
        var order = 0
        // Works like foobar2000: the queue first, then whatever comes after the last track
        fun next() { playing = if (queue.isNotEmpty()) queue.removeAt(0) else playing.first to playing.second + 1 }
        hooks["GET /api/query"] = {
            reply("GET /api/query", """{"player":{"playbackState":"playing","activeItem":{"playlistId":"${playing.first}","index":${playing.second},"columns":["T"]},
                "options":[{"id":"playbackOrder","name":"","type":"enum","value":$order,"enumNames":[]}]},
                "playlists":[{"id":"p1","itemCount":10},{"id":"p2","itemCount":5}],
                "playQueue":[${queue.joinToString { """{"playlistId":"${it.first}","itemIndex":${it.second},"columns":[]}""" }}]}""")
        }
        fun number(name: String) = Regex(""""$name":(\d+)""").find(requests.last())!!.groupValues[1].toInt()
        hooks["POST /api/playqueue/clear"] = { queue.clear() }
        hooks["POST /api/playqueue/add"] = { queue += Regex(""""plref":"(\w+)"""").find(requests.last())!!.groupValues[1] to number("itemIndex") }
        hooks["POST /api/playqueue/remove"] = { queue.removeAt(number("queueIndex")) }
        for (path in listOf("clear", "add", "remove")) reply("POST /api/playqueue/$path", "", 204)
        var point: ReturnPoint? = null
        fun add(playlist: String, index: Int) { point = client().enqueueAndReturn(playlist, index, point) }
        fun played(n: Int) = List(n) { next(); playing }

        // Track 3 of 10 is playing (index 2). Queue two others, one of them from elsewhere.
        add("p1", 7); add("p2", 0)
        assertEquals(listOf("p1" to 7, "p2" to 0, "p1" to 3, "p1" to 4), played(4))
        // One more while the first queued track is already playing
        playing = "p1" to 2; add("p1", 7); next(); add("p1", 8)
        assertEquals(listOf("p1" to 8, "p1" to 3, "p1" to 4), played(3))
        // The next track itself is queued: not twice
        playing = "p1" to 2; add("p1", 3); assertNull(point); add("p1", 7)
        assertEquals(listOf("p1" to 3, "p1" to 7, "p1" to 4), played(3))
        // Queue on the last track: nowhere to return, unless the playlist repeats
        playing = "p1" to 9; add("p2", 1); assertNull(point); queue.clear()
        order = 1; add("p2", 1)
        assertEquals(listOf("p2" to 1, "p1" to 0), played(2))
        // In front of the others, and still returning afterwards
        order = 0; queue.clear(); point = null; playing = "p1" to 2; add("p1", 7)
        point = client().enqueueAndReturn("p2", 0, point, next = true)
        point = client().enqueueAndReturn("p1", 9, point, next = true)
        assertEquals(listOf("p1" to 9, "p2" to 0, "p1" to 7, "p1" to 3), played(4))
        point = null; playing = "p1" to 2; point = client().enqueueAndReturn("p2", 0, point, next = true)
        assertEquals(listOf("p2" to 0, "p1" to 3), played(2))
        point = null; playing = "p1" to 9; order = 1
        // Shuffle
        order = 4; add("p1", 5); assertNull(point); assertEquals(1, queue.size); queue.clear(); order = 0
        // Clearing the queue: still returns if a queued track is playing
        playing = "p1" to 2; add("p1", 7); add("p1", 8)
        next(); client().clearQueueAndReturn(point)
        assertEquals(listOf("p1" to 3), queue.toList())
        queue.clear(); playing = "p1" to 2; point = null; add("p1", 7); client().clearQueueAndReturn(point)
        assertTrue(queue.isEmpty())
    }

    @Test fun folderPictures() {
        fun best(vararg names: String) = Parse.folderPictures(org.json.JSONArray(names.map { org.json.JSONObject().put("name", it).put("path", it).put("type", "F") })).firstOrNull()?.path
        assertEquals("Folder.JPG", best("a.jpg", "Front.png", "Folder.JPG", "01.flac"))
        assertEquals("cover.png", best("folder.jpg", "cover.png"))
        assertEquals("Album - Front.jpg", best("Album - Back.jpg", "Album - Front.jpg"))
        assertEquals("z.jpg", best("z.jpg", "back.jpg", "._cover.jpg", "cover.txt"))
        assertEquals("back.jpg", best("back.jpg"))
        assertNull(best("01.flac"))

        val root = "\\\\NAS\\Musique"
        val prefix = FolderSetup.prefix(root)
        assertEquals(prefix, FolderSetup.prefix(root + "\\"))
        val file = root + "\\Été & co\\100% #1\\cover.jpg"
        val url = "$prefix/%C3%89t%C3%A9%20%26%20co/100%25%20%231/cover.jpg"
        assertEquals(url, FolderSetup.url(root, file, "\\"))
        assertEquals("${FolderSetup.prefix("/m")}/a%5Cb/c.jpg", FolderSetup.url("/m/", "/m/a\\b/c.jpg", "/"))
        assertNull(FolderSetup.url("/m", "/music/c.jpg", "/"))
        val mappings = org.json.JSONObject(FolderSetup.config(listOf(root, "D:\\"))).getJSONObject("urlMappings")
        assertEquals(root, mappings.getString("/$prefix"))
        assertEquals(2, mappings.length())

        reply("GET /api/browser/entries", """{"pathSeparator":"\\","entries":[{"name":"cover.jpg","type":"F","path":${org.json.JSONObject.quote(file)}}]}""")
        try { client().folderArtwork(root, root + "\\Été & co\\100% #1") { it }; fail() } catch (e: NotServedException) { }
        replies["GET /$url"] = Reply(200, "image/jpeg", byteArrayOf(1, 2))
        assertArrayEquals(byteArrayOf(1, 2), client().folderArtwork(root, root + "\\Été & co\\100% #1") { it })
        reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[]}""")
        try { client().folderArtwork("/m", "/m/x") { it }; fail() } catch (e: IOException) { assertTrue("empty" in e.message!!) }
        reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[{"name":"1.wav","path":"/m/x/1.wav","type":"F"}]}""")
        assertNull(client().folderArtwork("/m", "/m/x") { it })
    }

    @Test fun folderPictureFallbacks() {
        fun file(path: String, size: Int = 10_000, type: String = "F") = """{"name":"${path.substringAfterLast('/')}","path":"$path","type":"$type","size":$size}"""
        fun parse(vararg files: String) = Parse.folderPictures(org.json.JSONArray(files.joinToString(",", "[", "]"))).map { it.name }
        // A small folder.jpg instead of a huge cover.png, but not a small back.jpg
        assertEquals("folder.jpg", parse(file("/cover.png", 9_000_000), file("/folder.jpg", 200_000), file("/back.jpg", 2000)).first())
        assertEquals("cover.png", parse(file("/cover.png", 9_000_000), file("/folder.jpg", 8_000_000), file("/back.jpg", 1000)).first())
        // Unreadable, not found, fine
        reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[${file("/m/a/cover.jpg")},${file("/m/a/folder.jpg")},${file("/m/a/x.jpg")}]}""")
        val base = "GET /" + FolderSetup.prefix("/m") + "/a/"
        replies[base + "cover.jpg"] = Reply(200, "image/jpeg", byteArrayOf(0))
        replies[base + "x.jpg"] = Reply(200, "image/jpeg", byteArrayOf(7))
        fun decode(b: ByteArray) = b[0].toInt().takeIf { it > 0 }
        assertEquals(7, client().folderArtwork("/m", "/m/a", decode = ::decode))
        // A server error on the first one
        replies[base + "cover.jpg"] = Reply(500, "text/plain", ByteArray(0))
        assertEquals(7, client().folderArtwork("/m", "/m/a", decode = ::decode))
        replies[base + "cover.jpg"] = Reply(200, "image/jpeg", byteArrayOf(0))
        replies.remove(base + "x.jpg")
        try { client().folderArtwork("/m", "/m/a", decode = ::decode); fail() } catch (e: UnreadableException) { }
        // Only in a subfolder, the one for scans first
        hooks["GET /api/browser/entries"] = {
            val sub = requests.last().endsWith("/m/b/Scans")
            reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[${if (sub) file("/m/b/Scans/1.jpg") else file("/m/b/CD1", -1, "D") + "," + file("/m/b/Scans", -1, "D")}]}""")
        }
        replies["GET /" + FolderSetup.prefix("/m") + "/b/Scans/1.jpg"] = Reply(200, "image/jpeg", byteArrayOf(5))
        assertEquals(5, client().folderArtwork("/m", "/m/b", decode = ::decode))
    }

    @Test fun picturesInTags() {
        fun be(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
        fun safe(n: Int) = byteArrayOf((n shr 21 and 127).toByte(), (n shr 14 and 127).toByte(), (n shr 7 and 127).toByte(), (n and 127).toByte())
        val front = ByteArray(400) { (it * 7).toByte() }
        val icon = ByteArray(20) { 1 }
        val music = ByteArray(5000) { 0x55 }
        fun apic(type: Int, data: ByteArray) = "\u0000image/png\u0000".toByteArray() + type.toByte() + "x\u0000".toByteArray() + data
        fun frame(name: String, data: ByteArray, plain: Boolean) = name.toByteArray() + (if (plain) be(data.size) else safe(data.size)) + ByteArray(2) + data
        fun id3(version: Int, body: ByteArray) = "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, 0) + safe(body.size) + body + music
        fun find(file: ByteArray, limit: Int = 100_000) = EmbeddedPicture.find(file.inputStream(), limit)
        for ((version, plain) in listOf(3 to true, 4 to false, 4 to true)) {
            val body = frame("TIT2", ByteArray(200) { 65 }, plain) + frame("APIC", apic(1, icon), plain) + frame("APIC", apic(3, front), plain) + ByteArray(50)
            assertArrayEquals("$version $plain", front, find(id3(version, body)))
        }
        assertNull(find(id3(3, frame("TIT2", ByteArray(20) { 65 }, true) + ByteArray(50))))
        assertNull(find(id3(3, frame("APIC", apic(3, front), true)), limit = 300))

        fun block(type: Int, data: ByteArray, last: Boolean = false) = byteArrayOf((type or if (last) 128 else 0).toByte()) + be(data.size).drop(1) + data
        val picture = be(3) + be(9) + "image/png".toByteArray() + be(0) + ByteArray(16) + be(front.size) + front
        assertArrayEquals(front, find("fLaC".toByteArray() + block(0, ByteArray(34)) + block(6, picture) + block(1, ByteArray(9), true) + music))
        assertNull(find("fLaC".toByteArray() + block(0, ByteArray(34), true) + music))

        fun atom(name: String, data: ByteArray) = be(data.size + 8) + name.toByteArray() + data
        val moov = atom("moov", atom("mvhd", ByteArray(9)) + atom("udta", atom("meta", be(0) + atom("hdlr", ByteArray(5)) + atom("ilst", atom("covr", atom("data", ByteArray(8) + front))))))
        assertArrayEquals(front, find(atom("ftyp", ByteArray(12)) + moov + atom("mdat", music)))
        assertNull(find(atom("ftyp", ByteArray(12)) + atom("mdat", music) + moov))
        // Nonsense must not crash
        for (n in 0..60) find("ID3".toByteArray() + byteArrayOf(3, 0, 0) + safe(5000) + front.drop(n))
        for (n in 0..60) find("fLaC".toByteArray() + front.drop(n))
        assertNull(find(ByteArray(3)))
    }

    @Test fun tagsInsteadOfFiles() {
        fun file(path: String, size: Int) = """{"name":"${path.substringAfterLast('/')}","path":"$path","type":"F","size":$size}"""
        fun song(data: ByteArray): ByteArray {
            val p = byteArrayOf(0, 0, 0, 3) + ByteArray(8) + ByteArray(16) + byteArrayOf(0, 0, (data.size shr 8).toByte(), data.size.toByte()) + data
            return "fLaC".toByteArray() + byteArrayOf(0x86.toByte(), 0, (p.size shr 8).toByte(), p.size.toByte()) + p + ByteArray(100_000)
        }
        val base = "GET /" + FolderSetup.prefix("/m") + "/a/"
        replies[base + "1.flac"] = Reply(200, "audio/flac", song(ByteArray(3000) { 9 }))
        replies[base + "cover.jpg"] = Reply(200, "image/jpeg", ByteArray(10) { 4 })
        fun result() = client().folderArtwork("/m", "/m/a") { it[0].toInt() }
        // Only the empty file of Windows Media Player
        reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[${file("/m/a/AlbumArtSmall.jpg", 600)},${file("/m/a/1.flac", 9_000_000)}]}""")
        assertEquals(9, result())
        assertTrue(requests.none { "AlbumArt" in it })
        // A small file is taken at once, and a big one only if the tags have nothing smaller
        reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[${file("/m/a/cover.jpg", 100_000)},${file("/m/a/1.flac", 9_000_000)}]}""")
        requests.clear()
        assertEquals(4, result())
        assertTrue(requests.none { "flac" in it })
        reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[${file("/m/a/cover.jpg", 5_000_000)},${file("/m/a/1.flac", 9_000_000)}]}""")
        assertEquals(9, result())
        replies[base + "1.flac"] = Reply(200, "audio/flac", "fLaC".toByteArray() + byteArrayOf(0x80.toByte(), 0, 0, 0))
        assertEquals(4, result())
    }

    @Test fun library() {
        reply("GET /api/library", """{"library":{"isAvailable":true,"isReady":false,"revision":1798727473461002}}""")
        assertEquals(LibraryInfo(true, false, 1798727473461002), client().libraryInfo())
        reply("GET /api/library/albums", """{"groups":{"offset":0,"totalCount":6364,"items":[{"name":"Zen Arcade","artist":"Hüsker Dü","date":"1984-07-01",
            "trackCount":23,"duration":4212.5,"firstTrack":{"path":"file://\\\\NAS\\a & b.flac","subsong":2}}]}}""")
        val page = client().libraryGroups(LibraryKind.ALBUMS, LibraryFilter(artist = "Hüsker Dü", genre = ""), 0, 1000)
        assertEquals("GET /api/library/albums?artist=Hüsker Dü&genre=&offset=0&count=1000", requests.last())
        assertEquals(6364, page.totalCount)
        reply("GET /api/library/labels", """{"groups":{"offset":0,"totalCount":1,"items":[{"name":"SST","trackCount":23,"albumCount":1,"firstTrack":{"path":"p","subsong":0}}]}}""")
        assertEquals("SST", client().libraryGroups(LibraryKind.LABELS, LibraryFilter(), 0, 10).items.single().name)
        client().libraryGroups(LibraryKind.ALBUMS, LibraryFilter(label = "SST"), 0, 10)
        assertEquals("GET /api/library/albums?label=SST&offset=0&count=10", requests.last())
        val album = page.items.single()
        assertEquals("1984", album.year)
        assertEquals(LibraryRef("file://\\\\NAS\\a & b.flac", 2), album.firstTrack)
        reply("GET /api/library/tracks", """{"tracks":{"offset":0,"totalCount":1,"items":[{"path":"p","subsong":0,"title":"T","artist":"A","albumArtist":"AA","album":"B","discNumber":1,"trackNumber":2,"duration":3.5}]}}""")
        assertEquals(LibraryTrack(LibraryRef("p", 0), "T", "A", "AA", "B", 1, 2, 3.5), client().libraryTracks(LibraryFilter(query = "t"), 0, 5).items.single())
        replies["GET /api/library/artwork"] = Reply(200, "image/jpeg", byteArrayOf(1))
        assertArrayEquals(byteArrayOf(1), client().libraryArtwork(album.firstTrack))
        assertTrue(requests.last().endsWith("a & b.flac&subsong=2&size=0"))
        reply("POST /api/library/add", "", 200)
        client().addFromLibrary("p1", LibraryFilter(ref = album.firstTrack), replace = true, play = false)
        val body = org.json.JSONObject(requests.last().substringAfter("add "))
        assertEquals(album.firstTrack.path, body.getString("path"))
        assertEquals(2, body.get("subsong"))
        assertEquals(false, body.has("artist"))
        assertEquals(true, body.get("replace"))
    }

    @Test fun pictureTwoLevelsDown() {
        // genre/artist/album, where only the second artist has a picture
        var hasPicture = true
        fun dir(path: String) = """{"name":"${path.substringAfterLast('/')}","path":"$path","type":"D","size":-1}"""
        hooks["GET /api/browser/entries"] = {
            val path = requests.last().substringAfter("path=")
            val entries = when (path.count { it == '/' }) {
                2 -> (1..200).joinToString(",") { dir("$path/${it + 1000}") }
                3 -> (1..5).joinToString(",") { dir("$path/$it") }
                else -> if (hasPicture && path == "/m/Punk/1002/1") """{"name":"cover.jpg","path":"$path/cover.jpg","type":"F","size":9000}"""
                    else """{"name":"1.wav","path":"$path/1.wav","type":"F","size":9000}"""
            }
            reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[$entries]}""")
        }
        replies["GET /" + FolderSetup.prefix("/m") + "/Punk/1002/1/cover.jpg"] = Reply(200, "image/jpeg", byteArrayOf(6))
        assertArrayEquals(byteArrayOf(6), client().folderArtwork("/m", "/m/Punk") { it })
        // Doesn't go through hundreds of folders in vain
        hasPicture = false
        requests.clear()
        assertNull(client().folderArtwork("/m", "/m/Punk") { it })
        // and one request to find out what the server can do
        assertEquals(13 + 1, requests.size)
    }

    @Test fun alphabetIndex() {
        val names = listOf("(Hed)", "1000 Travels", "ABBA", "Élan", "Eels", "émile", "Hüsker Dü", "Øster", "Zeni Geva", "東京") + List(20) { "M $it" }
        val sorted = names.sortedBy(::sortKey)
        assertEquals(listOf("(Hed)", "1000 Travels", "ABBA", "Eels", "Élan", "émile", "Hüsker Dü"), sorted.take(7))
        val latin = alphabet(sorted, false)
        assertEquals(listOf("#", "A", "E", "H", "M", "Z"), latin.map { it.first })
        assertEquals(3, latin[2].second)
        assertEquals("M 0", sorted[latin[4].second])
        assertEquals(emptyList<Any>(), alphabet(sorted.take(10), true))
        assertEquals(emptyList<Any>(), alphabet(List(100) { "Same $it" }, true))
        assertEquals("#", alphabet(listOf("", "\u0301") + sorted, true)[0].first)
        // Hundreds of different characters are one entry
        val many = (sorted + listOf("Кино", "Аквариум", "はっぴいえんど", "ボリス", "소녀시대", "「symbol") + (0x4E00..0x5000).map { it.toChar() + "x" }).sortedBy(::sortKey)
        val all = alphabet(many, true)
        assertEquals(listOf("#", "A", "E", "H", "M", "Z", "Я", "한", "あ", "漢"), all.map { it.first })
        assertEquals("Аквариум", many[all[6].second])
        assertEquals(6, alphabet(many, false).size)
    }

    @Test fun customColors() {
        val dark = Colors.parse("171210")!!
        val light = Colors.parse("#FBF6F3")!!
        assertEquals(0xFF12ABEF.toInt(), Colors.parse(" #12abEF "))
        for (bad in listOf("", "#12", "#12345G", "+12345", "1234567")) assertNull(bad, Colors.parse(bad))
        assertEquals("#00AB0F", Colors.format(Colors.of(0, 0xAB, 0x0F)))
        assertEquals(21.0, Colors.contrast(Colors.of(0, 0, 0), Colors.of(255, 255, 255)), 0.01)
        // Fine as it is
        assertEquals(Colors.of(255, 0, 0), Colors.readable(Colors.of(255, 0, 0), dark))
        for (background in listOf(dark, light)) for (r in 0..255 step 51) for (g in 0..255 step 51) for (b in 0..255 step 51)
            assertTrue(Colors.contrast(Colors.readable(Colors.of(r, g, b), background), background) >= 3)
        val fixed = listOf("B0392B", "2F7132", "1F5FB0").map { Colors.parse(it)!! }
        assertEquals(0, Colors.nearest(Colors.of(255, 0, 40), fixed))
        assertEquals(2, Colors.nearest(Colors.of(0, 90, 255), fixed))
    }

    @Test fun palettes() {
        val tinted = listOf(true, false).flatMap { night -> (0..255 step 51).flatMap { listOf(Colors.of(255, it, 0), Colors.of(0, 255, it), Colors.of(it, 0, 255), Colors.of(it, it, it)) }.map { Palette.tinted(night, it) } }
        for (p in Palette.all + tinted) {
            val name = "${p.name} ${p.night} ${Colors.format(p.background)}"
            assertTrue(name, Colors.contrast(p.text, p.surface) >= 6)
            assertTrue(name, Colors.contrast(p.dim, p.background) >= 4.5)
            assertTrue(name, Colors.contrast(p.dim, p.surface) >= 4)
            assertTrue(name, p.accents.isEmpty() || p.accents.size >= 6)
        }
        assertEquals(Palette.all.size, Palette.all.map { it.id to it.night }.toSet().size)
        assertEquals("Monokai Pro Light", Palette.find("gone", false).name)
        assertEquals("Monokai Pro", Palette.find("gone", true).name)
        val monokai = Palette.find("monokai_pro", true)
        assertEquals(Colors.parse("FF6188"), monokai.accent(Tone.RED))
        assertEquals(Colors.parse("78DCE8"), monokai.accent(Tone.TEAL))
        assertEquals(Colors.parse("FF6188"), monokai.accent(Tone.PINK))
        assertEquals(Colors.parse("8EC07C"), Palette.find("gruvbox_medium", true).accent(Tone.TEAL))
        assertNull(Palette.find("warm", true).accent(Tone.RED))
    }

    @Test fun barItems() {
        val all = Tone.values().toList()
        val default = listOf(Tone.RED, Tone.BLUE)
        assertEquals(default, BarItems.parse(null, all, default))
        assertEquals(default, BarItems.parse("GONE,", all, default))
        assertEquals(listOf(Tone.PINK, Tone.RED), BarItems.parse("PINK,GONE,RED,PINK", all, default))
        assertEquals(BarItems.MAX, BarItems.parse(BarItems.format(all), all, default).size)
        assertEquals(default, BarItems.parse(BarItems.format(default), all, listOf(Tone.TEAL)))
    }

    @Test fun extendedServer() {
        replies["GET /api/library"] = Reply(200, "application/json", """{"library":{"isAvailable":true,"isReady":true,"revision":1,"features":["artworkSize","folderArtwork","recentAlbums"]}}""".toByteArray())
        replies["GET /api/browser/artwork"] = Reply(200, "image/jpeg", byteArrayOf(7))
        val c = client()
        assertArrayEquals(byteArrayOf(7), c.folderArtwork("/m", "/m/Punk & Co", 176) { it })
        assertTrue(requests.last(), requests.last().contains("artwork?path=") && requests.last().endsWith("&size=176"))
        assertEquals(1, requests.count { it.contains("api/library") })
        try { c.folderArtwork("/m", "/m/a", 176) { null }; fail() } catch (e: UnreadableException) { }
        replies["GET /api/browser/artwork"] = Reply(404, "application/json", "{}".toByteArray())
        assertNull(c.folderArtwork("/m", "/m/a", 176) { it })

        replies["GET /api/library/albums"] = Reply(200, "application/json", """{"groups":{"offset":0,"totalCount":0,"items":[],"pending":{"done":30,"total":120}}}""".toByteArray())
        assertEquals(25, c.recentAlbums(5).percent)
        replies["GET /api/library/albums"] = Reply(200, "application/json", """{"groups":{"offset":0,"totalCount":1,"items":[{"name":"A","artist":"B","date":"2001","added":1700000000,"trackCount":3,"firstTrack":{"path":"x","subsong":0}}]}}""".toByteArray())
        val recent = c.recentAlbums(5)
        assertNull(recent.percent)
        assertEquals(1700000000L, recent.items.single().added)
        assertTrue(requests.last(), requests.last().contains("sort=added") && requests.last().contains("count=5"))
    }

    @Test fun moving() {
        // A stand-in for the player, which removes the tracks and adds them again
        var list = (0..9).toList()
        var playing = 4
        var queue = listOf(7)
        hooks["GET /api/query"] = {
            reply("GET /api/query", """{"player":{"playbackState":"playing","volume":{"type":"db","min":-100,"max":0,"value":0,"isMuted":false},"activeItem":{"playlistId":"p1","playlistIndex":0,"index":${list.indexOf(playing)},"position":1,"duration":9,"columns":["T","A","B",""]}},"playQueue":[${queue.joinToString { """{"playlistId":"p1","itemIndex":$it,"columns":["T","A"]}""" }}]}""")
        }
        reply("POST /api/playlists/p1/items/move", "", 204)
        var touched = emptyList<Int>()
        hooks["POST /api/playlists/p1/items/move"] = {
            val body = org.json.JSONObject(requests.last().substringAfter("move "))
            val items = body.getJSONArray("items").let { a -> List(a.length()) { a.getInt(it) } }
            val target = body.getInt("targetIndex")
            touched = items.map { list[it] }
            list = list.filterIndexed { i, _ -> i !in items }.toMutableList().apply { addAll(target - items.count { it < target }, touched) }
        }
        for (from in 0..9) for (to in 0..9) {
            list = (0..9).toList()
            touched = emptyList()
            val known = client().moveTrack("p1", from, to, ReturnPoint("p1", 5))
            assertEquals("$from $to", (0..9).toMutableList().apply { add(to, removeAt(from)) }, list)
            assertEquals("$from $to", list.indexOf(5), known!!.index)
            if (from == playing || from in queue) assertTrue("$from $to", from !in touched)
        }

        // The same for the queue, which can only grow at its end
        val live = ArrayList<Int>()
        hooks["GET /api/query"] = { reply("GET /api/query", """{"playQueue":[${live.joinToString { """{"playlistId":"p1","itemIndex":$it,"columns":["T","A"]}""" }}]}""") }
        fun body(name: String) = Regex(""""$name":(\d+)""").find(requests.last())!!.groupValues[1].toInt()
        hooks["POST /api/playqueue/add"] = { live += body("itemIndex") }
        hooks["POST /api/playqueue/remove"] = { live.removeAt(body("queueIndex")) }
        for (path in listOf("add", "remove")) reply("POST /api/playqueue/$path", "", 204)
        for (from in 0..3) for (to in 0..3) {
            live.clear(); live += listOf(10, 11, 12, 13, 99)
            // The user doesn't see the last one
            client().moveInQueue(from, to, (10..13).map { QueueItem("p1", it, emptyList()) })
            assertEquals((10..13).toMutableList().apply { add(to, removeAt(from)) } + 99, live.toList())
        }
        live.clear(); live += listOf(10, 11)
        client().enqueueNext("p1", 5)
        assertEquals(listOf(5, 10, 11), live.toList())
        live.clear()
        client().enqueueNext("p1", 5)
        assertEquals(listOf(5), live.toList())
        try { client().moveInQueue(0, 1, listOf(QueueItem("p1", 1, emptyList()))); fail() } catch (e: IOException) { }
    }

    @Test fun randomFolder() {
        val tree = mapOf(
            "/m" to listOf("Punk/", "Empty/", "@eaDir/"),
            "/m/Punk" to listOf("Artist/", "Double/", "cover.jpg"),
            "/m/Empty" to listOf("readme.txt"),
            "/m/@eaDir" to listOf("x.mp3"),
            "/m/Punk/Artist" to listOf("Album/", "loose.flac"),
            "/m/Punk/Artist/Album" to listOf("1.FLAC", "Scans/"),
            "/m/Punk/Double" to listOf("CD1/", "CD 2/"),
            "/m/Punk/Double/CD1" to listOf("1.mp3")
        )
        hooks["GET /api/browser/entries"] = {
            val path = requests.last().substringAfter("path=")
            val entries = tree[path].orEmpty().joinToString(",") { """{"name":"${it.removeSuffix("/")}","path":"$path/${it.removeSuffix("/")}","type":"${if (it.endsWith("/")) "D" else "F"}","size":5}""" }
            reply("GET /api/browser/entries", """{"pathSeparator":"/","entries":[$entries]}""")
        }
        reply("GET /api/query", """{"playlists":[{"id":"p7","index":0,"title":"Random album","isCurrent":true,"itemCount":0,"totalTime":0}]}""")
        reply("POST /api/playlists/p7/items/add", "", 202)
        val found = (1..60).map { client().playRandomFolder(FsEntry("m", "/m", true), "Random album", null).path }.toSet()
        assertEquals(setOf("/m/Punk/Artist/Album", "/m/Punk/Artist", "/m/Punk/Double"), found)
        assertTrue(requests.last(), requests.last().contains("\"replace\":false"))
        try { client().playRandomFolder(FsEntry("e", "/m/Empty", true), "Random album", null); fail() } catch (e: IOException) { }
    }

    @Test fun queueAlbums() {
        val queue = CopyOnWriteArrayList<Pair<String, Int>>()
        var playing = "p1" to 2
        var order = 0
        var helper = 7
        var size = 3
        hooks["GET /api/query"] = {
            reply("GET /api/query", """{"player":{"playbackState":"playing","activeItem":{"playlistId":"${playing.first}","index":${playing.second},"columns":["T"]},
                "options":[{"id":"playbackOrder","name":"","type":"enum","value":$order,"enumNames":[]}]},
                "playlists":[{"id":"p1","title":"Main","itemCount":10},{"id":"p9","title":"Queued","itemCount":$helper}],
                "playQueue":[${queue.joinToString { """{"playlistId":"${it.first}","itemIndex":${it.second},"columns":[]}""" }}]}""")
        }
        fun number(name: String) = Regex(""""$name":(\d+)""").find(requests.last())!!.groupValues[1].toInt()
        hooks["POST /api/playqueue/add"] = { queue += Regex(""""plref":"(\w+)"""").find(requests.last())!!.groupValues[1] to number("itemIndex") }
        hooks["POST /api/playqueue/remove"] = { queue.removeAt(number("queueIndex")) }
        hooks["POST /api/playlists/p9/items/add"] = {
            assertTrue("\"async\":false" in requests.last())
            if ("\"replace\":true" in requests.last()) helper = 0
            helper += size
        }
        hooks["POST /api/playlists/p9/items/remove"] = { helper -= org.json.JSONObject(requests.last().substringAfter("remove ")).getJSONArray("items").length() }
        for (path in listOf("playqueue/add", "playqueue/remove", "playlists/p9/items/add", "playlists/p9/items/remove")) reply("POST /api/$path", "", 204)
        var point: ReturnPoint? = null
        fun add(next: Boolean, goBack: Boolean = true) = client().enqueueFolder("/m/a", "Queued", next, goBack, point) { point = it }
        fun new(vararg i: Int) = i.map { "p9" to it }

        // What was there before isn't needed anymore
        assertEquals(3, add(next = true))
        assertEquals(new(0, 1, 2) + ("p1" to 3), queue.toList())
        size = 2; add(next = false)
        assertEquals(new(0, 1, 2, 3, 4) + ("p1" to 3), queue.toList())
        size = 1; add(next = true)
        assertEquals(new(5, 0, 1, 2, 3, 4) + ("p1" to 3), queue.toList())
        // Too many: everything as before
        size = 500
        try { add(next = true); fail() } catch (e: IOException) { assertTrue(e.message!!, "500" in e.message!!) }
        assertEquals(6, helper); assertEquals(7, queue.size)
        size = 0
        try { add(next = true); fail() } catch (e: IOException) { }
        // With shuffle it has to get back to the right playlist, and with "repeat track" to the track
        size = 1; queue.clear(); point = null; order = 4; add(next = true)
        assertEquals("p9" to 0, queue[0]); assertEquals("p1", queue[1].first); assertEquals(2, queue.size)
        queue.clear(); point = null; order = 2; add(next = false)
        assertEquals(new(0) + ("p1" to 2), queue.toList())
        queue.clear(); point = null; add(next = true, goBack = false)
        assertEquals(new(0), queue.toList())
    }

    @Test fun playsNextInPlaylist() {
        // The tracks of the playlist; those which are added count from 100
        var list = (0..9).toList()
        var playing = "p1" to 4
        var order = 0
        var queue = ""
        var title = "Main"
        var isLocked = false
        hooks["GET /api/query"] = {
            reply("GET /api/query", """{"player":{"playbackState":"playing","activeItem":{"playlistId":"${playing.first}","index":${playing.second},"columns":["T"]},
                "options":[{"id":"playbackOrder","name":"","type":"enum","value":$order,"enumNames":[]}]},
                "playlists":[{"id":"p1","title":"$title","itemCount":${list.size}}],"playQueue":[$queue]}""")
        }
        fun body() = org.json.JSONObject(requests.last().substring(requests.last().indexOf('{')))
        hooks["POST /api/playlists/p1/items/add"] = {
            assertEquals(false, body().getBoolean("async"))
            if (!isLocked) list = list + listOf(100, 101, 102)
        }
        hooks["POST /api/playlists/p1/items/move"] = {
            val items = body().getJSONArray("items").let { a -> List(a.length()) { a.getInt(it) } }
            val target = body().getInt("targetIndex")
            val moved = items.map { list[it] }
            list = list.filterIndexed { i, _ -> i !in items }.toMutableList().apply { addAll(target - items.count { it < target }, moved) }
        }
        for (path in listOf("add", "move")) reply("POST /api/playlists/p1/items/$path", "", 204)
        fun insert(): BeefwebClient.Inserted? {
            list = (0..9).toList()
            return client().insertNext("Queued") { c, id -> c.addFiles(id, "/m/a", replace = false, play = false, wait = true) }
        }

        val done = insert()!!
        assertEquals(3, done.count); assertEquals("Main", done.playlist)
        assertEquals((0..4) + listOf(100, 101, 102) + (5..9), list)
        // At the end there is nothing to move
        playing = "p1" to 9
        assertEquals(3, insert()!!.count); assertEquals((0..9) + listOf(100, 101, 102), list)
        playing = "p1" to 4
        // An autoplaylist
        isLocked = true; assertNull(insert()); isLocked = false
        // These don't even try: shuffle, tracks in the queue, the playlist behind the queue, and one which is gone
        order = 4; assertNull(insert()); assertEquals(10, list.size); order = 0
        queue = """{"playlistId":"p1","itemIndex":7,"columns":[]}"""; assertNull(insert()); assertEquals(10, list.size); queue = ""
        title = "Queued"; assertNull(insert()); assertEquals(10, list.size); title = "Main"
        playing = "p2" to 1; assertNull(insert()); assertEquals(10, list.size)

        fun append() = client().addCounted("p1") { c, id -> c.addFiles(id, "/m/a", replace = false, play = false, wait = true) }
        list = (0..9).toList()
        assertEquals(3, append()); assertEquals((0..9) + listOf(100, 101, 102), list)
        isLocked = true
        try { append(); fail() } catch (e: IOException) { }
    }

    @Test fun playModes() {
        fun mode(id: String, value: Int) = PlayMode.of(listOf(PlayerOption(id, "", emptyList(), value), PlayerOption("stopAfterCurrentTrack", "", null, 1)))
        assertEquals(
            listOf(PlayMode.IN_ORDER, PlayMode.REPEAT_ALL, PlayMode.REPEAT_TRACK, PlayMode.SHUFFLE, PlayMode.SHUFFLE, PlayMode.SHUFFLE, PlayMode.SHUFFLE),
            (0..6).map { mode("playbackOrder", it) }
        )
        assertEquals(PlayMode.IN_ORDER, PlayMode.of(emptyList()))
    }

    @Test fun serverNames() {
        val s = Server("http://192.168.1.5:8880/", "u", "p", "Salon")
        assertEquals(s, Server.fromJson(s.toJson()))
        assertEquals("Salon", s.displayName)
        assertEquals("192.168.1.5:8880", s.copy(name = "").displayName)
        // Saved by an older version
        assertEquals("", Server.fromJson(org.json.JSONObject("""{"url":"http://a/"}""")).name)
    }

    @Test fun parsesPlayer() {
        reply("GET /api/query", """{"player":$player,"playlists":[{"id":"p1","index":0,"title":"A","isCurrent":true,"itemCount":4,"totalTime":800.0}],
            "playQueue":[{"playlistId":"p1","playlistIndex":0,"itemIndex":2,"columns":["T","X"]}]}""")
        val u = client().query(player = true, playlists = true, queue = true)
        val p = u.player!!
        assertEquals("foobar2000", p.playerTitle)
        assertEquals(Playback.PLAYING, p.playback)
        assertEquals("Été, encore", p.item!!.title)
        assertEquals("", p.item!!.artist)
        assertEquals("Repeat (playlist)", p.options[0].valueName)
        assertEquals("On", p.options[1].valueName)
        assertEquals("p1", u.playlists!!.single().id)
        assertEquals(2, u.queue!!.single().itemIndex)
        assertEquals(
            "GET /api/query?player=true&trcolumns=%title%,%artist%,%album%,%date%,%codec%,%bitrate%,%samplerate%,%__bitspersample%&playlists=true&playQueue=true&qcolumns=%title%,%artist%",
            requests.single()
        )
    }

    @Test fun olderServersWithoutOptions() {
        reply("GET /api/player", """{"player":{"playbackState":"stopped","playbackMode":1,"playbackModes":["Default","Random"],
            "volume":{"type":"linear","min":0,"max":100,"value":40,"isMuted":true},"activeItem":{"index":-1,"columns":[]}}}""")
        reply("POST /api/player", "", 204)
        val p = client().playerState()
        assertNull(p.item)
        assertEquals("Random", p.options.single().valueName)
        client().setOption(p.options.single(), 0)
        assertEquals("""POST /api/player {"playbackMode":0}""", requests.last())
    }

    @Test fun commandsMatchTheApi() {
        for (path in listOf("player", "player/next", "player/play/p1/7", "playqueue/add", "playlists/p1/items/add", "outputs/active"))
            reply("POST /api/$path", "", 204)
        val c = client()
        c.next()
        assertEquals("POST /api/player/next", requests.last())
        c.playItem("p1", 7)
        assertEquals("POST /api/player/play/p1/7", requests.last())
        c.setOption(PlayerOption("stopAfterCurrentTrack", "", null, 0), 1)
        assertEquals("""POST /api/player {"options":[{"id":"stopAfterCurrentTrack","value":true}]}""", requests.last().sorted())
        c.enqueue("p1", 4)
        assertTrue(""""plref":"p1"""" in requests.last() && """"itemIndex":4""" in requests.last())
        c.addFiles("p1", "C:\\Musique\\Été", replace = false, play = true)
        assertTrue("""C:\\Musique\\Été""" in requests.last())
    }

    /** JSON key order depends on the library, so compare against the order used above. */
    private fun String.sorted() = replace("""{"value":true,"id":"stopAfterCurrentTrack"}""", """{"id":"stopAfterCurrentTrack","value":true}""")

    @Test fun tracksAndFiles() {
        reply("GET /api/playlists/p1/items/100:2", """{"playlistItems":{"offset":100,"totalCount":250,"items":[{"columns":["a","b","c","1:00"]},{"columns":["d","e","f","2:00"]}]}}""")
        val page = client().tracks("p1", 100, 2)
        assertEquals(250, page.totalCount)
        assertEquals(listOf(100, 101), page.tracks.map { it.index })
        assertTrue(page.tracks[1].matches(listOf("d", "f")))
        reply("GET /api/browser/entries", """{"pathSeparator":"\\","entries":[{"name":"b.flac","path":"C:\\b.flac","type":"F"},{"name":"cover.jpg","path":"C:\\cover.jpg","type":"F"},{"name":"Z","path":"C:\\Z","type":"D"}]}""")
        assertEquals(listOf("Z", "b.flac"), client().entries("C:\\Mu & co").map { it.name })
        assertEquals("GET /api/browser/entries?path=C:\\Mu & co", requests.last())
    }

    @Test fun outputs() {
        reply("GET /api/outputs", """{"outputs":{"active":{"typeId":"o","deviceId":"2"},"types":[{"id":"o","name":"Output","devices":[{"id":"1","name":"A"},{"id":"2","name":"B"}]}]}}""")
        val o = client().outputs()
        assertEquals("B", o.devices[o.activeIndex].name)
    }

    @Test fun errorsAndPassword() {
        reply("GET /api/player", """{"error":{"message":"Authentication required"}}""", 401)
        try { client("me", "pässword").playerState(); fail() } catch (e: ApiException) {
            assertEquals(401, e.status)
            assertEquals("Authentication required", e.message)
        }
        assertTrue(headers.any { it.endsWith("Basic bWU6cMOkc3N3b3Jk") })
        assertTrue(Discovery.probe("127.0.0.1", socket.localPort)!!.needsPassword)
        // Goes on with the next port if nothing answers on the first
        val unused = ServerSocket(0).use { it.localPort }
        assertEquals("http://127.0.0.1:${socket.localPort}/", Discovery.probe("127.0.0.1", listOf(unused, socket.localPort))!!.server.url)
        replies["GET /api/player"] = Reply(200, "text/html", "<html>".toByteArray())
        try { client().playerState(); fail() } catch (e: IOException) { assertTrue("isn't Rimokon Server" in e.message!!) }
    }

    @Test fun artwork() {
        assertNull(client().currentArtwork())
        val bytes = ByteArray(300) { it.toByte() }
        replies["GET /api/artwork/current"] = Reply(200, "image/jpeg", bytes)
        assertArrayEquals(bytes, client().currentArtwork())
        replies["GET /api/artwork/p1/5"] = Reply(200, "image/jpeg", bytes)
        assertArrayEquals(bytes, client().artwork("p1", 5))
        assertNull(client().artwork("p1", 6))
    }

    @Test fun eventStream() {
        replies["GET /api/query/events"] = Reply(200, "text/event-stream", ByteArray(0), listOf(
            "data: {\"player\":true,\"playlists\":true}\n\n", ": ping\n\n", "data: {\"play", "er\":true}\n\n"
        ))
        val events = ArrayList<Set<String>>()
        try { client().listen({}, { events += it }); fail() } catch (e: IOException) { }
        assertEquals(listOf(setOf("player", "playlists"), setOf("player")), events)
    }

    @Test fun times() {
        assertEquals("0:00", formatTime(-1.0))
        assertEquals("3:05", formatTime(185.9))
        assertEquals("1:01:01", formatTime(3661.0))
    }

    @Test fun comparesVersions() {
        assertTrue(Release.isNewer("2.10", "2.9"))
        assertTrue(Release.isNewer("2.22.1", "2.22"))
        assertTrue(!Release.isNewer("2.22", "2.22.0"))
        assertTrue(!Release.isNewer("2.9", "2.10"))
    }

    @Test fun readsReleases() {
        val page = "${Release.PROJECT}/releases/tag/v2.30"
        val apk = "${Release.PROJECT}/releases/download/v2.30/rimokon.apk"
        fun json(asset: String) = """{"tag_name":"v2.30","html_url":"$page","assets":[$asset]}"""
        assertEquals("2.30", Release.parse(json(""))!!.version)
        assertEquals(page, Release.parse(json(""))!!.url)
        assertEquals(apk, Release.parse(json("""{"name":"rimokon.apk","browser_download_url":"$apk"}"""))!!.url)
        assertEquals(page, Release.parse(json("""{"name":"x.apk","browser_download_url":"https://example.com/x.apk"}"""))!!.url)
        assertNull(Release.parse("{}"))
    }

    @Test fun choosesCurrencies() {
        assertEquals("EUR", Donation.currency(java.util.Locale.FRANCE))
        assertEquals("USD", Donation.currency(java.util.Locale.US))
        assertEquals("JPY", Donation.currency(java.util.Locale.JAPAN))
        assertEquals("EUR", Donation.currency(java.util.Locale("pt", "BR")))
        assertEquals("EUR", Donation.currency(java.util.Locale.ENGLISH))
    }

    @Test fun describesFormats() {
        fun item(vararg format: String) = ActiveItem("", 0, 0, 0.0, 0.0, listOf("a", "b", "c", "2020") + format)
        assertEquals(listOf("FLAC", "44.1 kHz", "16 bit"), item("FLAC", "912", "44100", "16").format)
        assertEquals(listOf("MP3", "320 kbps", "48 kHz"), item("MP3", "320", "48000", "?").format)
        assertEquals(listOf("DSD64", "2.8 MHz", "1 bit"), item("DSD64", "5645", "2822400", "1").format)
        assertEquals(emptyList<String>(), item("?", "?", "?", "?").format)
        assertEquals(emptyList<String>(), item().format)
        // Changes all the time with a variable bitrate, and is still the same track
        assertEquals(item("MP3", "245", "44100", "?").key, item("MP3", "190", "44100", "?").key)
    }

    @Test fun searchesAllTags() {
        reply("GET /api/library/tracks", """{"tracks":{"offset":0,"totalCount":0,"items":[]}}""")
        client().libraryTracks(LibraryFilter(search = "%date% GREATER 2020"), 0, 10)
        assertTrue(requests.last(), requests.last().startsWith("GET /api/library/tracks?search=%date% GREATER 2020&"))
    }

    @Test fun understandsLowerCaseQueries() {
        assertEquals("%date% GREATER 2020", Search.query("%date% greater 2020"))
        assertEquals("%genre% HAS rock AND %date% GREATER 2020", Search.query("%genre% has rock and %date% greater 2020"))
        assertEquals("%title% HAS love and hate", Search.query("%title% has love and hate"))
        assertEquals("love and hate", Search.query("love and hate"))
        assertEquals("NOT %rating% PRESENT OR (%date% IS 1999)", Search.query("not %rating% present or (%date% is 1999)"))
        assertEquals("%added% DURING LAST 2 WEEKS", Search.query("%added% during last 2 weeks"))
        assertEquals("%artist% HAS muse SORT BY %date%", Search.query("%artist% has muse sort by %date%"))
        assertEquals("100% has", Search.query("100% has"))
    }

    @Test fun searchesPlaylists() {
        val tracks = listOf(
            Track(0, listOf("Pink Turns to Blue", "H\u00fcsker D\u00fc", "Zen Arcade", "2:39")),
            Track(1, listOf("One", "Two", "Three", "4:00")), Track(2, listOf("Uno", "Dos", "Tres", "5:00"))
        )
        // The official version
        reply("GET /api/library", "{}", 404)
        assertEquals(listOf(0), client().searchPlaylist("p1", tracks, "husker").map { it.index })
        reply("GET /api/library", """{"library":{"isAvailable":true,"isReady":true,"revision":1,"features":["playlistSearch"]}}""")
        reply("GET /api/playlists/p1/search", """{"playlistSearch":{"indexes":[2]}}""")
        assertEquals(listOf(2), client().searchPlaylist("p1", tracks, "%date% is 1999").map { it.index })
        assertEquals("GET /api/playlists/p1/search?search=%date% IS 1999", requests.last())
        assertEquals(listOf(1, 2), client().searchPlaylist("p1", tracks, "one").map { it.index })
    }

    @Test fun trackInfo() {
        val columns = listOf("T", "A", "A", "B", "1", "?", "?", "?", "1999", "?", "FLAC", "900", "44100", "16", "?", "?", "?", "D:/Music/a.flac").joinToString { "\"$it\"" }
        val expected = TrackDetails("T", "A", "", "B", "1", "", "1999", "", "", "FLAC \u00b7 900 kbps \u00b7 44.1 kHz \u00b7 16 bit", "D:/Music/a.flac")
        reply("GET /api/playlists/p1/items/3:1", """{"playlistItems":{"offset":3,"totalCount":9,"items":[{"columns":[$columns]}]}}""")
        assertEquals(expected, client().playlistDetails("p1", 3))
        val ref = LibraryRef("file://D:/Music/a.flac", 0)
        reply("GET /api/library", """{"library":{"isAvailable":true,"isReady":true,"revision":1,"features":[]}}""")
        assertNull(client().libraryDetails(ref))
        reply("GET /api/library", """{"library":{"isAvailable":true,"isReady":true,"revision":1,"features":["trackInfo"]}}""")
        reply("GET /api/library/track-info", """{"trackInfo":{"columns":[$columns]}}""")
        assertEquals(expected, client().libraryDetails(ref))
        reply("GET /api/library/track-info", "{}", 400)
        assertNull(client().libraryDetails(ref))
    }
}
