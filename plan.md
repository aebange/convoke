# CON-20 — Member roster and member creation API, returning member names, not just IDs

Suggested branch: `con-20-member-roster-creation`

## Implementation approach

Use the existing authenticated group-detail endpoint for the roster and add a member-creation subresource:

- `GET /api/groups/{name}` returns `members` as full `GetMemberDTO` objects, including display names and IDs, instead of `memberIds`.
- `POST /api/groups/{name}/members` accepts a name-only `CreateMemberDTO` and returns `201` with the created `GetMemberDTO`.
- Member creation is self-service under the existing group JWT; it does not require the admin passphrase.
- The server assigns the existing `DEFAULT_AVATAR`. Avatar selection, avatar colors, and name-collision resolution are not part of this issue.
- `SelectUserComponent` becomes the shared state/container for roster loading, selection, and name-only member creation. The mobile and desktop components become presentational views using the same data and events.
- No database migration is required: the existing case-insensitive unique index on `(group_id, lower(display_name))` already enforces the required uniqueness.

## Security and data-consistency requirements

- Require the existing group JWT for roster reads and member creation. Do not add a public `SecurityConfig` matcher.
- Scope every read and mutation by both the path group name and `GroupPrincipal.getId()`. Return the existing generic `404 "Group not found"` for missing or cross-group access.
- Use parameterized SQL only.
- Never return or log passwords, password hashes, admin passphrases, admin-passphrase hashes, JWTs, or raw request bodies. History details contain only safe display text such as `Added Alice`.
- Create the member and its `MEMBER_ADDED` history entry in one `@Transactional(rollbackFor = Exception.class)` operation. Use the newly created member as the actor; do not accept an actor ID from the client.
- Let history failures propagate so the member insert rolls back. Do not use asynchronous or after-commit history writes.
- Lock the authenticated group row during creation before checking the existing 50-member limit, so concurrent additions cannot bypass the cap. Continue to rely on the database unique index for concurrent duplicate submissions.
- Roster reads and local member selection do not create history entries.

## Phase 1 — Return the named member roster

### Goal

Replace the ID-only group-detail roster with complete member objects while preserving stable roster ordering and existing group authorization.

### Files to create or change

- `backend/src/main/java/com/convoke/models/groups/GetGroupDetailDTO.java`
  - Replace `List<Integer> memberIds` with `List<GetMemberDTO> members`.
- `backend/src/main/java/com/convoke/services/GroupService.java`
  - Replace `fetchMemberIds` with a full-member query selecting the fields already represented by `GetMemberDTO`.
  - Reuse `mapRowToGetMemberDTO`.
  - Order by `created_at ASC, id ASC`.
  - Populate `members` from `getGroup`.
- `backend/src/test/java/com/convoke/controllers/AuthControllerTest.java`
  - Update the group-detail DTO stubs and JSON assertions from `memberIds` to `members`.
- `backend/src/test/java/com/convoke/integration/GroupAuthorizationLocalPostgresTest.java`
  - Update existing roster assertions to the new response shape without broadening its database scope.
- Create `backend/src/test/java/com/convoke/integration/GroupMembersLocalPostgresTest.java`
  - Follow `GroupHistoryLocalPostgresTest` for real PostgreSQL setup, Flyway migrations, fixtures, cleanup, and `CONVOKE_TEST_DB_*` gating.
  - Require the database name to end in `_test`.

### Tests to add or update

- **AC1 — authenticated roster with display names:** using a real `_test` database, create a group with multiple members, authenticate, and verify `GET /api/groups/{name}` returns member objects containing IDs and display names in stable order and no longer returns `memberIds`.
- **AC1 — authorization:** verify an unauthenticated roster request returns `401`, and a valid JWT used against another group’s path returns the generic `404`.
- Verify the roster response contains no password, hash, admin-passphrase, or token fields.
- Update controller serialization coverage to verify the API contract independently of PostgreSQL.

### Done when

- Group detail returns names as well as IDs for every roster member.
- Existing group creation behavior and response shape are unchanged.
- `mvn -pl backend -am test` passes.
- `GroupMembersLocalPostgresTest` passes against the dedicated local `_test` database.

