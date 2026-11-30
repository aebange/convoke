# Testing CON-17 — Group creation: admin passphrase and initial member roster

Manual and automated test procedure for the extended group-creation flow.

> **Scope:** `POST /api/groups/create` now requires a group name, group password, admin
> passphrase, and at least one member name; it stores both secrets hashed and persists the roster
> in one transaction. Out of scope (other issues): the Admin API/UI (CON-19), the create-group
> dialog (CON-18), the named roster API and member selection (CON-20), per-group authorization
> (CON-21), login rate limiting (CON-22), and group history (CON-23).

## 1. Objectives

Verify that:

1. Creation requires all four inputs and rejects missing/weak input with 400.
2. The admin passphrase is stored only as a BCrypt hash and never appears in any response,
   log line, or exception message.
3. Initial members are persisted and returned with the created group.
4. Group row + member rows commit or roll back as a single transaction.
5. The V9 migration and seed tooling work against a real database.
6. Existing behavior (login, `check-name`, group list) still works.

## 2. Prerequisites

- Java 17, Maven 3.6+, Node 18, PostgreSQL running.
- Database/user from the README: `convoke_db` / `convoke_user` / `secret`.
- Flyway must be at V9 (V9 **deletes all existing groups/members/events** — dev only).
- Port 8080 free if you start the app for the manual checks.

Build and start:

```bash
cd /home/alex-bange/IdeaProjects/convoke
mvn -pl backend -am test                 # automated suite
mvn -pl backend -am package -DskipTests  # runnable jar
java -jar backend/target/backend-1.0-SNAPSHOT-exec.jar
```

Or apply migrations without starting the app:

```bash
mvn -pl db-migrations flyway:migrate
```

## 3. Test data

Seed with `node scripts/seed.mjs --sql` (or `node scripts/seed.mjs` with the backend up):

| Group | Password | Admin passphrase | Members |
|---|---|---|---|
| `MIKES-FRIENDS` | `abc12345` | `mike-admin-1` | Mike, Sarah, Tom |
| `SECOND-GROUP` | `xyz98765` | `second-admin-2` | Alex, Jordan |

Use a fresh, unique group name for each create test (e.g. `QA-CON17-01`) so runs are repeatable.
All examples below use `B=http://localhost:8080`.

## 4. Automated tests

```bash
mvn -pl backend -am test
```

Expected: **49 tests, 0 failures** (`GroupServiceTest` = 31, `AuthControllerTest` = 10,
`JwtServiceTest` = 5, `GroupDetailsServiceTest` = 3). Coverage added by CON-17:

| Test area | Located in | What it proves |
|---|---|---|
| Secret rules (required, 8+ chars, ASCII letter+digit, ≤72 bytes, multibyte) | `GroupServiceTest` | Password/passphrase validation |
| Error reasons never contain the raw secret | `GroupServiceTest` | No leakage via 400 messages |
| Passphrase equals password rejected | `GroupServiceTest` | Distinct secrets |
| Member rules (required, trim, 50-char limit, CI duplicates, 50-member cap) | `GroupServiceTest` | Roster validation |
| `CreateGroupDTO.toString()` hides secrets | `GroupServiceTest` | No secret in logs |
| Happy path hashes both secrets, inserts each member, returns members | `GroupServiceTest` | AC1–AC3 |
| Missing passphrase / empty roster / duplicate names → 400 before any insert | `GroupServiceTest` | Validation precedes writes |
| Second member insert failure propagates; `@Transactional` present (reflection) | `GroupServiceTest` | Atomicity intent |
| `DuplicateKeyException` on group insert → 409, no secret in reason | `GroupServiceTest` | Name race |
| 201 + `members[0].displayName`; no `adminPassphrase`/`adminPassphraseHash`/`passwordHash` | `AuthControllerTest` | Response shape |

> The automated suite does **not** touch a real database, so it cannot prove physical rollback or
> the stored hash format. Sections 6 and 7 cover those.

## 5. Validation matrix (API)

Each case posts to `/api/groups/create`. Use valid values for the fields not under test:
`name="QA-CON17-V"`, `password="secret123"`, `adminPassphrase="admin4567"`, `memberNames=["Ana"]`.

