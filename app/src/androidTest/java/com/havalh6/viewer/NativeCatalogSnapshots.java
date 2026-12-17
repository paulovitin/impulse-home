package com.havalh6.viewer;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * Every widget at every size it allows, and the card popups, in the dark and the light theme,
 * named as scripts/snapshot-readability.mjs names the web launcher's surfaces, so the two sets
 * can be reviewed side by side (scripts/port-reference.mjs). The values are the preview's demo
 * signals at the moment of capture; compare layout and content, not pixels.
 */
final class NativeCatalogSnapshots {
    private static final String DIR = "port-reference";
    private static final String[] POPUPS = {"power", "driving", "status", "range", "climate", "consumption", "media"};
    /** Behind the widgets, which are translucent over the blurred scene on the desktop. */
    private static final int BACKDROP = 0xff3a3d42;

    private NativeCatalogSnapshots() {}

    static void capture(NativeBenchmark runner, Activity activity, NativeHome home) throws Exception {
        java.lang.reflect.Field field = NativeHome.class.getDeclaredField("panels");
        field.setAccessible(true);
        NativePanels panels = (NativePanels) field.get(home);
        boolean night = panels.night();
        org.json.JSONObject config = home.desktop.store.active().config;
        Object mode = config.opt("widgetThemeMode");
        try {
            for (boolean dark : new boolean[]{true, false}) {
                String theme = dark ? "dark" : "light";
                // Popup frames take the desktop's theme, the panels inside take the panels' own.
                runner.runOnMainSync(() -> {
                    try {
                        config.put("widgetThemeMode", theme);
                    } catch (org.json.JSONException e) {
                        throw new IllegalStateException(e);
                    }
                    panels.setNight(dark);
                    panels.setSignal("app.viewer.accent", String.format(java.util.Locale.US, "#%06X",
                            home.desktop.accentColor() & 0xffffff));
                });
                SystemClock.sleep(300);
                for (NativeDesktopStore.Kind kind : NativeDesktopStore.WIDGETS.values()) {
                    for (NativeDesktopStore.Size size : kind.sizes) {
                        if (!runner.wanted("widget-" + kind.id + "-" + size.w + "x" + size.h + "-" + theme)) continue;
                        List<Bitmap> out = new ArrayList<>(1);
                        runner.runOnMainSync(() -> out.add(widget(home, panels, kind.id, size, dark)));
                        try {
                            runner.snapshot(DIR, "widget-" + kind.id + "-" + size.w + "x" + size.h + "-" + theme, out.get(0));
                        } finally {
                            out.get(0).recycle();
                        }
                    }
                }
                for (String type : POPUPS) {
                    if (!runner.wanted("popup-" + type)) continue;
                    runner.runOnMainSync(() -> home.onWidgetPanel(type));
                    SystemClock.sleep(900);
                    List<Bitmap> out = new ArrayList<>(1);
                    runner.runOnMainSync(() -> out.add(popup(activity, home)));
                    try {
                        runner.snapshot(DIR, "popup-" + type + "-" + theme, out.get(0));
                        // ENERGIA's other tabs, named as snapshot-readability.mjs names the web's.
                        if ("consumption".equals(type)) {
                            String[] tabs = {null, "trips", "history"};
                            for (int i = 1; i < tabs.length; i++) {
                                int index = i;
                                runner.runOnMainSync(() -> tab(activity, index));
                                SystemClock.sleep(900);
                                List<Bitmap> more = new ArrayList<>(1);
                                runner.runOnMainSync(() -> more.add(popup(activity, home)));
                                try {
                                    runner.snapshot(DIR, "popup-consumption-" + tabs[i] + "-" + theme, more.get(0));
                                } finally {
                                    more.get(0).recycle();
                                }
                            }
                        }
                    } finally {
                        out.get(0).recycle();
                        runner.runOnMainSync(home::closePopup);
                        SystemClock.sleep(400);
                    }
                }
                if (runner.wanted("popup-trips-" + theme)) trips(runner, activity, home, theme);
            }
        } finally {
            runner.runOnMainSync(() -> {
                if (mode == null) config.remove("widgetThemeMode");
                else {
                    try {
                        config.put("widgetThemeMode", mode);
                    } catch (org.json.JSONException ignored) {}
                }
                panels.setNight(night);
                panels.setSignal("app.viewer.accent", String.format(java.util.Locale.US, "#%06X",
                        home.desktop.accentColor() & 0xffffff));
            });
        }
    }

