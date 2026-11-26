package me.arasple.mc.trchat.util.proxy.common

import com.google.common.cache.CacheBuilder
import com.google.gson.JsonParser
import me.arasple.mc.trchat.util.toUUID
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * 通讯信息数据包读取工具
 *
 * @author 坏黑
 * @since 2020-10-15
 */
object MessageReader {

    private val queueMessages = CacheBuilder.newBuilder()
        .expireAfterWrite(10, TimeUnit.SECONDS)
        .maximumSize(10000)
        .build<String, Message>()

    private val completedMessages = CacheBuilder.newBuilder()
        .expireAfterWrite(10, TimeUnit.SECONDS)
        .maximumSize(10000)
        .build<String, Boolean>()

    /**
     * 将通讯数据读取为数据包
     *
     * @param packet 通讯数据（未经过处理的原始内容）
     */
    @JvmStatic
    fun read(packet: ByteArray): Message {
        return read(String(packet, StandardCharsets.UTF_8))
    }

    /**
     * 通过通讯数据读取为数据包
     *
     * @param packet 通讯数据（未经过处理的原始内容）
     */
    @JvmStatic
    fun read(packet: String): Message {
        val json = JsonParser().parse(packet).asJsonObject
        val uid = json.get("uid").asString
        if (completedMessages.getIfPresent(uid) != null) {
            return Message()
        }
        val expectedUid = runCatching { uid.toUUID() }.getOrNull() ?: return Message()
        val message = queueMessages.getIfPresent(uid) ?: Message().also {
            queueMessages.put(uid, it)
        }
        message.messages.add(
            MessagePacket(
                expectedUid,
                json.get("data").asString,
                json.get("index").asInt,
                json.get("total").asInt
            )
        )
        if (message.isCompleted(expectedUid)) {
            queueMessages.invalidate(uid)
            completedMessages.put(uid, true)
        }
        return message
    }
}
