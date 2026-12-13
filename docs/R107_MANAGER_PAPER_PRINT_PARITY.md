# R107 Android printed-card workspace parity

Reference: iOS Manager 21.10.153 `60350246e94e1cbf6723ffad9668432350e96bde`, HNPrintedCardsView and HNPrintedCardsPDF.write.

- Three native tabs (In thẻ, Gắn thẻ, Lịch sử); preserve original verified create/open/archive and assignment routes. A newly confirmed batch can be explicitly exported from the print tab.
- Shared A4 size presets 85 × 55, 85.6 × 54, 90 × 55 mm and custom valid dimensions. Same A4 trim placement and proportional square vector QR geometry, four-module quiet zone and mirrored duplex slots, with built-in artwork. Settings are device-local and never update the backend.
- Custom imported PDF artwork, template preview and professional separate front/back exports with TrimBox/BleedBox remain unimplemented; do not treat A4 QA as print-shop parity. Actual rendering and QR print/scan tests still required. No live print batches or assignments created.
- Release guard unchanged; native compile and device QA pending.
