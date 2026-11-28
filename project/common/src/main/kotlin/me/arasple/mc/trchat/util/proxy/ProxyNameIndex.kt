package me.arasple.mc.trchat.util.proxy

/**
 * 代理端保存的跨服玩家名单。
 *
 * 名单按「代理自己认得的子服标识」分组，而不是子服自报的端口：面板服/容器里
 * `server.properties` 的 `server-port` 常常和代理连接的实际端口不一致，一旦两个子服
 * 报出同一个端口，后上报的会覆盖前一个，另一个服的玩家就会从名单里整段消失，
 * 直到下一次刷新——这正是 #419 「私聊有时找不到玩家」的来源。
 */
class ProxyNameIndex {

    private val byServer = LinkedHashMap<String, List<NameEntry>>()

    /** 玩家当前所属子服，用于刷新时兜住「正在切服、代理暂时不知道他在哪」的瞬间 */
    private val serverOf = HashMap<String, String>()

    /** 上一次见到时的条目，用来保住显示名（代理自己只有玩家名） */
    private val known = HashMap<String, NameEntry>()

    /** 子服上报自己完整名单 */
    @Synchronized
    fun update(server: String, entries: List<NameEntry>): Boolean {
        val normalized = entries
            .filter { it.name.isNotEmpty() && it.uuid.isNotEmpty() }
            .distinctBy { it.uuid }
        if (byServer[server] == normalized) {
            return false
        }
        byServer[server] = normalized
        normalized.forEach {
            known[it.uuid] = it
            serverOf[it.uuid] = server
        }
        return true
    }

    /**
     * 用代理侧的在线列表重建名单。
     *
     * [players] 里 [OnlineName.server] 为 null 表示玩家正在切换子服，此时沿用上一次的归属，
     * 避免名单出现「所有人都不在」的空窗。
     */
    @Synchronized
    fun refresh(players: List<OnlineName>): Boolean {
        val grouped = LinkedHashMap<String, MutableList<NameEntry>>()
        for (player in players) {
            val server = player.server ?: serverOf[player.uuid] ?: continue
            val display = known[player.uuid]?.display.orEmpty()
            grouped.getOrPut(server) { mutableListOf() }.add(NameEntry(player.name, display, player.uuid))
        }
        val rebuilt = grouped.mapValues { it.value.toList() }
        val changed = rebuilt != byServer

        byServer.clear()
        byServer.putAll(rebuilt)
        serverOf.clear()
        known.clear()
        rebuilt.forEach { (server, entries) ->
            entries.forEach {
                serverOf[it.uuid] = server
                known[it.uuid] = it
            }
        }
        return changed
    }

    /** 所有子服的玩家，按 UUID 去重 */
    @Synchronized
    fun flatten(): List<NameEntry> = byServer.values.flatten().distinctBy { it.uuid }

    /** 某个子服最后一次上报的名单，仅用于排查 */
    @Synchronized
    fun serverNames(server: String): List<NameEntry> = byServer[server].orEmpty()

    @Synchronized
    fun clear() {
        byServer.clear()
        serverOf.clear()
        known.clear()
    }

    @Synchronized
    fun size(): Int = byServer.values.sumOf { it.size }

    data class OnlineName(val name: String, val uuid: String, val server: String?)
}
