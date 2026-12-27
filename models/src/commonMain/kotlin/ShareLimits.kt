package qbittorrent.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Special values for the limits after which a torrent has seeded enough.
 */
object ShareLimits {
    /** Seed regardless of the ratio */
    const val NO_RATIO_LIMIT = -1f

    /** Use the ratio limit from the server's settings */
    const val GLOBAL_RATIO_LIMIT = -2f

    /** Seed regardless of the time */
    val NO_TIME_LIMIT: Duration = Duration.INFINITE

    /** Use the time limit from the server's settings */
    val GLOBAL_TIME_LIMIT: Duration = (-2).minutes

    internal const val NONE = -1L
    internal const val GLOBAL = -2L
}

/**
 * What happens when a share limit is reached.
 *
 * @property value The name used by the API.
 */
@Serializable
enum class ShareLimitAction(val value: String) {
    /** Use the action from the server's settings */
    @SerialName("Default")
    DEFAULT("Default"),

    @SerialName("Stop")
    STOP("Stop"),

    /** Remove the torrent and keep its files */
    @SerialName("Remove")
    REMOVE("Remove"),

    /** Remove the torrent and delete its files */
    @SerialName("RemoveWithContent")
    REMOVE_WITH_CONTENT("RemoveWithContent"),

    @SerialName("EnableSuperSeeding")
    ENABLE_SUPER_SEEDING("EnableSuperSeeding"),
}

/**
 * Whether one or all share limits have to be reached.
 *
 * @property value The name used by the API.
 */
@Serializable
enum class ShareLimitsMode(val value: String) {
    /** Use the mode from the server's settings */
    @SerialName("Default")
    DEFAULT("Default"),

    @SerialName("MatchAny")
    MATCH_ANY("MatchAny"),

    @SerialName("MatchAll")
    MATCH_ALL("MatchAll"),
}
