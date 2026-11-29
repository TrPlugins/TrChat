package me.arasple.mc.trchat.util.proxy.common;

import com.google.common.collect.Lists;
import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import me.arasple.mc.trchat.util.proxy.ProxyCodec;
import me.arasple.mc.trchat.util.proxy.ProxyPacket;
import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 通讯信息容器
 *
 * @author 坏黑
 * @since 2019-02-13 11:07
 */
public class Message {

    private final List<MessagePacket> messages = Lists.newCopyOnWriteArrayList();

    /**
     * 记录一个分片。
     * <p>
     * 同一分片可能被投递两次（监听器重复注册、代理重发、网络重传），此时必须只保留一份：
     * 一旦出现重复下标，{@link #isCompleted(UUID)} 会永远判定不完整，整条消息就静默消失了 (#411)。
     *
     * @return 是否为新的分片
     */
    public synchronized boolean add(MessagePacket packet) {
        for (MessagePacket existing : messages) {
            if (existing.getIndex() == packet.getIndex()) {
                return false;
            }
        }
        messages.add(packet);
        return true;
    }

    /**
     * 已收到的分片数量
     */
    public int size() {
        return messages.size();
    }

    /**
     * 消息应包含的分片总数，尚未收到任何分片时为 -1
     */
    public int getExpectedTotal() {
        for (MessagePacket packet : messages) {
            return packet.getTotal();
        }
        return -1;
    }

    /**
     * 构建为可读取的通讯内容
     */
    @NotNull
    public String[] build() {
        StringBuilder builder = new StringBuilder();
        messages.sort(Comparator.comparingInt(MessagePacket::getIndex));
        messages.forEach(message -> builder.append(message.getData()));
        JsonArray json = new JsonParser().parse(ByteUtils.deSerialize(builder.toString())).getAsJsonArray();
        String[] args = new String[json.size()];
        for (int i = 0; i < json.size(); i++) {
            args[i] = json.get(i).getAsString();
        }
        if (args.length == 1) {
            ProxyPacket packet = ProxyCodec.decode(args[0]);
            if (packet != null) {
                return ProxyCodec.toLegacyArray(packet);
            }
        }
        return args;
    }

    /**
     * 将重组后的字段解析为类型化消息，兼容旧格式。
     */
    public ProxyPacket buildPacket() {
        return ProxyCodec.fromArray(build());
    }

    /**
     * 所有数据包是否接收完成
     */
    public boolean isCompleted() {
        return isCompleted(null);
    }

    /**
     * 校验所有分片属于同一消息、total 一致、index 覆盖 1..total 且无重复。
     */
    public boolean isCompleted(UUID expectedUid) {
        if (messages.isEmpty()) {
            return false;
        }
        int total = -1;
        Set<Integer> indices = new HashSet<>();
        for (MessagePacket packet : messages) {
            if (expectedUid != null && !expectedUid.equals(packet.getUID())) {
                return false;
            }
            if (total == -1) {
                total = packet.getTotal();
            } else if (total != packet.getTotal()) {
                return false;
            }
            if (packet.getIndex() < 1 || packet.getIndex() > total || !indices.add(packet.getIndex())) {
                return false;
            }
        }
        return indices.size() == total;
    }

    @NotNull
    public List<MessagePacket> getMessages() {
        return messages;
    }
}
