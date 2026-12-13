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

## Release blockers / remaining parity work
- Full smartSync row-delta integration, offline display grants, durable report snapshot persistence and complete lifecycle/session invalidation equivalence. Native encrypted conditional cache and storage controls now implemented; still require device verification.
- Durable write journal/idempotency/reconciliation, permission refresh, staff assignments and actual people editing parity, all booking mutation/error paths.
- Member detail/card visual and workflow parity (including account-linking and paper-card lifecycle), photo/camera device verification, scanner variants in paper-link flow, and exact member/QR visual and interaction parity.
- Notification inbox and FCM routing/suppression, owner Smart Marketing, settings pages and every iOS destination; full staff and owner report layouts, charts/export/reconciliation.
- Side-by-side screenshots, accessibility/typography/theme comparison and native device functional regression for both roles. OS-native permission dialogs and system chrome may differ.
- Shared backend R93 availability and verified staging test data; never treat an unavailable endpoint as a zero statistic.
- Successful Android lint, unit tests and build, then release signature continuity and versionCode verification against actual distributed Android app.

Debug artifacts are QA only. Release variants are disabled on this QA branch. Do not merge this branch into a production/release branch, publish to Google Play, or replace a customer's installed app before these gates pass. No production backend changes are part of this port.
