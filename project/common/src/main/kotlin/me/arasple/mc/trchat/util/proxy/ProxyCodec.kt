package me.arasple.mc.trchat.util.proxy

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * 跨服消息的具名字段载体。
 *
 * 协议信封格式：
 * {"v":2,"type":"BroadcastRaw","data":{...具名字段...}}
 */
sealed class ProxyPacket {
    abstract val type: String

    companion object {
        const val VERSION = 2
    }
}

data class ForwardPacket(val child: ProxyPacket) : ProxyPacket() {
    override val type: String = "ForwardMessage"
}

data class BroadcastRawPacket(
    val uuid: String = "",
    val raw: String = "",
    val listenPerm: String = "",
    val doubleTransfer: Boolean = true,
    val ports: List<Int> = emptyList(),
    val fallback: String = "",
    val senderName: String = "",
    val mentioned: List<String> = emptyList(),
    val sourceName: String = "",
    val sourcePort: String = "",
    val enforceServerPermission: Boolean = false,
    val permissionPrefix: String = DEFAULT_SERVER_PERMISSION_PREFIX
) : ProxyPacket() {
    override val type: String = "BroadcastRaw"
}

data class SendLangPacket(
    val target: String = "",
    val node: String = "",
    val args: List<String> = emptyList()
) : ProxyPacket() {
    override val type: String = "SendLang"
}

data class SendPrivateRawPacket(
    val to: String = "",
    val from: String = "",
    val raw: String = "",
    val fallback: String = "",
    val msgComponent: String = ""
) : ProxyPacket() {
    override val type: String = "SendPrivateRaw"
}

data class UpdateNamesPacket(
    val port: String = "",
    val names: String = "",
    val displayNames: String = "",
    val uuids: String = ""
) : ProxyPacket() {
    override val type: String = "UpdateNames"
}

data class UpdateAllNamesPacket(
    val names: String = "",
    val displayNames: String = "",
    val uuids: String = ""
) : ProxyPacket() {
    override val type: String = "UpdateAllNames"
}

data class GlobalMutePacket(val state: String = "") : ProxyPacket() {
    override val type: String = "GlobalMute"
}

class ShowPacket(
    override val type: String,
    val version: String = "",
    val name: String = "",
    val sha1: String = "",
    val base64: String = ""
) : ProxyPacket()

object ProxyCodec {

    private val gson = GsonBuilder().disableHtmlEscaping().create()

    @JvmStatic
    fun encode(packet: ProxyPacket): String {
        val envelope = JsonObject()
        envelope.addProperty("v", ProxyPacket.VERSION)
        envelope.addProperty("type", packet.type)
        envelope.add("data", gson.toJsonTree(packet))
        return envelope.toString()
    }

    @JvmStatic
    fun decode(text: String): ProxyPacket? {
        return runCatching {
            val envelope = JsonParser().parse(text).asJsonObject
            if (!envelope.has("v") || !envelope.has("type") || !envelope.has("data")) {
                return@runCatching null
            }
            val version = envelope["v"].asInt
            if (version > ProxyPacket.VERSION) {
                return@runCatching null
            }
            val type = envelope["type"].asString
            val data = envelope["data"].asJsonObject
            val packet = when (type) {
                "ForwardMessage" -> ForwardPacket(decode(data["child"].asJsonObject))
                "BroadcastRaw" -> gson.fromJson(data, BroadcastRawPacket::class.java)
                "SendLang" -> gson.fromJson(data, SendLangPacket::class.java)
                "SendPrivateRaw" -> gson.fromJson(data, SendPrivateRawPacket::class.java)
                "UpdateNames" -> gson.fromJson(data, UpdateNamesPacket::class.java)
                "UpdateAllNames" -> gson.fromJson(data, UpdateAllNamesPacket::class.java)
                "GlobalMute" -> gson.fromJson(data, GlobalMutePacket::class.java)
                "ItemShow", "InventoryShow", "EnderChestShow" -> gson.fromJson(data, ShowPacket::class.java)
                else -> null
            }
            if (packet == null || packet.type != type) null else packet
        }.getOrNull()
    }

