package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicReference;

/** Opens the example trip through Consumo with no recorder or location bridge. */
public final class NativePanelTripDemoCheck {
    private NativePanelTripDemoCheck() {}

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
        if (failure.get() != null) throw new AssertionError("Falha na viagem simulada", failure.get());
    }

    private static void check(Context context) throws org.json.JSONException {
        OfflineHost host = new OfflineHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setSignal(NativePanels.DEMO_KEY, "1");
            ui.setForeground(true);
            JSONObject consumption = new JSONObject().put("id", "consumption");
            ui.fillRail(new JSONObject().put("bottomCards", new org.json.JSONArray().put(consumption)));
            String primary = consumption.optString("primary").replace(',', '.');
            String summary = consumption.optString("secondary").replace(',', '.');
            if (!"11.8".equals(primary) || consumption.optInt("progress")!=64 ||
                    !summary.contains("64% EV") || !summary.contains("16.1 km/L") || !summary.contains("23m") ||
                    !"0,54,85,95,51,100,79".equals(consumption.optString("energyBars"))) {
                throw new AssertionError("A barra e o painel precisam usar a mesma viagem DEMO " + consumption);
            }
            checkCompactWidget(ui);
            checkGlanceLayouts(ui);
            NativePanels.Panel chartWidget = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget(
                    "consumption-chart-settings", "consumption", 0, 0, new NativeDesktopStore.Size(2, 2), null));
            ui.preferenceSet(NativePanelEnergyChart.SPAN_KEY, "50km");
            ui.preferenceSet(NativePanelEnergyChart.DENSITY_KEY, "low");
            chartWidget.paint(false);
            text(chartWidget, "ÚLTIMOS 50 KM");
            if (!chart(chartWidget).getContentDescription().toString().endsWith("ÚLTIMOS 50 KM · Suave")) {
                throw new AssertionError("Widget deve aplicar a janela e a densidade de Consumo");
            }
            ui.preferenceSet(NativePanelEnergyChart.SPAN_KEY, "");
            ui.preferenceSet(NativePanelEnergyChart.DENSITY_KEY, "high");
            View wide = ui.createWidget(new NativeDesktopStore.Widget("consumption-wide", "consumption",
                    0, 0, new NativeDesktopStore.Size(4, 2), null));
            if (!wide.performClick() || !"consumption".equals(host.opened)) {
                throw new AssertionError("Toque no widget amplo deve abrir o popup de Consumo");
            }
            NativePanels.Panel panel = ui.createPopup("consumption", null);
            panel.paint(true);
            assertGestureArea(panel.findViewWithTag("energy:now"), false, "Área Agora");
            text(panel, "Viagens").performClick();
            assertGestureArea(panel.findViewWithTag("energy:trip-rows"), true, "Lista de viagens");
            assertGestureArea(panel.findViewWithTag("energy:trip-detail"), false, "Moldura da viagem");
            text(panel, "Viagem atual ·").performClick();
            if (panel.findViewWithTag("energy:trip-data") != null) {
                throw new AssertionError("Modo Mapa compacto deve reservar os dados à própria aba");
            }
            if (find(panel, "Finalizar") != null || find(panel, "Exportar") != null) {
                throw new AssertionError("A viagem DEMO não deve oferecer ações do gravador");
            }
            panel.measure(View.MeasureSpec.makeMeasureSpec(950, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(560, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, 950, 560);
            NativeRouteMap map = map(panel);
            if (map == null || !map.isSimulated() || map.camera() == null) {
                throw new AssertionError("Viagem atual deve mostrar a rota sintética");
            }
            assertGestureArea(map, true, "Mapa da viagem");
            Bitmap frame = Bitmap.createBitmap(map.getWidth(), map.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                map.draw(new Canvas(frame));
            } finally {
                frame.recycle();
            }
            text(panel, "Gráfico").performClick();
            if (map(panel) != null || panel.findViewWithTag("energy:trip-data") != null) {
                throw new AssertionError("Modo Gráfico compacto deve mostrar apenas o perfil");
            }
            text(panel, "Dados").performClick();
            assertGestureArea(panel.findViewWithTag("energy:trip-data"), true, "Dados da viagem");
            text(panel, "Mapa").performClick();
            NativeRouteMap returned = map(panel);
            if (returned == null || !returned.isSimulated()) {
                throw new AssertionError("O mapa deve continuar simulado ao voltar do gráfico");
            }
            text(panel, "Histórico").performClick();
            assertGestureArea(panel.findViewWithTag("energy:history-controls"), false, "Área entre os filtros do histórico");
            assertGestureArea(text(panel, "DISTÂNCIA · ELÉTRICO / COMBUSTÃO"), false, "Gráfico do histórico");
            if (panel.findViewWithTag("energy:history-bars") == null
                    || panel.findViewWithTag("energy:history-comparison") != null) {
                throw new AssertionError("Gráfico compacto deve reservar a comparação mensal para Dados");
            }
            text(panel, "Dados").performClick();
            assertGestureArea(panel.findViewWithTag("energy:history-data"), true, "Dados do histórico");
            assertGestureArea(panel.findViewWithTag("energy:history-comparison"), true, "Comparação mensal");
            text(panel, "ESTE MÊS VS ANTERIOR");
            panel.findViewWithTag("energy:settings").performClick();
            assertGestureArea(panel.findViewWithTag("energy:settings-body"), true, "Configurações do Consumo");
            assertGestureArea(panel.findViewWithTag("energy:tabs"), false, "Área entre as abas");
        } finally {
            ui.release();
        }
    }

    private static void assertGestureArea(View view, boolean ownsGesture, String label) {
        if (view == null) throw new AssertionError("Região ausente: " + label);
        View current = view;
        while (current != null) {
            if (current instanceof NativeDesktopView.ScrollContainer) break;
            ViewParent parent = current.getParent();
            current = parent instanceof View ? (View) parent : null;
        }
        if ((current != null) != ownsGesture) throw new AssertionError("Região de gesto incorreta: " + label);
    }

    private static void checkCompactWidget(NativePanels ui) {
        View widget = ui.createWidget(new NativeDesktopStore.Widget("consumption-check", "consumption",
                0, 0, new NativeDesktopStore.Size(1, 1), null));
        if (countText(widget, "COMBUSTÍVEL") != 2 || countText(widget, "ELÉTRICO") != 2
                || countText(widget, "DISTÂNCIA") != 1 || countText(widget, "VIAGEM ATUAL") != 1) {
            throw new AssertionError("Consumo 1×1 deve exibir os dois instantâneos e os três números da viagem");
        }
        String km = NativePanelData.limit(new NativePanelEnergy.Snapshot(ui).trip.optDouble("km"), 1, " km");
        if (countText(widget, km) != 1 || containsChart(widget)) {
            throw new AssertionError("Consumo 1×1 deve mostrar a distância e reservar o espaço do gráfico aos números");
        }
    }

    private static int countText(View view, String text) {
        int count = view instanceof TextView && text.contentEquals(((TextView) view).getText()) ? 1 : 0;
        if (!(view instanceof ViewGroup)) return count;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) count += countText(group.getChildAt(i), text);
        return count;
    }

    private static boolean containsChart(View view) {
        return chart(view) != null;
    }

    private static View chart(View view) {
        CharSequence description = view.getContentDescription();
        if (description != null && description.toString().startsWith("Potência do veículo")) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View value = chart(group.getChildAt(i));
            if (value != null) return value;
        }
        return null;
    }

    private static void checkGlanceLayouts(NativePanels ui) {
        verifyWidget(ui, 2, 1, false, false);
        verifyWidget(ui, 3, 1, true, true);
        verifyWidget(ui, 1, 2, true, false);
        verifyWidget(ui, 2, 2, true, true);
        verifyWidget(ui, 3, 2, true, true);
    }

    private static void verifyWidget(NativePanels ui, int columns, int rows, boolean levels, boolean totals) {
        NativeDesktopStore.Size size = new NativeDesktopStore.Size(columns, rows);
        ViewGroup widget = (ViewGroup) ui.createWidget(new NativeDesktopStore.Widget(
                "consumption-" + columns + "x" + rows, "consumption", 0, 0, size, null));
        int width = ui.dp(230) * columns, height = ui.dp(185) * rows;
        widget.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        widget.layout(0, 0, width, height);
        String name = columns + "×" + rows;
        if (countText(widget, "COMBUSTÍVEL") != 2 || countText(widget, "ELÉTRICO") != 2
                || find(widget, "DISTÂNCIA") == null || (find(widget, "RECUPERADO") != null) != totals) {
            throw new AssertionError(name + " deve mostrar instantâneos, viagem e os totais previstos");
        }

        View tank = find(widget, "Tanque 62%"), battery = find(widget, "Bateria 58%");
        if ((tank != null) != levels || (battery != null) != levels) {
            throw new AssertionError(name + " mostrou os níveis incorretos");
        }
        View graph = chart(widget);
        if (graph == null || graph.getWidth() < ui.dp(45) || graph.getHeight() < ui.dp(24)) {
            throw new AssertionError(name + " deve reservar espaço para o gráfico");
        }
        if (columns == 2 && rows == 1) checkLoungeGlance(widget, graph, ui);
        Rect instant = bounds(widget, text(widget, "COMBUSTÍVEL"));
        Rect trip = bounds(widget, text(widget, "VIAGEM ATUAL"));
        Rect trend = bounds(widget, graph);
        if (columns == 1) {
            Rect tankBounds = bounds(widget, tank);
            if (instant.top >= trip.top || trip.top >= tankBounds.top || tankBounds.bottom >= trend.top) {
                throw new AssertionError(name + " deve empilhar instantâneos, viagem, níveis e gráfico");
            }
        } else if (rows == 1 && columns == 3) {
            if (instant.left >= trip.left || trip.left >= trend.left) {
                throw new AssertionError(name + " deve alinhar instantâneos, viagem e gráfico em três colunas");
            }
        } else if (instant.left >= trip.left || trip.bottom >= trend.top || trend.left >= trip.left) {
            throw new AssertionError(name + " deve ter instantâneos e viagem sobre um gráfico de largura total");
        }

        if (levels) {
            Rect tankBounds = bounds(widget, tank), batteryBounds = bounds(widget, battery);
            if ((tankBounds.top == batteryBounds.top) != (columns == 3 && rows == 2)) {
                throw new AssertionError(name + " deve posicionar tanque e bateria na orientação prevista");
            }
            if (!((TextView) tank).getText().toString().contains("−2%")
                    || !((TextView) battery).getText().toString().contains("−14%")) {
                throw new AssertionError(name + " deve mostrar a variação desde o início da viagem");
            }
        }
    }

    private static void checkLoungeGlance(ViewGroup widget, View graph, NativePanels ui) {
        View instant = widget.findViewWithTag("energy:glance-instant");
        View trip = widget.findViewWithTag("energy:glance-trip");
        View trend = widget.findViewWithTag("energy:glance-chart");
        if (instant == null || trip == null || trend == null || instant.getHeight() != trip.getHeight()
                || instant.getBackground() == null || trip.getBackground() == null || trend.getBackground() == null) {
            throw new AssertionError("Lounge deve agrupar instantâneos, viagem e gráfico em três superfícies");
        }
        if (countText(trip, "km") != 1 || countText(trip, "km/L") != 1 || countText(trip, "kWh/100") != 1
                || countText(trend, "ÚLTIMOS 10 MIN") != 0 || graph.getHeight() <= ui.dp(24)) {
            throw new AssertionError("O Consumo 2×1 usa unidades abaixo das métricas e o gráfico compacto sem título");
        }
    }

    private static Rect bounds(ViewGroup widget, View child) {
        Rect rect = new Rect();
        child.getDrawingRect(rect);
        widget.offsetDescendantRectToMyCoords(child, rect);
        return rect;
    }

    private static View text(View root, String prefix) {
        View view = find(root, prefix);
        if (view == null) throw new AssertionError("Ação indisponível: " + prefix);
        return view;
    }

    private static View find(View root, String prefix) {
        if (root instanceof TextView && ((TextView) root).getText().toString().startsWith(prefix)) return root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View value = find(group.getChildAt(i), prefix);
            if (value != null) return value;
        }
        return null;
    }

    private static NativeRouteMap map(View root) {
        if (root instanceof NativeRouteMap) return (NativeRouteMap) root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            NativeRouteMap value = map(group.getChildAt(i));
            if (value != null) return value;
        }
        return null;
    }

    private static final class OfflineHost extends NativePanelTestHost {
        String opened = "";
        final java.util.Map<String, String> preferences = new java.util.HashMap<>();
        @Override public TripBridge trips() { throw new AssertionError("DEMO acessou o gravador"); }
        @Override public void onCommand(String key, String value) { throw new AssertionError("DEMO enviou um comando"); }
        @Override public void onAction(String action) {}
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) { opened = type; }
        @Override public String read(String key) { return ""; }
        @Override public void onGraphLayoutChanged() {}
        @Override public void onPanelChanged() {}
        @Override public String pref(String key, String fallback) { return preferences.getOrDefault(key, fallback); }
        @Override public void put(String key, Object value) { preferences.put(key, value.toString()); }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
    }
}
