# City and road consumption

Status: **steps 1 to 3 implemented** (recording, storage and every screen below except the trip
player; JVM and script tested, web screens checked on desktop with demo data only, the native rail
card's bar never seen drawn, nothing verified on the emulator or the car). Every number below is
provisional until it has been measured on real drives.

ENERGIA says how a trip went; this says on what kind of driving. The recorder classifies each
second of driving as city or road, keeps consumption per class, and shows the split and the
economy of each. It extends [energy-workspace](energy-workspace.md) (`TripEngine`, trips.db,
the VIAGENS and HISTÓRICO tabs).

## Decisions taken

| # | Decision |
|---|---|
| 1 | **Two classes, Cidade and Estrada.** Idle time stays its own bucket (`idleMs`), never counted as city. A third class (a fast urban road, 55-80 km/h) waits for real drives to show whether it separates. |
| 2 | **Detected from the speed pattern, on the head unit, offline.** The car publishes no speed-limit or road-type signal and Android Auto guidance carries no road class. No map or network lookup. |
| 3 | **Integrated by the engine like everything else**, per class, in `TripEngine.advance()`, so the split comes from the same measured values as the trip totals. |
| 4 | **Each class shows its EV share beside its economy.** On a hybrid the engine runs more at speed and the battery carries more in town, so economy alone would credit the road for what is the powertrain. |
| 5 | **The consumption-by-speed curve is the real correlation.** City and road are two ranges of it; the curve is kept as a chart. |

## Detection

A speed threshold alone reads a 70 km/h avenue as a highway, so the classifier looks at the
pattern over time (`RoadClassifier`, pure Java).

- **Road:** speed at or above 70 km/h for about 30 s, with no stop in the last 60 s.
- **City:** everything else while moving.
- **Hysteresis:** leaving road needs speed under about 55 km/h for 20 s, or a stop. A slow truck
  or an off-ramp does not flicker the label.
- **Unknown speed** (before the first reading) belongs to no class.

The thresholds are constants in `RoadClassifier`. Its state is not checkpointed: a new trip, or
a restart, begins in the city.

## Data

- **Engine.** `TripState` holds a `TripBucket` per class (city, road): km, time, fuel L, kWh out
  and in, EV km and engine km. `advance()` adds each moving step to the current class. Class km
  are integrated from speed, not the odometer, so shares compare the classes with each other.
  What a trip used standing still is its totals minus the two classes.
- **Speed bins.** The same bucket per 20 km/h band (0-20 … 120+), per trip.
- **trips.db v7.** A new `trip_classes` table (one row per trip, speed bins as JSON). Not columns
  on `trips`: `PersistBackup` absorbs a backup only when its `trips` columns match, so widening
  it would strand every older backup. Day and month totals are a join with `trips`, and `days`
  is unchanged. Trips recorded before v7 have no row, so a period's class share is over
  `city.km + road.km`, never over the period's total km.
- **Older trips.** No backfill and no estimate (decided 2026-12-08): a trip recorded before the
  split shows no city / road block or bar, and adds nothing to a period's share.
- **Bridge and export.** `getTrip`, the live trip, `getDays`, `getMonths` and the JSON export
  carry `city` and `road`; trips also carry `speedBins`, and `getSpeedBins(fromDay)` adds them up
  for a period. The CSV does not carry them yet.
- **Class along the route.** `TripStore.compactRoute` replays the classifier over every sample and keeps it as
  the route point's last field, so the page never classifies. The trip being recorded, and trips
  saved before, have no class on the map or graph ("sem dados de via").

## Screens

| Surface | Content |
|---|---|
| **VIAGENS › DADOS** | A split bar with a row per class: share of km, km, economy, EV share. One insight line when the classes differ enough, e.g. "Estrada gastou 25% menos que cidade". |
| **VIAGENS › map and graph** | CIDADE / ESTRADA as a fourth route colour mode beside SPEED / ELECTRIC / FUEL; the graph shades the stretches. |
| **HISTÓRICO** | A topic PERFIL DE USO: km split bar, a row per class with economy and EV share, a toggle to the consumption-by-speed curve, and this month against last. |
| **AGORA** | A CIDADE / ESTRADA chip beside the instant reading, empty while stopped (`roadNow` in the live trip); the split of the shown trip under VIAGEM ATUAL. |
| **Rail card, widgets 2x1 and 3x1** | A thin split bar of the shown trip: city green, road orange. The 2x1 has no trip block, so its bar sits under the chart. Other widget sizes are unchanged. |
| **Range estimates** | In PERFIL DE USO: range per tank by class, and per charge on a plug-in, with the same formula as the blended figures. Per tank is all km over fuel burned, so electric km lengthen it. |
| **Trip player** | Later, with [trips-and-recordings](trips-and-recordings.md): class bands on the chart. |

Rules from ENERGIA apply: one unit per quantity across surfaces, every number carries its
provenance, and each sentence is a measurement, never a claimed saving. A class with less than
about 2 km in the period shows "poucos dados" instead of an economy.

## Limits

- A class is attribution, not proof: traffic, climb, temperature and drive mode move with it.
- Road class is inferred from speed, so a free-flowing urban expressway reads as road and a
  jammed highway as city.
- Economy per class on a hybrid depends on battery state; EV share is shown for that reason.

## Build order

1. *Done.* Classifier and engine buckets, v7 table, JVM tests. The SQL (migration, joins,
   backup merge) has no JVM test and still has to be checked on a device.
2. *Done.* VIAGENS DADOS split and insight, the VIA colour mode and its graph, PERFIL DE USO and
   the two consumption-by-speed charts in HISTÓRICO (`scripts/test-energy-split.mjs`).
3. *Done.* AGORA chip, rail card, widgets, and range by class.

Verify on the car with real drives before any threshold is trusted; compare the split against
what the driver knows of the route.

## Open questions

- "Estrada" or "Rodovia" as the label?
- Is a third class worth it once there is data?
- Show the speed-bin curve in the popup only, or on the 3x2 widget too?
