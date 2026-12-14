package com.havalh6.viewer;

import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;

/** Trip prices, blended with the amount already in the tank or battery. */
final class NativePanelPrice {
    private static final String PREF = "h6_energy_prices";
    private static final long INTERVAL_MS = 20_000;
    private static final long MERGE_MS = 2 * 60 * 60 * 1000L;
    private final NativePanels ui;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable check = this::check;
    private JSONObject book;
    private String bookRaw;
    private String stopsRaw;
    private int costRevision;
    private int timelineRevision = -1;
    private String timelineModel;
    private Timeline timeline;
    private ArrayList<Stop> stops = new ArrayList<>();
    private long stopsAt;
    private boolean querying;
    private AlertDialog prompt;

    NativePanelPrice(NativePanels ui) { this.ui = ui; }

    void setForeground(boolean foreground) {
        handler.removeCallbacks(check);
        if (foreground) handler.postDelayed(check, 1500);
        else if (prompt != null) prompt.dismiss();
    }

    void release() { setForeground(false); }

    private JSONObject current() {
        String raw = ui.preference(PREF, "{}");
        if (book == null || !raw.equals(bookRaw)) {
            costRevision++;
            bookRaw = raw;
            book = NativePanelRange.parse(raw);
            if (book == null) book = new JSONObject();
        }
        return book;
    }

    boolean ask() { return current().optBoolean("ask", true); }

    void setAsk(boolean ask) {
        put(current(), "ask", ask);
        save();
        if (!ask && prompt != null) prompt.dismiss();
    }

    double defaultPrice(boolean charge) {
        double price = current().optDouble(charge ? "kwh" : "fuel");
        return price > 0 ? price : Double.NaN;
    }

    void setDefaultPrice(boolean charge, double amount) {
        put(current(), charge ? "kwh" : "fuel", amount > 0 && amount < 1000 ? amount : JSONObject.NULL);
        save();
    }

    private void save() {
        bookRaw = book.toString();
        costRevision++;
        ui.preferenceSet(PREF, bookRaw);
    }

    int costRevision() {
        current();
        return costRevision;
    }

    private void check() {
        if (!ui.foreground) return;
        handler.postDelayed(check, INTERVAL_MS);
        if (ui.demo()) return;
        JSONObject prefs = current();
        if (prefs.optLong("since") == 0) {
            put(prefs, "since", System.currentTimeMillis());
            save();
            return;
        }
        if (!ui.host.canPrompt() || !ask() || prompt != null || !parked()) return;
        refresh();
        maybePrompt();
    }

    private boolean parked() {
        double speed = NativePanelData.number(ui.read(NativePanels.SPEED));
        return !NativePanelData.finite(speed) || speed <= 5;
    }

    void refresh() {
        long now = SystemClock.elapsedRealtime();
        TripBridge bridge = ui.host.trips();
        if (bridge == null || querying || stopsAt != 0 && now - stopsAt < INTERVAL_MS) return;
        querying = true;
        String previous = stopsRaw;
        ui.worker(() -> {
            String raw = bridge.getStops("0");
            return Objects.equals(raw, previous) ? null : new Stops(raw, decode(raw));
        }, result -> {
            querying = false;
            stopsAt = SystemClock.elapsedRealtime();
            if (result == null) return;
            stopsRaw = result.raw;
            stops = result.entries;
            costRevision++;
            ui.invalidatePanels();
            maybePrompt();
        });
    }

    private void maybePrompt() {
        JSONObject prefs = current();
        long since = prefs.optLong("since");
        if (since <= 0 || prompt != null || ui.demo() || !ui.foreground || !ui.host.canPrompt() || !ask() || !parked()) return;
        JSONObject paid = prefs.optJSONObject("paid"), skipped = prefs.optJSONObject("skipped");
        for (Stop stop : stops) {
            if (stop.time <= since || handled(stop, paid, skipped)) continue;
            show(stop);
            return;
        }
    }

    private static boolean handled(Stop stop, JSONObject paid, JSONObject skipped) {
        for (String key : stop.keys) {
            if (paid != null && paid.optDouble(key) > 0 || skipped != null && skipped.optBoolean(key)) return true;
        }
        return false;
    }

