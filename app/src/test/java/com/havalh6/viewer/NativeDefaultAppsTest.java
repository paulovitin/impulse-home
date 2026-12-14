package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class NativeDefaultAppsTest {
    @Test public void invalidDefaultDoesNotMarkCardOrOfferClear() throws Exception {
        for (String bad : new String[]{"", "com", ".carplay", "com..player", "a.1bad", "com.carplay!", "a.b\n"}) {
            JSONObject saved = new JSONObject()
                    .put("navigation", new JSONObject().put("packageName", bad))
                    .put("media", new JSONObject().put("packageName", "a.Player_2").put("label", ""));
            JSONObject loaded = NativeDefaultApps.load(saved.toString());
            assertFalse(bad, loaded.has("navigation"));
            assertEquals("a.Player_2", loaded.getJSONObject("media").getString("label"));
        }
        assertFalse(NativeDefaultApps.valid(12.5));
        assertEquals(0, NativeDefaultApps.load("broken").length());
    }

    @Test public void projectionAndLongLabelsSurviveRestore() throws Exception {
        String name = "12345678901234567890123456789012345678901";
        JSONObject saved = new JSONObject()
                .put("navigation", new JSONObject().put("packageName", "com.ts.carplay.app").put("label", JSONObject.NULL))
                .put("media", new JSONObject().put("packageName", "a.player").put("label", name));
        JSONObject loaded = NativeDefaultApps.load(saved.toString());
        assertEquals("com.ts.carplay.app", loaded.getJSONObject("navigation").getString("label"));
        assertEquals(name.substring(0, 40), loaded.getJSONObject("media").getString("label"));
    }
}
