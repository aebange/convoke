# Testing CON-16 — Group Login (JWT)

Manual test procedure for the group-level authentication login flow.

> **Scope note:** group **creation** is out of scope for CON-16 (groups are seeded via SQL).
> The "Create New Group" dialog is a placeholder from earlier work — its submit handler only closes
> the dialog and does nothing else. Use the **"Enter Group Name"** flow to test this ticket, and
> seed a group via the API or SQL (section 3).

## 1. Prerequisites

- Java 17, Maven 3.6+, Node 18 (only if you build the frontend yourself), PostgreSQL running.
- Database/user from the README: `convoke_db` / `convoke_user` / `secret`.
  Flyway migrates on startup automatically (applies V1-V9).
- The default JWT secret lives in `application.yaml`; for a "real" run export
  `CONVOKE_JWT_SECRET` (Base64, at least 256-bit).

## 2. Build & run

```bash
cd /home/alex-bange/IdeaProjects/convoke
mvn -Pprod clean package          # builds Angular + backend, runs backend tests
java -jar backend/target/backend-1.0-SNAPSHOT-exec.jar
```

- Backend listens on `http://localhost:8080`; the Angular app is served same-origin from the
  jar, so open `http://localhost:8080/`.
- If your database is not at the default, override it:

  ```bash
  java -jar backend/target/backend-1.0-SNAPSHOT-exec.jar \
    --app.datasource.url=jdbc:postgresql://localhost:5432/convoke_db \
    --app.datasource.username=convoke_user \
    --app.datasource.password=secret
  ```

- Dev alternative (`ng serve`): `environment.development.ts` derives `baseUrl` from the host the
  browser used (`<current-host>:8080`), so it works via `localhost` or a LAN IP with no edits.
  Run `cd frontend && npm run start`. The packaged jar path is simpler and avoids CORS entirely.

## 3. Seed test groups

Password rules are **min 8 characters, at least one letter and one number** (`abc12345` qualifies).

Use the seed script from the repo root (Node 18; works on Windows, macOS, and Linux):

```bash
node scripts/seed.mjs          # through the running backend — no psql needed
node scripts/seed.mjs --sql    # through psql (backend can be stopped; auto-locates psql.exe)
```

This creates the scenarios in `scripts/seed-data.json` and is safe to re-run:

| Group | Password | Admin passphrase | Members |
|---|---|---|---|
| `MIKES-FRIENDS` | `abc12345` | `mike-admin-1` | Mike, Sarah, Tom |
| `SECOND-GROUP` | `xyz98765` | `second-admin-2` | Alex, Jordan |

The admin passphrase uses the same rules as the group password and must differ from it.

See [`scripts/README.md`](../scripts/README.md) for all options and how to add scenarios.

Manual alternatives:

```bash
# via the (permitAll) create endpoint
curl -i -X POST http://localhost:8080/api/groups/create \
  -H 'Content-Type: application/json' \
  -d '{"name":"MIKES-FRIENDS","password":"abc12345","adminPassphrase":"mike-admin-1","memberNames":["Mike","Sarah","Tom"]}'
# expect 201 with {"id":...,"members":[...]}; no passphrase or hash in the body

# via SQL (requires psql on PATH)
psql -U convoke_user -d convoke_db -h localhost <<'SQL'
create extension if not exists pgcrypto;
insert into groups (name, password_hash, admin_passphrase_hash)
values ('MIKES-FRIENDS', crypt('abc12345', gen_salt('bf')), crypt('mike-admin-1', gen_salt('bf')));
insert into members (group_id, display_name, avatar)
select g.id, m.name, 'default' from groups g,
  (values ('Mike'), ('Sarah'), ('Tom')) as m(name)
where lower(g.name) = 'mikes-friends';
SQL
```

## 4. Browser / UI tests

Open `http://localhost:8080/` with DevTools → Network + Application → Local Storage.

1. **Unknown group locks password** — landing → "Enter Group Name" → type `NOPE-GROUP`.
   Expect: "No group found with that name"; the password field is disabled.
2. **Case-insensitive unlock** — replace with `mikes-friends` (lowercase).
   Expect: the password field enables; Network shows
   `GET /api/groups/check-name?name=mikes-friends` returning `exists:true`.
3. **Name format / length** — enter `bad name` → "Use letters, numbers, hyphens, or underscores";
   enter 51+ characters → length error.
4. **Password rules** — `abc` → "at least 8 characters"; `abcdefgh` → "include a number";
   `12345678` → "include a letter". Continue stays disabled.
5. **Wrong password** — valid name + `abc12345x` → Continue.
   Expect: inline "Invalid group name or password", **no** global error dialog, form values preserved.
6. **Success** — valid name + `abc12345` → Continue.
   Expect: navigates to `/page/select-user/<groupId>`, and `localStorage["convoke.jwt"]` is set.
   Decode the JWT payload (base64url) to verify claims:

   ```bash
   TOKEN=<paste the token>
   node -e "console.log(JSON.parse(Buffer.from(process.argv[1].split('.')[1],'base64url')))" "$TOKEN"
   ```

   Verify `groupId`, `groupName`, and `exp - iat ≈ 30 days`.

## 5. Route guard tests

7. **Unauthenticated shell blocked** — DevTools: `localStorage.removeItem('convoke.jwt')`, then
   visit `/page/<groupId>/events`. Expect a redirect to `/`.
8. **Wrong-group URL blocked** — log in again, then visit `/page/999999/events` (different id).
   Expect a redirect to `/page/<yourGroupId>/events`.
9. **Malformed token** — `localStorage.setItem('convoke.jwt', localStorage.getItem('convoke.jwt').slice(0,-3)+'xxx')`,
   then reload a `/page/...` URL. Expect a redirect to `/` (guard treats it as unauthenticated).

