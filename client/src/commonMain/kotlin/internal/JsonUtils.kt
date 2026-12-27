package qbittorrent.internal

import kotlinx.serialization.json.*

/**
 * Applies the response of a sync endpoint to the data received so far.
 *
 * A full update replaces everything. Others only have what changed: objects in [nestedObjectKeys]
 * are merged by their ID, new tags are appended and `*_removed` lists what is gone.
 */
internal fun JsonObject?.applyUpdate(update: JsonObject, nestedObjectKeys: List<String>): JsonObject {
    val isFullUpdate = this == null || (update["full_update"] as? JsonPrimitive)?.booleanOrNull == true
    if (isFullUpdate) return replaceWith(update, nestedObjectKeys)

    val result = this.orEmpty().filterKeys { !it.endsWith(REMOVED_SUFFIX) && it != "full_update" }.toMutableMap()
    update.forEach { (key, newValue) ->
        val currentValue = result[key]
        result[key] = when {
            key in nestedObjectKeys -> mergeItems(currentValue as? JsonObject, newValue.jsonObject)
            key == TAGS_KEY -> JsonArray(((currentValue as? JsonArray).orEmpty() + newValue.jsonArray).distinct())
            currentValue is JsonObject && newValue is JsonObject -> JsonObject(currentValue + newValue)
            else -> newValue
        }
    }
    nestedObjectKeys.forEach { key ->
        val removed = update.removedKeys(key)
        (result[key] as? JsonObject)?.let { result[key] = JsonObject(it - removed) }
    }
    val removedTags = update.removedKeys(TAGS_KEY)
    (result[TAGS_KEY] as? JsonArray)?.let { tags ->
        result[TAGS_KEY] = JsonArray(tags.filterNot { it.jsonPrimitive.content in removedTags })
    }
    return JsonObject(result)
}

private const val TAGS_KEY = "tags"
private const val REMOVED_SUFFIX = "_removed"

/** The server doesn't say what was removed before a full update, so this adds it. */
private fun JsonObject?.replaceWith(update: JsonObject, nestedObjectKeys: List<String>): JsonObject {
    if (this == null) return update
    val removed = nestedObjectKeys.associate { key ->
        val oldKeys = (this[key] as? JsonObject)?.keys.orEmpty()
        val newKeys = (update[key] as? JsonObject)?.keys.orEmpty()
        "$key$REMOVED_SUFFIX" to JsonArray((oldKeys - newKeys).map(::JsonPrimitive))
    }
    val oldTags = (this[TAGS_KEY] as? JsonArray).orEmpty().toSet()
    val newTags = (update[TAGS_KEY] as? JsonArray).orEmpty().toSet()
    return JsonObject(update + removed + ("$TAGS_KEY$REMOVED_SUFFIX" to JsonArray((oldTags - newTags).toList())))
}

private fun mergeItems(current: JsonObject?, changes: JsonObject): JsonObject {
    val result = current.orEmpty().toMutableMap()
    changes.forEach { (id, item) ->
        val currentItem = result[id]
        result[id] = if (currentItem is JsonObject && item is JsonObject) JsonObject(currentItem + item) else item
    }
    return JsonObject(result)
}

private fun JsonObject.removedKeys(key: String): Set<String> {
    return (this["$key$REMOVED_SUFFIX"] as? JsonArray).orEmpty().mapTo(mutableSetOf()) { it.jsonPrimitive.content }
}
