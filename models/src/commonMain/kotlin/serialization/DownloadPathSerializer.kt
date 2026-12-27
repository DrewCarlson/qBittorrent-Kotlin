package qbittorrent.models.serialization

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * The server sends a path, `null` for the default or `false` if the category doesn't use one.
 */
internal object DownloadPathSerializer : KSerializer<String?> {

    private val serializer = String.serializer().nullable
    override val descriptor: SerialDescriptor = serializer.descriptor

    override fun deserialize(decoder: Decoder): String? {
        if (decoder !is JsonDecoder) return serializer.deserialize(decoder)
        val value = decoder.decodeJsonElement() as? JsonPrimitive
        return value?.takeIf { it.isString }?.content
    }

    override fun serialize(encoder: Encoder, value: String?) {
        serializer.serialize(encoder, value)
    }
}
