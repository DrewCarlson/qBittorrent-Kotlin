package qbittorrent.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How the files of a torrent are placed in the save path.
 *
 * @property value The name used by the API.
 */
@Serializable
enum class ContentLayout(val value: String) {
    /** As in the torrent */
    @SerialName("Original")
    ORIGINAL("Original"),

    /** Always in a folder */
    @SerialName("Subfolder")
    SUBFOLDER("Subfolder"),

    /** Without the torrent's root folder */
    @SerialName("NoSubfolder")
    NO_SUBFOLDER("NoSubfolder"),
}
