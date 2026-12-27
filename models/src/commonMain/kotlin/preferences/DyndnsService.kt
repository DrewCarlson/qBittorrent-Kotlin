package qbittorrent.models.preferences

import qbittorrent.models.serialization.GenerateEnumAsIntSerializer

@GenerateEnumAsIntSerializer
enum class DyndnsService(val value: Int) {
    DyDNS(0),
    NOIP(1),
    NONE(-1),

    /** A value this version of the library doesn't know, it can't be set */
    UNKNOWN(Int.MIN_VALUE),
}
