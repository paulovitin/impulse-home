package com.havalh6.viewer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Picture;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.View;
import android.view.ViewTreeObserver;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;
import java.util.TimeZone;

import static com.havalh6.viewer.NativeDesktopClockModel.Surface;
import static com.havalh6.viewer.NativeDesktopClockModel.Snapshot;
import static com.havalh6.viewer.NativeDesktopClockModel.minuteAt;

/** Native Canvas port of the shipped clock geometry in assets/clock-faces.js. */
final class NativeDesktopClock extends View {
    private static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final Typeface BOLD = Typeface.create("sans-serif", Typeface.BOLD);
    private static final Typeface HEAVY = Typeface.create("sans-serif-black", Typeface.NORMAL);
    private static final float[] DIAL_X = new float[60];
    private static final float[] DIAL_Y = new float[60];

    static {
        for (int i = 0; i < DIAL_X.length; i++) {
            double angle = i * Math.PI / 30 - Math.PI / 2;
            DIAL_X[i] = (float) Math.cos(angle);
            DIAL_Y[i] = (float) Math.sin(angle);
        }
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Rect visibleRect = new Rect();
    private final Path outline = new Path();
    private final Path segment = new Path();
    private final PathMeasure outerSweep = new PathMeasure();
    private final PathMeasure daySweep = new PathMeasure();
    private final Picture facePicture = new Picture();
    private final Picture dialPicture = new Picture();
    private final Surface surface;
    private final ViewTreeObserver.OnScrollChangedListener scrollListener = this::syncTicker;
    private String face = "";
    private String format = "";
    private boolean simpleMarks, flatPlates, numericDate, longDate, light;
    private int ink, muted, edge, ground, accent;
    private Shader background, halo;
    private boolean ticking = true;
    private boolean observing;
    private boolean pictureDirty = true;
    private boolean dialDirty = true;
    private NativeDesktopClockModel model;
    private boolean device24;
    private Snapshot snapshot;

    NativeDesktopClock(Context context, JSONObject config, boolean rail, boolean light, int accent) {
        this(context, config, rail, light, accent, 2, 1);
    }

    NativeDesktopClock(Context context, JSONObject config, boolean rail, boolean light, int accent,
            int columns, int rows) {
        super(context);
        surface = Surface.forSlot(rail, columns, rows);
        paint.setFontFeatureSettings("'tnum'");
        paint.setStrokeCap(Paint.Cap.ROUND);
        updateConfig(config, light, accent);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    void updateConfig(JSONObject config, boolean light, int accent) {
        boolean rail = surface == Surface.RAIL;
        String nextFace = NativeDesktopStore.pick(config.optString(rail ? "face" : "style"),
                rail ? "panorama" : "meridian", "panorama", "meridian", "split", "date-spine");
        String nextFormat = NativeDesktopStore.pick(config.optString("hourFormat"), "system", "system", "24", "12");
        boolean nextMarks = rail && "plain".equals(config.optString("dialMarks"));
        boolean nextPlates = rail && "flat".equals(config.optString("splitPlates"));
        boolean nextNumeric = rail && "numeric".equals(config.optString("dateSpineFormat"));
        boolean nextLong = rail && "long".equals(config.optString("dateWording"));
        if (nextFace.equals(face) && nextFormat.equals(format) && nextMarks == simpleMarks
                && nextPlates == flatPlates && nextNumeric == numericDate && nextLong == longDate
                && light == this.light && accent == this.accent) return;
        face = nextFace;
        format = nextFormat;
        simpleMarks = nextMarks;
        flatPlates = nextPlates;
        numericDate = nextNumeric;
        longDate = nextLong;
        this.light = light;
        this.accent = accent;
        ink = light ? 0xff152829 : 0xfff4f3ed;
        muted = light ? 0xff4e6365 : 0xffaebdc2;
        edge = light ? 0xffb8ccc8 : 0xff334449;
        ground = light ? 0xffe9f0ed : 0xff10191d;
        background = !rail ? null : new LinearGradient(0, 0, surface.width * .9f, surface.height,
                light ? 0xfff7faf8 : 0xff1c292e, ground, Shader.TileMode.CLAMP);
        halo = new RadialGradient(0, 0, 1, (accent & 0x00ffffff) | 0x2e000000, accent & 0x00ffffff, Shader.TileMode.CLAMP);
        Matrix ellipse = new Matrix();
        ellipse.setScale(surface.width * .48f, surface.height * .6f);
        ellipse.postTranslate(surface.width * .5f, surface.height * .4f);
        halo.setLocalMatrix(ellipse);
        outline.rewind();
        rect.set(0, 0, surface.width, surface.height);
        outline.addRoundRect(rect, 14, 14, Path.Direction.CW);
        if (runsSweep()) {
            buildSweep(outerSweep, surface.sweepInset, surface.sweepRadius);
            buildSweep(daySweep, surface.sweepInset + 5, Math.max(4, surface.sweepRadius - 2));
        }
        dialDirty = true;
        snapshot = null;
        pictureDirty = true;
        invalidate();
        if (observing) Ticker.INSTANCE.schedule();
    }

    void setTicking(boolean enabled) {
        if (ticking == enabled) return;
        ticking = enabled;
        syncTicker();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(scrollListener);
        syncTicker();
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnScrollChangedListener(scrollListener);
        stopObserving();
        super.onDetachedFromWindow();
    }

    @Override protected void onVisibilityChanged(View view, int visibility) {
        super.onVisibilityChanged(view, visibility);
        syncTicker();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncTicker();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        syncTicker();
    }

    private void stopObserving() {
        if (!observing) return;
        observing = false;
        Ticker.INSTANCE.remove(this);
    }

    private void syncTicker() {
        boolean visible = visibleRect != null && ticking && isAttachedToWindow() && isShown()
                && getWindowVisibility() == VISIBLE && getLocalVisibleRect(visibleRect);
        if (!visible) stopObserving();
        else if (!observing) {
            observing = true;
            updateEnvironment();
            Ticker.INSTANCE.add(this);
        }
    }

    private boolean runsSweep() {
        return "panorama".equals(face);
    }

    private void updateEnvironment() {
        model = null;
        snapshot = null;
        pictureDirty = true;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (getWidth() <= 0 || getHeight() <= 0) return;
        long now = System.currentTimeMillis();
        if (snapshot == null || snapshot.minute != minuteAt(now)) refreshSnapshot(now);
        if (pictureDirty) recordPicture();
        float scale = Math.min(getWidth() / (float) surface.width, getHeight() / (float) surface.height);
        canvas.save();
        canvas.translate((getWidth() - surface.width * scale) / 2f, (getHeight() - surface.height * scale) / 2f);
        canvas.scale(scale, scale);
        canvas.drawPicture(facePicture);
        if (runsSweep() && snapshot.valid) {
            drawProgress(canvas, outerSweep, NativeDesktopClockModel.secondProgress(now), accent, 3f);
        }
        canvas.restore();
    }

    private void refreshSnapshot(long now) {
        try {
            if (model == null) {
                model = new NativeDesktopClockModel(Locale.getDefault(), TimeZone.getDefault());
                device24 = DateFormat.is24HourFormat(getContext());
            }
            snapshot = model.snapshot(now, format, device24);
        } catch (RuntimeException ignored) {
            snapshot = NativeDesktopClockModel.unavailable(now);
            model = null;
        }
        if (!snapshot.accessible.contentEquals(getContentDescription() == null ? "" : getContentDescription())) {
            setContentDescription(snapshot.accessible);
        }
        pictureDirty = true;
    }

    private void recordPicture() {
        Canvas canvas = facePicture.beginRecording(surface.width, surface.height);
        canvas.clipPath(outline);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        if (background != null) {
            paint.setShader(background);
            canvas.drawPath(outline, paint);
            paint.setShader(null);
        }
        if (!snapshot.valid) {
            text(canvas, snapshot.time, surface.width * .5f, surface.height * .55f, 32, ink, BOLD, Paint.Align.CENTER,
                    surface.width - 20);
        } else {
            switch (face) {
                case "panorama": drawPanorama(canvas); break;
                case "split": drawSplit(canvas); break;
                case "date-spine": drawSpine(canvas); break;
                default: drawMeridian(canvas); break;
            }
        }
        facePicture.endRecording();
        pictureDirty = false;
    }

    private void drawMeridian(Canvas canvas) {
        String date = dateLabel();
        String period = snapshot.period;
        switch (surface) {
            case SMALL:
                dial(canvas, 73, 50, 42);
                center(canvas, snapshot.time, 73, 106, 20, ink, BOLD, 84);
                end(canvas, period, 133, 106, 8, accent, BOLD, 20);
                center(canvas, date, 73, 118, 8, muted, MEDIUM, 110);
                break;
            case TALL:
                dial(canvas, 62, 64, 50);
                line(canvas, 14, 124, 110, 124, edge, .8f);
                center(canvas, snapshot.time, 62, 158, 32, ink, BOLD, 100);
                end(canvas, period, 110, 142, 8, accent, BOLD, 24);
                center(canvas, weekday(false), 62, 178, 10, muted, MEDIUM, 100);
                center(canvas, snapshot.day + " " + snapshot.monthShort, 62, 198, 13, ink, BOLD, 100);
                break;
            case SQUARE:
                dial(canvas, 64, 104, 54);
                line(canvas, 128, 26, 128, 182, edge, .8f);
                start(canvas, snapshot.time, 138, 90, 38, ink, BOLD, 98);
                end(canvas, period, 236, 58, 10, accent, BOLD, 35);
                start(canvas, weekday(true), 138, 118, 12, muted, MEDIUM, 98);
                start(canvas, snapshot.day, 138, 156, 36, ink, BOLD, 98);
                start(canvas, snapshot.monthLong + " " + snapshot.year, 138, 176, 11, muted, MEDIUM, 98);
                break;
            case WIDE:
                dial(canvas, 72, 62, 54);
                line(canvas, 146, 16, 146, 108, edge, .8f);
                start(canvas, snapshot.time, 160, 68, 44, ink, BOLD, 122);
                end(canvas, period, 282, 52, 9, accent, BOLD, 30);
                start(canvas, date, 160, 92, 11, muted, MEDIUM, 122);
                break;
            default:
                dial(canvas, 58, 62, 54);
                text(canvas, snapshot.time, 119, 70, 34, ink, BOLD, Paint.Align.LEFT, 96, true);
                start(canvas, date, 119, 91, 9, muted, MEDIUM, 94);
                end(canvas, period, 215, 39, 10, accent, BOLD, 30);
                break;
        }
    }

    private void dial(Canvas canvas, float x, float y, float radius) {
        if (dialDirty) {
            float d = radius * 2;
            // Store only the dial backplate. Hands move separately at the minute boundary.
            Canvas base = dialPicture.beginRecording((int) d + 2, (int) d + 2);
            float c = radius + 1;
            Shader metal = new RadialGradient(c, c, radius,
                    new int[]{light ? 0xffc2d1cf : 0xff3c494c, ground, light ? 0xffe6eeeb : 0xff263237, ground},
                    new float[]{0, .22f, .66f, 1}, Shader.TileMode.CLAMP);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            paint.setShader(metal);
            base.drawCircle(c, c, radius, paint);
            paint.setShader(null);
            ring(base, c, radius, edge, .8f);
            for (float r = radius * .33f; r < radius * .91f; r += 1.8f) {
                ring(base, c, r, light ? 0xffb8c9c6 : 0xff344044, .25f);
            }
            for (int i = 0; i < DIAL_X.length; i++) {
                if (simpleMarks && i % 15 != 0) continue;
                float inner = radius * (i % 15 == 0 ? .76f : i % 5 == 0 ? .815f : .87f);
                float outer = radius * .926f;
                line(base, c + DIAL_X[i] * inner, c + DIAL_Y[i] * inner,
                        c + DIAL_X[i] * outer, c + DIAL_Y[i] * outer,
                        i % 5 == 0 ? ink : muted, i % 15 == 0 ? 2.2f : .8f);
            }
            dialPicture.endRecording();
            dialDirty = false;
        }
        canvas.save();
        canvas.translate(x - radius - 1, y - radius - 1);
        canvas.drawPicture(dialPicture);
        canvas.restore();
        hand(canvas, x, y, radius * .52f, snapshot.hourDegrees(), Math.max(2.8f, radius * .078f));
        hand(canvas, x, y, radius * .76f, snapshot.minuteDegrees(), Math.max(1.8f, radius * .052f));
        paint.setColor(ground);
        canvas.drawCircle(x, y, Math.max(2.6f, radius * .067f) + .75f, paint);
        paint.setColor(accent);
        canvas.drawCircle(x, y, Math.max(2.6f, radius * .067f) - .75f, paint);
    }

    private void hand(Canvas canvas, float x, float y, float length, float degrees, float stroke) {
        double angle = Math.toRadians(degrees - 90);
        float u = (float) Math.cos(angle);
        float v = (float) Math.sin(angle);
        line(canvas, x - 5 * u, y - 5 * v, x + length * u, y + length * v, ink, stroke);
    }

    private void buildSweep(PathMeasure measure, float inset, float radius) {
        float right = surface.width - inset;
        float bottom = surface.height - inset;
        segment.rewind();
        // The SVG rect path starts at the upper-left tangent and runs clockwise.
        segment.moveTo(inset + radius, inset);
        segment.lineTo(right - radius, inset);
        rect.set(right - 2 * radius, inset, right, inset + 2 * radius);
        segment.arcTo(rect, -90, 90);
        segment.lineTo(right, bottom - radius);
        rect.set(right - 2 * radius, bottom - 2 * radius, right, bottom);
        segment.arcTo(rect, 0, 90);
        segment.lineTo(inset + radius, bottom);
        rect.set(inset, bottom - 2 * radius, inset + 2 * radius, bottom);
        segment.arcTo(rect, 90, 90);
        segment.lineTo(inset, inset + radius);
        rect.set(inset, inset, inset + 2 * radius, inset + 2 * radius);
        segment.arcTo(rect, 180, 90);
        segment.close();
        measure.setPath(new Path(segment), false);
    }

    private void drawPanorama(Canvas canvas) {
        paint.setColor(Color.WHITE);
        paint.setShader(halo);
        canvas.drawOval(surface.width * .02f, -surface.height * .2f, surface.width * .98f, surface.height, paint);
        paint.setShader(null);
        float p = surface.sweepInset;
        strokeRect(canvas, p, p, surface.width - 2 * p, surface.height - 2 * p, surface.sweepRadius, edge, 2.8f);
        drawProgress(canvas, daySweep, snapshot.dayProgress(), (accent & 0x00ffffff) | 0x38000000, 1.5f);
        String period = snapshot.period;
        String date = dateLabel();
        switch (surface) {
            case SMALL:
                center(canvas, snapshot.time, 73, 64, 40, ink, BOLD, 124);
                center(canvas, period, 73, 79, 8, accent, BOLD, 40);
                pill(canvas, 26, 86, 94, 18, 9);
                center(canvas, date, 73, 99, 8.5f, muted, MEDIUM, 82);
                break;
            case TALL:
                center(canvas, weekday(false), 62, 58, 12, muted, MEDIUM, 98);
                center(canvas, snapshot.time, 62, 114, 44, ink, BOLD, 102);
                center(canvas, period, 62, 134, 9, accent, BOLD, 40);
                pill(canvas, 14, 150, 96, 22, 11);
                center(canvas, snapshot.day + " " + snapshot.monthShort + " " + snapshot.year,
                        62, 165, 9.5f, muted, MEDIUM, 84);
                break;
            case SQUARE:
                center(canvas, snapshot.time, 122, 104, 70, ink, BOLD, 208);
                start(canvas, period, 210, 62, 11, accent, BOLD, 26);
                pill(canvas, 57, 130, 130, 24, 12);
                center(canvas, date + " " + snapshot.year, 122, 146, 11, muted, MEDIUM, 118);
                break;
            case WIDE:
                center(canvas, snapshot.time, 148, 76, 62, ink, BOLD, 240);
                pill(canvas, 88, 88, 120, 20, 10);
                center(canvas, date, 148, 102, 10.5f, muted, MEDIUM, 104);
                start(canvas, period, 218, 102, 9, accent, BOLD, 34);
                break;
            default:
                text(canvas, snapshot.time, 112, 76, 60, ink, BOLD, Paint.Align.CENTER, 180, true);
                pill(canvas, 55, 88, 114, 19, 9.5f);
                center(canvas, date, 112, 101, 10, muted, MEDIUM, 94);
                start(canvas, period, 184, 99, 9, accent, BOLD, 34);
                break;
        }
    }

    private void drawProgress(Canvas canvas, PathMeasure measure, float progress, int color, float stroke) {
        if (progress <= 0) return;
        segment.rewind();
        if (!measure.getSegment(0, measure.getLength() * progress, segment, true)) return;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(color);
        canvas.drawPath(segment, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSplit(Canvas canvas) {
        if (!flatPlates) {
            paint.setColor((ink & 0xffffff) | 0x07000000);
            float h = surface.height;
            segment.rewind();
            segment.moveTo(-30, h);
            segment.lineTo(70, 0);
            segment.lineTo(108, 0);
            segment.lineTo(8, h);
            segment.close();
            segment.moveTo(115, h);
            segment.lineTo(215, 0);
            segment.lineTo(240, 0);
            segment.lineTo(140, h);
            segment.close();
            canvas.drawPath(segment, paint);
        }
        String period = snapshot.period;
        switch (surface) {
            case SMALL:
                digits(canvas, 14, 16, .68f, 0, 48, 103, 66, false, 96);
                line(canvas, 92, 16, 92, 108, edge, 1);
                splitDate(canvas, 118, 40, 72, 93, 9, 28, 46);
                center(canvas, period, 118, 108, 6.5f, muted, MEDIUM, 42);
                break;
            case TALL:
                digits(canvas, 15, 16, .96f, 49, 48, 104, 64, true, 96);
                line(canvas, 16, 130, 108, 130, edge, 1);
                splitDate(canvas, 62, 154, 186, 204, 11, 36, 100);
                end(canvas, period, 105, 152, 8, accent, BOLD, 30);
                break;
            case SQUARE:
                digits(canvas, 34, 45, 1.15f, 0, 48, 103, 66, false, 90);
                line(canvas, 156, 24, 156, 184, edge, 1);
                splitDate(canvas, 195, 68, 120, 151, 14, 50, 75);
                start(canvas, period, 128, 163, 11, muted, BOLD, 26);
                break;
            case WIDE:
                digits(canvas, 42, 18, .85f, 0, 48, 103, 66, false, 117);
                line(canvas, 148, 20, 148, 104, edge, 1);
                splitDate(canvas, 222, 40, 76, 98, 12, 36, 120);
                center(canvas, period, 222, 114, 8, muted, MEDIUM, 50);
                break;
            default:
                digits(canvas, 29.2f, 20, .8f, 0, 48, 103, 66, false, 117);
                line(canvas, 142, 24, 142, 100, edge, 1);
                splitDate(canvas, 181, 38, 77, 98, 11, 36, 75);
                center(canvas, period, 181, 114, 7, muted, MEDIUM, 48);
                break;
        }
    }

    private void digits(Canvas canvas, float x, float y, float scale, float localX, float hourY, float minuteY,
            float size, boolean middle, float maximum) {
        Paint.Align anchor = middle ? Paint.Align.CENTER : Paint.Align.LEFT;
        canvas.save();
        canvas.translate(x, y);
        canvas.scale(scale, scale);
        text(canvas, snapshot.hour, localX, hourY, size, ink, HEAVY, anchor, maximum, true);
        text(canvas, snapshot.minutes, localX, minuteY, size, accent, HEAVY, anchor, maximum, true);
        canvas.restore();
    }

    private void splitDate(Canvas canvas, float x, float weekdayY, float dayY, float monthY, float small, float big, float max) {
        center(canvas, weekday(false), x, weekdayY, small, muted, MEDIUM, max);
        center(canvas, snapshot.day, x, dayY, big, ink, BOLD, max);
        center(canvas, snapshot.monthShort, x, monthY, small, muted, MEDIUM, max);
    }

    private void drawSpine(Canvas canvas) {
        String period = snapshot.period;
        String month = numericDate ? snapshot.monthNumber : snapshot.monthShort;
        switch (surface) {
            case SMALL:
                start(canvas, snapshot.time, 12, 48, 30, ink, BOLD, 92);
                center(canvas, weekday(false), 122, 29, 8.5f, muted, MEDIUM, 40);
                fillRect(canvas, 106, 36, 32, 16, 5, accent);
                center(canvas, month, 122, 48, 9, ground, BOLD, 28);
                line(canvas, 10, 62, 136, 62, edge, .8f);
                week(canvas, 10, 18, 16, 74, 22, 5, 89, 9);
                end(canvas, period, 96, 58, 7, muted, MEDIUM, 24);
                break;
            case TALL:
                center(canvas, weekday(true), 62, 34, 11, muted, MEDIUM, 100);
                fillRect(canvas, 42, 46, 40, 20, 6, accent);
                center(canvas, month, 62, 60, 10, ground, BOLD, 32);
                center(canvas, snapshot.time, 62, 106, 42, ink, BOLD, 106);
                end(canvas, period, 112, 88, 8, accent, BOLD, 28);
                line(canvas, 12, 124, 112, 124, edge, .8f);
                week(canvas, 8, 15.5f, 14, 138, 24, 5, 154, 9);
                center(canvas, snapshot.spineDate, 62, 190, 10, muted, MEDIUM, 108);
                break;
            case SQUARE:
                start(canvas, snapshot.time, 18, 92, 54, ink, BOLD, period.isEmpty() ? 150 : 128);
                start(canvas, period, 150, 92, 10, muted, MEDIUM, 25);
                center(canvas, weekday(true), 204, 58, 12, muted, MEDIUM, 60);
                fillRect(canvas, 178, 70, 52, 28, 8, accent);
                center(canvas, month, 204, 89, 13, ground, BOLD, 36);
                line(canvas, 16, 110, 228, 110, edge, .8f);
                week(canvas, 18, 30, 26, 128, 30, 7, 148, 13);
                break;
            case WIDE:
                start(canvas, snapshot.time, 18, 64, 48, ink, BOLD, period.isEmpty() ? 175 : 125);
                start(canvas, period, 146, 64, 9, muted, MEDIUM, 28);
                center(canvas, weekday(false), 252, 38, 11, muted, MEDIUM, 54);
                fillRect(canvas, 228, 48, 48, 22, 7, accent);
                center(canvas, month, 252, 64, 11, ground, BOLD, 34);
                line(canvas, 18, 78, 278, 78, edge, .8f);
                week(canvas, 18, 37.5f, 33, 86, 26, 7, 103, 12);
                break;
            default:
                text(canvas, snapshot.time, 12, 68, 48, ink, BOLD, Paint.Align.LEFT, 143, true);
                center(canvas, weekday(false), 186, 41, 10, muted, MEDIUM, 47);
                fillRect(canvas, 163, 54, 47, 24, 8, accent);
                center(canvas, month, 186.5f, 70, 11, ground, BOLD, 31);
                line(canvas, 13, 81, 211, 81, edge, .8f);
                week(canvas, 15, 28, 25, 90, 25, 8, 107, 12);
                end(canvas, period, 152, 78, 8, muted, MEDIUM, 27);
                break;
        }
    }

    private void week(Canvas canvas, float left, float step, float width, float top,
            float height, float radius, float baseline, float font) {
        for (int i = 0; i < snapshot.week.length; i++) {
            float x = left + i * step;
            boolean today = i == snapshot.weekOffset;
            int color = i == 0 || i == 6 ? accent : muted;
            if (today) fillRect(canvas, x, top, width, height, radius, accent);
            center(canvas, snapshot.week[i], x + width * .5f, baseline, font,
                    today ? ground : color, today ? BOLD : REGULAR, width - 2);
        }
    }

    private String dateLabel() {
        return longDate ? snapshot.weekdayLong + " " + snapshot.day + " " + snapshot.monthLong : snapshot.shortDate();
    }

    private String weekday(boolean forceLong) {
        return forceLong || longDate ? snapshot.weekdayLong : snapshot.weekdayShort;
    }

    private void pill(Canvas canvas, float x, float y, float w, float h, float r) {
        fillRect(canvas, x, y, w, h, r, ground);
        strokeRect(canvas, x, y, w, h, r, edge, .8f);
    }

    private void fillRect(Canvas canvas, float x, float y, float w, float h, float r, int color) {
        paint.setColor(color);
        canvas.drawRoundRect(x, y, x + w, y + h, r, r, paint);
    }

    private void strokeRect(Canvas canvas, float x, float y, float w, float h, float r, int color, float stroke) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        fillRect(canvas, x, y, w, h, r, color);
        paint.setStyle(Paint.Style.FILL);
    }

    private void ring(Canvas canvas, float center, float radius, int color, float stroke) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(color);
        canvas.drawCircle(center, center, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void line(Canvas canvas, float x, float y, float ex, float ey, int color, float stroke) {
        paint.setColor(color);
        paint.setStrokeWidth(stroke);
        canvas.drawLine(x, y, ex, ey, paint);
    }

    private void center(Canvas canvas, String value, float x, float y, float size, int color, Typeface font, float max) {
        text(canvas, value, x, y, size, color, font, Paint.Align.CENTER, max);
    }

    private void start(Canvas canvas, String value, float x, float y, float size, int color, Typeface font, float max) {
        text(canvas, value, x, y, size, color, font, Paint.Align.LEFT, max);
    }

    private void end(Canvas canvas, String value, float x, float y, float size, int color, Typeface font, float max) {
        text(canvas, value, x, y, size, color, font, Paint.Align.RIGHT, max);
    }

    private void text(Canvas canvas, String value, float x, float y, float size, int color, Typeface font,
            Paint.Align anchor, float maximum) {
        text(canvas, value, x, y, size, color, font, anchor, maximum, false);
    }

    private void text(Canvas canvas, String value, float x, float y, float size, int color, Typeface font,
            Paint.Align anchor, float span, boolean timeDigits) {
        if (value.isEmpty()) return;
        paint.setColor(color);
        paint.setTypeface(font);
        paint.setTextAlign(anchor);
        paint.setTextSize(size);
        boolean fixedSpan = timeDigits && surface.fixesTimeSpan();
        float scale = NativeDesktopClockModel.spanScale(paint.measureText(value), span, fixedSpan);
        if (fixedSpan) paint.setTextScaleX(scale);
        else if (scale < 1f) paint.setTextSize(size * scale);
        canvas.drawText(value, x, y, paint);
        if (fixedSpan) paint.setTextScaleX(1f);
    }

    /** One UI-thread timer and one set of environment listeners for all visible faces. */
    private static final class Ticker {
        private static final Ticker INSTANCE = new Ticker();
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final ArrayList<NativeDesktopClock> clocks = new ArrayList<>(4);
        private final Runnable tick = this::dispatch;
        private final BroadcastReceiver changes = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { environmentChanged(); }
        };
        private final ContentObserver hourFormat = new ContentObserver(handler) {
            @Override public void onChange(boolean selfChange) { environmentChanged(); }
        };
        private Context app;
        private final Runnable stopEnvironment = this::unregisterEnvironment;

        void add(NativeDesktopClock clock) {
            clocks.add(clock);
            handler.removeCallbacks(stopEnvironment);
            if (app == null) {
                app = clock.getContext().getApplicationContext();
                IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_CHANGED);
                filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
                filter.addAction(Intent.ACTION_LOCALE_CHANGED);
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    app.registerReceiver(changes, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    app.registerReceiver(changes, filter);
                }
                app.getContentResolver().registerContentObserver(Settings.System.getUriFor(Settings.System.TIME_12_24),
                        false, hourFormat);
            }
            schedule();
        }

        void remove(NativeDesktopClock clock) {
            clocks.remove(clock);
            if (clocks.isEmpty() && app != null) handler.postDelayed(stopEnvironment, 220L);
            schedule();
        }

        private void unregisterEnvironment() {
            if (app == null || !clocks.isEmpty()) return;
            app.unregisterReceiver(changes);
            app.getContentResolver().unregisterContentObserver(hourFormat);
            app = null;
        }

        private void environmentChanged() {
            for (NativeDesktopClock clock : clocks) clock.updateEnvironment();
            schedule();
        }

        private void dispatch() {
            long minute = minuteAt(System.currentTimeMillis());
            for (int i = 0; i < clocks.size(); i++) {
                NativeDesktopClock clock = clocks.get(i);
                if (clock.runsSweep() || clock.snapshot == null || clock.snapshot.minute != minute) clock.invalidate();
            }
            schedule();
        }

        void schedule() {
            handler.removeCallbacks(tick);
            if (clocks.isEmpty()) return;
            boolean seconds = false;
            for (int i = 0; i < clocks.size(); i++) {
                if (clocks.get(i).runsSweep()) {
                    seconds = true;
                    break;
                }
            }
            handler.postDelayed(tick, NativeDesktopClockModel.nextDelay(System.currentTimeMillis(), seconds));
        }
    }
}
