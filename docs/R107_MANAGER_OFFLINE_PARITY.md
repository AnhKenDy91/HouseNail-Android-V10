# R107 Android offline workspace parity increment

- Both staff and owner reports retain a bounded sanitized projection (at most 120 booking rows) in the existing encrypted account-scoped local display store, with exact full-period counts and an explicit saved-row limit. No raw phone, QR, booking identifier, token, or operation proof is added. Existing lease and read-only protections unchanged.
- Offline calendar and reports show the same six work metrics, distinguish old incomplete cache fields from zero, support direct date selection and use a scrollable native list. Existing customer history and card list remain accessible subject to role and grant.
- Existing saved aggregate-only reports remain readable; a confirmed online report refresh is needed to populate new row details. No database or server mutation. Not full iOS offline customer-detail/visit/assignment parity; native compile and device QA still required.
