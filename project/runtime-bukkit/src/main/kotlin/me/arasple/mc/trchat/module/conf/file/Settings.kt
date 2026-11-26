package me.arasple.mc.trchat.module.conf.file

import me.arasple.mc.trchat.module.internal.service.Updater
import me.arasple.mc.trchat.util.proxy.DEFAULT_SERVER_PERMISSION_PREFIX
import taboolib.common.LifeCycle
import taboolib.common.platform.Awake
import taboolib.common.platform.Platform
import taboolib.common.platform.PlatformSide
import taboolib.common.platform.function.submitAsync
import taboolib.common.util.ResettableLazy
import taboolib.common5.util.parseMillis
import taboolib.module.configuration.Config
import taboolib.module.configuration.ConfigNode
import taboolib.module.configuration.ConfigNodeTransfer
import taboolib.module.configuration.Configuration
import taboolib.module.kether.Kether

/**
 * @author ItsFlicker
 * @since 2021/12/11 23:59
 */
@PlatformSide(Platform.BUKKIT)
object Settings {

    @Config("settings.yml")
    lateinit var conf: Configuration
        private set

    @ConfigNode("Options.Use-Packets", "settings.yml")
    var usePackets = true
        private set

    @ConfigNode("Channel.Default", "settings.yml")
    var defaultChannel = "Normal"
        private set

    /**
     * 本服名称，用于跨服消息的来源标识。
     * 留空时使用 server-port 作为来源标识。
     */
    @ConfigNode("Options.Server-Name", "settings.yml")
    var serverName = ""
        private set

    /**
     * 是否要求玩家拥有 <Server-Permission-Prefix><来源> 权限才能接收其他子服的消息。
     */
    @ConfigNode("Options.Receive-Server-Permission", "settings.yml")
    var receiveServerPermission = false
        private set

    /**
     * 来源子服权限前缀，默认 trchat.server.。前后端通过消息同步，无需各端单独配置。
     */
    @ConfigNode("Options.Server-Permission-Prefix", "settings.yml")
    var serverPermissionPrefix = DEFAULT_SERVER_PERMISSION_PREFIX
        private set

    @ConfigNode("Chat.Cooldown", "settings.yml")
    val chatCooldown = ConfigNodeTransfer<String, Long> { parseMillis() }

    @ConfigNode("Chat.Interception.Anti-Repeat.Similarity", "settings.yml")
    var chatSimilarity = 0.85
        private set

    @ConfigNode("Chat.Interception.Anti-Repeat.Max-Per-Period", "settings.yml")
    var chatSimilarityMaxPerPeriod = 0
        private set

    @ConfigNode("Chat.Interception.Anti-Repeat.Period", "settings.yml")
    val chatSimilarityPeriod = ConfigNodeTransfer<String, Long>(false, 60000L) { parseMillis() }

    @ConfigNode("Chat.Interception.Anti-Repeat.Compare-All", "settings.yml")
    var chatSimilarityCompareAll = false
        private set

    @ConfigNode("Chat.Interception.Anti-High-frequency.Max-Per-Period", "settings.yml")
    var chatHighFrequencyMaxPerPeriod = 0
        private set

    @ConfigNode("Chat.Interception.Anti-High-frequency.Period", "settings.yml")
    val chatHighFrequencyPeriod = ConfigNodeTransfer<String, Long>(false, 60000L) { parseMillis() }

    @ConfigNode("Chat.Interception.Anti-Duplicate-Phrase.Max-Repeat", "settings.yml")
    var chatDuplicatePhraseMaxRepeat = 0
        private set

    @ConfigNode("Chat.Interception.Anti-Duplicate-Phrase.Whitelist", "settings.yml")
    var chatDuplicatePhraseWhitelist = emptyList<String>()
        private set

    @ConfigNode("Chat.Length-Limit", "settings.yml")
    var chatLengthLimit = 100
        private set

    @ConfigNode("Options.Component-Max-Length", "settings.yml")
    var componentMaxLength = 32700
        private set

    @ConfigNode("Simple-Component.Hover", "settings.yml")
    var simpleHover = false
        private set

    @Awake(LifeCycle.ENABLE)
    fun init() {
        conf.onReload {
            Kether.isAllowToleranceParser = conf.getBoolean("Options.Kether-Allow-Tolerance-Parser", true)
            ResettableLazy.reset("settings")
        }
        if (conf.getBoolean("Options.Check-Update", true)) {
            submitAsync(delay = 20, period = 15 * 60 * 20) {
                Updater.grabInfo()
            }
        }
    }

}