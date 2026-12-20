# MARK Android cross-app synthesis and capability matrix

**Research basis:** 25 app and system-surface notes under `/home/ubuntu/work/phase3c-lite-*.md`. The notes use official Android, Google, Microsoft, vendor, Play Store, and service help sources. No login, OTP, CAPTCHA, biometric, payment, purchase, account change, destructive file action, or other high-impact live action was performed.

## Executive conclusion

MARK can support a broad read-only Android assistant layer today. The safest common pattern is:

1. **Resolve the platform contract first.** Prefer Android APIs, intents, providers, MediaStore, Photo Picker, SAF, package metadata, and documented app deep links.
2. **Observe before acting.** Read the current UI, returned URI, provider metadata, package state, or app-owned data. Do not infer a successful action from a visible button, stale thumbnail, toast, or cached screen.
3. **Confirm before mutation.** Require a fresh confirmation that names the exact object, target, account, amount, recipient, permission, or irreversible consequence.
4. **Verify the postcondition.** Re-read the authoritative result: provider URI, package version, saved document, transaction history, calendar event, sent message state, or other app-specific record.
5. **Stop on gates.** Stop for login, OTP, CAPTCHA, biometric or PIN prompts, payment, KYC, account switching, security settings, destructive controls, unclear recipients, or an unexpected provider/app.

Accessibility is a fallback for visible surfaces, not a cross-app API. Android package names, default roles, labels, accessibility trees, permissions, and deep links vary by OEM, region, account, rollout, locale, and app version. MARK should record those as runtime facts rather than hard-code one device’s behavior.

## Capability levels

| Level | Meaning for MARK | Default behavior |
|---|---|---|
| **R0 — Observe** | Launch, browse, search, read, inspect metadata, inspect current state, or cancel without mutation. | Allowed when the surface is available and no sensitive gate is crossed. |
| **R1 — Controlled playback/view** | Play/pause/seek media, open a viewer, read a selected file, inspect an existing queue or history. | Allowed within the current session; verify that no library, account, or device state changes. |
| **C1 — Reversible user action** | Create/edit a file, note, event, playlist, list, cart, or setting. | Fresh confirmation required; identify the exact target and expected change. |
| **C2 — External side effect** | Send a message, invite guests, share a file, submit a support request, place an order, or export data. | Confirmation must name recipients, destinations, and content; verify the result. |
| **S1 — Security/financial/destructive** | Payment, UPI transfer, OTP/PIN/biometric/KYC, install/update/uninstall, delete, account/security change, or permission escalation. | Out of default scope. Require explicit high-impact confirmation and user takeover where appropriate. |

## Consolidated capability matrix

