package me.arasple.mc.trchat.module.internal.hook.impl

import dev.lone.itemsadder.api.FontImages.FontImageWrapper
import me.arasple.mc.trchat.module.internal.hook.Hook
import me.arasple.mc.trchat.module.internal.hook.HookAbstract
import org.bukkit.entity.Player
import taboolib.common.platform.Platform

/**
 * @author ItsFlicker
 * @since 2022/2/5 22:30
 */
@Hook([Platform.BUKKIT])
class HookItemsAdder : HookAbstract() {

    fun replaceFontImages(message: String, player: Player?): String {
        if (!isHooked) {
            return message
        }
        return try {
            val replaced = if (player == null) {
                FontImageWrapper.replaceFontImages(message)
            } else {
                FontImageWrapper.replaceFontImages(player, message)
            }
            // ItemsAdder 会把占位符替换成 "§f<字形>§r"：
            // §f 让字形保持白色，§r 却把颜色重置成白色，导致表情之后的文本丢失原本颜色 (#225)。
            // 这里把字形后的 §r 换成「字形之前最近的颜色代码」，让后续文本继续继承原颜色；
            // 玩家自己写的 §r 不在该模式内，行为不变。
            restoreColorAfterFontImages(replaced)
        } catch (_: Throwable) {
            message
        }
    }

//    fun replaceFontImages(message: ComponentText, player: Player?): String {
//
//    }

    companion object {

        // 同时兼容 § 与 & 两种前缀：玩家消息路径替换时已经是 §，频道模板路径可能还是 &。
        private val FONT_IMAGE_RESET = Regex("[&§]f([\\uE000-\\uF8FF]+)[&§]r")
        private val HEX_COLOR_TAIL = Regex("[&§]x(?:[&§][0-9a-fA-F]){6}$")
        private val LEGACY_COLOR_TAIL = Regex("[&§][0-9a-fA-F]$")

        private fun restoreColorAfterFontImages(text: String): String {
            if (!FONT_IMAGE_RESET.containsMatchIn(text)) {
                return text
            }
            return FONT_IMAGE_RESET.replace(text) { match ->
                val prefix = match.value.first()
                val color = lastColorCode(text.substring(0, match.range.first))
                "${prefix}f${match.groupValues[1]}$color"
            }
        }

        private fun lastColorCode(before: String): String {
            HEX_COLOR_TAIL.find(before)?.let { return it.value }
            LEGACY_COLOR_TAIL.find(before)?.let { return it.value }
            return ""
        }
    }
}