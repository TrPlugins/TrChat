package me.arasple.mc.trchat.module.internal.proxy

import me.arasple.mc.trchat.util.sanitizeComponentJson
import me.arasple.mc.trchat.util.needsItemHoverStrip
import me.arasple.mc.trchat.util.stripItemHoverJson
import me.arasple.mc.trchat.api.impl.BukkitProxyManager
import me.arasple.mc.trchat.module.display.channel.PrivateChannel
import me.arasple.mc.trchat.module.display.function.standard.EnderChestShow
import me.arasple.mc.trchat.module.display.function.standard.InventoryShow
import me.arasple.mc.trchat.module.display.function.standard.ItemShow
import me.arasple.mc.trchat.module.internal.TrChatBukkit
import me.arasple.mc.trchat.module.internal.command.main.CommandReply
import me.arasple.mc.trchat.module.internal.proxy.redis.RedisManager
import me.arasple.mc.trchat.module.internal.proxy.redis.TrRedisMessage
import me.arasple.mc.trchat.util.print
import me.arasple.mc.trchat.util.proxy.BroadcastRawPacket
import me.arasple.mc.trchat.util.proxy.ForwardPacket
import me.arasple.mc.trchat.util.proxy.GlobalMutePacket
import me.arasple.mc.trchat.util.proxy.ProxyCodec
import me.arasple.mc.trchat.util.proxy.ProxyPacket
import me.arasple.mc.trchat.util.proxy.RequestNamesPacket
import me.arasple.mc.trchat.util.proxy.SendLangPacket
import me.arasple.mc.trchat.util.proxy.SendPrivateRawPacket
import me.arasple.mc.trchat.util.proxy.ShowPacket
import me.arasple.mc.trchat.util.proxy.UpdateAllNamesPacket
import me.arasple.mc.trchat.util.proxy.UpdateNamesPacket
import me.arasple.mc.trchat.util.proxy.buildMessage
import me.arasple.mc.trchat.util.proxy.buildPacket
import me.arasple.mc.trchat.util.proxy.canReceiveBroadcast
import me.arasple.mc.trchat.util.proxy.common.MessageReader
import me.arasple.mc.trchat.util.sendComponent
import me.arasple.mc.trchat.util.toUUID
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.plugin.messaging.PluginMessageListener
import org.bukkit.plugin.messaging.PluginMessageRecipient
import taboolib.common.TabooLib
import taboolib.common.platform.function.console
import taboolib.common.platform.function.debug
import taboolib.common.platform.function.getProxyPlayer
import taboolib.common.runtime.ScopedContext
import taboolib.common5.util.decodeBase64
import taboolib.module.chat.ComponentText
import taboolib.module.chat.Components
import taboolib.module.nms.MinecraftVersion
import taboolib.module.lang.asLangText
import taboolib.module.lang.sendLang
import taboolib.module.ui.MenuHolder
import taboolib.module.ui.type.impl.ChestImpl
import taboolib.platform.util.bukkitPlugin
import taboolib.platform.util.deserializeToInventory
import taboolib.platform.util.onlinePlayers
import java.io.IOException
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

/**
 * @author ItsFlicker
 * @since 2022/6/18 16:17
 */
sealed interface BukkitProxyProcessor : PluginMessageListener {

    operator fun invoke(): BukkitProxyProcessor = this

    override fun onPluginMessageReceived(channel: String, player: Player, message: ByteArray) = Unit

    fun close() {
        Bukkit.getMessenger().unregisterIncomingPluginChannel(bukkitPlugin)
    }

    fun sendMessage(
        recipient: PluginMessageRecipient,
        executor: ExecutorService,
        data: Array<String>
    ): Future<*>

    fun sendPacket(
        recipient: PluginMessageRecipient,
        executor: ExecutorService,
        packet: ProxyPacket
    ): Future<*>

    fun execute(data: Array<String>) {
        ProxyCodec.fromArray(data)?.let(::execute)
    }

