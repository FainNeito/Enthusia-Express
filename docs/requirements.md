# Enthusia Express requirements

## REQ-067 — Event delivery bounds and uncertain retry recovery

WHEN a package is submitted with a new event-delivery token THE SYSTEM SHALL reject a serialized package above the configured package-payload byte limit before inserting either the mail row or its token, accepting a payload exactly equal to the limit. WHEN an event-delivery retry fails validation, packaging or storage THE SYSTEM SHALL reconcile the token through the serialized repository queue and resolve an existing matching delivery to its original mail ID, including already-claimed mail. IF reconciliation proves the token absent THEN THE SYSTEM SHALL preserve the original failure and its classification; IF the lookup is unavailable or the token belongs to another recipient THEN THE SYSTEM SHALL report an uncertain failure rather than a permanent pre-storage rejection. WHILE a token is in flight THE SYSTEM SHALL share its private outcome with same-recipient callers, reject a different recipient conservatively and prevent any caller's cancellation or manual future completion from changing operation ownership. THE SYSTEM SHALL keep Bukkit item validation and packaging on the caller's server thread and retain the public EventDelivery method signature and existing schema.

## REQ-066 — Approved postal sound defaults

WHEN a mail sound setting has no explicit configured value THE SYSTEM SHALL use the approved postal profile for that setting while preserving explicit operator settings, the global sound toggle and success-only playback.

The approved defaults are package-send minecraft:block.wooden_button.click_on at volume 0.6/pitch 1.0; package-claim minecraft:entity.item.pickup at 0.5/1.0; letter-send minecraft:item.book.put at 0.6/1.1; and letter-open minecraft:item.book.page_turn at 0.5/1.0. Existing server configuration is updated only through a scoped operator change; upgrading the JAR must not overwrite it.

## REQ-065 — Legacy museum preview

WHEN an authorized viewer previews legacy artwork without a stored tile manifest THE SYSTEM SHALL derive a bounded read-only manifest from its retained map cargo without claiming, rewriting or migrating that cargo and refuse unavailable, oversized or invalid payloads before displaying a preview.

## REQ-064 — Read-only museum map preview

WHEN an authorized artist or museum reviewer previews a submission THE SYSTEM SHALL show its existing map tiles through a private temporary client display with bounded tile navigation and return controls, without claiming cargo, charging postage, changing review state or replacing real inventory items, and restore the normal display on exit, timeout, disconnect, changed permissions or combat.

## REQ-063 — Consistent Minecraft typography

WHEN the Post Office assets are generated THE SYSTEM SHALL render all baked labels with the unscaled default Minecraft bitmap font, fit those labels within their panels without covering icon slots and preserve the existing pack icon bindings and menu actions.

## REQ-062 — Reuse pack icons and preserve label clearance

WHEN the Post Office profile is generated THE SYSTEM SHALL reference the existing Enthusia Pack icon registry, retain a visible selected-category cue and reserve clear space for home-card text and the vanilla inventory label without redistributing private icon artwork.

## REQ-060 — Optional Post Office presentation

WHEN a Java player with the accepted resource pack opens an enabled Post Office menu THE SYSTEM SHALL render the approved red, gold and cream navigation with protected slot routing, explicit mail states and unchanged cargo, postage and recovery ownership.

## REQ-061 — Presentation fallback

IF the optional Post Office assets or accepted Java resource pack are unavailable THEN THE SYSTEM SHALL retain usable vanilla controls or supported native forms without exposing decorative inventory items to players.

Purpose: offline mail for Paper players and server administrators. This Kotlin migration preserves the merged 1.1.0 behavior, SQLite schema, configuration and permissions.

## Museum and interface extension

