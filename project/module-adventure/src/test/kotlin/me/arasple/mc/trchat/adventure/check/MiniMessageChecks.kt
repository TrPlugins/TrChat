package me.arasple.mc.trchat.adventure.check

import me.arasple.mc.trchat.module.adventure.chatMiniMessage
import me.arasple.mc.trchat.module.adventure.toMiniMessageSource
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer

private var failures = 0

private fun check(name: String, expected: Any?, actual: Any?) {
    val ok = expected == actual
    println("${if (ok) "PASS" else "FAIL"} $name | expected=$expected actual=$actual")
    if (!ok) failures++
}

fun main() {
    check("legacy color", "<green>", "&a".toMiniMessageSource())
    check("legacy format", "<bold>", "§l".toMiniMessageSource())
    check("short hex", "<#ff0000>", "&#FF0000".toMiniMessageSource())
    check("legacy hex", "<#ff0000>", "&x&f&f&0&0&0&0".toMiniMessageSource())
    check("section hex", "<#00ff00>", "§x§0§0§f§f§0§0".toMiniMessageSource())
    check("mini tag untouched", "<red>text", "<red>text".toMiniMessageSource())
    check("plain comparison untouched", "1 < 2", "1 < 2".toMiniMessageSource())
    check("mixed", "<green> hi <red> there", "&a hi &c there".toMiniMessageSource())

    val mm = chatMiniMessage as? MiniMessage
    check("chat minimessage available", true, mm != null)
    if (mm != null) {
        val component = mm.deserialize("<red>hello &a world")
        check("mixed parse", "hello  world", PlainTextComponentSerializer.plainText().serialize(component))
        val unknown = runCatching { mm.deserialize("<unknown>text") }
        check("unknown tag does not throw", true, unknown.isSuccess)
    }

    if (failures > 0) {
        throw AssertionError("$failures check(s) failed")
    }
    println("ALL CHECKS PASSED")
}
