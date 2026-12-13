# R107 encrypted local retention parity increment

Reference: iOS Manager 21.10.153, HNLocalSnapshotStore.swift and HNOfflineGrant.swift at 60350246e94e1cbf6723ffad9668432350e96bde.

- Verified transport and saved calendar: 7 days. Sanitized existing report, staff report, directory and customer history display projections: up to 30 days. Local offline access grant stays 24 hours, device security and role/scope checks unchanged; no offline mutation.
- Two Android encrypted stores share the iOS combined 64 MiB / 256-record cap (56 MiB / 232 display+transport, 8 MiB / 24 verified conditional reads). Record size limit and AES-GCM keys/AAD remain unchanged.
- Old .bin snapshots retain their original seven-day expiry, remain readable, and are replaced only after a verified refresh. No bulk deletion or migration of unrelated data; expiry and quota may evict records. New .long.bin suffix exposes only retention category, never an identity or slot key. Clear-cache behavior still deletes all local snapshots and destroys the snapshot key.
- This is retention/size policy parity only, not a claim that all iOS offline screens and per-slot quotas are implemented. Compile/keystore/device lifecycle and logout tests required. No web, D1, IPA, or customer modification.
