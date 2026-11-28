package me.arasple.mc.trchat.module.display.channel.obj

import me.arasple.mc.trchat.module.internal.script.Reaction
import org.bukkit.entity.Player
import taboolib.module.chat.ComponentText
import taboolib.module.chat.Components

/**
 * @author ItsFlicker
 * @since 2022/6/15 18:03
 */
class ChannelEvents(
    private val process: Reaction?,
    private val send: Reaction?,
    private val join: Reaction?,
    private val quit: Reaction?
) {

    fun process(sender: Player, component: ComponentText): ComponentText? {
        process ?: return component
        val plain = component.toPlainText()
        return when (val result = process.eval(sender, "message" to plain)) {
            null -> component
            is Boolean -> component.takeIf { result }
            // 脚本可以直接返回组件，避免经过字符串重建丢掉自定义字体、表情等样式 (#483)
            is ComponentText -> result
            // 脚本只是做判断、原样返回文本时保留原组件，重建会丢失字体
            is String -> if (result == plain) component else Components.text(result)
            else -> component
        }
    }

    fun send(sender: Player, receiver: String, message: String): Boolean {
        send ?: return true
        return when (val result = send.eval(sender, "receiver" to receiver, "message" to message)) {
            null -> true
            is Boolean -> result
            else -> true
        }
    }

    fun join(sender: Player) {
        join?.eval(sender)
    }

    fun quit(sender: Player) {
        quit?.eval(sender)
    }

}