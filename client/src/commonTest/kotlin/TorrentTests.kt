package qbittorrent

import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import qbittorrent.models.*
import qbittorrent.models.AddTorrentResult.Status
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val HASH = "0123456789abcdef0123456789abcdef01234567"

class TorrentTests {

    @Test
    fun addSendsTheNamesOfVersion5() = forEachVersion { server ->
        server.on("torrents/add") { FakeResponse("Ok.") }

        server.client().addTorrent {
            urls += "magnet:?xt=urn:btih:$HASH"
            urls += "http://localhost/a.torrent"
            savepath = "/downloads"
            category = "movies"
            tags += listOf("one", "two")
            skipChecking = true
            stopped = true
            autoTMM = false
            contentLayout = ContentLayout.NO_SUBFOLDER
            stopCondition = StopCondition.METADATA_RECEIVED
            downloadPath = "/incomplete"
            ratioLimit = 1.5f
            seedingTimeLimit = 48.hours
            inactiveSeedingTimeLimit = 90.seconds
            shareLimitAction = ShareLimitAction.STOP
            shareLimitsMode = ShareLimitsMode.MATCH_ANY
        }

        val expected = mapOf(
            "urls" to "magnet:?xt=urn:btih:$HASH\nhttp://localhost/a.torrent",
            "savepath" to "/downloads",
            "category" to "movies",
            "tags" to "one,two",
            "skip_checking" to "true",
            "seedMode" to "true",
            "stopped" to "true",
            "autoTMM" to "false",
            "contentLayout" to "NoSubfolder",
            "stopCondition" to "MetadataReceived",
            "downloadPath" to "/incomplete",
            "useDownloadPath" to "true",
            "ratioLimit" to "1.5",
            "seedingTimeLimit" to "2880",
            "inactiveSeedingTimeLimit" to "2",
            "shareLimitAction" to "Stop",
            "shareLimitsMode" to "MatchAny",
        )
        assertEquals(expected, server.requestsTo("torrents/add").single().params)
    }

    @Test
    fun addSendsNoLimitAsMinusOne() = forEachVersion { server ->
        server.on("torrents/add") { FakeResponse("Ok.") }

        server.client().addTorrent {
            urls += "magnet:?xt=urn:btih:$HASH"
            ratioLimit = ShareLimits.NO_RATIO_LIMIT
            seedingTimeLimit = ShareLimits.NO_TIME_LIMIT
            inactiveSeedingTimeLimit = ShareLimits.NO_TIME_LIMIT
        }

        val params = server.requests.last().params
        assertEquals(-1f, params["ratioLimit"]?.toFloat())
        assertEquals("-1", params["seedingTimeLimit"])
        assertEquals("-1", params["inactiveSeedingTimeLimit"])
    }

    @Test
    @Suppress("DEPRECATION")
    fun addTranslatesTheOldOptions() = forEachVersion { server ->
        server.on("torrents/add") { FakeResponse("Ok.") }

        server.client().addTorrent {
            urls += "magnet:?xt=urn:btih:$HASH"
            paused = true
            rootFolder = false
        }

        val params = server.requests.last().params
        assertEquals("true", params["stopped"])
        assertEquals("NoSubfolder", params["contentLayout"])
        assertFalse("paused" in params)
    }

    @Test
    fun addReportsTheAnswerOf50And51() = runTest {
        listOf(ServerVersion.V5_0, ServerVersion.V5_1).forEach { version ->
            val server = FakeServer(version)
            val client = server.client()

            server.on("torrents/add") { FakeResponse("Ok.") }
            assertEquals(AddTorrentResult(Status.ADDED), client.addTorrent { urls += "magnet:?xt=urn:btih:$HASH" })
            assertEquals(AddTorrentResult(Status.PENDING), client.addTorrent { urls += "http://localhost/a.torrent" })
            assertEquals(AddTorrentResult(Status.ADDED), client.addTorrent { rawTorrents["a.torrent"] = byteArrayOf(1) })

            server.on("torrents/add") { FakeResponse("Fails.") }
            assertEquals(AddTorrentResult(Status.REFUSED), client.addTorrent { urls += "magnet:?xt=urn:btih:$HASH" })
        }
    }

