package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;

import java.util.Random;

/** Canvas audio presets with a bounded feedback buffer while a preset is in motion. */
final class NativePanelGraphsViz {
    private static final double TAU = 2 * Math.PI;
    private static final int COUNT = 15;
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float[] levels;
    private final float[] peaks;
    private final float[] xs = new float[48], ys = new float[48];
    private final float[] hsv = new float[3];
    private final PorterDuffXfermode add = new PorterDuffXfermode(PorterDuff.Mode.ADD);
    private final Trail trail = new Trail();
    private float left, right, bottom, top, width, height, cx, cy, radius, phase, energy, bass, middle;
    private float hue, saturation, brightness, dp;

    NativePanelGraphsViz(int bands) {
        levels = new float[bands];
        peaks = new float[bands];
    }

    static final class Preset {
        private final Random random;
        private String track = "";
        private int chosen = -1;

        Preset(Random random) { this.random = random; }

        int resolve(int style, String nextTrack) {
            if (style >= 0 && style < COUNT) return style;
            if (chosen < 0 || (!nextTrack.isEmpty() && !nextTrack.equals(track))) reshuffle(nextTrack);
            return chosen;
        }

        void reshuffle(String nextTrack) {
            chosen = chosen < 0 ? random.nextInt(COUNT) : (chosen + random.nextInt(COUNT - 1) + 1) % COUNT;
            if (!nextTrack.isEmpty()) track = nextTrack;
        }
    }

    static int trackHue(String track) {
        if (track.isEmpty()) return -1;
        // Match _hashHue, including the unsigned result of the final 32-bit multiply.
        int hash = 0x811c9dc5;
        for (int i = 0; i < track.length(); i++) hash = (hash ^ track.charAt(i)) * 16777619;
        return (int) ((hash & 0xffffffffL) % 360);
    }

    static float level(float sample) {
        return Float.isNaN(sample) ? 0 : Math.min(1, Math.max(0, sample));
    }

    static void stepBar(float[] levels, float[] peaks, int i, float sample, boolean animated) {
        float next = level(sample);
        // No further decay frames are scheduled while the preview is idle.
        if (!animated) {
            levels[i] = peaks[i] = next;
            return;
        }
        levels[i] += (next - levels[i]) * (next > levels[i] ? .62f : .33f);
        peaks[i] = Math.max(levels[i], peaks[i] * .94f);
    }

    static float barHueShift(int index, int count, boolean mirror) {
        return mirror ? index * 90f / count : index * 70f / Math.max(1, count - 1);
    }

    /** The two synthetic bar presets follow _stepVizBars independently of the live FFT. */
    static final class PreviewSpectrum {
        private static final int SIZE = 72;
        private static final float[] LOW = new float[SIZE], MID = new float[SIZE], HIGH = new float[SIZE];
        static {
            for (int i = 0; i < SIZE; i++) {
                double f = i / (SIZE - 1d);
                LOW[i] = (float) (.42 * Math.exp(-f * 2.6));
                MID[i] = (float) (.36 * Math.exp(-Math.abs(f - .34) * 5.4));
                HIGH[i] = (float) (.28 * Math.exp(-Math.abs(f - .78) * 8.2));
            }
        }

        private static final double FAST = 2 * Math.cos(.51), SLOW = 2 * Math.cos(.17), HIGH_STEP = 2 * Math.cos(.9);
        final float[] bars = new float[SIZE], peaks = new float[SIZE];

        void reset() {
            java.util.Arrays.fill(bars, 0);
            java.util.Arrays.fill(peaks, 0);
        }

        static boolean active(int style, boolean captured, boolean animated) {
            return animated && !captured && (style == 0 || style == 1);
        }

