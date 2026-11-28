package me.arasple.mc.trchat.module.display.format

import me.arasple.mc.trchat.module.adventure.ComponentRewriter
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
import net.kyori.adventure.text.format.Style as AdventureStyle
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

    private fun processComponent(sender: CommandSender, msg: Component, disabledFunctions: List<String>): Component {
        // 树的重写规则见 ComponentRewriter：原组件样式优先，颜色按树继承 (#483 / #511)。
        return ComponentRewriter.rewrite(msg) { content, declared ->
            createComponent(sender, content, disabledFunctions, declared).toAdventureObject()
        }
    }

    fun createComponent(sender: CommandSender, msg: ComponentText, disabledFunctions: List<String>): ComponentText {
        if (!Components.useAdventure) {
            return createComponent(sender, msg.toPlainText(), disabledFunctions)
        }
        val component = msg.toAdventureObject()
        return AdventureComponent(processComponent(sender, component, disabledFunctions))
    }

    fun createComponent(
        sender: CommandSender,
        msg: String,
        disabledFunctions: List<String>,
        declared: AdventureStyle = AdventureStyle.empty()
    ): ComponentText {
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
            val colored = defaultColor.colored(sender, protectedText, shouldApplyDefault(defaultColor, declared))
            val restored = hookItemsAdder.restoreFontImageColor(
                hookItemsAdder.replaceFontImages(restoreFontImages(colored, tokens), null)
            )
            return toTextComponent(sender, declared, restored)
        }

        // 创建{{xxx:xxx}}
        Function.functions.filter { it.alias !in disabledFunctions && it.canUse(sender) }.forEach {
            message = it.createVariable(sender, message)
        }

        val defaultColor = sender.session.getColor(defaultColor.firstOrNull { it.second.pass(sender) }?.first)
        // 原组件已声明颜色时不注入默认色，只有渐变/彩虹例外 (#511)。
        val applyDefault = shouldApplyDefault(defaultColor, declared)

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
            val coloredText = defaultColor.colored(sender, protectedText, applyDefault)
            val text = if (specialCharsPrefix.isNotEmpty() && coloredText.hasSpecialChars(SpecialChars.specialChars))
                coloredText.wrapSpecialChars(specialCharsPrefix, channelColor, SpecialChars.specialChars)
            else coloredText
            // 上色完成后再还原占位符、交给 IA 替换，最后修复表情后的 reset (#225)。
            val withImages = hookItemsAdder.replaceFontImages(restoreFontImages(text, tokens), sender)
            val restored = hookItemsAdder.restoreFontImageColor(withImages)
            val part = if (sender.hasPermission(MINIMESSAGE_PERMISSION)) {
                applyStyle(sender, restored.parseChatMiniMessage(), declared, restored)
            } else {
                toTextComponent(sender, declared, restored)
            }
            component.append(part)
        }
        return component
    }

    /**
     * @param declared 原组件树已经声明的样式。已声明的属性不再被频道格式覆盖 (#483 / #511)。
     */
    private fun applyStyle(
        sender: CommandSender,
        component: ComponentText,
        declared: AdventureStyle,
        vararg vars: String
    ): ComponentText {
        style.forEach {
            if (!it.isDeclaredIn(declared)) {
                it.applyTo(component, sender, *vars)
            }
        }
        return component
    }

    override fun toTextComponent(sender: CommandSender, vararg vars: String): ComponentText {
        return toTextComponent(sender, AdventureStyle.empty(), *vars)
    }

    private fun toTextComponent(sender: CommandSender, declared: AdventureStyle, vararg vars: String): ComponentText {
        val message = vars[0]
        val component = if (isDragonCoreHooked) {
            Components.text(message, color = false)
        } else {
            Components.text(message)
        }
        return applyStyle(sender, component, declared, *vars)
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

        /**
         * 是否允许注入频道默认色。
         *
         * 原组件（CraftEngine 表情等）已经声明颜色时不再注入，让插件声明的颜色生效 (#511)。
         * 例外是渐变/彩虹：这类颜色必须逐字符写入，属于管理员显式配置的视觉效果，
         * 因此仍然应用，避免整条消息在渐变频道里丢色。
         */
        private fun shouldApplyDefault(color: CustomColor, declared: AdventureStyle): Boolean {
            return declared.color() == null || color.type == CustomColor.ColorType.SPECIAL
        }

        /** 频道格式里的这项样式，是否已经被原组件声明过。 */
        private fun Style.isDeclaredIn(declared: AdventureStyle): Boolean = when (this) {
            is Style.Font -> declared.font() != null
            is Style.Insertion -> declared.insertion() != null
            is Style.Hover -> declared.hoverEvent() != null
            is Style.Click -> declared.clickEvent() != null
            // 阴影与后续新增的样式类型保持原有行为：由频道配置生效。
            is Style.Shadow -> false
            else -> false
        }
    }
}