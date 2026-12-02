# CON-18: Wire the create-group dialog to the API

Branch: `con-18-wire-create-group-dialog`

## Context

- `create-group-dialog.component.ts:31-33`: `continueClicked()` only closes the dialog. The form has only `groupName` and `groupPassword`. The component injects CDK `DialogRef`, but `JoinComponent` opens it with Material `MatDialog`, which provides `MatDialogRef`. This is a DI mismatch.
- `POST /api/groups/create` (`GroupController.java:23`) is public. It takes `{name, password, adminPassphrase, memberNames}` and returns 201 with `GetGroupDTO {id, name, createdAt, members[]}`. It returns no JWT.
- On errors it returns a plain-text body: 400 for validation failures (for example "Group password must be at least 8 characters") and 409 for "A group with that name already exists". Error messages never echo secrets (CON-17).
- The join flow (`existing-group-dialog.component.ts:298-322`) works like this: `AuthService.login()` stores the JWT (`localStorage["convoke.jwt"]` plus a signal), the dialog closes, and the app navigates to `/page/select-user/:groupId`. `authGuard` requires a JWT whose `groupId` matches the route.
- `ErrorInterceptor` (`errorHandler/error.interceptor.ts:37-46`) sends every non-2xx response to the global error dialog. The only exceptions are `/api/auth/login` and `/api/groups/check-name`.
- Frontend: Angular 16, NgModule-based, reactive forms, Angular Material, Tailwind. Tests use Karma and Jasmine, but there are no `*.spec.ts` files. The `test` target in `angular.json` uses `other/tsconfig.app.json`, which has no jasmine types and no spec includes. `frontend/tsconfig.spec.json` exists but nothing uses it.
- The repo has no AGENTS.md. Conventions are inferred from the code and earlier plans:
  - Commit messages are prefixed `CON-xx / ...`.
  - Backend tests run with `mvn -pl backend -am test`.
  - The full build is `mvn -Pprod clean package`.
  - Secrets are never logged or returned.

## Decisions (confirmed with user)

1. **Entering the group:** call `AuthService.login(name, password)` after a 201 from create, then navigate to `/page/select-user/:groupId`. The backend contract does not change.
2. **Member roster input:** a reactive `FormArray` with one text field per member, an "Add member" button, and a remove button on each row. It starts with one empty row, labelled as your own name. At least one row always remains.
3. **Frontend tests:** enable Karma specs (TestBed + `HttpClientTestingModule`) and run them headless.

---

## Phase 1: Frontend test infrastructure, GroupService, inline error handling for create

**Goal:** Make frontend specs runnable. Add a typed service call for `POST /api/groups/create`. Stop create errors from opening the global error dialog, because the create dialog will show them inline.

**Files**
- `frontend/angular.json`: point the `test` target's `tsConfig` to `tsconfig.spec.json`. Leave the build targets unchanged.
- `frontend/package.json`: add a script `"test:ci": "ng test --watch=false --browsers=ChromeHeadless"`. The existing `test` script stays as it is.
- `frontend/src/app/models/groups/group.models.ts` (new): add the interfaces `CreateGroupRequest {name, password, adminPassphrase, memberNames: string[]}`, `GroupMember {id, groupId, displayName, avatar, createdAt}` and `GroupDetail {id, name, createdAt, members?: GroupMember[]}`. These mirror `CreateGroupDTO` and `GetGroupDTO`/`GetMemberDTO`, with the same JSON property names.
- `frontend/src/app/services/group.service.ts` (new): `@Injectable({providedIn: 'root'})`, with `createGroup(request: CreateGroupRequest): Observable<GroupDetail>` that posts to `${environment.baseUrl}/api/groups/create`. Use the same URL style as `AuthService`. No logging.
- `frontend/src/app/errorHandler/error.interceptor.ts`: add `/api/groups/create` to the `handledInline` list and update the comment.

**Tests**
- `group.service.spec.ts` (new, `HttpClientTestingModule` + `HttpTestingController`). Covers part of **AC1**:
  - `createGroup` sends exactly one POST to `/api/groups/create`.
  - The body is exactly `{name, password, adminPassphrase, memberNames}`, with no extra fields.
  - It emits the parsed `GroupDetail`.
- `error.interceptor.spec.ts` (new; a real interceptor registered with `HTTP_INTERCEPTORS` and a spy `ErrorService`). Covers the precondition for the failure path of **AC2**:
  - A 409 or 400 from `/api/groups/create` is re-thrown to the caller and does **not** call `ErrorService.addError`.
  - A 500 from another URL still calls `addError` (regression check).
  - The existing login and check-name exclusions still hold.

