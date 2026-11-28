package me.arasple.mc.trchat.module.internal.listener

import me.arasple.mc.trchat.util.sanitizeComponentJson
import me.arasple.mc.trchat.api.impl.BungeeComponentManager
import me.arasple.mc.trchat.api.impl.BungeeProxyManager
import me.arasple.mc.trchat.module.internal.TrChatBungee
import me.arasple.mc.trchat.util.print
import me.arasple.mc.trchat.util.proxy.BroadcastRawPacket
import me.arasple.mc.trchat.util.proxy.ForwardPacket
import me.arasple.mc.trchat.util.proxy.ProxyPacket
import me.arasple.mc.trchat.util.proxy.SendLangPacket
import me.arasple.mc.trchat.util.proxy.UpdateNamesPacket
import me.arasple.mc.trchat.util.proxy.canReceiveBroadcast
import me.arasple.mc.trchat.util.proxy.common.MessageReader
import net.md_5.bungee.api.ProxyServer
import net.md_5.bungee.api.connection.Connection
import net.md_5.bungee.api.event.PlayerDisconnectEvent
import net.md_5.bungee.api.event.PluginMessageEvent
import net.md_5.bungee.api.event.PostLoginEvent
import net.md_5.bungee.api.event.ServerSwitchEvent
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.event.SubscribeEvent
import taboolib.common.platform.function.console
import taboolib.common.platform.function.server
import taboolib.common.platform.function.submit
import taboolib.module.chat.Components
import java.io.IOException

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
            } catch (ex: IOException) {
                ex.print("Error occurred while reading plugin message.")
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
                val message = kotlin.runCatching { Components.parseRaw(sanitizeComponentJson(packet.raw)) }
                    .getOrElse { Components.text(packet.fallback) }
                message.sendTo(console())

                if (packet.doubleTransfer) {
                    BungeeProxyManager.sendPacketToAll(packet) {
                        packet.ports.isEmpty() || it.address.port in packet.ports
                    }
                } else {
                    server<ProxyServer>().servers.forEach { (_, v) ->
                        if (packet.ports.isEmpty() || v.address.port in packet.ports) {
                            val ownPort = v.address.port.toString()
                            val receivers = v.players.filter { receiver ->
                                canReceiveBroadcast(packet, ownPort) { node -> receiver.hasPermission(node) }
                            }
                            receivers.forEach {
                                BungeeComponentManager.sendComponent(it, message, packet.uuid)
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
                val port = packet.port.toIntOrNull() ?: connection.address.port
                val names = packet.names.split(",")
                val displayNames = packet.displayNames.split(",")
                val uuids = packet.uuids.split(",")
                val updated = names.mapIndexed { index, name ->
                    Triple(name, displayNames[index], uuids[index])
                }
                if (BungeeProxyManager.updateNames(port, updated)) {
                    BungeeProxyManager.updateAllNames()
                }
            }
            else -> Unit
        }
    }

}
