# Testing CON-18 — Wire the create-group dialog to the API

Manual and automated test procedure for group creation from the welcome page.

> **Scope:** the create-group dialog now collects a group name, group password, admin passphrase,
> and member names, calls `POST /api/groups/create`, and on success signs the creator in and enters
> the group. Out of scope (other issues): styling and mobile layout (CON-37), the real roster on the
> member-selection screen (CON-20), client-side identity persistence beyond the JWT (CON-11),
> create/login rate limiting (CON-22), the Admin page (CON-19), and group history (CON-23).

## 1. Objectives

Verify that:

1. Submitting the dialog calls the create endpoint with name, group password, admin passphrase, and
   member names.
2. On success the user enters the group (JWT stored, navigated to member selection).
3. On failure the dialog stays open and shows the error inline, without the global error dialog.
4. Secrets are not logged by the client.

## 2. Prerequisites

- Java 17, Maven 3.6+, Node 18, PostgreSQL running.
- Database/user from the README: `convoke_db` / `convoke_user` / `secret`.
- Flyway at V9 or later (CON-17 schema). **Caution:** applying V9 migrates the schema and
  **deletes all existing groups/members/events** — dev databases only. Port 8080 free.

Build and start:

```bash
cd /home/alex-bange/IdeaProjects/convoke
mvn -pl backend -am package -DskipTests
java -jar backend/target/backend-1.0-SNAPSHOT-exec.jar
```

In another terminal:

```bash
cd frontend
npm start          # http://localhost:4200, talks to the backend on :8080
```

Use a fresh, unique group name for each run (e.g. `QA-CON18-01`).

## 3. Automated tests

```bash
cd frontend
CHROME_BIN=<path-to-chrome-or-chromium> npm run test:ci
```

Expected: **24 tests, 0 failures.** The create-dialog spec covers field collection, the
passphrase-vs-password and duplicate-member rules, the exact request body, the double-submit guard,
the success path (login + token + navigation), and the 400/409/500/network/created-but-not-signed-in
error messages.

Backend regression (unchanged by this issue):

```bash
mvn -pl backend -am test            # 49 tests
```

## 4. UI procedure

### TC-CREATE-UI-01 — Happy path enters the group

1. Open `http://localhost:4200/` and click **Create new group**.
2. Enter a unique group name (`QA-CON18-01`), a group password (`secret123`), an admin passphrase
   (`admin4567`), and at least one member name (your own).
3. Open DevTools → Network, then click **Create NEW Group**.
4. Expect:
   - One `POST /api/groups/create` with the body
     `{"name":"QA-CON18-01","password":"secret123","adminPassphrase":"admin4567","memberNames":["..."]}`.
   - The button shows a spinner while submitting.
   - On `201`, a `POST /api/auth/login` follows, and the dialog closes.
   - The app navigates to `/page/select-user/<groupId>`; `localStorage["convoke.jwt"]` is set.
   - The passphrase appears nowhere in `localStorage`.

### TC-CREATE-UI-02 — Duplicate name shows the inline error

1. Repeat the flow with an existing group name (e.g. create it once, then try again).
2. Expect `409`. The dialog stays open and shows **"A group with that name already exists"** in the
   inline red box. No global error dialog appears. No login request is sent.

### TC-CREATE-UI-03 — Weak password

1. Enter a password shorter than 8 characters (or without a letter or number).
2. Expect the field error to appear and the submit button to stay disabled. If the server is forced
   to reject (e.g. a name that only fails server-side), the inline box shows the server message.

### TC-CREATE-UI-04 — Secrets are not logged

1. With the console open, complete TC-CREATE-UI-01.
2. Expect no console output containing the group password or admin passphrase.

## 5. Exit criteria

- `npm run test:ci` is green (24 tests); `mvn -pl backend -am test` is green (49 tests).
- `npm run build` and `mvn -Pprod clean package` succeed.
- TC-CREATE-UI-01…04 behave as described.

## 6. Cleanup

Delete test groups:

```bash
psql -U convoke_user -d convoke_db -c \
  "delete from convoke_db.groups where name like 'QA-CON18-%';"
```

Stop the backend and `npm start` with Ctrl-C.

## 7. Traceability

| Acceptance criterion | Covered by |
|---|---|
| Submitting calls the endpoint with name, group password, admin passphrase, member names | `create-group-dialog.component.spec.ts` (body test), TC-CREATE-UI-01 |
| On success the user enters the group | `create-group-dialog.component.spec.ts` (login/token/navigate test), TC-CREATE-UI-01 |
| On failure the dialog shows the error | `create-group-dialog.component.spec.ts` (400/409/500/network/sign-in-failed tests), TC-CREATE-UI-02 |
| Secrets are not logged by the client | `create-group-dialog.component.spec.ts` (console-spy tests), TC-CREATE-UI-04 |
