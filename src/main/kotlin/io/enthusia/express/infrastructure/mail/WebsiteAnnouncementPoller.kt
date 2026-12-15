package io.enthusia.express.infrastructure.mail

import io.enthusia.express.infrastructure.db.MailRepository
import io.enthusia.express.infrastructure.util.MainThread
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.scheduler.BukkitTask

/** Optional outbound-only news observer. A cycle stays in flight until its database write completes. */
internal class WebsiteAnnouncementPoller(
    private val plugin: JavaPlugin,
    private val repository: MailRepository,
    private val main: MainThread,
    private val onDelivery: () -> Unit,
) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "EnthusiaExpress-WebsiteNews").apply { isDaemon = true }
    }
    private var task: BukkitTask? = null
    private var request: CompletableFuture<List<WebsitePost>>? = null
    private var working = false
    private var closed = false
    private var lastWarning: Long? = null

    fun start() {
        check(task == null && !closed)
        val interval = plugin.config.getLong("announcements.website.poll-seconds", 5)
        task = plugin.server.scheduler.runTaskTimer(plugin, Runnable(::poll), 20L, interval * 20)
    }

    private fun enabled() = !closed &&
        plugin.config.getBoolean("announcements.enabled", true) &&
        plugin.config.getBoolean("announcements.website.enabled", false)

    private fun poll() {
        if (!enabled() || working) return
        working = true
        val fetch = CompletableFuture.supplyAsync(WebsiteNewsFeed::fetch, executor)
        request = fetch
        main.complete(fetch) { posts, failure ->
            request = null
            when {
                !enabled() -> finish()
                failure != null -> finish(failure)
                else -> plan(checkNotNull(posts))
            }
        }
    }

    private fun plan(posts: List<WebsitePost>) {
        if (posts.isEmpty()) {
            finish(IllegalStateException("News feed is empty"))
            return
        }
        main.complete(repository.unseenWebsitePublications(posts.map(WebsitePost::slug))) { unseen, failure ->
            when {
                !enabled() -> finish()
                failure != null -> finish(failure)
                unseen.isNullOrEmpty() -> finish()
                else -> publish(posts.filter { it.slug in unseen }.take(MAX_NEW_POSTS_PER_POLL))
            }
        }
    }

    private fun publish(posts: List<WebsitePost>) {
        val result = try {
            val maxPages = plugin.config.getInt("letters.max-pages", 50)
            val maxBytes = plugin.config.getInt("letters.max-payload-bytes", 262144)
            val books = posts.associate { post ->
                post.slug to if (post.sendBook) WebsiteAnnouncementBook.encode(post, maxPages) else null
            }
            require(books.values.none { it != null && it.size > maxBytes }) { "Website announcement payload exceeded book limit" }
            val audience = if (books.values.any { it != null }) AnnouncementAudience.snapshot(includeUnnamed = true) else emptyMap()
            repository.publishWebsiteAnnouncements(audience, books)
        } catch (failure: RuntimeException) {
            finish(failure)
            return
        }
        main.complete(result) { count, failure ->
            if (!closed && failure == null && count != null && count > 0) {
                onDelivery()
                plugin.logger.info("Website news delivered $count announcement books.")
            }
            finish(failure)
        }
    }

    private fun finish(failure: Throwable? = null) {
        working = false
        if (closed) return
        if (failure == null) {
            lastWarning = null
            return
        }
        val now = System.nanoTime()
        if (lastWarning?.let { now - it < TimeUnit.MINUTES.toNanos(15) } == true) return
        lastWarning = now
        // Do not echo the fetched article, response data, or player details into the console.
        val type = (failure.cause ?: failure).javaClass.simpleName
        plugin.logger.warning("Website news check failed; will retry ($type).")
    }

    override fun close() {
        closed = true
        task?.cancel()
        request?.cancel(true)
        executor.shutdownNow()
    }

    private companion object {
        const val MAX_NEW_POSTS_PER_POLL = 3
    }
}