- REQ-051: WHEN an artist submits museum artwork THE SYSTEM SHALL persist a bounded title, credited artist, dimensions, description and every map identifier and copy count separately from submitter identity in the same transaction as recoverable cargo.
- REQ-052: WHEN museum staff review a submission THE SYSTEM SHALL persist acceptance, needs-changes feedback, curator assignment and display completion with revision guards while keeping inventory delivery separate from review state.
- REQ-053: WHEN a player views museum submissions THE SYSTEM SHALL expose only their own submission history unless they hold manager permission and provide bounded search, status and curator filters without reading cargo payloads.
- REQ-054: WHEN submitted map identifiers overlap retained museum entries THE SYSTEM SHALL reject duplicate admission atomically unless the sender has an explicit duplicate-override permission and confirms the override before postage.
- REQ-055: WHEN a museum review changes THE SYSTEM SHALL retain a recipient-scoped durable update for online or next-join notification without discarding it on a failed delivery callback.
- REQ-056: WHEN a supported client opens Express THE SYSTEM SHALL offer dialog navigation, bounded metadata input and review details while retaining chest cargo controls, signed-book reading and command fallbacks for unsupported clients.
- REQ-057: IF a dialog callback is stale, repeated, expired, disconnected or no longer authorized THEN THE SYSTEM SHALL refuse its mutation and preserve cargo and payment ownership.
- REQ-058: WHEN cosmetic mail notifications are configured THE SYSTEM SHALL support configurable message templates and an optional action-bar display without claiming control over the vanilla advancement heading.
- REQ-059: THE SYSTEM SHALL verify the baseline distributable against a pinned final-version Paper 26.3 API alongside the existing supported runtime profiles and distinguish automated proof from native client acceptance.

## REQ-001 — Kotlin implementation

THE SYSTEM SHALL implement every production class in Kotlin and package the Kotlin runtime inside the installable JAR.

## REQ-002 — Packages

WHEN a permitted player sends or claims a package THE SYSTEM SHALL retain the existing inventory compensation, recipient checks, conditional claims and gold fees.

## REQ-003 — Letters and announcements

WHEN a permitted player sends a signed book THE SYSTEM SHALL persist a copy with independent recipient unread state and enforce administrator permission for announcements.

## REQ-004 — Combat protection

WHILE CombatLogX reports a player in combat THE SYSTEM SHALL deny mail access according to the existing permission and dependency configuration.

## REQ-005 — SQLite behavior

THE SYSTEM SHALL preserve the existing SQLite schema, serialized writer access, transactional broadcasts and return-to-sender expiration transitions.

## REQ-006 — Iterative traversal

THE SYSTEM SHALL traverse nested shipping containers without direct or indirect recursive project method calls and preserve nesting limits and checked arithmetic.

## REQ-007 — Hexagonal boundaries

THE SYSTEM SHALL keep domain types independent of application and infrastructure, and restrict application code to domain types and standard libraries.

## REQ-008 — Test artifact

WHEN the Kotlin migration is complete THE SYSTEM SHALL produce a shaded Java 21 test JAR targeting Paper 1.21 with SQLite native resources and an accurate verification report.

## REQ-009 — Regression coverage

THE SYSTEM SHALL pass the existing 38 regression tests, Kotlin packaging checks and SPEAR architecture checks before the test JAR is delivered.

## REQ-010 — Configuration compatibility

THE SYSTEM SHALL retain existing command names, permission nodes, messages, configuration keys and stored item payloads without a destructive database migration.

## REQ-011 — API checks

THE SYSTEM SHALL compile the Kotlin production source against all 11 previously verified published Paper 1.21 API configurations and run tests on API 1.21, 1.21.8 and 1.21.11.

## REQ-012 — Package slot guidance

WHEN a player opens shipping THE SYSTEM SHALL display a gray glass package-slot marker that cannot be extracted, shipped or refunded and can be replaced safely with a package.

## REQ-013 — Outstanding sending limits

WHERE single-outstanding limits are enabled WHEN a sender submits mail THE SYSTEM SHALL atomically allow at most one outstanding letter and one outstanding package per sender/recipient pair, releasing letters when read and packages only after delivery acknowledgment, return or purge. A claim with delivery_pending = 1 shall retain its reservation; failed-delivery compensation shall restore the original outstanding package.

## REQ-014 — Join notification

WHEN a player joins with unread active mail THE SYSTEM SHALL send one configurable notification after an asynchronous database query, without notifying disconnected sessions or empty mailboxes.

## REQ-015 — Mail sounds

WHEN mail is successfully sent or accepted THE SYSTEM SHALL play the configured event sound with configurable enabled state, volume and pitch, without playing success sounds for failed operations.

## REQ-016 — EnthusiaCurrency postage

