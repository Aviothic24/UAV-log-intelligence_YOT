# Known issues and verification status

## Verification status (2026-12-27)
| Check | Result |
|---|---|
| `pytest` on this tree, Python 3.10 | 73 passed, 2 deprecation warnings from FastAPI/Starlette |
| Engine on a real ArduCopter 4.6.3 log and on `testdata/test.BIN` | decode, graph data and PDF generation completed |
| Kotlin 2.1.0 compiler, before vs after cleanup, **without Android libraries** | no new messages. This is not a successful compile |
| **Android APK build of this tree** | **NOT VERIFIED** (no access to Google/Maven repositories) |
| GitHub Actions on source commit `704a8e1` (before cleanup) | run 51940487827 succeeded |
| Run on a physical device; import, graphs, PDF export in the app | **NOT VERIFIED** |
| `/v1/explain` against the real Anthropic API | **NOT VERIFIED** (tests use a fake transport) |

Push the new repository and check the `build` workflow before relying on the APK. Its emulator smoke test
only installs, launches and watches 30 s for a crash; it does not import a log.

`tests/test_task6.py` and `test_task7.py` check Kotlin source text. No test executes Kotlin.

## Issues found by reading the code (not reproduced on a device)
- HUD (`Hud.kt`) re-reads event and mode JSON on every animation frame: possible stutter and battery drain on long logs.
- The HUD and drone scene animate continuously while visible.
- HUD airspeed always shows `--`; its `EKF` label never changes state.
- Start-up lasts 9 s, cannot be skipped, and no longer shows the app name or author. Earlier versions were skippable.
  Kept because the latest tests require it.
- Re-importing a log keeps older `result.<time>.json` files that no screen can open or remove individually.
- Import runs in a ViewModel coroutine and can stop if Android kills the app.

## Limitations
- No pinch zoom. Full-rate graph data loads on request (window of 120 s or less).
- Flight comparison, AI explanation and SQLite export have no Android screen.
- No official parameter metadata is bundled, so lookups report `unverified`.
- Root-cause analysis does not cover EKF innovations, per-IMU comparison, RPM/ESC or cell data.
- Stored logs are in app-private storage, not separately encrypted.
- Backend is for development: synchronous, unauthenticated.
- `backend/app/ai.py` defaults to model `claude-sonnet-5-5` (not verified here); override with `CLAUDE_MODEL`.

## Filter review
- The latest screens are not yet verified on a phone, and no real raw or batch gyro log has been tested. See [FILTER_REVIEW.md](FILTER_REVIEW.md).
- Contains GPL-3.0 code; see the NOTICE in the filter folder before distributing an APK.

## Project setup
- No Gradle wrapper: install Gradle 8.11.1.
- Python dependencies are unpinned except `pymavlink`, so future releases could break the build.
- Debug APK only; no release signing. CI debug keys change between runs, so uninstall before updating.
- ABIs: `arm64-v8a`, `x86_64` only.
- No LICENSE file.

## Privacy, before making a repository public
- `testdata/test.BIN` is a flight log with GPS data. Confirm you are willing to publish it.
- Documents contain the author's name, email and organisation.
