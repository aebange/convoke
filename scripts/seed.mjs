#!/usr/bin/env node
// Seeds a local/dev Convoke database with the test scenarios in seed-data.json:
// groups, members, their events (details, candidate dates, votes, RSVPs, edits,
// cancellations and archived cancellations) and the resulting group history.
//
// Default mode talks to the running backend over HTTP, so it needs no psql and
// works the same on Windows, macOS, and Linux. It requires the backend to be up
// (which is also what applies the Flyway schema). Events are created through
// the real API, so their history entries are written by the backend itself;
// psql (when available) is only used to add MEMBER_ADDED history for the
// initial members and to backdate archived cancellations.
//
// --sql mode writes directly through psql. It works with the backend stopped and
// auto-locates psql.exe on Windows (including when it is not on PATH). That path
// needs a reachable database and an already-migrated schema; it mirrors the
// backend's event rows and group_history entries.

import {dirname, join} from 'node:path';
import {fileURLToPath} from 'node:url';
import {spawnSync} from 'node:child_process';
import {existsSync, readFileSync, readdirSync} from 'node:fs';

const HERE = dirname(fileURLToPath(import.meta.url));
const SEED_FILE = join(HERE, 'seed-data.json');

const MAX_CANDIDATE_DAYS_AHEAD = 365;
const MIN_VOTE_OPTIONS = 2;
const MAX_VOTE_OPTIONS = 6;
const MAX_VOTE_OPTION_LENGTH = 40;
const ARCHIVE_BACKDATE_DAYS = 8;
const RESOLUTION_MODES = new Set(['AUTOMATIC', 'MANUAL']);
const RSVP_STATUSES = new Set(['GOING', 'MAYBE', 'NOT_GOING']);
const TIME_PATTERN = /^([01]\d|2[0-3]):[0-5]\d(?::[0-5]\d)?$/;

const argv = process.argv.slice(2);

function hasFlag(name) {
  return argv.includes(`--${name}`);
}

function option(name, fallback) {
  const index = argv.indexOf(`--${name}`);
  return index >= 0 && argv[index + 1] ? argv[index + 1] : fallback;
}

function fail(message) {
  console.error(`\n[seed] ERROR: ${message}\n`);
  process.exit(1);
}

function info(message) {
  console.log(`[seed] ${message}`);
}

// ---------------------------------------------------------------------------
// Configuration
// ---------------------------------------------------------------------------
const useSql = hasFlag('sql');
const baseUrl = option('base-url', process.env.CONVOKE_BASE_URL || 'http://localhost:8080')
  .replace(/\/+$/, '');

const db = {
  host: option('db-host', process.env.PGHOST || 'localhost'),
  port: option('db-port', process.env.PGPORT || '5432'),
  name: option('db-name', process.env.PGDATABASE || 'convoke_db'),
  user: option('db-user', process.env.PGUSER || 'convoke_user'),
  password: option('db-password', process.env.PGPASSWORD || 'secret'),
  schema: option('schema', process.env.CONVOKE_DB_SCHEMA || 'convoke_db'),
};

if (hasFlag('help') || hasFlag('h')) {
  console.log(`
Usage: node scripts/seed.mjs [options]

Default: seed through the running backend at http://localhost:8080 (no psql needed).
--sql:   seed through psql instead (backend may be stopped; psql is auto-located).

Options:
  --sql                  Use psql instead of the HTTP API.
  --base-url <url>       Backend base URL (default: ${baseUrl}).
  --db-host <host>       Database host for --sql (default: ${db.host}).
  --db-port <port>       Database port for --sql (default: ${db.port}).
  --db-name <name>       Database name for --sql (default: ${db.name}).
  --db-user <user>       Database user for --sql (default: ${db.user}).
  --db-password <pass>   Database password for --sql (default: from PGPASSWORD).
  --schema <schema>      Database schema for --sql (default: ${db.schema}).
  --only <name>          Seed only the group with this name.
  --list                 Print the configured scenarios and exit.
  --help                 Show this help.
`);
  process.exit(0);
}

let seed;
try {
  seed = JSON.parse(readFileSync(SEED_FILE, 'utf8'));
} catch (error) {
  fail(`could not read ${SEED_FILE}: ${error.message}`);
}

let groups = Array.isArray(seed.groups) ? seed.groups : [];
const only = option('only', null);
if (only) {
  groups = groups.filter((group) => group.name.toLowerCase() === only.toLowerCase());
  if (groups.length === 0) {
    fail(`no scenario named "${only}" in seed-data.json`);
  }
}

if (groups.length === 0) {
  fail('seed-data.json defines no groups');
}

// ---------------------------------------------------------------------------
// Shared scenario helpers (validation, API execution and SQL generation)
// ---------------------------------------------------------------------------
function memberKey(name) {
  return String(name ?? '').trim().toLowerCase();
}

function memberDisplayName(member) {
  if (member && typeof member === 'object' && !Array.isArray(member)) {
    return member.displayName;
  }
  return member;
}

function memberTimeZone(member) {
  if (member && typeof member === 'object' && !Array.isArray(member)) {
    return member.timeZone;
  }
  return undefined;
}

function supportedTimeZones() {
  if (typeof Intl.supportedValuesOf === 'function') {
    return new Set(['UTC', ...Intl.supportedValuesOf('timeZone')]);
  }
  return new Set(['UTC', 'Europe/London', 'America/New_York', 'Asia/Tokyo', 'America/Los_Angeles']);
}

const TIME_ZONES = supportedTimeZones();

function canonicalMember(group, name) {
  if (name === null || name === undefined || !Array.isArray(group.members)) {
    return null;
  }
  const key = memberKey(name);
  if (!key) {
    return null;
  }
  const found = group.members.find((member) => memberKey(memberDisplayName(member)) === key);
  return found === undefined ? null : String(memberDisplayName(found)).trim();
}

function pad2(value) {
  return String(value).padStart(2, '0');
}

