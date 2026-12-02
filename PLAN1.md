# CON-23 — Group history: log every action (schema, write hooks, API, and a history view)
`con-23-group-history`

## Scope and design

Build the **member-facing group activity feed** only. Per clarification, general database audit tables and `AuditManager` are out of scope. Group creation, logins, reads, and page views must not appear in this feed. The current codebase has no post-creation group mutation to connect, so future feature issues will create the first real entries through the new hook.

Acceptance criteria are referenced below as:

- **AC1:** Each entry records acting member name, action, and timestamp.
- **AC2:** History is visible to the whole group.
- **AC3:** Later issues can log their actions through reusable hooks.

## Phase 1 — Add the history schema and transactional write hook

### Goal
Create durable group-history storage and a backend-owned hook that future mutation services can call atomically.

### Files to create or change
- **Create** `db-migrations/src/main/resources/db/migration/V10__group_history.sql`
  - Do not alter V1–V9.
  - Add `group_history` with:
    - `id` using `seq_table_ids`
    - `group_id` FK to `groups`, `ON DELETE CASCADE`
    - nullable `actor_member_id` FK to `members`, `ON DELETE SET NULL`
    - non-null `actor_name`, snapshotting the display name at write time
    - non-null backend-defined `action` code
    - nullable plain-text `details` for safe, human-readable context
    - non-null `created_at`, defaulting to database `now()`
  - Index `(group_id, created_at DESC, id DESC)` for group-scoped newest-first reads.
- **Create** `backend/src/main/java/com/convoke/models/history/GroupHistoryAction.java`
  - Define the typed action-code contract.
  - Start with `MEMBER_ADDED` so CON-20 can adopt the hook; do not add a speculative full taxonomy or `GROUP_CREATED`.
- **Create** `backend/src/main/java/com/convoke/services/GroupHistoryService.java`
  - Implement `record(groupId, actorMemberId, action, details)` using parameterized `NamedParameterJdbcTemplate` SQL.
  - Resolve the actor with `id = :actorMemberId AND group_id = :groupId`; reject cross-group or unknown actors without revealing member details.
  - Snapshot `display_name` into `actor_name`.
  - Use `@Transactional(propagation = MANDATORY)` so the hook joins the caller’s transaction. Do not use `REQUIRES_NEW`, asynchronous listeners, or after-commit events.
  - Propagate insert/validation failures so the business mutation rolls back.
- **Change** `backend/src/main/java/com/convoke/services/GroupService.java`
  - Remove the obsolete CON-23 “record group-created history” comment.
  - Do not add a group-creation history call or a new service dependency.

### Tests to add or update
- **Create** `backend/src/test/java/com/convoke/services/GroupHistoryServiceTest.java`
  - **AC1/AC3:** Verify parameterized actor lookup and insertion of actor name, action, details, and timestamp.
  - **AC3/security:** Verify unknown and cross-group actors are rejected and no insert occurs.
  - **AC3:** Verify the write hook requires an existing transaction.
- **Create** `backend/src/test/java/com/convoke/integration/GroupHistoryLocalPostgresTest.java`
  - Use the existing Spring Boot/Flyway integration-test style, but require `CONVOKE_TEST_DB_URL` to identify a dedicated database whose name ends in `_test`.
  - **AC1/AC3:** Create real group/member fixtures, invoke the hook in a transaction, and query the real table to verify actor name, action, details, and non-null timestamp.
  - **AC1:** Delete the actor member and verify the entry retains its actor-name snapshot while `actor_member_id` becomes null.
  - **AC3/security:** Attempt to record an actor from another group and verify no row is written.
  - **AC3/consistency:** Within one transaction, make a stand-in business mutation and then force history validation to fail; verify both the business mutation and history insert roll back.

### Done when
- V10 migrates cleanly on an empty `_test` database.
- The hook persists attributed entries and enforces actor/group matching and transactional atomicity.
- No production group-creation entry is generated.
- `mvn -pl backend -am test` passes, and `GroupHistoryLocalPostgresTest` passes explicitly against the dedicated `_test` database.

**Status: DONE.** Tests: backend 61/61 passing (1 skipped is the pre-existing CON-21 integration test gated to `convoke_db`); `GroupHistoryLocalPostgresTest` 5/5 passing against `convoke_db_test` on PostgreSQL 13.23. V10 applied cleanly after V1–V9.
- Corrections applied:
  - Minor: the unit test now captures and asserts the actor-lookup parameters, not just the insert parameters.
  - Minor: added a real-database test proving nullable `details` persists as SQL `NULL`.
  - Test defect corrected before review: the integration assertion now uses the fixture's unique actor name rather than the unsuffixed base name.
- Corrections rejected: none.

