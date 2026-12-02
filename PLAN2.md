# CON-18 follow-up: spinner color parity and a multi-step create dialog

Branch: continue on `ab/con-18-wire-create-group-dialog` (PR #11 is open; do not branch off or touch
the join dialog, backend, or migrations).

## Context

- The join dialog styles its in-field pending spinner with
  `.group-name-status-spinner { --mdc-circular-progress-active-indicator-color: currentColor; }`
  (`existing-group-dialog.component.scss`). The create dialog reuses the `text-secondary` class on
  the spinner but its SCSS never got the rule, so the spinner renders in the default theme color
  instead of the green the login dialog shows.
- The create dialog stacks 4 outlined fields (group name + availability icons, group password,
  admin passphrase, your name) plus hints, popovers, an inline error block, and the submit button
  in one full-screen dialog. On phones that is too much content; it must become multi-step.
- The create dialog's icon-driven field machinery (status getters, popovers, error state matcher,
  responsive touch/inline flags, sr-only announcements) is correct and must be preserved verbatim —
  only its arrangement changes.
- `MatStepperModule` is imported in `app.module.ts` but unused anywhere; there is no existing
  styling precedent for it.

## Decisions (veto before execution if any is wrong)

1. **Step grouping — 3 steps.** Step 1: group name (with the live availability check, alone so the
   spinner/icons have room). Step 2: group password + admin passphrase (both secrets, they fit two
   fields on a phone). Step 3: your name + the Create button. Rejected: 4 single-field steps (too
   many taps for lazy users); 2 steps (name + your name together reads oddly and still stacks a
   field with the availability check).
2. **Multi-step on all screen sizes.** One layout, one code path, one test surface. The full-screen
   dialog works fine as a wizard on desktop. Rejected: single-page on desktop + stepper on mobile
   (two templates to build, style, and test).
3. **Custom step flow, not the Material stepper.** A `currentStep` state with `*ngIf` step
   containers, a minimal "Step N of 3" indicator, and Back/Continue buttons in the existing
   Tailwind idiom. Rejected: `mat-stepper` — it would need its MDC chrome restyled from scratch
   against the dark background, which is CON-37's job, not this fix's.
4. **Spinner fix is the one SCSS rule copied from the join dialog** — no shared-styles refactor.

---

## Phase 1: Field spinner color parity

**Goal:** the create dialog's pending group-name spinner is the same green as the join dialog's.

**Files**
- `frontend/src/app/dialogs/create-group-dialog/create-group-dialog.component.scss`: append
  `.group-name-status-spinner { --mdc-circular-progress-active-indicator-color: currentColor; }`
  (copy verbatim from `existing-group-dialog.component.scss`). Nothing else changes.

