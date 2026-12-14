package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/** The additional climate controls that open with the popup's persisted wide mode. */
final class NativePanelClimateSidebar extends LinearLayout {
    private static final String WIDE = "h6_climate_popup_wide";
    private static final String WEATHER = "app.viewer.weather";
    private static final String[] DAYS = {"DOM", "SEG", "TER", "QUA", "QUI", "SEX", "SÁB"};

    private final NativePanels ui;
    private final LinearLayout primary, side;
    private final View edge;
    private boolean expanded;
    private Forecast weather;
    private int layoutMode = -1;
    private int edgeColor;

    static void mount(NativePanels.Panel panel, NativePanelClimate.Climate climate) {
        NativePanelClimateSidebar main = new NativePanelClimateSidebar(panel, climate);
        while (panel.body.getChildCount() > 0) {
            View child = panel.body.getChildAt(0);
            panel.body.removeViewAt(0);
            main.primary.addView(child);
        }
        panel.body.addView(main, new LayoutParams(-1, -2));
    }

    private NativePanelClimateSidebar(NativePanels.Panel panel, NativePanelClimate.Climate climate) {
        super(panel.getContext());
        ui = panel.ui;
        primary = column();
        edge = new View(getContext());
        side = column();
        addView(primary, new LayoutParams(-1, -2));
        addView(edge, new LayoutParams(ui.dp(1), -1));
        addView(side, new LayoutParams(-1, -2));

        panel.bind(() -> {
            boolean wide = "1".equals(ui.host.legacyPreference(WIDE, "0"));
            if (expanded != wide) {
                expanded = wide;
                requestLayout();
            }
            if (!expanded) return;
            // Panel.paint also runs the bindings appended during this first expansion.
            if (weather == null) buildSide(panel, climate);
            int outline = ui.outline();
            if (edgeColor != outline) {
                edgeColor = outline;
                edge.setBackgroundColor(outline);
            }
            if (isShown()) weather.refresh();
        });
    }

    private void buildSide(NativePanels.Panel panel, NativePanelClimate.Climate climate) {
        section(panel, "QUALIDADE DO AR", NativePanelClimateGlyph.Kind.AIR_QUALITY);
        LinearLayout top = row(side);
        LinearLayout quality = column();
        top.addView(quality, new LayoutParams(0, -2, 1));
        TextView amount = text(panel, quality, "—", 35, false);
        TextView source = text(panel, quality, "PM2.5", 10, true);
        source.setTag("climate:air-quality-source");
        TextView score = text(panel, quality, "", 10, false);
        LinearLayout forecast = row(top);
        forecast.setLayoutParams(new LayoutParams(0, -2, 2));
        weather = new Forecast(panel, climate, forecast, amount, source, score);

        section(panel, "AJUSTES", NativePanelClimateGlyph.Kind.SETTINGS);
        LinearLayout first = row(side);
        setting(panel, first, climate, "car.hvac.setting.auto_defrost_enable", "Desembaçamento automático", "", "1");
        setting(panel, first, climate, "car.hvac.setting.limit_enable", "Limite de bateria",
                "Desliga frio e calor com a bateria baixa", "1");
        LinearLayout second = row(side);
        setting(panel, second, climate, "app.impulse.max_ac_on_unlock", "Máx. A/C ao destravar",
                "Impulse: resfria a cabine quente ao abrir o carro", "0");
        setting(panel, second, climate, "app.impulse.seat_vent_with_ac", "Ventilar bancos com o A/C",
                "Impulse: liga a ventilação junto do A/C", "0");

        LinearLayout devices = row(side);
        NativePanelClimate.toggle(panel, devices, climate, NativePanelClimate.ANION, "Ionizador", "Ionizador", "1", false);
        NativePanelClimate.toggle(panel, devices, climate, "car.hvac.aqs_enable", "Qualidade do ar", "Qualidade do ar", "1", false);
        section(panel, "CONFORTO AUTOMÁTICO", null);
        NativePanelClimate.choices(panel, row(side), climate, "car.hvac.setting.comfort_curve",
                "2", 1, "Eco", "Padrão", "Forte");
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int mode = NativePanelClimateData.popupLayout(expanded, MeasureSpec.getSize(widthSpec), ui.dp(730));
        if (mode != layoutMode) {
            layoutMode = mode;
            boolean horizontal = mode == NativePanelClimateData.WIDE;
            setOrientation(horizontal ? HORIZONTAL : VERTICAL);
            edge.setVisibility(horizontal ? VISIBLE : GONE);
            side.setVisibility(mode == NativePanelClimateData.STANDARD ? GONE : VISIBLE);
            primary.setLayoutParams(horizontal ? new LayoutParams(0, -2, 5) : new LayoutParams(-1, -2));
            LayoutParams sideParams = horizontal ? new LayoutParams(0, -2, 4) : new LayoutParams(-1, -2);
            if (horizontal) {
                sideParams.setMarginStart(ui.dp(16));
                LayoutParams divider = (LayoutParams) edge.getLayoutParams();
                divider.setMarginStart(ui.dp(16));
                edge.setLayoutParams(divider);
            } else {
                sideParams.topMargin = ui.dp(12);
            }
            side.setLayoutParams(sideParams);
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(getContext());
        column.setOrientation(VERTICAL);
        return column;
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout row = new LinearLayout(getContext());
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, new LayoutParams(-1, -2));
        return row;
    }

