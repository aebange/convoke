# CON-17 plan: admin passphrase and initial member roster at group creation

## Context
- **Current create flow.** `POST /api/groups/create` is public and returns 201. It takes `CreateGroupDTO {name, password}`. `GroupService.createGroup` (`GroupService.java:31-56`) validates the input by hand, hashes the password with the shared `BCryptPasswordEncoder` bean (`AppConfig.java:10`), and inserts only into `groups`. It throws `ResponseStatusException` for 400 and 409 errors.
- **Data access.** The code uses `NamedParameterJdbcTemplate` with no JPA. `@Transactional` is not used anywhere yet. `spring-jdbc` is on the classpath and only the DataSource and Hibernate auto-configs are excluded, so Boot should already provide a `DataSourceTransactionManager`. Phase 2 confirms this.
- **`members` table.** It has `display_name varchar(50) NOT NULL`, `avatar varchar(100) NOT NULL`, and a case-sensitive unique key on `(group_id, display_name)`.
- **No DB integration tests.** `AuthControllerTest` (`@WebMvcTest`) covers the create endpoint with a mocked service.
- **Error responses expose exception text.** `MyExceptionHandler` sets `showDevelopmentInfo = true`, so exception messages reach clients. A Postgres "Failing row contains (...)" error would include the hash columns.
- **Other callers of the create contract.** The Angular app does not call the create endpoint. `scripts/seed.mjs`, `scripts/seed-data.json` and `docs/TESTING_CON-16.md` all use the old `{name, password}` shape.

## Your decisions
1. **Existing groups:** `admin_passphrase_hash` is **NOT NULL**. The new migration wipes the existing dev data first.
2. **Member names:** trimmed, not blank, at most 50 characters. Duplicates that differ only in case are rejected with a 400, and a DB index on `(group_id, lower(display_name))` backs this up.
3. **Password and passphrase strength:** the backend copies the frontend rules (at least 8 characters, at least one letter and one digit). Both also have a maximum of 72 UTF-8 bytes, which is BCrypt's limit. The passphrase must not equal the group password.
4. **Create response:** 201 with `GetGroupDTO` plus a `members` list containing id and displayName.
5. **Transaction check:** Mockito unit tests plus a documented manual rollback check. No Testcontainers.

---

## Phase 1: New create contract and validation rules (not wired into create yet) — DONE
**Goal:** add the new request fields and fully tested validation, without changing what `createGroup` persists or accepts at runtime.

**Files**
- `backend/.../models/groups/CreateGroupDTO.java`:
  - Add `String adminPassphrase` and `List<String> memberNames`, each with a getter and setter.
  - Override `toString()` to print only `name` and the number of member names, never `password` or `adminPassphrase`.
- `backend/.../services/GroupService.java`:
  - Add package-private helpers:
    - `validateSecret(String value, String label)`: required, at least 8 characters, at least one letter and one digit, at most 72 UTF-8 bytes.
    - `normalizeMemberNames(List<String>)`: returns the trimmed list. It requires at least one name, rejects blanks and names over 50 characters, and rejects duplicates using `toLowerCase(Locale.ROOT)`. It caps the roster at 50 members (see Assumptions).
  - Add a check that the passphrase is not equal to the password.
  - Error messages use the label ("Group password", "Admin passphrase") and never contain the submitted value. Secrets are validated as received; they are not trimmed.
  - Add the constants `SECRET_MIN_LENGTH = 8`, `SECRET_MAX_BYTES = 72`, `MEMBER_NAME_MAX_LENGTH = 50` and `MEMBER_MAX_COUNT = 50`.

**Tests:** new `backend/src/test/.../services/GroupServiceTest.java`, using JUnit 5 and Mockito with mocked `NamedParameterJdbcTemplate` and `BCryptPasswordEncoder`.
- Secret rules:
  - null or blank is rejected
  - fewer than 8 characters is rejected
  - no digit or no letter is rejected
  - more than 72 bytes is rejected, including a multibyte case
  - a valid value passes
- None of the 400 error reasons contains the raw secret.
- Member names:
  - null or empty list is rejected
  - a blank entry is rejected
  - 51 characters is rejected
  - `"Bob"` together with `" bob "` is rejected as a duplicate
  - names are trimmed on output
  - more than 50 members is rejected
- Passphrase equal to the password is rejected.
- `CreateGroupDTO.toString()` contains neither secret.

**Done when:** `mvn -pl backend -am test` passes and the existing create behaviour is unchanged. This lays the groundwork for the validation part of AC1.

**Notes**
- Corrections applied: (1) letter/digit check is now ASCII-only, matching `validators.ts`, with a non-ASCII rejection test; (2) added inclusive-boundary accepts tests for 72 bytes, 8-char minimum, 50 members and a 50-char name; (3) added a null-member-entry rejection test.
- Corrections rejected: none.
- Result: 42 backend tests pass.

