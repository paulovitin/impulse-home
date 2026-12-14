#!/usr/bin/env node
/*
 * Source-level contract for the MEDIA card (rail tile + widget). There is no popup.
 *
 * Reads the WebView reference and the native Android implementation. Checks
 * that both media surfaces use published Android playback state, offer only
 * supported commands, and preserve the distinction between an active player,
 * an idle session, and missing media access.
 *
 * Run: node scripts/test-media-card-contract.mjs
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
// Normalise line endings so source assertions hold in Unix and Windows checkouts.
function read(name) {
  return readFileSync(resolve(root, name), 'utf8').replace(/\r\n/g, '\n');
}
const java = (name) => read('app/src/main/java/com/havalh6/viewer/' + name + '.java');
const html = read('index.html');
const native = java('MainActivity');
const nowPlaying = java('MediaNowPlaying');

function blockFrom(source, token, label = token) {
  const start = source.indexOf(token);
  assert.ok(start >= 0, `missing ${label}`);
  const brace = source.indexOf('{', start);
  assert.ok(brace >= 0, `missing body for ${label}`);
  let depth = 0;
  for (let i = brace; i < source.length; i++) {
    if (source[i] === '{') depth++;
    if (source[i] === '}' && --depth === 0) return source.slice(start, i + 1);
  }
  throw new Error(`unterminated ${label}`);
}

function includesAll(source, values, label) {
  for (const value of values) {
    assert.ok(source.includes(value), `${label}: expected ${value}`);
  }
}

const mediaView = blockFrom(html, '  _mediaWidgetView(item) {', 'media view builder');

// ---------------------------------------------------------------------------
// 1. The rail tile's gestures.
//
//    Body opens the PLAYER — the app that published the track, projection
//    sources included. There is no popup and no hold action. It used to be
//    `action: 'addWidget'`, which opened the widget PICKER: the one rail card
//    whose body did something unrelated to its own subject.
// ---------------------------------------------------------------------------
const catalogStart = html.indexOf('const H6_BOTTOM_CARD_CATALOG');
assert.ok(catalogStart >= 0, 'missing bottom-card catalog');
const catalog = html.slice(catalogStart, html.indexOf('];', catalogStart) + 2);
assert.match(catalog,
  /id:\s*'media'\s*,\s*title:\s*'Mídia'\s*,\s*action:\s*'openMediaApp'\s*\}/,
  "the media rail card's body opens the player and nothing else");
assert.doesNotMatch(catalog, /id:\s*'media'[^}]*longAction/,
  'the media rail card has no hold action: there is no popup to open');
assert.doesNotMatch(catalog, /id:\s*'media'[^}]*action:\s*'addWidget'/,
  'the media card must not open the widget picker');

// It must reach a real handler on both sides of the bridge.
const dockCommandToken = html.includes('  _onDockCommand(') ? '  _onDockCommand(' : '  dockCommand(';
const dockCommand = blockFrom(html, dockCommandToken, 'dock command handler');
assert.doesNotMatch(dockCommand, /case\s+['"]openMedia['"]/,
  'there is no MEDIA popup, so no openMedia command');
assert.match(dockCommand,
  /case 'openMediaApp':\s*this\._openMediaApp\(null\);/,
  'openMediaApp must launch through the media opener');
assert.match(dockCommand,
  /case 'pickDefaultApp:media':\s*this\._openDefaultAppPicker\('media', false\);/,
  'the media ⋯ row must open the default-app list without launching');

const nativeActions = native.slice(
  native.indexOf('BOTTOM_CARD_ACTIONS'),
  native.indexOf('));', native.indexOf('BOTTOM_CARD_ACTIONS')) + 3);
for (const command of ['openMediaApp']) {
  assert.ok(new RegExp('"' + command + '"').test(nativeActions),
    `native action allow-list must include ${command}, or the command is dropped in transit`);
}

// The studio's destination chooser is keyed on the workspace a card opens.
// Media opens its app, so it must stay out of that map: a popup/desktop
// destination row for it would point at nothing.
const popupTypes = html.slice(html.indexOf('const H6_CARD_POPUP_TYPES'),
  html.indexOf('};', html.indexOf('const H6_CARD_POPUP_TYPES')) + 2);
assert.doesNotMatch(popupTypes, /\bmedia:/,
  'media has no focused workspace, so it is not in H6_CARD_POPUP_TYPES');
assert.doesNotMatch(popupTypes, /\bnavigation:/,
  'navigation opens its app, so it is not in H6_CARD_POPUP_TYPES');

// ---------------------------------------------------------------------------
// 2. One WebView builder feeds the widget and rail.
// ---------------------------------------------------------------------------
const itemView = blockFrom(html, '  _widgetItemView(item, side) {', 'widget item view');
assert.match(itemView, /if \(item\.type === 'media'\) Object\.assign\(view, this\._mediaWidgetView\(item\)\);/,
  'the media widget must be built by _mediaWidgetView');

const focusFields = blockFrom(html, '  _focusedCardRenderFields(s) {', 'focused card fields');
for (const gone of ["focusedCardIsMedia", "this._mediaWidgetView(entry.item)", 'view.mediaSource']) {
  assert.ok(!focusFields.includes(gone), `the focused-card popup must not carry media: ${gone}`);
}

const scheduleDock = blockFrom(html, '  _syncDockIndicators() {', 'dock indicator scheduling');
assert.match(scheduleDock, /this\._flushDockIndicators\(\);/, 'scheduled dock updates must publish their payload');
const dockIndicators = blockFrom(html, '  _flushDockIndicators() {', 'dock indicator payload');
assert.match(dockIndicators, /const media = this\._mediaWidgetView\(\{ type: 'media', w: 2, h: 1 \}\);/,
  'the rail payload must read the same media builder the widget uses');
assert.doesNotMatch(dockIndicators, /media:\s*s\.mediaTitle/,
  'the rail must not compose its own media string beside the builder');

// The old page-wide media render fields are gone; a stray one would render in
// the widget markup and quietly bypass the builder.
assert.ok(!html.includes('mediaSourceLabel'), 'the retired global mediaSourceLabel must not come back');
assert.ok(!html.includes('mediaRailDisplay'), 'the dead mediaRailDisplay field must not come back');

// ---------------------------------------------------------------------------
// 3. Truthfulness: no command leaves without a track AND a bridge.
// ---------------------------------------------------------------------------
assert.match(mediaView, /const controlsDisabled = !\(hasTrack && bridge\);/,
  'controls are disabled unless there is both an active track and a MediaBridge');
assert.match(mediaView, /mediaControlsDisabled: controlsDisabled,/,
  'the disabled flag must reach the markup');

function verifyWebTransport(source) {
  const view = blockFrom(source, '  _mediaWidgetView(item) {', 'media view builder');
  const transport = blockFrom(source, '  _mediaTransport(cmd, ev) {', 'media transport');
  assert.match(transport, /if \(!this\.state\.mediaHasTrack \|\| !window\.MediaBridge\) \{[\s\S]*?return;/,
    '_mediaTransport must re-check before touching the bridge, not trust the disabled attribute');

  // Every transport command offered must be one MediaBridge actually exposes.
  const bridgeClass = blockFrom(native, '    public class MediaBridge {', 'native MediaBridge');
  for (const method of ['prev', 'playPause', 'next']) {
    assert.ok(bridgeClass.includes(`public void ${method}()`),
      `MediaBridge must expose ${method}()`);
    assert.ok(transport.includes(`window.MediaBridge.${method}()`),
      `_mediaTransport must call MediaBridge.${method}()`);
  }
  // ...and nothing the bridge does not have. A seek bar, shuffle or repeat would
  // be a control that cannot reach the player.
  for (const invented of ['seek', 'shuffle', 'repeat', 'setPosition', 'queue']) {
    assert.ok(!transport.includes(invented),
      `_mediaTransport must not offer ${invented}: MediaBridge has no such command`);
    assert.ok(!view.includes(`media${invented.charAt(0).toUpperCase()}${invented.slice(1)}`),
      `the media view must not expose a ${invented} control`);
  }
  // The progress bar is a readout, so it must not be a control in either surface.
  for (const [label, markup] of [['widget', source]]) {
    assert.ok(!/class="hv-media-progress"[^>]*onClick/.test(markup),
      `${label}: the progress bar must stay a readout — there is no seek on the bridge`);
  }
}
verifyWebTransport(html);

// ---------------------------------------------------------------------------
// 4. No invented metadata. Every field traces to a published payload key.
// ---------------------------------------------------------------------------
const payloadKeys = ['title', 'artist', 'album', 'durationMs', 'positionMs',
  'playing', 'appLabel', 'packageName', 'hasTrack', 'artDataUrl', 'needsListener'];
for (const key of payloadKeys) {
  assert.ok(nowPlaying.includes(`o.put("${key}"`),
    `MediaNowPlaying must publish ${key} — the card reads it`);
}
const applyNow = blockFrom(html, '  _applyMediaNowPlayingNow(payload) {', 'now-playing apply');
for (const key of payloadKeys) {
  assert.ok(applyNow.includes(`p.${key}`), `the viewer must read ${key} from the payload`);
}

// ---------------------------------------------------------------------------
// 4b. The playing app names itself, and the card opens it.
//
//     The icon and the label are published by MediaNowPlaying from the real
//     package, never inferred from the package name — and `canLaunch` is what
//     keeps the tap honest: a projection track can name a package with no
//     launcher entry, where launchAppFullscreen is a silent no-op.
// ---------------------------------------------------------------------------
for (const key of ['appIcon', 'canLaunch']) {
  assert.ok(nowPlaying.includes(`o.put("${key}"`),
    `MediaNowPlaying must publish ${key}`);
  assert.ok(applyNow.includes(`p.${key}`), `the viewer must read ${key} from the payload`);
}
assert.match(nowPlaying, /getLaunchIntentForPackage\(pkg\) != null/,
  'canLaunch must be answered by PackageManager, not assumed from a package name');
assert.match(nowPlaying, /ProjectionPresence\.isProjectionPackage\(pkg\)\) return true/,
  'Android Auto has no launcher entry but the live projection task is still raisable');
assert.match(nowPlaying, /private final java\.util\.Map<String, String> appIconCache/,
  'the app icon must be cached per package: a cover changes per track, an icon does not');

assert.match(mediaView, /const canLaunch = !!\(hasTrack && s\.mediaPackageName && s\.mediaCanLaunch\);/,
  'the card must only offer to open a package the native side says is launchable');
assert.match(mediaView, /this\._openMediaApp\(ev\);/,
  'the widget body must open the playing app');
const openMediaApp = blockFrom(html, '  _openMediaApp(ev) {', 'media opener');
assert.match(openMediaApp, /s\.mediaCanLaunch && s\.mediaPackageName/,
  'a launchable session must still open the playing app');
assert.doesNotMatch(openMediaApp, /_openFocusedCard/,
  'a track that cannot be launched opens nothing: there is no MEDIA popup');
assert.match(openMediaApp, /this\._launchDefaultOrPick\('media'\)/,
  'an idle media card must launch the saved default, or ask for one');

// ---------------------------------------------------------------------------
// 5. Source vocabulary.
//
//    Media is never simulated, so it has no DEMO form at all — and the two idle
//    strings are the ones docs/vehicle-data/signals-and-limits.md fixes for this card.
// ---------------------------------------------------------------------------
includesAll(mediaView, [
  "'MÍDIA · SEM FAIXA'",
  "'ACESSO À MÍDIA NECESSÁRIO'",
], 'idle vocabulary from the widget data audit');
assert.match(mediaView, /source = 'MEDIA UNAVAILABLE · NO MEDIA BRIDGE';/,
  'a shell with no MediaBridge must say so rather than claim there is no track');
assert.match(mediaView, /' · NOW PLAYING' : ' · PAUSED'/,
  'a paused session must not be labelled NOW PLAYING');

assert.ok(!/\bDEMO\b/.test(mediaView),
  'media is never simulated: the builder must have no DEMO state to abbreviate');
assert.ok(!mediaView.includes('_demoPreview'),
  'media must not consult the demo preview flag');
const demoSources = html.slice(html.indexOf('const bottomCardDemoSources'),
  html.indexOf('};', html.indexOf('const bottomCardDemoSources')) + 2);
assert.ok(!/\bmedia:/.test(demoSources),
  'media must not appear in the rail demo-source map');
// If a DEMO badge ever is introduced here it must be the full sentence.
const shortDemo = /DEMO · (?!SIMULATED · NOT VEHICLE)/;
assert.ok(!shortDemo.test(mediaView), 'a DEMO badge must carry the full DEMO · SIMULATED · NOT VEHICLE');

// ---------------------------------------------------------------------------
// 6. Theme, accent and the layout classes.
// ---------------------------------------------------------------------------
const cssStart = html.indexOf('    .hv-media {');
assert.ok(cssStart >= 0, 'missing media CSS block');
const css = html.slice(cssStart, html.indexOf('    .hv-chrome {', cssStart));

assert.ok(css.includes('var(--hv-accent'), 'the media card must follow the configured accent');
assert.ok(css.includes('var(--hv-widget-fg'), 'the media card must follow the widget foreground');
// The retired .hv-modes-chip rules hard-code white and are unreadable on the
// light board. That pattern must not be copied here.
const hardWhite = /(?:color|border(?:-color)?|background)\s*:\s*rgba\(255,\s*255,\s*255/;
for (const rule of css.split('}')) {
  const selector = rule.slice(0, rule.indexOf('{'));
  if (!/\.hv-media/.test(selector)) continue;
  const decls = rule.slice(rule.indexOf('{') + 1);
  if (!hardWhite.test(decls) || decls.includes('var(--hv-')) continue;
  // The one licensed exception: anything sitting ON an album cover. There the
  // ground is the artwork, not the board, so the board theme is not the thing
  // that decides whether white reads.
  assert.match(selector, /\.cover\.has-art/,
    `hard-coded white in a media rule is unreadable on the light board: ${selector.trim().slice(0, 90)}`);
}
// The scrim is the one deliberate exception, and it is keyed on there being
// artwork underneath rather than on the theme.
assert.match(css, /\.hv-media\.cover\.has-art > \.hv-media-body \{[\s\S]*?linear-gradient/,
  'white copy over an album cover needs a scrim, and only when there is art');

// Every size the catalog offers needs its own rule. This is the .cols-N trap:
// the class is emitted either way and a missing rule fails silently.
const catalogEntry = html.match(/media: \{ label: 'MEDIA'[^}]*sizes: (\[.*?\]\])/);
assert.ok(catalogEntry, 'missing media catalog sizes');
const sizes = JSON.parse(catalogEntry[1].replace(/\s+/g, ''));
for (const [w, h] of sizes) {
  assert.ok(css.includes(`.hv-media-${w}x${h}`),
    `.hv-media-${w}x${h} is offered by the catalog but has no CSS rule`);
}
assert.ok(sizes.some(([w, h]) => w === 1 && h === 1), 'media must offer a 1x1 slot');

// The artwork is the card. In `split` it is bled to the tile's own edges, so
// neither layout spends margin on the cover.
assert.match(css, /\.hv-media\.split > \.hv-media-art \{[^}]*aspect-ratio: 1 \/ 1;[^}]*height: 100%;/,
  'the split layout must give the artwork the full card height');
assert.ok(!/\.hv-media\.split \{[^}]*padding:/.test(css),
  'the split card must not pad its own edge, or the artwork stops short of them');

// The app pill needs a ground of its own over an arbitrary album cover.
assert.match(css, /\.hv-media\.cover\.has-art > \.hv-media-app \{[^}]*background:/,
  'the app pill must carry its own fill where it sits over artwork');

// The template engine wraps every {{ value }} in <span class="sc-interp">, so a
// DESCENDANT span rule also restyles interpolated text in a sibling element.
for (const rule of css.split('}')) {
  const selector = rule.slice(rule.lastIndexOf('{') === -1 ? 0 : 0, rule.indexOf('{'));
  if (!/\.hv-media/.test(selector)) continue;
  assert.ok(!/\.hv-media[\w-]*\s+span/.test(selector),
    `descendant span rule restyles interpolated text — use > span: ${selector.trim()}`);
}

// A card full of buttons must opt out of the card-wide :active treatment, or a
// press on the transport lights and scales the whole widget.
assert.match(itemView, /item\.type === 'media' \? ' has-controls' : ''/,
  'the media widget must mark itself has-controls');

// ---------------------------------------------------------------------------
// 7. One widget board carries the media block, and no popup does.
// ---------------------------------------------------------------------------
const widgetBlocks = html.match(/<sc-if value="\{\{ wg\.isMedia \}\}"/g) || [];
assert.equal(widgetBlocks.length, 1,
  'the full-size widget board needs exactly one media block');
const popupBlocks = html.match(/<sc-if value="\{\{ focusedCardIsMedia \}\}"/g) || [];
assert.equal(popupBlocks.length, 0, 'the shared popup frame carries no media block');
assert.ok(!html.includes('hv-media-focus'), 'the MEDIA popup markup and styles are gone');

// Lyrics live on the widget: a toggle in the transport row and the panel in
// the chrome column, both inside the single widget block.
const lyricsBtn = html.match(/class="hv-media-lyrics-btn"/g) || [];
assert.equal(lyricsBtn.length, 1, 'exactly one lyrics toggle, and it is on the widget');
assert.match(mediaView, /mediaShowLyricsBtn: !compact,/, 'no lyrics toggle at 1x1');
assert.match(html, /<div class="hv-lyrics"[^>]*onClick="\{\{ wg\.mediaLyricsRetry \}\}"/,
  'the widget carries the lyrics panel');

// The board's copy of the card, sliced out for the control checks below.
const boardCopies = html.split('<sc-if value="{{ wg.isMedia }}"').slice(1)
  // The delimiter must not care about line endings: this file is checked out
  // with LF on some machines and CRLF on others, and a hardcoded \r\n sliced
  // every board copy down to nothing -- which still passed the equality check
  // below (both were empty) and then failed every disabled-flag assertion.
  .map((chunk) => {
    // Ten spaces exactly: the card nests its own sc-ifs at deeper indentation,
    // so any looser indent match lands on an inner one and cuts the card short.
    const end = chunk.search(/<\/sc-if>\r?\n {10}<sc-if/);
    return chunk.slice(0, end < 0 ? chunk.length : end + '</sc-if>'.length)
      .replace(/\s+/g, ' ').trim();
  });
assert.ok(boardCopies.length === 1 && boardCopies[0].length > 400,
  'the board copy of the media widget must be found, not sliced to nothing');

// Every control the widget offers must carry the disabled flag.
for (const field of ['wg.mediaPrev', 'wg.mediaNext', 'wg.mediaPlayPause']) {
  const button = boardCopies[0].slice(boardCopies[0].indexOf(field));
  assert.ok(button.slice(0, 260).includes('disabled="{{ wg.mediaControlsDisabled }}'),
    `${field} must be disabled when the transport is unavailable`);
}

// ---------------------------------------------------------------------------
// 8. The position tick must never reach setState.
//
//    componentDidUpdate asks for a 3D frame after every setState, and the
//    player publishes a position roughly every second.
// ---------------------------------------------------------------------------
const positionDom = blockFrom(html, '  _syncMediaPositionDom(pos, dur) {', 'position DOM sync');
includesAll(positionDom, [
  "this._widgetNodes('.hv-media-progress > span')",
  "this._widgetNodes('.hv-media-time-cur')",
], 'the tick pokes the painted nodes');
assert.ok(!positionDom.includes('setState'), 'the position tick must not call setState');

// This used to pin the exact `>= 400` drift threshold. The threshold was the
// BUG, not the fix -- it only ever protects a PAUSED player, and a playing one
// crosses it on every tick (measured on the car: 23 commits in 15 s, React back
// to 65.9% of wall). It was removed, and this assertion then failed on a
// deliberate, documented change -- exactly the "pins literals, so it lies twice"
// failure docs/engineering warns about. Assert the SHAPE: the position path writes the
// live mirror and paints the DOM, and never reaches setState.
const applyPosition = blockFrom(html, '  applyMediaPosition(ms) {', 'position apply');
// Strip line comments before looking for the call. The block EXPLAINS at length
// why it does not call setState, so a bare includes('setState') matches the
// prose and fails on correct code -- the mirror image of the vacuous match
// docs/engineering warns about. Negative-controlled against a reintroduced call.
const applyPositionCode = applyPosition.replace(/^\s*\/\/.*$/gm, '');
assert.ok(!/this\.setState\(/.test(applyPositionCode),
  'applyMediaPosition must not call setState -- a playing player crosses any threshold every tick');
assert.match(applyPosition, /this\._mediaPositionMs\s*=/,
  'applyMediaPosition must write the live mirror renderVals reads');
assert.match(applyPosition, /this\._syncMediaPositionDom\(/,
  'applyMediaPosition must paint the bar straight into the DOM');

// ---------------------------------------------------------------------------
// 9. Native rail and widget, from playback publication to the actual action.
// ---------------------------------------------------------------------------
const android = {
  activity: native,
  listener: java('MediaNotificationListener'),
  offer: java('NativePermissionOffer'),
  backend: nowPlaying,
  home: java('NativeHome'),
  controls: java('NativeControls'),
  desktop: java('NativeDesktopStore'),
  models: java('NativePanelGlance'),
  art: java('NativePanelArt'),
  rail: java('NativePanelRail'),
  panels: java('NativePanels'),
  playback: java('NativePanelPlayback'),
  widget: java('NativePanelMediaView'),
  widgetLayout: java('NativePanelMediaViewLayout'),
  lyrics: java('NativePanelLyrics'),
};
function withoutComments(source) {
  return source.replace(/("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')|\/\*[\s\S]*?\*\/|\/\/[^\n]*/g,
    (_, literal) => literal || '');
}

