package me.arasple.mc.trchat.module.internal

import me.arasple.mc.trchat.util.installTrChatColorTransfer
import me.arasple.mc.trchat.util.proxy.GlobalMutePacket
import me.arasple.mc.trchat.api.impl.VelocityProxyManager
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.Plugin
import taboolib.common.platform.ProxyCommandSender
import taboolib.common.platform.command.command
import taboolib.common.platform.command.suggest
import taboolib.common.platform.function.console
import taboolib.common.platform.function.pluginVersion
import taboolib.common.util.unsafeLazy
import taboolib.module.chat.Components
import taboolib.module.lang.Language
import taboolib.module.lang.sendLang
import taboolib.platform.VelocityPlugin

/**
 * TrChatVelocity
 * me.arasple.mc.trchat
 *
 * @author ItsFlicker
 * @since 2021/8/21 13:42
 */
@PlatformSide(Platform.VELOCITY)
object TrChatVelocity : Plugin() {

    val plugin by unsafeLazy { VelocityPlugin.getInstance() }

    init {
        Language.releasePath = "plugins/trchat/lang/{1}"
    }

    override fun onLoad() {
        installTrChatColorTransfer()
        Components.useAdventure = true
        plugin.server.channelRegistrar.register(VelocityProxyManager.incoming, VelocityProxyManager.outgoing)
        console().sendLang("Plugin-Loading", plugin.server.version.version)
        console().sendLang("Plugin-Proxy-Supported", "Velocity")
    }

    override fun onEnable() {
        command("muteallservers", permission = "trchatv.muteallservers") {
            dynamic("state") {
                suggest {
                    listOf("on", "off")
                }
                execute<ProxyCommandSender> { sender, _, argument ->
                    if (!sender.hasPermission("trchatv.muteallservers")) return@execute
                    VelocityProxyManager.sendPacketToAll(GlobalMutePacket(argument))
                }
            }
        }
        console().sendLang("Plugin-Enabled", pluginVersion)
    }

}
