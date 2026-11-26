package me.arasple.mc.trchat.util.proxy.common;

import com.google.common.collect.Lists;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 通讯信息数据包创建工具
 *
 * @author 坏黑
 * @since 2020-10-15
 */
public class MessageBuilder {

    /**
     * 单个数据包允许的最大字节
     */
    public static final int MESSAGE_LENGTH = 30000;

    /**
     * 将源数据分割为数个大小合理且协议相同的数据包
     * 第一个参数将作为数据包的 UID 识别
     *
     * @param message 源数据
     */
    public static List<byte[]> create(String[] message) {
        if (message == null || message.length == 0) {
            throw new IllegalArgumentException("Message must not be empty");
        }
        List<byte[]> messages = Lists.newArrayList();
        JsonArray array = new JsonArray();
        for (int i = 1; i < message.length; i++) {
            array.add(new JsonPrimitive(message[i]));
        }
        String source = ByteUtils.serialize(array.toString());
        int times = Math.max(1, (source.length() + MESSAGE_LENGTH - 1) / MESSAGE_LENGTH);
        for (int i = 0; i < times; i++) {
            JsonObject json = new JsonObject();
            json.addProperty("uid", message[0]);
            json.addProperty("index", i + 1);
            json.addProperty("total", times);
            int from = i * MESSAGE_LENGTH;
            int to = Math.min(from + MESSAGE_LENGTH, source.length());
            json.addProperty("data", source.substring(from, to));
            messages.add(json.toString().getBytes(StandardCharsets.UTF_8));
        }
        return messages;
    }
}