## Phase 2 — Expose an authenticated group-history read API

### Goal
Allow every member of the authenticated group to read the same newest-first history without exposing other groups or secrets.

### Files to create or change
- **Create** `backend/src/main/java/com/convoke/models/history/GroupHistoryEntryDTO.java`
  - Return only `id`, `actorName`, `action`, `details`, and `createdAt`.
  - Do not expose member foreign keys, group credentials, hashes, or internal request data.
- **Change** `backend/src/main/java/com/convoke/services/GroupHistoryService.java`
  - Add a read method accepting the path group name and authenticated principal’s group ID.
  - Validate ownership with `id = :groupId AND lower(name) = lower(:name)`.
  - Return the existing generic `404 Group not found` for missing, renamed, or cross-group paths.
  - Select explicit safe columns and order by `created_at DESC, id DESC`.
- **Create** `backend/src/main/java/com/convoke/controllers/GroupHistoryController.java`
  - Add `GET /api/groups/{name}/history`.
  - Obtain the group ID exclusively from `@AuthenticationPrincipal GroupPrincipal`.
  - Require no admin passphrase and apply no member-specific filtering.
  - Leave `SecurityConfig` unchanged; the existing authenticated `/api/**` rule already applies.

### Tests to add or update
- **Create** `backend/src/test/java/com/convoke/controllers/GroupHistoryControllerTest.java`
  - **AC2/security:** Own-group requests return 200; unauthenticated requests return 401; cross-group or mismatched-name requests return the generic 404.
  - **AC1:** Returned JSON contains actor name, action, details, and timestamp.
  - **Security:** Returned JSON contains no password, admin passphrase, hashes, token, or similarly sensitive fields.
- **Extend** `backend/src/test/java/com/convoke/integration/GroupHistoryLocalPostgresTest.java`
  - **AC1/AC2:** Record entries for two actors in one group through the real hook, then authenticate at the group level and verify both entries are returned with correct attribution and newest-first ordering.
  - **AC2:** Verify a valid group token receives the group’s complete feed without an admin passphrase or actor-specific restriction.
  - **Security:** Use a second group to verify cross-group history returns 404 and that one group’s feed never contains another group’s entries.

### Done when
- The API returns the same complete, newest-first feed to the whole authenticated group.
- Cross-group access is denied without revealing whether the requested group exists.
- Existing authorization behavior remains unchanged.
- Backend unit/controller tests, the real PostgreSQL history integration test, and `mvn -pl backend -am test` pass.

**Status: DONE.** Tests: backend 66/66 passing (1 skipped is the pre-existing CON-21 integration test gated to `convoke_db`); `GroupHistoryLocalPostgresTest` 7/7 and `GroupHistoryControllerTest` 3/3 passing. Review found no corrections.
- Corrections applied: none.
- Corrections rejected: none.

## Phase 3 — Add the responsive history view and navigation

### Goal
Provide a readable in-app activity feed for mobile and desktop users, using the existing authenticated shell.

### Files to create or change
- **Create** `frontend/src/app/models/group-history-entry.model.ts`
  - Mirror the safe API DTO.
- **Create** `frontend/src/app/services/group-history.service.ts`
  - Call `GET /api/groups/{name}/history` using `environment.baseUrl`.
  - Use the existing `AuthInterceptor` for the bearer token and `AuthService.claims()` for the current group name; do not persist or send a selected member identity.
- **Create** `frontend/src/app/features/history/history.component.ts`
- **Create** `frontend/src/app/features/history/history.component.html`
- **Create** `frontend/src/app/features/history/history.component.scss`
  - Load on entry and provide loading, empty, and load-failure states.
  - Display actor name, a readable action label, optional details, and a formatted timestamp.
  - Preserve API ordering and provide a readable fallback for action codes added by later issues.
  - Use Angular `DatePipe` and the existing Tailwind page-wrapper/theme conventions.
  - Render details through Angular interpolation only; never use `innerHTML`.
  - Use a responsive list suitable for both narrow mobile screens and desktop.
- **Change** `frontend/src/app/app.module.ts`
  - Declare the component and add the `page/:groupId/history` child route under the existing `authGuard`, following existing route animation metadata.
- **Change** `frontend/src/app/layout/footer/mobile-footer/mobile-footer.component.ts`
  - Add the History navigation item using the existing navigation-array pattern.
- **Change** `frontend/src/app/layout/navbar/pc-sidenav/pc-sidenav.component.html`
  - Add a minimal History link so desktop users can reach the route; do not redesign the placeholder desktop shell.

### Tests to add or update
- **Create** `frontend/src/app/services/group-history.service.spec.ts`
  - **AC2:** Verify the authenticated group-history URL and response handling.
