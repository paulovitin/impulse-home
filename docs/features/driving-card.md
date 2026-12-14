# DRIVING card — drive mode, power mode and energy recovery

Replaces the three separate quick cards (`driveMode`, `powerMode`, `regen`) and
sits alongside the older `modes` widget rather than deleting it. Composition
follows the recommendation in `docs/vehicle-data/oem-reference/README.md`: Vehicle Center
groups driving-related settings onto one surface, so the glance card anchors on
the selected drive mode and everything else is progressively disclosed in the
popup.

## What is connected

| Control | CAN key | Evidence level |
| --- | --- | --- |
| Drive mode | `car.drive_setting.drive_mode` | Bridge-supported (read + allow-listed write) |
| Power mode | `car.ev_setting.power_model_config` | Bridge-supported |
| Energy recovery | `car.ev_setting.energy_recovery_level` | Bridge-supported |
| Steering assist | `car.drive_setting.steering_wheel_assist_mode` | Bridge-supported |
| Stability control | `car.drive_setting.esp_enable` | Bridge-supported |
| One-pedal driving | `car.ev.setting.pedal_control_enable` | Bridge-supported (Impulse read + write) |

One-pedal is the only key this work added, and it is evidenced rather than
invented: Impulse lists `car.ev.setting.pedal_control_enable` in **both**
`ThemeBridgeImpl.getAvailableKeys()` (readable) and `CarDataWriteReceiver`
(writable), and its `RegenScreen` toggles it with `"1"`/`"0"` on a long press —
the same key, values and gesture used here. **Note the separators:** it is
`car.ev.setting` with dots where its neighbours are `car.ev_setting` with an
underscore. That is not a typo, and "fixing" it silently breaks the write.

The other five already existed in `CAR_MODE_GROUPS` / `CAR_MODE_ESP` and are written
through the same `_setCarMode` path the `modes` widget uses. **No telemetry
contract was changed and no new key was invented.** The values and their labels
are the ones Impulse's settings menu uses.

Groups are addressed through `CAR_MODE_GROUP_INDEX` (`{ drive, power, steer,
regen }`) rather than bare array positions, because reordering `CAR_MODE_GROUPS`
would otherwise silently repoint a control at a different CAN key — the old
call sites read `CAR_MODE_GROUPS[3]` for regeneration with nothing to catch it.

## Source vocabulary

The badge is computed over the three *primary* groups (drive, power,
recovery) and follows `docs/vehicle-data/signals-and-limits.md` rule 5:

| State | Badge | When |
| --- | --- | --- |
| demo | `DEMO · SIMULADO · NÃO É DO VEÍCULO` | `_demoPreview` (emulator) |
| browser | `PRÉVIA LOCAL · NÃO É AJUSTE DO VEÍCULO` | not the Android shell |
| not ready | `INDISPONÍVEL · VEÍCULO NÃO PRONTO` | Android, no `READY` or no `setCarData` |
| pending | `PENDENTE · AGUARDANDO O VEÍCULO` | a write is out, not yet acknowledged |
| live | `VEÍCULO · AO VIVO` | all three reported within 2 min |
| partial | `PARCIAL · ESTADO DO VEÍCULO` | some reported within 2 min |
| stale | `DESATUALIZADO · ESTADO DO VEÍCULO` | reported, but older than 2 min |
| none | `INDISPONÍVEL · SEM ESTADO DO VEÍCULO` | nothing ever reported |

The predecessor `_modeCardVisual` abbreviated the demo state to
`DEMO · LOCAL PREVIEW`; the full badge is required and the contract test now
asserts the short form cannot come back.

**A group the vehicle has not reported stays `—` on a head unit.** The demo
default is only consulted when the app is explicitly a preview
(`!this._androidApp || this._demoPreview`) — on the car, a plausible-looking
"Normal" would be indistinguishable from a real reading.

## Controls

Every option is a button that writes its own raw value. It is deliberately not
a cycle: cycling steps the vehicle through modes the driver did not ask for,
and the three legacy quick cards did exactly that. The legacy `cycleDriveMode`
/ `cyclePowerMode` / `cycleRegenMode` dock commands stay wired and allow-listed
for native shells installed before this merge.