    @Test
    fun addReportsTheAnswerSince52() = runTest {
        listOf(ServerVersion.V5_2, ServerVersion.V5_3).forEach { version ->
            val server = FakeServer(version)
            val client = server.client()

            server.on("torrents/add") {
                jsonResponse("""{"added_torrent_ids":["$HASH"],"failure_count":1,"pending_count":0,"success_count":1}""")
            }
            assertEquals(
                AddTorrentResult(Status.ADDED, listOf(HASH), addedCount = 1, pendingCount = 0, refusedCount = 1),
                client.addTorrent { urls += listOf("magnet:?xt=urn:btih:$HASH", "bad") },
            )

            server.on("torrents/add") {
                jsonResponse(
                    """{"added_torrent_ids":[],"failure_count":0,"pending_count":1,"success_count":0}""",
                    HttpStatusCode.Accepted,
                )
            }
            assertEquals(
                AddTorrentResult(Status.PENDING, addedCount = 0, pendingCount = 1, refusedCount = 0),
                client.addTorrent { urls += "http://localhost/a.torrent" },
            )

            server.on("torrents/add") { FakeResponse("Conflict", HttpStatusCode.Conflict) }
            assertEquals(
                AddTorrentResult(Status.REFUSED, addedCount = 0, pendingCount = 0, refusedCount = 1),
                client.addTorrent { urls += "magnet:?xt=urn:btih:$HASH" },
            )
        }
    }

    @Test
    fun invalidTorrentFileIsAnError() = forEachVersion { server ->
        server.on("torrents/add") { FakeResponse("not a valid torrent file", HttpStatusCode.UnsupportedMediaType) }

        val error = assertFailsWith<QBittorrentException> {
            server.client().addTorrent { rawTorrents["a.torrent"] = byteArrayOf(1) }
        }

        assertEquals(HttpStatusCode.UnsupportedMediaType, error.response?.status)
    }

    @Test
    fun listsTorrentsWithTheFieldsOfVersion5() = forEachVersion { server ->
        server.on("torrents/info") { jsonResponse("[${torrentJson(HASH)}]") }

        val torrent = server.client().getTorrents(category = "movies", tag = "one", hashes = listOf(HASH)).single()

        val params = server.requests.last().params
        assertEquals("movies", params["category"])
        assertEquals("one", params["tag"])
        assertEquals(HASH, params["hashes"])
        assertEquals(HASH, torrent.hash)
        assertEquals(HASH, torrent.infohashV1)
        assertEquals("", torrent.infohashV2)
        assertEquals("/downloads/Movie", torrent.rootPath)
        assertEquals("/incomplete", torrent.downloadPath)
        assertTrue(torrent.hasMetadata)
        assertEquals(true, torrent.isPrivate)
        assertEquals(listOf("one", "two words", "three"), torrent.tags)
        assertEquals(-2, torrent.inactiveSeedingTimeLimit)
        assertEquals(Torrent.State.STALLED_DL, torrent.state)
    }

    @Test
    fun torrentWithoutMetadataAndWithUnknownStateIsRead() = forEachVersion { server ->
        server.on("torrents/info") {
            jsonResponse("[${torrentJson(HASH, state = "dreaming", isPrivate = "null", hasMetadata = false)},${torrentJson("b")}]")
        }

        val (first, second) = server.client().getTorrents()

        assertEquals(Torrent.State.UNKNOWN, first.state)
        assertNull(first.isPrivate)
        assertFalse(first.hasMetadata)
        assertEquals(Torrent.State.STALLED_DL, second.state)
    }

    @Test
    @Suppress("DEPRECATION")
    fun filtersUseTheNamesOfVersion5() = forEachVersion { server ->
        server.on("torrents/info") { jsonResponse("[]") }
        val client = server.client()

        val filters = listOf(TorrentFilter.PAUSED, TorrentFilter.RESUMED, TorrentFilter.STOPPED, TorrentFilter.STALLED_UPLOADING)
        filters.forEach { client.getTorrents(filter = it) }

        val sent = server.requestsTo("torrents/info").map { it.params["filter"] }
        assertEquals(listOf<String?>("stopped", "running", "stopped", "stalled_uploading"), sent)
    }

