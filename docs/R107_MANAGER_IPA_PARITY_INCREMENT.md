# R107 Manager Android parity increment

Reference: Manager iOS 21.10.153, commit `60350246e94e1cbf6723ffad9668432350e96bde`.

- Same four device-local themes and Emerald color tokens as iOS. Both roles use the same theme list; valid saved choices persist.
- Compact role-neutral navigation/header and Vietnamese connectivity labels; preserve shared server inbox and authenticated refresh action.
- Dashboard remaining booking rows now show start/end, duration, people, iOS state labels and a verified action entry. The action opens existing native detail, not a new unverified mutation or an exact replica of the iOS quick sheet.
- Explicit loading/unknown/stale data, with stale snapshots read-only and existing authority checks retained.
- Staff dashboard report shortcut opens the selected day (instead of today). Account reset clears the requested anchor.
- Pure policy regression tests added. Native compile, visual comparison, full behavior parity and release signing still pending; release variants remain disabled.
- No iOS, backend, database, app distribution or production changes.
