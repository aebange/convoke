# Testing CON-18 — Wire the create-group dialog to the API

Manual and automated test procedure for group creation from the welcome page.

> **Scope:** the create-group dialog now collects a group name, group password, admin passphrase,
> and the creator's own name, calls `POST /api/groups/create`, and on success signs the creator in
> and enters the group. The rest of the member roster is added on the follow-up member-selection
> screen (wired in CON-20). Out of scope (other issues): styling and mobile layout (CON-37), the
> real roster on the member-selection screen (CON-20), client-side identity persistence beyond the
> JWT (CON-11), create/login rate limiting (CON-22), the Admin page (CON-19), and group history
> (CON-23).

## 1. Objectives

Verify that:

1. The dialog uses the same icon-driven inputs as the join dialog (status icons, hover/tap popovers,
   and a live group-name availability check).
2. Submitting the dialog calls the create endpoint with name, group password, admin passphrase, and
   the creator's name as the initial roster.
3. On success the user enters the group (JWT stored, navigated to member selection).
4. On failure the dialog stays open and shows the error inline, without the global error dialog.
5. Secrets are not logged by the client.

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

Expected: **27 tests, 0 failures.** The create-dialog spec covers field collection, the live
group-name availability states (available / taken / check failed), the passphrase-vs-password rule,
the exact request body (your name as the single-member roster), the double-submit guard, the success
path (login + token + navigation), and the 400/409/500/network/created-but-not-signed-in error
messages.

Backend regression (unchanged by this issue):

```bash
mvn -pl backend -am test            # 49 tests
```

## 4. UI procedure

### TC-CREATE-UI-01 — Happy path enters the group

1. Open `http://localhost:4200/` and click **Create new group**.
2. Enter a unique group name (`QA-CON18-01`), a group password (`secret123`), an admin passphrase
   (`admin4567`), and your own name (`Mike`). Expect the status icons to turn green: the group name
   shows a spinner then a green check because the name is available; the password and passphrase
   show checks once they satisfy the rules.
3. Open DevTools → Network, then click **Create NEW Group**.
4. Expect:
   - One `POST /api/groups/create` with the body
     `{"name":"QA-CON18-01","password":"secret123","adminPassphrase":"admin4567","memberNames":["Mike"]}`.
   - The button shows a spinner while submitting.
   - On `201`, a `POST /api/auth/login` follows, and the dialog closes.
   - The app navigates to `/page/select-user/<groupId>`; `localStorage["convoke.jwt"]` is set.
   - The passphrase appears nowhere in `localStorage`.

### TC-CREATE-UI-02 — Duplicate name is caught before submit

1. Type an existing group name (create a group once, then reopen the dialog and type the same name).
2. Expect the live availability check to show the red x and **"That group name is already taken"**,
   and the Create button to stay disabled, so a taken name cannot be submitted. No global error
   dialog appears and no login request is sent.
3. The `409` inline message ("A group with that name already exists") is still handled for the race
   where the name is taken between the check and submit; that path is covered by the automated spec
   (`create-group-dialog.component.spec.ts`, 409 test).

### TC-CREATE-UI-03 — Weak password

1. Enter a password shorter than 8 characters (or without a letter or number).
2. Expect the red status icon and field error to appear and the submit button to stay disabled.

### TC-CREATE-UI-04 — Secrets are not logged

1. With the console open, complete TC-CREATE-UI-01.
2. Expect no console output containing the group password or admin passphrase.

## 5. Exit criteria

- `npm run test:ci` is green (27 tests); `mvn -pl backend -am test` is green (49 tests).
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
| Submitting calls the endpoint with name, group password, admin passphrase, and the creator name | `create-group-dialog.component.spec.ts` (body test), TC-CREATE-UI-01 |
| On success the user enters the group | `create-group-dialog.component.spec.ts` (login/token/navigate test), TC-CREATE-UI-01 |
| On failure the dialog shows the error | `create-group-dialog.component.spec.ts` (400/409/500/network/sign-in-failed tests), TC-CREATE-UI-02 |
| Icon-driven inputs with live availability check | `create-group-dialog.component.spec.ts` (availability available/taken/failed tests), TC-CREATE-UI-01 |
| Secrets are not logged by the client | `create-group-dialog.component.spec.ts` (console-spy tests), TC-CREATE-UI-04 |