    fun execute(packet: ProxyPacket) {
        when (packet) {
            is ForwardPacket -> execute(packet.child)
            is SendLangPacket -> {
                try {
                    getProxyPlayer(packet.target)?.sendLang(packet.node, *packet.args.toTypedArray())
                } catch (_: IllegalStateException) {
                }
            }
            is SendPrivateRawPacket -> {
                val message = parseCrossServerComponent(packet.raw, packet.fallback, packet.sourceVersion) ?: return
                if (packet.from.isNotEmpty()) {
                    CommandReply.lastMessageFrom[packet.to] = packet.from
                }
                getProxyPlayer(packet.to)?.sendComponent(null, message)
                if (packet.msgComponent.isEmpty()) return
                val msgComponent = parseCrossServerComponent(packet.msgComponent, null, packet.sourceVersion) ?: return
                PrivateChannel.sendSpy(packet.from, packet.to, msgComponent)
            }
            is BroadcastRawPacket -> {
                val message = parseCrossServerComponent(packet.raw, packet.fallback, packet.sourceVersion) ?: return
                if (packet.ports.isEmpty() || BukkitProxyManager.port in packet.ports) {
                    val receivers = onlinePlayers.filter { player ->
                        canReceiveBroadcast(packet, BukkitProxyManager.port.toString()) { node -> player.hasPermission(node) }
                    }
                    receivers.forEach { player ->
                        // 单个玩家发包失败（客户端协议异常 / 组件异常）不应该连累同服的其他人 (#411)
                        kotlin.runCatching { player.sendComponent(packet.uuid.toUUID(), message) }
                            .onFailure { debug("Failed to deliver proxy message to ${player.name}: ${it.message}") }
                    }
                    if (packet.mentioned.isNotEmpty() && packet.senderName.isNotEmpty()) {
                        receivers.filter { it.name in packet.mentioned }.forEach {
                            getProxyPlayer(it.name)?.sendLang("Function-Mention-Notify", packet.senderName)
                        }
                    }
                    if (this is RedisSide) {
                        console().sendComponent(packet.uuid.toUUID(), message)
                    }
                }
            }
            is UpdateAllNamesPacket -> {
                BukkitProxyManager.allPlayerNames = packet.resolvedEntries.mapNotNull { entry ->
                    val uuid = kotlin.runCatching { entry.uuid.toUUID() }.getOrNull() ?: return@mapNotNull null
                    Triple(entry.name, entry.visibleDisplay, uuid)
                }
                // 有私聊在等这份名单（缓存过期时的补救）时把结果送回去
                BukkitProxyManager.flushPendingNames()
            }
            is GlobalMutePacket -> {
                when (packet.state) {
                    "on" -> TrChatBukkit.isGlobalMuting = true
                    "off" -> TrChatBukkit.isGlobalMuting = false
                }
            }
            is ShowPacket -> when (packet.type) {
                "ItemShow" -> {
                    if (ItemShow.cacheInventory.getIfPresent(packet.sha1) == null) {
                        val inventory = try {
                            packet.base64.decodeBase64().deserializeToInventory(
                                createNoClickChest(3, console().asLangText("Function-Item-Show-Title", packet.name))
                            )
                        } catch (_: Throwable) {
                            return
                        }
                        ItemShow.cacheInventory.put(packet.sha1, inventory)
                    }
                }
                "InventoryShow" -> {
                    if (InventoryShow.cache.getIfPresent(packet.sha1) == null) {
                        val inventory = try {
                            packet.base64.decodeBase64().deserializeToInventory(
                                createNoClickChest(6, console().asLangText("Function-Inventory-Show-Title", packet.name))
                            )
                        } catch (_: Throwable) {
                            return
                        }
                        InventoryShow.cache.put(packet.sha1, inventory)
                    }
                }
                "EnderChestShow" -> {
                    if (EnderChestShow.cache.getIfPresent(packet.sha1) == null) {
                        val inventory = try {
                            packet.base64.decodeBase64().deserializeToInventory(
                                createNoClickChest(3, console().asLangText("Function-EnderChest-Show-Title", packet.name))
                            )
                        } catch (_: Throwable) {
                            return
                        }
                        EnderChestShow.cache.put(packet.sha1, inventory)
                    }
                }
            }
            is UpdateNamesPacket -> Unit
            is RequestNamesPacket -> Unit
        }
    }