WHEN a player sends a package THE SYSTEM SHALL charge postage once through EnthusiaCurrency's combined virtual and physical balance when that provider is available, preserve physical raw gold payments when absent or explicitly configured, and refund through the original payment provider when persistence rejects or fails.

## REQ-017 — Payment failures

IF the configured currency provider is unavailable or rejects a withdrawal THEN THE SYSTEM SHALL retain the package without submitting mail or attempting an additional physical charge, and report a failed refund without claiming that the fee was restored.

## REQ-018 — Claim compensation preserves sending limits

WHILE a claimed package awaits server-thread delivery THE SYSTEM SHALL reserve its outstanding-package allowance until delivery succeeds or compensation restores the original row, including across independent SQLite connections.

## REQ-019 — Repeatable verification

WHEN a pull request or main branch update is submitted THE SYSTEM SHALL run Java 21 Gradle verification on supported representative Paper API classpaths and publish the baseline testing artifact and test reports, with documentation distinguishing automated checks from live server testing.

## REQ-020 — Nonblocking command suggestions

WHEN a player requests mail tab completion THE SYSTEM SHALL suggest matching online player names without enumerating offline player files, while retaining explicit cached offline-recipient command lookup.

## REQ-021 — Reviewable infrastructure

THE SYSTEM SHALL preserve the tested mail transitions while separating validation, preparation and completion responsibilities and documenting deliberate exception boundaries used for transaction recovery, plugin integration and shutdown.

## REQ-022

WHEN a transaction commits successfully and restoring auto-commit fails THE SYSTEM SHALL preserve the successful mail result while recovering or retiring the damaged connection.

## REQ-023

WHEN an acknowledgment fails after package delivery THE SYSTEM SHALL retain a durable retry receipt and retry acknowledgment without restoring or redelivering the package.

## REQ-024

WHEN an enabled CombatLogX implementation implements its published API through a non-public class THE SYSTEM SHALL apply the published combat status safely.

## REQ-025

WHEN EnthusiaCurrency rejects postage for insufficient funds THE SYSTEM SHALL display the currency balance without truncating fractional units or describing it as physical Raw Gold.

## REQ-026

WHEN book serialization fails THE SYSTEM SHALL log the player identity and cause, send the configured failure message and skip persistence.

## REQ-027

WHEN a known recipient is absent from the runtime cache THE SYSTEM SHALL resolve its UUID without blocking the server thread and revalidate the sender session before sending.

## REQ-028

WHEN inbox navigation is clicked THE SYSTEM SHALL reuse the active inventory without resetting the mouse cursor and display compact menu titles.

## REQ-029

WHEN a letter targets a player visibly online to the sender THE SYSTEM SHALL explain that a letter is unnecessary because the recipient is online.

## REQ-030

WHEN a player completes a recipient name THE SYSTEM SHALL suggest known offline names from a cached directory without enumerating player files during completion.

## REQ-031

WHEN a sender requests shipment THE SYSTEM SHALL display the postage before charging and require confirmation of the unchanged package and price.

## REQ-032

WHEN a player joins with mail THE SYSTEM SHALL notify only nonempty categories with correct singular or plural wording and the matching inbox command.

## REQ-033

WHEN a player opens sent mail THE SYSTEM SHALL show only that sender's paginated history with original recipients, dates and statuses without permitting claims or changing unread state.

## REQ-034

WHEN a mailbox category is selected THE SYSTEM SHALL visibly highlight its category control and show a compact page and Inbox or Sent indicator without reopening the window.

## REQ-035

WHEN a recipient blocks a sender THE SYSTEM SHALL persist the block and reject future direct mail and broadcast deliveries from that sender while retaining existing mail and return-to-sender recovery.

## REQ-036

WHEN configured Nexo assets are available THE SYSTEM SHALL use their custom GUI icons and title glyphs while falling back to vanilla controls when the optional integration is unavailable.

## REQ-037

WHEN a shipping payment invokes external callbacks THE SYSTEM SHALL reserve cargo and prevent reentrant sends before invoking the provider and compensate an invalidated session at most once.

## REQ-038

IF a known-undelivered claim cannot be restored THEN THE SYSTEM SHALL durably retry its exact claim generation after restart without restoring delivered or later claims.

## REQ-039

