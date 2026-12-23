# Freesia Web

<img src="./public/brand/freesia-mark.svg" width="64" height="64" alt="Freesia" />

English | [简体中文](./README.zh-CN.md)

The web interface for Freesia Admin, built with Vue 3, TypeScript, Vite, Element Plus and Pinia.

## Development

Requires Node 20.19+ and pnpm 11.

```sh
pnpm install --frozen-lockfile
pnpm dev
```

Open http://localhost:3000. Development requests to `/api` are forwarded to `http://localhost:8080`; set `VITE_API_PROXY_URL` to use a different backend. Initialize the first administrator as described in the root README. Login, sessions, organizations, accounts, roles, menus, verification settings and log queries use the real backend. Dashboard metrics and tasks, notifications and chat are demos. Shortcut placeholders remain, and the holiday configuration is empty by default. Freesia does not offer self-registration. Access control independently manages password sign-in, email code sign-in and password recovery. When enabled, Sign in with email code opens the form directly. The password link at the bottom left returns to password sign-in. Both preserve the redirect destination. Remember account is opt-in. Only the username or security email is saved after successful sign-in, never the password. Unchecking clears it immediately. Forgot password always opens the form, including on direct visits. Requesting a code when recovery is disabled or mail is unavailable shows the corresponding error without starting a countdown or clearing input. Check neutral send feedback, a 60-second reminder that permits manual retry, and input retention on failure. If sign-in options fail to load, retry without leaving the page. Password sign-in remains available.

The login slider turns only the covered part of the prompt white as you drag. It is local interaction, not server-side protection; no captcha ticket or password is persisted. Access stays in memory, never browser storage. Refresh is a persistent HttpOnly cookie, not response JSON or a JavaScript-readable credential. A reload/reopen restores only a server-validated session and reloads account/menu permissions.

Only explicit Access expiry permits one refresh and one continuation of the unexecuted request. Concurrent requests share refresh work; network/503 failures and uncertain refresh responses retain the page/session without automatically replaying business operations. Logout synchronizes across tabs. Same-account login can restore work tabs after permission checks; account changes clear them. Existing dashboard content remains a demo.

Navigation, breadcrumbs, work tabs and permission trees use the server title for the active language, falling back to the default name. Custom tab names win. Search also matches other translations.

The expanded sidebar defaults to 260 px to fit the built-in Chinese and English menu titles, including icons and arrows. Older settings at the previous default of 230 px follow the new default; other saved widths are preserved.

Expand **Languages** next to a directory, menu or button name to enter optional titles. Clearing a translation restores the default name without changing the other language.

Menu maintenance refreshes the current account's usable navigation without reloading the app. Clearing a cached iframe menu's external link switches back to its internal page without leaving an empty iframe above it. Tabs whose paths are no longer registered are removed, including fixed tabs; the 404 fallback does not make a stale tab valid. Hidden but usable pages remain valid.

Login, refresh and logout send `X-Freesia-CSRF: 1` through the same-origin `/api` proxy. Production requires HTTPS and Secure cookies; do not enable cross-origin credential access as a workaround.

Real clicks, key presses and wheel events on visible, unlocked pages trigger activity reports. Tabs use a separate Web Lock to share a 60-second cooldown per session. Reports include no input content, never run on a timer and do not interrupt the original action on failure.

A successful user unlock shares the same cooldown; failed unlocks do not report.

Manual lock covers only the current tab. Unlock it with the password you chose when locking. It does not sign you out or block context menus, shortcuts or reloads. The cover survives reloads in the same session. Tab storage (`freesia-admin:screen-lock:v1`) holds the session identifier and a salted lock verifier, never the password. Unlocking, signing out or switching sessions clears it. Sign out before leaving the device unattended.

Compare the header avatar with the lock dialog and the locked screen, then reload while locked. All three should show the current account’s avatar. If it is unavailable, they should show the first character of the nickname or username instead.

When opening a page, the first result fades in as a single block, including empty states, settings and personal account data. Turning off page animations or requesting reduced motion skips this fade. List headers, rows and pagination appear together; paging, sorting and refreshing do not replay the effect. It stays with the rows during refresh and until the outgoing page has faded away. When paging, only the selected page and boundary arrows should change state. Other page numbers stay enabled, and a late response must not replace the last page chosen. Returning to a cleared list never shows the previous result while waiting for new data.