    @Test
    @Suppress("DEPRECATION")
    fun changesAreAccepted() = forEachVersion { server ->
        server.on("torrents/files") {
            jsonResponse(
                """[{"index":0,"name":"Movie/a.mkv","size":5,"progress":0,"priority":1,"is_seed":false,
                    "piece_range":[0,1],"availability":0}]"""
            )
        }
        val client = server.client()
        val hashes = listOf("a", "b")

        client.stopTorrents(hashes)
        assertEquals("torrents/stop" to "a|b", server.requests.last().let { it.path to it.params["hashes"] })
        client.startTorrents(hashes)
        assertEquals("torrents/start" to "a|b", server.requests.last().let { it.path to it.params["hashes"] })
        client.pauseTorrents(hashes)
        assertEquals("torrents/stop", server.requests.last().path)
        client.resumeTorrents(hashes)
        assertEquals("torrents/start", server.requests.last().path)

        client.renameFile(HASH, "Movie/a.mkv", "Movie/b.mkv")
        client.renameFile(HASH, 0, "c.mkv")
        assertEquals("Movie/a.mkv" to "Movie/c.mkv", server.requests.last().params.let { it["oldPath"] to it["newPath"] })
        client.renameFolder(HASH, "Movie", "Film")
        client.removeCategories(listOf("a", "b"))
        assertEquals("a\nb", server.requests.last().params["categories"])
        client.setTorrentDownloadLimit(hashes, 1024)
        client.setAutoTorrentManagement(hashes, true)
        client.setFilePriority(HASH, listOf(0, 2), 0)
        assertEquals("0|2", server.requests.last().params["id"])
        client.deleteTorrents(hashes, deleteFiles = true)
        client.editTrackers(HASH, "http://localhost/old", "http://localhost/new")

        client.recheckTorrents(hashes)
        client.reannounceTorrents(hashes)
        client.toggleSequentialDownload(hashes)
        client.toggleFirstLastPriority(hashes)
        client.addPeers(hashes, listOf("127.0.0.1:1"))
        client.banPeers(listOf("127.0.0.1:1"))
        client.toggleSpeedLimitsMode()
        client.setGlobalDownloadLimit(1)
        client.setGlobalUploadLimit(1)
        client.shutdown()
    }

    @Test
    fun removeTrackersSendsEncodedUrlsInBothForms() = forEachVersion { server ->
        server.client().removeTrackers(HASH, listOf("http://localhost/a%2Fb", "http://localhost/c"))

        assertEquals(
            "http://localhost/a%2Fb|http://localhost/c|http://localhost/a%252Fb",
            server.requests.last().params["urls"],
        )
    }

    @Test
    fun shareLimitsAreAccepted() = forEachVersion { server ->
        val client = server.client()

        client.setTorrentShareLimits(listOf(HASH), ratioLimit = 2f, seedingTimeLimit = 90.minutes)
        var params = server.requests.last().params
        assertEquals("90", params["seedingTimeLimit"])
        assertEquals("-2", params["inactiveSeedingTimeLimit"])
        assertEquals("Default", params["shareLimitAction"])
        assertEquals("Default", params["shareLimitsMode"])

        client.setTorrentShareLimits(
            listOf(HASH),
            seedingTimeLimit = QBittorrentClient.SEEDING_LIMIT_NONE.seconds,
            inactiveSeedingTimeLimit = QBittorrentClient.SEEDING_LIMIT_GLOBAL.seconds,
            action = ShareLimitAction.REMOVE_WITH_CONTENT,
        )
        params = server.requests.last().params
        assertEquals(-2f, params["ratioLimit"]?.toFloat())
        assertEquals("-1", params["seedingTimeLimit"])
        assertEquals("-2", params["inactiveSeedingTimeLimit"])
        assertEquals("RemoveWithContent", params["shareLimitAction"])
    }

