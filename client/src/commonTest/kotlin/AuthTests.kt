package qbittorrent

import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class AuthTests {

    @Test
    fun logsInOnceForAllRequests() = forEachVersion { server ->
        val client = server.client()

        List(5) { async { client.getApiVersion() } }.awaitAll()
        client.login()

        assertEquals(server.version.api, client.getApiVersion())
        assertEquals(1, server.loginCount)
    }

    @Test
    fun logsInAgainWhenTheSessionEnded() = forEachVersion { server ->
        val client = server.client()
        client.getApiVersion()

        server.endSession()

        List(3) { async { client.getApiVersion() } }.awaitAll()
        assertEquals(2, server.loginCount)
    }

    @Test
    fun repeatsAPostWithItsBodyAfterLoggingInAgain() = forEachVersion { server ->
        val client = server.client()
        client.getApiVersion()
        server.endSession()
        server.on("torrents/add") { FakeResponse("Ok.") }

        client.addTorrent { rawTorrents["a.torrent"] = "content".encodeToByteArray() }

        val (refused, accepted) = server.requestsTo("torrents/add")
        assertEquals("content", refused.files["a.torrent"])
        assertEquals("content", accepted.files["a.torrent"])
    }

    @Test
    fun wrongPasswordIsTriedOnlyOnce() = forEachVersion { server ->
        val client = server.client(password = "wrong")

        repeat(5) {
            val error = assertFailsWith<QBittorrentException> { client.getApiVersion() }
            assertEquals(403, error.response?.status?.value)
        }

        assertEquals(1, server.loginCount)
    }

    @Test
    fun loginReportsAWrongPasswordAndTriesAgain() = forEachVersion { server ->
        val client = server.client(password = "wrong")

        repeat(2) {
            val error = assertFailsWith<QBittorrentException> { client.login() }
            if (server.version.isAtLeast52) {
                assertEquals(HttpStatusCode.Unauthorized, error.response?.status)
            } else {
                assertEquals(HttpStatusCode.OK, error.response?.status)
                assertEquals("Fails.", error.message)
            }
        }

        assertEquals(2, server.loginCount)
    }

    @Test
    fun recoversWhenABanEnds() = forEachVersion { server ->
        val client = server.client()
        server.isBanned = true
        val error = assertFailsWith<QBittorrentException> { client.login() }
        assertEquals(HttpStatusCode.Forbidden, error.response?.status)

        server.isBanned = false

        assertEquals(server.version.api, client.getApiVersion())
    }

    @Test
    fun worksWithoutRequiredLogin() = forEachVersion { server ->
        server.isAuthNeeded = false

        assertEquals(server.version.api, server.client(password = "wrong").getApiVersion())
    }

    @Test
    fun doesNotRepeatARequestForever() = forEachVersion { server ->
        server.on("app/version") { FakeResponse("Forbidden", HttpStatusCode.Forbidden) }
        val client = server.client()
        client.login()

        assertFailsWith<QBittorrentException> { client.getVersion() }

        assertEquals(2, server.requestsTo("app/version").size)
    }

    @Test
    fun logoutEndsTheSessionAndTheNextRequestStartsANewOne() = forEachVersion { server ->
        val client = server.client()
        client.logout()
        assertEquals(0, server.requests.size)

        client.login()
        client.logout()
        assertEquals(1, server.requestsTo("auth/logout").size)

        assertEquals(server.version.api, client.getApiVersion())
        assertEquals(2, server.loginCount)
    }

    @Test
    fun otherServersAreNotTakenForALogin() = runTest {
        val engine = MockEngine { respond("<html>Welcome</html>") }
        val client = QBittorrentClient("http://localhost:8080", httpClient = HttpClient(engine))

        assertFailsWith<QBittorrentException> { client.login() }
    }

    @Test
    fun apiKeyNeedsNoLogin() = runTest {
        listOf(ServerVersion.V5_2, ServerVersion.V5_3).forEach { version ->
            val server = FakeServer(version, apiKey = "qbt_key")
            val client = server.apiKeyClient("qbt_key")

            client.login()
            assertEquals(version.api, client.getApiVersion())
            client.logout()

            assertEquals(listOf("app/webapiVersion", "app/webapiVersion"), server.requests.map { it.path })
        }
    }

    @Test
    fun wrongApiKeyIsAnError() = runTest {
        val server = FakeServer(ServerVersion.V5_3, apiKey = "qbt_key")

        assertFailsWith<QBittorrentException> { server.apiKeyClient("other").login() }

        assertEquals(0, server.loginCount)
    }

    @Test
    fun apiKeyIsNotSentToOtherServers() = runTest {
        val sentTo = mutableMapOf<String, String?>()
        val engine = MockEngine { request ->
            sentTo[request.url.host] = request.headers[HttpHeaders.Authorization]
            if (request.url.host == "localhost") {
                respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://example.org/"))
            } else {
                respond("2.16.2")
            }
        }

        QBittorrentClient.withApiKey("http://localhost:8080", "qbt_key", httpClient = HttpClient(engine)).getApiVersion()

        assertEquals(mapOf("localhost" to "Bearer qbt_key", "example.org" to null), sentTo)
    }

    @Test
    fun trailingSlashInTheUrlIsIgnored() = forEachVersion { server ->
        assertEquals(server.version.api, server.client(baseUrl = "localhost:8080/").getApiVersion())
        assertEquals("app/webapiVersion", server.requests.last().path)
    }

    @Test
    fun unreachableServerIsReportedWithItsCause() = runTest {
        val engine = MockEngine { throw IllegalStateException("no connection") }
        val client = QBittorrentClient("http://localhost:8080", httpClient = HttpClient(engine))

        val loginError = assertFailsWith<QBittorrentException> { client.login() }
        val requestError = assertFailsWith<QBittorrentException> { client.getApiVersion() }

        assertNull(loginError.response)
        assertEquals("no connection", loginError.cause?.message)
        assertEquals("no connection", requestError.cause?.message)
    }

    @Test
    fun timeoutOfTheCallerIsNotAnError() = runTest {
        val engine = MockEngine {
            delay(1000.milliseconds)
            respond("")
        }
        val client = QBittorrentClient("http://localhost:8080", httpClient = HttpClient(engine))

        assertNull(withTimeoutOrNull(10.milliseconds) { client.getApiVersion() })
    }
}

fun forEachVersion(test: suspend kotlinx.coroutines.CoroutineScope.(FakeServer) -> Unit) = runTest {
    ServerVersion.entries.forEach { test(FakeServer(it)) }
}
