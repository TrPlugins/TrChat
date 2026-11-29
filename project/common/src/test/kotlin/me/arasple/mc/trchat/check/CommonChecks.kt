package me.arasple.mc.trchat.check

import me.arasple.mc.trchat.module.internal.filter.Filter
import me.arasple.mc.trchat.util.DatabaseFailure
import me.arasple.mc.trchat.util.classifyDatabaseFailure
import me.arasple.mc.trchat.util.modernMySQLDriver
import me.arasple.mc.trchat.util.parseString
import me.arasple.mc.trchat.util.itemHoverFamily
import me.arasple.mc.trchat.util.needsItemHoverStrip
import me.arasple.mc.trchat.util.needsItemHoverStripForProtocol
import me.arasple.mc.trchat.util.protocolItemHoverFamily
import me.arasple.mc.trchat.util.sanitizeComponentJson
import me.arasple.mc.trchat.util.stripItemHoverJson
import me.arasple.mc.trchat.util.proxy.BroadcastRawPacket
import me.arasple.mc.trchat.util.proxy.ForwardPacket
import me.arasple.mc.trchat.util.proxy.GlobalMutePacket
import me.arasple.mc.trchat.util.proxy.NameEntry
import me.arasple.mc.trchat.util.proxy.ProxyNameIndex
import me.arasple.mc.trchat.util.proxy.ProxyPacket
import me.arasple.mc.trchat.util.proxy.RequestNamesPacket
import me.arasple.mc.trchat.util.proxy.SendLangPacket
import me.arasple.mc.trchat.util.proxy.SendPrivateRawPacket
import me.arasple.mc.trchat.util.proxy.ShowPacket
import me.arasple.mc.trchat.util.proxy.UpdateAllNamesPacket
import me.arasple.mc.trchat.util.proxy.UpdateNamesPacket
import me.arasple.mc.trchat.util.proxy.DEFAULT_SERVER_PERMISSION_PREFIX
import me.arasple.mc.trchat.util.proxy.ProxyCodec
import me.arasple.mc.trchat.util.proxy.allNamesPacket
import me.arasple.mc.trchat.util.proxy.buildMessage
import me.arasple.mc.trchat.util.proxy.buildPacket
import me.arasple.mc.trchat.util.proxy.canReceiveBroadcast
import me.arasple.mc.trchat.util.proxy.common.Message
import me.arasple.mc.trchat.util.proxy.common.MessageBuilder
import me.arasple.mc.trchat.util.proxy.common.MessageReader
import me.arasple.mc.trchat.util.proxy.serverPermissionNode
import java.nio.charset.StandardCharsets
import java.util.UUID

private var failures = 0

private fun preview(value: Any?): String {
    val text = value?.toString() ?: "null"
    return if (text.length > 160) "${text.take(120)}… (${text.length} chars)" else text
}

private fun check(name: String, expected: Any?, actual: Any?) {
    val ok = expected == actual
    println("${if (ok) "PASS" else "FAIL"} $name | expected=${preview(expected)} actual=${preview(actual)}")
    if (!ok) failures++
}

private fun filterCheck(name: String, input: String, expected: String, expectedCount: Int) {
    val result = Filter.doFilter(input)
    check("$name text", expected, result.filtered)
    check("$name count", expectedCount, result.sensitiveWords)
}

private fun proxyCheck(
    name: String,
    data: Array<String>,
    listenPerm: String,
    ownPort: String,
    permissionPrefix: String,
    perms: Set<String>,
    expected: Boolean
) {
    val actual = canReceiveBroadcast(data, listenPerm, ownPort, permissionPrefix) { node -> node in perms }
    check(name, expected, actual)
}

private fun legacyPacket(
    sourceName: String = "",
    sourcePort: String = "30001",
    enforce: Boolean = true,
    prefix: String = DEFAULT_SERVER_PERMISSION_PREFIX
): Array<String> = arrayOf(
    "BroadcastRaw", "id", "raw", "", "true", "", "fallback", "sender", "",
    sourceName, sourcePort, enforce.toString(), prefix, "0"
)

