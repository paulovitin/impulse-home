# Impulse Home baseline and audit

The snapshot is `00c715821d9498458a4aa4bb2955a70ae957e209` on 2026-12-14.
It contains one Gradle application, `:app`. The review groups its source sets
and the supporting tools by responsibility. Phases 0 and 1 describe this
revision. Phases 2 and 3 add tests and models on the same production code.
The [phase 4 results](#phase-4--counterexample-tests) track changes to the
recorder, backups, GPS and installers. All 12 original regression cases pass.
The [phase 5 results](#phase-5--explicit-transitions) cover the five
cross-module transition rules.
The [phase 6 results](#phase-6--fixes-and-removals) cover the remaining
correctness findings, privacy, dependencies and verified removals.
The [phase 7 results](#phase-7--measured-optimizations) compare desktop,
trip, frame, export and import workloads against phase 6.
The [phase 8 checks](#phase-8--ci-regression-checks) enforce coverage
and performance limits in CI.
The [phase 9 audit](#phase-9--repeat-audit) documents the new findings,
the corrected property thresholds and the repeat checks.
See [local checks](AGENTS.md#local-checks) for the short commands.

The [six review passes](#module-verdicts) originally produced **36 findings** across
29 areas. Six are high severity, 17 medium and 13 low. Five high-severity
[data risks](#correctness-and-data-preservation) concern backup merges that
undo pruning or discards (C1–C2), installation removal during an update (C3),
unchecked writes (C4) and replacement of an active first trip on restore (C11).
The sixth is [S2](#security-and-privacy), an advisory match in the host image
tools. Each entry records how far the evidence goes.

## Phase 0 · Baseline

Two clean local checkouts isolated the public debug build from the optimized
preview with models. Both used macOS arm64, JDK 21.0.13.1, Node 22.23.5,
Gradle 9.3.1 and the existing dependency caches. Timings include process startup.
The local evidence directory is `build/prove-and-prune-00c7158/`. Its reports
are generated, ignored and local. Each row identifies the check to repeat.

The baseline has **664 tracked files**. Counting physical lines, including
comments and blanks, gives **128,248 lines in 574 source files**. Main and
nativeHome account for 77,350 lines, JVM tests for 13,480, Android tests for
16,430, scripts for 19,011, formal tools for 1,124 and build automation for
853. Count the wrapper scripts, Java, C++, AIDL, shader sources, Android XML,
Gradle, CMake, ProGuard, workflow YAML, HTML, MJS, CJS, Python, PowerShell and TLA+
with its configuration. Include the embedded QR Java sources. Exclude
`vendor/`, generated outputs, binary assets, JSON, prose and lock files. The local
`inventory.tsv` maps every baseline path to exactly one review area.

| Check | Observed result | Evidence and scope |
|---|---|---|
| Build and JVM tests | Passed in 31.68 s. 52 tasks executed. 821 tests in 108 suites, zero errors, failures or skips | `bash gradlew --offline --no-build-cache assembleDebug testDebugUnitTest`, `public-build.log` and JUnit XML. A second instrumented run executed the same 821 tests and passed. |
| Incremental build | Passed in 1.44 s | `bash gradlew --offline :app:assembleDebug`, 39 tasks up to date, eight executed. See `rebuild.log`. |
| Node contracts | Public run passed 37 of 41 in 10.40 s. With assets, 41 of 41 twice in 11.00 and 15.59 s | `node scripts/run-tests.mjs`, `node-public.log`, `node-assets-1.log` and `node-assets-2.log`. The four skips match `scripts/tests-need-assets.txt`. No inconsistent outcome observed on repeats. |
| Quick subset | Passed in 1.02 s | `quick.log` records the documentation guard and 39 dashboard commands replayed in memory. |
| Packaging | Passed 14 Python tests and both APK inspections | `python-tests.log` and `models.log`. Debug had five DEX, 19 assets and no GLBs. The benchmark APK had two DEX, 251 assets and 32 GLBs. Installation and signer fixtures in the Python suite are simulated. |
| Android lint | Completed with 0 errors and 152 warnings | `bash gradlew --offline :app:lintDebug`, `lint-results-debug.xml`. Includes 34 click accessibility and four drawing allocation warnings. |
| JVM coverage | 8,430 of 46,995 lines (17.94%), 7,314 of 36,551 branches (20.01%) | JaCoCo 0.8.13 agent on the second debug JVM test run, reported against the debug javac class directory. See `coverage.xml`. Includes QR code classes. Viewer package alone covered 8,064 of 46,548 lines. Android, Node, TLC, shaders and JNI do not contribute to these counts. |
| Profiler | Ran on the JVM test worker | JDK Flight Recorder with `settings=profile`, `jfr summary` in `jfr-summary.txt`. A one-second recording captured 29 execution and 345 allocation samples. This checks the tool and gives no basis for ranking Android methods. |
| Model checker | Passed in 36.76 s | `python3 scripts/formal/check.py --offline`, `tlc.log` and `verified.json`. TLC 2.19 (TLA+ tools v1.7.4) compared 577,987 prefixes across 20 Java domains. Alphabets have 3–7 inputs and depths 5–8. RestoreLifecycle visited 96 distinct states, generated 319 and emptied its queue. [Per-domain bounds and abstractions](engineering/state-machines.md#bounded-comparison-with-the-implementation) apply. |
| Transition inventory | Completed | The same run indexed 210 app-owned Java files. `formal/fields.tsv` has 3,610 fields with writers. `formal/transitions.tsv` has 5,700 candidate writes and 412 scheduling sites. `formal/decisions.tsv` lists 1,056 entries that read fields in conditions and write fields. These are static candidates. |
| Optimized preview | Built in 116.93 s with 32 of 90 tasks from cache | `benchmark-build.log`, [benchmark variant](architecture/android-shell.md#desktop-and-card-smoke-test). The local asset tree had no bundle marker. Its sorted SHA-256 file manifest hashed to `bb44a74b61bc4b2446731062409cfdde247ced8c10e8c2ffaa357da8e0818ee8`. Equivalence to the pinned archive is **not verified**. |

### Host timings

The local `Baseline.java` harness used the debug classes and JSON classpath
from `build/formal/host.path`. One JVM with a fixed 512 MiB heap discarded
five warm-up batches, then timed nine batches with `System.nanoTime()`.
The table gives the median batch time divided by operations per batch.
`host-bench.log` includes all samples and the consumed result checksums.
These synthetic workloads omit storage, Android scheduling and GPU work.

| Operation | Batch size | Median per operation |
|---|---:|---:|
| Parse and serialize a default 2,776-character desktop snapshot | 500 | 129.483 µs |
| Start a trip, apply 600 alternating speed signals with one-second ticks and encode its checkpoint | 500 | 13.979 µs |
| Reset the frame ring, record 480 poses and look up each pose two timestamps behind | 2,000 | 3.653 µs |

### Android 9

The disposable arm64 emulator used host graphics, 1920×720 at 160 dpi, four
virtual CPUs, 4 GiB RAM and DEMO telemetry. No physical vehicle was connected.
Head-unit frame rate, memory, startup, companion pairing and actuator responses
are **not verified**. No application code was changed.

**Functional checks passed after a retry.** On the optimized preview,
`node scripts/native-checks.mjs` passed 59 of 64 in 1,144.63 s. The first
five (`mediasession`, `projectionmedia`, `mediawidget`, `mediarail` and
`defaultapps`) reported `Home lost focus`. Android's full-screen help prompt
held focus on this new emulator (M5). After acknowledging it, a single
`--only` retry passed all five in 50.15 s. `scripts/merge-native-checks.mjs`
verified the matching APK hashes and emulator configuration in `checks.json`
and `retry.json`. The merged result in `merged.json` covers 64 distinct modes.
The run shows a first-use setup problem. Repeatability of the other 59
scenarios and optional snapshot and presentation diagnostics is **not verified**.

**Startup passed three times.** With the PHEV 34 preview already visible,
`node scripts/native-perf.mjs --only-boot --resume --runs 3` sent the app
to the background, stopped the process and launched it with saved state.
Times in `boot.json` start at Android's activity start log. The first submitted
3D frame and the switch to the restored model are separate events.

| Launch milestone | Run 1 | Run 2 | Run 3 | Median |
|---|---:|---:|---:|---:|
| Dashboard first draw | 149 ms | 136 ms | 138 ms | 138 ms |
| Saved preview first draw | 204 ms | 171 ms | 164 ms | 171 ms |
| Model ready | 365 ms | 266 ms | 288 ms | 288 ms |
| First model frame | 394 ms | 269 ms | 307 ms | 307 ms |
| Restored model displayed | 1,457 ms | 1,322 ms | 1,431 ms | 1,431 ms |

**Rendering completed all 21 windows.** The same preview ran
`node scripts/native-perf.mjs --skip-boot --runs 3 --sec 10 --window-stats`.
Each row covers three ten-second windows. The first three measurements are
medians. Counts sum all three windows. Raw samples are in `perf.json`.

| Scenario | 3D submissions/s | Process CPU | PSS (MiB) | Missed deadlines | Janky/UI frames | Over budget/window frames |
|---|---:|---:|---:|---:|---:|---:|
| Idle | 0.00 | 1.5% | 171.0 | 2 | 2/63 | 2/63 |
| Orbit | 57.20 | 45.4% | 169.2 | 0 | 0/1,709 | 0/1,707 |
| Drive | 57.19 | 48.0% | 169.1 | 0 | 0/1,708 | 0/1,707 |
| X-ray | 57.20 | 50.2% | 169.9 | 0 | 0/1,709 | 0/1,707 |
| Power | 0.00 | 14.3% | 173.6 | 1 | 1/869 | 1/869 |
| Panels | 0.00 | 9.2% | 176.0 | 9 | 56/573 | 60/573 |
| Pages | 15.29 | 22.8% | 172.1 | 25 | 241/931 | 257/931 |

Filament submits frames on demand (`NativeSceneRenderer.java:2455–2489`,
`NativeSceneMeasurements.java:79–84`). A panel can animate while the 3D scene
sleeps. Display presentation rate is **not verified**. CPU uses process CPU
time divided by elapsed time, where 100% equals one core. PSS is proportional
set size after each window. Android `gfxinfo` supplies the UI and deadline
counts (`NativeBenchmark.java:3695–3705`). The last column counts separate
window callbacks over 16.67 ms (`NativeWindowMetrics.java:38–55`). No dropped
callbacks were reported. All 60 over-budget panel frames occurred in the
first panel run. The page-switching pattern persisted across runs (P7).

## Phase 1 · Review

The six passes covered transitions and failure paths, trust boundaries and
dependencies, unused code, repeated logic and forwarding layers, performance,
and ease of maintenance. The index of potential sites for each pass is in
`sites-*.tsv`. These searches guided inspection of the source, tests, lint,
R8 output and compiler inventory. Keyword hits alone do not establish a defect.
Binary-only inputs were checked through their consumers and packaging.
Their internal implementation is **not verified**.

### State transitions

These cross-module rules guided the correctness pass. They complement the
[bounded models](engineering/state-machines.md) and identify where an older
event or saved state can compete with a newer decision.

| Owner and trigger | Transition and invariant | Source |
|---|---|---|
| Trip engine receives READY or a timer tick | READY opens a trip. Losing READY parks it. Returning within ten minutes or while guiding resumes the same trip. Closing discards it only below both 0.2 km and 60 seconds of driving. Replayed READY must leave the original transition time intact. | `TripEngine.java:58–62,517–518,605–625,668–686` |
| Recorder closes or discards a trip, backup runs, process restarts | Clearing an open checkpoint must survive a later merge. The stored summary can identify a closed trip. A discard has no equivalent marker. See C2. | `TripRecorder.java:476–485`, `PersistBackup.java:267–270`, `TripStore.java:160–177` |
| Companion session changes with a pending signal batch | A queued flush drains in order. A session change cancels the callback, keeps non-vehicle updates and drops readings from the previous vehicle session. | `TelemetryBatch.java:14–33`, `MainActivity.java:207–223,3663–3683` |
| Climate request is staged, sent, confirmed or timed out | Staging holds the waiting state. A real request still pending at two seconds reaches the retry check and expires by four seconds. DEMO uses a separate 260 ms wait. A replaced request must not clear its successor. | `NativePanelClimatePending.java:5–15,71–81`, `NativePanels.java:635–666,813–827` |
| Renderer receives an asynchronous environment result | Selecting a new environment advances its generation. A completion can settle only the current generation on a live renderer. A failed first load can select the fallback. | `NativeSceneRenderer.java:1714–1746,1769–1782` |

### Module verdicts

Each row names a review area, its baseline file count and its physical source
lines. **—** means the pass found no actionable issue in that area at the
reviewed scope. An identifier refers to the open finding below. A clean cell
carries no guarantee about untested inputs or hardware. The last column gives
an example of the evidence examined for the row. Shared paths appear in more
than one verdict when a contract crosses modules.

| Area | Files | Lines | Correctness | Security | Excess | Abstractions | Performance | Agent-friendliness | Evidence examined |
|---|---:|---:|---|---|---|---|---|---|---|
| Shell | 16 | 15,539 | C11 | S4 | E1 | A1, A2 | — | M1 | Manifest, MainActivity, task slots, package lifecycle, dock, accessibility service, AIDL and nativeHome |
| Launch | 9 | 4,430 | — | — | — | — | P1 | — | Load tokens, resume cache, setup, control picker and foreground photo budget |
| Bridge | 3 | 360 | — | S4 | — | — | — | — | Companion access, climate replies and TelemetryBatch FIFO across resets |
| Audio | 15 | 4,737 | — | S3, S5 | E1 | A2 | P2 | — | Session handover, projection, lyrics, playback position, art downloads and cache |
| Backup | 3 | 708 | C1, C2, C4, C10, C11 | S1, S3 | — | — | P1, P3 | — | Legacy settings import, marker, WAL checkpoint, union and rotation |
| Desktop | 19 | 8,514 | — | — | — | — | P1, P7 | M1 | Editor cancellation, widget placement, clock subscriptions, snapshots and wallpaper workers |
| Panels | 6 | 2,013 | — | — | — | — | — | — | Panel attach, visibility, dirty queue, pending writes, rail and shared data |
| Controls | 22 | 5,728 | — | — | E1 | A2 | — | — | Climate confirmation, driving controls, opening gestures and timeout handling |
| Energy | 30 | 9,953 | C1 | — | — | A3 | P4 | M1 | Trips, navigation between history and detail, aggregates, range retention, graphs and power |
| Routes | 12 | 2,938 | C5, C6, C10 | S3, S5 | — | A2 | — | — | Forecast expiry, navigation, tile cache, geocoder, trip maps and fixes |
| Trips | 10 | 3,636 | C1–C6, C8, C10, C11 | S3, S4 | E1 | A3 | P3, P4, P5 | — | Recorder queue, READY changes, SQLite reads and writes, checkpoint recovery and export |
| Export | 4 | 830 | C8, C9 | S3, S5 | — | — | P5 | — | Selection, file names, QR session, token routing and read-only provider |
| QR | 4 | 1,322 | — | — | — | — | — | — | Embedded QR encoder, segment lengths, bit buffers and JVM coverage |
| Render | 18 | 8,757 | — | — | — | — | P6 | M1 | Filament request cancellation, ownership, frame timestamps, pacing, camera and asset streams |
| Effects | 30 | 4,567 | — | — | — | — | — | — | Lamp masks, glass, power flow, X-ray, wind, ground, plates and trim changes |
| Wheels | 17 | 2,155 | — | — | — | — | P6 | — | Embedded buffer checks, triangle limits, JNI copy lengths, cache validation and blur |
| Resources | 99 | 1,163 | — | — | E1 | — | — | — | Styles, drawables, fonts, material sources and compiled shader packaging |
| Build | 14 | 633 | — | S1, S2 | — | — | — | — | Gradle variants, dependencies, ProGuard, wrapper, npm manifest and lock |
| Release | 9 | 413 | C7 | — | — | — | — | M2 | Both workflows, version calculation, asset digest, channel manifest and signing inputs |
| Generate | 11 | 2,025 | — | — | — | — | — | — | NativeScene CJS generators, missing bodies, derived tyre data and wheel catalog |
| Author | 43 | 7,871 | — | S2 | — | A4 | — | M3 | Offline mesh, texture, material, icon, preview and thumbnail tooling |
| Vendor | 4 | 0 | — | — | — | — | — | — | Decoder wrapper and WASM as build inputs, source font and license |
| Deploy | 9 | 921 | C3 | S6 | — | — | — | — | PowerShell install, wait, share and watch paths inspected statically |
| JVM | 108 | 13,480 | — | — | — | — | — | M4 | JUnit XML, JaCoCo per-source rows, trip and scene ownership fixtures |
| Device | 47 | 16,430 | — | — | — | A4 | — | M1, M5 | Preview instrumentation, fake signals, timing and desktop fixture teardown |
| Contracts | 48 | 6,189 | — | S6 | — | — | — | M2, M4 | Node and Python tests, fixtures, skip lists, SQL extraction and command replay |
| Harness | 13 | 1,812 | — | — | — | — | — | M5 | APK checks, emulator runner, result merging, comparisons and live sampler |
| Formal | 9 | 1,124 | — | — | — | — | — | M6 | Java symbol scan, replay adapter, history bounds, fairness and result publication |
| Docs | 32 | 0 | — | S3 | — | — | — | M7 | README, engineering and feature contracts, images, license texts and link guard |

### Open findings

The priority order starts with preservation of current and backed-up data.
Severity estimates impact. Confidence rates the evidence for the specific
claim. **Observed** means a local check reproduced the stated result.
**Static** means the code path exists and its device impact is **not verified**.
**Advisory** means the installed or locked version matches a published range.
These statuses describe the baseline. Later tests and fixes are recorded by ID below.

Java basenames below resolve under `app/src/main/java/com/havalh6/viewer/`.
Test basenames use that package in `test` or `androidTest`. Paths and line
numbers refer to the baseline revision.

#### Correctness and data preservation

| ID | Severity | Confidence | Evidence | Invariant to check |
|---|---|---|---|---|
| C1 | High | High | **Observed** in SQLite. `TripStore.java:372–377` deletes old route points and marks their detail absent. `RangeLedger.java:44,240` and `TripStore.java:1177–1181` retain 40 cycles. `PersistBackup.java:180–181,235–238,256–265` merges both older copies without reapplying retention. In `retention.log`, trips with points grew from 30 to 31 and cycles from 40 to 41. The recovered point belonged to a row with `detail_kept=0`. | A backup or restore must respect deliberate pruning while recovering missing summaries. Check both generations and preserve points awaiting route reconstruction. |
| C2 | High | Medium | **Observed in two parts.** `TripRecorder.java:476–485` clears a discarded trip. `PersistBackup.java:267–270` accepts an older backup checkpoint when the local slot is empty. `TripStore.java:160–177` rejects already counted trips, but a discard has no summary. `retention.log` showed 0 → 1 checkpoint rows. In `observations.log`, the Java engine discarded an eight-second trip and reopened its prior state on restart within the merge gap. | Once discarded, the trip must stay closed through backup, restart and a new READY signal. The combined Android sequence is **not verified**. |
| C3 | High | High | **Static.** `scripts/deploy-car.ps1:28` and `scripts/deploy-emulator.ps1:28` reach `scripts/car-adb-common.ps1:64–68,413–418`. Both signature mismatch branches uninstall the package before proving a replacement can be installed. `scripts/watch-and-deploy.ps1:27`, `scripts/wait-and-deploy-car.ps1:113` and `scripts/wait-and-deploy-all.ps1:114` also reach the car branch. | A failed update should leave the installation and private data intact. Validate with a fake ADB command. Neither deployment helper was run. |
| C4 | High | High | **Static.** `TripStore.java:205–207` ignores the [SQLite insert result](https://developer.android.com/reference/android/database/sqlite/SQLiteDatabase#insert(java.lang.String,%20java.lang.String,%20android.content.ContentValues)). A returned `-1` still reaches transaction success and `TripRecorder.java:597–601` removes the batch. Separately, `PersistBackup.java:359–369` reports success on a checkpoint exception or empty result, allowing the main-file copy at line 215. | Remove buffered points only after every write commits. A failed WAL checkpoint must preserve the previous backup. Disk and WAL failures were not injected. |
| C5 | Medium | High | **Observed** against Java. `TripEngine.java:526,646,689–694` rebases integration after a clock reversal but accepts a negative GPS age. `observations.log` recorded no fix at +6,001 ms and a fix at −60,000 ms. `TripRecorder.java:96–100` stamps the callback on receipt, ignoring the [monotonic fix timestamp](https://developer.android.com/reference/android/location/Location#getElapsedRealtimeNanos()). | A sample must use an age between zero and its allowed maximum. A delayed callback must retain the age of its actual fix. |
| C6 | Low | High | **Observed arithmetic.** `TripStore.java:442–445,571–574,749–753,897–902` selects every stride and forces the last row. For 600 points and a cap of 300 the selected indices are 0, 2, …, 598, 599. `periods.log` also shows 801 for an 800 cap. | Share a bounded sampler and specify the one-point rule. Count any separately appended live points explicitly. |
| C7 | Medium | High | **Observed** by running the version block alone. `.github/workflows/release.yml:52–61` accepts both `v1.2.100` and `v1.3.0` as 10300. It accepts `v1.2.08` but Bash reports invalid octal and omits the code. See `version-check.log`. The documented preview/stable pairing is a separate case. | Accepted stable version components must be decimal, representable and collision-free. No tags or releases were created. |
| C8 | Medium | High | **Observed** equal stems for timestamps 800 ms apart in one second. `TripExport.java:153–155` uses local time to seconds. `TripRecorder.java:301–310,315–339,359–364` serializes concurrent jobs but publishes three files by independent renames. A failed later step can leave only some of the new files visible. | Two completed selections must keep distinct names. A failed publication must leave a consistent previous set. Android file replacement is **not verified**. |
| C9 | Medium | High | **Static.** `TripExportLink.java:83–105,115–119,139–170` sets expiry from the wall clock and checks it before accepting. Stop closes only the listening socket. An accepted request can outlive dismissal or the nominal five-minute lease. | Specify whether active transfers may finish. Enforce the chosen rule on expiry, replacement and dismissal, using an elapsed clock. |
| C10 | Medium | High | **Static.** `PersistBackup.java:165–168,186,215` assumes no other writer can change the database between checkpoint and file copy. `TripRecorder.java:137–143` shares the store with a separate thread in `TripMapWorker.java:50–55,83–117`. That thread writes routes, map status and places through `TripStore.java:457–473,592–597`. | A backup must represent a consistent database snapshot even if a map sweep runs concurrently. The second writer exists. An inconsistent backup under load is **not verified**. |
| C11 | High | High | **Observed precondition, static replacement path.** `TripRecorder.java:136–144,503–506,581–583` can save a first trip before a storage grant. With an existing backup, `MainActivity.java:1528–1532,1546–1556` requests a restart. `PersistBackup.java:90–115,317–318,372–382` checks only closed trips before replacing the local file. In `seed-check.log` that query returned zero with one checkpoint and one point, making a shared file with one closed trip eligible to replace it. | Preserve an active local trip when importing older history. The SQLite check exercised the count and branch condition. The Android restart and file replacement are **not verified**. |

#### Security and privacy

The dependency checks compared the npm lock with the configured registry
and the 18 resolved public Maven coordinates from `:app:dependencies
--configuration debugRuntimeClasspath` with OSV. The local reports are
`npm-audit.json`, `android-deps.txt`, `maven-queries.json` and
`maven-results.json`. No project source was submitted. Advisory coverage of
the vendored WASM, the pinned Draco source and compiled materials is **not verified**.

A local scan of 621 tracked text files found no private-key headers, common
provider token prefixes or quoted credentials matching the patterns in
`credentials.py`. See `credential-markers.log`. The check excludes history,
binary files, untracked settings and credentials outside those patterns.

| ID | Severity | Confidence | Evidence | Review boundary |
|---|---|---|---|---|
| S1 | Medium | High | **Advisory.** `app/build.gradle:234` resolves Snappy 0.4. `LegacyLevelDb.java:194–201` bounds the block and calls the decoder. The [reviewed Snappy advisory](https://github.com/advisories/GHSA-8wh2-6qhj-h7j9) lists 0.5 as patched. | Reachable during local legacy import. Android runtime impact is **not verified**. Rerun the migration fixtures before changing versions. |
| S2 | High | High | **Advisory.** `package-lock.json:1163–1165,1225–1227` locks nested Sharp 0.34.5 and direct 0.35.3. npm reports two high entries, Sharp and its dependent ndarray-pixels. The nested version matches [libvips](https://github.com/advisories/GHSA-f88m-g3jw-g9cj). Both versions match [libheif](https://github.com/advisories/GHSA-rgj7-g3m4-5g8c) and [librsvg](https://github.com/advisories/GHSA-wq5f-xc86-pv6w). | Host image processing. Count the affected dependency chains separately from Android runtime dependencies. Which affected codecs run on actual input files is **not verified**. |
| S3 | Medium | High | **Static.** `docs/vehicle-data/signals-and-limits.md:69–81` lists three outbound request types and describes database-only storage. `LyricsFetcher.java:122–135` sends track and artist queries. `MediaNowPlaying.java:846–870` sends and logs lookups. `TripMapWorker.java:118` logs both place labels. `PersistBackup.java:174–178,215` copies the database to shared storage, and `TripRecorder.java:316–341` can publish exports there. | Document the media and user-triggered flows, shared copies and logging alongside location use. No user data was used to check these paths. |
| S4 | Medium | High | **Static.** The public telemetry paths at `MainActivity.java:259–280,6776` and `TripRecorder.java:82–91,158–162` check keys or reserve local flags but do not authenticate the source. The command checks at `ImpulseViewerAccess.java:35–45` apply to a separate channel. | Treat readings as untrusted and preserve the local DEMO and climate-lease boundary. An unauthorized vehicle write was neither attempted nor established. Changing sender requirements would need compatibility review. |
| S5 | Medium | High | **Static.** `MediaNowPlaying.java:1077–1080,1148–1155` and `TripMapRenderer.java:148–156` buffer a full response and decode before limiting pixels. `ReverseGeocoder.java:88–91` and `TripExportLink.java:139–146` have no explicit input byte budget. | Bound encoded bytes, decoded dimensions and request metadata. Compare the existing forecast limit at `NativeWeather.java:144–162`. No oversized requests were sent. |
| S6 | Low | High | **Static.** `scripts/wait-and-deploy-car.ps1:41,59` and `scripts/wait-and-deploy-all.ps1:37,55` embed the same private network target. The checks in `scripts/test-docs.mjs:62–87` pass with it present. `network-markers.log` records locations only. | Keep deployment targets in local configuration. Check the guard against a synthetic example. No connection to the embedded target was attempted. |

#### Performance

These are places to measure before changing behavior. A measured workload
cost gives no estimate of the achievable improvement.

| ID | Severity | Confidence | Evidence | Measurement boundary |
|---|---|---|---|---|
| P1 | Medium | High | **Static.** `NativeHome.java:152` constructs the desktop. `NativeDesktopView.java:195–212,861–863` reads the shared backup synchronously on initial or provisional restore. `PersistBackup.java:144–150,398–408` reads the whole file. | The normal saved-state path can bypass the read. Delay on a storage grant or fresh install is **not verified**. |
| P2 | Medium | High | **Static.** `MediaNowPlaying.java:76,1099–1110,1164–1169` downloads art on a worker but returns to the main looper to crop, scale, JPEG-compress and Base64-encode it. The uncached bitmap path at line 807 also encodes. | Benchmark first artwork delivery separately from cache hits, including a track change during encoding. Android frame impact is **not verified**. |
| P3 | Medium | High | **Static.** `TripRecorder.java:168–194` runs the backup on the recording worker every ten minutes and on persistence requests. `PersistBackup.java:215,398–408` allocates a whole database-sized array. An early EOF returns that array with an unread zero-filled tail. | Check worker delay, allocation pressure and short reads with growing history. The frequency of short reads is **not verified**. |
| P4 | Low | High | **Observed** on host SQLite. `NativePanelEnergy.java:607–622` calls `TripStore.java:675–677` for the four periods at `NativePanelEnergyHistory.java:16–29`. The query plan scans trip_stops and groups in a temporary B-tree. Four queries took median 32.14, 196.65 and 1,671.75 µs at 100, 1,000 and 10,000 synthetic rows. | `periods.log`, SQLite 3.54.0 in memory, five warm-ups and nine batches of 20 sets. The workload used 7 days, 30 days, 365 days and all time. The fixed 365 days approximate the app's 12 calendar months. The largest case is a stress sample. |
| P5 | Low | High | **Static.** `TripStore.java:818–852` reads all start IDs even for a selection, then runs queries for the row, settings, stops and points per selected trip at lines 772, 243, 944 and 847. | Streaming limits memory. Preserve that property and test consistency if a trip closes between reading the IDs and aggregating the totals. Export throughput is **not verified**. |
| P6 | Medium | High | **Observed** against Java. `NativeSceneAssets.java:246–259,262–274` grows a byte stream, copies to a heap array and copies again into a direct buffer. For 1, 8 and 24 MiB synthetic inputs the thread allocated 3,146,080, 25,166,224 and 92,275,120 heap bytes, plus direct outputs equal to the inputs. | `ImportCost.java` and `import.log`. JDK thread allocation counters, three warm-ups, seven samples each. Median read times were 0.880, 5.373 and 5.477 ms. Cumulative allocation differs from peak live memory. This excludes GLB and HDR decoding. |
| P7 | Medium | High | **Observed** on the emulator. `NativeBenchmark.java:3604–3613` exercises `NativeDesktopView.java:517–540`. Across the three ten-second page-switching windows, 86/311, 92/316 and 79/304 frames exceeded 16.67 ms. The corresponding 90th percentiles were 22.19, 22.08 and 21.54 ms in `perf.json`. | Trace layout, drawing and buffer submission before attributing the delay to any method. The responsible stage and head-unit impact are **not verified**. |

#### Excess and abstractions

| ID | Severity | Confidence | Evidence | Decision before removal or extraction |
|---|---|---|---|---|
| E1 | Low | High | **Observed.** R8 `usage.txt` for the optimized preview lists all of `MediaPackages.java:9–39`, `NativePanelClimateGlyph.java:78`, `MainActivity.java:4035,4254` and `TripStore.java:389`. The resource shrinker marks `app/src/main/res/drawable/ic_phone_link.xml:4` unreachable and Android lint also flags it. No Java calls were found in the baseline. | Check other variants and dynamic resource lookups before deletion. `scripts/test-trip-recovery.mjs:16` uses the orphan cleanup declaration as a text delimiter. Shrinking already happens in this APK. |
| A1 | Low | Medium | **Static.** `MainActivity.java:610–615,634–635,648–661,673–685` exposes nine methods on AppLauncherBridge with only declaration hits in Java. Two directly forward calls, several post to a handler, and two wrap preference access. | Keep the active shell interface. Confirm public and reflective consumers before removing any of these specific methods. Thread dispatch is behavior. |
| A2 | Low | High | **Observed** in `clones.tsv`. Navigation resource switches repeat at `MainActivity.java:2634` and `NativePanelNavigationView.java:327`. Weather labels repeat at `NativeWeather.java:207` and `NativePanelClimateData.java:37`. Artwork filters repeat at `MediaNotificationListener.java:243` and `MediaNowPlaying.java:1085`. | Cover null inputs and different fallback labels before consolidating the shared parts. |
| A3 | Low | High | **Static.** The stride and endpoint choice in C6 appears four times, including the 800-point detail and live requests at `NativePanelEnergy.java:1595,1628`. | One tested index selection rule should cover route compaction, GPS, detail and live sampling. Keep pending live rows in chronological order. |
| A4 | Low | High | **Observed.** `scripts/build-ktx2-textures.mjs:73`, `scripts/build-lite-textures.mjs:16`, `scripts/patch-hev-trunk-materials.mjs:23` and `scripts/patch-hev-wheel-material.mjs:15` repeat GLB chunk parsing. The test fixture teardown repeats at `NativeDesktopTransitionCheck.java:612`, `NativeEditorGalleryCheck.java:555` and `NativeWallpaperCheck.java:342`. | Check byte preservation for the asset scripts and preference isolation for the three fixtures. The duplicate scan matched normalized seven-line windows in distinct files, so overlapping hits count as one lead. |

#### Working with the code and tests

| ID | Severity | Confidence | Evidence | What to preserve or verify |
|---|---|---|---|---|
| M1 | Medium | High | **Observed.** `MainActivity.java:39` has 14,206 lines in its file. The compiler inventory counts 131 methods, constructors or lambdas that test mutable fields and write fields (`scripts/formal/Inventory.java:152–172`). Other large entry points are `NativeBenchmark.java:32` (3,817 lines), `NativeSceneRenderer.java:62` (3,046), `NativePanelEnergy.java:39` (2,776) and `NativeDesktopEditor.java:69` (2,649). | Use the transition inventory to trace lifecycle ownership and callbacks before splitting any of these classes. |
| M2 | Medium | High | **Static with local comparison.** `.github/workflows/ci.yml:21–29` turns an attempted asset fetch failure into a warning. `scripts/run-tests.mjs:32,44–47` can then skip four contracts. The public and asset-backed runs demonstrated the difference in coverage. | Distinguish expected fork skips from a failed authenticated fetch. A failure on hosted CI is **not verified**. |
| M3 | Low | High | **Observed.** `scripts/render-wheel-thumbs-pw.mjs:1–6` imports Playwright. It is absent from the root npm manifest and lock. The local module import returned `ERR_MODULE_NOT_FOUND` in `thumbnail-import.log`. | Clarify the optional prerequisite or retire the tool if the other thumbnail path is sufficient. No browser or install was needed for this check. |
| M4 | Medium | High | **Static.** `scripts/test-trip-recovery.mjs:15–30,61–66` matches source text and executes selected SQL. It checks prune and close but omits the backup merge in C1. `NativeSceneLoadOwnershipTest.java:36–40` reflects into a non-public Filament constructor to stub asset ownership. | Add behavioral coverage around restore and ownership before moving methods or upgrading Filament. The 821 passing host tests leave Android framework interactions outside the JVM run. |
| M5 | Low | High | **Observed.** `NativeBenchmark.java:96–97,3483–3486` waits 5.9 s and reports a generic focus failure. `scripts/native-checks.mjs:71–89` captures a failed mode without identifying the foreground window. The first five failures occurred with a fresh emulator. `first-window.txt` captured Android's full-screen prompt. | Check the focused window in the disposable test setup and keep original failures visible after retries. |
| M6 | Low | High | **Observed.** `scripts/formal/check.py:87–97,109` retains the previous verification summary when only regenerating the inventory. `inventory-age.log` shows the decision file changed while the summary timestamp stayed fixed. The summary contains counts without a revision or source digest. | Record the verified input identity, or label the summary as a prior run. The full checker run in phase 0 produced a fresh result. |
| M7 | Low | High | **Static.** `docs/engineering/assets-build-and-devices.md:73–87` points readers to model URL parameters and three JavaScript functions absent from the native source. `NativePanelClimatePending.java:3` still attributes the contract to WebView. | Direct current maintenance to the Java trim paths at `NativeSceneRenderer.java:658–684`. Keep migration history explicitly dated. |

## Phase 2 · Regression tests

**Partial.** The new tests detected 348 additional mutations. All 1,039
mutations ran, and 25 survived. A property for every historical fix and
elimination of every mutant are **not verified**. No production code changed.
The phase 1 findings remain open. Performance on the head unit was not measured.

### What was exercised

The [testing guide](engineering/testing.md#mutation-testing-and-native-sanitizers)
has the repeatable commands. The local evidence below is relative to
`build/prove-and-prune-00c7158/phase2/`. The asset-backed runs used the available
local models. Their equivalence to the pinned bundle is **not verified**.

| Check | Result | Evidence and limits |
|---|---|---|
| Debug JVM | 912 passed in 116 suites, up from 821 in 108. No skips, failures or errors. | The eight new `*PropertyTest.java` files contribute 91 tests. Inputs include seeded signal histories, malformed checkpoints, interrupted trips, zero timestamps and threshold values. Some recovery sequences exercise the engine API directly. Their ordering in the live recorder is not verified. |
| Climate indicator | Three more tests passed in a separate JVM. | `ClimateIndicatorTest` drives the compiled view controller with controlled callbacks. `comparison.log` counts both sets of JUnit results separately. |
| Node and SQLite | All 41 contracts passed with models. | `node-local.log`. `test-trip-recovery.mjs` executes the merge SQL from `PersistBackup` for the 64 ordered pairs of subsets of three trips, twice per pair. It checks sorted trip rows, local precedence on conflicting end times and daily sums including nulls. A separate source check requires the rollup call before commit. Removing that call, omitting the merge, replacing local rows or changing the aggregator triggers failures. This narrows M4. Android transaction execution is not verified. C1, C2 and C11 remain open. |
| Public checkout | Documentation, vehicle intent replay, the debug build, APK validation, 14 Python tests and the existing model checks passed. The Node run passed 37 contracts and skipped four that need models. | `docs-validation.log`. The existing models checked 577,987 prefixes against Java and 96 restore lifecycle states. This is the existing CI suite. No new model was introduced. |
| Additional negative controls | Eight of eight detected individually. | `individual-controls.log` records intentional changes in blink timing, window travel, roof limits, rim radius, pressure conversion, price precision, camera rotation and graph sampling. An initial check missed truncation of the second price. Both prices now have fractional inputs. These controls are outside the PIT totals. |
| Native decoder | Both AddressSanitizer with UndefinedBehaviorSanitizer and a separate ThreadSanitizer build passed on macOS arm64 with Apple Clang 21. | `verified-address,undefined.log` and `verified-thread.log`. Each ran four concurrent readers on six generated Draco meshes of 1, 341, 342, 1,023, 1,024 and 1,025 triangles, covering both sides of the vertex and face block boundaries. All 24 round trips and 12 rejected inputs passed per build. This checks the host decoder and JNI adapter. Android native memory safety and races in Java are not verified. |
| Optimized preview | APK validation passed with two DEX files, 251 assets and 32 GLBs. All 20 selected Android checks passed. | Android 9 arm64 emulator, 1920×720 at 160 dpi, simulated data. See `preview-final.log`, `preview-final-hashes.txt` and `final-integration.json`. The other preview scenarios were not rerun in this phase. |
| Indicator on Android | Both phases passed at animator scales 0 and 1. With animations disabled, waiting and retry had opacity 0.80 and 0.65. With animations enabled both changed by more than 0.02 between samples. | The strengthened check used a rebuilt test APK and the same preview app digest. `preview-checked-hashes.txt`, `checked-climate-0.log` and `checked-climate-1.log` record the APK hashes, actual settings, animator state and samples. Both checks include detaching the view and testing for stale feedback. |

Two initial climate runs failed the existing expanded sidebar check on a
narrow virtual display. A size override left the app at 720×640. The new
indicator check had completed in both runs. The passing runs used a separate
virtual display configured at the target size. The original failures are in
`climate-0.json` and `climate-1.json`. Narrow display behavior remains open.

### Historical coverage

The review used 554 reachable commits at the snapshot, including 515
non-merge commits. The table groups all 132 non-merge subjects beginning
with `fix(`, `fix:` or `fix `, case insensitive. Each hash appears once in
the commit column. Only 43 touched a path that still exists under the same
name. Path overlap alone cannot identify surviving behavior. The native port
in `17665ab` and web UI removal in `38712df` changed the test surface.
The table names related checks and gaps by area. Individual reproductions
of retired WebView, Three.js and pixel-level behavior are **not verified**.

| Area and count | Commits | Current checks and limits |
|---|---|---|
| Timing, editor and climate (1) | `00c7158` | Frame budgets and cancellations in `FrameAndGesturePropertyTest`. Popup ownership, deadlines and echoes in `HandoffPropertyTest`. `ClimateIndicatorTest` covers animation callbacks. |
| Removed web UI, diagnostics and delivery (11) | `771d694` `0eb39e2` `ec23b27` `147d011` `25471a7` `6adacbf` `4ce87b8` `f3c8a88` `48d11a9` `a231691` `e7de686` | `NativePresentationPropertyTest` covers graph restarts. Native contracts replace old canvas checks. No tracked `.sh` files remain. WebGL diagnostics, legacy bundling and script checkout on the device are not verified. |
| Telemetry, caller identity and handoff (5) | `e307d41` `4606353` `94a21dc` `20efc2a` `6badca7` | `HandoffPropertyTest`, `TelemetryBatchTest`, `ImpulseViewerAccessTest` and the vehicle intent contract cover session changes, queues and caller identity. Physical wallpaper switching is not verified. |
| Trips, backup, export and range (6) | `5172b8c` `994233a` `30fc70d` `01f6911` `44960fb` `7234234` | `TripEnginePropertyTest`, `TripInputPropertyTest`, `TripCheckpointPropertyTest`, `TripExportPropertyTest`, `RangeLedgerPropertyTest`, `PersistBackupTest`, the SQLite cases and Android `energypopup`. Backup durability after OS failure is not verified. |
| Climate controls and forecasts (14) | `0a82b1a` `42d113f` `bfed031` `97d2e8c` `50f14da` `cbea8d5` `ec0a602` `62c452f` `72c17d9` `020542e` `012bc5d` `13a1c75` `712f15c` `adef692` | `HandoffPropertyTest` and Android `climate` cover sync, recirculation, fan hits, pending states and popup behavior. Exact typography, forecast fit on every display and original gestures are not verified. |
| Desktops, gestures, wallpaper and cameras (17) | `98602bd` `cc4c02e` `852be89` `f0c0dbb` `a5be026` `292ec46` `e57ddf9` `18abf86` `26d1a34` `873c21e` `7da4602` `fb975ca` `1994767` `a52f934` `7fa087d` `f35e38c` `710b4eb` | `FrameAndGesturePropertyTest`, `NativePresentationPropertyTest`, `NativeDesktopSwipeTest`, Android `desktopswipe`, `desktopcamera`, `transitions`, `editorgallery` and `navigation`. Remote wallpaper scheduling and individual visual flashes are not verified. |
| Openings, tyres and driving controls (11) | `ce64627` `584ffdc` `032b199` `f3fe730` `0624060` `5c61bb3` `3853c91` `06fa3b7` `cfabb07` `59f373b` `450dcb1` | `HandoffPropertyTest`, `TripInputPropertyTest`, `NativeSceneOpeningStatusTest`, Android `status`, `tyres` and `openings`. Real signal cadence, warning placement and all color variants are not verified. |
| Rail cards, projection, power and navigation (8) | `a5f24a8` `88170fc` `743954a` `bff8c90` `f491cb6` `e06ed55` `1743eee` `b4b23b8` | `NativePresentationPropertyTest`, `NativePanelPlaybackTest`, `NativePanelPowerTest`, Android `projectionmedia`, `graphs` and `powerart`. OEM app launch and every clipping case are not verified. |
| Rendering, setup, shadow and appearance (19) | `8064439` `505e128` `6dc7d0f` `83ffeef` `b84fbd6` `99cc4f9` `6a87664` `be69559` `a4b3c1a` `638d227` `4d5e707` `9f2e6b6` `19cc33f` `657f966` `6c343a4` `cf19971` `aa8045c` `8a5f2ae` `009a34a` | `NativePresentationPropertyTest`, `NativeSceneLoadOwnershipTest`, `NativeSceneGroundShadowTest`, Android `bodyframes` and `lighting`. The rolling shadow change in `505e128` was reverted in `6ad6c84`. Old shader timing and pixel parity are not verified. |
| Wheels, steering and blur (21) | `389df75` `c6790c7` `dbb1fc2` `2824f6f` `f169adf` `6094598` `d1bfc05` `bb2f74a` `0d60ca1` `a8c3f92` `55747fb` `f0bdc19` `ed1a746` `9d97fb7` `6b739ea` `c05ca34` `15c7fff` `4687768` `c066bd3` `5931f13` `30faaff` | `NativePresentationPropertyTest`, `NativeRimFitTest`, `NativeSceneWheelBlurTest`, the native mesh round trips and Android `rimmotion`. Color, wobble and every model at every speed are not verified. |
| Lamps and lenses (11) | `bf049da` `60f1b55` `b6811cd` `ab2efd0` `5a42746` `76ce9cb` `5c301be` `77e56e2` `276c8a7` `5bbfa82` `47eb843` | `NativePresentationPropertyTest`, `NativeLampMaskTest`, `NativeSceneGtRunningLightsTest`, Android `lamps` and `lighting`. Legacy lens extraction and mobile bloom parity are not verified. |
| Roof geometry and travel (8) | `01317df` `5626e10` `95b84f9` `5d84a4c` `ea8881c` `c8fd3e8` `d384a50` `fe897b7` | `NativePresentationPropertyTest`, `NativeSceneRoofMotionTest` and Android `openings` cover travel, lift, tilt and panel ownership. Earlier dimensions and mesh borders are not verified. |

Other relevant changes include `1d86669` for READY, sleep and guidance,
`5f2a6eb` for swipe interruptions, `820cf58` for latched window readings,
`51f4405` for tyre signals, `4c957dc` for duplicate media metadata and
`9758158` for retaining the previous car until the next body is visible.
The corresponding checks are in the trip, handoff and presentation tests
and the Android `bodyframes` scenario. The historical inventory is in
`history-map.tsv`.

The all-state GitHub issue queries returned no entries on `origin` and
15 entries on `upstream`. Thirteen were pull requests. Both issues were open
and had no comments. Issue #9 concerns intermittent trip distance.
`TripEnginePropertyTest` compares live and final distance under sampled
speeds, delayed odometer ticks, gaps and resets. Issue #14 concerns stale or
inaccurate pressures. `TripInputPropertyTest` checks bar, kPa, psi and all
corner flags. Neither issue was reproduced on the car. The checks for
PR #2 cover command handoff and the checks for PR #5 cover projection and
fractional price arithmetic. OEM CarPlay launch and physical keypad input
are **not verified**.

### Mutation results

The baseline ran the 14 targets together with the original JVM tests.
The documented `debugOnlyMutationTest` command reproduced all 1,039 original
site results in `baseline-repeat/mutations.xml`.
The second run isolated `NativePanelClimatePulse` to give it controlled
Android callbacks. Both runs used PIT 1.19.4 with `DEFAULTS`. SHA-256 digests
of the 14 production class files matched. The comparison matched every
mutation by class, method, descriptor, mutator and instruction index.
All 666 previously detected faults stayed detected. Another 271 survivors
and 77 uncovered faults were detected. One formerly uncovered fault now
runs and survives. The detected share rose from 64.1% to 97.6%.

| Target | Total | Killed before | Survived before | Uncovered before | Killed after | Survived after |
|---|---:|---:|---:|---:|---:|---:|
| `ClimateHandoff$Replies` | 4 | 4 | 0 | 0 | 4 | 0 |
| `ImpulseViewerAccess` | 30 | 21 | 0 | 9 | 30 | 0 |
| `NativeClimatePulse` | 76 | 65 | 11 | 0 | 76 | 0 |
| `NativeDesktopEditorGesture` | 65 | 57 | 8 | 0 | 62 | 3 |
| `NativeFramePacing` | 29 | 23 | 6 | 0 | 29 | 0 |
| `NativePanelClimatePending` | 34 | 28 | 2 | 4 | 34 | 0 |
| `NativePanelClimatePulse` | 32 | 0 | 0 | 32 | 32 | 0 |
| `NativeScenePresentedFrames` | 38 | 34 | 3 | 1 | 38 | 0 |
| `RangeLedger` | 106 | 60 | 36 | 10 | 103 | 3 |
| `TelemetryBatch` | 8 | 8 | 0 | 0 | 8 | 0 |
| `TripEngine` | 409 | 250 | 149 | 10 | 398 | 11 |
| `TripExport` | 73 | 50 | 17 | 6 | 66 | 7 |
| `TripSignals` | 72 | 54 | 13 | 5 | 72 | 0 |
| `TripState` | 63 | 12 | 50 | 1 | 62 | 1 |
| **All targets** | **1,039** | **666** | **295** | **78** | **1,014** | **25** |

The final uncovered count is zero for every target. See
`baseline/mutations.xml`, `final/main.xml`, `final/pulse.xml`,
`comparison.log` and `verify-results.log`. The counts apply to the specified
classes. Android persistence, UI composition and other classes outside this
set have no PIT score here.

### Surviving mutations

The following explanations come from source inspection. Equivalence across
all inputs is **not verified**. All 25 remain in the denominator.

| Source lines at the snapshot | Count | Why the current tests cannot distinguish the change |
|---|---:|---|
| `NativeDesktopEditorGesture.java:26–27,58` | 3 | At the exact fold the two wiggle expressions agree. A source index of zero also equals the fallback. |
| `RangeLedger.java:253–254,274` | 3 | Adding zero leaves accumulated distance unchanged. When the previous odometer is NaN the later inequality also initializes the reference. |
| `TripEngine.java:325,499,692–693,711,713,716,787` | 8 | Zero navigation time rounds to zero. Equal peaks, zero elapsed time and zero fuel or energy usually preserve the totals. Identical odometer readings already return before the delta test. |
| `TripEngine.java:423,808,829` | 3 | These guards handle an absent standing baseline or a closed trip. The tested event sequences could not make the alternate branch affect an emitted point, setting, stop or summary. |
| `TripExport.java:55,87,126–127,146,148,184` | 7 | Null selection still reads as empty, though mutability can differ. A leading query is rejected either way. Extra QR edge cells are light. Ordinary file input and ZIP entry finalization mask loop and close changes. Both numeric paths produce the same text at the boundary. |
| `TripState.java:149` | 1 | An empty key passes to the unknown-key case and still has no effect on decoded state. |

## Phase 3 · Critical state machines

**12 counterexamples across seven existing findings.** The additional Java
comparisons matched on 105,434 prefixes. TLC also explored 518 distinct
states across eight separate finite graphs. The graph totals come from
complete searches of the baseline invariants. The individual obligations
below were then checked separately. Their failing searches stop early and
do not add to these totals.

The check uses TLA+ with TLC 2.19 on JDK 21. This project already has a
Java observation adapter. TLC can use the debug classes for deterministic
inputs and check temporal properties under weak fairness for asynchronous
work. The scope follows the [phase 1 invariants](#state-transitions) and the
high-severity data preservation findings. GPS age and the second database
writer are part of the trip and backup paths. The remaining audit findings
are outside these models. No production behavior changed.

Run `python3 scripts/formal/check.py --critical --offline` with the cached
dependencies. See the [model descriptions and bounds](engineering/state-machines.md#critical-models).
The runner writes `build/formal/critical/results.json` and one TLC log per
search. Both runs returned status 1 and produced identical JSON summaries.

```text
105434 Java prefixes, 518 graph states, 12 counterexamples
```

| Model | Bound | Distinct states or prefixes | Result |
|---|---|---:|---|
| `Session` | 8 inputs, depth 5 | 37,449 | Java batch delivery, pending order and post counts matched, including a session change. |
| `Guidance` | 9 inputs, depth 5 | 66,430 | Java READY and parking state matched at the ten-minute merge and one-hour guidance boundaries. |
| `Closure` | 6 inputs, depth 4 | 1,555 | Java kept and discarded counts matched at the 200 m and 60 s thresholds. |
| `ClimateWrites` | 2 requests, 9 sampled ages, 1 key | 113 | The Java timing helpers matched. A retry delivered at 4,000 ms before the expiry callback could not send. The callbacks respected ownership and settled under fair dispatch, expiry and retry delivery. |
| `EnvironmentLoad` | 2 selections, up to 4 generations | 78 | No stale result installed after replacement or release. Fair completion resolved all jobs. |
| `TripRecovery` | 1 active ID, 2 copies, 1 restart | 64 | A closed summary blocked reopening. Discard and first-trip preservation failed. |
| `HistoryMerge` | 31 detailed-trip candidates, 41 cycles, 2 copies | 72 | Missing summaries and points awaiting a route survived. Both pruning checks failed. |
| `PointFlush` | 2 points, 1 transaction | 18 | Rollback preserved the batch. An unchecked insert result allowed loss. |
| `BackupCopy` | 2 checkpoints, 2 reads, 1 possible writer | 143 | Busy stopped publication. Two uncertain checkpoint outcomes and one concurrent copy failed their checks. |
| `InstallUpdate` | 2 targets, 1 removal and 1 retry | 18 | Both targets allowed a failed update after removal. |
| `FixAge` | 2 delivery ages, 4 sample times | 12 | Java used the receipt time. Both freshness checks failed. |

### Counterexamples

Each name below identifies a log file with the same stem. The rows give
the action sequence with the branching choices from the TLC state dump.
A failing invariant establishes a witness in that model. The two GPS
checks invoke the Java engine. Full Android, disk, process restart and
installer reproductions are **not verified**. No deployment ran.

| Finding | Property | Observed trace and consequence |
|---|---|---|
| `C11` | `FirstTripSurvives` | Record the first trip without storage access → restart after a grant with older shared history. The closed-trip count is zero. Seeding removes the open checkpoint and its point. |
| `C2` | `DiscardStaysClosed` | Record → back up → discard while parked → back up again → restart within the gap. The merge copies the old checkpoint into the empty slot and the original ID becomes active again. |
| `C1` | `PrunedDetailStaysAbsent` | Close trip 31 with the oldest route already built → absorb the older copy. The oldest point returns while its detail flag remains off. |
| `C1` | `RangeBound` | Add cycle 41 and prune cycle 1 → absorb the older copy. The database again holds 41 cycles and their samples. |
| `C4` | `NoLostPoint` | Insert the first point → the second insert returns −1 → commit → clear the batch. Only the first point is durable. |
| `C4` | `ExceptionKeepsBackup` | First checkpoint succeeds → second throws → begin copying → publish. The previous backup is replaced without a confirmed checkpoint. |
| `C4` | `EmptyKeepsBackup` | First checkpoint succeeds → second returns no row → begin copying → publish. The same replacement is allowed. Neither trace establishes corruption of the new file. |
| `C10` | `ConsistentSnapshot` | Both checkpoints succeed → read the first chunk → a map commit reaches the main file → read the second chunk and publish. The revisions differ. **Conditional** on a visible main-file change between reads. A WAL-only commit passed. Actual journal behavior is not verified. |
| `C3` | `CarPreserved` | Signature mismatch → uninstall succeeds → push fails. The model has no installed package or private data left. |
| `C3` | `EmulatorPreserved` | Signature mismatch → uninstall succeeds → replacement install fails. The previous package and data are absent. |
| `C5` | `NoNegativeAge` | Receive a fix → roll the wall clock back 60 s → sample. Java accepts a fix with a negative age. |
| `C5` | `CallbackKeepsAge` | Deliver a fix 5,001 ms after capture → sample immediately. Giving Java the receipt timestamp makes the simulated old fix appear fresh. |

Local validation artifacts are under `build/prove-and-prune-00c7158/phase3/`.
The isolated negative controls in `controls.log` changed scheduling, the two
trip thresholds, climate timing, retry ownership, the retry deadline, stale
render handling, rollback, recovery of a closed summary, route retention,
the prune flag, busy handling, installer fairness and the GPS cutoff. All
14 were detected. A separate copy of the history model restored both the
point and its flag. The check still rejected it (`flag-restoration.log`).
An adapter using the original GPS capture time passed both the immediate
delivery baseline and the delayed callback check across 12 states
(`capture-control.log`). These controls were temporary. They are excluded
from the counterexample count.

The standard host checks in `ci.log` passed 912 JVM tests and 14 Python
tests and retained the earlier 577,987 Java prefixes and 96 restore states.
The asset-free run passed 37 Node contracts and skipped four. All 41
passed with local models in `node.log`. Performance and behavior on the
head unit are **not verified**.

## Phase 4 · Counterexample tests

**All twelve original traces now pass their regression checks.** Ten cover
Android behavior and two cover deployment helpers. These checks address
seven findings within the bounds below.
The [phase 3 table](#counterexamples) remains the record of the original failures.

The [persistence scenario](engineering/testing.md#other-functional-checks)
uses Android SQLite on a disposable Android 9 emulator. It isolates the
database paths and clocks, and calls the application methods for restore,
recording, point flush, map updates, copying and GPS sampling. The initial
run used the original decisions with those inputs exposed to instrumentation.
All ten corresponding assertions failed in `a4red.log`. The installer test
called the actual PowerShell functions with a substitute command.
Local logs for this section are in `build/prove-and-prune-00c7158/phase4/`.

| Finding and checks | Result and evidence |
|---|---|
| C11 · `FirstTripSurvives` | Passed in `a4first.log`. A late grant merged older history without replacing the local checkpoint or its point. The next READY resumed the recorded ID. |
| C2 · `DiscardStaysClosed` | Passed in `a4discard.log`. A discard deletes points, settings and the checkpoint together. The merge imports closed history and leaves the current checkpoint alone. `PreviousAlone` and `OlderCheckpoint` also cover a lone previous generation and a richer previous copy with a stale checkpoint. |
| C1 · `PrunedDetailStaysAbsent`, `RangeBound` | Passed in `a4retention.log`. After merge the live database and its backup contained 31 summaries, 30 detailed trips in the complete-route case, or 40 cycles and their samples in the range case. `MixedHistory` checks the legacy route exception. |
| C4 · `NoLostPoint` | Passed in `a4points.log`. A SQLite trigger aborted the second insert. Both points stayed buffered, neither committed, and a retry saved both. A delayed close must preserve the next trip's checkpoint. Failed batches remain in memory. Recovery after process death during persistent write failures is **not verified**. |
| C4 · `EmptyKeepsBackup`, `ExceptionKeepsBackup` | Passed in `a4wal.log`. A cursor factory injected an empty result and an exception at the second checkpoint. The previous bytes were unchanged and the backup did not rotate. |
| C10 · `ConsistentSnapshot` | Passed in `a4snapshot.log`. A real map update raced a split file read with WAL disabled. The writer completed and the copy matched the original. Removing the transaction produced bytes matching neither revision in `mutation-android.log`. Frequency on a vehicle is **not verified**. |
| C5 · `NoNegativeAge`, `CallbackKeepsAge` | Passed in `a4gps.log`. Sampling rejects a negative age and a 5,001 ms delivery delay. A 4,000 ms delivery delay plus 1,000 ms before sampling passed. One more millisecond expired it. |
| C3 · `CarPreserved`, `EmulatorPreserved` | Passed in `install/after.log`. Before the fix, `install/before.log` recorded both uninstall commands followed by simulated transfer or replacement failures. The helpers now stop on an incompatible signature, including during the car's package manager fallback. The watcher stops polling on that error. |

PowerShell 7.7.1 (`install/powershell.txt`) ran the actual install functions
with a simulated ADB command. The [installer test](../scripts/test-install-update.ps1) covers 13
fixed cases plus 32 seeded attempts per target, tracking the installed version
after every update. A separate case runs the watcher with simulated discovery.
The suite failed against the original scripts and when each of the five guards
was removed separately in `install/check-*.log`. A separate executable wrote
the mismatch to stderr with exit codes 0 and 1. All 12 combinations of
three install paths, two exit codes and two native error preferences stopped
without an uninstall in `install/standin.log` and `install/standin-traces/`.
No deployment ran. Device
package manager behavior and private data on a physical device are **not verified**.

Two further failure paths surfaced while testing the changes.
`LegacyPair` lost a summary when two version 3 databases held distinct
trips. `LegacyPrevious` left restoration unarmed when only the richer
previous generation was version 3. Both failed in `a4legacyred.log` and
passed in `a4legacy.log` after migrating older sources in private copies.
Both original files stayed byte-identical. `RetryClosure` first refused
an insert into the point table, then refused the summary on retry. The
exception in `a4retryred.log` escaped the callback. In `a4retry.log` the
second retry kept exactly one copy of the point, stored one summary and
preserved the next trip's buffer and checkpoint. This test controls callback
delivery. The 15-second wall-clock interval is **not verified**.

The new seeded tests check each step of 3,000 parking and navigation events,
1,500 driving and finish events, 1,000 GPS samples, 2,000 climate events,
1,200 session events and 100 renderer histories with 64 selections or
responses followed by draining remaining work. The host compiles the actual
dispatch and completion methods with simulated callbacks and GPU installation.
On Android the suite checks 160 history operations and 201 point-buffer steps.
The eight isolated controls in `controls/` each failed an assertion when a
clock, guidance, distance, delivery, ownership or session check was weakened.

The updated critical search visited 105,434 Java prefixes and 376 graph
states across separate searches. The bounds are in the
[model descriptions](engineering/state-machines.md#critical-models).
The recovery graph has 55 states, history 72, point flushing 10, copying
25, GPS 12, installation 11, climate 113 and environment 78. Before the
installer fix, `critical-final/results.json` showed the two remaining C3
violations. The new graph terminates on signature mismatch and retains the
car's transfer and reconnect paths. Both searches passed in `install/critical.log`
and `install/repeat.log` with byte-identical JSON summaries.

```text
105434 Java prefixes, 376 graph states, 0 counterexamples
```

The 20 persistence cases passed on the debug and optimized previews in
`a4retry.log` and `bench4retry.log`. A temporary debug runner also ran the
existing close and rollback test with those cases in `previous-recovery.log`.
The standard host run in `host-final.log` passed 915 JVM
tests in 116 suites, 14 Python tests, the public debug APK check and
577,987 Java prefixes with 96 lifecycle states. Node passed 37 contracts
without the private assets and skipped four. All 41 passed with assets
in `node-final.log`. The host and Node reruns after the installer change
matched those counts in `install/host.log` and `install/node.log`.
Android lint reported zero errors and 152 warnings
in `lint-results-debug.xml`, the same counts as the baseline.
Android tests reopen SQLite files and simulate grants. A full process kill,
physical storage failure, real GPS delivery and head-unit performance are
**not verified**.

## Phase 5 · Explicit transitions

The five [phase 1 rules](#state-transitions) now have explicit
[transition owners](engineering/state-machines.md#runtime-transitions).
The checkpoint format and the SQLite schema are unchanged. Local evidence
for this section is under `build/prove-and-prune-00c7158/phase5/`.

| Flow | Check and result |
|---|---|
| Trip lifecycle | `TripEnginePropertyTest` passed. Restore over a driving or parked trip tripped the assertion before replacing the trip. The replay and threshold cases still passed. |
| Checkpoint ownership | `TripCheckpointPropertyTest` passed. A delayed close preserved its successor. The Android cases `CloseRollback` and `CheckpointStaysLocal` also passed. Two archives with later timestamps and the same trip ID left the local payload and timestamp intact. |
| Telemetry | `TelemetryBatchTest` passed. A nested drain failed before consuming the tail. The next post delivered the remaining signals in order. The session replay calls the production filter. |
| Climate | `NativePanelClimateTest` passed. Early, repeated and late retries tripped assertions. The 2,000-step command test also compared the displayed phase after each step and checked a replacement after the old retry fired. |
| Renderer | `test-native-restore.mjs` passed. Two imports of the same name yielded one superseded callback and one installation. A duplicate reply failed before another upload. The 100 seeded histories included replacement, failure, fallback and release. |

Removing one guard per flow in a temporary checkout made the four targeted
JVM tests and the renderer test fail (`controls/guards.patch`, `controls/jvm.log`,
`controls/renderer.log`). An injected one-millisecond change to the SQLite
timestamp during a merge failed the debug check before commit
(`controls/merge.patch`, `merge5b.log`).

Independent review found that closing an imported HDR stream could throw
after a successful read. A test using the real worker with a throwing
stream reproduced two replies (`hdr5red.log`). The worker now posts once
after closing the stream. The test passed with one installation for a valid
read and one failure for an empty read. It substitutes the decoder and the
GPU call. The review also prompted a separate lower-bound test for an
already queued climate retry at 1,999 ms. Removing only the minimum age
check caused that test to fail (`controls/lower.log`).

The first debug run exposed a mismatch between the runtime assertion flag
and the compiled Android assertions (`android5a-error.log`). The debug
build now gates both verification reads together. The optimized build skips
them. All 22 persistence scenarios passed in both previews on a disposable
Android 9 emulator (`android5final.log` and `bench5final.log`). Lint reported zero
errors and the same 152 warnings as phase 4 (`lint-compare.log`).

The [host checks](AGENTS.md#local-checks) passed 922 JVM tests in 116 suites,
14 Python tests and the public debug APK check (`ci-final.log`, `jvm-counts.log`).
Node passed 37 contracts in the public checkout with four asset-dependent
skips. All 41 passed with the local bundle (`node5final.log`). The standard
TLC run compared 577,987 Java prefixes and explored 96 lifecycle states.
The [critical checks](engineering/state-machines.md#critical-models) ran
with the phase 4 bounds and Java assertions enabled (`crit-final.log`).

```text
105434 Java prefixes, 376 graph states, 0 counterexamples
```

The host simulates the command transport and GPU upload. On-car behavior,
rendering cost and startup time are **not verified**.

## Phase 6 · Fixes and removals

This phase starts from the phase 5 tree. Local evidence is under
`build/prove-and-prune-00c7158/phase6/`. The baseline line numbers above
still refer to the original revision. The changes to sharing, logging, data
limits, version validation, authenticated asset fetches and deployment
configuration were approved before implementation.

### Data and dependencies

| Finding | Evidence and status |
|---|---|
| **C1–C5, C10–C11** | Retested the phase 4 and 5 fixes. Both Android previews passed the recovery, checkpoint, READY, GPS and concurrency cases. `psFinal6.log` records 77 installer cases, one watcher case and six destination cases with simulated ADB. |
| **S1** | A dependency check rejected 0.4. The updated 0.5 passed the JVM migration fixtures, then failed on Android 9 with `NoSuchFieldError` for an Unsafe field (`androidCheck6.log`). The Android reader now decodes [raw Snappy blocks](https://github.com/google/snappy/blob/main/format_description.txt) within the input slice, 4 MiB block limit and remaining migration budget. The 0.5 writer stays on the test classpath only (`runtime-final.log`, `test-deps-final.log`). `LegacyBlockTest` compared 42 generated blocks, rejected truncated and over-budget input and covered all three copy widths. `LegacyBlock` passed on both Android builds. |
| **S2** | The lock and the local install now resolve Sharp 0.35.6 through both paths and ndarray-pixels 5.2.0. The registry audit went from two high entries to zero reported entries (`npm-before.json`, `npm-after.json`, `npm-root-audit.json`). This covers the npm dependency tree at the time of the run. |
| **C8** | `export6red.log` reproduced same-second collisions and incomplete publication. `TripExportTest` writes three sets within one second, checks ZIP entries and obstructs each of the three moves. `ExportFiles` on Android preserved both completed sets and the occupied target. Lint rejected a move that needed API 26. The replacement checks destinations and uses same-volume renames. A concurrent external writer, process death between moves or failed cleanup can leave partial sets. Crash atomicity is **not verified**. |
| **C9** | The original server failed elapsed-time, accepted-socket and metadata checks (`boundaries-red.log`). Closing the QR, starting another link and expiry close the session. `TripExportLinkTest` exercised a registered socket, the elapsed deadline, timed closure and incomplete or oversized requests. Phone downloads over Wi-Fi and Bluetooth sharing are **not verified** for this revision. |
| **C6, A3** | The Android test failed on a 600-point route (`points6red.log`). One sampler now covers the compact route, GPS fixes, detail and live points, including pending samples. One slot keeps the newest point. Two or more retain both ends. `PointLimits` passed on both builds. Full export still reads every retained sample. |

### Privacy and tooling

| Finding | Evidence and status |
|---|---|
| **S3** | Updated [outbound requests and storage](vehicle-data/signals-and-limits.md#what-leaves-the-head-unit). The log checks initially reported media queries, place labels, timestamps and raw trip data. Independent review found two remaining media signatures and a cover path. The expanded check caught all three before removal (`media-red.log`, `media-green.log`). `test-private-logs.mjs` and the debug receiver test now pass. Debug calibration permits short numeric door, window and speed values. These checks cover selected log sites. They cannot certify every framework or vendor log. |
| **S4** | **Partial.** The two exported receivers still accept unauthenticated broadcasts for compatibility with the publisher. The in-memory tests rejected malformed extras, oversized readings and local-only flags while preserving ordinary readings (`vehicle-command-contract-green.log`, `trip-startup-green.log`). An installed sender can still fabricate plausible values. Sender authentication and integration with the companion are **not verified**. |
| **S5** | Network response limits are 8 MiB for downloaded artwork, 1 MiB for tiles, 2 MiB for lyric responses and 256 KiB for place lookups. Pixel limits are 4,194,304 for artwork and 1,048,576 for tiles. `NetworkInputTest`, the Android `ImageLimits` case, QR metadata tests and `boundaries-green.log` cover the new checks. These tests used local inputs. Images supplied by local files and binders are outside these network limits. |
| **C7, M2** | `flow-red.log` caught nine invalid tags and a failed authenticated fetch that returned success. `test-workflows.mjs` runs the actual shell blocks locally with 15 tag cases and three simulated asset-fetch outcomes. A missing token still permits the public suite. Publishing and a hosted CI run are **not verified**. |
| **S6** | Both waiting scripts failed the original address check (`network-red.log`). A simulated second device showed that discovery could override the destination (`dest-red.log`). The shared wait function now requires the ignored `.car-adb-serial` setting and accepts only that target. The repository scan rejects private IPv4 targets. LAN discovery and installation on the head unit are **not verified**. |
| **M3, M7** | Documented the optional Playwright setup and thumbnail output, the native trim selection and the current climate contract. Link checks passed. Thumbnail regeneration is **not verified**. |
| **M4** | The Android restore tests cover actual SQLite merges. The host restore harness now runs the production request class with stand-in asset types. Removing the release of the held reference failed the second take (`ownership-negative.log`). Two ownership checks moved out of a JVM fixture that used a private Filament constructor. |
| **M5** | Four clean-emulator checks failed with a full-screen prompt. Probing after teardown sometimes identified the launcher instead (`uiCases6.log`). Recording before teardown identified `ImmersiveModeConfirmation` in `focusBeforeClose6.log`. After acknowledging it, transitions, navigation, wallpaper and editor gallery passed (`uiAfterPrompt6.json`). The runner does not hide or retry failures. |
| **M6** | `inventory-red.log` reproduced a stale summary. Inventory-only generation now clears it (`inventory-green.log`). Both formal reports include a source digest. Independent review identified a missing TLC configuration file. A configuration-only edit now prevents writing stale results (`config-red.log`, `config-green.log`). |

### Deletions and remaining work

R8 usage, resource reachability, lint and reference searches identified
120 unused lines in five files (E1, `unused-before.log`, `dead-lines.tsv`).
The unused artwork predicate accounted for four additional lines
(`art-unused.log`). The scan found Android test calls to `setSplitRatio`.
The other eight launcher methods have no local calls, but the class has
a keep rule and external callers are **not verified**. The public methods
remain in place (A1, `bridge-uses.log`).

The duplicate comparison (`clones-before.log`) matched navigation icons,
artwork checks and the shared weather labels (A2). The JVM tests check
direction fallback and preserve the two different unknown-weather labels.
Android checked recycled images and thumbnail sizes. The four GLB helpers
matched byte for byte before extraction (A4). The shared implementation
matched each original on 33 synthetic inputs and both vehicle bodies,
140 comparisons in all (`glb-comparison.log`). Corrupting JSON padding
failed the new check. The three desktop checks now share setup and teardown
and passed with isolated preferences.

Across app code, resources and build rules, 454 lines were removed and
406 added. Tools and workflows removed 345 and added 129. Tests and test
support removed 218 and added 640. The generated lockfile separately
removed 661 and added 134 (`lines6.log`). These counts exclude documentation.

The activity still owns many lifecycle transitions (M1). The phase 5 models
cover specific boundaries. A broader restructuring and performance
measurements P1–P7 remain open. The early EOF case in P3 now has a direct
Android test (`ShortSnapshot`). It rejects a short read and releases the
writer lock. On-car load time, frame rate, memory use and UX are **not verified**.

### Phase 6 checks

The public host run passed 40 Node contracts with four asset-dependent
skips, 932 JVM tests in 118 suites, 14 Python tests and the public debug
APK check (`ci.log`, `jvm-counts.log`). All 44 Node contracts passed with
the local bundle (`nodeFinal6.log`). The disposable Android 9 emulator
passed 28 scenarios in both debug and R8 builds (`androidFinal6.log`,
`benchFinal6.log`). Two further media checks passed with synthetic
MediaSession and projection inputs (`mediaCases6.json`). Combined with the
four UI checks above, this covers six selected preview scenarios with
the asset bundle. The full device suite was not rerun in this phase.

Lint found three API-level errors in the first export implementation
(`lint-red.log`). After correction there were zero errors and 151 warnings,
one fewer unused resource than phase 5 (`lint-compare.log`). Execution on
API 23 is **not verified**.

The standard run covered 577,987 Java prefixes and 96 lifecycle states.
The critical run covered 105,434 Java prefixes and 376 graph states with
zero counterexamples within the checked bounds. The source digests matched.
The counts and results matched phase 5 (`formal-comparison.log`).

Independent review found the unredacted media signatures, the missing TLC
configuration input and line counts from an earlier revision. The new
checks reproduced the first two findings before correction. The final
counts use the phase 5 tree. Nine local patches reproduce the phase 6
tree in a separate Git index. Reversing the combined patch recovered
the phase 5 tree (`patch-validation.log`).

## Phase 7 · Measured optimizations

**The three phase 0 host workloads improved by 1.18–2.26×. All fell
short of 10×.** The comparisons below use the phase 6 tree as A and the
optimized code as B, timed together. The original phase 0 numbers above
are historical. Local inputs, harnesses and reports are under
`build/prove-and-prune-00c7158/phase7/`.

### Host workloads

Before changing code, the original harness measured 144.636, 12.832 and
5.140 µs respectively (`entry.log`). A separate JDK Flight Recorder run
sampled the three workloads and three variants at 2 ms intervals
(`entry.jfr`, `samples.log`). Of 1,458 desktop execution samples, 60.5%
included `NativeDesktopStore.copy`. Of 1,277 trip samples, 59.3% included
`TripSignals.parseNumber`. Of 1,241 samples attributed to frame history,
99.9% included `find`. Stack samples can overlap and include inlined code.
These percentages describe the host workloads only.

`Compare.java` ran `ViewerPaths.java` in separate class loaders in each of
four JDK 21 processes with 512 MiB heaps. Each process discarded four pairs
per workload, then ran five A/B/B/A blocks, reversing the order in alternate
processes. Each pair consumed matching checksums. Times and cumulative
thread heap bytes per operation are medians of 40 batches per arm
(`final-*.tsv`, `summarize.py`, `bench-results.log`). B won all 40 pairs
on each row.

| Operation | Batch | A µs | B µs | A/B | A → B heap bytes |
|---|---:|---:|---:|---:|---:|
| Default desktop round trip, 2,776 characters | 500 | 142.783 | 63.163 | 2.26× | 354,335 → 172,088 |
| 600 speed updates and ticks plus checkpoint | 500 | 13.150 | 8.792 | 1.50× | 41,856 → 8,256 |
| 480 pose submissions and lookups two frames behind | 2,000 | 4.094 | 3.459 | 1.18× | 0 → 0 |
| Saved layouts with 4–6 desktops, 8,351–12,577 characters | 180 | 282.198 | 159.542 | 1.77× | 626,344 → 335,599 |
| Stop-and-go drive with voltage, signed current and engine updates | 250 | 49.131 | 27.221 | 1.80× | 107,360 → 8,384 |
| Varying presentation delay, incomplete frames and misses | 2,000 | 6.211 | 5.127 | 1.21× | 0 → 0 |

The second profile (`after.jfr`, `after-samples.log`) shows the remaining work.

- Desktop copies isolate nested arrays and objects directly. Values subject
  to JSON normalization still round-trip inside the containing object.
  Falling back on the entire document took 94.839 µs on the default layout
  (`trial-whole/bench-results.log`). Parsing input and writing the final
  snapshot remain necessary. In the final run 43.8% of desktop samples
  included parsing and 43.1% included JSON serialization.
- Short decimal readings use exact integer operands for one division.
  Other forms still go through the platform parser. Signal dispatch,
  integration, ticks and checkpoint encoding remain. Parsing occurs in
  33.1% of trip samples. A further trial that changed dispatch along with
  other small optimizations improved the speed-only case by 1.09× but
  slowed the mixed drive by about 4% (`trial-B-summary.log`). It was dropped.
- The frame ring wraps without a remainder operation. It still searches
  newest first, under synchronization, and copies completed poses. Its
  48-slot horizon, incomplete duplicates and timestamp misses rule out
  indexing by a presumed constant frame interval. The profile still places
  99.9% of attributed samples in stacks containing the lookup.

`CheckPaths.java` used the previous implementations as oracles. With a fixed
seed, the old and final digests matched for 1,800 layouts and mutations,
180,000 numeric inputs (including exceptions), 180,000 trip events with
checkpoint samples and 260,000 frame iterations (`oracle-old.log`,
`oracle-final.log`). These are generated inputs. Real vehicle telemetry
and numerical equivalence across all Android runtimes are **not verified**.

### Selected exports and imported files

**P5, partial.** After profiling the old selector (`p5Profile7.log`), small
selections now use a parameterized primary-key query up to 30 IDs. The
ordered list of existing IDs is still captured before writing. Large
selections and full exports retain the original scan. The per-trip queries
and the consistency of full-export totals during concurrent recording
remain open. P1–P4 received no performance changes in this phase.

Android 9 debug instrumentation used SQLite with synthetic history, 60
points each on the latest 30 trips. Selections included one additional
missing ID. Each call wrote JSON and CSV to memory. Two runs reversed the
order, discarding two warm-up blocks per run and measuring eight blocks
per run. The table gives median milliseconds over 32 calls per arm
(`p5Compare7.log`, `p5Repeat7.log`, `export-results.log`). It excludes
file compression, disk writes and sharing.

| Stored trips | Select one, A → B | B wins | Select ten, A → B | B wins |
|---:|---:|---:|---:|---:|
| 100 | 0.240 → 0.246 | 13/32 | 2.498 → 2.442 | 16/32 |
| 1,000 | 0.367 → 0.252 | 29/32 | 2.737 → 2.508 | 17/32 |
| 10,000 | 3.391 → 0.301 | 32/32 | 5.646 → 3.009 | 26/32 |

At 100 rows a single selection cost about 6 µs more. At 10,000 it ran
11.26× faster. Counts and both output strings matched the old exporter on
80 seeded selections covering empty, missing, out-of-order and over-limit
sets. `timeExports.java` was the A/A probe. `export-source.sh` reconstructs
the A/B fixtures, `export-commands.txt` records the invocation and
`exports.py` reduces the 384 timing records. The permanent Android test
closes a trip during the first write and
checks the original selection, order, scope, points and large-set fallback.

**P6, measured for stream ingestion.** The reader retains fixed-size chunks
and copies them once into an exact-size direct buffer. The 48 MiB cap
remains. The baseline allocation profile is in `asset.jfr` and
`asset-before.log`. The final comparison used Gradle debug classes on
both sides. Two host processes timed opposite block orders, with
eight warm-up and 32 measured batches per process. GC was requested
outside timing. Real local GLB bytes and a synthetic 24 MiB input were
already in memory (`Assets.java`, `CompareAssets.java`, `asset-results.log`).

| Input | Batch | A → B median ms | A → B cumulative heap bytes |
|---|---:|---:|---:|
| 22,344-byte wheel | 128 | 0.0064 → 0.0035 | 110,512 → 65,776 |
| 13,543,316-byte HEV body | 1 | 2.261 → 1.555 | 47,098,168 → 13,572,528 |
| 6,966,928-byte GT body | 1 | 0.926 → 0.580 | 23,744,544 → 7,015,664 |
| 24 MiB stress input | 1 | 3.581 → 2.110 | 92,275,120 → 25,244,448 |

Both readers matched the expected bytes and direct buffer properties or
size rejection on 400 fragmented streams, including exactly 48 MiB and
one byte above, plus the four workload inputs (`assets-verify.tsv`).
The direct output still requires the input size. Peak memory, provider
latency, decoding and GPU upload are **not verified** by this test.

### Android 9 timing

Two A/B/B/A blocks ran on a dedicated Android 9 arm64 emulator with host
graphics, four virtual CPUs, 4 GiB RAM, 1920×720 at 160 dpi, DEMO signals
and the same local PHEV 34 model. Each install of the R8 preview and test
APK was followed by a launch and four seconds of warm-up. Each visit
measured two saved-state process restarts and separate ten-second page
and panel sequences. `scripts/native-perf.mjs` recorded the runs in
`pair-*.json`. `device-report.py` produced `device-results.log`.

| Saved launch, median of eight | A ms | B ms |
|---|---:|---:|
| Dashboard first draw | 154.5 | 153.0 |
| Preview first draw | 177.0 | 189.5 |
| Model ready | 305.0 | 305.0 |
| First model frame | 324.0 | 310.5 |
| Restored model displayed | 1,464.5 | 1,446.0 |

First dashboard draws ranged from 138 to 165 ms on A and 112 to 197 ms
on B. The median interval from buffer timestamp to restore match was still
1,133 ms on A and 1,131 ms on B (`transfer.log`). Faster ring operations
alone cannot remove the wait for a matching complete frame. The saved
preview drew 12.5 ms later at the median. These samples do not establish
a repeatable startup improvement.

Each row below covers four windows. FPS counts native render submissions.
A static model can sleep during Android panel animations. CPU uses one
core as 100%. PSS is measured after each window. FPS, CPU, PSS and the
window p90 are medians. Counts sum Android frame deadlines and separate
window callbacks over 16.67 ms. No window callbacks were dropped.

| Motion and build | FPS | CPU | PSS MiB | Missed deadlines | Over budget | p90 ms |
|---|---:|---:|---:|---:|---:|---:|
| Pages A | 15.20 | 23.61% | 140.77 | 21/1,221 | 221/1,221 | 17.14 |
| Pages B | 15.10 | 23.45% | 141.81 | 20/1,193 | 149/1,193 | 12.56 |
| Panels A | 0.00 | 10.50% | 143.19 | 30/722 | 156/722 | 21.96 |
| Panels B | 0.00 | 10.25% | 143.38 | 31/758 | 216/758 | 22.59 |

**P7 remains open.** The page over-budget fraction fell from 18.1% to
12.5%. The panel fraction rose from 21.6% to 28.5%, a possible regression.
All three page windows above 20 ms p90 had swap p90 above 16 ms.
The other five had swap p90 below 4.2 ms. Panel swap p90 medians were
15.81 and 16.77 ms. Stage percentiles cannot be added. These short runs
cannot isolate an application cause or support a general smoothness claim.
Head-unit startup, memory, frame presentation and UX are **not verified**.

The panel increase did not repeat in a separate B/A/A/B block. Each
install ran two consecutive ten-second panel windows without the preceding
boot and page tests (`panel-*.json`, `panel-report.py`, `panel-results.log`).
Over-budget counts were 105/804 on A (13.1%) and 99/803 on B (12.3%).
Missed deadlines were 12 and 13 respectively. Median CPU was 10.2% and
8.1%, PSS 146.72 and 146.64 MiB, and native FPS zero for both. Individual
B windows ranged from 1/202 to 79/192 over budget. This different sequence
does not rule out a regression after page switching.

### Phase 7 checks

The public host run passed 40 Node checks with four asset skips, 936 JVM
tests across 118 suites, 14 Python tests and debug APK inspection. All
44 Node checks passed with the local bundle (`ci.log`, `jvm-counts.log`,
`node-assets.log`). Lint found no errors and the same 151 warnings as in
phase 6 (`lint-compare.log`). The standard verifier checked 577,987 Java
prefixes and 96 lifecycle states. The critical run checked 105,434 Java
prefixes and 376 graph states with zero counterexamples within the bounds.
Both source digests matched. Coverage matched phase 6
(`formal-comparison.log`).

All 72 focused JVM tests passed. Four deliberate faults made the new
assertions fail for a shallow array copy, a skipped ring slot, lost signs
and an omitted import tail (`focused.log`, `mutants.log`).
The local `replay.sh` checked the captured inputs against 1,225 hashes
and reproduced the oracle matches. A second timing run measured 2.26×,
1.42× and 1.17× on the three original workloads
(`replay/bench-results.log`). Both import runs agreed on the heap counts.

The Android 9 preview passed transitions, desktop camera, wallpaper and
editor gallery with assets (`ui.json`). Independent review identified a
missing A/B generator in the local evidence and gaps in the export test.
Reconstruction from the original commands reproduced the production
selector and the analysis matched the logged results. The expanded test
checks that the late trip exists, the scope is a selection and each JSON
sample belongs to its trip. Reversing the order, skipping the closure,
expecting full scope or shifting the sample time failed the check
(`negativeExport.log`, `check-late.log`, `check-scope.log`,
`check-points.log`). All 29 persistence scenarios passed in debug and R8
(`check-clean.log`, `check-r8.log`). The complete device suite and
API 23 are **not verified** in this phase.

Six local patches reproduce the phase 7 tree in a separate index.
Reversing the combined patch recovered the phase 6 tree
(`patch-validation.log`).

## Phase 8 · CI regression checks

The [host checks](engineering/testing.md#host-regression-checks) run on
pushes to main and pull requests. The existing JVM task runs the seeded
properties. The workflow now also runs the isolated indicator suite, the
PowerShell installer simulation, the critical TLC search, result checks
and seven benchmarks without private assets. The Node suite still runs
asset checks when a bundle is available.

The CI checker requires 97 passing properties across eight named suites
with a separate minimum per suite, three indicator tests, both TLC
digests matching the current sources, at least the phase 7 model coverage
and zero critical violations. The model runner still enforces each
individual graph size and bound. The SQLite contract requires a primary
key search for small exports over 10,000 trips. Forcing a scan failed it.

**Local evidence** lives in `build/prove-and-prune-00c7158/phase8/`.
The first benchmark run caught a stale output value after a frame miss.
Each operation now starts with an empty output. A separate calculation
of the newest eligible timestamp gives sums of 228,960 and 214,058 per
480 submissions (`trial-1.log`, `measured-1.log` through `measured-3.log`).
Three fresh JDK 21 runs passed. The table gives the median of their
reported medians. The benchmarks use a synthetic 1 MiB plus one byte
import and the six phase 7 desktop, trip and frame workloads.

| Workload | Observed µs | Limit µs | Observed heap bytes | Limit bytes |
|---|---:|---:|---:|---:|
| `desktop` | 67.848 | 400 | 172,440 | 235,520 |
| `saved` | 160.416 | 950 | 335,459 | 440,320 |
| `trip` | 9.876 | 60 | 8,248 | 16,384 |
| `traffic` | 29.530 | 180 | 8,376 | 16,384 |
| `frames` | 3.758 | 45 | 0 | 128 |
| `late` | 5.470 | 55 | 0 | 128 |
| `import` | 120.167 | 1,800 | 1,114,848 | 1,228,800 |

These initial ceilings target large regressions on shared runners. The
heap budgets are tighter where phase 7 eliminated copies. They exclude
native allocations. Tightening the desktop time ceiling to 1 µs failed
the check. Replacing the debug classes with the pre-optimization build
failed the heap budget at 353,488 bytes against 235,520. The other
negative controls included a missing benchmark, a changed checksum,
missing or skipped cases, a removed obligation, reduced coverage, a stale
digest and a counterexample. All 19 were rejected (`controls.log`).

`actionlint` passed. The shell commands extracted from both jobs passed
in a separate local checkout using cached tools, without the asset token
(`ci-steps.sh`, `ci.log`, `jvm-counts.log`). The public run passed 40 Node
checks with four skips, 936 debug JVM tests, three indicator tests, 14
Python tests and APK inspection. The simulated installer passed 77 cases,
one watcher case and six destination cases. TLC checked 577,987 Java
prefixes and 96 lifecycle states, then 105,434 critical prefixes and
376 graph states with zero counterexamples. All seven benchmarks passed.
All 44 Node contracts passed with the local bundle (`node-full.log`).
The hosted Ubuntu runner and actual vehicle performance are **not verified**.

## Phase 9 · Repeat audit

**Result.** The first pass after phase 8 found one new medium issue and
three low ones. Independent review of both patches and the ledger found
a second medium issue in the CI checks. Both medium issues and two low
issues are fixed. A full pass after the last change found no further
issues of medium severity or higher. The earlier findings retain their recorded
status. In particular, sender compatibility (S4), large entry points
(M1) and page timing on real hardware (P7) remain open.

Each pass covered 701 files in 29 areas. The table records new findings
relative to phase 8 for correctness, security, excess, abstractions,
performance and maintainability, in that order. A dash means no additional
finding in scope. The review combined file inventories, six sets of line
matches, inspection of changes and follow-up on candidates. Binary review
covered packaging and references. Binary internals are **not verified**.

| Area (files) | C | S | E | A | P | M | Focus |
|---|---|---|---|---|---|---|---|
| Shell (16) | — | — | — | — | — | — | Activity lifecycle, callbacks and launcher state |
| Launch (9) | — | — | — | — | — | — | Startup, cache ownership and setup |
| Bridge (3) | — | — | — | — | — | — | Telemetry delivery and commands |
| Audio (15) | — | — | — | — | — | — | Projections, artwork, lyrics and log fields |
| Backup (3) | — | — | — | — | — | — | Restore, pruning, durability and legacy inputs |
| Desktop (19) | — | — | — | — | — | — | Editing, placement, subscriptions and snapshots |
| Panels (6) | — | — | — | — | — | — | Visibility and pending writes |
| Controls (22) | — | — | — | — | — | — | Confirmation, motion and timeouts |
| Energy (30) | — | — | — | — | — | — | History, totals and range inputs |
| Routes (12) | — | — | — | — | — | — | GPS sampling, geocoding and tile reads |
| Trips (10) | C12 | — | — | — | — | — | Numeric fields, recorder queue and persistence |
| Export (4) | — | — | — | — | — | — | Selection, file lifecycle and QR sessions |
| QR (4) | — | — | — | — | — | — | Encoder capacity, bit buffers and segments |
| Render (18) | C13 | — | — | — | — | — | Import bounds, frame timing and ownership |
| Effects (30) | — | — | — | — | — | — | Material updates and effect state |
| Wheels (17) | — | — | — | — | — | — | Buffer lengths and native handoff |
| Resources (98) | — | — | — | — | — | — | References, manifest inputs and packaged resources |
| Build (14) | — | — | — | — | — | — | Build variants, lockfiles and dependencies |
| Release (9) | — | — | — | — | — | M8 | Versions, assets and signing tool selection |
| Generate (12) | — | — | — | — | — | — | Generator inputs and output consistency |
| Author (43) | — | — | — | A5 | — | — | Mesh loading, conversion and texture scripts |
| Vendor (4) | — | — | — | — | — | — | Packaging, references and licenses |
| Deploy (9) | — | — | — | — | — | — | Update policy, watcher and destination handling |
| JVM (125) | — | — | — | — | — | — | Replay cases, assertions and suite selection |
| Device (49) | — | — | — | — | — | — | Fixture lifecycle, signals and timing |
| Contracts (52) | — | — | — | — | — | — | Workflow, data and skip checks |
| Harness (18) | — | — | — | — | — | M9 | APK checks, timing budgets and report handling |
| Formal (17) | — | — | — | — | — | M9 | Model bounds, replay and source digests |
| Docs (33) | — | — | — | — | — | — | Instructions, links and examples |

### New findings and checks

Locations refer to the phase 8 tree. Evidence is local under
`build/prove-and-prune-00c7158/phase9/`.

- **C12 · Medium severity, high confidence, fixed.** The split at
  `TripSignals.java:58–60` discarded trailing empty fields. In the speed
  path at `TripEngine.java:210`, `{,}` could throw and `{7,}` became 7.
  Keeping the second slot preserves the previous speed until valid input.
  Two tests failed before the fix. The 69 focused tests passed afterwards,
  including a replay ending at 0.05 km. A separate delimiter scanner
  matched 50,000 generated inputs and a 65,536-character record
  (`trip-red.log`, `slots-before.log`, `command-tripGreen9.log`, `slot-check.log`).
  This raises the CI floor from 97 to 99 properties.
- **M9 · Medium severity, high confidence, fixed.** The check at
  `scripts/check-regressions.py:52–53` counted 12 invariant searches but missed
  temporal checks selected at `scripts/formal/check.py:134–138`.
  Removing `Settles` from `InstallUpdate` left all 376 graph states
  reachable. The old gate accepted the run. Both reports now include
  the configuration files supplied to TLC. The new gate rejected the
  same omission by name after a fresh critical run. It also detected
  all 54 individual clause removals in copies of the reports, including
  nine temporal properties. The 19 earlier controls passed again with
  the new thresholds. See `model-control/mutation.patch`,
  `model-control/before.log`, `model-control/after.log`,
  `model-control/config-controls.log` and `controls.log`.
- **C13 · Low severity, high confidence, fixed.** A provider returning
  zero repeatedly for a nonempty read at `NativeSceneAssets.java:256–259`
  could keep the worker in the loop. A bounded test caught the retry
  after one byte. The reader now fails with an I/O error. All 26 focused
  tests passed (`asset-red.log`, `asset-green.log`). Occurrence on a real
  provider is **not verified**.
- **M8 · Low severity, high confidence, fixed.** The two selections at
  `.github/workflows/release.yml:92,104` could pick incomplete tool
  installations. ShellCheck flagged both uses of `ls`. The workflow now
  uses the newest directory with both executables. The new test failed
  before the change and passed with partial installs, a path with spaces,
  numeric version ordering and no complete set. Both workflows passed
  `actionlint` (`tools-red.log`, `tools-green.log`, `actionlint.log`).
- **A5 · Low severity, high confidence, open.** The file reader shims at
  `scripts/dump-fbx-meshes.mjs:37–43`, `scripts/extract-hev-rim.mjs:15–21`
  and `scripts/extract-phev-wheel.mjs:53–59` share setup. Their MIME
  handling differs. Keep the scripts separate until equivalent output
  can be checked with the authoring inputs (`repeat/clones.tsv`).

### Repeat evidence

The inventories in `first/`, `repeat/` and `review/` cover the initial
tree, the first fixes and the independent review changes. The last
one covers 610 source files and 133,359 lines.
Each of the six `sites-*.tsv` files accounts for all 701 paths. These
are search results. For example, the 129 single-use candidates include
entry points and callbacks. A single reference alone cannot establish
dead code. The review included 95 split sites across 49 files and 33
numeric signal calls across ten files. The configured marker scan found
no matches in 658 text files. The npm audit reported zero advisories
(`review/markers.log`, `review/dependencies.json`, `command-review9.log`).

The extracted CI commands passed locally. The public run passed 40 Node
checks and skipped four asset checks. All 44 passed with the local bundle.
The debug run passed 939 JVM tests including the 99 properties, plus
three isolated indicators. All 14 Python tests, APK inspection and the
77 installer, one watcher and six destination cases passed. Both TLC
runs reached the phase 8 counts with zero counterexamples within their
bounds. All seven benchmarks passed. Android lint reported the same
151 warnings and zero errors. Instrumentation compiled. See `ci.log`,
`node-full.log`, `jvm-counts.log` and `lint-results.log`.

The extra host comparisons used 40 pairs per trip workload and 32 per
import size. Allocation counts were unchanged. Timing ratios ranged
from 0.975× to 1.011×. Both readers matched the expected bytes on 400
streams (`signal-comparison.log`, `import-comparison.log`). These runs
establish no speedup. Hosted CI, release signing and vehicle behavior
are **not verified**.

Three phase 8 patches and five phase 9 patches reproduce the final tree
in a separate Git index. Reversing the two combined patches recovered
the phase 7 tree (`patch-validation.log`, `series.log`).