Real commands from the widget, popup and rail require a live vehicle feed.
They read `READY` as a boolean, including the first element of a braced
vector. The recorder has separate rules for interpreting trip state.
A repeated vehicle reading keeps an unchanged `READY` valid. After 20
seconds of silence the controls show stale data and check the feed again at
tap time. A change of service requires a new `READY` report. The registered
launcher also checks access before staging a command.

## The rail cards wear a soft wash

Coffee OS fills these cards with per-mode artwork, which reads far warmer than a
flat frost with line art on it. Ours is **painted, not shipped**: a gradient
costs no assets, no download and no cold-start on a head unit that already takes
~14s, works in both themes from one recipe, and cannot become a redistribution
question the way lifted OEM art would. For scale, the OEM's own card images run
268-574 KB each.

`drivingWashColor` maps the card's state to a hue; `makeFrostLayer` blends it
into the card's fill and adds a radial pool of light behind the graphic. Two
things that had to be true:

- **Tint the fill, do not veil it.** The first attempt laid a translucent layer
  over a fill that is already 0xE0 opaque and it was invisible on screen. The
  fill colours are blended toward the wash instead — strong at the top, nearly
  gone by the bottom, so the readout keeps a clean ground.
- **It is not the accent.** The accent means "selected" or "live" all over these
  cards; a card-wide fill in that colour would drown the signal. These are scene
  colours — green for eco, ice for snow, warm for sport — and the drive, power
  and recovery families are pulled apart so three adjacent cards do not read as
  one block.

**`refreshQuickCardsTheme` rebuilds every card background**, so it has to carry
the wash too. It does not have the descriptor, only the view, which is what
`washForCardView` and `lastDrivingWash` are for. Getting this wrong is silent:
the card paints correctly at build time and then goes flat on the next payload,
which looks exactly like the wash never having worked at all. Two other repaints
in that method were also clearing the maps that make it work.

## Sport borrows the interface

Sport is the one mode allowed to overrule the configured accent: while it is
selected, `_effectiveAccentColor()` returns `#e0392c` and the whole interface —
widget chips, popup selection, rail glyphs, the tyre readout — goes red.

**It is a display override and nothing else.** `state.accentColor` is never
written, so the user's colour is still theirs and comes straight back the moment
Sport is left. It also fires only on an explicitly selected Sport, never on the
demo fallback: a preview default is not a reason to repaint the car's interface.

The accent reaches the rail through the payload, and that surfaced a latent bug
worth knowing about. **Accent-tinted native children bake their colour in when
they are built**, and `refreshQuickCardsTheme` only repaints backgrounds and
text — so the workspace icons kept the red after leaving Sport. Changing the
accent now rebuilds the rail. That bug predates this feature (any accent change
in Desktop Studio hit it); Sport just changes the accent often enough to make it
obvious.

## The rail card has no quick menu, and its second line is fixed

The rail card used to open a native popup of the modes when its body was
touched, with the full page as the last row. It no longer does: **the text
opens the DRIVING popup directly, and the icon cycles the mode.** The second
line of all three tiles says so, fixed, in pt-BR:

> Clique no ícone para alternar e no texto para abrir o painel

(`DRIVING_RAIL_HINT`). It replaces `VEHICLE · LIVE`, which is a provenance
badge and told the driver nothing they could act on. Freshness has not gone
anywhere: the widget and the popup still show the badge from
`drivingSource`, and the rail's own DEMO chip reads `driving.drivingSource`
too (`bottomCardDemoSources`), so the tile's second line and its DEMO state no
longer share one value.

The menu machinery went with it: `_drivingMenuRows`,
`_applyDrivingMenuCommand`, the `drivingSet:<group>:<value>` command and its
native allow-list, and `parseQuickMenu` / `showQuickMenu`. That command was
the one value-carrying door into `setCarData` besides the fixed action tokens;
the contract test now asserts it stays gone. `showQuickMenuRows` remains — the
rail's edit-mode ⋯ menu uses it.