    object BungeeSide : BukkitProxyProcessor {

        private const val TRCHAT_CHANNEL = "trchat:main"

        override operator fun invoke(): BukkitProxyProcessor {
            TRCHAT_CHANNEL.registerOutgoing()
            TRCHAT_CHANNEL.registerIncoming(this)
            return super.invoke()
        }

        override fun sendMessage(
            recipient: PluginMessageRecipient,
            executor: ExecutorService,
            data: Array<String>
        ): Future<*> {
            return executor.submit {
                try {
                    for (bytes in buildMessage(*data)) {
                        recipient.sendPluginMessage(bukkitPlugin, TRCHAT_CHANNEL, bytes)
                    }
                } catch (e: IOException) {
                    e.print("Failed to send proxy trchat message!")
                }
            }
        }

        override fun sendPacket(
            recipient: PluginMessageRecipient,
            executor: ExecutorService,
            packet: ProxyPacket
        ): Future<*> {
            return executor.submit {
                try {
                    for (bytes in buildPacket(packet)) {
                        recipient.sendPluginMessage(bukkitPlugin, TRCHAT_CHANNEL, bytes)
                    }
                } catch (e: IOException) {
                    e.print("Failed to send proxy trchat message!")
                }
            }
        }

        override fun onPluginMessageReceived(channel: String, player: Player, message: ByteArray) {
            if (channel == TRCHAT_CHANNEL) {
                // 群组端回调由 Paper 直接调度，线程上没有 TabooLib 上下文（6.5 不再静默回退）
                ScopedContext.runWith(TabooLib.callerContext()) {
                    try {
                        val data = MessageReader.read(message)
                        if (data.isCompleted) {
                            data.buildPacket()?.let {
                                // 收不到跨服消息时, 打开 debug 就能确认包到底有没有到这一端 (#501)
                                debug("Received proxy packet: ${it.type}")
                                execute(it)
                            }
                        }
                    } catch (e: Throwable) {
                        // 分片被截断、频道被别的插件复用等异常不应该冒泡到 Netty 线程，
                        // 否则一条坏包就可能把整条连接上的后续消息一起带走 (#411)
                        debug("Failed to read proxy trchat message: ${e.message}")
                    }
                }
            }
        }
    }

    object VelocitySide : BukkitProxyProcessor {

        private const val TRCHAT_INCOMING = "trchat:server"
        private const val TRCHAT_OUTGOING = "trchat:proxy"

        override operator fun invoke(): BukkitProxyProcessor {
            TRCHAT_OUTGOING.registerOutgoing()
            TRCHAT_INCOMING.registerIncoming(this)
            return super.invoke()
        }

        override fun sendMessage(
            recipient: PluginMessageRecipient,
            executor: ExecutorService,
            data: Array<String>
        ): Future<*> {
            return executor.submit {
                try {
                    for (bytes in buildMessage(*data)) {
                        recipient.sendPluginMessage(bukkitPlugin, TRCHAT_OUTGOING, bytes)
                    }
                } catch (e: IOException) {
                    e.print("Failed to send proxy trchat message!")
                }
            }
        }

        override fun sendPacket(
            recipient: PluginMessageRecipient,
            executor: ExecutorService,
            packet: ProxyPacket
        ): Future<*> {
            return executor.submit {
                try {
                    for (bytes in buildPacket(packet)) {
                        recipient.sendPluginMessage(bukkitPlugin, TRCHAT_OUTGOING, bytes)
                    }
                } catch (e: IOException) {
                    e.print("Failed to send proxy trchat message!")
                }
            }
        }

