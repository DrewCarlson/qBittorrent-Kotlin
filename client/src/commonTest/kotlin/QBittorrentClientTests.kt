package qbittorrent

import app.cash.turbine.test
import app.cash.turbine.turbineScope
import io.ktor.client.*
import io.ktor.client.plugins.logging.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import kotlinx.coroutines.*
import kotlinx.coroutines.Dispatchers.Default
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import qbittorrent.models.*
import qbittorrent.models.preferences.ProxyType
import qbittorrent.models.preferences.TorrentEncryption
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

const val TEST_MAGNET_URL =
    "magnet:?xt=urn:btih:3WBFL3G4PSSV7MF37AJSHWDQMLNR63I4&dn=Big%20Buck%20Bunny&tr=udp%3A%2F%2Ftracker.leechers-paradise.org%3A6969"
const val TEST_HASH = "dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c"

/** Two files, private, with a web seed. The hashes of its pieces fit to nothing. */
private val TEST_FILE = "d4:infod5:filesld6:lengthi20000e4:pathl9:Video.mkveed6:lengthi5e4:pathl8:Info.txteee" +
    "4:name4:Test12:piece lengthi16384e6:pieces40:${"a".repeat(40)}7:privatei1ee8:url-list23:http://127.0.0.1:1/seede"

expect val isWindows: Boolean

val TEST_TIMEOUT = 10.seconds

/**
 * Runs against a real server, see the README. Enabled with `-PserverTests=true`.
 */
class QBittorrentClientTests {

    private lateinit var httpClient: HttpClient
    private lateinit var client: QBittorrentClient
    private var testFileHash: String? = null

    @BeforeTest
    fun setup() {
        httpClient = HttpClient {
            Logging {
                level = LogLevel.ALL
                logger = Logger.SIMPLE
            }
        }
        client = QBittorrentClient(
            baseUrl = "http://localhost:9090",
            syncInterval = 1.seconds,
            httpClient = httpClient
        )
    }

    @AfterTest
    fun cleanup() = runTest {
        deleteTorrents()
        client.http.close()
    }

    @Test
    fun testLoginError() = runTest {
        client = QBittorrentClient(
            baseUrl = "http://localhost:9090",
            username = "aaa",
            password = "aaa",
            httpClient = httpClient
        )
        val error = assertFailsWith<QBittorrentException> {
            client.login()
        }

        // 5.0 and 5.1 answer 200 with "Fails."
        if (error.response?.status?.value == 200) {
            assertEquals("Fails.", error.message)
        } else {
            assertEquals(401, error.response?.status?.value)
        }
    }

    @Test
    fun testLoginSuccess() = runTest {
        client.login()
        assertTrue(client.getApiVersion().isNotBlank())
    }

    @Test
    fun testAutoLoginError() = runTest {
        client = QBittorrentClient(
            baseUrl = "http://localhost:9090",
            username = "aaa",
            password = "aaa",
            httpClient = httpClient
        )
        val error = assertFailsWith<QBittorrentException> {
            client.getApiVersion()
        }

        assertEquals(403, error.response?.status?.value)
        assertEquals("Forbidden", error.message)
    }

    @Test
    fun testAutoLogin() = runTest {
        assertTrue(client.getApiVersion().isNotBlank())
    }

    @Test
    fun testAutoLoginFromMainData() = runTest {
        val result = client.observeMainData().firstOrNull()

        assertNotNull(result)
    }

    @Test
    fun testAutoLoginFromMainDataError() = runTest {
        client = QBittorrentClient(
            baseUrl = "http://localhost:9090",
            username = "aaa",
            password = "aaa",
            httpClient = httpClient
        )
        val error = assertFailsWith<QBittorrentException> {
            client.observeMainData().firstOrNull()
        }

        assertEquals(403, error.response?.status?.value)
        assertEquals("Forbidden", error.message)
    }

    @Test
    fun testAddTorrentLocalFile() = runTest {
        try {
            client.addTorrent {
                if (isWindows) {
                    torrents.add("%USERPROFILE%/bbb.torrent")
                } else {
                    torrents.add("~/bbb.torrent")
                }
            }
        } catch (_: NotImplementedError) {
            return@runTest // Unsupported on JS targets
        }

        Default { delay(2.seconds) }

        val torrents = client.getTorrents()
        val torrent = assertNotNull(torrents.singleOrNull())

        assertEquals(TEST_HASH, torrent.hash)
    }

    @Test
    fun testAddTorrentMagnetUrl() = runTest {
        client.addTorrent { urls.add(TEST_MAGNET_URL) }
        val torrents = client.getTorrents()
        val torrent = assertNotNull(torrents.singleOrNull())

        assertEquals(TEST_HASH, torrent.hash)
    }

