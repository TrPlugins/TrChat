package me.arasple.mc.trchat.api

import me.arasple.mc.trchat.util.proxy.ProxyPacket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

interface ClientMessageManager {

    var port: Int

    val executor: ExecutorService

    val mode: ProxyMode

    fun close() = Unit

    fun getPlayerNames(includeVanish: Boolean = false): Map<String, String?>

    fun getExactName(name: String): String?

    fun isPlayerOnline(name: String): Boolean

    @Deprecated("Use sendPacket instead", ReplaceWith("sendPacket(recipient, ProxyCodec.fromLegacyArray(data))"))
    fun sendMessage(recipient: Any?, data: Array<String>): Future<*>

    fun sendPacket(recipient: Any?, packet: ProxyPacket): Future<*>

}