**Done when**
- `CHROME_BIN=<path to chromium> npm run test:ci` passes in `frontend/`.
- `npm run build` passes.
- `mvn -pl backend -am test` still passes.

**Status: DONE.** Tests: frontend 8/8 passing, backend 49/49 passing; dev build passes.
- Corrections applied: none (review found nothing).
- Corrections rejected: none.
- Deviation: added `frontend/karma.conf.js` with a `ChromeHeadlessNoSandbox` launcher (unprivileged sandbox unavailable), and removed the pre-existing invalid `allowedCommonJsDependencies` plus missing `quill` style entries from the `test` target only so the karma builder starts. `test:ci` now uses `ChromeHeadlessNoSandbox`.

---

## Phase 2: Dialog form with admin passphrase and member roster

**Goal:** The dialog collects every field the create endpoint needs. Client-side validation mirrors the backend, which stays the authority. `MatDialogRef` is used correctly. The submit button still only closes the dialog.

**Files**
- `frontend/src/app/dialogs/create-group-dialog/create-group-dialog.component.ts`:
  - Inject `MatDialogRef<CreateGroupDialogComponent>` from `@angular/material/dialog` instead of CDK `DialogRef`.
  - Form controls:
    - `groupName`: required, `^[a-zA-Z0-9_-]+$`, max 50.
    - `groupPassword`: required. Reuse `passwordMinLength(8)`, `passwordContainsLetter()` and `passwordContainsNumber()` from `utilities/validators.ts`.
    - `adminPassphrase`: same validators as `groupPassword`.
    - `memberNames`: a `FormArray` of required, trimmed, max-50 controls, initialised with one control.
  - Group-level validators:
    - The admin passphrase must differ from the group password.
    - Member names must be unique, compared case-insensitively after trimming.
  - Add `addMember()`, `removeMember(i)` (no-op when only one row is left) and a `memberNames` getter.
  - Add small new validators to `utilities/validators.ts` (for example `passphraseDiffersFrom`, `uniqueMemberNames`) only where nothing suitable exists yet. Do not modify the existing validators.
- `create-group-dialog.component.html`:
  - Add an "Admin passphrase" password field with a short hint: it unlocks group settings only.
  - Add a "Who's in the group?" section with one `mat-form-field` per member. Placeholder for the first row: "Your name". Add the "Add member" button and per-row remove buttons with `aria-label`s.
  - Show inline `mat-error` messages for each validator.
  - Update the subtitle copy to mention all fields.
  - Keep the existing Tailwind classes and layout. Do no styling or responsive work (see Deferred).
- `app.module.ts`: only if a Material module that is not yet imported is needed. Expected: no change.

**Tests**
- `create-group-dialog.component.spec.ts` (new). It declares the real component with `ReactiveFormsModule`, the Material form, input and dialog modules and `NoopAnimationsModule`. It provides a `MatDialogRef` spy and `HttpClientTestingModule`. Covers part of **AC1**, because the dialog must collect every field before it can submit them:
  - The form is invalid until name, password, passphrase and at least one member name are filled, and the Create button is disabled.
  - The form is invalid when the passphrase equals the password.
  - The form is invalid with duplicate member names (`"Ana"` and `" ana "`).
  - `addMember` adds a row and `removeMember` removes one, but the last row is never removed.
  - With valid values the button is enabled.
  - Clicking Cancel calls `MatDialogRef.close()`. This is a regression check for the DialogRef fix.

**Done when**
- `npm run test:ci` and `npm run build` pass.
- Opening the dialog from the welcome page at runtime works, and Cancel closes it.

**Status: DONE.** Tests: frontend 14/14 passing; dev build passes.
- Corrections applied:
  - Major: moved the group-level `passphraseMatchesPassword` error out of the admin-passphrase `mat-form-field` (a child control that is individually valid never renders its own `mat-error`), and added a spec assertion that the message renders.
  - Minor: added a `maxBytes(72)` validator on both secrets and a 50-member cap in `addMember()` to mirror the backend.
  - Minor: removed the unused `createMemberControl(value)` parameter, the redundant `updateValueAndValidity()` in `removeMember`, and the out-of-scope `mt-3` class.
- Corrections rejected: none.
- Note: the reviewer could not execute Karma (no Chrome in its sandbox); the 14 tests were run here headless with Playwright Chromium.

---

## Phase 3: Submit to the API, enter the group, show errors

**Goal:** Submitting calls the create endpoint with all four fields. On success the app logs in and navigates into the group. On failure the dialog stays open and shows the error. Add a manual test procedure.

