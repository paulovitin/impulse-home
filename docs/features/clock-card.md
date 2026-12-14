# Clock

The clock is a widget on the board and a card on the bottom rail. Both show the same four faces
and read the device's wall time, including offline and in demo mode.

## Faces

Each face is a designed composition, not a menu of dial/date/digital toggles. The code key is stable
and stored in settings; the name is what the user sees.

| Key | Name | Details it exposes |
|---|---|---|
| `panorama` | Órbita | seconds sweep and day progress |
| `meridian` | Chronograph | dial marks: `index` or `plain` |
| `split` | Monogram | plates: `frost` or `flat` |
| `date-spine` | Painel | date as `month-name` or `numeric` |

The rail's default face is `panorama`; a widget's default is `meridian`. Older widget styles map onto
these: `twin` and `atelier` to `meridian`, `signal` to `panorama`, `datebook` to `date-spine`.
Unknown values fall back to the default without overwriting a valid saved setting.

## Settings

Each desktop stores separate widget and rail settings. Android normalizes them in
`NativeDesktopStore`. The browser uses `assets/clock-core.js` with the same setting keys.

```json
{ "bottomClock": { "version": 2, "face": "panorama", "hourFormat": "system",
                   "dialMarks": "index", "splitPlates": "frost",
                   "dateSpineFormat": "month-name", "dateWording": "short" } }
```

A widget keeps a smaller `{ version: 1, style, hourFormat }`. `hourFormat` is `system`, `24` or `12`;
`dateWording` is `short` or `long`. Unknown or corrupt values are normalised, never thrown.

Tap the clock card on the rail or open the widget's clock settings to see a live face gallery, the
hour format and the selected face's detail controls. Settings are saved as they change for the
active desktop. Select **Widget** or **Card inferior** to choose which clock to edit. **Desfazer
alterações** restores both clock settings from when the editor opened.

## How it is drawn

- Android draws the faces with `NativeDesktopClock` on a Canvas in the rail card and the `1x1`,
  `1x2`, `2x1` and `2x2` widget sizes. `NativeDesktopClockModel` holds their design dimensions,
  the wall-time snapshot and the rules for the hands and sweep.
- The browser's `assets/clock-elements.js` hosts the SVG faces from `assets/clock-faces.js`.
  Use those layouts as the reference for the Android coordinates and proportions.
- Android records the minute-level face as a `Picture`. A seconds tick replays that face and
  draws Órbita's sweep along its rounded perimeter.

## Time rules

- Take one wall-clock snapshot per refresh and derive every digit, the date and the hands from it;
  never count frames or increment a stored minute. Hands use the local components
  (minute `m x 6` degrees, hour `(h mod 12) x 30 + m x 0.5` degrees), so both jump at the minute
  boundary and 59 to 00 never takes the long way round.
- 24h runs 00:00-23:59. 12h shows 12:00 AM at midnight and 12:00 PM at noon with a day period.
  Locale and timezone follow the device; a missing timezone name hides that label, it does not make
  the time unavailable.
- If a platform time or format call really fails, show `—:—`, never a plausible frozen time.

## Performance rules

The clock lives on a main thread that is already the bottleneck, so a tick must stay local.

- Android shares one scheduler across visible clocks. It targets the next minute boundary, or
  the next second while an Órbita face is visible. Scroll, visibility and device time settings
  changes update which clocks need a tick.
- A tick invalidates the affected clock views. The car scene, rail and widget layout stay out of
  the tick path.
- The clock reuses dial geometry and date formatters. A change of face, size, theme or system
  time settings refreshes the affected cache.

## Tests

`NativeDesktopClockModelTest` covers the Android view boxes, sweep geometry, hour formats, calendar
and scheduler boundaries. `scripts/test-clock-face-labels.mjs` and `scripts/test-clock-sweep.mjs`
cover the browser asset. Check the visual layouts on the emulator and measure performance on the
car. [Measuring and performance](../engineering/measuring-and-performance.md).
