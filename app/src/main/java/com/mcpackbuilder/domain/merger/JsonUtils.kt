package com.mcpackbuilder.domain.merger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Утилиты для "грязного" JSON из модов: комментарии, висячие запятые,
 * глубокое слияние объектов и слияние языковых файлов.
 */
object JsonUtils {

    private val parser = Json {
        isLenient = true
        ignoreUnknownKeys = true
    }

    private val printer = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    fun stripComments(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        var inString = false
        var escaped = false
        while (i < src.length) {
            val c = src[i]
            if (inString) {
                out.append(c)
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                i++
                continue
            }
            when {
                c == '"' -> {
                    inString = true
                    out.append(c)
                    i++
                }
                c == '/' && i + 1 < src.length && src[i + 1] == '/' -> {
                    i += 2
                    while (i < src.length && src[i] != '\n' && src[i] != '\r') i++
                }
                c == '/' && i + 1 < src.length && src[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < src.length && !(src[i] == '*' && src[i + 1] == '/')) i++
                    if (i + 1 < src.length) i += 2
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    fun stripTrailingCommas(src: String): String {
        val out = StringBuilder(src.length)
        var i = 0
        var inString = false
        var escaped = false
        while (i < src.length) {
            val c = src[i]
            if (inString) {
                out.append(c)
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                i++
                continue
            }
            if (c == '"') {
                inString = true
                out.append(c)
                i++
                continue
            }
            if (c == ',') {
                var j = i + 1
                while (j < src.length && src[j].isWhitespace()) j++
                if (j < src.length && (src[j] == '}' || src[j] == ']')) {
                    i++
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }

    fun sanitize(src: String): String = stripTrailingCommas(stripComments(src))

    fun parseElement(src: String): JsonElement? = try {
        parser.parseToJsonElement(sanitize(src))
    } catch (_: Exception) {
        try {
            parser.parseToJsonElement(src)
        } catch (_: Exception) {
            null
        }
    }

    fun parseObject(src: String): JsonObject? = parseElement(src) as? JsonObject

    fun encode(element: JsonElement): String = printer.encodeToString(JsonElement.serializer(), element)

    fun deepMerge(base: JsonObject, overlay: JsonObject): JsonObject = mergeValue(base, overlay, "") {} as JsonObject

    fun isRegistryList(path: String) = path in setOf("texts/languages.json", "textures/textures_list.json", "textures/flipbook_textures.json", "flipbook_textures.json")

    fun mergeValue(low: JsonElement, high: JsonElement, path: String, conflict: (String) -> Unit): JsonElement {
        if (low == high) return high
        if (low is JsonObject && high is JsonObject) {
            val merged = LinkedHashMap<String, JsonElement>(low)
            for ((key, value) in high) {
                val previous = low[key]
                if (previous == null) merged[key] = value
                else if (key in ATOMIC_ARRAY_KEYS && previous is JsonArray && value is JsonArray) {
                    if (previous != value) conflict(if (path.isBlank()) key else "$path/$key")
                    merged[key] = value
                } else merged[key] = mergeValue(previous, value, "$path/$key", conflict)
            }
            return JsonObject(merged)
        }
        if (low is JsonArray && high is JsonArray) {
            val key = when {
                path.endsWith("/bones") -> "name"
                path.endsWith("/minecraft:geometry") -> "geometry"
                path == "flipbook_textures.json" || path.endsWith("/flipbook_textures.json") -> "atlas_tile"
                else -> null
            }
            if (key != null) {
                fun id(item: JsonElement): String? {
                    val obj = item as? JsonObject ?: return null
                    val value = if (key == "geometry") (obj["description"] as? JsonObject)?.get("identifier") else obj[key]
                    return (value as? JsonPrimitive)?.contentOrNull
                }
                if ((low + high).all { id(it) != null } && listOf(low, high).all { arr -> arr.map(::id).distinct().size == arr.size }) {
                    val entries = linkedMapOf<String, JsonElement>()
                    low.forEach { entries[id(it)!!] = it }
                    for (item in high) {
                        val name = id(item)!!
                        entries[name] = entries[name]?.let { mergeValue(it, item, "$path/$name", conflict) } ?: item
                    }
                    return JsonArray(entries.values.toList())
                }
            } else if (isRegistryList(path) || path.endsWith("/texture_list")) {
                val uniqueBy = when {
                    path.endsWith("textures_list.json") -> "name"
                    path.endsWith("languages.json") -> null
                    path.endsWith("flipbook_textures.json") -> "atlas_tile"
                    else -> null
                }
                if (uniqueBy == null) return JsonArray((low + high).distinct())
                fun id(item: JsonElement) = ((item as? JsonObject)?.get(uniqueBy) as? JsonPrimitive)?.contentOrNull
                if ((low + high).all { id(it) != null }) {
                    val entries = linkedMapOf<String, JsonElement>()
                    low.forEach { entries[id(it)!!] = it }
                    high.forEach { item -> entries[id(item)!!] = item }
                    return JsonArray(entries.values.toList())
                }
            }
        }
        conflict(path)
        return high
    }

    private val ATOMIC_ARRAY_KEYS = setOf("pivot", "rotation", "bind_pose_rotation", "position", "scale", "origin", "size", "dimensions", "color", "uv")

    /** Объединяет .lang: значения более приоритетного мода перекрывают прежние. */
    fun mergeLang(lowPriority: String, highPriority: String): String {
        val values = LinkedHashMap<String, String>()
        val comments = LinkedHashSet<String>()
        fun consume(text: String) {
            text.lineSequence().forEach { rawLine ->
                val line = rawLine.trimEnd('\r')
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) {
                    if (trimmed.isNotEmpty()) comments.add(line)
                    return@forEach
                }
                val eq = line.indexOf('=')
                if (eq <= 0) {
                    comments.add(line)
                    return@forEach
                }
                val key = line.substring(0, eq).trim()
                val value = line.substring(eq + 1)
                if (key.isNotEmpty()) values[key] = value
            }
        }
        consume(lowPriority)
        consume(highPriority)
        return buildString {
            comments.forEach { appendLine(it) }
            values.forEach { (k, v) -> append(k).append('=').append(v).append('\n') }
        }
    }

    fun maxVersion(a: List<Int>, b: List<Int>): List<Int> {
        val size = maxOf(a.size, b.size)
        return (0 until size).map { i -> maxOf(a.getOrElse(i) { 0 }, b.getOrElse(i) { 0 }) }
    }

    fun compareVersion(a: List<Int>, b: List<Int>): Int {
        val size = maxOf(a.size, b.size)
        for (i in 0 until size) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    fun intList(element: JsonElement?): List<Int>? {
        val arr = element as? JsonArray ?: return null
        val list = arr.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
        return list.ifEmpty { null }
    }

    fun stringOf(obj: JsonObject, key: String): String? =
        (obj[key] as? JsonPrimitive)?.contentOrNull

    fun longOf(obj: JsonObject, key: String): Long? =
        (obj[key] as? JsonPrimitive)?.longOrNull

    fun objArray(obj: JsonObject, key: String): List<JsonObject> =
        (obj[key] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()

    fun primitiveInt(element: JsonElement?): Int? = (element as? JsonPrimitive)?.intOrNull
}