    @Test
    fun testAddExistingTorrentIsRefused() = runTest {
        assertEquals(AddTorrentResult.Status.ADDED, client.addTorrent { urls.add(TEST_MAGNET_URL) }.status)
        Default { delay(1.seconds) }
        assertEquals(AddTorrentResult.Status.REFUSED, client.addTorrent { urls.add(TEST_MAGNET_URL) }.status)
    }

    @Test
    fun testAddTorrentWithOptions() = runTest {
        client.addTorrent {
            urls.add(TEST_MAGNET_URL)
            tags += listOf("one", "two")
            category = "test"
            stopped = true
            autoTMM = false
            ratioLimit = 2f
            seedingTimeLimit = 90.minutes
            inactiveSeedingTimeLimit = ShareLimits.NO_TIME_LIMIT
            shareLimitAction = ShareLimitAction.STOP
        }
        Default { delay(1.seconds) }

        val torrent = client.getTorrents(category = "test", tag = "two").single()
        assertEquals(listOf("one", "two"), torrent.tags.sorted())
        assertEquals(Torrent.State.STOPPED_DL, torrent.state)
        assertEquals(TEST_HASH, torrent.infohashV1)
        assertEquals(2f, torrent.ratioLimit)
        assertEquals(90, torrent.seedingTimeLimit)
        assertEquals(-1, torrent.inactiveSeedingTimeLimit)

        client.setTorrentShareLimits(listOf(TEST_HASH), ratioLimit = 3f)
        val changed = client.getTorrents(hashes = listOf(TEST_HASH)).single()
        assertEquals(3f, changed.ratioLimit)
        assertEquals(-2, changed.seedingTimeLimit)
    }

    @Test
    fun testStartAndStopTorrent() = runTest {
        client.addTorrent {
            urls.add(TEST_MAGNET_URL)
            stopped = true
        }
        Default { delay(1.seconds) }

        client.startTorrents(listOf(TEST_HASH))
        awaitTorrent { it.state != Torrent.State.STOPPED_DL && it.state != Torrent.State.CHECKING_RESUME_DATA }

        client.stopTorrents(listOf(TEST_HASH))
        awaitTorrent { it.state == Torrent.State.STOPPED_DL }
    }

    @Test
    fun testMainDataSyncingIsStoppedByDefault() = runTest {
        assertFalse(client.isSyncing)
    }

    @Test
    fun testMainDataSyncingIsStartedWithSubscribers() = runTest {
        client.observeMainData().test(timeout = TEST_TIMEOUT) {
            awaitItem()
            assertTrue(client.isSyncing)
        }
    }

    @Test
    fun testMainDataSyncingIsStoppedWithoutSubscribers() = runTest {
        turbineScope {
            val mainDataFlow = client.observeMainData().testIn(this, timeout = TEST_TIMEOUT)
            mainDataFlow.awaitItem()
            assertTrue(client.isSyncing)
            mainDataFlow.cancelAndIgnoreRemainingEvents()
            Default { delay(10) }
            assertFalse(client.isSyncing)
        }
    }

    @Test
    fun testMainDataEmitsFullUpdate() = runTest {
        client.observeMainData().test(timeout = TEST_TIMEOUT) {
            val mainData = awaitItem()
            assertTrue(mainData.fullUpdate)
            assertEquals(1, mainData.rid)
        }
    }

    @Test
    fun testMainDataThrowsAfterError() = runTest {
        client = QBittorrentClient(
            baseUrl = "http://localhost:9090",
            username = "aaa",
            password = "aaa",
            httpClient = httpClient
        )

        client.observeMainData().test(timeout = TEST_TIMEOUT) {
            val error = assertIs<QBittorrentException>(awaitError())
            assertEquals("Forbidden", error.message)
        }
    }

    @Test
    fun testTorrentFlowEmitsIfExisting() = runTest {
        client.addTorrent {
            urls.add(TEST_MAGNET_URL)
            skipChecking = true
            stopped = true
        }
        client.observeTorrent(TEST_HASH, waitIfMissing = false)
            .test(timeout = TEST_TIMEOUT) {
                val torrent = awaitItem()
                assertEquals(TEST_HASH, torrent.hash)
            }
    }

    @Test
    fun testTorrentFlowCompletesIfMissing() = runTest {
        client.observeTorrent(TEST_HASH, waitIfMissing = false)
            .test(timeout = TEST_TIMEOUT) {
                awaitComplete()
            }
    }

