package me.arasple.mc.trchat.api.impl

import com.google.common.util.concurrent.ThreadFactoryBuilder
import me.arasple.mc.trchat.api.ProxyMessageManager
import me.arasple.mc.trchat.module.internal.TrChatBungee
import me.arasple.mc.trchat.util.print
import me.arasple.mc.trchat.util.proxy.NameEntry
import me.arasple.mc.trchat.util.proxy.ProxyNameIndex
import me.arasple.mc.trchat.util.proxy.ProxyPacket
import me.arasple.mc.trchat.util.proxy.allNamesPacket
import me.arasple.mc.trchat.util.proxy.buildMessage
import me.arasple.mc.trchat.util.proxy.buildPacket
import net.md_5.bungee.api.ProxyServer
import net.md_5.bungee.api.config.ServerInfo
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformFactory
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.Schedule
import taboolib.common.platform.function.server
import taboolib.common.util.unsafeLazy
import java.io.IOException
import java.util.concurrent.*

/**
 * @author ItsFlicker
 * @since 2022/6/18 19:21
 */
@PlatformSide(Platform.BUNGEE)
object BungeeProxyManager : ProxyMessageManager {

    init {
        // 防止在误判平台时执行 Bungee 专有初始化 (例如 Velocity 被 shade 进 Bungee API)
        if (Platform.CURRENT == Platform.BUNGEE) {
            PlatformFactory.registerAPI<ProxyMessageManager>(this)
            server<ProxyServer>().registerChannel(TrChatBungee.TRCHAT_CHANNEL)
        }
    }

    override val executor: ExecutorService by unsafeLazy {
        val factory = ThreadFactoryBuilder().setNameFormat("TrChat PluginMessage Processing Thread #%d").build()
        Executors.newFixedThreadPool(8, factory)
    }

    override val nameIndex = ProxyNameIndex()

    override fun sendMessage(recipient: Any, vararg args: String): Future<*> {
        if (recipient !is ServerInfo) {
            return CompletableFuture.completedFuture(false)
        }
        return executor.submit {
            try {
                for (bytes in buildMessage(*args)) {
                    recipient.sendData(TrChatBungee.TRCHAT_CHANNEL, bytes)
                }
            } catch (e: IOException) {
                e.print("Failed to send proxy trchat message!")
            }
        }
    }

    fun sendMessageToAll(vararg args: String, predicate: (ServerInfo) -> Boolean = { true }): Future<*> {
        val recipients = server<ProxyServer>().servers.filter { (_, v) -> v.players.isNotEmpty() && predicate(v) }
        return executor.submit {
            try {
                for (bytes in buildMessage(*args)) {
                    recipients.forEach { (_, v) ->
                        v.sendData(TrChatBungee.TRCHAT_CHANNEL, bytes)
                    }
                }
            } catch (e: IOException) {
                e.print("Failed to send proxy trchat message!")
            }
        }
    }

    override fun sendPacket(recipient: Any, packet: ProxyPacket): Future<*> {
        if (recipient !is ServerInfo) {
            return CompletableFuture.completedFuture(false)
        }
        return executor.submit {
            try {
                for (bytes in buildPacket(packet)) {
                    recipient.sendData(TrChatBungee.TRCHAT_CHANNEL, bytes)
                }
            } catch (e: IOException) {
                e.print("Failed to send proxy trchat message!")
            }
        }
    }

    fun sendPacketToAll(packet: ProxyPacket, predicate: (ServerInfo) -> Boolean = { true }): Future<*> {
        val recipients = server<ProxyServer>().servers.filter { (_, v) -> v.players.isNotEmpty() && predicate(v) }
        return executor.submit {
            try {
                for (bytes in buildPacket(packet)) {
                    recipients.forEach { (_, v) ->
                        v.sendData(TrChatBungee.TRCHAT_CHANNEL, bytes)
                    }
                }
            } catch (e: IOException) {
                e.print("Failed to send proxy trchat message!")
            }
        }
    }

    @Schedule(period = 1200L)
    @Synchronized
    override fun updateAllNames() {
        refreshNamesFromProxy()
        sendPacketToAll(allNamesPacket(nameIndex.flatten()))
    }

    @Synchronized
    fun updateNames(server: String, entries: List<NameEntry>): Boolean = nameIndex.update(server, entries)

    private fun refreshNamesFromProxy() {
        nameIndex.refresh(
            server<ProxyServer>().players.map { player ->
                ProxyNameIndex.OnlineName(
                    name = player.name,
                    uuid = player.uniqueId.toString(),
                    server = player.server?.info?.name
                )
            }
        )
    }

}
