package me.arasple.mc.trchat.api.impl

import com.google.common.util.concurrent.ThreadFactoryBuilder
import me.arasple.mc.trchat.api.ClientMessageManager
import me.arasple.mc.trchat.api.ProxyMode
import me.arasple.mc.trchat.module.conf.file.Settings
import me.arasple.mc.trchat.module.internal.hook.isVanished
import me.arasple.mc.trchat.module.internal.proxy.BukkitProxyProcessor
import me.arasple.mc.trchat.module.internal.proxy.redis.RedisManager
import me.arasple.mc.trchat.util.parseString
import me.arasple.mc.trchat.util.proxy.BroadcastRawPacket
import me.arasple.mc.trchat.util.proxy.DEFAULT_SERVER_PERMISSION_PREFIX
import me.arasple.mc.trchat.util.proxy.ForwardPacket
import me.arasple.mc.trchat.util.proxy.NameEntry
import me.arasple.mc.trchat.util.proxy.ProxyPacket
import me.arasple.mc.trchat.util.proxy.RequestNamesPacket
import me.arasple.mc.trchat.util.proxy.SendLangPacket
import me.arasple.mc.trchat.util.proxy.SendPrivateRawPacket
import me.arasple.mc.trchat.util.proxy.namesPacket
import net.md_5.bungee.api.ChatColor
import org.bukkit.Bukkit
import org.bukkit.plugin.messaging.PluginMessageRecipient
import org.spigotmc.SpigotConfig
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformFactory
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.function.console
import taboolib.common.platform.function.getProxyPlayer
import taboolib.common.platform.function.submit
import taboolib.common.platform.function.submitAsync
import taboolib.common.util.unsafeLazy
import taboolib.common5.cint
import taboolib.module.chat.ComponentText
import taboolib.module.lang.sendLang
import taboolib.module.nms.MinecraftVersion
import taboolib.platform.util.onlinePlayers
import java.io.FileInputStream
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * @author ItsFlicker
 * @since 2022/6/18 15:43
 */
@Suppress("Deprecation")
@PlatformSide(Platform.BUKKIT)
object BukkitProxyManager : ClientMessageManager {

    override var port = 25565

    // 这里不需要用 Set, 后面会转换为 Map
    var allPlayerNames = listOf<Triple<String, String?, UUID>>()
        get() = when (mode) {
            ProxyMode.NONE -> {
                onlinePlayers.map { Triple(it.name, ChatColor.stripColor(it.displayName), it.uniqueId) }
            }
            else -> {
                field + onlinePlayers.map { Triple(it.name, ChatColor.stripColor(it.displayName), it.uniqueId) }
            }
        }

    private var lastNameRequest = 0L

    private val pendingNames = mutableListOf<PendingName>()

    /** 挂起查询最长等待时间（ticks）：一秒还没回包就按查不到处理 */
    private const val PENDING_TIMEOUT_TICKS = 20L

    /** 同时挂起的查询上限，避免有人刷命令把任务和请求堆起来 */
    private const val MAX_PENDING_LOOKUPS = 16

    private class PendingName(val name: String, val callbacks: MutableList<(String?) -> Unit>)

    init {
        PlatformFactory.registerAPI<ClientMessageManager>(this)
        FileInputStream("server.properties").use {
            val props = Properties()
            props.load(it)
            port = props.getProperty("server-port")?.cint ?: 25565
        }
    }

    override val executor: ExecutorService by unsafeLazy {
        val factory = ThreadFactoryBuilder().setNameFormat("TrChat PluginMessage Processing Thread #%d").build()
        Executors.newFixedThreadPool(8, factory)
    }