**Tests**
- `create-group-dialog.component.spec.ts`: extend the existing availability test — after
  `groupNameControl.setValue(...)` and `tick(400)` (before flushing the check), assert the dialog
  renders an element with class `group-name-status-spinner` while `groupNameStatus === 'pending'`,
  then flush as today. (The stroke color itself is a CSS variable; Karma cannot meaningfully assert
  it, so the color is verified manually in Phase 3's doc steps.)

**Done when**
- `CHROME_BIN=<chromium> npm run test:ci` passes; `npm run build` passes; the join dialog SCSS is
  untouched.

**Status: DONE.** Frontend 27/27 tests pass; `npm run build` passes; join dialog untouched.
- Corrections applied: normalized the edited SCSS to LF (the append had introduced mixed CRLF/LF).
- Corrections rejected: none.

---

## Phase 2: Multi-step create dialog

**Goal:** one field group per step with gating, Back/Continue navigation, and the Create button on
the last step. All existing validation, icon, popover, submit, and error behavior preserved.

**Component** (`create-group-dialog.component.ts`)
- Add `public readonly stepCount = 3;` and `public currentStep = 0;` (0 = name, 1 = secrets,
  2 = your name). Do not use signals — the component is plain-state style like its siblings.
- `public get canAdvance(): boolean` — step-aware gate:
  - step 0: `groupNameControl.valid` (pending or taken blocks advancing);
  - step 1: `groupPasswordControl.valid && adminPassphraseControl.valid
    && !groupForm.hasError('passphraseMatchesPassword')`;
  - step 2: `canSubmit`.
- `public nextClicked(): void` — advance only when `canAdvance`.
- `public backClicked(): void` — step 0 is a no-op.
- In the create `409` handler, alongside the existing name re-check, set `currentStep = 0` so the
  user lands back on the name step where the red x and the conflict message now agree.
- `canSubmit`, `continueClicked`, statuses, popovers, and all other members stay as they are.

**Template** (`create-group-dialog.component.html`)
- Move each existing field block verbatim (unchanged internals, popovers included) into
  `<div *ngIf="currentStep === 0|1|2">` containers. Controls live in the form group, so values
  persist when navigating back and forth; nothing is reset on step change.
- Under the title: a compact indicator — "Step {{ currentStep + 1 }} of {{ stepCount }}" with three
  dots (Tailwind `bg-secondary` filled / `bg-secondary/25` hollow), plus a per-step subtitle line
  (name / passwords / your name). No other styling work (CON-37).
- Footer row (below the inline error block, which stays global and visible on every step):
  - `Back` ghost button when `currentStep > 0` (`data-testid="create-group-back"`).
  - `Continue` secondary button (existing button styling, `data-testid="create-group-next"`) when
    not on the last step, `[disabled]="!canAdvance"`.
  - The existing Create button (`data-testid="create-group-submit"`, spinner + `!canSubmit`
    binding) only on the last step.
- Keep the cancel control, hint block, and `sr-only` status region as they are.

**Tests** (`create-group-dialog.component.spec.ts` — restructure, keep fakeAsync)
- New navigation/gating tests:
  - Initially only the name field renders; password/passphrase/your-name inputs and the Create
    button are absent; the Continue button is disabled.
  - Advancing is blocked while the name is empty, malformed, pending, or taken; after
    `setGroupName(...)` with an available flush, `nextClicked()` reveals the secrets step.
  - On the secrets step, an equal passphrase/password blocks advancing; fixing it unblocks.
  - `backClicked()` returns to the previous step and is a no-op on step 0; the step indicator text
    tracks `currentStep`.
  - The last step renders the Create button; `canSubmit`/disabled behavior unchanged.
- Existing submit/error tests: drive one happy path fully through the UI
  (fill name → next → fill secrets → next → fill your name → submit → create + login flushed), and
  for the remaining flows set `component.currentStep = 2` before `continueClicked()` to keep them
  terse. The 409 test additionally asserts `currentStep` resets to 0.
- The Cancel, availability, passphrase-mismatch, whitespace-name, double-submit, console-spy, and
  400/500/network/created-but-not-signed-in assertions all remain, adapted to the step container.

**Done when**
- `CHROME_BIN=<chromium> npm run test:ci` passes with the reorganized suite (no test deleted —
  moved or extended); `npm run build` passes; `mvn -Pprod clean package` passes (49 backend tests).

**Status: DONE.** Frontend 33/33 tests pass; `npm run build` and `mvn -Pprod clean package`
(49 backend tests) pass.
- Corrections applied:
  - Major: added a test that navigates 1 → 0 with `backClicked()` and asserts the name re-check is
    pending during the re-render, then resolves to valid with exactly one check-name request. This
    exercises the `backClicked()` pre-call branch that previously had no coverage.
  - Minor: removed the never-true `[class.opacity-25]="currentStep < 0"` binding on the first step
    dot (dot 0 is always filled).
- Corrections rejected:
  - Minor "set `currentStep = 2` before `continueClicked()` in every remaining submit test": not
    applied — those tests do not assert footer state, so it has no functional effect.
- Deviations:
  - Step containers use `<ng-container *ngIf>` (no extra layout node); field markup inside is
    unchanged.
  - Inactive dots use `bg-secondary` + `opacity-25` because Tailwind class names containing `/`
    cannot be used in `[class.x/y]` bindings.
  - Because Angular's `FormGroupDirective.addControl` re-runs a re-created control's async validator
    mid-change-detection, `backClicked()` (1 → 0) and the create 409 handler start the name check
    before the step renders (`updateValueAndValidity({emitEvent:false})`) so the control is already
    pending during that render. Reviewer verified this against Angular 16.2.11 and confirmed it
    issues no duplicate request and does not wipe the 409 message.

---

## Phase 3: Docs, PR, and bookkeeping

**Goal:** the manual procedure, PR description, and plan record match the shipped dialog.

**Files**
- `docs/TESTING_CON-18.md`: rewrite the UI procedure for the wizard — the three steps and their
  gating; a phone-sized check (`toggle device toolbar, 375px`) confirming each step fits without
  scrolling or overlap; the pending group-name spinner renders green like the join dialog; the 409
  note updated (name step reopens with the red x); refresh the automated test count.
- PR #11 description: update the summary (multi-step, spinner parity) and the manual steps; apply
  with a recent `gh` binary (the installed 2.46 cannot edit this repo's PRs — Projects-classic
  GraphQL deprecation; reuse the `GH_TOKEN="$(gh auth token)" <newer-gh> pr edit 11
  --body-file` approach already proven on this branch).
- `PLAN1.md`: append an addendum recording the two corrections, the 3-step decision, and the
  rejected alternatives.
- Commits in the established style (`CON-18 / ...`), push, working tree clean.

**Done when**
- All commands from Phase 2 still green; PR body verified to show the stepper steps; `git status`
  clean; local and remote in sync.

**Status: DONE.** `docs/TESTING_CON-18.md` rewritten for the 3-step wizard (including a 375px
mobile check and the spinner-parity check), `PLAN1.md` addendum 2 added, PR #11 description updated
and branch pushed. Frontend 33/33 tests and `npm run build` re-run green (Phase 3 is docs/PR only;
backend untouched since the last green `mvn -Pprod clean package`).
- Corrections applied: none (docs/PR phase).
- Corrections rejected: none.

---

## Assumptions

- The join ("Enter Group Name") dialog, backend, and database are untouched.
- Form values persist across Back/Continue because controls stay in the form group; only the DOM
  toggles.
- "Fits on mobile" means the step content renders without clipping at a 375px viewport; pixel-level
  polish is not in scope (CON-37 owns the responsive pass).
- The inline create-error block stays global rather than per-step, so a server error is visible
  wherever the user currently is; the 409 case additionally returns to the name step.

## Risks

- The Phase 2 template restructure is the largest frontend change on this branch; mitigate by moving
  the existing field blocks verbatim into step containers rather than rewriting them.
- The touch-only auto-popover behavior must keep working per field; the existing media-query flags
  and `activeStatusField` priority are untouched, so risk is low but the manual phone check in
  Phase 3 covers it.
- `gh` PR edits still require the newer-binary workaround; noted in Phase 3 so the build agent does
  not burn time rediscovering it.

## Deferred

- CON-37: full styling and responsive pass (the step chrome reuses existing Tailwind utilities
  only).
- CON-20: real roster / adding members on the member-selection screen.
- CON-22: rate limiting on create/login.
