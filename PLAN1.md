# CON-21 — Enforce per-group authorization and remove the group listing endpoint
Suggested branch: `con-21-enforce-group-authorization`

## Phase 1 — Enforce group ownership at the controller and query boundary

**Goal**

Remove the full group listing and ensure the surviving group-detail endpoint can only return the authenticated JWT’s own group.

- Remove `GET /api/groups` and its supporting `GroupService.getGroups()` method; do not replace it with a single-group listing.
- Keep `GET /api/groups/{name}` unchanged as an API route, but inject the authenticated `GroupPrincipal` and pass its stable `groupId` into `GroupService`.
- Change `getGroup`/`fetchGroup` to look up the group using both the authenticated ID and the case-insensitive path name: `id = :groupId AND lower(name) = lower(:name)`.
- Return the existing generic `404 Group not found` for both unknown names and cross-group requests. Do not load or reveal the other group before authorization.
- Leave `JwtAuthFilter` and `SecurityConfig` unchanged: the filter already establishes `GroupPrincipal`, while `POST /api/groups/create` and `GET /api/groups/check-name` already have explicit public matchers.
- Do not accept a client-supplied group ID as authoritative. Nested member/event queries must continue to use the group ID returned by the authorized group lookup.

**Files to change**

- `backend/src/main/java/com/convoke/controllers/GroupController.java`
- `backend/src/main/java/com/convoke/services/GroupService.java`
- `backend/src/test/java/com/convoke/controllers/AuthControllerTest.java`

**Tests to add or update**

In `AuthControllerTest`:

- Retarget the existing no-token, invalid-token, and expired-token protected-endpoint tests from `GET /api/groups` to `GET /api/groups/{name}`. Assert they remain `401` security regressions.
- Replace the valid-token listing test with an own-group detail test. Verify the controller calls the service with the path name and the JWT principal’s group ID, and returns `200` for that group. **Covers AC1.**
- Add a cross-group contract test: for a token belonging to group A, request group B, mock the newly scoped service call to throw `ResponseStatusException(NOT_FOUND, "Group not found")`, and assert `404`, the correct principal ID was passed, and the response contains no group-B data. **Covers AC1.**
- Add a listing-removal test using a valid JWT: `GET /api/groups` returns `404`, not a JSON array, and none of the fixture group names or IDs. Remove all mocks of the deleted `getGroups()` method so reintroduction also breaks compilation. **Covers AC2.**
- Retain and extend the public name-availability test to cover both an available and an existing name without an `Authorization` header, asserting the `exists`/`available` response semantics. Retain the public group-creation test. **Covers AC3.**

**Done when**

- A token can read only its own group detail; own-group lookup remains case-insensitive.
- Cross-group and nonexistent-group detail requests both return generic `404` responses.
- No controller or service path remains that lists every group.
- Name availability and group creation remain publicly reachable.
- Responses, authorization errors, and new logging contain no passwords, admin passphrases, hashes, JWTs, or other-group data.
- `mvn -pl backend -am test` passes, and the existing frontend suite, including welcome/create availability tests, passes with `npm run test:ci`.

**Status: DONE.** Tests: backend 52/52 passing; frontend 36/36 passing.
- Corrections applied:
  - Minor: listing-removal test now also asserts the fixture group ID is absent.
  - Minor: corrected the Phase 2 test-database username environment variable to `CONVOKE_TEST_DB_USER`, matching the machine convention.
- Corrections rejected: none.

## Phase 2 — Prove authorization and public availability against a dedicated local PostgreSQL schema

**Goal**

Add a focused full-application integration test that exercises real group creation, password verification, JWT issuance, Spring Security, authorization, SQL, and Flyway migrations against an existing local PostgreSQL service, isolated in a dedicated `convoke_test` schema. Do not add container-related dependencies or tooling.

**Files to create or change**

- Create `backend/src/test/java/com/convoke/integration/GroupAuthorizationLocalPostgresTest.java`.
  - Use `@SpringBootTest` and `@AutoConfigureMockMvc` so MockMvc exercises the real controllers, security filter chain, services, JDBC queries, and database.
  - Enable the class with JUnit environment-variable conditions only when all of these are present:
    - `CONVOKE_TEST_DB_URL`
    - `CONVOKE_TEST_DB_USER`
    - `CONVOKE_TEST_DB_PASSWORD`
  - Require `CONVOKE_TEST_DB_URL` to target the existing local `convoke_db` database, and use the fixed, dedicated schema name `convoke_test`. An absent or nonmatching configuration must leave the test disabled so it cannot accidentally migrate the development schema.
  - Use `@DynamicPropertySource` to map those values to the application’s custom `app.datasource.url`, `app.datasource.username`, and `app.datasource.password` properties.
  - Also set `app.datasource.driver-class-name=org.postgresql.Driver`, `app.datasource.schema=convoke_test`, `app.datasource.database-name=convoke_db`, `app.datasource.flyway-migrate-on-startup=true`, `app.datasource.flyway-clean-on-startup=false`, a small connection-pool size, and a test-only JWT secret.
  - Do not modify `application.yaml`, add a persistent test profile containing credentials, or fall back to the application’s default schema.
  - Ensure the dedicated schema exists before the run; it is created once with `CREATE SCHEMA IF NOT EXISTS convoke_test AUTHORIZATION convoke_user`. Do not drop or clean the schema.
  - Create unique fixtures for every test and clean up created group IDs with JDBC after each test.
