# Analysis methodology (flight behaviour and set-up)
Code: `engine/uavlog/deepdiag.py`. All thresholds are project heuristics, not ArduPilot limits.
Validation: synthetic tests and one real DodecaCopter log (STABILIZE, about 60 s airborne). Not validated more widely.

## Chain used for each finding
observation (logged values, time) -> rule -> candidate causes -> what rules them in or out -> action -> re-test.
A cause is never marked confirmed from the log alone.

| Rule | Data | Test | What it cannot decide |
|---|---|---|---|
| DRIFT-LEVEL | XKF1 VN/VE, ATT | fit acceleration = k*tilt - drag*velocity + bias; offset >= 0.5 deg, R2 >= 0.7 | wind versus level error from one heading |
| OVR-axis | ATT | actual vs desired >= 5 deg | tune, wind or pilot input |
| RTRK-axis | RATE | RMS error >= 3 deg/s and >= 75% of RMS demand | exact gains; slow logging limits detail |
| MIX-axis | RATE ROut/POut/YOut | flight mean >= 1% | balance, alignment or weak motor (no ESC telemetry) |
| SET-* | PARM, CMD, ORGN, RCIN | recorded value only | whether the setting is deliberate |

## Parameter suggestions
- Current values come only from PARM. A missing parameter is never assumed.
- Failsafe actions, logging bit, height source: documented option values.
- AHRS_TRIM: calculated from the fitted angle; conditional on a two-heading test.
- Rate P/I: a 15% test step, only when AutoTune cannot be used. Not an optimum.
- Angle P, D, acceleration limits: no value; use AutoTune.

## Limitations
Not covered: gyro frequency analysis (see Filter Review), step-response identification, ESC/RPM, wind estimation.
Output is shown in the existing Findings and Actions screens and both reports.
