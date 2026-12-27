package qbittorrent.internal

import qbittorrent.QBittorrentClient.Companion.SEEDING_LIMIT_GLOBAL
import qbittorrent.QBittorrentClient.Companion.SEEDING_LIMIT_NONE
import qbittorrent.models.ShareLimits
import qbittorrent.models.TorrentFilter
import kotlin.time.Duration

@Suppress("DEPRECATION")
internal val TorrentFilter.serverName: String
    get() = when (this) {
        TorrentFilter.PAUSED -> TorrentFilter.STOPPED.serverName
        TorrentFilter.RESUMED -> TorrentFilter.RUNNING.serverName
        else -> name.lowercase()
    }

internal fun Float.toRatioLimit(): Float {
    return if (this == Float.POSITIVE_INFINITY) ShareLimits.NO_RATIO_LIMIT else this
}

/**
 * The API wants whole minutes and has negative numbers for no limit and the global limit.
 * These are recognized in seconds as well as in minutes.
 */
internal fun Duration.toLimitInMinutes(): Long {
    val global = SEEDING_LIMIT_GLOBAL.toLong()
    return when {
        isInfinite() -> SEEDING_LIMIT_NONE.toLong()
        inWholeSeconds == global || inWholeMinutes == global -> global
        isNegative() -> SEEDING_LIMIT_NONE.toLong()
        else -> (inWholeSeconds + 59) / 60
    }
}
