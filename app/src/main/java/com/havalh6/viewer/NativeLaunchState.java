package com.havalh6.viewer;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Cold-start cache keys. Include the scene and framing, excluding unrelated dashboard settings. */
final class NativeLaunchState {
    private static final String[] APPEARANCE = {
        "modelTrim", "carColor", "paintFinish", "windowTint", "plateOn", "plateText", "carHeightOffset",
        "hdriKey", "exposure", "lightIntensity", "nightKeepDayLighting", "grade", "groundShadow",
        "camOrthoEnabled", "camFov", "wheelSizeInch", "selectedCatalogKey", "wheelDepthOffset",
        "wheelTintOverride", "wheelColor", "brakeColor", "wheelMetalness", "wheelRoughness"
    };
    private int request;
    private boolean released;
    private long previewRemaining, previewDeadline;

    // NativeSceneView stops submitting frames during pause. Only spend the
    // restore timeout while a matching frame can be presented.
    void mountPreview() { previewRemaining = 5000; }

    long resumePreview(long uptime) {
        previewDeadline = uptime + previewRemaining;
        return previewDeadline;
    }

    void pausePreview(long uptime) {
        previewRemaining = Math.max(0L,previewDeadline - uptime);
    }

    int begin() { return ++request; }
    void cancel() { request++; }
    void release() { released = true; }
    boolean active(int token) { return !released && request==token; }

    private static String option(JSONObject options,String key,String fallback) {
        // Android writes 20.0f as 20. Compare the same diameter before and after
        // a settings round trip without coercing string values such as plates.
        Object raw = options.opt(key);
        if (raw instanceof Number) {
            Number value = (Number)raw;
            if (value.doubleValue()==value.longValue()) return Long.toString(value.longValue());
        }
        return options.optString(key,fallback);
    }

    static String signature(NativeDesktopStore store,JSONObject camera,String trim,boolean night,
                            boolean xray,int width,int height,int version) {
        NativeDesktopStore.Desktop desktop = store.active();
        int[] gap = NativeDesktopStore.carColumns(desktop.widgetsEnabled
                ? desktop.widgets : java.util.Collections.emptyList());
        StringBuilder key = new StringBuilder("scene6");
        key.append('|').append(version).append('|').append(desktop.id).append('|').append(trim)
                .append('|').append(night).append('|').append(xray).append('|').append(width).append('x').append(height)
                .append('|').append(desktop.fill()).append('|').append(desktop.widgetsEnabled)
                .append('|').append(gap[0]).append('/').append(gap[1]).append('|').append(camera)
                .append('|').append(store.options.optString("nativeWheel_"+trim,""))
                .append('|').append(store.legacyKeys.optString("h6_fog_v2",""));
        for (String field : APPEARANCE) {
            String value = option(store.options,field,"");
            if ("wheelSizeInch".equals(field))
                value = option(store.options,"nativeWheelSize_"+trim,value);
            key.append('|').append(value.length()).append(':').append(value);
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder encoded = new StringBuilder(64);
            for (byte b : digest) encoded.append(Integer.toHexString((b & 255) | 256),1,3);
            return encoded.toString();
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
}