    override val mode: ProxyMode by unsafeLazy {
        val force = Settings.conf.getString("Options.Proxy")?.uppercase() ?: "AUTO"
        if (force != "AUTO") {
            try {
                return@unsafeLazy ProxyMode.valueOf(force)
            } catch (_: IllegalArgumentException) {
            }
        }
        if (RedisManager.enabled) {
            console().sendLang("Plugin-Proxy-Supported", "Redis")
            ProxyMode.REDIS
        } else if (SpigotConfig.bungee) {
            console().sendLang("Plugin-Proxy-Supported", "Bungee")
            ProxyMode.BUNGEE
        } else if (kotlin.runCatching {
                Bukkit.spigot().paperConfig.getBoolean("proxies.velocity.enabled", false) ||
                        Bukkit.spigot().paperConfig.getBoolean("settings.velocity-support.enabled", false)
            }.getOrDefault(false)) {
            console().sendLang("Plugin-Proxy-Supported", "Velocity")
            ProxyMode.VELOCITY
        } else {
            console().sendLang("Plugin-Proxy-None")
            // AUTO 完全依赖服务端自身的配置判断（spigot.yml / paper-global.yml）。
            // 面板服、群组端插件、Folia 分支端都可能识别不出来，此时子服的跨服消息会整体失效，
            // 只说一句「当前无跨服支持」服主无从下手，这里给出可操作的提示 (#501)。
            if (force == "AUTO") {
                console().sendLang("Plugin-Proxy-None-Hint")
            }
            ProxyMode.NONE
        }
    }

    val processor by unsafeLazy {
        executor
        when (mode) {
            ProxyMode.BUNGEE -> {
                BukkitProxyProcessor.BungeeSide()
            }
            ProxyMode.VELOCITY -> {
                BukkitProxyProcessor.VelocitySide()
            }
            ProxyMode.REDIS -> {
                RedisManager()
                submitAsync(period = 200L) {
                    updateNames()
                }
                BukkitProxyProcessor.RedisSide()
            }
            else -> null
        }
    }

    override fun close() {
        processor?.close()
        executor.shutdownNow()
    }

    override fun getPlayerNames(includeVanish: Boolean): Map<String, String?> {
        return if (includeVanish) {
            allPlayerNames.associate { it.first to it.second }
        } else {
            allPlayerNames.filterNot { it.third.isVanished() }.associate { it.first to it.second }
        }
    }

    fun getPlayerNamesMerged(includeVanish: Boolean = false): Set<String> {
        return getPlayerNames(includeVanish).let { it.keys + it.values.filterNotNull() }
    }

    override fun getExactName(name: String): String? {
        val matched = lookupName(name)
        if (matched == null) {
            // 名单可能还没同步过来（刚开服 / 对端刚启动 / 上一包丢了），催代理补一次 (#419)
            requestNames()
        }
        return matched
    }

    /** 只查缓存，不做任何补同步 */
    fun lookupName(name: String): String? {
        var player = Bukkit.getPlayerExact(name)
        if (player == null) {
            player = Bukkit.getOnlinePlayers().firstOrNull { ChatColor.stripColor(it.displayName) == name }
        }
        if (player != null && player.isOnline) {
            return player.name
        }
        return getPlayerNames().entries.firstOrNull {
            it.key.equals(name, ignoreCase = true) || it.value?.equals(name, ignoreCase = true) == true
        }?.key
    }

    /**
     * 名单里没有这个玩家时，向群组端要一次名单，拿到结果后再回调（主线程）。
     *
     * [getExactName] 只会在缓存里查，缓存刚好没刷新时当前这次操作仍然会失败；私聊这类
     * 「玩家必须存在」的操作走这里，宁可等几十毫秒，也不要给出假的「玩家不存在」(#419)。
     * 超时后回调 null。
     *
     * 为了不被刷：同一个名字只排一次队（回调共享同一次查询），排队超过 [MAX_PENDING_LOOKUPS]
     * 后直接按「查不到」返回，既不排任务也不再向群组端发请求。
     */
    fun resolveNameLater(name: String, callback: (String?) -> Unit) {
        if (mode == ProxyMode.NONE || processor == null) {
            callback(null)
            return
        }
        var overflow = false
        val pending = synchronized(pendingNames) {
            val existing = pendingNames.firstOrNull { it.name.equals(name, ignoreCase = true) }
            when {
                existing != null -> {
                    existing.callbacks += callback
                    null
                }
                pendingNames.size >= MAX_PENDING_LOOKUPS -> {
                    overflow = true
                    null
                }
                else -> PendingName(name, mutableListOf(callback)).also { pendingNames += it }
            }
        }
        if (pending == null) {
            if (overflow) callback(null)
            return
        }
        requestNames(force = true)
        // 正常情况代理几十毫秒就回包；一秒还没回说明群组端不可用，别让玩家一直等
        submit(delay = PENDING_TIMEOUT_TICKS) {
            if (synchronized(pendingNames) { pendingNames.remove(pending) }) {
                pending.callbacks.toList().forEach { it(null) }
            }
        }
    }

