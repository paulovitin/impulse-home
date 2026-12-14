/*
 * Contract for quick-card navigation and its native port. Run isolated web
 * methods against fixture inputs and check Android's route and payload wiring
 * without booting a browser or emulator.
 * Run: node scripts/test-card-navigation.mjs
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { runInNewContext } from 'node:vm';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
// Line endings are normalised on read. index.html and MainActivity.java are
// stored LF and checked out CRLF on Windows, so a source contract that
// hardcodes either one passes or fails depending on which command last
// rewrote the file. Two of these tests had already broken that way.
const html = readFileSync(resolve(root, 'index.html'), 'utf8').replace(/\r\n/g, '\n');

function method(name, source = html) {
  const start = source.indexOf(`  ${name}(`);
  assert.ok(start >= 0, `missing ${name}()`);
  const brace = source.indexOf('{', start);
  let depth = 0;
  for (let i = brace; i < source.length; i++) {
    if (source[i] === '{') depth++;
    if (source[i] === '}' && --depth === 0) return source.slice(start, i + 1);
  }
  throw new Error(`unterminated ${name}()`);
}

function webBehavior(name, globals = {}, source = html) {
  return runInNewContext(`({${method(name, source)}}).${name}`, globals);
}

function nativeSource(name) {
  return readFileSync(resolve(root, `app/src/main/java/com/havalh6/viewer/${name}.java`), 'utf8').replace(/\r\n/g, '\n');
}

function nativeMethod(source, signature) {
  const start = source.indexOf(`    ${signature}(`);
  const end = source.indexOf('\n    }', start);
  assert.ok(start >= 0 && end > start, `missing ${signature}()`);
  return source.slice(start, end);
}

function includesAll(text, values, label) {
  for (const value of values) assert.ok(text.includes(value), `${label}: expected ${value}`);
}

function rejectsMutation(source, before, after, verify, expected) {
  assert.ok(source.includes(before), `missing mutation point ${before}`);
  assert.throws(() => verify(source.replace(before, after)),
    error => error instanceof assert.AssertionError && error.message.includes(expected));
}

// Native card payloads must name the page commands; Consumption must never
// regress to the generic widget-picker route.
includesAll(html, [
  "{ id: 'navigation', title: 'Navegação', action: 'openNavigation' }",
  "{ id: 'climate', title: 'Ar Condicionado', action: 'openClimate' }",
  // The card id stays `consumption` (saved layouts, native allow-list); the
  // workspace it opens was renamed ENERGY (docs/features/energy-workspace.md).
  "{ id: 'consumption', title: 'Consumo', action: 'openConsumption' }",
  "{ id: 'range', title: 'Autonomia', action: 'openRange' }",
  "{ id: 'status', title: 'Status do veículo', action: 'openVehicleStatus' }",
  "{ id: 'clock', title: 'Relógio', action: 'openClockSettings' }",
  // The three driving tiles share one destination: the card body opens the
  // DRIVING popup, the icon keeps the per-mode quick change.
  "{ id: 'driveMode', title: 'Modo de condução', action: 'openDriving', iconAction: 'cycleDriveMode' }",
  "{ id: 'powerMode', title: 'Modo de energia', action: 'openDriving', iconAction: 'cyclePowerMode' }",
  "{ id: 'regen', title: 'Recuperação de energia', action: 'openDriving', iconAction: 'cycleRegenMode',",
  "case 'openNavigation':",
  "case 'openClimate':",
  "case 'openConsumption':",
  "case 'openRange':",
  "case 'openTires':",
  "case 'openVehicleStatus':",
  "case 'openDriving':",
  "case 'cycleDriveMode':",
  "case 'cyclePowerMode':",
  "case 'cycleRegenMode':",
  "case 'openRoofControls':",
], 'command wiring');
const railCatalog = runInNewContext(html.match(/const H6_BOTTOM_CARD_CATALOG\s*=\s*(\[[\s\S]*?\]);/)[1]);
assert.ok(!railCatalog.some(card => ['roof', 'tires'].includes(card.id)), 'Roof and Tires are unified into Vehicle Status');
assert.equal(railCatalog.find(card => card.id === 'consumption').action, 'openConsumption');
assert.equal(railCatalog.find(card => card.id === 'status').action, 'openVehicleStatus');
function checkRailMigration(source) {
  const normalize = webBehavior('_normalizeBottomCards', { H6_BOTTOM_CARD_CATALOG: railCatalog }, source);
  const desktop = { _defaultBottomCards: webBehavior('_defaultBottomCards') };
  assert.deepEqual([...normalize.call(desktop, ['clock', 'tires', 'range', 'status', 'desktops', 'media', 'wallpaper', 'unknown'])],
    ['clock', 'status', 'range', 'wallpaper', 'media'], 'Retired cards migrate in place, deduplicate, and drop unknown ids');
  assert.deepEqual([...normalize.call(desktop, ['unknown'])], ['clock', 'status', 'range', 'media']);
}
checkRailMigration(html);
rejectsMutation(html, "id === 'tires' ? 'status'", "id === 'tires' ? 'tires'", checkRailMigration, 'Retired cards migrate');

// CoffeeOS-style glance widgets remain page-owned cards: they are selectable
// from the visual picker and render on the widget board.
includesAll(html, [
  "profile: { label: 'PERFIL'",
  "clock: { label: 'RELÓGIO'",
  "navigation: { label: 'NAVEGAÇÃO'",
  "driving: { label: 'CONDUÇÃO'",
  "status: { label: 'STATUS'",
  "range: { label: 'AUTONOMIA'",
  'value="{{ wg.isProfile }}"',
  'value="{{ wg.isClock }}"',
  'value="{{ wg.isNavigation }}"',
  'list="{{ wg.statusTires }}"',
  '{{ st.pressure }}',
  '{{ st.temperature }}',
  'value="{{ wg.isDriving }}"',
  'value="{{ wg.isStatus }}"',
  'value="{{ wg.isRange }}"',
  "previewClock: key === 'clock'",
  "hasShot: key !== 'clock'",
], 'visual widget catalog');
assert.ok(!webBehavior('_widgetCatalog')().tires, 'Tire glance belongs to the position-aware Status widget');
// RANGE reads nothing the widget loop produces; only POWER and graphs keep it.
includesAll(method('_widgetRenderFields'), [
  "this._hasWidgetType(mode, 'power')",
], 'power refresh loop');
assert.ok(!method('_widgetRenderFields').includes("this._hasWidgetType(mode, 'range')"), 'range does not keep the widget loop');

// Native rail cards get structured values for their large readout, compact
// metrics and visual progress. The legacy value remains for older shells.
const dockIndicators = method('_flushDockIndicators');
includesAll(dockIndicators, [
  'const bottomVisuals = {',
  'primary: navigation.navigationShowTurn',
  'secondary: range.rangeSource',
  "metricA: 'EV ' + range.rangeEv + ' ' + range.rangeUnit",
  'progress: percent(range.rangeSoc, 0)',
  'Object.assign({',
  'bottomVisuals[card.id] || {}',
], 'graphic bottom-card payload');

function checkRailScheduling(source) {
  const scheduled = [];
  const sync = webBehavior('_syncDockIndicators', { setTimeout: work => scheduled.push(work) }, source);
  let flushes = 0;
  const shell = { _androidApp: true, _dockIndicatorTimer: null, _deskSlide: {},
    _syncDockIndicators: sync, _flushDockIndicators: () => flushes++ };
  sync.call(shell);
  sync.call(shell);
  assert.equal(scheduled.length, 1, 'Repeated requests coalesce into one pending rail update');
  scheduled.shift()();
  assert.equal(flushes, 0, 'Rail waits for the desktop slide teardown');
  assert.equal(scheduled.length, 1);
  shell._deskSlide = null;
  scheduled.shift()();
  assert.equal(flushes, 1);
  assert.equal(scheduled.length, 0);
}
checkRailScheduling(html);
rejectsMutation(html, '|| this._dockIndicatorTimer != null', '', checkRailScheduling, 'Repeated requests coalesce');
rejectsMutation(html, 'if (this._deskSlide) { this._syncDockIndicators(); return; }',
  '', checkRailScheduling, 'Rail waits for the desktop slide teardown');
// The unified Driving card carries the source vocabulary the audit requires:
// a DEMO badge is never abbreviated, and an un-ready vehicle disables writes
// rather than showing a plausible default.
includesAll(method('_drivingWidgetView'), [
  "'DEMO · SIMULADO · NÃO É DO VEÍCULO'",
  "'PRÉVIA LOCAL · NÃO É AJUSTE DO VEÍCULO'",
  "'INDISPONÍVEL · VEÍCULO NÃO PRONTO'",
  "'PENDENTE · AGUARDANDO O VEÍCULO'",
  "'VEÍCULO · AO VIVO'",
  "'DESATUALIZADO · ESTADO DO VEÍCULO'",
], 'live-first driving card state');
includesAll(method('_setRoofLevelPopup'), [
  "classList.toggle('on'",
  "classList.toggle('lit'",
], 'roof popup visibility');
includesAll(html, [
  'class="hv-hs-vehicle-stage"',
  'class="hv-hs-vehicle-art"',
  'src="./assets/ui/vehicle-status/base.png"',
  'class="hv-vehicle-roof"',
  'src="./assets/ui/vehicle-status/roof-glass-fixed-v3.png"',
  'src="./assets/ui/vehicle-status/roof-glass-front-v3.png"',
  'aria-label="Abertura: teto solar"',
  'aria-label="Abertura: cortina"',
  "'--sun-level' : '--curtain-level'",
  "classList.toggle('light', this._effectiveWidgetTheme(s) === 'light')",
  "card.style.setProperty('--thumb-position', (8 + level * .84) + '%')",
], 'graphical roof controls');

// Targets live in the desktop snapshot and retain a stable desktop ID, so a
// desktop rename cannot break a selected destination.
includesAll(method('_desktopSnapshot'), ['cardActions:', 'cardFocus:'], 'desktop persistence');
includesAll(method('_normalizeDesktop'), ['base.cardActions', 'base.cardFocus'], 'desktop migration');
includesAll(method('_setCardAction'), ["this._cardActions[type] = action", 'this._persistActiveDesktop()'], 'action persistence');
includesAll(method('_openFocusedCard'), ["action.kind === 'desktop'", 'd.id === action.desktopId', "this._setCardAction(type, { kind: 'popup' })"], 'deleted target fallback');
includesAll(method('_rangeTelemetry'), [
  'CAR_SIGNALS.batterySoc, CAR_SIGNALS.evRange, CAR_SIGNALS.fuelRange',
  "'DEMO · SIMULATED · NOT VEHICLE'",
  "'PARCIAL · AUTONOMIA DO VEÍCULO'",
  "'DESATUALIZADO · AUTONOMIA DO VEÍCULO'",
  "'INDISPONÍVEL · SEM SINAL DE AUTONOMIA'",
  'completeRange = evKnown && fuelKnown',
  "this._rangeDistanceUnit()",
  "unitKey === 'mi' ? .621371 : 1",
  'formatDistance = (km)',
], 'range telemetry semantics');
includesAll(method('_focusedCardRenderFields'), ["type === 'range'", 'focusedCardIsRange',
  "this._rangeWidgetView({ type: 'range', w: 2, h: 2, popup: true })"], 'focused range popup keeps its own layout');
includesAll(method('_openRangeCard'), ["this._openFocusedCard('range')", 'this.state.widgetPlaceMode'], 'range widget interaction');
includesAll(method('_setRangeDistanceUnit'), ["localStorage.setItem('h6_range_unit', unit)", 'widgetRev'], 'range unit preference');
includesAll(method('_rangeWidgetView'), [
  "rangeUnitKmPressed: range.unit === 'KM'",
  "rangeUnitMiPressed: range.unit === 'MI'",
  "this._setRangeDistanceUnit('km', ev)",
  "this._setRangeDistanceUnit('mi', ev)",
], 'range unit choices and indicated selection');
includesAll(html, ['{{ focusedRangeUnit }}'], 'units appear in the range workspace');
function checkRangeUnits(panel, popup) {
  includesAll(panel, ['DISTANCE = "h6_range_unit"', 'NativePanelRangePopup.build(p)'],
    'native range unit preference and panel dispatch');
  includesAll(popup, [
    'p.button("Ajustes"',
    'choices(p, settings, "UNIDADE DE DISTÂNCIA", NativePanelRange.DISTANCE, "km"',
    'new String[]{"Quilômetros", "Milhas"}, new String[]{"km", "mi"}',
  ], 'native range workspace exposes and persists both units');
}
const rangePanel = nativeSource('NativePanelRange'), rangePopup = nativeSource('NativePanelRangePopup');
checkRangeUnits(rangePanel,rangePopup);
rejectsMutation(rangePopup, '"km", "mi"', '"km", "km"',
  source => checkRangeUnits(rangePanel,source), 'native range workspace exposes');

// The Layout manager: a Desktops strip, and one frame for Cards & widgets. Cards is the enabled list itself, in rail
// order, with no second display-limit value hiding cards the user just enabled.
includesAll(html, ['class="hv-studio-segtabs"', '>Cards</button>', '>Widgets</button>',
  'list="{{ desksItems }}"', 'list="{{ studioAvailCards }}"', 'list="{{ studioWidgetItems }}"'], 'layout manager screens');
const studioFields = method('_desktopRenderFields');
includesAll(studioFields, ['desksItems:', 'studioIsLayout:', 'studioIsCards:', 'studioIsWidgets:', 'studioIsAppearance:',
  'this._studioCardFields(s, bottomCards,'], 'layout manager fields');
assert.ok(!studioFields.includes('studioBottomLimitItems:'), 'enabled cards must not have a separate display limit');
includesAll(method('_studioCardFields'), ['bottomCards.indexOf(card.id) < 0', 'this._addBottomCardLast(card.id)'], 'cards tab offers only cards not on the rail');

// Creating a destination needs a usable large card on the board it opens.
// Any popup-backed card can choose its destination, and the focused desktop is
// named after the workspace it hosts rather than a two-way ternary that called
// everything past Climate 'Consumption'.
includesAll(html, ['const H6_CARD_POPUP_TYPES = {', 'H6_CARD_FOCUS_TYPES.indexOf(type) < 0'], 'card destinations');
assert.ok(!html.includes("['climate', 'consumption'].indexOf(card.id) >= 0"),
  'the destination chooser must not be hardcoded to two cards');
includesAll(method('_createFocusedCardDesktop'), [
  "w: 2, h: 2",
  "this._widgetCatalog()[type]",
  "layout.appCar.left = { use: 'widgets'",
  "this._desktopSnapshot(name, null, layout)",
  "desktopId: d.id",
], 'focused desktop');

// The popup follows shared native workspace geometry, and ordinary desktop
// navigation cannot leave it orphaned over a different desktop.
includesAll(html, ['top:var(--hv-popup-top', 'bottom:var(--hv-popup-bottom-inset'], 'popup geometry');
includesAll(method('_switchDesktop'), ['focusedCardType: null'], 'desktop popup cleanup');
includesAll(method('_openDesktopStudio'), ['focusedCardType: null'], 'studio popup cleanup');
// Desktop swipe on the card popup / its backdrop (same handlers as the board).
includesAll(html, [
  'class="hv-card-focus {{ focusedCardPopupClass }}"',
  'onTouchStart="{{ desktopSwipeStart }}"',
  'class="hv-card-focus-backdrop {{ focusedCardBackdropClass }}"',
], 'popup desktop swipe handlers');
includesAll(method('_pointInDesktopSwipeZone'), [
  "cls.contains('hv-card-focus')",
  "cls.contains('hv-card-focus-backdrop')",
], 'popup swipe zone');
includesAll(method('_onDesktopGestureStart'), ["cls.contains('hv-card-focus')", 'fromPopup:'], 'popup swipe gesture');
includesAll(method('_isDesktopSwipeBlockedTarget'), [
  "t.closest('.hv-card-focus .hv-clim-wheel')",
  "t.closest('.hv-card-focus button')",
], 'popup swipe keeps controls');
includesAll(html, [
  'body.hv-desk-sliding #hv-root > .hv-card-focus',
  'body.hv-desk-sliding #hv-root > .hv-card-focus-backdrop',
], 'popup fades during desk slide');

// Android Auto TBT on the Navigation card / widget. Impulse publishes
// app.androidauto.session and app.navigation.directions; this viewer must
// listen, not invent a second map.
const htmlRoot = html;
const java = nativeSource('MainActivity');
includesAll(htmlRoot, [
  "aaSession: 'app.androidauto.session'",
  "navDirections: 'app.navigation.directions'",
  "place: 'app.location.place'",
  'CAR_SIGNALS.aaSession, CAR_SIGNALS.navDirections, CAR_SIGNALS.place',
], 'AA telemetry keys');
includesAll(method('_applyCarSignal'), [
  'CAR_SIGNALS.aaSession',
  'CAR_SIGNALS.navDirections',
  'CAR_SIGNALS.place',
  'this._applyAaSession(value)',
  'this._applyNavDirections(value)',
  'this._applyPlaceGlance(value)',
], 'AA signal routing');
const navView = method('_navigationWidgetView');
includesAll(navView, [
  "'ANDROID AUTO · AO VIVO'",
  "'ANDROID AUTO · SEM ROTA'",
  "'NAVEGAÇÃO · SEM DADOS DE ROTA'",
  "'DEMO · PRÉVIA DA ROTA'",
  "'DEMO · SEM ROTA'",
  'navigationTurnGlyph',
  'navigationCardState',
  'navigationCardGlyph',
  'navigationHasAppIcon',
  'navigationAppPackage',
  'navigationStreet',
  'navigationRemaining',
  'navigationDuration',
  'navigationEta',
  'navigationHasEta',
  'DEMO_NAV_SEQUENCE',
  'this._openNavigationApp()',
], 'navigation live sources');
includesAll(navView, [
  'formatNavMeters',
  'formatNavDuration',
  'resolveNavEta',
  'live.remainingM',
  'live.remainingS',
  'live.eta',
  'navigationHasRemaining: !!remaining',
  'navigationHasDuration: !!duration',
  'navigationHasEta: !!eta',
], 'Impulse remaining distance / time / ETA');
includesAll(htmlRoot, [
  "family: 'turn_right'",
  "family: 'turn_left'",
  "family: 'straight'",
  "family: 'roundabout'",
  "family: 'uturn'",
  "family: 'fork'",
  "family: 'merge'",
  "family: 'exit'",
  "family: 'destination'",
  '{ idle: true }',
], 'demo cycles every turn family then idle');
includesAll(method('_openNavigationApp'), [
  "this._aaSession === 'active'",
  "B.launchProjection('AA')",
  "this._launchDefaultOrPick('navigation')",
], 'AA session tap must raise projection; an idle card uses the saved default');
assert.ok(!method('_openNavigationApp').includes('CAR_NAV_PACKAGE'),
  'an idle navigation card must not launch the fake navigation package');

function checkNavigationLaunch(source) {
  const platform = 'test.projection.launcher';
  const record = [];
  const bridge = {
    launchProjection: kind => record.push(['projection', kind]),
    launchAppInPopup: pkg => record.push(['app', pkg]),
  };
  const app = { _launchDefaultOrPick: kind => record.push(['default', kind]) };
  const window = { AppLauncherBridge: bridge };
  const open = webBehavior('_openNavigationApp', { window, CAR_AA_PACKAGE: platform }, source);
  const press = (session, route) => {
    app._aaSession = session;
    app._navLive = { active: route };
    open.call(app);
    return record.splice(0);
  };
  assert.deepEqual(press('active', false), [['projection', 'AA']], 'A connected session takes precedence over the saved app');
  assert.deepEqual(press('', true), [['projection', 'AA']], 'Active route raises projection even without a session marker');
  assert.deepEqual(press('', false), [['default', 'navigation']], 'An idle Navigation card uses the saved-app flow');
  delete bridge.launchProjection;
  assert.deepEqual(press('', true), [['app', platform]], 'Legacy bridge can raise the active projection by package');
  window.AppLauncherBridge = undefined;
  assert.deepEqual(press('', false), [['default', 'navigation']], 'Missing projection bridge does not swallow idle Navigation');

  const choose = webBehavior('_launchDefaultOrPick', {}, source);
  const state = {
    _defaultApp: () => ({ packageName: 'test.saved.maps' }),
    _launchPackage: pkg => record.push(['app', pkg]),
    _openDefaultAppPicker: (kind, launch) => record.push(['picker', kind, launch]),
  };
  choose.call(state, 'navigation');
  assert.deepEqual(record.splice(0), [['app', 'test.saved.maps']]);
  state._defaultApp = () => null;
  choose.call(state, 'navigation');
  assert.deepEqual(record, [['picker', 'navigation', true]], 'Idle without a default opens picker in launch mode');
}
checkNavigationLaunch(html);
rejectsMutation(html, "if (this._aaSession === 'active' || (this._navLive && this._navLive.active)) {",
  "if (this._aaSession === 'active') {", checkNavigationLaunch, 'Active route raises projection');

function checkNavigationWidget(source) {
  const render = webBehavior('_navigationWidgetView', {
    emptyNavLive: () => ({}),
    DEMO_NAV_SEQUENCE: [{ family: 'turn_right', distanceM: 500 }, { idle: true }],
    NAV_TURN_GLYPHS: { turn_left: 'left glyph', turn_right: 'right glyph' },
    NAV_TURN_ICONS: { turn_left: '/left.svg' },
    CAR_AA_PACKAGE: 'test.projection.launcher',
    formatNavMeters: n => n == null ? '' : `distance:${n}`,
    formatNavDuration: n => n == null ? '' : `duration:${n}`,
    resolveNavEta: (eta, duration) => eta || (duration == null ? '' : 'calculated ETA'),
  }, source);
  const clicks = [];
  const view = {
    state: {}, _ensureDemoNavTicker() {}, _navTurnFamily: turn => turn,
    _navAppIcon: pkg => `icon:${pkg}`, _cardControlEvent: () => clicks.push('event'),
    _openNavigationApp: () => clicks.push('open'),
    _navLive: { active: true, street: 'Via local', turn: 'turn_left', distanceM: 100,
      remainingM: 300, remainingS: 90, eta: '16:20' },
  };
  for (const width of [1, 2, 3]) {
    const live = render.call(view, { w: width, h: 1 });
    assert.deepEqual([live.navigationRemaining, live.navigationDuration, live.navigationEta],
      ['distance:300', 'duration:90', '16:20'], 'Every size keeps trip distance, time, and absolute ETA');
    assert.ok(live.navigationShowTurn && live.navigationHasRemaining && live.navigationHasDuration && live.navigationHasEta);
    assert.ok(live.navigationHasTurnIcon && !live.navigationHasTurnGlyph && live.navigationHasAppIcon);
  }
  render.call(view, {}).onNavigationOpen({});
  view.state.widgetMenuId = 'test-widget';
  render.call(view, {}).onNavigationOpen({});
  assert.deepEqual(clicks, ['event', 'open', 'event'], 'An open widget menu intercepts the navigation tap');
  view._navLive = null;
  view._aaSession = 'active';
  const connected = render.call(view, {});
  assert.equal(connected.navigationCardState, 'idle');
  assert.ok(!connected.navigationShowTurn && !connected.navigationHasEta && connected.navigationHasAppIcon);
  view._aaSession = '';
  view._demoPreview = true;
  const demo = render.call(view, {});
  assert.ok(demo.navigationHasTurnGlyph && !demo.navigationHasTurnIcon && !demo.navigationHasAppIcon);
  view._demoNavPhase = 1;
  assert.equal(render.call(view, {}).navigationCardState, 'idle');
  view._demoPreview = false;
  assert.equal(render.call(view, {}).navigationCardState, 'unavailable');
}
checkNavigationWidget(html);
rejectsMutation(html, 'let remaining = showTurn ? formatNavMeters(remainingM) : \'\';', "let remaining = '';",
  checkNavigationWidget, 'Every size keeps trip distance');
includesAll(htmlRoot, [
  "case 'pickDefaultApp:navigation':",
  "this._openDefaultAppPicker('navigation', false)",
  'pickDefaultApp:\' + cardId',
  'h6_default_apps',
], 'idle navigation can save a default app from the ⋯ menu');
assert.ok(java.includes('isDefaultAppCommand'),
  'native must relay pickDefaultApp or the ⋯ row is dropped');
includesAll(method('_ensureDemoNavTicker'), [
  'DEMO_NAV_INTERVAL_MS',
  "this._aaSession === 'active'",
], 'disconnected demo must cycle guidance vs idle');
includesAll(htmlRoot, [
  "place: 'app.location.place'",
  'class="hv-nav-app-icon"',
  'class="hv-navigation-tbt"',
  'class="hv-navigation-metrics"',
  'class="hv-navigation-metric is-eta"',
  'NAV_TURN_ICONS',
  './assets/ui/tbt/right.svg',
], 'AA icon + place glance wiring');
assert.equal((htmlRoot.match(/class="hv-navigation-tbt"/g) || []).length, 1,
  'TBT strip must exist on the widget board');
assert.equal((htmlRoot.match(/class="hv-navigation-metrics"/g) || []).length, 1,
  'GMaps metric row must exist on the widget board');
assert.equal((htmlRoot.match(/class="hv-nav-app-icon"/g) || []).length, 1,
  'AA icon must exist on the widget board');
includesAll(method('_parseNavDirections'), [
  'obj.active',
  'obj.street',
  'obj.distance',
  'obj.distance_m',
  'obj.turn',
  'obj.remaining_m',
  'obj.remaining_s',
  'obj.eta',
  'return null',
], 'directions JSON shape');
includesAll(htmlRoot, [
  'resolveNavEta(',
  'formatNavEta(',
], 'prefer Impulse ETA string over now+remaining_s');
includesAll(method('_applyNavDirections'), [
  'parsed.remainingM == null && prev.remainingM != null',
  'parsed.remainingS == null && prev.remainingS != null',
  '!parsed.eta && prev.eta',
], 'retain trip totals across partial Waze frames');
includesAll(method('_queueNavRefresh'), [
  'setTimeout',
  '250',
  'this._commitNavUi()',
], 'TBT refresh throttle');
includesAll(method('_commitNavUi'), [
  "_hasWidgetType(mode, 'navigation')",
  'this._uiOnlySetState((s) => ({ widgetRev: (s.widgetRev || 0) + 1 }))',
  'this._syncDockIndicators()',
], 'TBT must not dirty the 3D loop');
// No callback: a setState callback forces the root path (a full commit every guidance tick).
assert.ok(!/this\._uiOnlySetState\([^;]*\}\)\s*,/.test(method('_commitNavUi')),
  'TBT ui-only setState must not carry a callback');
includesAll(dockIndicators, [
  'state: navigation.navigationCardState',
  'glyph: navigation.navigationCardGlyph',
  'appPackage: navigation.navigationAppPackage',
  'navRemaining: navigation.navigationRemaining',
  'navDuration: navigation.navigationDuration',
  'navEta: navigation.navigationShowTurn',
  "{ type: 'navigation', w: 3, h: 1 }",
], 'native rail TBT payload');
assert.equal((htmlRoot.match(/d="\{\{ wg\.navigationTurnGlyph \}\}"/g) || []).length, 1,
  'turn glyph fallback must exist on the widget board');
assert.equal((htmlRoot.match(/class="hv-navigation-turn-icon"/g) || []).length, 1,
  'minimalist TBT mask icon must exist on the widget board');
assert.ok(java.includes('case "navigation": drawNavigation'));
assert.ok(java.includes('sanitizeNavigationState'));
assert.ok(java.includes('ic_tbt_turn_right'));
const drawNavAt = java.indexOf('private void drawNavigation(');
assert.ok(drawNavAt >= 0, 'missing drawNavigation');
const drawNav = java.slice(drawNavAt, java.indexOf('private void drawTires(', drawNavAt));
assert.ok(drawNav.includes('drawTbtIcon'),
  'live navigation graphic must paint the filled minimalist TBT icon');
assert.ok(drawNav.includes('drawGlyphPath'),
  'drawNavigation must keep the stroke glyph as fallback for exit/destination');
// The live nav app icon is the MEDIA card's source chip in the card header
// (2bb5f71), not a badge painted on the canvas. Assert where the icon comes
// from and that it follows the live payload, not which view draws it.
const navChipApplyAt = java.indexOf('private void applyNavigationSourceChip(');
assert.ok(navChipApplyAt >= 0, 'missing applyNavigationSourceChip');
const navChipApply = java.slice(navChipApplyAt, java.indexOf('\n    }\n', navChipApplyAt));
assert.ok(navChipApply.includes('card.appPackage') && /resolve\w*Icon\(pkg/.test(navChipApply),
  'the navigation card must show the live nav app icon from its appPackage');
assert.ok(/quickCardSourceChips\.put\(descriptor\.id, \w+\);\s*applyNavigationSourceChip\(descriptor\);/.test(java),
  'the navigation card must build its source chip and stamp it on creation');
assert.ok(/graphic\.setDescriptor\(card\);\s*applyNavigationSourceChip\(card\);/.test(java),
  'the in-place rail patch must re-stamp the nav app icon when the payload changes');
assert.ok(!drawNav.includes('iconBitmapForPackage'),
  'the nav app icon must not also be painted on the canvas -- one Android Auto mark per card');
assert.ok(drawNav.includes('descriptor.metricA'),
  'manoeuvre distance is drawn under the glyph');
assert.ok(drawNav.includes('drawNavMetricRow'),
  'remaining / time / ETA are stacked Google Maps columns');
assert.ok(java.includes('measureNavMetricWidths'),
  'native metric columns pack to content width instead of equal-splitting into ellipses');
assert.ok(drawNav.includes('descriptor.navEta'),
  'ETA is a dedicated column, not a leftover trip-strip string');
assert.ok(java.includes('|| "navigation".equals(descriptor.id)'),
  'navigation is a full-graphic rail tile so the TBT strip can own the body');
assert.ok(java.includes('Opens navigation.'));
assert.ok(java.includes('ProjectionPresence.isProjectionPackage(packageName)'),
  'launchAppForPackage must raise AA/CarPlay instead of MediaCenter MAIN');
assert.ok(java.includes('public void launchProjection(String kind)'),
  'JS must be able to raise projection without a launcher entry');
assert.ok(java.includes('public String getAppIcon(String packageName)'),
  'widget AA chip needs a package icon data URL');
assert.ok(java.includes('new PlaceGlance('),
  'idle place glance must be started from the viewer, not invented in JS');
assert.ok(java.includes('PlaceGlance.KEY'),
  'place JSON must reuse the existing onCarDataUpdate pipe');
assert.ok(!java.includes('case "navigation": drawRing'),
  'navigation must not fall through to the generic ring');

const nativeNavigation = {
  desktop: nativeSource('NativeDesktopView'),
  store: nativeSource('NativeDesktopStore'),
  home: nativeSource('NativeHome'),
  controls: nativeSource('NativeControls'),
  glance: nativeSource('NativePanelGlance'),
  navigation: nativeSource('NativePanelNavigationView'),
  rail: nativeSource('NativePanelRail'),
  signals: nativeSource('NativePanelNavigation'),
};

// Compare the complete browser catalogs with Android, including the selectable
// sizes. This checks availability and command names, not visual equivalence.
const widgetCatalog = webBehavior('_widgetCatalog')();
function checkNativeCatalog(store, panels) {
  const dimensions = new Map();
  for (const [,name,w,h] of store.matchAll(/static final Size (\w+) = new Size\((\d+), (\d+)\)/g)) {
    dimensions.set(name,w+'x'+h);
  }
  const types = new Map();
  const widgets = nativeMethod(store,'private static Map<String, Kind> widgets');
  for (const [,id,names] of widgets.matchAll(/new Kind\("(\w+)", "[^"]+", ([\w, ]+)\)/g)) {
    assert(!types.has(id), 'Duplicate widget '+id);
    types.set(id,names.split(/,\s*/).map(name=>dimensions.get(name)));
  }
  const dispatch = nativeMethod(panels,'private Panel build').split('default:')[0];
  let sizes = 0;
  for (const [id,widget] of Object.entries(widgetCatalog)) {
    assert(types.has(id) && dispatch.includes('case "' + id + '":'), 'Missing widget '+id);
    for (const pair of widget.sizes) {
      const size = pair.join('x');
      assert(types.get(id).includes(size), 'Missing size '+id+' '+size);
      sizes++;
    }
  }
  const cards = new Map();
  const rail = nativeMethod(store,'private static Map<String, Card> cards');
  for (const [,args] of rail.matchAll(/new Card\(([^)]+)\)/g)) {
    const [id,,action,iconAction,longAction] = JSON.parse('['+args+']');
    assert(!cards.has(id), 'Duplicate card '+id);
    cards.set(id,{action,iconAction,longAction});
  }
  for (const card of railCatalog) {
    for (const key of ['action','iconAction','longAction']) {
      if (card[key]) assert.equal(cards.get(card.id)?.[key], card[key], 'Wrong '+key+' for '+card.id);
    }
  }
  return sizes;
}
const storeSource = nativeNavigation.store;
const panelsSource = nativeSource('NativePanels');
const sizes = checkNativeCatalog(storeSource,panelsSource);
rejectsMutation(storeSource,'new Kind("power"', 'new Kind("other"', s=>checkNativeCatalog(s,panelsSource), 'Missing widget power');
rejectsMutation(storeSource,'new Size(3, 2)', 'new Size(4, 1)', s=>checkNativeCatalog(s,panelsSource), 'Missing size profile 3x2');
rejectsMutation(panelsSource,'case "graphs": NativePanelGraphs', 'case "other": NativePanelGraphs',
  p=>checkNativeCatalog(storeSource,p), 'Missing widget graphs');
