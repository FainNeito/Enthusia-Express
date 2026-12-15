// Recovery and integration boundaries retain explicit thread and failure documentation.
@file:Suppress("CommentOverPrivateFunction")

package io.enthusia.express.infrastructure

import io.enthusia.express.infrastructure.command.MailCommand
import io.enthusia.express.infrastructure.db.DeliveryAcknowledgments
import io.enthusia.express.infrastructure.db.MailRepository
import io.enthusia.express.infrastructure.gui.GuiListener
import io.enthusia.express.infrastructure.gui.MailboxService
import io.enthusia.express.infrastructure.gui.ShippingService
import io.enthusia.express.infrastructure.hook.CombatLogXHook
import io.enthusia.express.infrastructure.hook.EnthusiaCurrencyMovementLocks
import io.enthusia.express.infrastructure.mail.BookMailService
import io.enthusia.express.infrastructure.mail.ExpirationService
import io.enthusia.express.infrastructure.mail.JoinNotificationService
import io.enthusia.express.infrastructure.mail.WebsiteAnnouncementPoller
import io.enthusia.express.infrastructure.util.ConfigValidation
import io.enthusia.express.infrastructure.util.MainThread
import io.enthusia.express.infrastructure.util.SoundFeedback
import java.io.File
import org.bukkit.Bukkit
import org.bukkit.plugin.java.JavaPlugin

class EnthusiaExpressPlugin : JavaPlugin() {
    private var main: MainThread? = null
    private var repository: MailRepository? = null
    private var shippingService: ShippingService? = null
    private var mailboxService: MailboxService? = null
    private var museumMenus: io.enthusia.express.infrastructure.gui.MuseumMenus? = null
    private var museumNoticeTask: org.bukkit.scheduler.BukkitTask? = null
    private var expirationService: ExpirationService? = null
    private var websiteAnnouncementPoller: WebsiteAnnouncementPoller? = null
    private var acknowledgments: DeliveryAcknowledgments? = null
    private var movementLocks: EnthusiaCurrencyMovementLocks? = null
    private var compensationTask: org.bukkit.scheduler.BukkitTask? = null
    private var mailboxTask: org.bukkit.scheduler.BukkitTask? = null
    private var acknowledgmentTask: org.bukkit.scheduler.BukkitTask? = null
    private var toastTask: org.bukkit.scheduler.BukkitTask? = null
    private var toastService: io.enthusia.express.infrastructure.mail.MailToastService? = null
    private var toastRenderer: io.enthusia.express.infrastructure.hook.NativeMailToast? = null

    /** Initialize storage, completion dispatch and optional integrations, then register mail commands and listeners. */
    override fun onEnable() {
        saveDefaultConfig()
        ConfigValidation.validate(config)
        val main = MainThread(this).also { this.main = it }
        val repository = MailRepository(this, File(dataFolder, "mail.db")).also { this.repository = it }
        repository.initialize().join()
        val acknowledgments = DeliveryAcknowledgments(dataFolder.toPath().resolve("delivery-receipts"), repository, logger)
            .also { this.acknowledgments = it }
        startReceiptRetries(main, acknowledgments)
        val sounds = SoundFeedback(this).also { it.validate() }
        val combatHook = CombatLogXHook(this)
        val movementLocks = EnthusiaCurrencyMovementLocks(this).also {
            this.movementLocks = it
            it.bindIfPresent()
        }
        val shipping = ShippingService(this, repository, combatHook, main, sounds, movementLocks).also { shippingService = it }
        compensationTask = Bukkit.getScheduler().runTaskTimer(this, Runnable { shipping.retryCompensations() }, 1L, 100L)
        val mailbox = MailboxService(this, repository, combatHook, main, sounds, acknowledgments, movementLocks).also { mailboxService = it }
        mailboxTask = Bukkit.getScheduler().runTaskTimer(this, Runnable { mailbox.loadPendingPages() }, 1L, 1L)
        val expiration = ExpirationService(this, repository).also { expirationService = it }
        val museum=io.enthusia.express.infrastructure.gui.MuseumMenus(this,repository,main,combatHook,shipping,mailbox).also { museumMenus=it }
        mailbox.museumDetails={ player,id -> museum.detail(player,id) }
        val museumNotices=io.enthusia.express.infrastructure.mail.MuseumNotifications(this,repository,main)
        museumNoticeTask=Bukkit.getScheduler().runTaskTimer(this,Runnable { museumNotices.poll() },40L,100L)
        Bukkit.getPluginManager().registerEvents(museum.listener,this)
        Bukkit.getPluginManager().registerEvents(museum.previewListener,this)
        Bukkit.getPluginManager().registerEvents(museum.previewInteractionListener,this)
        val command = MailCommand(this, shipping, mailbox, combatHook, BookMailService(this, repository, combatHook, main, sounds), main,
            io.enthusia.express.infrastructure.mail.MailBlockService(this, repository, main),museum)
        getCommand("mail")!!.setExecutor(command)
        getCommand("mail")!!.tabCompleter = command
        Bukkit.getPluginManager().registerEvents(command.recipientNames, this)
        Bukkit.getPluginManager().registerEvents(GuiListener(shipping, mailbox), this)
        Bukkit.getPluginManager().registerEvents(JoinNotificationService(this, repository, main), this)
        startToasts(repository, main)
        registerEventDelivery(repository)
        // Other plugins (EnthusiaFriends Block Everywhere) block mail through this service instead of /mail block.
        Bukkit.getServicesManager().register(io.enthusia.express.application.api.MailBlockApi::class.java,
            io.enthusia.express.application.api.StoreMailBlockApi(repository), this, org.bukkit.plugin.ServicePriority.Normal)
        expiration.start()
        if (config.getBoolean("announcements.enabled", true) && config.getBoolean("announcements.website.enabled", false)) {
            websiteAnnouncementPoller = WebsiteAnnouncementPoller(this, repository, main) {
                toastService?.websiteDelivered()
            }.also { it.start() }
        }
        logger.info("Enthusia Express enabled.")
    }