- No dependency changes are required in `backend/pom.xml`; the existing Spring Boot test and PostgreSQL dependencies are sufficient.

**Tests to add**

- **AC1 — real per-group authorization:**
  - Create groups A and B through the real public creation API, with distinct members and test-only secrets.
  - Log in as group A through `/api/auth/login` and use the returned real JWT.
  - Assert group A’s detail returns `200` using both canonical and differently-cased names.
  - Assert group A’s token requesting group B returns `404`, with no group-B ID, name, member IDs, events, secrets, or token material in the response.
  - Log in as group B and repeat the own-group and cross-group assertions in the reverse direction.
- **AC2 — real listing removal:**
  - With group A’s valid JWT, assert `GET /api/groups` returns `404` and does not return a list or either created group’s data.
- **AC3 — real public welcome-page availability:**
  - Without a token, request `check-name` for group A and assert `exists=true`, `available=false`.
  - Without a token, request an unused valid group name and assert `exists=false`, `available=true`.
  - Run the existing frontend availability tests to confirm the welcome/create flow still consumes this endpoint; no production frontend rewrite is needed.

**Done when**

- A dedicated local schema named `convoke_test` exists in the existing `convoke_db` database. If it does not, request that it be provisioned rather than substituting the default schema.
- After the required reactor modules are installed, `mvn -pl backend test -Dtest=GroupAuthorizationLocalPostgresTest` is run with all three test environment variables set, and the integration class actually executes—not merely skips—and passes.
- The complete backend/reactor test suite passes with `mvn -pl backend -am test` while the same test environment variables are set, including the integration test.
- The frontend suite passes with `npm run test:ci`, and the full application packages successfully with `mvn -Pprod clean package`.
- No existing migration was edited and no new migration was introduced.
- Database credentials, group passwords, admin passphrases, hashes, and JWTs are never returned or logged by the new code or tests.
- Authorization remains read-only, so no new transaction is required. Future mutating endpoints must perform ownership checks and writes within one transaction.

**Status: DONE.** Tests: integration 3/3 passing against the real `convoke_test` schema; backend 55/55; frontend 36/36; `mvn -Pprod clean package` passes. The schema was created once with `CREATE SCHEMA IF NOT EXISTS convoke_test AUTHORIZATION convoke_user`.
- Corrections applied:
  - Minor: replaced the shared development JWT default with a distinct test-only secret.
  - Minor: added the full own-group assertions and case-insensitive lookup for group B in the reverse authorization direction.
- Corrections rejected: none.

## Assumptions

- `GET /api/groups/{name}` is currently the only endpoint that reads existing group-scoped data; the repository has no member, event, availability, admin, contact, or preference controllers yet.
- The existing name-addressed detail route is retained for minimal API churn. The token’s stable `groupId`, not its potentially stale `groupName`, is the authorization identity.
- `404` is intentional for cross-group reads, making them indistinguishable from missing groups at this endpoint.
- `GET /api/groups` is removed outright and normally produces the application’s existing unmapped-resource `404`; it is not retained as an explicit authorization endpoint.
- Group creation and case-insensitive name availability remain public. The public existence check required by the welcome page is not considered public group browsing.
- No production frontend change is necessary because no frontend code calls either the listing or group-detail endpoint.
- No token-revocation behavior is changed. ID-based scoping continues to authorize an otherwise valid token after a future group rename.
- No database schema or transaction changes are needed for this read-authorization fix.
- The default test suite may skip the local PostgreSQL integration class when its environment variables are absent, but CON-21 is not complete until a real, non-skipped run has passed.
- Provisioning the dedicated `convoke_test` schema is a one-time prerequisite. The tests neither create nor drop it and never require system-level service changes.

## Risks

- Environment-gated integration tests can be skipped unnoticed. Test output must be inspected to confirm `GroupAuthorizationLocalPostgresTest` executed; a skipped test must not be reported as verification.
- Existing migrations include destructive historical steps. The fixed `convoke_test` schema, URL guard, disabled Flyway cleaning, and prohibition on fallback datasource configuration confine them away from development data.
- The project’s Flyway version predates the local PostgreSQL version. If migration compatibility fails, report the failure rather than switching databases or expanding this issue into a Flyway upgrade.
- Removing the listing is an intentional breaking API change for any undocumented external caller, although no repository frontend caller exists.
- An unmapped listing request may pass through the existing generic 404 exception-logging path. Keep responses and logs generic and secret-free, but do not expand this issue into an exception-handler rewrite.
- Repeated integration runs can leave generic exception records from the removed-listing 404 test in the dedicated test schema. Group fixtures must still be cleaned up; broad schema cleaning is not permitted.

## Deferred to other issues

- **CON-22:** Brute-force protection and login rate limiting.
- **CON-23:** Group-history schema, action logging, API, and UI.
- **CON-19:** Admin-passphrase group management, including rename, password changes, member administration, deletion, and any associated token-invalidation policy.
- **CON-20:** Member roster and member-creation API work; new endpoints must follow the authenticated-principal group-ID convention established here.
- **CON-38:** Contact information, notification preferences, and delivery; its future group-scoped endpoints must likewise derive ownership from the JWT principal.
- **CON-11:** Local-storage persistence of group/member identity.
- **CON-15:** VPS, nginx, systemd, SSL, and other deployment work.
