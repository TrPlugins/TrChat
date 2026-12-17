package me.arasple.mc.trchat.module.internal.proxy.redis

import me.arasple.mc.trchat.api.impl.BukkitProxyManager
import me.arasple.mc.trchat.module.conf.file.Settings
import me.arasple.mc.trchat.util.proxy.ProxyCodec
import taboolib.common.LifeCycle
import taboolib.common.TabooLib
import taboolib.common.runtime.ScopedContext
import taboolib.common.platform.Awake
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.expansion.AlkaidRedis
import taboolib.expansion.SingleRedisConnection
import taboolib.expansion.SingleRedisConnector
import taboolib.expansion.fromConfig
import taboolib.module.configuration.ConfigNode

@PlatformSide(Platform.BUKKIT)
object RedisManager {

    private var connector: SingleRedisConnector? = null
    var connection: SingleRedisConnection? = null
    var channel = "trchat-message"

    @ConfigNode("Redis.enabled", "settings.yml")
    var enabled = false
        private set

    operator fun invoke(default: Boolean = true): SingleRedisConnection? {
        if (!enabled) {
            return null
        }
        if (connector == null) {
            connector = AlkaidRedis.create().apply {
                fromConfig(Settings.conf.getConfigurationSection("Redis")!!)
            }
        }
        connection?.close()
        connection = connector!!.connect().connection()
        if (default) {
            init(connection!!)
        }
        return connection
    }

    fun init(connection: SingleRedisConnection) {
        connection.subscribe(channel) {
            // Redis 订阅回调运行在独立线程，需要手动传播插件上下文（6.5 不再静默回退）
            ScopedContext.runWith(TabooLib.callerContext()) {
                val message = get<TrRedisMessage>(ignoreConstructor = true)
                ProxyCodec.fromArray(message.data)?.let { packet ->
                    BukkitProxyManager.processor?.execute(packet)
                }
            }
        }
    }

    fun sendMessage(message: TrRedisMessage) {
        if (enabled) {
            (connection ?: RedisManager())!!.publish(channel, message)
        }
    }

    @Awake(LifeCycle.DISABLE)
    fun close() {
        connection?.close()
    }

}