    private void section(NativePanels.Panel panel, String name, NativePanelClimateGlyph.Kind icon) {
        TextView heading = text(panel, side, name, 11, true);
        heading.setPadding(0, ui.dp(10), 0, ui.dp(6));
        heading.setLetterSpacing(.08f);
        if (icon != null) {
            NativePanelClimateGlyph glyph = new NativePanelClimateGlyph(ui, icon, 22);
            glyph.besideText(heading);
            panel.bind(() -> { if (expanded) glyph.update(true, true); });
        }
    }

    private static TextView text(NativePanels.Panel panel, LinearLayout parent, String label, int size, boolean muted) {
        TextView text = panel.text(label, size, muted);
        parent.addView(text, new LayoutParams(-1, -2));
        return text;
    }

    private void setting(NativePanels.Panel panel, LinearLayout row, NativePanelClimate.Climate climate,
                         String key, String title, String summary, String example) {
        NativePanelClimateSwitch button = new NativePanelClimateSwitch(ui);
        button.setTag("climate:setting:" + key);
        if (summary.isEmpty()) {
            button.setText(title);
        } else {
            SpannableString label = new SpannableString(title + "\n" + summary);
            label.setSpan(new RelativeSizeSpan(.84f), title.length() + 1, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            button.setText(label);
        }
        Runnable refresh = () -> button.update(climate.enabled(), climate.running(), climate.selected(key, example));
        button.setOnClickListener(view -> {
            if (climate.enabled()) ui.write(key, climate.selected(key, example) ? "0" : "1");
            refresh.run();
        });
        panel.cell(row, button);
        panel.bind(() -> { if (expanded) refresh.run(); });
        NativePanelClimate.pulse(panel, button, climate, key);
    }

    private static final class Forecast {
        private final NativePanels ui;
        private final NativePanelClimate.Climate climate;
        private final TextView amount, source, score;
        private final Day[] days = new Day[4];
        private final Calendar calendar = Calendar.getInstance();
        private JSONObject forecast;
        private String lastRaw;
        private String lastOutside;
        private int weekDay = -1;
        private boolean lastNight;
        private double lastPm = Double.NaN;
        private boolean lastCabin;

        Forecast(NativePanels.Panel panel, NativePanelClimate.Climate climate, LinearLayout row,
                 TextView amount, TextView source, TextView score) {
            ui = panel.ui;
            this.climate = climate;
            this.amount = amount;
            this.source = source;
            this.score = score;
            for (int i = 0; i < days.length; i++) days[i] = new Day(panel, row, i == 0);
        }

        void refresh() {
            String raw = ui.read(WEATHER);
            boolean newForecast = !raw.equals(lastRaw);
            if (newForecast) {
                lastRaw = raw;
                forecast = NativePanelRange.parse(raw);
            }
            double cabinPm = NativePanelData.number(ui.value("car.hvac.pm2.5_value", "8"));
            boolean cabin = NativePanelClimateData.cabinAir(climate.running(), cabinPm);
            double pm = cabin ? cabinPm : forecast == null ? Double.NaN : forecast.optDouble("pm");
            if (newForecast || cabin != lastCabin || Double.compare(pm, lastPm) != 0) {
                lastCabin = cabin;
                lastPm = pm;
                String quality = NativePanelClimateData.airQuality(pm);
                ui.text(amount, quality.isEmpty() ? "—" : NativePanelData.limit(pm, 0, ""));
                ui.text(source, quality.isEmpty() ? "PM2.5" : cabin ? "PM2.5 · CABINE" : "PM2.5 · FORA");
                ui.text(score, quality);
            }
            int good = ui.night() ? 0xff68dbaa : 0xff136a51;
            if (score.getCurrentTextColor() != good) score.setTextColor(good);

            calendar.setTimeInMillis(System.currentTimeMillis());
            int day = calendar.get(Calendar.DAY_OF_WEEK) - 1;
            boolean night = ui.night();
            String outside = NativePanelClimate.sensor(ui, NativePanelClimate.OUTSIDE, "27");
            if (newForecast || day != weekDay || night != lastNight || !outside.equals(lastOutside)) {
                weekDay = day;
                lastNight = night;
                lastOutside = outside;
                days[0].show("HOJE", forecast == null ? "" : forecast.optString("icon"), outside);
                JSONArray items = forecast == null ? null : forecast.optJSONArray("days");
                for (int i = 1; i < days.length; i++) {
                    JSONObject item = items == null ? null : items.optJSONObject(i - 1);
                    String name = DAYS[(day + i) % DAYS.length];
                    days[i].show(item == null ? name : item.optString("d", name),
                            NativeWeather.forecastIcon(forecast, item),
                            item == null ? "—" : NativePanelData.limit(item.optDouble("max"), 0, "°"));
                }
            }
            days[0].tint(ui.accent());
            for (int i = 1; i < days.length; i++) days[i].tint(ui.ink());
        }
    }

    private static final class Day {
        private final NativePanels ui;
        private final TextView name, degrees;
        private final ImageView icon;
        private final boolean today;
        private String asset = "";
        private int tint;

        Day(NativePanels.Panel panel, LinearLayout row, boolean today) {
            ui = panel.ui;
            this.today = today;
            LinearLayout cell = new LinearLayout(panel.getContext());
            cell.setOrientation(VERTICAL);
            cell.setGravity(Gravity.CENTER);
            row.addView(cell, new LayoutParams(0, -2, 1));
            name = text(panel, cell, "", 10, !today);
            name.setGravity(Gravity.CENTER);
            icon = new ImageView(ui.context);
            cell.addView(icon, new LayoutParams(ui.dp(25), ui.dp(25)));
            degrees = text(panel, cell, "—", 15, false);
            degrees.setGravity(Gravity.CENTER);
        }

        void tint(int color) {
            if (today && name.getCurrentTextColor() != color) name.setTextColor(color);
            if (tint != color) {
                tint = color;
                icon.setColorFilter(color);
            }
        }

        void show(String date, String sky, String temperature) {
            ui.text(name, date);
            ui.text(degrees, temperature);
            if (asset.equals(sky)) return;
            asset = sky;
            if (sky.isEmpty()) {
                icon.setImageBitmap(null);
                icon.setContentDescription(null);
            } else {
                icon.setContentDescription(NativePanelClimateData.weatherCondition(sky));
                ui.art.load("ui/icons/weather/" + sky + ".png", (Bitmap bitmap) -> {
                    if (asset.equals(sky)) icon.setImageBitmap(bitmap);
                });
            }
        }
    }
}
