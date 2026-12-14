package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.HashMap;
import java.util.Map;

/**
 * The A/C panel Impulse Home draws over whatever app is on screen.
 *
 * The page cannot do this: a WebView that is not on screen is not serviced, so with the car's own
 * A/C app held back (ClimateHandoff) a button press while another app was in front showed no panel
 * at all. This panel is plain native drawing in an overlay window, fed by the same telemetry the
 * page reads, so it works while the viewer is in the background.
 *
 * It opens on {@code car.hvac.panel_display_notify}, stays up for {@link #HOLD_MS} after the last
 * press, and offers the essentials: both temperatures, the airflow mode, power, A/C, AUTO, SYNC,
 * recirculation, the fan level, a close button and a gear that hands the car's own A/C app back. The fan buttons
 * of Impulse's bars open and close it too ({@link #toggle}).
 */
final class ClimateOverlay {

    private static final String TAG = "ClimateOverlay";

    static final String NOTIFY = "car.hvac.panel_display_notify";
    private static final String POWER = "car.hvac.power_mode";
    private static final String AC = "car.hvac.ac_enable";
    private static final String AUTO = "car.hvac.auto_enable";
    private static final String SYNC = "car.hvac.sync_enable";
    private static final String FAN = "car.hvac.fan_speed";
    private static final String DRIVER = "car.hvac.driver_temperature";
    private static final String PASS = "car.hvac.pass_temperature";
    private static final String BLOWER = "car.hvac.blower_mode";
    /** 0 = recirculating, 1 = outside air. */
    private static final String CYCLE = "car.hvac.cycle_mode";

    /** Impulse's rapid cooling (AUTO MAX) is running; Impulse publishes it, we only show it. */
    private static final String MAX_ACTIVE = "app.impulse.max_ac_active";

    private static final long HOLD_MS = 10000L;
    /** A value we wrote shows at once and yields to the car's echo after this long. */
    private static final long LOCAL_MS = 2500L;
    private static final int FAN_STEPS = 7;
    private static final float T_MIN = 16f;
    private static final float T_MAX = 32f;

    interface Host {
        String get(String key);

        void set(String key, String value);

        /** Overlay permission granted, the viewer is not in front and the hand-off is ours. */
        boolean canShow();

        void openNativeApp();
    }

    private final Context context;
    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, String> local = new HashMap<>();
    private final Map<String, Long> localAt = new HashMap<>();

    private Panel panel;
    private boolean showing;

    private final Runnable hide = this::hide;

    ClimateOverlay(Context context, Host host) {
        this.context = context.getApplicationContext();
        this.host = host;
    }

    boolean isShowing() {
        return showing;
    }

    /** Called for every car signal, on the main thread. */
    void onSignal(String key, String value) {
        if (key == null) return;
        if (NOTIFY.equals(key)) {
            if (value != null && !"0".equals(value.trim()) && host.canShow()) show();
            return;
        }
        if (showing && MAX_ACTIVE.equals(key)) {
            panel.invalidate();
            return;
        }
        if (showing && key.startsWith("car.hvac.")) {
            local.remove(key);
            localAt.remove(key);
            panel.invalidate();
            extend();
        }
    }

    /** A tap on a fan button: closes the panel if it is up. */
    void toggle() {
        if (showing) hide();
        else show();
    }

    void show() {
        if (showing) {
            extend();
            panel.invalidate();
            return;
        }
        try {
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;
            if (panel == null) panel = new Panel(context);
            panel.rest();
            int type = android.os.Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = Math.round(96 * panel.scale);
            wm.addView(panel, lp);
            showing = true;
            extend();
        } catch (Exception e) {
            Log.w(TAG, "Could not show the A/C overlay (" + e.getClass().getSimpleName() + ")");
            showing = false;
        }
    }

