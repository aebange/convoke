# Implementation Plan: Cancellable Add Member and Step-Based Selection

## 1. Problem and root causes

### A. Back does not abandon a newly added member

Today the Add Member form creates the member **before** showing the honor-system confirmation:

- `select-user.component.ts:85-92` handles the form submission.
- `select-user.component.ts:119-136` immediately calls `GroupService.createMember`.
- On success, it reloads the roster and selects the returned member.
- The backend inserts the member and writes `MEMBER_ADDED` history in the same transaction (`GroupService.java:283-324`).

Back then only calls `clearSelection()` (`select-user.component.ts:72-74`), which clears local state. It cannot undo the server write.

### B. Desktop confirmation is not a separate step

`pc-select-user.component.html:29-52` always renders the roster, and `:54-71` appends confirmation underneath it. Mobile already uses separate selection and confirmation panels.

### C. Continue is currently a no-op

`openUserSession()` is empty in both selection components. This matters because fixing Back properly requires moving member creation to the confirmation action. Continue therefore has to become the commitment point.

**Important dependency:** this correction necessarily includes the minimum activation/navigation behavior from CON-42. It does not include CON-11 persistence or Switch identity. If Continue must remain completely untouched, there is no clean fix for Back without introducing member deletion, which is not recommended.

## 2. Chosen design: deferred persistence, not delete-on-back

Adding a member will create a **local draft**, not a server member.

The server write happens only when the user clicks **“I'm …”** on the confirmation step:

- **Back before confirmation:** discards the draft. No HTTP request, roster change, or history entry.
- **Continue with an existing member:** activates that member without creating anything.
- **Continue with a draft:** creates the member, refreshes the roster, activates the returned member, and navigates into the group app.

Delete-on-back is rejected because it would:

- overlap CON-19 admin member removal;
- leave a phantom `MEMBER_ADDED` history entry or require deleting history;
- introduce create/delete compensation failures and race conditions;
- allow an abandoned member to appear temporarily to other users.

## 3. Target user flow

### Roster step

- Existing members are shown from the API.
- Selecting an existing member opens confirmation.
- Add Member opens the Add step.

### Add step

- Enter and trim a display name.
- Validate blank/overlong names locally.
- Optionally reject names already present in the loaded roster case-insensitively.
- Change the submit label from **“Add member”** to **“Continue”** or **“Review”**, because nothing is created yet.
- Submission stores only a local draft and opens confirmation.
- Cancel returns to the roster without saving anything.

### Confirmation step

- Show the selected or drafted name with the honor-system message.
- Back returns to the roster and clears the selection/draft.
- “I'm …” commits:
  - existing member → activate and navigate;
  - draft → POST once, select the returned real member, refresh the roster, activate, and navigate.
- Duplicate/cap/server errors stay on this step with inline feedback and no navigation.

Desktop will show these as separate steps, just like mobile.

## 4. Phase 1 — Introduce the draft and step state model

### Goal

Replace independent selection flags with one coherent flow: `roster → add → confirm`.

### Files to change

- `frontend/src/app/features/select-user/select-user.component.ts`
- `frontend/src/app/features/select-user/select-user.component.html`
- `frontend/src/app/features/select-user/select-user.component.spec.ts`

### Changes

In `SelectUserComponent`:

- Introduce an explicit step state: `roster`, `add`, or `confirm`.
- Represent the current candidate as either:
  - an existing `GroupMember`, or
  - a draft containing only `displayName`.
- Replace `showAddMember$` with the shared step state.
- Keep the server roster separate; never insert a draft into it.
- Make Add submission create only the draft and open confirmation.
- Make Back/Cancel clear the candidate and return to the roster without calling the service.
- Continue exposing roster, candidate, step, and operation state as observables rendered with the async pipe. Do not introduce manual subscriptions or `ChangeDetectorRef`.

In the template:

- Render the shared Add form as a step, not an independent overlay.
- Supply the same step/candidate state to mobile and desktop.
- Keep empty-name and known-duplicate validation on the Add step.

### Tests

Update `select-user.component.spec.ts` to prove:

- Add submission shows confirmation with the entered name.
- Add submission does **not** call `createMember`.
- Add submission does **not** reload the roster.
- Back after adding discards the draft and the attempted name is absent from the roster.
- Back after selecting an existing member also creates nothing.
- Blank/known-duplicate input prevents entering confirmation.

**Done when:** the new state model works and tests pass, with no create-on-Add behavior remaining.

**Status: DONE.** Corrections applied: complete the roster source on component destroy before `shareReplay`; expose the raw `candidate$`; add the Cancel-path test; and assert blank/duplicate submissions do not enter confirmation. Corrections rejected: none.

## 5. Phase 2 — Commit on Continue and complete the required CON-42 handoff

### Goal

Make Continue the single commitment point for both existing and new members.

### Files to change