| ID | Variation | Expected |
|---|---|---|
| V-01 | Omit `name` | 400 `Group name is required` |
| V-02 | `name` = 51 chars | 400 `Group name must be 50 characters or fewer` |
| V-03 | `name` = `"bad name"` | 400 `Group name may only contain letters, numbers, hyphens, and underscores` |
| V-04 | Omit `password` | 400 `Group password is required` |
| V-05 | `password` = `"short1"` (6) | 400 `Group password must be at least 8 characters` |
| V-06 | `password` = `"abcdefgh"` (no digit) | 400 `Group password must contain at least one letter and one number` |
| V-07 | `password` = `"12345678"` (no letter) | 400 same message |
| V-08 | `password` = `"パスワード１"` (no ASCII letter/digit) | 400 same message |
| V-09 | `password` = 73 ASCII bytes (`"a"*72 + "1"`) | 400 `Group password must be 72 bytes or fewer` |
| V-10 | `password` boundary = `"a"*71 + "1"` (72 bytes) | 201 (valid) |
| V-11 | Omit `adminPassphrase` | 400 `Admin passphrase is required` |
| V-12 | `adminPassphrase` fails strength rules | 400 with `Admin passphrase ...` message |
| V-13 | `adminPassphrase` == `password` | 400 `Admin passphrase must be different from the group password` |
| V-14 | Omit `memberNames` / empty array | 400 `At least one member name is required` |
| V-15 | `memberNames` = `["   "]` | 400 `Member name is required` |
| V-16 | a member name of 51 chars | 400 `Member name must be 50 characters or fewer` |
| V-17 | `memberNames` = `["Bob", " bob "]` | 400 `Member names must be unique` |
| V-18 | 51 member names | 400 `A group may have at most 50 members` |
| V-19 | exactly 50 distinct member names | 201 |
| V-20 | member name of exactly 50 chars | 201 |
| V-21 | malformed JSON body | 400 `Request body is missing or malformed` |

Error bodies come from `ExceptionController`; assert the HTTP status and that the reason contains
the quoted text. For V-04…V-09 and V-12, also assert the body does **not** contain the submitted
secret.

## 6. Functional and security procedures

### TC-CREATE-01 — Happy path

```bash
curl -i -X POST $B/api/groups/create -H 'Content-Type: application/json' -d '{
  "name":"QA-CON17-01",
  "password":"secret123",
  "adminPassphrase":"admin4567",
  "memberNames":["Ana","Ben"]
}'
```

Expect `201` and a body shaped like:

```json
{"id":5014,"name":"QA-CON17-01","createdAt":"2026-11-29T23:11:38.58",
 "members":[
  {"id":5015,"groupId":5014,"displayName":"Ana","avatar":"default","createdAt":"..."},
  {"id":5016,"groupId":5014,"displayName":"Ben","avatar":"default","createdAt":"..."}]}
```

Assert: both members present, `avatar="default"`, input order preserved, and **no**
`password`/`passwordHash`/`adminPassphrase`/`adminPassphraseHash` fields.

### TC-CREATE-02 — Members are trimmed

Post `memberNames:[" Ana ","Ben "]`; expect members `"Ana"` and `"Ben"`.

### TC-CREATE-03 — Duplicate (case-insensitive) group name

```bash
curl -i -X POST $B/api/groups/create -H 'Content-Type: application/json' -d '{
  "name":"mikes-friends","password":"secret123","adminPassphrase":"admin4567","memberNames":["Ana"]
}'
```

Expect `409` `A group with that name already exists` (seed `MIKES-FRIENDS` first).

### TC-SEC-01 — Admin passphrase stored hashed

```bash
psql -U convoke_user -d convoke_db -h localhost -c \
  "select left(admin_passphrase_hash,4), length(admin_passphrase_hash)
   from convoke_db.groups where name='QA-CON17-01';"
```

Expect a prefix of `$2a$` or `$2b$` and length 60 (BCrypt). It must not equal `admin4567`.

### TC-SEC-02 — No secrets in responses

Re-run the happy-path request and grep the body:

```bash
curl -s -X POST $B/api/groups/create -H 'Content-Type: application/json' -d '{
  "name":"QA-CON17-02","password":"secret123","adminPassphrase":"admin4567","memberNames":["Ana"]
}' | grep -Ei 'secret123|admin4567|passwordHash|adminPassphrase' && echo LEAK || echo clean
```

Expect `clean`.

### TC-SEC-03 — No secrets in logs

```bash
grep -E 'secret123|admin4567' /tmp/convoke-con17.log && echo LEAK || echo "no secrets in log"
```

(Adjust the log path to however you started the backend.) Expect no matches.

### TC-DETAIL-01 — Members appear in group detail

```bash
TOKEN=$(curl -s -X POST $B/api/auth/login -H 'Content-Type: application/json' \
  -d '{"groupName":"QA-CON17-01","password":"secret123"}' \
  | sed -n 's/.*"token":"\([^"]*\)".*/\1/p')
curl -s $B/api/groups/QA-CON17-01 -H "Authorization: Bearer $TOKEN"
```