For confirmations such as deletion, logout and discarding edits, clicking the backdrop or pressing Esc must do nothing. Check that explicit cancel and close actions still work.

Change role permissions and close the drawer. It should discard the draft without prompting and show the saved permissions when reopened. Check individual and bulk expansion in Organization and Menu Management, nested attempts and recipients in mail records, search filters and dropdown panels. Reduced motion skips the reveal.

In the theme drawer, press **Copy Config** and **Reset Config**. Both should show the same press and ripple feedback as list buttons.

Settings → Theme Color and the sign-in palette show the light shade at bottom left and the dark shade at top right. The default Freesia Violet pairs lilac (#9984E3) with #B9A5F5 at night. The light logo shares the lilac accent in its center petal. It follows light and dark mode, not custom accent choices. Saved defaults #7656D6 and #E1D9FC resolve to the new pair. In light mode, solid primary buttons on pages and in dialogs, as well as the active page number, use white text for every accent. Other buttons keep their own colors. Settings also accepts a custom HEX value. Switching modes adapts the displayed shade without replacing the saved value. Confirm to apply without reloading the page; clear to restore the default. Check persistence after reopening Settings and reloading.

The production client compares entry assets every minute while visible, when a tab returns, on reconnection and on lazy-load errors. Only a verified change prompts a reload; development entries are ignored. Further deployments do not stack prompts: the same prompt stays open until the page reloads. The browser can fetch changed entry scripts and styles while the prompt is open. Reload never waits for prefetching. The prompt has a single line of text and only one footer button. Both Confirm and the close icon reload the page and discard unsaved changes. Esc and backdrop clicks do nothing.

**Language transition** in theme settings is on by default. It is saved locally, copied and reset separately from the language selector. Turning it off skips text measurement and animation on both the sign-in page and the header.

Display tags in table cells use the same 30 px height at every density. Tags outside tables and chips inside selection controls keep their own sizes.

Menu and organization trees retain expanded nodes by ID across sorting. Small trees animate row height; larger trees slide the visible siblings and fold the changed children without resizing individual cells. Scrolling interrupts the transition.

Large menu and organization tables mount just the visible rows and a small buffer. Scrolling and density changes use measured row heights. The fixed action column and sibling sort stay available. Check that navigating to an organization list shows no empty state while data is pending.

Large role trees render visible groups of permissions and organizations. An unchecked or partially checked ancestor is not submitted. Switching languages keeps the draft and existing bindings intact.

Menu edits send only changed fields. Editing a button label leaves its stored name and parent untouched, including for buttons grouped under a menu for display only.

Renaming a menu refreshes labels by ID from authorized navigation without registering new routes. Searching menu names works locally and reveals matching descendants.

The reveal follows centered numbers as columns resize and includes partially visible cells, pagination and sign-in placeholders. Mixed labels sweep across both sides of inline icons. Avatar initials animate independently of the avatar background.

On phones, large menu and organization trees scroll inside the table so the rendered row count stays bounded when all branches are open.

The language picker keeps its labels and check mark still while closing. Reopening it shows the applied language.

Switch languages on the sign-in page or from the header. A white highlight reveals visible text, including unchanged data, numbers and dates (except product names and icons) from left to right over 1.04 seconds, regardless of the theme color. Buttons and work tabs lay out the new label once, without leftover text or transient wrapping when switching between long and short labels. Scrolling or interacting ends the animation immediately. Reduced motion skips it. Sign-in forms stay mounted during the switch so entered values are preserved and stale validation messages are cleared.

Before opening Settings for the first time, enter table fullscreen, exit with Esc, then lock and unlock the tab. The settings tip should stay behind both overlays, return with the header and disappear when you open Settings.

Open Account Details, Log Details and Settings repeatedly, then try the icon picker on a phone. The backdrop should dim as the drawer slides in, without flashing or fading the drawer contents. Check that both Esc and a click on the backdrop close the drawer.

In dark mode the settings drawer should stand out against the dimmed page.

Save a form with a fast response, then repeat with a slow response and a rejected request. Check that editable fields do not flash disabled colors, duplicate submissions are blocked, and a failed save leaves the draft available for retry.

Tables request fresh data on search, page changes and refresh. Only the latest response updates the table. If the selected page disappears, the table requests the last available page. Cached menu pages can still retain filters, pagination, column visibility and order. Mail template drafts are stored separately.

Use the sortable column headers to sort times and quantities on the current page. Menu and organization trees sort siblings under each parent. Clearing the sort restores the original order without changing saved values.

Refreshing or returning to a cached account list fetches fresh results and retains the filters and page size. If a status change removes the current page, the list reloads the last available page.

Use a browser supporting Web Locks in a secure context (HTTPS, or loopback HTTP for development). Authentication mutations share a dedicated cross-tab lock; Access updates use ephemeral BroadcastChannel messages, never credential-bearing storage events.

## Configuration

- `VITE_BASE_URL`: deployment path, default `/`.
- `VITE_API_URL`: API origin, empty for same-origin production requests.
- `src/config/product.ts`: product name, description, logo and links.

## Checks and build

```sh
pnpm lint
pnpm typecheck
pnpm build
```

Build output is written to `dist/`. Use `pnpm serve` to preview it locally.

### Menu icons

Click the icon field to open the picker or use the clear button on the right to remove the selection. Search Remix Icon by English or Chinese keywords, a full name such as `ri:pie-chart-line`, category or style. Press Down in search to enter the grid, use arrow keys to move, Enter to select and Escape to cancel. Narrow screens use a bottom sheet. A legacy value outside the available selection stays unchanged until replaced or cleared.

Navigation and the picker use local icons. The build extracts common UI icons from the pinned `@iconify-json/ri` package and splits the rest into lazy chunks. The search index loads only when the picker opens. Keep the Remix Icon version, `vendor/remix-icon/tags.json`, categories, tests and [license notice](./public/licenses/remix-icon.txt) in sync when upgrading. The current set is Remix Icon 4.8.0 (Apache-2.0).

Run `pnpm exec tsx --test src/components/core/forms/freesia-icon-picker/__tests__/*.test.mjs`. On the test site, block external icon services, save an uncommon menu icon and reload. Check navigation before opening the picker.

### Navigation refresh regression

Switch between Storage settings, Mailbox settings, Mailbox groups, Mail templates and Send records, then open Files, Accounts and Organization structure. Check that only one page occupies the layout during the transition. The menu animation should follow the global setting even when the template editor uses its own slide. With a slow query, leave the page and return before it finishes. An earlier reply must not clear the new list. The empty state should stay hidden during page transitions and while loading. A completed query with no rows should still show it.

Check that a backdrop click or Escape does not close a form or trigger a discard prompt. Explicit cancel and close keep existing checks. Details, previews and theme settings still dismiss on backdrop click. Check independent saves in Log Settings, blocked submissions without storage and the previous complete month in the account time zone as the archive default regardless of list filters. Check the cleanup time, archive range and details after switching time zones or choosing automatic detection.

Create a role with basic details only, then configure its permissions from More. Check that query actions appear first and each log page has separate query and archive permissions. Sort the organization tree by creation and update time without moving nodes between parents. Check the 8px gap between actions in dialogs, drawers, both sides of list toolbars, the top bar and the mail editor. Check wrapped rows on small screens. Account details show two-factor status as text. Account security uses switches without duplicate status labels.

Grant only the account query action. Reloading a previously denied page should open the first available page. A shared directory must not reopen another page after its query permission is revoked.

Check lists with read-only access: no batch checkboxes or empty More buttons should appear. Revoking a write permission must also disable the corresponding open form or close it.

Role status and metadata are separate permissions. With only query and status, **Edit Role** allows just the switch. A security-only account editor has no general Save button. After changing your own role bindings or editing a role, verify that the available actions and navigation reflect the current grants.

In **Permission settings**, select the only child of an organization or select every sibling individually. Unselected ancestors stay indeterminate and must not be saved. Checking a parent selects its current subtree. For menus, selecting a query saves its navigation path without selecting sibling actions. Reopen the drawer to verify both trees.

Role actions offer only permission settings, editing and deletion. Only account readers can see affected accounts in a deletion preview. In the menu permission tree, hover over an individual action and check that the highlight extends 8px on both sides without moving the checkbox or label. Mail template forms do not open the editor. Under **More**, **View Template** requires the Mail editor permission and opens the body editor directly. Built-ins are read-only. **Preview Template** remains available with query permission alone.

`FreesiaTable` shows the full text of truncated cells on hover. For composite cells, set `showOverflowTooltip: false` on the column and use `<FreesiaOverflowTooltip :text="value" />` for each field. In Accounts, check that a long username and email each show only their own text. Short values, avatars and placeholders should not open a tooltip. Form help icons use the same bubble, but hovering the question mark always shows the explanation, even for a short label. In the email account form, hover the group help icon and check that the explanation has no arrow and disappears when the pointer leaves.

For a sliding hover background, wrap the list in `FreesiaSpringHighlight` with `v-slot="{ bindItem }"` and add `v-bind="bindItem(item.id)"` to each item. Use the same stable ID as the Vue key. Set `duration` (320 ms), `easing` (CSS timing function), `colorDuration` (100 ms) and `releaseThreshold` (remaining coverage, 0–1, default 0.5) per instance. Use `color`, `background` and `radius` for styling. Set `disabled` while dragging.

For existing menus and lists, use `v-spring` for hover and `v-spring.sortable` to pause highlighting during column reordering. In sidebar menus, the same highlight slides back to the active route on pointer leave (`v-spring.restore` for the dual sidebar). The permission and organization trees highlight each node. In collapsed mode, the highlight stays on the parent while its popup is open. Tables highlight whole body rows, including fixed cells, but not headers. Language, time zone and table density use check marks without bold text. Standard and tree selects, including the role data scope selector, use the same sliding background without per-form bindings. Use `v-spring.active` for segmented controls, `v-spring.border` for outlined choices and `v-spring.underline` for tabs. Hovering over a tab must not move the underline or add a background. Check both side panels in the mail editor, notifications and horizontal and mixed navigation. The work tab bar keeps its existing behavior.

Move the pointer quickly between components and between layers in the mail editor, then between icons in the menu icon picker. Only the background should slide. The new item takes the theme color immediately, and the previous item starts fading when half or less of it remains covered. With reduced motion enabled, the highlight should switch without sliding.

Filter a list and scroll down, then switch between light and dark mode in the header. In a visible browser window, check that the list stays populated throughout the diagonal wipe from top right to bottom left into dark mode and back from bottom left to top right into light mode (instant with reduced motion) and the previous theme never flashes back at the end. Try reversing the sweep before it finishes. Check that button transitions resume after the last wipe, the filters and scroll position stay in place and no new list request is sent.

On the first visit to each log page, headers should appear at their final widths with the first rows. Check the stage tag colors in Login logs.

Crop landscape and portrait images in both Accounts and Profile. Pan and resize the window, then check that the crop stays filled and the saved image matches the preview. Move slowly from the header avatar into the menu and check that it stays open. After disabling your own TOTP, only the current device should still be able to refresh its session.

Scroll down on the dashboard. Throttle the network, open Login, Operation and Access logs for the first time, then switch quickly. The menu highlight, work tab and browser title should follow the confirmed route. Cancelled navigations must not leave tabs behind. The previous page should exit at its current scroll position and the new page should start at the top.

To run the component regressions from `freesia-web`, point `MAIL_TEMPLATE_JSDOM` at an absolute path to a separately installed `jsdom` package directory (tested with 26.1.0). The tests use a simulated DOM. Check the actual scrollbar and animation in a browser separately.

```sh
pnpm exec tsx --test src/components/core/layouts/freesia-page-content/__tests__/navigation.test.mjs \
  src/components/core/forms/freesia-button-more/__tests__/actions.test.mjs \
  src/components/core/layouts/freesia-screen-lock/__tests__/lock.test.mjs \
  src/views/config/mail-template/__tests__/editor.test.mjs \
  src/views/auth/__tests__/login.test.mjs \
  src/views/system/account/security-email.test.mjs
```

Check a production build in one browser session, using dedicated menus and retaining the test data:

1. Open a cached iframe menu, return through the app's Menu Management tab, change its link from A to B and reopen it. Verify the iframe loads B.
2. Return through the same tab, clear the link while retaining an internal component, save and reopen the menu. Without a browser reload, verify the internal page starts at the top with no empty iframe; repeat the iframe-to-internal switch.
3. Open another menu, return to management and disable it. Verify both its navigation entry and tab disappear while unrelated usable tabs remain. Repeat with a fixed tab and re-enable the test menus afterwards.
4. Change an opened menu's path without changing its route name. Verify the stale path's tab is removed and the new navigation entry opens correctly. Restore the test path afterwards.
5. Hide an enabled menu without removing its use permission. Its navigation entry disappears, but its existing tab and direct route remain usable.

Use app navigation throughout steps 1–5: a full reload destroys the old cache and can conceal refresh defects. A final reload may separately verify saved settings, not replace these checks.

### Table row actions

Use **More actions** (⋮) in the row’s operation column, even for rows with only one action, such as **Sending Details** on a mail record. Check that the menu is hidden when no actions are permitted. Storage and mail actions should appear in one menu, with Delete last in red when available. In **Mail management → Mailbox groups**, filter by group name, creation time and last edit time together. Check both timestamps and the total count, **Edit Group** and **Delete Group** under **More actions**, and creation, activation, deactivation and batch deletion. Mailbox settings should still offer group filtering and selection but no group management dialog. In Menu Management, only menus and directories offer **Add Child**. Verify that type tags, edit and delete actions, dialogs and error messages distinguish menus, directories and buttons regardless of depth. A page with only button children remains a menu. Status switches and bulk actions stay outside this menu.

Open **Sending Details** and check **Basic information**, **Recipients** and **Send attempts**. Copy the email and sender account IDs, check that addresses are masked, and expand a single attempt’s recipients. Only the last attempt and failed attempts start expanded. **Accepted by SMTP** does not confirm delivery to an inbox.

### Upload and avatar regression

In the personal center and account edit drawer, the circular avatar opens the crop dialog without a separate text button. Hover or focus it with the keyboard to reveal the shaded overlay and white pencil. Check both initials and saved images: clicking, tapping or pressing Enter or Space opens only the crop dialog, not an image preview. Hide the edit action when writable default storage or edit permission is unavailable.

With S3 direct upload enabled, retry an unconfirmed registration. The same file should require just one PUT. Selecting another file should replace the selection and start a new upload when submitted. An ordinary upload without a file ID or an avatar save without a valid path must leave the dialog open. The avatar editor should keep the crop for a manual retry.

```sh
pnpm exec tsx --test src/views/system/file-manage/__tests__/upload.test.mjs \
  src/views/system/account-center/components/__tests__/avatar.test.mjs
```

### Password sign-in and email verification regression

While signed in, visit `/auth/login` directly. The card should show the same avatar or initial as the header. Only the security email belongs below the username, not the contact email. Without a security email, the username should appear once, vertically centered at its usual size.

With TOTP enabled, check that the recovery code count and regeneration action appear directly below TOTP. The count tag is green for 9–12, yellow for 5–8 and red for 0–4. Disabling TOTP hides that row. Switching MFA methods should clear the field and prior errors without validating an empty form. After timeout, leaving the form idle or returning to the tab must not navigate or display a message. The next form action returns to sign-in with the original destination. Only then should a single toast explain the timeout and disappear automatically, without blocking or moving the sign-in form.

With an isolated account, sign in with the same password using the username and the verified security email. Both must open the same account and request the same second factor when MFA is enabled. Contact email must not work. The account detail and edit drawers should not list sign-in methods. The personal center should offer password changes, security email actions and MFA controls, not sign-in method switches.

Keep a profile draft open in the account editor. With permission to manage the security email, save a new address using the inline **Save** button. The profile draft should remain intact and the footer must not submit email edits. Check the unbound placeholder before editing and the input prompt after erasing a draft. Both saving an empty address and **Clear** must ask for confirmation. Cancel to keep the draft. Profile editing alone must not enable these controls. In two editors, change the same address. The second save should show the latest security settings without resubmitting or resetting the profile draft. An activation dialog must keep the displayed address even if a background refresh finishes while it is open.

Check that **Pending activation**, **Activate email** and **Change Email** appear together in the personal center. The address should work with a password but not for direct code sign-in or enabling email MFA. The activation dialog sends a code only to the displayed address. After confirmation, only **Change Email** remains. Sign out and use **Sign in with email code** without an additional MFA prompt. Check both languages, themes and a narrow viewport.

### Account editing and authorization regression

Use dedicated ordinary accounts in an isolated environment. Sign in as an editor with a self-only data scope and as a target in another organization in separate browser sessions. Keep a query-only account for comparison.

1. Open **System → Accounts → Edit Account**. Change nickname, real name, gender, contact email and phone, address, job title, company, signature, introduction and tags (press Enter to create one). Edit the username and note on the other tabs. Try a duplicate username and verify the draft survives the error. Save a unique name and check the profile in the reopened details and the target's personal center. Clear optional fields and verify that untouched values remain.
2. With writable default storage, crop and save an avatar while the form has unsaved input. Also check upload and readback through the same-origin proxy using a valid PNG between 1 and 2 MiB for both self-service and administrator replacement. The avatar should update immediately without replacing the draft. Without available default storage the entry is hidden. Contact email must not change security email, login eligibility or MFA. Query alone offers no edit action; adding only recovery rights opens the security tab without enabling profile changes.
3. Grant role assignment, transfer and status permissions separately. Verify that only role additions and removals are sent and unrelated bindings survive. The owner may change their ordinary role assignments but cannot remove `R_SUPER`. If role or organization options fail to load, retry just that selection and verify the profile draft survives. Grant a page and button to a role and try them in the target's existing session. Revoke access and retry the query, restored work tab and direct route. None should bypass authorization. Trigger activity with a real interaction and refresh the filtered account list to check totals and pagination.
4. Copy the session ID from login details into the operation log filter to find the edit. Use a trace ID to find the same request in access logs. Check the independent query and archive permissions for each log, including when the role uses a self-only data scope. Recheck the drawer, table controls and work tabs on a narrow viewport and in dark mode.

### Role deletion regression

Use Computer Use in a real browser against an isolated test environment. Open single/batch deletion from the existing role table; verify role names/codes, read-only visible accounts with nicknames, the requested single paragraph and only the role-name/code/assigned-account columns. Cancel and verify roles/bindings remain unchanged. Confirm and verify the refreshed list and cleared batch selection. Change a binding or revoke authority between preview and confirmation; verify the refusal message, disabled confirmation and explicit new-preview action, with no false success. Check Chinese/English and a narrow viewport. A preview failure must never fall back to plain deletion confirmation. Actual destructive browser actions require action-time confirmation.

### Account lifecycle regression

Use the actual test Compose environment and native-browser Computer Use with dedicated test accounts. Change single-account status through **Edit account → Account settings → Account Status → Save**, saving the chosen status directly without a status-confirmation dialog; there is no separate row enable/disable icon. Enabled/abnormal use enable permission and disabled uses disable permission; editing, display and search offer these three states without cancellation, and the initial owner's status is read-only. Profile, organization, role and status saves remain separate requests; if a later request fails, the drawer reports that earlier changes may already be saved rather than claiming atomic success.

Check original buttons without spinners and stable form feedback, a toast for enabled single-delete attempts, confirmation before disabled single deletion, hidden delete buttons and disabled selection for super administrator accounts, batch-disable and batch-delete account tables, structured enabled-account refusal lists, disabled-only deletion preview, cancellation, mixed-batch refusal, stale-preview retry, current-list refresh and cleared selection in Chinese/English and a narrow viewport. Keep another device signed in: disabling must reject its next request/refresh, and enabling must not restore old credentials. Preserve existing fixtures; create isolated QA accounts for destructive checks. On 503 or uncertain results, retain the page and show the error rather than reporting completion; already revoked sessions may require a fresh login. Status changes do not replace separately authorized security recovery actions.

Account and role confirmations reuse the original MessageBox appearance and transitions. Single-account deletion has no table; account batch disable/delete and role single/batch deletion show content-sized tables without the warning icon. Confirmation width is capped at 1280px and table height at 600px, shrinking with the available viewport. Long headers and values wrap, short tables reserve no fixed height, and longer tables scroll internally. Check that wide content does not create an unnecessary page-edge scrollbar and that table scrolling still reaches the final row.

## Administrator password-reset regression

Use the actual test Compose environment with Chrome Computer Use and dedicated fixtures. In the existing account editor security tab, enter a nonblank new password and use the original Reset Password button, without an extra confirmation. Check unchanged draft/layout and no button spinner; failure retains input and success clears only the password field. A real second device must lose Access/Refresh while an unrelated account remains signed in.

Only the verbatim new password should support normal login; there is no temporary or forced-change page. Check repeated resets, missing operation permission, protected targets, login/refresh races and failed-reset recovery separately over HTTP. With MFA enabled, signing in with the new password still requires a current factor. Password reset must not clear TOTP or recovery codes. Record automated checks, HTTP, Computer Use and gaps separately. Preserve all earlier fixtures.

## License

[MIT](./LICENSE). Build output includes the license as `LICENSE.txt`.
