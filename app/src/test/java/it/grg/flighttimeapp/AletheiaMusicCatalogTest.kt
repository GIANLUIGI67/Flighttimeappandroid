package it.grg.flighttimeapp

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class AletheiaMusicCatalogTest {
    private lateinit var directory: File

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("aletheia-music-test").toFile()
    }

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    private val goodSha = "a".repeat(64)

    private fun track(
        id: String = "11-new-song",
        title: String = "New Song",
        file: String = "$id.m4a",
        bytes: String = "1234",
        sha: String = goodSha
    ) = """{"id":${json(id)},"title":${json(title)},"file":${json(file)},"bytes":$bytes,"sha256":${json(sha)}}"""

    private fun json(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun manifest(vararg tracks: String, schema: String = "1") =
        """{"schema":$schema,"updated":"2026-12-11","tracks":[${tracks.joinToString(",")}]}"""

    private fun sha(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun remote(id: String, data: ByteArray, title: String = id) =
        AletheiaMusicRemoteTrack(id, title, "$id.m4a", data.size.toLong(), sha(data))

    // ---- valid manifests ----

    @Test
    fun realServerManifest_isValid_andMatchesBundledAssets() {
        val text = javaClass.classLoader!!.getResource("aletheia_music/manifest.json")!!.readText()
        val parsed = AletheiaMusicCatalog.parseManifest(text)
        assertNotNull(parsed)
        parsed!!
        assertEquals(1, parsed.schema)
        assertEquals("2026-12-11", parsed.updated)
        assertEquals(10, parsed.tracks.size)
        val assets = listOf("src/main/assets/aletheia_music", "app/src/main/assets/aletheia_music")
            .map { File(it) }
            .first { it.isDirectory }
        for (bundled in AletheiaMusicCatalog.BUNDLED_TRACKS) {
            val entry = parsed.tracks.single { it.id == bundled.id }
            assertEquals(bundled.title, entry.title)
            assertEquals(bundled.assetName, entry.file)
            val asset = File(assets, bundled.assetName)
            assertTrue("asset ${bundled.assetName} differs from manifest", AletheiaMusicCatalog.matches(asset, entry))
        }
        // Without downloads, the real manifest yields exactly the bundled order.
        assertEquals(
            AletheiaMusicCatalog.BUNDLED_TRACKS,
            AletheiaMusicCatalog.mergePlaylist(AletheiaMusicCatalog.BUNDLED_TRACKS, parsed, emptyMap())
        )
    }

    @Test
    fun validManifest_parsesAllFields() {
        val parsed = AletheiaMusicCatalog.parseManifest(manifest(track()))!!
        assertEquals(
            listOf(AletheiaMusicRemoteTrack("11-new-song", "New Song", "11-new-song.m4a", 1234, goodSha)),
            parsed.tracks
        )
    }

    @Test
    fun validManifest_limitsAreInclusive() {
        val id = "a" + "b".repeat(63)
        val tracks = (0 until 199).map { track(id = "t$it") } +
            track(id = id, title = "x".repeat(120), bytes = "40000000")
        assertEquals(200, AletheiaMusicCatalog.parseManifest(manifest(*tracks.toTypedArray()))!!.tracks.size)
        assertNotNull(AletheiaMusicCatalog.parseManifest(manifest(track(bytes = "1"))))
        assertNotNull(AletheiaMusicCatalog.parseManifest(manifest()))
        assertNotNull(AletheiaMusicCatalog.parseManifest("""{"schema":1,"tracks":[]}"""))
    }

    // ---- invalid manifests: each is ignored as a whole ----

    private fun assertRejected(text: String) = assertNull(text, AletheiaMusicCatalog.parseManifest(text))

    @Test
    fun invalid_structureAndSchema() {
        assertRejected("")
        assertRejected("not json")
        assertRejected("[]")
        assertRejected(manifest(track()) + "{}")
        assertRejected("{\"schema\":1,\"tracks\":[" + track() + ",]}")
        assertRejected(manifest(track(), schema = "2"))
        assertRejected(manifest(track(), schema = "0"))
        assertRejected(manifest(track(), schema = "\"1\""))
        assertRejected(manifest(track(), schema = "1.0"))
        assertRejected("""{"tracks":[]}""")
        assertRejected("""{"schema":1}""")
        assertRejected("""{"schema":1,"tracks":{}}""")
        assertRejected("""{"schema":1,"updated":5,"tracks":[]}""")
        assertRejected(manifest("[]"))
        assertRejected(manifest("\"x\""))
    }

    @Test
    fun invalid_tooManyTracks() {
        val tracks = (0..200).map { track(id = "t$it") }
        assertRejected(manifest(*tracks.toTypedArray()))
    }

    @Test
    fun invalid_duplicateIds() {
        assertRejected(manifest(track(), track()))
    }

    @Test
    fun invalid_id() {
        assertRejected(manifest(track(id = "")))
        assertRejected(manifest(track(id = "-starts-with-dash")))
        assertRejected(manifest(track(id = "Upper")))
        assertRejected(manifest(track(id = "has_underscore")))
        assertRejected(manifest(track(id = "../escape")))
        assertRejected(manifest(track(id = "a" + "b".repeat(64))))
        assertRejected(manifest(track().replace("\"id\":\"11-new-song\"", "\"id\":11")))
        assertRejected(manifest(track().replace("\"id\":\"11-new-song\",", "")))
    }

    @Test
    fun invalid_file() {
        assertRejected(manifest(track(file = "other-song.m4a")))
        assertRejected(manifest(track(file = "11-new-song.mp3")))
        assertRejected(manifest(track(file = "11-new-song")))
        assertRejected(manifest(track(file = "../11-new-song.m4a")))
        assertRejected(manifest(track(file = "11-new-song.M4A")))
    }

    @Test
    fun invalid_title() {
        assertRejected(manifest(track(title = "")))
        assertRejected(manifest(track(title = "   ")))
        assertRejected(manifest(track(title = "x".repeat(121))))
        assertRejected(manifest(track(title = "line\nbreak")))
        assertRejected(manifest(track().replace("\"title\":\"New Song\"", "\"title\":null")))
    }

    @Test
    fun invalid_bytes() {
        assertRejected(manifest(track(bytes = "0")))
        assertRejected(manifest(track(bytes = "-5")))
        assertRejected(manifest(track(bytes = "40000001")))
        assertRejected(manifest(track(bytes = "12.5")))
        assertRejected(manifest(track(bytes = "1e3")))
        assertRejected(manifest(track(bytes = "\"1234\"")))
        assertRejected(manifest(track(bytes = "true")))
    }

    @Test
    fun invalid_sha256() {
        assertRejected(manifest(track(sha = "a".repeat(63))))
        assertRejected(manifest(track(sha = "a".repeat(65))))
        assertRejected(manifest(track(sha = "A".repeat(64))))
        assertRejected(manifest(track(sha = "g".repeat(64))))
    }

    // ---- URLs and timing ----

    @Test
    fun onlyHttpsOnTheCatalogHost() {
        assertTrue(AletheiaMusicCatalog.isAllowedUrl(AletheiaMusicCatalog.MANIFEST_URL))
        val parsed = AletheiaMusicCatalog.parseManifest(manifest(track()))!!
        assertEquals(
            "https://gianluigi67.github.io/flighttime-legal/music/11-new-song.m4a",
            AletheiaMusicCatalog.fileUrl(parsed.tracks[0])
        )
        assertTrue(AletheiaMusicCatalog.isAllowedUrl(AletheiaMusicCatalog.fileUrl(parsed.tracks[0])))
        assertFalse(AletheiaMusicCatalog.isAllowedUrl("http://gianluigi67.github.io/flighttime-legal/music/manifest.json"))
        assertFalse(AletheiaMusicCatalog.isAllowedUrl("https://evil.github.io/flighttime-legal/music/manifest.json"))
        assertFalse(AletheiaMusicCatalog.isAllowedUrl("https://gianluigi67.github.io.evil.com/flighttime-legal/music/a.m4a"))
        assertFalse(AletheiaMusicCatalog.isAllowedUrl("https://gianluigi67.github.io:8443/flighttime-legal/music/a.m4a"))
        assertFalse(AletheiaMusicCatalog.isAllowedUrl("https://gianluigi67.github.io/other/a.m4a"))
        assertFalse(AletheiaMusicCatalog.isAllowedUrl("https://user@gianluigi67.github.io/flighttime-legal/music/a.m4a"))
        assertFalse(AletheiaMusicCatalog.isAllowedUrl("not a url"))
    }

    @Test
    fun checkRunsAtMostOncePer24Hours() {
        val day = AletheiaMusicCatalog.CHECK_INTERVAL_MS
        val now = 1_800_000_000_000L
        assertTrue(AletheiaMusicCatalog.isCheckDue(0L, now))
        assertFalse(AletheiaMusicCatalog.isCheckDue(now - 1, now))
        assertFalse(AletheiaMusicCatalog.isCheckDue(now - day + 1, now))
        assertTrue(AletheiaMusicCatalog.isCheckDue(now - day, now))
        assertTrue("clock moved back", AletheiaMusicCatalog.isCheckDue(now + 60_000, now))
    }

    @Test
    fun retryWaitsSixHoursAfterAFailure() {
        val wait = AletheiaMusicCatalog.RETRY_INTERVAL_MS
        val now = 1_800_000_000_000L
        assertEquals(6L * 60 * 60 * 1000, wait)
        assertTrue(AletheiaMusicCatalog.isRetryDue(0L, now))
        assertFalse("no retry on the next start", AletheiaMusicCatalog.isRetryDue(now - 60_000, now))
        assertFalse(AletheiaMusicCatalog.isRetryDue(now - wait + 1, now))
        assertTrue(AletheiaMusicCatalog.isRetryDue(now - wait, now))
        assertTrue("clock moved back", AletheiaMusicCatalog.isRetryDue(now + 60_000, now))
    }

    // ---- playlist merge ----

    private val bundled = listOf(
        AletheiaMusicTrack("One", "01-one.m4a"),
        AletheiaMusicTrack("Two", "02-two.m4a"),
        AletheiaMusicTrack("Three", "03-three.m4a")
    )

    private fun remoteManifest(vararg ids: String) = AletheiaMusicManifest(
        1, null, ids.map { AletheiaMusicRemoteTrack(it, "Title $it", "$it.m4a", 10, goodSha) }
    )

    @Test
    fun merge_withoutManifest_isBundledOrder() {
        assertEquals(bundled, AletheiaMusicCatalog.mergePlaylist(bundled, null, mapOf("99-x" to "/x")))
    }

    @Test
    fun merge_followsManifestOrder_thenUnlistedBundled_andSkipsUnavailable() {
        val result = AletheiaMusicCatalog.mergePlaylist(
            bundled,
            remoteManifest("04-four", "03-three", "05-not-downloaded", "01-one"),
            mapOf("04-four" to "/data/04-four.m4a")
        )
        assertEquals(listOf("04-four", "03-three", "01-one", "02-two"), result.map { it.id })
        assertEquals(AletheiaMusicTrack("Title 04-four", "04-four.m4a", "/data/04-four.m4a"), result[0])
        assertNull("bundled songs keep playing from assets", result[1].localPath)
        assertEquals("Three", result[1].title)
    }

    @Test
    fun merge_hidesDownloadedSongRemovedFromManifest() {
        val result = AletheiaMusicCatalog.mergePlaylist(
            bundled,
            remoteManifest("01-one"),
            mapOf("04-four" to "/data/04-four.m4a")
        )
        assertEquals(listOf("01-one", "02-two", "03-three"), result.map { it.id })
    }

    @Test
    fun merge_emptyManifest_keepsBundled() {
        assertEquals(bundled, AletheiaMusicCatalog.mergePlaylist(bundled, remoteManifest(), emptyMap()))
    }

    @Test
    fun trackId_isFileNameWithoutExtension() {
        assertEquals("10-press-start", AletheiaMusicCatalog.BUNDLED_TRACKS.last().id)
        assertEquals("Press Start", AletheiaMusicCatalog.BUNDLED_TRACKS.last().title)
    }

    // ---- download verification ----

    @Test
    fun install_matchingFile_isRenamedAndVerified() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        val track = remote("11-new-song", data)
        assertTrue(AletheiaMusicCatalog.installVerified(ByteArrayInputStream(data), directory, track))
        val installed = File(directory, "11-new-song.m4a")
        assertTrue(installed.readBytes().contentEquals(data))
        assertFalse(File(directory, "11-new-song.m4a.tmp").exists())
        assertEquals(installed.absolutePath, AletheiaMusicCatalog.verifiedPath(directory, track))
    }

    @Test
    fun install_shaMismatch_isRejectedAndDeleted() {
        val data = "real audio".toByteArray()
        val track = remote("11-new-song", data).copy(sha256 = sha("other audio".toByteArray()))
        assertFalse(AletheiaMusicCatalog.installVerified(ByteArrayInputStream(data), directory, track))
        assertTrue(directory.listFiles()!!.isEmpty())
        assertNull(AletheiaMusicCatalog.verifiedPath(directory, track))
    }

    @Test
    fun install_shorterThanPromised_isRejected() {
        val data = "short".toByteArray()
        val track = remote("11-new-song", data).copy(bytes = 10)
        assertFalse(AletheiaMusicCatalog.installVerified(ByteArrayInputStream(data), directory, track))
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test
    fun install_largerThanPromised_isAbortedAtTheCap() {
        val data = ByteArray(1000) { 1 }
        val track = remote("11-new-song", data.copyOf(999))
        try {
            AletheiaMusicCatalog.installVerified(ByteArrayInputStream(data), directory, track)
            fail("expected the size cap to abort the download")
        } catch (_: IOException) {
        }
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test
    fun copyCapped_stopsAboveCap() {
        val out = ByteArrayOutputStream()
        assertEquals(5L, AletheiaMusicCatalog.copyCapped(ByteArrayInputStream(ByteArray(5)), out, 5))
        try {
            AletheiaMusicCatalog.copyCapped(ByteArrayInputStream(ByteArray(6)), ByteArrayOutputStream(), 5)
            fail("expected cap")
        } catch (_: IOException) {
        }
    }

    @Test
    fun verifiedPath_requiresSidecarForTheCurrentSha() {
        val data = "song".toByteArray()
        val track = remote("11-new-song", data)
        File(directory, track.file).writeBytes(data)
        assertNull("no sidecar yet", AletheiaMusicCatalog.verifiedPath(directory, track))
        assertTrue(AletheiaMusicCatalog.adoptExisting(directory, track))
        assertNotNull(AletheiaMusicCatalog.verifiedPath(directory, track))
        val remastered = track.copy(sha256 = sha("song2".toByteArray()))
        assertNull("new sha in manifest", AletheiaMusicCatalog.verifiedPath(directory, remastered))
        assertFalse(AletheiaMusicCatalog.adoptExisting(directory, remastered))
        assertFalse("stale file deleted", File(directory, track.file).exists())
    }

    @Test
    fun cleanup_removesSongsNoLongerListed_andLeftovers() {
        File(directory, "11-keep.m4a").writeText("a")
        File(directory, "11-keep.m4a.sha256").writeText("a")
        File(directory, "12-removed.m4a").writeText("b")
        File(directory, "12-removed.m4a.sha256").writeText("b")
        File(directory, "13-partial.m4a.tmp").writeText("c")
        AletheiaMusicCatalog.cleanup(directory, remoteManifest("11-keep"))
        assertEquals(setOf("11-keep.m4a", "11-keep.m4a.sha256"), directory.list()!!.toSet())
    }
}
