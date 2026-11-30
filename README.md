# Product overview: Convoke

> Stable product context for humans and AI agents. Describes what the product is and why,
> not how it is built. Current work lives in Linear; implementation lives in the code.
> Last reviewed: 2026-11-29

Convoke is an open-source group event coordination tool built for friend groups who are tired of juggling texts across five different apps to plan a single hangout. No accounts, no logins: just a shared group board behind a password where everyone can propose events, vote on dates, and RSVP.

## Purpose
Convoke provides a highly accessible platform for quickly coordinating schedules. Nobody has time to manage login credentials and 2FA, and nobody wants to make a new account. With Convoke, all you need is a group name and a password. This is a deliberate tradeoff of identity security for ease of use.

## Users
- **Group members**: friends coordinating hangouts, often on mobile. Everyone has the same role. Assume they are busy and lazy: every feature must work with minimal input, using sensible defaults.
- **Group creator**: the person who sets up the group and chooses its passwords. After creation they have no special status as a person.
- **Proposer**: whichever member proposes an event. They configure that event's settings, but have no other special rights.

Admin capability is not a user role. It is a separate admin passphrase chosen at group creation, used only to modify the group itself (name, members, passwords, deletion). It is never needed for events. Never build per-user roles or permissions.

## Core concepts

| Term | Meaning |
|---|---|
| Group | A collection of members with a group password and an admin passphrase, containing events, availability, and history |
| Member | A name in a group's member list. Anyone in the group can act as any member (see Honor system) |
| Admin passphrase | A second password, chosen at group creation, that unlocks group management only. Not tied to any member |
| Group history | A log of every action taken in the group, attributed to the member name the user selected. Everything is logged |
| Ease of access | No complex logins, 2FA, email, or contact requirements: just a group name and password to enter |
| Honor system | Users can act as any member. If you lie or deface the group, you only hurt your friends; the history shows what happened |
| Availability | When a member is free or busy. Members choose their own detail level: whole days, time blocks, or recurring weekly patterns. Always visible to the whole group |
| Event | A proposed or scheduled hangout with a title, description, location, and a time (specific start/end, or all-day) |
| Candidate date | One of the date options offered for an event. An event with a single candidate date skips voting |
| Date vote | Members' responses on each candidate date. Default responses are Yes / No; the proposer can configure the response options |
| Voting cutoff | The deadline for date votes. Required when an event has more than one candidate date |
| Resolution settings | Per-event rules the proposer sets for how voting ends: automatic or manual, what counts as consensus, and how ties break. Defaults: automatic, most votes at cutoff wins, ends early if every member can make the same date, earliest date breaks ties |
| RSVP | A member's response to a scheduled event: Going / Maybe / Not going, plus a count of extra guests |

## Key workflows

### Group creation
1. Click "Create new group" on the welcome page
2. Provide a unique, case-insensitive group name
3. Provide a group password that is easy to remember but hard to guess
4. Provide an admin passphrase that is easy to remember but hard to guess
5. Provide the names of the people expected to use the group, including your own

### Accessing an existing group
1. Click "Join existing group" on the welcome page
2. Provide the group name (case-insensitive; checked for availability as you type)
3. Provide the correct group password
4. Select an existing member name or add your own. Everything you do afterwards is recorded in the group history under that name

### Entering availability
1. Select your member name and open your availability calendar
2. Mark availability at whatever detail you like: whole days, time blocks, or a recurring weekly pattern
3. Your availability is visible to the whole group and shown to proposers when they pick candidate dates

### Proposing an event
1. Create an event with a title, description, location, and time (specific or all-day)
2. Pick one or more candidate dates, using a calendar view of members' known availability
3. If there is more than one candidate date: set a voting cutoff, and optionally change the resolution settings, the vote response options, and whether other members can add candidate dates (allowed by default)
4. With a single candidate date, the event is scheduled immediately and opens for RSVPs

### Voting on dates
1. Members respond to each candidate date (Yes / No by default)
2. If allowed, members can add more candidate dates while voting is open
3. Voting resolves according to the event's resolution settings: automatically at consensus or the cutoff, or manually by the proposer
4. Once resolved, the event is scheduled on the winning date and opens for RSVPs

### RSVPing to an event
1. Open a scheduled event
2. Respond Going, Maybe, or Not going, and optionally add a number of extra guests

### Editing or cancelling an event
1. Any member can edit or cancel any event (honor system)
2. Every change is recorded in the group history

### Viewing the group calendar
1. A calendar view shows all upcoming events and members' availability together

### Modifying an existing group
1. Navigate to the Admin page in your group
2. Provide the admin passphrase
3. Change the group name, add or remove members, change the group password or admin passphrase, or delete the group

### Contact information and notifications
1. Select your member name and open Settings
2. Optionally provide a phone number and/or email
3. Choose which notifications you get. Default: upcoming-event reminders and event confirmations (date locked) only

## Principles and constraints
- All access follows the ease-of-access rule: a group name and password is all anyone needs to get in
- Members are flat. There are no admin users; the admin passphrase gates group modification only
- Every action in a group is logged to the group history
- Design for lazy users: everything configurable must have a sensible default, and nothing should require configuration to work
- Proposers configure their own events (resolution rules, vote options, whether others can add dates); members configure their own notifications
- Availability is always visible to the whole group. Some information is better than none
- Contact information is always optional. No feature may require it
- The UI must be responsive and follow best practices; many users connect from mobile devices
- The platform must not be capable of hosting illegal material

## Non-goals
- User accounts, logins, OAuth, SSO, federated identity, or 2FA
- Per-user roles or permissions
- File or media uploads
- Public group discovery (browsing or searching for groups)
- Payments or cost splitting
- Any service that incurs ongoing upkeep or maintenance cost for the platform

## Quality bar
- Members are ephemeral, but security still matters. Predictable IDs, weak security surfaces, and brute-forceable passwords are not acceptable
- Users must never be able to access a group without its name and password
- The UI must be consistent and easy to read on all common devices and screen sizes

## External systems
- None decided. Notifications need email and SMS delivery; see Open questions.

## Open questions
- Notifications vs the no-upkeep-cost non-goal: SMS (and most email delivery) costs money per message. Email only, free tiers only, or an accepted exception?
- Can members RSVP before a date is locked, or only once the event is scheduled?
- If a member provides both phone and email, which channel is used, or do they choose?

## Where to find more
- Roadmap and current work: Linear
- Build and run instructions: README.md
- Agent conventions and commands: AGENTS.md
