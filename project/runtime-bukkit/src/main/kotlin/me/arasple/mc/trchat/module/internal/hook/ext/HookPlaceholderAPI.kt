package me.arasple.mc.trchat.module.internal.hook.ext

import me.arasple.mc.trchat.api.event.TrChatEvent
import me.arasple.mc.trchat.module.internal.command.main.CommandMute
import me.arasple.mc.trchat.module.internal.hook.isVanished
import me.arasple.mc.trchat.util.PAPIUtil
import me.arasple.mc.trchat.util.data
import me.arasple.mc.trchat.util.session
import me.clip.placeholderapi.expansion.PlaceholderExpansion
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import taboolib.common.TabooLib
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.event.EventPriority
import taboolib.common.platform.event.SubscribeEvent
import taboolib.common.runtime.ScopedContext
import taboolib.module.chat.uncolored

/**
 * TrChatPlaceholders
 * me.arasple.mc.trchat.module.internal.hook
 *
 * @author Arasple
 * @since 2021/8/9 23:09
 */
@PlatformSide(Platform.BUKKIT)
object HookPlaceholderAPI {

    private var checked = false
    private var expansion: PlaceholderExpansion? = null

    fun register() {
        if (expansion != null || Bukkit.getPluginManager().getPlugin("PlaceholderAPI")?.isEnabled != true) {
            return
        }
        val description = Bukkit.getPluginManager().getPlugin("TrChat")?.description
        val ownerCtx = TabooLib.callerContext()
        val registered = object : PlaceholderExpansion() {
            override fun getIdentifier(): String {
                return "trchat"
            }

            override fun getAuthor(): String {
                return description?.authors?.joinToString(", ")?.ifBlank { "Arasple, ItsFlicker" } ?: "Arasple, ItsFlicker"
            }

            override fun getVersion(): String {
                return description?.version ?: "unknown"
            }

            override fun persist(): Boolean {
                return true
            }

            override fun onPlaceholderRequest(player: Player?, params: String): String {
                if (ownerCtx.isClosed) return ""
                return ScopedContext.callWith(ownerCtx) { resolve(player, params) }
            }

            override fun onRequest(player: OfflinePlayer?, params: String): String {
                if (ownerCtx.isClosed) return ""
                return ScopedContext.callWith(ownerCtx) { resolve(player?.takeIf { it.isOnline }?.player, params) }
            }
        }
        if (registered.register()) {
            expansion = registered
        }
    }

    fun unregister() {
        expansion?.let { runCatching { it.unregister() } }
        expansion = null
    }

    private fun resolve(player: Player?, args: String): String {
        if (player != null && player.isOnline) {
            val params = args.split('_')
            val session = player.session
            val data = player.data
            return when (params[0].lowercase()) {
                "channel" -> session.channel
                "lastpublicmessage", "lastmessage" -> {
                    if (params.getOrNull(1) == "uncolored") session.lastPublicMessage.uncolored()
                    else session.lastPublicMessage
                }
                "lastprivatemessage" -> {
                    if (params.getOrNull(1) == "uncolored") session.lastPrivateMessage.uncolored()
                    else session.lastPrivateMessage
                }
                "toplayer" -> session.lastPrivateTo
                "spy" -> data.isSpying
                "filter" -> data.isFilterEnabled
                "mute" -> data.isMuted
                "mutetime" -> CommandMute.muteDateFormat.format(data.muteTime)
                "mutereason" -> data.muteReason
                "vanish" -> player.isVanished()
                "ignore" -> data.hasIgnored(Bukkit.getOfflinePlayer(params[1]).uniqueId)
                else -> "out of case"
            }.toString()
        }
        return "ERROR"
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    fun onChat(e: TrChatEvent) {
        if (checked) return
        if (PAPIUtil.checkExpansions(e.session.player)) {
            checked = true
        } else {
            e.isCancelled = true
        }
    }
}
