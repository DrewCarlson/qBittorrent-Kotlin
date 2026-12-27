package qbittorrent

import app.cash.turbine.test
import app.cash.turbine.turbineScope
import io.ktor.client.*
import io.ktor.client.plugins.logging.*
import kotlinx.coroutines.*
import kotlinx.coroutines.Dispatchers.Default
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import qbittorrent.models.*
import qbittorrent.models.preferences.ProxyType
import qbittorrent.models.preferences.TorrentEncryption
import kotlin.test.*
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

const val TEST_MAGNET_URL =
    "magnet:?xt=urn:btih:3WBFL3G4PSSV7MF37AJSHWDQMLNR63I4&dn=Big%20Buck%20Bunny&tr=udp%3A%2F%2Ftracker.leechers-paradise.org%3A6969"
const val TEST_HASH = "dd8255ecdc7ca55fb0bbf81323d87062db1f6d1c"

expect val isWindows: Boolean

val TEST_TIMEOUT = 10.seconds

/**
 * Runs against a real server, see the README. Enabled with `-PserverTests=true`.
 */
class QBittorrentClientTests {

    private lateinit var httpClient: HttpClient
    private lateinit var client: QBittorrentClient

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
        Default { delay(1.seconds) }
        assertNotEquals(Torrent.State.STOPPED_DL, client.getTorrents().single().state)

        client.stopTorrents(listOf(TEST_HASH))
        Default { delay(1.seconds) }
        assertEquals(Torrent.State.STOPPED_DL, client.getTorrents().single().state)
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
        }

        Default { delay(5.seconds) }

        client.observeTorrentPeers(TEST_HASH).test(timeout = TEST_TIMEOUT) {
            val torrentPeers = awaitItem()

            assertEquals(1, torrentPeers.rid)
            assertTrue(torrentPeers.peers.isNotEmpty(), "Expected peers list to have at least one value.")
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

    private suspend fun deleteTorrents() {
        runCatching { client.deleteTorrents(listOf(TEST_HASH), deleteFiles = true) }
    }
}
