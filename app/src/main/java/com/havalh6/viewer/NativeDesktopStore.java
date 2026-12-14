package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/** Desktop snapshots, the shared widget catalog and collision rules. */
final class NativeDesktopStore {
    static final String KEY = "h6_desktops_v1";
    static final String SETTINGS_KEY = "h6_settings_v1";
    static final int COLUMNS = 6;
    static final int ROWS = 2;
    static final int MAX_DESKTOPS = 6;
    // Every saved desktop id must also be selectable in the rail's destination menu.
    private static final String DESKTOP_ID = "[A-Za-z0-9_-]{1,80}";
    private static final Pattern CARD_ACTION = Pattern.compile(
            "cardAction:[A-Za-z0-9_]{1,32}:(popup|new|desktop:" + DESKTOP_ID + ")");

    static boolean isCardActionCommand(String command) {
        return command != null && CARD_ACTION.matcher(command).matches();
    }

    private static final int VERSION = 5;
    private static final String[] THEMES = {"dark", "light", "auto"};
    private static final String[] FILLS = {"car", "mixed", "wallpaper"};
    private static final String[] WALLPAPER_SOURCES = {"bing", "curated", "favorites", "web", "file"};
    private static final List<String> DEFAULT_RAIL = Arrays.asList("clock", "status", "range", "media");
    private static final String[] APPEARANCE = {
            "widgetThemeMode", "accentKey", "accentColor", "accentDark", "accentLight",
            "dynamicColorSport", "dynamicColorEco", "centerFill", "powertrainOn",
            "wallpaperSource", "wallpaperAuto", "wallpaperIdx", "wallpaperCuratedIdx",
            "wallpaperFavoritesIdx", "wallpaperWebUrl", "wallpaperWebTitle", "wallpaperWebCredit",
            "wallpaperWebSourcePage", "wallpaperCustomUrl", "nativeWallpaperUrl", "nativeWallpaperBingUrl",
            "nativeWallpaperCuratedUrl", "nativeWallpaperFavoritesUrl", "nativeWallpaperFileUrl", "nativeXray"
    };

    static final class Size {
        final int w;
        final int h;

        Size(int w, int h) {
            this.w = w;
            this.h = h;
        }

        String label() {
            return w + " × " + h;
        }
    }

    static final class Kind {
        final String id;
        final String name;
        final List<Size> sizes;

        Kind(String id, String name, Size... sizes) {
            this.id = id;
            this.name = name;
            this.sizes = Collections.unmodifiableList(Arrays.asList(sizes));
        }
    }

    static final class Card {
        final String id;
        final String name;
        final String action;
        final String iconAction;
        final String longAction;
        final String workspace;

        Card(String id, String name, String action, String iconAction, String longAction, String workspace) {
            this.id = id;
            this.name = name;
            this.action = action;
            this.iconAction = iconAction;
            this.longAction = longAction;
            this.workspace = workspace;
        }
    }

    private static final Size ONE = new Size(1, 1);
    private static final Size WIDE = new Size(2, 1);
    private static final Size TALL = new Size(1, 2);
    static final Size SQUARE = new Size(2, 2);
    private static final Size THREE = new Size(3, 1);
    private static final Size LARGE = new Size(3, 2);
    private static final Size CONSUMPTION_WORKSPACE = new Size(4, 2);
    static final Map<String, Kind> WIDGETS = widgets();
    static final Map<String, Card> CARDS = cards();
    static final String[][] ACCENTS = {
            {"cyan", "Ciano", "#2aa7b7", "#029eb6"},
            {"mint", "Menta", "#66dfb1", "#02cf9c"},
            {"amber", "Âmbar", "#f0bd65", "#e29208"},
            {"coral", "Coral", "#f75a3b", "#f52d05"},
            {"violet", "Violeta", "#a99aff", "#6351d4"},
            {"ice", "Azul gelo", "#9ac8ff", "#3c92fb"},
            {"slate", "Cinza", "#86909c", "#737d87"},
            {"mono", "Monocromático", "#dedee3", "#494a4b"}
    };

    private static Map<String, Kind> widgets() {
        Map<String, Kind> catalog = new LinkedHashMap<>();
        for (Kind kind : Arrays.asList(
                new Kind("profile", "Perfil", ONE, WIDE, SQUARE, THREE, LARGE),
                new Kind("clock", "Relógio", ONE, WIDE, TALL, SQUARE),
                new Kind("navigation", "Navegação", ONE, WIDE),
                new Kind("media", "Mídia", ONE, TALL, WIDE, SQUARE, THREE, LARGE),
                new Kind("driving", "Condução", ONE, TALL, WIDE, SQUARE, THREE, LARGE),
                new Kind("status", "Status", ONE, WIDE, SQUARE, THREE, LARGE),
                new Kind("range", "Autonomia", ONE, WIDE, SQUARE, THREE, LARGE),
                new Kind("power", "Energia", ONE, TALL, WIDE, THREE, SQUARE, LARGE),
                new Kind("graphs", "Gráficos", ONE, WIDE, THREE, SQUARE, LARGE),
                new Kind("climate", "Climatização", ONE, WIDE, SQUARE, THREE),
                new Kind("consumption", "Consumo", ONE, TALL, WIDE, SQUARE, THREE, LARGE, CONSUMPTION_WORKSPACE))) {
            catalog.put(kind.id, kind);
        }
        return Collections.unmodifiableMap(catalog);
    }

    private static Map<String, Card> cards() {
        Map<String, Card> catalog = new LinkedHashMap<>();
        for (Card card : Arrays.asList(
                new Card("navigation", "Navegação", "openNavigation", "", "", ""),
                new Card("climate", "Ar condicionado", "openClimate", "", "", "climate"),
                new Card("consumption", "Consumo", "openConsumption", "", "", "consumption"),
                new Card("media", "Mídia", "openMediaApp", "", "", ""),
                new Card("range", "Autonomia", "openRange", "", "", "range"),
                new Card("power", "Fluxo de energia", "openPower", "", "", "power"),
                new Card("status", "Status do veículo", "openVehicleStatus", "", "", "status"),
                new Card("clock", "Relógio", "openClockSettings", "", "", ""),
                new Card("wallpaper", "Papel de parede", "configureWallpaper", "toggleCenterFill", "", ""),
                new Card("driveMode", "Modo de condução", "openDriving", "cycleDriveMode", "", "driving"),
                new Card("powerMode", "Modo de energia", "openDriving", "cyclePowerMode", "", "driving"),
                new Card("regen", "Recuperação de energia", "openDriving", "cycleRegenMode", "openDrivingOnePedal", "driving"))) {
            catalog.put(card.id, card);
        }
        return Collections.unmodifiableMap(catalog);
    }

