package qbittorrent

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.cookies.*
import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.http.content.*
import io.ktor.serialization.kotlinx.json.*
import kotlinx.coroutines.*
import kotlinx.coroutines.Dispatchers.Default
import kotlinx.coroutines.flow.*
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemPathSeparator
import kotlinx.io.readByteArray
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import qbittorrent.internal.*
import qbittorrent.internal.AtomicReference
import qbittorrent.internal.MainDataSync
import qbittorrent.internal.RawCookiesStorage
import qbittorrent.internal.bodyOrThrow
import qbittorrent.internal.orThrow
import qbittorrent.models.*
import kotlin.coroutines.cancellation.CancellationException
import kotlin.native.concurrent.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val PARAM_URLS = "urls"
private const val PARAM_TORRENTS = "torrents"
private const val PARAM_SAVE_PATH = "savepath"
private const val PARAM_COOKIE = "cookie"
private const val PARAM_CATEGORY = "category"
private const val PARAM_TAGS = "tags"
private const val PARAM_SKIP_CHECKING = "skip_checking"
private const val PARAM_SEED_MODE = "seedMode"
private const val PARAM_STOPPED = "stopped"
private const val PARAM_CONTENT_LAYOUT = "contentLayout"
private const val PARAM_STOP_CONDITION = "stopCondition"
private const val PARAM_DOWNLOAD_PATH = "downloadPath"
private const val PARAM_USE_DOWNLOAD_PATH = "useDownloadPath"
private const val PARAM_RENAME = "rename"
private const val PARAM_UP_LIMIT = "upLimit"
private const val PARAM_DL_LIMIT = "dlLimit"
private const val PARAM_RATIO_LIMIT = "ratioLimit"
private const val PARAM_SEEDING_TIME_LIMIT = "seedingTimeLimit"
private const val PARAM_INACTIVE_SEEDING_TIME_LIMIT = "inactiveSeedingTimeLimit"
private const val PARAM_SHARE_LIMIT_ACTION = "shareLimitAction"
private const val PARAM_SHARE_LIMITS_MODE = "shareLimitsMode"
private const val PARAM_AUTO_TMM = "autoTMM"
private const val PARAM_ADD_TO_TOP_OF_QUEUE = "addToTopOfQueue"
private const val PARAM_FORCED = "forced"
private const val PARAM_SEQUENTIAL_DOWNLOAD = "sequentialDownload"
private const val PARAM_FIRST_LAST_PIECE = "firstLastPiecePrio"

internal val json = Json {
    isLenient = true
    ignoreUnknownKeys = true
    encodeDefaults = true
    // Some fields are null when there is no value, for example the country of a peer
    coerceInputValues = true
    useAlternativeNames = false
}

/**
 * qBittorrent Web API wrapper.
 *
 * https://github.com/qbittorrent/qBittorrent/wiki/WebUI-API-(qBittorrent-5.0)
 *
 * Supports qBittorrent 5.0 to 5.3. Use [withApiKey] to authenticate with an API key.
 *
 * qBittorrent bans an address after a few failed logins. When it refuses the username and password,
 * requests are sent without logging in again until [login] is called.
 *
 * @param baseUrl The base URL of qBittorrent, ex. http://localhost:8080
 * @param username The qBittorrent username, default: admin
 * @param password The qBittorrent password, default: adminadmin
 * @param syncInterval The sync endpoint polling rate when subscribed to a [Flow], defaults to 5 seconds.
 * @param httpClient Custom HTTPClient, useful when a default client engine is not used
 * @param dispatcher Coroutine dispatcher for flow API processing, defaults to [Dispatchers.Default].
 */
