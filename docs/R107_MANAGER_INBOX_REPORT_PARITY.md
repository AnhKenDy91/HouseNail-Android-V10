# R107 Manager Android — inbox and work report parity

Reference: iOS Manager 21.10.153, commit `60350246e94e1cbf6723ffad9668432350e96bde`, HNManagerInbox, HNStaffReportView and HNReportComponentsR103.

- Inbox grouped by reception day in Europe/Bratislava; same event, creation-source labels, visual state, explicit mark-read and newest-page action.
- Optional list details use existing account-scoped `adminList` exact-day reads, at most seven distinct days and fifty IDs per inbox page. No write permission or authority from enrichment. In-memory summaries only, checked credential/network/lifecycle and clear on loss of authority. Moved/missing bookings still resolved by existing fresh preview. No backend changes.
- Staff report: direct date picker, whole-range shifting and date labels, six metric tiles and shared progress card; null is not zero. Keep authorized report reader, existing filters/chart and checked booking navigation. No owner-only API in staff flow.
- Added regression tests for received-day boundary, label eligibility, bounded lookup, missing/zero progress and period behavior.
- QA source only. Native compile, screenshots, real-device and complete cross-platform validation pending. Existing Android release guard remains in place.
