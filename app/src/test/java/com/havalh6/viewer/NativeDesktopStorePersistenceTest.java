package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeDesktopStorePersistenceTest {
    @Test public void copiesIsolateNestedArraysAndKeepJsonNumberNormalization() throws Exception {
        JSONObject item = new JSONObject().put("key", "á\n\"").put("enabled", true);
        JSONArray cards = new JSONArray().put(item).put(JSONObject.NULL).put(3);
        JSONObject source = new JSONObject().put("pages", new JSONArray().put(cards));
        JSONObject copy = NativeDesktopStore.copy(source);
        JSONArray cloned = copy.getJSONArray("pages").getJSONArray(0);
        assertEquals(cards.toString(), cloned.toString());
        cloned.getJSONObject(0).put("enabled", false);
        cards.put("extra");
        assertTrue(item.getBoolean("enabled"));
        assertEquals(3, cloned.length());

        for (Number number : new Number[]{1L, 2.0, -0.0, 0.125, Long.MAX_VALUE}) {
            item.put("value", number);
            JSONObject parsed = new JSONObject(source.toString());
            assertEquals(firstCard(parsed).get("value"), firstCard(NativeDesktopStore.copy(source)).get("value"));
        }
    }

    private static JSONObject firstCard(JSONObject snapshot) throws Exception {
        return snapshot.getJSONArray("pages").getJSONArray(0).getJSONObject(0);
    }

    @Test public void widgetOnlyMigrationUsesSavedThemeAndGlobalCameraOnNewBoards() throws Exception {
        JSONObject pose = new JSONObject().put("f", -.23).put("r", .62).put("y", .17);
        JSONObject settings = new JSONObject().put("centerFill", "mixed").put("widgetThemeMode", "light")
                .put("wallpaperSource", "favorites").put("wallpaperFavoritesIdx", 3)
                .put("layoutCameras", new JSONObject().put("appCar", pose));
        JSONObject widget = new JSONObject().put("type", "clock").put("w", 2);
        JSONObject left = new JSONObject().put("use", "widgets").put("items", new JSONArray().put(widget));
        JSONObject layout = new JSONObject().put("version", 2).put("appCar", new JSONObject().put("left", left));
        JSONObject keys = new JSONObject().put("h6_settings_v1", settings.toString()).put("h6_widgets", layout.toString());
        NativeDesktopStore migrated = new NativeDesktopStore("", new JSONObject().put("keys", keys).toString(), "");
        for (NativeDesktopStore store : Arrays.asList(migrated,
                new NativeDesktopStore(migrated.nativeSnapshot(), "", ""),
                new NativeDesktopStore("", migrated.backupSnapshot(), ""))) {
            assertEquals(0, store.index);
            assertEquals("clock", store.active().widgets.get(0).type);
            for (int i = 1; i <= 2; i++) {
                store.index = i;
                NativeDesktopStore.Desktop board = store.active();
                assertEquals(-.23, NativeCameraSettings.resolve(store).getDouble("f"), .0001);
                assertEquals(i == 1 ? "light" : "auto", board.theme());
                assertEquals(i == 1 ? "mixed" : "wallpaper", board.fill());
                assertEquals(i == 1 ? "mint" : "violet", board.config.getString("accentKey"));
                assertEquals("favorites", board.config.getString("wallpaperSource"));
                assertEquals(3, board.config.getInt("wallpaperFavoritesIdx"));
                assertTrue(board.widgetsEnabled);
                assertEquals(1, board.widgets.size());
                assertEquals("media", board.widgets.get(0).type);
            }
            store.active().widgets.clear();
            assertEquals(1, store.desktops.get(1).widgets.size());
            assertEquals(1, store.desktops.get(0).widgets.size());
        }
    }

    @Test public void freshInstallStartsOnFocusAndRetainsEachShippedLayout() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");

        assertEquals(1, store.index);
        assertEquals("Focus", store.active().name);
        assertEquals(0, store.active().widgets.size());
        assertEquals("meridian", store.active().bottomClock.optString("face"));
        assertEquals(12, store.active().cards.size());
        assertEquals(-.123, store.active().config.optJSONObject("cameras").optJSONObject("appCar").optDouble("px"), .0001);
        assertEquals("Drive", store.desktops.get(0).name);
        assertEquals(3, store.desktops.get(0).widget("range").size.w);
        assertEquals("mixed", store.desktops.get(0).fill());
        assertEquals(5, store.desktops.get(2).widgets.size());
        assertEquals("wallpaper", store.desktops.get(2).fill());
        assertEquals(2, store.wrap(-1));
        assertEquals(0, store.wrap(3));
    }

    @Test public void choosingTheCurrentBingImageEnablesDailyRotationAndClearsTheArchivedPin() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        NativeDesktopStore.Desktop desktop = store.active();
        NativeDesktopWallpaper.Entry archived = bingEntry("archived");
        desktop.useWallpaper("bing", archived, 3);
        assertFalse(desktop.config.optBoolean("wallpaperAuto", true));
        assertEquals(archived.url, desktop.wallpaperUrl("bing"));
        desktop.useWallpaper("bing", bingEntry("today"), 0);
        assertTrue(desktop.config.optBoolean("wallpaperAuto"));
        assertEquals(0, desktop.config.optInt("wallpaperIdx"));
        assertEquals("", desktop.wallpaperUrl("bing"));
        assertFalse(desktop.config.has("nativeWallpaperUrl"));
        assertFalse(desktop.config.has("nativeWallpaperBingUrl"));
    }

    @Test public void restoreKeepsSourceSpecificUrlsAndSearchLeavesTheOlderBingIndexAlone() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        NativeDesktopStore.Desktop desktop = store.active();
        String archive = bingEntry("archive").url;
        // First-generation native data had only this one URL field.
        desktop.set("wallpaperAuto", false);
        desktop.set("wallpaperIdx", 3);
        desktop.set("nativeWallpaperUrl", archive);

        String local = "content://wallpaper/document/image";
        desktop.selectWallpaperSource("file");
        desktop.setWallpaperUrl("file", local);
        NativeDesktopWallpaper.Entry search = new NativeDesktopWallpaper.Entry(
                "https://w.wallhaven.cc/full/recent.jpg", "", "Pesquisa", "Wallhaven", "", "web");
        desktop.useWallpaper("web", search, 8);
        desktop.useWallpaper("curated", new NativeDesktopWallpaper.Entry(
                "assets/backgrounds/chosen.jpg", "", "Seleção", "", "", "curated"), 5);

        NativeDesktopStore restored = new NativeDesktopStore("", store.backupSnapshot(), "");
        NativeDesktopStore.Desktop reopened = restored.active();
        assertEquals("curated", reopened.wallpaperSource());
        assertEquals("assets/backgrounds/chosen.jpg", reopened.wallpaperUrl("curated"));
        assertEquals(local, reopened.wallpaperUrl("file"));
        assertEquals(search.url, reopened.wallpaperUrl("web"));
        assertEquals(archive, reopened.wallpaperUrl("bing"));
        reopened.selectWallpaperSource("bing");
        assertEquals(3, reopened.config.optInt("wallpaperIdx"));
        assertEquals(archive, reopened.config.optString("nativeWallpaperUrl"));
        assertFalse(reopened.config.optBoolean("wallpaperAuto", true));
        reopened.selectWallpaperSource("file");
        assertEquals(local, reopened.config.optString("nativeWallpaperUrl"));
    }

    @Test public void aFavoriteKeepsItsIdentityWhileItsDesktopShowsASeparateSource() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        NativeDesktopStore.Desktop desktop = store.active();
        NativeDesktopWallpaper.Entry first = bingEntry("first");
        NativeDesktopWallpaper.Entry chosen = bingEntry("chosen");
        NativeDesktopWallpaper.Entry last = bingEntry("last");
        desktop.useWallpaper("favorites", chosen, 1);
        desktop.useWallpaper("bing", first, 2);

        store.preserveFavoriteSelections(Arrays.asList(first, chosen, last), Arrays.asList(chosen, last));
        assertEquals("bing", desktop.wallpaperSource());
        assertEquals(first.url, desktop.wallpaperUrl("bing"));
        assertEquals(chosen.url, desktop.wallpaperUrl("favorites"));
        assertEquals(0, desktop.config.optInt("wallpaperFavoritesIdx", -1));
        store.preserveFavoriteSelections(Arrays.asList(chosen, last), Collections.singletonList(last));
        desktop.selectWallpaperSource("favorites");
        assertEquals(last.url, desktop.wallpaperUrl("favorites"));
    }

    @Test public void completedLegacySetupWithoutAnExplicitPlateKeepsTheBareBumper() throws Exception {
        JSONObject old = new JSONObject().put("setupCompleted", true);
        JSONObject keys = new JSONObject().put("h6_settings_v1", old.toString());
        NativeDesktopStore restored = webSettings(keys);
        assertEquals("1", restored.legacyKeys.optString("h6_setup_completed"));
        assertFalse(restored.options.optBoolean("plateOn", true));

        old.put("plateOn", true);
        keys.put("h6_settings_v1", old.toString());
        assertTrue(webSettings(keys).options.optBoolean("plateOn"));

        NativeDesktopStore fresh = new NativeDesktopStore("", "", "");
        assertFalse(fresh.options.has("plateOn"));
        assertFalse(fresh.legacyKeys.has("h6_setup_completed"));

        fresh.options.put("setupCompleted", true);
        NativeDesktopStore reopened = new NativeDesktopStore(fresh.nativeSnapshot(), "", "");
        assertFalse(reopened.options.has("plateOn"));
        assertFalse(reopened.legacyKeys.has("h6_setup_completed"));
        NativeDesktopStore fromNativeBackup = new NativeDesktopStore("", fresh.backupSnapshot(), "");
        assertFalse(fromNativeBackup.options.has("plateOn"));
        assertFalse(fromNativeBackup.legacyKeys.has("h6_setup_completed"));
    }

    @Test public void theOlderFirstRunMarkerAlsoPreservesTheUnplatedBumper() throws Exception {
        JSONObject keys = new JSONObject().put("h6_settings_v1", "{}").put("h6_first_run_completed", "1");
        NativeDesktopStore restored = webSettings(keys);
        assertEquals("1", restored.legacyKeys.optString("h6_first_run_completed"));
        assertFalse(restored.options.optBoolean("plateOn", true));
    }

    @Test public void webStockPaintRetainsItsOriginalMaterialAndFinish() throws Exception {
        JSONObject settings = new JSONObject().put("carColor", JSONObject.NULL)
                .put("paintFinish", new JSONObject().put("stock", new JSONObject().put("roughness", .73)));
        NativeDesktopStore imported = webSettings(new JSONObject().put("h6_settings_v1", settings.toString()));
        for (NativeDesktopStore store : Arrays.asList(imported,
                new NativeDesktopStore(imported.nativeSnapshot(), "", ""))) {
            String paint = store.options.optString("carColor", NativeAppearance.WHITE);
            assertEquals(NativeAppearance.ORIGINAL_MATERIAL, NativeAppearance.bodyColor(paint));
            assertEquals(.73, new NativeAppearance(paint, store.options.optJSONObject("paintFinish")).roughness, .001);
        }
        assertFalse(webSettings(new JSONObject()).options.has("carColor"));
    }

    @Test public void stockPaintAndWheelUseWebDefaultsOnlyInSharedSettings() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        store.options.put("carColor", NativeAppearance.STOCK).put("selectedCatalogKey", "stock")
                .put("modelTrim", "gt").put("wheelSizeInch", 20);
        String backup = store.backupSnapshot();
        JSONObject web = new JSONObject(new JSONObject(backup).getJSONObject("keys").getString("h6_settings_v1"));
        assertEquals(JSONObject.NULL, web.get("carColor"));
        assertEquals(JSONObject.NULL, web.get("selectedCatalogKey"));
        assertEquals(20, web.getInt("wheelSizeInch"));
        for (NativeDesktopStore source : Arrays.asList(store, new NativeDesktopStore("", backup, ""))) {
            assertEquals(NativeAppearance.STOCK, source.options.getString("carColor"));
            assertEquals("stock", source.options.getString("selectedCatalogKey"));
        }
        store.options.put("carColor", NativeAppearance.WHITE).put("selectedCatalogKey", "custom");
        web = new JSONObject(new JSONObject(store.backupSnapshot()).getJSONObject("keys").getString("h6_settings_v1"));
        assertEquals(NativeAppearance.WHITE, web.getString("carColor"));
        assertEquals("custom", web.getString("selectedCatalogKey"));
    }

    private static NativeDesktopStore webSettings(JSONObject keys) throws Exception {
        return new NativeDesktopStore("", new JSONObject().put("keys", keys).toString(), "");
    }

    @Test public void webUnitChangesOverrideAnOlderEmbeddedLayoutOnlyOnImport() throws Exception {
        NativeDesktopStore original = new NativeDesktopStore("", "", "");
        original.options.put("fuelUnit", "kml").put("evUnit", "kwh100")
                .put("tirePressureUnit", "bar").put("tireTemperatureUnit", "c")
                .put("h6_range_unit", "km").put("h6_energy_chart_span", "10m");
        JSONObject keys = new JSONObject(original.backupSnapshot()).getJSONObject("keys");
        // The Web controls update localStorage without rewriting the desktop layout.
        keys.put("h6_energy_chart_span", "50km");
        keys.put("h6_energy_fuel_unit", "l100").put("h6_energy_ev_unit", "kmkwh")
                .put("h6_range_unit", "mi").put("h6_tire_display_v1",
                        new JSONObject().put("pressure", "psi").put("temperature", "f").toString());
        NativeDesktopStore restored = webSettings(keys);
        assertEquals("l100", restored.options.getString("fuelUnit"));
        assertEquals("kmkwh", restored.options.getString("evUnit"));
        assertEquals("psi", restored.options.getString("tirePressureUnit"));
        assertEquals("f", restored.options.getString("tireTemperatureUnit"));
        assertEquals("mi", restored.options.getString("h6_range_unit"));
        assertEquals("50km", restored.options.getString("h6_energy_chart_span"));

        restored.options.put("fuelUnit", "kml").put("h6_range_unit", "km");
        NativeDesktopStore reopened = new NativeDesktopStore(restored.nativeSnapshot(), "", "");
        assertEquals("kml", reopened.options.getString("fuelUnit"));
        assertEquals("km", reopened.options.getString("h6_range_unit"));
    }

    @Test public void consumptionEditsSurviveRestartAndReachTheKeysReadByWeb() throws Exception {
        JSONObject old = new JSONObject().put("h6_energy_fuel_basis", "ice").put("h6_energy_chart_span", "10m")
                .put("h6_energy_halts", "1").put("h6_energy_popup_wide", "1");
        NativeDesktopStore store = new NativeDesktopStore("", new JSONObject().put("keys", old).toString(), "");
        store.options.put("h6_energy_fuel_basis", "total");
        JSONObject first = new JSONObject(store.backupSnapshot()).getJSONObject("keys");
        assertEquals("total", first.getString("h6_energy_fuel_basis"));
        assertEquals("10m", first.getString("h6_energy_chart_span"));
        assertFalse(first.has("h6_energy_prices"));

        String prices = new JSONObject().put("fuel", 5.75).put("kwh", 1.25).put("ask", false).toString();
        store.options.put("h6_energy_chart_span", "50km").put("h6_energy_chart_density", "mid")
                .put("h6_energy_halts", "0").put("h6_energy_prices", prices);
        NativeDesktopStore reopened = new NativeDesktopStore(store.nativeSnapshot(), "", "");
        JSONObject keys = new JSONObject(reopened.backupSnapshot()).getJSONObject("keys");
        assertEquals("total", keys.getString("h6_energy_fuel_basis"));
        assertEquals("50km", keys.getString("h6_energy_chart_span"));
        assertEquals("mid", keys.getString("h6_energy_chart_density"));
        assertEquals("0", keys.getString("h6_energy_halts"));
        assertEquals(prices, keys.getString("h6_energy_prices"));
        assertEquals("1", keys.getString("h6_energy_popup_wide"));
    }

    @Test public void rangeEditsReachWebStorageWithoutResettingUneditedPreferences() throws Exception {
        JSONObject old = new JSONObject().put("h6_range_unit", "km").put("h6_range_source_mode", "hist");
        NativeDesktopStore store = new NativeDesktopStore("", new JSONObject().put("keys", old).toString(), "");
        store.options.put("h6_range_unit", "mi");
        JSONObject first = new JSONObject(store.backupSnapshot()).getJSONObject("keys");
        assertEquals("mi", first.getString("h6_range_unit"));
        assertEquals("hist", first.getString("h6_range_source_mode"));
        assertFalse(first.has("h6_range_card_style"));

        NativeDesktopStore reopened = new NativeDesktopStore(store.nativeSnapshot(), "", "");
        reopened.options.put("h6_range_unit", "km").put("h6_range_source_mode", "alt")
                .put("h6_range_card_style", "gauge");
        JSONObject next = new JSONObject(reopened.backupSnapshot()).getJSONObject("keys");
        assertEquals("km", next.getString("h6_range_unit"));
        assertEquals("alt", next.getString("h6_range_source_mode"));
        assertEquals("gauge", next.getString("h6_range_card_style"));
    }

    @Test public void sharedBackupCompletesPartialUpgradeEvenAfterTheProvisionalStoreWasWritten() throws Exception {
        JSONObject localKeys = new JSONObject().put("h6_range_unit", "mi")
                .put("h6_energy_chart_span", "week");
        String partial = new JSONObject().put("keys", localKeys).toString();
        assertFalse(NativeDesktopStore.hasLegacySettings(partial));

        String options = new JSONObject().put("carColor", "#E45C33").put("setupCompleted", true).toString();
        String areas = new JSONObject().put("version", 3).put("desktops", new JSONArray()
                .put(new JSONObject().put("id", "shared-desk").put("name", "Viagem"))).toString();
        String shared = new JSONObject().put("keys", new JSONObject().put("h6_settings_v1", options)
                .put("h6_desktops_v1", areas).put("h6_range_unit", "km")).toString();

        // Before storage permission, the app can show the previous install's readable settings.
        NativeDesktopStore provisional = new NativeDesktopStore("", partial, "");
        NativeDesktopStore reopened = new NativeDesktopStore(provisional.nativeSnapshot(), "", "");
        assertEquals("mi", reopened.legacyKeys.optString("h6_range_unit"));
        assertFalse(reopened.options.has("carColor"));

        // At grant, rebuild from the original partial keys and the newly readable shared backup.
        String restored = NativeDesktopStore.restoreLegacyBackup(partial, shared);
        assertTrue(NativeDesktopStore.hasLegacySettings(restored));
        NativeDesktopStore desktop = new NativeDesktopStore("", restored, "");
        assertEquals("Viagem", desktop.active().name);
        assertEquals("#E45C33", desktop.options.optString("carColor"));
        assertEquals("1", desktop.legacyKeys.optString("h6_setup_completed"));
        assertEquals("km", desktop.legacyKeys.optString("h6_range_unit"));
        assertEquals("week", desktop.legacyKeys.optString("h6_energy_chart_span"));
        NativeDesktopStore roundTrip = new NativeDesktopStore("", desktop.backupSnapshot(), "");
        assertEquals("shared-desk", roundTrip.active().id);
        assertEquals("#E45C33", roundTrip.options.optString("carColor"));
        assertEquals("week", roundTrip.legacyKeys.optString("h6_energy_chart_span"));
    }

    @Test public void sharedBackupDoesNotOverrideAnExistingSettingsKeyOrApplyUnreadableData() throws Exception {
        String local = "{\"keys\":{\"h6_settings_v1\":\"{}\"}}";
        String partial = "{\"keys\":{\"h6_range_unit\":\"mi\"}}";
        String shared = "{\"keys\":{\"h6_settings_v1\":\"{}\",\"h6_range_unit\":\"km\"}}";
        assertTrue(NativeDesktopStore.hasLegacySettings(local));
        assertEquals("", NativeDesktopStore.restoreLegacyBackup(local, shared));
        assertEquals("", NativeDesktopStore.restoreLegacyBackup(partial, "{\"keys\":{}}"));
        assertEquals("", NativeDesktopStore.restoreLegacyBackup(partial, "unreadable"));
        assertEquals("", NativeDesktopStore.restoreLegacyBackup(partial, ""));
        assertEquals("km", NativeDesktopStore.parse(NativeDesktopStore.restoreLegacyBackup("", shared))
                .getJSONObject("keys").getString("h6_range_unit"));
    }

    @Test public void activePositionOverrideDoesNotRewriteLayoutsAndIgnoresStalePositions() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        String before = store.nativeSnapshot();
        store.restorePosition(2);

        assertEquals("Lounge", store.active().name);
        assertEquals(5, store.active().widgets.size());
        store.restorePosition(-1);
        store.restorePosition(NativeDesktopStore.MAX_DESKTOPS);
        assertEquals(2, store.index);
        NativeDesktopStore reopened = new NativeDesktopStore(before, "", "");
        assertEquals(1, reopened.index);
        reopened.restorePosition(2);
        assertEquals(store.active().id, reopened.active().id);
    }

    @Test public void readsLegacyMechanismsAndPacksRetiredWidgetsWithoutDuplicates() throws Exception {
        JSONObject left = new JSONObject("{\"items\":[{\"type\":\"modes\",\"x\":0,\"y\":0,\"w\":2,\"h\":2},{\"type\":\"media\",\"x\":0,\"y\":0,\"w\":2,\"h\":1}]}");
        JSONObject right = new JSONObject("{\"items\":[{\"type\":\"clock\",\"x\":0,\"y\":0,\"w\":2,\"h\":1},{\"type\":\"driving\",\"x\":0,\"y\":1,\"w\":2,\"h\":1}]}");
        JSONObject triple = new JSONObject().put("left", left).put("right", right);
        JSONObject camera = new JSONObject().put("f", 0.3);
        JSONObject oldLayout = new JSONObject().put("triple", triple);
        JSONObject oldDesktop = new JSONObject().put("id", "desk-test").put("shellMode", "triple")
                .put("cameras", new JSONObject().put("triple", camera))
                .put("bottomCards", new JSONArray().put("tires").put("status").put("desktops"))
                .put("widgetLayout", oldLayout);
        JSONObject oldStore = new JSONObject().put("version", 3).put("desktops", new JSONArray().put(oldDesktop));

        NativeDesktopStore migrated = new NativeDesktopStore(oldStore.toString(), "", "");
        NativeDesktopStore.Desktop desk = migrated.active();

        assertEquals(3, desk.widgets.size());
        assertEquals(0, desk.widget("driving").x);
        assertEquals(2, desk.widget("media").x);
        assertEquals(4, desk.widget("clock").x);
        assertEquals("[\"clock\",\"status\",\"wallpaper\"]", new JSONArray(desk.cards).toString());
        assertEquals(0.3, desk.config.optJSONObject("cameras").optJSONObject("appCar").optDouble("f"), .0001);
        assertEquals(2, desk.snapshot().optJSONObject("widgetLayout").optInt("version"));
        assertEquals("appCar", desk.snapshot().optString("shellMode"));
    }

    @Test public void reloadRecoversAnEmptyRailAndRetainsCustomPaletteAcrossDesktops() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        NativeDesktopStore.Desktop first = store.active();
        first.cards.clear();
        first.set("accentKey", "custom-0");
        first.set("accentDark", "#112233");
        first.set("accentLight", "#998877");
        assertTrue(store.duplicate(store.index));
        JSONObject colors = new JSONObject().put("dark", "#aa2211").put("light", "#ffee99");
        store.legacyKeys.put("h6_custom_accents_v1", new JSONArray().put(colors).toString());

        NativeDesktopStore restored = new NativeDesktopStore(store.nativeSnapshot(), "", "");
        assertEquals(java.util.Arrays.asList("clock", "status", "range", "media"), restored.active().cards);
        assertEquals("#aa2211", restored.active().config.optString("accentDark"));
        assertEquals("#ffee99", restored.desktops.get(restored.index + 1).config.optString("accentLight"));
    }

    @Test public void webDesktopInheritsOnlyMissingOrInvalidAppearanceBeforeFirstNativeSave() throws Exception {
        JSONObject settings = new JSONObject().put("widgetTheme", "light").put("centerFill", "mixed")
                .put("wallpaperSource", "favorites").put("modelTrim", "gt").put("carColor", "#126ABC")
                .put("wheelSizeInch", 20).put("wheelTintOverride", true).put("wheelColor", "#887766");
        JSONObject camera = new JSONObject().put("f", -.4).put("r", .55).put("y", .2);
        JSONObject older = new JSONObject().put("id", "older").put("centerFill", "obsolete")
                .put("cameras", new JSONObject().put("appCar", camera));
        JSONObject explicit = new JSONObject().put("id", "explicit").put("widgetThemeMode", "auto")
                .put("centerFill", "car").put("wallpaperSource", "curated");
        JSONObject desks = new JSONObject().put("version", 3).put("activeIndex", 0)
                .put("desktops", new JSONArray().put(older).put(explicit));
        JSONObject keys = new JSONObject().put("h6_settings_v1", settings.toString())
                .put("h6_desktops_v1", desks.toString());
        NativeDesktopStore imported = new NativeDesktopStore("", new JSONObject().put("keys", keys).toString(), "");
        NativeDesktopStore reopened = new NativeDesktopStore(imported.nativeSnapshot(), "", "");
        for (NativeDesktopStore store : Arrays.asList(imported, reopened)) {
            assertEquals("light", store.active().theme());
            assertEquals("mixed", store.active().fill());
            assertEquals("favorites", store.active().wallpaperSource());
            assertEquals("auto", store.desktops.get(1).theme());
            assertEquals("car", store.desktops.get(1).fill());
            assertEquals("curated", store.desktops.get(1).wallpaperSource());
            assertEquals(camera.toString(), NativeCameraSettings.resolve(store).toString());
            assertEquals("gt", store.options.getString("modelTrim"));
            assertEquals("#126ABC", store.options.getString("carColor"));
            assertEquals(20, store.options.getInt("wheelSizeInch"));
            assertTrue(store.options.getBoolean("wheelTintOverride"));
            assertEquals("#887766", store.options.getString("wheelColor"));
        }
    }

    @Test public void legacyWidgetOnlyRestoreKeepsItsAppearanceInsteadOfShippedDriveDefaults() throws Exception {
        JSONObject settings = new JSONObject().put("centerFill", "wallpaper").put("widgetThemeMode", "light")
                .put("wallpaperSource", "favorites").put("clockFormat", "12h");
        JSONObject backup = new JSONObject().put("keys", new JSONObject().put("h6_settings_v1", settings.toString()));
        JSONObject widget = new JSONObject().put("type", "clock").put("w", 2);
        JSONObject left = new JSONObject().put("use", "widgets").put("items", new JSONArray().put(widget));
        JSONObject layout = new JSONObject().put("version", 2).put("appCar", new JSONObject().put("left", left));

        NativeDesktopStore restored = new NativeDesktopStore("", backup.toString(), layout.toString());
        assertEquals(0, restored.index);
        assertEquals("wallpaper", restored.active().fill());
        assertEquals("light", restored.active().theme());
        assertEquals("favorites", restored.active().config.optString("wallpaperSource"));
        assertEquals("12", restored.active().bottomClock.optString("hourFormat"));
        assertEquals(2, restored.active().widget("clock").size.w);
    }

    @Test public void damagedBridgeLayoutFallsBackToReadableWidgetsAndOldAppearanceAliases() throws Exception {
        JSONObject settings = new JSONObject().put("modelVariant", "gt").put("widgetTheme", "light")
                .put("clockStyle", "datebook").put("clockHourFormat", "12h")
                .put("bottomCards", new JSONArray().put("range").put("clock"));
        JSONObject widget = new JSONObject().put("id", "clock-keep").put("type", "clock").put("x", 2).put("w", 2);
        JSONObject left = new JSONObject().put("use", "widgets").put("items", new JSONArray().put(widget));
        JSONObject layout = new JSONObject().put("version", 2).put("appCar", new JSONObject().put("left", left));
        JSONObject keys = new JSONObject().put("h6_settings_v1", settings.toString()).put("h6_widgets", layout.toString());
        String backup = new JSONObject().put("keys", keys).toString();

        NativeDesktopStore restored = new NativeDesktopStore("", backup, "{\"appCar\":false}");
        assertEquals("gt", restored.options.optString("modelTrim"));
        assertEquals("light", restored.active().theme());
        assertEquals("date-spine", restored.active().widgetClock.optString("style"));
        assertEquals("12", restored.active().widgetClock.optString("hourFormat"));
        assertEquals("range", restored.active().cards.get(0));
        assertEquals("clock-keep", restored.active().widget("clock").id);
        assertEquals(2, restored.active().widget("clock").x);

        settings.put("modelTrim", "phev19").put("widgetThemeMode", "auto");
        keys.put("h6_settings_v1", settings.toString());
        NativeDesktopStore explicit = new NativeDesktopStore("", new JSONObject().put("keys", keys).toString(), "");
        assertEquals("phev19", explicit.options.optString("modelTrim"));
        assertEquals("auto", explicit.active().theme());
    }

    @Test public void aManualBingChoiceKeepsItsImageWhenTheFeedOrderChanges() throws Exception {
        String chosen = "https://www.bing.com/selected.jpg";
        String different = "https://www.bing.com/different.jpg";
        JSONObject options = new JSONObject().put("wallpaperEntries", new JSONArray()
                .put(new JSONObject().put("url", different)).put(new JSONObject().put("url", chosen)));
        JSONObject manual = new JSONObject().put("id", "manual").put("wallpaperSource", "bing")
                .put("wallpaperIdx", 1).put("wallpaperAuto", false);
        JSONObject daily = new JSONObject().put("id", "daily").put("wallpaperIdx", 1).put("wallpaperAuto", true);
        JSONObject nativePin = new JSONObject().put("id", "native-pin").put("wallpaperIdx", 1)
                .put("wallpaperAuto", false).put("nativeWallpaperUrl", different);
        JSONObject root = new JSONObject().put("version", 5).put("desktops", new JSONArray().put(manual).put(daily).put(nativePin));
        JSONObject keys = new JSONObject().put("h6_settings_v1", options.toString()).put(NativeDesktopStore.KEY, root.toString());

        NativeDesktopStore restored = webSettings(keys);
        assertEquals(chosen, restored.active().config.optString("nativeWallpaperUrl"));
        assertFalse(restored.desktops.get(1).config.has("nativeWallpaperUrl"));
        assertEquals(different, restored.desktops.get(2).config.optString("nativeWallpaperUrl"));
        restored.options.put("wallpaperEntries", new JSONArray().put(new JSONObject().put("url", different)));
        NativeDesktopStore reopened = new NativeDesktopStore("", restored.backupSnapshot(), "");
        assertEquals(chosen, reopened.active().config.optString("nativeWallpaperUrl"));
    }

    @Test public void sparseLegacyDesktopsKeepTheSelectedAreaAndItsOriginalCameraAndClockAliases() throws Exception {
        JSONObject selected = new JSONObject().put("id", "selected").put("shellMode", "triple")
                .put("appCar", new JSONObject().put("f", 0.2)).put("triple", new JSONObject().put("f", 0.6))
                .put("widgetClock", new JSONObject().put("clockStyle", "DATEBOOK").put("face", "meridian"))
                .put("bottomClock", new JSONObject().put("face", "MERIDIAN").put("format", "24H").put("dialMarks", "PLAIN"));
        JSONObject root = new JSONObject().put("version", 4).put("activeIndex", 2)
                .put("desktops", new JSONArray().put(JSONObject.NULL).put(new JSONObject().put("id", "first"))
                        .put(selected).put(new JSONObject().put("id", "last")));
        NativeDesktopStore store = new NativeDesktopStore(root.toString(), "", "");
        assertEquals("selected", store.active().id);
        assertEquals(.6, store.active().config.getJSONObject("cameras").getJSONObject("appCar").getDouble("f"), .0001);
        assertEquals("date-spine", store.active().widgetClock.optString("style"));
        assertEquals("24", store.active().bottomClock.optString("hourFormat"));
        assertEquals("plain", store.active().bottomClock.optString("dialMarks"));
    }

    @Test public void railMenuAcceptsTheFullSavedDesktopIdWithoutLooseningCommandSyntax() throws Exception {
        String prefix = "cardAction:range:desktop:";
        String longest = "desk-" + new String(new char[75]).replace('\0', 'a');
        for (int length : new int[]{64, 65, 80}) {
            String id = longest.substring(0, length);
            JSONObject actions = new JSONObject().put("range",
                    new JSONObject().put("kind", "desktop").put("desktopId", id));
            JSONArray desktops = new JSONArray().put(new JSONObject().put("id", "first").put("cardActions", actions))
                    .put(new JSONObject().put("id", id));
            String saved = new JSONObject().put("version", 5).put("desktops", desktops).toString();
            NativeDesktopStore store = new NativeDesktopStore(saved, "", "");
            assertEquals(1, store.find(store.active().destinations.get("range")));
            assertTrue(NativeDesktopStore.isCardActionCommand(prefix + store.desktops.get(1).id));
        }
        assertTrue(NativeDesktopStore.isCardActionCommand("cardAction:driveMode:popup"));
        assertTrue(NativeDesktopStore.isCardActionCommand("cardAction:regen:new"));
        for (String invalid : new String[]{null, prefix, prefix + longest + "x", prefix + "a:b",
                prefix + "a/b", prefix + "a b", "cardAction:range:popup:extra", "cardAction:range:other"}) {
            assertFalse(NativeDesktopStore.isCardActionCommand(invalid));
        }
    }

    @Test public void savingKnownCardDestinationsPreservesPopupMetadataAndOtherActions() throws Exception {
        JSONObject actions = new JSONObject().put("range", new JSONObject().put("kind", "desktop")
                .put("desktopId", "second").put("futureLayout", "wide"))
                .put("climate", new JSONObject().put("kind", "popup").put("futureTheme", "light"))
                .put("futureCard", new JSONObject().put("kind", "someOtherAction"));
        JSONObject first = new JSONObject().put("id", "first").put("cardActions", actions);
        JSONObject second = new JSONObject().put("id", "second");
        JSONObject root = new JSONObject().put("version", 5).put("desktops", new JSONArray().put(first).put(second));
        NativeDesktopStore store = new NativeDesktopStore(root.toString(), "", "");
        assertEquals("second", store.active().destinations.get("range"));
        JSONObject retained = store.active().snapshot().getJSONObject("cardActions").getJSONObject("range");
        assertEquals("second", retained.getString("desktopId"));
        assertEquals("wide", retained.getString("futureLayout"));

        store.active().destinations.remove("range");
        NativeDesktopStore roundTrip = new NativeDesktopStore("", store.backupSnapshot(), "");
        assertFalse(roundTrip.active().destinations.containsKey("range"));
        JSONObject saved = roundTrip.active().snapshot().getJSONObject("cardActions");
        JSONObject range = saved.getJSONObject("range");
        assertEquals("popup", range.getString("kind"));
        assertFalse(range.has("desktopId"));
        assertEquals("wide", range.getString("futureLayout"));
        assertEquals(actions.getJSONObject("climate").toString(), saved.getJSONObject("climate").toString());
        assertEquals(actions.getJSONObject("futureCard").toString(), saved.getJSONObject("futureCard").toString());
    }

    @Test public void copyMoveAndDeletePreserveActiveIdentityAndClearDeadDestinations() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        String original = store.active().id;

        assertTrue(store.duplicate(store.index));
        assertNotEquals(store.active().id, store.desktops.get(store.index + 1).id);
        assertTrue(store.move(store.index, 0));
        assertEquals(original, store.active().id);
        assertTrue(store.add(true));
        assertEquals(original, store.active().id);
        int workspace = store.addWorkspace("driving");
        NativeDesktopStore.Desktop dedicated = store.desktops.get(workspace);
        assertEquals(dedicated.id, store.active().destinations.get("driving"));
        assertEquals(2, dedicated.widget("driving").size.h);
        assertFalse(store.add(false));

        assertTrue(store.remove(workspace));
        assertNull(store.active().destinations.get("driving"));
        assertEquals(original, store.active().id);
    }

    @Test public void movingTheCurrentDesktopPreservesItsLayoutAndOrderAfterRestart() {
        NativeDesktopStore source = new NativeDesktopStore("", "", "");
        String active = source.active().id;
        String first = source.desktops.get(0).id;
        String last = source.desktops.get(2).id;
        source.active().name = "Área principal";
        assertTrue(source.move(source.index, 0));
        NativeDesktopStore restored = new NativeDesktopStore(source.nativeSnapshot(), "", "");
        assertEquals(0, restored.index);
        assertEquals(active, restored.active().id);
        assertEquals("Área principal", restored.active().name);
        assertEquals(source.active().cards, restored.active().cards);
        assertEquals(first, restored.desktops.get(1).id);
        assertEquals(last, restored.desktops.get(2).id);
        assertEquals(3, restored.desktops.get(1).widget("range").size.w);
    }

    @Test public void updatingAndClearingASharedAccentAppliesToEveryDesktopThatUsesIt() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        String unrelated = store.desktops.get(0).config.optString("accentKey");
        store.updateCustomAccent(1, "#123456", "#abcdef");
        assertTrue(store.duplicate(store.index));
        NativeDesktopStore.Desktop copy = store.desktops.get(store.index + 1);
        copy.set("widgetThemeMode", "light");

        store.updateCustomAccent(1, "#203040", "#a0b0c0");
        assertEquals("#203040", store.active().config.optString("accentColor"));
        assertEquals("#a0b0c0", copy.config.optString("accentColor"));
        assertEquals(unrelated, store.desktops.get(0).config.optString("accentKey"));

        store.updateCustomAccent(1, null, null);
        assertEquals(NativeDesktopStore.ACCENTS[0][0], store.active().config.optString("accentKey"));
        assertEquals(NativeDesktopStore.ACCENTS[0][0], copy.config.optString("accentKey"));
        assertEquals("light", copy.theme());
        NativeDesktopStore restored = new NativeDesktopStore("", store.backupSnapshot(), "");
        assertEquals("", restored.customAccents().optJSONObject(1).optString("dark"));
        assertEquals(NativeDesktopStore.ACCENTS[0][0], restored.desktops.get(restored.find(copy.id)).config.optString("accentKey"));
    }

    @Test public void aWideConsumptionWorkspaceKeepsItsBoundsAfterLocalAndSharedRestores() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        NativeDesktopStore.Desktop desktop = store.active();
        desktop.widgetsEnabled = true;
        desktop.widgets.add(new NativeDesktopStore.Widget("wide-consumption", "consumption", 2, 0,
                new NativeDesktopStore.Size(4, 2), null));

        NativeDesktopStore local = new NativeDesktopStore(store.nativeSnapshot(), "", "");
        NativeDesktopStore shared = new NativeDesktopStore("", store.backupSnapshot(), "");
        for (NativeDesktopStore restored : new NativeDesktopStore[]{local, shared}) {
            NativeDesktopStore.Widget widget = restored.active().widget("consumption");
            assertEquals("wide-consumption", widget.id);
            assertEquals(2, widget.x);
            assertEquals(0, widget.y);
            assertEquals(4, widget.size.w);
            assertEquals(2, widget.size.h);
            assertTrue(restored.active().widgetsEnabled);
        }
    }

    @Test public void startupBingRotationWaitsForTheFirstNonemptyFeedAndRunsOnce() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        store.options.put("wallpaperRandomBing", true);
        store.active().set("wallpaperSource", "bing");
        store.active().set("wallpaperAuto", true);
        store.awaitInitialBingRotation();
        store.applyInitialBingRotation(Collections.emptyList());
        assertTrue(store.active().config.optBoolean("wallpaperAuto"));

        store.applyInitialBingRotation(Collections.singletonList(bingEntry("first")));
        assertFalse(store.active().config.optBoolean("wallpaperAuto", true));
        assertEquals(bingEntry("first").url, store.active().config.optString("nativeWallpaperUrl"));
        store.applyInitialBingRotation(Collections.singletonList(bingEntry("later")));
        assertEquals(bingEntry("first").url, store.active().config.optString("nativeWallpaperUrl"));
    }

    @Test public void startupBingRotationRespectsAnExplicitChoiceOrCancellationDuringTheFetch() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        store.options.put("wallpaperRandomBing", true);
        NativeDesktopStore.Desktop focus = store.active();
        NativeDesktopStore.Desktop lounge = store.desktops.get(2);
        focus.set("wallpaperSource", "bing");
        lounge.set("wallpaperSource", "bing");
        lounge.set("wallpaperAuto", true);
        store.awaitInitialBingRotation();
        focus.set("nativeWallpaperUrl", bingEntry("selected").url);
        store.cancelInitialBingRotation(lounge);
        store.applyInitialBingRotation(Collections.singletonList(bingEntry("different")));
        assertEquals(bingEntry("selected").url, focus.config.optString("nativeWallpaperUrl"));
        assertTrue(lounge.config.optBoolean("wallpaperAuto"));
    }

    private static NativeDesktopWallpaper.Entry bingEntry(String name) {
        return new NativeDesktopWallpaper.Entry("https://www.bing.com/" + name + ".jpg", "", "", "", "", "bing");
    }

    @Test public void removingAFavoriteKeepsOtherDesktopsOnTheirChosenImages() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        NativeDesktopWallpaper.Entry a = bingEntry("a");
        NativeDesktopWallpaper.Entry b = bingEntry("b");
        NativeDesktopWallpaper.Entry c = bingEntry("c");
        NativeDesktopWallpaper.Entry d = bingEntry("d");
        NativeDesktopStore.Desktop focus = store.active();
        NativeDesktopStore.Desktop lounge = store.desktops.get(2);
        focus.set("wallpaperSource", "favorites");
        focus.set("wallpaperFavoritesIdx", 1);
        lounge.set("wallpaperSource", "favorites");
        lounge.set("nativeWallpaperUrl", c.url);
        lounge.set("wallpaperFavoritesIdx", 3);

        store.preserveFavoriteSelections(Arrays.asList(a, b, c, d), Arrays.asList(b, c, d));
        assertEquals(b.url, focus.config.optString("nativeWallpaperUrl"));
        assertEquals(0, focus.config.optInt("wallpaperFavoritesIdx"));
        assertEquals(c.url, lounge.config.optString("nativeWallpaperUrl"));
        assertEquals(1, lounge.config.optInt("wallpaperFavoritesIdx"));

        store.preserveFavoriteSelections(Arrays.asList(b, c, d), Arrays.asList(b, d));
        assertEquals(b.url, focus.config.optString("nativeWallpaperUrl"));
        assertEquals(d.url, lounge.config.optString("nativeWallpaperUrl"));
        store.preserveFavoriteSelections(Arrays.asList(b, d), Collections.emptyList());
        assertFalse(focus.config.has("nativeWallpaperUrl"));
        assertEquals(0, lounge.config.optInt("wallpaperFavoritesIdx"));
    }

    @Test public void backupRoundTripPreservesGlobalAndUnknownSettingsAndRailOrder() throws Exception {
        JSONObject oldSettings = new JSONObject().put("modelTrim", "phev19").put("plateOn", true)
                .put("cameraCustom", new JSONArray().put(new JSONObject().put("x", 2)))
                .put("testFutureSetting", "keep");
        JSONObject keys = new JSONObject().put("h6_settings_v1", oldSettings.toString())
                .put("h6_energy_ev_unit", "kmkwh").put("h6_custom_other", "{\"prefer\":true}");
        NativeDesktopStore store = new NativeDesktopStore("", new JSONObject().put("keys", keys).toString(), "");
        assertEquals("phev19", store.options.optString("modelTrim"));
        assertEquals("kmkwh", store.options.optString("evUnit"));
        assertTrue(store.options.optBoolean("plateOn"));
        store.options.put("plateOn", false);
        store.options.put("carColor", "#aabbcc");
        store.active().cards.clear();
        store.active().cards.add("wallpaper");
        store.active().cards.add("consumption");
        store.active().name = "Test desk";

        String backup = store.backupSnapshot();
        JSONObject exportedKeys = new JSONObject(backup).optJSONObject("keys");
        JSONObject exportedSettings = new JSONObject(exportedKeys.optString("h6_settings_v1"));
        assertEquals("keep", exportedSettings.optString("testFutureSetting"));
        assertEquals("#aabbcc", exportedSettings.optString("carColor"));
        assertFalse(exportedSettings.optBoolean("plateOn", true));

        NativeDesktopStore restored = new NativeDesktopStore("", backup, "");
        assertEquals("Test desk", restored.active().name);
        assertEquals(java.util.Arrays.asList("wallpaper", "consumption"), restored.active().cards);
        assertEquals("keep", restored.options.optString("testFutureSetting"));
        assertEquals("#aabbcc", restored.options.optString("carColor"));
        assertEquals("kmkwh", restored.options.optString("evUnit"));
        assertEquals(2, restored.options.optJSONArray("cameraCustom").optJSONObject(0).optInt("x"));
        assertFalse(restored.options.optBoolean("plateOn", true));
        assertEquals("{\"prefer\":true}", restored.legacyKeys.optString("h6_custom_other"));
    }
}
