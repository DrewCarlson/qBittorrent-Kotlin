package qbittorrent.models

import dev.drewhamilton.poko.Poko
import kotlinx.serialization.Serializable

@Poko
@Serializable
class PeerLog(
    val id: Int,
    val ip: String,
    /** Time (Unix Epoch) of the event */
    val timestamp: Long,
    val blocked: Boolean,
    val reason: String,
)