        override fun onPluginMessageReceived(channel: String, player: Player, message: ByteArray) {
            if (channel == TRCHAT_INCOMING) {
                // 群组端回调由 Paper 直接调度，线程上没有 TabooLib 上下文（6.5 不再静默回退）
                ScopedContext.runWith(TabooLib.callerContext()) {
                    try {
                        val data = MessageReader.read(message)
                        if (data.isCompleted) {
                            data.buildPacket()?.let {
                                // 收不到跨服消息时, 打开 debug 就能确认包到底有没有到这一端 (#501)
                                debug("Received proxy packet: ${it.type}")
                                execute(it)
                            }
                        }
                    } catch (e: Throwable) {
                        // 分片被截断、频道被别的插件复用等异常不应该冒泡到 Netty 线程，
                        // 否则一条坏包就可能把整条连接上的后续消息一起带走 (#411)
                        debug("Failed to read proxy trchat message: ${e.message}")
                    }
                }
            }
        }
    }

    object RedisSide : BukkitProxyProcessor {

        val allNames = ConcurrentHashMap<String, List<Triple<String, String?, UUID>>>()

        override fun execute(packet: ProxyPacket) {
            when (packet) {
                is UpdateNamesPacket -> {
                    val server = packet.port
                    allNames[server] = packet.resolvedEntries.mapNotNull { entry ->
                        val uuid = kotlin.runCatching { entry.uuid.toUUID() }.getOrNull() ?: return@mapNotNull null
                        Triple(entry.name, entry.visibleDisplay, uuid)
                    }
                    BukkitProxyManager.allPlayerNames = allNames.values.flatten()
                    BukkitProxyManager.flushPendingNames()
                }
                // 别的子服查不到玩家时会要求重新同步，这边把自己的名单再发一遍
                is RequestNamesPacket -> BukkitProxyManager.updateNames()
                else -> super.execute(packet)
            }
        }

        override fun sendMessage(
            recipient: PluginMessageRecipient,
            executor: ExecutorService,
            data: Array<String>
        ): Future<*> {
            return executor.submit {
                RedisManager.sendMessage(TrRedisMessage(data))
            }
        }

        override fun sendPacket(
            recipient: PluginMessageRecipient,
            executor: ExecutorService,
            packet: ProxyPacket
        ): Future<*> {
            return executor.submit {
                RedisManager.sendMessage(TrRedisMessage(arrayOf(ProxyCodec.encode(packet))))
            }
        }
    }

    companion object {

        protected fun String.registerOutgoing() {
            if (!Bukkit.getMessenger().isOutgoingChannelRegistered(bukkitPlugin, this)) {
                Bukkit.getMessenger().registerOutgoingPluginChannel(bukkitPlugin, this)
            }
        }

        protected fun String.registerIncoming(listener: PluginMessageListener) {
            if (!Bukkit.getMessenger().isIncomingChannelRegistered(bukkitPlugin, this)) {
                Bukkit.getMessenger().registerIncomingPluginChannel(bukkitPlugin, this, listener)
            }
        }

        fun createNoClickChest(rows: Int, title: String): Inventory {
            return MenuHolder(object : ChestImpl(title) {
                init {
                    rows(rows)
                    onClick(lock = true)
                }
            }).inventory
        }

    }
}

/**
 * 跨服消息的组件悬停格式取决于发送端版本：
 * - 1.8 ~ 1.15 只认旧版字符串 `show_item`（还要求数字 id）
 * - 1.16 ~ 1.20.4 是 `{id, count, tag}` 对象
 * - 1.20.5+ 换成 `{id, count, components}`
 *
 * 两端不在同一族时，旧的一端解析不出悬停，1.8 客户端甚至会直接断线 (#282)。
 * 这类消息在子服之间是原样转发的，群组端的 ViaVersion 看不到版本差，只能在这一端剥掉物品悬停，
 * 文本与其它悬停保持不变。
 */
private fun parseCrossServerComponent(raw: String, fallback: String?, sourceVersion: Int): ComponentText? {
    var json = sanitizeComponentJson(raw)
    if (needsItemHoverStrip(sourceVersion, MinecraftVersion.versionId)) {
        json = stripItemHoverJson(json)
    }
    return kotlin.runCatching { Components.parseRaw(json) }
        .getOrElse { fallback?.let { Components.text(it) } }
}