    @JvmStatic
    fun toLegacyArray(packet: ProxyPacket): Array<String> {
        return when (packet) {
            is ForwardPacket -> arrayOf("ForwardMessage", *toLegacyArray(packet.child))
            is BroadcastRawPacket -> arrayOf(
                "BroadcastRaw", packet.uuid, packet.raw, packet.listenPerm,
                packet.doubleTransfer.toString(), packet.ports.joinToString(";"),
                packet.fallback, packet.senderName, packet.mentioned.joinToString(","),
                packet.sourceName, packet.sourcePort, packet.enforceServerPermission.toString(),
                packet.permissionPrefix
            )
            is SendLangPacket -> arrayOf("SendLang", packet.target, packet.node, *packet.args.toTypedArray())
            is SendPrivateRawPacket -> arrayOf(
                "SendPrivateRaw", packet.to, packet.from, packet.raw, packet.fallback, packet.msgComponent
            )
            is UpdateNamesPacket -> arrayOf(
                "UpdateNames", packet.port, packet.names, packet.displayNames, packet.uuids
            )
            is UpdateAllNamesPacket -> arrayOf(
                "UpdateAllNames", packet.names, packet.displayNames, packet.uuids
            )
            is GlobalMutePacket -> arrayOf("GlobalMute", packet.state)
            is ShowPacket -> arrayOf(
                packet.type, packet.version, packet.name, packet.sha1, packet.base64
            )
        }
    }

    /**
     * 解码传输层给出的字段数组：新版是单元素信封，旧版是位置参数数组。
     */
    @JvmStatic
    fun fromArray(fields: Array<String>): ProxyPacket? {
        if (fields.size == 1 && fields[0].startsWith("{")) {
            return decode(fields[0])
        }
        return fromLegacyArray(fields)
    }

    @JvmStatic
    fun fromLegacyArray(fields: Array<String>): ProxyPacket? {
        if (fields.isEmpty()) return null
        if (fields[0] == "ForwardMessage") {
            val child = fromLeaf(fields.getOrNull(1) ?: return null, fields.drop(2)) ?: return null
            return ForwardPacket(child)
        }
        return fromLeaf(fields[0], fields.drop(1))
    }

    private fun fromLeaf(type: String, args: List<String>): ProxyPacket? {
        fun arg(index: Int): String = args.getOrElse(index) { "" }
        return when (type) {
            "BroadcastRaw" -> BroadcastRawPacket(
                uuid = arg(0),
                raw = arg(1),
                listenPerm = arg(2),
                doubleTransfer = arg(3).toBoolean(),
                ports = arg(4).split(";").filter { it.isNotEmpty() }.mapNotNull { it.toIntOrNull() },
                fallback = arg(5),
                senderName = arg(6),
                mentioned = arg(7).split(",").filter { it.isNotEmpty() },
                sourceName = arg(8),
                sourcePort = arg(9),
                enforceServerPermission = arg(10).toBoolean(),
                permissionPrefix = arg(11).ifEmpty { DEFAULT_SERVER_PERMISSION_PREFIX }
            )
            "SendLang" -> SendLangPacket(arg(0), arg(1), args.drop(2))
            "SendPrivateRaw" -> SendPrivateRawPacket(arg(0), arg(1), arg(2), arg(3), arg(4))
            "UpdateNames" -> UpdateNamesPacket(arg(0), arg(1), arg(2), arg(3))
            "UpdateAllNames" -> UpdateAllNamesPacket(arg(0), arg(1), arg(2))
            "GlobalMute" -> GlobalMutePacket(arg(0))
            "ItemShow", "InventoryShow", "EnderChestShow" -> ShowPacket(type, arg(0), arg(1), arg(2), arg(3))
            else -> null
        }
    }

    private fun decode(data: JsonObject): ProxyPacket {
        val type = data["type"].asString
        return when (type) {
            "ForwardMessage" -> ForwardPacket(decode(data["child"].asJsonObject))
            "BroadcastRaw" -> gson.fromJson(data, BroadcastRawPacket::class.java)
            "SendLang" -> gson.fromJson(data, SendLangPacket::class.java)
            "SendPrivateRaw" -> gson.fromJson(data, SendPrivateRawPacket::class.java)
            "UpdateNames" -> gson.fromJson(data, UpdateNamesPacket::class.java)
            "UpdateAllNames" -> gson.fromJson(data, UpdateAllNamesPacket::class.java)
            "GlobalMute" -> gson.fromJson(data, GlobalMutePacket::class.java)
            "ItemShow", "InventoryShow", "EnderChestShow" -> gson.fromJson(data, ShowPacket::class.java)
            else -> throw IllegalArgumentException("Unknown packet type: $type")
        }
    }
}
