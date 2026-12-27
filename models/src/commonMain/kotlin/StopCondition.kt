package qbittorrent.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * When an added torrent is stopped by itself.
 *
 * @property value The name used by the API.
 */
@Serializable
enum class StopCondition(val value: String) {
    @SerialName("None")
    NONE("None"),

    /** The list of files is known, nothing has been downloaded */
    @SerialName("MetadataReceived")
    METADATA_RECEIVED("MetadataReceived"),

    /** Existing files have been checked */
    @SerialName("FilesChecked")
    FILES_CHECKED("FilesChecked"),
}
