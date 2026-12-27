package qbittorrent.models

import dev.drewhamilton.poko.Poko
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import qbittorrent.models.serialization.CommaListSerializer
import qbittorrent.models.serialization.GenerateSerialNameMapper
import qbittorrent.models.serialization.TorrentStateSerializer
import kotlin.reflect.KProperty1

@Poko
@GenerateSerialNameMapper
@Serializable
class Torrent(
    /** Time (Unix Epoch) when the torrent was added to the client */
    @SerialName("added_on")
    val addedOn: Long,
    /** Amount of data left to download (bytes) */
    @SerialName("amount_left")
    val amountLeft: Long,
    /** Whether this torrent is managed by Automatic Torrent Management */
    @SerialName("auto_tmm")
    val autoTmm: Boolean,
    /** Percentage of file pieces currently available */
    val availability: Float,
    /** Category of the torrent */
    val category: String,
    /** Amount of transfer data completed (bytes) */
    val completed: Long,
    /** Time (Unix Epoch) when the torrent completed */
    @SerialName("completion_on")
    val completedOn: Long,
    /** Absolute path of torrent content (root path for multifile torrents, absolute file path for singlefile torrents) */
    @SerialName("content_path")
    val contentPath: String,
    /** Torrent download speed limit (bytes/s). -1 if unlimited. */
    @SerialName("dl_limit")
    val dlLimit: Long,
    /** Torrent download speed (bytes/s) */
    val dlspeed: Long,
    /** Amount of data downloaded */
    val downloaded: Float,
    /** Amount of data downloaded this session */
    @SerialName("downloaded_session")
    val downloadedSession: Float,
    /** Torrent ETA (seconds) */
    val eta: Long,
    /** True if first last piece are prioritized */
    @SerialName("f_l_piece_prio")
    val firstLastPiecePriority: Boolean,
    /** True if force start is enabled for this torrent */
    @SerialName("force_start")
    val forceStart: Boolean,
    /** Torrent hash */
    val hash: String,
    /** Last time (Unix Epoch) when a chunk was downloaded/uploaded */
    @SerialName("last_activity")
    val lastActivity: Long,
    /** Magnet URI corresponding to this torrent */
    @SerialName("magnet_uri")
    val magnetUri: String,
    /** Maximum share ratio until torrent is stopped from seeding/uploading */
    @SerialName("max_ratio")
    val maxRatio: Float,
    /** Maximum seeding time (minutes) until torrent is stopped from seeding */
    @SerialName("max_seeding_time")
    val maxSeedingTime: Long,
    /** Torrent name */
    val name: String,
    /** Number of seeds in the swarm */
    @SerialName("num_complete")
    val seedsInSwarm: Int,
    /** Number of leechers in the swarm */
    @SerialName("num_incomplete")
    val leechersInSwarm: Int,
    /** Number of leechers connected to */
    @SerialName("num_leechs")
    val connectedLeechers: Int,
    /** Number of seeds connected to */
    @SerialName("num_seeds")
    val connectedSeeds: Int,
    /** Torrent priority. Returns -1 if queuing is disabled or torrent is in seed mode */
    val priority: Int,
    /** Torrent progress (percentage/100). Rounded, use [amountLeft] to find out if a torrent is complete. */
    val progress: Float,
    /** Torrent share ratio. Max ratio value: 9999. */
    val ratio: Float,
    /** The torrent's own share ratio limit, see [ShareLimits] for the special values */
    @SerialName("ratio_limit")
    val ratioLimit: Float,
    /** Path where this torrent's data is stored */
    @SerialName("save_path")
    val savePath: String,
    /** The torrent's own seeding time limit (minutes), -1 for no limit, -2 for the global limit */
    @SerialName("seeding_time_limit")
    val seedingTimeLimit: Long,
    /** Time (Unix Epoch) when this torrent was last seen complete */
    @SerialName("seen_complete")
    val seenCompleted: Long,
    /** True if sequential download is enabled */
    @SerialName("seq_dl")
    val sequentialDownload: Boolean,
    /** Total size (bytes) of files selected for download */
    val size: Long,
    /** Torrent state. */
    @Serializable(with = TorrentStateSerializer::class)
    val state: State,
    /** True if super seeding is enabled */
    @SerialName("super_seeding")
    val superSeeding: Boolean,
    /** Tag list of the torrent */
    @Serializable(with = CommaListSerializer::class)
    val tags: List<String>,
    /** Total active time (seconds) */
    @SerialName("time_active")
    val timeActive: Long,
    /** Torrent elapsed time while complete (seconds) */
    @SerialName("seeding_time")
    val seedingTime: Long,
    /** Total size (bytes) of all file in this torrent (including unselected ones) */
    @SerialName("total_size")
    val totalSize: Long,
    /** The first tracker with working status. Returns empty string if no tracker is working. */
    val tracker: String,
    /** Torrent upload speed limit (bytes/s). -1 if unlimited. */
    @SerialName("up_limit")
    val uploadLimit: Long,
    /** Amount of data uploaded */
    val uploaded: Long,
    /** Amount of data uploaded this session */
    @SerialName("uploaded_session")
    val uploadedSession: Long,
    /** Torrent upload speed (bytes/s) */
    @SerialName("upspeed")
    val uploadSpeed: Long,
    /** The v1 info hash, or an empty string for torrents that only have a v2 hash */
    @SerialName("infohash_v1")
    val infohashV1: String = "",
    /** The v2 info hash, or an empty string for torrents that only have a v1 hash */
    @SerialName("infohash_v2")
    val infohashV2: String = "",
    /** Absolute path of the torrent's root folder, or an empty string if it has none */
    @SerialName("root_path")
    val rootPath: String = "",
    /** Path where incomplete files are stored, or an empty string if it's the same as [savePath] */
    @SerialName("download_path")
    val downloadPath: String = "",
    /** False while the details of a magnet link haven't been received */
    @SerialName("has_metadata")
    val hasMetadata: Boolean = false,
    /** True if the torrent is from a private tracker, null while there's no metadata */
    @SerialName("private")
    val isPrivate: Boolean? = null,
    /** Comment of the torrent's creator */
    val comment: String = "",
    /** The torrent's own limit of the time without uploads (minutes), -1 for no limit, -2 for the global limit */
    @SerialName("inactive_seeding_time_limit")
    val inactiveSeedingTimeLimit: Long = ShareLimits.GLOBAL,
    /** Maximum time without uploads (minutes) until torrent is stopped from seeding, -1 for no limit */
    @SerialName("max_inactive_seeding_time")
    val maxInactiveSeedingTime: Long = ShareLimits.NONE,
    /** What happens when a share limit is reached, null before qBittorrent 5.2 */
    @SerialName("share_limit_action")
    val shareLimitAction: ShareLimitAction? = null,
    /** Whether one or all share limits have to be reached, null before qBittorrent 5.3 */
    @SerialName("share_limits_mode")
    val shareLimitsMode: ShareLimitsMode? = null,
    /**
     * Why the torrent is in the [State.ERROR] state. Always empty up to qBittorrent 5.3, which only writes the reason
     * into its log.
     */
    val error: String = "",
) {
    @Serializable
    enum class State {
        @SerialName("error")
        ERROR,

        @SerialName("missingFiles")
        MISSING_FILES,

        @SerialName("uploading")
        UPLOADING,

        @SerialName("stoppedUP")
        STOPPED_UP,

        @SerialName("queuedUP")
        QUEUED_UP,

        @SerialName("stalledUP")
        STALLED_UP,

        @SerialName("checkingUP")
        CHECKING_UP,

        @SerialName("forcedUP")
        FORCED_UP,

        @SerialName("downloading")
        DOWNLOADING,

        @SerialName("metaDL")
        META_DL,

        @SerialName("forcedMetaDL")
        FORCED_META_DL,

        @SerialName("stoppedDL")
        STOPPED_DL,

        @SerialName("queuedDL")
        QUEUED_DL,

        @SerialName("stalledDL")
        STALLED_DL,

        @SerialName("checkingDL")
        CHECKING_DL,

        @SerialName("forcedDL")
        FORCED_DL,

        @SerialName("checkingResumeData")
        CHECKING_RESUME_DATA,

        @SerialName("moving")
        MOVING,

        /** Sent by qBittorrent, also used for states this version of the library doesn't know */
        @SerialName("unknown")
        UNKNOWN
    }
}

/**
 * Returns the serial name for the given model property to use with API calls
 * requiring field names such as sorting in `getTorrents(...)`.
 */
val KProperty1<Torrent, *>.serialName: String
    get() = TorrentSerialNameMap.map(name)
