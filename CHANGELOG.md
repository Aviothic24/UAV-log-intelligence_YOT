# Changelog
## Unreleased
- Filter review: estimate shown only from logged or confirmed settings; safe export and parameter file loading; fixes for sample rate, logging gaps, invalid samples and time range; touch cursor, pinch zoom, full screen graphs, multi-gyro spectra and an optional firmware model.
- Satellite 3D path per flight (needs a Google Maps key), KML and export popup removed, export on the last tab behind a password.
- Related parameters under each action, flight profile table, landscape 3D path view and Google Earth KML export.
- New **Filter review** flight tab: offline port of ArduPilot Filter Review for raw IMU and batch gyro logs ([details](docs/FILTER_REVIEW.md)). Calculations are checked against the official scripts; the Android screens are not yet verified on a device. Includes GPL-3.0 code.
- Report: Mission Planner message names, observations, takeoff coordinates with Google Maps link, flight path, mission items and onboard messages.
- Exported report replaced by a short plain-language layout with min, max and average on every graph.
- Word (.docx) export, format choice, more graphs, flight path, per-finding evidence graphs, flight summary on Overview.
- PDF: original file name, size in MB, battery table, climb/descent rate, shaded findings on evidence graphs, documentation links. Export name follows the log name. Header unchanged.
- Fix: attitude, oscillation and altitude rules ignore time on the ground (arming sticks and touchdown raised false findings).
- Flight summary (airborne time, distance, speed, altitude) and finding markers on PDF graphs.
- Added board power, scheduler performance and EKF innovation modules.
- Compass: per-instance field range, current correlation, offsets and health; disabled compasses are measured but not flagged.
## 0.2.0 (2026-12-21)
Streaming decoder, contract 1.1, SQLite export, CLI, real-log parity test.
## 0.3.0 (2026-12-21)
Android dashboard, import, offline decode, overview, graphs, timeline, data view. Not yet compiled.
## 0.4.0 (2026-12-21)
Deterministic diagnostics (9 modules), contract 1.2, Findings tab in Android (not compiled).
## 0.5.0 (2026-12-23)
Root-cause, recommendations, parameter lookup, offline PDF, comparison, AI backend with fallback; Android tabs (uncompiled).
## 0.6.0 (2026-12-24)
Branding and author update, intro animation and native splash, redesigned home, RATE/PID graphs, Engineering Flight Analysis, finding detail screens, office-format PDF.
## 0.7.0 (2026-12-25)
Interactive cursor/tooltip graphs, expandable UI sections, blueprint banners, 7 s start-up with owner drone asset.
## 0.7.1 (2026-12-25)
Owner drone photo removed; original vector start-up (flying drone, falling drone, crashed airframe, Loading… loader); pen sketches replace header banners; graph tooltip shows time and values only.
## 0.7.1, later changes on redesign-v3 (2026-12-26, version number not raised)
New Home screen and flight navigation, HUD replay on Overview, interactive 3D drone scene, 9 s start-up with progress bar (no longer skippable), new page sketches.
## Migration to the new repository (2026-12-27)
Removed unreachable UI code and generated sample reports. Restored finding end time, rule version and arm/disarm count.
## Flight-behaviour diagnostics (2026-12-29)
Drift, attitude excursion, rate tracking, steady motor demand and set-up checks with parameter advice. Fixed false altitude finding in STABILIZE/ACRO.
