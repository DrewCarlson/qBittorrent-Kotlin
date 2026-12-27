package qbittorrent.models

import qbittorrent.models.serialization.GenerateEnumAsIntSerializer

@GenerateEnumAsIntSerializer
enum class PieceState(val value: Int) {
    MISSING(0),
    DOWNLOADING(1),
    DONE(2),
}