## Gestures

Each rail tile carries up to three:

| Gesture | What it does |
| --- | --- |
| tap the text | opens the DRIVING popup ("Controles de condução") |
| tap the graphic | quick change for that one mode |
| hold the Energy recovery graphic | opens the configured DRIVING destination with the one-pedal control |
| hold the card body | opens the rail editor |

The drive icon cycles **Eco → Normal → Sport only**. Stepping a driver into
Neve/Areia/Lama from a rail tap is a surprise, not a quick action; the terrain
modes are a deliberate choice and stay in the popup. From a terrain mode the
cycle re-enters at Normal, and the three dots under the glyph light none —
which is true, the toggle is not on any of its own positions.

The recovery icon steps the level, unless one-pedal is on: then it turns
one-pedal **off and restores the level selected before it was enabled**. That
memory (`_regenLevelBeforeOnePedal`) is ours. Nothing on the bus reports a
"previous" level, so when none was ever reported the level is left alone.

## Glyphs come from a real icon set

The mode glyphs are [Tabler Icons](https://github.com/tabler/tabler-icons)
(MIT, © 2020-2024 Paweł Kuna) on the same 24x24 / 2px grid the cards already
used: `leaf`, `road`, `bolt`, `snowflake`, `ripple`, `droplets`.

**AWD has no glyph — it is drawn as the boxed code `4×4`.** Three real icons
were tried and each failed for a different reason: `car-4wd` is semantically
exact but its pill-shaped wheels read as blobs at 52px, `car-suv` says "SUV"
rather than "all four wheels are driven", and a bare `wheel` collides with
both the Lama glyph and the steering control on the same screen. No icon set
has a mark for this concept that survives the size, so it reuses the POWER
card's treatment (`CAR_DRIVE_MODE_BADGES`, `drawCodeBadge`): type instead of
line art, legible at any size, and the two identity-bearing cards now match.

`CAR_STEER_GLYPH` is Tabler `steering-wheel`, and it appears on the
**selected** steering option only. The row is one of three containing "Normal",
so it needs something to tell it apart from drive and recovery — but three
copies of the same wheel would do only that and say nothing about which option
is chosen. One wheel does both. Effort bars were the obvious alternative and
the wrong one: they would have been identical to the recovery row sitting
directly beside it, making the two rows harder to tell apart rather than
easier. It goes through the same flattener as everything else
(`SINGLE` in the generator) because the wheel is built from arcs and is
otherwise undrawable on the rail.

`CAR_REGEN_LEVEL_GLYPHS` is the other non-icon mark — three ascending bars for
Baixo / Normal / Alto, the same low-mid-high shape the rail card draws. It
carries the meaning the `LEVEL 1/2/3` line used to, now that the options are
one line.

They were hand-drawn first and it did not work. The shapes kept colliding with
each other — tyre tread read as a barcode, a hub circle read as an eye, four
wheels read as a window grid — and each fix was another guess. Worse, the web
table and the native card each carried their own copy of every shape, so the
two drifted.

`scripts/build-drive-mode-glyphs.mjs` flattens each icon to absolute M/L/C/Z
with a space after every command letter: relative commands resolved, shorthand
expanded, and **elliptical arcs converted to cubics at build time** rather than
on the head unit. That subset is why the rail card can draw the same art from a
ten-line tokenless parser instead of an SVG engine, and why there is one table
instead of two. The path travels in the rail payload and is validated on arrival
like any other untrusted string (`sanitizeGlyphPath`).

Re-run the script to change an icon; do not hand-edit the table.

## One visual language across the three surfaces

The widget and the popup drew the same control two different ways: the popup's
tiles read as buttons, the widget's dimmed flat chips read as labels. The
popup's treatment won, and the widget chip is now that tile at a smaller size —
same border, same fill, same accent ring when selected. An unselected chip is
muted through **colour**, not opacity, because opacity also dims its icon.

Three details that came out of using it:

- **A press on a chip lit the whole widget.** `:active` applies to every
  ancestor of the pressed element, and `.hv-widget-card:active` scales the card
  and rings it in the accent — right for a card that is one tap target, wrong
  for one full of buttons. `:has()` would be the tidy fix but the car runs
  WebView 91, so the card marks itself `has-controls` and opts out. Feedback
  lives on the chip instead.
- **Three rows contain an option called "Normal" and two contain "Sport".** The
  drive row — the one with seven options — carries each mode's own glyph beside
  the word, and every row head prints its current value in bold on the right.
- **The group head no longer repeats the selected value.** It earned its place
  when the options were bare words; now every choice is a lit tile carrying its
  own mark, so the value on the right was the same fact twice.
- **A lit border is a weak way to say "on".** The two booleans spell it out:
  `ONE-PEDAL  OFF`, `ESP  ON`.

Booleans are one tile that lights rather than competing ON/OFF pairs, in the
popup as well as the widget. That is what lets the popup fit on one page: the
groups run in two columns with DRIVE spanning both, so ASSIST — the only way to
reach one-pedal from there — is no longer below the fold.

**Every options grid needs its `cols-N` rule.** `.cols-2` was missing, so the
two ASSIST toggles silently fell back to the four-column default and clipped
`ONE-PEDAL` to `O…`. The class was present in the markup and the container was
the right width; only the rule was absent, which is a hard thing to spot by
reading.

## What the popup does not say twice

Three lines were removed after review, all of them repeating something already
on screen:

- **The meta row** held the source badge and a summary (`ECO · HEV · RECOVERY
  NORMAL`). Every group head already prints its own current value in bold, so
  the summary was a third copy. The badge is required and stays — it moved up
  beside the popup title, which is where a dialog's status belongs.
- **The note under the controls** restated the badge in a sentence. It now
  renders only when `controlsDisabled`, the one case where it says something
  the badge cannot: *why* nothing on the card responds.
- **The option's second line** (`ROAD`, `LEVEL 2`, `HYBRID EV`). The hints are
  still in the group model and unused — bringing them back is re-adding one
  `<small>` to the markup. Where a hint carried real meaning rather than a
  restatement, a mark replaced it: recovery levels got their ascending bars.

With those gone the popup sizes to its content (`.hv-card-focus.fit`) rather
than filling a fixed frame. Only Driving opts in; the other focused cards keep
the frame their layouts were built against.

It then **centres on the band the dock leaves** -- half the available height
below `--hv-popup-top`, pulled back by half its own height -- instead of hugging
the top with a gap underneath. The `.fit` transforms are declared after `.on` so
both states stay under its specificity. Tiles took the reclaimed room back
(56px), so the popup measures ~440px: taller than the trimmed version, still
with zero overflow.

## Layout

`1x1`, `1x2`, `2x1`, `2x2`, `3x1`, `3x2`.

The widget is a **control surface, not a readout** — it shows the same option
groups as the popup. It shipped once as a hero-plus-two-cells glance card, which
made it the only surface where a mode could be seen but not changed; the retired
MODES widget had this right, compacting its buttons all the way down to 1x1.

- one row per group, and rows claim height in proportion to the chip lines they
  need. Equal shares squeezed the seven-option drive row into one line's worth
  of space and the buttons overlapped.
- `2x1` / `3x1` run the groups as columns; five stacked rows do not fit a
  one-row-tall slot.
- `1x1` shows the three road drive modes, power and recovery. Seven buttons in
  a 1x1 slot are unreadable.
- one-pedal and ESP are booleans, so each is a single chip that lights when it
  is on, sharing one row — a row cheaper than rendering ON and OFF pairs.
- there is no foot line. The header badge is the source claim; repeating it
  below, next to a "TAP TO OPEN" for an affordance the whole card already has,
  spent height the controls wanted.

Colours resolve through `--hv-widget-fg`, `--hv-accent`, `--hv-frost-edge`,
`--hv-frost-inner` and `--hv-frost-fill-strong`, so the card works on both
boards and honours the configured accent. The older `.hv-modes-chip` rules
hard-code `rgba(255,255,255,…)` for border, fill and text and are unreadable on
the light board — the contract test fails if that pattern is copied into
`.hv-driving-*`.

## Bottom-bar migration

`H6_DRIVING_LEGACY_CARD_IDS` maps `driveMode` / `powerMode` / `regen` to
`driving` inside `_normalizeBottomCards`, so a desktop saved before the merge
keeps a rail slot instead of losing up to three entries. Three legacy ids
collapse to one card; the existing dedupe drops the extras.

## The template engine wraps every {{ value }} in a span — and that bites

`{{ wg.drivingMode }}` is not rendered as a bare text node. The `text/x-dc`
compiler emits `<strong><span class="sc-interp">Normal</span></strong>`, so a
DESCENDANT rule like `.hv-driving-name span { font: 7px ... }` — written to
style the kicker underneath — also matches the interpolated text inside the
hero and silently shrinks it to 7px.

The symptom is nasty because `getComputedStyle(strong).fontSize` still reports
the 42px you asked for: the rule lands on the inner span, not the `<strong>`.
Setting an inline `style.fontSize` on the `<strong>` changes nothing either.
`document.elementFromPoint()` over the painted glyphs is what identifies it in
one call — it returns `SPAN.sc-interp` with the wrong `font-size`.

Use a child combinator (`.hv-driving-name > span`) for any rule that styles a
span next to interpolated content. `small`, `em` and `i` are safe, which is why
the Tires card never hit this.

**This is not only our bug.** The same descendant pattern is live in three
shared card rules and shrinks their values the same way:

| Rule | Card | Value affected |
| --- | --- | --- |
| `.hv-status-cell span` | Vehicle Status | BATTERY / GEAR / STATE |
| `.hv-range-stat span` | Range | EV / GAS km |
| ~~`.hv-consumption-kpis span`~~ | Consumption | fixed 2026-09-13 (`> div > span`, and `.hv-consumption-chart > span`) |

Confirmed visually for Vehicle Status on the emulator (the cell values render
at 7px instead of 14px). Left alone deliberately: those cards are owned by
other agents right now and a one-character selector change belongs in their
branch, not this one.

## Screenshots

`docs/driving-card/`, captured on the Haval emulator at 1920x720 through
`scripts/device-cdp.mjs serve` (no APK install):

| File | What |
| --- | --- |
| `driving-dark-2x1-1x1-3x1.png` | dark, row variants |
| `driving-dark-2x2-1x2.png` | dark, tall variants with the quick chips |
| `driving-dark-popup.png` | dark popup |
| `driving-light-2x1-1x1-3x1.png` | light, row variants |
| `driving-light-2x2-1x2.png` | light, tall variants |
| `driving-light-popup.png` | light popup |
| `driving-unavailable-dark.png` | vehicle not ready — card |
| `driving-unavailable-popup.png` | vehicle not ready — every option disabled |

Accent was verified separately by setting `accentColor` to `#e0674a`: the mode
glyph, the selected option ring and the recovery bars all follow it.

## Known limitations

1. **No round-trip verification.** These are level-2 (bridge-supported) keys.
   Nothing here has been observed on a vehicle across H6 variants, so the
   `PENDING` state is a UI guard, not proof the write was accepted. Per the OEM
   audit's follow-up list, drive/power/recovery reads still need capturing on
   the car before the writes can be called round-trip verified.
2. **No variant filtering.** All seven drive modes are offered because
   `CAR_MODE_GROUPS` offers them. Vehicle Center filters mode arrays by the
   vehicle's observed capabilities and we cannot yet: a variant without, say,
   AWD will show an option that does nothing. Filtering needs an observed
   capability signal first.
3. **The older `modes` widget still exists** and still uses its dark-only chip
   styling. It was left alone deliberately — retiring it is a separate change
   that touches saved widget layouts.
4. **ESP OFF is offered.** It was already reachable from the `modes` widget and
   is allow-listed by the bridge; it is placed last in the popup, under
   `STABILITY CONTROL`, rather than on the glance card.
