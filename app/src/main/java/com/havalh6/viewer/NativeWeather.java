package com.havalh6.viewer;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Weather for the climate tile. PlaceGlance already rounds fixes to two decimals. */
final class NativeWeather {
    private static final long REFRESH_MS = 1800000;
    private static final String[] WEEK = {"DOM","SEG","TER","QUA","QUI","SEX","SÁB"};
    private final NativeHome home;
    private final boolean demo;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable expire = this::publish;
    private JSONObject weather = new JSONObject();
    private long fetched = -REFRESH_MS;
    private double lat, lon;
    private int pending;
    private boolean night, closed;

    NativeWeather(NativeHome home,boolean demo) {
        this.home = home;
        this.demo = demo;
        try {
            if (demo) {
                Calendar day = Calendar.getInstance();
                JSONArray days = new JSONArray();
                int[] codes = {3,80,0,61};
                int[] max = {29,27,31,24};
                for (int i=0;i<4;i++) {
                    day.add(Calendar.DATE,1);
                    days.put(day(day,codes[i],max[i]));
                }
                weather = new JSONObject().put("at",System.currentTimeMillis()).put("code",1)
                        .put("pm",11).put("days",days).put("demo",true);
            } else {
                weather = new JSONObject(home.desktop.legacyPreference("h6_weather","{}"));
            }
        } catch (JSONException ignored) {}
    }

    void setNight(boolean night) {
        if (night != this.night || home.read("app.viewer.weather").isEmpty()) {
            this.night = night;
            publish();
        }
    }

    void onFix(String place) {
        if (demo || closed || pending != 0) return;
        try {
            JSONObject fix = new JSONObject(place);
            double la = fix.getDouble("lat"), lo = fix.getDouble("lon");
            if (!(Math.abs(la)<=90 && Math.abs(lo)<=180)) return;
            long now = SystemClock.elapsedRealtime();
            if (Math.abs(la-lat)<=.05 && Math.abs(lo-lon)<=.05 && now-fetched<REFRESH_MS) return;
            pending = 2;
            fetched = now;
            lat = Math.round(la*100)/100.0;
            lon = Math.round(lo*100)/100.0;
            String params = "?latitude="+lat+"&longitude="+lon+"&timezone=auto";
            io.execute(() -> fetchForecast(params));
            io.execute(() -> fetchAir(params));
        } catch (JSONException ignored) {}
    }

    private void fetchForecast(String params) {
        JSONObject result = null;
        try {
            JSONObject data = read("https://api.open-meteo.com/v1/forecast"+params
                    +"&current=weather_code&daily=weather_code,temperature_2m_max&forecast_days=5");
            JSONObject daily = data.getJSONObject("daily");
            JSONArray dates = daily.getJSONArray("time");
            SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd",Locale.ROOT);
            Calendar when = Calendar.getInstance();
            JSONArray days = new JSONArray();
            for (int i=1;i<Math.min(5,dates.length());i++) {
                when.setTime(fmt.parse(dates.getString(i)));
                days.put(day(when,daily.getJSONArray("weather_code").getInt(i),
                        (int)Math.round(daily.getJSONArray("temperature_2m_max").getDouble(i))));
            }
            result = new JSONObject().put("at",System.currentTimeMillis())
                    .put("code",data.getJSONObject("current").getInt("weather_code")).put("days",days);
        } catch (IOException | JSONException | java.text.ParseException ignored) {
            // Keep the last successful forecast until it expires.
        }
        JSONObject fresh = result;
        main.post(() -> {
            pending--;
            if (closed || fresh == null) return;
            try {
                NativeWeatherData.setForecast(weather, fresh);
                publishAndSave();
            } catch (JSONException ignored) {}
        });
    }

