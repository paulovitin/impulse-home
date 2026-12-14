package com.havalh6.viewer;

import org.json.JSONException;
import org.json.JSONObject;

/** Independently timed forecast and particulate readings in the shared weather cache. */
final class NativeWeatherData {
    private static final long STALE_MS = 86_400_000L;

    private NativeWeatherData() {}

    static void setForecast(JSONObject cache, JSONObject forecast) throws JSONException {
        // Older caches timestamped both readings with the forecast timestamp.
        if (cache.has("pm") && !cache.has("pmAt")) cache.put("pmAt", cache.optLong("at"));
        cache.put("at", forecast.getLong("at"));
        cache.put("code", forecast.getInt("code"));
        cache.put("days", forecast.getJSONArray("days"));
    }

    static void setAir(JSONObject cache, long pm, long at) throws JSONException {
        cache.put("pm", pm);
        cache.put("pmAt", at);
    }

    /** Removes expired readings and returns the delay until the next reading expires. */
    static long expire(JSONObject cache, long now) {
        long sky = cache.optLong("at");
        long air = cache.optLong("pmAt", sky);
        long untilSky = cache.has("code") ? untilExpiry(sky, now) : 0;
        long untilAir = cache.has("pm") ? untilExpiry(air, now) : 0;
        if (untilSky == 0) {
            cache.remove("at");
            cache.remove("code");
            cache.remove("days");
        }
        if (untilAir == 0) {
            cache.remove("pm");
            cache.remove("pmAt");
        }
        if (untilSky == 0 || untilAir == 0) return Math.max(untilSky, untilAir);
        return Math.min(untilSky, untilAir);
    }

    private static long untilExpiry(long at, long now) {
        return at <= 0 || at > now ? 0 : Math.max(0, STALE_MS - (now - at));
    }
}