---

## Phase 2: Schema, transactional creation and response (the core of the issue) — DONE
**Goal:** creating a group requires all four inputs, stores both hashes, and inserts the group and its members in one transaction.

**Files**
- **New** `db-migrations/src/main/resources/db/migration/V9__groups_admin_passphrase_and_member_names_ci.sql`:
  - Start with a header comment: "dev-only data reset, approved for CON-17".
  - `delete from events;` comes first, because `events.created_by → members` is `ON DELETE RESTRICT` and could block a cascade that starts from groups. Dates, votes, RSVPs, comments and views cascade from events.
  - `delete from groups;` (members cascade).
  - `alter table groups add column admin_passphrase_hash varchar(255) not null;`
  - `create unique index uq_members_group_name_lower on members (group_id, lower(display_name));`
  - The existing V2 constraint is left in place, and no existing migration is touched.
- `CreateGroupDTO`: no further change.
- `models/groups/GetGroupDTO.java`:
  - Add `List<GetMemberDTO> members`, reusing the existing, currently unused `models/members/GetMemberDTO` (id, groupId, displayName, avatar, createdAt).
  - `getGroups()` leaves the list null or empty. If it is null, either set `@JsonInclude(NON_NULL)` on the field or always populate an empty list; pick one. A separate DTO such as `GetCreatedGroupDTO extends GetGroupDTO` would avoid changing the list response.
- `GroupService.createGroup`:
  1. Run `validateCreateGroupDTO`, extended to call the Phase 1 helpers in this order: name, password, passphrase, not-equal check, member names.
  2. Run `assertGroupNameAvailable`.
  3. Hash both secrets with the injected encoder. Make no new encoder bean.
  4. `INSERT INTO groups (name, password_hash, admin_passphrase_hash) ... RETURNING id, name, created_at`.
  5. For each normalized name, `INSERT INTO members (group_id, display_name, avatar) VALUES (...) RETURNING id, group_id, display_name, avatar, created_at`.
  6. Return the DTO with its members.
- Transaction and error handling for `createGroup`:
  - Annotate the method with `@Transactional` (`org.springframework.transaction.annotation`). The controller calls it through the Spring proxy, so the annotation takes effect.
  - Catch `DuplicateKeyException` and rethrow it as a 409 with "A group with that name already exists" (this covers the name race). Catch any other `DataIntegrityViolationException` and rethrow it as a generic 400 or 500 without the cause message, so the hash columns cannot leak through `MyExceptionHandler`.
  - Add one comment line after the member inserts, inside the transaction: `// CON-23: record group-created history entry here`. That is where history logging will hook in.
- Transaction manager: confirm a `PlatformTransactionManager` bean exists by starting the app or checking the condition report. Only if it is missing, add `@Bean DataSourceTransactionManager` to `DataSourceConfig`.
- No other `GroupController` change is needed. It still returns 201 with the service result.

**Tests**
- `GroupServiceTest`:
  - **Happy path.**
    - The encoder is called once with the password and once with the passphrase.
    - The group insert parameters contain `adminPassphraseHash` equal to the encoded value. No parameter value equals the raw passphrase.
    - One member insert runs per name, using the trimmed names.
    - The response contains the members.
  - **Validation.** Missing passphrase, empty roster and duplicate names each return 400 before any insert. `verifyNoInteractions` covers the insert calls.
  - **Atomicity.**
    - When the second member insert throws, the exception propagates and no result is returned.
    - A reflection check asserts that `createGroup` carries `@Transactional`.
  - **Name race.** `DuplicateKeyException` on the group insert becomes a 409 whose reason contains no secret.
- `AuthControllerTest`:
  - Update the create test payload to include `adminPassphrase` and `memberNames`.
  - Assert 201 and `$.members[0].displayName`.
  - Assert that `$.adminPassphrase`, `$.adminPassphraseHash` and `$.passwordHash` do not exist.

**Done when**
- AC1: a request missing the passphrase or with no members gets a 400.
- AC2: only the BCrypt hash is stored. No DTO has a passphrase field except the request DTO, which has a safe `toString`. No log line or exception message includes it.
- AC3: member rows are persisted. They are returned in the create response, and their ids appear in `GET /api/groups/{name}` `memberIds`.
- All backend tests pass.

**Notes**
- Corrections applied: (1) both BCrypt hashes now run after the name-availability check, closing the unauthenticated CPU-amplification vector; (2) `fetchMemberIds` orders by `created_at ASC, id ASC` for deterministic order; (3) `DEFAULT_AVATAR` documented as a reserved sentinel CON-20 must special-case; (4) `@Transactional(rollbackFor = Exception.class)`; (5) happy-path test now sweeps every captured insert parameter for raw secrets; (6) CRLF normalized to LF in `GetGroupDTO`/`CreateGroupDTO`.
- Corrections rejected: none.
- Transaction manager confirmed auto-configured (`DataSourceTransactionManagerAutoConfiguration` with the single user `DataSource`), so no explicit bean added to `DataSourceConfig`.
- Result: 49 backend tests pass.

