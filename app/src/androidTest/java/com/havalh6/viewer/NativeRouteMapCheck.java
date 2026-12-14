package com.havalh6.viewer;

import android.app.Activity;
import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicReference;

/** Exercises Android gesture dispatch against synthetic, off-window map content. */
public final class NativeRouteMapCheck {
    private NativeRouteMapCheck() {}

    public static void verify(Instrumentation instrumentation, Activity activity) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable check = () -> {
            try {
                checkGestures(activity);
            } catch (Throwable error) {
                failure.set(error);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) check.run();
        else instrumentation.runOnMainSync(check);
        if (failure.get() != null) throw new AssertionError("O mapa de teste não preservou a câmera", failure.get());
    }

    private static void checkGestures(Activity activity) throws Exception {
        FrameLayout workspace = new FrameLayout(activity);
        FrameLayout inline = new FrameLayout(activity);
        FrameLayout expanded = new FrameLayout(activity);
        workspace.addView(inline, new FrameLayout.LayoutParams(520, 300));
        workspace.addView(expanded, new FrameLayout.LayoutParams(800, 540));
        NativeRouteMap pin = new NativeRouteMap(activity, route(false), null, true);
        inline.addView(pin, new FrameLayout.LayoutParams(-1, -1));
        layout(workspace);
        check(!pin.isAttachedToWindow(), "O mapa de teste não deve buscar tiles");
        NativeRouteMapData.Camera fit = pin.camera();
        check(fit != null && fit.zoom >= 12 && fit.zoom < 18, "A rota sintética precisa caber e permitir zoom");

        float x = pin.getWidth() / 2f, y = pin.getHeight() / 2f;
        long down = SystemClock.uptimeMillis();
        single(pin, down, 0, MotionEvent.ACTION_DOWN, x, y);
        single(pin, down, 25, MotionEvent.ACTION_MOVE, x + 70, y - 38);
        single(pin, down, 50, MotionEvent.ACTION_UP, x + 70, y - 38);
        NativeRouteMapData.Camera dragged = pin.camera();
        expectCamera(fit.recenter(-70, 38), dragged, "Arrastar move a câmera sem alterar o zoom");

        pinch(pin, x, y, false);
        NativeRouteMapData.Camera zoomed = pin.camera();
        NativeRouteMapData.Camera expected = dragged.anchored(dragged.zoom + 1, pin.getWidth(), pin.getHeight(),
                x, y, x + 14, y + 12);
        expectCamera(expected, zoomed, "Pinça mantém o ponto sob o centro dos dedos em movimento");

        pinch(pin, x, y, true);
        expectCamera(zoomed, pin.camera(), "Pinça cancelada restaura o enquadramento anterior");

        // The workspace expands the existing View. Use distinct sizes to exercise onSizeChanged.
        inline.removeView(pin);
        pin.setExpanded(true);
        expanded.addView(pin, new FrameLayout.LayoutParams(-1, -1));
        layout(workspace);
        check(pin.getWidth() == 800 && pin.getHeight() == 540, "O mapa ganhou a área expandida");
        expectCamera(zoomed, pin.camera(), "Expandir preserva a câmera manipulada");
        pin.setHaltsVisible(false);
        expectCamera(zoomed, pin.camera(), "Ocultar paradas preserva a câmera manipulada");
        pin.setHaltsVisible(true);
        expectCamera(zoomed, pin.camera(), "Mostrar paradas preserva a câmera manipulada");
        pin.setTrip(route(true), null, true);
        expectCamera(zoomed, pin.camera(), "Um novo ponto da mesma viagem preserva a câmera");
        expanded.removeView(pin);
        pin.setExpanded(false);
        inline.addView(pin, new FrameLayout.LayoutParams(-1, -1));
        layout(workspace);
        check(pin.getWidth() == 520 && pin.getHeight() == 300, "O mapa voltou ao tamanho inicial");
        expectCamera(zoomed, pin.camera(), "Recolher preserva a mesma câmera");

        // Exercise the route and its wrapped legend using the real Android Canvas, entirely offline.
        Bitmap bitmap = Bitmap.createBitmap(pin.getWidth(), pin.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            pin.setMetric("ev", false, true);
            pin.draw(new Canvas(bitmap));
        } finally {
            bitmap.recycle();
        }
    }

    private static void layout(FrameLayout workspace) {
        workspace.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY));
        workspace.layout(0, 0, 800, 540);
    }

    private static JSONObject route(boolean extra) throws Exception {
        // Synthetic points along the equator, within a few hundredths of Null Island.
        JSONArray points = new JSONArray()
                .put(fix(-.021, 38, 4, 6))
                .put(fix(-.004, 52, 10, 8))
                .put(fix(.019, 25, -6, 0));
        if (extra) points.put(fix(.026, 36, 1, 4));
        return new JSONObject().put("startMs", 1).put("route", points);
    }

    private static JSONArray fix(double x, int speed, int power, int fuel) throws Exception {
        return new JSONArray().put(0).put(x).put(speed).put(power).put(fuel == 0 ? 0 : 1).put(fuel);
    }

    private static void pinch(NativeRouteMap map, float x, float y, boolean cancel) {
        long down = SystemClock.uptimeMillis();
        single(map, down, 0, MotionEvent.ACTION_DOWN, x - 70, y);
        pair(map, down, 20, MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                x - 70, y, x + 70, y);
        pair(map, down, 45, MotionEvent.ACTION_MOVE, x + 14 - 125, y + 12, x + 14 + 125, y + 12);
        if (cancel) {
            pair(map, down, 65, MotionEvent.ACTION_CANCEL, x + 14 - 125, y + 12, x + 14 + 125, y + 12);
        } else {
            pair(map, down, 65, MotionEvent.ACTION_POINTER_UP | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                    x + 14 - 125, y + 12, x + 14 + 125, y + 12);
            single(map, down, 80, MotionEvent.ACTION_UP, x + 14 - 125, y + 12);
        }
    }

    private static void single(NativeRouteMap map, long down, long delta, int action, float x, float y) {
        dispatch(map, MotionEvent.obtain(down, down + delta, action, x, y, 0));
    }

    private static void pair(NativeRouteMap map, long down, long delta, int action, float x1, float y1, float x2, float y2) {
        MotionEvent.PointerProperties[] pointers = {pointer(0), pointer(1)};
        MotionEvent.PointerCoords[] positions = {point(x1, y1), point(x2, y2)};
        dispatch(map, MotionEvent.obtain(down, down + delta, action, 2, pointers, positions,
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0));
    }

    private static MotionEvent.PointerProperties pointer(int id) {
        MotionEvent.PointerProperties value = new MotionEvent.PointerProperties();
        value.id = id;
        value.toolType = MotionEvent.TOOL_TYPE_FINGER;
        return value;
    }

    private static MotionEvent.PointerCoords point(float x, float y) {
        MotionEvent.PointerCoords value = new MotionEvent.PointerCoords();
        value.x = x;
        value.y = y;
        value.pressure = 1;
        value.size = 1;
        return value;
    }

    private static void dispatch(NativeRouteMap map, MotionEvent event) {
        try {
            check(map.dispatchTouchEvent(event), "O mapa deve consumir o gesto " + event.getActionMasked());
        } finally {
            event.recycle();
        }
    }

    private static void expectCamera(NativeRouteMapData.Camera expected, NativeRouteMapData.Camera actual, String message) {
        check(actual != null && expected.zoom == actual.zoom
                && Math.abs(expected.x - actual.x) < .01 && Math.abs(expected.y - actual.y) < .01, message);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