    static final class Widget {
        final String id;
        final String type;
        final int x;
        final int y;
        final Size size;
        final JSONObject extra;

        Widget(String id, String type, int x, int y, Size size, JSONObject extra) {
            this.id = id;
            this.type = type;
            this.x = x;
            this.y = y;
            this.size = size;
            this.extra = extra == null ? new JSONObject() : extra;
        }

        Widget at(int x, int y, Size size) {
            return new Widget(id, type, x, y, size, extra);
        }

        JSONObject snapshot() {
            JSONObject json = copy(extra);
            put(json, "id", id);
            put(json, "type", type);
            put(json, "x", x);
            put(json, "y", y);
            put(json, "w", size.w);
            put(json, "h", size.h);
            return json;
        }
    }

    static final class Desktop {
        final String id;
        String name;
        final JSONObject config;
        final List<Widget> widgets;
        final List<String> cards;
        final Map<String, String> destinations;
        boolean widgetsEnabled;
        final JSONObject widgetClock;
        final JSONObject bottomClock;

        Desktop(String id, String name, JSONObject config, List<Widget> widgets, boolean widgetsEnabled,
                List<String> cards, Map<String, String> destinations, JSONObject widgetClock,
                JSONObject bottomClock) {
            this.id = id;
            this.name = name;
            this.config = config;
            this.widgets = widgets;
            this.widgetsEnabled = widgetsEnabled;
            this.cards = cards;
            this.destinations = destinations;
            this.widgetClock = widgetClock;
            this.bottomClock = bottomClock;
        }

        Widget widget(String type) {
            for (Widget widget : widgets) {
                if (widget.type.equals(type)) return widget;
            }
            return null;
        }

        String fill() {
            return config.optString("centerFill", "car");
        }

        String theme() {
            return config.optString("widgetThemeMode", "dark");
        }

        String wallpaperSource() { return config.optString("wallpaperSource", "bing"); }

        String wallpaperUrl(String source) {
            String active = source.equals(wallpaperSource()) ? config.optString("nativeWallpaperUrl") : "";
            return active.isEmpty() ? config.optString(wallpaperUrlKey(source)) : active;
        }

        void setWallpaperUrl(String source, String url) {
            set(wallpaperUrlKey(source), url);
            // This field was used by the first native version. Keep it coherent with the active source.
            if (source.equals(wallpaperSource())) set("nativeWallpaperUrl", url);
        }

        void selectWallpaperSource(String source) {
            String previous = wallpaperSource();
            if (source.equals(previous)) return;
            String url = wallpaperUrl(source);
            String previousUrl = wallpaperUrl(previous);
            if (!previousUrl.isEmpty()) set(wallpaperUrlKey(previous), previousUrl);
            set("wallpaperSource", source);
            set("nativeWallpaperUrl", url.isEmpty() ? null : url);
        }

        void useWallpaper(String source, NativeDesktopWallpaper.Entry entry, int index) {
            selectWallpaperSource(source);
            String indexKey = wallpaperIndexKey(source);
            if (indexKey != null) set(indexKey, index);
            if ("bing".equals(source)) {
                boolean daily = index == 0;
                set("wallpaperAuto", daily);
                setWallpaperUrl(source, daily ? null : entry.url);
            } else setWallpaperUrl(source, entry.url);
            if ("web".equals(source)) {
                set("wallpaperWebTitle", entry.title);
                set("wallpaperWebCredit", entry.credit);
                set("wallpaperWebSourcePage", entry.sourcePage);
            }
        }

        void set(String key, Object value) {
            put(config, key, value);
        }

        JSONObject snapshot() {
            JSONObject json = copy(config);
            put(json, "id", id);
            put(json, "name", name);
            put(json, "shellMode", "appCar");
            put(json, "bottomCards", new JSONArray(cards));
            put(json, "bottomCardLimit", cards.size());
            JSONObject actions = object(json.optJSONObject("cardActions"));
            for (Card card : CARDS.values()) {
                if (card.workspace.isEmpty() || destinations.containsKey(card.workspace)) continue;
                JSONObject action = actions.optJSONObject(card.workspace);
                if (action != null && "desktop".equals(action.optString("kind"))) {
                    put(action, "kind", "popup");
                    action.remove("desktopId");
                }
            }
            for (Map.Entry<String, String> destination : destinations.entrySet()) {
                JSONObject action = object(actions.optJSONObject(destination.getKey()));
                put(action, "kind", "desktop");
                put(action, "desktopId", destination.getValue());
                put(actions, destination.getKey(), action);
            }
            put(json, "cardActions", actions);
            put(json, "widgetClock", widgetClock);
            put(json, "bottomClock", bottomClock);
            JSONArray items = new JSONArray();
            for (Widget widget : widgets) items.put(widget.snapshot());
            put(json, "widgetLayout", layout(items, widgetsEnabled && !widgets.isEmpty()));
            return json;
        }
    }

    private static final String[] WEB_PANEL_KEYS = {"h6_range_unit", "h6_range_source_mode", "h6_range_card_style",
                "h6_energy_fuel_basis", "h6_energy_chart_span", "h6_energy_chart_density",
                "h6_energy_halts", "h6_energy_prices"};

    final List<Desktop> desktops = new ArrayList<>();
    final JSONObject options;
    final JSONObject legacyKeys;
    private final Map<String, String> initialBingRotation = new LinkedHashMap<>();
    int index;

