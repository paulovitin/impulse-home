package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Uses synthetic guidance and a host that only records launch actions. */
public final class NativePanelNavigationCheck {
    private NativePanelNavigationCheck() {}

    public static void verify(Instrumentation runner, NativeHome home) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable test = () -> {
            try {
                check(home.getContext());
            } catch (Throwable error) {
                failure.set(error);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) test.run();
        else runner.runOnMainSync(test);
        if (failure.get() != null) throw new AssertionError("Falha no widget de Navegação", failure.get());
    }

    private static void check(Context context) {
        RecordingHost host = new RecordingHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setSignal("app.location.place", "{\"neighborhood\":\"Bairro\",\"city\":\"Município\"}");
            NativePanels.Panel compact = widget(ui, 1);
            NativePanels.Panel wide = widget(ui, 2);
            verifyIdle(compact, true);
            verifyIdle(wide, false);
            View drawable = compact.findViewWithTag("navigation:route");
            require(drawable.getWidth() > 0 && drawable.getHeight() > 0, "Traçado sem tamanho");
            Bitmap image = Bitmap.createBitmap(drawable.getWidth(), drawable.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                drawable.draw(new Canvas(image));
                int accent = 0, track = 0;
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        int alpha = image.getPixel(x, y) >>> 24;
                        if (alpha > 240) accent++;
                        if (alpha >= 32 && alpha < 60) track++;
                    }
                }
                require(accent > 8 && track > 30, "Curva deve ter traçado e trilho de fundo");
            } finally {
                image.recycle();
            }

            ui.setSignal("app.androidauto.session", "active");
            ui.setSignal("app.navigation.directions", "{\"active\":true,\"turn\":\"OFF_RAMP_RIGHT\","
                    + "\"street\":\"Via de teste\",\"distance_m\":120,\"remaining_m\":4000,\"remaining_s\":360,\"eta\":\"16:20\"}");
            for (NativePanels.Panel panel : Arrays.asList(compact, wide)) {
                panel.paint(false);
                layout(panel, panel == compact ? ui.dp(220) : ui.dp(450), ui.dp(180));
                require(visibleText(panel, "Via de teste") != null && visibleText(panel, "120 m") != null,
                        "Manobra e distância devem estar visíveis");
                for (String metric : Arrays.asList("4 km", "6 min", "16:20")) {
                    require(visibleText(panel, metric) != null, "Métrica de destino ausente: " + metric);
                }
                require(visibleTag(panel, "navigation:route") == null, "Traçado ocioso durante rota ativa");
                require(visibleTag(panel, "navigation:turn") != null, "Ícone de manobra ausente");
            }
            compact.performClick();
            long now = SystemClock.uptimeMillis();
            dispatch(compact, now, MotionEvent.ACTION_DOWN);
            dispatch(compact, now, MotionEvent.ACTION_CANCEL);
            require(host.actions.equals(Arrays.asList("openNavigation")), "Arraste cancelado disparou abertura");

            ui.setSignal("app.androidauto.session", "stopped");
            compact.paint(false);
            require(visibleText(compact, "16:20") == null && visibleText(compact, "Bairro") != null,
                    "Desconexão deve devolver a localização e limpar o ETA");

            NativePanels.Panel popup = ui.createPopup("navigation", null);
            popup.paint(true);
            View open = visibleText(popup, "Abrir navegação"), choose = visibleText(popup, "App padrão…");
            require(open != null && choose != null, "Ações do painel não estão visíveis");
            require(!popup.hasOnClickListeners(), "O corpo do painel não deve lançar um app ao tocar");
            open.performClick();
            choose.performClick();
            require(host.actions.equals(Arrays.asList("openNavigation", "openNavigation", "pickDefaultApp:navigation")),
                    "Ações do widget e do painel usam destinos diferentes");
        } finally {
            ui.release();
        }
    }

    private static NativePanels.Panel widget(NativePanels ui, int columns) {
        NativePanels.Panel panel = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget("nav-check-" + columns,
                "navigation", 0, 0, new NativeDesktopStore.Size(columns, 1), null));
        layout(panel, ui.dp(columns == 1 ? 220 : 450), ui.dp(180));
        return panel;
    }

    private static void layout(View panel, int width, int height) {
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, width, height);
    }

    private static void verifyIdle(ViewGroup panel, boolean compact) {
        View locality = visibleTag(panel, "navigation:locality");
        View route = visibleTag(panel, "navigation:route");
        View city = visibleTag(panel, "navigation:city");
        require(locality != null && route != null && city != null, "Localização sem rota incompleta");
        Rect name = bounds(panel, locality), doodle = bounds(panel, route), region = bounds(panel, city);
        if (compact) require(name.bottom <= doodle.top && doodle.right <= region.left, "1×1 deve mostrar o local acima do traçado e da cidade");
        else require(doodle.right <= name.left && doodle.bottom <= region.top, "2×1 deve mostrar o traçado ao lado do local e a cidade abaixo");
        require(visibleTag(panel, "navigation:trip") == null, "Métricas durante navegação sem rota");
    }

    private static Rect bounds(ViewGroup panel, View view) {
        Rect rect = new Rect();
        view.getDrawingRect(rect);
        panel.offsetDescendantRectToMyCoords(view, rect);
        return rect;
    }

    private static void dispatch(View view, long now, int action) {
        MotionEvent tap = MotionEvent.obtain(now, now, action, view.getWidth() / 2f, view.getHeight() / 2f, 0);
        view.dispatchTouchEvent(tap);
        tap.recycle();
    }

    private static View visibleTag(View view, String tag) { return locate(view, tag, false); }
    private static View visibleText(View view, String text) { return locate(view, text, true); }

    private static View locate(View view, String value, boolean byText) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (byText && view instanceof TextView && value.contentEquals(((TextView) view).getText())) return view;
        if (!byText && value.equals(view.getTag())) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup children = (ViewGroup) view;
        for (int i = 0; i < children.getChildCount(); i++) {
            View result = locate(children.getChildAt(i), value, byText);
            if (result != null) return result;
        }
        return null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class RecordingHost extends NativePanelTestHost {
        @Override public android.graphics.drawable.Drawable sourceIcon(String pkg, String name) { return null; }
        @Override public String pref(String key, String fallback) { return fallback; }
        final List<String> actions = new ArrayList<>();
        @Override public void onAction(String action) { actions.add(action); }
        @Override public void onCommand(String key, String value) { throw new AssertionError("Navegação enviou um comando"); }
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) {}
        @Override public String read(String key) { return ""; }
        @Override public void onGraphLayoutChanged() {}
        @Override public void onPanelChanged() {}
    }
}
