package qbittorrent.models

import qbittorrent.models.serialization.GenerateEnumAsIntSerializer

@GenerateEnumAsIntSerializer
enum class TrackerStatus(val value: Int) {
    /** Tracker is disabled (used for DHT, PeX, and LSD) */
    DISABLED(0),

    /** Tracker has not been contacted yet */
    NOT_CONTACTED(1),

    /** Tracker has been contacted and is working */
    WORKING(2),

    /** Tracker is updating */
    UPDATING(3),

    /** Tracker has been contacted, but it is not working (or doesn't send proper replies) */
    NOT_WORKING(4),

    /** The tracker answered with an error. Sent since qBittorrent 5.2, older versions send [NOT_WORKING] */
    TRACKER_ERROR(5),

    /** The tracker can't be reached. Sent since qBittorrent 5.2, older versions send [NOT_WORKING] */
    UNREACHABLE(6),

    /** A status this version of the library doesn't know */
    UNKNOWN(Int.MIN_VALUE),
}