    private void show(Stop stop) {
        final double standing = defaultPrice(stop.charge);
        LinearLayout panel = new LinearLayout(ui.context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(ui.dp(18), ui.dp(8), ui.dp(18), 0);
        TextView readout = new TextView(ui.context);
        readout.setGravity(Gravity.CENTER);
        readout.setTextSize(29);
        readout.setText("R$ 0,00");
        panel.addView(readout);
        int[] cents = {0};
        String[][] layout = {{"1", "2", "3", "⌫"}, {"4", "5", "6", "C"}, {"7", "8", "9", "OK"}, {"0"}};
        for (String[] labels : layout) {
            LinearLayout row = new LinearLayout(ui.context);
            panel.addView(row, new LinearLayout.LayoutParams(-1, -2));
            for (String key : labels) {
                TextView button = new TextView(ui.context);
                button.setText(key);
                button.setTextSize(17);
                button.setMinHeight(ui.dp(48));
                button.setGravity(Gravity.CENTER);
                button.setContentDescription(key.equals("⌫") ? "Apagar" : key.equals("C") ? "Limpar" : key);
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
                size.setMargins(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
                row.addView(button, size);
                ui.styleButton(button, key.equals("OK"), true);
                button.setOnClickListener(v -> {
                    switch (key) {
                        case "⌫": cents[0] /= 10; break;
                        case "C": cents[0] = 0; break;
                        case "OK":
                            if (cents[0] > 0) answer(stop, cents[0] / 100d, true);
                            return;
                        default:
                            if (cents[0] < 10_000) cents[0] = cents[0] * 10 + Integer.parseInt(key);
                            break;
                    }
                    ui.text(readout, money(cents[0] / 100d));
                });
            }
        }
        double amount = stop.added(capacity(stop.charge));
        String line = amount > 0 ? NativePanelData.limit(amount, 1, stop.charge ? " kWh" : " L") + " · " : "";
        AlertDialog.Builder builder = new AlertDialog.Builder(ui.context)
                .setTitle(stop.charge ? "Recarga detectada" : "Abastecimento detectado")
                .setMessage(line + (stop.charge ? "Preço por kWh" : "Preço por litro"))
                .setView(panel)
                .setNegativeButton("Pular", (d, which) -> answer(stop, Double.NaN, false))
                .setOnCancelListener(d -> answer(stop, Double.NaN, false));
        if (NativePanelData.finite(standing)) {
            builder.setPositiveButton("Usar " + money(standing), (d, which) -> answer(stop, standing, false));
        }
        prompt = builder.create();
        prompt.setOnDismissListener(d -> prompt = null);
        prompt.show();
    }

    private void answer(Stop stop, double price, boolean setDefault) {
        JSONObject prefs = current();
        boolean known = price > 0 && price < 1000;
        String field = known ? "paid" : "skipped";
        JSONObject entries = prefs.optJSONObject(field);
        if (entries == null) entries = new JSONObject();
        for (String key : stop.keys) put(entries, key, known ? price : true);
        put(prefs, field, entries);
        if (known && setDefault) put(prefs, stop.charge ? "kwh" : "fuel", price);
        save();
        if (prompt != null) prompt.dismiss();
    }

    String cost(JSONObject trip) {
        if (trip == null) return "";
        long start = trip.optLong("startMs", System.currentTimeMillis());
        boolean demo = ui.energyData.demoHistory(ui) && trip != ui.energyData.live;
        Cost cost = costAt(trip, start, demo);
        if (!cost.known) return "";
        double total = cost.total();
        double distance = trip.optDouble("km", 0);
        return money(total) + (cost.partial ? " registrados" : "")
                + (distance >= .5 ? " · " + money(total / distance) + "/km" : "");
    }

    Cost periodCost(ArrayList<JSONObject> rows, boolean monthly) {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        format.setLenient(false);
        Cost sum = new Cost();
        boolean demo = ui.energyData.demoHistory(ui);
        for (JSONObject row : rows) {
            try {
                Date at = format.parse(row.optString("period") + (monthly ? "-15 12:00" : " 12:00"));
                if (at != null) sum.add(costAt(row, at.getTime(), demo));
            } catch (ParseException ignored) { /* Invalid aggregate period. */ }
        }
        return sum;
    }

    private Cost costAt(JSONObject row, long start, boolean demo) {
        return Cost.of(row, priceAt(false, start, demo), priceAt(true, start, demo));
    }

    static final class Cost {
        double fuel, electric;
        boolean known, knownFuel, knownElectric, partial;

        static Cost of(JSONObject row, double fuelPrice, double electricPrice) {
            double litres = Math.max(0, row.optDouble("fuelL", 0));
            double kwh = Math.max(0, row.optDouble("kwhOut", 0) - row.optDouble("kwhIn", 0));
            Cost value = new Cost();
            value.knownFuel = fuelPrice > 0;
            value.knownElectric = electricPrice > 0;
            if (value.knownFuel) value.fuel = fuelPrice * litres;
            if (value.knownElectric) value.electric = electricPrice * kwh;
            value.known = value.knownFuel || value.knownElectric;
            value.partial = (litres > .001 && !value.knownFuel) || (kwh > .001 && !value.knownElectric);
            return value;
        }
        double total() { return fuel + electric; }
        void add(Cost other) {
            fuel += other.fuel;
            electric += other.electric;
            knownFuel |= other.knownFuel;
            knownElectric |= other.knownElectric;
            known |= other.known;
            partial |= other.partial;
        }
    }

    private double priceAt(boolean charge, long time, boolean demo) {
        if (demo) {
            double price = defaultPrice(charge);
            return NativePanelData.finite(price) ? price : charge ? .95 : 6.29;
        }
        JSONObject terms = current();
        String model = NativePanelPower.variant(ui);
        if (timeline == null || timelineRevision != costRevision || !model.equals(timelineModel)) {
            timeline = new Timeline(stops, terms.optJSONObject("paid"), defaultPrice(false), defaultPrice(true),
                    capacity(false), capacity(true));
            timelineRevision = costRevision;
            timelineModel = model;
        }
        return timeline.at(charge, time);
    }

    static final class Timeline {
        private final Prices fuel, electric;

        Timeline(String stops, JSONObject paid, double fuelPrice, double electricityPrice, double tank, double battery) {
            this(decode(stops), paid, fuelPrice, electricityPrice, tank, battery);
        }

        private Timeline(ArrayList<Stop> stops, JSONObject paid, double fuelPrice, double electricityPrice,
                         double tank, double battery) {
            fuel = new Prices(fuelPrice, stops.size());
            electric = new Prices(electricityPrice, stops.size());
            for (Stop stop : stops) {
                Prices prices = stop.charge ? electric : fuel;
                double capacity = stop.charge ? battery : tank;
                double recorded = Double.NaN;
                if (paid != null) for (String key : stop.keys) {
                    recorded = paid.optDouble(key);
                    if (recorded > 0) break;
                }
                double remaining = NativePanelData.finite(stop.before) ? Math.max(0, stop.before) * capacity / 100 : 0;
                prices.add(stop.time, remaining, recorded, stop.added(capacity));
            }
        }

        double at(boolean charge, long time) { return (charge ? electric : fuel).at(time); }
    }

    private static final class Prices {
        final long[] times;
        final double[] values;
        final double defaultPrice;
        int count;

        Prices(double defaultPrice, int capacity) {
            this.defaultPrice = defaultPrice;
            times = new long[capacity];
            values = new double[capacity];
        }

        void add(long time, double remaining, double paid, double added) {
            double old = count == 0 ? defaultPrice : values[count - 1];
            times[count] = time;
            values[count++] = blend(old, remaining, paid > 0 ? paid : defaultPrice, added);
        }

        double at(long time) {
            int lo = 0, hi = count;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (times[mid] <= time) lo = mid + 1;
                else hi = mid;
            }
            return lo == 0 ? defaultPrice : values[lo - 1];
        }
    }

    double capacity(boolean charge) {
        String model = NativePanelPower.variant(ui);
        if (!charge) return model.equals("hev2") ? 60 : 55;
        if (model.equals("hev2")) return 1.6;
        return model.equals("phev19") ? 19 : 34;
    }

    static double blend(double old, double left, double price, double added) {
        if (!(price > 0 && added > 0)) return old;
        return old > 0 && left > 0 ? (left * old + added * price) / (left + added) : price;
    }

    static String money(double value) { return NativePanelData.finite(value) ? "R$ " + NativePanelData.format(value, 2) : "—"; }

    private static ArrayList<Stop> decode(String raw) {
        ArrayList<Stop> list = new ArrayList<>();
        try {
            JSONArray data = new JSONArray(raw);
            for (int i = 0; i < data.length(); i++) {
                JSONObject entry = data.optJSONObject(i);
                if (entry == null || entry.optLong("t") <= 0) continue;
                Stop stop = new Stop(entry);
                Stop last = list.isEmpty() ? null : list.get(list.size() - 1);
                if (last != null && last.charge == stop.charge && (stop.time - last.time < MERGE_MS || stop.start > 0 && stop.start == last.start)) {
                    last.keys.addAll(stop.keys);
                    if (NativePanelData.finite(stop.before)) {
                        last.before = NativePanelData.finite(last.before) ? Math.min(last.before, stop.before) : stop.before;
                    }
                    if (NativePanelData.finite(stop.after)) {
                        last.after = NativePanelData.finite(last.after) ? Math.max(last.after, stop.after) : stop.after;
                    }
                    if (NativePanelData.finite(stop.amount)) {
                        last.amount = NativePanelData.finite(last.amount) ? Math.max(last.amount, stop.amount) : stop.amount;
                    }
                } else list.add(stop);
            }
        } catch (JSONException ignored) {
            return new ArrayList<>();
        }
        return list;
    }

    private static void put(JSONObject object, String key, Object value) {
        try { object.put(key, value); }
        catch (JSONException invalid) { /* Unusable price. */ }
    }

    private static final class Stops {
        final String raw;
        final ArrayList<Stop> entries;
        Stops(String raw, ArrayList<Stop> entries) { this.raw = raw; this.entries = entries; }
    }

    private static final class Stop {
        final boolean charge;
        final long time, start;
        final ArrayList<String> keys = new ArrayList<>();
        double before, after, amount;
        Stop(JSONObject data) {
            charge = "charge".equals(data.optString("kind"));
            time = data.optLong("t");
            start = data.optLong("startMs");
            before = data.optDouble("before");
            after = data.optDouble("after");
            amount = data.optDouble("amount");
            keys.add((charge ? "charge:" : "refuel:") + time);
        }
        double added(double capacity) {
            if (!charge && amount > 0) return amount;
            return Math.max(0, after - before) * capacity / 100;
        }
    }
}
