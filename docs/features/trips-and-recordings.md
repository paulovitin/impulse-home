# Trips and recordings

Status: **planned, layout approved by the owner on 2026-12-06.** Nothing here is built yet.
The trip is the shared unit: camera recordings and trip consumption are two views of one trip,
and both lead to one place, the **trip player**, which grows out of today's
`RecordingPlayer`. The phone web app follows the same model, with the trip manager as its home.

Related: [energy-workspace](energy-workspace.md) (ENERGIA, trips.db), the recording player
(commits `d7a079f`, `5c11cc7`), and the phone access direction (local only, QR over Wi-Fi, one
MP4 per trip) recorded in the session notes that started this plan.

## Decisions taken

| # | Decision |
|---|---|
| 1 | **The trip is the unit, and the trip manager is its home** (owner, 2026-12-14; before, one list in ENERGIA › Viagens). Recordings are joined to trips by time overlap. "Viagens" is its own popup: list on the left; the chosen trip's name in the header, and its map, video timelapse and four quick figures on the right. A recording outside any trip has a row of its own, "Sem viagem". See "Trip manager". |
| 2 | **The trip player is today's `RecordingPlayer`, enhanced**, not a new screen. Same video, same page-drawn panel, same map. |
| 3 | **ENERGIA is about consumption.** A trip with video only shows a camera icon and a VÍDEO › button that opens the trip manager on that trip. Recording, cloud, export, ★ and delete are in the manager. |
| 4 | **One wide chart, not stacked lanes.** The bottom scrubber becomes a full-width chart with toggle chips: Velocidade, Potência, RPM, Consumo, Tanque, Bateria. Up to 3 lines at once, each on its own scale; the cursor is shared with the video. |
| 5 | **Burndown in two forms:** Tanque and Bateria lines on the chart, with a dashed forecast; and the range left (EV km, fuel km) beside the panel's battery and fuel bars. The full cycle burndown stays in the range popup and the phone's Ciclos tab. |
| 6 | **YouTube-style controls** (revised by the owner, 2026-12-15). Close (an X) is always on screen at the top left, Viagens beside it. −10 s, play/pause and +10 s sit in the video's middle; speed and fullscreen at its bottom right, the clock at its bottom left. An SD / HD / FULL HD badge at the video's top right gives the file's own resolution (by its short side: under 720, 720, 1080 and over). All but close show at the start and fade after 5 s without a touch; a tap on the video shows or hides them. |
| 7 | **Fullscreen video** across 1920×720, with floating controls, a thin scrubber with video bands and brake marks, and exit via the icon or "←". A small speed / gear / kW readout stays on, and can be turned off. |
| 8 | **Playback spans the trip.** Recordings play back to back; stretches without video keep playing the telemetry while the video area shows the camera-off icon and "sem vídeo". |
| 9 | **Video's history is remembered.** trips.db records when video existed, so a pruned trip shows the camera-off icon and "expirado" instead of looking unrecorded. The date stays in the trip's detail, not in lists. |
| 10 | **0 km "trips" are shown as "Parado"** and folded away in lists. |
| 11 | **One trip model, three shared views** (owner, 2026-12-09). A single trip model feeds one trip map, one set of trip KPIs and one trip chart, used by ENERGIA, the trip player, Gravações and the phone. No screen keeps its own map, KPI sums or chart. Built first. |
| 12 | **The chips colour the map too.** The route takes the colour of the first active chart chip (Potência colours by consumption, Velocidade by speed). |
| 13 | **Compact labels** (owner, 2026-12-09). An icon plus one short word, never a sentence: camera icon for video, camera-off + "expirado" for pruned video, coverage as "27/146 min", no mark for a trip that never had video. Longer text only in a detail view. |

## Trip manager

On by default since 2026-12-14; choosing "Lista" in the old Dados screen (`h6_trip_group` = `0`) keeps the old screens. It needs the recorder: without one ENERGIA keeps its trips and its export as before.

