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
        try {
            for (boolean dark : new boolean[]{true, false}) {
                String theme = dark ? "dark" : "light";
                runner.runOnMainSync(() -> panels.setNight(dark));
                SystemClock.sleep(300);
                for (NativeDesktopStore.Kind kind : NativeDesktopStore.WIDGETS.values()) {
                    for (NativeDesktopStore.Size size : kind.sizes) {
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
            }
        } finally {
            runner.runOnMainSync(() -> panels.setNight(night));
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
