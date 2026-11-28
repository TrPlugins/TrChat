package me.arasple.mc.trchat.util.color

import me.arasple.mc.trchat.util.papiRegex
import me.arasple.mc.trchat.util.setPlaceholders
import org.bukkit.command.CommandSender
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.module.configuration.ConfigNode

/**
 * @author ItsFlicker
 * @since 2021/12/12 12:30
 */
@PlatformSide(Platform.BUKKIT)
class CustomColor(val type: ColorType, val color: String) {

    enum class ColorType {

        NORMAL, SPECIAL, DYNAMIC
    }

    /**
     * @param applyDefault 为 false 时不注入默认颜色，只按权限过滤玩家自己写的颜色代码。
     *        用于原组件（CraftEngine 表情等）已经声明颜色的场景，避免覆盖插件声明的颜色 (#511)。
     */
    @JvmOverloads
    fun colored(sender: CommandSender, msg: String, applyDefault: Boolean = true): String {
        var message = if (chatColor) {
            MessageColors.replaceWithPermission(sender, msg)
        } else {
            msg
        }

        if (applyDefault && !msg.startsWith("§")) {
            message = when (type) {
                ColorType.NORMAL -> color + message
                ColorType.SPECIAL -> (color + message).parseRainbow().parseGradients()
                ColorType.DYNAMIC -> (color.setPlaceholders(sender) + message).colorify()
            }
        }

        return message
    }

    companion object {

        @ConfigNode("Color.Chat", "settings.yml")
        var chatColor = true
            private set

        private val caches = mutableMapOf<String, CustomColor>()

        fun get(string: String): CustomColor {
            return caches.computeIfAbsent(string) {
                val type = if (papiRegex.containsMatchIn(string)) {
                    ColorType.DYNAMIC
                } else if (HexUtils.GRADIENT_PATTERN.matcher(it).find()
                    || HexUtils.RAINBOW_PATTERN.matcher(it).find()) {
                    ColorType.SPECIAL
                } else {
                    ColorType.NORMAL
                }
                val color = if (type == ColorType.NORMAL) {
                    if (it.length == 1) "§$it" else it.parseHex().parseLegacy()
                } else {
                    it
                }
                CustomColor(type, color)
            }
        }
    }
}