package me.arasple.mc.trchat.module.internal.listener

import me.arasple.mc.trchat.util.sanitizeComponentJson
import me.arasple.mc.trchat.util.needsItemHoverStripForProtocol
import me.arasple.mc.trchat.util.stripItemHoverJson
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.event.connection.PostLoginEvent
import com.velocitypowered.api.event.player.ServerPostConnectEvent
import com.velocitypowered.api.proxy.ServerConnection
import me.arasple.mc.trchat.api.impl.VelocityProxyManager
import me.arasple.mc.trchat.module.internal.TrChatVelocity.plugin
import me.arasple.mc.trchat.util.proxy.BroadcastRawPacket
import me.arasple.mc.trchat.util.proxy.ForwardPacket
import me.arasple.mc.trchat.util.proxy.ProxyPacket
import me.arasple.mc.trchat.util.proxy.RequestNamesPacket
import me.arasple.mc.trchat.util.proxy.SendLangPacket
import me.arasple.mc.trchat.util.proxy.UpdateNamesPacket
import me.arasple.mc.trchat.util.proxy.canReceiveBroadcast
import me.arasple.mc.trchat.util.proxy.common.MessageReader
import me.arasple.mc.trchat.util.toUUID
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.identity.Identity
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.event.SubscribeEvent
import taboolib.common.platform.function.submit
import taboolib.common.platform.function.debug
import taboolib.common.platform.function.warning

/**
 * ListenerVelocityTransfer
 * me.arasple.mc.trchat.util.proxy.velocity
 *
 * @author ItsFlicker
 * @since 2021/8/21 13:29
 */
@PlatformSide(Platform.VELOCITY)
object ListenerVelocityTransfer {

    @SubscribeEvent
    fun onTransfer(e: PluginMessageEvent) {
        if (e.identifier != VelocityProxyManager.incoming) return
        val source = e.source
        if (source !is ServerConnection) {
            warning("Received trchat:proxy message, but source is not ServerConnection")
            return
        }
        try {
            val message = MessageReader.read(e.data)
            if (message.isCompleted) {
                message.buildPacket()?.let { execute(it, source) }
            }
        } catch (ex: Throwable) {
            // 分片被截断、频道被别的插件复用等异常不应该冒泡到事件总线 (#411)
            debug("Error occurred while reading plugin message: ${ex.message}")
        }
    }

    @SubscribeEvent
    fun onProxyJoin(e: PostLoginEvent) {
        updateAllNamesLater()
    }

    @SubscribeEvent
    fun onProxyQuit(e: DisconnectEvent) {
        updateAllNamesLater()
    }

    @SubscribeEvent
    fun onProxySwitch(e: ServerPostConnectEvent) {
        updateAllNamesLater()
    }

    private fun updateAllNamesLater() {
        submit(delay = 30) {
            VelocityProxyManager.updateAllNames()
        }
    }

    private fun execute(packet: ProxyPacket, connection: ServerConnection) {
        when (packet) {
            is ForwardPacket -> VelocityProxyManager.sendPacketToAll(packet)
            is BroadcastRawPacket -> {
                val raw = sanitizeComponentJson(packet.raw)
                val message = kotlin.runCatching { GsonComponentSerializer.gson().deserialize(raw) }
                    .getOrElse { LegacyComponentSerializer.legacySection().deserialize(packet.fallback) }
                plugin.server.consoleCommandSource.sendMessage(message)

                if (packet.doubleTransfer) {
                    VelocityProxyManager.sendPacketToAll(packet) {
                        packet.ports.isEmpty() || it.serverInfo.address.port in packet.ports
                    }
                } else {
                    // 关闭 Double-Transfer 时由代理直接发给客户端, 消息不经过子服,
                    // 子服侧按版本剥物品悬停的处理不会生效, 这里按收件人协议号补上 (#282)
                    val legacy by lazy {
                        kotlin.runCatching { GsonComponentSerializer.gson().deserialize(stripItemHoverJson(raw)) }
                            .getOrElse { LegacyComponentSerializer.legacySection().deserialize(packet.fallback) }
                    }
                    plugin.server.allServers.forEach { server ->
                        if (packet.ports.isEmpty() || server.serverInfo.address.port in packet.ports) {
                            val ownPort = server.serverInfo.address.port.toString()
                            val receivers = server.playersConnected.filter { receiver ->
                                canReceiveBroadcast(packet, ownPort) { node -> receiver.hasPermission(node) }
                            }
                            receivers.forEach {
                                val payload = if (needsItemHoverStripForProtocol(packet.sourceVersion, it.protocolVersion.protocol)) legacy else message
                                // 单个玩家发包失败不应该连累同一子服的其他人 (#411)
                                runCatching { it.sendIdentifiedMessage(Identity.identity(packet.uuid.toUUID()), payload) }
                                    .onFailure { error -> debug("Failed to deliver proxy message to ${it.username}: ${error.message}") }
                            }
                            if (packet.mentioned.isNotEmpty() && packet.senderName.isNotEmpty()) {
                                receivers.filter { it.username in packet.mentioned }.forEach {
                                    VelocityProxyManager.sendPacket(
                                        server,
                                        SendLangPacket(it.username, "Function-Mention-Notify", listOf(packet.senderName))
                                    )
                                }
                            }
                        }
                    }
                }
            }
            is UpdateNamesPacket -> {
                // 名单归属一律用代理自己认得的子服名，忽略子服自报端口：
                // 面板服里 server.properties 的端口经常和代理连接端口不一致，会互相覆盖 (#419)
                val serverName = connection.serverInfo.name
                if (VelocityProxyManager.updateNames(serverName, packet.resolvedEntries)) {
                    VelocityProxyManager.updateAllNames()
                }
            }
            is RequestNamesPacket -> VelocityProxyManager.updateAllNames()
            else -> Unit
        }
    }

    private val sendMessageWithIdentity by lazy {
        runCatching { Audience::class.java.getMethod("sendMessage", Identity::class.java, Component::class.java) }.getOrNull()
    }

    @Suppress("Deprecation")
    private fun Audience.sendIdentifiedMessage(identity: Identity, message: Component) {
        if (sendMessageWithIdentity != null) {
            sendMessage(identity, message)
        } else {
            sendMessage(message)
        }
    }

}