        void update(long now, int pane, boolean playing, double kw) {
            double t = now * .001;
            double kick = Math.pow(.5 + .5 * Math.sin(t * 6.15 + pane), 10);
            double beat = .5 + .5 * Math.abs(Math.sin(t * 2.9)) + kick * .55;
            double amplitude = previewAmplitude(playing, kw);
            // Each wave has a constant phase step across the bars. Advance it with
            // sin(x+d) = 2 cos(d) sin(x) - sin(x-d) instead of 216 sine calls per frame.
            double fast = Math.sin(t * 7.4 + pane), prevFast = Math.sin(t * 7.4 + pane - .51);
            double slow = Math.sin(t * 3.1), prevSlow = Math.sin(t * 3.1 - .17);
            double high = Math.sin(t * 13), prevHigh = Math.sin(t * 13 - .9);
            for (int i = 0; i < SIZE; i++) {
                double wobble = .35 + .65 * Math.abs(fast * slow);
                double shimmer = .55 + .45 * Math.abs(high);
                double target = amplitude * (LOW[i] * beat + MID[i] * wobble + HIGH[i] * shimmer);
                double next = bars[i] + (target - bars[i]) * (target > bars[i] ? .48 : .14);
                bars[i] = (float) Math.max(.015, next * .978);
                peaks[i] = bars[i] > peaks[i] ? bars[i] : peaks[i] * .972f;
                double f = FAST * fast - prevFast, s = SLOW * slow - prevSlow, h = HIGH_STEP * high - prevHigh;
                prevFast = fast; fast = f;
                prevSlow = slow; slow = s;
                prevHigh = high; high = h;
            }
        }
    }

    private static double previewAmplitude(boolean playing, double kw) {
        double traction = NativePanelData.finite(kw) ? Math.min(1, Math.abs(kw) / 80) : 0;
        return playing ? .42 + .58 * traction : .10 + .14 * traction;
    }

    static float preview(int band, long now, boolean playing, double kw) {
        if (!playing && (!NativePanelData.finite(kw) || kw == 0)) return .035f;
        double phase = (now % 24_000) / 290d;
        double envelope = (Math.sin(phase + band * .47) + 1) * .5;
        return Math.max(.035f, (float) (previewAmplitude(playing, kw) * envelope));
    }

    static boolean hasPowerPreview(long elapsed, float kw) {
        return elapsed >= 0 && elapsed < 2500 && NativePanelData.finite(kw) && Math.abs(kw) >= .4f;
    }

    void releaseTrail() { trail.release(); }

    void draw(Canvas canvas, int style, float l, float t, float r, float b, float density, long now,
              float[] samples, int accent, int trackHue, boolean animated, PreviewSpectrum preview) {
        dp = density;
        left = l; right = r; top = t; bottom = b;
        width = right - left; height = bottom - top;
        if (width <= 0 || height <= 0) return;
        cx = (left + right) / 2; cy = (top + bottom) / 2;
        radius = Math.min(width, height) / 2;
        phase = animated ? (now % 120_000) / 1000f : 0;
        float[] bands = preview == null ? levels : preview.bars;
        float[] markers = preview == null ? peaks : preview.peaks;
        energy = bass = middle = 0;
        for (int i = 0; i < bands.length; i++) {
            if (preview == null) stepBar(levels, peaks, i, samples[i], animated);
            energy += bands[i];
            if (i < 5) bass += bands[i];
            if (i >= bands.length / 4 && i < bands.length * 3 / 4) middle += bands[i];
        }
        energy /= bands.length;
        bass /= Math.min(bands.length, 5);
        middle /= Math.max(1, bands.length * 3 / 4 - bands.length / 4);
        Color.colorToHSV(accent, hsv);
        hue = trackHue >= 0 ? trackHue : hsv[0];
        saturation = Math.max(.36f, hsv[1]);
        brightness = hsv[2];

        Canvas target = animated ? trail.begin(style, hue, width, height, bass, middle, now) : null;
        if (target == null) {
            trail.release();
            target = canvas;
        }
        target.save();
        if (target != canvas) {
            target.scale(trail.w / width, trail.h / height);
            target.translate(-left, -top);
            ink.setXfermode(add);
        }
        target.clipRect(left, top, right, bottom);
        ink.setStyle(Paint.Style.FILL);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setStrokeJoin(Paint.Join.ROUND);
        switch (style) {
            case 1: spectrum(target, true, bands, markers); break;
            case 2: radial(target); break;
            case 3: circular(target); break;
            case 4: waves(target, false, false); break;
            case 5: waves(target, true, false); break;
            case 6: tunnel(target, 10); break;
            case 7: waves(target, false, true); break;
            case 8: aurora(target); break;
            case 9: particles(target, false); break;
            case 10: plasma(target); break;
            case 11: matrix(target); break;
            case 12: particles(target, true); break;
            case 13: tunnel(target, 6); break;
            case 14: vu(target); break;
            default: spectrum(target, false, bands, markers);
        }
        target.restore();
        if (target != canvas) {
            ink.setXfermode(null);
            trail.present(canvas, left, top, right, bottom);
        }
    }

