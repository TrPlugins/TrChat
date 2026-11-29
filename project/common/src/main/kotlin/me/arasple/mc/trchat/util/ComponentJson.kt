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

/**
 * 移除组件中的物品悬停 (`show_item`)。
 *
 * 1.16 起 `show_item` 的内容是对象 (`{"id":..., "count":..., "tag":...}`), 而 1.8 ~ 1.15
 * 的客户端只认字符串形式, 并且要求数字 id; 收到新格式会直接断开连接 (聊天组件解析失败)。
 * 混版本群组服里 1.16+ 子服发出的展示物品消息转发到 1.8 子服就会把该服所有人踢下线 (#282)。
 *
 * 这里只剥物品悬停, 文本、颜色与其它悬停 (文字悬停) 保持不变, 消息本身照常送达。
 */
fun stripItemHoverJson(raw: String): String {
    if (!raw.contains("show_item", ignoreCase = true)) {
        return raw
    }
    return try {
        val root = JsonParser().parse(raw)
        if (root !is JsonObject && root !is JsonArray) {
            return raw
        }
        stripItemHover(root)
        root.toString()
    } catch (_: Throwable) {
        raw
    }
}

private fun stripItemHover(element: JsonElement) {    when (element) {
        is JsonObject -> {
            val hover = element.get("hoverEvent")
            if (hover is JsonObject) {
                val action = hover.get("action")
                val isItem = action != null && action.isJsonPrimitive && action.asJsonPrimitive.isString &&
                        action.asString.equals("show_item", ignoreCase = true)
                if (isItem) {
                    element.remove("hoverEvent")
                } else {
                    stripItemHover(hover)
                }
            }
            element.entrySet().toList().forEach { if (it.key != "hoverEvent") stripItemHover(it.value) }
        }
        is JsonArray -> element.forEach { stripItemHover(it) }
        else -> Unit
    }
}

/**
 * 物品悬停 (`show_item`) 的格式族：
 * - 0: 1.8 ~ 1.15，字符串形式且要求数字 id
 * - 1: 1.16 ~ 1.20.4，`{id, count, tag}` 对象
 * - 2: 1.20.5+，`{id, count, components}` 对象
 *
 * [versionId] 使用 TabooLib 的格式（如 1.16.5 -> 11605）。
 */
fun itemHoverFamily(versionId: Int): Int = when {
    versionId < 11600 -> 0
    versionId < 12005 -> 1
    else -> 2
}

/**
 * 跨服转发消息时是否需要剥掉物品悬停。
 *
 * [sourceVersion] 为发送端版本，0 表示发送端太旧没有携带该字段。
 * 两端格式族不同时，旧的一端解析不出悬停，1.8 客户端甚至会直接断线 (#282)。
 */
fun needsItemHoverStrip(sourceVersion: Int, localVersion: Int): Boolean {
    if (sourceVersion <= 0) return localVersion < 11600
    return itemHoverFamily(sourceVersion) != itemHoverFamily(localVersion)
}

/**
 * 客户端协议号对应的物品悬停格式族。
 *
 * 735 = 1.16（`show_item` 从字符串改为对象），766 = 1.20.5（`tag` 改为 `components`）。
 * 协议号未知（<= 0）时返回 -1，调用方应按「不改动」处理。
 */
fun protocolItemHoverFamily(protocol: Int): Int = when {
    protocol <= 0 -> -1
    protocol < 735 -> 0
    protocol < 766 -> 1
    else -> 2
}

/**
 * 代理直接投递消息时，是否需要按收件人的客户端版本剥掉物品悬停。
 *
 * 频道关闭 `Double-Transfer` 后消息由群组端直接发给客户端，不经过子服，
 * 子服侧按版本处理的那一层不会生效，只能在代理这一层按协议号判断 (#282)。
 */
fun needsItemHoverStripForProtocol(sourceVersion: Int, protocol: Int): Boolean {
    val target = protocolItemHoverFamily(protocol)
    if (target < 0) return false
    if (sourceVersion <= 0) return target == 0
    return itemHoverFamily(sourceVersion) != target
}
