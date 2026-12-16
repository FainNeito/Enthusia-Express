package io.enthusia.express;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import io.enthusia.express.infrastructure.db.DeliveryAcknowledgments;

import static org.mockito.Mockito.*;

import io.enthusia.express.infrastructure.db.MailRepository;
import io.enthusia.express.infrastructure.gui.MailboxService;
import io.enthusia.express.infrastructure.hook.CombatLogXHook;
import io.enthusia.express.infrastructure.hook.MovementLease;
import io.enthusia.express.infrastructure.hook.MovementLocks;
import io.enthusia.express.domain.*;
import io.enthusia.express.infrastructure.mail.*;
import io.enthusia.express.infrastructure.util.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.*;
import org.mockito.*;

class MailboxServiceTest {
  JavaPlugin plugin;
  MailRepository repository;
  CombatLogXHook combat;
  MainThread main;
  MovementLocks movementLocks;
  MovementLease movementLease;
  Player player;
  PlayerInventory inventory;
  Inventory top;
  InventoryView view;
  MailboxService service;
  SoundFeedback sounds;
  UUID id;
  MockedStatic<Bukkit> bukkit;
  MockedStatic<ItemCodec> codec;
  MockedConstruction<ItemStack> icons;
  List<Runnable> callbacks;

  /** The shared queue is accessible to anyone holding the manager permission. */
  @Test
  void mapartInboxUsesPermissionNotConfiguredUuid() {
    when(repository.listMapart(0, false)).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.openMapart(player, false);
    verify(repository).listMapart(0, false);
  }

  @Test
  void switchingFromMapartIntakeOpensPersonalInboxInventory() {
    when(repository.listMapart(0, false)).thenReturn(CompletableFuture.completedFuture(List.of()));
    when(repository.listInbox(id, MailType.PACKAGE, 0))
        .thenReturn(CompletableFuture.completedFuture(List.of()));
    service.openMapart(player, false);
    service.open(player, MailType.PACKAGE);
    bukkit.verify(() -> Bukkit.createInventory(isNull(), eq(54), eq("§6Mapart • Intake")));
    bukkit.verify(() -> Bukkit.createInventory(isNull(), eq(54), eq("§6Enthusia Express §8• §fInbox")));
    verify(player, times(2)).openInventory(any(Inventory.class));
  }

  /** Claimed and acknowledged maps can be marked processed once from the separate manager inbox. */
  @Test
  void mapartManagerMarksDeliveredSubmissionProcessed() {
    var mail = new MailRecord(71, UUID.randomUUID(), "Artist", id, "Manager", MailType.PACKAGE,
        MailStatus.CLAIMED, new byte[] {1}, 1, 1, 1, false, false);
    var entry = new MapartSubmission(mail, 17, "Village", 1, null, false, null);
    when(repository.listMapart(0, false)).thenReturn(CompletableFuture.completedFuture(List.of(entry)));
    when(repository.getMapart(71)).thenReturn(CompletableFuture.completedFuture(entry));
    when(repository.markMapartProcessed(71, id)).thenReturn(CompletableFuture.completedFuture(true));
    service.openMapart(player, false);
    drain();
    service.click(player, 18);
    drain();
    verify(repository).markMapartProcessed(71, id);
    verify(inventory, never()).addItem(any(ItemStack.class));
  }

  /** Losing manager permission after the page loads blocks a stale click from reaching a claim. */
  @Test
  void mapartPermissionRevocationBlocksClaim() {
    var mail = record(MailType.PACKAGE);
    var entry = new MapartSubmission(mail, 12, "Village", 1, null, false, null);
    when(repository.listMapart(0, false)).thenReturn(CompletableFuture.completedFuture(List.of(entry)));
    service.openMapart(player, false);
    drain();
    when(player.hasPermission("enthusiaexpress.mapart.manage")).thenReturn(false);
    service.click(player, 18);
    verify(repository, never()).getMapart(anyLong());
    verify(repository, never()).claim(any(MailRecord.class));
    verify(repository, never()).claimMapart(any(MailRecord.class), any(), anyString());
  }

