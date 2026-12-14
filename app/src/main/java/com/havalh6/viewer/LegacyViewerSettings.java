package com.havalh6.viewer;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * One-time upgrade from the packaged viewer. Read only known Impulse preferences from the
 * app's own origin. Never open the original database for writing or run recovery.
 */
final class LegacyViewerSettings {
    private static final String ORIGIN = "_https://appassets.androidplatform.net\u0000";
    private static final String[] KEYS = {
            "settings_v1","desktops_v1","widgets","setup_completed","first_run_completed",
            "default_apps","custom_cam_v1","layout_cam_v1","custom_accents_v1","wallpaper_favorites_v1",
            "climate_popup_wide","tire_display_v1","range_card_style","range_popup_wide",
            "range_source_mode","range_unit","energy_chart_density","energy_chart_span","fog_v2",
            "energy_ev_unit","energy_fuel_basis","energy_fuel_unit","energy_halts",
            "energy_popup_wide","energy_prices"
    };
    private LegacyViewerSettings() {}

    static byte[] key(String name,boolean latin) {
        byte[] prefix = ORIGIN.getBytes(StandardCharsets.UTF_8);
        byte[] suffix = name.getBytes(latin ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_16LE);
        byte[] bytes = new byte[prefix.length+1+suffix.length];
        System.arraycopy(prefix,0,bytes,0,prefix.length);
        bytes[prefix.length] = (byte)(latin ? 1 : 0);
        System.arraycopy(suffix,0,bytes,prefix.length+1,suffix.length);
        return bytes;
    }

    static String value(byte[] raw) {
        if (raw == null || raw.length==0 || raw.length>524289) return null;
        if (raw[0]==1) return new String(raw,1,raw.length-1,StandardCharsets.ISO_8859_1);
        if (raw[0]!=0 || raw.length%2==0) return null;
        return new String(raw,1,raw.length-1,StandardCharsets.UTF_16LE);
    }

    static String read(File source) throws IOException,JSONException {
        if (!new File(source,"CURRENT").isFile()) return "";
        Map<String,byte[][]> keys = new LinkedHashMap<>();
        for (String suffix : KEYS) {
            String name = "h6_"+suffix;
            keys.put(name,new byte[][]{key(name,true),key(name,false)});
        }
        JSONObject settings = new JSONObject();
        for (Map.Entry<String,byte[]> entry : LegacyLevelDb.read(source,keys).entrySet()) {
            String text = value(entry.getValue());
            if (text!=null && text.length()<=262144) settings.put(entry.getKey(),text);
        }
        if (settings.length() == 0) return "";
        return new JSONObject().put("v",1).put("keys",settings).toString();
    }
}