function dateInDays(days, now) {
  const date = new Date(now.getFullYear(), now.getMonth(), now.getDate());
  date.setDate(date.getDate() + days);
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`;
}

function isValidTime(value) {
  return typeof value === 'string' && TIME_PATTERN.test(value.trim());
}

function normalizeTime(value) {
  if (value === null || value === undefined) {
    return null;
  }
  const trimmed = String(value).trim();
  return trimmed.length === 5 ? `${trimmed}:00` : trimmed;
}

function normalizeOptionalText(value) {
  if (value === null || value === undefined) {
    return null;
  }
  const trimmed = String(value).trim();
  return trimmed.length > 0 ? trimmed : null;
}

function cutoffInstant(votingConfig, now) {
  const [year, month, day] = dateInDays(votingConfig.cutoffInDays, now)
    .split('-')
    .map(Number);
  const time = votingConfig.cutoffTime;
  if (time !== undefined && time !== null && String(time).trim().length > 0) {
    const parts = String(time).trim().split(':').map(Number);
    return new Date(year, month - 1, day, parts[0], parts[1], parts[2] ?? 0, 0).toISOString();
  }
  return new Date(year, month - 1, day, 23, 59, 59, 999).toISOString();
}

function resolveEventVotingConfig(event, now) {
  if (!event.votingConfig) {
    return null;
  }
  const config = event.votingConfig;
  return {
    votingCutoff: cutoffInstant(config, now),
    responseOptions: (config.responseOptions ?? ['Yes', 'No']).map((label) => String(label).trim()),
    resolutionMode: config.resolutionMode ?? 'AUTOMATIC',
    membersCanAddDates: config.membersCanAddDates !== undefined
      ? Boolean(config.membersCanAddDates) : true,
  };
}

function baseEventDetails(event) {
  const allDay = event.allDay === undefined ? true : Boolean(event.allDay);
  return {
    title: String(event.title).trim(),
    description: normalizeOptionalText(event.description),
    location: normalizeOptionalText(event.location),
    allDay,
    startTime: allDay ? null : normalizeTime(event.startTime),
    endTime: allDay ? null : normalizeTime(event.endTime),
  };
}

function sameStringList(left, right) {
  return left.length === right.length && left.every((value, index) => value === right[index]);
}

function describeEventChanges(before, after) {
  const changes = [];
  if (before.title !== after.title) {
    changes.push(`title "${before.title}" -> "${after.title}"`);
  }
  if (before.description !== after.description) {
    changes.push('description');
  }
  if (before.location !== after.location) {
    changes.push('location');
  }
  if (before.allDay !== after.allDay
    || before.startTime !== after.startTime
    || before.endTime !== after.endTime) {
    changes.push('time');
  }
  const beforeVoting = before.votingConfig;
  const afterVoting = after.votingConfig;
  if ((beforeVoting?.votingCutoff ?? null) !== (afterVoting?.votingCutoff ?? null)) {
    changes.push('voting cutoff');
  }
  if (!sameStringList(beforeVoting?.responseOptions ?? [], afterVoting?.responseOptions ?? [])) {
    changes.push('response options');
  }
  if ((beforeVoting?.resolutionMode ?? null) !== (afterVoting?.resolutionMode ?? null)) {
    changes.push('resolution mode');
  }
  if ((beforeVoting?.membersCanAddDates ?? null) !== (afterVoting?.membersCanAddDates ?? null)) {
    changes.push('members can add dates');
  }
  return changes.join('; ');
}

function rsvpDetails(title, status, guestCount) {
  const count = status === 'NOT_GOING' ? 0 : guestCount;
  return `${title}: ${status}, ${count} ${count === 1 ? 'guest' : 'guests'}`;
}

function confirmationDetails(date, method) {
  return `${date} (${method})`;
}

function validateResponseOptionList(options, label, problems) {
  if (!Array.isArray(options) || options.length < MIN_VOTE_OPTIONS
    || options.length > MAX_VOTE_OPTIONS) {
    problems.push(`${label}: responseOptions must have between ${MIN_VOTE_OPTIONS} and ${MAX_VOTE_OPTIONS} entries`);
    return;
  }
  const seen = new Set();
  for (const raw of options) {
    const option = typeof raw === 'string' ? raw.trim() : '';
    if (!option) {
      problems.push(`${label}: response options cannot be blank`);
    } else if (option.length > MAX_VOTE_OPTION_LENGTH) {
      problems.push(`${label}: each response option must be ${MAX_VOTE_OPTION_LENGTH} characters or fewer`);
    } else if (seen.has(option.toLowerCase())) {
      problems.push(`${label}: response options must be unique ignoring case`);
    } else {
      seen.add(option.toLowerCase());
    }
  }
}

function validateScenarios() {
  const problems = [];
  for (const group of groups) {
    if (!group.adminPassphrase) {
      problems.push(`${group.name} (no adminPassphrase)`);
    }
    if (!Array.isArray(group.members) || group.members.length === 0) {
      problems.push(`${group.name} (no members)`);
      continue;
    }
    const seen = new Set();
    for (const member of group.members) {
      const name = memberDisplayName(member);
      const key = String(name ?? '').trim().toLowerCase();
      if (!key) {
        problems.push(`${group.name} (blank member name)`);
      } else if (seen.has(key)) {
        problems.push(`${group.name} (duplicate member "${name}")`);
      } else {
        seen.add(key);
      }
      const timeZone = String(memberTimeZone(member) ?? '').trim();
      if (!timeZone || timeZone.length > 64
        || (timeZone !== 'UTC' && (!timeZone.includes('/') || !TIME_ZONES.has(timeZone)))) {
        problems.push(`${group.name} (invalid timezone "${timeZone}" for "${name}")`);
      }
    }

    if (group.events === undefined) {
      continue;
    }
    if (!Array.isArray(group.events)) {
      problems.push(`${group.name}: events must be an array`);
      continue;
    }
    const seenTitles = new Set();
    for (const event of group.events) {
      const label = `${group.name}/${event && typeof event.title === 'string'
        ? event.title.trim() || '<event>' : '<event>'}`;
      if (!event || typeof event !== 'object' || Array.isArray(event)) {
        problems.push(`${label}: event must be an object`);
        continue;
      }
      const title = typeof event.title === 'string' ? event.title.trim() : '';
      if (!title) {
        problems.push(`${label}: title is required`);
      } else if (title.length > 200) {
        problems.push(`${label}: title must be 200 characters or fewer`);
      } else if (seenTitles.has(title.toLowerCase())) {
        problems.push(`${label}: duplicate event title`);
      } else {
        seenTitles.add(title.toLowerCase());
      }
      if (event.description !== undefined && event.description !== null
        && (typeof event.description !== 'string' || event.description.trim().length > 2000)) {
        problems.push(`${label}: description must be a string of 2000 characters or fewer`);
      }
      if (event.location !== undefined && event.location !== null
        && (typeof event.location !== 'string' || event.location.trim().length > 200)) {
        problems.push(`${label}: location must be a string of 200 characters or fewer`);
      }
      const proposer = canonicalMember(group, event.proposer);
      if (!proposer) {
        problems.push(`${label}: proposer must be a group member`);
      }
      const allDay = event.allDay === undefined ? true : event.allDay;
      if (typeof allDay !== 'boolean') {
        problems.push(`${label}: allDay must be a boolean`);
      } else if (allDay) {
        if (event.startTime !== undefined && event.startTime !== null) {
          problems.push(`${label}: an all-day event cannot have startTime or endTime`);
        }
        if (event.endTime !== undefined && event.endTime !== null) {
          problems.push(`${label}: an all-day event cannot have startTime or endTime`);
        }
      } else {
        if (!isValidTime(event.startTime)) {
          problems.push(`${label}: a timed event requires a valid startTime`);
        }
        if (event.endTime !== undefined && event.endTime !== null) {
          if (!isValidTime(event.endTime)) {
            problems.push(`${label}: endTime is invalid`);
          } else if (isValidTime(event.startTime)
            && normalizeTime(event.endTime) <= normalizeTime(event.startTime)) {
            problems.push(`${label}: endTime must be after startTime`);
          }
        }
      }
      const datesInDays = event.datesInDays === undefined ? [] : event.datesInDays;
      const datesValid = Array.isArray(datesInDays)
        && datesInDays.every((day) => Number.isInteger(day)
          && day >= 0 && day <= MAX_CANDIDATE_DAYS_AHEAD)
        && new Set(datesInDays).size === datesInDays.length;
      if (!datesValid) {
        problems.push(`${label}: datesInDays must be an array of unique whole days from 0 to ${MAX_CANDIDATE_DAYS_AHEAD}`);
      }
      if (datesValid && allDay === false && datesInDays.length === 0) {
        problems.push(`${label}: a timed event requires at least one date`);
      }
      const hasVoting = event.votingConfig !== undefined && event.votingConfig !== null;
      const optionLabels = [];
      if (hasVoting) {
        const vc = event.votingConfig;
        if (typeof vc !== 'object' || Array.isArray(vc)) {
          problems.push(`${label}: votingConfig must be an object`);
        } else {
          if (!Number.isInteger(vc.cutoffInDays) || vc.cutoffInDays < 1) {
            problems.push(`${label}: votingConfig.cutoffInDays must be a whole number of at least 1`);
          }
          if (vc.cutoffTime !== undefined && !isValidTime(vc.cutoffTime)) {
            problems.push(`${label}: votingConfig.cutoffTime is invalid`);
          }
          if (vc.resolutionMode !== undefined && !RESOLUTION_MODES.has(vc.resolutionMode)) {
            problems.push(`${label}: votingConfig.resolutionMode must be AUTOMATIC or MANUAL`);
          }
          if (vc.membersCanAddDates !== undefined && typeof vc.membersCanAddDates !== 'boolean') {
            problems.push(`${label}: votingConfig.membersCanAddDates must be a boolean`);
          }
          const rawOptions = vc.responseOptions === undefined ? ['Yes', 'No'] : vc.responseOptions;
          validateResponseOptionList(rawOptions, `${label} votingConfig`, problems);
          if (Array.isArray(rawOptions)) {
            for (const raw of rawOptions) {
              const option = typeof raw === 'string' ? raw.trim() : '';
              if (option && option.length <= MAX_VOTE_OPTION_LENGTH) {
                optionLabels.push(option);
              }
            }
          }
          if (datesValid && datesInDays.length < 2) {
            problems.push(`${label}: votingConfig requires at least two datesInDays`);
          }
        }
      } else if (datesValid && datesInDays.length > 1) {
        problems.push(`${label}: more than one candidate date requires votingConfig`);
      }
      const availableDays = new Set(datesInDays);
      if (event.addDate !== undefined && event.addDate !== null) {
        const addDate = event.addDate;
        if (typeof addDate !== 'object' || Array.isArray(addDate)) {
          problems.push(`${label}: addDate must be an object`);
        } else {
          if (!canonicalMember(group, addDate.member)) {
            problems.push(`${label}: addDate.member must be a group member`);
          }
          if (!Number.isInteger(addDate.daysFromToday) || addDate.daysFromToday < 0
            || addDate.daysFromToday > MAX_CANDIDATE_DAYS_AHEAD) {
            problems.push(`${label}: addDate.daysFromToday must be a whole day from 0 to ${MAX_CANDIDATE_DAYS_AHEAD}`);
          } else {
            if (!hasVoting) {
              problems.push(`${label}: addDate requires votingConfig`);
            }
            if (hasVoting && event.votingConfig.membersCanAddDates === false) {
              problems.push(`${label}: addDate requires votingConfig.membersCanAddDates to be true`);
            }
            if (datesInDays.includes(addDate.daysFromToday)) {
              problems.push(`${label}: addDate must add a new date`);
            }
            availableDays.add(addDate.daysFromToday);
          }
        }
      }
      if (event.votes !== undefined && event.votes !== null) {
        if (!Array.isArray(event.votes)) {
          problems.push(`${label}: votes must be an array`);
        } else {
          if (!hasVoting) {
            problems.push(`${label}: votes require votingConfig`);
          }
          const seenVotes = new Set();
          for (const vote of event.votes) {
            if (!vote || typeof vote !== 'object') {
              problems.push(`${label}: vote must be an object`);
              continue;
            }
            const member = canonicalMember(group, vote.member);
            if (!member) {
              problems.push(`${label}: vote.member must be a group member`);
            }
            if (!Number.isInteger(vote.daysFromToday) || !availableDays.has(vote.daysFromToday)) {
              problems.push(`${label}: vote.daysFromToday must match a candidate date`);
            }
            const voteOption = typeof vote.option === 'string' ? vote.option.trim() : '';
            if (hasVoting && optionLabels.length > 0 && !optionLabels.includes(voteOption)) {
              problems.push(`${label}: vote.option must be one of the voting responseOptions`);
            }
            if (member && Number.isInteger(vote.daysFromToday)) {
              const key = `${memberKey(member)}|${vote.daysFromToday}`;
              if (seenVotes.has(key)) {
                problems.push(`${label}: duplicate vote for ${member} on day ${vote.daysFromToday}`);
              }
              seenVotes.add(key);
            }
          }
        }
      }
      if (event.edit !== undefined && event.edit !== null) {
        const edit = event.edit;
        if (typeof edit !== 'object' || Array.isArray(edit)) {
          problems.push(`${label}: edit must be an object`);
        } else {
          if (!canonicalMember(group, edit.member)) {
            problems.push(`${label}: edit.member must be a group member`);
          }
          if (edit.acknowledgeVoteReset !== undefined
            && typeof edit.acknowledgeVoteReset !== 'boolean') {
            problems.push(`${label}: edit.acknowledgeVoteReset must be a boolean`);
          }
          if (edit.title !== undefined && (typeof edit.title !== 'string'
            || edit.title.trim().length === 0 || edit.title.trim().length > 200)) {
            problems.push(`${label}: edit.title must be 1-200 characters`);
          }
          if (edit.description !== undefined && edit.description !== null
            && (typeof edit.description !== 'string'
              || edit.description.trim().length > 2000)) {
            problems.push(`${label}: edit.description must be 2000 characters or fewer`);
          }
          if (edit.location !== undefined && edit.location !== null
            && (typeof edit.location !== 'string' || edit.location.trim().length > 200)) {
            problems.push(`${label}: edit.location must be 200 characters or fewer`);
          }
          if (edit.allDay !== undefined && typeof edit.allDay !== 'boolean') {
            problems.push(`${label}: edit.allDay must be a boolean`);
          }
          if (edit.startTime !== undefined && edit.startTime !== null
            && !isValidTime(edit.startTime)) {
            problems.push(`${label}: edit.startTime is invalid`);
          }
          if (edit.endTime !== undefined && edit.endTime !== null
            && !isValidTime(edit.endTime)) {
            problems.push(`${label}: edit.endTime is invalid`);
          }
          if (edit.votingConfig !== undefined && edit.votingConfig !== null) {
            const editVc = edit.votingConfig;
            if (typeof editVc !== 'object' || Array.isArray(editVc)) {
              problems.push(`${label}: edit.votingConfig must be an object`);
            } else {
              if (editVc.cutoffInDays !== undefined
                && (!Number.isInteger(editVc.cutoffInDays) || editVc.cutoffInDays < 1)) {
                problems.push(`${label}: edit.votingConfig.cutoffInDays must be a whole number of at least 1`);
              }
              if (editVc.cutoffTime !== undefined && !isValidTime(editVc.cutoffTime)) {
                problems.push(`${label}: edit.votingConfig.cutoffTime is invalid`);
              }
              if (editVc.resolutionMode !== undefined
                && !RESOLUTION_MODES.has(editVc.resolutionMode)) {
                problems.push(`${label}: edit.votingConfig.resolutionMode must be AUTOMATIC or MANUAL`);
              }
              if (editVc.membersCanAddDates !== undefined
                && typeof editVc.membersCanAddDates !== 'boolean') {
                problems.push(`${label}: edit.votingConfig.membersCanAddDates must be a boolean`);
              }
              if (editVc.responseOptions !== undefined) {
                validateResponseOptionList(editVc.responseOptions, `${label} edit.votingConfig`, problems);
              }
            }
          }
        }
      }
      if (event.confirm !== undefined && event.confirm !== null) {
        const confirm = event.confirm;
        if (typeof confirm !== 'object' || Array.isArray(confirm)) {
          problems.push(`${label}: confirm must be an object`);
        } else {
          const member = canonicalMember(group, confirm.member);
          if (!member) {
            problems.push(`${label}: confirm.member must be a group member`);
          } else if (proposer && memberKey(member) !== memberKey(proposer)) {
            problems.push(`${label}: confirm.member must be the proposer`);
          }
          if (!Number.isInteger(confirm.daysFromToday) || !availableDays.has(confirm.daysFromToday)) {
            problems.push(`${label}: confirm.daysFromToday must match a candidate date`);
          }
          if (!hasVoting || (hasVoting && event.votingConfig
            && (event.votingConfig.resolutionMode ?? 'AUTOMATIC') !== 'MANUAL')) {
            problems.push(`${label}: confirm requires a MANUAL votingConfig`);
          }
        }
      }
      if (event.rsvps !== undefined && event.rsvps !== null) {
        if (!Array.isArray(event.rsvps)) {
          problems.push(`${label}: rsvps must be an array`);
        } else {
          const seenMembers = new Set();
          for (const rsvp of event.rsvps) {
            if (!rsvp || typeof rsvp !== 'object') {
              problems.push(`${label}: rsvp must be an object`);
              continue;
            }
            const member = canonicalMember(group, rsvp.member);
            if (!member) {
              problems.push(`${label}: rsvp.member must be a group member`);
            } else if (seenMembers.has(memberKey(member))) {
              problems.push(`${label}: duplicate RSVP for ${member}`);
            } else {
              seenMembers.add(memberKey(member));
            }
            if (!RSVP_STATUSES.has(rsvp.status)) {
              problems.push(`${label}: rsvp.status must be GOING, MAYBE or NOT_GOING`);
            }
            const guests = rsvp.guestCount === undefined ? 0 : rsvp.guestCount;
            if (!Number.isInteger(guests) || guests < 0 || guests > 10) {
              problems.push(`${label}: rsvp.guestCount must be an integer from 0 to 10`);
            }
          }
        }
      }
      if (event.cancel !== undefined && event.cancel !== null) {
        const cancel = event.cancel;
        if (typeof cancel !== 'object' || Array.isArray(cancel)) {
          problems.push(`${label}: cancel must be an object`);
        } else {
          if (!canonicalMember(group, cancel.member)) {
            problems.push(`${label}: cancel.member must be a group member`);
          }
          if (cancel.archived !== undefined && typeof cancel.archived !== 'boolean') {
            problems.push(`${label}: cancel.archived must be a boolean`);
          }
        }
      }
    }
  }
  if (problems.length > 0) {
    fail(`seed-data.json is invalid: ${problems.join(', ')}`);
  }
}

validateScenarios();

if (hasFlag('list')) {
  for (const group of groups) {
    console.log(`${group.name}\t${group.password}\t${group.adminPassphrase}`);
  }
  process.exit(0);
}

// ---------------------------------------------------------------------------
// API mode
// ---------------------------------------------------------------------------
async function apiRequest(path, init) {
  let response;
  try {
    response = await fetch(`${baseUrl}${path}`, init);
  } catch (error) {
    fail(`could not reach the backend at ${baseUrl} (${error.message}).\n` +
      '       Start the backend first, or re-run with --sql to seed through psql.');
  }
  return response;
}

async function apiJson(path, init, failureLabel) {
  const response = await apiRequest(path, init);
  const body = await response.text();
  if (!response.ok) {
    fail(`${failureLabel} returned ${response.status}${body ? `: ${body}` : ''}`);
  }
  if (!body) {
    return null;
  }
  try {
    return JSON.parse(body);
  } catch {
    fail(`${failureLabel} returned a non-JSON response: ${body}`);
  }
}

function apiEventHeaders(token, actorId, withBody) {
  const headers = {
    Authorization: `Bearer ${token}`,
  };
  if (withBody) {
    headers['Content-Type'] = 'application/json';
  }
  if (actorId !== undefined && actorId !== null) {
    headers['X-Convoke-Member'] = String(actorId);
  }
  return headers;
}

function apiMemberId(group, memberIds, name) {
  const canonical = canonicalMember(group, name);
  const id = canonical === null ? undefined : memberIds.get(memberKey(canonical));
  if (id === undefined) {
    fail(`member "${name}" was not found in group "${group.name}"`);
  }
  return id;
}

async function apiApplyEventEdit(groupPath, token, group, memberIds, current, event, now) {
  const edit = event.edit;
  const allDay = edit.allDay !== undefined ? edit.allDay : current.allDay;
  const body = {
    title: edit.title !== undefined ? String(edit.title).trim() : current.title,
    description: edit.description !== undefined
      ? normalizeOptionalText(edit.description) : current.description,
    location: edit.location !== undefined
      ? normalizeOptionalText(edit.location) : current.location,
    allDay,
    startTime: allDay ? null : (edit.startTime !== undefined
      ? normalizeTime(edit.startTime) : current.startTime),
    endTime: allDay ? null : (edit.endTime !== undefined
      ? normalizeTime(edit.endTime) : current.endTime),
  };
  if (current.status === 'PROPOSED') {
    const baseRaw = event.votingConfig ?? {};
    const editRaw = edit.votingConfig ?? {};
    let votingCutoff = current.votingConfig.votingCutoff;
    if (editRaw.cutoffInDays !== undefined || editRaw.cutoffTime !== undefined) {
      votingCutoff = cutoffInstant({
        cutoffInDays: editRaw.cutoffInDays !== undefined
          ? editRaw.cutoffInDays : baseRaw.cutoffInDays,
        cutoffTime: editRaw.cutoffTime !== undefined
          ? editRaw.cutoffTime : baseRaw.cutoffTime,
      }, now);
    }
    body.votingConfig = {
      votingCutoff,
      responseOptions: editRaw.responseOptions !== undefined
        ? editRaw.responseOptions.map((label) => String(label).trim())
        : current.votingConfig.responseOptions,
      resolutionMode: editRaw.resolutionMode !== undefined
        ? editRaw.resolutionMode : current.votingConfig.resolutionMode,
      membersCanAddDates: editRaw.membersCanAddDates !== undefined
        ? Boolean(editRaw.membersCanAddDates) : current.votingConfig.membersCanAddDates,
    };
  }
  if (edit.acknowledgeVoteReset === true) {
    body.acknowledgeVoteReset = true;
  }
  return apiJson(`${groupPath}/events/${current.id}`, {
    method: 'PUT',
    headers: apiEventHeaders(token, apiMemberId(group, memberIds, edit.member), true),
    body: JSON.stringify(body),
  }, `edit event "${current.title}"`);
}

async function apiSeedEvent(group, token, memberIds, event, now, archiveBackdates) {
  const groupPath = `/api/groups/${encodeURIComponent(group.name)}`;
  const details = baseEventDetails(event);
  const dates = [...new Set(event.datesInDays ?? [])]
    .sort((left, right) => left - right)
    .map((days) => dateInDays(days, now));
  const votingConfig = resolveEventVotingConfig(event, now);
  const createBody = {...details};
  if (dates.length > 0) {
    createBody.dates = dates;
  }
  if (votingConfig !== null) {
    createBody.votingConfig = votingConfig;
  }

  let current = await apiJson(`${groupPath}/events`, {
    method: 'POST',
    headers: apiEventHeaders(token, apiMemberId(group, memberIds, event.proposer), true),
    body: JSON.stringify(createBody),
  }, `create event "${details.title}"`);

  if (event.addDate) {
    const date = dateInDays(event.addDate.daysFromToday, now);
    current = await apiJson(`${groupPath}/events/${current.id}/dates`, {
      method: 'POST',
      headers: apiEventHeaders(token,
        apiMemberId(group, memberIds, event.addDate.member), true),
      body: JSON.stringify({date}),
    }, `add date to event "${event.title}"`);
  }

  for (const vote of event.votes ?? []) {
    const date = dateInDays(vote.daysFromToday, now);
    const dateEntry = (current.dates ?? []).find((candidate) => candidate.date === date);
    if (!dateEntry) {
      fail(`event "${event.title}": candidate date ${date} was not found for a vote`);
    }
    const optionLabel = String(vote.option).trim();
    const optionIndex = (current.votingConfig?.responseOptions ?? []).indexOf(optionLabel);
    const optionId = optionIndex >= 0
      ? current.votingConfig.responseOptionIds?.[optionIndex] : undefined;
    if (optionId === undefined) {
      fail(`event "${event.title}": response option "${optionLabel}" was not found`);
    }
    current = await apiJson(`${groupPath}/events/${current.id}/dates/${dateEntry.id}/vote`, {
      method: 'PUT',
      headers: apiEventHeaders(token, apiMemberId(group, memberIds, vote.member), true),
      body: JSON.stringify({optionId}),
    }, `vote on event "${event.title}"`);
  }

  if (event.edit) {
    current = await apiApplyEventEdit(groupPath, token, group, memberIds, current, event, now);
  }

  if (event.confirm) {
    const date = dateInDays(event.confirm.daysFromToday, now);
    const dateEntry = (current.dates ?? []).find((candidate) => candidate.date === date);
    if (!dateEntry) {
      fail(`event "${event.title}": candidate date ${date} was not found for confirmation`);
    }
    current = await apiJson(`${groupPath}/events/${current.id}/confirm`, {
      method: 'POST',
      headers: apiEventHeaders(token,
        apiMemberId(group, memberIds, event.confirm.member), true),
      body: JSON.stringify({dateId: dateEntry.id}),
    }, `confirm date for event "${event.title}"`);
  }

  for (const rsvp of event.rsvps ?? []) {
    const guestCount = rsvp.status === 'NOT_GOING' ? 0 : (rsvp.guestCount ?? 0);
    current = await apiJson(`${groupPath}/events/${current.id}/rsvp`, {
      method: 'PUT',
      headers: apiEventHeaders(token, apiMemberId(group, memberIds, rsvp.member), true),
      body: JSON.stringify({status: rsvp.status, guestCount}),
    }, `RSVP to event "${event.title}"`);
  }

  if (event.cancel) {
    current = await apiJson(`${groupPath}/events/${current.id}/cancel`, {
      method: 'POST',
      headers: apiEventHeaders(token, apiMemberId(group, memberIds, event.cancel.member), false),
    }, `cancel event "${event.title}"`);
    if (event.cancel.archived === true) {
      archiveBackdates.push(Number(current.id));
    }
  }

  return current.id;
}

async function apiSeed() {
  info(`seeding via ${baseUrl}`);
  const seededAt = new Date();
  let createdGroups = 0;
  let skippedGroups = 0;
  let createdEvents = 0;
  let skippedEvents = 0;
  const archiveBackdates = [];

  for (const group of groups) {
    const check = await apiRequest(`/api/groups/check-name?name=${encodeURIComponent(group.name)}`);
    if (!check.ok) {
      fail(`check-name for "${group.name}" returned ${check.status}: ${await check.text()}`);
    }
    const availability = await check.json();

    if (availability.exists) {
      info(`skip  ${group.name} (already exists)`);
      skippedGroups++;
    } else {
      const response = await apiRequest('/api/groups/create', {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify({
          name: group.name,
          password: group.password,
          adminPassphrase: group.adminPassphrase,
          members: group.members.map((member) => ({
            displayName: String(memberDisplayName(member)).trim(),
            timeZone: String(memberTimeZone(member)).trim(),
          })),
        }),
      });
      const body = await response.text();
      if (!response.ok) {
        fail(`create "${group.name}" returned ${response.status}: ${body}`);
      }
      let id = '?';
      try {
        const parsed = JSON.parse(body);
        if (Number.isInteger(parsed.id)) {
          id = parsed.id;
        }
      } catch {
        // Non-JSON success body; keep the placeholder id.
      }
      info(`create ${group.name} (id=${id})`);
      createdGroups++;
    }

    const events = group.events ?? [];
    if (events.length === 0) {
      continue;
    }

    const login = await apiJson('/api/auth/login', {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body: JSON.stringify({groupName: group.name, password: group.password}),
    }, `login for group "${group.name}" (check its password in seed-data.json)`);
    const token = login.token;
    const groupDetail = await apiJson(
      `/api/groups/${encodeURIComponent(group.name)}`,
      {method: 'GET', headers: {Authorization: `Bearer ${token}`}},
      `load group "${group.name}"`,
    );
    const memberIds = new Map();
    for (const member of groupDetail.members ?? []) {
      memberIds.set(memberKey(member.displayName), member.id);
    }
    const existingTitles = new Set(
      (groupDetail.events ?? []).map((existing) => String(existing.title).trim().toLowerCase())
    );

    for (const event of events) {
      const title = String(event.title).trim();
      if (existingTitles.has(title.toLowerCase())) {
        info(`skip  event ${group.name}: ${title} (already exists)`);
        skippedEvents++;
        continue;
      }
      const eventId = await apiSeedEvent(group, token, memberIds, event, seededAt, archiveBackdates);
      existingTitles.add(title.toLowerCase());
      createdEvents++;
      info(`create event ${group.name}: ${title} (id=${eventId})`);
    }
  }

  const psql = locatePsql();
  if (psql) {
    runPsql(
      psql,
      psqlPostSeedSql(archiveBackdates),
      'could not seed group history/archive updates',
    );
    info(`history ensured for ${groups.length} seeded group(s)`);
    if (archiveBackdates.length > 0) {
      info(`backdated ${archiveBackdates.length} archived cancelled event(s)`);
    }
  } else {
    info('warn  member-added history was not seeded because psql could not be found ' +
      '(use --sql or set PSQL to enable it)');
    if (archiveBackdates.length > 0) {
      info('warn  archived cancelled events were not backdated because psql could not be found ' +
        '(use --sql or set PSQL to enable it)');
    }
  }

  info(`done: ${createdGroups} group(s) created, ${skippedGroups} already present; ` +
    `${createdEvents} event(s) created, ${skippedEvents} already present`);
  console.log(`\nTest credentials:\n${groups.map((g) => `  ${g.name} / ${g.password}  (admin: ${g.adminPassphrase})`).join('\n')}\n`);
}

// ---------------------------------------------------------------------------
// SQL mode
// ---------------------------------------------------------------------------
function locatePsql() {
  if (process.env.PSQL) {
    return process.env.PSQL;
  }

  const locator = process.platform === 'win32' ? 'where' : 'which';
  const located = spawnSync(locator, ['psql'], {encoding: 'utf8'});
  if (located.status === 0 && located.stdout.trim()) {
    return located.stdout.split(/\r?\n/)[0].trim();
  }

  if (process.platform === 'win32') {
    const roots = [
      process.env.ProgramFiles || 'C:\\Program Files',
      process.env['ProgramFiles(x86)'] || 'C:\\Program Files (x86)',
    ];
    for (const root of roots) {
      const versionsDir = join(root, 'PostgreSQL');
      if (!existsSync(versionsDir)) {
        continue;
      }
      const versions = readdirSync(versionsDir)
        .filter((entry) => /^\d+/.test(entry))
        .sort((a, b) => parseInt(b, 10) - parseInt(a, 10));
      for (const version of versions) {
        const candidate = join(versionsDir, version, 'bin', 'psql.exe');
        if (existsSync(candidate)) {
          return candidate;
        }
      }
    }
  }

  return null;
}

function quote(value) {
  return `'${String(value).replace(/'/g, "''")}'`;
}

