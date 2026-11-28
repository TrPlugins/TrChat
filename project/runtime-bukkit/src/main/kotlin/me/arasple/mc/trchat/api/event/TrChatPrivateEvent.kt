package me.arasple.mc.trchat.api.event

import me.arasple.mc.trchat.module.display.ChatSession
import me.arasple.mc.trchat.module.display.channel.Channel
import taboolib.module.chat.ComponentText
import taboolib.module.chat.Components
import taboolib.platform.type.BukkitProxyEvent

class TrChatPrivateEvent(
    val channel: Channel,
    val session: ChatSession,
    var component: ComponentText
) : BukkitProxyEvent() {

    val sender = session.player
    var receiver
        get() = session.lastPrivateTo
        set(value) { session.lastPrivateTo = value }

    var message = component.toLegacyText()
        set(value) {
            field = value
            // 文本没变就保留原组件：重建会丢掉自定义字体与表情 (#483)。
            // 需要完整保留样式时请直接修改 component。
            if (value != component.toLegacyText()) {
                component = Components.text(value)
            }
        }

}