    NativeDesktopStore(String nativeValue, String backup, String legacyWidgets) {
        JSONObject backupRoot = parse(backup);
        JSONObject backedUpKeys = object(backupRoot.optJSONObject("keys"));
        JSONObject root = parse(nativeValue);
        legacyKeys = object(root.optJSONObject("legacyKeys"));
        if (legacyKeys.length() == 0) {
            copyKeys(backedUpKeys, legacyKeys);
        }
        boolean local = validStore(root);
        if (!local) root = parse(legacyKeys.optString(KEY, backedUpKeys.optString(KEY, "")));
        options = parse(legacyKeys.optString(SETTINGS_KEY, ""));
        JSONObject nativeOptions = root.optJSONObject("nativeOptions");
        // Web panel controls update individual keys without rewriting the embedded layout.
        // A local snapshot, however, can contain native edits newer than those keys.
        if (!local && nativeOptions != null) copyKeys(nativeOptions, options);
        if (!local) {
            for (String key : WEB_PANEL_KEYS) {
                if (options.has(key) && legacyKeys.has(key)) put(options, key, legacyKeys.optString(key));
            }
        }
        JSONObject tire = parse(legacyKeys.optString("h6_tire_display_v1", ""));
        if (tire.has("pressure")) put(options, "tirePressureUnit", tire.optString("pressure"));
        if (tire.has("temperature")) put(options, "tireTemperatureUnit", tire.optString("temperature"));
        if (legacyKeys.has("h6_energy_fuel_unit")) put(options, "fuelUnit", legacyKeys.optString("h6_energy_fuel_unit"));
        if (legacyKeys.has("h6_energy_ev_unit")) put(options, "evUnit", legacyKeys.optString("h6_energy_ev_unit"));
        if (nativeOptions == null) {
            restoreLegacySetup();
            restoreLegacyAppearanceAliases();
        } else if (local) copyKeys(nativeOptions, options);
        // The WebView saves the original body material as explicit null.
        if (options.opt("carColor") == JSONObject.NULL) put(options, "carColor", NativeAppearance.STOCK);
        if (validStore(root)) {
            JSONArray palette = parseArray(legacyKeys.optString("h6_custom_accents_v1", ""));
            JSONArray saved = root.optJSONArray("desktops");
            int savedIndex = root.optInt("activeIndex", 0);
            for (int i = 0; i < saved.length() && desktops.size() < MAX_DESKTOPS; i++) {
                JSONObject value = saved.optJSONObject(i);
                if (value == null) continue;
                if (nativeOptions == null) {
                    // Web starts each desktop from the global settings before applying valid overrides.
                    inheritLegacyOption(value, "widgetThemeMode", THEMES);
                    inheritLegacyOption(value, "centerFill", FILLS);
                    inheritLegacyOption(value, "wallpaperSource", WALLPAPER_SOURCES);
                }
                applyPalette(value, palette);
                pinLegacyBingSelection(value);
                Desktop desk = normalize(value, "Desktop " + (i + 1));
                if (find(desk.id) >= 0) {
                    put(value, "id", newId("desk"));
                    desk = normalize(value, "Desktop " + (i + 1));
                }
                if (root.optInt("version") < 4) {
                    if (!desk.cards.contains("clock")) desk.cards.add(0, "clock");
                    desk.set("dockMode", "cards");
                }
                if (i <= savedIndex) index = desktops.size();
                desktops.add(desk);
            }
        }
        if (desktops.isEmpty()) {
            JSONObject oldWidgets = parse(legacyWidgets);
            if (!hasWidgetBoards(oldWidgets)) {
                oldWidgets = parse(legacyKeys.optString("h6_widgets", backedUpKeys.optString("h6_widgets", "")));
            }
            if (hasWidgetBoards(oldWidgets)) {
                JSONObject drive = new JSONObject();
                put(drive, "id", "desk-drive");
                put(drive, "name", "Condução");
                for (String key : APPEARANCE) if (options.has(key)) put(drive, key, options.opt(key));
                for (String key : Arrays.asList("dockMode", "clockFace", "clockStyle", "clockFormat", "clockHourFormat",
                        "widgetClock", "bottomClock", "bottomCards", "cardActions", "cardFocus", "cameras", "camera", "shellMode")) {
                    if (options.has(key)) put(drive, key, options.opt(key));
                }
                put(drive, "widgetLayout", oldWidgets);
                applyPalette(drive, parseArray(legacyKeys.optString("h6_custom_accents_v1", "")));
                pinLegacyBingSelection(drive);
                desktops.add(normalize(drive, "Condução"));

                // Legacy widget installs share the saved appearance and global camera.
                // Only Condução inherits the old board. The others start with media.
                JSONObject focus = copy(drive);
                put(focus, "id", "desk-focus");
                put(focus, "name", "Focus");
                put(focus, "accentKey", "mint");
                put(focus, "widgetLayout", defaultLayout());
                desktops.add(normalize(focus, "Focus"));

                JSONObject lounge = copy(focus);
                put(lounge, "id", "desk-lounge");
                put(lounge, "name", "Lounge");
                put(lounge, "centerFill", "wallpaper");
                put(lounge, "widgetThemeMode", "auto");
                put(lounge, "accentKey", "violet");
                desktops.add(normalize(lounge, "Lounge"));
            } else {
                seed();
            }
        }
    }

    private static boolean hasWidgetBoards(JSONObject layout) {
        return layout.optJSONObject("appCar") != null || layout.optJSONObject("triple") != null;
    }

    private void inheritLegacyOption(JSONObject desktop, String key, String[] allowed) {
        String fallback = pick(options.optString(key), "", allowed);
        if (!fallback.isEmpty() && pick(desktop.optString(key), "", allowed).isEmpty()) {
            put(desktop, key, fallback);
        }
    }

    private void restoreLegacyAppearanceAliases() {
        String variant = options.optString("modelVariant");
        if (options.optString("modelTrim", "").isEmpty() && ("gt".equals(variant) || "hev".equals(variant))) {
            put(options, "modelTrim", variant);
        }
        String oldTheme = options.optString("widgetTheme");
        if (pick(options.optString("widgetThemeMode"), "", THEMES).isEmpty()
                && ("dark".equals(oldTheme) || "light".equals(oldTheme))) {
            put(options, "widgetThemeMode", oldTheme);
        }
    }

    private void pinLegacyBingSelection(JSONObject desktop) {
        boolean current = "bing".equals(desktop.optString("wallpaperSource", "bing"));
        if (desktop.optBoolean("wallpaperAuto", true) || !desktop.optString(wallpaperUrlKey("bing")).isEmpty()
                || current && !desktop.optString("nativeWallpaperUrl").isEmpty()) return;
        JSONArray entries = options.optJSONArray("wallpaperEntries");
        if (entries == null || entries.length() == 0) return;
        JSONObject entry = entries.optJSONObject(clamp(desktop.optInt("wallpaperIdx"), 0, entries.length() - 1));
        if (entry == null) return;
        String url = entry.optString("url");
        if (url.startsWith("https://www.bing.com/") || url.startsWith("https://bing.com/")) {
            put(desktop, wallpaperUrlKey("bing"), url);
            if (current) put(desktop, "nativeWallpaperUrl", url);
        }
    }

