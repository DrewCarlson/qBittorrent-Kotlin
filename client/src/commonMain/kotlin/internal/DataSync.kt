package qbittorrent.internal

import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.util.reflect.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.flow.SharingStarted.Companion.Eagerly
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.json.*
import kotlinx.serialization.serializer
import qbittorrent.QBittorrentClient
import qbittorrent.QBittorrentException
import qbittorrent.json
import qbittorrent.models.MainData
import qbittorrent.models.TorrentPeers

private typealias DataStatePair<T> = Pair<T?, QBittorrentException?>

internal abstract class DataSync<T>(
    private val typeInfo: TypeInfo,
    private val http: HttpClient,
    private val config: QBittorrentClient.Config,
    syncScope: CoroutineScope,
) {

    abstract val endpointUrl: String
    abstract val nestedObjectKeys: List<String>
    open fun HttpRequestBuilder.configureRequest() = Unit

    private val serializer = serializer(requireNotNull(typeInfo.kotlinType))
    private val state = MutableStateFlow<DataStatePair<T>>(null to null)
    private val isSyncingState = state.subscriptionCount.map { it > 0 }.stateIn(syncScope, Eagerly, false)

    // All updates applied to each other, only used by the sync loop
    private var currentData: JsonObject? = null
    private var syncRid = 0L

    private val syncLoopJob = syncScope.launch {
        while (true) {
            // Wait for the first subscribers
            isSyncingState.first { it }
            syncData()
            yield()
        }
    }

    fun isSyncing(): Boolean {
        return isSyncingState.value
    }

    fun observeData(): Flow<DataStatePair<T>> = flow {
        // An error from before was meant for earlier subscribers, the next request may succeed
        val previousError = state.value.second
        emitAll(state.filter { (_, error) -> error == null || error !== previousError })
    }

    fun close() {
        syncLoopJob.cancel()
    }

    private suspend fun syncData() {
        try {
            // Update the data while there is at least one subscriber
            while (isSyncingState.value) {
                val update = fetchData(syncRid).bodyOrThrow<JsonObject>()
                state.value = applyUpdate(update) to null
                delay(config.syncInterval)
            }
        } catch (e: QBittorrentException) {
            // Keep the current data and add the error, subscribers complete with it
            state.update { (data, _) -> data to e }
            withTimeoutOrNull(config.syncInterval) {
                isSyncingState.first { isSyncing -> !isSyncing }
            }
        }
    }

    /** Everything the server has at the moment. It isn't shared with the subscribers, whose next update is a full one. */
    suspend fun fetchAll(): T {
        val data = fetchData(rid = 0).bodyOrThrow<JsonObject>()
        try {
            @Suppress("UNCHECKED_CAST")
            return json.decodeFromJsonElement(serializer, null.applyUpdate(data, nestedObjectKeys)) as T
        } catch (e: Exception) {
            throw QBittorrentException(e)
        }
    }

    private suspend fun fetchData(rid: Long): HttpResponse {
        return http.get("${config.baseUrl}/${endpointUrl.trimStart('/')}") {
            parameter("rid", rid)
            configureRequest()
        }
    }

    private fun applyUpdate(update: JsonObject): T {
        try {
            val newData = currentData.applyUpdate(update, nestedObjectKeys)

            @Suppress("UNCHECKED_CAST")
            val data = json.decodeFromJsonElement(serializer, newData) as T
            currentData = newData
            // The server sends the changes since the last response that we confirm
            syncRid = update["rid"]?.jsonPrimitive?.longOrNull ?: 0
            return data
        } catch (e: Exception) {
            // Start over with a full update
            currentData = null
            syncRid = 0
            throw QBittorrentException(e)
        }
    }
}

/**
 * Manages a single [MainData] instance and updates it periodically
 * when it is being observed.
 */
internal class MainDataSync(
    http: HttpClient,
    config: QBittorrentClient.Config,
    syncScope: CoroutineScope,
) : DataSync<MainData>(
    typeInfo = typeInfo<MainData>(),
    http = http,
    config = config,
    syncScope = syncScope
) {
    override val endpointUrl: String = "/api/v2/sync/maindata"
    override val nestedObjectKeys: List<String> = listOf("torrents", "categories")
}

/**
 * Manages a single [TorrentPeers] instance and updates it periodically
 * when it is being observed.
 */
internal class TorrentPeersSync(
    private val hash: String,
    http: HttpClient,
    config: QBittorrentClient.Config,
    syncScope: CoroutineScope,
) : DataSync<TorrentPeers>(
    typeInfo = typeInfo<TorrentPeers>(),
    http = http,
    config = config,
    syncScope = syncScope,
) {
    override val endpointUrl: String = "/api/v2/sync/torrentPeers"
    override val nestedObjectKeys: List<String> = listOf("peers")

    override fun HttpRequestBuilder.configureRequest() {
        parameter("hash", hash)
    }
}