function verifyNative(s) {
  includesAll(s.offer, ['context.getApplicationInfo().loadLabel(context.getPackageManager())',
    '"Ative o " + label', '+ notificationHint(getContext())'], 'show this installation in Android settings');
  assert.match(blockFrom(s.activity, 'private void openNotificationListenerSettings()'),
    /NativePermissionOffer\.notificationHint\(this\)/, 'settings fallback uses the same installation');
  assert.match(blockFrom(s.backend, 'boolean hasListenerAccess()'),
    /if \(MediaNotificationListener\.sessionAccessDenied\(\)\) return false;\s*if \(MediaNotificationListener\.isConnected\(\)\) return true;/,
    'a bound listener cannot override denied session access');
  const watch = blockFrom(s.listener, 'private void startSessionWatch(boolean retry)');
  assert.match(watch, /manager\.addOnActiveSessionsChangedListener\(sessionsListener, selfComponent\);\s*registered = true;\s*refreshController\(\);/,
    'register before taking the initial snapshot');
  assert.match(withoutComments(watch), /catch \(SecurityException e\) \{\s*denySessionAccess\(e\);\s*\} catch \(Throwable t\) \{\s*if \(!registered\) stopSessionWatch\(\);/,
    'a failed snapshot must preserve a registered observer');
  includesAll(watch, ['if (!retry) return;', 'instance != this || sessionsListener != watch || controller != null || sessionAccessDenied',
    'if (watch == null) startSessionWatch(false);', 'else requestPush();'],
    'retry once and never replace a recovered or disconnected listener');
  assert.match(blockFrom(s.listener, 'void requestPush()'),
    /refreshController\(\);\s*return;\s*\} catch \(SecurityException e\) \{\s*denySessionAccess\(e\);\s*return;/,
    'denial on resume must not replay the previous player');
  assert.match(blockFrom(s.listener, 'private void denySessionAccess('),
    /sessionAccessDenied = true;\s*stopSessionWatch\(\);[\s\S]*MediaNowPlaying\.emitNeedsListener\(\);/,
    'discard the stale controller and publish the missing access state');
  assert.match(blockFrom(s.listener, 'private void refreshController()'),
    /manager\.getActiveSessions\(selfComponent\);\s*sessionAccessDenied = false;\s*pickController\(active, true\);/,
    'only a successful refresh restores media access');
  const bridgeClass = blockFrom(s.activity, '    public class MediaBridge {', 'native media bridge');
  const mediaCard = blockFrom(s.activity, '    private View makeQuickMediaCard(', 'native media rail card');
  assert.match(mediaCard, /card\.setClickable\(true\);\s*card\.setFocusable\(true\);/,
    'the media rail consumes touch even when the player cannot open');
  assert.match(mediaCard,
    /String (\w+) = descriptor != null && !descriptor\.action\.isEmpty\(\)\s*\? descriptor\.action : "openMediaApp";\s*card\.setOnClickListener\(v -> callViewerDock\(\1\)\);/,
    'the rail gives the configured action priority and delegates the default player action');
  assert.match(mediaCard, /quickMediaAppRow = makeQuickMediaAppChip\(density\);/,
    'the rail carries the source-app chip');
  assert.match(mediaCard, /quickMediaArt\.setScaleType\([^;]*CENTER_CROP\);/,
    'the rail crops the artwork without stretching it');
  assert.match(mediaCard, /new android\.widget\.LinearLayout\.LayoutParams\(\s*artSide, android\.widget\.LinearLayout\.LayoutParams\.MATCH_PARENT\)/,
    'the rail artwork occupies the full height of the card');
  const dock = blockFrom(s.activity, '    private void callViewerDock(', 'Android commands to dashboard');
  assert.match(dock, /home\.onAction\(/, 'rail commands must reach the native dashboard');

  const populate = blockFrom(s.activity, '    private void populateQuickCardsRow(', 'rail row builder');
  assert.match(populate, /if \("media"\.equals\(descriptor\.id\)\) \{[^}]*makeQuickMediaCard\(density, descriptor\)[^}]*continue;/,
    'configured media keeps its own transport view and listener');
  assert.match(populate, /row\.addView\(makeQuickMediaCard\(density, null\)\);/,
    'the default rail also uses the media builder');
  assert.equal((populate.match(/replayMediaPayload\(\);/g) || []).length, 2,
    'both branches of the rail builder replay remembered media');
  const reconcile = blockFrom(s.activity, '    private boolean reconcileQuickCardsRow(', 'rail reconciliation');
  assert.match(reconcile, /!previous\.action\.equals\(card\.action\)/,
    'the rail rebuilds listeners when a configured destination changes');
  assert.match(reconcile, /"media"\.equals\(descriptor\.id\)\) card = makeQuickMediaCard\(density, descriptor\);/,
    'the incremental rail builder uses the same media card');
  assert.match(s.activity, /private JSONObject lastMediaPayload;/,
    'remember the last media payload across a rail rebuild');
  assert.match(blockFrom(s.activity, '    private void replayMediaPayload()', 'replay media metadata'),
    /updateQuickMediaCard\(lastMediaPayload\);/, 'replay applies the last payload to freshly built views');
  assert.match(s.activity, /if \(lastMediaPayload!=null\) home\.setMedia\(lastMediaPayload\);/,
    'an already-published track must reach the dashboard created later');

  const update = blockFrom(s.activity, '    private void updateQuickMediaCard(JSONObject payload)', 'media card update');
  assert.match(update, /lastMediaPayload = payload;/, 'every media payload is remembered as it arrives');
  assert.ok(update.includes('boolean hasTrack = NativePanelPlayback.hasTrack(payload, "", "");'),
    'the rail and widget must share the same transport availability rule');
  assert.match(update, /quickMediaAvailable = hasTrack && mediaNowPlaying != null;/,
    'the native rail transport requires a track and the playback backend');
  assert.match(update, /for \([^)]*quickMediaButtons\) \{\s*button\.setEnabled\(quickMediaAvailable\);/,
    'all rail controls update their disabled state when the session changes');
  assert.match(update, /!data\.equals\(lastMediaPayload\.optString\("artDataUrl", ""\)\)/,
    'the rail only decodes artwork when the actual payload artwork changes');
  includesAll(update, ['quickMediaArt.setImageBitmap(art)', 'quickMediaArt.setImageDrawable(mediaArtPlaceholder(d))',
    'applyQuickMediaAppChip(payload.optString("appIcon", ""), app)', '(hasTrack ? album : "")'],
  'the rail keeps published artwork and a neutral disc or album fallback');
  const railButton = blockFrom(s.activity, '    private android.widget.ImageView makeQuickMediaButton(', 'native rail transport button');
  assert.match(railButton, /button\.setEnabled\(quickMediaAvailable\);/,
    'rebuilt rail buttons respect current transport availability');

  const mediaChipApply = blockFrom(s.activity, '    private void applyQuickMediaAppChip(', 'media chip applier');
  const chipApply = blockFrom(s.activity, '    private void applySourceChip(', 'shared source chip applier');
  assert.match(chipApply, /boolean show = customIcon != null \|\| decoded != null;\s*chip\.row\.setVisibility\(show \? View\.VISIBLE : View\.GONE\);/,
    'an empty rail app chip must be hidden');
  const chipResolverName = (mediaChipApply.match(/Drawable \w+ = (resolve\w+)\(/) || [])[1];
  assert.ok(chipResolverName, 'the rail media chip uses the shared icon resolver');
  assert.match(mediaChipApply, /customIcon == null \? decodeDataUrlBitmap\(iconDataUrl\) : null/,
    'a dock or branded override takes precedence over the published icon');
  assert.match(mediaChipApply,
    /if \(customIcon == null && iconDataUrl\.equals\(quickMediaChip\.boundIconData\)\) return;/,
    'reuse the displayed icon only after checking for custom branding');
  assert.match(mediaChipApply, /quickMediaChip\.boundIconData = decoded != null \? iconDataUrl : null;/,
    'empty, failed and overridden icons must clear the reuse key');
  const resolver = blockFrom(s.activity, `    private Drawable ${chipResolverName}(`, 'chip icon resolver');
  includesAll(resolver, ['dockAppOverrides', 'isAndroidAutoMediaSource(', 'isCarPlayMediaSource('],
    'both Android projection sources retain their published or branded icons');

  const launch = blockFrom(s.controls, '    private void launchCard(String kind)', 'native player opener');
  assert.match(s.controls, /case "openMediaApp": launchCard\("media"\); return;/,
    'the dashboard dispatches the rail and widget to the same player opener');
  assert.match(s.controls, /case "pickDefaultApp:media": pickApp\("media",false\); return;/,
    'editing the media default does not launch it');
  assert.match(launch, /if \(track\.active\) \{\s*if \(!track\.canLaunch\) return;/,
    'an unlaunchable active player does not open a default app');
  assert.match(withoutComments(blockFrom(launch, 'if (track.active)')),
    /if \(!track\.canLaunch\) return;\s*home\.launcher\.launchAppInPopup\(track\.packageName\);\s*return;\s*\}/,
    'open the active package directly even when the app label is CarPlay or Android Auto');
  assert.match(blockFrom(s.activity, 'public void launchAppInPopup(String packageName)'),
    /launchAppForPackage\(packageName, ""\);/, 'the shell receives the selected package');
  assert.match(blockFrom(s.activity, 'private void launchAppForPackage(String packageName, String label)'),
    /if \(ProjectionPresence\.isProjectionPackage\(packageName\)\) \{\s*mainHandler\.post\(\(\) -> launchProjection\(\s*ProjectionPresence\.kindForPackage\(packageName\)\)\);\s*return;/,
    'projection packages raise the existing task instead of opening MediaCenter');
  assert.match(launch,
    /JSONObject entry = defaults\(\)\.optJSONObject\(kind\);[\s\S]*?if \(!pkg\.isEmpty\(\) && \(ProjectionPresence\.isProjectionPackage\(pkg\) \|\|\s*pm\.getLaunchIntentForPackage\(pkg\)!=null\)\) home\.launcher\.launchAppInPopup\(pkg\);\s*else pickApp\(kind,true\);/,
    'idle media opens an installed or projection default, and offers the picker otherwise');
  assert.match(s.controls, /legacyPreference\("h6_default_apps","\{\}"\)/,
    'the rail and widget use the same default app preference');
  assert.match(s.desktop, /new Card\("media",\s*"Mídia",\s*"openMediaApp",\s*"",\s*"",\s*""\)/,
    'the native catalog has no default media popup or hold action');

  const model = blockFrom(s.models, '    static final class Media {', 'native media snapshot');
  assert.match(s.models, /case "media": NativePanelMediaView\.build\(p\); break;/,
    'native media widgets are built by the shared media view');
  assert.match(blockFrom(s.rail, '    private static void media(NativePanels ui,', 'native rail media data'),
    /NativePanelGlance\.Media s = ui\.mediaSnapshot\(\);[\s\S]*?visual\([^;]*, false\);/,
    'the native rail uses the same snapshot with no DEMO representation');
  includesAll(model, ['ui.mediaPayload()', 'NativePanelPlayback.hasTrack(payload,',
    'NativePanelPlayback.hasActivePlayer(payload, available, album,', 'NativePanelPlayback.canLaunch(payload, active, packageName)',
    'payload.optBoolean("needsListener")',
    'payload.optBoolean("playing")', 'payload.optLong("positionMs")', 'payload.optLong("durationMs")',
    '"MÍDIA · SEM FAIXA"', '"ACESSO À MÍDIA NECESSÁRIO"', '" · TOCANDO" : " · PAUSADO"',
    'available ? NativePanelData.first(rawArtist, album) : ""', 'ui.host.mediaArt()', 'sameTrack ? track.art : null'],
  'the native media snapshot preserves truthful states, labels, playback and art');
  assert.doesNotMatch(model, /\bDEMO\b|\.demo\(/, 'native media is never simulated');
  assert.match(model, /playing = !needsListener && \(payload != null \? payload\.optBoolean\("playing"\)/,
    'the pause glyph follows playback even before track metadata arrives');
  assert.match(s.widget, /button\.setEnabled\(media\.available\);/,
    'playback alone cannot enable widget transport');
  const availability = blockFrom(s.playback, '    static boolean hasTrack(', 'native availability');
  assert.match(availability, /if \(payload != null\) return !payload\.optBoolean\("needsListener"\)\s+&& \(/,
    'permission-required and idle payloads cannot expose transport');
  assert.match(availability,
    /&& \(payload\.optBoolean\("hasTrack"\) \|\| !text\(payload, "title"\)\.isEmpty\(\)\s+\|\| !text\(payload, "artist"\)\.isEmpty\(\)\);/,
    'only current track metadata can supplement the transport flag');
  const active = blockFrom(s.playback, '    static boolean hasActivePlayer(', 'active player state');
  assert.match(active, /if \(payload != null && payload\.optBoolean\("needsListener"\)\) return false;/,
    'missing media access cannot claim an active session');
  assert.match(active, /return hasTrack \|\| playing \|\| !album\.isEmpty\(\);/,
    'playing or publishing an album counts as active even without track metadata');
  assert.match(blockFrom(s.playback, '    static boolean canLaunch(', 'native launch capability'),
    /active && !packageName\.isEmpty\(\) && payload != null && payload\.optBoolean\("canLaunch"\)/,
    'a track can launch only with an explicit package capability');

  const transport = blockFrom(s.widget, '    private final class Transport', 'native widget transport');
  assert.match(transport, /if \(ui\.mediaSnapshot\(\)\.available\) ui\.action\(action\);/,
    'widget transport must recheck the current track before dispatch');
  const commands = [...s.widget.matchAll(/new Transport\([^;]*"(media\w+)"\)/g)].map(match => match[1]).sort();
  assert.deepEqual(commands, ['mediaNext', 'mediaPlayPause', 'mediaPrev'],
    'the native widget offers exactly the three supported transport commands');
  for (const method of ['prev', 'playPause', 'next']) {
    const action = 'media' + method[0].toUpperCase() + method.slice(1);
    assert.ok(s.home.includes(`case "${action}": playback.${method}(); return;`), `native dashboard route for ${action}`);
    assert.ok(blockFrom(bridgeClass, `public void ${method}()`).includes(`runOnUiThread(mediaNowPlaying::${method});`),
      `widget ${method} must not queue behind a pending player handover`);
    const dispatch = blockFrom(s.backend, `    void ${method}() {`);
    assert.match(dispatch, /MediaTrack winner = winner\(\);\s*if \(!MediaTrack\.hasTransportMetadata\(winner\)\) return;/,
      `${method} must recheck the current player before dispatching any command`);
    assert.ok(mediaCard.includes(`mediaNowPlaying.${method}()`), `rail transport exposes ${method}`);
  }
  const paint = blockFrom(s.widget, '    private void paintMedia()', 'native widget media paint');
  includesAll(paint, ['updateTransport(previous);', 'updateTransport(play);', 'updateTransport(next);'],
    'each transport follows the current playback availability');
  assert.match(blockFrom(s.widget, '    private void updateTransport(', 'native transport update'),
    /button\.setEnabled\(media\.available\);/,
    'the native widget paints disabled controls when there is no track');
  const widgetBody = blockFrom(s.widget, '\n        setOnClickListener(v -> {', 'native widget body action');
  assert.match(widgetBody, /if \(!current\.active \|\| current\.canLaunch\) ui\.action\("openMediaApp"\);/,
    'the widget body opens the default app or launchable player');
  assert.doesNotMatch(widgetBody, /needsListener|openNotificationAccess/,
    'the widget body still opens the player without notification access');
  assert.match(blockFrom(s.widget, 'title.setOnClickListener(v -> {', 'native widget permission title'),
    /if \(ui\.mediaSnapshot\(\)\.needsListener\) ui\.action\("openNotificationAccess"\);/,
    'the permission title offers access settings only when needed');
  includesAll(paint, ['title.setClickable(media.needsListener);', 'title.setFocusable(media.needsListener);',
    '!media.needsListener && layout.showLyrics(ui.lyricsOpen)'],
    'the permission title stays visible and actionable when access is missing');
  assert.match(s.home, /case "openNotificationAccess": activity\.requestMediaAccess\(\); return;/,
    'the permission affordance reaches Android');
  assert.match(blockFrom(s.activity, '    void requestMediaAccess()'), /openNotificationListenerSettings\(\);/,
    'the permission affordance opens the notification-listener flow');
  assert.match(blockFrom(s.activity, '    private void openNotificationListenerSettings()'), /ACTION_NOTIFICATION_LISTENER_SETTINGS/,
    'the notification-listener flow uses the correct Android settings action');
  includesAll(paint, ['!layout.split && media.art != null', 'overArt = cover && !lyrics;',
    'art.update(media.art, cover && lyrics)', 'overArt ? 0xfff7faff : ui.ink()',
    'show(progress, layout.showProgress(media.available, media.duration, lyrics))'],
  'artwork drives the scrim and theme; progress requires a real duration');
  const artwork = blockFrom(s.widget, '    private final class Artwork', 'native artwork layer');
  assert.match(artwork, /if \(banner\) \{[\s\S]*?PorterDuff\.Mode\.DST_IN[\s\S]*?shade\.setShader\(null\);/,
    'cover artwork fades into the theme when lyrics replace the metadata');
  assert.match(artwork, /if \(!layout\.split\) \{[\s\S]*?shade\.setShader\(new LinearGradient/,
    'render the scrim only over full artwork');
  assert.match(s.widgetLayout, /Math\.min\(height, Math\.max\(Math\.round\(width \* \.36f\), width - minControls\)\)/,
    'the split cover leaves room for metadata in narrow cards and fills the height on Lounge');
  assert.match(s.widget, /layout\.artWidth\(width, height, ui\.dp\(256\)\)/,
    'the split layout reserves space for controls at the current density');
  assert.match(s.widget, /listenerHint = NativePermissionOffer\.notificationHint\(getContext\(\)\);[\s\S]*media\.needsListener \? listenerHint : media\.artist/,
    'the permission hint never replaces a track artist');
  assert.match(s.widget, /if \(!layout\.compact\) controls\.addView\(previous[\s\S]*?if \(!layout\.compact\) \{\s*controls\.addView\(next/,
    'the compact widget keeps play/pause and leaves out precise previous/next controls');
  assert.match(s.widgetLayout, /return track && duration > 0 && !lyrics;/,
    'only an active track with duration shows playback progress while lyrics are closed');
  const progress = withoutComments(blockFrom(s.widget, '    private final class Progress', 'native playback readout'));
  assert.match(progress, /android\.widget\.ProgressBar\.class\.getName\(\)/,
    'native progress is exposed as a readout for accessibility');
  assert.doesNotMatch(progress, /setOnClickListener|onTouchEvent|ACTION_SET_PROGRESS|performAccessibilityAction|\.action\(/,
    'native progress has no seek action or touch handler');
  assert.match(blockFrom(s.models, '    static final class SourceChip', 'native widget chip'),
    /show\(this, artwork != null \|\| hasText\);/, 'inactive widget chips are removed if they have no icon or title');
  includesAll(blockFrom(s.art, '    Drawable sourceIcon(', 'native art resolver'),
    ['ui.host.sourceIcon(packageName, label)', 'appIcons.get(packageName)', 'getApplicationIcon(packageName)'],
    'native widget icon prefers the Android branding hook and caches PackageManager icons');
  assert.match(blockFrom(s.home, '    @Override public android.graphics.drawable.Drawable sourceIcon('),
    /activity\.panelSourceIcon\(packageName,label\)/, 'widget icon requests reach the Android source resolver');
  assert.match(blockFrom(s.activity, '    Drawable panelSourceIcon('),
    new RegExp(chipResolverName + '\\(pkg, label\\)'), 'rail and widget use the same dock/projection icon policy');

  const sessionArt = blockFrom(s.backend, '    private void resolveSessionArt(', 'Android session artwork');
  includesAll(sessionArt, ['Bitmap best = larger(parceled, fromUri);',
    'nls.artworkFromNotification(track.packageName)', 'track.remoteArtUrl = best == null ? remote : "";'],
    'Android keeps the largest local cover and uses notification or URL artwork when needed');
  assert.match(sessionArt, /!remote\.isEmpty\(\) && Math\.max\(best\.getWidth\(\), best\.getHeight\(\)\) < 320\) \{\s*best = null;/,
    'a known full-size cover takes precedence over a notification-sized image');
  const emit = blockFrom(s.backend, '    private void emit()', 'Android playback publication');
  for (const query of ['canLaunch(', 'appIconDataUrl(']) {
    assert.equal(emit.split(query).length - 1, 1, 'query each app property once per publication');
  }
  includesAll(emit, ['o.put("canLaunch", launchable);', 'o.put("appIcon", icon);'],
    'publish the icon and launchability used by the change detector');
  assert.match(emit, /if \(winner == null\) \{[^}]*!hasListenerAccess\(\) \|\| !MediaNotificationListener\.isConnected\(\)[^}]*callback\.onUpdate\(emptyPayload\(needsListener\)\);/,
    'a missing Android session publishes whether the listener is unavailable');
  assert.ok(emit.includes('o.put("hasTrack", MediaTrack.hasTransportMetadata(winner));'),
    'published availability must match the final transport check');
  const empty = blockFrom(s.backend, '    private static JSONObject emptyPayload(');
  includesAll(empty, ['o.put("hasTrack", false)', 'o.put("canLaunch", false)', 'o.put("playing", false)',
    'o.put("artDataUrl", "")', 'o.put("needsListener", needsListener)'],
  'empty Android playback has no invented track, capability, cover or playing state');
  const notify = blockFrom(s.activity, '    void notifyMediaNowPlaying(', 'Android now-playing delivery');
  assert.match(notify, /updateQuickMediaCard\(payload\);\s*if \(home != null\) home\.setMedia\(payload\);/,
    'update the decoded artwork before delivering native widget metadata');
  const summary = blockFrom(s.home, '    void setMedia(JSONObject data)', 'native media metadata delivery');
  for (const key of payloadKeys.filter(key => key !== 'artDataUrl').concat('canLaunch')) {
    assert.ok(summary.includes(`"${key}"`), `native media delivery retains ${key}`);
  }
  assert.match(blockFrom(s.activity, '    private void notifyMediaPosition(', 'Android position delivery'),
    /home\.mediaPosition\(positionMs\);/, 'native media gets position on a separate callback');
  assert.match(blockFrom(s.home, '    void mediaPosition(long ms)'),
    /panels\.setSignal\("app\.viewer\.mediaPosition",Long\.toString\(ms\)\)/, 'the position callback does not rebind metadata');
  const signal = blockFrom(s.panels, '    void setSignal(String key, String value)', 'native panel signal delivery');
  assert.match(signal, /if \(key\.equals\(MEDIA_POSITION\)\) \{\s*if \(playback\.tick\(raw\)\) paintMediaPosition\(\);\s*return;/,
    'native position only repaints the readouts and must return before the general signal path');
  assert.match(signal, /Change\.POSITION\) paintMediaPosition\(\);/,
    'a position-only metadata update still avoids a rebind');
  assert.match(s.widget, /panel\.mediaTick = view::paintPosition;/,
    'the targeted media repaint updates progress and lyrics');
  const repaint = withoutComments(blockFrom(s.widget, '    private void paintPosition()', 'native position repaint'));
  includesAll(repaint, ['progress.update(position, media.duration)', 'ui.lyrics.at(position)'],
    'position repaints both readouts in place');
  assert.doesNotMatch(repaint, /requestLayout|paintMedia\(|setSignal|requestRender|bind\(/,
    'position-only repaint does not rebuild cards or request 3D frames');
  assert.match(s.widget, /panel\.mediaLyrics = !panel\.compact;/, 'native compact tiles have no lyrics control');
  assert.match(s.widget, /synchronizedLyrics\.setOnClickListener\(v -> \{\s*if \(ui\.lyrics\.offline\(\)\) ui\.retryLyrics\(false\);/,
    'only offline lyrics open the retry affordance, and the lyrics consume taps separately from the player');
  const lyricGate = blockFrom(s.panels, '    private boolean showingLyrics()', 'native lyrics lookup gate');
  includesAll(lyricGate, ['!foreground', '!lyricsOpen', 'panel.mediaLyrics', 'View.VISIBLE', 'panel.isShown()'],
    'lyrics lookup only runs for a visible open lyrics panel in the foreground');
  assert.match(s.panels, /if \(showingLyrics\(\) && lyrics\.select\(mediaSnapshot\(\)\.trackKey\)\)/,
    'selecting another track requests lyrics only while the panel is open');
  assert.match(s.home, /case "mediaRequestLyrics": playback\.requestLyrics\(\); return;/,
    'the widget requests lyrics through Android playback');
  assert.match(blockFrom(bridgeClass, 'public void requestLyrics()'),
    /runOnUiThread\(\(\) -> mediaNowPlaying\.requestLyrics\(lastMediaPayload\)\);/,
    'lyrics use the visible publication before a queued player change');
  const selection = blockFrom(s.backend, '    void requestLyrics(JSONObject shown)');
  includesAll(selection, ['shown == null ? winner() : null', 'shown.optString("title", "")',
    'shown.optString("artist", "")', 'shown.optString("album", "")', 'shown.optLong("durationMs", 0)',
    'handler.post(() -> lookupLyrics(title, artist, album, duration))'],
    'capture the song before queuing a lyric lookup');
  const lyricsFetch = blockFrom(s.backend, '    private void lookupLyrics(', 'Android lyrics fetch');
  assert.doesNotMatch(lyricsFetch, /winner\(\)/, 'a delayed lookup cannot select another player');
  includesAll(lyricsFetch, ['lyricsKey(title, artist)', 'if (key.equals(inflightLyrics)) return;',
    'lyricsFetcher.fetch(artist, title, album, durationMs)', 'callback.onLyrics(key, r.lrc, r.definitive)'],
    'Android deduplicates lyric requests and returns the original track identity with retryability');
  assert.match(blockFrom(s.activity, '    private void notifyMediaLyrics(', 'Android lyrics result'),
    /home\.mediaLyrics\(trackKey, lrc, definitive\);/, 'the Android result preserves track identity and retryability');
  assert.match(signal, /lyrics\.result\(mediaSnapshot\(\)\.trackKey, result\.optString\("trackKey"\),/,
    'the panel delivers lyrics against the latest visible track');
  assert.match(blockFrom(s.lyrics, '    boolean result(String currentTrack,'),
    /boolean current = currentTrack\.equals\(answer\);[\s\S]*return result\(answer, lrc, definitive\) && current;/,
    'a late result for an earlier track cannot replace the current lyrics');
  assert.match(s.lyrics, /definitive \? Status\.NONE : Status\.OFFLINE/,
    'definitive no-lyrics and a retryable outage remain distinct');
}

verifyNative(android);

function mutation(check, text, before, after, reason) {
  const mutated = text.replace(before, after);
  assert.notEqual(mutated, text, 'negative control must change the checked source');
  assert.throws(() => check(mutated), reason, 'contract must reject this regression');
}
function nativeMutation(file, before, after, reason) {
  mutation(candidate => verifyNative({...android, [file]: candidate}), android[file], before, after, reason);
}
mutation(verifyWebTransport, html,
  'if (!this.state.mediaHasTrack || !window.MediaBridge) {',
  'if (!window.MediaBridge) {',
  /_mediaTransport must re-check/);
nativeMutation('widget', 'NativePermissionOffer.notificationHint(getContext())', '"Ative o Impulse Launcher em Notificações"',
  /permission hint never replaces/);
nativeMutation('listener', 'if (!registered) stopSessionWatch();', 'stopSessionWatch();',
  /failed snapshot must preserve/);
nativeMutation('listener', 'startSessionWatch(false);', 'startSessionWatch(true);',
  /retry once and never replace/);
nativeMutation('listener', 'denySessionAccess(e);\n                return;', 'emitCurrent();',
  /denial on resume/);
nativeMutation('backend', 'if (MediaNotificationListener.sessionAccessDenied()) return false;', '',
  /bound listener cannot override/);
nativeMutation('activity', 'runOnUiThread(mediaNowPlaying::next);', 'mainHandler.post(mediaNowPlaying::next);',
  /must not queue behind a pending player handover/);
nativeMutation('activity', '? descriptor.action : "openMediaApp";', '? "openMediaApp" : descriptor.action;',
  /configured action priority/);
nativeMutation('models', 'playing = !needsListener &&', 'playing = available &&',
  /pause glyph follows playback/);
nativeMutation('widget', 'if (ui.mediaSnapshot().available) ui.action(action);', 'ui.action(action);',
  /must recheck the current track/);
nativeMutation('widget', 'if (!current.active || current.canLaunch) ui.action("openMediaApp");',
  'if (current.needsListener) ui.action("openNotificationAccess"); else if (!current.active || current.canLaunch) ui.action("openMediaApp");',
  /the widget body still opens the player/);
nativeMutation('widget', 'if (ui.mediaSnapshot().needsListener) ui.action("openNotificationAccess");',
  'ui.action("openNotificationAccess");', /permission title offers access settings only when needed/);
nativeMutation('controls', 'if (track.active) {', 'if (track.available) {',
  /unlaunchable active player does not open a default app/);
nativeMutation('controls', 'home.launcher.launchAppInPopup(track.packageName);',
  'if ("CARPLAY".equals(track.app)) home.launcher.launchProjection("CP"); else home.launcher.launchAppInPopup(track.packageName);',
  /open the active package directly/);
nativeMutation('activity', 'ProjectionPresence.kindForPackage(packageName)));', 'ProjectionPresence.Kind.CARPLAY));',
  /projection packages raise/);
nativeMutation('controls', 'else pickApp(kind,true);', 'else pickApp(kind,false);',
  /idle media opens an installed or projection default/);
nativeMutation('playback', 'payload != null && payload.optBoolean("canLaunch")', 'true',
  /explicit package capability/);
nativeMutation('playback', 'if (payload != null) return !payload.optBoolean("needsListener")',
  'if (payload != null) return true', /permission-required and idle payloads cannot expose transport/);
nativeMutation('playback', '|| !text(payload, "artist").isEmpty()', '|| !fallbackArtist.isEmpty()',
  /only current track metadata/);
nativeMutation('activity', 'boolean hasTrack = NativePanelPlayback.hasTrack(payload, "", "");',
  'boolean hasTrack = payload.optBoolean("hasTrack", false);', /same transport availability rule/);
nativeMutation('activity', 'updateQuickMediaCard(payload);\n            if (home != null) home.setMedia(payload);',
  'if (home != null) home.setMedia(payload);\n            updateQuickMediaCard(payload);',
  /decoded artwork before delivering/);
nativeMutation('widget', 'boolean cover = !layout.split && media.art != null;', 'boolean cover = !layout.split;',
  /artwork drives the scrim/);
nativeMutation('widgetLayout', 'return track && duration > 0 && !lyrics;', 'return track && duration > 0;',
  /only an active track with duration shows playback progress/);
nativeMutation('widgetLayout', 'width - minControls', 'width', /split cover leaves room/);
nativeMutation('widget', 'String subtitle = media.needsListener ?', 'String subtitle = true ?',
  /permission hint never replaces/);
nativeMutation('widget', 'if (ui.lyrics.offline()) ui.retryLyrics(false);', 'ui.retryLyrics(false);',
  /only offline lyrics open the retry affordance/);
nativeMutation('activity', 'runOnUiThread(() -> mediaNowPlaying.requestLyrics(lastMediaPayload));',
  'mainHandler.post(() -> mediaNowPlaying.requestLyrics(lastMediaPayload));',
  /lyrics use the visible publication/);
nativeMutation('backend', 'shown.optString("title", "")', 'winner().title',
  /capture the song before queuing/);
nativeMutation('backend', 'if (!MediaTrack.hasTransportMetadata(winner)) return;', '',
  /must recheck the current player/);
nativeMutation('backend', 'o.put("canLaunch", launchable);', 'o.put("canLaunch", canLaunch(winner.packageName));',
  /query each app property once/);
nativeMutation('activity', 'decoded != null ? iconDataUrl : null;', 'iconDataUrl;',
  /clear the reuse key/);
nativeMutation('backend', 'Bitmap best = larger(parceled, fromUri);', 'Bitmap best = parceled;',
  /Android keeps the largest local cover/);
nativeMutation('panels', 'if (playback.tick(raw)) paintMediaPosition();', 'if (playback.tick(raw)) dirty(key);',
  /position only repaints the readouts/);
nativeMutation('widget', 'setTag("media:progress");',
  'setOnClickListener(v -> ui.action("mediaSeek"));',
  /native progress has no seek/);
nativeMutation('lyrics', 'result(answer, lrc, definitive) && current',
  'result(answer, lrc, definitive)', /late result for an earlier track/);

console.log('WebView and native media card contracts: OK, including negative controls');
