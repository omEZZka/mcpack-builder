package com.mcpackbuilder.data.agent

import android.content.Context
import com.mcpackbuilder.domain.model.ModEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.File
import java.security.MessageDigest

object ModIcon {
    fun file(context: Context, mod: ModEntry): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(mod.pageUrl.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(context.filesDir, "mod-icons/$hash.svg")
    }

    internal fun svg(raw: String): String {
        val trimmed = raw.trim()
        val jsonText = if (trimmed.startsWith("```")) trimmed.substringAfter('\n').substringBeforeLast("```").trim() else trimmed
        val start = jsonText.indexOf('{')
        val end = jsonText.lastIndexOf('}')
        require(start >= 0 && end > start) { "Ответ модели не содержит JSON" }
        val obj = Json.parseToJsonElement(jsonText.substring(start, end + 1)).jsonObject
        val palette = obj.getValue("palette").jsonArray.map { it.jsonPrimitive.content }
        val rows = obj.getValue("rows").jsonArray.map { it.jsonPrimitive.content }
        require(palette.size in 2..10 && palette.all { it.matches(Regex("#[0-9a-fA-F]{6}")) })
        require(rows.size == 12 && rows.all { it.length == 12 && it.all { c -> c in '0'..'9' && c - '0' < palette.size } })
        return buildString {
            append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"192\" height=\"192\" viewBox=\"0 0 12 12\">")
            rows.forEachIndexed { y, row -> row.forEachIndexed { x, c -> append("<rect x=\"$x\" y=\"$y\" width=\"1\" height=\"1\" fill=\"${palette[c - '0']}\"/>") } }
            append("</svg>")
        }
    }

    suspend fun generate(context: Context, mod: ModEntry): File = withContext(Dispatchers.IO) {
        val client = AiAgentClient(context)
        check(client.loadConfig().enabled) { "Включите модель в настройках AI-агента" }
        val result = client.chat("Нарисуй пиксельную иконку мода ${mod.title.take(120)}. Ответ только JSON: palette — массив из 2–8 цветов #RRGGBB; rows — ровно 12 строк по 12 цифр, цифра означает индекс цвета с нуля. Нарисуй узнаваемый предмет на контрастном фоне.", emptyList())
        check(result.success) { result.message ?: "Ошибка модели" }
        val content = runCatching { svg(result.message.orEmpty()) }.getOrElse { error("Модель вернула неверный рисунок. Попробуйте ещё раз.") }
        val target = file(context, mod)
        target.parentFile!!.mkdirs()
        val tmp = File.createTempFile("icon", ".svg", target.parentFile)
        try { tmp.writeText(content); check(tmp.renameTo(target)); target } finally { tmp.delete() }
    }
}