    static final int MAX_TRAIL_PIXELS = 24_576;
    private static final int MAX_TRAIL_SIDE = 256;
    private static final int TRAIL_BACKGROUND = 0xff05080d;

    static float trailScale(float width, float height) {
        if (width <= 0 || height <= 0) return 0;
        return Math.min(1f, Math.min(MAX_TRAIL_SIDE / Math.max(width, height),
                (float) Math.sqrt(MAX_TRAIL_PIXELS / ((double) width * height))));
    }

    static float fade(int style) {
        switch (style) {
            case 10: return .93f;
            case 6: case 13: return .82f;
            case 7: case 8: return .84f;
            case 9: case 12: return .80f;
            case 11: return .72f;
            default: return .55f;
        }
    }

    static float zoom(int style, float bass) {
        switch (style) {
            case 10: return 1.045f + .02f * bass;
            case 6: case 13: return 1.03f + .02f * bass;
            case 7: case 8: return 1.008f;
            default: return 1;
        }
    }

    static float rotation(int style, float mid) {
        return style == 10 ? (float) Math.toDegrees(.012 + mid * .01) : 0;
    }

    private static final class Trail {
        private Canvas backLayer, frontLayer;
        private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF destination = new RectF();
        private Bitmap back, front;
        private int w, h, preset = -1;
        private float color;
        private long previousAt;

        Canvas begin(int style, float hue, float width, float height, float bass, float mid, long now) {
            float scale = trailScale(width, height);
            int w = (int) (width * scale), h = (int) (height * scale);
            if (w < 2 || h < 2) return null;
            if (front == null || this.w != w || this.h != h) {
                release();
                this.w = w; this.h = h;
                front = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                back = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                frontLayer = new Canvas(front);
                backLayer = new Canvas(back);
            }
            back.eraseColor(TRAIL_BACKGROUND);
            long elapsed = now - previousAt;
            if (preset == style && color == hue && elapsed > 0 && elapsed <= 300) {
                float frames = Math.max(1, elapsed / 33.333f);
                float size = (float) Math.pow(zoom(style, bass), frames);
                bitmapPaint.setAlpha(Math.round(255 * (float) Math.pow(fade(style), frames)));
                backLayer.save();
                backLayer.rotate(rotation(style, mid) * frames, w * .5f, h * .5f);
                backLayer.scale(size, size, w * .5f, h * .5f);
                backLayer.drawBitmap(front, 0, 0, bitmapPaint);
                backLayer.restore();
            }
            preset = style;
            color = hue;
            previousAt = now;
            return backLayer;
        }

        void present(Canvas canvas, float l, float t, float r, float b) {
            destination.set(l, t, r, b);
            bitmapPaint.setAlpha(255);
            canvas.drawBitmap(back, null, destination, bitmapPaint);
            Bitmap next = front;
            front = back;
            back = next;
            Canvas nextLayer = frontLayer;
            frontLayer = backLayer;
            backLayer = nextLayer;
        }

        void release() {
            if (front == null && back == null) return;
            frontLayer = backLayer = null;
            front = back = null;
            preset = -1;
            previousAt = 0;
        }
    }

    private void spectrum(Canvas c, boolean mirror, float[] levels, float[] peaks) {
        float step = width / levels.length;
        for (int i = 0; i < levels.length; i++) {
            float split = mirror ? cy : bottom - dp * 2;
            float high = Math.max(dp, levels[i] * (mirror ? height * .45f : height * .92f));
            float x = left + i * step;
            float shift = barHueShift(i, levels.length, mirror);
            color(shift, .44f + .55f * levels[i], 0);
            c.drawRect(x, split - high, x + step * .65f, split + (mirror ? high : 0), ink);
            if (!mirror) {
                float y = split - peaks[i] * height * .92f;
                color(shift, .72f, .18f);
                c.drawRect(x, y - dp, x + step * .65f, y, ink);
            }
        }
    }

