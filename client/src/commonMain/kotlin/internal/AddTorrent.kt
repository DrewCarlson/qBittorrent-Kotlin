package qbittorrent.internal

import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import qbittorrent.json
import qbittorrent.models.AddTorrentBody
import qbittorrent.models.AddTorrentResult
import qbittorrent.models.AddTorrentResult.Status
import qbittorrent.models.ContentLayout

@Suppress("DEPRECATION")
internal val AddTorrentBody.pausedCompat: Boolean?
    get() = paused

@Suppress("DEPRECATION")
internal val AddTorrentBody.rootFolderCompat: ContentLayout?
    get() = rootFolder?.let { if (it) ContentLayout.ORIGINAL else ContentLayout.NO_SUBFOLDER }

/** The answer since qBittorrent 5.2 */
@Serializable
private class AddTorrentResponse(
    @SerialName("added_torrent_ids")
    val addedTorrentIds: List<String> = emptyList(),
    @SerialName("success_count")
    val successCount: Int,
    @SerialName("pending_count")
    val pendingCount: Int = 0,
    @SerialName("failure_count")
    val failureCount: Int = 0,
)

internal suspend fun HttpResponse.toAddTorrentResult(body: AddTorrentBody): AddTorrentResult {
    val torrentCount = body.urls.size + body.torrents.size + body.rawTorrents.size
    // 5.2 and later, when none could be added
    if (status == HttpStatusCode.Conflict) {
        return AddTorrentResult(Status.REFUSED, addedCount = 0, pendingCount = 0, refusedCount = torrentCount)
    }
    orThrow()

    val text = bodyAsText().trim()
    if (text.equals("Fails.", true)) return AddTorrentResult(Status.REFUSED)
    if (text.equals("Ok.", true)) {
        // The server downloads .torrent files after its answer
        val onlyDownloads = body.torrents.isEmpty() && body.rawTorrents.isEmpty() &&
            body.urls.all { it.trim().startsWith("http", true) }
        return AddTorrentResult(if (onlyDownloads) Status.PENDING else Status.ADDED)
    }

    val response = decodeOrThrow { json.decodeFromString<AddTorrentResponse>(text) }
    return AddTorrentResult(
        status = when {
            response.successCount > 0 -> Status.ADDED
            response.pendingCount > 0 -> Status.PENDING
            else -> Status.REFUSED
        },
        addedIds = response.addedTorrentIds,
        addedCount = response.successCount,
        pendingCount = response.pendingCount,
        refusedCount = response.failureCount,
    )
}
