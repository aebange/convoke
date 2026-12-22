# scripts

Helper scripts for local development and testing. These are **not** used in production.

## `seed.mjs` — seed test data

Seeds the local database with the scenarios in [`seed-data.json`](./seed-data.json), including
members and (for `MIKES-FRIENDS`) a varied set of events with ongoing votes, confirmed events with
RSVP responses, edits, vote resets and cancelled/archived events. Re-running it is safe: groups and
events whose names are already present are skipped in API mode and reset in `--sql` mode.

### Requirements

- Node 18+ (already required for the frontend).
- **API mode (default):** the backend must be running, because the seed goes through
  `POST /api/groups/create` and the event endpoints, and the backend applies the Flyway schema on
  startup. Event history (`EVENT_CREATED`, `EVENT_DATE_ADDED`, `EVENT_VOTE_CAST`,
  `EVENT_DATE_CONFIRMED`, `EVENT_RSVP_SET`, `EVENT_UPDATED`, `EVENT_VOTES_RESET`,
  `EVENT_CANCELLED`) is written naturally by the backend. If `psql` is available, the script also
  seeds `MEMBER_ADDED` history entries for the members and backdates archived cancelled events to
  older than the 7-day archive delay; otherwise groups, members and events are still created and a
  warning is printed.
- **`--sql` mode:** a reachable PostgreSQL and `psql`. On Windows, `psql.exe` is located
  automatically even when it is not on `PATH`.

The database `convoke_db` and user `convoke_user` must already exist. Flyway creates the schema and
tables; these scripts do not create the database.

### Usage

From the repo root:

```bash
# Default: seed through the running backend (no psql needed)
node scripts/seed.mjs

# Seed directly through psql (backend can be stopped)
node scripts/seed.mjs --sql

# Show the configured test credentials
node scripts/seed.mjs --list

# Seed just one scenario
node scripts/seed.mjs --only MIKES-FRIENDS
```

Both modes write `MEMBER_ADDED` history entries and event history for every seeded action so the
group history view has useful, complete initial activity. API mode uses `psql` only for
`MEMBER_ADDED` history and for backdating archived cancelled events.

### Default scenarios

| Group | Password | Admin passphrase | Members |
|---|---|---|---|
| `MIKES-FRIENDS` | `abc12345` | `mike-admin-1` | Mike, Sarah, Tom (8 seeded events) |
| `SECOND-GROUP` | `xyz98765` | `second-admin-2` | Alex, Jordan (no seeded events) |

`MIKES-FRIENDS` gets: a confirmed single-date event with RSVPs (`Games night`), a confirmed
consensus-voted event with RSVPs (`Beach day`), a manually confirmed event with RSVPs
(`Sunday roast`), open voting events with votes (`Hiking trip` with an added date and a details
edit, `Board game marathon` with custom `In`/`Out` options, and `Book club` after a confirmed
vote-reset edit), a recently cancelled event (`Cancelled concert`) and an archived cancelled
event (`Archived picnic`).

### Options and environment

Run `node scripts/seed.mjs --help` for every flag. Common ones:

| Option | Environment variable | Default |
|---|---|---|
| `--base-url` | `CONVOKE_BASE_URL` | `http://localhost:8080` |
| `--db-host` | `PGHOST` | `localhost` |
| `--db-port` | `PGPORT` | `5432` |
| `--db-name` | `PGDATABASE` | `convoke_db` |
| `--db-user` | `PGUSER` | `convoke_user` |
| `--db-password` | `PGPASSWORD` | `secret` |
| `--schema` | `CONVOKE_DB_SCHEMA` | `convoke_db` |

`--sql` mode uses the `passwordHash` and `adminPassphraseHash` in `seed-data.json`; API mode hashes
the plaintext `password` and `adminPassphrase` at runtime. If you change a secret, either update its
hash (cost-10 BCrypt) or just use the default API mode. Every group needs a non-empty `members`
array whose names are unique ignoring case.

### Adding a scenario

Append an entry to `groups` in `seed-data.json`:

```json
{
  "name": "NEW-GROUP",
  "password": "pass1234",
  "passwordHash": "$2a$10$...",
  "adminPassphrase": "admin1234",
  "adminPassphraseHash": "$2b$10$...",
  "members": ["Ana", "Ben"],
  "events": []
}
```

An optional `events` array describes events relative to the day the script runs. Each event's steps
run in this order: create, `addDate`, `votes`, `edit`, `confirm`, `rsvps`, `cancel`. Example:

```json
{
  "title": "Games night",
  "description": "Bring snacks.",
  "location": "The Blue Door",
  "allDay": true,
  "proposer": "Ana",
  "datesInDays": [4],
  "rsvps": [
    {"member": "Ana", "status": "GOING", "guestCount": 2},
    {"member": "Ben", "status": "MAYBE", "guestCount": 0}
  ]
}
```

Other supported fields:
- `allDay: false` with `startTime`/`endTime` (e.g. `"19:30"`, `"22:00"`).
- `votingConfig`: `{cutoffInDays, cutoffTime?, responseOptions?, resolutionMode?, membersCanAddDates?}`
  (required when `datesInDays` has more than one date).
- `addDate`: `{member, daysFromToday}` (requires a proposed voting event with members able to add dates).
- `votes`: `[{member, daysFromToday, option}]` (option label; automatic voting confirms a date early
  when every group member picks the first option on it).
- `edit`: `{member, title?, description?, location?, allDay?, startTime?, endTime?, votingConfig?,
  acknowledgeVoteReset?}` (a full-replacement update; `votingConfig` overrides only the given keys;
  changing response options with votes requires `acknowledgeVoteReset: true`).
- `confirm`: `{member, daysFromToday}` (manual confirmation by the proposer on a MANUAL voting event).
- `rsvps`: `[{member, status, guestCount?}]` (only valid once the event is confirmed).
- `cancel`: `{member, archived?}` (`archived: true` backdates `cancelled_at` past the 7-day archive delay).

Then re-run `node scripts/seed.mjs` (API mode ignores the hash fields). Use `--sql` to reset seeded
groups, events and history from scratch; API mode skips any group or event title that already exists.
