# R107 Manager Android professional print parity candidate

Reference: iOS 21.10.153, App/HNPrintedCardsView.swift at 60350246e94e1cbf6723ffad9668432350e96bde.

- Local two-page landscape PDF import (24 MiB limit, unencrypted, unrotated), preview with dummy QR and trim/bleed views, save/reset and 0–5 mm bleed settings. No WebView or network upload of templates.
- Press export: one front page, one rear PDF with a page per unique existing card; MediaBox, TrimBox, BleedBox, CropBox, vector QR and four-module quiet zone. Imported page content is placed as vector form; bundled artwork remains JPEG.
- Original default A4 renderer kept; custom templates use precise A4 geometry and mirrored backs. Server commands and role checks unchanged; no D1/web/iOS/Customer changes, version bump or release workflow.
- Source-only QA candidate: run Android compile/lint/tests, inspect PDF boxes, scan QR codes, compare imported templates (including nonzero trim origins and missing artwork bleed), test 2000-card batch memory and real printer preflight. Existing QA-only release guard remains. Do not mark 100% parity yet.
- PDFBox Android 2.0.27.0 is a pinned dependency with a bounded scratch store; review maintenance/security and malformed-PDF handling before production. No PDF/X or CMYK certification claimed.