    @Test
    fun trackersWithProblemsAreRead() = forEachVersion { server ->
        val statuses = listOf(0, 1, 2, 3, 4, 5, 6, 99)
        server.on("torrents/trackers") {
            jsonResponse(
                statuses.joinToString(",", "[", "]") {
                    """{"url":"http://localhost/$it","tier":0,"status":$it,"msg":"","num_peers":0,"num_seeds":0,
                        "num_leeches":0,"num_downloaded":0,"updating":false,"endpoints":[]}"""
                }
            )
        }

        val trackers = assertNotNull(server.client().getTrackers(HASH))

        assertEquals(
            listOf(
                TrackerStatus.DISABLED,
                TrackerStatus.NOT_CONTACTED,
                TrackerStatus.WORKING,
                TrackerStatus.UPDATING,
                TrackerStatus.NOT_WORKING,
                TrackerStatus.TRACKER_ERROR,
                TrackerStatus.UNREACHABLE,
                TrackerStatus.UNKNOWN,
            ),
            trackers.map { it.status },
        )
    }

    @Test
    fun trackersOfAMissingTorrentAreNull() = forEachVersion { server ->
        assertNull(server.client().getTrackers(HASH))
    }

    @Test
    fun categoriesTagsAndPiecesAreRead() = forEachVersion { server ->
        server.on("torrents/categories") {
            jsonResponse(
                """{"a":{"name":"a","savePath":"/a"},"b":{"name":"b","savePath":"","download_path":null},
                    "c":{"name":"c","savePath":"","download_path":false},"d":{"name":"d","savePath":"","download_path":"/d"}}"""
            )
        }
        server.on("torrents/tags") { jsonResponse("""["one","two words"]""") }
        server.on("torrents/pieceStates") { jsonResponse("[0,1,2]") }
        val client = server.client()

        assertEquals(listOf(null, null, null, "/d"), client.getCategories().map { it.downloadPath })
        assertEquals(listOf("one", "two words"), client.getTags())
        assertEquals(PieceState.entries, client.getPieceStates(HASH))
    }

    @Test
    fun answerThatCannotBeReadIsAQBittorrentException() = forEachVersion { server ->
        server.on("torrents/info") { jsonResponse("""[{"hash":"a"}]""") }

        val error = assertFailsWith<QBittorrentException> { server.client().getTorrents() }

        assertNull(error.response)
        assertNotNull(error.cause)
    }
}

/** What qBittorrent sends for a torrent in the list. */
fun torrentJson(
    hash: String,
    name: String = "Movie",
    state: String = "stalledDL",
    isPrivate: String = "true",
    hasMetadata: Boolean = true,
) = """{"hash":"$hash",${torrentFieldsJson(hash, name, state, isPrivate, hasMetadata)}}"""

/** The fields without the hash, which is only a key in the sync data. */
fun torrentFieldsJson(
    hash: String,
    name: String = "Movie",
    state: String = "stalledDL",
    isPrivate: String = "true",
    hasMetadata: Boolean = true,
) = """
    "infohash_v1":"$hash","infohash_v2":"","name":"$name","magnet_uri":"magnet:?xt=urn:btih:$hash","size":100,
    "progress":0.5,"dlspeed":0,"upspeed":0,"priority":1,"num_seeds":0,"num_complete":3,"num_leechs":0,"num_incomplete":1,
    "state":"$state","eta":8640000,"seq_dl":false,"f_l_piece_prio":false,"category":"movies",
    "tags":"one, two words, three","super_seeding":false,"force_start":false,"save_path":"/downloads",
    "download_path":"/incomplete","content_path":"/incomplete/Movie","root_path":"/downloads/Movie","added_on":1766800000,
    "completion_on":-1,"tracker":"","trackers_count":1,"dl_limit":0,"up_limit":0,"downloaded":50,"uploaded":0,
    "downloaded_session":50,"uploaded_session":0,"amount_left":50,"completed":50,"max_ratio":-1,"max_seeding_time":-1,
    "max_inactive_seeding_time":-1,"ratio":0,"ratio_limit":-2,"popularity":0,"seeding_time_limit":-2,
    "inactive_seeding_time_limit":-2,"seen_complete":-1,"auto_tmm":false,"time_active":60,"seeding_time":0,
    "last_activity":1766800000,"availability":0.5,"reannounce":0,"comment":"","private":$isPrivate,"total_size":100,
    "has_metadata":$hasMetadata
""".trimIndent()
