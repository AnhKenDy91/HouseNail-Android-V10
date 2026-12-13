# Android Manager 150 R93 — parity QA, not release

Reference iOS: AnhKenDy1991/HouseNailManager-V3 `integration/ios-report-smart` at `ec2d0bbe21b489f648b8a97aa898239fc0e54ecc` (21.10.150 R93).
Android base: AnhKenDy91/HouseNail-Android-V10 `integration/android-r38` at `6b98a188d225a162df0c6fb1964e7c3bdf37460f` (21.10.128).
The IPA is not converted into an APK. Android remains native Kotlin/Compose, using the existing Android application ID and its authorized shared backend contract. The iOS source is the reference.

## Current implementation (requires compile and device verification)
- Owner/staff dashboard: date/sync, daily metrics, remaining appointments, three shortcuts; role-specific five-tab navigation and staff settings route.
- Owner overview: R93 date periods, comparison, visit/source/customer drilldowns, app usage. Read-only report bundle reader validates range, IDs, accounting and assignment aggregates. No guessed source or customer count.
- Staff work report: authorized booking reads only; no owner-only report API.
- Weekly availability: validated service and group config, server slots, expiry, fresh editor recheck of time and duration.
- Calendar classification and attendance semantics from iOS.
- Existing Android booking, member, paper-card, OTP, notifications and settings implementation is retained, except the explicitly ported dashboard, navigation and report flows. This is not a claim that the older implementation is already equivalent.
- QR image selection and local decoding, with input size limits, rejection of multiple distinct codes and session/route checks; camera and photo paths require real-device tests.
- Policy unit tests and debug lint/build workflow.

## Native authentication and encrypted read cache update
- Native Android sign-in replaces the legacy WebView login. Session token is stored using Android Keystore AES-GCM in the no-backup directory; no password is persisted.
- Authenticated conditional read cache implements the R93 readCache known-version protocol, exact action allowlist, encrypted records, size and expiry checks, and no use of unconfirmed disk candidates.
- Native storage/sync settings for owner and staff; cache clearing does not modify server data. Main activity action feedback is centered and dismissible.
- QA must verify the Android login header and session cookie against the real backend, account switching, permission revocation, expired tokens and renewal races.

## Embedded native QR and report synchronization update
- Native QR tab uses an embedded camera, with lifecycle pause, single accepted scan, phone fallback, photo picker and flash controls; linking remains native. Camera, flash and permission behavior require actual Android hardware testing.
- R93 report bundle reads reuse an exact server-confirmed snapshot version in RAM, limited to three reports and the current verified account/credential epoch.
- Weekly availability now checks the selected day first, tracks the age and failure of each day independently, and disables booking from expired or offline results. The editor still revalidates the selection.

## Native Smart Marketing update
- Owner-only campaign list and composer use the iOS R93 status v2, localized-copy, audience, draft, preview, publication and cancellation contracts. Public-only and push publication are explicit and use the exact preview token and count. Never automatically publish or retry an uncertain write.
- Requires live staging verification of consent, expiration, draft recovery, publication receipts, localization, and UI parity. No real campaign has been sent during implementation.

## SmartSync v1 row-delta update
- Calendar, member pages and booking editor catalog opt in to R93 smartSync known tags. Strict merge rules validate order, unique identifiers and page metadata; malformed delta falls back once to full authenticated read. Old backend full responses remain supported.
- Exact tags are bounded in RAM and reset on sign-out/cache clear. Durable row-tag persistence and offline display grants remain separate verification gates.

## Owner assignment and actual-attendance update
- Native owner-only assignment editor reads the real roster and booking revision, enforces group limit and active staff, checks the exact receipt and rereads the assigned staff. Never retries an uncertain write.
- Full report includes accounting and assignment metrics and permits actual-attendance confirmation with booking version, completedAt, expectedRevision, and requestId. A result always requires a report refresh before another write. No change to loyalty points is inferred.
- Corrected the availability connectivity-state lint failure without suppressing lint.

## Durable transport and display storage
- Exact SmartSync row tags and fully validated owner-report bundles are persisted as encrypted, bounded, account-scoped candidates when their contents pass secret-field checks. Online reads still require current server confirmation. Separate sanitized display snapshots contain only calendar names/times/services/status, the first unfiltered member page, and the most recent owner report totals.
- A device-local credential-bound 24-hour offline grant is recorded only following verified owner/staff session checks on a secure device. Offline UI is a separate read-only workspace opened after a connectivity failure and device authentication; locks on backgrounding and checks grant validity every second. Never use its data for mutations. Calendar, first member page, and latest owner report totals are supported; not yet the complete iOS offline history/detail workspace.

- Fixed the Kotlin generic SmartSync merge type mismatch reported by CI run 49073033056; rerun lint, tests and build to confirm.

