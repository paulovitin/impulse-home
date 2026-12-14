# ENERGY workspace

For the native Android panels, see the [current dashboard behavior](../architecture/ui-surfaces.md#native-android-implementation)
and [offline trip and map tests](../architecture/android-shell.md#desktop-and-card-smoke-test).

The ENERGY workspace combines instant consumption, current and saved trips and
long-term history. The persisted card ID is `consumption` and its action is
`openConsumption`. Existing layouts and user settings depend on these keys.

How the OEM energy app works, and which of its signals this workspace does and does not use,
is in [vehicle-data/oem-reference](../vehicle-data/oem-reference/README.md).

## Decisions taken

| # | Decision |
|---|---|
| 1 | **Online map is primary, blank route shape is the fallback.** When a trip closes, render a low-res static snapshot (tiles + route) and store it, so the trip list and offline viewing never need the network again. |
| 2 | **Detailed data (GPS track, per-trip time series) for the last 30 trips.** Trip summaries, snapshots and daily/monthly aggregates are kept forever. |
| 3 | **Impulse `TripConsistencyManager` is not used.** The viewer records its own trips. |
| 4 | **One ENERGY workspace and one rail card.** No separate Trips card. |
| 5 | **Refuel log + fuel price lookup is a future, optional last phase** (see the end of this file). |

## Benchmark (2025-2026)

- **Tesla** — trip meters (Current Drive, Since Last Charge, unlimited named
  custom trips with pause/reset), per-trip energy graph, energy graph widget next
  to the media player, Drive / Park tabs, range projected from recent driving.
- **Mercedes EQ** — From Start (auto-resets after 4 h off), From Reset, since
  new; consumption histogram beside the energy flow.
- **BMW** — since trip / individual / since factory; phone app trip list with
  consumption and average speed.
- **Porsche** — trip list (duration, avg speed, consumption), compare with last
  month, trips < 2 h apart merged.

Common shape: **NOW / TRIP / HISTORY**. None of them uses navigation data for
insight — that is where this can go further.

## Data sources

"Theme-validated" means Impulse's cluster theme already consumes the key and
the format below is taken from its parser, not guessed.

| Value | Key / source | Format | Status |
|---|---|---|---|
| Odometer | `car.basic.total_odometer` | plain km, passed raw to the theme (`InstrumentProjector2`: `control('odometer', value)`) | theme-validated; in Impulse `DEFAULT_KEYS`, so already broadcast. **0.1 km (100 m) resolution**, confirmed on the car. |
| Instant fuel | `car.basic.instant_fuel_consumption` | `{metric,value}`: metric 1 = running L/100 km (theme shows 100/value km/L), metric 4 = idle L/h | theme-validated; the launcher decodes this pair |
| Instant energy | `car.ev_info.Instant_energy_consumption` | raw | theme-validated, but the viewer derives kWh/100 from pack kW x speed like the cluster does |
| Pack power | `power_battery_voltage` x `cur_charge_current` | V, A | already used for `evPowerKw` |
| Trip-computer averages | `avg_fuel_consumption`, `accumulated_odometer`, `accumulated_drivetime`, `vehicle_speed_since_reset` | strings to the theme | theme-validated (since-reset set). Reset semantics unknown. |
| Journey averages | `cur_journey_avg_fuel_consume`, `avg_energy_consume_info_since_startup` | as above | already subscribed |
| Speed, gear, READY | `vehicle_speed`, `gear_status`, `driving_ready_state` | | already subscribed |
| Tank level | `remain_fuel_percentage` x 55 L | % | theme-validated; share the 55 L constant with Impulse |
| EV-only share | `haval.power.flow` (ICE on/off) | packed | already subscribed |
| Position, altitude | `LocationManager` GPS (`PlaceGlance`) | | fix is healthy (`hAcc=1`, 7 sats) |
| Place names | Nominatim over HTTPS (`PlaceGlance`) | | working; platform geocoder is dead on this MMI |
| Destination | `app.navigation.directions` (AA, only while guiding) | JSON | already subscribed |

Keys the OEM app reads but Impulse does not monitor (`energy_recovery_info`,
`cur_journey_odometer`, `cur_journey_drivetime`, `kilometer_avg_*`,
`motor_power`) do not reach us. Either add them to Impulse's monitored
properties (Current Values screen, `CAR_MONITOR_PROPERTIES` — no code change) or
do without: regen kWh is integrated from pack power anyway.

### Measured, not averaged

Per trip, integrated by the recorder rather than read from the trip computer:

- **Distance** — odometer delta (0.1 km) is authoritative; speed integration
  interpolates the live value between ticks.
- **Electricity out / recovered (kWh)** — integrate V x I, split by sign.
- **Fuel (L)** — integrate instant fuel: running L/100 km x distance step, idle L/h x time step.
- **EV share** — distance and time with the ICE off.
- **Idle time, stops, harsh accel/brake** — speed derivative.
- **Route, climb, start/end place, destination** — GPS + geocoder + AA.

### Open checks (cannot be read from theme code)

1. ~~`total_odometer` resolution~~ — 0.1 km. The odometer delta is the trip
   distance of record; speed integration only fills the live value between
   100 m ticks.
2. When the journey / since-startup keys reset.
3. Signal update rates while driving (affects integration step).
4. `remain_fuel_percentage` step size (matters for refuel detection only).

Build these into the recorder rather than a separate capture phase: store raw
start/end values of each key per trip plus odometer-vs-integrated distance, so the
first real drives validate the integration.

## Architecture

### Native `TripRecorder` (Java)

The recorder is **process-scoped**
(`TripRecorder.get`) and registers its own receiver for
`ACTION_VEHICLE_EVENT_CHANGED` on the application context, delivered on its
worker thread, plus a `LocationManager` GPS listener.

It was first tied to `MainActivity` and fed by the activity's receiver. Measured
on the emulator 2026-09-13: the activity was finished and recreated in the same
process 6 s into a simulated drive, the new recorder restored the checkpoint with
READY unknown, and integrated 5.8 s of a 61 s trip. `MainActivity.onDestroy` now
only flushes the recorder.

- **Trip boundaries.** Open on READY on. Close after READY has been off for a
  merge gap (start at 10 min, tunable) so a fuel stop stays one trip.
- **Power-off.** The MMI can shut down the moment the car is switched off, so
  checkpoint the open trip to disk continuously. On boot, close any trip whose
  last sample is older than the merge gap. A close commits the trip, compact
  route, daily totals and checkpoint removal in one SQLite transaction.
  A repeated close keeps the first summary for that start time. On startup,
  a checkpoint left by an older build for a trip already in the history can
  restore a missing route from retained points without recounting the trip.
  Retention skips raw points while their compact route is missing.
- **Restore.** Only an empty local store can be seeded from shared storage.
  Use the primary file when present, including its decision to leave no
  checkpoint. Both generations contribute closed history. An older trip
  schema is migrated in a private temporary copy. Merging reapplies the
  limits of 30 detailed trips and 40 range cycles. A backup requires
  successful WAL checkpoints and takes the SQLite writer lock while reading
  the private file, allowing map writes to resume before the shared file is synced.
- **Sampling.** Accumulate integrals on every signal (cheap); store a point
  every ~1 s or ~20 m, whichever first. A position must be at most five
  seconds old, counting time queued before its GPS callback. A clock change
  that makes its age negative invalidates it. A failed insert rolls back the
  batch. At closure the recorder retries failed writes in memory every 15
  seconds. If the points committed, it retries only the summary. Unsaved
  data can be lost if the process exits before storage recovers.
- **Storage: SQLite.**
  - `trip_points` (trip_id, t, lat, lon, alt, speed, kw, fuel_rate, ice_on) — **last 30 trips only**
  - `trips` (summary, place names, destination, raw start/end key values, snapshot path) — forever
  - `days` (date, km, fuel L, kWh out, kWh regen, EV km, drive time) — forever
  - months — a `GROUP BY` over `days`, not a table
  - `open_trip` — the single-row checkpoint
  - `trip_settings` (trip_id, t, drive mode, energy mode, HEV reserve, SOC target, running totals) — forever; see *Driving settings per trip*
- **Clock.** Everything is stamped with the wall clock, and the MMI's clock may
  be wrong at boot until GNSS/NTP corrects it. A step longer than 10 s is never
  integrated across, so a correction cannot inflate a trip, but the START time of
  a trip opened before the correction can be off. Check on the car.
- **Snapshot at close.** Fetch the tiles that cover the route, draw the polyline
  onto a `Bitmap`, save a ~25 KB JPEG. With no network, queue it and retry when
  online; the list shows the blank route shape until then.
- **Bridge.** `TripBridge` exposes trip summaries, track points, daily and monthly
  totals, settings, export and forecast updates to Android panels.

### Chart and map

`NativePanelEnergy` and `NativePanelEnergyWidgetLayout` lay out the widget and
popup. `NativePanelEnergyChart`, `NativePanelEnergyHistory` and
`NativePanelEnergyPresentation` prepare the time series, comparisons and labels.
The JVM tests exercise them with simulated histories.

`NativeRouteMap` handles the route, zoom and gestures. `NativeRouteMapData`
provides projection and viewport calculations. `TripMapRenderer` draws snapshots.

- OSM tile policy: identifying `User-Agent`, no bulk prefetch, honour caching. A
  few tiles per closed trip is well within it. Revisit the provider only if usage grows.
- Fallback everywhere: the route polyline on a plain background.

## The trip being recorded, live

VIAGENS draws the open trip as it happens: the route grows, coloured by the
chosen metric, ends at a car marker, and refuels / charges appear when they
are detected. DADOS, the list row and the header repaint each second.

- **Native.** `TripBridge.getTripPointsSince(startMs, afterT, max)` returns
  the open trip's points after `afterT` plus its stops. Points are saved in
  batches of 30, so the recorder also returns what it still holds in memory:
  the route is a second behind, not half a minute. The buffer is copied
  BEFORE the database is read and `flushPoints` saves a batch before it
  leaves the buffer, so a flush in between shows a point twice (dropped by
  time) and never loses it. `pending` is guarded by itself because the
  reader can request new points while the recorder is writing a batch.

## Exporting the trips

EXPORTAR TUDO, in the popup's settings sheet (gear in the header), writes every
saved trip to shared storage, so the history can leave the head unit (a USB stick,
a file manager, `adb pull`). The section only shows when `window.TripBridge` has
`exportTrips`. The Android panel uses the trip recorder directly through
`TripBridge`. While the panel is open it checks the export status once per
second. Starting another export replaces the previous result and its QR and
Bluetooth controls together. Both actions check that the displayed ZIP still
belongs to the latest completed export before sharing it.

- **Files.** `/sdcard/HavalH6Viewer/exports/viagens-<yyyyMMdd-HHmmss>.json` and
  `.csv` (`TripExport`). If that name is taken, all three files share a numeric
  suffix before the extension, starting at `-1`. Older names remain valid.
  The JSON (`format` `impulse-trips`, `version` 1) holds the
  daily and all-time totals and every trip, oldest first, with all of what
  `getTrip` returns: the summary, `raw` (the trip computer's first and last
  values), the kept `route`, its `stops`, and **every** sample while the trip is
  among the last 30 (`detailKept`), never strided. `pointFields` and
  `routeFields` name the array columns. The CSV is one row per trip (RFC 4180,
  UTF-8 with BOM, dot decimals, local start / end times) for a spreadsheet.
  On-screen route and detail requests include pending samples in the point
  limit. One slot keeps the newest point. Two or more retain both endpoints.
- **One trip or a selection.** In VIAGENS, a saved trip's DADOS pane has
  EXPORTAR VIAGEM. SELECIONAR under the list turns the rows into ticks: the open
  trip cannot be ticked because it is not saved yet. EXPORTAR n then exports
  only the ticked trips (`TripBridge.exportTripsOf`, start times
  comma-separated). The files are the same, with `scope` `selection` and without
  `totals` and `days`, which cover every trip. The result, and ENVIAR POR
  BLUETOOTH, show in a dialog over the popup. Submitting the selection,
  closing the popup or changing tabs clears the check marks. A busy exporter
  leaves them in place. The native panel can retry the same saved trip IDs
  after an error while that request is still the latest result.
  Only the listed trips can be ticked:
  the list shows the last 30.
- **Cost.** `TripRecorder.exportTrips` runs `TripStore.exportTrips` on a thread of
  its own at minimum priority: on the worker it would hold back the signals being
  integrated, on the UI thread it would block interaction. It streams a trip at a
  time and a sample at a time, so a long drive is never one JSON tree in memory.
  The panel polls `getExportStatus` once a second while it runs and commits only
  when the status changes. Not measured on the car.
- **Safety.** The recorder stages all three files in a hidden directory before
  moving them to the export directory. If a move fails it tries to remove the
  files already moved in that attempt. A process kill between moves can leave
  an incomplete set. One export at a time. Needs the storage
  grant `PersistBackup` already asks for; without it the note says so.
- Map snapshots are not exported: they are tiles only, and the route is in the JSON.
- **ENVIAR POR BLUETOOTH.** Each export also writes `viagens-<stamp>.zip` with
  both files. A phone accepts a zip over Bluetooth where it may refuse a `.json`,
  and the JSON deflates to a fraction of its size over a slow link. Once an
  export is done, the button hands the zip to the system's Bluetooth file
  transfer (OPP), which shows its own device picker and asks the phone to
  accept. The button only shows when the recorder found a Bluetooth share it can
  reach when the export finished (`bluetooth` in the status). The package is
  OEM-specific and is matched by name.
  - **Exported share:** `TripExportProvider` serves the zip, because targetSdk 28
    forbids a `file://` URI in an intent and the app has no androidx. It is
    read-only and not exported, serves export zips only, by their bare name, and
    only to the caller the intent grants.
  - **Unexported share, as on the MMI:** measured on the car 2026-10-25,
    "Permission Denial … not exported from uid 1002". The share goes through
    Shizuku's user service (`GwmRebootService.shareFile`, see
    [android-shell](../architecture/android-shell.md)).
  - **Checked on the car:** the device picker opens with the zip.
  - **iPhones do not receive files over Bluetooth (OPP).** That is what QR
    CODE is for.
- **QR CODE.** After an export, QR CODE (beside BLUETOOTH, in the result dialog
  and the settings sheet) serves that export's three files on the unit's Wi-Fi
  and shows a code per Wi-Fi address. That is two on the MMI: its own hotspot
  ("Wi-Fi do carro") and the network it joined ("Outra rede Wi-Fi", told apart
  by `WifiManager`, hence `ACCESS_WIFI_STATE`). The phone, on the same Wi-Fi,
  scans it and gets a page with the .zip, .csv and .json.
  - **The server (`TripExportLink`):** one request at a time, GET only, behind a 26-letter
    random token (`TripExport.linkRoute`; anything else is 404). It answers
    only on `wlan*` / `ap*` addresses, never the car's internal VLANs, and
    stops after five minutes of elapsed time or when the code is closed or
    replaced. Stopping also closes the current download.
  - **The code:** drawn with Project Nayuki's encoder as one SVG path
    (`TripExport.qrSvgPath`).
  - **Checked on the car 2026-10-25:** an iPhone on the car's Wi-Fi scanned it
    and downloaded the zip. From the laptop on the hotspot, a wrong token and
    `../trips.db` got 404, and the port closed once the code was dismissed.

## Driving settings per trip

Consumption alone says how a trip went, not why. Each trip therefore records the
settings it was driven in, and the moment each changed, so a result can be put
down to a setting.

- **Keys** (Impulse's, read-only here): `car.drive_setting.drive_mode` (Eco 2 /
  Normal 0 / Esportivo 1 / Neve / Areia / Lama / AWD, as the DRIVING card writes
  them), `car.ev_setting.power_model_config` (0 HEV / 1 EVP / 3 EV),
  `car.ev_setting.power_reserve_config` (in HEV, 2 = Prioritário, anything
  else Inteligente) and `car.ev_setting.charge_soc_target_config` (the
  Prioritário SOC target, the 20-80 % slider). All four reach the viewer;
  checked on the car 2026-10-25.
- **Rows** (`TripEngine.onSetting` → `trip_settings`). One row when the trip
  opens, and one per change after that, each with the trip's running totals at
  that moment: km, kWh out and in, fuel, EV km, drive and idle time. A row is
  written once the settings have held for `SETTING_SETTLE_MS` (5 s), stamped
  with the burst's first moment and totals, so a slider drag is one change and a
  change undone within the burst is none. The last written combination is in
  the checkpoint (`settingsSig`), so Impulse's replay after a restart is not a
  change. A discarded trip takes its rows with it; `PersistBackup` merges the
  table like `trip_stops`.
- **Stretches** (`TripSetting.segments`, pure and JVM-tested). Each row runs
  until the next one, or to the trip's end totals: its own km, kWh out and in,
  fuel, EV km and time, with kWh/100 km and km/L. Totals that went backwards
  count as 0.
- **Where they show.**
  - `getTrip` and every export carry `settings` and `settingSegments`.
  - The CSV adds `settingsStart`, `settingsMain` (the combination with the most
    km) and `settingChanges`.
  - A closed trip's DADOS lists AJUSTES: one row per stretch, with its distance
    and economy.
  - Trips recorded before this have none.
- **Limits.** A stretch is attribution, not proof: traffic, climb and
  temperature change with it. A setting changed while parked belongs to the
  next trip's first row. Unknown values (not yet replayed) show as `—`.

## Future (optional): refuel log and fuel price

- Detect a refuel as a jump in `remain_fuel_percentage` while parked; litres =
  delta % x the version's tank / 100 (`H6_ENERGY_SPECS`). Impulse uses 55 L
  for every version (`DASHBOARD_FUEL_TANK_CAPACITY_LITERS`); the HEV tank is 60 L.
- Store each refuel (time, place from `PlaceGlance`, litres, odometer).
- Look up the local fuel price from an online source and store it with the
  refuel, enabling cost per trip / per km. Candidate for Brazil: ANP's public
  weekly price survey by municipality — verify availability and terms first.
- Allow manual price entry when the lookup fails.
