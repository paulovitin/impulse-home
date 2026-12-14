# Power flow (ENERGIA card)

The widget, the expanded popup and the native bottom card all draw the same schematic top-down
chassis. A Canvas overlay draws the battery and flow indicators over the
approved raster for each variant. The artwork is schematic. The modules
indicate charge level and the layout is illustrative.

## Data contract

| Input | Display and limits |
|---|---|
| `car.ev_info.cur_battery_power_percentage` | Battery SOC, 0-100%. |
| `car.ev_info.power_battery_voltage` | Pack voltage in V, as published. |
| `car.ev_info.cur_charge_current` | Current in A, as published; its polarity is **not** interpreted as charge or discharge. |
| `haval.power.flow` | Categorical engine / front / rear activity reported by Impulse. Not measured axle power. |

- Battery power is `abs(voltage x current) / 1000` kW. That is electrical pack power, not wheel
  power, engine output, torque split or grip. Negative current never causes regeneration arrows by
  itself.
- Impulse's `PowerFlowMapper` maps the OEM energy states but can also infer both-axle activity
  from speed and electrical power for unknown or idle values, and its
  `v1|state|ice|front|rear` packet carries no measured-or-inferred flag. The popup therefore calls
  the activity *reported* and says it may be estimated. The viewer adds no inference of its own and
  never turns categorical values into percentages.
- Do not infer regeneration from current polarity, nor engine-to-battery flow from the engine
  being on. No per-wheel torque, traction percentage or per-cell voltage exists on the bus.
- Snapshots expire after 120 s. A stale flow cannot keep arrows active while other readings stay
  fresh, and a stale SOC shows a dash. Invalid packets are rejected. LIVE / PARTIAL / STALE /
  UNAVAILABLE describe what was received, not whether the upstream interpretation is right.
- Never use the presence of the OEM energy package as proof that power data is available.

### Session graph

The last-60-seconds battery-load graph records voltage/current pairs at most four times a second.
Both readings must be at most two seconds old and no more than 1.5 s apart. It keeps at most 241
samples, leaves a gap wherever there is more than two seconds without data, and never retrieves or
invents OEM history. The peak and the vertical scale refer to that window only. Demo mode draws a
separately labelled example and never inserts synthetic samples into the recorded history. Power
refreshes use the UI-only state path with a 250 ms throttle; while the popup is open a one-second
UI-only timer advances the window even when no sample arrives, and it stops when the popup closes.

## Variants

| Variant | Electric axles | Notes |
|---|---|---|
| PHEV 19 kWh | front | taller pack faces |
| PHEV 34 kWh and GT | front and rear | independent front and rear power paths; the only variants with a rear electric drive unit |
| HEV (1.6 kWh) | front | smaller transverse pack; never shows plug-in charging |

Never default an unknown variant to AWD: use the model selection or show an unavailable state.
There is no longitudinal cardan shaft in the artwork.

## Chassis art and overlay

- The runtime chassis files are three 350 x 770 images with a transparent background, so a light
  card shows its own surface instead of a black rectangle. They are produced from the approved
  renders by `scripts/build-approved-chassis-assets.mjs`, which strips the baked labels, cuts the
  studio backdrop and prints the overlay geometry used by `drawPower` in
  `MainActivity` and the diagram in `NativePanelPower`.
- The backdrop is not colour-keyed (frame openings and silver castings overlap the ground in
  brightness). The ground is flood-filled across smooth neutral pixels only and becomes black with
  an alpha equal to the darkening, so contact shadows survive as real shadows on both themes.
- If the chassis image is missing, keep the battery and the textual state; never hide the whole
  card or silently switch model.

### SOC modules

Ten fixed-size modules, 2 x 5 on the pack, filled from the rear row forward. For module `i`
(0-9) the intensity is `clamp(SOC / 10 - i, 0, 1)`; fractional SOC is preserved for brightness and
only the displayed percentage is rounded. At 12% the first face is fully lit, the second is at 20%
and eight are dark. Faces never resize with charge. Unknown, non-numeric, out-of-range or stale SOC
is dark with a dash, never a fabricated zero; 0% is shown as `0%`.

The native diagram uses the same module positions on the popup and the widget.
PHEV layouts reserve the top of the pack for the percentage and caption. The
smaller HEV pack places them on a plate above it. A 2.4 second charging sweep
crosses the entire cell grid in 16 steps. It stays below the caption.

### Flow and motion

- **Standby:** steady, no animation. **Charging or recovery:** the boundary module breathes between 30% and
  100% of its fraction and a shimmer climbs the lit modules; the pack rim takes the direction
  colour. **Supplying:** the shimmer runs back toward the rear row.
- **Routes:** a soft ribbon, a core line and a comet (tail and bright head) every 48 units, ordered
  in the direction energy travels. Regeneration reverses every segment, wheel branches included,
  from the same geometry. On Android, the card, widget and popup advance one interval
  every 1.5 seconds below 8 kW, 1 second from 8 to under 30 kW and 0.6 seconds from
  30 kW. Missing power uses the middle speed. A running engine at idle with both
  axles inactive lights the generator path to the pack. The two larger widgets
  (2×2 and 3×2) display the same history as the popup.
- In DEMO the panel, rail and 3D renderer use the same ten example packets. Each
  step lasts 4.2 seconds on Android's elapsed realtime clock. Vehicle readings
  take precedence. The `powerwidgets` check covers all six sizes and verifies
  that the example curve leaves the recorded history empty.
- **Driven wheels:** a ring radiates out on drive and gathers in on regeneration. Working motors and
  a running engine get a breathing outline.
- Mixed axle directions leave the pack edge neutral, because the net battery direction is not
  known. Stale flow clears routes and highlights on its own, without touching a fresh SOC.
- With reduced motion the phase freezes and the static direction chevrons remain.
  The rail redraws the visible graphic at up to 30 fps while a pulse is active.

### Colours

Drive `#22c9ff`, regeneration `#53ed91`, engine `#ffb65c`. Colour never carries state alone:
direction chevrons and text accompany it.

## Responsive behaviour and accessibility

The graphic's own height, not the viewport, decides what is readable:

- 600 px and taller: the percentage can sit inside the graphic (about 13-16 px).
- 240-599 px: hide the internal percentage and show SOC outside at 14 px or more.
- Under 240 px (the native rail): external SOC and state are required; keep routes at least 3
  screen pixels wide and reduce the chevron count.
- Reserve the full width of `100%` and of the dash so SOC is never truncated.
- The rail card opens the panel. A change of charge level should leave focus alone.

## Verification

With the asset bundle, run `node scripts/test-power-graphics.mjs` to check each
approved chassis for size and transparency. `scripts/test-power-card-contract.mjs`
checks the native rail painter. The JVM suite covers `NativePanelPower`,
`NativePanelPowerPack`, cell rendering and motion. Run the `powerwidgets` check on
the preview emulator for the six widget sizes.

Still to confirm on the vehicle: voltage and current units and packet transitions on the installed
Impulse (engine charging, single-axle regeneration, expiry with no bus), contrast and native layout
on the physical panel.
