package me.arasple.mc.trchat.module.display.format

import me.arasple.mc.trchat.module.adventure.parseChatMiniMessage
import me.arasple.mc.trchat.module.conf.file.SpecialChars
import me.arasple.mc.trchat.module.display.format.obj.Style
import me.arasple.mc.trchat.module.display.format.obj.Style.Companion.applyTo
import me.arasple.mc.trchat.module.display.function.Function
import me.arasple.mc.trchat.module.internal.hook.hookItemsAdder
import me.arasple.mc.trchat.module.internal.script.Condition
import me.arasple.mc.trchat.util.color.CustomColor
import me.arasple.mc.trchat.util.color.hasSpecialChars
import me.arasple.mc.trchat.util.color.wrapSpecialChars
import me.arasple.mc.trchat.util.isDragonCoreHooked
import me.arasple.mc.trchat.util.pass
import me.arasple.mc.trchat.util.session
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TextComponent
import net.kyori.adventure.text.event.HoverEvent
import net.kyori.adventure.text.format.TextColor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import taboolib.common.util.VariableReader
import taboolib.module.chat.ComponentText
import taboolib.module.chat.Components
import taboolib.module.chat.impl.AdventureComponent

/**
 * @author ItsFlicker
 * @since 2021/12/12 13:46
 */
