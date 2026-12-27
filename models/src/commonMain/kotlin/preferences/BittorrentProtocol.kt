package qbittorrent.models.preferences

import qbittorrent.models.serialization.GenerateEnumAsIntSerializer

@GenerateEnumAsIntSerializer
enum class BittorrentProtocol(val value: Int) {
    TCP_AND_UTP(0),
    TCP(1),
    UTP(2),

    /** A value this version of the library doesn't know, it can't be set */
    UNKNOWN(Int.MIN_VALUE),
}
