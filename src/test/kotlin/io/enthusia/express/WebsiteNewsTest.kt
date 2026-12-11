package io.enthusia.express

import io.enthusia.express.domain.MailType
import io.enthusia.express.infrastructure.db.MailRepository
import io.enthusia.express.infrastructure.mail.AnnouncementAudience
import io.enthusia.express.infrastructure.mail.WebsiteAnnouncementBook
import io.enthusia.express.infrastructure.mail.WebsiteBookCopy
import io.enthusia.express.infrastructure.mail.WebsiteNewsFeed
import io.enthusia.express.infrastructure.mail.WebsitePost
import java.nio.file.Path
import java.sql.DriverManager
import java.util.UUID
import java.util.concurrent.CompletionException
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito

class WebsiteNewsTest {
    @TempDir
    lateinit var temporary: Path

    @Test
    fun readsBothPostCategoriesWithoutTurningEventsIntoAnnouncements() {
        val posts = WebsiteNewsFeed.parse(feed(
            article("new:build", "Changelog", second = 3),
            article("status", "Announcement", second = 1),
            article("drop-party", "Event", second = 2),
        ).reader())
        assertEquals(listOf("status", "drop-party", "new:build"), posts.map(WebsitePost::slug))
        assertEquals(listOf("Announcement", "Changelog"), posts.filter(WebsitePost::sendBook).map(WebsitePost::category))
        assertEquals("https://enthusia.info/news/new%3Abuild", posts.last().url)
        assertEquals("Live now. Read more.", posts.first().summary)
    }

    @Test
    fun invalidOrPrivateNewsCannotProduceAnActionableFeed() {
        for (bad in listOf(
            article("draft", "Announcement").replace("\"kind\":\"news\"", "\"kind\":\"news\",\"status\":\"draft\""),
            article("..", "Announcement"),
            article("//elsewhere.example", "Announcement"),
            article("post", "Changelog").replace("\"title\"", "\"slug\":\"duplicate\",\"title\""),
        )) {
            assertThrows(IllegalArgumentException::class.java) { WebsiteNewsFeed.parse(feed(bad).reader()) }
        }
        val duplicate = article("same", "Announcement")
        assertThrows(IllegalArgumentException::class.java) { WebsiteNewsFeed.parse(feed(duplicate, duplicate).reader()) }
        assertThrows(IllegalArgumentException::class.java) { WebsiteNewsFeed.parse("""{"success":true}""".reader()) }
    }

    @Test
    fun bookContainsOnlyShortCopyAndTheClickableOfficialPost() {
        val article = article("live", "Announcement").replace("Live now.", "🪙".repeat(220))
        val post = WebsiteNewsFeed.parse(feed(article).reader()).single()
        assertTrue(post.summary.codePointCount(0, post.summary.length) <= 180)
        assertFalse(post.summary.contains("external.example"))
        val pages = WebsiteAnnouncementBook.pages(post)
        val plain = PlainTextComponentSerializer.plainText()
        assertTrue(plain.serialize(pages.first()).contains("News live"))
        val link = pages[1].children().mapNotNull { it.clickEvent() }.single()
        assertEquals(ClickEvent.Action.OPEN_URL, link.action())
        val officialUrl = "https://enthusia.info/news/live"
        assertEquals(ClickEvent.openUrl(officialUrl), link)
        assertTrue(plain.serialize(pages[1]).contains(officialUrl))
        val singlePage = WebsiteAnnouncementBook.pages(post, 1).single()
        assertEquals(link, singlePage.children().mapNotNull { it.clickEvent() }.single())
        assertEquals("Simple follow-up", WebsiteBookCopy.excerpt("", "# Details\n- Simple follow-up\n![cover](https://bad.example)"))
    }

    @Test
    fun normalAudienceSnapshotsOverlapOnlyOnceAndCanIncludeUnnamedKnownAccounts() {
        val original = UUID.randomUUID()
        val returning = Mockito.mock(OfflinePlayer::class.java)
        val unnamed = Mockito.mock(OfflinePlayer::class.java)
        val live = Mockito.mock(Player::class.java)
        val unnamedId = UUID.randomUUID()
        Mockito.`when`(returning.uniqueId).thenReturn(original)
        Mockito.`when`(returning.name).thenReturn("Previous")
        Mockito.`when`(unnamed.uniqueId).thenReturn(unnamedId)
        Mockito.`when`(live.uniqueId).thenReturn(original)
        Mockito.`when`(live.name).thenReturn("Present")
        Mockito.mockStatic(Bukkit::class.java).use { bukkit ->
            bukkit.`when`<Array<OfflinePlayer>> { Bukkit.getOfflinePlayers() }.thenReturn(arrayOf(returning, unnamed))
            bukkit.`when`<Collection<Player>> { Bukkit.getOnlinePlayers() }.thenReturn(listOf(live))
            assertEquals(mapOf(original to "Present"), AnnouncementAudience.snapshot())
            assertEquals(mapOf(original to "Present", unnamedId to "Unknown player"), AnnouncementAudience.snapshot(true))
        }
    }

