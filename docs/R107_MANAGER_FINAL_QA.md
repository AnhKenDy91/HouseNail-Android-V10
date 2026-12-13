# R107 integrated QA and account-safety candidate

Source baseline: Android b571fed45e352a6543f89167e5b55741d31c610d; iOS Manager 60350246e94e1cbf6723ffad9668432350e96bde.

- FCM new booking hint can resolve an unread recent authoritative inbox event even before the first polling baseline. Exact active booking identity and date, verified current account, FCM grant, encrypted inbox deduplication and permission checks are required. Stale/unknown hints use existing polling fallback. No new backend endpoint or real notification sent in development.
- Notification intents wait for verified login and carry an account digest; wrong/legacy unscoped routes are discarded. Account changes cancel old alerts.
- Uncertain print batch creation is journaled by verified owner digest; legacy unscoped pending IDs are never silently reused. A legacy journal is preserved, and a user must reconcile history before creating a new batch. All existing printer settings, template and PDF behavior remain.
- Serialize verified display snapshot commit with the existing SmartSync request generation. Storage settings explain retention, combined quota and offline lease.
- Java regression tests added for notification age/identity and print owner separation and batch validation. Source verification, Android lint, tests and assembleDebug remain the required CI gates. The QA artifact is not a production release.
- Remaining device gates: all owner/staff destinations and side-by-side screenshots, APNs/FCM delivery with real registration and foreground/background/terminated state, print PDF page boxes/QR decode and actual printer, 2000-card stress, account switch/logout, weak network, cross-platform realtime, regression with a staging backend. No live web/D1 data, IPA/Customer source, signing, or distribution modified.
