package qbittorrent.internal

import io.ktor.client.call.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import qbittorrent.QBittorrentException

internal suspend fun HttpResponse.orThrow() {
    if (!status.isSuccess()) {
        throw call.attributes.takeOrNull(ErrorTransformer.KEY_INTERNAL_ERROR)
            ?.run(::QBittorrentException)
            ?: QBittorrentException(this, bodyAsText())
    }
}

internal suspend inline fun <reified T> HttpResponse.bodyOrThrow(): T {
    orThrow()
    return when (T::class) {
        String::class -> bodyAsText() as T
        else -> decodeOrThrow { body() }
    }
}

internal suspend inline fun <T> decodeOrThrow(block: () -> T): T {
    return try {
        block()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        throw QBittorrentException(e)
    }
}