---

## Phase 3: Tooling, docs and manual verification — DONE
**Goal:** keep the seed tooling and test docs working with the new contract, and record the manual rollback check.

**Files**
- `scripts/seed-data.json`: add `adminPassphrase` and `members` to each group. The SQL mode needs a pre-computed `admin_passphrase_hash`, and any seeded member names must be unique ignoring case.
- `scripts/seed.mjs`: post `{name, password, adminPassphrase, memberNames}`. The SQL mode inserts `admin_passphrase_hash`.
- `docs/TESTING_CON-16.md`:
  - Update the curl payload.
  - Add a short CON-17 section with manual checks:
    - **Rollback:** create a group with names that pass validation but break the DB, for example by temporarily dropping the service duplicate check, or by forcing a failure with a DB trigger in a scratch DB. Confirm that neither a `groups` row nor any `members` rows remain.
    - **Hash stored:** confirm `admin_passphrase_hash` starts with `$2a$`.
    - **No leaks:** grep the application logs for the test passphrase.

**Tests:** no new automated tests. Run `mvn -pl backend -am test`, then run the seed script against a freshly migrated local DB.

**Done when:** the seed script runs cleanly against V9, the docs match the contract, and the manual rollback and no-leak checks are recorded as passing.

**Notes**
- Corrections applied: (1) fixed the ambiguous member-insert SQL in `TESTING_CON-16.md` (`groups g` alias); (2) updated `scripts/README.md` table, hash paragraph and scenario example for `adminPassphrase`/`adminPassphraseHash`/`members`; (3) recorded the verification result in the CON-17 section; (4) documented the expected HTTP 500 for the rollback check; (5) added up-front scenario validation in `seed.mjs` (non-empty members, case-insensitive uniqueness, `adminPassphrase` present) for both modes; (6) credentials output now includes the admin passphrase.
- Corrections rejected: none.
- Verified against the live dev DB: V9 applied via Flyway (`9|t`), `node scripts/seed.mjs --sql` reset 2 groups with members, create returned 201 with members and `$2a$` admin hash, forced member-insert failure rolled back to 0 group/0 member rows, and the app log contained no test secrets.
- Result: 49 backend tests pass.

---

## Assumptions
- **Avatar default.** `members.avatar` is NOT NULL and the issue gives no avatar input, so initial members get a service constant `DEFAULT_AVATAR = "default"`. Choosing avatars is left to CON-20.
- **Roster size.** The roster is capped at 50 members to bound the input. The README gives no limit.
- **Secrets are hashed as received, not trimmed.** This matches how the group password works today; login compares the raw value.
- **Comparison rules.** Comparing the passphrase with the password is exact and case-sensitive. Member names keep the case the user typed; only the duplicate check ignores case.
- **List response.** `GET /api/groups` keeps its current shape.
- **Group detail.** `GET /api/groups/{name}` keeps `memberIds` and does not add names.
- **Admin rights.** The creator is just one name in the roster and gets no special flag (README "Group creator").
- **Frontend.** No frontend change is needed now. `validators.ts` already applies the same strength rules.

## Risks
- **V9 deletes all groups, members and events in every environment where it runs.** It is safe only because there is no production data yet. Confirm this before merging.
- **The automated tests cannot prove the DB rollback.** They show the annotation is present and that exceptions propagate. The real rollback depends on the transaction manager bean and the manual check.
- **`MyExceptionHandler` returns exception messages to clients.** Every insert path must catch and sanitize DB exceptions, or hashes could leak through "Failing row" details.
- **`GetGroupDTO` also feeds the list endpoint.** Adding `members` to it could change that response; the Phase 2 choice of `@JsonInclude`, an empty list or a subclass handles this.
- **BCrypt cost.** Two BCrypt hashes per create add roughly 100–200 ms. That is acceptable, but rate limiting on this public endpoint is not covered here.

## Left to other issues
- **CON-18:** wiring the create-group dialog, including the passphrase and roster inputs.
- **CON-19:** the Admin API and Admin page, including verifying, changing and resetting the admin passphrase.
- **CON-20:** creating members after the group exists, a roster API with names (group detail returns only `memberIds` for now), member selection screens and avatar choice.
- **CON-21 and CON-22:** per-group authorization, and rate limiting for login and create.
- **CON-23:** group history. The hook point is in `GroupService.createGroup`, after the member inserts and inside the transaction.
