package me.arasple.mc.trchat.util

import taboolib.common.platform.ProxyCommandSender
import taboolib.module.chat.HexColor
import taboolib.module.lang.Language
import taboolib.module.lang.TextTransfer

/**
 * TabooLib 6.5 起 i18n 位于共享内核，而 TrChat 使用自带的 module-chat，
 * 共享内核中的 ColorTransfer 加载不到 HexColor 会被自动禁用，导致语言文本里的 & 颜色码原样显示。
 * 这里在 TrChat 自己的语言状态里补一个等价的颜色转换器。
 */
object TrChatColorTransfer : TextTransfer {

    override fun translate(sender: ProxyCommandSender, source: String, vararg args: Any): String {
        return HexColor.translate(source)
    }
}

/** 幂等地注册 TrChat 的颜色转换器，需在插件上下文内调用。 */
fun installTrChatColorTransfer() {
    val transfers = Language.textTransfer
    if (transfers.none { it is TrChatColorTransfer }) {
        transfers.add(TrChatColorTransfer)
    }
}