    /** Viagens, the trip manager; it saves the wide ENERGIA popup, so the setting is put back. */
    private static void trips(NativeBenchmark runner, Activity activity, NativeHome home, String theme) throws Exception {
        String wide = home.desktop.legacyPreference("h6_energy_popup_wide", "0");
        try {
            runner.runOnMainSync(() -> home.onAction("openTrips"));
            SystemClock.sleep(1200);
            List<Bitmap> out = new ArrayList<>(1);
            runner.runOnMainSync(() -> out.add(frame(activity, "trips:manager")));
            try {
                runner.snapshot(DIR, "popup-trips-" + theme, out.get(0));
            } finally {
                out.get(0).recycle();
            }
            // A trip with video: the video box and the actions.
            runner.runOnMainSync(() -> {
                View list = activity.getWindow().getDecorView().findViewWithTag("trips:list");
                if (list instanceof android.view.ViewGroup) {
                    android.view.ViewGroup rows = (android.view.ViewGroup) list;
                    for (int i = 0; i < rows.getChildCount(); i++) {
                        if (rows.getChildAt(i).findViewWithTag("trips:mark:video") == null) continue;
                        rows.getChildAt(i).performClick();
                        break;
                    }
                }
            });
            // The timelapse's first still: the demo video is made on first use.
            for (int waited = 0; waited < 12_000; waited += 300) {
                boolean[] shown = {false};
                runner.runOnMainSync(() -> {
                    View still = activity.getWindow().getDecorView().findViewWithTag("trips:lapse");
                    shown[0] = still instanceof android.widget.ImageView
                            && ((android.widget.ImageView) still).getDrawable() != null;
                });
                if (shown[0]) break;
                SystemClock.sleep(300);
            }
            SystemClock.sleep(600);
            List<Bitmap> video = new ArrayList<>(1);
            runner.runOnMainSync(() -> video.add(frame(activity, "trips:manager")));
            try {
                runner.snapshot(DIR, "popup-trips-video-" + theme, video.get(0));
            } finally {
                video.get(0).recycle();
            }
            // The screen as composed: outline clipping and the 3D view only show here, not in a software draw.
            screen(runner, "popup-trips-screen-" + theme);
            // 1.3: ABRIR plays the trip; the panel once its telemetry is read, a minute in.
            if (runner.wanted("popup-trips-player-" + theme)) {
                runner.runOnMainSync(() -> {
                    View open = activity.getWindow().getDecorView().findViewWithTag("trips:open");
                    if (open != null) open.performClick();
                });
                View[] speed = {null};
                for (int waited = 0; waited < 20_000; waited += 300) {
                    runner.runOnMainSync(() -> speed[0] = activity.getWindow().getDecorView().findViewWithTag("player:speed"));
                    if (speed[0] instanceof android.widget.TextView && speed[0].isShown()
                            && !"–".contentEquals(((android.widget.TextView) speed[0]).getText())) break;
                    SystemClock.sleep(300);
                }
                runner.runOnMainSync(() -> ((MainActivity) activity).seekRecordingForTest(60_000));
                SystemClock.sleep(2500);
                screen(runner, "popup-trips-player-" + theme);
                // For a 1.0.3 page run of the same trip: what the player gave the page, and the holes.
                if ("dark".equals(theme)) dumpPlayer(activity);
                runner.runOnMainSync(activity::onBackPressed);
                SystemClock.sleep(800);
            }
            // 1.7: CONSUMO takes a trip without video to ENERGIA › Viagens, with the way back.
            if (runner.wanted("popup-trips-consumo-" + theme)) {
                runner.runOnMainSync(() -> {
                    View list = activity.getWindow().getDecorView().findViewWithTag("trips:list");
                    if (!(list instanceof android.view.ViewGroup)) return;
                    android.view.ViewGroup rows = (android.view.ViewGroup) list;
                    for (int i = 1; i < rows.getChildCount(); i++) {
                        if (rows.getChildAt(i).findViewWithTag("trips:mark:video") != null) continue;
                        rows.getChildAt(i).performClick();
                        break;
                    }
                });
                SystemClock.sleep(600);
                runner.runOnMainSync(() -> {
                    View go = activity.getWindow().getDecorView().findViewWithTag("trips:consumption");
                    if (go != null) go.performClick();
                });
                SystemClock.sleep(1500);
                screen(runner, "popup-trips-consumo-" + theme);
            }
        } finally {
            runner.runOnMainSync(() -> {
                home.closePopup();
                home.desktop.setLegacyPreference("h6_energy_popup_wide", wide);
            });
            SystemClock.sleep(400);
        }
    }

    /** Taps one of ENERGIA's header tabs (Agora, Viagens, Histórico). */
    private static void tab(Activity activity, int index) {
        View bar = activity.getWindow().getDecorView().findViewWithTag("energy:tabs");
        if (bar instanceof android.view.ViewGroup && ((android.view.ViewGroup) bar).getChildCount() > index) {
            ((android.view.ViewGroup) bar).getChildAt(index).performClick();
        }
    }

