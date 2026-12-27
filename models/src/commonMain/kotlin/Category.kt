package qbittorrent.models

import dev.drewhamilton.poko.Poko
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import qbittorrent.models.serialization.DownloadPathSerializer

@Poko
@Serializable
class Category(
    val name: String,
    val savePath: String,
    /** Folder for incomplete files, null when the category has none of its own */
    @SerialName("download_path")
    @Serializable(with = DownloadPathSerializer::class)
    val downloadPath: String? = null,
)
