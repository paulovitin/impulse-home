# UI surfaces: card, widget, popup

Three different things in this app are all loosely called "the card", and the
confusion is expensive: a change verified on one surface can be completely
broken on another. This is the vocabulary. Use these words in commits, issues
and agent briefs.

| Term | Where it lives | Who draws it | Sizes |
| --- | --- | --- | --- |
| **card** | the launcher rail along the bottom | **native Android** (`MainActivity`) | fixed rail tile |
| **widget** | the one full-size widget board, beside the car | `NativeDesktopView` and `NativePanels` | grid cells up to 3×2, plus 4×2 for Consumption |
| **popup** | floating over the workspace, dismissed by a backdrop tap | `NativeHome`, `NativeFocusPopup` and `NativePanels` | 3×2 or 6×2 |

## Native Android implementation

`NativeDesktopStore` owns the 6×2 layout, per-desktop destinations, card order and appearance.
`NativeDesktopView` mounts the visible widgets and stages adjacent pages. It determines the
free columns for the car and clips the workspace to the actual window. `NativeDesktopEditor`
handles layout, wallpaper, theme, rail and clock settings.
Holding empty space starts with the grid. After choosing a cell, the editor
keeps the full gallery visible. Disabled entries distinguish an existing widget
(**Adicionado**) from a widget that cannot fit at this cell (**Sem espaço**).
Size icons show the footprint in grid cells. The editor skips the size prompt
when a widget has only one valid size.
Long-pressing a widget opens its editing menu. Moving preserves its size. Resizing
offers sizes that fit anywhere on the board, then highlights valid destinations.
The layout changes only when a destination is selected. The widget keeps its ID and
settings through either operation. **Cancelar** or **Fechar** exits placement
without saving. Android Back returns to the previous step. For widgets with
a panel, **Abrir** opens it directly and keeps any saved desktop destination
for the next ordinary tap.

The five Profile sizes use the selected body paint as the entire swatch. The
widget shows the trim, environment, day or night mode, colour name and hex
value. A tap opens Appearance. Each graph visualizer keeps its random effect
when another pane changes. The preview shares that choice until the track
changes or the user selects random again. In the media widget, surrounding
lyrics can wrap beyond the viewport while the active verse stays centred.

During a horizontal drag the rail follows progress in ten steps. Canceling
restores the popup, controls and page together. Reversing near the starting
point keeps the same target until the gesture crosses the reversal margin.
The popup closes when the page switch commits. A direct switch to a page
without the car waits for its 320 ms fade. On return the fade starts after
the model loads and two frames arrive. A cold wallpaper shows the default
background during decoding, including when selected through a thumbnail. The
`desktopswipe` instrumentation scenario also interrupts a drag with an
explicit desktop selection. A horizontal drag that exceeds the tap threshold
consumes the click even if the page snaps back. A short, fast release can
complete the switch. This applies to the width control and editor thumbnails
as well as the widgets. Consumption reserves the trip list, expanded map,
trip details, history data and settings for their own scrolling. The chart
and unused space in the popup still allow horizontal page changes.

Automatic widget contrast on wallpaper desktops uses the selected image's
brightness. Until that sample arrives, widgets and editor thumbnails use
the configured day or night background. Luminance below 0.45 selects light
widgets. Fixed themes keep their selection.

The wallpaper picker remembers the previous selection per source. Choosing today's
Bing image restores daily rotation. A dated selection stays pinned when switching
between the built-in collection, favorites, search results and a local file.
Wallpaper thumbnails use a 16:9 grid. The gallery scrolls independently of the
source tabs and remembers its offset when the user chooses an image or changes
a favorite. The widget catalog marks unavailable additions with **Sem espaço**.
Existing widgets remain editable on a full board.

The default app picker and the two side-by-side launchers use the same
installed-app grid. Each pane scrolls independently. Its column count
follows the available width, with 52 dp icons and up to two lines of text
within 76 dp. The Focus picker has eight columns at 1920 × 720 and 160 dpi.
Only the navigation picker pins CarPlay and Android Auto at the top.
Clearing the selected app changes only the current card.

