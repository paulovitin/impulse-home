package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicReference;

/** Checks the five board sizes using the original 1920×720 layout's nominal cell sizes. */
public final class NativePanelRangeWidgetCheck {
    private NativePanelRangeWidgetCheck() {}

    public static void verify(Instrumentation runner, NativeHome home) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable test = () -> {
            try {
                check(home.getContext());
                checkRetainedReadings(home.getContext());
                checkRail(home);
            }
            catch (Throwable error) { failure.set(error); }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) test.run();
        else runner.runOnMainSync(test);
        if (failure.get() != null) throw new AssertionError("Falha nos widgets de Autonomia", failure.get());
    }

    private static void checkRetainedReadings(Context context) {
        TestHost host = new TestHost();
        host.railFixture = true;
        long[] received = {SystemClock.elapsedRealtime() - 130_000};
        NativePanels ui = new NativePanels(context, host, () -> received[0]);
        try {
            ui.setSignal("app.viewer.model", "phev34");
            ui.setSignal(NativePanels.SOC, "{0,50}");
            ui.setSignal(NativePanels.EV_RANGE, "{0,70}");
            ui.setSignal(NativePanels.FUEL_RANGE, "{0,350}");
            ui.setSignal(NativePanels.FUEL_LEVEL, "{0,40}");
            ui.setSignal(NativePanelRange.AUX_SOC, "75");
            ui.setSignal(NativePanelRange.AUX_V, "12.3");
            received[0] = SystemClock.elapsedRealtime();
            ui.setSignal("app.viewer.clock", "12:10");
            NativePanelRange.Snapshot stale = new NativePanelRange.Snapshot(ui);
            require(stale.total == 420 && stale.source.startsWith("DESATUALIZADO") && Double.isNaN(stale.auxV),
                    "O relógio não deve renovar a telemetria");
            ui.setSignal(NativePanelRange.AUX_V, "12.3");
            NativePanelRange.Snapshot live = new NativePanelRange.Snapshot(ui);
            require(live.source.startsWith("VEÍCULO") && live.level == 40 && live.auxSoc == 75,
                    "Sinais estáveis perderam validade com o barramento ativo");
            ui.rangeData.evKmKwh = 4;
            ui.rangeData.fuelKmL = 10;
            host.source = "hist";
            NativePanelRange.Snapshot history = new NativePanelRange.Snapshot(ui);
            require(history.ev == 61 && history.fuel == 220 && history.total == 281,
                    "A autonomia histórica perdeu a bateria ou o nível real do tanque");
        } finally {
            ui.release();
        }
    }

    private static void checkRail(NativeHome home) throws JSONException {
        TestHost host = new TestHost();
        host.railFixture = true;
        NativePanels panels = new NativePanels(home.getContext(), host);
        JSONObject original = home.desktop.railCards();
        home.openingPanels().fillRail(original);
        try {
            JSONObject payload = new JSONObject(original.toString());
            JSONArray cards = payload.getJSONArray("bottomCards");
            JSONObject range = null;
            for (int i = 0; i < cards.length(); i++) {
                JSONObject entry = cards.getJSONObject(i);
                if ("range".equals(entry.optString("id"))) range = entry;
            }
            require(range != null, "Cartão Autonomia ausente no rail");
            JSONObject fixture = new JSONObject().put("bottomCards", new JSONArray().put(range));
            panels.setSignal("app.viewer.model", "phev34");
            panels.setSignal(NativePanels.DEMO_KEY, "1");
            panels.fillRail(fixture);
            require(range.optBoolean("demo") && "552".equals(range.optString("rangeTotal"))
                    && "42".equals(range.optString("rangeEv")) && "510".equals(range.optString("rangeFuel"))
                    && "64%".equals(range.optString("rangeSoc")) && range.getInt("fuelLevel") == 88,
                    "O DEMO puro deve conservar as referências de Autonomia");
            verifyRailPixels(home, payload, true, true);

            panels.setSignal(NativePanels.SOC, "12.5");
            panels.fillRail(fixture);
            require(!range.optBoolean("demo") && "21".equals(range.optString("rangeTotal"))
                    && "13%".equals(range.optString("rangeSoc")) && "—".equals(range.optString("rangeFuel"))
                    && range.getInt("fuelLevel") == -1 && range.getInt("battery12vPct") == -1,
                    "SOC isolado deve produzir estimativa elétrica sem combustível nem bateria auxiliar");
            verifyRailPixels(home, payload, false, false);

            panels.setSignal(NativePanels.FUEL_RANGE, "0");
            panels.setSignal(NativePanels.FUEL_LEVEL, "0");
            panels.fillRail(fixture);
            require("0".equals(range.optString("rangeFuel")) && range.getInt("fuelLevel") == 0,
                    "Gasolina em zero deve permanecer uma leitura válida");
            verifyRailPixels(home, payload, false, false);
        } finally {
            home.launcher.updateDockIndicators(original);
            panels.release();
        }
    }

    private static void verifyRailPixels(NativeHome home, JSONObject payload, boolean gasoline, boolean auxiliary) {
        home.launcher.updateDockIndicators(payload);
        View graphic = home.activity.getWindow().getDecorView().findViewWithTag("range:rail-graphic");
        require(graphic != null && graphic.getWidth() > 0 && graphic.getHeight() > 0, "Gráfico do rail sem layout");
        int w = graphic.getWidth(), h = graphic.getHeight();
        Bitmap image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        try {
            graphic.draw(new Canvas(image));
            int yTrack = (int) (h * .54f), orange = 0, auxiliaryPixels = 0;
            for (int x = 0; x < w; x++) if (image.getPixel(x, yTrack) == 0xfff2994a) orange++;
            for (int y = h / 7; y < h * .38f; y++) {
                for (int x = w * 2 / 3; x < w; x++) if ((image.getPixel(x, y) >>> 24) > 0) auxiliaryPixels++;
            }
            require((orange > 0) == gasoline, "Preenchimento laranja diverge da leitura de combustível");
            require((auxiliaryPixels > 0) == auxiliary, "Ícone de 12 V diverge da leitura disponível");
        } finally {
            image.recycle();
        }
    }

    private static void check(Context context) {
        TestHost host = new TestHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setNight(false);
            ui.setSignal(NativePanels.DEMO_KEY, "1");
            int[][] sizes = {{1,1}, {2,1}, {3,1}, {2,2}, {3,2}};
            for (int[] size : sizes) {
                int w = size[0], h = size[1];
                NativePanels.Panel view = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget("test-range-" + w + 'x' + h, "range",
                        0, 0, new NativeDesktopStore.Size(w, h), null));
                view.paint(true);
                int width = ui.dp(w * 278 - 8), height = ui.dp(h * 238 - 8);
                view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                view.layout(0, 0, width, height);
                require(view.getContentDescription().toString().contains("552 KM"), "Autonomia total ausente");
                if (h == 1) verifyLow(view, w == 2);
                else {
                    verifyTall(view, w == 3);
                    TextView footer = (TextView) tagged(view, "distribution");
                    require(footer.getLineCount() == 1 && footer.getLayout().getEllipsisCount(0) == 0,
                            "A distribuição deve caber em uma linha");
                    checkDistribution(view, 0xff126071, 0xffc2410c);
                    ui.setNight(true);
                    view.paint(true);
                    checkDistribution(view, 0xffa4e9ef, 0xfff2994a);
                    ui.setNight(false);
                    view.paint(true);
                }
                if (w == 3 && h == 2) {
                    verifyHistory(host, view);
                } else {
                    host.card = "";
                    view.performClick();
                    require("range".equals(host.card), "O toque deve abrir Autonomia");
                    require(view.findViewWithTag("range-widget:history") == null, "Atalho exibido no tamanho incorreto");
                }
            }
        } finally {
            ui.release();
        }
    }

    private static void verifyLow(ViewGroup view, boolean inline) {
        View split = tagged(view, "split"), total = tagged(view, "total");
        Rect separator = bounds(view, split), value = bounds(view, total);
        if (inline) require(value.right < separator.left, "O 2×1 deve ter o total à esquerda das placas");
        else require(value.bottom < separator.top, "O total deve ficar acima das placas");
        View electric = tagged(view, "electric-plate"), fuel = tagged(view, "fuel-plate");
        require(bounds(view, electric).right < bounds(view, fuel).left, "Placas de elétrico e combustão devem ficar lado a lado");
        Bitmap frame = Bitmap.createBitmap(split.getWidth(), split.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            split.draw(new Canvas(frame));
            int y = frame.getHeight() / 2;
            require(frame.getPixel(frame.getWidth() / 25, y) == 0xff126071, "Porção elétrica deve ocupar os primeiros 8% da distribuição");
            require(frame.getPixel(frame.getWidth() / 5, y) == 0xfff2994a, "A porção de combustível deve compor os 92% restantes");
        } finally {
            frame.recycle();
        }
    }

    private static void verifyTall(ViewGroup view, boolean full) {
        View battery = tagged(view, "battery"), fuel = tagged(view, "fuel");
        require(bounds(view, battery).bottom < bounds(view, fuel).top, "Barras de bateria e combustível devem ficar empilhadas");
        tagged(view, "aux");
        String pack = battery.getContentDescription().toString();
        require(pack.contains("64%") && pack.contains("42 KM"), "Barra da bateria precisa ter nível e distância");
        require(pack.contains("kWh") == full, "Capacidade deve aparecer apenas no tamanho 3×2");
        require(!pack.contains("MÉDIA"), "Média não deve aparecer quando a fonte é o veículo");
    }

    private static void checkDistribution(ViewGroup view, int battery, int fuel) {
        TextView label = (TextView) tagged(view, "distribution");
        CharSequence line = label.getText();
        require(line instanceof Spanned, "Distribuição deve destacar as duas fontes");
        Spanned text = (Spanned) line;
        for (String value : new String[]{"8%", "92%"}) {
            int start = line.toString().indexOf(value);
            require(start >= 0, "Fração ausente: " + value);
            ForegroundColorSpan[] spans = text.getSpans(start, start + value.length(), ForegroundColorSpan.class);
            require(spans.length == 1 && spans[0].getForegroundColor() == ("8%".equals(value) ? battery : fuel),
                    "Cor incorreta na distribuição: " + value);
        }
    }

    private static void verifyHistory(TestHost host, NativePanels.Panel view) {
        View battery = tagged(view, "battery");
        Switch history = (Switch) tagged(view, "history");
        require(history.getVisibility() == View.GONE, "Histórico deve ficar recolhido");
        host.card = "";
        view.performClick();
        require(history.getVisibility() == View.VISIBLE && host.card.isEmpty(), "No 3×2 o toque revela o controle sem trocar de painel");
        history.performClick();
        view.paint(false);
        require("hist".equals(host.source) && battery.getContentDescription().toString().contains("MÉDIA"),
                "A estimativa por histórico deve revelar a média no 3×2");
        host.unit = "mi";
        host.style = "gauge";
        view.paint(false);
        String details = battery.getContentDescription().toString();
        require(details.contains("MI") && details.contains("Medidor"), "A preferência de unidades e de medidor deve chegar ao widget");
    }

    private static Rect bounds(ViewGroup root, View view) {
        Rect rect = new Rect();
        view.getDrawingRect(rect);
        root.offsetDescendantRectToMyCoords(view, rect);
        return rect;
    }

    private static View tagged(View root, String tag) {
        View view = root.findViewWithTag("range-widget:" + tag);
        require(view != null, "Componente ausente: " + tag);
        return view;
    }

    private static void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }

    private static final class TestHost extends NativePanelTestHost {
        String source = "oem", style = "linear", unit = "km", card = "";
        boolean railFixture;
        @Override public String read(String key) { return ""; }
        @Override public String pref(String key, String fallback) {
            switch (key) {
                case "h6_range_source_mode": return source;
                case "h6_range_card_style": return style;
                case "h6_range_unit": return unit;
                default: return fallback;
            }
        }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
        @Override public void put(String key, Object value) {
            if ("h6_range_source_mode".equals(key)) source = value.toString();
        }
        @Override public TripBridge trips() {
            if (railFixture) return null;
            throw new AssertionError("O widget DEMO consultou viagens reais");
        }
        @Override public void onCommand(String key, String value) { throw new AssertionError("O widget enviou comando"); }
        @Override public void onAction(String action) {}
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) { card = type; }
        @Override public void onPanelChanged() {}
        @Override public void onGraphLayoutChanged() {}
    }
}
