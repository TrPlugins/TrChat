package me.arasple.mc.trchat.module.internal.listener

import me.arasple.mc.trchat.util.sanitizeComponentJson
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.event.connection.PostLoginEvent
import com.velocitypowered.api.event.player.ServerPostConnectEvent
import com.velocitypowered.api.proxy.ServerConnection
import me.arasple.mc.trchat.api.impl.VelocityProxyManager
import me.arasple.mc.trchat.module.internal.TrChatVelocity.plugin
import me.arasple.mc.trchat.util.print
import me.arasple.mc.trchat.util.proxy.BroadcastRawPacket
import me.arasple.mc.trchat.util.proxy.ForwardPacket
import me.arasple.mc.trchat.util.proxy.ProxyPacket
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
import taboolib.common.platform.function.warning
import java.io.IOException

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
        } catch (ex: IOException) {
            ex.print("Error occurred while reading plugin message.")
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
                val message = kotlin.runCatching { GsonComponentSerializer.gson().deserialize(sanitizeComponentJson(packet.raw)) }
                    .getOrElse { LegacyComponentSerializer.legacySection().deserialize(packet.fallback) }
                plugin.server.consoleCommandSource.sendMessage(message)

                if (packet.doubleTransfer) {
                    VelocityProxyManager.sendPacketToAll(packet) {
                        packet.ports.isEmpty() || it.serverInfo.address.port in packet.ports
                    }
                } else {
                    plugin.server.allServers.forEach { server ->
                        if (packet.ports.isEmpty() || server.serverInfo.address.port in packet.ports) {
                            val ownPort = server.serverInfo.address.port.toString()
                            val receivers = server.playersConnected.filter { receiver ->
                                canReceiveBroadcast(packet, ownPort) { node -> receiver.hasPermission(node) }
                            }
                            receivers.forEach {
                                it.sendIdentifiedMessage(Identity.identity(packet.uuid.toUUID()), message)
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
                val port = packet.port.toIntOrNull() ?: connection.serverInfo.address.port
                val names = packet.names.split(",")
                val displayNames = packet.displayNames.split(",")
                val uuids = packet.uuids.split(",")
                val updated = names.mapIndexed { index, name ->
                    Triple(name, displayNames[index], uuids[index])
                }
                if (VelocityProxyManager.updateNames(port, updated)) {
                    VelocityProxyManager.updateAllNames()
                }
            }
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