function sqlTextOrNull(value) {
  return value === null || value === undefined ? 'null' : quote(value);
}

function sqlTimeOrNull(value) {
  return value === null || value === undefined ? 'null' : quote(value);
}

function sqlInstantOrNull(value) {
  return value === null || value === undefined
    ? 'null' : `cast(${quote(value)} as timestamptz)`;
}

function sqlDate(value) {
  return `cast(${quote(value)} as date)`;
}

function sqlGroupId(group) {
  return `(select g.id from groups g where lower(g.name) = lower(${quote(group.name)}))`;
}

function sqlMemberId(group, memberName) {
  return `(select m.id from members m join groups g on g.id = m.group_id ` +
    `where lower(g.name) = lower(${quote(group.name)}) ` +
    `and lower(m.display_name) = lower(${quote(memberName)}))`;
}

function sqlMemberTimeZone(group, memberName) {
  return `(select m.time_zone from members m join groups g on g.id = m.group_id ` +
    `where lower(g.name) = lower(${quote(group.name)}) ` +
    `and lower(m.display_name) = lower(${quote(memberName)}))`;
}

function sqlEventId(group, title) {
  return `(select e.id from events e join groups g on g.id = e.group_id ` +
    `where lower(g.name) = lower(${quote(group.name)}) ` +
    `and e.title = ${quote(title)})`;
}

