# UI upgrade (0.7.0)
Author: Rohit Kumar Rathore (RohitRathore.uavision@gmail.com)

## What was built (0.7.1)
- **Interactive graph cursor** (`Charts.kt`): touch or slide on a graph to move a vertical cursor shared by all graphs, with a marker on each signal and a compact tooltip showing only the time and the signal values (units shown when the log has them). Values come from the nearest recorded sample; nothing is interpolated. Horizontal drag = cursor (default) or pan (**Mode** button); vertical swipes still scroll. **Full-rate data** re-reads the original BIN for the visible window (max 120 s). Drawing is cached and reduced to one min/max pair per pixel column when dense.
- **UI** (`Ui.kt`): expandable `Section` cards, severity/status chips, new Overview and finding detail with key facts first.
- **Hand-drawn pen sketches** (`Sketches.kt`): low-contrast, wobbly double-stroke sketches (airframe, flight controller, motor/ESC/prop, battery/power, GNSS, RC transmitter) in the lower half of each page behind the content. Not on the Graphs page. No header banners.
- **Home** (`Look.kt`): flight list with per-flight finding counts, shortcuts into the latest flight, settings; two columns on wide screens.
- **Flight navigation** (`Look.kt`): side rail on wide screens, scrolling tabs on phones.
- **HUD** (`Hud.kt`): Mission Planner style replay of the log at the top of Overview.
- **3D drone scene** (`Hangar.kt`): on Home and start-up; drones avoid touch, collide and fall; tapping a fallen drone throws sparks.
- **Start-up** (`Intro.kt`): 9 s, drone scene, progress bar and "Loading...". Not skippable. All artwork is drawn in code.

## Changing the artwork
Drones: `Hangar.kt`. Sketches: `sketch()` in `Sketches.kt`. Logo: `drawable-nodpi/logo.png` (+ `engine/uavlog/assets/*` for PDFs). Splash length: `INTRO_MS`.

## Not done / limitations
- The drone scene uses generic drawings, not the owner's specific aircraft (by request).
- No pinch zoom (zoom buttons and Pan mode remain). Cursor is shared across graphs; the tooltip on graphs not being touched shows the same time.
- Full-rate data is loaded on request, per visible window; zooming does not load it automatically.
- Build and device status: see KNOWN_ISSUES.md.
