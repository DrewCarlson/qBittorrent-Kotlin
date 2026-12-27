package qbittorrent.models.preferences

import qbittorrent.models.serialization.GenerateEnumAsIntSerializer

@GenerateEnumAsIntSerializer
enum class TorrentEncryption(val value: Int) {
    PREFER_ENCRYPTION(0),
    FORCE_ENCRYPTION_ON(1),
    FORCE_ENCRYPTION_OFF(2),

    /** A value this version of the library doesn't know, it can't be set */
    UNKNOWN(Int.MIN_VALUE),
}