## Manual loyalty visit transaction update
- Native manual visit uses the exact iOS R93 booking-version and request-ID argument order, plus the paper identifier when applicable. The install-local encrypted journal records only account hash and request ID, survives logout/cache clearing, and blocks further manual awards until a verified receipt or rejection tombstone closes the pending request.
- Fresh card identity/issuance/total checks precede manual awards; strict result and reread validation follow them. Unassigned paper QR activation is shown only after a matching unused-stock inspection. Receipt/abandon behavior and crash/restart recovery still require backend staging tests.

## Native Android device inbox fallback
- A native bell badge, date-grouped list, unread/new/move/cancel filters, exact seen-ID read marking and centered booking preview are implemented for the verified local FCM/polling event history. Retention is 30 days, up to 300 records, encrypted and bound to the verified account. Preview rechecks booking identity and date from the backend; logout clears device history.
- The iOS `adminPushInbox` uses an APNs token and environment. Android's FCM registration contract does not establish an equivalent authoritative inbox endpoint. Do not send an FCM token to the APNs inbox or invent a backend API. The Android UI explicitly labels its history as device-local; server inbox/member-card creation events, and device-specific badge behavior remain unverified/incomplete. Move/cancel polling implemented; verify on staging.
- CI run 49073668032 succeeded (encrypted snapshots and offline reader). The later manual-visit and inbox commits require their own successful builds.

## Manager account security
- Native password change for owner and staff uses the existing iOS currentPassword/newPassword proof contract, validated account identity, server cooldown, immediate credential detachment after success/uncertainty, and explicit reauthentication. No passwords are saved or logged.
- Active-session list and explicit revocation of other sessions follow the R45 server response schema; invalid/missing responses fail closed. No live password or session changes performed during implementation.
- The manual-visit commit 5e127e59 passed its QA workflow (49073811882). The inbox and account-security commits still require their own successful CI/device checks.

## Owner-only system health and integrity
- Native diagnostics implement the iOS R92 `adminSystemHealth` and `adminIntegrityAudit` contracts with verified owner scope, strict schema checking, explicit unavailable metrics and no data repair or mutation. Device/staging verification is required.
- Password entry blocks screenshots while open; native credential invalidation forces reauthentication even if a user leaves the password screen before the response arrives.

## Notification polling fallback
- Bounded encrypted booking observations detect a move or cancellation only when the same booking has a strictly higher verified version and changed time/date or canceled status. Missing rows, initial snapshots, unchanged schedules, and stale responses do not produce change alerts. FCM and polling use the same event identity; system alerts are suppressed for duplicate recorded events. Added pure Kotlin regression tests.
- Still requires real FCM configuration, backend inbox contract verification and device/staging delivery tests. Device-local history is not a server delivery receipt.

## Paper card assignment contract update
- Replaced the legacy direct bind form with the exact iOS stock inspection and guest preview workflow, using expected card ID/issuance and confirmed guest payload. The UI distinguishes existing customers without accounts, account holders and conflicting/active stock. Static electronic QR attachment is allowed only after exact member identity and current paper status checks; it never replaces existing active paper. One-time proof mode uses the original request time for expiry and verifies final stock.
- Both owner and staff can use verified assignment routes; only the owner can create, export or archive batches. Create/open/archive receipts are checked and stale/uncertain operations require rereading. New policy tests cover issuance and eligibility. All live write flows require staging tests; no real paper cards were activated during implementation.

- CI run 49075089210 found a ContextCastToActivity lint error in password-screen screenshot protection. Replaced the cast with an explicit Activity window parameter, without disabling lint. Rebuild required.

## Member paper credential lifecycle
- Native member details expose independent paper-card management. Both roles can attach unused stock to a verified member issuance; revocation is owner-only and requires a reason. Reads and receipt validation use the iOS adminPrintedStatus/Attach/Revoke contract. No automatic retry of uncertain changes. The electronic card and loyalty balance are not modified by these operations. Added lifecycle policy tests; camera/photo and staging verification remain required.

## Native loyalty undo
- Manual awards now require explicit completion/payment confirmation, matching iOS. Native undo preview and commit use the iOS ordinary/reward undo contracts and validate exact card issuance, balances, one-time preview token, reason, receipt and subsequent card identity. Staff cannot correct a reward-boundary visit; the owner must explicitly confirm that the EUR 10 discount was not actually applied. No automatic retry of uncertain writes. New pure Kotlin tests cover both modes. Actual backend/device behavior must still be verified on staging.