WHEN packages are submitted or mailbox pages are displayed THE SYSTEM SHALL enforce configured payload and traversal budgets and render lightweight package summaries.

## REQ-040

WHILE a mailbox lookup is pending THE SYSTEM SHALL coalesce navigation to the latest requested view and bound database admission and per-tick completion work without silently discarding accepted writes.

## REQ-041

THE SYSTEM SHALL bundle a SQLite JDBC release carrying the WAL-reset corruption fix and pass migration and concurrent-connection regressions.

## REQ-042

WHEN complete temporary claim receipts survive a restart THE SYSTEM SHALL validate and replay them without accepting malformed recovery metadata.

## REQ-043

WHEN a currency withdrawal is about to be invoked THE SYSTEM SHALL persist a reconciliation intent and retain it on ambiguous provider failure without automatically refunding an unknown debit.

## REQ-044

THE SYSTEM SHALL verify its build and regression suite against pinned Paper 26.2 and available 26.3 prerelease APIs on Java 25 while retaining the Java 21 and Paper 1.21 baseline distributable.

## REQ-045

WHEN a failed shipment waits for a currency movement lease THE SYSTEM SHALL retain durable cargo, account and original postage route across restart, retry only definitely unattempted compensation under an owned lease, and hold uncertain asset mutations for operator reconciliation without automatic replay.

## REQ-046 — Bulk read

WHEN a recipient selects Mark All Text Read in a received Letters or Announcements inbox THE SYSTEM SHALL atomically clear unread state for that recipient's retained unclaimed letters and announcements across every page. Packages, other recipients and sent-history controls shall remain unaffected; duplicate clicks and stale-session completions shall not create duplicate writes or reopen obsolete menus.

## REQ-047 — Shared museum intake

WHEN an authorized sender submits filled maps THE SYSTEM SHALL validate bounded map-only cargo and charge configured postage before publishing one token-identified museum submission. Managers shall claim only one eligible generation and mark a submission processed only after confirmed delivery. Museum intake shall remain separate from personal mail and expiration.

## REQ-048 — Cosmetic mail arrivals

WHEN a connected session has newly pending mail THE SYSTEM SHALL display a grouped read-only arrival notification with sender and type for one arrival or total mail count for multiple arrivals. Missing native toast bindings shall affect only the configured cosmetic fallback and shall not mutate mail or register server advancements.

## REQ-049 — Recipient presence privacy

WHEN a recipient is hidden from the sender by Paper visibility THE SYSTEM SHALL accept ordinary mail using offline-recipient semantics, without revealing the hidden session through online-only rejection. Visible online recipients, self-mail, blocking, postage and compensation policies shall remain unchanged. Shipping shall recheck visible presence before payment and after provider callbacks. Shared museum intake shall remain exempt from personal-recipient online checks.

## REQ-050 — Event delivery API

WHEN an integrating plugin (EnthusiaHolidays) requests an event delivery through the public `EventDelivery` service THE SYSTEM SHALL wrap the supplied items (1–27 non-empty stacks within the configured nesting limit) in one shulker-box package from the given display sender and store it for the recipient without postage, outstanding-mail limits or sender blocks. Event packages SHALL never be returned, expired or purged by retention, and SHALL be claimed through the normal mailbox with the existing claim/acknowledgment safety. A caller-supplied delivery token SHALL make retries idempotent: the same token always resolves to the first package without storing another, and a token reused for a different recipient SHALL be rejected. The service SHALL use only JDK and Bukkit types and SHALL be registered in Bukkit's ServicesManager.


## REQ-070 — Guided museum review

WHEN a player views an artwork record THE SYSTEM SHALL describe the next step for the review state and provide a route from preview back to the artwork.

## REQ-071 — Event package pickup lookup

WHEN a caller checks a recipient and event token THE SYSTEM SHALL distinguish a waiting package from acknowledged pickup and return unknown for unmatched or recovering deliveries without reading cargo.
## REQ-072 - Website announcements

WHEN a new Announcement or Changelog appears on the official website after the first successful feed scan THE SYSTEM SHALL deliver one signed book with a brief summary and the canonical post link to each known player through the normal Announcements inbox. Edits, retries, restart and initial feed history shall not duplicate delivery, and website polling shall be opt-in per backend.
