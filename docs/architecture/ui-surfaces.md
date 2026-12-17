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

Native text uses DM Sans, the page's font, in the same weights (300, 400, 600, 700). The
theme sets it on every view, and code that picks a face asks `NativeFonts` (`of`, `semibold`,
`bold`, `paint` for canvas text) rather than `Typeface.create`. A system family name maps to the
DM Sans weight that stands for it: medium is 600. The A/C overlay keeps its thin Roboto. DM Sans'
lines are about 11% taller than Roboto's, so a fixed-height block needs room for that.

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

Autonomia's widget and focused panel share one set of views in `NativePanelRangeWidget`: the
total beside the 12 V battery, the split bar, and an electric and a fuel block. The battery has its
voltage written on it and its level beside it, both always shown. Each block holds its range, its
average and a thick level bar with the percentage inside, white over the fill and in the energy's
colour over the track. The layout is the 1.0.3 card's; the thick bar and the battery replace
1.0.3's thin bar and alternating pill as the 1.0.4 design. The panel adds the energy left to each
block and keeps the old bands' height, so Ajustes fits without scrolling.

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
distance and both trip averages. The five larger sizes add the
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
and applies darkening only to the model. **Redefinir cores**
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
