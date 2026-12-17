package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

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
                host.unit = "km";
                view.paint(true);
                int width = ui.dp(w * 278 - 8), height = ui.dp(h * 238 - 8);
                view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                view.layout(0, 0, width, height);
                String label = view.getContentDescription().toString();
                require(label.contains("552 KM") && label.contains("12 V"), "Autonomia total ou 12 V ausente");
                verifyLayout(view, w, h);
                host.card = "";
                view.performClick();
                require("range".equals(host.card), "O toque deve abrir Autonomia em " + w + "x" + h);
                host.unit = "mi";
                view.paint(false);
                require(view.getContentDescription().toString().contains(" MI"), "A preferência de unidade deve chegar ao widget");
            }
        } finally {
            ui.release();
        }
    }

    /** The 1.0.3 card: total and 12 V on top (beside the blocks at 2x1), the split bar, two blocks side by side. */
    private static void verifyLayout(ViewGroup view, int w, int h) {
        View total = tagged(view, "total"), aux = tagged(view, "aux");
        View electric = tagged(view, "electric-plate"), fuel = tagged(view, "fuel-plate");
        Rect value = bounds(view, total), pill = bounds(view, aux), ev = bounds(view, electric), gas = bounds(view, fuel);
        String size = w + "x" + h + ": ";
        require(ev.right < gas.left && Math.abs(ev.top - gas.top) <= 1, size + "os blocos devem ficar lado a lado");
        require(Math.abs(ev.width() - gas.width()) <= 1, size + "os blocos devem ter a mesma largura");
        if (w == 2 && h == 1) {
            require(value.right <= ev.left && pill.top >= value.bottom, size + "total e 12 V à esquerda dos blocos");
        } else {
            require(value.bottom <= ev.top && pill.left >= value.right && pill.bottom <= ev.top, size + "total e 12 V acima dos blocos");
        }
        require(ev.height() > view.getHeight() / 2, size + "os blocos devem ocupar o card");
        View split = view.findViewWithTag("range-widget:split");
        require((split != null) == !(w == 1 && h == 1), size + "a barra de distribuição falta ou sobra");
        if (split == null) return;
        Bitmap frame = Bitmap.createBitmap(split.getWidth(), split.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            split.draw(new Canvas(frame));
            int y = frame.getHeight() / 2;
            require(frame.getPixel(frame.getWidth() / 25, y) == 0xff126071, size + "porção elétrica deve ocupar os primeiros 8% da distribuição");
            require(frame.getPixel(frame.getWidth() / 5, y) == 0xfff2994a, size + "a porção de combustível deve compor os 92% restantes");
        } finally {
            frame.recycle();
        }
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