**Status: DONE.** Corrections applied: made roster-order fixtures share an identical `created_at` so the `id ASC` tie-break is exercised. Corrections rejected: none.

## Phase 2 — Add member creation with atomic history logging

### Goal

Implement authenticated, name-only member creation with the same validation rules as initial roster creation and an atomic `MEMBER_ADDED` history entry.

### Files to create or change

- `backend/src/main/java/com/convoke/models/members/CreateMemberDTO.java`
  - Make the creation contract name-only: `displayName`.
  - Do not add avatar or acting-member fields.
- `backend/src/main/java/com/convoke/controllers/GroupController.java`
  - Add `POST /api/groups/{name}/members`.
  - Obtain the authorized group ID from `@AuthenticationPrincipal GroupPrincipal`.
  - Return `201 Created` with `GetMemberDTO`.
- `backend/src/main/java/com/convoke/services/GroupService.java`
  - Inject `GroupHistoryService`.
  - Extract or reuse the existing member-name normalization without changing group-creation behavior: trim, reject blank names, enforce the 50-character limit, and compare names case-insensitively.
  - Add a transactional `addMember` operation that:
    1. Verifies and locks the group identified by the path name and authenticated group ID.
    2. Enforces the existing 50-member maximum.
    3. Inserts the member with `DEFAULT_AVATAR`, returning the generated row.
    4. Translates duplicate-key failures to the existing member-name uniqueness client error.
    5. Calls `GroupHistoryService.record(groupId, newMemberId, MEMBER_ADDED, "Added <displayName>")` before commit.
- `backend/src/test/java/com/convoke/services/GroupServiceTest.java`
  - Update constructor mocks for `GroupHistoryService`.
  - Add focused validation and duplicate-error mapping tests.
- `backend/src/test/java/com/convoke/controllers/AuthControllerTest.java`
  - Add request/response coverage for the new endpoint.
- `backend/src/test/java/com/convoke/integration/GroupMembersLocalPostgresTest.java`
  - Extend the real-database suite created in Phase 1.

### Tests to add or update

- **AC2 — successful unique creation:** an authenticated `POST` with a new display name returns `201`, the generated member ID, normalized display name, correct group ID, and default avatar; a subsequent roster GET includes the member.
- **AC2 — duplicate rejection:** exact duplicates and case/whitespace variants within the same group are rejected, with no additional member or history row.
- **AC2 — group-scoped uniqueness:** the same display name remains valid in a different group.
- Reject blank and over-50-character names, and reject the 51st member while allowing exactly 50.
- **AC4 — history write:** successful creation writes exactly one `MEMBER_ADDED` entry whose actor is the newly created member and whose details contain the display name but no secrets.
- **AC4 — atomicity:** force the history write to fail using the existing real-database rollback-test pattern and verify the member insert rolls back.
- Verify roster GET and group creation do not gain new history entries.
- Verify unauthenticated creation returns `401`; cross-group creation returns generic `404` and writes neither a member nor history.
- Verify duplicate creation returns the established client-error response without leaking SQL or database details.

### Done when

- The endpoint enforces trimming, length, per-group case-insensitive uniqueness, authorization, and the member cap.
- Member insertion and history recording commit or roll back together.
- No existing Flyway migration is modified and no new migration is needed.
- Backend unit/controller tests and `GroupMembersLocalPostgresTest` pass.

**Status: DONE.** Corrections applied: pinned the `FOR UPDATE` group-lock SQL in a service test, and strengthened the transaction test to assert `rollbackFor = Exception.class`. Correction rejected: moving name validation before the group lock was declined because the current order guarantees cross-group requests receive the generic 404 before any input-specific response; the lock is confined to the caller's own group.

## Phase 3 — Add frontend roster and creation API clients

### Goal

Align frontend API models with the backend contract and provide typed methods for loading the roster and creating a member.

### Files to create or change

- `frontend/src/app/models/groups/group.models.ts`
  - Keep `GroupMember` as the shared roster/selection member type.
  - Ensure `GroupDetail.members` represents the roster returned by both group creation and group detail.
  - Add a name-only `CreateMemberRequest`.
