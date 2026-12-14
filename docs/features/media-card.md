# MEDIA card — now playing, transport, and the app behind it

## Native Android

The rail body sends its configured action to `NativeHome`. The media action
and the widget share `NativeControls.launchCard`. A player can be active
before title and artist arrive or when only the album is known. That blocks
the idle picker while transport still requires a track. Opening a player
requires a package and an affirmative `canLaunch` from the publisher.
The [Android media rail test](../architecture/android-shell.md#desktop-and-card-smoke-test)
exercises these states with synthetic metadata in the preview.

Navigation and Media share the application grid used in split-screen mode.
The picker follows the installed catalog order. Navigation also pins CarPlay
and Android Auto at the front with their projection icons. The current default
has an accent outline. **Limpar** appears only when that card has a saved
choice. Changing one card leaves the other untouched. Choosing an app from the
layout editor keeps the launcher in front. Choosing from an idle card saves
the app and opens it.

The notification listener selects the Android session. `MediaNowPlaying`
observes the selected token and ignores events from the previous player.
An external seek can update the position while paused. During playback the
visible dashboard advances the clock four times a second from the latest
sample and speed. A clock tick leaves the artwork, title and parked scene
alone. Losing visibility stops the clock.

Cover changes fade over 180 ms. Synced lyrics follow the playhead, with the
active line centered when there is enough space to scroll. The visualizer
releases its capture when the dashboard is hidden or detached. A floating
window may take focus while the visible dashboard keeps the capture.
A failed activation releases its handle and waits five seconds before retrying.

## Transport and permissions

The dashboard supports previous, play/pause and next. The progress bar displays
the position. Android notification access is required to receive playback state.
The [notification listener guide](../architecture/android-shell.md#now-playing-notification-listener)
covers activation, session selection and troubleshooting.

`scripts/test-media-card-contract.mjs` checks the published fields, player launching,
button bindings, listener access and session lifecycle. `NativePanelMediaViewLayoutTest`
covers the layouts. On the head unit, check the icon and launchability of each OEM
source including phone projection, and test long titles on narrow widgets.