class MsgComponent(
    val defaultColor: List<Pair<CustomColor, Condition?>>,
    style: List<Style>,
    val specialCharsEnabled: Boolean = false,
    val specialCharsColor: String = "&f"
) : JsonComponent(style = style) {

    private fun processComponent(sender: CommandSender, msg: Component, disabledFunctions: List<String>, depth: Int = 1): Component {
        if (msg !is TextComponent) return msg
        val children = msg.children().map { processComponent(sender, it, disabledFunctions, depth + 1) }
        var new = createComponent(sender, msg.content(), disabledFunctions).toAdventureObject()
        val style = new.style().merge(msg.style())
        new = new.children(new.children() + children).style(style)
        // https://github.com/TrPlugins/TrChat/issues/511 粗暴的解决方法 (主要是由于不同children的错位，merge无法解决)
        if (msg.content().isNotBlank() && msg.children().isEmpty()) {
            val color = msg.style().color()
            if (color != null) {
                new = changeColor(new, color)
            }
            val hover = msg.style().hoverEvent()
            if (hover != null) {
                new = changeHover(new, hover)
            }
        }
        return new
    }

    fun createComponent(sender: CommandSender, msg: ComponentText, disabledFunctions: List<String>): ComponentText {
        if (!Components.useAdventure) {
            return createComponent(sender, msg.toPlainText(), disabledFunctions)
        }
        val component = msg.toAdventureObject()
        return AdventureComponent(processComponent(sender, component, disabledFunctions))
    }

    fun createComponent(sender: CommandSender, msg: String, disabledFunctions: List<String>): ComponentText {
        if (msg.isBlank()) return Components.empty()
        val component = Components.empty()
        // IA 字体表情占位符必须在函数/变量处理之前替换玩家消息本身，
        // 但颜色处理（尤其渐变/彩虹）是逐字符插入颜色代码的，会拆开 :smile:。
        // 所以先用单字符哨兵保护占位符，上色完成后再还原并交给 IA 替换。
        var message = msg.replace("{{", "\\{{")

        // 非玩家 不处理functions
        if (sender !is Player) {
            val defaultColor = defaultColor[0].first
            val (protectedText, tokens) = protectFontImages(message)
            val colored = defaultColor.colored(sender, protectedText)
            val restored = hookItemsAdder.restoreFontImageColor(
                hookItemsAdder.replaceFontImages(restoreFontImages(colored, tokens), null)
            )
            return toTextComponent(sender, restored)
        }

        // 创建{{xxx:xxx}}
        Function.functions.filter { it.alias !in disabledFunctions && it.canUse(sender) }.forEach {
            message = it.createVariable(sender, message)
        }

        val defaultColor = sender.session.getColor(defaultColor.firstOrNull { it.second.pass(sender) }?.first)

        val channelColor = defaultColor.color
        val specialCharsPrefix  = if (this.specialCharsEnabled)
            CustomColor.get(this.specialCharsColor).color else ""

        // 分割为多个ComponentText
        for ((text1, isVariable) in parser.readToFlatten(message)) {
            if (isVariable) {
                val args = text1.split(":", limit = 2)
                val function = Function.functions.firstOrNull { it.id == args[0] }
                if (function != null) {
                    function.parseVariable(sender, Function.pop(args[1].toInt()))?.let { component.append(it) }
                    function.reaction?.eval(sender, "message" to message)
                }
                continue
            }
            val (protectedText, tokens) = protectFontImages(text1)
            val coloredText = defaultColor.colored(sender, protectedText)
            val text = if (specialCharsPrefix.isNotEmpty() && coloredText.hasSpecialChars(SpecialChars.specialChars))
                coloredText.wrapSpecialChars(specialCharsPrefix, channelColor, SpecialChars.specialChars)
            else coloredText
            // 上色完成后再还原占位符、交给 IA 替换，最后修复表情后的 reset (#225)。
            val withImages = hookItemsAdder.replaceFontImages(restoreFontImages(text, tokens), sender)
            val restored = hookItemsAdder.restoreFontImageColor(withImages)
            val part = if (sender.hasPermission(MINIMESSAGE_PERMISSION)) {
                applyStyle(sender, restored.parseChatMiniMessage(), restored)
            } else {
                toTextComponent(sender, restored)
            }
            component.append(part)
        }
        return component
    }

    private fun applyStyle(sender: CommandSender, component: ComponentText, vararg vars: String): ComponentText {
        style.forEach {
            it.applyTo(component, sender, *vars)
        }
        return component
    }

    override fun toTextComponent(sender: CommandSender, vararg vars: String): ComponentText {
        val message = vars[0]
        val component = if (isDragonCoreHooked) {
            Components.text(message, color = false)
        } else {
            Components.text(message)
        }
        return applyStyle(sender, component, *vars)
    }

    companion object {

        private const val MINIMESSAGE_PERMISSION = "trchat.minimessage"

        /** ItemsAdder 字体表情占位符，例如 :smile:。 */
        private val FONT_IMAGE_TOKEN = Regex(":[A-Za-z0-9_]+:")

        /** 保护用的单字符哨兵起始码位（Unicode 私用区）。 */
        private const val FONT_IMAGE_SENTINEL_BASE = 0xE000

        /**
         * 上色前把占位符换成单字符哨兵。
         * 渐变/彩虹会逐字符插入颜色代码，多字符的 :smile: 会被打散导致 IA 无法识别。
         */
        private fun protectFontImages(text: String): Pair<String, List<String>> {
            if (!text.contains(':')) return text to emptyList()
            val tokens = mutableListOf<String>()
            val protectedText = FONT_IMAGE_TOKEN.replace(text) { match ->
                tokens += match.value
                (FONT_IMAGE_SENTINEL_BASE + tokens.size - 1).toChar().toString()
            }
            return protectedText to tokens
        }

        /** 上色后把哨兵还原成原始占位符。 */
        private fun restoreFontImages(text: String, tokens: List<String>): String {
            if (tokens.isEmpty()) return text
            val builder = StringBuilder(text.length)
            for (char in text) {
                val index = char.code - FONT_IMAGE_SENTINEL_BASE
                if (index in tokens.indices) {
                    builder.append(tokens[index])
                } else {
                    builder.append(char)
                }
            }
            return builder.toString()
        }

        private val parser = VariableReader()

        private fun changeColor(msg: Component, color: TextColor): Component {
            val new = if (msg.style().color() != null) {
                msg.style(msg.style().color(color))
            } else {
                msg
            }
            val children = new.children().map { changeColor(it, color) }
            return new.children(children)
        }

        private fun changeHover(msg: Component, hover: HoverEvent<*>): Component {
            val new = if (msg.style().hoverEvent() != null) {
                msg.style(msg.style().hoverEvent(hover))
            } else {
                msg
            }
            val children = new.children().map { changeHover(it, hover) }
            return new.children(children)
        }
    }
}