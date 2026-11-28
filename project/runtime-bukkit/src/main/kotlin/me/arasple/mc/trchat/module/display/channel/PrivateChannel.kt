package me.arasple.mc.trchat.module.display.channel

import me.arasple.mc.trchat.api.event.TrChatEvent
import me.arasple.mc.trchat.api.event.TrChatSendEvent
import me.arasple.mc.trchat.api.impl.BukkitProxyManager
import me.arasple.mc.trchat.module.display.channel.obj.ChannelBindings
import me.arasple.mc.trchat.module.display.channel.obj.ChannelEvents
import me.arasple.mc.trchat.module.display.channel.obj.ChannelExecuteResult
import me.arasple.mc.trchat.module.display.channel.obj.ChannelSettings
import me.arasple.mc.trchat.module.display.format.Format
import me.arasple.mc.trchat.module.display.format.MsgComponent
import me.arasple.mc.trchat.module.display.function.Function
import me.arasple.mc.trchat.module.internal.TrChatBukkit
import me.arasple.mc.trchat.module.internal.command.main.CommandReply
import me.arasple.mc.trchat.module.internal.data.ChatLogs
import me.arasple.mc.trchat.module.internal.data.PlayerData
import me.arasple.mc.trchat.module.internal.service.Metrics
import me.arasple.mc.trchat.util.*
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import taboolib.common.platform.command.PermissionDefault
import taboolib.common.platform.command.command
import taboolib.common.platform.function.console
import taboolib.common.platform.function.getProxyPlayer
import taboolib.common.util.replaceWithOrder
import taboolib.common.util.subList
import taboolib.module.chat.ComponentText
import taboolib.module.chat.Components
import taboolib.module.lang.sendLang
import taboolib.platform.util.onlinePlayers
import taboolib.platform.util.sendLang

/**
 * @author ItsFlicker
 * @since 2022/2/8 11:03
 */
