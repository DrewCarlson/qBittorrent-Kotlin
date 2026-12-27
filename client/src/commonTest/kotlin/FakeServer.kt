package qbittorrent

import io.ktor.client.*
import io.ktor.client.engine.mock.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.http.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

enum class ServerVersion(val api: String, val sessionCookie: String) {
    V5_0("2.11.2", "SID"),
    V5_1("2.11.4", "SID"),
    V5_2("2.15.1", "QBT_SID_8080"),
    V5_3("2.16.2", "QBT_SID_8080"),
    ;

    /** Statuses instead of "Ok." and "Fails.", JSON for added torrents, API keys */
    val isAtLeast52: Boolean get() = this >= V5_2
}

class FakeRequest(
    val method: HttpMethod,
    val path: String,
    val headers: Headers,
    /** Query parameters of a GET and form fields of a POST, the server doesn't mix them either */
    val params: Map<String, String>,
    val files: Map<String, String>,
)

class FakeResponse(val body: String, val status: HttpStatusCode = HttpStatusCode.OK, val isJson: Boolean = false)

fun jsonResponse(body: String, status: HttpStatusCode = HttpStatusCode.OK) = FakeResponse(body, status, isJson = true)

/**
 * Answers like the Web API of the given version: sessions, allowed methods, required parameters and statuses.
 * Tests add the content of the endpoints with [on].
 */
class FakeServer(
    val version: ServerVersion,
    private val username: String = "admin",
    private val password: String = "adminadmin",
    private val apiKey: String? = null,
) {
    val requests = mutableListOf<FakeRequest>()
    var isBanned = false
    var isAuthNeeded = true

    val loginCount: Int get() = requests.count { it.path == "auth/login" }

    private var sessionId: String? = null
    private var sessionCount = 0
    private val handlers = mutableMapOf<String, (FakeRequest) -> FakeResponse>()

    val engine = MockEngine { data ->
        val request = data.toFakeRequest()
        requests += request
        val hadSession = hasSession(request)
        val response = if (request.path == "auth/login") logIn(request, hadSession) else answer(request, hadSession)
        val contentType = if (response.isJson) ContentType.Application.Json else ContentType.Text.Plain
        respond(
            content = response.body,
            status = response.status,
            headers = headers {
                append(HttpHeaders.ContentType, contentType.toString())
                if (request.path == "auth/login" && response.status.isSuccess() && response.body != "Fails.") {
                    val expires = if (version.isAtLeast52) "; expires=Fri, 01-Jan-2100 00:00:00 GMT" else ""
                    append(HttpHeaders.SetCookie, "${version.sessionCookie}=$sessionId; HttpOnly; SameSite=Strict$expires; path=/")
                }
            }
        )
    }

    init {
        on("app/webapiVersion") { FakeResponse(version.api) }
    }

    fun on(path: String, handler: (FakeRequest) -> FakeResponse) {
        handlers[path] = handler
    }

    fun endSession() {
        sessionId = null
    }

    fun client(
        username: String = "admin",
        password: String = "adminadmin",
        baseUrl: String = "http://localhost:8080",
        syncInterval: Duration = 20.milliseconds,
    ) = QBittorrentClient(baseUrl, username, password, syncInterval, HttpClient(engine))

    fun apiKeyClient(apiKey: String) = QBittorrentClient.withApiKey("http://localhost:8080", apiKey, httpClient = HttpClient(engine))

    fun requestsTo(path: String): List<FakeRequest> = requests.filter { it.path == path }

    private fun hasSession(request: FakeRequest): Boolean {
        val authorization = request.headers[HttpHeaders.Authorization]
        if (version.isAtLeast52 && authorization != null) {
            return apiKey != null && authorization == "Bearer $apiKey"
        }
        val cookies = request.headers[HttpHeaders.Cookie]?.split("; ").orEmpty()
        return !isAuthNeeded || (sessionId != null && "${version.sessionCookie}=$sessionId" in cookies)
    }

    private fun logIn(request: FakeRequest, hadSession: Boolean): FakeResponse {
        val success = if (version.isAtLeast52) FakeResponse("", HttpStatusCode.NoContent) else FakeResponse("Ok.")
        return when {
            request.method != HttpMethod.Post -> FakeResponse("Method Not Allowed", HttpStatusCode.MethodNotAllowed)
            hadSession && sessionId != null -> success
            isBanned -> FakeResponse("Your IP address has been banned", HttpStatusCode.Forbidden)
            !isAuthNeeded || (request.params["username"] == username && request.params["password"] == password) -> {
                // Real IDs are base64 too, which breaks if a client encodes the cookie
                sessionId = "a+b/c${++sessionCount}=="
                success
            }
            version.isAtLeast52 -> FakeResponse("Unauthorized", HttpStatusCode.Unauthorized)
            else -> FakeResponse("Fails.")
        }
    }

    private fun answer(request: FakeRequest, hasSession: Boolean): FakeResponse {
        if (!hasSession) return FakeResponse("Forbidden", HttpStatusCode.Forbidden)
        val requiredParams = postParams(version)[request.path]
        if (request.path == "torrents/add" || requiredParams != null) {
            if (request.method != HttpMethod.Post) {
                return FakeResponse("Method Not Allowed", HttpStatusCode.MethodNotAllowed)
            }
            if (requiredParams.orEmpty().any { it !in request.params }) {
                return FakeResponse("Bad Request", HttpStatusCode.BadRequest)
            }
        }
        if (request.path == "auth/logout") endSession()
        val default = if (version.isAtLeast52) FakeResponse("", HttpStatusCode.NoContent) else FakeResponse("")
        val handler = handlers[request.path]
        return when {
            handler != null -> handler(request)
            requiredParams != null -> default
            else -> FakeResponse("Not Found", HttpStatusCode.NotFound)
        }
    }
}