function sqlEventDateId(group, title, date) {
  return `(select d.id from event_dates d where d.event_id = ${sqlEventId(group, title)} ` +
    `and d.proposed_date = ${sqlDate(date)})`;
}

function sqlOptionIdAtPosition(group, title, position) {
  return `(select o.id from event_vote_options o where o.event_id = ${sqlEventId(group, title)} ` +
    `and o.position = ${position})`;
}

function runPsql(psql, sql, failureMessage) {
  const result = spawnSync(
    psql,
    [
      '-h', db.host,
      '-p', db.port,
      '-U', db.user,
      '-d', db.name,
      '-v', 'ON_ERROR_STOP=1',
      '-X',
      '-q',
      '-f', '-',
    ],
    {
      input: sql,
      encoding: 'utf8',
      env: {...process.env, PGPASSWORD: db.password},
    },
  );

  if (result.error) {
    fail(`could not run psql: ${result.error.message}`);
  }
  if (result.status !== 0) {
    const detail = (result.stderr || result.stdout || '').trim();
    fail(`${failureMessage}: psql exited with ${result.status}${detail ? `:\n${detail}` : ''}\n` +
      '       If the schema/tables are missing, start the backend once so Flyway migrates first.');
  }
}

function historyInsertStatements() {
  const names = groups.map((group) => group.name.toLowerCase());
  return [
    'insert into group_history (group_id, actor_member_id, actor_name, action, details, created_at)',
    "select m.group_id, m.id, m.display_name, 'MEMBER_ADDED', 'Added ' || m.display_name, " +
      "localtimestamp - interval '1 day'",
    'from members m',
    'join groups g on g.id = m.group_id',
    `where lower(g.name) in (${names.map(quote).join(', ')})`,
    '  and not exists (',
    '    select 1',
    '    from group_history h',
    '    where h.group_id = m.group_id',
    '      and h.actor_member_id = m.id',
    "      and h.action = 'MEMBER_ADDED'",
    '  );',
  ];
}