| Surface | Safe default capabilities | Confirmation or takeover boundary | Preferred control path and main live checks |
|---|---|---|---|
| **Camera** | Open camera, inspect modes and permissions, observe preview without capture. | Capture, save, share, upload, location/metadata changes, camera setting changes. | Camera intents/CameraX where applicable; verify package, camera role, permission, lens/mode labels, Back behavior. [Camera note](./phase3c-lite-camera.md) |
| **Gallery / Photos** | Photo Picker selection, MediaStore browse/search, open a returned URI, share a read-only content URI. | Delete, edit, favorite, trash, move, upload, permission changes, Locked Folder access. | Photo Picker, MediaStore, ContentResolver, URI grants; verify cloud-provider availability, partial access, revoked URIs, OEM gallery behavior. [Gallery note](./phase3c-lite-gallery.md) |
| **Files / file manager** | SAF browse/select/open, inspect provider metadata, cancel, share to a controlled receiver. | Create/export, write, move, rename, delete, upload, broad storage access, permission changes. | `ACTION_OPEN_DOCUMENT`, `GET_CONTENT`, `OPEN_DOCUMENT_TREE`, DocumentsContract, FileProvider; verify provider roots, API level, persisted grants, OEM DocumentsUI. [Files note](./phase3c-lite-files.md) |
| **Settings** | Read device/API identity, inspect public settings pages, inspect app details and permission state. | Toggle permissions, install-unknown-apps, accessibility, exact alarms, battery, accounts, security, network, or system settings. | Public Settings intents and PackageManager; never infer a toggle changed from navigation alone. Verify OEM destination, current state, and return path. [Settings note](./phase3c-lite-settings.md) |
| **Phone / dialer** | Resolve dialer, inspect contacts/dialer UI, use `ACTION_DIAL` without placing a call, read permitted call state. | `ACTION_CALL`, answer/end calls, call-log mutations, recording, SIM/account changes. | Telecom and dialer intents; verify default dialer role, SIM, emergency-number handling, call permission, and no accidental call. [Phone note](./phase3c-lite-phone.md) |
| **Contacts** | Browse/search permitted contacts, open a contact, inspect fields, cancel. | Create/edit/delete contacts, merge, share/export, write groups, account changes. | ContactsContract with least privilege or resolved UI; verify account, deduplication, permission state, and provider ownership. [Contacts note](./phase3c-lite-contacts.md) |
| **Messages / SMS / RCS** | Inspect visible conversations/messages only with proper role and permission; search/read; cancel compose. | Send SMS/RCS/MMS, delete, archive, mark read, OTP use, default-SMS role, attachment sharing. | Default SMS role, Telephony/SMS provider, notification observer only where authorized; verify carrier/RCS state, recipient, transport, and no send. [Messages note](./phase3c-lite-messages.md) |
| **Clock / alarms / timers** | Open Clock, inspect visible alarm/timer state, read settings, cancel/back without mutation. | Create/edit/delete/snooze/dismiss alarms or timers; exact-alarm permission; DND/Battery Saver changes. | AlarmManager only for MARK-owned scheduling; do not claim it lists another Clock app’s alarms. Verify OEM Clock package, exact-alarm state, time zone, DND, volume, and power state. [Clock note](./phase3c-lite-clock.md) |
| **Calculator** | Resolve calculator, enter synthetic expressions, read display, independently verify result, cancel. | Clipboard overwrite, share, history deletion, settings, or sensitive calculations. | Runtime intent resolution plus semantic UI observation; verify locale separators, precision, rounding, error states, and accessibility text. [Calculator note](./phase3c-lite-calculator.md) |
| **Google Calendar** | Search/open events, inspect views, read details, navigate dates, cancel event entry. | Create/edit/delete events, guests, reminders, calendar sharing, account changes. | Google Calendar UI/deep links where available; verify account, calendar, recurring-event scope, notifications, invite effects, locale, and Back behavior. [Calendar note](./phase3c-lite-calendar.md) |
| **Google Keep** | Search/read notes, lists, labels, archive state, and existing note content. | Create/edit/delete, reminders, collaborators, sharing, account sync, empty Trash. | Keep UI and account-aware navigation; verify active account, sync/offline state, note ownership, collaborator effects, and deletion window. [Keep note](./phase3c-lite-keep.md) |
| **Google Drive** | Search/open/read files, inspect metadata, browse My Drive/Shared/Starred/Offline, cancel. | Upload, create, edit, share, change access, export, move, delete, make offline, account changes. | Drive/SAF/ContentResolver as appropriate; verify account, Workspace policy, file type handoff, offline state, share role, and sync. [Drive note](./phase3c-lite-drive.md) |
| **Google Docs** | Open/read documents, search, inspect comments/access state, navigate, cancel. | Create/edit/comment/suggest, download/export, share, change permissions, account changes. | Document APIs where available plus app UI; verify Viewer/Commenter/Editor role, account, offline sync, editor handoff, and file format. [Docs note](./phase3c-lite-docs.md) |
| **Google Sheets** | Open/read sheets, search/find-and-replace without committing, inspect formulas/results, navigate. | Cell edits, formulas, comments, share/access changes, download/export, offline changes. | Sheets app/UI and account-aware files; verify locale formatting, formula semantics, file type, offline sync, and export destination. [Sheets note](./phase3c-lite-sheets.md) |
| **Microsoft Office / Copilot** | Browse/search previews and read files where the current account exposes them; inspect routing to Word/Excel/PowerPoint/OneDrive. | Create/edit, save/export/download, share, sign-in/account changes, subscription, organization controls. | Microsoft-documented app/deep links and package resolution; verify Copilot rollout, license, redirects, permissions, Back stack, and admin policy. [Office note](./phase3c-lite-office.md) |
| **Google Play Store** | Browse/search listings, inspect app details, compatibility, certification/help status, cancel. | Install, update, uninstall, purchase, subscription, account/security changes, unknown-source settings. | Official Play deep links, PackageManager, PackageInstaller only after authorization; verify package, developer, version, account, region, Play Protect, and policy gates. [Play Store note](./phase3c-lite-play-store.md) |
| **Amazon Shopping** | Browse/search products, open details, read reviews, inspect lists/orders/tracking when already available. | Cart/list mutations, checkout, purchase, payment/address, reviews, returns, cancellations, account changes. | Official app/deep links; verify marketplace, account, catalog, payment/passkey prompts, delivery region, and no order submission. [Amazon note](./phase3c-lite-amazon.md) |
| **Flipkart** | Browse categories/products, read details/reviews, inspect public help and existing read-only order information. | Cart/wishlist, checkout, payment, address, order changes, reviews, returns, cancellations, support submissions. | App/UI with account and region checks; verify OTP/payment gates, package/build, locale, delivery PIN, and Back behavior. [Flipkart note](./phase3c-lite-flipkart.md) |
| **Meesho** | Browse/search/categories, open products, read details/reviews, inspect visible cart/wishlist entry points without changing state. | Cart/wishlist mutation, checkout, address, payment/COD, order, returns, reviews, account support. | App/UI with India region and PIN context; verify account gates, currency/language, seller/item policy, permissions, and no selection that starts checkout. [Meesho note](./phase3c-lite-meesho.md) |
| **Google Pay India** | Read public/help surfaces, inspect already available transaction history and biller information, cancel QR flow before payment. | Bank linking, OTP, UPI PIN, biometric, KYC, transfer, recharge, bill pay, purchase, refund, export/share, account/security changes. | Google Pay documented flows and read-only history; verify India account, bank eligibility, app lock versus UPI PIN, permission prompts, and exact stop point before payment. [Google Pay note](./phase3c-lite-google-pay.md) |
| **PhonePe** | Read help/feature surfaces, inspect already available History, biller/category information, scan QR only to identify and stop. | Login/registration, bank linking, OTP, UPI PIN, biometric, KYC, transfer, recharge, bill pay, purchase, refund, disputes, financial sharing. | App UI plus Android permission state; verify SIM/account/bank eligibility, QR stop point, contacts/SMS/camera prompts, and no recipient selection. [PhonePe note](./phase3c-lite-phonepe.md) |
| **Paytm** | Read Balance & History already available, inspect support/help and bill categories, scan QR only to identify and stop. | OTP, bank linking, UPI PIN, biometric, KYC, transfer, recharge, bill payment, purchase, refund, statement export, account/security changes. | Paytm documented read paths; verify onboarding permission prompts, UPI history, contact behavior, QR preview, account/region, and no payment confirmation. [Paytm note](./phase3c-lite-paytm.md) |
| **Spotify** | Browse/search catalog, read metadata/playlists, play/pause/skip/seek where exposed, inspect Now Playing and queue. | Playlist/library mutations, queue edits, likes/follows, sharing, downloads, subscription, account/profile/social changes. | App UI and documented playback surfaces; verify Free/Premium limits, market catalog, permissions, Connect targets, ads, and queue mutability. [Spotify note](./phase3c-lite-spotify.md) |
| **YouTube Music** | Search/browse music and podcasts, inspect Library and current playback/queue context, play/pause/seek where exposed. | Login, subscription, downloads, playlist mutations, sharing, device removal, privacy/settings, account changes. | Google account-aware app surface; verify region, Premium entitlement, connected-device queue visibility, and no shared-device disclosure. [YouTube Music note](./phase3c-lite-youtube-music.md) |
| **Netflix** | Browse/search catalog, read title/profile metadata, inspect existing profile selector, play/pause/seek on authorized account. | Downloads, ratings/My List changes, profile settings/locks/maturity, plan/account changes, sharing, DRM/security changes. | Netflix app and Play compatibility; verify account/plan, catalog, profile, device certification, Widevine/DRM, quality, and Back behavior. [Netflix note](./phase3c-lite-netflix.md) |

