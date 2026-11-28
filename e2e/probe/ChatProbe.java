package trchat.probe;

import calcite.probe.api.Calcite;
import calcite.probe.api.CalciteExtension;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 客户端聊天组件探针：读取客户端实际收到的聊天组件树（扁平文本与颜色），供端到端测试断言样式。
 *
 * 不依赖具体方法名：通过 Ref.named 识别类型名含 ChatComponent 的字段、返回 List 的消息方法、
 * 返回 Component 的取值方法，以适配不同游戏版本。以 Java 8 为目标编译，不要打包 calcite-probe.jar。
 */
public final class ChatProbe implements CalciteExtension {

    @Override
    public String id() {
        return "trchatprobe";
    }

    @Override
    public void init(final Calcite c) {
        c.command("components", "读取客户端聊天组件（扁平文本与颜色）", null, args -> c.onGameThread(() -> {
            Map<String, Object> result = new LinkedHashMap<>();
            List<Map<String, Object>> debug = new ArrayList<>();
            result.put("debug", debug);

            Object minecraft = c.minecraft();
            Object gui = c.ref().get(minecraft, "gui");
            if (gui == null) {
                result.put("error", "no gui");
                return result;
            }
            Object chat = findChat(c, gui, debug);
            if (chat == null) {
                result.put("error", "no chat component");
                return result;
            }
            result.put("chatClass", safeNamed(c, chat.getClass()));
            List<?> messages = findMessages(c, chat, debug);
            if (messages == null) {
                result.put("error", "no message list");
                return result;
            }
            result.put("messageCount", messages.size());

            List<List<Map<String, Object>>> flat = new ArrayList<>();
            int from = Math.max(0, messages.size() - 10);
            for (int i = from; i < messages.size(); i++) {
                Object component = findComponent(c, messages.get(i), debug);
                if (component == null) {
                    continue;
                }
                List<Map<String, Object>> nodes = new ArrayList<>();
                flatten(c, component, null, nodes, debug);
                flat.add(nodes);
            }
            result.put("messages", flat);
            return result;
        }, 10000));
    }

    private static Object findChat(Calcite c, Object gui, List<Map<String, Object>> debug) {
        // 26.2 起聊天组件挂在 Gui.hud (net.minecraft.client.gui.Hud) 下。
        Object hud = tryGet(c, gui, "hud");
        if (hud != null) {
            addDebug(debug, "hudClass", safeNamed(c, hud.getClass()));
            Object chat = findChatIn(c, hud, debug, "hudField");
            if (chat != null) {
                return chat;
            }
        }
        Object chat = findChatIn(c, gui, debug, "guiField");
        if (chat != null) {
            return chat;
        }
        for (String name : new String[]{"getChat", "getChatComponent", "getChatPanel", "getChatHud"}) {
            try {
                Object value = c.ref().call(gui, name);
                addDebug(debug, "chatMethod", name);
                return value;
            } catch (Exception e) {
                addDebug(debug, "chatMethodMissing", name);
            }
        }
        return null;
    }

    private static Object findChatIn(Calcite c, Object target, List<Map<String, Object>> debug, String key) {
        for (Field field : target.getClass().getDeclaredFields()) {
            String named = safeNamed(c, field.getType());
            if (named == null) {
                continue;
            }
            if (!named.endsWith("ChatComponent") && !named.endsWith("ChatHud") && !named.endsWith("ChatHUD")) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object value = field.get(target);
                addDebug(debug, key, field.getName() + " -> " + named);
                return value;
            } catch (Exception e) {
                addDebug(debug, "chatFieldError", field.getName() + ": " + e);
            }
        }
        return null;
    }

    private static Object tryGet(Calcite c, Object target, String name) {
        try {
            return c.ref().get(target, name);
        } catch (Exception e) {
            return null;
        }
    }

    private static List<?> findMessages(Calcite c, Object chat, List<Map<String, Object>> debug) {
        // ChatComponent 可能有多个返回 List 的方法（例如 getRecentChat 为空），取条数最多的。
        List<?> best = null;
        for (Method method : chat.getClass().getMethods()) {
            if (method.getParameterCount() != 0 || !List.class.isAssignableFrom(method.getReturnType())) {
                continue;
            }
            try {
                method.setAccessible(true);
                Object value = method.invoke(chat);
                if (value instanceof List) {
                    List<?> list = (List<?>) value;
                    addDebug(debug, "messageMethod", method.getName() + " size=" + list.size());
                    if (best == null || list.size() > best.size()) {
                        best = list;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        // 消息也可能存在集合字段里，直接读字段。
        for (Field field : chat.getClass().getDeclaredFields()) {
            if (!Collection.class.isAssignableFrom(field.getType())) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object value = field.get(chat);
                if (value instanceof Collection) {
                    Collection<?> collection = (Collection<?>) value;
                    addDebug(debug, "chatCollection", field.getName() + " size=" + collection.size());
                    if (best == null || collection.size() > best.size()) {
                        best = new ArrayList<>(collection);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return best;
    }

    private static Object findComponent(Calcite c, Object message, List<Map<String, Object>> debug) {
        for (Method method : message.getClass().getMethods()) {
            if (method.getParameterCount() != 0) {
                continue;
            }
            String named = safeNamed(c, method.getReturnType());
            if (named != null && named.endsWith("Component")) {
                try {
                    method.setAccessible(true);
                    return method.invoke(message);
                } catch (Exception ignored) {
                }
            }
        }
        addDebug(debug, "componentMissing", message.getClass().getName());
        return null;
    }

    private static void flatten(Calcite c, Object component, String inherited,
                                List<Map<String, Object>> out, List<Map<String, Object>> debug) {
        try {
            String color = inherited;
            Object style = c.ref().call(component, "getStyle");
            if (style != null) {
                Object textColor = c.ref().call(style, "getColor");
                if (textColor != null) {
                    Object value = c.ref().call(textColor, "getValue");
                    if (value instanceof Number) {
                        color = String.format("#%06x", ((Number) value).intValue() & 0xFFFFFF);
                    }
                }
            }
            List<?> siblings = null;
            try {
                siblings = (List<?>) c.ref().call(component, "getSiblings");
            } catch (Exception e) {
                addDebug(debug, "siblingsError", String.valueOf(e));
            }
            String own = null;
            if (siblings == null || siblings.isEmpty()) {
                own = (String) c.ref().call(component, "getString");
            } else {
                try {
                    own = readText(c, c.ref().call(component, "getContents"));
                } catch (Exception ignored) {
                }
            }
            if (own != null && !own.isEmpty()) {
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("text", own);
                node.put("color", color);
                out.add(node);
            }
            if (siblings != null) {
                for (Object sibling : siblings) {
                    flatten(c, sibling, color, out, debug);
                }
            }
        } catch (Exception e) {
            addDebug(debug, "flattenError", String.valueOf(e));
        }
    }

    private static String readText(Calcite c, Object contents) {
        if (contents == null) {
            return null;
        }
        for (String name : new String[]{"text", "getText", "string", "getString"}) {
            try {
                Object value = c.ref().call(contents, name);
                if (value instanceof String) {
                    return (String) value;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String safeNamed(Calcite c, Class<?> type) {
        try {
            return c.ref().named(type);
        } catch (Exception e) {
            return null;
        }
    }

    private static void addDebug(List<Map<String, Object>> debug, String key, String value) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("key", key);
        entry.put("value", value);
        debug.add(entry);
    }
}
