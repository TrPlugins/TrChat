package me.arasple.mc.trchat.module.internal.listener

import me.arasple.mc.trchat.util.sanitizeComponentJson
import me.arasple.mc.trchat.util.needsItemHoverStripForProtocol
import me.arasple.mc.trchat.util.stripItemHoverJson
import me.arasple.mc.trchat.api.impl.BungeeComponentManager
import me.arasple.mc.trchat.api.impl.BungeeProxyManager
import me.arasple.mc.trchat.module.internal.TrChatBungee
import me.arasple.mc.trchat.util.proxy.BroadcastRawPacket
import me.arasple.mc.trchat.util.proxy.ForwardPacket
import me.arasple.mc.trchat.util.proxy.ProxyPacket
import me.arasple.mc.trchat.util.proxy.RequestNamesPacket
import me.arasple.mc.trchat.util.proxy.SendLangPacket
import me.arasple.mc.trchat.util.proxy.UpdateNamesPacket
import me.arasple.mc.trchat.util.proxy.canReceiveBroadcast
import me.arasple.mc.trchat.util.proxy.common.MessageReader
import net.md_5.bungee.api.ProxyServer
import net.md_5.bungee.api.connection.Connection
import net.md_5.bungee.api.connection.Server
import net.md_5.bungee.api.event.PlayerDisconnectEvent
import net.md_5.bungee.api.event.PluginMessageEvent
import net.md_5.bungee.api.event.PostLoginEvent
import net.md_5.bungee.api.event.ServerSwitchEvent
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.event.SubscribeEvent
import taboolib.common.platform.function.console
import taboolib.common.platform.function.debug
import taboolib.common.platform.function.server
import taboolib.common.platform.function.submit
import taboolib.module.chat.Components

/**
 * ListenerBungeeTransfer
 * me.arasple.mc.trchat.util.proxy.bungee
 *
 * @author ItsFlicker
 * @since 2021/8/9 15:01
 */
@PlatformSide(Platform.BUNGEE)
object ListenerBungeeTransfer {

    @SubscribeEvent(level = 0)
    fun onTransfer(e: PluginMessageEvent) {
        if (e.isCancelled) {
            return
        }
        if (e.tag == TrChatBungee.TRCHAT_CHANNEL) {
            try {
                val message = MessageReader.read(e.data)
                if (message.isCompleted) {
                    message.buildPacket()?.let { execute(it, e.sender) }
                }
            } catch (ex: Throwable) {
                // 分片被截断、频道被别的插件复用等异常不应该冒泡到事件总线 (#411)
                debug("Error occurred while reading plugin message: ${ex.message}")
            }
        }
    }

    @SubscribeEvent
    fun onProxyJoin(e: PostLoginEvent) {
        updateAllNamesLater()
    }

    @SubscribeEvent
    fun onProxyQuit(e: PlayerDisconnectEvent) {
        updateAllNamesLater()
    }

    @SubscribeEvent
    fun onProxySwitch(e: ServerSwitchEvent) {
        updateAllNamesLater()
    }

    private fun updateAllNamesLater() {
        submit(delay = 30) {
            BungeeProxyManager.updateAllNames()
        }
    }

    @Suppress("Deprecation")
    private fun execute(packet: ProxyPacket, connection: Connection) {
        when (packet) {
            is ForwardPacket -> BungeeProxyManager.sendPacketToAll(packet)
            is BroadcastRawPacket -> {
                val raw = sanitizeComponentJson(packet.raw)
                val message = kotlin.runCatching { Components.parseRaw(raw) }
                    .getOrElse { Components.text(packet.fallback) }
                message.sendTo(console())

                if (packet.doubleTransfer) {
                    BungeeProxyManager.sendPacketToAll(packet) {
                        packet.ports.isEmpty() || it.address.port in packet.ports
                    }
                } else {
                    // 关闭 Double-Transfer 时由代理直接发给客户端, 消息不经过子服,
                    // 子服侧按版本剥物品悬停的处理不会生效, 这里按收件人协议号补上 (#282)
                    val legacy by lazy {
                        kotlin.runCatching { Components.parseRaw(stripItemHoverJson(raw)) }
                            .getOrElse { Components.text(packet.fallback) }
                    }
                    server<ProxyServer>().servers.forEach { (_, v) ->
                        if (packet.ports.isEmpty() || v.address.port in packet.ports) {
                            val ownPort = v.address.port.toString()
                            val receivers = v.players.filter { receiver ->
                                canReceiveBroadcast(packet, ownPort) { node -> receiver.hasPermission(node) }
                            }
                            receivers.forEach {
                                val protocol = runCatching { it.pendingConnection.version }.getOrDefault(0)
                                val payload = if (needsItemHoverStripForProtocol(packet.sourceVersion, protocol)) legacy else message
                                // 单个玩家发包失败不应该连累同一子服的其他人 (#411)
                                runCatching { BungeeComponentManager.sendComponent(it, payload, packet.uuid) }
                                    .onFailure { error -> debug("Failed to deliver proxy message to ${it.name}: ${error.message}") }
                            }
                            if (packet.mentioned.isNotEmpty() && packet.senderName.isNotEmpty()) {
                                receivers.filter { it.name in packet.mentioned }.forEach {
                                    BungeeProxyManager.sendPacket(
                                        v,
                                        SendLangPacket(it.name, "Function-Mention-Notify", listOf(packet.senderName))
                                    )
                                }
                            }
                        }
                    }
                }
            }
            is UpdateNamesPacket -> {
                // 同 Velocity 端：名单归属用代理认得的子服名，不信子服自报的端口 (#419)
                val serverName = (connection as? Server)?.info?.name ?: return
                if (BungeeProxyManager.updateNames(serverName, packet.resolvedEntries)) {
                    BungeeProxyManager.updateAllNames()
                }
            }
            is RequestNamesPacket -> BungeeProxyManager.updateAllNames()
            else -> Unit
        }
    }

}