function psqlPostSeedSql(archiveBackdates) {
  return [
    `set search_path to "${db.schema.replace(/"/g, '""')}";`,
    'begin;',
    ...historyInsertStatements(),
    ...archiveBackdates.map((id) =>
      `update events set cancelled_at = now() - interval '${ARCHIVE_BACKDATE_DAYS} days' ` +
      `where id = ${Number(id)};`),
    'commit;',
    '',
  ].join('\n');
}

function appendEventSql(group, event, now, dbStatements, historyStatements) {
  const proposer = canonicalMember(group, event.proposer);
  const details = baseEventDetails(event);
  const initialDates = [...new Set(event.datesInDays ?? [])]
    .sort((left, right) => left - right)
    .map((days) => dateInDays(days, now));
  const votingConfig = resolveEventVotingConfig(event, now);
  const state = {
    ...details,
    dates: [...initialDates],
    votingConfig: votingConfig === null
      ? null : {...votingConfig, responseOptions: [...votingConfig.responseOptions]},
    votes: [],
    status: 'PROPOSED',
    resolutionMethod: null,
    confirmedDate: null,
    cancelled: false,
  };

  const eventId = () => sqlEventId(group, state.title);
  const pushHistory = (actorName, action, detailsText) => {
    const actorMemberId = actorName === null ? 'null' : sqlMemberId(group, actorName);
    const actorNameSql = quote(actorName === null ? 'System' : actorName);
    historyStatements.push(
      'insert into group_history (group_id, actor_member_id, actor_name, action, details) ' +
      `values (${sqlGroupId(group)}, ${actorMemberId}, ${actorNameSql}, ${quote(action)}, ` +
      `${detailsText === null ? 'null' : quote(detailsText)});`
    );
  };
  const applyAutomaticConsensus = (actorName) => {
    if (state.status !== 'PROPOSED' || !state.votingConfig
      || state.votingConfig.resolutionMode !== 'AUTOMATIC') {
      return;
    }
    const affirmativeLabel = state.votingConfig.responseOptions[0];
    const memberCount = group.members.length;
    const candidates = [...state.dates].sort();
    const qualifying = candidates.find((candidateDate) => {
      const count = state.votes.filter((vote) =>
        vote.date === candidateDate && vote.option === affirmativeLabel).length;
      return count > 0 && count === memberCount;
    });
    if (!qualifying) {
      return;
    }
    dbStatements.push(
      'update events set status = \'CONFIRMED\', ' +
      `confirmed_date_id = ${sqlEventDateId(group, state.title, qualifying)}, ` +
      'confirmed_at = now(), resolution_method = \'CONSENSUS\' ' +
      `where id = ${eventId()} and status = 'PROPOSED';`
    );
    pushHistory(actorName, 'EVENT_DATE_CONFIRMED', confirmationDetails(qualifying, 'CONSENSUS'));
    state.status = 'CONFIRMED';
    state.resolutionMethod = 'CONSENSUS';
    state.confirmedDate = qualifying;
  };

  // Create the event as PROPOSED first (single-date confirmations are updated after dates exist).
  dbStatements.push(
    'insert into events (group_id, created_by, title, description, status, ' +
    'location, all_day, start_time, end_time, time_zone, voting_cutoff, resolution_mode, ' +
    'members_can_add_dates) ' +
    'values (' +
    `${sqlGroupId(group)}, ${sqlMemberId(group, proposer)}, ${quote(state.title)}, ` +
    `${sqlTextOrNull(state.description)}, 'PROPOSED', ${sqlTextOrNull(state.location)}, ` +
    `${state.allDay}, ${sqlTimeOrNull(state.startTime)}, ${sqlTimeOrNull(state.endTime)}, ` +
    `${state.allDay ? 'null' : sqlMemberTimeZone(group, proposer)}, ` +
    `${sqlInstantOrNull(state.votingConfig?.votingCutoff ?? null)}, ` +
    `${quote(state.votingConfig?.resolutionMode ?? 'AUTOMATIC')}, ` +
    `${state.votingConfig ? state.votingConfig.membersCanAddDates : true});`
  );
  for (const date of initialDates) {
    dbStatements.push(
      'insert into event_dates (event_id, proposed_date, added_by_member_id) ' +
      `values (${eventId()}, ${sqlDate(date)}, ${sqlMemberId(group, proposer)});`
    );
  }
  if (state.votingConfig !== null) {
    state.votingConfig.responseOptions.forEach((label, position) => {
      dbStatements.push(
        'insert into event_vote_options (event_id, label, position) ' +
        `values (${eventId()}, ${quote(label)}, ${position});`
      );
    });
    dbStatements.push(
      `update events set default_date_id = ${sqlEventDateId(group, state.title, initialDates[0])} ` +
      `where id = ${eventId()};`
    );
  }
  pushHistory(proposer, 'EVENT_CREATED', state.title);
  if (state.votingConfig === null && initialDates.length === 1) {
    dbStatements.push(
      'update events set status = \'CONFIRMED\', ' +
      `confirmed_date_id = ${sqlEventDateId(group, state.title, initialDates[0])}, ` +
      'confirmed_at = now(), resolution_method = \'SINGLE_DATE\' ' +
      `where id = ${eventId()};`
    );
    pushHistory(proposer, 'EVENT_DATE_CONFIRMED',
      confirmationDetails(initialDates[0], 'SINGLE_DATE'));
    state.status = 'CONFIRMED';
    state.resolutionMethod = 'SINGLE_DATE';
    state.confirmedDate = initialDates[0];
  }

  if (event.addDate) {
    const member = canonicalMember(group, event.addDate.member);
    const date = dateInDays(event.addDate.daysFromToday, now);
    if (state.status !== 'PROPOSED' || !state.votingConfig) {
      throw new Error(`event "${state.title}": addDate requires a proposed voting event`);
    }
    if (!state.votingConfig.membersCanAddDates) {
      throw new Error(`event "${state.title}": addDate requires membersCanAddDates to be true`);
    }
    if (state.dates.includes(date)) {
      throw new Error(`event "${state.title}": addDate must add a new date`);
    }
    dbStatements.push(
      'insert into event_dates (event_id, proposed_date, added_by_member_id) ' +
      `values (${eventId()}, ${sqlDate(date)}, ${sqlMemberId(group, member)});`
    );
    pushHistory(member, 'EVENT_DATE_ADDED', date);
    state.dates.push(date);
    state.dates.sort();
  }

  for (const vote of event.votes ?? []) {
    const member = canonicalMember(group, vote.member);
    const date = dateInDays(vote.daysFromToday, now);
    const option = String(vote.option).trim();
    if (state.status !== 'PROPOSED' || !state.votingConfig) {
      throw new Error(`event "${state.title}": vote by ${member} requires a proposed voting event`);
    }
    const optionPosition = state.votingConfig.responseOptions.indexOf(option);
    if (optionPosition < 0) {
      throw new Error(`event "${state.title}": unknown response option "${option}"`);
    }
    if (!state.dates.includes(date)) {
      throw new Error(`event "${state.title}": vote date ${date} is not a candidate date`);
    }
    if (state.votes.some((existing) =>
      existing.member === member && existing.date === date)) {
      throw new Error(`event "${state.title}": duplicate vote for ${member} on ${date}`);
    }
    dbStatements.push(
      'insert into event_date_votes (event_date_id, member_id, option_id) ' +
      `values (${sqlEventDateId(group, state.title, date)}, ${sqlMemberId(group, member)}, ` +
      `${sqlOptionIdAtPosition(group, state.title, optionPosition)});`
    );
    pushHistory(member, 'EVENT_VOTE_CAST', option);
    state.votes.push({member, date, option});
    applyAutomaticConsensus(member);
  }

  if (event.edit) {
    const edit = event.edit;
    const member = canonicalMember(group, edit.member);
    if (state.status === 'CANCELLED') {
      throw new Error(`event "${state.title}": cannot edit a cancelled event`);
    }
    const before = {
      title: state.title,
      description: state.description,
      location: state.location,
      allDay: state.allDay,
      startTime: state.startTime,
      endTime: state.endTime,
      votingConfig: state.votingConfig === null ? null : {
        ...state.votingConfig,
        responseOptions: [...state.votingConfig.responseOptions],
      },
    };
    const afterAllDay = edit.allDay !== undefined ? Boolean(edit.allDay) : state.allDay;
    const afterVoting = state.status === 'CONFIRMED'
      ? before.votingConfig
      : (() => {
        if (!before.votingConfig) {
          throw new Error(`event "${state.title}": a proposed event requires votingConfig on edit`);
        }
        const editVc = edit.votingConfig ?? {};
        const rawBase = event.votingConfig ?? {};
        const cutoff = editVc.cutoffInDays !== undefined || editVc.cutoffTime !== undefined
          ? cutoffInstant({
            cutoffInDays: editVc.cutoffInDays !== undefined
              ? editVc.cutoffInDays : rawBase.cutoffInDays,
            cutoffTime: editVc.cutoffTime !== undefined
              ? editVc.cutoffTime : rawBase.cutoffTime,
          }, now)
          : before.votingConfig.votingCutoff;
        return {
          votingCutoff: cutoff,
          responseOptions: editVc.responseOptions !== undefined
            ? editVc.responseOptions.map((label) => String(label).trim())
            : before.votingConfig.responseOptions,
          resolutionMode: editVc.resolutionMode !== undefined
            ? editVc.resolutionMode : before.votingConfig.resolutionMode,
          membersCanAddDates: editVc.membersCanAddDates !== undefined
            ? Boolean(editVc.membersCanAddDates) : before.votingConfig.membersCanAddDates,
        };
      })();
    if (state.status === 'CONFIRMED' && edit.votingConfig !== undefined && edit.votingConfig !== null) {
      throw new Error(`event "${state.title}": a confirmed event cannot change votingConfig`);
    }
    const after = {
      title: edit.title !== undefined ? String(edit.title).trim() : state.title,
      description: edit.description !== undefined
        ? normalizeOptionalText(edit.description) : state.description,
      location: edit.location !== undefined
        ? normalizeOptionalText(edit.location) : state.location,
      allDay: afterAllDay,
      startTime: afterAllDay ? null : (edit.startTime !== undefined
        ? normalizeTime(edit.startTime) : state.startTime),
      endTime: afterAllDay ? null : (edit.endTime !== undefined
        ? normalizeTime(edit.endTime) : state.endTime),
      votingConfig: afterVoting,
    };
    if (!after.allDay && !after.startTime) {
      throw new Error(`event "${state.title}": a timed event requires a startTime`);
    }
    if (!after.allDay && after.endTime && after.endTime <= after.startTime) {
      throw new Error(`event "${state.title}": endTime must be after startTime`);
    }
    const changes = describeEventChanges(before, after);
    if (changes !== '') {
      const optionsChanged = before.votingConfig !== null && afterVoting !== null
        && !sameStringList(before.votingConfig.responseOptions, afterVoting.responseOptions);
      const voteCount = optionsChanged ? state.votes.length : 0;
      if (optionsChanged && voteCount > 0 && edit.acknowledgeVoteReset !== true) {
        throw new Error(`event "${state.title}": changing response options with ${voteCount} ` +
          'votes requires edit.acknowledgeVoteReset: true');
      }
      if (optionsChanged) {
        if (voteCount > 0) {
          dbStatements.push(
            'delete from event_date_votes where event_date_id in ' +
            `(select d.id from event_dates d where d.event_id = ${eventId()});`
          );
          state.votes = [];
        }
        dbStatements.push(`delete from event_vote_options where event_id = ${eventId()};`);
        afterVoting.responseOptions.forEach((label, position) => {
          dbStatements.push(
            'insert into event_vote_options (event_id, label, position) ' +
            `values (${eventId()}, ${quote(label)}, ${position});`
          );
        });
      }
      const effectiveVoting = afterVoting ?? before.votingConfig;
      dbStatements.push(
        'update events set ' +
        `title = ${quote(after.title)}, ` +
        `description = ${sqlTextOrNull(after.description)}, ` +
        `location = ${sqlTextOrNull(after.location)}, ` +
        `all_day = ${after.allDay}, ` +
        `start_time = ${sqlTimeOrNull(after.startTime)}, ` +
        `end_time = ${sqlTimeOrNull(after.endTime)}, ` +
        `time_zone = ${after.allDay ? 'null' : `coalesce(time_zone, ${sqlMemberTimeZone(group, member)})`}, ` +
        `voting_cutoff = ${sqlInstantOrNull(effectiveVoting?.votingCutoff ?? null)}, ` +
        `resolution_mode = ${quote(effectiveVoting?.resolutionMode ?? 'AUTOMATIC')}, ` +
        `members_can_add_dates = ${effectiveVoting ? effectiveVoting.membersCanAddDates : true}, ` +
        `updated_at = now() where id = ${eventId()};`
      );
      pushHistory(member, 'EVENT_UPDATED', changes);
      if (optionsChanged && voteCount > 0) {
        pushHistory(member, 'EVENT_VOTES_RESET',
          `${voteCount} ${voteCount === 1 ? 'vote' : 'votes'}`);
      }
      state.title = after.title;
      state.description = after.description;
      state.location = after.location;
      state.allDay = after.allDay;
      state.startTime = after.startTime;
      state.endTime = after.endTime;
      state.votingConfig = afterVoting;
      if (state.status === 'PROPOSED') {
        applyAutomaticConsensus(member);
      }
    }
  }

  if (event.confirm) {
    const member = canonicalMember(group, event.confirm.member);
    const date = dateInDays(event.confirm.daysFromToday, now);
    if (state.status !== 'PROPOSED') {
      throw new Error(`event "${state.title}": confirm requires a proposed event`);
    }
    if (!state.votingConfig || state.votingConfig.resolutionMode !== 'MANUAL') {
      throw new Error(`event "${state.title}": confirm requires a MANUAL votingConfig`);
    }
    if (memberKey(member) !== memberKey(proposer)) {
      throw new Error(`event "${state.title}": confirm.member must be the proposer`);
    }
    dbStatements.push(
      'update events set status = \'CONFIRMED\', ' +
      `confirmed_date_id = ${sqlEventDateId(group, state.title, date)}, ` +
      'confirmed_at = now(), resolution_method = \'MANUAL\' ' +
      `where id = ${eventId()} and status = 'PROPOSED';`
    );
    pushHistory(member, 'EVENT_DATE_CONFIRMED', confirmationDetails(date, 'MANUAL'));
    state.status = 'CONFIRMED';
    state.resolutionMethod = 'MANUAL';
    state.confirmedDate = date;
  }

  for (const rsvp of event.rsvps ?? []) {
    const member = canonicalMember(group, rsvp.member);
    if (state.status !== 'CONFIRMED') {
      throw new Error(`event "${state.title}": RSVP from ${member} requires a confirmed event`);
    }
    const guestCount = rsvp.status === 'NOT_GOING' ? 0 : (rsvp.guestCount ?? 0);
    dbStatements.push(
      'insert into event_rsvps (event_id, member_id, status, guest_count) ' +
      `values (${eventId()}, ${sqlMemberId(group, member)}, ${quote(rsvp.status)}, ${guestCount});`
    );
    pushHistory(member, 'EVENT_RSVP_SET', rsvpDetails(state.title, rsvp.status, guestCount));
  }

  if (event.cancel) {
    const member = canonicalMember(group, event.cancel.member);
    const cancelledAt = event.cancel.archived === true
      ? `now() - interval '${ARCHIVE_BACKDATE_DAYS} days'` : 'now()';
    dbStatements.push(
      'update events set status = \'CANCELLED\', ' +
      `cancelled_at = ${cancelledAt}, ` +
      `cancelled_by_member_id = ${sqlMemberId(group, member)}, ` +
      `updated_at = now() where id = ${eventId()};`
    );
    pushHistory(member, 'EVENT_CANCELLED', state.title);
    state.cancelled = true;
    state.status = 'CANCELLED';
  }
}