  /** Optional Nexo title glyphs can replace the plain mailbox title. */
  @Test
  void configuredNexoTitleIsUsedWhenAvailable() {
    when(player.hasResourcePack()).thenReturn(true);
    plugin.getConfig().set("gui.nexo.enabled", true);
    plugin.getConfig().set("gui.nexo.titles.mailbox", "<glyph:mail_menu>");
    PluginManager manager = mock(PluginManager.class);
    Plugin nexo = mock(Plugin.class);
    when(nexo.isEnabled()).thenReturn(true);
    when(manager.getPlugin("Nexo")).thenReturn(nexo);
    bukkit.when(Bukkit::getPluginManager).thenReturn(manager);
    when(repository.listInbox(any(), any(), anyInt())).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.open(player, MailType.PACKAGE);
    bukkit.verify(() -> Bukkit.createInventory(isNull(), eq(54), eq("<glyph:mail_menu> §8• §fInbox")));
  }

  /** History cannot claim packages, even though the viewer owns the sender record. */
  @Test
  void sentPackagesAreReadOnlyAndNavigationKeepsSentMode() {
    MailRecord sent = sentRecord(MailType.PACKAGE);
    when(repository.listSent(id, MailType.PACKAGE, 0)).thenReturn(CompletableFuture.completedFuture(
        List.of(new SentMailRecord(sent, "Recipient", false))));
    when(repository.listSent(id, MailType.LETTER, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.openSent(player, MailType.PACKAGE);
    drain();
    clearInvocations(repository, player);
    service.click(player, 18);
    verifyNoInteractions(repository);
    verify(inventory, never()).addItem(any(ItemStack.class));
    service.click(player, 4);
    verify(repository).listSent(id, MailType.LETTER, 0);
    verify(player, never()).openInventory(any(Inventory.class));
  }

  /** Reading a sent letter must not alter its recipient's unread state. */
  @Test
  void sentLettersOpenWithoutMarkingRecipientCopyRead() {
    MailRecord sent = sentRecord(MailType.LETTER);
    ItemStack book = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(sent.payload())).thenReturn(book);
    when(repository.listSent(id, MailType.LETTER, 0)).thenReturn(CompletableFuture.completedFuture(
        List.of(new SentMailRecord(sent, "Recipient", false))));
    service.openSent(player, MailType.LETTER);
    drain();
    clearInvocations(repository);
    when(repository.get(sent.id())).thenReturn(CompletableFuture.completedFuture(sent));
    service.click(player, 18);
    drain();
    verify(player).openBook(book);
    verify(repository).get(sent.id());
    verifyNoMoreInteractions(repository);
  }

  /** Sent permission is rechecked before showing a history page. */
  @Test
  void sentHistoryRequiresPermission() {
    when(player.hasPermission("enthusiaexpress.sent")).thenReturn(false);
    service.openSent(player, MailType.PACKAGE);
    verifyNoInteractions(repository);
  }

  private MailRecord sentRecord(MailType type) {
    return new MailRecord(1, id, "Sender", UUID.randomUUID(), "Recipient", type, MailStatus.UNCLAIMED,
        new byte[] {1}, 2, 1, 1, true, false);
  }

  /** The current category is explicitly marked instead of relying on a long title. */
  @Test
  void selectedCategoryHasAnExplicitLabel() {
    when(repository.listInbox(any(), any(), anyInt())).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.open(player, MailType.PACKAGE);
    var selected = ArgumentCaptor.forClass(ItemStack.class);
    verify(top, times(2)).setItem(eq(1), selected.capture());
    verify(selected.getAllValues().getLast().getItemMeta()).setDisplayName("§a▶ Packages");
  }

  /** Empty pages use a centered in-menu state instead of adding a chat error. */
  @Test
  void emptyPageUsesCenteredMailboxState() {
    when(repository.listInbox(id, MailType.LETTER, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.open(player, MailType.LETTER);
    drain();
    verifyEmptyCard("No Letters Here", "letters");
  }

  @Test
  void emptySentPageKeepsItsCategoryAndDirection() {
    when(repository.listSent(id, MailType.ANNOUNCEMENT, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.openSent(player, MailType.ANNOUNCEMENT);
    drain();
    verifyEmptyCard("No Sent Announcements Here", "announcements");
  }

  private void verifyEmptyCard(String heading, String category) {
    var card = ArgumentCaptor.forClass(ItemStack.class);
    verify(top).setItem(eq(31), card.capture());
    var meta = card.getValue().getItemMeta();
    verify(meta).displayName(Component.text(heading, TextColor.color(0xEDC330)));
    verify(meta).lore(List.of(
        Component.text("There is no " + category + " mail on page 1.", TextColor.color(0xFFF6E0)),
        Component.text("Try another category or page.", TextColor.color(0xFFF6E0))));
    verify(card.getValue()).setItemMeta(meta);
    verify(player, never()).sendMessage(contains("No mail on this page"));
    clearInvocations(repository);
    service.click(player, 31);
    verifyNoInteractions(repository);
  }

  /** Inbox and sent history use distinct titles while category changes keep the same window. */
  @Test
  void directionSwitchUpdatesMailboxTitle() {
    when(repository.listInbox(id, MailType.PACKAGE, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
    when(repository.listSent(id, MailType.PACKAGE, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.open(player, MailType.PACKAGE);
    service.click(player, 47);
    bukkit.verify(() -> Bukkit.createInventory(isNull(), eq(54), eq("§6Enthusia Express §8• §fInbox")));
    bukkit.verify(() -> Bukkit.createInventory(isNull(), eq(54), eq("§6Enthusia Express §8• §fSent Mail")));
  }

  /** Navigation must not close or reopen the active inventory. */
  @Test
  void navigationKeepsTheSameInventoryOpen() {
    when(repository.listInbox(any(), any(), anyInt())).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.open(player, MailType.PACKAGE);
    clearInvocations(player);
    service.click(player, 4);
    verify(player, never()).closeInventory();
    verify(player, never()).openInventory(any(Inventory.class));
    verify(top).clear();
  }

  /** Repeated navigation retains only the latest desired page behind one active lookup. */
  @Test void pendingNavigationCoalescesToLatestView() {
    var pending = new CompletableFuture<List<MailRecord>>();
    when(repository.listInbox(id, MailType.PACKAGE, 0)).thenReturn(pending);
    when(repository.listInbox(id, MailType.LETTER, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.open(player, MailType.PACKAGE);
    for (int i = 0; i < 200; i++) service.click(player, i % 2 == 0 ? 1 : 4);
    verify(repository, times(1)).listInbox(any(), any(), anyInt());
    pending.complete(List.of());
    drain();
    service.loadPendingPages();
    drain();
    verify(repository).listInbox(id, MailType.LETTER, 0);
    verify(repository, times(2)).listInbox(any(), any(), anyInt());
  }

  @SuppressWarnings("unchecked")
  @BeforeEach
  void setup() {
    plugin = mock(JavaPlugin.class);
    repository = mock(MailRepository.class);
    combat = mock(CombatLogXHook.class);
    main = mock(MainThread.class);
    movementLocks = mock(MovementLocks.class);
    movementLease = mock(MovementLease.class);
    when(plugin.getConfig()).thenReturn(new YamlConfiguration());
    when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
    player = mock(Player.class);
    id = UUID.randomUUID();
    when(player.getUniqueId()).thenReturn(id);
    when(player.isOnline()).thenReturn(true);
    when(movementLocks.acquire(id)).thenReturn(movementLease);
    when(movementLease.ensureOwned()).thenReturn(true);
    when(repository.confirmDelivery(anyLong(), any())).thenReturn(CompletableFuture.completedFuture(true));
    when(player.hasPermission(anyString())).thenReturn(true);
    when(combat.mayUseMail(player)).thenReturn(true);
    inventory = mock(PlayerInventory.class);
    when(player.getInventory()).thenReturn(inventory);
    when(inventory.firstEmpty()).thenReturn(0);
    when(inventory.getStorageContents()).thenReturn(new ItemStack[36]);
    top = mock(Inventory.class);
    view = mock(InventoryView.class);
    when(player.getOpenInventory()).thenReturn(view);
    when(view.getTopInventory()).thenReturn(top);
    bukkit = mockStatic(Bukkit.class);
    bukkit.when(() -> Bukkit.createInventory(isNull(), eq(54), anyString())).thenReturn(top);
    codec = mockStatic(ItemCodec.class);
    icons =
        mockConstruction(
            ItemStack.class,
            (item, context) -> when(item.getItemMeta()).thenReturn(mock(ItemMeta.class)));
    callbacks = new ArrayList<>();
    doAnswer(
            invocation -> {
              CompletableFuture<Object> future = invocation.getArgument(0);
              BiConsumer<Object, Throwable> consumer = invocation.getArgument(1);
              future.whenComplete(
                  (value, error) -> callbacks.add(() -> consumer.accept(value, error)));
              return null;
            })
        .when(main)
        .complete(any(), any());
    sounds = mock(SoundFeedback.class);
    service = new MailboxService(plugin, repository, combat, main, sounds, null, movementLocks);
  }

  void drain() {
    while (!callbacks.isEmpty()) callbacks.removeFirst().run();
  }

  /** An interrupted delivery delegates compensation to the durable journal. */
  @Test void undeliveredClaimIsJournaledBeforeReleasingPlayerGuard() {
    var journal = mock(DeliveryAcknowledgments.class);
    service = new MailboxService(plugin, repository, combat, main, sounds, journal, movementLocks);
    var record = record(MailType.PACKAGE);
    var stack = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    var claim = new CompletableFuture<Boolean>();
    when(repository.claim(record)).thenReturn(claim);
    when(journal.restore(record)).thenReturn(CompletableFuture.completedFuture(false));
    open(record);
    service.click(player, 18);
    drain();
    when(player.isOnline()).thenReturn(false);
    claim.complete(true);
    drain();
    verify(journal).restore(record);
    verify(journal, never()).record(anyLong(), any());
    verify(repository, never()).restoreClaim(any());
    verify(inventory, never()).addItem(any(ItemStack.class));
  }

  /** Closing during a pending lookup removes the coalesced request without another query. */
  @Test void closedPendingNavigationDoesNotLoadAnotherPage() {
    var pending = new CompletableFuture<List<MailRecord>>();
    when(repository.listInbox(id, MailType.PACKAGE, 0)).thenReturn(pending);
    service.open(player, MailType.PACKAGE);
    service.click(player, 4);
    service.close(player, top);
    pending.complete(List.of());
    drain();
    service.loadPendingPages();
    verify(repository, times(1)).listInbox(any(), any(), anyInt());
  }

  /** Package previews never deserialize retained container data on the server thread. */
  @Test void packagePreviewNeverDecodesCargo() {
    open(record(MailType.PACKAGE));
    codec.verifyNoInteractions();
  }

  MailRecord record(MailType type) {
    return new MailRecord(
        1,
        UUID.randomUUID(),
        "Sender",
        id,
        "Recipient",
        type,
        MailStatus.UNCLAIMED,
        new byte[] {1},
        1,
        1,
        1,
        true,
        false);
  }

  void open(MailRecord record) {
    when(repository.listInbox(id, record.type(), 0))
        .thenReturn(CompletableFuture.completedFuture(List.of(record)));
    when(repository.get(1)).thenReturn(CompletableFuture.completedFuture(record));
    service.open(player, record.type());
    drain();
  }

  @AfterEach
  void cleanup() {
    icons.close();
    codec.close();
    bukkit.close();
  }

  /** Verifies that delivered package queues receipt after inventory and never restores it. */
  @Test
  void deliveredPackageQueuesReceiptAfterInventoryAndNeverRestoresIt() {
    var journal = mock(DeliveryAcknowledgments.class);
    when(journal.record(1, id)).thenReturn(CompletableFuture.completedFuture(null));
    service = new MailboxService(plugin, repository, combat, main, sounds, journal, movementLocks);
    MailRecord record = record(MailType.PACKAGE);
    ItemStack stack = mock(ItemStack.class);
    when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class));
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    when(repository.claim(record)).thenReturn(CompletableFuture.completedFuture(true));
    when(inventory.addItem(stack)).thenReturn(new HashMap<>());
    open(record);
    service.click(player, 18);
    drain();
    var order = inOrder(inventory, journal);
    order.verify(inventory).addItem(stack);
    order.verify(journal).record(1, id);
    verify(repository, never()).restoreClaim(any());
    verify(repository, never()).confirmDelivery(anyLong(), any());
  }

  /** Verifies that letters open as books and persist read without claiming. */
  @Test
  void lettersOpenAsBooksAndPersistReadWithoutClaiming() {
    MailRecord record = record(MailType.LETTER);
    ItemStack book = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(book);
    when(repository.markRead(1, id)).thenReturn(CompletableFuture.completedFuture(true));
    open(record);
    service.click(player, 18);
    drain();
    verify(player).openBook(book);
    verify(repository).markRead(1, id);
    verify(repository, never()).claim(any(MailRecord.class));
    verify(sounds).play(player, SoundFeedback.Cue.LETTER_OPEN);
  }

  /** Right-click marks text mail read without decoding, opening, or claiming its payload. */
  @Test
  void rightClickMarksLettersAndAnnouncementsReadWithoutOpening() {
    for (MailType type : List.of(MailType.LETTER, MailType.ANNOUNCEMENT)) {
      clearInvocations(repository, player);
      MailRecord record = record(type);
      when(repository.markRead(1, id)).thenReturn(CompletableFuture.completedFuture(true));
      open(record);
      service.click(player, 18, true);
      drain();
      verify(repository).markRead(1, id);
      verify(repository, never()).claim(any(MailRecord.class));
      verify(player, never()).openBook(any(ItemStack.class));
      codec.verifyNoInteractions();
    }
  }

  /** A single inbox button clears all text mail while the current page stays open. */
  @Test
  void bulkReadButtonWorksInEitherTextCategory() {
    for (MailType type : List.of(MailType.LETTER, MailType.ANNOUNCEMENT)) {
      clearInvocations(repository, player);
      when(repository.listInbox(id, type, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
      when(repository.markAllTextRead(id)).thenReturn(CompletableFuture.completedFuture(3));
      service.open(player, type);
      drain();
      service.click(player, 50);
      drain();
      verify(repository).markAllTextRead(id);
      verify(player).sendMessage("§aMarked 3 text messages as read.");
      verify(repository, never()).markRead(anyLong(), any());
      verify(player, never()).openBook(any(ItemStack.class));
    }
  }

  /** Repeated clicks cannot queue duplicate bulk writes, and packages have no bulk action. */
  @Test
  void bulkReadRejectsDuplicateAndPackageClicks() {
    var pending = new CompletableFuture<Integer>();
    when(repository.listInbox(id, MailType.LETTER, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
    when(repository.markAllTextRead(id)).thenReturn(pending);
    service.open(player, MailType.LETTER);
    drain();
    service.click(player, 50);
    service.click(player, 50);
    verify(repository, times(1)).markAllTextRead(id);
    pending.complete(1);
    drain();
    when(repository.listInbox(id, MailType.PACKAGE, 0)).thenReturn(CompletableFuture.completedFuture(List.of()));
    service.open(player, MailType.PACKAGE);
    drain();
    clearInvocations(repository);
    service.click(player, 50);
    verifyNoInteractions(repository);
  }

  /** Right-click never claims a package or changes the recipient's sent-history copy. */
  @Test
  void rightClickIgnoresPackagesAndSentHistory() {
    open(record(MailType.PACKAGE));
    clearInvocations(repository);
    service.click(player, 18, true);
    verifyNoInteractions(repository);
    when(repository.listSent(id, MailType.LETTER, 0))
        .thenReturn(CompletableFuture.completedFuture(List.of()));
    service.openSent(player, MailType.LETTER);
    service.click(player, 18, true);
    verify(repository, never()).markRead(anyLong(), any());
  }

  /** A lookup returning a row no longer owned by the player cannot mark it read. */
  @Test
  void rightClickRechecksRecipientOwnership() {
    MailRecord visible = record(MailType.LETTER);
    open(visible);
    MailRecord transferred = new MailRecord(visible.id(), visible.sender(), visible.senderName(),
        UUID.randomUUID(), "Other", visible.type(), visible.status(), visible.payload(),
        visible.packedItemCount(), visible.createdAt(), visible.updatedAt(), true, false);
    when(repository.get(visible.id())).thenReturn(CompletableFuture.completedFuture(transferred));
    service.click(player, 18, true);
    drain();
    verify(repository, never()).markRead(anyLong(), any());
  }

  /** Verifies that rejected read does not produce success sound. */
  @Test
  void rejectedReadDoesNotProduceSuccessSound() {
    MailRecord record = record(MailType.LETTER);
    ItemStack book = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(book);
    when(repository.markRead(1, id)).thenReturn(CompletableFuture.completedFuture(false));
    open(record);
    service.click(player, 18);
    drain();
    verify(player).openBook(book);
    verifyNoInteractions(sounds);
  }

  /** Verifies that successful package delivery produces claim sound. */
  @Test
  void successfulPackageDeliveryProducesClaimSound() {
    MailRecord record = record(MailType.PACKAGE);
    ItemStack stack = mock(ItemStack.class);
    when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class));
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    when(repository.claim(record)).thenReturn(CompletableFuture.completedFuture(true));
    when(inventory.addItem(stack)).thenReturn(new HashMap<>());
    open(record);
    service.click(player, 18);
    drain();
    verify(sounds).play(player, SoundFeedback.Cue.PACKAGE_CLAIM);
    verify(repository).confirmDelivery(1, id);
  }

  /** Verifies that failed claim produces no success sound. */
  @Test
  void failedClaimProducesNoSuccessSound() {
    MailRecord record = record(MailType.PACKAGE);
    ItemStack stack = mock(ItemStack.class);
    when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class));
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    when(repository.claim(record)).thenReturn(CompletableFuture.completedFuture(false));
    open(record);
    service.click(player, 18);
    drain();
    verifyNoInteractions(sounds);
    verify(inventory, never()).addItem(any(ItemStack.class));
  }

  /** A Staff/Currency movement lease blocks package reservation before SQLite changes state. */
  @Test
  void movementLockBlocksClaimBeforeReservation() {
    MailRecord record = record(MailType.PACKAGE);
    ItemStack stack = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    when(movementLocks.acquire(id)).thenReturn(null);
    open(record);
    service.click(player, 18);
    drain();
    verify(repository, never()).claim(any(MailRecord.class));
    verify(inventory, never()).addItem(any(ItemStack.class));
  }

  /** A claim owns the Currency movement lease until the package is visible in player inventory. */
  @Test
  void movementLeaseCoversAsyncClaimDelivery() {
    MailRecord record = record(MailType.PACKAGE);
    ItemStack stack = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    var claim = new CompletableFuture<Boolean>();
    when(repository.claim(record)).thenReturn(claim);
    when(inventory.addItem(stack)).thenReturn(new HashMap<>());
    open(record);
    service.click(player, 18);
    drain();
    verify(movementLease, never()).close();
    claim.complete(true);
    drain();
    var order = inOrder(movementLease, inventory);
    order.verify(movementLease).ensureOwned();
    order.verify(inventory).addItem(stack);
    order.verify(movementLease).close();
  }

  /** A Bukkit delivery exception rolls inventory back before the database claim is restored. */
  @Test
  void inventoryDeliveryFailureRollsBackBeforeRestoringClaim() {
    MailRecord record = record(MailType.PACKAGE);
    ItemStack stack = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    when(repository.claim(record)).thenReturn(CompletableFuture.completedFuture(true));
    when(repository.restoreClaim(record)).thenReturn(CompletableFuture.completedFuture(true));
    when(inventory.addItem(stack)).thenThrow(new IllegalStateException("delivery failed"));
    open(record);
    service.click(player, 18);
    drain();
    var order = inOrder(inventory, repository);
    order.verify(inventory).setStorageContents(any(ItemStack[].class));
    order.verify(repository).restoreClaim(record);
    verify(repository, never()).confirmDelivery(anyLong(), any());
    verifyNoInteractions(sounds);
  }

  /** If inventory rollback itself fails, the database claim stays held instead of risking duplication. */
  @Test void failedDeliveryAndRollbackSaveNeverReopensTheClaim() {
    var record = record(MailType.PACKAGE);
    var stack = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    when(repository.claim(record)).thenReturn(CompletableFuture.completedFuture(true));
    when(inventory.addItem(stack)).thenReturn(new HashMap<>());
    doThrow(new IllegalStateException("save failed")).when(player).saveData();
    open(record);
    service.click(player, 18);
    drain();
    verify(player, times(2)).saveData();
    verify(repository, never()).restoreClaim(any(MailRecord.class));
    verify(repository, never()).confirmDelivery(anyLong(), any());
  }

  @Test
  void inventoryRollbackFailureLeavesClaimHeldForReview() {
    MailRecord record = record(MailType.PACKAGE);
    ItemStack stack = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    when(repository.claim(record)).thenReturn(CompletableFuture.completedFuture(true));
    when(inventory.addItem(stack)).thenThrow(new IllegalStateException("delivery failed"));
    doThrow(new IllegalStateException("rollback failed")).when(inventory).setStorageContents(any(ItemStack[].class));
    open(record);
    service.click(player, 18);
    drain();
    verify(repository, never()).restoreClaim(any(MailRecord.class));
    verify(repository, never()).confirmDelivery(anyLong(), any());
    verifyNoInteractions(sounds);
  }

  /** Verifies that announcements use the same book reader. */
  @Test
  void announcementsUseTheSameBookReader() {
    MailRecord record = record(MailType.ANNOUNCEMENT);
    ItemStack book = mock(ItemStack.class);
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(book);
    when(repository.markRead(1, id)).thenReturn(CompletableFuture.completedFuture(true));
    open(record);
    service.click(player, 18);
    drain();
    verify(player).openBook(book);
  }

  /** Verifies that disconnect during claim restores instead of losing package. */
  @Test
  void disconnectDuringClaimRestoresInsteadOfLosingPackage() {
    MailRecord record = record(MailType.PACKAGE);
    ItemStack stack = mock(ItemStack.class);
    when(stack.getItemMeta()).thenReturn(mock(ItemMeta.class));
    codec.when(() -> ItemCodec.decode(record.payload())).thenReturn(stack);
    CompletableFuture<Boolean> claim = new CompletableFuture<>();
    when(repository.claim(record)).thenReturn(claim);
    when(repository.restoreClaim(record)).thenReturn(CompletableFuture.completedFuture(true));
    open(record);
    service.click(player, 18);
    drain();
    when(player.isOnline()).thenReturn(false);
    claim.complete(true);
    drain();
    verify(repository).restoreClaim(record);
    verify(inventory, never()).addItem(any(ItemStack.class));
  }

  /** Verifies that combat starting during read prevents opening book. */
  @Test
  void combatStartingDuringReadPreventsOpeningBook() {
    MailRecord record = record(MailType.LETTER);
    open(record);
    service.click(player, 18);
    when(combat.mayUseMail(player)).thenReturn(false);
    drain();
    verify(player, never()).openBook(any(ItemStack.class));
    verify(repository, never()).markRead(anyLong(), any());
  }

  /** Verifies that closing inbox before load prevents stale result rendering. */
  @Test
  void closingInboxBeforeLoadPreventsStaleResultRendering() {
    CompletableFuture<List<MailRecord>> load = new CompletableFuture<>();
    when(repository.listInbox(id, MailType.LETTER, 0)).thenReturn(load);
    service.open(player, MailType.LETTER);
    service.close(player, top);
    load.complete(List.of(record(MailType.LETTER)));
    drain();
    verify(top, never()).setItem(eq(18), any());
  }
}