The desktop switcher takes the shortest route around the list. Another
command during the slide leaves that transition intact. A canceled drag returns
to the original desktop. A card with a desktop destination opens that page directly.
The camera moves to the page's last angle in this session or its saved view.
The 850 ms flight finishes before a change in X-ray layers. Saving a camera
view remains an explicit action. Saving the displayed pose for the desktop
clears the active favorite without moving the camera or replacing the favorite.
The buttons below the rail follow the swipe, identify
each desktop by name for accessibility and open that desktop when tapped.

`NativeFocusPopup` uses the desktop grid without an extra inset. The 1920 × 720
Focus layout at 160 dpi starts at (128, 28) and spans 828 × 468 pixels.
Climate, Consumption and Range have a right-edge tab for expanding to 1664 × 468.
The control moves to the center of the bottom edge when expanded. Each panel
remembers its own width. The rest of the dashboard stays visible through a
transparent backdrop. On entry the panel moves up 18 dp and scales from 98.5%
to 100% over 240 ms, with a 200 ms fade. Dismissal reverses the motion.
Switching cards keeps the current scale, offset and opacity. A selection
during dismissal continues from the outgoing card's position.
The three body markers open smaller panels anchored near the car.

The Graphs editor moves within the workspace when dragged by its header.
Each pane remembers its Y1 measurement, optional Y2 measurement, rulers and
plot style. Selecting the same measurement for both axes clears Y2. On narrow
panes the axis controls stack vertically. Negative power appears in green.
The bars use translucent fills to keep overlapping series visible. Switching
to the audio visualizer updates the preview when a preset is selected.

The desktop owns the rounded background of each widget. A wallpaper worker
prepares a small blurred version alongside the decoded image, counting both
against the same memory limit. Widgets use their own section of that shared
image and the same sheen as a focused card. The car layer stays live. A press
scales the widget to 98.7% over 180 ms. Opening a focused panel dims just the
widgets behind it and closing the panel restores their opacity.

Drive places battery and fuel distances in two rows with capacities and
level bars. Lounge uses a compact Range summary, two columns of Consumption
figures above the graph, and a 2×2 Status diagram with tire readings and
three actions along the bottom.

On Climate widgets, a horizontal swipe starting on a temperature wheel or
the fan can switch desktops. A vertical temperature drag controls that zone
and a slow drag on the fan adjusts the level. Inside the open panel the
controls own the gesture from the initial touch. A widget control touch
suppresses automatic Climate opening for 2.5 seconds.

The 1×1 Consumption widget pairs instant fuel and electric use above the trip
distance and both trip averages. The five larger browser sizes add the
ten-minute graph. The 1×2, 3×1, 2×2 and 3×2 sizes also show tank and battery
levels. All three of the wider sizes with levels include trip fuel, electricity
used and recovered energy. The 3×1 layout puts the chart in the third column.
The 3×2 layout places the gauges side by side.
The Consumption workspace also offers a two-column view for wider layouts. The graph
editor saves its pane choices on the widget. A page being prepared for a swipe reads
its own widget even while the previous desktop is still active.
The live Consumption chart scales to the visible window and shows peaks, averages,
consumption and the electric share of the distance. The expanded trip map keeps its
camera and tiles when the user toggles stops. Charging and refueling markers stay visible.
Updates match the selected marker by time, type and location so repeated visits
to the same site keep their own details. A pinch that returns to the initial zoom
and stays within 12 pixels of the starting center keeps automatic following.
The trip list opens with the 30 most recent saved trips. Viagens anteriores reveals
the remaining trips available to the panel, up to the latest 80 in total.
DEMO uses synthetic trips and an offline route grid. Its simulated trip starts
at 12.4 km and 23 minutes, with an electric share of 64%. The history generates
400 calendar days on demand and omits days with no trips. The current route grows every
five seconds. The simulation never reads, finishes or exports recorded trips. For a
real trip the panel retries a newly finished trip ID briefly, then returns to the
list if the recorder discarded the trip. A delayed reply cannot replace a new
selection.

