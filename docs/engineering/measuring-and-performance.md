# Measuring native performance

## Head unit

Keep the vehicle parked and the launcher visible. Use an Android 9 device with
ADB access. For the main application, run from the repository root with Node 22.

```bash
npm run car:perf -- --serial DEVICE
```

For a side-by-side installation use `node scripts/android9-live-perf.mjs --serial DEVICE --target home`.
For the emulator preview choose `--target preview`. The sampler observes the focused
activity for ten seconds. It reads Android frame counters, SurfaceFlinger presentation
timestamps and the display period. It leaves the counters intact and sends no touches.
See [capture details](testing.md#read-only-android-9-capture) for the limits of the sample.

Keep the same camera, desktop, model, theme and gesture sequence across builds.
Alternate builds in A/B/B/A order and repeat the block after warm-up. Track
startup separately from motion. The native renderer sleeps when the scene is
still, so compare FPS over motion windows. Report the sampling interval, missed
deadlines, CPU and memory alongside FPS. Include every process used by each app.
Label emulator results separately from measurements on the head unit.

## Emulator and historical results

Use the [preview instrumentation](../architecture/android-shell.md#emulator-deploy)
and [test procedures](testing.md) for camera restore, animation, rendering and panel
measurements. The [Android 9 report](performance-android-9.md) records the devices,
methods and limits of the earlier WebView comparisons. To review archived JSON pairs,
use the [offline verifier](../architecture/android-shell.md#paired-android-9-measurements).

## Rail rendering

### Native bottom-card reuse across desktop themes

The Android bottom rail reuses card views by card ID when normal desktop
configuration changes. Workspace stays attached; matching cards keep their
views, new cards are constructed once, and removed cards remain in a cache
bounded to 16 identities (the same maximum as the parsed payload). Reordering
moves existing views instead of rebuilding all cards. Clock face options and
live values update the existing custom views through `setDescriptor`.

Title or action changes, duplicate IDs, cache overflow and rail editing fall
back to the original rebuild path so listeners and edit controls remain correct.
Color/accent changes retint existing surfaces, text and media controls and
invalidate custom graphics; they no longer force an entire row rebuild.
Unchanged theme signatures skip repeated background/drawable creation on
telemetry updates. Detached card backgrounds are retinted when reattached.

`test-native-card-reuse.mjs` checks source contracts with negative controls;
JVM tests validate existing native pure logic. Android view identity and actual
rendering require the device. Debug-only `H6RailPerf` logs expose rebuilds,
retints and reused/new card counts without vehicle or user data.

An interleaved APK A/B/B/A comparison isolated native rail color updates by
sending the same card payload ten times, alternating light/dark and accent
every 350 ms. `dumpsys gfxinfo` was reset before each window. Old/new/new/old
median native frame times were 57/23/14/101 ms; p95 was 113/46/34/150 ms.
Slow-UI-frame counts were 14/11/8/13. These short windows (24–28 native frames)
show improvement in both paired color-update comparisons; they do not measure
the entire desktop swipe or prove every stall is gone.


### Unchanged native card payloads

Native graphics and clock descriptor updates compare normalized scalar and array
values before invalidating or rebuilding a clock snapshot. New descriptor objects
with identical contents keep their current drawing. The latest descriptor is
still assigned, so actions and metadata follow the current payload. Theme retints,
rendered clock face delivery, attachment and minute/second clock ticks retain
independent invalidation paths.

`test-native-card-redraw.mjs` compiles the actual pure descriptor class and checks
all 55 fields independently, equal distinct objects and null descriptors. Negative
controls remove a field comparison and each view guard; clock tick and refresh
contracts remain checked. This test needs a JDK; the standard suite discovers it.

An interleaved old/new/new/old APK comparison repeated an unchanged native
payload 60 times at 100 ms intervals. Native frame p95 was 42/53/38/22 ms;
frame counts were 390/393/411/61 and slow-UI counts 21/42/12/11. There was
no repeatable frame-time improvement, and the last arm had substantially less
frame activity, so these windows cannot establish an FPS benefit. The tested
benefit is skipping descriptor-triggered invalidation and clock snapshot work
for equal payloads; real desktop-swipe smoothness still requires evaluation.
