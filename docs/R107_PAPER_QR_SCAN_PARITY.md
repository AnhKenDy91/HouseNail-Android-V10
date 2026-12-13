# R107 paper QR scan parity hotfix
Base 625b4a05; iOS reference 60350246, MembersView.fetchCard and HNPrintedCardsView assignment-only mode.
Ordinary scan routes verified unused stock to assignment for both roles; active stock discovered during lookup gets one exact QR reread. Confirmed activation hands off paper, card ID and issuance, never retries activation if lookup is delayed. No backend, permission, OTP, D1 or release changes. Owner-only printing unchanged. QA build and physical device scans remain required.
