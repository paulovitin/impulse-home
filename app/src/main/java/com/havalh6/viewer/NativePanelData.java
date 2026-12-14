package com.havalh6.viewer;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Telemetry conversions shared by the panel views. */
final class NativePanelData {
    private static final Locale PT = new Locale("pt", "BR");
    private static final Pattern NUMBER_PREFIX = Pattern.compile(
            "[+-]?(?:[0-9]+(?:[.][0-9]*)?|[.][0-9]+)(?:[eE][+-]?[0-9]+)?");
    static final String DASH = "—";

    private NativePanelData() {}

    static boolean finite(double value) { return !Double.isNaN(value) && !Double.isInfinite(value); }

    static double number(String raw) {
        if (raw == null || raw.trim().isEmpty()) return Double.NaN;
        try {
            double value = Double.parseDouble(raw.trim().replace(',', '.'));
            return finite(value) ? value : Double.NaN;
        } catch (NumberFormatException ignored) {
            return Double.NaN;
        }
    }

    // As in _carNumber, an optional brace pair carries its value in the
    // second field. Accept unit suffixes only for these display readings.
    static double carNumber(String raw) {
        if (raw == null) return Double.NaN;
        String text = raw.trim();
        if (text.startsWith("{")) {
            int comma = text.indexOf(',');
            text = text.substring(comma < 0 ? 1 : comma + 1).trim();
        }
        Matcher prefix = NUMBER_PREFIX.matcher(text);
        return prefix.lookingAt() ? number(prefix.group()) : Double.NaN;
    }

    static double[] vector(String raw) {
        if (raw == null || raw.trim().isEmpty()) return new double[0];
        String[] fields = raw.trim().replace("{", "").replace("}", "").replace("[", "").replace("]", "").split(",", -1);
        double[] values = new double[fields.length];
        for (int i = 0; i < fields.length; i++) values[i] = number(fields[i]);
        return values;
    }

    static double at(double[] values, int index) {
        return index < values.length ? values[index] : Double.NaN;
    }

    static boolean equivalent(String a, String b) {
        if (a.equals(b)) return true;
        double x = number(a);
        return finite(x) && x == number(b);
    }

    static boolean on(String raw) {
        return "1".equals(raw) || "true".equalsIgnoreCase(raw) || "ready".equalsIgnoreCase(raw);
    }

    static String limit(double value, int digits, String unit) {
        return finite(value) ? format(value, digits) + unit : DASH;
    }

    static String format(double value, int digits) {
        if (!finite(value)) return DASH;
        if (digits == 0) return Long.toString(Math.round(value));
        return String.format(PT, digits == 1 ? "%.1f" : "%.2f", value);
    }

    static double clamp(double v, double min, double max) { return Math.min(max, Math.max(min, v)); }

    static double truncate(double value, int digits) {
        if (!finite(value)) return Double.NaN;
        double scale = digits == 1 ? 10 : 1;
        return (long) (value * scale) / scale;
    }

    static double percent(double n) { return n < 0 || n > 100 ? Double.NaN : n; }

    static int color(String raw, int fallback) {
        if (raw == null || raw.length() != 7 || raw.charAt(0) != '#') return fallback;
        int rgb = 0;
        for (int i = 1; i < raw.length(); i++) {
            char c = raw.charAt(i);
            int digit;
            if (c >= '0' && c <= '9') digit = c - '0';
            else {
                c = (char) (c | 0x20);
                if (c < 'a' || c > 'f') return fallback;
                digit = c - 'a' + 10;
            }
            rgb = (rgb << 4) | digit;
        }
        return 0xff000000 | rgb;
    }

    static String first(String... options) {
        for (String option : options) if (option != null && !option.trim().isEmpty()) return option;
        return "";
    }

    static String duration(long millis) {
        if (millis < 0) return DASH;
        long minutes = millis / 60000;
        return minutes >= 60 ? minutes / 60 + " h " + minutes % 60 + " min" : minutes + " min";
    }

    static double packPower(double voltage, double current) {
        return voltage >= 50 && finite(current) ? voltage * current / 1000 : Double.NaN;
    }
}
