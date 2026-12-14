#!/usr/bin/env node
/*
 * Source-level contract for the MEDIA card (rail tile + widget). There is no popup.
 *
 * Checks Android playback publication, controls and permission handling.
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

const payloadKeys = ['title', 'artist', 'album', 'durationMs', 'positionMs',
  'playing', 'appLabel', 'packageName', 'hasTrack', 'artDataUrl', 'needsListener'];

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

console.log('Native media card contracts: OK, including negative controls');