> Note: the app's feature screens do not call the API yet, so the interceptor's
> "non-login 401 → logout" branch cannot be triggered from the UI in this ticket. It is covered
> by backend 401 behavior plus the interceptor logic. Add a temporary API call (or a unit spec)
> if you want to exercise it directly.

## 6. API tests (curl)

```bash
B=http://localhost:8080

# protected without a token
curl -i $B/api/groups                                   # 401

# check-name is public and case-insensitive
curl -s "$B/api/groups/check-name?name=MIKES-FRIENDS"   # {"exists":true,"available":false,...}
curl -s "$B/api/groups/check-name?name=nope"            # {"exists":false,"available":true,...}

# login: wrong password and unknown group must be identical
curl -i -X POST $B/api/auth/login -H 'Content-Type: application/json' \
  -d '{"groupName":"MIKES-FRIENDS","password":"wrongpass1"}'   # 401 "Invalid group name or password"
curl -i -X POST $B/api/auth/login -H 'Content-Type: application/json' \
  -d '{"groupName":"ghost","password":"abc12345"}'             # same 401 body

# success + use the token
TOKEN=$(curl -s -X POST $B/api/auth/login -H 'Content-Type: application/json' \
  -d '{"groupName":"MIKES-FRIENDS","password":"abc12345"}' | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
curl -i $B/api/groups -H "Authorization: Bearer $TOKEN"        # 200
curl -i $B/api/groups -H "Authorization: Bearer garbage"       # 401 + WWW-Authenticate: Bearer

# static / SPA from the packaged jar
curl -i $B/page/1/events                                       # 200 text/html
curl -i $B/                                                   # 200 text/html
```

## 7. Database checks

```bash
psql -U convoke_user -d convoke_db -h localhost -c \
  "select version, description, success from flyway_schema_history order by installed_rank desc limit 3;"  # 9,8,7 success

psql -U convoke_user -d convoke_db -h localhost -c \
  "select to_regclass('sessions');"                              # NULL (dropped)

psql -U convoke_user -d convoke_db -h localhost -c \
  "select indexname from pg_indexes where tablename='groups';"   # includes uq_groups_name_lower

psql -U convoke_user -d convoke_db -h localhost -c \
  "select column_name from information_schema.columns where table_name='groups' and column_name='admin_passphrase_hash';"  # one row

psql -U convoke_user -d convoke_db -h localhost -c \
  "select indexname from pg_indexes where tablename='members';" # includes uq_members_group_name_lower
```

## 8. Cleanup

```bash
psql -U convoke_user -d convoke_db -h localhost -c \
  "delete from groups where lower(name) in ('mikes-friends','second-group');"
```

On Windows without `psql` on `PATH`, use the full path or run the delete from pgAdmin/IntelliJ.

In the browser: DevTools → Application → Local Storage → remove `convoke.jwt`.
Stop the jar with Ctrl-C.

## 9. CON-17 manual checks (group creation)

These need a running PostgreSQL and the backend. The automated suite only proves the
`@Transactional` annotation is present and that failures propagate; the checks below prove the
rollback against a real database.

**Rollback (group row plus members are one transaction).** Force the second member insert to fail
with a temporary trigger, then confirm nothing was committed:

```bash
psql -U convoke_user -d convoke_db -h localhost <<'SQL'
create or replace function fail_named_member() returns trigger as $$
begin
  if new.display_name = 'FAILTRIGGER' then
    raise exception 'forced failure';
  end if;
  return new;
end; $$ language plpgsql;
create trigger trg_fail_named_member before insert on members
for each row execute function fail_named_member();
SQL

curl -i -X POST http://localhost:8080/api/groups/create -H 'Content-Type: application/json' \
  -d '{"name":"ROLLBACK-GROUP","password":"abc12345","adminPassphrase":"admin-rollback-1","memberNames":["Alice","FAILTRIGGER"]}'
# expect 500 (the trigger's RAISE is not a duplicate-key error); what matters is the counts below

psql -U convoke_user -d convoke_db -h localhost -c \
  "select count(*) from groups where name='ROLLBACK-GROUP';"          # 0
psql -U convoke_user -d convoke_db -h localhost -c \
  "select count(*) from members where display_name in ('Alice','FAILTRIGGER');"  # 0

psql -U convoke_user -d convoke_db -h localhost -c \
  "drop trigger trg_fail_named_member on members; drop function fail_named_member();"
```

**Admin passphrase stored hashed.** After a successful create:

```bash
psql -U convoke_user -d convoke_db -h localhost -c \
  "select left(admin_passphrase_hash, 4) from groups where name='MIKES-FRIENDS';"  # \$2a\$ or \$2b\$
```

**No leaks.** Grep the backend log for the passphrase used in the request; there should be no match,
and the create response body must contain neither `adminPassphrase` nor any hash field.

**Result (2026-11-29, V9):** rollback left 0 `groups` and 0 `members` rows (HTTP 500 as expected);
the stored `admin_passphrase_hash` began `$2a$`; grepping the log for both test secrets returned nothing.

## Expected results summary

- Unknown name keeps the password field locked; the existence check is case-insensitive.
- Password strength is enforced client-side (min 8, letter + number).
- Wrong password and unknown group return the identical generic 401.
- A successful login stores a JWT with a `groupId` claim and ~30-day expiry and navigates to
  member selection.
- Guards block unauthenticated and cross-group URLs.
- `check-name` and `create` are public; everything else under `/api/**` returns 401 without a
  valid token.
- SPA deep links and static assets are served from the packaged jar.
