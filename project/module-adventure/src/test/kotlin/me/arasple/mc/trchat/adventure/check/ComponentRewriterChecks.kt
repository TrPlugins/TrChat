package me.arasple.mc.trchat.adventure.check

import me.arasple.mc.trchat.module.adventure.ComponentRewriter
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.Style
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer

/**
 * ComponentRewriter 的行为检查，模拟 CraftEngine 这类「自带字体与颜色的组件消息」。
 *
 * 覆盖 #483（自定义字体丢失）与 #511（原组件颜色被频道默认色覆盖）：
 * - 原组件声明的样式不能被文本管线的样式覆盖；
 * - 声明过的属性要能通过 `declared` 参数传递给调用方，由调用方决定跳过哪些默认值。
 */

private var failures = 0

private val RED = NamedTextColor.RED
private val WHITE = NamedTextColor.WHITE
private val EMOJI_FONT = Key.key("craftengine", "emoji")
private const val GLYPH = "\uE001"

private fun check(name: String, expected: Any?, actual: Any?) {
    val ok = expected == actual
    println("${if (ok) "PASS" else "FAIL"} $name | expected=$expected actual=$actual")
    if (!ok) failures++
}

private data class Flat(
    val text: String,
    val color: NamedTextColor?,
    val font: Key?,
    val hover: HoverEvent<*>?
)

/** 展开组件树，按 Adventure 的继承规则计算每个文本节点的有效样式。 */
private fun flatten(node: Component, inherited: Style = Style.empty(), out: MutableList<Flat> = mutableListOf()): List<Flat> {
    val style = inherited.merge(node.style())
    if (node is TextComponent) {
        if (node.content().isNotEmpty()) {
            out += Flat(node.content(), style.color() as? NamedTextColor, style.font(), style.hoverEvent())
        }
    } else {
        out += Flat("<${node.javaClass.simpleName}>", style.color() as? NamedTextColor, style.font(), style.hoverEvent())
    }
    node.children().forEach { flatten(it, style, out) }
    return out
}

/** 模拟 TrChat 的 AdventureComponent：空文本根节点包着带默认颜色的子节点。 */
private fun formatted(content: String, declared: Style): Component {
    val source = if (declared.color() == null && !content.startsWith("§")) "§c$content" else content
    val inner = LegacyComponentSerializer.legacySection().deserialize(source)
    return Component.text().append(Component.text(), Component.text().append(inner)).build()
}

fun main() {
    // #483 / #511：表情节点自带白色与自定义字体，不能被频道默认色覆盖
    val message = Component.text().append(
        Component.text("hi "),
        Component.text(GLYPH).color(WHITE).font(EMOJI_FONT),
        Component.text(" bye")
    ).build()
    val rewritten = ComponentRewriter.rewrite(message) { text, declared -> formatted(text, declared) }
    val flat = flatten(rewritten)

    check("nodes preserved", listOf("hi ", GLYPH, " bye"), flat.map { it.text })
    check("plain text gets default color", RED, flat[0].color)
    check("emoji keeps its own color (#511)", WHITE, flat[1].color)
    check("emoji keeps custom font (#483)", EMOJI_FONT, flat[1].font)
    check("text after emoji gets default color", RED, flat[2].color)

    // 声明过的样式要传给调用方，否则调用方无法跳过默认值
    val declaredByText = mutableMapOf<String, Style>()
    ComponentRewriter.rewrite(message) { text, declared ->
        declaredByText[text] = declared
        formatted(text, declared)
    }
    check("plain node declares nothing", null, declaredByText["hi "]?.color())
    check("emoji node declares color", WHITE, declaredByText[GLYPH]?.color())
    check("emoji node declares font", EMOJI_FONT, declaredByText[GLYPH]?.font())

    // 祖先容器声明颜色，子节点应当视为「已声明」并继承祖先颜色
    val ancestor = Component.text()
        .append(Component.text(GLYPH).font(EMOJI_FONT))
        .color(WHITE)
        .build()
    var ancestorDeclared: Style? = null
    val ancestorResult = ComponentRewriter.rewrite(ancestor) { text, declared ->
        if (text == GLYPH) ancestorDeclared = declared
        formatted(text, declared)
    }
    check("child inherits ancestor color", WHITE, flatten(ancestorResult).first { it.text == GLYPH }.color)
    check("child sees ancestor declaration", WHITE, ancestorDeclared?.color())

    // 玩家自己写的颜色代码仍然优先
    val playerResult = ComponentRewriter.rewrite(Component.text("§a green")) { text, declared ->
        formatted(text, declared)
    }
    check("player color code wins", NamedTextColor.GREEN, flatten(playerResult).first { it.text == " green" }.color)

    // hover 保留，并作为已声明样式上报
    val hover = HoverEvent.showText(Component.text("tip"))
    var hoverDeclared: Style? = null
    val hoverResult = ComponentRewriter.rewrite(Component.text("hovered").hoverEvent(hover)) { text, declared ->
        hoverDeclared = declared
        formatted(text, declared)
    }
    check("hover preserved", hover, flatten(hoverResult).first { it.text == "hovered" }.hover)
    check("hover reported as declared", hover, hoverDeclared?.hoverEvent())

    // 非文本节点原样保留，子节点仍会被处理
    val translatable = Component.translatable("trchat.key").append(Component.text("child"))
    val translatableResult = ComponentRewriter.rewrite(translatable) { text, declared -> formatted(text, declared) }
    check("translatable kept", true, translatableResult is TranslatableComponent)
    check("translatable child processed", RED, flatten(translatableResult).first { it.text == "child" }.color)

    // 空文本节点不会被当成内容处理
    var emptyCalls = 0
    ComponentRewriter.rewrite(Component.text().build()) { text, declared ->
        if (text.isEmpty()) emptyCalls++
        formatted(text, declared)
    }
    check("empty content not transformed", 0, emptyCalls)

    if (failures > 0) {
        throw AssertionError("$failures check(s) failed")
    }
    println("ALL CHECKS PASSED")
}
