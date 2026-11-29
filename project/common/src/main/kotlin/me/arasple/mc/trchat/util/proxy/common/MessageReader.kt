package me.arasple.mc.trchat.util.proxy.common

import com.google.common.cache.CacheBuilder
import com.google.common.cache.RemovalListener
import com.google.gson.JsonParser
import me.arasple.mc.trchat.util.toUUID
import taboolib.common.platform.function.debug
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
        .removalListener(RemovalListener<String, Message> { notification ->
            val message = notification.value ?: return@RemovalListener
            // 只关心真正被淘汰（超时 / 超出容量）且始终没凑齐的消息，正常完成后 invalidate 不会走到这里
            if (notification.wasEvicted() && !message.isCompleted()) {
                debug(
                    "TrChat proxy message ${notification.key} dropped: " +
                            "${message.size()}/${message.expectedTotal} fragment(s) received"
                )
            }
        })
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
        // get(uid, loader) 是原子操作：并发首包不会各建一个容器，导致分片分散在两边永远凑不齐
        val message = queueMessages.get(uid) { Message() }
        val added = message.add(
            MessagePacket(
                expectedUid,
                json.get("data").asString,
                json.get("index").asInt,
                json.get("total").asInt
            )
        )
        if (added && message.isCompleted(expectedUid)) {
            queueMessages.invalidate(uid)
            completedMessages.put(uid, true)
        }
        return message
    }
}