For touches on open space, `NativeSceneOrbit` projects the eight vehicle bounds corners
using the camera from the displayed frame. A drag inside the projected circle rotates
the car. A horizontal swipe on the background changes desktops. The circle follows the
camera offset, zoom and projection. Its radius stays between 140 and 420 screen pixels.

Tapping or rotating the car reveals the engine shortcut and three projected markers for
the roof, windows and tailgate. The engine toggles X-ray on the current desktop. It stays
available while the other three markers are hidden in X-ray. The 450 ms dissolve starts
once the surface displays the requested layers. Reversing direction cancels the previous
transition. Tapping a body marker opens the related controls. Each panel reuses the status widget's
telemetry and command checks. The roof and shade sliders snap near ventilation at 25%
and half shade at 50%. A slider drag updates the model as it moves. Changes settle
for 140 ms or commit on release, and an interrupted drag discards its pending change.
The model and controls wait up to 3.6 seconds for a window and 6.4 seconds for
the tailgate to confirm a command. Each window can confirm independently.
When the wait expires the model follows the last reported position. A second
tap on the shared roof and shade control can reverse an unfinished movement.

The markers follow the camera and fade after ten seconds of inactivity. Filament's
public projection matrix excludes the camera shift. The renderer adds that shift
before clipping the markers so they stay on the vehicle when widgets move it
away from the center. The mirror control stays in the virtual vehicle preview.

The wheel picker lists the active trim's rim once, under **Original**. Selecting
a factory rim starts at 19 inches and an aftermarket rim at 21 inches. Tapping
the selected rim again preserves its customized size.

**Modelo 3D** opens on **Câmera**. The tabs remain above the scrolling content.
Switching tabs preserves the scroll position of each section until the panel
closes. **Ajustes** includes model and plate selection. **Pintura** and **Rodas**
share the same rim finish controls. Back dismisses the panel in one step.

The camera menu renders the current view beside the save button and creates
the saved previews one at a time. The paint picker keeps the original swatch
and applies the browser's darkening function only to the model. **Redefinir cores**
restores the original body material, window tint and wheel finish.

Hold a fog button under **Iluminação simulada** to select a lens on the model.
The front selector stays open for additional changes. The rear selector uses
the connected triangles at the point selected. `h6_fog_v2` keeps the previous
viewer format. The selectable surfaces come from the two bundled body models.

