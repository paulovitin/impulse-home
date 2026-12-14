# State transitions and formal checks

The launcher keeps state in fields, collections, messages, animation callbacks and persisted data.
Two complementary checks run on the build host. A compiler pass indexes candidate transitions
across the application. A set of bounded TLA+ models checks selected observations against Java.

## Reproduce

With the Android SDK, a JDK 21 or later and the Node dependencies installed, run from the root.

```sh
python3 scripts/formal/check.py
```

The [runner](../../scripts/formal/check.py) asks Gradle for the debug classes, Android compilation
classpath and the same JSON library as the JVM tests. It verifies the SHA-256 of
[the TLA+ tools release 1.7.4](https://github.com/tlaplus/tlaplus/releases/tag/v1.7.4)
before using the jar. Set `TLA2TOOLS_JAR` to a local copy for a pre-provisioned installation.
Use `--offline` with a populated Gradle cache and the jar. Use `--inventory-only` to skip TLC.
Regenerating the inventory clears the prior standard `verified.json`. Only a successful
standard run writes a new verification summary.
Both summaries record a `source_sha256` for the production Java files, the
app build script, the checker and its Gradle, Java and TLA+ inputs. The
runner checks that digest again before writing results. It does not cover
SDKs, dependency artifacts or the host environment.
Both summaries include `configs` with the lines of each TLC configuration
used in that run. CI checks the named invariants and temporal properties
even when removing one would leave the number of reachable states unchanged.

The verifier does not install an APK, open a device connection or send vehicle commands.
Generated reports stay under `build/formal/`. The APK contains none of the verifier classes.

## Runtime transitions

The [five cross-module invariants](../LEDGER.md#state-transitions) have these owners.
The JVM tests and the Java code called by TLC run with assertions enabled.
Stale asynchronous work is a normal input. The receiver checks ownership before
applying the transition.

| Owner | Rule |
|---|---|
| `TripEngine.transition` | READY, timeout, sleep, restart and manual finish share one lifecycle. IDLE and INTERRUPTED await a fresh reading. OFF and PARKED have received READY off. Only DRIVING integrates motion. The serialized open flag must agree with that state. |
| `TripStore.Checkpoint.transition` | The local SQLite row, including its absence, determines ownership. A delayed close leaves the next trip alone. When merging history, the debug build checks the payload and timestamp inside the transaction. |
| `TelemetryBatch.transition` | A single main-thread drain owns the queue until it finishes. Synchronous echoes join its tail. Session changes filter the queue after cancelling the pending callback. |
| `NativePanelClimatePending.Request.transition` | The display phase comes from the request. A staged tap can cover a sent command. Its echo can still settle that command. Cancellation prevents a second send while the original deadline remains in force. |
| `NativeSceneRenderer.EnvironmentLoad.transition` | Each selection has a distinct object, even when two imports share an ID. The I/O worker checks identity. The render thread owns installation, fallback, completion and retirement. |

See the [regression evidence](../LEDGER.md#phase-5--explicit-transitions) for the
checks on the host and in the Android preview.

## Critical models

The Android CI job runs the critical searches after the standard checks.
To repeat just the critical searches locally, run the following command.

```sh
python3 scripts/formal/check.py --critical
```

The same `--offline` option applies. TLC uses one breadth-first worker with
fingerprint polynomial 27. The runner removes its previous
`build/formal/critical/results.json` before starting. It first compares each
bounded history with Java. For the other models it checks the complete graph
size and baseline invariants, then checks each listed risk in a separate
search. A risk can stop its own search at the first violation. Its partial
state count is excluded from the complete graph totals.

A completed run with violations writes `results.json` and exits with status 1.
The JSON gives the model and action order. The adjacent `<property>.log` files
also show every state, including branching choices such as a kept or discarded
trip. A missing summary means the run did not complete. Inspect the error
and log before using any results. The ledger records the [original traces](../LEDGER.md#counterexamples)
and [regression results](../LEDGER.md#phase-4--counterexample-tests).
The standard run uses its own `verified.json`.

### Histories compared with Java

The [dashboard model](../../scripts/formal/Dashboard.tla) and
[replay adapter](../../scripts/formal/Replay.java) use these additional
alphabets. The runner checks the geometric sum of prefix counts. Each input
history starts with a new instance of the Java class under test.

| Domain | Inputs × depth | Contract and boundary |
|---|---:|---|
| Session | 8 × 5 | Vehicle, companion, power flow, media, navigation, direct control, flush and session reset. Compare post counts, FIFO delivery and pending entries. The adapter uses `TelemetryBatch` and `NativePanels.vehicleSignal`. It supplies the dispatch points from `MainActivity`. The SDK supplies type definitions for class loading. No Android looper runs. |
| Guidance | 9 × 5 | Start READY. Replay on, off, guidance at 301 or 300 m, cancellation and ticks of 1, 599,999, 600,000 or 3,600,000 ms. Check the original parking time and opened, active and ended trips. Only ticks advance this synthetic clock. |
| Closure | 6 × 4 | Drive for 1 or 59 seconds at 1 km/h, 9,999 or 10,000 ms at 72 km/h, idle for 10 seconds or finish while READY. The model uses integer speed times milliseconds. Java integrates samples at most 10 seconds apart. Either 200 m or 60 driving seconds keeps the trip. No odometer is supplied. |

### Finite graphs

The following bounds limit the state space, with no depth cutoff. Graph
states can have multiple incoming histories. Temporal properties assume weak
fairness only for the actions named in each `Spec`. An action that remains
enabled eventually runs. This gives no wall-clock latency guarantee.

| Model | Scope and simplifications |
|---|---|
| [ClimateWrites](../../scripts/formal/ClimateWrites.tla) | One key and two distinct requests. A stage can be replaced, dispatched or dropped. The 320 ms callback is an event. Logical ages are 0, 259, 260, 261, 1,999, 2,000, 2,001, 3,999 and 4,000 ms. Time can reach the retry deadline before the expiry callback runs. The Java phase and expiry helpers check these boundaries. The model abstracts the host, confirmation values and availability of the command channel. With fair dispatch, timer and retry delivery, work settles. |
| [EnvironmentLoad](../../scripts/formal/EnvironmentLoad.tla) | Two selections and at most one fallback per selection. Outstanding jobs can resolve in either order. Release forbids later installation. With fair resolution the last generation settles or the renderer is released. A job covers both I/O and its callback. No GPU execution is modeled. |
| [TripRecovery](../../scripts/formal/TripRecovery.tla) | One local trip within its merge gap, one older summary, two readable backup generations and one restart. The primary seeds an empty store. Merging closed history leaves the local checkpoint in control. Only one checkpoint identity competes. The model tracks that identity across the next READY. |
| [HistoryMerge](../../scripts/formal/HistoryMerge.tla) | Start with 30 detailed trips and 40 cycles, then optionally add one of each. Merge either or both copies, including a missing summary. One point per trip and one sample per cycle represent rows. A legacy trip awaiting route reconstruction keeps its points. |
| [PointFlush](../../scripts/formal/PointFlush.tla) | Two buffered points. Each transaction can succeed, return an insert error or throw. A rollback leaves the buffer intact for retry. There is no concurrent append or process death. |
| [BackupCopy](../../scripts/formal/BackupCopy.tla) | Two checkpoint calls with success, busy, empty and exception outcomes. Only two successes permit copying. One writer can commit before the snapshot or wait for its two reads to finish. The model assumes SQLite enforces the writer lock. Counts and permissions already allow the copy. |
| [InstallUpdate](../../scripts/formal/InstallUpdate.tla) | One installed package on the car or emulator. A signature mismatch ends the update at any install attempt. Other failures on the car can lead to a push, a package manager install and one reconnect. In-place updates are assumed to retain private data. The PowerShell test checks the watcher separately. No device commands run. |
| [FixAge](../../scripts/formal/FixAge.tla) | One accurate GPS fix received immediately or 5,001 ms late. The adapter gives `TripEngine` the delivery age and receipt time. The first sample follows a 60 s clock reversal or a delay of 0, 5,000 or 5,001 ms. The Android test checks the timestamp conversion with a synthetic `Location`. |

## Locating implicit transitions

[Inventory.java](../../scripts/formal/Inventory.java) resolves field declarations with javac and
scans the app-owned Java packages in `main` and `nativeHome`. Start with `decisions.tsv` for the
method, look up the fields in `fields.tsv` and follow individual sites in `transitions.tsv`.

| Report | Meaning |
|---|---|
| `decisions.tsv` | Methods or lambdas that test mutable fields and write fields. The second column highlights fields both tested and written in that method. |
| `fields.tsv` | Field identity, type, declaration, writers, direct condition readers and readers. |
| `transitions.tsv` | Assignment, update, possible collection mutation or scheduling site, nearest lexical guard and shortened expression. |
| `verified.json` | Distinct histories for each successful Java comparison and reachable lifecycle states. Written only after all checks pass. |
| `<domain>.log` | TLC output, including the sequence, expected and observed results on mismatch. |

The initial scan found 210 Java sources, 3,610 fields with writers, 2,120 fields in direct
conditions, 5,700 candidate write sites and 412 scheduling sites. Of 1,056 methods or lambdas
with both decisions and effects, 791 test and write at least one common field. These counts
include constructors, value objects and mutable containers. They are review leads. Several
fields can implement one state machine, and a single field can participate in several.

The scanner resolves symbols across classes. It uses method names for possible container
mutations and scheduling. It cannot establish reachability from a lexical guard, follow every
alias, model reflection or infer decisions hidden behind arbitrary method calls.
The inventory excludes the QR library, generated sources, JNI, AIDL, shaders, build tools,
Android internals, the external companion and physical devices.

## Bounded comparison with the implementation

[Dashboard.tla](../../scripts/formal/Dashboard.tla) defines each input alphabet, transition
relation and expected result. For each prefix TLC calls [NativeTrace.java](../../scripts/formal/NativeTrace.java).
The [replay adapter](../../scripts/formal/Replay.java) creates fresh objects and invokes the debug
classes with synthetic inputs. The check compares observations after every prefix, including
the empty one. Retaining the history distinguishes different paths to the same abstract state.

For an alphabet of size `k` and depth `d`, the runner requires exactly `1 + k + ... + k^d`
distinct histories and an empty search queue. The initial models cover **577,987 prefixes**
across the independent domains below. No cross-product between rows is assumed.

| Domain | Inputs × maximum depth | Observable contract |
|---|---:|---|
| Restore | 4 × 7 | `NativeLaunchState` accepts the latest live load token and rejects a discarded or released one. |
| Preview | 5 × 6 | The 5 s photo budget advances in 2.5 s foreground steps. A new photo receives a fresh budget. |
| Prefetch | 5 × 6 | `NativeResumeCache.Prefetch` hands off one matching image, discards obsolete values and falls back on a miss. |
| Frames | 5 × 6 | A complete presentation timestamp owns its pose, X-ray flag and desktop flight. Replacement, incomplete frames and reset invalidate prior matches. |
| Camera | 5 × 6 | A camera event suspends cycling. A gesture during the event prevents automatic restoration. Driving is sampled in 30 s intervals. |
| Pacing | 5 × 7 | Five distinct late swaps enable a single recovery. An idle gap, repeated timestamp or fast sample breaks the streak. The JVM suite also exercises the 65-sample cooldown. |
| Import | 6 × 6 | Only the current environment import may change the active URI. A preset retains the saved import. |
| Setup | 5 × 6 | A load failure consumes a pending confirmation. A successful pending confirmation is counted once. |
| Editor | 4 × 7 | Drag, reversal, cancellation and release select whether to restore, snap or leave the strip alone. |
| Rail | 6 × 6 | Slop, hold, cancellation and target changes govern a menu tap. |
| Queue | 4 × 7 | `TelemetryBatch` preserves repeated values and delivery order. Clearing returns the queue to idle. |
| Climate | 7 × 5 | An automatic panel request is spent once. Suppression, dismissal and lease loss invalidate it. This model uses 500 ms steps and a 400 ms quiet interval. |
| Window / Roof | 7 × 5 each | The UI and the 3D scene agree on a single pending endpoint. They handle intermediate readings, reversals, timeout and session reset between animation ticks. |
| Corners | 6 × 6 | A four-window indication clears individual corners on matching readings and ignores truncated reports. |
| Power | 5 × 6 | Fresh drive and regeneration packets expire after two minutes. Unknown input and session reset are distinct. |
| Weather | 4 × 7 | Independent half-day steps and wall-clock reversals expire the forecast and air reading separately. |
| Playback | 5 × 6 | Track changes and explicit position updates replace the playhead. Repeated metadata preserves a newer tick. |
| Trip | 7 × 5 | READY, a ten-minute gap, sleep, manual finish and checkpoint restart conserve opening and ending counts without guidance. |
| TripLoad | 3 × 8 | An empty or stale read retries at most three times before returning to the list. Only the requested trip can be accepted. |

## Interleavings during restore

[RestoreLifecycle.tla](../../scripts/formal/RestoreLifecycle.tla) independently checks a finite
temporal model of two load generations, two foreground budget units and late decode or frame
callbacks. TLC explores all 96 reachable states, including cycles. A visible photo must belong
to the current generation. A pause preserves its remaining time. Release is final. Under weak
fairness for decoding and foreground time, remaining in the foreground eventually ends the wait,
even when no frame arrives. This model abstracts the looper, image decoding and Filament.
The Restore, Preview, Prefetch and Frames comparisons check parts of that behavior in Java.

## Regression witnesses

| Sequence | Previous outcome | Corrected outcome |
|---|---|---|
| `notify → local → timer` | A delayed climate callback could authorize a suppressed request after the quiet interval. | A pending request is required and consumed once. A newly deferred request replaces its previous timer. |
| `late → repeat → late × 4 → take` | A duplicate vsync started a new streak and could trigger early frame recovery. | A duplicate clears the streak and preserves the last valid clock and cooldown. |
| `drag → reverse → cancel` | The editor decided whether to restore from the final pointer displacement alone. | The editor checks the actual scroll offset and restores a displaced strip on cancellation. |

The first two sequences failed when replayed against the pre-fix classes at `38712df`.
The third arose from inspection of the touch dispatch path. JVM tests retain all three cases.

## Coverage still requiring independent review

| Area | Additional state and events |
|---|---|
| Activity, launcher and app slots | Window focus, freeform tasks, Android permission dialogs, installed packages, process death and relaunch. |
| On-disk state | Actual backup files, preference import, SQLite transactions, storage exhaustion, interrupted exports and recovery on Android. |
| Trips and maps | GPS freshness, clock corrections, route guidance, stop classification, range forecasts, tile requests and offline transitions. |
| Audio and projection | Media session ownership, Bluetooth, Android Auto, CarPlay, notification access, artwork and lyrics callbacks. |
| Rendering and input | GPU lifetime, texture allocation, callbacks on distinct threads, full animation trajectories, multiple pointers and accessibility dispatch. |
| Vehicle integration | Companion versions, service changes, broadcast delivery, hardware acknowledgements, real travel times and all trim combinations. |

A successful standard run establishes the listed comparisons at their stated bounds and the temporal
properties of the abstract restore model. Other event combinations, longer histories, Android
scheduling and external systems still require separate tests. See [testing](testing.md) for the
emulator checks and the limits of the offline command replay.