- `frontend/src/app/services/group.service.ts`
  - Add `getGroup(groupName)` using `GET /api/groups/{encodedName}`.
  - Add `createMember(groupName, request)` using `POST /api/groups/{encodedName}/members`.
  - Return observables and rely on the existing auth interceptor rather than handling tokens directly.
- `frontend/src/app/services/group.service.spec.ts`
  - Extend the existing HTTP tests for both methods.

### Tests to add or update

- **Supports AC1:** verify roster retrieval uses the encoded group path and emits the typed `members` response.
- **Supports AC2:** verify member creation uses the encoded group path and sends exactly `{ displayName }`, with no avatar, actor ID, token, password, or admin-passphrase field.
- Verify HTTP errors propagate so the selection container can render them.

### Done when

- The frontend has no need for the removed `memberIds` contract.
- Service methods use the existing interceptor and observable conventions.
- `npm --prefix frontend run test:ci` and `npm --prefix frontend run build` pass.

**Status: DONE.** Corrections applied: added HTTP error-propagation tests for both roster retrieval and member creation. Corrections rejected: none.

## Phase 4 — Wire shared mobile and desktop member selection

### Goal

Replace hardcoded selection data with the real roster, provide a name-only self-add workflow, and make both mobile and desktop selection functional without implementing member-session persistence.

### Files to create or change

- `frontend/src/app/features/select-user/select-user.component.ts`
  - Become the shared container for roster loading, selection, creation, reload, and error state.
  - Obtain group context from the existing authenticated group state/route.
  - Expose observable view state and use RxJS reload/create streams; do not manually subscribe to copy HTTP results into component fields.
  - After successful creation, refresh the roster and select the returned member locally.
- `frontend/src/app/features/select-user/select-user.component.html`
  - Render state with the async pipe.
  - Supply the same roster, selected member, and events to mobile and desktop views.
  - Provide the shared name-only add-member form and inline loading/error/duplicate feedback.
- `frontend/src/app/features/select-user/mobile-select-user/mobile-select-user.component.ts`
  - Remove the hardcoded `members` array.
  - Replace `UserItem` with `GroupMember`.
  - Convert roster selection and add-member interactions to inputs/outputs driven by the shared container.
  - Preserve pagination where practical, based on the supplied real roster.
  - Leave `openUserSession`/Continue handoff unimplemented for CON-11.
- `frontend/src/app/features/select-user/mobile-select-user/mobile-select-user.component.html`
  - Render supplied members rather than hardcoded cards.
  - Replace static “Andrew” confirmation text with the actual selected member’s display name.
  - Replace the duplicate cosmetic Add Member panel with the real name-only workflow.
  - Treat avatar data as opaque and use a neutral default presentation; do not bind JSON/`default` avatar values directly as CSS colors.
  - Add user-facing test hooks for roster items, selection confirmation, add-member form, loading, empty, and error states.
- `frontend/src/app/features/select-user/pc-select-user/pc-select-user.component.ts`
- `frontend/src/app/features/select-user/pc-select-user/pc-select-user.component.html`
  - Replace the placeholder with a straightforward presentational roster and selection view using the same inputs/outputs as mobile.
- Corresponding select-user/mobile/desktop SCSS files
  - Make only the layout changes needed for readable, functional views; leave comprehensive responsive polish to CON-37.
- `frontend/src/app/models/select-user-page/user-item.ts`
  - Remove this now-unused duplicate model after migrating selection code to `GroupMember`.
- Create:
  - `frontend/src/app/features/select-user/select-user.component.spec.ts`
  - `frontend/src/app/features/select-user/mobile-select-user/mobile-select-user.component.spec.ts`
  - `frontend/src/app/features/select-user/pc-select-user/pc-select-user.component.spec.ts`

### Tests to add or update

All component tests must interact through rendered DOM controls and assertions, not private component members or casts.

