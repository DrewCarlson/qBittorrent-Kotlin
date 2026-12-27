package qbittorrent.models

import kotlin.time.*

class AddTorrentBody(
    /**
     * Torrent file HTTP or Magnet urls.
     */
    val urls: MutableList<String> = mutableListOf(),
    /**
     * File paths to torrent files.
     */
    val torrents: MutableList<String> = mutableListOf(),
    /**
     * Torrent file names and their file contents.
     */
    val rawTorrents: MutableMap<String, ByteArray> = mutableMapOf(),
    /**
     * The torrent download folder.
     */
    var savepath: String? = null,
    /**
     * Cookie sent to download the .torrent file.
     */
    var cookie: String? = null,
    /**
     * Category for the torrent.
     */
    var category: String? = null,
    /**
     * Tags for the torrent.
     */
    val tags: MutableList<String> = mutableListOf(),
    /**
     * Skip hash checking. Possible values are true, false (default)
     *
     * Since qBittorrent 5.3 the torrent is added in seed mode, which checks the pieces when they're uploaded.
     */
    var skipChecking: Boolean? = null,
    /**
     * Add torrents in the paused state. Possible values are true, false (default)
     */
    @Deprecated("Renamed in qBittorrent 5.0", ReplaceWith("stopped"))
    var paused: Boolean? = null,
    /**
     * Create the root folder. Possible values are true, false, unset (default)
     */
    @Deprecated("Replaced by a content layout in qBittorrent", ReplaceWith("contentLayout"))
    var rootFolder: Boolean? = null,
    /**
     * Rename torrent.
     */
    var rename: String? = null,
    /**
     * Set torrent upload speed limit. Unit in bytes/second
     */
    var upLimit: Long? = null,
    /**
     * Set torrent download speed limit. Unit in bytes/second
     */
    var dlLimit: Long? = null,
    /**
     * Set torrent share ratio limit, or [ShareLimits.NO_RATIO_LIMIT]. The global limit applies when unset.
     */
    var ratioLimit: Float? = null,
    /**
     * Set torrent seeding time limit, or [ShareLimits.NO_TIME_LIMIT]. The global limit applies when unset.
     * qBittorrent counts in minutes, started minutes are rounded up.
     */
    var seedingTimeLimit: Duration? = null,
    /**
     * Whether Automatic Torrent Management should be used. The server's default applies when unset,
     * unless [savepath] is set.
     */
    var autoTMM: Boolean? = null,
    /**
     * Enable sequential download. Possible values are true, false (default)
     */
    var sequentialDownload: Boolean? = null,
    /**
     * Prioritize download first last piece. Possible values are true, false (default)
     */
    var firstLastPiecePriority: Boolean? = null,
) {
    /**
     * Add torrents in the stopped state. The server's default applies when unset.
     */
    var stopped: Boolean? = null

    /**
     * Whether the torrent's files are placed in a subfolder. The server's default applies when unset.
     */
    var contentLayout: ContentLayout? = null

    /**
     * Stop the torrent when this is reached. The server's default applies when unset.
     */
    var stopCondition: StopCondition? = null

    /**
     * The folder for incomplete files. Setting it implies [useDownloadPath].
     */
    var downloadPath: String? = null

    /**
     * Whether incomplete files are kept in a separate folder. The server's default applies when unset.
     */
    var useDownloadPath: Boolean? = null

    /**
     * Set the time without uploads after which the torrent has seeded enough, or [ShareLimits.NO_TIME_LIMIT].
     * The global limit applies when unset. Started minutes are rounded up.
     */
    var inactiveSeedingTimeLimit: Duration? = null

    /**
     * What happens when a share limit is reached. The global action applies when unset.
     */
    var shareLimitAction: ShareLimitAction? = null

    /**
     * Whether one or all share limits have to be reached. Requires qBittorrent 5.3, ignored by older versions.
     */
    var shareLimitsMode: ShareLimitsMode? = null

    /**
     * Put the torrent at the top of the queue. The server's default applies when unset.
     */
    var addToTopOfQueue: Boolean? = null

    /**
     * Start the torrent regardless of queue limits. Requires qBittorrent 5.1, ignored by older versions.
     */
    var forced: Boolean? = null
}
