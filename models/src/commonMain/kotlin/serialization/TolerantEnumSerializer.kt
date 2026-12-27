package qbittorrent.models.serialization

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import qbittorrent.models.Torrent
import qbittorrent.models.preferences.ProxyType

/**
 * Decodes names which aren't in the enum as [unknown], so that a new value
 * of the server doesn't fail the whole response.
 */
internal abstract class TolerantEnumSerializer<T : Enum<T>>(
    serialName: String,
    private val serializer: KSerializer<T>,
    private val entries: List<T>,
    private val unknown: T,
) : KSerializer<T> {

    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor(serialName, PrimitiveKind.STRING)

    @OptIn(ExperimentalSerializationApi::class)
    override fun deserialize(decoder: Decoder): T {
        val name = decoder.decodeString()
        return entries.firstOrNull { serializer.descriptor.getElementName(it.ordinal) == name } ?: unknown
    }

    override fun serialize(encoder: Encoder, value: T) {
        serializer.serialize(encoder, value)
    }
}

internal object TorrentStateSerializer : TolerantEnumSerializer<Torrent.State>(
    serialName = "TorrentState",
    serializer = Torrent.State.serializer(),
    entries = Torrent.State.entries,
    unknown = Torrent.State.UNKNOWN,
)

internal object ProxyTypeSerializer : TolerantEnumSerializer<ProxyType>(
    serialName = "ProxyType",
    serializer = ProxyType.serializer(),
    entries = ProxyType.entries,
    unknown = ProxyType.UNKNOWN,
)
