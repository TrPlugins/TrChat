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
    check("brace hex", "<#ff0000>", "&{#FF0000}".toMiniMessageSource())
    check("short hex", "<#ff0000>", "&#FF0000".toMiniMessageSource())
    check("gradient shorthand", "<gradient:#ff0000:#0000ff>", "<g:#ff0000:#0000ff>".toMiniMessageSource())
    check("gradient speed", "<gradient:#ff0000:#0000ff>", "<gradient#5:#ff0000:#0000ff>".toMiniMessageSource())
    check("rainbow shorthand", "<rainbow>", "<r>".toMiniMessageSource())
    check("rainbow speed", "<rainbow>", "<rainbow#5:loop>".toMiniMessageSource())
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

        fun render(input: String): String = runCatching { mm.serialize(mm.deserialize(input)) }.getOrDefault("ERROR")
        check("gradient full renders", true, render("<gradient:#ff0000:#0000ff>text").contains("gradient"))
        check("gradient shorthand renders", true, render("<g:#ff0000:#0000ff>text").contains("gradient"))
        check("rainbow renders", true, render("<rainbow>text").contains("rainbow"))
        check("rainbow shorthand renders", true, render("<r>text").contains("rainbow"))
        check("rainbow speed renders", true, render("<rainbow#5>text").contains("rainbow"))
        check("brace hex renders", true, render("&{#ff0000}") == "<#FF0000>")
        check("short hex renders", true, render("&#ff0000") == "<#FF0000>")
        check("mini hex renders", true, render("<#ff0000>") == "<#FF0000>")
        check("bare brace hex untouched", "{#ff0000}", render("{#ff0000}"))
    }

    if (failures > 0) {
        throw AssertionError("$failures check(s) failed")
    }
    println("ALL CHECKS PASSED")
}
