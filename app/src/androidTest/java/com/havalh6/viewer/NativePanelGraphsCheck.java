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
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicReference;

/** Exercises graph tiles with an in-memory graph and synthetic telemetry. */
public final class NativePanelGraphsCheck {
    private NativePanelGraphsCheck() {}

    public static void verify(Instrumentation runner, NativeHome home) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable test = () -> {
            try { check(home.getContext()); }
            catch (Throwable error) { failure.set(error); }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) test.run();
        else runner.runOnMainSync(test);
        if (failure.get() != null) throw new AssertionError("Falha nos painéis de telemetria", failure.get());
    }

    private static void check(Context context) throws Exception {
        TestHost host = new TestHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setNight(true);
            ui.setSignal("app.viewer.demo", "1");
            NativeDesktopStore.Widget widget = new NativeDesktopStore.Widget("graphs-check", "graphs", 0, 0,
                    new NativeDesktopStore.Size(2, 2), null);
            JSONObject graph = new JSONObject().put("cols", 1).put("rows", 2).put("panes", new JSONArray()
                    .put(new JSONObject().put("vars", new JSONArray().put("invalida").put("evPowerKw").put("evPowerKw").put("evCycle")))
                    .put(new JSONObject().put("kind", "viz").put("vizStyle", "spectrum")));
            widget.extra.put("graph", graph);
            NativePanels.Panel panel = (NativePanels.Panel) ui.createWidget(widget);
            panel.paint(true);
            int height = ui.dp(468), width = ui.dp(549);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, width, height);
            View board = tag(panel, "graphs:board"), series = tag(panel, "graphs:plot:0"), visualizer = tag(panel, "graphs:plot:1");
            require(board.getHeight() >= ui.dp(440), "O gráfico precisa ocupar a altura do 2×2");
            require(series.getHeight() > ui.dp(200) && visualizer.getHeight() > ui.dp(200), "As duas faixas precisam dividir a altura");
            require(series.getContentDescription().toString().contains("DEMO") && series.getContentDescription().toString().contains("EV CICLO"),
                    "A demo deve mostrar a série enquanto não houver nenhuma telemetria válida");
            TextView heading = (TextView) tag(panel, "graphs:cycle:1");
            require(heading.hasOnClickListeners() && !visualizer.hasOnClickListeners(), "Só o título deve trocar o efeito");
            require(heading.getText().toString().contains("SPECTRUM"), "Preset inicial ausente");
            heading.setPressed(true);
            require(heading.getCurrentTextColor() == 0xff4fd6e8, "O título precisa indicar o toque");
            heading.setPressed(false);
            require(heading.getCurrentTextColor() == ui.muted() && host.writes == 0
                    && heading.getText().toString().contains("SPECTRUM"),
                    "Cancelar o toque deve restaurar a cor sem trocar o efeito");
            heading.performClick();
            View updated = tag(panel, "graphs:cycle:1");
            require("bars".equals(widget.extra.getJSONObject("graph").getJSONArray("panes").getJSONObject(1).getString("vizStyle"))
                    && ((TextView) updated).getText().toString().contains("BARRAS") && host.writes == 1,
                    "Um toque no título deve salvar somente o próximo preset");

            ui.setSignal("car.ev_info.cycle_energy_consume_info", "18");
            NativePanels.Panel mixed = (NativePanels.Panel) ui.createWidget(widget);
            mixed.paint(true);
            String values = tag(mixed, "graphs:plot:0").getContentDescription().toString();
            require(values.contains("18,0") && values.contains("SEM SINAL") && !values.contains("DEMO"),
                    "Uma leitura validada não deve ser exibida com outra inventada");
            verifyRegeneration(ui, width, height);
            verifyGuides(ui, width, height);
            verifyEditor(ui, widget);
        } finally {
            ui.release();
        }
    }

    private static void verifyEditor(NativePanels ui, NativeDesktopStore.Widget widget) throws Exception {
        NativePanels.Panel editor = ui.createPopup("graphs", widget);
        editor.paint(true);
        int height = ui.dp(468);
        layout(editor, ui.dp(828), height);
        View options = tag(editor, "graphs:editor"), preview = tag(editor, "graphs:board");
        require(bounds(editor, preview).right < bounds(editor, options).left, "A prévia deve ficar ao lado da edição em largura normal");
        require(tag(editor, "graphs:y1:evPowerKw").isSelected() && tag(editor, "graphs:y2:evCycle").isSelected(), "Os chips devem apresentar ambos os eixos atuais");
        tag(editor, "graphs:y1:evCycle").performClick();
        require(tag(editor, "graphs:y1:evCycle").isSelected() && tag(editor, "graphs:y2:none").isSelected(),
                "Escolher Y2 em Y1 deve remover o eixo duplicado");
        tag(editor, "graphs:y2:fuelTrip").performClick();
        tag(editor, "graphs:ruler:y2").performClick();
        tag(editor, "graphs:style:dots").performClick();
        JSONObject axes = widget.extra.getJSONObject("graph").getJSONArray("panes").getJSONObject(0);
        require(axes.getJSONArray("vars").getString(1).equals("fuelTrip") && axes.getBoolean("y2Rulers")
                && axes.getString("graphStyle").equals("dots"), "Eixo, escala e estilo devem ser persistidos imediatamente");
        require(tag(editor, "graphs:y2:fuelTrip").isSelected() && tag(editor, "graphs:ruler:y2").isSelected()
                && tag(editor, "graphs:style:dots").isSelected(), "Os chips devem refletir as escolhas persistidas");

        layout(editor, ui.dp(315), height);
        require(bounds(editor, preview).bottom < bounds(editor, options).top, "A prévia deve se empilhar em largura estreita");
        View y1 = tag(editor, "graphs:axis:y1"), y2 = tag(editor, "graphs:axis:y2");
        require(bounds(editor, y1).bottom < bounds(editor, y2).top, "Eixos devem empilhar em largura estreita");
        require(bounds(editor, tag(editor, "graphs:y2:evPowerKw")).width() >= ui.dp(68), "Chips devem manter alvos legíveis");

        tag(editor, "graphs:pane:1").performClick();
        tag(editor, "graphs:viz:neon").performClick();
        require(tag(editor, "graphs:viz:neon").isSelected()
                && ((TextView) tag(editor, "graphs:cycle:1")).getText().toString().contains("NEON"),
                "O estilo do visualizador deve atualizar o editor e a prévia");
    }

    private static void layout(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, width, height);
    }

    private static Rect bounds(ViewGroup root, View child) {
        Rect rect = new Rect();
        child.getDrawingRect(rect);
        root.offsetDescendantRectToMyCoords(child, rect);
        return rect;
    }

    private static void verifyRegeneration(NativePanels ui, int width, int height) throws Exception {
        ui.setSignal("car.ev_info.power_battery_voltage", "400");
        ui.setSignal("car.ev_info.cur_charge_current", "-60");
        NativeDesktopStore.Widget widget = new NativeDesktopStore.Widget("graphs-regen-check", "graphs", 0, 0,
                new NativeDesktopStore.Size(2, 2), null);
        widget.extra.put("graph", new JSONObject().put("panes", new JSONArray().put(new JSONObject()
                .put("graphStyle", "bars").put("vars", new JSONArray().put("evPowerKw")))));
        NativePanels.Panel panel = (NativePanels.Panel) ui.createWidget(widget);
        panel.paint(true);
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, width, height);
        View power = tag(panel, "graphs:plot:0");
        require(power.getContentDescription().toString().contains("-24,0 kW")
                && power.getContentDescription().toString().contains("REGEN"), "O fixture precisa apresentar -24 kW");
        int green = regenerationPixels(power);
        require(green > 15, "A barra de potência negativa deve ser verde. Pixels: " + green);
    }

    private static void verifyGuides(NativePanels ui, int width, int height) throws Exception {
        // Both metrics are unsigned and have no readings, so only the rulers can draw lines.
        for (int mask = 0; mask < 4; mask++) {
            NativeDesktopStore.Widget widget = new NativeDesktopStore.Widget("guides", "graphs", 0, 0,
                    new NativeDesktopStore.Size(2, 2), null);
            JSONObject pane = new JSONObject().put("vars", new JSONArray().put("fuelTrip").put("fuelAvg"))
                    .put("y1Rulers", (mask & 1) != 0).put("y2Rulers", (mask & 2) != 0);
            widget.extra.put("graph", new JSONObject().put("panes", new JSONArray().put(pane)));
            NativePanels.Panel panel = (NativePanels.Panel) ui.createWidget(widget);
            panel.paint(true);
            layout(panel, width, height);
            View plot = tag(panel, "graphs:plot:0");
            Bitmap image = Bitmap.createBitmap(plot.getWidth(), plot.getHeight(), Bitmap.Config.ARGB_8888);
            try {
                plot.draw(new Canvas(image));
                int x = image.getWidth() / 2;
                int base = image.getPixel(x, image.getHeight() / 3);
                int lines = 0;
                boolean inside = false;
                for (int y = ui.dp(36); y < image.getHeight() - ui.dp(13); y++) {
                    boolean visible = image.getPixel(x, y) != base;
                    if (visible && !inside) lines++;
                    inside = visible;
                }
                require(lines == ((mask & 1) == 0 ? 0 : 3),
                        "Apenas a régua Y1 deve desenhar guias. Opções " + mask + ", linhas " + lines);
            } finally {
                image.recycle();
            }
        }
    }

    private static int regenerationPixels(View plot) {
        Bitmap image = Bitmap.createBitmap(plot.getWidth(), plot.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            image.eraseColor(0xff172029);
            plot.invalidate();
            plot.draw(new Canvas(image));
            int[] row = new int[image.getWidth()];
            int hits = 0;
            for (int y = image.getHeight() / 2; y < image.getHeight(); y++) {
                image.getPixels(row, 0, row.length, 0, y, row.length, 1);
                for (int pixel : row) {
                    int red = pixel >> 16 & 255, green = pixel >> 8 & 255, blue = pixel & 255;
                    if (green >= 105 && green > red + 50 && green > blue + 39) hits++;
                }
            }
            return hits;
        } finally {
            image.recycle();
        }
    }

    private static View tag(View root, String tag) {
        View view = root.findViewWithTag(tag);
        require(view != null, "Controle ausente: " + tag);
        return view;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class TestHost extends NativePanelTestHost {
        int writes;
        @Override public String read(String key) { return ""; }
        @Override public String pref(String key, String fallback) { return fallback; }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
        @Override public MediaTrack media() { return null; }
        @Override public android.graphics.Bitmap mediaArt() { return null; }
        @Override public boolean copyAudioLevels(float[] levels) { return false; }
        @Override public void onCommand(String key, String value) { throw new AssertionError("Gráficos enviou comando"); }
        @Override public void onAction(String action) {}
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) {}
        @Override public void onPanelChanged() {}
        @Override public void onGraphLayoutChanged() { writes++; }
    }
}