- **Create** `frontend/src/app/features/history/history.component.spec.ts`
  - **AC1:** Verify entries render actor name, readable action, details, and timestamp.
  - **AC2:** Verify all entries returned for the group are rendered in newest-first order.
  - Verify loading, empty, and failed-load states.
  - **Security:** Verify detail text is escaped rather than interpreted as HTML.
  - Verify unknown future action codes receive a safe readable fallback.
- **Add or update** mobile-footer and desktop-sidenav tests to verify the History route is reachable.

### Done when
- `/page/:groupId/history` is guarded by the existing group authorization guard and reachable from mobile and desktop navigation.
- The view correctly handles populated, empty, loading, and error states and remains readable at mobile and desktop widths.
- `npm --prefix frontend run test:ci` passes.
- `npm --prefix frontend run build` passes.
- `mvn -pl backend -am test` and the real PostgreSQL history integration test still pass.

**Status: DONE.** Tests: frontend 46/46 passing; backend 66/66 passing (1 skipped is the pre-existing CON-21 integration test gated to `convoke_db`); `GroupHistoryLocalPostgresTest` 7/7; `npm --prefix frontend run build` and the Maven reactor build pass. The history route is registered under the existing `authGuard` and linked from mobile and desktop navigation.
- Corrections applied:
  - Minor: `ErrorInterceptor` now treats group-history failures as inline-handled, avoiding a duplicate global error dialog.
  - Minor: added an interceptor spec for the history endpoint.
  - Minor: added a service spec proving group-name URL encoding.
  - Minor: strengthened the timestamp assertion and added coverage for a token without a group name.
- Corrections rejected: none.

## Security and consistency requirements

- The group JWT is the only authorization boundary. Never trust a client-supplied group ID or member identity for authorization.
- Acting member IDs are attribution only under the honor system; every write must still verify that the member belongs to the target group.
- Never store or log raw passwords, admin passphrases, password hashes, JWTs, secret-bearing request bodies, or stack traces in history. Admin-related future entries must use safe descriptions such as “Group password changed,” with no old or new value.
- Use fixed SQL and parameterized values; do not reuse `AuditManager`’s dynamic table/string-built SQL approach.
- Every future business mutation and its history entry must share one transaction. A history failure must roll back the business change.
- Return explicit safe DTO fields and render user-influenced details as text.
- Real integration tests, migrations, fixture cleanup, and rollback checks may run only against a dedicated database whose name ends in `_test`.

## Assumptions

- Group creation is intentionally absent from the member-facing feed, and no creator role or special status is introduced.
- General audit tables, authentication/read auditing, and `AuditManager` cleanup are outside CON-23.
- Existing groups receive no backfilled entries because reliable actor attribution is unavailable.
- History begins empty for existing installations and remains empty until a future feature invokes the hook; tests create entries through the real hook rather than seeding fake production activity.
- Actor names are immutable snapshots even if a member is later removed or renamed.
- Group deletion removes its history through the group FK cascade.
- The initial API returns the complete newest-first history without pagination or retention limits; pagination can be introduced if real usage makes the unbounded response a problem.
- Timestamps follow the existing `timestamp without time zone`/`LocalDateTime` convention.
- No repository-level `AGENTS.md` exists; implementation follows README principles and established backend/frontend patterns.

## Risks

- Future callers could omit the hook, call it outside a transaction, or place secrets in `details`. `MANDATORY` propagation, integration coverage, the typed action contract, and feature-issue acceptance criteria mitigate this, but reviews must enforce it.
- New action codes require readable presentation. A safe frontend fallback prevents raw enum-like output when a feature adds an action before adding a specific label.
- The complete-list API may eventually need cursor pagination as activity volume grows.
- Desktop navigation is currently only a placeholder; this issue adds access to History but does not attempt a broader shell redesign.

## Explicitly deferred to other issues

- **CON-20:** Real member roster/member creation/member selection and logging member additions through `GroupHistoryService`.
- **CON-19:** Admin API/UI and all admin-operation history entries, with secret-safe details.
- **CON-26:** Event creation and its activity logging.
- **CON-32:** Event edit/cancel behavior and logging every event change.
- **CON-35:** Comment add/list/delete behavior and corresponding history entries.
- **CON-24, CON-29, CON-30, CON-31, CON-38:** Their respective availability, voting, resolution, RSVP, contact/preference, and notification-related mutations must adopt the history hook where they produce group-visible activity.
- **CON-37:** Comprehensive responsive polish across all screens; CON-23 only ensures the new view has a sound responsive baseline.
- **CON-22, CON-11, CON-15:** Rate limiting, identity persistence, and deployment remain unchanged and out of scope.
