package qbittorrent.models

enum class TorrentFilter {
    ALL,
    DOWNLOADING,
    COMPLETED,

    @Deprecated("Renamed in qBittorrent 5.0", ReplaceWith("STOPPED"))
    PAUSED,
    ACTIVE,
    INACTIVE,

    @Deprecated("Renamed in qBittorrent 5.0", ReplaceWith("RUNNING"))
    RESUMED,
    STALLED,
    STALLED_UPLOADING,
    STALLED_DOWNLOADING,
    SEEDING,
    STOPPED,
    RUNNING,
    CHECKING,
    MOVING,
    ERRORED,
}