function sqlSeed(psql) {
  const names = groups.map((group) => group.name.toLowerCase());
  const missingHashes = groups
    .filter((group) => !group.passwordHash || !group.adminPassphraseHash)
    .map((group) => group.name);
  if (missingHashes.length > 0) {
    fail(`--sql mode needs passwordHash and adminPassphraseHash for: ${missingHashes.join(', ')}`);
  }

  const memberRows = groups.flatMap((group) =>
    (group.members || []).map((member) => `  (${quote(group.name)}, ` +
      `${quote(String(memberDisplayName(member)).trim())}, ` +
      `${quote(String(memberTimeZone(member)).trim())})`));

  const now = new Date();
  const dbStatements = [
    `set search_path to "${db.schema.replace(/"/g, '""')}";`,
    'begin;',
    `delete from groups where lower(name) in (${names.map(quote).join(', ')});`,
    'insert into groups (name, password_hash, admin_passphrase_hash) values',
    groups.map((group) =>
      `  (${quote(group.name)}, ${quote(group.passwordHash)}, ${quote(group.adminPassphraseHash)})`).join(',\n') + ';',
    ...(memberRows.length > 0 ? [
      'insert into members (group_id, display_name, avatar, time_zone)',
      'select g.id, v.display_name, \'default\', v.time_zone',
      'from (values',
      memberRows.join(',\n'),
      ') as v(group_name, display_name, time_zone)',
      'join groups g on lower(g.name) = lower(v.group_name);',
    ] : []),
  ];
  const historyStatements = [...historyInsertStatements()];
  for (const group of groups) {
    for (const event of group.events ?? []) {
      appendEventSql(group, event, now, dbStatements, historyStatements);
    }
  }
  const statements = [
    ...dbStatements,
    ...historyStatements,
    'commit;',
    '',
  ];
  const sql = statements.join('\n');

  info(`seeding via ${psql}`);
  runPsql(psql, sql, 'seed failed');
  const eventCount = groups.reduce((total, group) => total + (group.events?.length ?? 0), 0);
  info(`done: reset ${groups.length} group(s) and ${eventCount} event(s)`);
  console.log(`\nTest credentials:\n${groups.map((g) => `  ${g.name} / ${g.password}  (admin: ${g.adminPassphrase})`).join('\n')}\n`);
}

async function main() {
  if (useSql) {
    const psql = locatePsql();
    if (!psql) {
      fail('could not find psql.\n' +
        '       Install PostgreSQL, put psql on PATH, set PSQL=/path/to/psql, or drop --sql\n' +
        '       to seed through the backend instead.');
    }
    sqlSeed(psql);
    return;
  }
  await apiSeed();
}

main().catch((error) => fail(error.stack || error.message));
