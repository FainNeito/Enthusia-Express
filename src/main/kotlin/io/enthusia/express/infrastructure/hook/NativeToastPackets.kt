// All native reflection is isolated here; missing signatures disable only the cosmetic renderer.
@file:Suppress("CommentOverPrivateFunction")

package io.enthusia.express.infrastructure.hook

import io.enthusia.express.domain.MailNotification
import io.enthusia.express.domain.MailType
import java.util.Optional
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/** Builds transient advancement packets using the server's own encoder, with no registration. */
internal class NativeToastPackets {
    private val advancement = native("advancements.Advancement")
    private val holder = native("advancements.AdvancementHolder").constructors.firstOrNull {
        it.parameterCount == 2 && it.parameterTypes[1] == advancement
    } ?: throw NoSuchMethodException("AdvancementHolder constructor")
    private val location = holder.parameterTypes[0]
    private val parse = location.getMethod("parse", String::class.java)
    private val component = native("network.chat.Component")
    private val literal = component.getMethod("literal", String::class.java)
    private val frame = native("advancements.AdvancementType")
    private val bool = Boolean::class.javaPrimitiveType!!
    private val icons = NativeToastIcon(Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack"))
    private val display = native("advancements.DisplayInfo").getConstructor(
        icons.type, component, component, Optional::class.java, frame, bool, bool, bool)
    private val requirements = native("advancements.AdvancementRequirements")
    private val requirement = requirements.getConstructor(List::class.java).newInstance(listOf(listOf("mail")))
    private val rewards = native("advancements.AdvancementRewards")
    private val entry = advancement.getConstructor(Optional::class.java, Optional::class.java,
        rewards, Map::class.java, requirements, bool)
    private val progress = native("advancements.AdvancementProgress")
    private val update = progress.getMethod("update", requirements)
    private val grant = progress.getMethod("grantProgress", String::class.java)
    private val handle = Class.forName("org.bukkit.craftbukkit.entity.CraftPlayer").getMethod("getHandle")
    private val connection = native("server.level.ServerPlayer").getField("connection")
    private val send = native("server.network.ServerCommonPacketListenerImpl")
        .getMethod("send", native("network.protocol.Packet"))
    private val packet = ToastUpdate(native("network.protocol.game.ClientboundUpdateAdvancementsPacket"), holder.declaringClass)

    fun key(value: String): Any = parse.invoke(null, value)

    fun show(player: Player, key: Any, notice: MailNotification) {
        showWithText(player,key,notice,notice.text())
    }

    fun showWithText(player: Player,key: Any,notice: MailNotification,text: String) {
        val icon = if (notice.count == 1 && notice.type != MailType.PACKAGE) Material.PAPER else Material.CHEST
        val info = display.newInstance(icons.convert(ItemStack(icon)),
            literal.invoke(null, text), literal.invoke(null, ""), Optional.empty<Any>(),
            frame.getField("TASK").get(null), true, false, true)
        val value = entry.newInstance(Optional.empty<Any>(), Optional.of(info),
            rewards.getField("EMPTY").get(null), emptyMap<String, Any>(), requirement, false)
        val completed = progress.getConstructor().newInstance()
        update.invoke(completed, requirement)
        grant.invoke(completed, "mail")
        transmit(player, listOf(holder.newInstance(key, value)), emptySet(), mapOf(key to completed), true)
    }

    fun remove(player: Player, key: Any) {
        transmit(player, emptyList(), setOf(key), emptyMap(), false)
    }

    private fun transmit(player: Player, added: List<Any>, removed: Set<Any>, completed: Map<Any, Any>, toast: Boolean) {
        val message = packet.create(added, removed, completed, toast)
        send.invoke(connection.get(handle.invoke(player)), message)
    }

    private fun native(name: String): Class<*> = Class.forName("net.minecraft.$name")
}

/** 26.3 carries coordinates even for temporary, hidden toast advancements. */
internal class ToastUpdate(type: Class<*>, holder: Class<*>) {
    private val bool = Boolean::class.javaPrimitiveType!!
    private val position = type.declaredClasses.firstOrNull { it.simpleName == "PositionedAdvancement" }
        ?.getConstructor(holder, Float::class.javaPrimitiveType, Float::class.javaPrimitiveType)
    private val entries = if (position == null) Collection::class.java else List::class.java
    private val packet = try {
        type.getConstructor(bool, entries, Set::class.java, Map::class.java, bool)
    } catch (_: NoSuchMethodException) {
        type.getConstructor(bool, entries, Set::class.java, Map::class.java)
    }

    fun create(added: List<Any>, removed: Set<Any>, completed: Map<Any, Any>, toast: Boolean): Any {
        val values = if (position == null) added else added.map { position.newInstance(it, 0f, 0f) }
        return if (packet.parameterCount == 5) packet.newInstance(false, values, removed, completed, toast)
            else packet.newInstance(false, values, removed, completed)
    }
}