    void hide() {
        handler.removeCallbacks(hide);
        if (!showing) return;
        showing = false;
        try {
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null && panel != null) wm.removeView(panel);
        } catch (Exception ignored) {
        }
    }

    private void extend() {
        handler.removeCallbacks(hide);
        handler.postDelayed(hide, HOLD_MS);
    }

    // ---- values -------------------------------------------------------------------------------

    private String read(String key) {
        Long at = localAt.get(key);
        if (at != null && System.currentTimeMillis() - at < LOCAL_MS) return local.get(key);
        return host.get(key);
    }

    private boolean flag(String key) {
        String v = read(key);
        if (v == null) return false;
        v = v.trim();
        return "1".equals(v) || "true".equalsIgnoreCase(v);
    }

    private float number(String key, float fallback) {
        String v = read(key);
        if (v == null) return fallback;
        try {
            return Float.parseFloat(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void write(String key, String value) {
        local.put(key, value);
        localAt.put(key, System.currentTimeMillis());
        host.set(key, value);
        extend();
        if (panel != null) panel.invalidate();
    }

    private void writeFlag(String key, boolean on) {
        write(key, on ? "1" : "0");
    }

    private static String temp(float t) {
        return String.format(java.util.Locale.US, "%.1f", t);
    }

    // ---- actions ------------------------------------------------------------------------------

    private void onPower() {
        boolean on = flag(POWER);
        writeFlag(POWER, !on);
        if (!on && number(FAN, 0) <= 0) write(FAN, "1");
    }

    private void onAc() {
        if (!flag(POWER)) {
            writeFlag(POWER, true);
            if (number(FAN, 0) <= 0) write(FAN, "1");
            writeFlag(AC, true);
        } else {
            writeFlag(AC, !flag(AC));
        }
    }

    /**
     * With SYNC on both zones are the driver's setpoint, and the car does not report the
     * passenger one as it moves.
     */
    private float setpoint(boolean pass) {
        return number(pass && !flag(SYNC) ? PASS : DRIVER, 22f);
    }

    /**
     * Writes one zone only: the car takes any passenger write as a separate setting and drops
     * SYNC, so with SYNC on a driver step must not touch the passenger.
     */
    private void onTemp(boolean pass, float delta) {
        float next = Math.max(T_MIN, Math.min(T_MAX,
                Math.round((setpoint(pass) + delta) * 2f) / 2f));
        if (!flag(POWER)) {
            writeFlag(POWER, true);
            if (number(FAN, 0) <= 0) write(FAN, "1");
        }
        if (pass && flag(SYNC)) {
            // What the car is about to do, so the wheel does not wait for its echo.
            local.put(SYNC, "0");
            localAt.put(SYNC, System.currentTimeMillis());
        }
        write(pass ? PASS : DRIVER, temp(next));
    }

    private void powerOn() {
        if (flag(POWER)) return;
        writeFlag(POWER, true);
        if (number(FAN, 0) <= 0) write(FAN, "1");
    }

    private void onBlower(int mode) {
        powerOn();
        write(BLOWER, String.valueOf(mode));
    }

    private void onRecirc() {
        boolean on = flag(POWER) && "0".equals(String.valueOf(read(CYCLE)).trim());
        powerOn();
        write(CYCLE, on ? "1" : "0");
    }

    private void onFan(int level) {
        if (!flag(POWER)) writeFlag(POWER, true);
        write(FAN, String.valueOf(level));
    }

    // ---- drawing ------------------------------------------------------------------------------

    /** Design units; everything below is scaled by the display density. */
    private static final float INNER_W = 844f;
    /** Plain card on each side of the controls; a tap there still steps that temperature. */
    private static final float MARGIN = 40f;
    private static final float W = INNER_W + 2 * MARGIN;
    private static final float H = 234f;
    /** Bottom of the airflow row; everything under it is laid out from here. */
    private static final float ROW2 = 66f;
    /** Bottom of the button row. */
    private static final float ROW3 = ROW2 + 86f;
    /** Temperature wheels run the full height at both edges; the controls sit between them. */
    private static final float ZONE_W = 170f;
    private static final float LEFT_X = 85f;
    private static final float RIGHT_X = INNER_W - 85f;
    private static final float[] AIR_X = {296f, 380f, 464f, 548f};
    /** Close, in the card's top-left corner: its centre and the side of its tap area. */
    private static final float CLOSE_X = 28f - MARGIN;
    private static final float CLOSE_Y = 28f;
    private static final float CLOSE_HIT = 56f;
    /** The page's airflow icons, in blower_mode order. */
    private static final String[] AIR_ICON = {"face", "facefeet", "feet", "feetglass"};
    private static final float[] BTN_X = {212f, 296f, 380f, 464f, 548f, 632f};
    private static final float SEG_X0 = 278f;
    private static final float SEG_W = 36f;
    private static final float SEG_GAP = 6f;
    private static final float FAN_Y = ROW2 + 130f;

    private static final int BG = 0xF20E161C;
    private static final int LINE = 0xFF2B3A44;
    private static final int TEXT = 0xFFE8F1F5;
    private static final int DIM = 0xFF9FB3BF;
    private static final int OFF = 0xFF394650;
    /** Everything but power while the climate is off. */
    private static final int DISABLED = 0xFF4E5A63;
    private static final int GOOD = 0xFF3EE08A;

    /**
     * By file, not by family name: the car's fonts.xml gives "sans-serif" no weight below 300 and
     * maps that one to a Regular face, so "sans-serif-thin" draws Regular there.
     */
    private static Typeface thinFace() {
        java.io.File file = new java.io.File("/system/fonts/Roboto-Thin.ttf");
        return file.canRead() ? Typeface.createFromFile(file)
                : Typeface.create("sans-serif-thin", Typeface.NORMAL);
    }

    /** The page's wheel timing. */
    private static final long ROLL_MS = 200L;
    /** How far a neighbour grows toward the value's size as it passes the middle. */
    private static final float NEAR_GROW = 0.35f;
    private static final float STEP_Y = 66f;

    private final class Panel extends View {
        final float scale;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final android.graphics.Rect digit = new android.graphics.Rect();
        /** Tall and thin: Roboto Thin for the values, condensed light for the small text. */
        private final Typeface thin = thinFace();
        private final Typeface narrow = Typeface.create("sans-serif-condensed-light", Typeface.NORMAL);
        private final android.graphics.drawable.Drawable icPower;
        private final android.graphics.drawable.Drawable icAc;
        private final android.graphics.drawable.Drawable icFan;
        private final android.graphics.drawable.Drawable icLink;
        private final android.graphics.drawable.Drawable icGear;
        private final android.graphics.drawable.Drawable icRecirc;
        private final android.graphics.drawable.Drawable icMax;
        /** From the page's bundle; null where the bundle was not packaged. */
        private final android.graphics.Bitmap[] icAir = new android.graphics.Bitmap[AIR_ICON.length];
        private final Paint airPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

        /** Per side (0 driver, 1 passenger): the value last drawn and the roll under way. */
        private final float[] drawn = {Float.NaN, Float.NaN};
        private final float[] rollFrom = new float[2];
        private final long[] rollAt = new long[2];
        /** Side under a vertical drag, or -1. */
        private int scrub = -1;
        private float scrubOffset;
        private int downSide = -1;
        private float downY;
        private float downTemp;

        /** A panel coming back on screen shows its values at rest. */
        void rest() {
            for (int side = 0; side < 2; side++) {
                drawn[side] = Float.NaN;
                rollAt[side] = 0L;
            }
            scrub = -1;
            downSide = -1;
        }

        Panel(Context c) {
            super(c);
            DisplayMetrics dm = c.getResources().getDisplayMetrics();
            scale = Math.max(1f, dm.density);
            // The same icon paths as the page's A/C popup.
            icPower = c.getDrawable(R.drawable.ic_clim_power).mutate();
            icAc = c.getDrawable(R.drawable.ic_clim_ac).mutate();
            icFan = c.getDrawable(R.drawable.ic_clim_fan).mutate();
            icLink = c.getDrawable(R.drawable.ic_clim_link).mutate();
            icGear = c.getDrawable(R.drawable.ic_clim_gear).mutate();
            icRecirc = c.getDrawable(R.drawable.ic_clim_recirc).mutate();
            icMax = c.getDrawable(R.drawable.ic_clim_max).mutate();
            for (int i = 0; i < AIR_ICON.length; i++) {
                try (java.io.InputStream in = c.getAssets().open(
                        "www/assets/ui/icons/clima/blower-" + AIR_ICON[i] + ".png")) {
                    icAir[i] = android.graphics.BitmapFactory.decodeStream(in);
                } catch (java.io.IOException e) {
                    Log.w(TAG, "No airflow icon " + AIR_ICON[i]);
                }
            }
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(Math.round(W * scale), Math.round(H * scale));
        }

        private float u(float v) {
            return v * scale;
        }

        private void icon(Canvas c, android.graphics.drawable.Drawable d, float cx, float cy,
                float size, int color) {
            d.setTint(color);
            int s = Math.round(u(size));
            int x = Math.round(cx - s / 2f);
            int y = Math.round(cy - s / 2f);
            d.setBounds(x, y, x + s, y + s);
            d.draw(c);
        }

        private void line(Canvas c, float x1, float y1, float x2, float y2) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(u(1f));
            p.setColor(LINE);
            c.drawLine(u(x1), u(y1), u(x2), u(y2), p);
        }

        @Override
        protected void onDraw(Canvas c) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(BG);
            r.set(0, 0, u(W), u(H));
            c.drawRoundRect(r, u(18), u(18), p);

            // Everything below is laid out inside INNER_W.
            c.translate(u(MARGIN), 0);

            boolean power = flag(POWER);
            zone(c, 0, LEFT_X, setpoint(false));
            zone(c, 1, RIGHT_X, setpoint(true));
            line(c, ZONE_W, 18, ZONE_W, H - 18);
            line(c, INNER_W - ZONE_W, 18, INNER_W - ZONE_W, H - 18);

            close(c);

            // Power, A/C, AUTO, SYNC and the car's own app: the page's glyphs, a bar under the
            // ones that are on.
            boolean ac = power && flag(AC);
            boolean auto = power && flag(AUTO);
            boolean sync = power && flag(SYNC);
            int idle = power ? TEXT : DISABLED;
            boolean recirc = power && "0".equals(String.valueOf(read(CYCLE)).trim());

            // Airflow mode, icons only.
            int mode = Math.round(number(BLOWER, -1));
            for (int i = 0; i < AIR_X.length; i++) {
                boolean on = power && mode == i;
                air(c, i, on ? GOOD : idle);
                if (on) bar(c, AIR_X[i], 56, GOOD);
            }
            line(c, ZONE_W + 20, ROW2, INNER_W - ZONE_W - 20, ROW2);

            icon(c, icPower, u(BTN_X[0]), u(ROW2 + 38), 34, power ? GOOD : TEXT);
            float under = ROW2 + 70;
            if (power) bar(c, BTN_X[0], under, GOOD);
            icon(c, icAc, u(BTN_X[1]), u(ROW2 + 38), 34, ac ? GOOD : idle);
            if (ac) bar(c, BTN_X[1], under, GOOD);
            icon(c, icFan, u(BTN_X[2]), u(ROW2 + 29), 26, auto ? GOOD : idle);
            label(c, "AUTO", BTN_X[2], ROW2 + 58, auto ? GOOD : idle);
            if (auto) bar(c, BTN_X[2], under, GOOD);
            icon(c, icLink, u(BTN_X[3]), u(ROW2 + 29), 26, sync ? GOOD : idle);
            label(c, "SYNC", BTN_X[3], ROW2 + 58, sync ? GOOD : idle);
            if (sync) bar(c, BTN_X[3], under, GOOD);
            icon(c, icRecirc, u(BTN_X[4]), u(ROW2 + 29), 28, recirc ? GOOD : idle);
            label(c, "RECIRC", BTN_X[4], ROW2 + 58, recirc ? GOOD : idle);
            if (recirc) bar(c, BTN_X[4], under, GOOD);
            icon(c, icGear, u(BTN_X[5]), u(ROW2 + 29), 28, idle);
            label(c, "OEM", BTN_X[5], ROW2 + 58, idle);

            line(c, ZONE_W + 20, ROW3, INNER_W - ZONE_W - 20, ROW3);

            // Fan level: the page's small and large fan, 19 and 30 px there.
            icon(c, icFan, u(ZONE_W + 36), u(FAN_Y), 26, idle);
            int level = power ? Math.round(number(FAN, 0)) : 0;
            p.setStyle(Paint.Style.FILL);
            for (int i = 0; i < FAN_STEPS; i++) {
                float x = SEG_X0 + i * (SEG_W + SEG_GAP);
                p.setColor(i < level ? GOOD : OFF);
                r.set(u(x), u(FAN_Y - 7), u(x + SEG_W), u(FAN_Y + 7));
                c.drawRoundRect(r, u(4), u(4), p);
            }
            icon(c, icFan, u(INNER_W - ZONE_W - 36), u(FAN_Y), 40, idle);
            // Impulse's rapid cooling: icon and text, centred together over the fan bars.
            if (power && flag(MAX_ACTIVE)) {
                icon(c, icMax, u(INNER_W / 2f - 58), u(FAN_Y - 24), 20, GOOD);
                label(c, "MAX AUTO ON", INNER_W / 2f + 14, FAN_Y - 18, GOOD);
            }
        }

        private void close(Canvas c) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(u(2.5f));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(TEXT);
            float a = 8f;
            c.drawLine(u(CLOSE_X - a), u(CLOSE_Y - a), u(CLOSE_X + a), u(CLOSE_Y + a), p);
            c.drawLine(u(CLOSE_X - a), u(CLOSE_Y + a), u(CLOSE_X + a), u(CLOSE_Y - a), p);
        }

        private void air(Canvas c, int i, int color) {
            if (icAir[i] == null) {
                label(c, String.valueOf(i + 1), AIR_X[i], 40, color);
                return;
            }
            airPaint.setColorFilter(new android.graphics.PorterDuffColorFilter(color,
                    android.graphics.PorterDuff.Mode.SRC_IN));
            r.set(u(AIR_X[i] - 20), u(14), u(AIR_X[i] + 20), u(54));
            c.drawBitmap(icAir[i], null, r, airPaint);
        }

        private void bar(Canvas c, float cx, float y, int color) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            r.set(u(cx - 9), u(y), u(cx + 9), u(y + 3));
            c.drawRoundRect(r, u(2), u(2), p);
        }

        private void label(Canvas c, String text, float cx, float y, int color) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            p.setTypeface(narrow);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(u(18));
            c.drawText(text, u(cx), u(y), p);
        }

        private String shown(float t) {
            return String.format(java.util.Locale.US, "%.1f°", t);
        }

        /** Draws {@code text} with its digits centred vertically on {@code middle}. */
        private void centred(Canvas c, String text, float cx, float middle, float size) {
            p.setTextSize(u(size));
            p.getTextBounds("0", 0, 1, digit);
            c.drawText(text, u(cx), u(middle) + digit.height() / 2f, p);
        }

        /**
         * Where the wheel sits this frame, in steps: 0 at rest, positive when shifted down. A
         * new value from a tap or the car rolls in from the side its neighbour was on.
         */
        private float offset(int side, float t) {
            long now = android.os.SystemClock.uptimeMillis();
            if (!Float.isNaN(drawn[side]) && drawn[side] != t && scrub != side) {
                rollFrom[side] = t > drawn[side] ? -1f : 1f;
                rollAt[side] = now;
            }
            drawn[side] = t;
            if (scrub == side) return scrubOffset;
            if (rollAt[side] == 0L) return 0f;
            float k = (now - rollAt[side]) / (float) ROLL_MS;
            if (k >= 1f) {
                rollAt[side] = 0L;
                return 0f;
            }
            postInvalidateOnAnimation();
            float left = 1f - k;
            return rollFrom[side] * left * left * left;
        }

        /** One number of the wheel, [slot] steps from the middle after the shift. */
        private void wheelValue(Canvas c, float t, boolean selected, float slot, float cx) {
            if (t < T_MIN || t > T_MAX) return;
            float focus = Math.max(0f, 1f - Math.abs(slot));
            float size = selected ? 28f + focus * 48f : 28f + focus * 48f * NEAR_GROW;
            float alpha = selected ? 0.3f + focus * 0.7f : 1f;
            // Fades out past the neighbour position, where the card ends.
            alpha *= Math.max(0f, 1f - Math.max(0f, Math.abs(slot) - 1f) * 2f);
            p.setStyle(Paint.Style.FILL);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(selected ? thin : narrow);
            p.setTextScaleX(selected ? 0.82f : 1f);
            p.setColor(selected ? TEXT : DIM);
            p.setAlpha(Math.round(alpha * 255));
            centred(c, shown(t), cx, H / 2f + slot * STEP_Y, size);
            p.setTextScaleX(1f);
            p.setAlpha(255);
        }

        /** The page's wheel at an edge, full height: neighbours above and below the value. */
        private void zone(Canvas c, int side, float cx, float t) {
            float f = offset(side, t);
            float tx = cx - 8f;
            wheelValue(c, t + 0.5f, false, f - 1f, tx);
            wheelValue(c, t - 0.5f, false, f + 1f, tx);
            wheelValue(c, t, true, f, tx);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(u(2f));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(TEXT);
            float up = H / 2f - STEP_Y;
            float down = H / 2f + STEP_Y;
            c.drawLine(u(cx + 40), u(up + 3), u(cx + 47), u(up - 3), p);
            c.drawLine(u(cx + 47), u(up - 3), u(cx + 54), u(up + 3), p);
            c.drawLine(u(cx + 40), u(down - 3), u(cx + 47), u(down + 3), p);
            c.drawLine(u(cx + 47), u(down + 3), u(cx + 54), u(down - 3), p);
        }

        /** The wheel follows the finger: down brings the warmer value in, as on the page. */
        private void drag(float y) {
            float moved = (y - downY) / STEP_Y;
            int steps = Math.round(moved);
            float target = Math.max(T_MIN, Math.min(T_MAX, downTemp + steps * 0.5f));
            float now = setpoint(downSide == 1);
            if (target != now) onTemp(downSide == 1, target - now);
            // No travel past either end of the range.
            boolean end = (target >= T_MAX && moved > steps) || (target <= T_MIN && moved < steps)
                    || target != downTemp + steps * 0.5f;
            scrubOffset = end ? 0f : moved - steps;
            extend();
            invalidate();
        }

        /** Ends a drag, easing what is left of it back to rest. */
        private void release() {
            rollFrom[scrub] = scrubOffset;
            rollAt[scrub] = android.os.SystemClock.uptimeMillis();
            scrub = -1;
            downSide = -1;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX() / scale - MARGIN;
            float y = e.getY() / scale;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downSide = x < ZONE_W ? 0 : x > INNER_W - ZONE_W ? 1 : -1;
                    downY = y;
                    if (downSide >= 0) downTemp = setpoint(downSide == 1);
                    extend();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (downSide >= 0 && (scrub >= 0 || Math.abs(y - downY) > 12f)) {
                        scrub = downSide;
                        drag(y);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (scrub >= 0) release();
                    return true;
                case MotionEvent.ACTION_UP:
                    break;
                default:
                    return true;
            }
            extend();
            if (scrub >= 0) {
                release();
                return true;
            }
            if (x < CLOSE_HIT - MARGIN && y < CLOSE_HIT) {
                hide();
                return true;
            }
            if (x < ZONE_W || x > INNER_W - ZONE_W) {
                onTemp(x > INNER_W / 2f, y < H / 2f ? 0.5f : -0.5f);
                return true;
            }
            if (y < ROW2) {
                for (int i = 0; i < AIR_X.length; i++) {
                    if (Math.abs(x - AIR_X[i]) < 42f) onBlower(i);
                }
                return true;
            }
            if (y < ROW3) {
                int best = -1;
                for (int i = 0; i < BTN_X.length; i++) {
                    if (Math.abs(x - BTN_X[i]) < 42f) best = i;
                }
                if (best == 0) onPower();
                else if (best == 1) onAc();
                else if (best == 2) writeFlag(AUTO, !flag(AUTO));
                else if (best == 3) writeFlag(SYNC, !flag(SYNC));
                else if (best == 4) onRecirc();
                else if (best == 5) {
                    hide();
                    host.openNativeApp();
                }
                return true;
            }
            if (x >= SEG_X0 - 4f && x <= SEG_X0 + FAN_STEPS * (SEG_W + SEG_GAP)) {
                int i = (int) ((x - SEG_X0) / (SEG_W + SEG_GAP));
                onFan(Math.max(1, Math.min(FAN_STEPS, i + 1)));
            }
            return true;
        }
    }
}