    @Test
    fun durableAnnouncementsCoverBothPlayersThenStayDedupedOnEditRetryAndRestart() {
        val one = UUID.randomUUID()
        val two = UUID.randomUUID()
        val audience = mapOf(one to "Online", two to "Offline")
        val path = temporary.resolve("mail.db")
        val releases = linkedMapOf("announcement" to byteArrayOf(1), "changelog" to byteArrayOf(2), "event" to null)
        withRepository(path) { repo ->
            assertEquals(emptySet<String>(), repo.unseenWebsitePublications(emptyList()).join())
            assertThrows(CompletionException::class.java) { repo.publishWebsiteAnnouncements(audience, releases).join() }
            assertEquals(emptySet<String>(), repo.unseenWebsitePublications(listOf("old", "previous-event")).join())
            assertEquals(setOf("announcement", "changelog", "event"), repo.unseenWebsitePublications(releases.keys.toList()).join())
            assertTrue(repo.listInbox(one, MailType.ANNOUNCEMENT).join().isEmpty())
            val first = repo.publishWebsiteAnnouncements(audience, releases)
            val retry = repo.publishWebsiteAnnouncements(audience, releases)
            assertEquals(4, first.join())
            assertEquals(0, retry.join())
        }
        withRepository(path) { repo ->
            assertEquals(emptySet<String>(), repo.unseenWebsitePublications(listOf("old", "previous-event") + releases.keys).join())
            assertEquals(0, repo.publishWebsiteAnnouncements(audience, mapOf("announcement" to byteArrayOf(3))).join())
            for ((uuid, name) in audience) {
                val mail = repo.listInbox(uuid, MailType.ANNOUNCEMENT).join()
                assertEquals(2, mail.size)
                assertTrue(mail.all { it.unread && it.recipientName == name && it.sender == null && it.senderName == "Enthusia Website" })
                assertEquals(setOf<Byte>(1, 2), mail.map { repo.get(it.id).join()!!.payload.single() }.toSet())
                assertEquals(2, repo.pendingMail(uuid).join().announcements())
            }
        }
    }

    @Test
    fun aPartialDatabaseFailureRollsBackAllPlayerRowsAndKeepsThePublicationRetryable() {
        val path = temporary.resolve("rollback.db")
        val player = UUID.randomUUID()
        val rejected = UUID.randomUUID()
        val audience = mapOf(player to "Good", rejected to "Rejected")
        val payload = mapOf("launch" to byteArrayOf(1))
        withRepository(path) { repo ->
            repo.unseenWebsitePublications(listOf("prior")).join()
            DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath()).use { connection ->
                connection.createStatement().use { sql ->
                    sql.execute("CREATE TRIGGER fixture_reject_mail BEFORE INSERT ON mail " +
                        "WHEN EXISTS (SELECT 1 FROM mail WHERE sender_name='Enthusia Website') " +
                        "BEGIN SELECT RAISE(ABORT, 'fixture'); END")
                    assertThrows(CompletionException::class.java) { repo.publishWebsiteAnnouncements(audience, payload).join() }
                    assertTrue(repo.listInbox(player, MailType.ANNOUNCEMENT).join().isEmpty())
                    assertTrue(repo.listInbox(rejected, MailType.ANNOUNCEMENT).join().isEmpty())
                    assertEquals(setOf("launch"), repo.unseenWebsitePublications(listOf("prior", "launch")).join())
                    sql.execute("DROP TRIGGER fixture_reject_mail")
                }
            }
            assertEquals(2, repo.publishWebsiteAnnouncements(audience, payload).join())
            assertEquals(0, repo.publishWebsiteAnnouncements(audience, payload).join())
        }
    }

    private inline fun withRepository(path: Path, check: (MailRepository) -> Unit) {
        val repository = MailRepository(null, path.toFile(), 5000)
        try {
            repository.initialize().join()
            check(repository)
        } finally {
            repository.close()
        }
    }
    private fun feed(vararg entries: String) = "{\"items\":[" + entries.joinToString(",") + "]}"
    private fun article(slug: String, category: String, second: Int = 1) =
        """{"kind":"news","slug":"$slug","title":"News $slug","category":"$category","updatedAt":"2026-12-11T10:01:0$second.000Z","body":"# Details\n- **Live now.** [Read more.](https://external.example)\n![poster](/assets/poster.png)","target":"https://external.example"}"""
}