## Release blockers / remaining parity work
- Offline history/detail coverage, offline grant/UI lifecycle and durable SmartSync/report storage real-device verification. Native encrypted conditional cache and storage controls now implemented; still require device verification.
- Other mutation reconciliation, manual-visit journal/receipt staging verification, permission refresh, assignment/actual attendance real-device and staging verification, all booking mutation/error paths.
- Member detail/card visual and workflow parity (assignment/linking and separate paper lifecycle implemented; printer settings and staging verification remain), photo/camera device verification, scanner variants in paper-link flow, and exact member/QR visual and interaction parity.
- Server notification inbox and FCM routing/suppression (local fallback implemented), Smart Marketing staging and exact UI verification, settings pages and every iOS destination; full staff and owner report layouts, charts/export/reconciliation.
- Side-by-side screenshots, accessibility/typography/theme comparison and native device functional regression for both roles. OS-native permission dialogs and system chrome may differ.
- Shared backend R93 availability and verified staging test data; never treat an unavailable endpoint as a zero statistic.
- Successful Android lint, unit tests and build, then release signature continuity and versionCode verification against actual distributed Android app.

Debug artifacts are QA only. Release variants are disabled on this QA branch. Do not merge this branch into a production/release branch, publish to Google Play, or replace a customer's installed app before these gates pass. No production backend changes are part of this port.

## Android R94–R96 incremental parity: staff report, report recovery, member QR
- Staff report now uses iOS V130 day status buckets, week days and seven-day month buckets, interactive chart, status filters and date/time booking rows. Opening a row requires a recent server-confirmed staff read, current credential, validated connectivity and matching connection epoch. The calendar reads the exact day again and opens only a matching booking ID; no stale report row authorizes a write.
- Detailed owner reports and manual overview refresh request a full report bundle. Invalid conditional payloads trigger one full-read recovery; malformed full reports still fail closed.
- Electronic member QR uses the server digitalQr and validated qrMatrixV1, never a phone or paper ID. Missing matrix can reuse only the exact card issuance and digital code. Transport failures preserve a separate, read-only same-session card preview; unresolved identity/permission errors discard it.
- Added pure policy tests for report buckets, read confirmation expiry/reconnect and QR code/matrix/issuance validation. CI and real-device/backend checks are required. Remaining R95/R96 calendar retention, offline history, availability and inbox parity remain release blockers.

## Android R96 calendar read stability
- Same-day, same-credential data is retained for transient transport failure, clearly labeled as read-only. Unknown responses, changed date or account clear the snapshot. A successful calendar read captures the credential and observed validated-network epoch; authority expires after 90 seconds and invalidates on backgrounding, reconnect and uncertain mutations.
- Unconfirmed booking rows re-open through an exact-day read; stale booking detail has no operation, assignment or reward controls. Booking mutation and editor submission bind to the initiating native credential. Unchanged calendar payloads do not replace the rendered list. Added pure Kotlin freshness policy tests. Real device, rapid reconnect and backend role/permission regression remain required.

## Android R96 availability and offline history increment
- Preserve the previous availability layout and choices on transient connectivity loss, while disabling stale slots and marking their counts. Availability confirmation is tied to credential, current catalog, observed network generation, refresh generation and monotonic age; a manual refresh or reconnect cannot authorize a booking with old results. Recheck catalog periodically and invalidate old slots if catalog changes. Native editor and backend still validate actual creation.
- Store encrypted, role-separated staff/owner report aggregates by exact range and latest, plus previously verified unfiltered member pages. Offline UI can browse saved pages and report periods with date and time of storage. No QR, contact number or transaction credential is added to the offline display storage, and no mutations are enabled offline.
- The previous staff-report/QR CI run 49078115424 compiled main Kotlin but was blocked by Maven Central HTTP 429 downloading junit:4.13.2. Tests/lint/APK still require successful CI; no validation was disabled. Full offline member histories and authoritative Android notification inbox remain separate release blockers.

## Android R96 owner report stability
- Detailed owner report keeps the last same-range snapshot during refresh and transient transport failure, rechecks every 45 seconds while visible, and uses the exact verified account, network generation and monotonic 90-second confirmation for export/attendance/reconciliation. New period, invalid response or credential change discards prior scope. Old detail remains labeled read-only; the current booking is revalidated by calendar before opening. Same report versions no longer replace the displayed rows or summary.
- Overview preserves comparison values through a transport failure, not permission/validation errors. The last successful report is not promoted to current authority by cache alone. Remaining real-device/backend QA and Android shared server inbox are not certified.

## Android R96 customer history and notification detail increment
- Owner history validates exact normalized customer key, requested page, unique booking IDs and bounded row counts. Re-reads loaded pages before accepting a snapshot and binds control changes to current native owner credential, observed network generation and monotonic confirmation. Transient errors retain read-only data, while invalid responses discard live data. Internal notes, controls, QR, booking IDs and raw phone values are not stored in the offline display payload.
- Offline owner workspace can display last viewed history or find an already saved history by phone; it never queries the backend or permits edits in that mode. Stored data remains bounded and encrypted by the existing account-scoped store and requires the existing device authentication grant.
- Android local inbox booking preview now expires by elapsed time and is invalidated on observed network changes and backgrounding. The existing server FCM registration is separate from the iOS APNs inbox. No verified Android shared inbox API contract was found in the accessible sources; shared-server inbox and cross-platform read state remain release blockers. No API action was invented.