- **Where:** CÂMERA's tap menu › Viagens, the layout manager's "Viagens" tab, VÍDEO › in ENERGIA. All carry the same icon, a route that ends in a purple camera (`.hv-trips-icon`, `ic_trips.xml`).
- **How it is built:** the ENERGIA popup with `state.tripMgr` on (`_openRecordings`), so trips, map and export are the same code; only the layout (`.hv-tm`) is its own.
- **Row icons** (`_tripMgrMarks`): video or expired video, consumption, where the video is (car or USB), cloud (waiting or synced), saved. Rows are two lines high. The filter, Todas or Salvas, is in the header.
- **The current trip** has one icon: a pulsing red ring while the camera records, a blue P when the car is in P and not recording (`_tripNow`). There is no record button: recording follows the Gravar setting (Não, Nas viagens).
- **Timelapse:** `RecordingFrames` takes up to 720 key frames spread over the trip's recordings (none closer than 5 s, the recorder's key-frame interval: a still every 5 s up to an hour, every 10 s over two; owner, 2026-12-15), about 16 over the whole trip first and then the ones halfway between, pass by pass, so the whole trip plays early, on one background thread, and returns them as data URLs. The page polls `recordingFrames(ids, have)` and gets only the frames it lacks, so the first picture shows as soon as it is read and the rest join in. Choosing another trip or closing the manager stops the reading. They stay in memory only, so a deleted video leaves no picture; the page and the reader keep only the trip on screen, about 20 MB. The page plays them on the trip's clock without a commit: each still holds 0.5 s (a 5 s key frame at 10x), but no trip takes more than a minute to play: a longer one skips stills, the picture changing at most every 350 ms (owner, 2026-12-15: 250 ms a still was too fast, an hour at 0.5 s too slow; `_tripLapseRate`). One not read yet holds the one before, so the loop is as long from the first picture on, and each still fades in over the last (0.3 s).
- **Sync beside the title:** while trips wait to go to the cloud, the account's own logo (Drive or Dropbox) sits right of "Viagens", with the count and the going trip's percentage under it ("3 · 62%"); the count alone, in amber, while something holds the queue. The trip going shows "ENVIANDO 62%". Both percentages are painted in place as the bytes climb, without a commit.
- **Buttons:** ABRIR (the player), CONSUMO (the same trip in ENERGIA, whose close button becomes VOLTAR and leads back here), ENVIAR, ★, delete (the video, never the trip). ENVIAR needs a connected account and a trip not sent yet. At the right, LOCAL or USB says where the video is, beside its cloud state (ENVIAR, NA FILA, SINCRONIZADO).
- **No export per trip and no selection** (owner, 2026-12-14): USB and the cloud replace them. The export code and the phone's QR code stay for head units without a recorder.
- **Armazenamento e nuvem** (the labelled button beside close): Câmera, Armazenamento and Nuvem, sized for the 436 px the car leaves a popup. Units and prices stay in ENERGIA's gear. EXPORTAR is gone here (owner, 2026-12-14); only head units without a recorder still have it.
  - *Armazenamento* has one line on what is where: recordings left in LOCAL while USB is chosen (MOVER), recordings that stay on the USB after going back to LOCAL, or "Sem USB: gravando em LOCAL".
  - *Nuvem* shows the connected account, or Conectar / Indisponível under each provider. Indisponível: the build has no keys for it (`cloudGoogleCan`, `cloudDropboxCan`). Every trip with video that ends after connecting is sent by itself; after connecting, the dialog asks whether to send the earlier ones too, and the card keeps that offer until they are sent. *Rede* is QUALQUER (the car's mobile data included), WI-FI (the default) or one Wi-Fi out of those saved in the car. *Cheia* is PARAR (the default) or APAGAR ANTIGAS, for when the account is full (step 11). Below: trips sent and pending, what the queue waits for, and the account's used, total and free space (read on connecting, after each trip, and when the sheet opens). DESCONECTAR asks once more.
- **Demo video (debug builds only; owner, 2026-12-15):** with no car on the bus some demo trips have a sample video, so the timelapse, the player, ★ and delete can be tried on the emulator. As in the car, most have figures and no video: every third has video and one reads Expirado. `DemoVideo` makes the sample once with the device's own encoder (a minute of H.264, a key frame every 5 s, no file in the repository); the page names each recording `demo-<start>-<end>` (`_demoRecordings`), and native serves it as one-minute clips of that file. ABRIR opens it as a trip (`playDemoTrip`) with the demo trip's samples from the page, so the panel, chart and map are there. ★ and delete stay in the page. Release builds never answer (`demoVideo()` is false). A real drive looks better: `npm run emu:demo-video -- <your.mp4>` cuts a minute from its middle on the PC (Windows' own encoder, 640 px wide, about 4 MB), pushes it to the app's external folder, and the app re-encodes it as a recorder clip (640 px, 10 fps, about 3.8 MB) and deletes the copy. Your video stays out of the repository.
- **USB pulled while recording:** the recorder closes the clip and starts the next in LOCAL; at most the open clip (up to one minute) is lost. With the stick back, the next clip goes to it. Trips whose video is on the missing stick read "Sem USB", never "Expirado". Not yet tried on the car.

## What exists today (surveyed 2026-12-06)

- **Gravações** (only with `h6_trip_group` set to `0`; otherwise the trip manager replaces it, decision 1): camera tap menu ›
  Gravações, Studio "Dados" tab. A flat list (`_recorderStudioFields`,
  `recItems`): date, time span, length, size, star, delete. `CameraRecorder.listRecordings()` gives
  `{id, start, end, bytes, kept, live}` per `RecordingGroups.Group` (one-minute clips, gaps of
  15 s or less merged). Clip names are local time: `cam-YYYYMMDD-HHMMSS.mp4`, with a `.tlm` sidecar.
- **RecordingPlayer**: native video at 58% on the left; the page draws the panel in the other 42%
  (`_recPanelBuild`): big speed and gear, rolling speed and power charts (last minute + next
  20 s), battery and fuel bars, lamps, outside temperature, and a MapLibre map with + − and follow.
  A bottom row (84 dp): Fechar, ❚❚, 1×/2×/4×, Dados, a speed-profile scrubber with brake and
  turn marks, and the clock.
- **ENERGIA**: tabs Agora / Viagens / Histórico. Viagens already has the trip detail: map,
  speed/power graph, stats, cost, insights, export and QR. A jump to a trip exists
  (`energyTab: 'trips', energyTripStart`).
- **trips.db v6** (`TripStore`): `trips` (summaries forever, incl. a `route` column with
  timestamped points for every trip), `trip_points` (about 1 Hz with `kw`, `fuel_rate`, `kmh`,
  `ice`; last 30 trips only), `trip_stops` (charges, refuels), `trip_settings`,
  `range_cycles` / `range_samples` (burndown).

### Data per chart line

| Line | With video (`.tlm`, sub-second) | Without video, last 30 trips (`trip_points`, ~1 Hz) | Older trips (`route`) |
|---|---|---|---|
| Velocidade | `spd` | `kmh` | coarse |
| Potência | `hvV` × `hvA2`, `flow` | `kw` | coarse |
| RPM | `rpm` | — (chip dashed) | — |
| Consumo | `fuelI`, `evI` | `fuel_rate`, `kw` | — |
| Tanque | `fuel` % | start / end % only (straight line) | start / end % |
| Bateria | `soc`, `evR` | `range_samples` of the cycle | `range_samples` if kept |

A chip with no data for the trip is drawn dashed and can't be turned on.

### The join, checked on the car's data

Recording groups and trips were matched by time overlap (8 groups, 185 trips, 2026-12-05/06):

- 7 of 8 groups fell 95–100% inside one trip; clip and trip clocks agree within seconds.
- A trip can hold several recordings (16:34 and 08:54 had two each).
- Video can start late: the 142 km trip began at 11:20, its video at 13:18.
- One clip (06/12 11:56) overlapped no trip: it goes in "Fora de viagem".
- Video lasts days (7 days / 2 GB by default), trips forever: most trips in a list have no video.
- A 0 km, 3-hour "trip" (06/12 08:54–11:53) was really parked time (decision 10).

Rule: a recording group belongs to the trip it overlaps most; none → "Fora de viagem". Clip
names are parsed in the car's own time zone.

## Shared pieces: one trip model, three views

Today the work is done twice:

- **Two map engines.** ENERGIA (`_energyMapCreate`, `_energyMapSync`) draws its own tiles with an
  SVG route coloured by `_energyRouteSegments` (speed, EV, fuel, altitude, road), with stops,
  inline and maximised modes and the live trip. The player (`_recMapStart`, `_recMapLayers`,
  `_recMapPaint`) uses MapLibre, with a plain style first and streets under it, driven and ahead
  parts, a car marker with heading, follow, and tap-to-seek.
- **KPIs** (km, EV share, litres, kWh, L/100, kWh/100, cost, duration) are summed in ENERGIA
  (`_energyTripStats`, `_energyTripCost`, `_energyTripKmPerL`). The plan would have added them
  again in the player, the Gravações headers and the phone. The DADOS rows have since moved to
  `TripKit.tripStats`, shared with the [PC trip viewer](trip-viewer.md).
- **Charts.** ENERGIA's graph over distance (`_energyGraph`, `_energySeries`) and the player's
  rolling charts (`_recChart`) each read their own data. The wide chart would have been a third.

The shared pieces, each built once:

| Piece | What it does | Used by |
|---|---|---|
| **Trip model** | Picks the best source for each moment of a trip: clip telemetry where there is video, `trip_points` for the last 30 trips, `trips.route` for older ones. Gives series (time and distance), the route with per-point values, stops and the video stretches. | everything below |
| **Trip map** | One MapLibre component. Options: route coloured by a metric (the bands of `_energyRouteSegments`, ported to data-driven line colour), driven / ahead with the car marker, follow, tap-to-seek, stops and halts, live trip, inline / maximised. Plain style first, streets when they load, offline-safe. | ENERGIA, trip player, phone |
| **Trip KPIs** | One function from a trip summary (and the prices) to km, EV km and share, litres, kWh, L/100, kWh/100, cost, duration, max speed. | ENERGIA, trip player strip, Gravações headers, phone |
| **Trip chart** | The wide chart with chips and a shared cursor, over time or distance. ENERGIA's graph becomes the same chart in a smaller frame. | trip player, ENERGIA, phone |

The phone gets the same pieces: the model and the views are plain page code with no car bridge
inside, so they can be lifted into the web app.

**Risk.** ENERGIA likely has its own light map for a reason. The player and the idle map already
run MapLibre on the car, but ENERGIA moves only after a performance check there: frame time
while panning, memory with ENERGIA and the idle map both open, and start-up time. The old ENERGIA
map stays available behind the setting until the new one is measured.

**As built (step 10).** The map core is `_tripMapNew`, `_tripMapStreets`, `_tripMapLayers` and
`_tripMapColours`; the player and ENERGIA both start from it. ENERGIA's side is
`_energyGlCreate` / `_energyGlSync` (one map per popup or board widget: the full map takes over
the same map, a new metric only recolours it, closing frees it) and `_energyChartCreate` /
`_energyChartSync` over `TripKit.energyChart` and `TripKit.drawChart`. The setting is
gear › MAPA E GRÁFICO: CLÁSSICO | NOVO (`h6_energy_shared`, off by default). The graph runs over
time; touching it shows each line's value with the time and the km, and leaves a red dot on the
map at that place. Offline the route draws on a plain map, so the saved snapshot is not used.

Measured on the car (a 146 km trip, parked; classic / shared): panning about 31 / 31 fps, the
route on screen after 0.2-0.5 s / 0.8-1.6 s, streets after 0.2-0.5 s (tiles already cached) /
1.6-2.8 s, about 10 MB more page memory, no growth over repeated opens. Not measured: ENERGIA and
the idle map open together, and the effect on app start-up.

**On the native launcher (1.0.4).** The car's screens read trips through `TripKit.java`, the Java
twin of the model and the rules in `tripKit.js`: `cost`, `kmPerL`, `kpis`, `model`, `sample`,
`routeSegments` (and `band`, one point's band), the chart lines with their values, scales,
odometer and ramp colours, `routeColors`, `consumptionNow`, `rangeKm`, `gearLabel`, `flowLabel`,
`lampOn`, `clipKw` and `playerKw`. The drawing (`drawChart`, `smoothRuns`, `niceTicks`), the DADOS
rows (`tripStats`, `citySplit`, `settingRows`, `statGroups`) and `energyChart` stay in the JS until
a native screen needs them. Both are held to one set of cases: `scripts/trip-kit-vectors.mjs`
writes `scripts/fixtures/trip-kit-vectors.json` from the JS (run it with `--write` after a
deliberate change), `test-trip-kit.mjs` checks the file is current, and `TripKitTest` checks the
Java gives the same and that the route map's bands (`NativeRouteMapData.band`) agree.

The native screens keep 1.0.3's layout, sizes and colours:

- **Viagens** (`NativePanelTripManager`, a mode of the ENERGIA popup opened wide): the list from
  `TripManagerRows` (the trip being recorded first, the marks of video, expired video, consumption
  and LOCAL or USB), and the chosen trip's map, video box and figures, with ABRIR, CONSUMO, ★ and
  APAGAR? on the second tap. The video box plays the trip's timelapse from `RecordingFrames.frames`
  (a still every 5 s, up to 720, read on the worker and crossfaded on the main thread; it stops
  when the box changes trip or the popup closes).
- **CONSUMO** opens the same trip in ENERGIA › VIAGENS, the shared map and chart, and VOLTAR takes
  the close button's place to go back to Viagens on that trip (`Panel.back`).
- **The player's panel** (`NativeRecordingPanel`, part 1.3) fills the two holes `RecordingPlayer`
  leaves: speed and gear, the speed and power charts, consumption, the battery and fuel gauges,
  the lamps, the route map following the car (a tap on the route seeks there) and six figures on
  the trip's clock; under it the chips and the wide chart (a tap or drag seeks, throttled to one
  seek per 140 ms). The chips and the events toggle are kept in `h6_trip_chips` and
  `h6_trip_events`, as 1.0.3. The panel is always dark, as in 1.0.3.
- **Baixar no celular** (`NativePanelExportQr`): with trips and video together (`h6_trip_group`,
  on by default) the link carries each trip's MP4 (`startTripLink`), and the dialog shows 1.0.3's
  line under the steps, the video's size and then the phone's download, polled once a second; the
  code goes away with the server, five minutes after the phone last took something.

## Screens: car (1920×720)

### Gravações
The list is grouped under trip headers: date, time, route, km, EV %, consumption, and a
**"VIAGEM ›"** shortcut that opens the trip player on that trip. Recording rows below keep play,
star and delete. When video covers only part of a trip, the header shows the camera icon with the
coverage ("27/146 min"). A last group, "Fora de viagem", holds clips outside any trip. The recorder settings
stay in the left column as today.

### ENERGIA › Viagens
Unchanged, plus a camera icon on rows whose trip has video, and **"ABRIR ›"** in the detail,
which opens the trip player.

### Trip player, compact
- **Video (left)** with the floating controls of decision 6. Double-tap ±10 s on the sides stays.
- **Panel (right)**, as today, plus a "Consumo agora" line and the range left beside the battery
  and fuel bars. The lamp row has the fog lamp and, beside each arrow, that side's blind-spot warning (amber; `car.ipk_info.bsd_lca_warning_reqleft` / `reqright`, the pair Impulse's cluster arrows use, kept in the `.tlm` as `bsdL` / `bsdR` from 2026-12-15, so older recordings have none). The outside temperature moved to the tiles.
- **Map**, with a legend on it for the route's colours (the first chip's name, its low and high
  ends and unit). One finger pans, two zoom and turn it; the follow button centres the car and
  puts north up again. A finger on the car drags it along the route at once, and the video with
  it; a press held on the route picks it up there; a tap on the route jumps there.
