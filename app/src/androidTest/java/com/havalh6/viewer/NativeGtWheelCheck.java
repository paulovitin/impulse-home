package com.havalh6.viewer;

import android.content.SharedPreferences;
import android.os.Bundle;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Arrays;
import java.util.function.Supplier;

/** Compare the GT loaded at launch with a GT installed over a live HEV. */
final class NativeGtWheelCheck {
    // Both HEV and PHEV use the HEV body. Only a fresh renderer can load the GT directly.
    static void launch(NativeBenchmark runner, Runnable start, Supplier<NativeHome> current)
            throws JSONException {
        SharedPreferences prefs = runner.getTargetContext().getSharedPreferences("h6_native_desktops", 0);
        String original = prefs.getString("store", null);
        if (original == null) throw new AssertionError("Set up the DEMO desktop first");
        JSONObject root = new JSONObject(original);
        JSONObject options = root.getJSONObject("nativeOptions");
        Object saved = options.opt("modelTrim");
        options.put("modelTrim", "gt");
        try {
            prefs.edit().putString("store", root.toString()).apply();
            start.run();
        } finally {
            try {
                runner.runOnMainSync(() -> {
                    NativeHome home = current.get();
                    if (home != null) home.put("modelTrim", saved);
                });
            } finally {
                if (!prefs.edit().putString("store", original).commit())
                    throw new AssertionError("Could not restore the preview desktop");
            }
        }
    }

    static void verify(NativeBenchmark runner, NativeHome home) throws IOException {
        NativeBodyFrameCheck sweep = new NativeBodyFrameCheck(runner, home, "gt-wheels");
        String saved = sweep.startPose();
        try {
            requireStockGt(home);
            sweep.prepare();
            int[] direct = profile(sweep, "direct");
            runner.loadTrim("hev");
            sweep.prepare();
            sweep.capture("side", "source", 1);
            runner.loadTrim("gt");
            requireStockGt(home);
            sweep.prepare();
            int[] switched = profile(sweep, "switched");

            compare(runner, direct, switched);
        } finally {
            try {
                if (!"gt".equals(home.trim())) runner.loadTrim("gt");
            } finally {
                runner.runOnMainSync(() -> sweep.restore(saved));
            }
        }
    }

    private static void requireStockGt(NativeHome home) {
        if (!"gt".equals(home.trim()) || !"stock".equals(home.selectedWheel()))
            throw new AssertionError("Expected the GT with stock wheels");
    }

    private static int[] profile(NativeBodyFrameCheck sweep, String name) throws IOException {
        int[] pixels = new int[1920 * 720];
        sweep.capture("side", name, 1, pixels);
        return pixels;
    }

    private static void compare(NativeBenchmark runner, int[] direct, int[] switched) {
        int[] front = new int[4], rear = new int[4];
        int outside = 0, peak = 0, alphaPeak = 0, outsideAlpha = 0;
        long outsideError = 0;
        for (int i = 0; i < direct.length; i++) {
            int a = direct[i], b = switched[i];
            if (a == b) continue;
            int alpha = a >>> 24, beta = b >>> 24;
            int opacity = Math.abs(alpha - beta);
            int error = opacity * 255;
            for (int shift = 0; shift <= 16; shift += 8) {
                int delta = ((a >> shift) & 255) * alpha - ((b >> shift) & 255) * beta;
                error = Math.max(error, Math.abs(delta));
            }
            if (error == 0) continue;
            alphaPeak = Math.max(alphaPeak, opacity);

            // Axle centres in the fitted 1920x720 GT profile. Count each quarter
            // of the sidewall separately so a changed brake or rim alone cannot pass.
            int x = i % 1920, y = i / 1920;
            boolean left = x < 960;
            int dx = x - (left ? 706 : 1212), dy = y - (left ? 378 : 374);
            int r2 = dx*dx + dy*dy;
            if (r2 > 80*80) {
                outside++;
                outsideError += error;
                peak = Math.max(peak, error);
                if (opacity != 0) outsideAlpha++;
            } else if (r2 >= 56*56 && error > 4*255) {
                int[] tyre = left ? front : rear;
                tyre[(dy > 0 ? 2 : 0) + (dx > 0 ? 1 : 0)]++;
            }
        }
        String counts = "front=" + Arrays.toString(front) + " rear=" + Arrays.toString(rear)
                + " outside=" + outside + " outsideError=" + outsideError/255f + " peak=" + peak/255f
                + " outsideAlpha=" + outsideAlpha + " alphaPeak=" + alphaPeak;
        Bundle status = new Bundle();
        status.putString("gtWheels", counts);
        runner.sendStatus(1, status);
        // Small shading differences occur around the rear lamps. Preserve the
        // entire outside silhouette and bound both isolated and widespread errors.
        if (outsideAlpha != 0 || outsideError > 1024L*255 || peak > 32*255 || alphaPeak > 64)
            throw new AssertionError("GT body or wheel silhouette changed " + counts);
        for (int q = 0; q < 4; q++) {
            if (front[q] < 100 || rear[q] < 100)
                throw new AssertionError("Missing HEV tyre coverage " + counts);
        }
    }
}
