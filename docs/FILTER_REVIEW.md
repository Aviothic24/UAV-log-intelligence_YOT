# Filter review tab

An offline, native version of ArduPilot's [Filter Review tool](https://firmware.ardupilot.org/Tools/WebTools/FilterReview/),
ported from `ArduPilot/WebTools` commit `3e58f09`. Licence: see
[NOTICE.md](../android/app/src/main/java/com/yottec/uavlog/filter/NOTICE.md).

## Using it
Open a flight, then the **Filter review** tab. The log needs high rate gyro data:

| Method | Parameters for a pre and post filter comparison |
|---|---|
| Raw IMU logging | `INS_RAW_LOG_OPT` = 9 ([guide](https://ardupilot.org/copter/docs/common-raw-imu-logging.html)) |
| Batch sampler | `INS_LOG_BAT_MASK` = 1, `INS_LOG_BAT_OPT` = 4 |

Then: check the analysis time, look at **Spectrum**, change values in **Tune**, compare the estimate,
and save a `.param` file. Nothing is written to the vehicle. Times are seconds since boot, as in the web tool.

## Signal processing
1. `engine/uavlog/filterdata.py` reads the log once and writes gyro samples and tracking sources to
   `flights/<id>/filter/`. Raw streams are split at logging gaps; batches are kept separate.
2. `Spectrum.kt`: Hann window, 50 % overlap, radix-2 FFT, amplitude corrections for linear, dB and PSD,
   time averaging and optional aliasing about half the loop rate.
3. `Filters.kt`: two pole low pass at `INS_GYRO_FILTER`, then up to four harmonic notch sets
   (single, double, triple, quintuple), multiplied as complex transfer functions.
4. `Tracking.kt`, `Throttle.kt`: static, throttle (average and per motor), RPM 1 and 2, ESC telemetry,
   in-flight FFT.
5. Estimate, per window: `(pre − quantisation noise) × |H(f, t)| + quantisation noise`.
6. `Session.kt` also gives the frequency response (0.05 Hz steps), spectrogram and tracked frequencies.

## Verification
`tests/filter_parity/build_fixtures.sh <dir>` generates synthetic logs, runs ArduPilot's unmodified
scripts on them (`tools/webtools_oracle/oracle.js`), and `ParityTest` compares this module with that output.
CI does this in the `filter-parity` job.

Result on 27 December 2026, five generated cases and two local cases built from a reference flight
log (7 cases, 274,088 values, all within tolerance):

| Quantity | Largest difference |
|---|---|
| Measured and estimated spectra | 4.0e-7 dB; 3.2e-8 relative (linear) |
| Spectrogram columns | 5.0e-7 dB |
| Notch and low pass transfer function | 3.1e-14 |
| Filter response magnitude, phase | 2.5e-11, 1.9e-11 degrees |

Also compared and matching: frequency bins, window times, sample rates, default time range, filter
version, tracked harmonic mean and range, exported parameters. Usable-data share agrees within the
official page's whole-percent rounding. Spectrogram and response were compared at sampled columns and
every 97th frequency point, not at every value.

The five generated cases cover: throttle tracking (version 2), aliasing, batch with RPM and no version
field (version 1), per-motor ESC, FFT, RPM2 and ESC average (version 4, quintuple), and version 3.

The reference flight log has **no gyro sample data**. The two cases built from it add synthetic gyro
samples to a local copy, so that throttle tracking runs on its real 12-motor outputs, battery and
barometer. That log is not in the repository.

## Behaviour copied from the web tool
These are kept so that results match. Some differ from the flight firmware or from what you might expect.

- Notch Q is recalculated from the tracked frequency; the firmware fixes it from the configured values.
- Notches stop at 0.5 × sample rate (firmware `master` uses 0.48), and tracking has no slew limit.
- Without `VER.FV` (Copter 4.5 and older) filter version 1 is assumed. It can be changed in Tune.
- The first segment's sample rate is used for the whole dataset.
- Time averaging includes one window just outside the start and the end of the selection.
- Raw data: the last sample of a segment is not used, and segment rates read slightly high.
- Batch data: a batch that ends the log is not used.
- The PSD scale applies to the response plot too.

## Differences from the web tool
- A damaged or incomplete batch is dropped with a warning; the web tool rejects the whole log.
- Export writes parameters that are in the log or that you changed. A checkbox writes all of them, as the web tool does.
- The interface is different: it has no motor-source selector, per-harmonic line selector, FFT size field
  for arbitrary batch values, or button that opens the separate Filter Tool. Response is shown for the selected gyro.

## Limitations
- **The Android screens have not been built or run.** The development environment could not reach the
  Android repositories; screens were only type-checked against stand-in APIs. The calculation code was
  compiled and tested on a desktop JVM with Kotlin 2.1.
- No speed or memory figures from a phone. On a desktop server, extracting 2.4 million raw samples took
  3.2 s and 218 MB. On one core, a 25 s, 1 kHz selection took about 0.1 s for a spectrum, 0.06 s for the
  estimate and 0.2 s for the response. A long high rate log will take much longer.
- Very long logs may not fit in the app's memory; spectra are held per gyro in memory.
- No automatic motor peak detection (the web tool has none). No accelerometer, D-term or PID filter analysis.
- At most three gyros.
- Estimates cover only the gyro low pass and harmonic notches and say nothing about flight stability.

## Test data still needed
Real logs, each checked in this app and in the official tool:

1. Raw IMU with pre and post filter data (`INS_RAW_LOG_OPT` = 9).
2. Raw IMU from all gyros.
3. Batch sampler, preferably pre and post filter.
4. Copter 4.5 or older, and a filter version 4 build.
5. ESC telemetry, RPM sensor, per-motor throttle and in-flight FFT notch setups.
6. A log with logging dropouts.

A real pre and post log is the most important: it is the only way to judge how close the estimate is to
what the flight controller really did.
