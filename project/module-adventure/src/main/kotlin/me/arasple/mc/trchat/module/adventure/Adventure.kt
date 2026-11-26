package me.arasple.mc.trchat.module.adventure

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.inventory.ItemStack
import taboolib.module.chat.ComponentText
import taboolib.module.chat.Components
import taboolib.module.chat.impl.AdventureComponent

private val legacySerializer: Any? = try {
    LegacyComponentSerializer.legacySection()
} catch (_: Throwable) {
    null
}

private val gsonSerializer: Any? = try {
    GsonComponentSerializer.gson()
} catch (_: Throwable) {
    null
}

private val plainSerializer: Any? = try {
    PlainTextComponentSerializer.plainText()
} catch (_: Throwable) {
    null
}

val miniMessage: Any? = try {
    MiniMessage.miniMessage()
} catch (_: Throwable) {
    null
}

private val legacyColorNames = mapOf(
    '0' to "black", '1' to "dark_blue", '2' to "dark_green", '3' to "dark_aqua",
    '4' to "dark_red", '5' to "dark_purple", '6' to "gold", '7' to "gray",
    '8' to "dark_gray", '9' to "blue", 'a' to "green", 'b' to "aqua",
    'c' to "red", 'd' to "light_purple", 'e' to "yellow", 'f' to "white"
)

private val legacyFormatNames = mapOf(
    'k' to "obfuscated", 'l' to "bold", 'm' to "strikethrough",
    'n' to "underlined", 'o' to "italic", 'r' to "reset"
)

private val legacyHexRegex = Regex("(?i)(?:&x|§x)((?:&|§)[0-9a-f]){6}")
private val braceHexRegex = Regex("(?i)&\\{#([0-9a-f]{6})\\}")
private val shortHexRegex = Regex("(?i)&#([0-9a-f]{6})")
private val legacyCodeRegex = Regex("(?i)[&§]([0-9a-fk-or])")
private val trChatRainbowRegex = Regex("<(?:r|rainbow)(?:#\\d+)?(?::[^>]*)?>")
private val trChatGradientRegex = Regex("<(?:g|gradient)(?:#\\d+)?((?::#(?:[0-9a-f]{6}|[0-9a-f]{3})){2,})(?::[^>]*)?>", RegexOption.IGNORE_CASE)

/**
 * 将旧版颜色码转换为 MiniMessage 标签, 使两种格式可以共存。
 */
fun String.toMiniMessageSource(): String {
    var source = replace(legacyHexRegex) { match ->
        val hex = match.value.drop(2).filter { it != '&' && it != '§' }
        "<#${hex.lowercase()}>"
    }
    source = source.replace(braceHexRegex) { match -> "<#${match.groupValues[1].lowercase()}>" }
    source = source.replace(shortHexRegex) { match -> "<#${match.groupValues[1].lowercase()}>" }
    source = source.replace(trChatGradientRegex) { match -> "<gradient${match.groupValues[1]}>" }
    source = source.replace(trChatRainbowRegex) { "<rainbow>" }
    return source.replace(legacyCodeRegex) { match ->
        val code = match.groupValues[1].lowercase()[0]
        val name = legacyColorNames[code] ?: legacyFormatNames[code] ?: return@replace match.value
        "<$name>"
    }
}

/**
 * 聊天用 MiniMessage: 兼容旧颜色格式, 未知标签保留而不抛异常。
 */
val chatMiniMessage: Any? = try {
    MiniMessage.builder()
        .strict(false)
        .preProcessor { it.toMiniMessageSource() }
        .build()
} catch (_: Throwable) {
    null
}

fun gson(component: Component) = (gsonSerializer as GsonComponentSerializer).serialize(component)

fun gson(string: String) = (gsonSerializer as GsonComponentSerializer).deserialize(string)

fun Component.toPlain() = (plainSerializer as PlainTextComponentSerializer).serialize(this)

fun ComponentText.toAdventure(): Component {
    return if (this is AdventureComponent) this.component
    else gson(this.toRawMessage())
}

fun Component.toNative(): ComponentText {
    return if (Components.useAdventure) AdventureComponent(this)
    else Components.parseRaw(gson(this))
}

fun ComponentText.hoverItemAdventure(item: ItemStack): ComponentText {
    this as? AdventureComponent ?: error("Unsupported component type.")
    this.latest.hoverEvent(item.asHoverEvent())
    return this
}

fun String.parseMiniMessage(): ComponentText {
    val mm = miniMessage as? MiniMessage ?: return Components.text("No MiniMessage support in your environment!")
    val component = mm.deserialize(this)
    return if (Components.useAdventure) {
        AdventureComponent(component)
    } else {
        Components.parseRaw(gson(component))
    }
}

fun String.parseChatMiniMessage(): ComponentText {
    val mm = chatMiniMessage as? MiniMessage ?: return parseMiniMessage()
    val component = mm.deserialize(this)
    return if (Components.useAdventure) {
        AdventureComponent(component)
    } else {
        Components.parseRaw(gson(component))
    }
}