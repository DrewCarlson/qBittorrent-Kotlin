package qbittorrent.models

import dev.drewhamilton.poko.Poko

/**
 * What qBittorrent did with the torrents of an [AddTorrentBody].
 *
 * Only qBittorrent 5.2 and later say what happened to each torrent. With older versions [addedIds] is empty
 * and the counts are null. They also accept a torrent before it's in the list, look for its hash or a tag
 * to be sure.
 */
@Poko
class AddTorrentResult(
    val status: Status,
    /** Hashes of the added torrents, as in [Torrent.hash]. */
    val addedIds: List<String> = emptyList(),
    val addedCount: Int? = null,
    /** Number of links which are still being downloaded. They can fail without a further notice. */
    val pendingCount: Int? = null,
    /** Number of torrents which weren't added. */
    val refusedCount: Int? = null,
) {
    enum class Status {
        /** At least one torrent was added. */
        ADDED,

        /** Nothing was added yet, the server downloads the .torrent file first. */
        PENDING,

        /** Nothing was added, usually because the torrent already exists or the link is invalid. */
        REFUSED,
    }
}