- **AC3 — real mobile roster:** return members such as `Zoe` and `Sam` from a service observable and verify those names are rendered and hardcoded fixture names such as `Andrew` are absent.
- **AC3 — real desktop roster:** render the desktop view with the same service data and verify it offers the same real member names and selection behavior.
- **AC3 — selection confirmation:** click a rendered member and verify the confirmation shows that member’s display name, then changes when another member is selected.
- **AC2 — self-add UI:** submit a new display name through the rendered form, verify the service receives the correct name-only request, and verify the returned member appears in the refreshed roster and is selected locally.
- **AC2 — duplicate feedback:** return the backend duplicate error and verify an inline error is shown without adding another rendered roster item.
- Cover loading, empty roster, roster-load failure, and retry while keeping Add Member available for an empty roster.
- Verify default/JSON avatar values produce a safe neutral presentation rather than raw CSS or broken markup; do not test avatar-color selection.
- Do not add expectations for Continue navigation, reload persistence, or Switch identity; those belong to CON-11.

### Done when

- Both selection views display only real API roster data and share creation/selection behavior.
- A user can select an existing member or add a new unique display name through the UI.
- No hardcoded member roster or static confirmation name remains in the selection feature.
- No member identity is persisted and no new admin or member-session API is introduced.
- `npm --prefix frontend run test:ci`, `npm --prefix frontend run build`, and `mvn -pl backend -am test` pass.
- The real PostgreSQL `GroupMembersLocalPostgresTest` passes against a database whose name ends in `_test`.

**Status: DONE.** Corrections applied: added roster and member-creation paths to the error interceptor's inline handling; added DOM-level selection-change and mobile-container tests; added the mobile service-roster test; disabled cancel while a create request is in flight; made mobile hide the roster during loading/failed states like desktop; added empty-name validation feedback; and added the desktop avatar-safety assertion. Corrections rejected: none.

## Assumptions

- CON-17 and CON-23 are complete; their existing member validation and history mechanisms are the foundations for this work.
- “Logged-in member” means a user holding the existing group-level JWT. No per-member authentication or JWT claims are introduced.
- Replacing `memberIds` with `members` is acceptable because member objects retain the IDs and the current frontend model already expects `members`.
- Duplicate creation uses the project’s existing client-error convention rather than introducing a new error envelope.
- The existing 50-character and 50-member limits remain in force for members added after group creation.
- Creation is name-only and always assigns `DEFAULT_AVATAR`; existing avatar values remain opaque response data.
- The desktop view will be functional and readable but not a full visual-design pass.
- No repository-level `AGENTS.md` exists despite the README reference; follow the README product constraints and the established global Angular/testing conventions.

## Risks

- Changing `GetGroupDetailDTO` is an API contract change; all backend stubs/assertions and frontend models must be updated together to avoid serialization or test drift.
- Group-row locking serializes member additions per group. Keep the transaction short and restrict the lock to the creation path.
- The selection refactor touches mobile pagination and a previously empty desktop view. Rendered tests at both breakpoints are required to catch regressions.
- Real PostgreSQL integration tests may be skipped without `CONVOKE_TEST_DB_*`; completion requires explicitly running them against the dedicated `_test` database.
- Treating avatars as neutral placeholders is intentional; attempting to interpret the existing JSON/color avatar formats would expand into CON-36.

## Deferred and out of scope

### Directly related follow-up issues

- **CON-11 — Local storage persistence of group and member identity:** member activation/Continue handoff, reload persistence, and Switch identity.
- **CON-19 — Group admin API and Admin page: passphrase-gated rename, change group password and admin passphrase, add and remove members, delete group:** admin-passphrase verification, admin member addition/removal, and the hardcoded Admin/members page.
- **CON-36 — Member avatar and name-collision handling:** avatar picker/colors, interpretation of avatar formats, and collision-resolution UX beyond the required duplicate rejection.
- **CON-37 — Mobile-responsive pass across all screens:** comprehensive responsive and visual polish beyond the functional layouts delivered here.

### Other open Foundation issues intentionally untouched

- **CON-40 — Add a mobile logout action to the app menu**
- **CON-39 — Invalidate stale group JWTs after group deletion, credential changes, or database reset**
- **CON-22 — Brute-force protection and rate limiting on group login**
- **CON-15 — Manual VPS deployment — nginx, systemd, SSL via Certbot**