`NativeHome` forwards the rail description to `MainActivity` as a local `JSONObject`. A card
or widget can jump to a saved desktop or open its focused panel.
See [Android runtime design](android-shell.md#runtime-design).

The dashboard uses separate clocks for independent actions.

- The range card can alternate vehicle and history estimates every five seconds,
  including when the bus is quiet. A single callback follows wall time while the
  active desktop shows the card. The expanded range panel includes the cycle graph.
  It reports electric distance per percentage point, the estimate at full
  charge against the trim's rated range, and average distance per charge with
  the start and end levels. The historical average excludes the open cycle and
  requires over 2 km and at least five percentage points consumed. On a plug-in,
  a traction charge marks the electric distance already covered on the graph.
- Tapping the media artwork uses the same launcher policy as the widget. An active
  player must be launchable. With no active player the launcher uses the saved
  default or opens the app picker. The transport buttons remain separate.
- The climate fan previews a drag and sends one value on release. Cancellation restores
  the confirmed level. A pending value pulses, changes its pulse after two seconds
  and expires after four. The second pulse sends no extra command. With SYNC on,
  both temperature controls preview each step of a driver-side drag. A canceled
  drag restores both values. Release commits one driver-side temperature.
  The drag can start on an arrow or fan button. Temperature settles over
  200 ms, fan segments change over 120 ms and seat color fades over 150 ms.
  Each wide-panel setting exposes a single accessible switch. Its 20 dp
  thumb travels 18 dp in 150 ms. With the HVAC off the indicator goes dark
  while the button still toggles the stored preference. A missing signal
  disables input. These transitions schedule no work after settling.
  A static green gradient behind the controls shows an active ionizer in
  both the popup and widgets. It disappears with a missing signal, an off
  temperature or when the climate system is off.
- The status panel animates the front glass and shade independently and pulses the
  unfastened belt at the corresponding seat. Driving shortcuts and the panel share
  mode selection and single-pedal recovery logic.
- The power diagram follows reported front and rear activity. Charging animations
  stop at 100% in the diagram. The X-ray and panel share the versioned packet parser
  and ignore optional trailing labels from older publishers.

The following sections record the original browser contracts and identifiers for comparison.
Use the Java classes above to change the APK.

## card — the bottom rail

A small native tile in the launcher rail. **It is not HTML.** It is built in
`makeQuickVisualCard()` and painted by `QuickCardGraphicView.onDraw()`, which
switches on the card id; anything with no `case` falls through to
`default: drawRing(...)` and silently renders a generic progress ring. Adding a
card id without adding its `case` is the standard way to ship a blank-looking
card — it is what happened to `driving` before review.

The web side never draws a card. It only supplies data:
`_syncDockIndicators()` builds a `bottomCards` array of
`{id, title, value, action, iconAction, primary, secondary, metricA, metricB,
progress, state}` and pushes it over the bridge. `MainActivity` re-parses it and
**re-validates every command against `BOTTOM_CARD_ACTIONS`** — an id the
allow-list does not know is dropped, not forwarded.

Which cards are offered is `H6_BOTTOM_CARD_CATALOG`; which are shown is per
desktop (`_desktopBottomCards`, normalised by `_normalizeBottomCards`).

**A card has two tap targets:**

- the **body** runs `action` — normally opening a popup;
- the **graphic** runs `iconAction` when set, a one-step quick change that saves
  opening the popup. The graphic is a child `View` inside the card, so giving it
  its own listener consumes the touch and the card's own click never fires.

Both go through the same native allow-list. `iconAction` is optional; without it
the whole card is one target.

The Wallpaper graphic cycles 3D → Wallpaper → Both in one state update. The
wallpaper picker opens with Wallpaper or Both and closes with 3D; the car is
visible in 3D and Both only. Tapping the card body opens the picker without
changing Wallpaper or Both. Opening it from 3D selects Wallpaper and opens the
picker in the same update, so delayed callbacks cannot reopen it after a quick
return to 3D. `test-wallpaper-mode.mjs` covers these transitions and rapid taps.

**A visual card already has a text column.** `makeQuickVisualCard` lays the
graphic out beside native TextViews that show `primary`, `secondary` and
`metricA · metricB`. The `QuickCardGraphicView` case should draw a *graphic* —
a ring, bars, a diagram — not the same numbers again. The first ENERGY painter
drew its figure and unit inside the graphic slot too; on the emulator both copies
truncated (`1…k…` beside `11.8`). ENERGY now draws seven-day bars and an EV-share
rule, and the text column carries every number.

### Editing the rail

Layout manager → **Cards** lists the cards *not* on the rail; tapping one
appends it (`_addBottomCardLast`) and the rail scrolls to it (`railFocus`).
The editing itself happens on the real rail: while the Cards tab is open
`_syncDockIndicators` sends `railEdit: true`, and native jiggles the rail
cards, draws × (remove) and ⋯ (options) badges on each one's view overlay, and
lets them be dragged. ⋯ opens a native menu built from the card's `editMenu`
rows (`_railEditMenuRows`): where the card opens, the clock face, and — on
Mídia and Navegação — **App padrão…**. That row opens the installed-app list
(`pickDefaultApp:media` / `pickDefaultApp:navigation`). The choice is one
launcher preference, `h6_default_apps`, shared by the rail card and the widget.
An idle tap launches it; with none saved, the same list opens and the pick is
kept. A live session still wins over the default. Navegação's list starts with
CarPlay and Android Auto, which the installed-app catalog leaves out because
they launch as projection. Native relays the row only
when `isDefaultAppCommand` matches, the same way `isCardActionCommand` checks
`cardAction:<card>:popup|new|desktop:<id>` before `_applyCardActionCommand`.
`railEdit` is applied after the card list in `applyDockIndicators`, or the
badges would be drawn before the menus arrive.

**The page owns the order; native never reorders locally.** A drop reports
`railMoveCard:<id>:<index>` and a badge tap `railRemoveCard:<id>` through
`dockCommand`; `_moveBottomCardTo` / `_removeBottomCard` re-check the id against
the desktop's cards, commit once, and the new `bottomCards` payload makes native
rebuild the row — which re-enters edit mode in `rebuildQuickCardsRow`. Leaving
edit mode rebuilds the row again, because entering it made every child view
non-clickable so a press lands on the drag handler instead of a card action.

## widget — the full-size board

An HTML card rendered by the WebView into a slot on the widget board. There is
**one** board: a fixed `H6_FULL_GRID` (6 x 2) spanning the panel, mirroring
native's left inset on the right (`_fullBoardBounds`). Offered types are
`_widgetCatalog()`, which also declares the sizes each type supports. Placement
lives in `_widgetLayout` — `{ version: 2, appCar: { left: { use, items } } }` —
and is persisted per desktop.

**The car takes the rightmost run of columns no widget touches**
(`_carGapColumns` / `_carGapRect`). A run reaching either grid edge extends to
that panel edge; with every column taken, the car frames on the whole panel.
`_shellCameraTarget` aims at that gap and backs the camera off in proportion
once it is narrower than ~45% of the panel.

Layouts saved before the single board had separate `triple` left/right boards
and an `appCar` left board. `_parseWidgetLayout(raw, fromMode)` folds them with
`_migrateLayoutToFull`: only the boards of the layout the desktop was last
showing survive (so no type is duplicated), right-board widgets keep their
right-hand placement, and `_fitFullGridItems` re-packs anything that no longer
fits from the left.

Adding a widget type touches, at minimum:

1. `_widgetCatalog()` — label, title, sizes
2. a `_<type>WidgetView(item)` builder
3. `isType` in `_widgetItemView`, the `isStub` exclusion chain, and the
   `Object.assign(view, this._<type>WidgetView(item))` line
4. the `<sc-if value="{{ wg.isType }}">` markup — once, on the one board
5. `preview<Type>` in `_widgetThumbItems` and the size-step reset block, plus a
   `.hv-wpick-<type>` thumbnail. **The thumbnail markup exists twice**: in the
   on-board picker and in Layout manager → Widgets. Both use `_widgetThumbItems`.

Retiring a type means removing all of the above **and** migrating saved layouts
(`_migrateRetiredWidgetTypes`, called from `_parseWidgetLayout`). Dropping an
unknown type instead would silently blank a slot the user placed deliberately.

Layout manager → Widgets picks the **type first**: `_startWidgetPlacement` puts
the board into slot-pick with `widgetPlaceType` already set, `_slotHasRoom` then
offers only slots that type fits, and `_pickWidgetSlot` finishes the add.

## popup — the focused workspace

One shared floating frame (`.hv-card-focus`) with a backdrop, opened by
`_openFocusedCard(type)` and keyed on `state.focusedCardType`. Its geometry
comes from the shared popup workspace variables so it cannot cover the launcher
or the dock on Android.

**Every popup is the size of a 3x2 widget, on the left edge nearest the
driver** — the card popup, the Layout manager, the wallpaper picker and the
vehicle-status popup all take `--hv-pop-left/top/width/height` from
`_popupFrameRect`. The vars are set on `<html>` too, because the roof popup lives
on `<body>`, outside `#hv-root`. Do not centre a new one with
`left: 50%; translateX(-50%)`.

The trick worth knowing: `_focusedCardRenderFields()` re-exports every key of
the widget view whose name starts with the card type, prefixed with `focused`.
So `_drivingWidgetView()` returning `drivingGroups` reaches the popup markup as
`{{ focusedDrivingGroups }}` with **no second builder to keep in sync**. Build
the popup's data in the widget view builder and let the prefixing carry it.

A popup needs: a `focusedCardIs<Type>` flag and a title in
`_focusedCardRenderFields`, its branch in the `view` selection, and one
`<sc-if value="{{ focusedCardIs<Type> }}">` block.

## How the three connect

```
bottom rail (native)          widget board (web)         popup (web)
  card body  ──action──────────────────────────────────►  _openFocusedCard
  card icon  ──iconAction──►  quick change (setCarData)
                              widget tap ────────────────►  _openFocusedCard
```

For one feature, prefer **one data builder** feeding all three. The DRIVING
work does this: `_drivingWidgetView()` produces the widget's fields, the popup's
groups (via the `focused` prefixing) and the three rail tiles' visuals, so a
mode cannot read one way on the rail and another in the popup.

## Where a card opens: `_cardAction`

`_cardAction(type)` stores, per desktop, where a card body goes:

- `{kind:'popup'}` — the floating workspace, the default;
- `{kind:'desktop', desktopId}` — switch to a desktop that hosts the card as a
  2x2 widget, with the car beside it. `_createFocusedCardDesktop` builds one on
  demand.

Editable from the ⋯ on a rail card while Layout manager → Cards is open. The destination is keyed on the
**workspace** the card opens, not the card id (`H6_CARD_POPUP_TYPES`), so the
three driving tiles share one setting instead of drifting apart.

**There were two hardcoded `['climate', 'consumption']` gates**, one in the
studio row and one inside `_setCardAction`. Removing only the first makes the
chooser appear and then silently discard every write — it looks like a
persistence bug and is not one. `H6_CARD_FOCUS_TYPES` is now derived from
`H6_CARD_POPUP_TYPES` so the two cannot disagree again.

## Layouts: full size and Side by Side

There is one car layout, **full size** (still stored and sent as `appCar`, because
native persists that key). The old *car in the middle* (`triple`) is gone;
both sides coerce it on read. **Side by Side** (`appsOnly`, two freeform apps)
is not a desktop setting: it is entered from the **Side by Side** launcher tile
(`bindSideBySideItem`) and left from its floating menu (*Exit Side by Side*).
A desktop's snapshot always records `appCar`.

## The template engine wraps every `{{ value }}` in a span

`{{ wg.drivingMode }}` compiles to `<span class="sc-interp">Normal</span>`, so a
descendant rule like `.hv-driving-name span { font: 7px … }` also matches the
interpolated text inside a sibling `<strong>` and silently shrinks it. Use a
child combinator (`> span`); `small`, `em` and `i` are safe. See
`docs/features/driving-card.md` for the full write-up, the way to diagnose it in one
call, and the three shared card rules that still have it.

## The template engine splits an interpolated `style` on `;`

`style="{{ x }}"` is parsed declaration by declaration, so a `;` inside a value
ends it. A data URL always has one (`data:image/jpeg;base64,...`): the Desktops
strip's thumbnails rendered as `background-image: url("data:image/jpeg")` --
black boxes -- while the view builder held the full 25 KB string. Plain `https`
wallpaper URLs never hit it, which is why the same pattern looked safe. Put a
data URL in an attribute instead (`<img src="{{ url }}">`, as the media art and
the thumbnails do). The tell is `getAttribute('style')` being far shorter than
the value the builder returned.

In the light theme, widgets use a 92%-opaque background and darker secondary
text to stay legible over bright wallpapers. Window, roof and tailgate controls
have stronger borders and fills; pending commands retain readable text and a
dashed border in addition to their disabled state.
