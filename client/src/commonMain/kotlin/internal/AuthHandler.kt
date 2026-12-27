package qbittorrent.internal

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.HttpStatusCode.Companion.Forbidden
import io.ktor.http.HttpStatusCode.Companion.Unauthorized
import io.ktor.util.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import qbittorrent.QBittorrentClient.Config

/**
 * Logs in before the first request and again when the session has ended,
 * or sends the API key with each request.
 *
 * qBittorrent bans an address after a few failed logins. A request therefore logs in
 * at most once, and not at all after the credentials were refused, until [logIn] is
 * called with `force`.
 */
internal class AuthHandler(private val config: Config) {

    private enum class Status { LOGGED_OUT, LOGGED_IN, REFUSED }

    /**
     * @property session Counts the logins, to tell if another request has renewed the session already.
     * @property response The answer to the last failed login.
     */
    private class State(val status: Status, val session: Int, val response: HttpResponse? = null)

    // guards all requests to the login endpoint
    private val mutex = Mutex()
    private val atomicState = AtomicReference(State(Status.LOGGED_OUT, session = 0))
    private var state: State
        get() = atomicState.value
        set(value) {
            atomicState.value = value
        }
    private val serverUrl = Url(config.baseUrl)

    fun install(http: HttpClient) {
        http.plugin(HttpSend).intercept { request -> send(http, request) }
    }

    private suspend fun Sender.send(http: HttpClient, request: HttpRequestBuilder): HttpClientCall {
        // Redirects can lead to other servers, which must not get the API key
        if (request.attributes.contains(AuthRequest) || !isForServer(request)) {
            return execute(request)
        }
        if (config.apiKey != null) {
            request.headers[HttpHeaders.Authorization] = "Bearer ${config.apiKey}"
            return execute(request)
        }

        val before = state
        if (before.status != Status.LOGGED_IN) {
            // The request is sent even if this fails, the server may not require a login
            logIn(http)
            return execute(request)
        }

        val call = execute(request)
        if (call.response.status != Forbidden) return call
        return if (logIn(http, endedSession = before.session) == null) execute(request) else call
    }

    /**
     * @param endedSession The session which the server no longer accepts.
     * @param force Try again although the server refused the credentials before.
     * @return The answer of the server if the login failed.
     */
    suspend fun logIn(http: HttpClient, endedSession: Int? = null, force: Boolean = false): HttpResponse? {
        return mutex.withLock {
            val current = state
            when (current.status) {
                Status.LOGGED_IN -> if (current.session != endedSession) return null
                Status.REFUSED -> if (!force) return current.response
                Status.LOGGED_OUT -> Unit
            }

            val response = http.submitForm(
                "${config.baseUrl}/api/v2/auth/login",
                formParameters = Parameters.build {
                    append("username", config.username)
                    append("password", config.password)
                }
            ) {
                attributes.put(AuthRequest, Unit)
                header("Referer", config.baseUrl)
            }
            response.call.attributes.getOrNull(ErrorTransformer.KEY_INTERNAL_ERROR)?.let { throw it }

            // 5.0 and 5.1 always answer 200, with "Ok." or "Fails.". Later versions answer 204 or 401.
            val body = response.bodyAsText().trim()
            val success = response.status.isSuccess() && (body.isEmpty() || body.equals("Ok.", true))
            val refused = response.status == Unauthorized || (response.status.isSuccess() && body.equals("Fails.", true))
            state = when {
                success -> State(Status.LOGGED_IN, session = current.session + 1)
                refused -> State(Status.REFUSED, session = current.session, response)
                else -> State(Status.LOGGED_OUT, session = current.session)
            }
            response.takeUnless { success }
        }
    }

    suspend fun logOut(http: HttpClient) {
        // There's no session to end with an API key
        if (config.apiKey != null) return
        mutex.withLock {
            val current = state
            if (current.status != Status.LOGGED_IN) return
            val response = http.submitForm("${config.baseUrl}/api/v2/auth/logout") {
                attributes.put(AuthRequest, Unit)
            }
            // The session had already ended
            if (response.status != Forbidden) response.orThrow()
            state = State(Status.LOGGED_OUT, session = current.session)
        }
    }

    private fun isForServer(request: HttpRequestBuilder): Boolean {
        val url = request.url.build()
        return url.protocol == serverUrl.protocol && url.host == serverUrl.host && url.port == serverUrl.port
    }

    private companion object {
        /** Marks requests which must not log in themselves */
        val AuthRequest = AttributeKey<Unit>("QBittorrentAuthRequest")
    }
}