rejectsMutation(storeSource,'"openClockSettings"', '"openRange"', s=>checkNativeCatalog(s,panelsSource), 'Wrong action for clock');
rejectsMutation(storeSource,'"cycleRegenMode"', '""', s=>checkNativeCatalog(s,panelsSource), 'Wrong iconAction for regen');
rejectsMutation(storeSource,'"openDrivingOnePedal"', '""', s=>checkNativeCatalog(s,panelsSource), 'Wrong longAction for regen');
console.log('Browser catalog covered by Android:',Object.keys(widgetCatalog).length,'widgets,',sizes,'sizes,',railCatalog.length,'cards');

function checkNativeNavigation({ desktop, store, home, controls, glance, navigation, rail, signals }) {
  includesAll(store, [
    'new Card("navigation", "Navegação", "openNavigation", "", "", "")',
    'new Card("consumption", "Consumo", "openConsumption", "", "", "consumption")',
    'if ("tires".equals(card)) card = "status";',
    'if ("desktops".equals(card)) card = "wallpaper";',
  ], 'native rail catalog and retired card migration');
  assert.ok(!store.includes('new Card("tires",') && !store.includes('new Kind("tires",'), 'Native Status owns Tires');

  assert.match(desktop, /wrapper\.setOnClickListener\(v -> openWidget\(widget, wrapper\.getChildAt\(0\)\)\)/);
  const click = nativeMethod(desktop, 'private void openWidget').replace(/\/\/[^\n]*/g, '');
  assert.match(click, /if \("clock"\.equals\(widget\.type\)\) editor\.openClock\(false\);\s*else if \(content\.hasOnClickListeners\(\)\) \{\s*if \(content\.isEnabled\(\) && content\.isClickable\(\)\) content\.performClick\(\);\s*\}\s*else if \(!openWidgetDestination\(widget\.type\)\) host\.onCard\(widget\.type\);/,
    'Widget outer activation delegates to its actual click before considering a generic focus popup');
  includesAll(nativeMethod(glance, 'static void build'), [
    'case "navigation": NativePanelNavigationView.build(p); break;',
  ], 'native Navigation dispatch');
  includesAll(nativeMethod(navigation, 'static void build'), [
    'ui.navigationSnapshot()',
    'p.setOnClickListener(v -> ui.action("openNavigation"))',
    'ui.action("pickDefaultApp:navigation")',
  ], 'native Navigation widget renders and delegates to the shared launcher');
  includesAll(nativeMethod(home, '@Override public void onAction'), [
    'desktop.openRailAction(action)',
    'controls.action(action);',
  ], 'widget and rail share the native command dispatcher');
  includesAll(nativeMethod(controls, 'void action'), [
    'case "openNavigation": launchCard("navigation"); return;',
    'case "pickDefaultApp:navigation": pickApp("navigation",false); return;',
  ], 'native rail activation and edit menu differ only in launch intent');
  assert.match(nativeMethod(controls, 'private void launchCard'),
    /else if \(home\.navigationGuidingOrConnected\(\)\) \{\s*home\.launcher\.launchProjection\("AA"\);\s*return;\s*\}\s*JSONObject entry = defaults\(\)\.optJSONObject\(kind\);/,
    'Live Android Auto takes precedence over an idle default app or picker');
  includesAll(nativeMethod(controls, 'private void launchCard'), [
    'ProjectionPresence.isProjectionPackage(pkg)',
    'pm.getLaunchIntentForPackage(pkg)!=null',
    'home.launcher.launchAppInPopup(pkg)',
    'else pickApp(kind,true);',
  ], 'native idle Navigation raises the saved app or lets the driver pick an available one');
  includesAll(nativeMethod(controls, 'private void pickApp'), [
    'home.desktop.setLegacyPreference("h6_default_apps",saved.toString())',
    'if (launch) home.launcher.launchAppInPopup(pkg)',
  ], 'native picker persists for both entry points and launches only after route activation');
  includesAll(signals, [
    'SESSION = "app.androidauto.session"',
    'NAV = "app.navigation.directions"',
    'PLACE = "app.location.place"',
  ], 'native Navigation consumes the same sources as the reference');
  includesAll(nativeMethod(rail, 'private static void navigation'), [
    'ui.navigationSnapshot()',
    'card.put("navRemaining", s.remaining)',
    'card.put("navDuration", s.duration)',
    'card.put("navEta", s.eta)',
    'card.put("navIdleCity", s.city)',
    'card.put("glyph", NativePanelNavigation.turnGlyph(s.state))',
    'card.put("appPackage", s.packageName)',
  ], 'native rail publishes live turn, timing, locality, and source icon');
}
checkNativeNavigation(nativeNavigation);
rejectsMutation(nativeNavigation.navigation, 'p.setOnClickListener(v -> ui.action("openNavigation"))', 'p.setOnClickListener(v -> ui.action("ac"))',
  navigation => checkNativeNavigation({ ...nativeNavigation, navigation }), 'native Navigation widget renders');
rejectsMutation(nativeNavigation.desktop, 'content.performClick();', 'host.onCard(widget.type);',
  desktop => checkNativeNavigation({ ...nativeNavigation, desktop }), 'Widget outer activation delegates');
rejectsMutation(nativeNavigation.controls, 'else if (home.navigationGuidingOrConnected()) {',
  'else if (false) {', controls => checkNativeNavigation({ ...nativeNavigation, controls }),
  'Live Android Auto takes precedence');
rejectsMutation(nativeNavigation.rail, 'card.put("navEta", s.eta);', 'card.put("navEta", s.duration);',
  rail => checkNativeNavigation({ ...nativeNavigation, rail }), 'native rail publishes live turn');

console.log('card-navigation contracts: ok');
