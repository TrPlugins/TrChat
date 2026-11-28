package me.arasple.mc.trchat.api

import me.arasple.mc.trchat.util.proxy.ProxyNameIndex
import me.arasple.mc.trchat.util.proxy.ProxyPacket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

interface ProxyMessageManager {

    val executor: ExecutorService

    /** 跨服玩家名单，按子服标识分组 */
    val nameIndex: ProxyNameIndex

    @Deprecated("Use sendPacket instead", ReplaceWith("sendPacket(recipient, ProxyCodec.fromLegacyArray(args))"))
    fun sendMessage(recipient: Any, vararg args: String): Future<*>

    fun sendPacket(recipient: Any, packet: ProxyPacket): Future<*>

    fun updateAllNames()

}