    private void fetchAir(String params) {
        double reading = Double.NaN;
        try {
            JSONObject air = read("https://air-quality-api.open-meteo.com/v1/air-quality"+params+"&current=pm2_5");
            reading = air.getJSONObject("current").optDouble("pm2_5");
        } catch (IOException | JSONException ignored) {
            // Keep the last particulate reading until it expires.
        }
        double pm = reading;
        long at = System.currentTimeMillis();
        main.post(() -> {
            pending--;
            if (closed || !Double.isFinite(pm) || pm < 0) return;
            try {
                NativeWeatherData.setAir(weather, Math.round(pm), at);
                publishAndSave();
            } catch (JSONException ignored) {}
        });
    }

    private void publishAndSave() {
        publish();
        home.desktop.setLegacyPreference("h6_weather",weather.toString());
    }

    private static JSONObject day(Calendar day,int code,int max) throws JSONException {
        return new JSONObject().put("d",WEEK[day.get(Calendar.DAY_OF_WEEK)-1]).put("code",code).put("max",max);
    }

    private static JSONObject read(String address) throws IOException,JSONException {
        HttpURLConnection connection = (HttpURLConnection)new URL(address).openConnection();
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        connection.setInstanceFollowRedirects(false);
        try {
            if (connection.getResponseCode()!=200) throw new IOException("Forecast unavailable");
            try (BufferedReader input = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder buffer = new StringBuilder();
                char[] chars = new char[2048];
                int length;
                while ((length=input.read(chars))!=-1) {
                    if (buffer.length()+length>65536) throw new IOException("Forecast too large");
                    buffer.append(chars,0,length);
                }
                return new JSONObject(buffer.toString());
            }
        } finally { connection.disconnect(); }
    }

    private void publish() {
        if (closed) return;
        main.removeCallbacks(expire);
        long nextExpiry = demo ? 0 : NativeWeatherData.expire(weather, System.currentTimeMillis());
        if (!weather.has("code") && !weather.has("pm")) {
            home.setSignal("app.viewer.weather","");
            return;
        }
        try {
            JSONArray days = weather.optJSONArray("days");
            StringBuilder label = new StringBuilder();
            for (int i=0;days!=null && i<days.length();i++) {
                if (i>0) label.append("   ");
                JSONObject item = days.getJSONObject(i);
                label.append(item.getString("d")).append(' ').append(item.getInt("max")).append('°');
            }
            String sky = weather.has("code") ? icon(weather.optInt("code"),night) : "";
            JSONObject info = new JSONObject(weather.toString()).put("icon",sky).put("night",night)
                    .put("current",sky.isEmpty() ? "" : title(sky)).put("forecast",label.toString());
            home.setSignal("app.viewer.weather",info.toString());
            if (nextExpiry > 0) main.postDelayed(expire,nextExpiry);
        } catch (JSONException ignored) {}
    }

    // Forecast icons follow the scene lighting even when the widget theme is overridden.
    static String forecastIcon(JSONObject weather, JSONObject day) {
        if (day == null || day.isNull("code")) return "";
        int code = day.optInt("code", -1);
        return code < 0 ? "" : icon(code, weather != null && weather.optBoolean("night"));
    }

    static String icon(int code,boolean night) {
        if (code==0) return night ? "night" : "sunny";
        if (code<=2) return "partly-cloudy";
        if (code==45 || code==48) return "fog";
        if (code>=95) return "lightning";
        if (code>=71 && code<=77) return "snowy";
        if (code>=80 && code<=82) return "pouring";
        if (code>=51 && code<=67) return "rainy";
        return "cloudy";
    }

    private static String title(String icon) {
        switch (icon) {
            case "sunny": return "Ensolarado";
            case "night": return "Céu limpo";
            case "partly-cloudy": return "Parcialmente nublado";
            case "fog": return "Neblina";
            case "lightning": return "Trovoadas";
            case "snowy": return "Neve";
            case "pouring": return "Pancadas de chuva";
            case "rainy": return "Chuva";
            default: return "Nublado";
        }
    }
    void release() {
        closed = true;
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
    }
}
