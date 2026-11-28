package me.arasple.mc.trchat.util

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * 规范化组件 JSON, 移除 Mojang ChatSerializer 不接受的颜色值。
 *
 * Bungee 组件会把 ChatColor.RESET 序列化为 `"color":"reset"`, 但 reset 不是颜色名,
 * NMS 的 IChatBaseComponent.ChatSerializer 解析时会抛出
 * `JsonParseException: Invalid color name: reset` (#420)。ItemsAdder 字体表情替换、
 * 旧版组件以及跨服转发的 raw 消息都可能携带该字段。
 *
 * 该字段被移除后, 组件不再携带非法颜色, 其后的文本也能继续继承父组件颜色 (#225)。
 * 文本、其余样式、extra、hover/click 事件均保持不变。
 */
fun sanitizeComponentJson(raw: String): String {
    // 绝大多数组件不含 reset, 直接跳过解析开销。
    if (!raw.contains("reset", ignoreCase = true)) {
        return raw
    }
    return try {
        val root = JsonParser().parse(raw)
        if (root !is JsonObject && root !is JsonArray) {
            return raw
        }
        stripResetColor(root)
        root.toString()
    } catch (_: Throwable) {
        raw
    }
}

private fun stripResetColor(element: JsonElement) {
    when (element) {
        is JsonObject -> {
            val color = element.get("color")
            if (color != null && color.isJsonPrimitive && color.asJsonPrimitive.isString
                && color.asString.equals("reset", ignoreCase = true)
            ) {
                element.remove("color")
            }
            element.entrySet().forEach { stripResetColor(it.value) }
        }
        is JsonArray -> element.forEach { stripResetColor(it) }
        else -> Unit
    }
}