class PrivateChannel(
    id: String,
    settings: ChannelSettings,
    bindings: ChannelBindings,
    events: ChannelEvents,
    val sender: List<Format>,
    val receiver: List<Format>,
    consoleFormat: List<Format>
) : Channel(id, settings, bindings, events, emptyList(), consoleFormat) {

    var consolePrivateTo: String? = null

    override fun init() {
        registerCommand()
        onlinePlayers.filter { it.session.channel == id }.forEach {
            join(it, this, hint = false)
        }
    }

    override fun registerCommand() {
        if (bindings.command.isNullOrEmpty() || commandsRegistered || TrChatBukkit.isActivated) return
        command(
            name = bindings.command[0],
            aliases = subList(bindings.command, 1),
            description = "TrChat channel $id",
            permission = "trchat.command.channel.${id.lowercase()}",
            permissionDefault = PermissionDefault.TRUE
        ) {
            execute<Player> { sender, _, _ ->
                if (sender.session.channel == id) {
                    quit(sender, setDefault = true)
                } else {
                    sender.sendLang("Private-Message-No-Player")
                }
            }
            dynamic("player", optional = true) {
                // uncheck：不把补全列表当白名单。默认的 suggestion 会要求参数必须在列表里，
                // 名单没同步时 `/msg 某个玩家 内容` 直接匹配不到节点，连补名单的机会都没有 (#419)
                suggestionUncheck<CommandSender> { sender, _ ->
                    BukkitProxyManager.getPlayerNamesMerged(sender.hasPermission("trchat.bypass.vanish")).toList()
                        .ifEmpty {
                            // 补全只能读本地名单；空的时候顺手催一次，下一次补全就能看到其它子服的人
                            BukkitProxyManager.requestNames()
                            emptyList()
                        }
                }
                execute<Player> { sender, _, argument ->
                    resolveTarget(argument) { target ->
                        if (target == null) {
                            return@resolveTarget sender.sendLang("Command-Player-Not-Exist")
                        }
                        sender.session.lastPrivateTo = target
                        join(sender, id)
                    }
                }
                dynamic("message", optional = true) {
                    execute<CommandSender> { sender, ctx, argument ->
                        val channel = channels[id] ?: return@execute
                        resolveTarget(ctx["player"]) { target ->
                            if (target == null) {
                                return@resolveTarget sender.sendLang("Command-Player-Not-Exist")
                            }
                            if (sender is Player) {
                                if (!sender.isOnline) return@resolveTarget
                                sender.session.lastPrivateTo = target
                            } else {
                                consolePrivateTo = target
                            }
                            channel.execute(sender, argument)
                        }
                    }
                }
            }
            incorrectSender { sender, _ ->
                sender.sendLang("Command-Not-Player")
            }
        }
    }

    /**
     * 解析私聊目标：本地名单里有就直接用，没有就等群组端补一次名单再继续。
     *
     * 名单只靠进服 / 退服事件推送，刚开服或刚好丢了一包时会短暂查不到人；
     * 直接回「玩家不存在」会误伤正在发私聊的玩家 (#419)。
     */
    private fun resolveTarget(name: String, callback: (String?) -> Unit) {
        if (name.isEmpty()) return callback(null)
        BukkitProxyManager.lookupName(name)?.let { return callback(it) }
        BukkitProxyManager.resolveNameLater(name, callback)
    }

    override fun execute(sender: CommandSender, message: String): ChannelExecuteResult {        Function.clearMentioned()
        if (sender is Player) {
            return execute(sender, message)
        }
        val to = consolePrivateTo ?: return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_RECEIVER)
        val component = Components.empty()
        val toPlayer = Bukkit.getPlayer(to)
        if (toPlayer?.isOnline == true) {
            consoleFormat.firstOrNull { it.condition.pass(toPlayer) }?.let { format ->
                format.prefix
                    .mapNotNull { prefix -> prefix.value.firstOrNull { it.condition.pass(toPlayer) }?.content?.toTextComponent(toPlayer) }
                    .forEach { prefix -> component.append(prefix) }
                format.msg.firstOrNull { it.condition.pass(toPlayer) }
                    ?.let { component.append((it.content as MsgComponent).createComponent(toPlayer, message, settings.disabledFunctions)) }
                    ?: return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_FORMAT)
                format.suffix
                    .mapNotNull { suffix -> suffix.value.firstOrNull { it.condition.pass(toPlayer) }?.content?.toTextComponent(toPlayer) }
                    .forEach { suffix -> component.append(suffix) }
            } ?: return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_FORMAT)
        } else {
            consoleFormat.firstOrNull()?.let { format ->
                format.prefix.forEach { prefix ->
                    component.append(prefix.value[0].content.toTextComponent(sender)) }
                component.append((format.msg[0].content as MsgComponent).createComponent(sender, message, settings.disabledFunctions))
                format.suffix.forEach { suffix ->
                    component.append(suffix.value[0].content.toTextComponent(sender)) }
            } ?: return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_FORMAT)
        }
        val mentioned = Function.takeMentioned()

        console().sendComponent(null, component)
        if (settings.proxy && BukkitProxyManager.processor != null) {
            BukkitProxyManager.sendPrivateRaw(
                onlinePlayers.firstOrNull(),
                to,
                "CONSOLE",
                component
            )
            BukkitProxyManager.sendProxyLang(onlinePlayers.firstOrNull(), to, "Private-Message-Receive", "CONSOLE")
            if (to in mentioned) {
                BukkitProxyManager.sendProxyLang(onlinePlayers.firstOrNull(), to, "Function-Mention-Notify", "CONSOLE")
            }
        } else {
            getProxyPlayer(to)?.let {
                it.sendComponent(null, component)
                it.sendLang("Private-Message-Receive", "CONSOLE")
                if (to in mentioned) {
                    it.sendLang("Function-Mention-Notify", "CONSOLE")
                }
            }
        }
        return ChannelExecuteResult.success(component, component)
    }

    override fun execute(player: Player, message: ComponentText, toConsole: Boolean): ChannelExecuteResult {
        val to = player.session.lastPrivateTo
        if (to.isEmpty()) {
            player.sendLang("Command-Player-Not-Exist")
            quit(player, true)
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_RECEIVER)
        }
        // 名单可能刚好还没刷新：先等群组端补一次，别直接判定玩家不存在 (#419)
        if (BukkitProxyManager.lookupName(to) == null) {
            BukkitProxyManager.resolveNameLater(to) { resolved ->
                if (!player.isOnline) return@resolveNameLater
                if (resolved == null) {
                    player.sendLang("Command-Player-Not-Exist")
                    quit(player, true)
                } else {
                    executeRetried(player, message, toConsole)
                }
            }
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_RECEIVER)
        }
        return executeRetried(player, message, toConsole)
    }

    /** 目标已确认在线后真正执行发送；[execute] 重试时也会走到这里 */
    private fun executeRetried(player: Player, message: ComponentText, toConsole: Boolean): ChannelExecuteResult {
        Function.clearMentioned()
        var plain = message.toPlainText()
        if (!checkLimits(player, plain)) {
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.LIMITED)
        }
        val session = player.session
        val to = session.lastPrivateTo
        if (!BukkitProxyManager.isPlayerOnline(to)) {
            player.sendLang("Command-Player-Not-Exist")
            quit(player, true)
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_RECEIVER)
        }
        session.lastChannel = this
        session.lastPrivateMessage = plain
        val event = TrChatEvent(this, session, message)
        if (!event.call()) {
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.EVENT)
        }
        val msg = events.process(player, event.component)
            ?: return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.EVENT)
        plain = msg.toPlainText()

        val msgComponent = Components.empty()
        var send = Components.empty()
        sender.firstOrNull { it.condition.pass(player) }?.let { format ->
            format.prefix
                .mapNotNull { prefix -> prefix.value.firstOrNull { it.condition.pass(player) }?.content?.toTextComponent(player) }
                .forEach { prefix -> send.append(prefix) }
            format.msg.firstOrNull { it.condition.pass(player) }
                ?.let { msgComponent.append((it.content as MsgComponent).createComponent(player, msg, settings.disabledFunctions)) }
                ?: return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_FORMAT)
            send.append(msgComponent)
            format.suffix
                .mapNotNull { suffix -> suffix.value.firstOrNull { it.condition.pass(player) }?.content?.toTextComponent(player) }
                .forEach { suffix -> send.append(suffix) }
        } ?: return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_FORMAT)
        val mentioned = Function.takeMentioned()

        var receive = Components.empty()
        receiver.firstOrNull { it.condition.pass(player) }?.let { format ->
            format.prefix
                .mapNotNull { prefix -> prefix.value.firstOrNull { it.condition.pass(player) }?.content?.toTextComponent(player) }
                .forEach { prefix -> receive.append(prefix) }
            receive.append(msgComponent)
            format.suffix
                .mapNotNull { suffix -> suffix.value.firstOrNull { it.condition.pass(player) }?.content?.toTextComponent(player) }
                .forEach { suffix -> receive.append(suffix) }
        } ?: return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.NO_FORMAT)

        if (session.cancelChat) {
            session.cancelChat = false
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.EVENT)
        }
        // Channel event
        if (!events.send(player, to, plain)) {
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.EVENT)
        }
        val senderEvent = TrChatSendEvent(this, session, send, type = TrChatSendEvent.Type.SENDER)
        if (senderEvent.call()) {
            send = senderEvent.component
            player.sendComponent(player, send)
        }

        CommandReply.lastMessageFrom[to] = player.name
        ChatLogs.logPrivate(player.name, to, plain)
        Metrics.increase(0)

        if (player.data.isShadowMuted) {
            console().sendLang("Private-Message-Spy-Format", player.name, to, msgComponent.toLegacyText())
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.LIMITED)
        }

        val receiverEvent = TrChatSendEvent(this, session, receive, type = TrChatSendEvent.Type.RECEIVER)
        if (!receiverEvent.call()) {
            return ChannelExecuteResult(failedReason = ChannelExecuteResult.FailReason.EVENT)
        }
        receive = receiverEvent.component

        if (settings.proxy && BukkitProxyManager.processor != null) {
            BukkitProxyManager.sendPrivateRaw(
                player,
                to,
                player.name,
                receive,
                msgComponent
            )
            BukkitProxyManager.sendProxyLang(player, to, "Private-Message-Receive", player.name)
            if (to in mentioned) {
                BukkitProxyManager.sendProxyLang(player, to, "Function-Mention-Notify", player.name)
            }
        } else {
            getProxyPlayer(to)?.let {
                it.sendComponent(player, receive)
                it.sendLang("Private-Message-Receive", player.name)
                if (to in mentioned) {
                    it.sendLang("Function-Mention-Notify", player.name)
                }
            }
            sendSpy(player.name, to, msgComponent)
        }
        console().sendLang("Private-Message-Spy-Format", player.name, to, msgComponent.toLegacyText())
        return ChannelExecuteResult.success(send, receive)
    }

    companion object {

        fun sendSpy(sender: String, receiver: String, message: ComponentText) {
            val player = onlinePlayers.firstOrNull() ?: return
            val spy = player.getComponentFromLang("Private-Message-Spy-Format-New") { type, i, part, proxySender ->
                val component = if (part.isVariable && part.text == "message") {
                    message
                } else {
                    Components.text(part.text.translate(proxySender).replaceWithOrder(sender, receiver))
                }
                component.applyStyle(type, part, i, proxySender, sender, receiver)
            }
            if (spy != null) {
                PlayerData.spying.forEach {
                    Bukkit.getPlayer(it)?.sendComponent(null, spy)
                }
            }
        }
    }
}