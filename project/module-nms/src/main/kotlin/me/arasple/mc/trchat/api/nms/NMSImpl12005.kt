package me.arasple.mc.trchat.api.nms

import me.arasple.mc.trchat.util.ServerUtil
import me.arasple.mc.trchat.util.sanitizeComponentJson
import net.minecraft.network.chat.IChatBaseComponent
import org.bukkit.craftbukkit.v1_20_R3.entity.CraftPlayer
import org.bukkit.craftbukkit.v1_20_R3.util.CraftChatMessage
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import taboolib.common.platform.function.adaptPlayer
import taboolib.module.chat.ComponentText
import taboolib.module.chat.Components
import taboolib.module.nms.MinecraftLanguage
import taboolib.module.nms.getLanguageKey
import taboolib.platform.util.hoverItem
import java.util.*

class NMSImpl12005 : NMS() {

    override fun craftChatMessageFromComponent(component: ComponentText): Any {
        // reset 不是合法颜色名, 旧组件/ItemsAdder 字体表情会写入 "color":"reset",
        // 直接交给 NMS 会抛 Invalid color name: reset (#420)。
        return CraftChatMessage.fromJSON(sanitizeComponentJson(component.toRawMessage()))
    }

    override fun rawMessageFromCraftChatMessage(component: Any): String {
        return CraftChatMessage.toJSON(component as IChatBaseComponent)
    }

    override fun sendMessage(receiver: Player, component: ComponentText, sender: UUID?, usePacket: Boolean) {
        if (!usePacket || Components.useAdventure || ServerUtil.isModdedServer) {
            component.sendTo(adaptPlayer(receiver))
            return
        }
        val player = (receiver as CraftPlayer).handle
        player.sendSystemMessage(craftChatMessageFromComponent(component) as IChatBaseComponent)
    }

    override fun hoverItem(component: ComponentText, itemStack: ItemStack): ComponentText {
        return component.hoverItem(itemStack)
    }

    override fun optimizeNBT(itemStack: ItemStack, nbtWhitelist: Array<String>): ItemStack {
        return itemStack
    }

    override fun getLocaleKey(itemStack: ItemStack): MinecraftLanguage.LanguageKey {
        return itemStack.getLanguageKey()
    }
}