class QBittorrentClient private constructor(
    private val config: Config,
    httpClient: HttpClient,
    private val dispatcher: CoroutineDispatcher,
) : AutoCloseable {
    constructor(
        baseUrl: String,
        username: String = "admin",
        password: String = "adminadmin",
        syncInterval: Duration = 5.seconds,
        httpClient: HttpClient = HttpClient(),
        dispatcher: CoroutineDispatcher = Default,
    ) : this(Config(baseUrl, username, password, apiKey = null, syncInterval), httpClient, dispatcher)

    companion object {
        const val RATIO_LIMIT_NONE = -1
        const val RATIO_LIMIT_GLOBAL = -2
        const val SEEDING_LIMIT_NONE = -1
        const val SEEDING_LIMIT_GLOBAL = -2

        private val allList = listOf("all")

        /**
         * Create a client which authenticates with an API key instead of a username and password.
         * Requires qBittorrent 5.2 or later.
         *
         * @param apiKey The key from the Web UI settings of qBittorrent.
         * @see QBittorrentClient for the other parameters.
         */
        fun withApiKey(
            baseUrl: String,
            apiKey: String,
            syncInterval: Duration = 5.seconds,
            httpClient: HttpClient = HttpClient(),
            dispatcher: CoroutineDispatcher = Default,
        ): QBittorrentClient = QBittorrentClient(
            Config(baseUrl, username = "", password = "", apiKey, syncInterval),
            httpClient,
            dispatcher,
        )
    }

    internal class Config(
        baseUrl: String,
        val username: String,
        val password: String,
        val apiKey: String?,
        val syncInterval: Duration,
    ) {
        @Suppress("HttpUrlsUsage")
        val baseUrl: String = (if (baseUrl.startsWith("http", true)) baseUrl else "http://$baseUrl").trimEnd('/')
    }

    private val authHandler = AuthHandler(config)

    internal val http: HttpClient = httpClient.config {
        install(ErrorTransformer)
        install(ContentNegotiation) {
            json(json)
        }
        install(HttpCookies) {
            storage = RawCookiesStorage(AcceptAllCookiesStorage())
        }
    }.also(authHandler::install)
    private val syncJob = SupervisorJob(http.coroutineContext[Job])
    private val syncScope = CoroutineScope(http.coroutineContext + dispatcher + syncJob)
    private val mainDataSync = MainDataSync(http, config, syncScope)
    private val peerDataSyncMapAtomic = AtomicReference(emptyMap<String, TorrentPeersSync>())
    private var peerDataSyncMap: Map<String, TorrentPeersSync>
        get() = peerDataSyncMapAtomic.value
        set(value) {
            peerDataSyncMapAtomic.value = value
        }

    private fun getPeersSync(hash: String): TorrentPeersSync? {
        return peerDataSyncMap[hash.lowercase()]
    }

    private fun createPeersSync(hash: String): TorrentPeersSync {
        return TorrentPeersSync(hash.lowercase(), http, config, syncScope).also { peersSync ->
            peerDataSyncMap = peerDataSyncMap + (hash.lowercase() to peersSync)
        }
    }

    private fun removePeersSync(hash: String) {
        getPeersSync(hash)?.close()
        peerDataSyncMap = peerDataSyncMap - hash.lowercase()
    }

    /**
     * Create a session with the username and password provided
     * in the constructor, or check the API key.
     *
     * NOTE: Calling [login] is not required as authentication is
     * managed internally. It's the way to try again after the server
     * refused the username and password.
     *
     * @throws QBittorrentException If the login failed. For a wrong username or password the status of its
     * response is 200 (qBittorrent 5.0 and 5.1) or 401 (5.2 and later), and 403 if the address is banned.
     * For a wrong API key it's 401 or 403.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun login() {
        if (config.apiKey != null) {
            getApiVersion()
            return
        }
        val failure = decodeOrThrow { authHandler.logIn(http, force = true) } ?: return
        throw QBittorrentException(failure, failure.bodyAsText())
    }

    /**
     * End the current session. The next request creates a new one.
     * Does nothing when an API key is used.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun logout() {
        authHandler.logOut(http)
    }

    /**
     * Release everything this client holds. It can't be used afterwards, and flows which are still
     * collected stop to emit.
     *
     * The engine is closed as well when it was created by the HttpClient of the constructor. To keep one
     * for other clients, create it separately and use `HttpClient(engine)`.
     */
    override fun close() {
        syncJob.cancel()
        http.close()
    }

    /**
     * Returns true when [observeMainData] or [observeTorrent] have at least
     * one subscriber, meaning the syncing endpoint is being polled
     * at [syncInterval].
     */
    val isSyncing: Boolean
        get() = mainDataSync.isSyncing()

    /**
     * Get the [MainData] with everything the server has at the moment.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getMainData(): MainData = mainDataSync.fetchAll()

    /**
     * Emits the next [MainData] every [syncInterval] while subscribed. When there was a subscriber
     * before, the first one is the last that was received then. Use [getMainData] to get it once.
     *
     * NOTE: The underlying logic and network requests will be started
     * only once, no matter how many times you invoke [observeMainData].
     */
    fun observeMainData(): Flow<MainData> {
        return mainDataSync.observeData().transform { (mainData, error) ->
            error?.let { throw it }
            mainData?.let { emit(it) }
        }
    }

    /**
     * Emits the latest [Torrent] data for the [hash].
     * If the torrent is removed or not found, the flow will complete
     * unless [waitIfMissing] is true.
     *
     * @param hash The info hash of the torrent to observe.
     * @param waitIfMissing When true, wait for the [hash] if it does not exist
     */
    fun observeTorrent(hash: String, waitIfMissing: Boolean = false): Flow<Torrent> {
        return if (waitIfMissing) {
            observeMainData().takeWhile { mainData -> !mainData.torrentsRemoved.contains(hash) }
        } else {
            observeMainData().takeWhile { mainData -> mainData.torrents.contains(hash) }
        }.mapNotNull { mainData -> mainData.torrents[hash] }
            .distinctUntilChanged()
    }

    /**
     * Emits the latest [TorrentPeers] data for the [hash].
     * If the torrent is removed or not found, the flow will complete.
     *
     * @param hash The info hash of the torrent to observe.
     */
    fun observeTorrentPeers(hash: String): Flow<TorrentPeers> {
        val peersSync = getPeersSync(hash) ?: createPeersSync(hash)
        return peersSync.observeData()
            .takeWhile { (_, error) -> (error?.response?.status != HttpStatusCode.NotFound) }
            .transform { (mainData, error) ->
                error?.let { throw it }
                mainData?.let { emit(it) }
            }
            .onCompletion {
                syncScope.launch {
                    if (getPeersSync(hash)?.isSyncing() == false) {
                        removePeersSync(hash)
                    }
                }
            }
    }

    /**
     * Add torrents from server local file or from URLs.
     * http://, https://, magnet: and bc://bt/ links are supported.
     *
     * To include torrents, add HTTP and magnet urls to [AddTorrentBody.urls],
     * or file paths to [AddTorrentBody.torrents].
     * Only one [AddTorrentBody.urls] or [AddTorrentBody.torrents] entry is
     * required for the request to succeed.
     *
     * A torrent which qBittorrent refuses, for example because it already exists,
     * isn't an exception. Check the [AddTorrentResult.status].
     *
     * @param configure A function to configure the request body with [AddTorrentBody].
     * @see AddTorrentBody for all available options.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun addTorrent(configure: AddTorrentBody.() -> Unit): AddTorrentResult {
        val body = AddTorrentBody().apply(configure)

        val torrentFiles = withContext(dispatcher) {
            body.torrents.associate { filePath ->
                val resolvedPath = SystemFileSystem.resolve(Path(FilePathResolver.resolve(filePath)))
                val fileBytes = SystemFileSystem.source(resolvedPath)
                    .buffered()
                    .use { it.readByteArray() }
                resolvedPath.toString() to fileBytes
            }
        }
        val response = http.submitFormWithBinaryData(
            "${config.baseUrl}/api/v2/torrents/add",
            formData {
                fun appendUnlessNull(param: String, value: Any?) {
                    value?.toString()?.let { append(param, it) }
                }
                appendUnlessNull(
                    PARAM_URLS,
                    body.urls.joinToString("\n")
                        .takeUnless(String::isBlank)
                )
                appendUnlessNull(PARAM_SAVE_PATH, body.savepath)
                appendUnlessNull(PARAM_COOKIE, body.cookie)
                appendUnlessNull(PARAM_CATEGORY, body.category)
                appendUnlessNull(
                    PARAM_TAGS,
                    body.tags.joinToString(",")
                        .takeUnless(String::isBlank)
                )
                appendUnlessNull(PARAM_SKIP_CHECKING, body.skipChecking)
                // The name since 5.3
                appendUnlessNull(PARAM_SEED_MODE, body.skipChecking)
                appendUnlessNull(PARAM_STOPPED, body.stopped ?: body.pausedCompat)
                appendUnlessNull(PARAM_CONTENT_LAYOUT, (body.contentLayout ?: body.rootFolderCompat)?.value)
                appendUnlessNull(PARAM_STOP_CONDITION, body.stopCondition?.value)
                appendUnlessNull(PARAM_DOWNLOAD_PATH, body.downloadPath)
                appendUnlessNull(PARAM_USE_DOWNLOAD_PATH, body.useDownloadPath ?: body.downloadPath?.let { true })
                appendUnlessNull(PARAM_RENAME, body.rename)
                appendUnlessNull(PARAM_UP_LIMIT, body.upLimit)
                appendUnlessNull(PARAM_DL_LIMIT, body.dlLimit)
                appendUnlessNull(PARAM_RATIO_LIMIT, body.ratioLimit?.toRatioLimit())
                appendUnlessNull(PARAM_SEEDING_TIME_LIMIT, body.seedingTimeLimit?.toLimitInMinutes())
                appendUnlessNull(PARAM_INACTIVE_SEEDING_TIME_LIMIT, body.inactiveSeedingTimeLimit?.toLimitInMinutes())
                appendUnlessNull(PARAM_SHARE_LIMIT_ACTION, body.shareLimitAction?.value)
                appendUnlessNull(PARAM_SHARE_LIMITS_MODE, body.shareLimitsMode?.value)
                appendUnlessNull(PARAM_AUTO_TMM, body.autoTMM)
                appendUnlessNull(PARAM_ADD_TO_TOP_OF_QUEUE, body.addToTopOfQueue)
                appendUnlessNull(PARAM_FORCED, body.forced)
                appendUnlessNull(PARAM_SEQUENTIAL_DOWNLOAD, body.sequentialDownload)
                appendUnlessNull(PARAM_FIRST_LAST_PIECE, body.firstLastPiecePriority)
                (torrentFiles + body.rawTorrents).forEach { (torrentPath, fileContent) ->
                    val filename = torrentPath.substringAfterLast(SystemPathSeparator)
                    append(
                        PARAM_TORRENTS,
                        fileContent,
                        Headers.build {
                            append(HttpHeaders.ContentDisposition, "filename=${filename.escapeIfNeeded()}")
                        }
                    )
                }
            }
        )
        return response.toAddTorrentResult(body)
    }

    /**
     * @param filter Filter torrent list by state, see [TorrentFilter]. Default: [TorrentFilter.ALL]
     * @param category Get torrents with the given category name, `null` for 'any category', or `""` for 'no category'. Default: `null`
     * @param tag Get torrents with the given tag, `null` for 'any tag', or `""` for 'no tag'. Default: `null`
     * @param sort Sort torrents by given key, for example: `Torrent::lastActivity.serialName`
     * @param reverse Enable reverse sorting. Defaults: `false`
     * @param limit Limit the number of torrents returned.
     * @param offset Set offset (if less than 0, offset from end).
     * @param hashes Filter by torrent hashes.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getTorrents(
        filter: TorrentFilter = TorrentFilter.ALL,
        category: String? = null,
        sort: String = "",
        reverse: Boolean = false,
        limit: Int = 0,
        offset: Int = 0,
        tag: String? = null,
        hashes: List<String> = emptyList()
    ): List<Torrent> {
        return http.get("${config.baseUrl}/api/v2/torrents/info") {
            parameter("filter", filter.serverName)
            parameter("reverse", reverse)
            parameter("limit", limit)
            parameter("offset", offset)
            if (hashes.isNotEmpty()) {
                parameter("hashes", hashes.joinToString("|"))
            }
            if (category != null) {
                parameter("category", category)
            }
            if (sort.isNotBlank()) {
                parameter("sort", sort)
            }
            if (tag != null) {
                parameter("tag", tag)
            }
        }.bodyOrThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getTorrentProperties(hash: String): TorrentProperties {
        return http.get("${config.baseUrl}/api/v2/torrents/properties") {
            parameter("hash", hash)
        }.bodyOrThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getGlobalTransferInfo(): GlobalTransferInfo {
        return http.get("${config.baseUrl}/api/v2/transfer/info").bodyOrThrow()
    }

    /**
     * Get the [TorrentFile]s for [hash] or an empty list if not yet not available.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getTorrentFiles(hash: String, indexes: List<Int> = emptyList()): List<TorrentFile> {
        return http.get("${config.baseUrl}/api/v2/torrents/files") {
            parameter("hash", hash)
            if (indexes.isNotEmpty()) {
                parameter("indexes", indexes.joinToString("|"))
            }
        }.bodyOrThrow()
    }

    /**
     * Get piece states for the torrent at [hash].
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getPieceStates(hash: String): List<PieceState> {
        val states = http.get("${config.baseUrl}/api/v2/torrents/pieceStates") {
            parameter("hash", hash)
        }.bodyOrThrow<List<Int>>()
        return decodeOrThrow {
            states.map { value -> PieceState.entries.first { it.value == value } }
        }
    }

    /**
     * Get piece hashes for the torrent at [hash].
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getPieceHashes(hash: String): List<String> {
        return http.get("${config.baseUrl}/api/v2/torrents/pieceHashes") {
            parameter("hash", hash)
        }.bodyOrThrow()
    }

    /**
     * Stop one or more torrents
     *
     * @param hashes A single torrent hash, list of torrents, or 'all'.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun stopTorrents(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/stop",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    /**
     * Start one or more torrents
     *
     * @param hashes A single torrent hash, list of torrents, or 'all'.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun startTorrents(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/start",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    @Deprecated("Renamed in qBittorrent 5.0", ReplaceWith("stopTorrents(hashes)"))
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun pauseTorrents(hashes: List<String> = allList) = stopTorrents(hashes)

    @Deprecated("Renamed in qBittorrent 5.0", ReplaceWith("startTorrents(hashes)"))
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun resumeTorrents(hashes: List<String> = allList) = startTorrents(hashes)

    /**
     * Delete one or more torrents.
     *
     * @param hashes A single torrent hash, list of torrents, or 'all'.
     * @param deleteFiles If true, delete all the torrents files.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun deleteTorrents(
        hashes: List<String>,
        deleteFiles: Boolean = false
    ) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/delete",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("deleteFiles", deleteFiles.toString())
            }
        ).orThrow()
    }

    /**
     * Recheck a torrent in qBittorrent.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun recheckTorrents(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/recheck",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    /**
     * Reannounce a torrent.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun reannounceTorrents(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/reannounce",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getWebseeds(hash: String): List<Webseed> {
        return http.get("${config.baseUrl}/api/v2/torrents/webseeds") {
            parameter("hash", hash)
        }.bodyOrThrow()
    }

    /**
     * Get the qBittorrent application preferences.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getPreferences(): QBittorrentPrefs =
        http.get("${config.baseUrl}/api/v2/app/preferences").bodyOrThrow()

    /**
     * Set one or more qBittorrent application preferences.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setPreferences(prefsBuilder: QBittorrentPrefsBuilder.() -> Unit) {
        val prefsJson = QBittorrentPrefsBuilder().apply(prefsBuilder).build()
        http.submitForm(
            "${config.baseUrl}/api/v2/app/setPreferences",
            formParameters = Parameters.build {
                append("json", json.encodeToString(prefsJson))
            }
        ).orThrow()
    }

    /** Get the application version. */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getVersion(): String = http.get("${config.baseUrl}/api/v2/app/version").bodyOrThrow()

    /** Get the Web API version. */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getApiVersion(): String = http.get("${config.baseUrl}/api/v2/app/webapiVersion").bodyOrThrow()

    /** Get the build info */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getBuildInfo(): BuildInfo = http.get("${config.baseUrl}/api/v2/app/buildInfo").bodyOrThrow()

    /** Shutdown qBittorrent */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun shutdown() {
        http.submitForm("${config.baseUrl}/api/v2/app/shutdown").orThrow()
    }

    /** Get the default torrent save path, ex. /user/home/downloads */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getDefaultSavePath(): String = http.get("${config.baseUrl}/api/v2/app/defaultSavePath").bodyOrThrow()

    /**
     * @param lastKnownId Exclude messages with "message id" <= last_known_id (default: -1)
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getPeerLogs(lastKnownId: Int = -1): List<PeerLog> =
        http.get("${config.baseUrl}/api/v2/log/peers") {
            parameter("last_known_id", lastKnownId)
        }.bodyOrThrow()

    /**
     * @param normal Include normal messages (default: true)
     * @param info Include info messages (default: true)
     * @param warning Include warning messages (default: true)
     * @param critical Include critical messages (default: true)
     * @param lastKnownId Exclude messages with "message id" <= last_known_id (default: -1)
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getLogs(
        normal: Boolean = true,
        info: Boolean = true,
        warning: Boolean = true,
        critical: Boolean = true,
        lastKnownId: Int = -1
    ): List<LogEntry> =
        http.get("${config.baseUrl}/api/v2/log/main") {
            parameter("normal", normal)
            parameter("info", info)
            parameter("warning", warning)
            parameter("critical", critical)
            parameter("last_known_id", lastKnownId)
        }.bodyOrThrow()

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun editTrackers(hash: String, originalUrl: String, newUrl: String) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/editTracker",
            formParameters = Parameters.build {
                append("hash", hash)
                append("origUrl", originalUrl)
                // The name since 5.2
                append("url", originalUrl)
                append("newUrl", newUrl)
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun addTrackers(hash: String, urls: List<String>) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/addTrackers",
            formParameters = Parameters.build {
                append("hash", hash)
                append("urls", urls.joinToString("\n"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun removeTrackers(hash: String, urls: List<String>) {
        // Since 5.1 the server decodes the URLs, 5.0 needs them as they are
        val encodedUrls = urls.filter { '%' in it }.map { it.replace("%", "%25") }
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/removeTrackers",
            formParameters = Parameters.build {
                append("hash", hash)
                append("urls", (urls + encodedUrls).joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getTrackers(hash: String): List<TorrentTracker>? {
        val response = http.get("${config.baseUrl}/api/v2/torrents/trackers") {
            parameter("hash", hash)
        }
        return if (response.status == HttpStatusCode.NotFound) null else response.bodyOrThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun increasePriority(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/increasePrio",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun decreasePriority(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/decreasePrio",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun maxPriority(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/topPrio",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun minPriority(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/bottomPrio",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setFilePriority(hash: String, ids: List<Int>, priority: Int) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/filePrio",
            formParameters = Parameters.build {
                append("hash", hash)
                append("id", ids.joinToString("|"))
                append("priority", priority.toString())
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getTorrentDownloadLimit(hashes: List<String> = allList): Map<String, Long> {
        return http.submitForm(
            "${config.baseUrl}/api/v2/torrents/downloadLimit",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).bodyOrThrow()
    }

    /**
     * @param limit The limit in bytes/second, 0 for no limit.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setTorrentDownloadLimit(hashes: List<String> = allList, limit: Long) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/setDownloadLimit",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("limit", limit.toString())
            }
        ).orThrow()
    }

    @Deprecated("Doesn't set anything without a limit", level = DeprecationLevel.ERROR)
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setTorrentDownloadLimit(hashes: List<String> = allList) {
        getTorrentDownloadLimit(hashes)
    }

    /**
     * Set when torrents have seeded enough. All limits are replaced, those left out use the server's settings.
     *
     * @param ratioLimit The share ratio, or [ShareLimits.NO_RATIO_LIMIT].
     * @param seedingTimeLimit The time since completion, or [ShareLimits.NO_TIME_LIMIT].
     * @param inactiveSeedingTimeLimit The time without uploads, or [ShareLimits.NO_TIME_LIMIT].
     * @param action What happens when a limit is reached. Ignored by qBittorrent 5.0 and 5.1.
     * @param mode Whether one or all limits have to be reached. Ignored before qBittorrent 5.3.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setTorrentShareLimits(
        hashes: List<String> = allList,
        ratioLimit: Float = ShareLimits.GLOBAL_RATIO_LIMIT,
        seedingTimeLimit: Duration = ShareLimits.GLOBAL_TIME_LIMIT,
        inactiveSeedingTimeLimit: Duration = ShareLimits.GLOBAL_TIME_LIMIT,
        action: ShareLimitAction = ShareLimitAction.DEFAULT,
        mode: ShareLimitsMode = ShareLimitsMode.DEFAULT,
    ) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/setShareLimits",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append(PARAM_RATIO_LIMIT, ratioLimit.toRatioLimit().toString())
                append(PARAM_SEEDING_TIME_LIMIT, seedingTimeLimit.toLimitInMinutes().toString())
                append(PARAM_INACTIVE_SEEDING_TIME_LIMIT, inactiveSeedingTimeLimit.toLimitInMinutes().toString())
                append(PARAM_SHARE_LIMIT_ACTION, action.value)
                append(PARAM_SHARE_LIMITS_MODE, mode.value)
            }
        ).orThrow()
    }

    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setTorrentShareLimits(hashes: List<String> = allList, ratioLimit: Float, seedingTimeLimit: Duration) {
        setTorrentShareLimits(hashes, ratioLimit, seedingTimeLimit, ShareLimits.GLOBAL_TIME_LIMIT)
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getTorrentUploadLimit(hashes: List<String> = allList): Map<String, Long> {
        return http.submitForm(
            "${config.baseUrl}/api/v2/torrents/uploadLimit",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).bodyOrThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setTorrentUploadLimit(hashes: List<String> = allList, limit: Long) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/setUploadLimit",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("limit", limit.toString())
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setTorrentLocation(hashes: List<String> = allList, location: String) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/setLocation",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("location", location)
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setTorrentName(hash: String, name: String) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/rename",
            formParameters = Parameters.build {
                append("hash", hash)
                append("name", name)
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setTorrentCategory(hashes: List<String> = allList, category: String) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/setCategory",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("category", category)
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getCategories(): List<Category> {
        return http.get("${config.baseUrl}/api/v2/torrents/categories")
            .bodyOrThrow<Map<String, Category>>()
            .values
            .toList()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun createCategory(name: String, savePath: String) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/createCategory",
            formParameters = Parameters.build {
                append("category", name)
                append("savePath", savePath)
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun editCategory(name: String, savePath: String) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/editCategory",
            formParameters = Parameters.build {
                append("category", name)
                append("savePath", savePath)
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun removeCategories(names: List<String>) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/removeCategories",
            formParameters = Parameters.build {
                append("categories", names.joinToString("\n"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun addTorrentTags(hashes: List<String> = allList, tags: List<String>) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/addTags",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("tags", tags.joinToString(","))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun removeTorrentTags(hashes: List<String> = allList, tags: List<String>) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/removeTags",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("tags", tags.joinToString(","))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getTags(): List<String> = http.get("${config.baseUrl}/api/v2/torrents/tags").bodyOrThrow()

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun createTags(tags: List<String>) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/createTags",
            formParameters = Parameters.build {
                append("tags", tags.joinToString(","))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun deleteTags(tags: List<String>) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/deleteTags",
            formParameters = Parameters.build {
                append("tags", tags.joinToString(","))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setAutoTorrentManagement(hashes: List<String> = allList, enabled: Boolean) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/setAutoManagement",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("enable", enabled.toString())
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun toggleSequentialDownload(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/toggleSequentialDownload",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun toggleFirstLastPriority(hashes: List<String> = allList) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/toggleFirstLastPiecePrio",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setForceStart(hashes: List<String> = allList, value: Boolean) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/setForceStart",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("value", value.toString())
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setSuperSeeding(hashes: List<String> = allList, value: Boolean) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/setSuperSeeding",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("value", value.toString())
            }
        ).orThrow()
    }

    /**
     * Rename or move a file inside of a torrent.
     *
     * @param oldPath The current path, relative to the save path as in [TorrentFile.name].
     * @param newPath The new path, relative to the save path.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun renameFile(hash: String, oldPath: String, newPath: String) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/renameFile",
            formParameters = Parameters.build {
                append("hash", hash)
                append("oldPath", oldPath)
                append("newPath", newPath)
            }
        ).orThrow()
    }

    /**
     * @param id The [TorrentFile.index] of the file.
     * @param newName The new name, the file stays in its folder.
     */
    @Deprecated("qBittorrent needs the paths", ReplaceWith("renameFile(hash, oldPath, newPath)"))
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun renameFile(hash: String, id: Int, newName: String) {
        val oldPath = getTorrentFiles(hash, listOf(id)).single().name
        val folder = oldPath.substringBeforeLast('/', missingDelimiterValue = "")
        renameFile(hash, oldPath, if (folder.isEmpty()) newName else "$folder/$newName")
    }

    /**
     * Rename or move a folder inside of a torrent.
     *
     * @param oldPath The current path, relative to the save path.
     * @param newPath The new path, relative to the save path.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun renameFolder(hash: String, oldPath: String, newPath: String) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/renameFolder",
            formParameters = Parameters.build {
                append("hash", hash)
                append("oldPath", oldPath)
                append("newPath", newPath)
            }
        ).orThrow()
    }

    @Deprecated(
        "Folders have no ID, qBittorrent needs the paths",
        ReplaceWith("renameFolder(hash, oldPath, newPath)"),
        DeprecationLevel.ERROR,
    )
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun renameFolder(hash: String, id: Int, newName: String) {
        throw QBittorrentException(UnsupportedOperationException("Can't rename folder $id to $newName without its path"))
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun addPeers(hashes: List<String>, peers: List<String>) {
        http.submitForm(
            "${config.baseUrl}/api/v2/torrents/addPeers",
            formParameters = Parameters.build {
                append("hashes", hashes.joinToString("|"))
                append("peers", peers.joinToString("|"))
            }
        ).orThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun banPeers(peers: List<String>) {
        http.submitForm(
            "${config.baseUrl}/api/v2/transfer/banPeers",
            formParameters = Parameters.build {
                append("peers", peers.joinToString("|"))
            }
        ).orThrow()
    }

    /** The response is 1 if alternative speed limits are enabled, 0 otherwise. */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getSpeedLimitsMode(): Int {
        return http.get("${config.baseUrl}/api/v2/transfer/speedLimitsMode").bodyOrThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun toggleSpeedLimitsMode() {
        http.submitForm("${config.baseUrl}/api/v2/transfer/toggleSpeedLimitsMode").orThrow()
    }

    /**
     * The response is the value of current global download speed limit in bytes/second;
     * this value will be zero if no limit is applied.
     * */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getGlobalDownloadLimit(): Int {
        return http.get("${config.baseUrl}/api/v2/transfer/downloadLimit").bodyOrThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setGlobalDownloadLimit(limit: Int) {
        http.submitForm(
            "${config.baseUrl}/api/v2/transfer/setDownloadLimit",
            formParameters = Parameters.build {
                append("limit", limit.toString())
            }
        ).orThrow()
    }

    /**
     * The response is the value of current global upload speed limit in bytes/second;
     * this value will be zero if no limit is applied.
     */
    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun getGlobalUploadLimit(): Int {
        return http.get("${config.baseUrl}/api/v2/transfer/uploadLimit").bodyOrThrow()
    }

    @Throws(QBittorrentException::class, CancellationException::class)
    suspend fun setGlobalUploadLimit(limit: Int) {
        http.submitForm(
            "${config.baseUrl}/api/v2/transfer/setUploadLimit",
            formParameters = Parameters.build {
                append("limit", limit.toString())
            }
        ).orThrow()
    }
}