- `frontend/src/app/features/select-user/select-user.component.ts`
- `frontend/src/app/features/select-user/mobile-select-user/mobile-select-user.component.ts`
- `frontend/src/app/features/select-user/pc-select-user/pc-select-user.component.ts`
- `frontend/src/app/features/select-user/select-user.component.spec.ts`
- Add a small in-memory member-session service and spec, for example:
  - `frontend/src/app/services/member-session.service.ts`
  - `frontend/src/app/services/member-session.service.spec.ts`

### Changes

- Replace the no-op `openUserSession()` methods with a `continueRequested` output handled by the parent.
- On Continue with an existing member:
  - Do not POST.
  - Set the active member in the in-memory member-session service.
  - Navigate to the existing group events route using the authenticated group ID.
- On Continue with a draft:
  - Call `GroupService.createMember` exactly once with the trimmed name.
  - On success, replace the draft with the returned real member.
  - Refresh the roster.
  - Activate the returned member and navigate.
- On creation failure:
  - Stay on confirmation.
  - Show the backend error inline.
  - Preserve the draft for correction or Back.
  - Do not navigate.
- The group JWT is unchanged.
- Backend member creation and atomic `MEMBER_ADDED` history behavior remain unchanged.

### Tests

- Continue with an existing member activates/navigates without calling `createMember`.
- Continue with a draft posts once, activates the returned member, refreshes the roster, and navigates.
- Duplicate/cap/server failure remains on confirmation, shows the error, and does not navigate.
- Back before Continue performs no backend request and creates no history entry.
- Member-session state is observable and contains the selected member after Continue.

**Done when:** a new user can complete the flow, and Back before commitment is genuinely side-effect free.

**Status: DONE.** Corrections applied: guard selection/add/continue while a commit is in flight; separate navigation failures from creation failures; return generic messages for 5xx errors; assert exactly one POST; add in-flight selection and retry-after-server-error tests. Corrections rejected: none. Mobile commit/error rendering is verified in Phase 3.

## 6. Phase 3 — Make desktop a step flow and align mobile

### Goal

Show one step at a time on desktop instead of expanding confirmation below the roster.

### Files to change

- `frontend/src/app/features/select-user/select-user.component.html`
- `frontend/src/app/features/select-user/pc-select-user/pc-select-user.component.html`
- `frontend/src/app/features/select-user/pc-select-user/pc-select-user.component.spec.ts`
- `frontend/src/app/features/select-user/mobile-select-user/mobile-select-user.component.html`
- `frontend/src/app/features/select-user/mobile-select-user/mobile-select-user.component.ts`
- `frontend/src/app/features/select-user/mobile-select-user/mobile-select-user.component.spec.ts`

### Desktop changes

- Render roster and Add Member only on the roster step.
- Render the Add form as a full replacement step/card, not an expansion.
- Render confirmation as a full replacement step/card.
- Back returns to the roster.
- Loading, empty, and failure states remain on the roster step.
- Add Member is not offered while confirmation is active.

### Mobile changes

- Drive the existing translated panels from the same shared step model.
- Preserve pagination, touch gestures, and animations where practical.
- Keep the neutral avatar presentation.

### Tests

- Desktop roster disappears when Add or confirmation is active.
- Desktop Add form replaces the roster rather than appearing alongside it.
- Desktop Back restores the roster.
- Mobile still shows real roster data and named confirmation.
- Mobile pagination and Back behavior still work.
- Existing loading, empty, error, and avatar-safety tests continue to pass.

**Done when:** desktop and mobile have the same logical steps, with presentation appropriate to each viewport.

**Status: DONE.** Corrections applied: added a mobile-width Back test proving the confirmation step returns to the roster, and added a rendered mobile pagination test using the page controls. Corrections rejected: none.

## 7. Final verification

Run:

- `npm --prefix frontend run test:ci`
- `npm --prefix frontend run build`
- `mvn -pl backend -am test`
- `GroupMembersLocalPostgresTest` against a database whose name ends in `_test`

Backend tests should not need behavioral changes because the existing creation endpoint is simply called later in the flow.

### Manual acceptance checks

1. Add a name, see confirmation, then press Back:
   - the name is not in the roster;
   - no member was created;
   - no history entry exists.
2. Add the same name again and confirm:
   - the member is created once;
   - it appears in the roster;
   - exactly one history entry exists.
3. Select an existing member and confirm:
   - no new member is created.
4. On desktop, roster, Add form, and confirmation each appear as separate steps.
5. Repeat the checks on mobile with pagination and animations intact.
6. Trigger a duplicate-name error at commitment:
   - the error appears inline;
   - the draft remains available for correction or Back;
   - no navigation occurs.

## Scope boundaries

- **Included only because required by deferred creation:** the CON-42 in-memory activation and navigation handoff.
- **CON-11:** localStorage persistence, reload survival, and Switch identity remain separate.
- **CON-19:** no member deletion API or admin member management.
- **CON-36:** no avatar colors or avatar-format work.
- **CON-37:** no broader responsive redesign beyond this step layout.
- **Backend:** no API, schema, migration, or history changes required.