    /** Expose the REQ-050 event delivery API to other plugins. */
    private fun registerEventDelivery(repository: MailRepository) {
        val material = org.bukkit.Material.matchMaterial(config.getString("api.event-package-material", "RED_SHULKER_BOX")!!)
            ?.takeIf { it.name.endsWith("SHULKER_BOX") } ?: org.bukkit.Material.RED_SHULKER_BOX
        val packager = io.enthusia.express.infrastructure.api.ShulkerEventPackager(material,
            config.getInt("mail.max-recursive-container-depth", 8))
        Bukkit.getServicesManager().register(io.enthusia.express.api.EventDelivery::class.java,
            io.enthusia.express.infrastructure.api.EventDeliveryService(repository, packager), this,
            org.bukkit.plugin.ServicePriority.Normal)
    }

    /** Wire the cosmetic arrival observer independently from mail mutations. */
    private fun startToasts(repository: MailRepository, main: MainThread) {
        if (!config.getBoolean("notifications.toast.enabled", true)) return
        val renderer = io.enthusia.express.infrastructure.hook.NativeMailToast(this).also { toastRenderer = it }
        val service = io.enthusia.express.infrastructure.mail.MailToastService(this, repository, main, renderer)
            .also { toastService = it }
        Bukkit.getPluginManager().registerEvents(service, this)
        toastTask = Bukkit.getScheduler().runTaskTimer(this, Runnable { service.tick() }, 20L, 1L)
    }

    /** Keep receipt retry scheduling separate from service construction. */
    private fun startReceiptRetries(main: MainThread, acknowledgments: DeliveryAcknowledgments) {
        val retryReceipts = Runnable {
            main.complete(acknowledgments.retry()) { _, failure ->
                if (failure != null) logger.severe("Cannot retry delivery acknowledgments: $failure")
            }
        }
        acknowledgmentTask = Bukkit.getScheduler().runTaskTimer(this, retryReceipts, 1L, 100L)
    }

    /** Stop recurring work, return open cargo, drain completions and close the receipt journal before SQLite. */
    override fun onDisable() {
        Bukkit.getServicesManager().unregisterAll(this)
        toastTask?.cancel()
        museumNoticeTask?.cancel()
        toastService?.close()
        toastRenderer?.close()
        compensationTask?.cancel()
        mailboxTask?.cancel()
        acknowledgmentTask?.cancel()
        expirationService?.stop()
        websiteAnnouncementPoller?.close()
        shippingService?.shutdown()
        museumMenus?.shutdown()
        mailboxService?.shutdown()
        main?.close()
        movementLocks?.close()
        acknowledgments?.close()
        repository?.close()
    }
}