    private void radial(Canvas c) {
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(dp);
        for (int i = 1; i <= 3; i++) {
            color(i * 18, .16f + energy * .18f, 0);
            c.drawCircle(cx, cy, radius * (.19f + i * .18f), ink);
        }
        ink.setStrokeWidth(dp * 1.35f);
        for (int i = 0; i < levels.length; i++) {
            double a = TAU * i / levels.length + phase * .13;
            float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
            float r = radius * (.39f + levels[i] * .59f);
            color(80f * i / levels.length, .35f + levels[i] * .65f, .12f);
            c.drawLine(cx + dx * radius * .36f, cy + dy * radius * .36f, cx + dx * r, cy + dy * r, ink);
        }
    }

    private void circular(Canvas c) {
        for (int ring = 0; ring < 3; ring++) {
            path.rewind();
            for (int i = 0; i < levels.length; i++) {
                double a = TAU * i / levels.length + phase * (.16 + ring * .13);
                float r = radius * (.26f + ring * .17f + levels[i] * .23f);
                vertex(i, cx + (float) Math.cos(a) * r, cy + (float) Math.sin(a) * r);
            }
            path.close();
            stroke(c, 28 * ring, .45f + energy * .4f, (1.2f + ring * .2f) * dp);
        }
        ink.setStyle(Paint.Style.FILL);
        color(70, .48f + bass * .5f, .06f);
        c.drawCircle(cx, cy, radius * (.08f + bass * .17f), ink);
    }

    private void waves(Canvas c, boolean dots, boolean neon) {
        int layers = dots ? 3 : neon ? 3 : 4;
        for (int j = 0; j < layers; j++) {
            path.rewind();
            ink.setStyle(Paint.Style.FILL);
            color(j * 45, .60f, .1f);
            for (int i = 0; i <= 48; i++) {
                float x = left + width * i / 48;
                float signal = levels[i * levels.length / 49];
                double cycle = i * (.24 + j * .08) - phase * (2.4 + j * .32);
                float y = cy + (float) Math.sin(cycle) * height * (.07f + signal * .22f)
                        + (j - (layers - 1) / 2f) * height * (neon ? .14f : .07f);
                if (dots) c.drawCircle(x, y, dp * (1 + signal * 1.3f), ink);
                else vertex(i, x, y);
            }
            if (!dots) {
                stroke(c, j * 45, neon ? .26f : .12f, dp * (neon ? 5 : 3));
                stroke(c, j * 45, .70f, dp * 1.25f);
            }
        }
    }

    private void tunnel(Canvas c, int sides) {
        float zoom = phase * (.4f + energy * .42f);
        for (int ring = 0; ring < 9; ring++) {
            float f = (ring / 9f + zoom) % 1;
            float r = radius * (.1f + f * f * 1.85f) * (1 + bass * .12f);
            double offset = phase * .22 + f * .9;
            path.rewind();
            for (int i = 0; i < sides; i++) {
                double a = TAU * i / sides + offset;
                float x = cx + (float) Math.cos(a) * r * 1.30f;
                float y = cy + (float) Math.sin(a) * r;
                vertex(i, x, y);
                if (ring > 0 && f >= 1f / 9) {
                    color(50 * f, .24f, 0);
                    ink.setStrokeWidth(dp);
                    c.drawLine(xs[i], ys[i], x, y, ink);
                }
                xs[i] = x; ys[i] = y;
            }
            path.close();
            stroke(c, f * 95, .26f + f * .40f, dp * (.8f + f * 1.2f));
        }
    }

    private void aurora(Canvas c) {
        for (int band = 0; band < 6; band++) {
            path.rewind();
            for (int i = 0; i <= 36; i++) {
                float x = left + width * i / 36;
                float y = cy + height * (.045f * band - .16f)
                        + height * (.10f + energy * .34f) * (float) Math.sin(phase * 1.5 + i * .19 + band * .40);
                vertex(i, x, y);
            }
            path.lineTo(right, bottom); path.lineTo(left, bottom); path.close();
            ink.setStyle(Paint.Style.FILL);
            color(15 * band, .10f + energy * .18f, .06f);
            c.drawPath(path, ink);
        }
    }

