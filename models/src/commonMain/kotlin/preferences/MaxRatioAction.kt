package qbittorrent.models.preferences

import qbittorrent.models.serialization.GenerateEnumAsIntSerializer

@GenerateEnumAsIntSerializer
enum class MaxRatioAction(val value: Int) {
    PAUSE_TORRENT(0),
    REMOVE_TORRENT(1),
    ENABLE_SUPER_SEEDING(2),
    REMOVE_TORRENT_AND_FILES(3),

    /** A value this version of the library doesn't know, it can't be set */
    UNKNOWN(Int.MIN_VALUE),
}
