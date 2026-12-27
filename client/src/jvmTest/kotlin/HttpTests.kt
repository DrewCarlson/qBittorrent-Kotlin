package qbittorrent

import com.sun.net.httpserver.HttpServer
import io.ktor.client.*
import io.ktor.client.engine.cio.*
import kotlinx.coroutines.runBlocking
import qbittorrent.models.AddTorrentResult
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The parts that depend on a real connection: cookies and sending a request again. */
class HttpTests {

    @Test
    fun uploadIsRepeatedWithTheNewSession() {
        var session = 0
        val uploads = mutableListOf<Pair<String?, String>>()
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/api/v2/auth/login") { exchange ->
            exchange.requestBody.readAllBytes()
            session++
            exchange.responseHeaders.add(
                "Set-Cookie",
                "QBT_SID_8080=a+/$session==; expires=Fri, 01-Jan-2100 00:00:00 GMT; HttpOnly; SameSite=Lax; path=/",
            )
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.createContext("/api/v2/torrents/add") { exchange ->
            val cookie = exchange.requestHeaders.getFirst("Cookie")
            uploads += cookie to exchange.requestBody.readAllBytes().decodeToString()
            // The first session has ended
            val (status, body) = if (cookie == "QBT_SID_8080=a+/2==") 200 to "Ok." else 403 to "Forbidden"
            exchange.sendResponseHeaders(status, body.length.toLong())
            exchange.responseBody.use { it.write(body.encodeToByteArray()) }
        }
        server.start()

        try {
            HttpClient(CIO).use { httpClient ->
                val client = QBittorrentClient("http://127.0.0.1:${server.address.port}", httpClient = httpClient)
                val result = runBlocking {
                    client.login()
                    client.addTorrent { rawTorrents["a.torrent"] = "content".encodeToByteArray() }
                }

                assertEquals(AddTorrentResult.Status.ADDED, result.status)
                assertEquals(listOf<String?>("QBT_SID_8080=a+/1==", "QBT_SID_8080=a+/2=="), uploads.map { it.first })
                assertTrue(uploads.all { "content" in it.second && "filename=a.torrent" in it.second })
            }
        } finally {
            server.stop(0)
        }
    }
}
