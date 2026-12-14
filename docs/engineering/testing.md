# Testing

The test base of this repository and how to run it.

## The test base

Run `npm ci` on a fresh checkout. The image comparison tests use `sharp`
even when the private model bundle is unavailable.

| Layer | Run it with | What it covers |
|---|---|---|
| Node contract tests | `node scripts/run-tests.mjs` | Card, widget and popup contracts plus pure logic for energy, maps, power, clock and climate. |
| Vehicle commands | `node scripts/test-vehicle-command-contract.mjs` | Uses the JDK to compile the native router and broadcast builders against in-memory Android doubles. Checks the destination, caller, payload, invalid values, demo isolation, session changes and telemetry for the original 29 writes and 21 body commands. |
| JVM unit tests | `bash gradlew :app:testDebugUnitTest` | Pure Java tests cover trips, telemetry, energy, desktop settings, legacy import, vehicle geometry, lighting, the resume cache and matching the camera to displayed frames. |
| Docs guard | `node scripts/test-docs.mjs` (also run by `run-tests.mjs`) | Every relative link in the Markdown resolves; every file under `docs/` is listed in `docs/README.md`; no personal data, local paths or AI-agent memory files are tracked; the repository root holds a single Markdown file, `README.md`. |
| Android preview | `node scripts/native-perf.mjs --smoke` | [Install both preview APKs](../architecture/android-shell.md#emulator-deploy) to exercise the native UI, GLBs and simulated telemetry on an emulator. |
| Android functional checks | `node scripts/native-checks.mjs --output checks.json` | Runs the individual preview scenarios, records their status and checks the installed APK hashes at both ends of the run. |
| Native startup | `node scripts/native-perf.mjs --only-boot --resume --output resume.json` | With the preview focused and the PHEV 34 visible, check that the saved frame draws before the live model takes over. |
| Web and native comparison | `node scripts/compare-android9.mjs` | [Prepare the two test builds](../architecture/android-shell.md#paired-android-9-measurements) to alternate seven scenarios on the same emulator. Add `--verify` to recheck existing results offline. |
| Legacy WebView harness | `npm run car:perf`, `scripts/device-cdp.mjs` | Frame rate, main-thread blocking and commit cost, on the car or the emulator. Read the signals in pairs; see [measuring-and-performance](measuring-and-performance.md). |

### Native coverage and limits

Run `python3 scripts/check-native-apk.py --with-models preview.apk native-home.apk release.apk`
on the launcher builds from one revision. Exclude the instrumentation package.
The script checks for the two vehicle bodies, their X-ray shells and the powertrain,
compares SHA-256 digests of all packaged assets, and rejects web files, the old
splash video and direct references to WebView or scripting types in DEX.
Omit `--with-models` for public builds without the private bundle. This static
check cannot verify runtime behavior or detect dynamic loading by reflection.
The WebView comparison APK should fail this check.

For a signed pair, put the SDK's `apkanalyzer` and `apksigner` on the
path and run `python3 scripts/check-native-apk.py --with-models --companion impulse.apk native-home.apk`.
This verifies the package names, the Android 9 signers, the declared
native capability and a single exported receiver for each command action.
It rejects test-only applications and minimum SDKs above 28. A receiver
that requires a sender permission, including one inherited from the
application, leaves compatibility unverified. By default it only reads local files.
With a connected Android 9 device, add `--installed SERIAL` to compare the
signed pair to the enabled packages for the current Android user. This
read-only check compares exact APK digests and queries both broadcast
actions. A missing or outdated launcher still allows the checker to inspect
the Companion and both receivers. It reports all mismatches together, including
installed and expected version codes when available and every affected action.
`ACTION_VEHICLE_COMMAND`
handles the body controls. `ACTION_UPDATE_CAR_DATA` handles settings,
climate and comfort. A different build leaves compatibility unverified. The check
cannot establish that the vehicle service is running or that an actuator
responds. It never sends a command or installs a package.
Run `python3 scripts/test-check-native-apk.py` for the offline metadata,
receiver, signer and installation checks using simulated SDK and adb output.

Run `native-checks.mjs` on the dedicated Android 9 DEMO emulator with
the PHEV 34, stock wheels, the initial three desktops and camera views,
and at least one missing permission for the reminder test. Each scenario
starts a fresh process. The preview's saved preferences carry over between
checks. The runner gives each scenario one repetition and keeps the paired
lamp performance experiment separate. A failed test leaves a partial report
on disk while the other scenarios run. A complete run can still have failures.
Check `results[].passed` and the process exit status.

Use `--only mediasession,projectionmedia` for a short run. Add `--snapshots`
to save PNGs from `widgets`, `settings`, `openingmotion`, `power3d`, `powerpacks`,
`rimmotion`, `lighting` and `fog` and the
JSON traces from `motionpath` on the emulator during the same run. The runner
keeps the standard test order. `test-native-checks.mjs` checks that each
functional scenario appears exactly once and that unsuccessful or truncated
instrumentation output cannot count as a pass.

Combine completed runs offline with `node scripts/merge-native-checks.mjs
first.json remaining.json retry.json`. The command checks both APK hashes,
SDK, resolution and density. It requires a passing result for every scenario,
uses the latest result by timestamp and lists earlier failures in
`failedBeforeRetry`. Keep the individual reports for their detailed output.

The `permissions` scenario checks the dialog's touch handling and actual ten-second
delay. Other instrumented scenarios postpone the dialog in their own process so
scripted gestures reach the dashboard. No permission is granted by these checks.
Cold launches and manual return visits retain the normal permission reminder.

The ten-second `panels` comparison records the five open and close pairs
in `panelTrace`. Each engine checks the requested panel and Focus desktop
350 ms after each action. The trace separates synchronous dispatch, waiting
for the first frame callback and the interval to the next callback.
The second callback is a proxy for responsiveness. It can precede
presentation and the end of the animation.
With the native `--window-stats` diagnostic, the frame and over-budget
counts for all ten actions plus the remaining frames must equal the
whole-window counts. `node scripts/test-compare-android9.mjs` rejects
incomplete partitions and inconsistent stage timings.

On the API 28 emulator, rotate the first panel with `--panel-offset` from
0 to 4. Use the same offset for both arms of each pair. The following
example starts with Consumption.

```sh
node scripts/native-perf.mjs --resume --scenario panels --sec 10 --runs 1 --panel-offset 1 --window-stats --presentation --output panels.json
```

Each `panelTrace` entry includes the main window's presentation times for
the first 350 ms, summarized in `presentation`. The runner reads a rolling
SurfaceFlinger snapshot after each open and close pair. A pending fence can
complete in the next snapshot, so the collector chooses the snapshot with
more distinct timestamps in the same interval. The run fails if either
action has fewer than two timestamps. A long interval exceeds 1.5
nominal periods. It may include
a pause in drawing. Keep these counts separate from missed frame deadlines
and record the actual DispSync periods in `panelClock`.

For the animated power diagram, hold the preview in hybrid mode on both
axles to isolate rendering from the normal DEMO cycle.

```sh
node scripts/native-perf.mjs --scenario power --steady-flow --sec 10 --runs 2 --window-stats --presentation --output flow.json
```

The fixture supplies synthetic flow, charge, current and voltage readings.
After each sample it checks that the diagram and the hybrid label are visible.
At the diagram's 30 Hz target on a 60 Hz display, `periodsPerFrame` is 2.
The long interval threshold is 2.5 nominal periods (about 41.7 ms).
This adjustment applies only to the fixed-flow presentation diagnostic.
Frame deadlines and Android window timings retain their usual thresholds.

The default `presentation.fps` covers the trailing two seconds of layer history.
Add `--full-presentation` to the command above for a separate ten-second
`fullPresentation.fps`. It counts distinct presentations from the start
(inclusive) to the end (exclusive), divided by the measured duration. The
report keeps their nanosecond offsets for offline checks. Six overlapping
dumps must cover both boundaries. Use the same option on both builds since
reading the layer history during the run can affect timings. The top-level
sample `fps` still counts 3D submissions, which can be zero for a moving panel.

For continuous 3D movement use
`node scripts/native-perf.mjs --scenario motion --runs 1 --sec 10 --presentation --full-presentation`.
The group runs orbit, driving and X-ray in order. Each also works as a
single scenario (`orbit`, `drive` or `xray`). The full-window counter uses
the same six overlapping samples with a long interval threshold of 1.5
nominal periods for 3D. Keep full-window rates separate from trailing
samples when comparing against the WebView.

To measure complete windows on both launchers, open the native preview
with the car visible and run the paired benchmark on the Android 9 emulator.

```sh
node scripts/compare-android9.mjs --runs 1 --presentation --full-presentation --window-stats --output comparison
node scripts/compare-android9.mjs --runs 1 --presentation --full-presentation --window-stats --output comparison --verify
```

The WebView collector reads the device uptime around the diagnostic
interval. The native runner timestamps the interval inside the app.
Both pin the activity layer and require six overlapping snapshots.
Use `fullPresentation.fps` for the complete window and `presentation.fps`
for the trailing sample. The verifier checks timestamp order, duration,
frame count, interval count and rate on both sides of all three movements.

#### Read-only Android 9 capture

With the selected launcher already in the foreground, run
`node scripts/android9-live-perf.mjs --serial DEVICE`. The default target
is the parallel native Home. Use `--target viewer` for the original package
or `--target preview` for the emulator preview. Only Android 9 with readable
graphics diagnostics is supported. The command reads the existing counters
and layer history. It does not start an activity, reset counters, install
packages, simulate movement or issue vehicle commands.

Use comparable ten-second periods of continuous animation with the vehicle
parked. The output includes the launcher's end-of-window PSS, graphics
counter differences and the compositor frequency at both boundaries.
The PSS excludes any separate WebView renderer. Compare the same set of
processes when interpreting memory. `presentation.fps` counts distinct
presentations of the whole activity. An incomplete or stale layer history
produces `presentation: null` with a reason. Long gaps can be intentional
when the UI is idle. Do not interpret them as animation stalls.

#### Tyre size checks

Run `node scripts/native-checks.mjs --only tyres` on the disposable preview.
This test saves three side views under `files/tyre-morph`. A directly
loaded GT uses five tyre groups. The PHEV 34 and the GT after switching
from the shared HEV body each use eight. The file prefixes are `gt`,
`phev34` and `gt-from-hev`.
It holds the rim, brakes and camera still while the inner ring changes from
19 to 20, 21, 22 and back to 19 inches. Each step must change pixels at
both axles. The test checks for changes elsewhere in the frame and verifies
that the final image matches the first. It then applies the regular wheel
size control at 22 and 19 inches. Forcing the matching ring immediately
afterwards should leave the image unchanged. The `tyreMorph` status records
the pixel counts and the number of installed tyre parts.

The Node tests cover the [tyre geometry](wheels.md#native-wheel-rendering),
including nonuniform size steps, vertex sharing, normal continuity and
triangle indices in the generated body.

#### Comparing two builds of the same car

Run `node scripts/check-native-body-equivalence.mjs before.glb after.glb`
on each pair of generated GLBs. The check compares the graph, accessor
contents, images and compressed mesh data even when offsets or indices
change. Keep the original bundle separate from both build outputs.

On the 1920 × 720 Android 9 preview, run
`node scripts/native-checks.mjs --only bodyframes,tyres` with each build.
Copy the preview's `files/body-frames` and `files/tyre-morph` directories
after each run. The first contains five views per body, including a close
view and half-open doors. Compare each pair of directories with
`node scripts/compare-native-body-frames.mjs --strict before after`.
Use the same capture order in both builds. Loading a body while a door
is moving can select an animated shadow texture with slightly different
alpha rounding. Strict mode checks all RGBA values including RGB behind
transparent pixels.
Without the flag, inspect the premultiplied errors and changed pixel counts.

The `gtwheels` scenario saves the direct GT, intermediate HEV and switched
GT under `files/gt-wheels`. The test counts changes by quadrant of each
sidewall and checks the rest of the image separately. The three scenarios
that need a direct GT launch temporarily select it on the disposable preview
and restore the original desktop preference in a `finally` block.

Run `trimswap` to exercise cancellation during upload. The test inspects
loader state on the render thread with the preview's R8 rules. It must
release the unused assets, keep the selected rims and finish the next
load. The render thread lets in-flight texture uploads finish before
discarding their results, so the same resource loader can be reused.

#### Plate placement

Run `node scripts/test-native-plate-frames.mjs` to compare the generated
support transforms with the WebView installer. The public fixture covers
inverted and missing normals under a tilted parent. With `VIEWER_ASSETS_DIR`
pointing to the model bundle, the test also compares all four corners
of each plate on the HEV and GT and checks clearance from its support.
The build stores two local matrices per body in `scene-fog/plates-*.bin`.
The rear plate inherits the tailgate transform. Older bundles can still
place plates using the support bounds. The Android `settings` scenario
checks the font and plate editor separately.

#### Other functional checks

To exercise first-run recovery, use a separate development package with no
preferences and omit only `haval-h6-gt-lite.glb` from the copied model bundle.
Select GT and confirm in the same UI callback, before the worker returns. The
button should become available again after the error. The setup marker should
remain unset and the saved trim should remain unchanged. Then select HEV, GT
and PHEV 19 in quick succession and confirm once. Check that the dashboard
opens on PHEV 19 and that the persisted model matches it. Keep this independent
of the performance preview, which needs the full set of 32 GLBs.

`node scripts/test-trip-startup.mjs` runs the production trip receiver
against a FIFO worker with a synthetic checkpoint. The test delays the
restore while six readings arrive and checks their order after the worker
resumes. This covers receiver registration during startup. The JVM tests
also cover a stationary charge when READY and zero speed arrive before
the first battery reading.

`energypopup` selects two saved trips in succession, checks both row highlights
and reopens the popup. Each trip has an identity tag. The shared button style
cache uses a keyed tag so that changing the highlight preserves the identity.

`widgets` renders all five Profile sizes, checks the active trim, colour
contrast and shortcut, and optionally saves the cards in `files/widget-check`.
It also holds the driving widget's energy control until the editor opens
and checks that releasing the finger sends no vehicle command.

`node scripts/test-native-restore.mjs` pauses the UI queue between a
matching texture update and the callback that removes the saved photo.
It checks pause, surface loss, visibility changes and cancellation, then
requires exactly one callback when a pending restore can finish.

`orbitcamera` withholds the texture listener during a view change and checks
the pose available to the Save action. `statusconsole` exercises mixed tyre
units, corner flags, aggregate warnings and bus expiry with a local signal
source. `mediawidget` includes five long verses in the narrow 1×2 layout.

For a late storage grant, use a disposable debug application ID on API 28 and
isolate `PersistBackup.DIR` under that app's own external files directory.
Use synthetic settings and a synthetic trip database. Start without storage
access, complete setup and wait for the provisional desktop and local trip
database. Grant storage through the launcher prompt. A settings-only restore
should keep the process, import the selected desktop, clear `awaiting_storage`
and preserve the shared settings. Repeat with only `trips.db.bak` as the trip
source. Expect a new process and check both the trip and its daily total. With
the restore marker present, add a partial legacy key to the provisional store,
grant storage again and check that the merged settings retain that key. Use
the unchanged process ID and the first dashboard draw to distinguish activity
recreation from a full restart.

`node scripts/test-card-navigation.mjs` compares the browser catalogs with
`NativeDesktopStore` and the panel dispatcher. All 11 widget types and all
54 widget and size combinations have Android entries. All 12 rail cards have
their original primary actions. The check also compares the icon and long-press
actions declared by the browser. Android additionally offers a 4×2
Consumption workspace.

The Android 9 smoke test opens 13 panels and seven settings sections, checks
window focus and loads four trims. These 24 checks verify availability. Each
item contains multiple interactions and animations, so a pass rate for the
list cannot establish an app-wide percentage of feature parity.

The smoke test also checks both launcher grids at 1:1, 2:1 and 1:2.
Use `defaultapps` to select and clear the two defaults independently.
`editorgallery` checks scrolling and favorites on a local wallpaper set
and verifies that the catalog keeps existing widgets editable on a full grid.
It also checks that a long press opens the widget menu only while the
finger remains within the movement threshold. A tap in the margin cancels
placement. A drag, a cancelled gesture or a tap on an occupied widget keeps
the grid open.
`thumbnails` opens the model settings at Camera, visits the wheel, paint,
tuning and advanced tabs and returns to the original camera scroll position.
It samples the stationary displayed pose before opening the menu and checks
every complete frame during thumbnail generation, plus the displayed result.
The Back action must dismiss the panel in one step.
`graphs` checks the rendered regeneration color, axis choices, saved plot
style, visualizer preview and the drag handle.

`openingtiming` supplies delayed replies to a command recorder and checks
individual window acknowledgements, the longer tailgate interval and a
roof reversal. `gthatch` loads the GT at a fixed rear three-quarter angle
and tracks both the rear contour and the top of the vehicle. The hatch
starts below the roofline, so the rear contour catches the early movement.

`openingmotion` captures the renderer at rest and after each movement on
the PHEV 34, GT, HEV and PHEV 19. The test reads frame timestamps before
copying pixels. For each change it reports elapsed milliseconds, rendered
frames and the number of pixels whose alpha or premultiplied green changed
by more than 20 levels. Each camera change waits for the requested pose
and a stable displayed frame. The test swaps the fully open and half-open
sides, then checks the return to closed doors. In `sideShadow`, the three
values are the number of shared ground pixels, the summed absolute change
in alpha when all doors go from half to full, and the same sum when
swapping sides. A pixel needs at least six levels of change with all four
doors to count. Use
`-e snapshots true -e scenarios openingmotion` in the preview instrumentation
command to save 64 PNGs under `files/opening-check` in the preview's
external app directory. The test exercises the scene directly, without
sending vehicle commands. It detects stalled motion even if the controls
and frame counter keep updating.

To compare two native captures against a fixed Web reference, use
`node scripts/compare-native-lighting.mjs web previous current output.json`.
Each directory must contain the same 56 full-resolution PNGs named by trim
and pose. The eight extra native captures with unequal openings are
excluded. Use a flat RGB (224, 224, 224) background on the Web viewer.
The script composites alpha over that gray and averages absolute channel
differences in a fixed 920 × 558 crop. It also reports a shared opaque
mask and an estimate of the ground shadow. These masks omit some edges
and glass. The full crop includes them and the empty background. This
comparison measures a specific set of colors and poses, without testing
the motion in between.

The `openings` section also compares the shadow change from the closed
pose to 50% and 100% travel of all four doors together and of the hatch. It uses
the same estimated floor pixels in all six frames for each comparison.
`meanChange` is the mean absolute change in the composited green channel
for Web, previous Android and current Android, respectively. `meanError`
is the mean absolute difference between each native change and the Web
change, preserving the sign of each change before subtraction. This
isolates the movement even if the closed shadow starts out darker.

`motionpath` samples the submitted camera and opening fractions without
reading back the GPU during travel. It covers left drag, view selection,
vertical drag, spread, opening and closing on each of four trims. A separate
PHEV 34 test checks that a 12× orthographic spread keeps the physical camera
outside the body. Images from `openingmotion` complement these numeric checks.

For a comparison, install the [separate Web APK](../architecture/android-shell.md)
with the 1920 × 720 vehicle desktop selected. Set `ANDROID_SERIAL` to the
dedicated DEMO emulator. The Web capture changes trim and camera in this
comparison app and closes it afterwards. Both runs use synthetic touch
events at the viewer and set opening targets directly.

```sh
node scripts/web-motion-reference.mjs web.json --repeat-drag
node scripts/native-checks.mjs --only motionpath --snapshots --output motion.json
adb pull /sdcard/Android/data/com.havalh6.viewer.nativepreview/files/motion-path/. frames/
node scripts/compare-native-motion.mjs web.json frames metrics.json
```

On Android 9, add `--presentation` to the `native-checks.mjs` command
above and `--cadence` to `compare-native-motion.mjs`. The additional
`cadence/` files contain display scheduling periods, vsync timestamps,
submission durations and the window's presentation history for each
horizontal drag. The comparison checks that every timing record matches
the corresponding pose. It measures rates through 99% of the rotation.
Skipped and deferred frame totals cover the entire gesture. The window
can also present UI updates. Submission duration includes CPU work and
blocking and cannot measure GPU execution time directly.

With `--repeat-drag`, the Web capture resets to the front view and repeats the
same drag once per trim. Native snapshots always include this second gesture.
The comparison keeps `drag` and `dragRepeat` separate and checks the initial
angle and radius within each viewer. A faster repeat alone cannot identify
the reason for a pause or establish a frame presentation time.

Each trace starts at the last stationary pose. The comparison interpolates
the time to 50%, 90% and 99% of each trace's own travel. It samples the absolute
difference in progress every 10 ms through the later 99% crossing. The
pinch can finish within one frame, so compare its radius ratio. The native
probe timestamps callbacks immediately after `endFrame`. Android can assign
an earlier vsync time to a frame that already contains the gesture. Each
pinch summary records both offsets and the number of submitted frames.
Use the separate presentation test to measure what reached the screen.

For `drag` and `tilt`, `byFrame` compares angular displacement from each
starting pose at matching sample indices. `peakDegrees` covers all shared
samples. `peakDegrees99` stops at the first index where both traces have
reached 99% of the requested angle. A delayed tick can change elapsed time
without changing either angular error. A skipped submission can affect both.

`eventorbit` selects the three views manually, then simulates opening
the shade, tailgate and doors in order. It checks the angles, on-screen
center and camera distance before allowing the camera to orbit. Closing
all three must hold the last view and then restore the initial one.

In the DEMO preview, `power3d` with `-e snapshots true` captures the body,
stationary drivetrain, all-wheel electric drive, mixed flow, rear regeneration,
plug-in charging and generator mode. On the 1920 × 720 Focus layout it checks
the vertical center of the built-in `frontTopSide` camera. It compares pixels
over the two visible wheels with the stationary reference. Those regions catch
a depth-tested overlay that would disappear behind the rims. The charging
ring crosses the rear region, so the check excludes that state.

`ghostfallback` first loads the normal X-ray shell. In a dedicated DEMO
instrumentation process it requests a missing shell to exercise the fallback.
It measures visible body pixels and checks the restored paint for HEV and GT.
The files in the APK stay unchanged. The shader is already loaded, so this
test does not cover a missing shader or a first-use shader compilation.

`powerpacks` waits for a complete frame in the requested camera pose
before sampling the separate glow buffer for each of the four trims. It
compares the lit area at 15% and 100% charge, checks for no emission at
zero during recovery and then checks for changing pixels at 60% charge.
Only the front axle regenerates in this check so it also covers the
front-wheel drive variants. With snapshots enabled, each trim contributes six
full-scene images to `files/pack-check`. The set covers low and full charge,
left and right camera shifts, an orthographic close-up and a crop at the screen edge.

Use `mediasession` to exercise transport with two private Android
`MediaSession` tokens. The test supplies each controller directly to the
dashboard. It does not request notification access, audio focus or playback.
Before connecting the first session it injects a title, an artist, a blocked
track and an album on their own. The widget and all three rail controls must
agree on whether playback is available. A blocked track stays disabled.
It checks that a position change preserves the current cover and metadata,
and that progress alone leaves the parked 3D model idle. `projectionmedia`
injects local track objects and checks selection, a final blank CarPlay
update, repeated blanks, replacement and disconnection. System session
discovery, OEM services, audio capture and connected phones still need
a head unit.

Run `popupframes` on the standard Focus layout for a separate geometry and
interaction check. It samples intermediate animation frames, sends window
touches to the close and resize buttons, checks the saved widths and verifies
that the overlays detach. It switches from Climate to Driving and opens Range
during the exit animation. The incoming card should keep the current opacity,
scale and vertical offset. The test restores the three width settings after the run.
`desktopcamera` uses two desktops with a car. It reverses a direct switch
before the next frame, then returns to the original unsaved rear view.
While the X-ray effects animate, it checks the pose of the displayed buffer
because the texture keeps updating even after the camera settles.
It requires a complete X-ray frame on the current surface within five seconds.
Once presented, the 450 ms dissolve must finish within a further 750 ms.
An expired transition without a displayed X-ray buffer fails the test.
Run `driving` immediately after it
to check that the temporary card destination was removed across process restarts.

Use `commands` to exercise all 39 command routes reachable from the original
dashboard. Detached Android controls feed an in-memory recorder. It checks
13 opening commands, six driving settings and 20 climate or comfort settings
including the two companion preferences. Each test run emits the captured
keys and values in `commands`. The remaining 11 API routes have no active
control on the original dashboard and are checked by the offline wire test.
To verify that each captured value reaches the correct Intent builder, run
the first command on the preview emulator and the second on the host.
The host test also runs the original WebView handlers from `index.html` with
a recording bridge and the same control choices. It compares all 39 keys
and values with the captured controls before replaying them through the
Android router. Without a capture it uses the WebView output directly.
The replay uses in-memory doubles for Android broadcasts. It checks the
destination, caller, action and extras and rejects missing or extra routes.
Both command actions must have the foreground receiver flag. The test also
rejects that flag on a snapshot request.

With a trusted Companion checkout, add
`--companion <companion-checkout>` to the host command. The test compiles
and executes Java source from that tree on the host. It connects the
Companion's snapshot receiver and publisher to the viewer's telemetry
listener for each launcher ID. It compares 27 writable vehicle readings,
two preferences and five status readings before and after delivery, then
checks missing and empty data. It also issues requests with no background
handler and with a disconnected service before requesting a fresh snapshot.
For each launcher ID, a separate cold start runs the actual request schedule.
The publisher has no handler on the initial request. At four seconds it
reports READY, and at fifteen seconds it also reports window positions.
The test records the requested delays and runs the callbacks immediately.
It requires the expected data at each step and zero vehicle commands.
Android, service scheduling and the final dashboard callback use test
doubles. This test needs no device and cannot confirm physical actuation.

The offline test runs the contract with both launcher package names,
including all integer roof and shade positions from 0 to 100. It also
tries all 50 routes in DEMO and in each denied access state and requires
zero outgoing broadcasts. For the parallel launcher, it repeats all routes
with both receivers, each receiver alone, neither receiver and invalid
receiver results. It checks the notice and the absence of broadcasts on a
blocked channel, the exact payload on a working channel, and the number
of package queries across a full batch. It covers a missing companion,
legacy metadata, a mismatched signature, a required sender permission
on either action and recovery after a compatible package appears.
It also tests a transient receiver lookup failure and permission changes
without a package event. Resuming must recover a restored channel and
block one whose permission has been revoked.
A receiver can change twice before
Android reports the first change. The test queues all 50 commands and
telemetry before a receiver change or package replacement. It requires
stale commands and vehicle readings to be discarded, other events to survive
and new readings to arrive. An icon change must preserve the order and
payload of all 50 requests.

The contract test also runs the original climate timer in a JavaScript VM
and the native pending-write methods with a controlled clock. For both
package names it checks the 20 climate and comfort keys, one retry at
two seconds and expiration at four seconds. It exercises confirmation,
replacement, pause and loss of access between scheduling and dispatch.
Simultaneous retries must follow the order of the pending requests. With
the fan initially off, the test expects power, fan and A/C. Replacing the
fan setting and delivering a late acknowledgment for its old value must
yield power, A/C and the new fan value.

```sh
node scripts/native-checks.mjs --only commands --output commands.json
node scripts/test-vehicle-command-contract.mjs --replay commands.json
```

For an Android performance report that includes the nine gesture routes,
run `node scripts/test-vehicle-command-contract.mjs --report report.json`.
The comparison uses the original WebView handlers to check all 153
deliveries and how the controls group them into 147 successful gestures.
It checks the 11 API-only messages separately. This also catches a reversal
of the roof and shade commands even when the final key/value map matches.
The replay verifies the 39-entry summary, delivery times and window
availability during delayed feedback. For reports with the additional
receiver traces, it checks the allowed deliveries during a disconnect
and reconnect, the single unconfirmed fan retry, canceled opening controls,
accessibility clicks and recovery after leaving one-pedal mode.
Without a report, the test still exercises the 81 distinct control/value
pairs through both launcher identities using the in-memory bridge.

Run `node scripts/test-vehicle-command-contract.mjs --feedback capture.json`
to check a round trip through an isolated Android receiver. This option
can be combined with `--replay` and `--companion`. The `feedback` object
contains `dashboard` (37 touches and 39 sends), `direct` (11 API requests)
and `race` (16 canceled gestures and four stable taps). The first two
traces keep the receiver's commands, intermediate window readings,
published replies and values independently observed by the launcher.
The dashboard also records the button labels and enabled states. For
each opening control, change the reading once before release and once
after release with the click still queued. Only stable taps should reach
the receiver. These replies come from a simulated vehicle service.
They establish software behavior through the UI, with physical actuation
and its timing still requiring a separate vehicle check.

The `driving` scenario also expires the vehicle feed while a tile is still
enabled and checks that neither the tile nor the three rail shortcuts write
until a fresh state is available. It verifies the 16 driving, energy,
recovery and steering choices in their respective sections, including
labels shared between sections, numeric acknowledgements, text booleans
for ESP and one-pedal mode, and restoration
of the previous recovery level after leaving one-pedal mode. This includes
choosing a recovery level and enabling one-pedal mode before the car confirms
the new level. The test delivers the pedal acknowledgment first and then
a conflicting recovery level. Disabling the pedal must still resubmit the
selected level. A late ESP acknowledgment must preserve a newer reversal.
It measures the controls in all six widget sizes, cancels a press before
checking the click, and verifies the payload for each visible choice.
The rail checks cover cycling the driving mode, energy and recovery.
They read the same rail payload used by the dashboard and verify its
pending hint before and after the matching telemetry arrives.
`climate` checks the four air outlets, both directions of the switches,
the three comfort curves and power-on with and without a reported fan
level. It distinguishes the full climate card from the legacy power
shortcut and tests the gaps beside the fan buttons. First expansion and
reopening must populate the deferred controls without sending a command.
The fan test changes the reported speed range during a drag. Release must
send a single value within the new range. Starting a drag before a queued
fan tap goes out must cancel that tap, including when the drag gets canceled.
When power turns off between motion and release, the gesture sends the
final temperature or fan level without a second power-on. If the companion
session changed, the gesture sends nothing.
For a driver reading of −1, SYNC and an 18–30 °C range, the wheel test
checks power-on, fan activation and an 18 °C setting. The temperature test preserves
the passenger reading when the driver temperature has yet to arrive.
The seat controls keep their reported indicators and reject taps when
the driver setpoint disappears or signals that climate is off. The two
Companion preferences remain accessible. The scenario also checks air
controls when the driver setpoint is missing, one retry for an unanswered
setting and a temperature acknowledgment rounded from 23.02 to 23 °C.
With SYNC enabled, a newer driver setpoint supersedes any older passenger
adjustment. Check both a passenger tap still waiting to be sent and an
unconfirmed write waiting for its retry.
The switch checks change the signal before the click is delivered.
An old press must never reverse the action. They include power on the
card and in the popup, A/C while the system is off and direct clicks
without a touch sequence.

`statuswidget` checks the compact diagram, action strips and large
layouts. It assigns a temporary rail destination and verifies that the
diagram and legacy shortcuts still open the local console. `statusconsole`
changes a window reading before repaint, midway through a touch and between
release and click delivery. A stale toggle must never send the opposite action.
The same check covers the tailgate, paired roof and shade action, and
buttons that switch between closing and opening partway. A change in
percentage that preserves the intended action must still allow the click.
`openings`
and `statusconsole` exercise the different thresholds and command order
of the paired roof and shade switches. `openingtiming` checks a reversal
during movement and late telemetry. It also leaves a 25% roof request
unanswered while the shade reports its previous position after a 50%
request. Once both timers expire, only the silent control should show
an unconfirmed request. The paired close action must remain available.
Canceling a roof or shade drag must
restore the latest reading or pending target on the slider and in the
3D preview without sending a new command. A session reset during the drag
must also discard later move and release events from the old gesture.
`transitions` checks that a second
pointer cancels a pending widget press before a desktop switch.

The `orbitcamera` check uses an opaque pixel away from the projected markers
and a second point in the background to check the lifetime of the 3D controls.
The renderer resolves each tap using Filament's asynchronous picking callback.
It maps the tap to the viewport of the accepted render frame because releasing
an orbit can restore full resolution between the touch and the next frame.
Only the test reads back a frame to select the coordinates.

The `openings` check sends simulated body reports before and after opening
the controls. It verifies the selected buttons and checks that the first tap
closes the reported openings without modifying the original vehicle reports.

Use `-e snapshots true` with `rimmotion` or `fog` to save the underlying
1920 × 720 scene frames in the preview's external `files/camera-check`
directory. The rim test checks a fixed annulus on each wheel in both side
views. The fog test rejects a tap on glass, toggles the exact factory
front emitter twice and selects a rear face on both body types. Check
these reference frames if a camera change moves the measured pixels.

`lighting` compares the two sides of the car in front and rear views on
all four trims. With the selective filter off, it checks low and high beam placement,
front fog height, red brake lights, white reverse lights and the response
of shadow opacity to the controls. It then reads the filter output for
both front running lights and red brake lights. With `--snapshots`, the preview saves
the frames under `files/lighting-check`. The lighting, indicator and fog
tests wait for the requested camera pose and a stable displayed buffer.

Use `rangewidget` for the five Range sizes and `statuswidget` for the
Lounge diagram and its controls. Run `statusdemo` to check the simulated door
cycle and `statusconsole` to check the larger vehicle controls. The `wallpaper`
fixture checks widget press feedback and opacity on an isolated desktop.
The blur tests exercise edges, symmetry and saturation on the JVM.

The `openings` test dispatches touch events from the root of the 3×1 Status
widget at both supported cell heights. It checks that the roof and shade
presets fit and that the correct command reaches the recorder. It also
interrupts a roof drag by removing focus and by pausing the panel. Late
motion and release events must leave the last confirmed position unchanged
and send no new command.

Run `trimswap` with `-e runs 4` to exercise sixteen consecutive trim loads
and four opening cycles. Repeat `--smoke` afterwards to cover model changes
following the wheel picker, lighting, powertrain and dashboard interactions.
The emulated vehicle receives the door and roof updates. The runner checks
the preview package and DEMO signal before issuing them.

The [Android instrumentation scenarios](../architecture/android-shell.md#desktop-and-card-smoke-test)
exercise an isolated package with simulated telemetry. They check gestures,
commands captured by a test recorder, animation state and samples of rendered
pixels. The restart comparison measures the vehicle region at one saved angle.
None of these tests establishes visual equivalence for every frame.

On the head unit, verify the Impulse connection and confirmation of commands,
media permissions and transport controls, phone projection and the recovery of
settings when storage permission arrives after startup. Compare the two builds
under the same lighting, vehicle configuration and telemetry. Pay particular
attention to the X-ray glow, airflow and the transition between desktops.
The [lamp filter](rendering-and-boot.md#native-camera-and-airflow) test compares
two frames with the same lights on and only the filter switched. Across the
four trims it checks front low beams at night and reverse lights in daylight
and at night. Each view also checks occlusion by the body and an all-off control.
The filter samples every eight pixels. For narrow lenses the check counts
colored pixels that repeat at that spacing across gaps. Blank pixels never
count toward the minimum. A separate check requires a blue gain in the
composited frame outside the light source.
It does not establish equal brightness under every camera angle or exposure.

### Node test lists

`scripts/run-tests.mjs` reads two lists next to it:

- `scripts/tests-known-failing.txt`: tests that already fail and are tracked as debt. A listed test
  that still fails is reported but does not fail the run; a test that is not listed and fails is a
  regression; a listed test that now passes fails the run until it is removed from the list. The list
  may only shrink.
- `scripts/tests-need-assets.txt`: tests that read the asset bundle. They are skipped when
  `assets/.bundle` is absent (a fork's pull request cannot read the private bundle) and run wherever
  `node scripts/fetch-assets.mjs` has fetched it.

CI (`.github/workflows/ci.yml`) runs two jobs: `tests` (the Node suite, with the bundle when the
token exists) and `android` (`assembleDebug` and the JVM tests, built without the bundle: that proves
the code compiles and the logic passes, not that the models load).

The template-event and canvas-visibility tests launch headless Chrome/Chromium
to exercise actual HTML parsing and DOM behavior. They use the browser CLI,
without a Node browser-driver dependency. Install Chrome/Chromium on `PATH`, or
set `CHROME_BIN` to its executable when running `node scripts/run-tests.mjs`.
An unavailable browser fails these tests; it is not counted as an asset skip.

### Keeping the base current

- A change that alters behaviour ships with a test for it, or with a stated reason why none is
  possible. Put logic in a pure function or method so it can be tested without a device.
- Negative-control every new assertion: break the source and confirm the test then fails.
- Never edit a test until it passes. If a deliberate change fails a contract test, fix the property
  the test should have asserted (see the next section).
- Layout and function can be checked on the emulator; frame rate, load time and memory only count
  when measured on the car. Say which one you did.

## The card contract tests pin literals, and that makes them lie twice

`scripts/test-*-card-contract.mjs` are the local gate and worth keeping, but
several assertions pin an exact value rather than the property that matters.
Both failure modes turned up in a single session:

- **They fail on deliberate change.** An exact `VIEWER_ASSET_REVISION` string,
  an exact `left:-52%`, exact `imageH = h * 1.05f` and `w * .31f` multipliers.
  Every intentional retune failed the contract, which trains you to edit the
  test until it passes -- the opposite of what a gate is for. Assert the shape
  instead: the revision parses and has increased, the offset is negative, the
  size derives from `w` / `h`.
- **They pass vacuously.** An assertion that the quick-card canvas sets
  `FILTER_BITMAP_FLAG` searched the whole file and matched an unrelated paint
  that already had it, so it could never have failed. Scope the match to the
  block or class it is about.

**Negative-control every assertion you add**: mutate the source to break it and
confirm it then fails. Two checks written that session did not bite, and the
first control run was itself mis-scoped and reported a false failure. It costs
one `node -e`, and it is the only thing separating a gate from decoration.

These tests read source text, `MainActivity.java` has **mixed line endings** and git can flip
`index.html` between LF and CRLF -- a patch keyed to one will silently fail to match a region
written with the other. Try LF and CRLF before concluding the text moved.

And two ways to invalidate your own experiment:

- **Setting `.visible = false` on wheel meshes does nothing.**
  `_applyWheelTransforms` rewrites visibility on every disc and spoke mesh each
  frame from the current speed. To take a mesh out of a test, detach it from its
  parent and re-add it afterwards.
- **Poking texture state from devtools corrupts the run.** See the render-target
  `needsUpdate` note below; after any such poke, reload before believing
  anything.

## Checking the legacy WebView without rebuilding its APK

These commands apply to older WebView releases. For native changes, rebuild the
[Android preview](../architecture/android-shell.md#emulator-deploy). The
[Android 9 comparison](performance-android-9.md) uses a dedicated head-unit emulator.

`scripts/device-cdp.mjs` wraps the CDP harness this file keeps referring to and
works against the emulator or the car:

```bash
node scripts/device-cdp.mjs serve        # host server + adb reverse + navigate
node scripts/device-cdp.mjs eval "__wheelSpin()"
node scripts/device-cdp.mjs spin 3 12,20,27,35,45 --fps 18
node scripts/device-cdp.mjs shot out.png
node scripts/device-cdp.mjs reset        # WebView back on the APK's own copy
```

`serve` is the fast loop: the app loads index.html through a WebViewAssetLoader
from inside the APK, so `serve` puts the working tree on an `adb reverse`d port
and navigates the WebView at it. Edit, then `eval "location.reload()"`. No
gradle, no install. `--serial` picks the device; nothing is hardcoded.

**The original WebView test emulator** runs Android 16 / WebView 150 on
a desktop GPU and renders this scene at 40-60 fps against the MMI's 14-22, and
its WebView is 59 versions newer than the car's. What it IS good for is anything
frame-rate *dependent*, because `spin --fps <n>` gates rAF in the page and
reproduces the car's sampling rate exactly — and holds it steady, which the car
does not. Confirm the final numbers on the car regardless.

**Emulator deploy uses the `Haval` AVD only** (`scripts/deploy-emulator.ps1`
auto-starts it). Do not deploy to a phone/tablet AVD — use the head-unit profile.