    /** Built as the desktop builds a widget slot: its own clock view, inside the frosted frame. */
    private static Bitmap widget(NativeHome home, NativePanels panels, String type, NativeDesktopStore.Size size,
            boolean dark) {
        Rect cell = new Rect();
        home.desktop.cellBounds(0, 0, size.w, size.h, cell);
        android.content.Context context = home.getContext();
        int accent = home.desktop.accentColor();
        android.widget.FrameLayout view = new android.widget.FrameLayout(context);
        View child = "clock".equals(type)
                ? new NativeDesktopClock(context, home.desktop.store.active().widgetClock, false, !dark, accent, size.w, size.h)
                : panels.createWidget(new NativeDesktopStore.Widget("catalog-" + type, type, 0, 0, size, null));
        view.addView(child, new android.widget.FrameLayout.LayoutParams(-1, -1));
        view.setBackground(new NativeDesktopWallpaper.WidgetFrame(view, view, null, !dark,
                home.desktop.dp(12), home.desktop.dp(1), accent));
        view.measure(View.MeasureSpec.makeMeasureSpec(cell.width(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(cell.height(), View.MeasureSpec.EXACTLY));
        view.layout(0, 0, cell.width(), cell.height());
        Bitmap bitmap = Bitmap.createBitmap(cell.width(), cell.height(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(BACKDROP);
        view.draw(canvas);
        return bitmap;
    }

    /** The popup's own bounds, cut from the window; the 3D scene behind it is not drawn. */
    /** The popup frame holding the view tagged {@code tag}, cut from the window: for popups of another size. */
    private static void dumpPlayer(Activity activity) throws java.io.IOException {
        String json;
        try {
            java.lang.reflect.Field f = MainActivity.class.getDeclaredField("recordingTelemetryJson");
            f.setAccessible(true);
            json = (String) f.get(activity);
        } catch (ReflectiveOperationException e) {
            return;
        }
        View panel = activity.getWindow().getDecorView().findViewWithTag("player:panel");
        View strip = activity.getWindow().getDecorView().findViewWithTag("player:strip");
        if (panel == null || strip == null || json == null) return;
        String geometry = "{\"l\":" + panel.getLeft() + ",\"t\":" + panel.getTop() + ",\"w\":" + panel.getWidth()
                + ",\"h\":" + panel.getHeight() + ",\"sl\":" + strip.getLeft() + ",\"st\":" + strip.getTop()
                + ",\"sw\":" + strip.getWidth() + ",\"sh\":" + strip.getHeight() + "}";
        java.io.File dir = activity.getExternalFilesDir(DIR);
        try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(
                new java.io.File(dir, "player-telemetry.json")), java.nio.charset.StandardCharsets.UTF_8)) {
            w.write("{\"geometry\":" + geometry + ",\"telemetry\":" + org.json.JSONObject.quote(json) + "}");
        }
    }

    private static void screen(NativeBenchmark runner, String name) throws java.io.IOException {
        Bitmap screen = runner.getUiAutomation().takeScreenshot();
        if (screen == null) return;
        try {
            runner.snapshot(DIR, name, screen);
        } finally {
            screen.recycle();
        }
    }

    private static Bitmap frame(Activity activity, String tag) {
        View root = activity.getWindow().getDecorView();
        View v = root.findViewWithTag(tag);
        while (v != null && !(v instanceof NativePanels.Panel)) v = (View) v.getParent();
        View frame = v == null ? root : (View) v.getParent();
        Bitmap full = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(full);
        canvas.drawColor(BACKDROP);
        root.draw(canvas);
        int[] at = new int[2];
        frame.getLocationInWindow(at);
        Rect bounds = new Rect(at[0], at[1], at[0] + frame.getWidth(), at[1] + frame.getHeight());
        bounds.intersect(0, 0, full.getWidth(), full.getHeight());
        Bitmap cut = Bitmap.createBitmap(full, bounds.left, bounds.top, bounds.width(), bounds.height());
        full.recycle();
        return cut;
    }

    private static Bitmap popup(Activity activity, NativeHome home) {
        View root = activity.getWindow().getDecorView();
        Bitmap full = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(full);
        canvas.drawColor(BACKDROP);
        root.draw(canvas);
        Rect bounds = home.desktop.popupBounds();
        int[] at = new int[2];
        home.desktop.getLocationInWindow(at);
        bounds.offset(at[0], at[1]);
        bounds.intersect(0, 0, full.getWidth(), full.getHeight());
        Bitmap cut = Bitmap.createBitmap(full, bounds.left, bounds.top, bounds.width(), bounds.height());
        full.recycle();
        return cut;
    }
}