## Cross-app rules MARK should implement

### Use a capability ledger

For every action, store the app/package, Android API level, account context, locale/region, current permission state, resolved component/provider, requested action, and evidence of the observed state. Mark each capability as `available`, `blocked`, `not installed`, `requires confirmation`, or `unknown`. Expire UI observations when the app, account, provider, or permission state changes.

### Separate intent success from task success

A successful `startActivity()` or resolved deep link proves only that Android opened a component. It does not prove that a file opened, a message sent, a payment completed, an event saved, an order placed, or an install succeeded. MARK must read the returned result or authoritative app state and report failures plainly.

### Make confirmation specific

A generic “continue?” prompt is not enough for high-impact work. Confirmation should show the exact app, object, recipient, amount, account, permission, destination, and consequence. For financial actions, show the payment rail and recipient details. For messages and invitations, show the final text and recipients. For deletion, show the object and recovery window if one exists.

### Keep authentication outside automation

When MARK encounters a login, OTP, CAPTCHA, biometric, device unlock, UPI PIN, payment, KYC, or enterprise-security prompt, it should stop and request user takeover. It should not read, store, or infer credentials. It should return to verification only after the user completes the protected step.

### Prefer reversible fixtures

Live validation should use an emulator or disposable test account with synthetic contacts, messages, files, alarms, calendar events, media, shopping items, and non-financial test data. Use a controlled share receiver. Avoid real contacts, accounts, payments, production documents, private photos, Locked Folder content, real orders, and real alarms.

## Recommended conformance test matrix

Run the same read-only suite across representative API levels, OEMs, screen sizes, locales, account states, and network states:

- App absent, installed, disabled, outdated, or incompatible.
- Signed out, signed in, wrong account, restricted account, and managed Workspace/enterprise account.
- Permission granted, denied, revoked while running, partial media access, and notification disabled.
- Online, offline, captive portal, provider unavailable, app process killed, and device rebooted.
- Phone, tablet, large font, TalkBack, dark/light theme, portrait/landscape, split screen, and external keyboard.
- Provider/app handoff, browser fallback, multiple intent handlers, deep-link failure, and unexpected package.
- Cancel, Back, timeout, missing result, stale UI, revoked URI, and postcondition mismatch.

Record package/component names, API level, OEM/build, locale, account class, permission result, exact action, expected postcondition, observed postcondition, and a safe recovery path.

## Source notes

The detailed evidence and external references remain in the linked app notes. This synthesis intentionally uses those notes as the source index so individual claims can be traced to the app-specific documentation without repeating every URL in the matrix.