    @Test
    fun testTorrentFlowWaitsIfMissing() = runTest {
        turbineScope {
            val torrentFlow = client.observeTorrent(TEST_HASH, waitIfMissing = true)
                .testIn(this, timeout = 3.seconds)
            client.addTorrent { urls.add(TEST_MAGNET_URL) }

            val torrent = torrentFlow.awaitItem()
            assertEquals(TEST_HASH, torrent.hash)

            torrentFlow.cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testTorrentPeersFlow() = runTest {
        client.addTorrent {
            urls.add(TEST_MAGNET_URL)
            skipChecking = true
            dlLimit = 1
            upLimit = 1
            stopped = false
        }
        Default { delay(1.seconds) }
        // Nobody has this address, but qBittorrent lists it while it tries to connect
        client.addPeers(listOf(TEST_HASH), listOf("192.0.2.1:6881"))

        client.observeTorrentPeers(TEST_HASH).test(timeout = TEST_TIMEOUT) {
            var torrentPeers = awaitItem()
            assertEquals(1, torrentPeers.rid)
            while (torrentPeers.peers.isEmpty()) torrentPeers = awaitItem()

            // With internet, real peers can be there as well or instead
            assertTrue(torrentPeers.peers.values.all { it.ip.isNotBlank() })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testGetApplicationPreferences() = runTest {
        Default { delay(2.seconds) }
        val preferences = client.getPreferences()

        assertEquals("admin", preferences.webUiUsername)
        assertEquals(ProxyType.NONE, preferences.proxyType)
    }

    @Test
    fun testSetApplicationPreferences() = runTest {
        val testEncryption = TorrentEncryption.FORCE_ENCRYPTION_ON
        val testWebUiDomainList = listOf("localhost", "127.0.0.1")
        val testAddTrackers = listOf("http://localhost", "http://127.0.0.1")
        val testBannedIps = listOf("1.1.1.1", "8.8.8.8")

        // set various prefs
        client.setPreferences {
            set(QBittorrentPrefs::anonymousMode, true)
        }

        client.getPreferences().apply {
            assertTrue(anonymousMode)
        }

        // set all the prefs roughly to default
        client.setPreferences {
            set(QBittorrentPrefs::anonymousMode, false)
        }

        client.getPreferences().apply {
            assertFalse(anonymousMode)
        }

        Default { delay(2.seconds) }
    }

    @Test
    fun testApiKey() = runTest {
        val response = client.http.post("http://localhost:9090/api/v2/app/rotateAPIKey")
        // Since 5.2
        if (response.status.value == 404) return@runTest
        val apiKey = Json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("apiKey").jsonPrimitive.content

        val withKey = QBittorrentClient.withApiKey("http://localhost:9090", apiKey, httpClient = httpClient)
        withKey.login()
        assertEquals(client.getVersion(), withKey.getVersion())
        withKey.createTags(listOf("key"))
        withKey.deleteTags(listOf("key"))

        val wrong = QBittorrentClient.withApiKey("http://localhost:9090", "qbt_" + "a".repeat(28), httpClient = httpClient)
        val error = assertFailsWith<QBittorrentException> { wrong.login() }
        assertEquals(403, error.response?.status?.value)
    }

    @Test
    fun testTorrentContent() = runTest {
        val hash = addTestFile()
        val (video, text) = client.getTorrentFiles(hash)
        assertEquals("Test/Video.mkv", video.name)
        assertEquals(listOf(0, 1), video.pieceRange)
        assertEquals(20_000, video.size)
        assertEquals(1, client.getTorrentFiles(hash, listOf(1)).single().index)
        assertEquals(List(2) { PieceState.MISSING }, client.getPieceStates(hash))
        assertEquals(List(2) { "61".repeat(20) }, client.getPieceHashes(hash))
        assertEquals(16_384, client.getTorrentProperties(hash).pieceSize)
        assertEquals("http://127.0.0.1:1/seed", client.getWebseeds(hash).single().url.trimEnd('/'))

        client.setFilePriority(hash, listOf(text.index), 0)
        assertEquals(listOf(1, 0), client.getTorrentFiles(hash).map { it.priority })
        client.renameFile(hash, text.name, "Test/é & %20+.txt")
        awaitTrue { client.getTorrentFiles(hash)[1].name == "Test/é & %20+.txt" }
        client.renameFolder(hash, "Test", "Other")
        awaitTrue { client.getTorrentFiles(hash)[0].name == "Other/Video.mkv" }
    }

    @Test
    fun testTrackers() = runTest {
        val hash = addTestFile()
        val url = "http://127.0.0.1:1/announce?key=a%20b"
        suspend fun urls() = client.getTrackers(hash).orEmpty().map { it.url }.filter { it.startsWith("http") }.toSet()
        client.addTrackers(hash, listOf(url, "http://127.0.0.1:2/announce"))
        awaitTrue { urls() == setOf(url, "http://127.0.0.1:2/announce") }
        client.editTrackers(hash, "http://127.0.0.1:2/announce", "http://127.0.0.1:3/announce")
        awaitTrue { urls() == setOf(url, "http://127.0.0.1:3/announce") }
        client.removeTrackers(hash, listOf(url))
        awaitTrue { urls() == setOf("http://127.0.0.1:3/announce") }
        assertNull(client.getTrackers("0".repeat(40)))
    }

    @Test
    fun testCategoriesTagsAndLimits() = runTest {
        val hash = addTestFile()
        val hashes = listOf(hash)
        client.removeCategories(listOf("lib one", "lib two"))
        client.createCategory("lib one", "/downloads/one")
        client.editCategory("lib one", "/downloads/other")
        client.createCategory("lib two", "")
        val categories = client.getCategories().associate { it.name to it.savePath }
        assertEquals("/downloads/other", categories["lib one"])
        assertEquals("", categories["lib two"])
        client.setTorrentCategory(hashes, "lib two")
        client.addTorrentTags(hashes, listOf("lib a", "lib b"))
        client.removeTorrentTags(hashes, listOf("lib a"))
        client.setTorrentDownloadLimit(hashes, 2_048)
        client.setTorrentUploadLimit(hashes, 1_024)
        client.setTorrentName(hash, "Named é")
        client.setSuperSeeding(hashes, false)
        client.toggleSequentialDownload(hashes)
        client.toggleFirstLastPriority(hashes)
        awaitTrue {
            val torrent = client.getTorrents(hashes = hashes).single()
            torrent.category == "lib two" && torrent.tags == listOf("lib b") && torrent.name == "Named é" &&
                torrent.sequentialDownload && torrent.firstLastPiecePriority && torrent.isPrivate == true
        }
        assertEquals(mapOf(hash to 2_048L), client.getTorrentDownloadLimit(hashes))
        assertEquals(mapOf(hash to 1_024L), client.getTorrentUploadLimit(hashes))
        assertEquals(hash, client.getMainData().torrents.values.single { it.category == "lib two" }.hash)
        client.removeCategories(listOf("lib one", "lib two"))
        client.deleteTags(listOf("lib a", "lib b"))
        assertTrue(client.getTags().none { it.startsWith("lib") })
        awaitTrue { client.getTorrents(hashes = hashes).single().category.isEmpty() }
    }

    @Test
    fun testServerState() = runTest {
        assertTrue(client.getVersion().startsWith("v5."))
        assertTrue(client.getBuildInfo().libtorrent.isNotBlank())
        assertTrue(client.getDefaultSavePath().isNotBlank())
        // -1 until the folder for downloads exists
        assertNotEquals(0L, client.getMainData().serverState.freeSpace)
        client.getGlobalTransferInfo()
        client.getPeerLogs()
        val logs = client.getLogs(normal = false, info = false)
        assertTrue(logs.all { it.type == LogEntry.TYPE_WARNING || it.type == LogEntry.TYPE_CRITICAL })
        assertTrue(client.getLogs().isNotEmpty())
        client.setGlobalDownloadLimit(4_096)
        assertEquals(4_096, client.getGlobalDownloadLimit())
        client.setGlobalDownloadLimit(0)
        client.setGlobalUploadLimit(4_096)
        assertEquals(4_096, client.getGlobalUploadLimit())
        client.setGlobalUploadLimit(0)
        val mode = client.getSpeedLimitsMode()
        client.toggleSpeedLimitsMode()
        assertNotEquals(mode, client.getSpeedLimitsMode())
        client.toggleSpeedLimitsMode()
    }

    private suspend fun addTestFile(): String {
        client.addTorrent {
            rawTorrents["test.torrent"] = TEST_FILE.encodeToByteArray()
            stopped = true
        }
        awaitTrue { client.getTorrents().any { it.name == "Test" } }
        return client.getTorrents().single { it.name == "Test" }.hash.also { testFileHash = it }
    }

    private suspend fun awaitTorrent(condition: (Torrent) -> Boolean) = awaitTrue { condition(client.getTorrents().single()) }

    /** The server changes most things after its answer. */
    private suspend fun awaitTrue(condition: suspend () -> Boolean) {
        Default {
            withTimeout(TEST_TIMEOUT) {
                while (!condition()) delay(100)
            }
        }
    }

    private suspend fun deleteTorrents() {
        listOfNotNull(testFileHash, TEST_HASH).forEach { hash ->
            try {
                client.deleteTorrents(listOf(hash), deleteFiles = true)
            } catch (_: QBittorrentException) {
            }
        }
    }
}