- **Tiles under the map** (owner, 2026-12-15): Distância ("3,2 de 7,0 km"), Média, Tempo,
  Temperatura (outside and inside), Bateria 12 V and Hodômetro, "–" where the recording has no
  such reading. The black band under the chart strip stays: it is the 60 px the car's climate
  bar covers.
- **Bottom strip**, full width, about a third of the height: the chips, the chart with the
  shared cursor, purple bands where video exists ("Com vídeo" at the right says so), and hard
  stops and turn signals, which the "Freadas e setas" chip shows or hides (remembered). Each chip
  shows its line's colour as a short line; the one that colours the map carries a map icon.
  Tapping or dragging the chart seeks the video.
- **Viagens drawer** over the video: trip list with a week / month filter.
  Semana is the last 7 days and Mês the last 30 (rolling, so neither starts empty), plus Tudo; the
  choice is remembered and widens by itself to show the trip playing. A camera marks trips with
  video, a struck one those whose video expired.
- A trip with no video opens the same screen with the panel and chart only.

### Trip player, fullscreen
Video across the whole screen. Floating: "←" plus the trip title (exits), the speed / gear / kW
readout, −10 / play-pause / +10, a thin scrubber with video bands and brake marks, play-pause,
clock and km, speed, and the exit-fullscreen icon. Controls fade after 3 s; a tap shows them.

