# Trip viewer (PC)

Status: **built, first version (owner, 2026-12-15; DADOS, Histórico and on-video controls 2026-12-16).** Tested in Chrome on Windows with trip videos
from the cloud copy and a USB layout written by hand. The car side is tested by JVM tests only:
not yet written by the car to a real stick.

One HTML file that shows, on a PC, what the car's trip manager shows: the trip list, a trip's
page with its video, map, chart and the car's DADOS, and HISTÓRICO. It needs no server and
no account: it opens from the disk, and nothing it reads leaves the browser.

## Where it runs

| From | How | Works |
|---|---|---|
| USB stick | Double click `Impulse Viagens.html` in `Android/data/com.havalh6.viewer/files/recordings/` | Everything, offline (the map's streets need the internet) |
| Drive or Dropbox, synced to the PC by the provider's desktop app | Double click `Impulse Viagens.html` in the Impulse folder (Drive) or `Aplicativos/Impulse Home` (Dropbox): the car keeps it there (`CloudSite`, below). Or **Abrir pasta** on the folder, or drag the videos in | Everything the videos carry |
| The provider's website, or a phone | | No: neither runs a page from a file. Phones need the hosted page of the plan (trips-and-recordings, step 12) |

A page opened from the disk may load scripts beside it but may not read files, so everything the
car writes for it is a script. Files the driver picks or drops are read in the browser.

Video plays where the browser can decode it. The car records HEVC (H.265) by default: Chrome and Edge
play it with hardware decoding (most PCs since about 2016), Firefox does not. The page says so when a
video does not open.

## What it reads

- **`viagens.js`** (the car, on the stick): `window.IMPULSE_TRIPS` is the whole `impulse-trips`
  export (EXPORTAR's `.json`: every trip, its route, the samples of the last 30, its stops);
  `window.IMPULSE_VIDEOS` maps a trip's start to its data file.
- **`dados/viagem-<start>.js`** (the car, one per trip with video on the stick): calls
  `window.IMPULSE_TRIP_VIDEO(doc)` with the same document as an MP4's trip box (below), unzipped,
  with `tripStart` and each clip's `file` (its path beside the page) added.
- **`viagem-YYYYMMDD-HHMM.js`** (the car, in the cloud folder, one per trip sent, named after its
  video): the same, but a clip's `file` is the trip's MP4 and its `off` (ms) where the clip starts
  in it (the box's `atMs`); a stick's clip is a file of its own and has none. Tried by hand: these
  files written beside a synced Drive folder's MP4s open and play from there with nothing picked.
- **A trip's MP4** (the cloud copy, `viagem-*.mp4`): its trailing `uuid` box (TripMp4,
  TripExportSite), gzipped JSON `{format: "impulse-trip-video", version, part, parts, clips: [{start,
  atMs, ms, tlm}], trip}`, where `trip` is that trip's export. The page reads only the box headers
  and the box, so a 700 MB file opens at once.
- **An export's `.json`**: trips without video.

The same trip from several sources is one trip: the copy with the most samples wins.

## The pages

- **Viagens**: totals (trips, km, time, litres, electric share, how many with video), Todas or Com
  vídeo, and the trips by day (Hoje, Ontem, then the date; each day with its trips and km). A row
  has the route as a small drawing (an SVG from the route itself, no tiles, so a long list costs
  nothing: open dot the start, filled dot the end), the times, the places (one place and "ida e
  volta" when the trip came back), km, time, consumption (km/L, or kWh/100 km for an electric
  trip), electric share and a video mark. Rows are links: they open in a new tab too. The
  drawing carries the town (`startCity`, or "A → B" when the trip changed towns), kept by the
  car since TripStore v9: older trips get theirs when the car looks them up again, so a video
  sent to the cloud before that has none.
- **A trip** (one page, `#/consumo/<start>`; `#/video/<start>` opens it with the video shown): the
  town, day, times and odometer under the title; four figures (distance, time with the
  time moving, fuel with km/L and L/100 km, electric share with kWh and kWh/100 km) from
  `TripKit.kpis`. Then the video and the map side by side, the same height, each with its own
  row under it: under the video the moment (playback's, or the chart's under the pointer), each
  part only where the trip has it (a trip without video: speed, power and consumption, from its
  samples). Two rows, speed and gear, lamps and blind spot, a thermometer with Ext and Int and the 12 V battery (its
  voltage in a battery's outline, red under 12 V); then power (kW, its mode under it, the icon
  regen, electric or engine), consumption now (Instantâneo), and the battery and tank gauges
  filling the rest, to the right. One line where the strip is 1300 px wide (the video or the map hidden on a big screen).
  The clock is on the picture's corner, and in the strip while the video is hidden; under the map its colours, Velocidade, Elétrico, Combustível or Altitude on the left
  (`TripKit.routeSegments`, ENERGIA's bands) and their legend on the right. **Vídeo** and
  **Mapa** in the title's corner (or V and M) hide either, and the other takes the row; the choices
  are kept in the browser. Then the chart across. The route stays in view as the map's box changes,
  until it is moved by hand; the chart over time (`TripKit.energyChart`, ENERGIA's lines, with Estrada as a shade, and,
  once the video's data is read, the clips' RPM, Tanque and Bateria, `TripKit.CHART_LINES`, on the
  chart's clock: `chartClock`). Here it is drawn smooth (`drawChart`'s `smooth`, the PC's only: the
  car keeps its steps): thin curves, the first two over a fading fill, a value held until the next
  sample (`TripKit.smoothRuns`); the grid and the first two lines' scales, on the left and right edges
  in their colours, at round values (`TripKit.niceTicks`). Hovering shows a dot on each line and a tip
  with the time and the values there, and moves the car on the map; a click or a drag on the chart,
  a click on the map, or dragging the car along the route (the video and the strip follow as it
  moves; between two fixes far apart it goes along the line joining them), goes to that moment;
  refuels and charges as pins on the map. Below, **Dados da viagem**: the car's VIAGENS → DADOS
  (VIAGEM four and three, centred, COMBUSTÍVEL, ELÉTRICO, CUSTO, ANDROID AUTO), the same rows, groups and
  icons, with pt-BR decimals; then drawn here from the trip's own figures:
  - ABASTECIMENTOS E RECARGAS: what went in (L, or % of battery), the levels, and a refuel's cost.
  - AJUSTES, beside CUSTO, half each: the trip's clock as a bar coloured by energy mode (EV, EVP, HEV) with
    the drive mode on it, then a row per setting with its share of the distance, km, km/L and
    kWh/100 km. Stretches with the same label are one row (`settingRuns`).
  - CIDADE E ESTRADA: a column each with distance, electric share, km/L, kWh/100 km and what was
    used; "poucos dados" once on a side under 2 km (the rates need 2, `TripKit.citySplit`).
  CUSTO uses prices kept in this browser, typed in the card (R$/L, R$/kWh), until then the car's
  defaults (`TripKit.DEFAULT_PRICES`): the export carries no prices, since the car keeps its own in
  the page. PARADAS needs the export's `stopCount` (below), so a video sent before it shows "—".
- **Histórico**: the car's HISTÓRICO over the trips opened here. 7 dias, 30 dias (a bar a day), 12
  meses, Tudo (a bar a month), each bar electric km over combustion km; the change against the
  period before (distance, km/L, kWh/100 km); then DISTÂNCIA (total, electric with its share,
  combustion, time, a day or a month, average speed, or since when), COMBUSTÍVEL (average,
  used, refuelled from the stops) and ELÉTRICO (average, from the battery, recovered with its
  share, recharged). Not what only the car knows: the tank and panel readings, prices, WLTP.
  Electric km is capped at each trip's km, as the integration can edge past the odometer.
- **The video**, on the trip page: the trip on one timeline, as on the car. The clips play back to
  back (a cloud MP4's clips are one file, a stick's are one file each); between them the trip's
  samples go on without video, and the chart marks the stretches with video. Playing moves the
  chart's cursor, the moment and the car. Under the map's zoom two buttons: Centralizar no carro keeps the car in the middle (playing, seeking, hovering; not while the car is dragged; moving the map by hand turns it off), and Ver a rota inteira fits the route again. The controls are on the picture, as in a video player: a big play button while
  paused, a scrubber with the video stretches marked, then −10 s, play, +10 s, the time, 1× to
  8× and fullscreen; they hide 2.5 s into playback and come back on the mouse or a key. A click
  on the picture plays or pauses, a double click goes fullscreen. Keys: Space, the arrows (10 s), F, V and M (the video, the map).

## Layout

One spacing (`--gap`, `--pad`) for every page, so cards, map, chart and video share their edges,
and the pages take the window's width (up to 2400 px; the list 1800 px).

| Width | List | Trip |
|---|---|---|
| 1280 px and up | Totals and filters in a sticky column beside the trips | From 1100 px the video (about 55 %) and the map side by side, the moment and the map's colours under them; from 1100 px and 760 px tall the title, figures, those rows and the chart fit the window: with the video its shape sets the row (at most what leaves the chart 200 px) and the chart takes the rest, with the map alone the map takes the room and the chart stays short. The cards below on 4 columns (2 under 1400 px), VIAGEM and CIDADE E ESTRADA across two. From 1400 px the cards fill rows of twelfths: VIAGEM across in one line, COMBUSTÍVEL, ELÉTRICO and CUSTO by thirds, then halves, CIDADE E ESTRADA across when it would be alone |
| Under 1200 px | Totals across the top | Under 1100 px one column: video, the moment, map, its colours, chart |
| Phone (under 600 px) | A trip on two lines: time and km, then the places and the video mark | Figures 2 by 2, cards in one column, smaller controls on the picture and lamps |

Checked headless at 390×844, 1280×800, 1600×1000 and 1920×1080, with the video and without, and on
a trip with none: no sideways scroll, and on the desktop sizes the top fits the window.

## Shared with the car

The page is built on `tripKit.js`, as the car's screens are: the trip model, KPIs, route bands,
the chart and its lines, and the moment's rules (the car's player panel). Moved there for this page, and read by the
car's player too: `PLAYER_LAMPS` and `PLAYER_ICONS` (the panel's lamp and gauge icons, one SVG
source), `gearLabel`, `flowLabel`, `lampOn` and `playerKw` (battery kW from the pack's
current and voltage, with the trip's own kW between clips). `addTlm` and `addTripPoints` are the
web twins of `RecordingTelemetry.addClip` and `addTripPoints`: same shift, end, skips and gaps.

VIAGENS → DADOS moved there as well: `tripStats` (the rows, in the car's group order, formatted by
the caller: the car passes its units, the page pt-BR decimals through `fixed`), `settingRows`
(AJUSTES), `citySplit` (CIDADE E ESTRADA), `statGroups`, `statIcon` and `STAT_ICONS` (the
captions and icons). The car's `_energyTripStats`, `_energySettingRows`, `_energySplit`,
`_energyIconRow` and `_energyStatGroups` call them, so a row changed for one changes for both.

The export (`TripStore.exportTrips`) replaces a trip's `stops` count with its refuels and charges;
since this page it also keeps the count as `stopCount`.

The map is MapLibre with OpenFreeMap's streets under the route, as the car's player; the plain
background shows first and stays offline. Its setup is the page's own: the car's lives in
`index.html` (`_tripMapNew`).

## On the car (`UsbTripSite`)

- With a stick in, a minute after each trip is saved and when a stick comes in, on its own
  low-priority thread: the page (from the APK, `www/trip-viewer.html`, rewritten only when it
  changed; the native APK carries no page, which reaches the stick apart from the app, so a page
  already there is left alone), `viagens.js` (the whole export, a few MB with the last 30 trips' samples), and the data
  file of each trip whose clips are on the stick (written once; again only when a clip changed).
  Clips left in the car's memory cannot play from the stick, so they do not count.
- Each file is written aside and then put in place: a car switched off midway leaves the last one.
  A trip whose video is gone loses its data file.
- Not measured on the car yet: the export of every trip runs for each saved trip. It is the same work
  as EXPORTAR, at the lowest priority, while the car is parked.

## In the cloud (`CloudSite`)

- The same three things beside the trips' videos, at the top level of our folder: the page (sent
  when it is missing or its length changed), `viagens.js` (every trip; `IMPULSE_VIDEOS` lists the
  trips whose data file and video are both there) and one data file per trip sent.
- `CloudCopy` runs it once the queue is empty, after a trip is sent, after trips are deleted to make
  room, on connecting, and once after the app is installed or updated (a new page), under the
  uploads' rules (the network allowed, not while driving or recording), on the cloud's low-priority
  thread. A few MB a run, against hundreds per trip.
- A file already there gets a new version of itself (Drive: an upload to its id; Dropbox: overwrite
  at its path), so the PC that syncs the folder updates it in place; any other of that name goes.
  Drive is told each file's type by its name (`DriveClient.typeOf`).
- A data file is built from the trip's clips while the car still has them, laid out as the video
  was sent: at most 3 a run, the newest first, so trips sent before this get theirs too. A trip
  whose clips are gone is not asked again (the `site` state, kept per account as `sent` is). A
  data file whose video is gone there goes with it.
- Copies put in the folder by hand (from a PC) are not the app's: Drive's `drive.file` hides them
  from the car, so it adds its own beside them and the PC shows "viagens (1).js". Delete the hand-made
  ones once. Opened as "Impulse Viagens (1).html", the page reads "viagens (1).js" too.
- Tested against a folder kept in memory (`CloudSiteTest`), and on the emulator against a real Drive
  (2026-12-16): signed in, it sent the page and `viagens.js` in 5 s and the PC got them. The
  emulator has no saved trips (the demo's are the page's own), so the data files wait for the car.

## Build

`trip-viewer/viagens.html` is the source; opened from the repository it loads MapLibre and
`tripKit.js` from there. `scripts/build-trip-viewer.mjs` inlines the tags marked `data-inline` into
one file (about 0.9 MB, mostly MapLibre): `build/trip-viewer/Impulse Viagens.html` by hand, and
`prepare-android-www.mjs` puts it in the APK. Not downleveled: it runs on a PC's browser.

Tests: `scripts/test-trip-viewer.mjs` (the telemetry readers, the shared panel rules, the trip
figures and their icons and that the car reads them, the history sums, the build, the MP4 box read
by the page's own code), `scripts/test-energy-split.mjs` (the city and road split, now in the kit),
`UsbTripSiteTest` (the files on the stick, and an MP4's box keeping its bytes), `CloudSiteTest` (the
files in the cloud folder, never twice, gone with their video) and
`TripPlacesTest` (the towns, and `stopCount` beside the stops in the export).

## Not yet

- Phones: the hosted page (trips-and-recordings, step 12).
- Brake and turn marks on the trip's chart (`RecordingTelemetry.events` has no web twin yet).
