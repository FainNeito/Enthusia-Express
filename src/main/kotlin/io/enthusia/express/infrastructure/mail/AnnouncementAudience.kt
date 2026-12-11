package io.enthusia.express.infrastructure.mail

import java.util.UUID
import org.bukkit.Bukkit

/** Snapshot Bukkit identities on the server thread; a currently connected name takes precedence. */
internal object AnnouncementAudience {
    fun snapshot(includeUnnamed: Boolean = false): Map<UUID, String> {
        val recipients = HashMap<UUID, String>()
        for (recipient in Bukkit.getOfflinePlayers()) {
            val name = recipient.name ?: if (includeUnnamed) "Unknown player" else continue
            recipients[recipient.uniqueId] = name
        }
        for (recipient in Bukkit.getOnlinePlayers()) recipients[recipient.uniqueId] = recipient.name
        return recipients
    }
}