    private void restoreLegacySetup() {
        boolean markedComplete = "1".equals(legacyKeys.optString("h6_setup_completed"))
                || "1".equals(legacyKeys.optString("h6_first_run_completed"));
        if (!markedComplete && !options.optBoolean("setupCompleted", false)) return;
        if (!markedComplete) put(legacyKeys, "h6_setup_completed", "1");
        // Completed WebView installations predating this option had a plain
        // bumper. Fresh setups and native snapshots keep their own defaults.
        if (!(options.opt("plateOn") instanceof Boolean)) put(options, "plateOn", false);
    }

    void restorePosition(int position) {
        if (position >= 0 && position < desktops.size()) index = position;
    }

    Desktop active() {
        return desktops.get(index);
    }

    void awaitInitialBingRotation() {
        if (!options.optBoolean("wallpaperRandomBing", false)) return;
        for (Desktop desktop : desktops) {
            if (usesBing(desktop)) initialBingRotation.put(desktop.id, bingSelection(desktop));
        }
    }

    void cancelInitialBingRotation(Desktop desktop) {
        initialBingRotation.remove(desktop.id);
    }

    void applyInitialBingRotation(List<NativeDesktopWallpaper.Entry> entries) {
        if (initialBingRotation.isEmpty() || entries.isEmpty()) return;
        if (options.optBoolean("wallpaperRandomBing", false)) {
            for (Desktop desktop : desktops) {
                if (!usesBing(desktop) || !bingSelection(desktop).equals(initialBingRotation.get(desktop.id))) continue;
                int chosen = ThreadLocalRandom.current().nextInt(entries.size());
                desktop.set("wallpaperIdx", chosen);
                desktop.setWallpaperUrl("bing", entries.get(chosen).url);
                desktop.set("wallpaperAuto", false);
            }
        }
        initialBingRotation.clear();
    }

    private static boolean usesBing(Desktop desktop) {
        return "bing".equals(desktop.config.optString("wallpaperSource", "bing"));
    }

    private static String bingSelection(Desktop desktop) {
        JSONObject config = desktop.config;
        return config.optInt("wallpaperIdx", 0) + "|" + config.optBoolean("wallpaperAuto", true)
                + "|" + desktop.wallpaperUrl("bing");
    }

    int wrap(int value) {
        int result = value % desktops.size();
        return result < 0 ? result + desktops.size() : result;
    }

