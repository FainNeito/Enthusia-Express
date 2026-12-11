package io.enthusia.express.infrastructure.mail

import io.enthusia.express.infrastructure.util.ItemCodec
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BookMeta

internal const val WEBSITE_ANNOUNCEMENT_AUTHOR = "Enthusia Website"

internal object WebsiteBookCopy {
    private val ignoredChars = Regex("[\\p{Cc}\\p{Cf}\\p{Cs}]")
    private val whitespace = Regex("[\\p{Z}\\s]+")
    private val leadingMarkup = Regex("^(?:[-*>] |\\d{1,4}\\. |-# )")
    private val markdownLinks = Regex("!?\\[([^\\]\\n]{1,200})\\]\\([^\\)\\n]{1,500}\\)")
    private val discordMention = Regex("<(?:@!?|@&|#)\\d{1,22}>")
    private val htmlTags = Regex("<[A-Za-z/][^>]{0,150}>")
    private val previewMarker = Regex("(?:https?://|www\\.)\\S+")
    private val emphasis = Regex("\\*\\*|__|~~|\\|\\||\u0060")

    fun clean(input: String): String = input.replace(whitespace, " ").replace(ignoredChars, "").trim()

    fun clip(input: String, limit: Int): String {
        if (input.codePointCount(0, input.length) <= limit) return input
        val prefix = input.substring(0, input.offsetByCodePoints(0, limit - 1))
        val lastSpace = prefix.lastIndexOf(' ')
        return (if (lastSpace > prefix.length * 2 / 3) prefix.substring(0, lastSpace) else prefix).trimEnd() + "…"
    }

    fun excerpt(authoredSummary: String, body: String): String {
        val authored = excerptLines(authoredSummary)
        val excerpt = authored.ifBlank { excerptLines(body) }
        return if (excerpt.isNotBlank()) clip(excerpt, 180) else "Read the full post for details."
    }

    private fun excerptLines(candidates: String): String {
        var inCode = false
        return candidates.lineSequence().mapNotNull { raw ->
            val line = raw.trim().take(1_500)
            if (line.startsWith("\u0060\u0060\u0060") || line.startsWith("~~~")) {
                inCode = !inCode
                return@mapNotNull null
            }
            if (inCode || line.isEmpty() || line.startsWith("#") || line.startsWith("![")) return@mapNotNull null
            val content = clean(line.replace(leadingMarkup, "").replace(markdownLinks, "$1")
                .replace(discordMention, "").replace(htmlTags, "").replace(previewMarker, "").replace(emphasis, ""))
            content.ifBlank { null }
        }.take(2).joinToString(" ")
    }
}

internal object WebsiteAnnouncementBook {
    /** Called on the server thread; this is the same encoded signed-book payload as manual announcements. */
    fun encode(post: WebsitePost, maxPages: Int): ByteArray {
        require(post.sendBook && validNewsSlug(post.slug))
        val book = ItemStack(Material.WRITTEN_BOOK)
        val meta = book.itemMeta as BookMeta
        check(meta.setTitle("Enthusia " + post.category))
        meta.author = WEBSITE_ANNOUNCEMENT_AUTHOR
        meta.addPages(*pages(post, maxPages).toTypedArray())
        book.itemMeta = meta
        return ItemCodec.encode(book)
    }

    fun pages(post: WebsitePost, maxPages: Int = 2): List<Component> {
        val heading = Component.text(WebsiteBookCopy.clip(post.title, 64), NamedTextColor.DARK_RED, TextDecoration.BOLD)
        val link = Component.text("Read the full post", NamedTextColor.DARK_BLUE, TextDecoration.UNDERLINED)
            .clickEvent(ClickEvent.openUrl(post.url))
            .hoverEvent(Component.text(post.url))
        if (maxPages == 1) return listOf(heading
            .append(Component.newline()).append(link)
            .append(Component.newline()).append(Component.newline())
            .append(Component.text(WebsiteBookCopy.clip(post.summary, 125), NamedTextColor.BLACK)))
        val summary = heading.append(Component.newline()).append(Component.newline())
            .append(Component.text(post.summary, NamedTextColor.BLACK))
        val source = Component.text("Enthusia " + post.category, NamedTextColor.DARK_RED, TextDecoration.BOLD)
            .append(Component.newline()).append(Component.newline()).append(link)
            .append(Component.newline()).append(Component.text(post.url, NamedTextColor.DARK_GRAY))
        return listOf(summary, source)
    }
}