Expect `memberIds` to contain the ids from TC-CREATE-01, in ascending `created_at, id` order. This is
the only roster representation this issue provides; names come with CON-20.

### TC-LIST-01 — Group list is unchanged

```bash
curl -s $B/api/groups -H "Authorization: Bearer $TOKEN"
```

Expect each group to have `id`, `name`, `createdAt` and **no** `members` key (the field is
`@JsonInclude(NON_NULL)` and `getGroups()` leaves it null).

## 7. Transaction / rollback procedure

Proves the group row and member rows commit or roll back together against a real database.

```bash
# 1. Install a trigger that fails one specific member name.
psql -U convoke_user -d convoke_db -h localhost <<'SQL'
set search_path to convoke_db;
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

# 2. Create a group whose second member trips the trigger.
curl -i -X POST $B/api/groups/create -H 'Content-Type: application/json' -d '{
  "name":"QA-CON17-ROLLBACK","password":"abc12345",
  "adminPassphrase":"admin-rollback-1","memberNames":["Alice","FAILTRIGGER"]
}'
# expect 500 (the RAISE is not a duplicate-key error); what matters is the counts below

# 3. Nothing may remain from the failed request.
psql -U convoke_user -d convoke_db -h localhost -c \
  "select count(*) from convoke_db.groups where name='QA-CON17-ROLLBACK';"   # 0
psql -U convoke_user -d convoke_db -h localhost -c \
  "select count(*) from convoke_db.members m join convoke_db.groups g on g.id=m.group_id
   where g.name='QA-CON17-ROLLBACK';"                                       # 0

# 4. Remove the trigger.
psql -U convoke_user -d convoke_db -h localhost -c \
  "set search_path to convoke_db; drop trigger trg_fail_named_member on members; drop function fail_named_member();"
```

## 8. Migration and seed procedure

```bash
# Schema at V9
psql -U convoke_user -d convoke_db -h localhost -c \
  "select version, success from convoke_db.flyway_schema_history order by installed_rank desc limit 1;"  # 9 | t

psql -U convoke_user -d convoke_db -h localhost -c \
  "select column_name from information_schema.columns
   where table_schema='convoke_db' and table_name='groups' and column_name='admin_passphrase_hash';"     # one row

psql -U convoke_user -d convoke_db -h localhost -c \
  "select indexname from pg_indexes where schemaname='convoke_db' and tablename='members';"               # includes uq_members_group_name_lower

# Seed both modes (API mode needs the backend running)
node scripts/seed.mjs --sql
node scripts/seed.mjs
node scripts/seed.mjs --list        # prints group / password / admin passphrase
```

Expect: both modes report `reset 2 group(s)` / `2 created, 0 already present`, and each seeded group
has the members listed in section 3. Re-running `--sql` must remain safe (it deletes then reinserts).
`--sql` also fails fast if a scenario is missing `passwordHash`, `adminPassphraseHash`,
`adminPassphrase`, or a non-empty, case-insensitively unique `members` list.

## 9. Regression checks

| Check | Command | Expected |
|---|---|---|
| Login still works | `POST /api/auth/login` with `MIKES-FRIENDS` / `abc12345` | 200 + token |
| Wrong password generic | same with `wrongpass1` | 401 `Invalid group name or password` |
| check-name public | `GET /api/groups/check-name?name=MIKES-FRIENDS` | `exists:true` |
| Existing group detail | `GET /api/groups/MIKES-FRIENDS` with token | 200, `memberIds` present |

## 10. Exit criteria

- `mvn -pl backend -am test` is green (49 tests).
- All validation-matrix rows (V-01…V-21) return the expected status and reason.
- TC-CREATE-01/02/03, TC-SEC-01/02/03, TC-DETAIL-01, TC-LIST-01 pass.
- Section 7 leaves 0 group rows and 0 member rows after the forced failure.
- Section 8 shows V9 applied and both seed modes succeed.

## 11. Cleanup

```bash
psql -U convoke_user -d convoke_db -h localhost -c \
  "delete from convoke_db.groups where name like 'QA-CON17-%';"
```

Delete any trigger/function if a rollback test was interrupted (section 7, step 4). Stop the backend
with Ctrl-C.

## 12. Traceability

| Acceptance criterion | Covered by |
|---|---|
| Requires name, group password, admin passphrase, ≥1 member | V-01…V-21, TC-CREATE-01 |
| Passphrase stored hashed, never returned | TC-SEC-01/02/03, `AuthControllerTest`, `CreateGroupDTO.toString` test |
| Initial members persisted and returned with group detail | TC-CREATE-01, TC-DETAIL-01, `GroupServiceTest` happy path |
| Single transaction | Section 7, `@Transactional` reflection test |
