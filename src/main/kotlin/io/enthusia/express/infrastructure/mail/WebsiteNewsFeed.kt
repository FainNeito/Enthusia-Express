package io.enthusia.express.infrastructure.mail

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.util.concurrent.TimeUnit

internal const val ENTHUSIA_WEBSITE = "https://enthusia.info"
internal val NEWS_SLUG = Regex("[A-Za-z0-9_.:-]{1,80}")
internal fun validNewsSlug(value: String) = NEWS_SLUG.matches(value) && value != "." && value != ".."

internal data class WebsitePost(val slug: String, val category: String, val title: String, val summary: String, val updatedAt: Instant) {
    val sendBook get() = category == "Announcement" || category == "Changelog"
    val url get() = "$ENTHUSIA_WEBSITE/news/" + slug.replace(":", "%3A")
}

/** Reads the official site's public, staff-curated news feed. Never follows URLs from its payload. */
internal object WebsiteNewsFeed {
    private const val MAX_BYTES = 6 * 1024 * 1024
    private const val MAX_POSTS = 200
    private const val TIMEOUT_MS = 10_000L
    private val endpoint = URI.create("$ENTHUSIA_WEBSITE/api/community/news")

    fun fetch(): List<WebsitePost> {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
        val connection = endpoint.toURL().openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("User-Agent", "EnthusiaExpress website-announcements")
            if (connection.responseCode != 200) throw IOException("News returned a non-success status")
            if (!connection.contentType.orEmpty().substringBefore(';').equals("application/json", ignoreCase = true))
                throw IOException("News response was not JSON")
            if (connection.contentLengthLong > MAX_BYTES) throw IOException("News response exceeded size limit")
            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val chunk = ByteArray(8_192)
                while (true) {
                    if (System.nanoTime() >= deadline || Thread.currentThread().isInterrupted)
                        throw IOException("News request timed out or was canceled")
                    val count = input.read(chunk)
                    if (count == -1) break
                    if (bytes.size() + count > MAX_BYTES) throw IOException("News response exceeded size limit")
                    bytes.write(chunk, 0, count)
                }
            }
            return parse(bytes.toByteArray().inputStream().reader(Charsets.UTF_8))
        } finally {
            connection.disconnect()
        }
    }

    fun parse(input: Reader): List<WebsitePost> = JsonReader(input).use { json ->
        var posts: List<WebsitePost>? = null
        json.beginObject()
        while (json.hasNext()) {
            if (json.nextName() != "items") {
                json.skipValue()
                continue
            }
            require(posts == null) { "Duplicate news collection" }
            val feed = ArrayList<WebsitePost>()
            val slugs = HashSet<String>()
            json.beginArray()
            while (json.hasNext()) {
                require(feed.size < MAX_POSTS) { "News feed exceeded item limit" }
                val post = readPost(json)
                require(slugs.add(post.slug)) { "Duplicate news publication" }
                feed.add(post)
            }
            json.endArray()
            posts = feed
        }
        json.endObject()
        require(json.peek() == JsonToken.END_DOCUMENT) { "Data after news collection" }
        requireNotNull(posts) { "News collection missing" }.sortedWith(compareBy(WebsitePost::updatedAt, WebsitePost::slug))
    }

    private fun readPost(json: JsonReader): WebsitePost {
        val fields = HashMap<String, String>()
        json.beginObject()
        while (json.hasNext()) {
            val key = json.nextName()
            if (key !in collectionFields) {
                json.skipValue()
                continue
            }
            if (json.peek() == JsonToken.NULL && (key == "body" || key == "discordSummary")) {
                json.nextNull()
                require(fields.put(key, "") == null) { "Duplicate news field" }
                continue
            }
            require(json.peek() == JsonToken.STRING) { "Invalid news field type" }
            require(fields.put(key, json.nextString()) == null) { "Duplicate news field" }
        }
        json.endObject()
        require(fields["kind"] == "news" && (fields["status"] == null || fields["status"] == "published")) { "Not a published news record" }
        val slug = fields["slug"].orEmpty()
        val category = fields["category"].orEmpty()
        val title = WebsiteBookCopy.clean(fields["title"].orEmpty())
        require(validNewsSlug(slug) && category.length in 1..80 && title.length in 1..160) { "Invalid news metadata" }
        val body = fields["body"].orEmpty()
        val suppliedSummary = fields["discordSummary"].orEmpty()
        require(body.length <= 20_000 && suppliedSummary.length <= 1_000) { "News content exceeded field limit" }
        return WebsitePost(
            slug, category, title, WebsiteBookCopy.excerpt(suppliedSummary, body),
            Instant.parse(requireNotNull(fields["updatedAt"])),
        )
    }

    private val collectionFields = setOf("kind", "slug", "category", "title", "body", "discordSummary", "updatedAt", "status")
}