## Screens: phone web app

Bottom tabs: **Viagens · Gravações · Ciclos · Carro**.

- **Viagens (home)**: week / month / year selector; totals (km, L/100, kWh/100, EV share, cost,
  hours recorded); consumption per trip as a bar chart; filters (Todas, Com vídeo, Só EV); the
  trip list with a camera icon.
- **Trip detail**: the same model as the car's trip player. Video on top (with fullscreen), the
  wide chart with the same chips, map, and numbers, plus a link to the trip's charge cycle.
- **Gravações**: grouped by trip, with what is still on the car and a "Baixar do carro" entry.
- **Ciclos**: charge to charge; each cycle lists its trips.
- **Carro**: pairing, download over Wi-Fi + QR, storage.

## Build order

Car side goes on its own branch off `feat/release-1.0.3`, behind a setting that is off by
default, so it can be rolled back.

1. **Join**: pure Java `TripMedia` (trip ↔ recording groups by overlap, "Fora de viagem",
   parked trips) with a JVM test built from the car's real times above.
2. **trips.db v8**: a `trip_video` table (trip `start_ms`, recording start / end, `deleted_ms`),
   written when a clip closes and when it is pruned. A migration, never a drop.
3. **Shared pieces**: the trip model, trip KPIs, trip map and trip chart (see *Shared pieces*).
   The pure part is `tripKit.js` (done: model, KPIs, route bands; ENERGIA's cost and km/L read
   it; `scripts/test-trip-kit.mjs`). The map and chart components land with their first user,
   the player (steps 5 and 7), so each is built against a real screen.