private suspend fun HttpRequestData.toFakeRequest(): FakeRequest {
    var files = emptyMap<String, String>()
    val params = when (val content = body) {
        is FormDataContent -> content.formData.entries().associate { it.key to it.value.last() }
        is MultiPartFormDataContent -> {
            val parts = content.toByteArray().decodeToString().split("--${content.boundary}").mapNotNull { part ->
                val name = Regex("name=\"?([^\";\r\n]+)").find(part)?.groupValues?.get(1) ?: return@mapNotNull null
                Triple(name, Regex("filename=\"?([^\";\r\n]+)").find(part)?.groupValues?.get(1), part)
            }
            fun content(part: String) = part.substringAfter("\r\n\r\n").removeSuffix("\r\n")
            files = parts.filter { it.second != null }.associate { it.second!! to content(it.third) }
            parts.filter { it.second == null }.associate { it.first to content(it.third) }
        }
        else -> url.parameters.entries().associate { it.key to it.value.last() }
    }
    return FakeRequest(method, url.encodedPath.substringAfter("/api/v2/"), headers, params, files)
}

/** Endpoints that only accept POST, with the parameters they require. */
private fun postParams(version: ServerVersion): Map<String, List<String>> {
    val shareLimits = buildList {
        addAll(listOf("hashes", "ratioLimit", "seedingTimeLimit", "inactiveSeedingTimeLimit"))
        if (version >= ServerVersion.V5_2) add("shareLimitAction")
        if (version >= ServerVersion.V5_3) add("shareLimitsMode")
    }
    val editTracker = if (version.isAtLeast52) listOf("hash", "url") else listOf("hash", "origUrl", "newUrl")
    return mapOf(
        "app/shutdown" to emptyList(),
        "app/setPreferences" to emptyList(),
        "auth/logout" to emptyList(),
        "torrents/addPeers" to listOf("hashes", "peers"),
        "torrents/createCategory" to listOf("category"),
        "torrents/delete" to listOf("hashes", "deleteFiles"),
        "torrents/editTracker" to editTracker,
        "torrents/filePrio" to listOf("hash", "id", "priority"),
        "torrents/reannounce" to listOf("hashes"),
        "torrents/recheck" to listOf("hashes"),
        "torrents/removeCategories" to listOf("categories"),
        "torrents/removeTrackers" to listOf("hash", "urls"),
        "torrents/renameFile" to listOf("hash", "oldPath", "newPath"),
        "torrents/renameFolder" to listOf("hash", "oldPath", "newPath"),
        "torrents/setAutoManagement" to listOf("hashes", "enable"),
        "torrents/setDownloadLimit" to listOf("hashes", "limit"),
        "torrents/setShareLimits" to shareLimits,
        "torrents/start" to listOf("hashes"),
        "torrents/stop" to listOf("hashes"),
        "torrents/toggleFirstLastPiecePrio" to listOf("hashes"),
        "torrents/toggleSequentialDownload" to listOf("hashes"),
        "transfer/banPeers" to listOf("peers"),
        "transfer/setDownloadLimit" to listOf("limit"),
        "transfer/setUploadLimit" to listOf("limit"),
        "transfer/toggleSpeedLimitsMode" to emptyList(),
    )
}