**Files**
- `create-group-dialog.component.ts`: inject `GroupService`, `AuthService` and `Router`. Add the state `submitting: boolean`, `createError: string | null` and `createdGroup: GroupDetail | null`. `continueClicked()` works as follows:
  1. Return immediately if the form is invalid or a submission is in flight.
  2. Set `submitting = true` and clear `createError`.
  3. Call `groupService.createGroup({name: trimmed name, password, adminPassphrase, memberNames: trimmed values})`.
  4. On 201, call `authService.login(created.name, password)`. On login success, close the dialog and run `router.navigate(['page/select-user', loginResponse.groupId])`. Use the same pattern as the join dialog.
  5. If create fails with a 400 or 409 whose `error` is a non-empty string, show that server message. The server guarantees these messages contain no secrets.
  6. If create fails with status 0 or a 5xx, show "Something went wrong. Please try again."
  7. If create succeeds but login fails, set `createdGroup` and show "Your group was created, but we couldn't sign you in. Use 'Join existing group' with your group name and password." Disable further submission so a retry cannot trigger a misleading 409.
  8. Always reset `submitting`.
- Never `console.log` the form values or the request. Do not keep the passwords anywhere except in the form controls.
- `create-group-dialog.component.html`:
  - Add an inline error block (role `alert`) for `createError`.
  - Disable the button and show a `mat-spinner` while `submitting`, like `existing-group-dialog.component.html:156-167`.
  - Keep the button disabled when the form is invalid or `createdGroup` is set.
- `docs/TESTING_CON-18.md` (new). Follow the style of `TESTING_CON-17.md` and cover:
  - Creating a group and landing on select-user with a JWT in localStorage.
  - A duplicate name showing the 409 message inline with no global error dialog.
  - A weak password showing a 400 or client-side error.
  - The DevTools Network tab showing the four-field body, with no secrets in the console.

**Tests**
Added to `create-group-dialog.component.spec.ts`. Use the real `GroupService` and `AuthService` over `HttpTestingController`, and a `Router` spy.
- **AC1:**
  - Submitting a valid form sends one POST to `/api/groups/create`.
  - The body equals `{name: "MIKES-FRIENDS", password, adminPassphrase, memberNames: ["Mike", "Sarah"]}`, with name and member names trimmed.
  - A double click while submitting sends only one request.
- **AC2 (success path):**
  - After the 201 response, one POST goes to `/api/auth/login` with `{groupName, password}`.
  - After the login response, `localStorage["convoke.jwt"]` holds the token, `dialogRef.close` has been called and `router.navigate` was called with `['page/select-user', id]`.
  - Clear localStorage in `afterEach`.
- **AC2 (failure paths):**
  - A 409 with body "A group with that name already exists" leaves the dialog open, renders the message in the error element and makes no login request.
  - A 400 shows the server message.
  - A 500 or status 0 shows the generic message.
  - Create succeeds but login returns 500: the "created but couldn't sign you in" message is shown, the dialog stays open, the button is disabled and nothing navigates.
- **Security:** a spy on `console.log` and `console.error` is never called with the password or passphrase during either flow.

**Done when**
- `npm run test:ci`, `npm run build` and `mvn -Pprod clean package` pass.
- The manual procedure in `docs/TESTING_CON-18.md` has been run against a local database: create, then land on select-user, and a duplicate name shows an inline error.

**Status: DONE.** Tests: frontend 24/24 passing; `npm run build` and `mvn -Pprod clean package` (49 backend tests) pass. The manual UI/DB procedure is documented for a human; it was not executed here (no database/browser session).
- Corrections applied:
  - Minor: sign-in failure copy now points at the real button label "Enter Group Name" (was "Join existing group"); spec assertion updated.
  - Minor: added V9 destructive-migration warning to `docs/TESTING_CON-18.md` prerequisites.
  - Minor: added the missing "secrets are not logged" row to the traceability table.
  - Minor: added a console-spy test for the failure flow (409) in addition to the happy path; doc test count updated to 24.
- Corrections rejected:
  - The group-name trim cannot be exercised through the form (the pattern validator rejects whitespace, so `trimmedValue('groupName')` is defensive only). Kept the trim as defense-in-depth per the plan wording rather than dropping it; no uncleared coverage gap remains that is reachable by a user.

---

## Assumptions

