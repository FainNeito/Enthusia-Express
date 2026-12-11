package io.enthusia.express.infrastructure.db

import java.sql.Connection

/**
 * The receipt for a slug and its ANNOUNCEMENT rows share the repository transaction. The empty slug
 * is reserved for the initial feed baseline, so an empty or unsuccessful fetch cannot arm delivery.
 */
internal class WebsitePublicationReceipts(private val connection: () -> Connection) {
    fun initialize() {
        connection().createStatement().use {
            it.execute("CREATE TABLE IF NOT EXISTS website_publication_receipts (slug TEXT NOT NULL PRIMARY KEY)")
        }
    }

    fun baselineOrUnseen(slugs: List<String>): Set<String> {
        if (slugs.isEmpty()) return emptySet()
        return if (markIfNew("")) {
            for (slug in slugs) markIfNew(slug)
            emptySet()
        } else {
            val seen = HashSet<String>()
            val parameters = List(slugs.size) { "?" }.joinToString(",")
            connection().prepareStatement("SELECT slug FROM website_publication_receipts WHERE slug IN ($parameters)").use { query ->
                for ((index, slug) in slugs.withIndex()) query.setString(index + 1, slug)
                query.executeQuery().use { result ->
                    while (result.next()) seen.add(result.getString(1))
                }
            }
            slugs.filterNotTo(linkedSetOf()) { it in seen }
        }
    }

    fun markIfNew(slug: String): Boolean =
        connection().prepareStatement("INSERT INTO website_publication_receipts (slug) VALUES (?) ON CONFLICT (slug) DO NOTHING").use {
            it.setString(1, slug)
            it.executeUpdate() == 1
        }

    fun initialized(): Boolean = connection().createStatement().use { query ->
        query.executeQuery("SELECT 1 FROM website_publication_receipts WHERE slug=''").use { it.next() }
    }
}
