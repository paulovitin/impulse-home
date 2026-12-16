// Required rail actions, widget sizes and Android navigation bindings.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));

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

const java = nativeSource('MainActivity');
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
assert.ok(java.includes('Abre a navegação.'));
assert.ok(java.includes('ProjectionPresence.isProjectionPackage(packageName)'),
  'launchAppForPackage must raise AA/CarPlay instead of MediaCenter MAIN');
assert.ok(java.includes('public void launchProjection(String kind)'),
  'The launcher must be able to raise projection without a launcher entry');
assert.ok(java.includes('public String getAppIcon(String packageName)'),
  'widget AA chip needs a package icon data URL');
assert.ok(java.includes('new PlaceGlance('),
  'idle place glance must be started from the viewer');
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

const {cards: railCatalog, sizes: widgetCatalog} = JSON.parse(
  readFileSync(new URL('./fixtures/catalog.json', import.meta.url), 'utf8'));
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
    for (const size of widget) {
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
assert.ok(nativeSource('MainActivity').includes('"openRange"'), 'Range action must be allowed');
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
console.log('Android catalog:',Object.keys(widgetCatalog).length,'widgets,',sizes,'sizes,',railCatalog.length,'cards');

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
