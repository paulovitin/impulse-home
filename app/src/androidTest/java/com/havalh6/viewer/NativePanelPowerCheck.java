package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;
import android.widget.TextView;

/** Verifies the power surfaces with local readings that never reach the vehicle bridge. */
public final class NativePanelPowerCheck {
    private NativePanelPowerCheck() {}

    public static void verify(NativeBenchmark runner, NativeHome home) {
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        runner.runOnMainSync(() -> {
            try {
                verify(runner, home.getContext());
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        if (failure.get() != null) throw new AssertionError("Energy widget check failed", failure.get());
    }

    private static void verify(NativeBenchmark runner, Context context) throws java.io.IOException {
        OfflineHost host = new OfflineHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setSignal("app.viewer.model", "phev19");
            ui.setSignal(NativePanels.DEMO_KEY, "1");
            NativePanelPower.Snapshot simulated = new NativePanelPower.Snapshot(ui, 8400);
            require(simulated.demo && simulated.soc == 64 && simulated.flow.engineCharging(), "Passo de geração DEMO ausente");
            verifyWidgets(ui);
            require(ui.powerHistory.count == 0, "Histórico do veículo recebeu amostras simuladas");

            ui.setSignal(NativePanels.READY, "0");
            NativePanelPower.Snapshot connected = new NativePanelPower.Snapshot(ui);
            require(!connected.demo && connected.flow == null && Double.isNaN(connected.kw), "Telemetria do veículo misturada ao DEMO");

            host.soc = "{0,62.5}";
            host.voltage = "{0,360}";
            host.current = "{0,-50}";
            ui.setSignal(NativePanels.FLOW, "v1|idle|1|0|0");
            NativePanelPower.Snapshot generating = new NativePanelPower.Snapshot(ui);
            require(!generating.demo && generating.soc == 62.5 && generating.kw == 18, "Leituras reais indisponíveis");
            require(generating.sourceBadge.isEmpty(), "Sinais completos devem ser AO VIVO");
            verifyGenerator(ui);

            ui.setSignal(NativePanels.FLOW, "v1|ev|0|1|0");
            NativePanelPower.Snapshot expired = new NativePanelPower.Snapshot(ui,
                    ui.stamp(NativePanels.FLOW) + NativePanels.FRESH_MS + 1);
            require(expired.flow == null && expired.kw == 18 && "PARCIAL".equals(expired.sourceBadge),
                    "O pacote expirado continuou ativo com o pack atualizado");
            require(ui.powerHistory.count == 0, "Apenas carimbos do bus podem criar amostras de histórico");
            require("power".equals(host.card), "O toque no widget deve abrir detalhes de Energia");
            verifyPackArt(runner, ui, host);
        } finally {
            ui.release();
        }
    }

    // Reuse the same popup as model and telemetry change. Sample at the original
    // 350 x 770 artwork coordinates so a stale pack or label cannot pass.
    private static void verifyPackArt(NativeBenchmark runner, NativePanels ui, OfflineHost host)
            throws java.io.IOException {
        NativePanels.Panel popup = ui.createPopup("power", null);
        View diagram = popup.findViewWithTag("power:diagram");
        String[] variants = {"phev19", "phev34", "hev"};
        float[][] bounds = {{112.5f,303.4f,128.2f,162.3f}, {93.6f,279.1f,150.4f,238.9f},
                {150.7f,454.5f,61.1f,65.2f}};
        Bitmap bitmap = Bitmap.createBitmap(350, 770, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        try {
            for (int i = 0; i < variants.length; i++) {
                ui.setSignal("app.viewer.model", variants[i]);
                NativePanelPowerPack pack = new NativePanelPowerPack(bounds[i]);
                for (int state = 0; state < 3; state++) {
                    host.soc = state == 0 ? "" : state == 1 ? "{0,62.5}" : "{0,100}";
                    ui.setSignal(NativePanels.FLOW, state == 0 ? "v1|idle|0|0|0" :
                            i == 2 ? "v1|idle|1|0|0" : "v1|charge|0|0|0");
                    popup.paint(true);
                    layout(popup, ui.dp(844), ui.dp(466));
                    diagram.measure(View.MeasureSpec.makeMeasureSpec(350, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(770, View.MeasureSpec.EXACTLY));
                    diagram.layout(0, 0, 350, 770);
                    bitmap.eraseColor(0xff172129);
                    diagram.draw(canvas);
                    String key = variants[i] + "-" + state;
                    runner.snapshot("power-diagrams", key, bitmap);
                    String soc = state == 0 ? "indisponível" : state == 1 ? "63%" : "100%";
                    require(diagram.getContentDescription().toString().contains(soc), key + " SOC " + soc);
                    int white = 0;
                    for (int y = (int)pack.labelY - 8; y < pack.labelY + 8; y++) {
                        for (int x = (int)pack.cx - 35; x < pack.cx + 35; x++) {
                            int pixel = bitmap.getPixel(x,y);
                            if ((pixel >> 16 & 255) > 190 && (pixel >> 8 & 255) > 190 && (pixel & 255) > 190) white++;
                        }
                    }
                    require(white > 3, key + " sem etiqueta de carga");
                    int[] green = new int[10];
                    for (int j = 0; j < green.length; j++) {
                        int x = (int)(pack.cellX[j] + pack.cellWidth / 2);
                        int y = (int)(pack.cellY[j] + pack.cellHeight / 2);
                        green[j] = bitmap.getPixel(x,y) >> 8 & 255;
                    }
                    if (state == 1) require(green[5] > green[6] && green[6] > green[7],
                            key + " módulo fracionário");
                    else for (int level : green) require(state == 0 ? level < 80 : level > 120,
                            key + " nível incorreto " + level);
                }
            }
        } finally {
            bitmap.recycle();
        }
    }

    private static void verifyWidgets(NativePanels ui) {
        int[][] sizes = {{1, 1}, {1, 2}, {2, 1}, {2, 2}, {3, 1}, {3, 2}};
        for (int[] size : sizes) {
            NativeDesktopStore.Widget model = new NativeDesktopStore.Widget("fixture-power", "power", 0, 0,
                    new NativeDesktopStore.Size(size[0], size[1]), null);
            NativePanels.Panel widget = (NativePanels.Panel) ui.createWidget(model);
            widget.paint(true);
            layout(widget, ui.dp(size[0] * 156), ui.dp(size[1] * 140));
            View diagram = widget.findViewWithTag("power:diagram");
            TextView metric = widget.findViewWithTag("power:soc-value");
            boolean tall = size[0] == 1 && size[1] == 2;
            require(diagram != null && diagram.getHeight() > 0 && diagram.getWidth() > 0, "Diagrama sem espaço");
            require(metric != null && "64".contentEquals(metric.getText()), "SOC de exemplo ausente do widget");
            Rect diagramBounds = bounds(widget, diagram), metricBounds = bounds(widget, metric);
            require(tall ? diagramBounds.bottom <= metricBounds.top : diagramBounds.right <= metricBounds.left,
                    "Diagrama sobreposto às leituras para " + size[0] + "×" + size[1]);
            View history = widget.findViewWithTag("power:history");
            boolean large = size[0] > 1 && size[1] > 1;
            require((history != null) == large, "Histórico no tamanho incorreto");
            if (large) require(history.getHeight() > 0 && "Exemplo simulado".contentEquals(history.getContentDescription()),
                    "Traço de potência simulado sem rótulo");
            widget.performClick();
        }
    }

    private static void verifyGenerator(NativePanels ui) {
        NativePanels.Panel popup = ui.createPopup("power", null);
        popup.paint(true);
        layout(popup, ui.dp(844), ui.dp(466));
        View diagram = popup.findViewWithTag("power:diagram");
        require(diagram != null && diagram.getHeight() > 0, "Diagrama do popup ausente");
        require(orangePixels(diagram, 211.5f, 260) > 4, "Sem trajeto laranja do gerador à bateria");
        require(orangePixels(diagram, 105, 192.3f) == 0, "Gerador não deve mostrar tração por combustão");
        ui.setSignal(NativePanels.FLOW, "v1|regen|1|-1|0");
        popup.paint(false);
        require(orangePixels(diagram, 211.5f, 260) > 4, "Regeneração com motor ligado perdeu o gerador");
        require(orangePixels(diagram, 105, 192.3f) == 0, "Regeneração indicou tração por combustão");
        ui.setSignal(NativePanels.FLOW, "v1|regen|0|-1|0");
        popup.paint(false);
        require(orangePixels(diagram, 211.5f, 260) == 0, "Regeneração com motor desligado manteve o gerador");
        ui.setSignal(NativePanels.FLOW, "v1|ice|1|0|0");
        popup.paint(false);
        require(orangePixels(diagram, 211.5f, 260) == 0, "A combustão em tração manteve trajeto até a bateria");
        require(orangePixels(diagram, 105, 192.3f) > 4, "O caminho da combustão até as rodas sumiu");
        ui.setSignal(NativePanels.FLOW, "v1|idle|0|0|0");
        popup.paint(false);
        require(orangePixels(diagram, 211.5f, 260) == 0 && orangePixels(diagram, 105, 192.3f) == 0,
                "Estacionado mostrou trajetos ativos");
    }

    private static int orangePixels(View diagram, float x, float y) {
        int w = diagram.getWidth(), h = diagram.getHeight();
        float scale = Math.min(w / 350f, h / 770f);
        int centerX = Math.round(w / 2f + (x - 175) * scale);
        int centerY = Math.round(h / 2f + (y - 385) * scale);
        Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(0xff172129);
            diagram.draw(new Canvas(bitmap));
            int count = 0;
            for (int dy = -4; dy <= 4; dy++) {
                for (int dx = -4; dx <= 4; dx++) {
                    int pixel = bitmap.getPixel(centerX + dx, centerY + dy);
                    int red = pixel >> 16 & 255, green = pixel >> 8 & 255, blue = pixel & 255;
                    if (red > 150 && red - green > 34 && green - blue > 32) count++;
                }
            }
            return count;
        } finally {
            bitmap.recycle();
        }
    }

    private static void layout(View root, int w, int h) {
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, w, h);
    }

    private static Rect bounds(NativePanels.Panel root, View child) {
        Rect result = new Rect(0, 0, child.getWidth(), child.getHeight());
        root.offsetDescendantRectToMyCoords(child, result);
        return result;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class OfflineHost extends NativePanelTestHost {
        String soc = "", voltage = "", current = "", card;

        @Override public void onAction(String action) {}
        @Override public void onCommand(String key, String value) { throw new AssertionError("Comando de veículo enviado"); }
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) { card = type; }
        @Override public void onGraphLayoutChanged() {}
        @Override public void onPanelChanged() {}
        @Override public void put(String key, Object value) {}
        @Override public boolean canPrompt() { return false; }
        @Override public String pref(String key, String fallback) { return fallback; }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }

        @Override public String read(String key) {
            switch (key) {
                case NativePanels.SOC: return soc;
                case NativePanels.VOLTS: return voltage;
                case NativePanels.AMPS: return current;
                default: return "";
            }
        }
    }
}
