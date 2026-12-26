# Migration summary

Baseline: `redesign-v3` at `704a8e1` (versionName 0.7.1, versionCode 5). The branches form one line
(`main` → `dev/ardupilot-tools` → `feature/ui-upgrade` → `redesign-v3`), so the baseline contains every
commit and there were no merge conflicts. Each later upload was checked for overwritten work.

## By branch
| Branch (head) | Added | In this project |
|---|---|---|
| `main` (`623374f`) | Engine, backend, Android app, diagnostics, PDF report, CI (v0.6.0) | Yes |
| `dev/ardupilot-tools` (`85a9cae`) | Damaged-log handling; safe FMT redefinition; disabled EKF threshold; graph selection kept; delete-all blocked during import; safer re-import save | Yes, all present |
| `feature/ui-upgrade` (`21bd14e`) | Graph cursor and tooltip, full-rate data, expandable sections, severity chips, pen sketches, v0.7.x start-up | Yes; start-up later replaced |
| `redesign-v3` (`704a8e1`) | New Home and flight navigation, HUD, 3D drone scene, 9 s start-up, new sketches | Yes (baseline) |

`redesign-v3` is ahead of its own 0.7.1 changelog entry; the version number was never raised.

## Branches seen only in CI history (no longer listed)
- `redesign-v2`, `uav-ui-redesign`: same commit as `main`.
- `Test-bin-file` (`ca7b96b`): only added a 2.9 MB real flight log under `android/app/src/main/res/`.
  Excluded: not app code, and not a valid Android resource location.

## Changes made during migration
Removed:
- `Art.kt` (old start-up artwork, unreachable).
- `Dashboard`, `OverviewOld`, `ChartOld`, `FindingDetailOld` in `MainActivity.kt` (replaced screens, unreachable).
- `reports/` (generated sample outputs, not read by code or tests).

Restored, lost when screens were replaced:
- Finding detail: end time and rule version.
- Overview: arm/disarm event count.

Added `.gitignore`, `.gitattributes`, these documents. Updated README, CHANGELOG and outdated statements in
`docs/ANDROID.md`, `docs/DEPENDENCIES.md`, `docs/UI_UPGRADE.md`. Some other documents in `docs/` are dated design
notes and may describe earlier plans.

Not carried over as intended changes: the owner drone photo and `tools/process_drone.py` (removed on purpose upstream).
