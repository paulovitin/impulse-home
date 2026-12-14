# Haval H6 3D Android APK

The Android launcher uses framework Views, a native Filament scene, and the existing
Impulse and media integrations. It targets the Android 9 head unit at 1920×720.
The browser version at the repository root remains useful for visual comparison.

## Requirements

- Android SDK Platform 36, Build Tools and a compatible JDK (21 or newer)
- Android NDK 28.2.13676358 and CMake 3.22.1 for imported Draco wheel geometry
- The Gradle 9.3.1 wrapper in this repository
- Node.js for asset preparation. The lens geometry task reads the bundled
  Draco decoder offline and writes derived data only into the Gradle build directory.
- OpenGL ES 3.0 and the [private asset bundle](../engineering/assets-build-and-devices.md)
  to display the actual vehicle, wheels, environments and artwork

## Build

Run these commands from the repository root with the SDK configured.

```bash
node scripts/fetch-assets.mjs
bash gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
bash gradlew :app:assembleRelease
```

Gradle downloads the [Draco sources](https://github.com/google/draco/tree/554628821c3448319d7d4ae48db170b8c63e1aaf)
once into the dependency cache. The build verifies the pinned archive's SHA-256
before extracting it, then compiles the mesh decoder for the same four ABIs as
Filament. The APK includes the license and author list in `assets/licenses/draco`.
After the first dependency download the build also works with `--offline`.
The native library loads on the asset worker when an imported rim needs Draco
measurements. The catalog and ordinary startup use precomputed measurements.

The debug APK is `app/build/outputs/apk/debug/app-debug.apk`. Release builds are unsigned
unless the release signing variables are available. `syncViewerAssets` keeps the binary paths
under `www/assets/`. The browser entry point, JavaScript, vendor directory and archived files
stay outside the APK. For an existing authorized asset directory, pass
`-PviewerAssetsDir=<asset-directory>` to Gradle. A build without the bundle can run JVM
tests. The dashboard reports a model error when it cannot find a required GLB.

## Side-by-side install on a head unit

Build **Impulse Home Nativo** with release optimizations. The variant uses
the configured release key when `SIGNING_KEYSTORE_FILE` is set and falls back
to the local development key otherwise. Use the same signing identity on
successive installations of each package.

```bash
bash gradlew -PnativeHome :app:assembleNativeHome
```

The APK is `app/build/outputs/apk/nativeHome/app-nativeHome.apk`. Its Android package
is `com.havalh6.impulsenative` and its shared backup directory is
`/sdcard/ImpulseHomeNativo`. The launcher component is
`com.havalh6.impulsenative/.NativeHomeActivity`. Keep the activity class name
distinct because the head unit can merge icons that use the same class.
The original **Impulse Launcher** keeps
`com.havalh6.viewer` and `/sdcard/HavalH6Viewer`. Each app has its own permissions.
For an update, use the same key and the head unit installation steps in the
[README](../../README.md#install) with the native APK. Select the head unit explicitly
when an emulator is also connected. The benchmark and emulator packages stay separate.

Existing Impulse versions recognize the original viewer for vehicle commands,
settings, window management and automatic climate hand-off. Both launchers
receive public telemetry. The parallel launcher requires an enabled companion
that advertises integer application metadata `impulse.native.commands` at
level 1 or above and matches the launcher's signing certificate. A companion
update must also be signed for the installation already on the head unit.
The launcher APK alone cannot add support to an earlier companion.

The companion verifies the exact package and creator UID on the Android
PendingIntent against the installed native client and compares signatures.
Climate hand-off also needs the user's opt-in and `impulse.api` level 2.
The foreground client includes its Binder token when releasing control, so a
late background release from one launcher cannot dismiss the other's popup.
Each request has its own reply endpoint. Losing the foreground invalidates
that endpoint immediately, including during the 1.5-second grace period
before remote release. Only a climate popup opened by the automatic request
can be dismissed by a later cancellation. A desktop switch that consumed
the request leaves other popups alone.
The original launcher keeps its existing registration. The benchmark package
has no vehicle access.

On an incompatible installation a control explains the access problem before
staging a write or animating a command. Replacing the companion discards queued
writes and old vehicle readings, then requests a fresh snapshot. No command is
replayed. On returning to the foreground both launcher IDs check again
if either command channel was unavailable, a receiver requires a sender
permission, or package monitoring failed. The initial launch already checks
both channels. No package queries run on the animation or telemetry path.
DEMO simulates changes locally and labels the 3D control popups.
Only the local launcher selects DEMO and receives the climate lease. Incoming
public telemetry cannot set those flags.

Window, door, sunroof and shade readings drain the pending telemetry in
arrival order before a posted click can run. A position change between
press and release, or between release and the click, can reverse the
meaning of a toggle. In either case the control cancels that gesture.
The roof and shade presets use the latest reported or pending position
even when the slider is waiting for its next paint. While the user drags
the slider, the thumb position remains authoritative for that gesture.

## Emulator deploy

Use an Android 9 emulator with a 1920×720 landscape display, 160 dpi and hardware graphics.
Select it with `ANDROID_SERIAL` when multiple devices are attached. Build the dedicated
preview package to keep the signed launcher's installation and its private data separate.
The emulator preview and benchmark share the package `com.havalh6.viewer.nativepreview`
and use `/sdcard/ImpulseHomePreview` for settings, trips and exports. They leave earlier
shared copies in the production folder untouched because the source app is unknown.
Separate directories prevent accidental imports and overwrites. Apps with shared
storage access on Android 9 can still read them.

```bash
bash gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PnativePreview
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am start -W -n com.havalh6.viewer.nativepreview/com.havalh6.viewer.MainActivity
```

## Desktop and card smoke test

For optimized measurements, install both APKs from the benchmark variant instead of the debug
pair. This opt-in variant uses the release optimizer, keeps the calls used by the instrumentation,
and signs the separate preview with the local debug key. The production build is unchanged.

```bash
bash gradlew -PnativeBenchmark :app:assembleBenchmark :app:assembleBenchmarkAndroidTest
adb install -r app/build/outputs/apk/benchmark/app-benchmark.apk
adb install -r app/build/outputs/apk/androidTest/benchmark/app-benchmark-androidTest.apk
```

```bash
node scripts/native-perf.mjs --smoke
node scripts/native-perf.mjs --runs 3 --sec 10 --output native-perf.json
node scripts/native-perf.mjs --skip-boot --scenario pages --runs 3 --output native-pages.json
```

The smoke run completes preview setup, checks the transition to a wallpaper and back
including a reversal, taps the range card, saves and recalls a camera position, and
adjusts the ground shadow. It checks three different camera thumbnails without moving
the displayed vehicle and verifies the automatic and manual night modes. It taps
the three body markers, checks the simulated actions separately, then switches
the engine shortcut in both directions and reverses a transition. It checks
the stock wheel thumbnail, the default rim sizes and a repeated selection. It also
checks energy history, expands and collapses the trip map and tests pan and pinch
on an offline synthetic route. It opens the panels, tools, desktop editor and four trims.
The run uses the preview's settings and assumes the initial three saved camera views.
For the full benchmark use PHEV34 and the default three desktops without custom card destinations.
Use `--skip-boot` to measure interactions by themselves. To check return visits, open the preview,
rotate the car and run `node scripts/native-perf.mjs --only-boot --resume --output resume.json`.
This presses Home before stopping the preview so the Activity can save its frame.
The return test requires a focused preview on an emulator. The runner rejects missing samples.
On a return visit, the saved image covers the scene until the restored frame
is displayed. If the frame never arrives, the image expires after five seconds
of foreground time. Pausing preserves the remaining time for the next resume.
For a restored scene, `submittedMs` marks the first complete frame sent to Filament
and `matchedMs` marks the confirmed texture timestamp. Both use the same time
origin as `doneMs`. The three `FromBufferUs` fields measure the first texture
notification, the last one and the match relative to the confirmed buffer's
timestamp in microseconds. A notification may belong to an earlier frame and
produce a negative offset. These observations do not measure GPU time in isolation.

On API 26 and newer, the pages scenario records window timings with `FrameMetrics`.
Pass `--window-stats` to `native-perf.mjs` or `compare-android9.mjs` to collect these
timings for every native scenario. Use the same flag during offline verification.
`windowMs` includes the frame budget, sample count, missed callbacks, over-budget count
and p50, p90, p99 and maximum duration in milliseconds for each stage. Check `dropped`
before interpreting the percentiles. An idle window can have zero samples. The swap
stage includes waiting for a buffer. These timings describe the Android window and
cannot isolate the GPU cost of a Filament pass. `dumpsys gfxinfo` collects frame
deadline counters independently.

For a ten-second `panels` run with `--window-stats`, each `panelTrace` action
also reports samples, frames over budget and the stages of its single
slowest frame. The interval starts at the first Choreographer callback's
vsync and lasts 350 ms. Android's actual vsync timestamp places a frame
in the interval even when the metrics callback arrives late.
`windowMs.outsidePanels` counts all other frames. The intervals locate
delays in time, including unrelated work in the same window.
See [Android 9 measurements](../engineering/performance-android-9.md).

The separate lamp test takes eight full-resolution samples per direction and trim.
It checks the front of the GT and HEV for amber pixels on the intended side and
on both sides for hazards. To run it in isolation, use the preview test APK above.

```bash
adb shell am instrument -w -r -e scenarios lamps com.havalh6.viewer.nativepreview.test/com.havalh6.viewer.NativeBenchmark
```

Use `catalog` in place of `lamps` to load the 26 selectable rims and switch among
Dyad, Studio and an HDR environment. The same check also runs all 27 bundled
wheel files through the local importer, bypassing the profile cache. Its
`importProfiles` result compares the transform and hub measurements to the
build-time table. The times exclude file reads and GPU uploads. `wheelFormats`
compares installed GLB and single-file glTF models against the catalog at
21 inches and tests a deliberate depth change on compressed and plain meshes.
Use `hdr` to measure paint pixels with a fixed camera while
driving, after stopping and after switching back to Dyad. It also checks the
imported HDR control and the active preset after a failed read. The shader source, license
and reproducible generation steps are in [Animated paint reflections](../engineering/rendering-and-boot.md#animated-paint-reflections).

Additional independent scenarios use the same instrumentation command.
To run the [functional suite](../engineering/testing.md#native-coverage-and-limits)
on the installed preview, use `node scripts/native-checks.mjs --output checks.json`.

| Scenario | What it checks |
|---|---|
| `lighting` | Front and rear light placement, color and ground shadow response on all four trims |
| `textures` | Missing Filament image providers in the current process |
| `streak` / `streaktrims` | Blue horizontal streaks in the mask and final texture against an illuminated control, hidden lamps and lights off, on the current trim or all four |
| `streakperf` | Paired night orbits with the same low beams and alternating filter state. Use `-e runs 4 -e ms 5000 -e presentation true` for four pairs with layer history |
| `eventorbit` | Compare shade, tailgate and door event cameras with the picker at the same angles, distance and screen position. Verify priority, orbit, hold and return to the original view |
| `hotspots` | Camera shortcut preference, marker timeout, fade interruption, and touch targets for the roof, windows and tailgate |
| `rimmotion` | Local spoke contrast from both sides at 0, 6, 8, 10, 20 and 30 km/h and after stopping, on a stock PHEV 34 at 1920 × 720 |
| `tyres` | [Tyre size checks](../engineering/testing.md#tyre-size-checks) on the directly loaded GT, PHEV 34 and the GT after switching at 19, 20, 21 and 22 inches, then back to 19 |
| `gtwheels` | Compare the GT loaded directly with the GT after HEV. Check both tyre sidewalls and bound changes to the rest of the visible car. |
| `trimswap` | Cancel a GT switch while loading the HEV wheels, the GT body and the replacement rim. Repeat GT, HEV, PHEV 19 and PHEV 34 changes and animate the door and sunroof. Check frame progress, focus and texture errors. |
| `engine` | Engine marker position, layer changes, dissolve and rapid reversal at rest and during orbit |
| `commands` | Exercise all 39 routes from the original dashboard with Android controls and record the command names, order and payloads in memory |
| `status` | Pulsing seat belt and independent glass and shade controls |
| `statusconsole` | Three columns, four window controls, glass presets, pressure and temperature units, controls disabled without telemetry |
| `statusdemo` | Simulated doors cycling on a stationary vehicle, with real signals taking precedence |
| `statuswidget` | Lounge 2×2 summary, vehicle diagram, tire readings and footer actions |
| `rangewidget` | Five Range widget sizes, level fills, values and control routing |
| `popupframes` | Six focused panels on the Focus grid, transparent backdrop, motion in both directions, close, three width toggles and saved width |
| `desktopcamera` | Direct card destination, pausing before and during camera flight, X-ray after arrival and recovery of the unsaved angle after a rapid reversal |
| `orbitcamera` | Imported Focus camera against PHEV 34 geometry, restore with and without a callback, rejecting stale frames after a reload, orbit after preview cancellation, orbit radius, field of view, pausing on touch and resuming during inertia on the dashboard and beside the welcome panel |
| `bodyframes` | Save transparent full-size front, side, rear, detail and half-open door views for PHEV 34 and GT under `files/body-frames`. See [build comparison](../engineering/testing.md#comparing-two-builds-of-the-same-car). |
| `energypopup` | Consumption cards, tab and trip detail selection, history filters, reopening a selected trip or period and returning from settings |
| `navigation` | Maneuver strokes, distance, duration and arrival, cancellation and disconnected state in a simulated navigation session |
| `mediawidget` | Desktop gesture hit tests on cover, title and controls, simulated transport, player launch and notification access, cover and banner, lyrics with fading edges, progress and seek |
| `openings` | Blocked and unconfirmed openings, a window command, controls in the 3×1 widget, interrupted roof gestures and animated overlays. A read-only host checks that denied controls preserve reported values and never move the 3D roof |
| `appearance` | Swatch selection, restoring paint, wheel finish and tint, keeping steering when stopped |
| `fog` | Long press, rejecting taps outside the lenses and selecting the front and rear on each body GLB at 1920 × 720 |
| `cadence` | Android display callbacks and 3D frame counts at rest, in motion and after stopping |
| `damping` | Release after a 180 px drag, full travel to the expected angle and no new frames once settled |
| `motionpath` | Samples camera and moving parts on all four trims, including a 3:2 pinch and a separate 12× orthographic close-up on PHEV 34 |
| `wind` | HEV and GT mesh profiles and three distinct trails at 68 km/h, with controls at 39 km/h and at rest |
| `desktopswipe` | Checks partial drags, reversal, cancellation, short flings, two-finger release in either order, interrupted transitions and drag versus click on widgets, popup controls and editor thumbnails |
| `wallpaper` | Per-source wallpaper selections, daily rotation, restored settings, shortest slide, widget press and dimming, command overlap and canceled swipe in an isolated desktop |
| `map` | Fit, pan, pinch, canceled zoom, marker visibility, and camera preservation during expansion and stop filtering |
| `tripdemo` | All six Consumption widget sizes, chart and level placement, example trip, offline route, chart and map switch, scroll boundaries and a host that fails on recorder access. A separate in-memory SQLite fixture checks interruption, legacy route recovery and duplicate closes |
| `permissions` | With a grant missing, check that the visible prompt blocks taps on a control behind it, close it and verify the ten-second wait across a recheck |
| `pagination` | On the 1920 × 720 preview, tap outside the footer buttons, visit both neighbors and return to Focus |
| `vignette` | Tint on a simulated white body, falloff on both axes, corner color and the zero-strength case |
| `mediarail` | A non-launchable active player and the app picker for a completely idle media card with no saved default |
| `mediasession` | Two local Android session tokens, matching widget and rail controls for partial metadata, rail commands, artwork, seek while paused, progress while playing, handover, stale events and release |
| `projectionmedia` | Competing Android Auto, USB, CarPlay and local tracks. Local binders exercise transport targeting, reconnection, stale snapshots and queued callbacks. |
| `defaultapps` | Focus navigation and media defaults, pinned projection icons, edit-only selection, reopening, clearing one default and the idle rail path. Verifies both app grids at three split ratios and reopens them during their exit animation. |
| `editorgallery` | Favorite selection and removal, full and partially occupied boards, disabled entries, size icons and cancellation after choosing a cell |
| `graphs` | Graph sizing, visualizer controls, telemetry replacing demo data, regeneration, horizontal guides for all four ruler combinations and dragging the editor by its header |
| `openingtiming` | Simulated window and tailgate acknowledgements and a roof reversal with delayed signals. Commands stay in a recorder |
| `openingmotion` | Render 14 positions on each of four trims at 1920 × 720. Measure elapsed time, rendered frames and changed pixels for doors, mirrors, tailgate, windows, shade and sunroof |
| `gthatch` | Samples the upper silhouette from a fixed rear three-quarter camera as the GT hatch opens and closes |
| `driving` | Mode selection, shortcuts and leaving single-pedal mode |
| `powerart` | Motion in the energy diagram, engine charging, full charge, unsupported axles and malformed data. Saves paired frames under `power-motion` with `--snapshots`. |
| `powerwidgets` | Six sizes, chart placement, isolation of example history, generator and traction routes, stale flow and fresh pack readings. With `--snapshots`, `power-diagrams` contains nine offline SOC fixtures at 350 × 770. |
| `powerpacks` | Battery glow at 15%, 100% and zero, then regeneration at 60% on all four models. With `--snapshots`, the test saves six views per model in `pack-check`. |
| `ghostfallback` | Force a missing X-ray shell on HEV and GT, check body pixels and scene membership, then verify that leaving X-ray restores the original paint. |
| `settings` | Plate glyphs and formats, wheel diameter across trim changes, ride-height steps, camera slots, thumbnails and night mode. With `--snapshots`, four textures are saved in `plate-check`. |
| `catalog` | Wheel installation through Filament, comparing catalog, imported GLB and embedded glTF frames and hub depths, altered Draco nodes, plain triangle geometry, a missing buffer, superseded requests and environment selection. Invalid local GLB and HDR files must preserve saved choices. |
| `power3d` | Visible modules, isolated glow at 12.5% and 88% charge, charging at zero, traction, regeneration, generator motion and idle frames. Add `-e snapshots true` in the DEMO preview to save seven PNGs in its external `files/power-check` directory |
| `range` | Two five-second source changes on the stationary rail, real and projected distance per charge, trim comparison, and charging marker pixels in km and miles |
| `climate` | Four widget sizes, drags starting on buttons, SYNC, cancellation, single-command release, missing temperatures, ionizer pixels by theme and the wide panel's switch states and accessibility |

Use `widgets` on an empty Focus desktop to select the lower right cell,
add a one-cell climate widget, hold its heading, resize it into the opposite corner
and move it back to the right. With the vehicle shifted to make room, the test
checks that each marker overlaps a vehicle pixel and opens its own menu. A
horizontal swipe from the fan must change desktops without changing the fan
level or opening Climate. The test verifies the widget's ID and size, returns
to Focus and restores the empty layout on exit.

### Paired Android 9 measurements

For a like-for-like reference, unpack `git archive 8ddc460` in a separate directory.
In that copy's `app/build.gradle`, set `applicationIdSuffix ".webcomparison"` in
`buildTypes.release` and use `signingConfig signingConfigs.debug` there. Keep the
original namespace. Place the same asset bundle in its `assets` directory and build
with `bash gradlew :app:assembleRelease`. Check that the reference package is
`com.havalh6.viewer.webcomparison` before installing it on the dedicated emulator.
Use the benchmark variant from this branch for the native side.

Choose PHEV 34, the Focus desktop and default card destinations on both. Keep the
native app in front with the model visible. Use an API 28 emulator at 1920×720,
160 dpi, four virtual CPUs and one WebView renderer. Close other WebView apps.
With Node 22 or newer, run from the native checkout with a fresh output directory.

```bash
node scripts/compare-android9.mjs --runs 3 --output app/build/android9-comparison
node scripts/compare-android9.mjs --runs 3 --output app/build/android9-comparison --verify
```

The first command sends the native app to the background to save its current frame.
It alternates complete web and native runs, with a process restart for each one,
and saves one JSON per build and round. Each run takes about two minutes. The second
command validates existing JSON without using the emulator. Both commands print
the median startup times, model speedup and a table by scenario. The table sums
the Android frame counters and uses medians for rates, memory and action latency.
The web arm measures
`__diag(10000)` over CDP at DPR 1, adding CPU and PSS for the app and its renderer.
The native arm uses the instrumentation described above.

Add `--presentation` to both comparison commands to include SurfaceFlinger data.
It also works on `scripts/native-perf.mjs --skip-boot --scenario drive`.
On the API 28 emulator the collector reads the main activity's `#0` layer after
each continuous-motion window. It samples the final two seconds of the rolling
history and counts distinct presentation timestamps. Zero entries and pending
fences are excluded. The rate covers the whole window surface, including any
other dashboard changes composited with the car. Compare it with the separate
ten-second 3D rate. A missing layer or stale history fails the measurement.

For a ten-second native `panels` run the surface is often idle between
animations. The runner samples each action separately and stores the gap
and first presentation times in `panelTrace`. See the
[panel timing procedure](../engineering/testing.md) for rotating the order
and comparing presentation times with window frame counts.

On Android 9 the WebView and native runners also sample the DispSync period
immediately before and after the timed interval. The JSON fields `syncStartNs`
and `syncEndNs` are the scheduler estimates in nanoseconds. The summary gives
their reciprocals in Hz. They can differ from the nominal `periodNs` in layer
history. Two equal readings cannot exclude a change within the interval.

For a manual check, hold an empty margin to open the desktop editor. Add and move widgets,
reorder the rail, and swipe between desktops. Enable the camera shortcut and tap
the car. Verify that the shortcut appears in a free column, stays through the marker
fade and disappears after ten seconds plus 350 ms. Change the trim and wallpaper,
then restart the launcher to check persistence.

## Browser preview

Serve the repository locally with a static HTTP server and open `/?nosplash=1&debug=1`
in a desktop browser. This runs the retained React and three.js reference. Browser tests
and Chrome DevTools measurements apply only to that version and earlier WebView APKs.

## Freeform popups (emulator)

Stock Android emulators often have freeform disabled, so app launches ignore
windowing-mode options and open fullscreen. Enable once per AVD:

```powershell
adb shell settings put global enable_freeform_support 1
adb shell settings put global force_resizable_activities 1
```

Then relaunch the viewer and tap an app icon — it should float over the launcher.
On the Haval MMI, freeform is typically already available from the OEM.

Maps / browser / generic apps open in the **left** freeform slot. Spotify, YouTube
Music, Deezer, and similar music apps open in the **right** slot. Re-tapping the
same music icon closes that window and restores the idle now-playing card.

## Now playing (notification listener)

The idle media card reads the active `MediaSession` via a notification listener
(session watch runs inside `MediaNotificationListener`). Without that access the
column shows “ENABLE MEDIA ACCESS”; music apps still launch into the
right slot.

The parallel launcher uses its installed label in the permission prompt.
Select **Impulse Home Nativo** for notification access. Its listener is
`com.havalh6.impulsenative/com.havalh6.viewer.MediaNotificationListener`.
If location access was enabled in Android settings, returning to the app
also refreshes the navigation card. Revoking notification access clears
the media session until access returns.

For an authorized adb setup of the installed parallel launcher, run
`node scripts/native-media-access.mjs --serial SERIAL --notification-listener`.
Add `--record-audio` only when audio capture is wanted. The script checks
the launcher component for the current user and adds only the requested
permissions. It leaves the original launcher and other listeners alone.

For the original launcher, `scripts/deploy-car.ps1` re-asserts the grant on every deploy
(`Grant-CarMediaAccess`), so normally there is nothing to do. Do it by hand only
when installing some other way:

```powershell
adb shell cmd notification allow_listener com.havalh6.viewer/com.havalh6.viewer.MediaNotificationListener
```

**The grant is keyed on the component and an uninstall drops it**, and
`Install-CarApk` uninstalls whenever the signature does not match. That is the
whole failure mode behind “the media widget stopped showing anything”: MediaCenter
still covers Android Auto and USB, so Android Auto keeps working while every app
with a real `MediaSession` — YouTube, Spotify, a browser — goes blank. Check it
with:

```bash
adb shell settings get secure enabled_notification_listeners
```

The viewer's component has to appear in that colon-separated list. A live
session shows `controllers: 2` (the app plus the viewer) under
`adb shell dumpsys media_session`.

Once first-run setup is done, the Portuguese prompt explains the uses of each
missing grant for location, storage and notification access. The gradient over the
dashboard absorbs touches outside the dialog. The text scrolls
when space is tight and the close button stays in place. × closes it for 10
seconds. It returns on its own if anything is still missing. Permitir asks
for location and storage first. When those are
granted, the same button opens notification access. Denying, or leaving that
screen, brings the prompt back. A permanent denial of location
or storage opens the app's permission screen, because the system dialog will
not. `test-runtime-permissions.mjs`.

Then reopen the viewer. Transport buttons (prev / play-pause / next) talk to the
session’s `MediaController`.

Opening **CONFIG** (top-right) hides the media rail and dismisses any right-slot
music app; closing CONFIG restores the idle rail.

### Projection audio never has a MediaSession

Android Auto and CarPlay play through the projection stack, which registers no
`MediaSession` at all — the notification listener sees nothing while either is
playing. Both are read straight off the head unit's own binders instead
(transaction ids and parcel layouts mirror Haval Impulse, which drives the same
services):

| Source | Class | Service | How |
|---|---|---|---|
| Android Auto, USB | `MediaCenterSource` | `com.beantechs.mediacenter` | poll `getCurrentSource`, then media info + play state for source `402` (AA) or `2` (USB) |
| CarPlay | `CarPlaySource` | `com.ts.carplay` | register a now-playing callback binder; artwork arrives as raw JPEG bytes |

`MediaProjectionTracks` compares the latest projection tracks with the
selected Android session. Playback has priority. Ties favor CarPlay, then
MediaCenter, then Android. A blank CarPlay update starts a timer for the
remainder of four seconds since the last valid track. A replacement cancels
the timer. A service disconnect clears the track immediately.

CarPlay uses HID over iAP for transport. MediaCenter handles play and pause
by source and uses media keys to skip. Android transport goes to the selected
`MediaController`, including paired button events for toggle-only players.
Queued transport actions also check the playback session or projection
connection. Matching artist and track names alone cannot authorize a new
player to receive a tap intended for the previous one.

### Cover art resolution

Bitmaps sent inside `MediaMetadata` are capped at 320dp by the framework, which
on this 160dpi unit means 320px stretched across a ~620px card. So art is taken
from the highest-resolution source available: an art *URI* is decoded locally
(uncapped) and wins over the parceled bitmap, and the encode cap is 720px.

The YouTube app is a special case — it publishes **no** artwork: no bitmap, no
art URI, not even a video id (`TITLE`, `ARTIST`, `ALBUM_ARTIST`, `DURATION` and
two video-size keys, and `largeIcon=null` on the notification). Its title is
exact, so the video is looked up by name and the `i.ytimg.com` thumbnail is used
— one request per track, cached, tried maxres → hq720 → hq → mq.

### Logging

The head unit sets `persist.log.tag=WARN`, so **`Log.i` never reaches logcat**.
Media diagnostics use `Log.w` for that reason. To see everything for a session:

```powershell
adb shell setprop log.tag.H6Media DEBUG
```

## Runtime design

- `MainActivity` owns window geometry, the dock, Impulse, media, permission requests and
  Android task handling. `NativeHome` coordinates the scene, desktop, focused panels and
  app lifecycle. Popup bounds are window-relative pixels below the header and above the dock.
- The dashboard opens directly on launch. The first run still offers vehicle selection.
  When the user leaves, `NativeSceneView` captures the transparent car surface and the
  camera pose of its displayed frame. `NativeResumeCache` writes a single record on a
  worker in the app's private cache. The record does not include other apps or dashboard
  widgets. The vehicle itself may show the configured plate and status at the time of capture.
  Capture skips an unfinished X-ray dissolve or a fading desktop to avoid saving
  an intermediate image under the next scene's key.
  When a drag or pinch is interrupted, the saved pose follows the last
  complete frame on screen. A camera update still waiting for presentation
  cannot replace the pose associated with that image.
  Pausing during a desktop camera move preserves its destination. The move
  resumes before X-ray appears. Saving numeric options such as wheel diameter
  as `20` instead of `20.0` keeps the cache valid. Text such as plate numbers
  retains its exact spelling.
- On process restart the cache can decode the image while the dashboard is built.
  `NativeLaunchState` checks framing, desktop, appearance, dimensions and app version.
  Before showing the image the launcher rechecks that signature and discards the
  early result if another Activity saved a more recent pose. A valid cached
  frame stays over the scene until the renderer presents
  the restored view. The callback rechecks that the scene is running and
  the texture still belongs to that restore request. A pause or surface
  replacement before the callback leaves the photo in place until a
  matching frame is available. The dashboard and current telemetry run
  independently. If the cache
  is absent or invalid, the normal camera animation runs. An abrupt process kill can skip
  the pause callback or interrupt a write. Android can evict the cache at any time.
- `NativeSceneView` owns a transparent `TextureView` and a renderer thread. Filament
  renders the GLB and HDR lighting through OpenGL. A worker reads assets, while the
  renderer owns the engine, gltfio resources, camera and frame scheduling. Motion and
  animations request frames. A static car can leave its last frame on screen.
- `NativeDesktopView` draws a 6×2 widget board. `NativeDesktopEditor`, `NativeControls`
  and `NativePanels` expose the configuration screens, vehicle preview and dashboard.
  See [UI surfaces](ui-surfaces.md).
- On first run, dragging beside the setup panel rotates the car. Holding a finger
  pauses the welcome orbit. Releasing it resumes rotation without opening vehicle controls.
  The first-run screen holds a confirmation while the chosen trim loads. Only the
  latest successful model request can save a new trim. A failed load clears the
  pending confirmation so the driver can retry or choose another trim.
  Focusing the plate moves the editor above the keyboard and hides the model,
  colour and confirmation controls until the user presses Done or Back.
- The native editor and the 3D model use the same FE-Mittelschrift plate glyphs.
  Empty input leaves a blank plate. The separate visibility toggle preserves
  the text. RGB previews update the scene without writing preferences. Applying
  commits the colour, and dismissing restores the saved appearance.
- Imported wheels and lighting use the file picker's temporary read grant during
  loading. The app requests continued access and saves the selection only after
  Filament installs the asset. A failed or superseded request leaves the previous
  choice intact. If a saved wheel is unavailable on cold start, the renderer can
  use the factory wheels and retry the saved choice on a later load.
- Offline assets cover the scene, wheels, lighting and artwork. Network features include album covers,
  map tiles, weather and wallpaper sources. Forecast and air quality requests use
  rounded coordinates from the local place provider. Each response has its own
  expiry and can update the UI independently. DEMO uses simulated weather.

`adb logcat -s H6Native` shows model readiness, dashboard reveal and camera completion.
The instrumentation-only benchmark reports frame intervals, submission times, Android
frame counters, CPU and memory. It has no exported measurement receiver.

## Car telemetry

```text
Impulse telemetry publisher
  → broadcast {key, value}
  → MainActivity.telemetryReceiver
  → TelemetryBatch
  → NativeHome.setSignal
  → desktop, panels, controls and NativeSceneView
```

The first signal schedules one drain on the main looper. The FIFO preserves every edge,
including repeated keys and arbitrary string values. `TelemetryBatchTest` checks ordering,
synchronous echoes, place updates and cancellation during destruction. The renderer
receives typed commands and vehicle signals directly. Only emulator sessions enable the
DEMO control path.

Two broadcast actions are accepted, because the havalshisuku source trees differ
on which one they send and both carry identical `key`/`value` string extras:

| Action | Sent by |
| --- | --- |
| `com.haval.vehicle.EVENT_CHANGED` | `haval-app-tool-multimidia` (`dispatchTelemetryOnly`) |
| `br.com.redesurftank.havalshisuku.CAR_DATA_UPDATE` | `haval-app-tool-multimidia-h6-3d` (`TelemetryPublisher`) |

Registering only one of them is silent failure — nothing arrives and the model
never moves. The per-key `android.intent.haval.*` broadcasts are **not** usable
here: they are `setPackage()`-scoped to havalshisuku itself.

### Vehicle commands (viewer → Impulse)

The viewer sends each request to the Impulse package. The bridge checks the
allowlist, the current session and the companion's availability before sending.
Both user command actions carry `Intent.FLAG_RECEIVER_FOREGROUND` so the
Android 9 background broadcast queue cannot hold them behind package updates.
The snapshot request stays on the normal queue. A successful send does
not acknowledge physical movement. Only vehicle telemetry can do that.
The original contract has 21 body commands and 29 writable keys. The
[Android controls test](../engineering/testing.md) records 39 distinct routes.
The other 11 are available only through the API.

For the side-by-side installation, the launcher first verifies the companion's
capability and signing identity. It then queries the two actions independently,
scoped to the companion package. Each action needs exactly one enabled,
exported receiver. If the receiver requires a sender permission, the launcher
must hold it. With only one accessible receiver, the other channel stays unavailable.
Tapping a control on the unavailable channel shows a notice and leaves no
pending vehicle request. The launcher subscribes to package events before
the first query and caches the result and receiver names. A package update
or change to a command receiver invalidates the session even if both channels
are available again by the time Android delivers the event. An unrelated
component change with unchanged access keeps the session. On invalidation,
the launcher discards queued requests, pending adjustments and stale readings,
releases the climate popup and requests fresh state. On resume, a different
receiver class also starts a new session even if both permissions still work.
The driving panel discards taps on choices drawn for the previous session.
The scene drops old speed samples, brake and gear signals, reported lights
and power readings. It keeps manual previews and the last visible geometry
until the new service reports positions. Unknown speed does not establish
that the vehicle is parked.

Activity destruction also drops queued commands and cancels both delayed
snapshot requests. Commands already sent cannot be recalled. The original
launcher retains its existing registration path.

| Action | Extras | Meaning |
| --- | --- | --- |
| `br.com.redesurftank.havalshisuku.ACTION_VEHICLE_COMMAND` | `caller`, `command`, optional `value` | Viewer → Impulse body-control request |
| `br.com.redesurftank.havalshisuku.ACTION_UPDATE_CAR_DATA` | `caller`, `key`, `value` | Driving, climate, comfort and two Impulse preferences |

`command` may be one of these value-less actions:

- `open_windows`, `close_windows`, `open_sunroof`, `close_sunroof`, `open_curtain`, `close_curtain`
- `toggle_window_fl`, `toggle_window_fr`, `toggle_window_rl`, `toggle_window_rr`, `toggle_trunk`
- API only — `toggle_windows`, `toggle_sunroof`, `toggle_curtain`, `toggle_doors_all`, `toggle_door_fl`, `toggle_door_fr`, `toggle_door_rl`, `toggle_door_rr`

The other three API-only routes are `car.hvac.heating_enable`,
`car.ev_setting.power_reserve_config` and `car.ev_setting.charge_soc_target_config`.
In Aberturas, the vehicle controls for windows, roof and shade are separate
from the 3D simulation. The combined simulation button changes the model
locally. Use the dedicated roof and shade control for the paired vehicle action.
Both readings must be available.

The paired button in Settings treats any positive opening as open and
sends the sunroof command before the shade command. Status sends the
shade first and treats levels through 2% as closed. Both use the current
slider preview during a drag, then the pending request until confirmation.
While a drag is active, a partial reading must not shorten the travel
timeout for a level already previewed. Each slider keeps its own starting
level until the gesture or the protection interval ends.
On expiry, a roof or shade request without a fresh reading shows
`SEM CONFIRMAÇÃO`. The requested direction still allows the user to
reverse the action. An explicit reading, even if it repeats the old
value, lets the control return to the reported position after the timeout.
Neither case writes the requested position into vehicle telemetry.
The Status diagram and legacy tire and roof shortcuts open the local
console even when the rail card has a desktop destination.

The window controls remember the action visible at touch-down. They check
the direction and the current vehicle session again at release and when
Android delivers the click. A change from open to closed during a press
cancels a toggle. A partial opening and a full opening both offer Close.
The dedicated Open All and Close All buttons have fixed directions.
Keyboard and accessibility clicks use the displayed action and current
telemetry without requiring a preceding touch.

The climate rail card opens its panel or assigned desktop. Only the
separate legacy power shortcut toggles climate directly. Dismissing the
panel cancels a deferred automatic opening. Automatic requests during a
desktop slide and for 1.2 seconds afterward are ignored.

The climate switches remember the action displayed when a press begins.
Incoming climate readings reach the command state before the next repaint.
If the action has changed by release or click delivery, the switch drops
that press. With climate off, pressing A/C starts the system even if the
last reported A/C bit was already on.

For the 20 climate and comfort settings, the viewer follows the original
`_climWatchConfirm` timer. Fan and temperature gestures can first spend
320 ms coalescing into one value. The confirmation clock starts at dispatch.
If telemetry still disagrees after two seconds, the viewer may send the
same absolute value once more. The request expires four seconds after
the first send. For cabin temperatures a difference below 0.05 °C counts
as confirmation. Body commands and driving settings never use this retry.
With SYNC enabled, the driver's confirmed temperature establishes the
passenger baseline until a separate passenger reading arrives. In the
driving panel the recovery level saved before entering one-pedal mode
survives an unconfirmed exit. A second manual exit can restore it again.
Confirmation that one-pedal mode is off or a session change clears it.

Before retrying, the viewer checks that it is in the foreground, has live
climate data and can still write through the same session. A newer gesture
supersedes the old retry. Pausing cancels staged edits and retries while
allowing telemetry to settle requests already sent. DEMO never broadcasts.
Starting a drag also cancels an unsent tap on that control. For a temperature
of −1 with climate off, the wheel adds its displacement before clamping
to the configured range. Step buttons start from the minimum instead.

For precise roof controls it may instead be `set_sunroof_level` or
`set_curtain_level`, with `value` as an integer from `0` through `100`. The
viewer debounces drag updates but flushes the final value on release. Impulse
should perform its normal safety/interlock checks, then publish the resulting
status through the usual telemetry path; that telemetry is the authoritative
state for the renderer.

### Freeform task ids (keeping popups on top)

The MMI is Android 9, where freeform windows are ordinary stacks in one z-list:
tapping the viewer focuses its stack and buries the popup. The viewer re-raises
the popup with `moveTaskToFront`, which its `REORDER_TASKS` permission allows —
but it cannot *discover* a foreign task id (`getRunningTasks` filters other apps
out, and `registerTaskStackListener` is denied without `MANAGE_ACTIVITY_STACKS`).
Haval Impulse has that reach via Shizuku and resolves the id on request:

| Action | Direction | Extras |
| --- | --- | --- |
| `…havalshisuku.ACTION_RESOLVE_TASK` | viewer → Impulse | `package`, `slot` |
| `…havalshisuku.ACTION_TASK_RESOLVED` | Impulse → viewer | `package`, `slot`, `taskId` |

Both are `setPackage()`-addressed to the *other* app, so they reach manifest and
runtime receivers under Android 8+ background limits. One lookup per popup
launch (and per failed raise) — never per tap: Impulse resolves it by parsing
`am stack list` through a Shizuku shell round trip (~150-200 ms), and hammering
that starves `shizuku_server`'s heap. The per-tap path stays in-process.

Without Impulse the viewer still works: `raiseOverlayTask` falls back to
re-starting the activity with `REORDER_TO_FRONT | NO_ANIMATION`, which restores
the window with a visible blink.

Keys are `CarConstants` values and every value arrives as a **string**. The bus
caches every key it sees; the viewer consumes only the ones in `CAR_SIGNALS`
(top of the `data-dc-script` block in `index.html`):

| Viewer effect | Car key |
| --- | --- |
| Doors + trunk | `car.basic.door_status` |
| Sunroof | `car.basic.sunroof_status` |
| Sunshade / curtain | `car.basic.sunshade_status` |
| Speed | `car.basic.vehicle_speed` |
| Steering (road wheels) | `car.basic.steering_wheel_angle` |
| Low beam (`headlight`) | `car.basic.low_beam_light_status` |
| High beam | `car.basic.high_beam_light_status` |
| Position / clearance lamps | **UNRESOLVED** — see below |
| Front / rear fog | `car.basic.front_fog_light_status`, `car.basic.rear_fog_light_status` |
| Hazard | `car.basic.hazard_light_status` |
| Turn L / R | `car.basic.left_turn_light_status`, `car.basic.right_turn_light_status` |
| Day/Night Auto | `car.basic.low_beam_light_status` and `car.basic.high_beam_light_status` |

### Value encodings

`car.basic.door_status` is **not** an integer bitmask. It is a brace-wrapped
per-door vector, captured off the car:

```text
{1,0,0,0,0,0}   driver door open
{0,0,0,0,0,0}   everything shut
```

`CAR_DOOR_SLOTS` maps opening → index:

| Slot | Opening | Status |
| --- | --- | --- |
| 0 | driver / front-left | **verified** |
| 1-3 | fr, rl, rr | assumed, conventional order |
| 4 | unidentified (likely bonnet) | nothing mapped to it |
| 5 | tailgate | **verified** |

Slot values are **not all binary**. The powered tailgate reports travel states —
a full open/close cycle was captured as `-1 → 3 → 1 → 5 → 4 → -1 → 0`. The
decoder therefore reads any positive value as "not shut", `0` as shut, and any
negative value as unknown (the mesh is left where it is rather than guessing).

`_applyCarDoors` also accepts a plain integer bitmask as a fallback, and
`_carBool` unwraps the same brace shape, since some keys are scalars
(`car.ipk_light.door_warning` → `1`) and others are vectors.

`car.basic.vehicle_speed` is still assumed to be km/h — unconfirmed, the car has
not moved during testing.

### Sunroof is tilt + slide, not one axis

`getSkylightLevel()` reported **200 with the lid merely tilted** (raised at the
rear edge, not slid back), confirmed on the car. Scaling that linearly showed a
vent as fully open. `_applySunroofTransform` already models both phases — below
ratio 0.25 it lifts with no rearward slide, above it slides — so tilt maps onto
that lift point:

| Value | Meaning | Viewer |
| --- | --- | --- |
| `0` | shut | 0% |
| `200` | tilted / vented (**confirmed**) | 25% — lift only |
| `1-100` | slide position (**assumed**) | 25-100% |

The slide range still needs a full open sweep to confirm.

### Headlamp display

The native preview follows the same composite rule as the browser. The
displayed high beam requires low beam. Turning low beam off clears both,
while position lamps and READY remain independent. The automatic theme
also considers raw beam signals. These rules apply to the visualization.

### Position lamps: the car exposes no AUTO-mode state

Established by capturing every signal the vehicle service pushed to every app
while cycling the stalk OFF -> position -> AUTO -> low beam -> AUTO. In that
whole window exactly **two** light keys moved, and nothing else:

| Key | Behaviour |
| --- | --- |
| `car.drive.setting.outline_lamps_state` | `1` while the stalk is on position, else `0` |
| `car.basic.low_beam_light_status` | `1` while the stalk is on low beam, else `0` |

Both read `0` on AUTO — even with the lamps visibly lit. `outline_lamps_state`
is the **stalk selection**, not lamp output, which is exactly why manual modes
looked right and AUTO did not.

Ruled out along the way:

- `car.basic.low_light_status` and `car.basic.head_light_status` — in
  `DEFAULT_KEYS`, but the vehicle returns empty for both, so `dispatchAllData`
  skips them. Dead on this car.
- `car.ipk_light.*` cluster tell-tales — no position-lamp indicator exists.

So the viewer derives what it can: position lamps are physically always lit when
a beam is on, giving

```text
position = stalk-selected OR low beam OR high beam
```

This is correct for every manual position and for AUTO at night. **AUTO in
daylight is not solvable from the available signals** — the lit lamps are most
likely DRLs, which are not published at all.

Untried next step, if it matters enough: add `CAR_CONFIGURE_AUTO_HEADLIGHT`,
`CAR_CONFIGURE_LIGHT_AUTO_SWITCH_SYSTEM`, `CAR_CONFIGURE_COMB_FRONT_LIGHT_SRC`
and `CAR_CONFIGURE_PARKING_LIGHT` to `DEFAULT_KEYS` and re-snapshot. They are
`configure.*` keys so they may only report the setting, but one of them might
expose the AUTO output. Needs a havalshisuku rebuild.

`car.basic.steering_wheel_angle` is the **steering wheel** angle (roughly +/-500
deg lock to lock), while the viewer's `wheelAngle` is the **road wheel** angle,
capped at +/-35. `CAR_STEERING_RATIO` (14.3) converts between them and is
UNCALIBRATED: turn the wheel to full lock with `?cartrace` on, read the peak
value, and set the ratio to peak/35. Sub-degree changes are ignored so a live bus
cannot re-run the wheel transform every frame.

### Reading raw values off the car

Debug builds log every incoming broadcast before any decoding:

```powershell
adb -s <device> logcat -s H6Viewer | Select-String CarSignal
```

> **This ROM silently drops `Log.i` for this app.** Zero info-level lines ever
> reach logcat, while `Log.w` and `Log.e` come through — which is why the capture
> line uses `Log.w`. If a native log seems to vanish, check its level before
> assuming the code did not run.

`?cartrace` on the viewer URL adds the JS-side view of the same stream (which
signals the router actually matched), useful when a key arrives but nothing moves.

Injecting a signal by hand, to test without the car changing state:

```bash
adb -s <device> shell "am broadcast -a com.haval.vehicle.EVENT_CHANGED --es key car.basic.door_status --es value '{1,0,0,0,0,0}'"
```

### The position / DRL lamp has no published signal

Verified exhaustively, not inferred. The front position lamp was observed
**physically lit** in four different vehicle states:

| State | `driving_ready` | `hvac.power_mode` | charging | stalk |
| --- | --- | --- | --- | --- |
| morning, AUTO | 1 | 1 | no | AUTO |
| midday, settling | 0 | 0 | no | AUTO |
| charging | 0 | 0 | yes | AUTO |
| OFF mode | 0 | 0 | yes | OFF |

In **all four**, every published light key read `0` — `low_beam`, `high_beam`,
`front_fog`, `rear_fog`, `hazard`, both turn keys, and
`car.drive.setting.outline_lamps_state`. `driving_ready_state` took both values
with the lamp lit, so it is not a proxy (a rule based on it was tried and
reverted — see `CAR_DRL_FOLLOWS_READY`). Charging is not a trigger either.

`car.basic.low_light_status` and `car.basic.head_light_status` are subscribed but
the vehicle returns **empty** for both, so `dispatchAllData` skips them — they are
dead on this car despite looking like the obvious candidates.

**Open lead:** `car.configure.comb_front_light_src` reads `3` (an enum, not a
flag) while the lamps are lit — the only non-zero light-ish signal found. It
needs a stalk cycle to confirm it tracks lamp output before anything is wired to
it. Subscribed as of this change, along with `auto_headlight` (reads 1, just the
feature toggle), `light_auto_switch_system` and `configure.parking_light` (both 0).

What the viewer does today: `position = stalk-selected OR low beam OR high beam`.
Correct in manual modes, misses AUTO/OFF where the lamps run with no signal.

### There is no brake-pedal signal

`CarConstants` has no brake-pedal key. The full candidate list:

| Key | Meaning | Verdict |
| --- | --- | --- |
| `car.basic.hand_brake_status` | parking brake | does not light brake lamps |
| `car.ipk_light.braking_system_indicator` | brake fault tell-tale | unrelated |
| `car.ipk_light.brake_energe_recycle` | regen tell-tale | indirect |
| `car.intelligent_driving_info.hazard_brake_state` | AEB | rare edge case |
| `car.ev_info.energy_recovery_info` | regen level (float, e.g. `0.34`) | closest proxy, now subscribed |

The viewer's `brake` light group therefore has no direct car source. The
recommended approach is to **derive it from deceleration** of the already-reliable
`car.basic.vehicle_speed`, with a short hold so it cannot strobe on sensor noise.
That matches what a brake lamp physically signifies and also covers strong regen,
which must legally light the lamps above ~1.3 m/s². Limitations: it cannot see
the pedal pressed while stationary, and it can only be calibrated while driving.

### Cold start needs a snapshot

The event stream is **change-only**. The viewer starts long after havalshisuku,
so a car parked with its lights on looks identical to one with them off — no
event ever fires for state that settled before launch. This was the "status at
startup" bug.

The viewer requests current readings from `ServiceManager.dispatchAllData()`
through a package-directed broadcast.

| Action | Direction |
| --- | --- |
| `com.haval.vehicle.REQUEST_SNAPSHOT` | viewer -> havalshisuku |

`MainActivity` fires it on startup plus two retries (4 s, 15 s) because
havalshisuku may still be coming up. The request is `setPackage()`-addressed to
havalshisuku. It only reads: `dispatchAllData()` publishes through
`dispatchTelemetryOnly`, which broadcasts and caches but never actuates hardware.

The installed Companion must support the request. A missing background
handler or disconnected service leaves it unanswered. A later request can
populate the dashboard after the service connects. Null and empty vehicle
readings are skipped. A request log in the launcher alone does not establish
that the Companion responded.

### Trunk opening angle is not available

There is no tailgate position or angle key anywhere in `CarConstants` — the only
tailgate signal is slot 5 of `door_status`, and it is a state enum, not a
percentage. So the viewer cannot mirror a partially-raised tailgate; it animates
its own open/close sweep toward fully-open or fully-shut. The travel states
(`3` opening, `4` closing) do tell us motion is happening, which is why they are
treated as "not shut" rather than ignored.

### There is no trunk key

`CarConstants` has no trunk/tailgate state key — `car.comfort_setting.auto_open_back_door`
is a setting, not a state. The tailgate rides in the `door_status` vector, which
is why six slots cover four doors. Both launchers read the sixth entry
(`CAR_DOOR_SLOTS.trunk`, zero-based index 5). The native scene stores the
result in its own opening array at `NativeSceneState.TRUNK` (index 4).

### Publisher gaps: sunroof, sunshade, `isNight`

`ServiceManager.DEFAULT_KEYS` in `haval-app-tool-multimidia` subscribes
`door_status`, `vehicle_speed` and all the `*_light_status` keys, so those flow
as soon as the actions match. Three signals do not:

- **`CAR_BASIC_SUNROOF_STATUS` / `CAR_BASIC_SUNSHADE_STATUS`** were absent from
  `DEFAULT_KEYS`, so havalshisuku never registered for them and the car service
  never sent them. Both are now added there (read-only: nothing in
  `OnDataChanged` branches on either key, and the `autoOpenSunroofCurtain`
  actuation is gated by startup flags plus a time/temperature window, not by
  these signals). **Requires a havalshisuku rebuild + install to take effect.**
- **`isNight`** exists only as a private extra on `AutoBrightnessManager`'s own
  alarm intent (`AutoBrightnessManager.kt:283,300`) and never reaches
  `dispatchTelemetryOnly`. The scene uses the two beam signals instead.

The roof and shade decoders accept injected signals for testing while the publisher is unavailable.

### Cold start

The [snapshot requests](#cold-start-needs-a-snapshot) can return partial
data. `MainActivity` caches received values and replays them when mounting
the dashboard. An unchanged signal that has never been published during
this session may remain unknown. Live telemetry takes priority over stored
simulation values, which are restored only in DEMO mode.

## Time mode (Day / Night / Auto)

The viewer stores `timeMode` as `day`, `night` or `auto`.

- **Day / Night** force the scene lighting locally.
- **Auto** uses night lighting while either the low or high beam is active. The viewer
  keeps tracking the lamps in manual mode, so returning to Auto immediately reflects
  their current state. DEMO uses the simulated lamps.

**Save** on the launcher and **Salvar vista** in the camera panel both remember the
displayed angle, zoom and pan for this desktop. The six camera slots are shared by
all desktops. Saving or deleting a slot leaves the desktop camera unchanged. Their
thumbnails render one at a time into a separate target while the camera panel is open.
The field of view is global. The temporary image used on restart also remembers the
exact screen framing, which can change independently of the saved desktop view.

The Android desktop store uses private `h6_native_desktops` preferences. On the first
in-place upgrade, a background reader checks the previous installation's own Chromium
DOM storage for an allowlist of `h6_` keys under the appassets origin. It reads the live
manifest, tables and journal with checksum and size limits. The old files remain untouched.
A valid native snapshot takes precedence on later launches. With storage permission,
`PersistBackup` can fill missing desktop settings from the shared backup. When storage
access arrives through the permission dialog or the app settings screen, a pending
desktop import recreates the activity and keeps the trip recorder running. This also
works when the local trip database already exists. If the initial trip restore still
needs to read `trips.db` or `trips.db.bak`, the launcher restarts the process so the
recorder can merge the files before opening its database. The storage worker checks
for both files again before enabling backups after a late grant. Third-party content
URIs still depend on the permissions granted by the Android document provider.

An isolated upgrade check on Android 9 installed a debug build from `8ddc460` and
wrote synthetic settings to the WebView origin, using a static resource on that origin
to avoid an automatic save from the viewer. Installing the native debug APK with
`adb install -r` under the same disposable package name preserved the active desktop,
its Unicode name, graph layout, camera preset and custom camera, units, body color,
trim and plate visibility. The check read back the native preference file after
two separate process starts. It did not exercise cloud restore or external URI grants.

## GWM hub

The GWM tile on the launcher strip opens one card the size of a bottom-left 2×1
on the 6×2 widget board: two columns of the lower row, the same gap the page
uses between widgets. Five actions sit in that card. The top row is Início,
Energia and Reiniciar; the bottom row is Sistema and Veículo.

| Tile | Opens |
| --- | --- |
| Início | `com.beantechs.applist` |
| Energia | `com.beantechs.energyassistant` |
| Reiniciar | `/system/bin/reboot` through Shizuku |
| Sistema | `com.beantechs.settings` |
| Veículo | `com.beantechs.vehiclecenter` |

Shizuku asks for its grant the first time Reiniciar is tapped. The shell
command itself runs in a Shizuku user service (`GwmRebootService`), as
whichever user started Shizuku. On the MMI that user is root
(`shizuku_server` runs as uid 0, measured 2026-10-25).

The same service has `shareFile`, for the trip export's ENVIAR POR BLUETOOTH.
The MMI ships `com.android.bluetooth/.opp.BluetoothOppLauncherActivity`
unexported ("not exported from uid 1002"), so an app cannot start it, but
Shizuku's user can. `shareFile` runs `am start` with the zip as a `file://`
stream. It takes no shell and checks both arguments: a component name, and an
export zip under `exports/` in the installed package's backup directory. Whichever of the two
features is used first asks for the grant (`callGwmService`). The user
service's `version` is 2, so Shizuku replaces a copy still running the old
code. The client library declares minSdk
24; the shell stays at 23 and overrides that, because the call only happens on
the Android 9 head unit. The × on the card closes it, and so does a tap outside
the card. `com.beantechs.launcher` (the OEM home) is not a hub destination and
stays off the scrolling app row.

## Default home selection

The viewer does not offer a control for this. Impulse configures the default
home screen. The Activity still declares `MAIN`, `HOME` and `DEFAULT`.
