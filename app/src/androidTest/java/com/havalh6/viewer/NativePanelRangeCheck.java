package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.concurrent.atomic.AtomicReference;

/** Exercises the expanded range panel with an in-memory cycle and no vehicle or trip bridge. */
public final class NativePanelRangeCheck {
    private NativePanelRangeCheck() {}

    public static void verify(Instrumentation runner, NativeHome home) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable test = () -> {
            try {
                checkPanel(home.getContext());
                checkDeferredViews(home.getContext());
            } catch (Throwable error) {
                failure.set(error);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) test.run();
        else runner.runOnMainSync(test);
        if (failure.get() != null) throw new AssertionError("Falha na previsão de Autonomia", failure.get());
    }

    private static void checkPanel(Context context) throws Exception {
        OfflineHost host = new OfflineHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setSignal("app.viewer.model", "phev19");
            ui.rangeData.cycles = new JSONArray("[{\"soc0\":90,\"lastSoc\":60,\"evKm\":60,\"km\":78,\"oem0\":140,\"hist0\":165,"
                    + "\"points\":[[0,90,0,0],[1,80,30,39],[2,60,60,78]]},"
                    + "{\"soc0\":92,\"lastSoc\":40,\"evKm\":91},{\"soc0\":77,\"lastSoc\":57,\"evKm\":30}]");
            NativePanels.Panel panel = ui.createPopup("range", null);
            panel.paint(true);
            layout(panel);
            requireText(panel, "2,00 km/%");
            requireText(panel, "+74% vs 115 KM");
            requireText(panel, "61 KM REAL");
            requireText(panel, "85% → 49%");
            requireText(panel, "100% eq. 168 KM");
            View chart = chart(panel);
            require(chart.getContentDescription().toString().endsWith("TENDÊNCIA 180 KM · HISTÓRICO 165 KM · VEÍCULO 140 KM"),
                    "A ordem das previsões deve acompanhar a legenda");
            require(!chart.getContentDescription().toString().contains("RECARGA"), "Carga desenhada sem sinal de tração");
            require(linePixels(chart, ui) == 0, "Linha de carga desenhada sem sinal de tração");

            ui.setSignal(NativePanelRange.CHARGING, "1");
            panel.paint(false);
            require(chart.getContentDescription().toString().endsWith("RECARGA 60 KM"), "Marcador fora da distância EV");
            require(linePixels(chart, ui) > 8, "Linha tracejada de carga ausente na distância EV");
            host.unit = "mi";
            panel.paint(false);
            require(chart.getContentDescription().toString().endsWith("RECARGA 37 MI"), "Marcador não converteu para milhas");
            require(linePixels(chart, ui) > 8, "A conversão deslocou a linha de carga");
            requireText(panel, "1,24 mi/%");
            requireText(panel, "+74% vs 71 MI");

            ui.setSignal(NativePanelRange.CHARGING, "0");
            panel.paint(false);
            require(!chart.getContentDescription().toString().contains("RECARGA"), "Marcador permaneceu após interromper a carga");
            require(linePixels(chart, ui) == 0, "Linha de carga permaneceu após interromper a carga");

            ui.setSignal("app.viewer.model", "hev");
            panel.paint(false);
            requireText(panel, "Referência da versão —");
            require(findText(panel, "74%") == null, "HEV não deve herdar a comparação do PHEV");
            ui.rangeData.cycles = null;
            panel.paint(false);
            requireText(panel, "Nenhum ciclo registrado");
            requireText(panel, "100% eq. —");
            require(chart.getVisibility() == View.GONE, "O gráfico apareceu sem dados");

            host.unit = "km";
            host.demo = true;
            ui.setSignal("app.viewer.model", "phev34");
            ui.setSignal(NativePanels.DEMO_KEY, "1");
            panel.paint(false);
            requireText(panel, NativePanels.DEMO);
            requireText(panel, "95 KM REAL");
            require(chart.getContentDescription().toString().endsWith("RECARGA 86 KM"), "Marcador do ciclo DEMO ausente");
            checkWorkspace(ui, panel, host);
        } finally {
            ui.release();
        }
    }

    private static void checkDeferredViews(Context context) {
        OfflineHost host = new OfflineHost();
        host.wide = false;
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setSignal(NativePanels.DEMO_KEY, "1");
            NativePanels.Panel panel = ui.createPopup("range", null);
            int[] paints = {0};
            panel.bind(() -> paints[0]++);
            panel.paint(true);
            layout(panel, ui.dp(828), ui.dp(468));
            ViewGroup settings = panel.findViewWithTag("range:settings");
            ViewGroup forecast = panel.findViewWithTag("range:forecast");
            require(settings.getChildCount() == 0 && forecast.getChildCount() == 0,
                    "A abertura compacta montou os controles ocultos");
            host.wide = true;
            layout(panel, ui.dp(1560), ui.dp(468));
            requireText(forecast, "95 KM REAL");
            View graph = chart(forecast);
            layout(panel, ui.dp(1480), ui.dp(468));
            require(paints[0] == 2 && graph.getWidth() > 0 && chart(forecast) == graph,
                    "A mudança de largura repetiu a atualização da previsão");
            View toggle = findText(panel, "Ajustes");
            toggle.performClick();
            View option = findText(settings, "Milhas");
            toggle.performClick();
            toggle.performClick();
            require(option != null && option == findText(settings, "Milhas"),
                    "Ajustes deveria reutilizar as opções na segunda abertura");
        } finally {
            ui.release();
        }
    }

    private static void checkWorkspace(NativePanels ui, NativePanels.Panel panel, OfflineHost host) {
        View instrument = panel.findViewWithTag("range:instruments"), forecast = panel.findViewWithTag("range:forecast");
        require(instrument != null && forecast != null, "Blocos da Autonomia ausentes");
        int width = ui.dp(1560), height = ui.dp(468);
        layout(panel, width, height);
        require(bounds(panel, instrument).right <= bounds(panel, forecast).left, "Previsão deve ficar à direita no modo expandido");
        host.wide = false;
        panel.paint(false);
        layout(panel, ui.dp(828), height);
        View battery = panel.findViewWithTag("range:battery"), fuel = panel.findViewWithTag("range:fuel");
        require(battery != null && fuel != null, "Deve haver um bloco para cada fonte");
        Rect electricBox = bounds(panel, battery), fuelBox = bounds(panel, fuel);
        require(electricBox.right <= fuelBox.left && electricBox.top == fuelBox.top
                        && Math.abs(electricBox.width() - fuelBox.width()) <= ui.dp(2),
                "Os blocos devem ficar lado a lado e com a mesma largura, como no widget");
        require(forecast.getVisibility() == View.GONE, "Previsão visível no modo compacto");
        require(battery.getContentDescription().toString().contains("42 KM") && fuel.getContentDescription().toString().contains("510 KM"),
                "Cada fonte deve informar sua própria estimativa e unidade");
        View split = panel.findViewWithTag("range:split");
        require(split != null && split.getWidth() > 0 && bounds(panel, split).bottom <= electricBox.top,
                "A barra de divisão deve ficar acima dos blocos");
        requireText(panel, "resta 21,8 kWh / 34,0 kWh");
        View settings = panel.findViewWithTag("range:settings");
        require(settings != null && settings.getVisibility() == View.GONE, "Ajustes devem começar recolhidos");
        View button = findText(panel, "Ajustes");
        require(button != null && bounds(panel, button).bottom <= height - panel.getPaddingBottom(), "Ajustes devem caber sem rolagem");
        button.performClick();
        require(settings.getVisibility() == View.VISIBLE, "Ajustes não abriu as opções");
        View history = findText(settings, "Histórico");
        require(history != null, "A fonte histórica deve permanecer disponível");
        history.performClick();
        panel.paint(false);
        require("hist".equals(host.source) && battery.getContentDescription().toString().contains("108 KM")
                        && fuel.getContentDescription().toString().contains("320 KM"),
                "A escolha do histórico deve calcular os dois valores com a série de consumo");
        requireText(settings, "Alternar");
        requireText(settings, "Milhas");
        requireText(settings, "Medidor");
    }

    private static Rect bounds(ViewGroup parent, View child) {
        Rect rect = new Rect();
        child.getDrawingRect(rect);
        parent.offsetDescendantRectToMyCoords(child, rect);
        return rect;
    }

    private static void layout(View panel) {
        layout(panel, 950, 700);
    }

    private static void layout(View panel, int width, int height) {
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, width, height);
    }

    private static int linePixels(View chart, NativePanels ui) {
        require(chart.getWidth() > 0 && chart.getHeight() > 0, "Gráfico sem medidas");
        Bitmap frame = Bitmap.createBitmap(chart.getWidth(), chart.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            chart.draw(new Canvas(frame));
            int left = ui.dp(34);
            int x = Math.round(left + (frame.getWidth() - ui.dp(8) - left) * .3f);
            int hits = 0;
            for (int y = ui.dp(38); y < frame.getHeight() - ui.dp(21); y++) {
                for (int col = x - 2; col <= x + 2; col++) {
                    if (frame.getPixel(col, y) == 0xff22c55e) {
                        hits++;
                        break;
                    }
                }
            }
            return hits;
        } finally {
            frame.recycle();
        }
    }

    private static View chart(View view) {
        View result = findChart(view);
        require(result != null, "Gráfico de bateria ausente");
        return result;
    }

    private static View findChart(View view) {
        CharSequence label = view.getContentDescription();
        if (label != null && label.toString().startsWith("Bateria real versus previsões")) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup children = (ViewGroup) view;
        for (int i = 0; i < children.getChildCount(); i++) {
            View result = findChart(children.getChildAt(i));
            if (result != null) return result;
        }
        return null;
    }

    private static void requireText(View root, String text) {
        require(findText(root, text) != null, "Texto ausente: " + text);
    }

    private static TextView findText(View view, String text) {
        if (view instanceof TextView && ((TextView) view).getText().toString().contains(text)) return (TextView) view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup children = (ViewGroup) view;
        for (int i = 0; i < children.getChildCount(); i++) {
            TextView result = findText(children.getChildAt(i), text);
            if (result != null) return result;
        }
        return null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class OfflineHost extends NativePanelTestHost {
        String unit = "km";
        String source = "oem";
        boolean demo;
        boolean wide = true;
        @Override public TripBridge trips() {
            if (demo) throw new AssertionError("Autonomia DEMO consultou o gravador real");
            return null;
        }
        @Override public void onCommand(String key, String value) { throw new AssertionError("Autonomia enviou um comando"); }
        @Override public void onAction(String action) {}
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) {}
        @Override public String read(String key) { return ""; }
        @Override public void onGraphLayoutChanged() {}
        @Override public void onPanelChanged() {}
        @Override public String pref(String key, String fallback) {
            if (NativePanelRange.DISTANCE.equals(key)) return unit;
            return NativePanelRange.SOURCE.equals(key) ? source : fallback;
        }
        @Override public void put(String key, Object value) {
            if (NativePanelRange.SOURCE.equals(key)) source = value.toString();
        }
        @Override public String legacyPreference(String key, String fallback) { return NativePanelRange.WIDE.equals(key) ? wide ? "1" : "0" : fallback; }
    }
}
