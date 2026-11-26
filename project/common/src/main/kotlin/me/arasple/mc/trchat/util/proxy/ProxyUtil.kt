package me.arasple.mc.trchat.util.proxy

import me.arasple.mc.trchat.util.parseString
import me.arasple.mc.trchat.util.proxy.common.MessageBuilder
import java.util.*

fun buildPacket(packet: ProxyPacket): List<ByteArray> {
    return MessageBuilder.create(arrayOf(UUID.randomUUID().parseString(), ProxyCodec.encode(packet)))
}

@Deprecated("Use buildPacket(ProxyPacket) instead", ReplaceWith("buildPacket(packet)"))
fun buildMessage(vararg messages: String): List<ByteArray> {
    val source: Array<String> = Array(messages.size) { messages[it] }
    val packet = ProxyCodec.fromArray(source)
    return if (packet != null) {
        buildPacket(packet)
    } else {
        MessageBuilder.create(arrayOf(UUID.randomUUID().parseString(), *source))
    }
}

const val DEFAULT_SERVER_PERMISSION_PREFIX = "trchat.server."

/**
 * 按配置前缀生成来源子服权限节点。前缀为空时使用默认值，缺少结尾的点会自动补齐。
 */
fun serverPermissionNode(prefix: String, source: String): String {
    val normalized = prefix.ifEmpty { DEFAULT_SERVER_PERMISSION_PREFIX }
    return (if (normalized.endsWith(".")) normalized else "$normalized.") + source.lowercase()
}

/**
 * 跨服广播的接收侧过滤。
 *
 * data[9]  = 来源子服名称（未配置时为空）
 * data[10] = 来源子服端口
 * data[11] = 是否按来源子服权限过滤
 * data[12] = 来源子服权限前缀（可自定义）
 *
 * 开启后需要 <前缀><来源名称或端口> 才能收到其他子服的消息；
 * 来源子服自身不受该权限限制。
 */
fun canReceiveBroadcast(
    data: Array<String>,
    listenPerm: String,
    ownPort: String,
    permissionPrefix: String,
    hasPermission: (String) -> Boolean
): Boolean {
    if (listenPerm.isNotEmpty() && !hasPermission(listenPerm)) {
        return false
    }
    if (!data.getOrElse(11) { "false" }.toBoolean()) {
        return true
    }
    val sourceName = data.getOrElse(9) { "" }
    val sourcePort = data.getOrElse(10) { "" }
    if (sourcePort.isNotEmpty() && sourcePort == ownPort) {
        return true
    }
    val source = sourceName.ifEmpty { sourcePort }
    return source.isNotEmpty() && hasPermission(serverPermissionNode(permissionPrefix, source))
}

fun canReceiveBroadcast(
    packet: BroadcastRawPacket,
    ownPort: String,
    hasPermission: (String) -> Boolean
): Boolean {
    if (packet.listenPerm.isNotEmpty() && !hasPermission(packet.listenPerm)) {
        return false
    }
    if (!packet.enforceServerPermission) {
        return true
    }
    if (packet.sourcePort.isNotEmpty() && packet.sourcePort == ownPort) {
        return true
    }
    val source = packet.sourceName.ifEmpty { packet.sourcePort }
    return source.isNotEmpty() && hasPermission(serverPermissionNode(packet.permissionPrefix, source))
}