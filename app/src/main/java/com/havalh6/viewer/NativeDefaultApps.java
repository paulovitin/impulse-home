package com.havalh6.viewer;

import org.json.JSONObject;

import java.util.regex.Pattern;

/** Same rules for restored card preferences and fresh choices as _loadDefaultApps. */
final class NativeDefaultApps {
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");

    private NativeDefaultApps() {}

    static boolean valid(Object pkg) {
        return pkg instanceof String && PACKAGE.matcher((String) pkg).matches();
    }

    static JSONObject load(String raw) {
        JSONObject saved = NativeDesktopStore.parse(raw);
        normalize(saved, "media");
        normalize(saved, "navigation");
        return saved;
    }

    private static void normalize(JSONObject saved, String kind) {
        JSONObject row = saved.optJSONObject(kind);
        if (row == null || !valid(row.opt("packageName"))) {
            saved.remove(kind);
            return;
        }
        Object name = row.opt("label");
        String label = name == null || name == JSONObject.NULL || Boolean.FALSE.equals(name)
                || (name instanceof Number && ((Number) name).doubleValue() == 0)
                ? "" : name.toString();
        if (label.isEmpty()) label = row.optString("packageName");
        NativeDesktopStore.put(row, "label", label.substring(0, Math.min(label.length(), 40)));
    }
}
