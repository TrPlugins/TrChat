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
            if (player == null) {
                FontImageWrapper.replaceFontImages(message)
            } else {
                FontImageWrapper.replaceFontImages(player, message)
            }
        } catch (_: Throwable) {
            message
        }
    }

    /**
     * ItemsAdder 会把占位符替换成 "§f<字形>§r"：
     * §f 让字形保持白色，§r 却把颜色重置成白色，导致表情之后的文本丢失原本颜色 (#225)。
     *
     * 这里把字形后的 §r 换成「字形之前最近的颜色代码」，让后续文本继续继承原颜色；
     * 只匹配紧贴字形的那一个重置码，其它位置的 §r 不受影响。
     * （TrChat 的 parseLegacy 会把 reset 统一翻译成白色 §f，所以两种形式都接受。）
     *
     * 必须在颜色处理之后调用：普通颜色会以 §c 之类的前缀出现，渐变则是逐字符 hex 代码。
     */
    fun restoreFontImageColor(text: String): String {
        if (!isHooked || !FONT_IMAGE_RESET.containsMatchIn(text)) {
            return text
        }
        return FONT_IMAGE_RESET.replace(text) { match ->
            val prefix = match.value.first()
            val color = lastColorCode(text.substring(0, match.range.first))
            "${prefix}f${match.groupValues[1]}$color"
        }
    }

//    fun replaceFontImages(message: ComponentText, player: Player?): String {
//
//    }

    companion object {

        // 同时兼容 § 与 & 两种前缀：玩家消息路径替换时已经是 §，频道模板路径可能还是 &。
        // 结尾同时接受 §r 与 §f：TrChat 的 parseLegacy 会把 reset 统一翻译成白色 (§f)。
        private val FONT_IMAGE_RESET = Regex("[&§]f([\\uE000-\\uF8FF]+)[&§][rf]")
        private val COLOR_CODE = Regex("[&§]x(?:[&§][0-9a-fA-F]){6}|[&§][0-9a-fA-F]")

        /** 字形之前最近的颜色代码；格式码（§l 等）不算。 */
        private fun lastColorCode(before: String): String {
            return COLOR_CODE.findAll(before).lastOrNull()?.value ?: ""
        }
    }
}