- After create, "enters the group" means landing on `/page/select-user/:groupId` with a valid JWT, the same as after a join. That screen still shows a hardcoded roster until CON-20 lands. That is acceptable for this issue.
- The plain-text 400 and 409 messages from the server are safe to show verbatim. CON-17 tests confirm they never contain the submitted secrets.
- No live "name taken" check while typing. `groupExistsValidator` flags missing groups, not taken ones. A duplicate name shows up as the inline 409 error on submit.
- No "confirm passphrase" fields. This follows the README's minimal-input principle.
- Headless Karma uses Playwright's Chromium: `CHROME_BIN=~/.cache/ms-playwright/chromium-1255/chrome-linux64/chrome`. CI or other machines need Chrome or Chromium available through `CHROME_BIN`.
- No backend code changes and no database migrations are needed.

## Risks

- **Karma setup:** the test target has never been used. Global styles such as Font Awesome Pro and ag-grid CSS must resolve from `node_modules`. Headless Chromium may need `--no-sandbox`. If it does, add a minimal `karma.conf.js` with a `ChromeHeadlessNoSandbox` custom launcher and reference it from `angular.json`. Keep that change in Phase 1.
- **Create succeeds but login fails** (network error, or future rate limiting from CON-22): the group exists, but the user is not signed in. This is mitigated by the explicit message and by disabling resubmission.
- **Secrets in transit:** the passwords are sent as plain JSON. Confidentiality depends on HTTPS at deployment (CON-15). The UI should not add any logging.
- **DialogRef swap:** the change from CDK `DialogRef` to `MatDialogRef` could affect other code that relies on the old injection. Only this component uses it, so the risk is low.

## Deferred to other issues

- **CON-37:** styling and mobile-responsive layout of the dialog, including the member list.
- **CON-20:** the select-user screen showing the real roster (members returned by the API).
- **CON-11:** persisting the group and member identity in local storage beyond the existing JWT.
- **CON-22:** rate limiting and brute-force protection on create and login.
- **CON-19:** changing the passphrase or members after creation (Admin page).
- **CON-23:** writing a "group created" entry to the group history.
- **CON-21:** per-group authorization hardening.

## Addendum (post-review redesign)

After review, two UX issues were corrected:

1. **Icon-driven inputs.** The create dialog now matches the "Enter Group Name" dialog: status
   spinner/check/x icons in each `matSuffix`, hover/tap popovers, `ShowOnDirtyErrorStateMatcher`,
   responsive touch-only/inline-error flags, and a live group-name availability check
   (`groupNameAvailable`, added to `utilities/validators.ts`) against `/api/groups/check-name`.
2. **Member roster simplified.** The dynamic `FormArray` was removed. The dialog collects a single
   "Your Name" field and sends it as the one-member initial roster (`memberNames: [yourName]`),
   satisfying CON-17's "at least one member" rule. Adding the rest of the roster moves to the
   follow-up member-selection page, tracked by CON-20. This is an explicit deviation from the
   original Phase 2 wording, which called for the full roster in the dialog.

Frontend tests updated to 27 (fakeAsync for the debounced availability check). Backend untouched.

Follow-up review corrections applied:
- Removed the now-unused `uniqueMemberNames` validator.
- After a create `409`, re-run the group-name availability check (without emitting value changes) so the field icon agrees with the inline conflict message.
- Dropped a no-op `self-start` class on the passphrase-mismatch error.
- Corrected `docs/TESTING_CON-18.md`: a taken name is now caught by the live check (submit disabled); the `409` inline path is documented as a race, and the weak-password step no longer references a server-only name failure.

## Addendum 2 (PLAN2: spinner parity and multi-step dialog)

Two UX corrections were applied after CON-18 shipped:

1. **Field spinner color parity.** The create dialog's SCSS was missing the join dialog's
   `.group-name-status-spinner { --mdc-circular-progress-active-indicator-color: currentColor; }`
   rule, so its pending spinner rendered in the default theme color. The rule was copied over, and
   the spec now asserts the spinner appears while the name check is pending.
2. **Multi-step dialog.** The single crowded form became a 3-step wizard (name → secrets → your
   name) with Back/Continue, per-step gating, and the Create button only on the last step, so each
   step fits on a phone. Rejected alternatives: 4 single-field steps (too many taps), a 2-step split
   (awkward grouping), desktop-only single-page + mobile stepper (two layouts), and the Material
   stepper (its MDC chrome would need restyling that belongs to CON-37).
   - Custom step flow with `<ng-container *ngIf>` step containers; values persist because the
     controls stay in the form group.
   - Because Angular's `FormGroupDirective.addControl` re-runs a re-created control's async
     validator, `backClicked()` (1 → 0) and the create `409` handler start the name check before the
     step renders so the control is already pending during that render.
   - Step dots use `bg-secondary` + `opacity-25` for inactive dots (Tailwind class names with `/`
     cannot be used in `[class.x/y]` bindings).

Frontend tests are now 33; backend unchanged.
