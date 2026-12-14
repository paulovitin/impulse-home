# DRIVING card — drive mode, power mode and energy recovery

The drive mode, power mode and recovery rail cards open a shared driving panel.
`NativePanelDrivingData` owns value mapping, source badges and one-pedal transitions.
The panel and widget use `NativePanelDriving`.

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

## Source vocabulary

The badge is computed over the three *primary* groups (drive, power,
recovery) and follows `docs/vehicle-data/signals-and-limits.md` rule 5:

| State | Badge | When |
| --- | --- | --- |
| demo | `DEMO · SIMULADO · NÃO É DO VEÍCULO` | simulated telemetry |
| not ready | `INDISPONÍVEL · VEÍCULO NÃO PRONTO` | vehicle or command channel unavailable |
| pending | `PENDENTE · AGUARDANDO O VEÍCULO` | a write is out, not yet acknowledged |
| live | `VEÍCULO · AO VIVO` | all three reported within 2 min |
| partial | `PARCIAL · ESTADO DO VEÍCULO` | some reported within 2 min |
| stale | `DESATUALIZADO · ESTADO DO VEÍCULO` | reported, but older than 2 min |
| none | `INDISPONÍVEL · SEM ESTADO DO VEÍCULO` | nothing ever reported |

## Gestures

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
memory belongs to the launcher. If the previous level is unknown the launcher leaves
the recovery level alone.

## Glyphs come from a real icon set

The mode glyphs are [Tabler Icons](https://github.com/tabler/tabler-icons)
(MIT, © 2020-2024 Paweł Kuna) on the same 24x24 / 2px grid the cards already
used: `leaf`, `road`, `bolt`, `snowflake`, `ripple`, `droplets`.

`NativePanelDrivingGlyphs` holds the drawing paths. The AWD badge uses the code `4×4`.
The rail refreshes the active accent and repaints existing graphics when the theme changes.

## Verification

Run `scripts/test-driving-card-contract.mjs` and `NativePanelDrivingDataTest` for
the rail actions, long press, mode vocabulary and state transitions. Check command
order and acknowledgements with the [vehicle command tests](../engineering/testing.md).
A command receipt from Impulse and a change in the reported vehicle state are
separate observations.
