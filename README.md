# UAV Log Intelligence
Offline analysis of ArduPilot DataFlash `.bin` flight logs: Android app, shared Python engine and a development backend.

Author: Rohit Kumar Rathore, RohitRathore.uavision@gmail.com · YOTTEC SYSTEMS PVT LTD.

## Features
**Analysis engine**
- Streaming BIN decoder that tolerates damaged and truncated logs; units read from the log
- Deterministic diagnostics with evidence, confidence and limitations
- Root-cause hypotheses, recommendations, parameter observations, engineering summary
- Flight comparison, SQLite export, command line, offline PDF report

**Android app**
- Import and store flights; delete one or all; works offline
- Home with recent flights and finding counts; side rail or tabs by screen width
- Overview with HUD replay; Summary, Analysis, Findings, Root cause, Actions, Timeline, Data, Reports
- Graphs: shared cursor with tooltip, pan and zoom, full-rate data, evidence-graph jump from a finding
- PDF export, settings, start-up animation, interactive drone scene

**Backend (optional, development only)**
- `GET /v1/health`, `POST /v1/analyses`, `POST /v1/explain` (AI explanation with consent and offline fallback).
  The Android app does not call it.

## Project structure
```
UAV-log-intelligence/
├── .github/
│   └── workflows/
│       └── android.yml
├── android/
│   ├── app/
│   │   ├── src/
│   │   │   └── main/
│   │   │       ├── java/
│   │   │       │   └── com/
│   │   │       │       └── yottec/
│   │   │       │           └── uavlog/
│   │   │       │               ├── Charts.kt
│   │   │       │               ├── Hangar.kt
│   │   │       │               ├── Hud.kt
│   │   │       │               ├── Intro.kt
│   │   │       │               ├── Look.kt
│   │   │       │               ├── MainActivity.kt
│   │   │       │               ├── Sketches.kt
│   │   │       │               ├── Store.kt
│   │   │       │               └── Ui.kt
│   │   │       ├── res/
│   │   │       │   ├── drawable-nodpi/
│   │   │       │   │   └── logo.png
│   │   │       │   └── values/
│   │   │       │       └── themes.xml
│   │   │       └── AndroidManifest.xml
│   │   └── build.gradle.kts
│   ├── build.gradle.kts
│   ├── gradle.properties
│   └── settings.gradle.kts
├── backend/
│   ├── app/
│   │   ├── ai.py
│   │   └── main.py
│   └── requirements.txt
├── docs/
│   ├── ANDROID.md
│   ├── APK_BUILD_GUIDE.md
│   ├── ARCHITECTURE.md
│   ├── DECODER.md
│   ├── DEPENDENCIES.md
│   ├── DEVELOPMENT_ROADMAP.md
│   ├── DIAGNOSTICS.md
│   ├── ENGINEERING_ANALYSIS.md
│   ├── KNOWN_ISSUES.md
│   ├── MIGRATION.md
│   ├── TECHNICAL_FEASIBILITY.md
│   ├── TESTING_STRATEGY.md
│   └── UI_UPGRADE.md
├── engine/
│   └── uavlog/
│       ├── assets/
│       │   ├── logo.json
│       │   ├── logo_a.z
│       │   └── logo_rgb.z
│       ├── __init__.py
│       ├── __main__.py
│       ├── analysis.py
│       ├── app_api.py
│       ├── compare.py
│       ├── decoder.py
│       ├── diag.py
│       ├── engsum.py
│       ├── export.py
│       ├── modes.json
│       ├── params.py
│       ├── recommend.py
│       ├── report.py
│       └── rootcause.py
├── schemas/
│   └── analysis.schema.json
├── testdata/
│   └── test.BIN
├── tests/
│   ├── requirements.txt
│   ├── test_all.py
│   ├── test_app_api.py
│   ├── test_decoder.py
│   ├── test_diag.py
│   ├── test_fidelity.py
│   ├── test_robustness.py
│   ├── test_task5.py
│   ├── test_task6.py
│   └── test_task7.py
├── .gitattributes
├── .gitignore
├── CHANGELOG.md
├── README.md
└── pytest.ini
```

## Build
### Python tests and engine (Python 3.10)
    python -m venv .venv && . .venv/bin/activate      # Windows: .venv\Scripts\activate
    pip install -r backend/requirements.txt -r tests/requirements.txt
    pytest
    PYTHONPATH=engine python -m uavlog testdata/test.BIN --json out.json

### Android APK
Needs JDK 17, Android SDK 35, Gradle 8.11.1 and Python 3.10 on the PATH (used by Chaquopy).
Set `ANDROID_HOME`, or create `android/local.properties` with `sdk.dir=...`.

    gradle -p android :app:assembleDebug

Output: `android/app/build/outputs/apk/debug/app-debug.apk`. Android 7.0 (API 24) or later.

### Backend
    PYTHONPATH=engine uvicorn app.main:app --app-dir backend
Set `ANTHROPIC_API_KEY` in the server environment only if you want AI explanations. Never commit it.

### CI
`.github/workflows/android.yml` runs the tests, builds the debug APK and runs an emulator smoke test on every push.

## More
- [Filter review tab: usage, verification and licence](docs/FILTER_REVIEW.md)
- [Known issues and verification status](docs/KNOWN_ISSUES.md)
- [Migration summary by branch](docs/MIGRATION.md)
- [Changelog](CHANGELOG.md)
