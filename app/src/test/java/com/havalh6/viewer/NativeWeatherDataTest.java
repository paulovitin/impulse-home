package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeWeatherDataTest {
    @Test public void weatherCaptionsRetainEachFallback() {
        String[] icons = {"sunny", "night", "partly-cloudy", "fog", "lightning", "snowy", "pouring", "rainy", "cloudy"};
        String[] labels = {"Ensolarado", "Céu limpo", "Parcialmente nublado", "Neblina", "Trovoadas",
                "Neve", "Pancadas de chuva", "Chuva", "Nublado"};
        for (int i = 0; i < icons.length; i++) {
            assertEquals(labels[i], NativeWeather.title(icons[i]));
            assertEquals(labels[i], NativePanelClimateData.weatherCondition(icons[i]));
        }
        assertEquals("", NativePanelClimateData.weatherCondition("unknown"));
        assertEquals("Nublado", NativeWeather.title("unknown"));
    }

    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = 86_400_000L;

    @Test public void clearForecastDaysFollowSceneNightWhileMissingCodesStayBlank() throws Exception {
        JSONObject weather = new JSONObject().put("night", false);
        JSONObject day = new JSONObject().put("code", 0);
        assertEquals("sunny", NativeWeather.forecastIcon(weather, day));
        weather.put("night", true);
        assertEquals("night", NativeWeather.forecastIcon(weather, day));
        assertEquals("rainy", NativeWeather.forecastIcon(weather, day.put("code", 61)));
        assertEquals("", NativeWeather.forecastIcon(weather, new JSONObject()));
        assertEquals("", NativeWeather.forecastIcon(weather, null));
    }

    @Test public void eachSourceCanPublishBeforeTheOtherAndRetainsItsOwnExpiry() throws Exception {
        JSONObject weather = new JSONObject();
        NativeWeatherData.setAir(weather, 41, NOW);
        assertEquals(41, weather.getInt("pm"));
        assertFalse(weather.has("code"));
        NativeWeatherData.setForecast(weather, forecast(NOW + 1000));
        assertEquals(3, weather.getInt("code"));
        assertEquals(41, weather.getInt("pm"));
        assertEquals(1000, NativeWeatherData.expire(weather, NOW + DAY));
        assertFalse(weather.has("pm"));
        assertTrue(weather.has("days"));
        NativeWeatherData.setAir(weather, 18, NOW + DAY);
        assertEquals(DAY - 1000, NativeWeatherData.expire(weather, NOW + DAY + 1000));
        assertFalse(weather.has("code"));
        assertFalse(weather.has("days"));
        assertEquals(18, weather.getInt("pm"));
    }

    @Test public void refreshingALegacyForecastDoesNotProlongItsParticulateReading() throws Exception {
        JSONObject weather = forecast(NOW).put("pm", 24);
        NativeWeatherData.setForecast(weather, forecast(NOW + 1800));
        assertEquals(NOW, weather.getLong("pmAt"));
        assertEquals(1800, NativeWeatherData.expire(weather, NOW + DAY));
        assertFalse(weather.has("pm"));
        assertEquals(3, weather.getInt("code"));
    }

    private static JSONObject forecast(long at) throws Exception {
        return new JSONObject().put("at", at).put("code", 3).put("days", new JSONArray());
    }
}