private fun splitPackets(fields: Array<String>): List<String> {
    val uid = UUID.randomUUID().parseString()
    return MessageBuilder.create(arrayOf(uid, *fields)).map { String(it, StandardCharsets.UTF_8) }
}

private fun reassemble(packets: List<String>): Message {
    var message = Message()
    packets.forEach { message = MessageReader.read(it) }
    return message
}

private fun broadcast(
    raw: String = "raw",
    sourceName: String = "survival",
    permissionPrefix: String = DEFAULT_SERVER_PERMISSION_PREFIX
): Array<String> = arrayOf(
    "BroadcastRaw", "uuid", raw, "perm", "true", "30001;30002",
    "fallback", "sender", "a,b", sourceName, "30001", "true", permissionPrefix, "0"
)

fun main() {
    Filter.setReplacement('*')
    Filter.setPunctuations(listOf(" ", "@", "$", ".", "!", "　"))

    Filter.setWhiteWords(listOf("has been"))
    Filter.setSensitiveWord(listOf("sb"))
    filterCheck("whitelist phrase untouched", "has been", "has been", 0)
    filterCheck("bad word outside whitelist", "has been sb", "has been **", 1)
    filterCheck("ignored punctuation bypass", "s b", "* *", 1)
    filterCheck("plain bad word", "sb", "**", 1)
    filterCheck("case insensitive", "SB", "**", 1)
    filterCheck("fullwidth converted", "ｓｂ", "**", 1)

    Filter.setWhiteWords(emptyList())
    Filter.setSensitiveWord(listOf("@$$"))
    filterCheck("word with ignored symbols", "@$$", "***", 1)
    filterCheck("word with ignored symbols inline", "a @$$ b", "a *** b", 1)

    Filter.setSensitiveWord(listOf("fuck"))
    filterCheck("punctuation preserved in output", "f u c k", "* * * *", 1)
    filterCheck("no false positive", "hello", "hello", 0)

    Filter.setWhiteWords(listOf("has been", "good boy"))
    Filter.setSensitiveWord(listOf("sb", "fuck"))
    filterCheck("multiple whitelist phrases", "good boy has been", "good boy has been", 0)
    filterCheck("whitelist does not hide later word", "good boy fuck", "good boy ****", 1)

    Filter.setWhiteWords(emptyList())
    Filter.setSensitiveWord(listOf("censorword"))
    filterCheck("fancy text untouched when normalization off", "𝕔𝕖𝕟𝕤𝕠𝕣𝕨𝕠𝕣𝕕", "𝕔𝕖𝕟𝕤𝕠𝕣𝕨𝕠𝕣𝕕", 0)
    Filter.setNormalizeFancyText(true)
    Filter.setSensitiveWord(listOf("censorword"))
    filterCheck("fancy text folded for matching", "𝕔𝕖𝕟𝕤𝕠𝕣𝕨𝕠𝕣𝕕", "**********", 1)
    filterCheck("fullwidth text folded for matching", "ｃｅｎｓｏｒｗｏｒｄ", "**********", 1)
    filterCheck("emoji preserved while folding", "🙂 𝕔𝕖𝕟𝕤𝕠𝕣𝕨𝕠𝕣𝕕", "🙂 **********", 1)
    Filter.setWhiteWords(listOf("𝕡𝕒𝕤𝕤"))
    Filter.setSensitiveWord(listOf("ass"))
    filterCheck("fancy whitelist folded", "𝕡𝕒𝕤𝕤 class", "𝕡𝕒𝕤𝕤 cl***", 1)
    Filter.setNormalizeFancyText(false)

    check("default permission node", "trchat.server.a", serverPermissionNode("", "A"))
    check("custom permission node", "trchat.server.a", serverPermissionNode("trchat.server.", "A"))
    check("missing dot normalized", "custom.a", serverPermissionNode("custom", "A"))

    val fromA = legacyPacket(sourceName = "a")
    proxyCheck("feature off allows everyone", legacyPacket(enforce = false), "", "30002", "", emptySet(), true)
    proxyCheck("missing source permission", fromA, "", "30002", "", emptySet(), false)
    proxyCheck("default prefix granted", fromA, "", "30002", "", setOf("trchat.server.a"), true)
    proxyCheck("custom prefix granted", legacyPacket(sourceName = "a", prefix = "my.server."), "", "30002", "my.server.", setOf("my.server.a"), true)
    proxyCheck("custom prefix mismatch", legacyPacket(sourceName = "a", prefix = "trchat.server."), "", "30002", "custom.", setOf("trchat.server.a"), false)
    proxyCheck("source server exempt", fromA, "", "30001", "", emptySet(), true)
    proxyCheck("listen permission still required", fromA, "trchat.global", "30002", "", setOf("trchat.server.a"), false)
    proxyCheck("both permissions granted", fromA, "trchat.global", "30002", "", setOf("trchat.server.a", "trchat.global"), true)
    val byPort = legacyPacket()
    proxyCheck("fallback to port granted", byPort, "", "30002", "", setOf("trchat.server.30001"), true)
    proxyCheck("fallback to port denied", byPort, "", "30002", "", emptySet(), false)

    val original = broadcast()
    val packet = ProxyCodec.fromLegacyArray(original)
    check("legacy fields decoded", true, packet != null)
    val envelope = ProxyCodec.encode(packet!!)
    check("envelope has version", true, envelope.contains("\"v\":2"))
    check("envelope has named field", true, envelope.contains("\"listenPerm\":\"perm\""))
    check("envelope has type", true, envelope.contains("\"type\":\"BroadcastRaw\""))
    val decoded = ProxyCodec.decode(envelope)
    check("envelope decoded", true, decoded != null)
    check("roundtrip fields", original.toList(), ProxyCodec.toLegacyArray(decoded!!).toList())

    val singlePackets = splitPackets(original)
    check("single packet", 1, singlePackets.size)
    check("reassembled fields", original.toList(), reassemble(singlePackets).build().toList())
    val encodedPackets = buildMessage(*original).map { String(it, StandardCharsets.UTF_8) }
    check("envelope roundtrip via buildMessage", original.toList(), reassemble(encodedPackets).build().toList())
    val typedPackets = buildPacket(packet).map { String(it, StandardCharsets.UTF_8) }
    val typedBroadcast = reassemble(typedPackets).buildPacket() as? BroadcastRawPacket
    check("typed end to end", original.toList(), typedBroadcast?.let { ProxyCodec.toLegacyArray(it).toList() })
    check("typed listen permission", "perm", typedBroadcast?.listenPerm)
    check(
        "typed source permission", true,
        typedBroadcast?.let { canReceiveBroadcast(it, "30002") { node -> node == "perm" || node == "trchat.server.survival" } }
    )

    val packetCases: List<ProxyPacket> = listOf(
        packet!!,
        SendLangPacket("target", "Node", listOf("one", "two")),
        SendPrivateRawPacket("to", "from", "raw", "fallback", "component", 12005),
        UpdateNamesPacket("30001", "names", "display", "uuids"),
        UpdateAllNamesPacket("names", "display", "uuids"),
        RequestNamesPacket("30001"),
        GlobalMutePacket("true"),
        ShowPacket("ItemShow", "26.2", "diamond", "sha1", "base64"),
        ForwardPacket(GlobalMutePacket("false"))
    )
    packetCases.forEachIndexed { index, expectedPacket ->
        val legacyFields = ProxyCodec.toLegacyArray(expectedPacket).toList()
        val envelopeRoundtrip = ProxyCodec.decode(ProxyCodec.encode(expectedPacket))
        check("packet $index envelope roundtrip", legacyFields, envelopeRoundtrip?.let { ProxyCodec.toLegacyArray(it).toList() })
        val legacyRoundtrip = ProxyCodec.fromLegacyArray(ProxyCodec.toLegacyArray(expectedPacket))
        check("packet $index legacy roundtrip", legacyFields, legacyRoundtrip?.let { ProxyCodec.toLegacyArray(it).toList() })
    }
    check("malformed proxy json rejected", null, ProxyCodec.decode("{"))
    check("future proxy version rejected", null, ProxyCodec.decode("{\"v\":3,\"type\":\"GlobalMute\",\"data\":{\"type\":\"GlobalMute\",\"state\":\"true\"}}"))
    check("unknown proxy packet rejected", null, ProxyCodec.decode("{\"v\":2,\"type\":\"Unknown\",\"data\":{\"type\":\"Unknown\"}}"))
    check("empty legacy packet rejected", null, ProxyCodec.fromLegacyArray(emptyArray()))

    Filter.setPunctuations(emptyList())
    Filter.setWhiteWords(emptyList())
    Filter.setSensitiveWord(listOf("ab", "aba"))
    filterCheck("prefix words match independently", "ab aba", "** ***", 2)
    Filter.setSensitiveWord(listOf("bad"))
    filterCheck("repeated words are all filtered", "bad bad", "*** ***", 2)
    filterCheck("emoji and surrounding text are preserved", "safe 🙂 bad", "safe 🙂 ***", 1)
    Filter.setWhiteWords(listOf("pass"))
    Filter.setSensitiveWord(listOf("ass"))
    filterCheck("whitelist protects only its phrase", "pass class", "pass cl***", 1)
    Filter.setSensitiveWord(emptyList())
    filterCheck("empty word list is safe", "ordinary text", "ordinary text", 0)

    val unknown = arrayOf("UnknownType", "payload")
    check("unknown type passthrough", unknown.toList(), reassemble(splitPackets(unknown)).build().toList())

    val large = broadcast(raw = "x".repeat(35000))
    val largePackets = splitPackets(large)
    check("large message fragmented", true, largePackets.size > 1)
    check("large roundtrip", large.toList(), reassemble(largePackets).build().toList())

    val lossPackets = splitPackets(large).filterIndexed { index, _ -> index != 1 }
    check("loss detected", false, reassemble(lossPackets).isCompleted())
    // #411: 同一分片被投递两次（监听器重复注册 / 代理重发）不能让整条消息永远凑不齐
    val duplicatePackets = splitPackets(large)
    val deduped = reassemble(listOf(duplicatePackets[0], duplicatePackets[0]) + duplicatePackets.drop(1))
    check("duplicate fragment does not block completion", true, deduped.isCompleted())
    check("duplicate fragment kept out of payload", large.toList(), deduped.build().toList())
    val reversedPackets = splitPackets(large)
    check("out-of-order fragments assembled", large.toList(), reassemble(reversedPackets.reversed()).build().toList())
    val completePackets = splitPackets(large)
    check("complete message accepted", true, reassemble(completePackets).isCompleted())
    check("delayed duplicate ignored", false, MessageReader.read(completePackets[0]).isCompleted())

    // #420 / #225: 组件 JSON 中非法的 color="reset"（IA 字体表情 / 旧组件 / 跨服 raw）
    val dirty = """{"text":"","color":"reset","extra":[{"text":"hi","color":"green"},{"text":"x","color":"RESET"},{"text":"y","color":"#ff0000"}]}"""
    val clean = sanitizeComponentJson(dirty)
    check("reset color removed from root", false, clean.contains("\"color\":\"reset\"", ignoreCase = true))
    check("no reset color remains anywhere", false, clean.lowercase().contains("\"color\":\"reset\""))
    check("valid named color preserved", true, clean.contains("\"color\":\"green\""))
    check("hex color preserved", true, clean.contains("\"color\":\"#ff0000\""))
    check("text preserved", true, clean.contains("\"text\":\"hi\""))
    check("extra preserved", true, clean.contains("\"extra\""))
    check("clean json untouched", """{"text":"ok","color":"red"}""", sanitizeComponentJson("""{"text":"ok","color":"red"}"""))
    check("non-json text untouched", "not-json-reset", sanitizeComponentJson("not-json-reset"))
    check("nested reset removed", false,
        sanitizeComponentJson("""{"text":"a","hoverEvent":{"contents":{"text":"b","color":"reset"}}}""")
            .lowercase().contains("\"color\":\"reset\""))
    check("array payload handled", false,
        sanitizeComponentJson("""[{"text":"a","color":"reset"}]""").lowercase().contains("\"color\":\"reset\""))

    // #282: 跨版本转发时剥掉物品悬停（1.8 客户端解析新格式会直接断线）
    val itemHover = """{"text":"[item]","hoverEvent":{"action":"show_item","contents":{"id":"minecraft:stone","count":1}}}"""
    check("item hover stripped", false, stripItemHoverJson(itemHover).contains("show_item"))
    check("item hover text kept", true, stripItemHoverJson(itemHover).contains("[item]"))
    val textHover = """{"text":"x","hoverEvent":{"action":"show_text","contents":"tip"}}"""
    check("text hover kept", true, stripItemHoverJson(textHover).contains("show_text"))
    val nestedHover = """{"text":"","extra":[{"text":"a","hoverEvent":{"action":"show_item","contents":"{id:1b}"}},{"text":"b","hoverEvent":{"action":"show_text","contents":"t"}}]}"""
    val nestedStripped = stripItemHoverJson(nestedHover)
    check("nested item hover stripped", false, nestedStripped.contains("show_item"))
    check("nested text hover kept", true, nestedStripped.contains("show_text"))
    check("component without item hover untouched", textHover, stripItemHoverJson(textHover))
    check("non-json with show_item untouched", "plain-show_item", stripItemHoverJson("plain-show_item"))
    check("hover family legacy", 0, itemHoverFamily(10800))
    check("hover family middle", 1, itemHoverFamily(11605))
    check("hover family modern", 2, itemHoverFamily(12005))
    check("strip when old sender without version", true, needsItemHoverStrip(0, 10800))
    check("no strip from old sender to modern server", false, needsItemHoverStrip(0, 11605))
    check("no strip within same family", false, needsItemHoverStrip(11605, 12001))
    check("strip across families", true, needsItemHoverStrip(12005, 11605))

    // #282: 关闭 Double-Transfer 时由代理直接投递，只能按客户端协议号判断
    check("protocol family 1.8", 0, protocolItemHoverFamily(47))
    check("protocol family 1.15.2", 0, protocolItemHoverFamily(578))
    check("protocol family 1.16", 1, protocolItemHoverFamily(735))
    check("protocol family 1.20.4", 1, protocolItemHoverFamily(765))
    check("protocol family 1.20.5", 2, protocolItemHoverFamily(766))
    check("protocol family 1.21.8", 2, protocolItemHoverFamily(772))
    check("unknown protocol family", -1, protocolItemHoverFamily(0))
    check("strip for legacy client", true, needsItemHoverStripForProtocol(12005, 47))
    check("no strip for same family client", false, needsItemHoverStripForProtocol(12005, 769))
    check("strip from middle sender to legacy client", true, needsItemHoverStripForProtocol(11605, 578))
    check("strip for unknown sender to legacy client", true, needsItemHoverStripForProtocol(0, 47))
    check("no strip for unknown sender to modern client", false, needsItemHoverStripForProtocol(0, 735))
    check("unknown protocol never strips", false, needsItemHoverStripForProtocol(12005, 0))

    // #450 / #508: 老 datasource.yml 里的驱动类名与失败原因归类
    check("legacy mysql driver upgraded", "com.mysql.cj.jdbc.Driver", modernMySQLDriver("com.mysql.jdbc.Driver"))
    check("legacy driver case insensitive", "com.mysql.cj.jdbc.Driver", modernMySQLDriver(" COM.MySQL.jdbc.Driver "))
    check("modern driver untouched", null, modernMySQLDriver("com.mysql.cj.jdbc.Driver"))
    check("blank driver untouched", null, modernMySQLDriver("   "))
    check("null driver untouched", null, modernMySQLDriver(null))
    check("legacy driver hint", DatabaseFailure.AUTHENTICATION,
        classifyDatabaseFailure(listOf("java.sql.SQLException", "Client does not support authentication protocol requested by server")))
    check("public key hint", DatabaseFailure.AUTHENTICATION,
        classifyDatabaseFailure(listOf("java.sql.SQLException", "Public Key Retrieval is not allowed")))
    check("access hint", DatabaseFailure.ACCESS,
        classifyDatabaseFailure(listOf("java.sql.SQLException", "Access denied for user 'root'@'localhost'")))
    check("unknown database hint", DatabaseFailure.ACCESS,
        classifyDatabaseFailure(listOf("java.sql.SQLException", "Unknown database 'trchat'")))
    check("network hint", DatabaseFailure.NETWORK,
        classifyDatabaseFailure(listOf("com.zaxxer.hikari.pool.HikariPool",
            "Failed to initialize pool: Communications link failure")))
    check("driver hint", DatabaseFailure.DRIVER,
        classifyDatabaseFailure(listOf("java.sql.SQLException", "No suitable driver found for jdbc:mysql://localhost")))
    check("unknown failure ignored", null, classifyDatabaseFailure(listOf("java.lang.IllegalStateException", "unavailable")))
    check("empty failure ignored", null, classifyDatabaseFailure(emptyList()))

    // #419: 跨服玩家名单按子服分组，不能因为端口相同、上报顺序不同而互相覆盖
    val index = ProxyNameIndex()
    val lobbyGuest = NameEntry("TrChatGuest", NameEntry.NO_DISPLAY, "uuid-lobby")
    val survivalStranger = NameEntry("TrChatStranger", NameEntry.NO_DISPLAY, "uuid-survival")
    check("empty name index", 0, index.size())
    check("first server registered", true, index.update("lobby", listOf(lobbyGuest)))
    check("second server registered", true, index.update("survival", listOf(survivalStranger)))
    check("both servers kept", setOf("TrChatGuest", "TrChatStranger"), index.flatten().map { it.name }.toSet())
    check("same report is not a change", false, index.update("survival", listOf(survivalStranger)))
    check("no duplicated player", 2, index.flatten().size)
    check("player moved to another server", true, index.update("lobby", listOf(lobbyGuest, survivalStranger.copy(display = "§7[VIP, 1]"))))
    check("comma display keeps both players", 2, index.serverNames("lobby").size)
    check("comma display survives", "§7[VIP, 1]", index.flatten().first { it.name == "TrChatStranger" }.visibleDisplay)
    check("placeholder display hidden", null, lobbyGuest.visibleDisplay)

    val switching = ProxyNameIndex()
    switching.update("lobby", listOf(NameEntry("TrChatGuest", NameEntry.NO_DISPLAY, "u1")))
    switching.refresh(listOf(ProxyNameIndex.OnlineName("TrChatGuest", "u1", null)))
    check("server kept while switching", listOf("TrChatGuest"), switching.flatten().map { it.name })
    switching.refresh(listOf(ProxyNameIndex.OnlineName("TrChatGuest", "u1", "survival")))
    check("server updated after switching", listOf("TrChatGuest"), switching.serverNames("survival").map { it.name })

    val commaNames = listOf(NameEntry("A", "§7[VIP, 1]", "ua"), NameEntry("B", NameEntry.NO_DISPLAY, "ub"))
    val commaDecoded = ProxyCodec.decode(ProxyCodec.encode(allNamesPacket(commaNames))) as? UpdateAllNamesPacket
    check("name entries transported", commaNames, commaDecoded?.resolvedEntries)
    check("comma display transported", "§7[VIP, 1]", commaDecoded?.resolvedEntries?.firstOrNull()?.display)
    val legacyNames = UpdateAllNamesPacket("A,B", "§7[VIP, 1],#", "ua,ub")
    check("legacy name lists still parsed", listOf("A", "B"), legacyNames.resolvedEntries.map { it.name })
    check("legacy misalignment keeps uuid", listOf("ua", "ub"), legacyNames.resolvedEntries.map { it.uuid })

    if (failures > 0) {
        throw AssertionError("$failures check(s) failed")
    }
    println("ALL CHECKS PASSED")
}