    private void particles(Canvas c, boolean flame) {
        for (int i = 0; i < 46; i++) {
            float sound = levels[i % levels.length];
            float t = (phase * (.27f + i % 7 * .04f) + i * .379f) % 1;
            double angle = i * 2.399963 + phase * .55;
            float r = radius * t * (.6f + .9f * sound);
            float x = cx + (float) Math.cos(angle) * r * (flame ? .82f : 1.7f);
            float y = flame ? bottom - t * height * (.4f + .55f * sound) : cy + (float) Math.sin(angle) * r;
            color(flame ? 27 + t * 39 - hue : i * 3.1f, (.33f + sound * .60f) * (1 - t * .73f), .14f);
            c.drawCircle(x, y, dp * (.65f + 1.8f * sound + (flame ? (1 - t) * 1.9f : 0)), ink);
        }
    }

    private void plasma(Canvas c) {
        for (int j = 0; j < 3; j++) {
            path.rewind();
            for (int i = 0; i <= 64; i++) {
                double angle = TAU * i / 64;
                float r = radius * (.26f + .19f * j + .34f * levels[i % levels.length]);
                float x = cx + r * 1.35f * (float) Math.sin(2 * angle + phase * 1.6 + j * .55);
                float y = cy + r * (float) Math.cos(3 * angle + phase * .89 + j * .76);
                vertex(i, x, y);
            }
            path.close();
            stroke(c, 45 * j + phase * 12, .21f, dp * 5.5f);
            stroke(c, 45 * j + phase * 12, .65f, dp * 1.25f);
        }
    }

    private void matrix(Canvas c) {
        ink.setTypeface(android.graphics.Typeface.MONOSPACE);
        ink.setTextSize(dp * 9);
        int columns = Math.max(1, Math.min(32, (int) (width / (dp * 10))));
        float step = width / columns;
        for (int i = 0; i < columns; i++) {
            float gain = levels[i % levels.length];
            float t = (phase * (.24f + gain * .31f) + i * .618f) % 1;
            for (int j = 0; j < 6; j++) {
                float y = top + t * (height + dp * 55) - j * dp * 11;
                if (y < top || y > bottom) continue;
                color(116 - hue, (.88f - j * .12f) * (.4f + gain * .6f), j == 0 ? .24f : 0);
                c.drawText(((i + j + (int) (phase * 6)) & 1) == 0 ? "0" : "1", left + i * step, y, ink);
            }
        }
    }

    private void vu(Canvas c) {
        float r = radius * .91f;
        for (int channel = 0; channel < 2; channel++) {
            float x = left + width * (.26f + .48f * channel);
            float y = cy + r * .39f;
            for (int j = 0; j <= 10; j++) {
                double a = Math.PI * (1.13 + .074 * j);
                float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
                color(j >= 8 ? 23 - hue : 0, .58f, j >= 8 ? .19f : 0);
                ink.setStrokeWidth(dp);
                c.drawLine(x + dx * r * .81f, y + dy * r * .81f, x + dx * r, y + dy * r, ink);
            }
            double angle = Math.PI * (1.13 + .74 * level(channel == 0 ? energy * 1.5f : bass * 1.5f));
            color(0, 1, .25f);
            ink.setStrokeWidth(dp * 1.8f);
            c.drawLine(x, y, x + (float) Math.cos(angle) * r * .78f, y + (float) Math.sin(angle) * r * .78f, ink);
            c.drawCircle(x, y, dp * 2, ink);
        }
    }

    private void vertex(int i, float x, float y) {
        if (i == 0) path.moveTo(x, y);
        else path.lineTo(x, y);
    }

    private void stroke(Canvas c, float shift, float alpha, float width) {
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(width);
        color(shift, alpha, .13f);
        c.drawPath(path, ink);
        ink.setStyle(Paint.Style.FILL);
    }

    private void color(float shift, float alpha, float lift) {
        hsv[0] = (hue + shift + 720) % 360;
        hsv[1] = saturation;
        hsv[2] = Math.min(1, brightness + lift);
        ink.setColor(Color.HSVToColor((int) (255 * level(alpha)), hsv));
    }
}