4. **Gravações grouped** with "VIAGEM ›"; **ENERGIA** camera icon and "ABRIR ›".
5. **Trip scope in the player**: one timeline for the trip, recordings back to back, gaps
   playing telemetry from the trip model.
6. **Floating controls and fullscreen**: the native bottom row moves onto the video; fullscreen
   hides the panel and the chart strip, as Dados does today.
   Map scrubbing: a tap on the map snaps the arrow to the nearest point of the trajectory and
   the player jumps to that moment; press and hold, then drag, and the arrow follows the
   trajectory under the finger while the video and panel follow it (playback paused while
   dragging, resumed on release). In a gap it shows the trip data with "⊘ sem vídeo".
7. **Wide chart with toggle chips** on the shared trip chart: per-line scale, availability, the
   last selection remembered, the first chip colouring the map.
8. **Panel additions**: Consumo agora, range left.
9. **Viagens drawer** with the period filter.
10. **ENERGIA onto the shared map and chart**, after the performance check on the car; the old
    map stays behind the setting until then.

Each step is tested on the car with someone there, never while driving.

Phone, after the car:

11. **Trip export over Wi-Fi**: extend `TripExportLink` (token, Wi-Fi only, expiry, Range
   requests, concurrent connections); one MP4 per trip, joined while sending, with the telemetry
   in a trailing box. Test in iPhone Photos, an Android gallery and the car's player.

    **As built (car side).** EXPORTAR › QR CODE (no button leads here since 2026-12-14 on head units with a recorder; see "Trip manager"). With the cloud copy available, the
    link also offers each chosen trip's video; EXPORTAR TUDO never does. `TripMp4` reads the
    clips' indexes and writes any byte range of the joined file straight from them: no re-encode,
    no temporary file (a 45-minute trip is about 500 MB, the car has little room). Clips encoded
    differently start a second file (`-2.mp4`). `TripLink` is the HTTP (GET / HEAD, one range,
    ETag / If-Range), `TripExportLink` the sockets (6 at once, the car's hotspot only, closed 5 idle
    minutes after the last byte, 2 hours at most), `TripExportSite` what is offered. The trip is in
    a trailing `uuid` box, gzipped JSON: `{format: "impulse-trip-video", version, part, parts,
    clips: [{start, atMs, ms, tlm}], trip}`, `trip` being the same document as the `.json` export.
    The link is plain HTTP: whoever is on that Wi-Fi and has the code can open it while it is up.
    Still to test: iPhone Photos, an Android gallery, speed over the car's Wi-Fi.

    **Cloud copy** (owner, 2026-12-13). A trip's ENVIAR, or NUVEM after EXPORTAR, with
    `h6_trip_group` on. The driver picks Google Drive or Dropbox; each signs in on the provider's own
    page (see "Signing in" below), and the car connects by itself.
    - `CloudLogin` (the code and the wait), `CloudStore` with `DriveClient` and its sibling
      (requests), `CloudUpload` (one trip, resumable), `CloudCopy` (account, queue, networks). The
      file is the same MP4 as above, trip data included, in a folder "Impulse" on Drive or the app's
      own folder elsewhere. On Drive the scope is `drive.file`: only files the app made.
    - **Sign-in page** (`relay/`, optional and not published; see "Signing in" below). It sends the phone to the provider and holds
      the one-time code, at most 10 minutes, until the car takes it. The QR code carries only hashes:
      the car keeps the key that collects the code and the verifier that makes it usable, so neither
      the page nor someone who photographs the screen can use it. No token, video or trip goes there.
    - Sends only in P, not while recording, and only through the network *Rede* allows: any joined
      Wi-Fi that Android does not call metered (a phone's hotspot usually is), one chosen by name
      (metered or not), or any, which falls back to the car's mobile data. Signing in and reading
      the account's space may use any network. An upload cut short goes on where it stopped, after a restart
      too. The video in the car stays.
    - Always sends each trip with video that ends after the account was connected (owner, 2026-12-14);
      signing in again to the same account goes on from where it was.
    - Older trips go only when the driver says so (owner, 2026-12-15): on connecting, the dialog says
      "As próximas viagens vão sozinhas" and asks about the N old ones (ENVIAR / AGORA NÃO), and the
      Nuvem card keeps the same offer. Trips another account already has (Drive before Dropbox, say)
      are counted apart ("8 já estão no Google Drive") and go only with TODAS. A new connection (another account, or none before) drops any queue it finds, which an
      earlier build may have left; trips picked in the dialog are queued after that
      (`CloudCopy.droppedOnConnect`).
    - The access token and the queue are in the app's private storage. Desconectar withdraws the
      access at the provider and forgets the account, except a hash of it with the list of trips
      sent, so connecting it again does not send them twice; it deletes nothing in the cloud, and
      the confirmation says so. Each account's list is kept under its hash
      (`CloudCopy.switchAccount`), so switching between Drive and Dropbox and back resends nothing.
    - **When the account is full** (owner, 2026-12-15): *Cheia* in the Nuvem card. PARAR, the
      default, holds the queue ("Nuvem cheia", Tentar de novo). APAGAR ANTIGAS acts only after the
      provider refuses a trip for want of room, and only when the account says how big it is: it
      deletes the oldest trips in our folder, whole (every part), until the trip being sent fits with
      100 MB to spare (`CloudPrune`). Never a starred (Salvas) trip, the one being sent, or a file not
      named as ours; if deleting all that is allowed would not make room, nothing goes and the queue
      holds as with PARAR. Drive deletes for good (its bin counts against the account); Dropbox's
      deleted files no longer count. A trip deleted there is marked in the sent list, so it is not
      sent again by itself, and the card counts it ("· 2 apagadas"). The scopes above already allow
      it: Drive's `drive.file` reaches only the app's own files, Dropbox's app folder only its own.
    - **Signing in, with no page of ours on the internet** (owner, 2026-12-14). The repository is
      public, so the keys are in `local.properties` or the environment only (`app/build.gradle`);
      without them the card says Indisponível. Release builds take them from the repository's
      Actions secrets ([RELEASING](../release/RELEASING.md), step 2).
      - *Drive:* `google.drive.clientId` and `google.drive.clientSecret`, type "TVs and limited input
        devices". The QR code opens Google's own page and a short code is shown, to type if the page
        does not fill it in. The consent screen must be published: in "Testing", Google ends every
        sign-in after 7 days.
      - *Dropbox:* `dropbox.appKey` alone (no secret: PKCE), app type "App folder", permissions
        `account_info.read`, `files.metadata.read`, `files.content.write`, and the redirect URI
        `http://localhost/impulse-dropbox` listed in the app's settings. It has no short code, so
        it signs in on the car's own screen (owner, 2026-12-15; it replaced a page the phone opened
        over the car's Wi-Fi to paste Dropbox's long code into): tapping Dropbox opens its sign-in full
        screen (`CloudSignInView`, X or Back to give up) with no QR code. Dropbox sends the page back
        to that address, which is never loaded: the view takes the code out of it, checks the state,
        and the car exchanges it with its verifier (`CloudWebLogin`). The driver types the e-mail and
        password there, or uses "Continue with Google" (its window opens inside the view and hands
        back to Dropbox's page). Closing leaves no cookies or storage of Dropbox, Google, Apple or
        Microsoft in the car's browser. Dropbox calls with no arguments send a JSON `null` body: with
        none, Android sends a form type and Dropbox answers 400.
    - **The sign-in page** (`relay/`, not published) is optional: with `cloud.relayUrl`,
      `drive.clientId` and `drive.clientSecret` (a "Web application" client) set, both providers use
      it instead (a QR code; nothing typed in the car). Not published, since it is a service to keep
      running (owner, 2026-12-15). An access is renewed by the client that got it.
    - **The trip viewer beside the videos** (owner, 2026-12-16): once the queue is empty the car
      keeps the viewer's page, `viagens.js` and a data file per trip in the same folder
      (`CloudSite`, [trip viewer](trip-viewer.md)), so the folder synced to a PC opens with a
      double click. Files of ours only, as above; a trip deleted to make room loses its data file on the next run.
    - Tested against fake servers (`CloudStoreTest`, `CloudPruneTest`, `scripts/test-login-relay.mjs`), not yet with a
      real account or in the car. Dropbox, on the emulator (2026-12-15): signed in with Google,
      connected, and read the space; Dropbox's page on the car's WebView 91 is not yet seen.
12. **Web app shell**: installed from a static https page that holds no data; "Baixar do carro"
    opens the car's page, "Importar" brings the file into the app's library.
13. **Viagens home and trip detail** on the same shared pieces, then **Gravações**, then
    **Ciclos**.
14. Later: native wrappers (Capacitor) for iPhone / Android.

## Open questions

- A "Viagens" dock icon so the trip player can be opened on its own?
- Fuel line unit: follow the ENERGIA setting (km/L or L/100) while driving and show L/h when
  idle (suggested), or always L/h?
- The fullscreen speed / gear / kW readout: on by default (suggested) or off?
- Phone app: its own repository or a folder in impulse-home?
- Is a public static page with no data on it acceptable?
- An H.264 recording option, since HEVC may not play in Android Chrome?