    /** 收到新名单后，把挂起的查询重试一遍；回调统一切回主线程 */
    fun flushPendingNames() {
        val snapshot = synchronized(pendingNames) { pendingNames.toList() }
        if (snapshot.isEmpty()) return
        submit {
            snapshot.forEach { pending ->
                val resolved = lookupName(pending.name) ?: return@forEach
                if (synchronized(pendingNames) { pendingNames.remove(pending) }) {
                    pending.callbacks.toList().forEach { it(resolved) }
                }
            }
        }
    }

    override fun isPlayerOnline(name: String): Boolean {
        return getExactName(name) != null
    }

    override fun sendMessage(recipient: Any?, data: Array<String>): Future<*> {
        if (processor == null || recipient !is PluginMessageRecipient) return CompletableFuture.completedFuture(false)
        return processor!!.sendMessage(recipient, executor, data)
    }



    override fun sendPacket(recipient: Any?, packet: ProxyPacket): Future<*> {
        if (processor == null || recipient !is PluginMessageRecipient) {
            return CompletableFuture.completedFuture(false)
        }
        return processor!!.sendPacket(recipient, executor, packet)
    }

    fun sendProxyLang(recipient: Any?, target: String, node: String, vararg args: String) {
        if (processor == null || Bukkit.getPlayerExact(target) != null) {
            getProxyPlayer(target)?.sendLang(node, *args)
        } else {
            sendPacket(recipient, ForwardPacket(SendLangPacket(target, node, args.toList())))
        }
    }

    fun sendBroadcastRaw(
        recipient: Any?,
        uuid: UUID,
        component: ComponentText,
        listenPerm: String = "",
        doubleTransfer: Boolean = true,
        ports: List<Int> = emptyList(),
        fallback: String = component.toLegacyText(),
        senderName: String = "",
        mentioned: String = "",
        sourceName: String = "",
        sourcePort: String = port.toString(),
        enforceServerPermission: Boolean = false,
        permissionPrefix: String = DEFAULT_SERVER_PERMISSION_PREFIX
    ) {
        sendPacket(recipient, BroadcastRawPacket(
            uuid = uuid.parseString(),
            raw = component.toRawMessage(),
            listenPerm = listenPerm,
            doubleTransfer = doubleTransfer,
            ports = ports,
            fallback = fallback,
            senderName = senderName,
            mentioned = mentioned.split(",").filter { it.isNotEmpty() },
            sourceName = sourceName,
            sourcePort = sourcePort,
            enforceServerPermission = enforceServerPermission,
            permissionPrefix = permissionPrefix,
            sourceVersion = MinecraftVersion.versionId
        ))
    }

    fun sendPrivateRaw(recipient: Any?, to: String, from: String, component: ComponentText, msgComponent: ComponentText? = null, fallback: String = component.toLegacyText()) {
        sendPacket(recipient, ForwardPacket(SendPrivateRawPacket(
            to = to,
            from = from,
            raw = component.toRawMessage(),
            fallback = fallback,
            msgComponent = msgComponent?.toRawMessage() ?: "",
            sourceVersion = MinecraftVersion.versionId
        )))
    }

    fun updateNames() {
        val players = onlinePlayers
        val entries = players.map {
            NameEntry(
                name = it.name,
                display = ChatColor.stripColor(it.displayName)?.ifEmpty { NameEntry.NO_DISPLAY } ?: NameEntry.NO_DISPLAY,
                uuid = it.uniqueId.parseString()
            )
        }
        sendPacket(players.lastOrNull(), namesPacket(port.toString(), entries))
    }

    /**
     * 要求代理重新同步一次跨服玩家名单。
     *
     * 批量（如 tab 补全、@ 检测）触发的查询走默认的 2 秒限流；玩家主动执行命令时用
     * [force] 走 200 毫秒的短去抖，保证这一下能立刻拿到新名单 (#419)。
     */
    fun requestNames(force: Boolean = false) {
        if (mode == ProxyMode.NONE || processor == null) return
        val now = System.currentTimeMillis()
        if (now - lastNameRequest < if (force) 200L else 2_000L) return
        lastNameRequest = now
        sendPacket(onlinePlayers.firstOrNull(), RequestNamesPacket(port.toString()))
    }

}