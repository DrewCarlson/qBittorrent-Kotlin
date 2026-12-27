package qbittorrent

import app.cash.turbine.test
import io.ktor.client.*
import io.ktor.http.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.isActive
import qbittorrent.models.MainData
import qbittorrent.models.Torrent
import kotlin.test.*

class SyncTests {

    private fun fullUpdate(rid: Int, vararg hashes: String, tags: String = """["one"]"""): String {
        val torrents = hashes.joinToString(",", "{", "}") { """"$it":{${torrentFieldsJson(it)}}""" }
        return """{"rid":$rid,"full_update":true,"torrents":$torrents,"tags":$tags,
            "categories":{"movies":{"name":"movies","savePath":""}},"server_state":$SERVER_STATE}"""
    }

    /** Answers the requests one after the other and repeats the last answer, with nothing changed. */
    private fun FakeServer.answerSync(vararg responses: FakeResponse) {
        var next = 0
        on("sync/maindata") {
            responses.getOrNull(next++) ?: jsonResponse("""{"rid":$next}""")
        }
    }

    private suspend fun QBittorrentClient.awaitMainData(condition: (MainData) -> Boolean) = observeMainData().first(condition)

    @Test
    fun changesAreAddedToTheFirstUpdate() = forEachVersion { server ->
        server.answerSync(
            jsonResponse(fullUpdate(1, "a", "b")),
            jsonResponse(
                """{"rid":2,"torrents":{"a":{"state":"uploading"},"c":{${torrentFieldsJson("c")}}},"torrents_removed":["b"],
                    "tags":["two"],"server_state":{"dl_info_speed":7}}"""
            ),
        )
        val client = server.client()

        client.observeMainData().test {
            val first = awaitItem()
            assertTrue(first.fullUpdate)
            assertEquals(setOf("a", "b"), first.torrents.keys)

            val second = awaitItem()
            assertFalse(second.fullUpdate)
            assertEquals(setOf("a", "c"), second.torrents.keys)
            assertEquals(Torrent.State.UPLOADING, second.torrents["a"]?.state)
            assertEquals("Movie", second.torrents["a"]?.name)
            assertEquals(listOf("b"), second.torrentsRemoved)
            assertEquals(listOf("one", "two"), second.tags)
            assertEquals(7, second.serverState.dlInfoSpeed)
            assertEquals(3, second.serverState.dhtNodes)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun theReceivedIdIsConfirmed() = forEachVersion { server ->
        server.answerSync(jsonResponse(fullUpdate(41, "a")), jsonResponse("""{"rid":42}"""), jsonResponse("""{"rid":43}"""))

        server.client().awaitMainData { it.rid == 43L }

        assertEquals(listOf<String?>("0", "41", "42"), server.requestsTo("sync/maindata").take(3).map { it.params["rid"] })
    }

    @Test
    fun fullUpdateReplacesEverything() = forEachVersion { server ->
        server.answerSync(
            jsonResponse(fullUpdate(5, "a", "b")),
            jsonResponse(fullUpdate(1, "b", tags = """["two"]""")),
        )

        val data = server.client().awaitMainData { it.rid == 1L }

        assertEquals(setOf("b"), data.torrents.keys)
        assertEquals(listOf("a"), data.torrentsRemoved)
        assertEquals(listOf("two"), data.tags)
        assertEquals(listOf("one"), data.tagsRemoved)
    }

    @Test
    fun observedTorrentEndsWhenAFullUpdateNoLongerHasIt() = forEachVersion { server ->
        server.answerSync(jsonResponse(fullUpdate(5, "a", "b")), jsonResponse(fullUpdate(1, "b")))

        val torrents = server.client().observeTorrent("a", waitIfMissing = true).toList()

        assertEquals(listOf("a"), torrents.map { it.hash })
    }

    @Test
    fun answerThatCannotBeReadReachesTheCollectorAndLaterOnesStartOver() = forEachVersion { server ->
        server.answerSync(
            jsonResponse(fullUpdate(1, "a")),
            jsonResponse("""{"rid":2,"torrents":{"a":{"size":"big"}}}"""),
            jsonResponse(fullUpdate(3, "b")),
        )
        val client = server.client()

        client.observeMainData().test {
            assertEquals(1, awaitItem().rid)
            assertIs<QBittorrentException>(awaitError())
        }

        assertEquals(setOf("b"), client.awaitMainData { true }.torrents.keys)
        assertEquals("0", server.requestsTo("sync/maindata")[2].params["rid"])
    }

    @Test
    fun errorOfTheServerReachesAllCollectors() = forEachVersion { server ->
        server.answerSync(
            jsonResponse(fullUpdate(1, "a")),
            FakeResponse("broken", HttpStatusCode.InternalServerError),
            jsonResponse("""{"rid":2}"""),
        )
        val client = server.client()

        client.observeMainData().test {
            client.observeMainData().test {
                skipItems(1)
                assertEquals("broken", awaitError().message)
            }
            skipItems(1)
            assertEquals("broken", awaitError().message)
        }

        // Nothing was lost, the server continues with what it hasn't sent
        assertEquals(setOf("a"), client.awaitMainData { it.rid == 2L }.torrents.keys)
        assertEquals("1", server.requestsTo("sync/maindata")[2].params["rid"])
    }

    @Test
    fun singleRequestsNeverReturnOlderData() = forEachVersion { server ->
        val free = ArrayDeque(listOf(100, 90, 80))
        server.on("sync/maindata") {
            jsonResponse(fullUpdate(1, "a").replace("\"free_space_on_disk\":100", "\"free_space_on_disk\":${free.removeFirst()}"))
        }
        val client = server.client()

        assertEquals(listOf(100L, 90L, 80L), List(3) { client.getMainData().serverState.freeSpace })

        assertEquals(List(3) { "0" }, server.requestsTo("sync/maindata").map { it.params["rid"] })
        server.on("sync/maindata") { jsonResponse("[]") }
        assertFailsWith<QBittorrentException> { client.getMainData() }
    }

    @Test
    fun closedClientLeavesNothingBehind() = forEachVersion { server ->
        server.on("sync/maindata") { jsonResponse(fullUpdate(1, "a")) }
        val http = HttpClient(server.engine)
        val client = QBittorrentClient("http://localhost:8080", httpClient = http)
        client.awaitMainData { true }
        val job = client.http.coroutineContext[Job]!!

        client.close()

        job.join()
        // The engine is still there for others
        assertTrue(http.isActive)
        assertEquals(setOf("a"), server.client().getMainData().torrents.keys)
    }

    @Test
    fun peersAreObserved() = forEachVersion { server ->
        var rid = 0
        server.on("sync/torrentPeers") {
            rid++
            if (rid == 1) {
                jsonResponse(
                    """{"rid":1,"full_update":true,"show_flags":false,"peers":{"127.0.0.1:1":{"ip":"127.0.0.1","port":1,
                        "client":"x","country":null,"country_code":null},"b32.i2p":{"client":"y","i2p_dest":"b32.i2p"}}}"""
                )
            } else {
                jsonResponse("""{"rid":$rid,"peers_removed":["127.0.0.1:1"]}""")
            }
        }

        server.client().observeTorrentPeers("ABC").test {
            assertEquals(setOf("127.0.0.1:1", "b32.i2p"), awaitItem().peers.keys)
            assertEquals(setOf("b32.i2p"), awaitItem().peers.keys)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals("abc", server.requestsTo("sync/torrentPeers").first().params["hash"])
    }
}

/** The size doesn't fit into 32 bits, which happens on busy servers. */
private const val SERVER_STATE = """{"alltime_dl":1,"alltime_ul":1,"average_time_queue":0,"connection_status":"connected",
    "dht_nodes":3,"dl_info_data":0,"dl_info_speed":0,"dl_rate_limit":0,"free_space_on_disk":100,"global_ratio":"1.00",
    "queued_io_jobs":0,"queueing":true,"read_cache_hits":"0","read_cache_overload":"0","refresh_interval":1500,
    "total_buffers_size":0,"total_peer_connections":0,"total_queued_size":5000000000,"total_wasted_session":0,
    "up_info_data":0,"up_info_speed":0,"up_rate_limit":0,"use_alt_speed_limits":false,"write_cache_overload":"0",
    "last_external_address_v4":""}"""