    int find(String id) {
        for (int i = 0; i < desktops.size(); i++) {
            if (desktops.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    boolean add(boolean start) {
        if (desktops.size() >= MAX_DESKTOPS) return false;
        String active = active().id;
        Desktop desktop = derived(active(), "Desktop " + (desktops.size() + 1), defaultLayout());
        desktops.add(start ? 0 : desktops.size(), desktop);
        index = find(active);
        return true;
    }

    boolean duplicate(int i) {
        if (desktops.size() >= MAX_DESKTOPS || i < 0 || i >= desktops.size()) return false;
        String active = active().id;
        Desktop src = desktops.get(i);
        Desktop desktop = derived(src, src.name + " cópia", null);
        desktops.add(i + 1, desktop);
        index = find(active);
        return true;
    }

    int addWorkspace(String type) {
        if (desktops.size() >= MAX_DESKTOPS || !WIDGETS.containsKey(type)) return -1;
        Desktop src = active();
        Widget widget = new Widget(newId("w"), type, 0, 0, SQUARE, null);
        Desktop desktop = derived(src, WIDGETS.get(type).name, layout(new JSONArray().put(widget.snapshot()), true));
        desktops.add(desktop);
        src.destinations.put(type, desktop.id);
        return desktops.size() - 1;
    }

    boolean move(int from, int to) {
        if (from < 0 || to < 0 || from >= desktops.size() || to >= desktops.size() || from == to) return false;
        String active = active().id;
        desktops.add(to, desktops.remove(from));
        index = find(active);
        return true;
    }

    boolean remove(int i) {
        if (desktops.size() <= 1 || i < 0 || i >= desktops.size()) return false;
        String active = active().id;
        String removed = desktops.remove(i).id;
        int at = find(active);
        index = at >= 0 ? at : Math.min(i, desktops.size() - 1);
        for (Desktop desktop : desktops) desktop.destinations.values().removeAll(Collections.singleton(removed));
        return true;
    }

    void applyAppearance() {
        Desktop source = active();
        for (Desktop d : desktops) {
            if (d == source) continue;
            for (String key : APPEARANCE) d.set(key, source.config.opt(key));
        }
    }

    void preserveFavoriteSelections(List<NativeDesktopWallpaper.Entry> before, List<NativeDesktopWallpaper.Entry> after) {
        if (before.isEmpty()) return;
        for (Desktop desktop : desktops) {
            JSONObject config = desktop.config;
            if (!"favorites".equals(desktop.wallpaperSource()) && !config.has("wallpaperFavoritesIdx")) continue;
            int previous = NativeDesktopWallpaper.indexOfUrl(before, desktop.wallpaperUrl("favorites"));
            if (previous < 0) previous = clamp(config.optInt("wallpaperFavoritesIdx"), 0, before.size() - 1);
            int selected = NativeDesktopWallpaper.indexOfUrl(after, before.get(previous).url);
            if (selected < 0) selected = Math.min(previous, after.size() - 1);
            desktop.set("wallpaperFavoritesIdx", Math.max(0, selected));
            desktop.setWallpaperUrl("favorites", selected < 0 ? null : after.get(selected).url);
        }
    }

    static String wallpaperIndexKey(String source) {
        switch (source) {
            case "bing": return "wallpaperIdx";
            case "curated": return "wallpaperCuratedIdx";
            case "favorites": return "wallpaperFavoritesIdx";
            default: return null;
        }
    }

    private static String wallpaperUrlKey(String source) {
        switch (source) {
            case "bing": return "nativeWallpaperBingUrl";
            case "curated": return "nativeWallpaperCuratedUrl";
            case "favorites": return "nativeWallpaperFavoritesUrl";
            case "file": return "nativeWallpaperFileUrl";
            default: return "wallpaperWebUrl";
        }
    }

    JSONArray customAccents() {
        return parseArray(legacyKeys.optString("h6_custom_accents_v1", ""));
    }

    void updateCustomAccent(int slot, String dark, String light) {
        if (slot < 0 || slot >= 4) return;
        String key = "custom-" + slot;
        boolean configured = validColor(dark) && validColor(light);
        JSONArray colors = customAccents();
        JSONObject slotValue = new JSONObject();
        put(slotValue, "key", key);
        put(slotValue, "dark", configured ? dark : "");
        put(slotValue, "light", configured ? light : "");
        try {
            colors.put(slot, slotValue);
        } catch (JSONException ignored) {
            return;
        }
        put(legacyKeys, "h6_custom_accents_v1", colors.toString());
        String[] accent = configured ? new String[]{key, "Personalizada", dark, light} : ACCENTS[0];
        for (Desktop d : desktops) {
            if (key.equals(d.config.optString("accentKey")) || configured && d == active()) setAccent(d.config, accent);
        }
    }

    JSONObject snapshot() {
        JSONObject root = new JSONObject();
        put(root, "version", VERSION);
        put(root, "activeIndex", index);
        JSONArray items = new JSONArray();
        for (Desktop desktop : desktops) items.put(desktop.snapshot());
        put(root, "desktops", items);
        put(root, "nativeOptions", options);
        return root;
    }

    String nativeSnapshot() {
        JSONObject root = snapshot();
        put(root, "legacyKeys", legacyKeys);
        return root.toString();
    }

    static boolean hasLegacySettings(String snapshot) {
        return object(parse(snapshot).optJSONObject("keys")).opt(SETTINGS_KEY) instanceof String;
    }

    /** Match the web startup restore: the shared keys can fill a partial WebView store. */
    static String restoreLegacyBackup(String local, String shared) {
        JSONObject localKeys = object(parse(local).optJSONObject("keys"));
        if (localKeys.opt(SETTINGS_KEY) instanceof String) return "";
        JSONObject backup = parse(shared);
        JSONObject sharedKeys = backup.optJSONObject("keys");
        if (sharedKeys == null || sharedKeys.length() == 0) return "";
        copyKeys(sharedKeys, localKeys);
        put(backup, "keys", localKeys);
        return backup.toString();
    }

    String backupSnapshot() {
        put(legacyKeys, KEY, snapshot().toString());
        // Keep native sentinels in the desktop snapshot. The WebView treats
        // "stock" as a literal color or catalog ID and uses null for both defaults.
        JSONObject settings = options;
        boolean stockPaint = NativeAppearance.STOCK.equals(options.opt("carColor"));
        boolean stockWheel = "stock".equals(options.opt("selectedCatalogKey"));
        if (stockPaint || stockWheel) {
            settings = new JSONObject();
            copyKeys(options, settings);
            if (stockPaint) put(settings, "carColor", JSONObject.NULL);
            if (stockWheel) put(settings, "selectedCatalogKey", JSONObject.NULL);
        }
        put(legacyKeys, SETTINGS_KEY, settings.toString());
        // The WebView reads range and consumption preferences directly from localStorage.
        for (String key : WEB_PANEL_KEYS) {
            if (options.has(key)) put(legacyKeys, key, options.optString(key));
        }
        if (options.has("fuelUnit")) put(legacyKeys, "h6_energy_fuel_unit", options.optString("fuelUnit"));
        if (options.has("evUnit")) put(legacyKeys, "h6_energy_ev_unit", options.optString("evUnit"));
        if (options.has("tirePressureUnit") || options.has("tireTemperatureUnit")) {
            JSONObject tire = parse(legacyKeys.optString("h6_tire_display_v1", ""));
            put(tire, "pressure", options.optString("tirePressureUnit", "bar"));
            put(tire, "temperature", options.optString("tireTemperatureUnit", "c"));
            put(legacyKeys, "h6_tire_display_v1", tire.toString());
        }
        JSONObject root = new JSONObject();
        put(root, "v", 1);
        put(root, "savedAt", System.currentTimeMillis());
        put(root, "keys", legacyKeys);
        return root.toString();
    }

    static boolean fits(List<Widget> placed, int x, int y, Size size, Widget ignore) {
        if (x < 0 || y < 0 || x + size.w > COLUMNS || y + size.h > ROWS) return false;
        for (Widget p : placed) {
            if (p == ignore) continue;
            if (x < p.x + p.size.w && x + size.w > p.x && y < p.y + p.size.h && y + size.h > p.y) return false;
        }
        return true;
    }

    static int[] freeSpot(List<Widget> placed, Size size) {
        for (int x = 0; x <= COLUMNS - size.w; x++) {
            for (int y = 0; y <= ROWS - size.h; y++) {
                if (fits(placed, x, y, size, null)) return new int[]{x, y};
            }
        }
        return null;
    }

    static Size closestSize(List<Size> allowed, int requestedW, int requestedH) {
        Size best = null;
        int area = -1;
        int delta = Integer.MAX_VALUE;
        for (Size candidate : allowed) {
            if (candidate.w > requestedW || candidate.h > requestedH) continue;
            int nextArea = candidate.w * candidate.h;
            int nextDelta = requestedW - candidate.w + requestedH - candidate.h;
            if (nextArea > area || (nextArea == area && nextDelta < delta)) {
                best = candidate;
                area = nextArea;
                delta = nextDelta;
            }
        }
        return best != null ? best : allowed.get(0);
    }

    /** Rightmost free contiguous run. A packed board frames on the whole panel. */
    static int[] carColumns(List<Widget> widgets) {
        int mask = 0;
        for (Widget widget : widgets) {
            int flags = (1 << widget.size.w) - 1;
            mask |= flags << widget.x;
        }
        int end = COLUMNS;
        while (end > 0 && (mask & (1 << (end - 1))) != 0) end--;
        if (end == 0) return new int[]{0, COLUMNS};
        int start = end;
        while (start > 0 && (mask & (1 << (start - 1))) == 0) start--;
        return new int[]{start, end};
    }

    static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    static String newId(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    static JSONObject parse(String raw) {
        try {
            return raw == null || raw.isEmpty() ? new JSONObject() : new JSONObject(raw);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    static JSONObject copy(JSONObject source) {
        JSONObject result = (JSONObject) copyValue(source);
        return result == null ? new JSONObject() : result;
    }

    // Layouts mostly contain strings, flags, small integers and nested containers.
    // Keep the JSON round trip for values that change type during serialization.
    private static Object copyValue(Object value) {
        if (value instanceof String || value instanceof Boolean || value instanceof Integer
                || value == JSONObject.NULL) return value;
        if (value instanceof JSONObject) {
            JSONObject input = (JSONObject) value;
            JSONObject result = new JSONObject();
            for (java.util.Iterator<String> it = input.keys(); it.hasNext(); ) {
                String key = it.next();
                Object item = copyValue(input.opt(key));
                if (item == null) {
                    // Normalize just this object (for example, a camera pose).
                    String raw = input.toString();
                    return raw == null ? null : parse(raw);
                }
                put(result, key, item);
            }
            return result;
        }
        if (!(value instanceof JSONArray)) return null;
        JSONArray input = (JSONArray) value;
        JSONArray result = new JSONArray();
        for (int i = 0; i < input.length(); i++) {
            Object item = copyValue(input.opt(i));
            if (item == null) return null;
            result.put(item);
        }
        return result;
    }

    static JSONObject object(JSONObject source) {
        return source == null ? new JSONObject() : source;
    }

    static void put(JSONObject json, String key, Object value) {
        try {
            json.put(key, value);
        } catch (JSONException e) {
            throw new IllegalArgumentException("Invalid desktop preference " + key, e);
        }
    }

    static String pick(String value, String fallback, String... allowed) {
        for (String option : allowed) if (option.equals(value)) return value;
        return fallback;
    }

    private static void copyKeys(JSONObject from, JSONObject to) {
        for (java.util.Iterator<String> keys = from.keys(); keys.hasNext(); ) {
            String key = keys.next();
            put(to, key, from.opt(key));
        }
    }

    private static boolean validStore(JSONObject config) {
        return config.optInt("version") >= 1 && config.optInt("version") <= VERSION
                && config.optJSONArray("desktops") != null;
    }

    private static Desktop derived(Desktop source, String name, JSONObject layout) {
        JSONObject json = source.snapshot();
        put(json, "id", newId("desk"));
        put(json, "name", name);
        if (layout != null) put(json, "widgetLayout", layout);
        return normalize(json, name);
    }

    private static Desktop normalize(JSONObject value, String fallback) {
        JSONObject config = copy(value);
        String id = value.optString("id", "");
        if (!id.matches(DESKTOP_ID)) id = newId("desk");
        String name = cleanName(value.optString("name"), fallback);
        put(config, "centerFill", pick(value.optString("centerFill"), "car", FILLS));
        put(config, "wallpaperSource", pick(value.optString("wallpaperSource"), "bing", WALLPAPER_SOURCES));
        put(config, "widgetThemeMode", pick(value.optString("widgetThemeMode"), "dark", THEMES));
        put(config, "dockMode", pick(value.optString("dockMode"), "cards", "cards", "launcher"));
        boolean xray = value.optBoolean("powertrainOn");
        put(config, "nativeXray", value.optBoolean("nativeXray", xray));
        if ("triple".equals(value.optString("shellMode"))) {
            JSONObject savedCameras = value.optJSONObject("cameras");
            JSONObject modes = savedCameras == null ? value : savedCameras;
            JSONObject previous = modes.optJSONObject("triple");
            // A partial triple entry must not overwrite a usable single-board view.
            if (previous != null && (NativeCameraSettings.usable(previous)
                    || !NativeCameraSettings.usable(modes.optJSONObject("appCar")))) {
                JSONObject cameras = copy(savedCameras);
                put(cameras, "appCar", previous);
                put(config, "cameras", cameras);
            }
        }
        String accentKey = value.optString("accentKey");
        String[] known = null;
        for (String[] accent : ACCENTS) if (accent[0].equals(accentKey)) known = accent;
        if (known != null) setAccent(config, known);
        else if (!validColor(value.optString("accentDark")) || !validColor(value.optString("accentLight"))) {
            String single = value.optString("accentColor");
            if (validColor(single)) {
                String[] pair = accentPair(single);
                setAccent(config, new String[]{accentKey.isEmpty() ? "custom" : accentKey, "Personalizada", pair[0], pair[1]});
            } else setAccent(config, ACCENTS[0]);
        }

        List<String> cards = new ArrayList<>();
        JSONArray cardIds = value.optJSONArray("bottomCards");
        if (cardIds == null) cards.addAll(DEFAULT_RAIL);
        else for (int i = 0; i < cardIds.length(); i++) {
            String card = cardIds.optString(i);
            if ("tires".equals(card)) card = "status";
            if ("desktops".equals(card)) card = "wallpaper";
            if (CARDS.containsKey(card) && !cards.contains(card)) cards.add(card);
        }

        if (cards.isEmpty()) cards.addAll(DEFAULT_RAIL);

        Map<String, String> destinations = new LinkedHashMap<>();
        JSONObject actions = object(value.optJSONObject("cardActions"));
        for (Card card : CARDS.values()) {
            if (card.workspace.isEmpty()) continue;
            JSONObject action = actions.optJSONObject(card.workspace);
            if (action != null && "desktop".equals(action.optString("kind"))) {
                destinations.put(card.workspace, action.optString("desktopId"));
            }
        }

        JSONObject savedLayout = value.optJSONObject("widgetLayout");
        if (savedLayout == null && value.opt("widgetLayout") instanceof String) {
            savedLayout = parse(value.optString("widgetLayout"));
        }
        if (savedLayout == null || (!savedLayout.has("appCar") && !savedLayout.has("triple"))) {
            savedLayout = defaultLayout();
        }
        JSONObject appLeft = object(object(savedLayout.optJSONObject("appCar")).optJSONObject("left"));
        List<Widget> widgets = new ArrayList<>();
        boolean enabled;
        if (savedLayout.optInt("version") == 2 && savedLayout.has("appCar")) {
            takeWidgets(widgets, appLeft.optJSONArray("items"), 0);
            enabled = "widgets".equals(appLeft.optString("use", "widgets"));
        } else {
            JSONObject triple = object(savedLayout.optJSONObject("triple"));
            String source = value.optString("shellMode");
            JSONArray appItems = appLeft.optJSONArray("items");
            if ("appCar".equals(source) || (!"triple".equals(source) && appItems != null && appItems.length() > 0)) {
                takeWidgets(widgets, appItems, 0);
            } else {
                takeWidgets(widgets, object(triple.optJSONObject("left")).optJSONArray("items"), 0);
                JSONArray right = object(triple.optJSONObject("right")).optJSONArray("items");
                int span = 2;
                if (right != null) for (int i = 0; i < right.length(); i++) {
                    JSONObject item = right.optJSONObject(i);
                    if (item != null) {
                        int rightEdge = clamp(item.optInt("x"), 0, COLUMNS) + clamp(item.optInt("w", 1), 1, COLUMNS);
                        span = Math.max(span, rightEdge);
                    }
                }
                takeWidgets(widgets, right, Math.max(0, COLUMNS - span));
            }
            enabled = !widgets.isEmpty();
        }
        // Older 'app' boards have no visible widgets. Preserve their placement
        // in the snapshot while allowing users to toggle the board back on.
        JSONObject widgetClock = clock(value, false);
        JSONObject bottomClock = clock(value, true);
        return new Desktop(id, name, config, widgets, enabled, cards, destinations, widgetClock, bottomClock);
    }

    static String cleanName(String name, String fallback) {
        String effective = name == null ? "" : name.trim();
        if (effective.isEmpty()) effective = fallback;
        return effective.substring(0, Math.min(24, effective.length()));
    }

    static void setAccent(JSONObject config, String[] accent) {
        put(config, "accentKey", accent[0]);
        put(config, "accentColor", "light".equals(config.optString("widgetThemeMode")) ? accent[3] : accent[2]);
        put(config, "accentDark", accent[2]);
        put(config, "accentLight", accent[3]);
    }

    static JSONArray parseArray(String raw) {
        try {
            return new JSONArray(raw);
        } catch (JSONException error) {
            return new JSONArray();
        }
    }

    static boolean validColor(String hex) {
        return hex != null && hex.matches("#[0-9a-fA-F]{6}");
    }

    private static void applyPalette(JSONObject d, JSONArray palette) {
        String key = d.optString("accentKey");
        if (!key.matches("custom-[0-3]")) return;
        JSONObject slot = palette.optJSONObject(key.charAt(7) - '0');
        if (slot == null) return;
        String dark = slot.optString("dark");
        String light = slot.optString("light");
        if (validColor(dark) && validColor(light)) {
            setAccent(d, new String[]{key, "Personalizada", dark, light});
        }
    }

    boolean lightTheme(String theme, String fill, boolean night, Boolean wallpaperBright) {
        if ("light".equals(theme)) return true;
        if ("dark".equals(theme)) return false;
        if (!"wallpaper".equals(fill)) return night;
        if (wallpaperBright != null) return !wallpaperBright;
        int background = NativeAppearance.background(options.optString(night ? "nightBg" : "dayBg"), night);
        return NativeAppearance.luminance(background) < .45;
    }

    static int readableAccent(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255;
        double base = luminance(r, g, b);
        if (base >= .12) return rgb;
        double target = .45 - base * 2;
        int outR = r, outG = g, outB = b;
        for (int i = 1; i <= 20 && luminance(outR, outG, outB) < target; i++) {
            outR = (int) Math.round(r + (255 - r) * i / 20d);
            outG = (int) Math.round(g + (255 - g) * i / 20d);
            outB = (int) Math.round(b + (255 - b) * i / 20d);
        }
        return rgb & 0xff000000 | outR << 16 | outG << 8 | outB;
    }

    private static double luminance(int r, int g, int b) {
        return .2126 * linearLight(r) + .7152 * linearLight(g) + .0722 * linearLight(b);
    }

    private static double linearLight(int channel) {
        double x = channel / 255d;
        return x <= .04045 ? x / 12.92 : Math.pow((x + .055) / 1.055, 2.4);
    }

    static String[] accentPair(String hex) {
        int rgb = Integer.parseInt(hex.substring(1), 16);
        double r = (rgb >> 16 & 255) / 255d, g = (rgb >> 8 & 255) / 255d, b = (rgb & 255) / 255d;
        double max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        double light = (max + min) * .5;
        double delta = max - min;
        double hue = 0;
        double saturation = 0;
        if (delta > 0) {
            saturation = light > .5 ? delta / (2 - max - min) : delta / (max + min);
            if (max == r) hue = ((g - b) / delta + (g < b ? 6 : 0)) / 6;
            else if (max == g) hue = ((b - r) / delta + 2) / 6;
            else hue = ((r - g) / delta + 4) / 6;
        }
        if (saturation < .12) return new String[]{hsl(hue, .05, .88), hsl(hue, .05, .18)};
        double darkL = Math.max(.58, Math.min(.74, light >= .5 ? light : light + .25));
        double lightL = Math.max(.26, Math.min(.38, light <= .45 ? light : light - .28));
        return new String[]{hsl(hue, Math.max(.65, saturation), darkL),
                hsl(hue, Math.max(.7, Math.min(1, saturation * 1.1)), lightL)};
    }

    private static String hsl(double h, double s, double l) {
        double q = l < .5 ? l * (1 + s) : l + s - l * s;
        double p = 2 * l - q;
        return String.format(Locale.ROOT, "#%02x%02x%02x",
                hueComponent(p, q, h + 1d / 3), hueComponent(p, q, h), hueComponent(p, q, h - 1d / 3));
    }

    private static int hueComponent(double p, double q, double hue) {
        if (hue < 0) hue++;
        if (hue > 1) hue--;
        double c;
        if (hue < 1d / 6) c = p + (q - p) * 6 * hue;
        else if (hue < .5) c = q;
        else if (hue < 2d / 3) c = p + (q - p) * (2d / 3 - hue) * 6;
        else c = p;
        return (int) Math.round(Math.max(0, Math.min(255, c * 255)));
    }

    private static JSONObject clock(JSONObject source, boolean rail) {
        String key = rail ? "bottomClock" : "widgetClock";
        String faceKey = rail ? "face" : "style";
        JSONObject result = copy(source.optJSONObject(key));
        put(result, "version", rail ? 2 : 1);
        String style = result.optString(faceKey);
        if (style.isEmpty() && !rail) style = result.optString("clockStyle");
        if (style.isEmpty()) style = result.optString(rail ? "style" : "face");
        if (style.isEmpty()) style = source.optString(rail ? "clockFace" : "clockStyle");
        style = style.toLowerCase(Locale.ROOT);
        if ("twin".equals(style) || "atelier".equals(style)) style = "meridian";
        if ("signal".equals(style)) style = "panorama";
        if ("datebook".equals(style)) style = "date-spine";
        put(result, faceKey, pick(style, rail ? "panorama" : "meridian",
                "meridian", "panorama", "split", "date-spine"));
        String flatFormat = source.optString("clockFormat");
        String oldFormat = source.optString("clockHourFormat", "12h".equals(flatFormat) ? "12" : "24h".equals(flatFormat) ? "24" : "system");
        String format = result.optString("hourFormat");
        if (format.isEmpty()) format = result.optString("format", oldFormat);
        format = format.toLowerCase(Locale.ROOT);
        if ("24h".equals(format) || "12h".equals(format)) format = format.substring(0, 2);
        put(result, "hourFormat", pick(format, "system", "system", "24", "12"));
        if (rail) {
            put(result, "dialMarks", pick(result.optString("dialMarks").toLowerCase(Locale.ROOT), "index", "index", "plain"));
            put(result, "splitPlates", pick(result.optString("splitPlates").toLowerCase(Locale.ROOT), "frost", "frost", "flat"));
            put(result, "dateSpineFormat", pick(result.optString("dateSpineFormat").toLowerCase(Locale.ROOT), "month-name", "month-name", "numeric"));
            put(result, "dateWording", pick(result.optString("dateWording").toLowerCase(Locale.ROOT), "short", "short", "long"));
        }
        return result;
    }

    private static void takeWidgets(List<Widget> placed, JSONArray raw, int offset) {
        if (raw == null) return;
        for (int i = 0; i < raw.length(); i++) {
            JSONObject value = raw.optJSONObject(i);
            if (value == null) continue;
            String type = value.optString("type");
            if ("modes".equals(type)) type = "driving";
            Kind kind = WIDGETS.get(type);
            if (kind == null) continue;
            String id = value.optString("id");
            boolean duplicate = false;
            for (Widget widget : placed) {
                duplicate |= widget.type.equals(type);
                if (widget.id.equals(id)) id = "";
            }
            if (duplicate) continue;
            Size size = closestSize(kind.sizes, clamp(value.optInt("w", 1), 1, COLUMNS),
                    clamp(value.optInt("h", 1), 1, ROWS));
            int x = clamp(clamp(value.optInt("x"), 0, COLUMNS) + offset, 0, COLUMNS - size.w);
            int y = clamp(value.optInt("y"), 0, ROWS - size.h);
            if (!fits(placed, x, y, size, null)) {
                int[] position = freeSpot(placed, size);
                if (position == null) continue;
                x = position[0];
                y = position[1];
            }
            placed.add(new Widget(id.isEmpty() ? newId("w") : id, type, x, y, size, value));
        }
    }

    private static JSONObject layout(JSONArray items, boolean enabled) {
        JSONObject left = new JSONObject();
        put(left, "use", enabled ? "widgets" : "app");
        put(left, "items", items);
        JSONObject appCar = new JSONObject();
        put(appCar, "left", left);
        JSONObject layout = new JSONObject();
        put(layout, "version", 2);
        put(layout, "appCar", appCar);
        return layout;
    }

    private static JSONObject defaultLayout() {
        return layout(new JSONArray().put(new Widget("w-media", "media", 0, 0, SQUARE, null).snapshot()), true);
    }

    private void seed() {
        JSONObject drive = seedConfig("drive", "Drive", "mixed", "auto", "cyan",
                new JSONArray(Arrays.asList("clock", "consumption", "navigation", "driveMode", "powerMode", "regen")),
                "date-spine", "meridian");
        put(drive, "wallpaperSource", "curated");
        put(drive, "wallpaperCuratedIdx", 14);
        put(drive, "cameras", seedCamera(-0.0159, 0.601, 0.1454, 0));
        put(drive, "widgetLayout", layout(new JSONArray().put(seedWidget("range", 0, 0, LARGE)), true));
        desktops.add(normalize(drive, "Drive"));

        JSONObject focus = seedConfig("focus", "Focus", "car", "dark", "ice",
                new JSONArray(Arrays.asList("clock", "media", "navigation", "status", "range", "climate",
                        "consumption", "power", "driveMode", "powerMode", "regen", "wallpaper")), "meridian", "meridian");
        put(focus, "widgetLayout", layout(new JSONArray(), false));
        put(focus, "cameras", seedCamera(-0.4005, 0.4161, 0.2214, -0.123));
        desktops.add(normalize(focus, "Focus"));

        JSONObject lounge = seedConfig("lounge", "Lounge", "wallpaper", "auto", "amber",
                new JSONArray(Arrays.asList("climate", "power", "consumption", "navigation", "wallpaper")),
                "panorama", "panorama");
        JSONArray loungeWidgets = new JSONArray()
                .put(seedWidget("clock", 0, 0, WIDE))
                .put(seedWidget("status", 2, 0, SQUARE))
                .put(seedWidget("range", 4, 0, WIDE))
                .put(seedWidget("media", 0, 1, WIDE))
                .put(seedWidget("consumption", 4, 1, WIDE));
        put(lounge, "widgetLayout", layout(loungeWidgets, true));
        desktops.add(normalize(lounge, "Lounge"));
        index = 1;
    }

    private static JSONObject seedConfig(String id, String name, String fill, String theme, String accent,
            JSONArray cards, String railClock, String widgetClock) {
        JSONObject json = new JSONObject();
        put(json, "id", "desk-" + id);
        put(json, "name", name);
        put(json, "centerFill", fill);
        put(json, "widgetThemeMode", theme);
        put(json, "accentKey", accent);
        put(json, "wallpaperSource", "bing");
        put(json, "bottomCards", cards);
        JSONObject rail = new JSONObject();
        put(rail, "face", railClock);
        put(json, "bottomClock", rail);
        JSONObject clock = new JSONObject();
        put(clock, "style", widgetClock);
        put(json, "widgetClock", clock);
        return json;
    }

    private static JSONObject seedCamera(double f, double r, double y, double px) {
        JSONObject pose = new JSONObject();
        put(pose, "f", f);
        put(pose, "r", r);
        put(pose, "y", y);
        put(pose, "tf", 0);
        put(pose, "tr", 0);
        put(pose, "ty", 0);
        put(pose, "px", px);
        put(pose, "py", 0.1168);
        put(pose, "viewShift", 0);
        JSONObject cameras = new JSONObject();
        put(cameras, "appCar", pose);
        return cameras;
    }

    private static JSONObject seedWidget(String type, int x, int y, Size size) {
        return new Widget("w-" + type, type, x, y, size, null).snapshot();
    }
}
