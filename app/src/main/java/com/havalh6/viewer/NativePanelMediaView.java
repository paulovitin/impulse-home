package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Artwork, transport and the independently updated position readout. */
final class NativePanelMediaView extends FrameLayout {
    private static final int MATCH = LayoutParams.MATCH_PARENT;
    private static final int WRAP = LayoutParams.WRAP_CONTENT;
    private static final int[] SOFT_SCRIM = {0x00060a0f, 0x38060a0f, 0x9e060a0f, 0xe6060a0f, 0xf2060a0f};
    private static final float[] SOFT_STOPS = {0f, .16f, .38f, .66f, 1f};
    private static final int[] COMPACT_SCRIM = {0x00060a0f, 0x9e060a0f, 0xeb060a0f, 0xf2060a0f};
    private static final float[] COMPACT_STOPS = {0f, .22f, .48f, 1f};
    private final NativePanels.Panel panel;
    private final NativePanels ui;
    private final NativePanelMediaViewLayout layout;
    private final FrameLayout artPlate;
    private final Artwork art;
    private final TextView title, artist, source;
    private String listenerHint;
    private final LyricsToggle toggle;
    private final NativePanelGlance.SourceChip app;
    private final Transport previous, play, next;
    private final FrameLayout chrome;
    private final LinearLayout body, metadata, synchronizedLyrics, controls;
    private final TextView[] words = new TextView[5];
    private final Progress progress;
    private NativePanelGlance.Media media;
    private boolean overArt;
    private boolean showingLyrics;
    private boolean lyricsMessage;
    private boolean lyricsStyleSet;
    private String[] paintedLyrics;

    static void build(NativePanels.Panel panel) {
        NativePanelMediaView view = new NativePanelMediaView(panel);
        panel.watch(NativePanels.MEDIA_KEY, NativePanels.MEDIA_LYRICS);
        panel.mediaLyrics = !panel.compact;
        panel.mediaTick = view::paintPosition;
        if (panel.popup) panel.graphic(view, 210);
        else {
            // The desktop treats clickable descendants as controls. Keep the
            // body action on the panel so it still allows editing and swipes.
            panel.setTag("media:widget");
            panel.setOnClickListener(v -> view.callOnClick());
            view.setClickable(false);
            panel.setPadding(0, 0, 0, 0);
            panel.addView(view, new LinearLayout.LayoutParams(MATCH, MATCH));
        }
        panel.bind(view::paintMedia);
    }

    private NativePanelMediaView(NativePanels.Panel panel) {
        super(panel.ui.context);
        this.panel = panel;
        ui = panel.ui;
        layout = new NativePanelMediaViewLayout(panel.columns, panel.rows);
        if (panel.popup) setTag("media:widget");
        art = new Artwork();
        LinearLayout content = new LinearLayout(ui.context);
        content.setOrientation(LinearLayout.HORIZONTAL);
        if (layout.split) {
            artPlate = new FrameLayout(ui.context);
            artPlate.addView(new Disc(), new LayoutParams(MATCH, MATCH));
            artPlate.addView(art, new LayoutParams(MATCH, MATCH));
            content.addView(artPlate, new LinearLayout.LayoutParams(0, MATCH));
        } else {
            artPlate = null;
            addView(art, new LayoutParams(MATCH, MATCH));
        }

        body = new LinearLayout(ui.context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.BOTTOM);
        content.addView(body, new LinearLayout.LayoutParams(layout.split ? 0 : MATCH, MATCH, layout.split ? 1f : 0f));
        chrome = new FrameLayout(ui.context);
        body.addView(chrome, new LinearLayout.LayoutParams(MATCH, WRAP));
        metadata = new LinearLayout(ui.context);
        metadata.setOrientation(LinearLayout.VERTICAL);
        title = line(layout.title, false);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(.01f);
        title.setTag("media:access");
        title.setOnClickListener(v -> {
            if (ui.mediaSnapshot().needsListener) ui.action("openNotificationAccess");
        });
        artist = line(layout.split || panel.rows > 1 && panel.columns > 1 ? 12 : 11, true);
        artist.setLetterSpacing(.05f);
        source = line(8.5f, true);
        source.setLetterSpacing(.12f);
        metadata.addView(source, new LinearLayout.LayoutParams(MATCH, WRAP));
        metadata.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));
        if (!layout.compact) metadata.addView(artist, new LinearLayout.LayoutParams(MATCH, WRAP));
        progress = new Progress();
        LinearLayout.LayoutParams reading = new LinearLayout.LayoutParams(MATCH, ui.dp(layout.compact ? 3 : 20));
        reading.topMargin = ui.dp(layout.split ? 10 : 6);
        metadata.addView(progress, reading);
        chrome.addView(metadata, new LayoutParams(MATCH, WRAP));

        synchronizedLyrics = new LyricRows();
        synchronizedLyrics.setTag("media:lyrics");
        synchronizedLyrics.setOrientation(LinearLayout.VERTICAL);
        synchronizedLyrics.setGravity(Gravity.CENTER_VERTICAL);
        if (!layout.compact) {
            for (int i = 0; i < words.length; i++) {
                words[i] = line(i == 2 ? layout.currentLyric : layout.lyric, i != 2);
                words[i].setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                words[i].setGravity(Gravity.CENTER);
                synchronizedLyrics.addView(words[i], new LinearLayout.LayoutParams(MATCH, WRAP));
            }
            synchronizedLyrics.setOnClickListener(v -> {
                if (ui.lyrics.offline()) ui.retryLyrics(false);
            });
            chrome.addView(synchronizedLyrics, new LayoutParams(MATCH, MATCH));
        }

        controls = new LinearLayout(ui.context);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        previous = new Transport(-1, "Faixa anterior", "mediaPrev");
        play = new Transport(0, "Reproduzir", "mediaPlayPause");
        next = new Transport(1, "Próxima faixa", "mediaNext");
        if (!layout.compact) controls.addView(previous, new LinearLayout.LayoutParams(0, 0));
        controls.addView(play, new LinearLayout.LayoutParams(0, 0));
        if (!layout.compact) {
            controls.addView(next, new LinearLayout.LayoutParams(0, 0));
            toggle = new LyricsToggle();
            controls.addView(toggle, new LinearLayout.LayoutParams(0, 0));
        } else toggle = null;
        LinearLayout.LayoutParams transport = new LinearLayout.LayoutParams(MATCH, WRAP);
        transport.topMargin = ui.dp(layout.compact ? 4 : 8);
        body.addView(controls, transport);
        addView(content, new LayoutParams(MATCH, MATCH));
        app = new NativePanelGlance.SourceChip(ui, !layout.compact);
        app.setTag("media:source");
        LayoutParams chip = new LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
        chip.setMarginEnd(ui.dp(layout.compact ? 6 : 8));
        chip.topMargin = ui.dp(layout.compact ? 6 : 8);
        addView(app, chip);
        setOnClickListener(v -> {
            NativePanelGlance.Media current = ui.mediaSnapshot();
            if (!current.active || current.canLaunch) ui.action("openMediaApp");
        });
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        int artWidth = layout.artWidth(width, height, ui.dp(256));
        boolean banner = showingLyrics && !layout.split && art.hasBitmap();
        int artHeight = layout.artHeight(height, ui.dp(layout.bannerHeight), banner);
        if (artPlate != null) artPlate.getLayoutParams().width = artWidth;
        else art.getLayoutParams().height = banner ? artHeight : MATCH;
        int padding = ui.dp(layout.padding);
        int top = layout.split ? ui.dp(30) : banner ? Math.max(padding, artHeight - ui.dp(14)) : padding;
        if (body.getPaddingTop() != top || body.getPaddingStart() != padding) {
            body.setPaddingRelative(padding, top, padding, padding);
        }
        boolean stretch = layout.split || showingLyrics;
        LinearLayout.LayoutParams chromeSize = (LinearLayout.LayoutParams) chrome.getLayoutParams();
        chromeSize.height = stretch ? 0 : WRAP;
        chromeSize.weight = stretch ? 1f : 0f;
        int columnWidth = layout.split ? width - artWidth : width;
        int gap = ui.dp(layout.split ? 10 : 6);
        int lyricWidth = layout.compact ? 0 : ui.dp(48);
        int extra = ui.dp(8);
        int button = layout.buttonWidth(columnWidth - 2 * padding, ui.dp(layout.button), extra, lyricWidth, gap);
        if (!layout.compact) {
            sizeControl(previous, button, button, 0);
            sizeControl(next, button, button, gap);
            sizeControl(toggle, lyricWidth, Math.max(ui.dp(26), Math.round(button * .7f)), gap);
        }
        sizeControl(play, button + extra, button + extra, layout.compact ? 0 : gap);
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (panel != null && panel.mediaLyrics) ui.syncLyrics();
    }

    private TextView line(float size, boolean muted) {
        TextView view = panel.text("", size, muted);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    private static void sizeControl(View view, int width, int height, int margin) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) view.getLayoutParams();
        params.width = width;
        params.height = height;
        params.setMarginStart(margin);
    }

    private void paintMedia() {
        media = ui.mediaSnapshot();
        boolean lyrics = !media.needsListener && layout.showLyrics(ui.lyricsOpen);
        boolean cover = !layout.split && media.art != null;
        if (showingLyrics != lyrics || !layout.split && art.hasBitmap() != cover) requestLayout();
        showingLyrics = lyrics;
        overArt = cover && !lyrics;
        art.update(media.art, cover && lyrics);
        if (artPlate != null) {
            artPlate.setBackgroundColor(ui.night() ? 0x13ffffff : 0x94ffffff);
            View disc = artPlate.getChildAt(0);
            NativePanelGlance.show(disc, media.art == null);
            if (media.art == null) disc.invalidate();
        }
        app.update(media.available ? media.packageName : "", media.available ? media.app : "", cover);
        ui.text(title, media.title);
        title.setClickable(media.needsListener);
        title.setFocusable(media.needsListener);
        int titleFlags = title.getPaintFlags();
        title.setPaintFlags(media.needsListener ? titleFlags | Paint.UNDERLINE_TEXT_FLAG
                : titleFlags & ~Paint.UNDERLINE_TEXT_FLAG);
        if (!layout.compact) {
            if (media.needsListener && listenerHint == null) {
                listenerHint = NativePermissionOffer.notificationHint(getContext());
            }
            String subtitle = media.needsListener ? listenerHint : media.artist;
            ui.text(artist, subtitle);
            NativePanelGlance.show(artist, !subtitle.isEmpty());
        }
        ui.text(source, media.source);
        int ink = overArt ? 0xfff7faff : ui.ink();
        int muted = overArt ? 0xffc9d4df : ui.muted();
        title.setTextColor(ink);
        artist.setTextColor(muted);
        boolean liveSource = media.available && media.playing;
        source.setTextColor(liveSource ? (overArt ? ink : ui.accent()) : muted);
        source.setAlpha(liveSource ? 1f : .75f);
        NativePanelGlance.show(metadata, !lyrics);
        NativePanelGlance.show(synchronizedLyrics, lyrics);
        if (toggle != null) {
            toggle.update(lyrics, lyrics || media.available);
            if (lyrics) {
                ui.syncLyrics();
                boolean offline = ui.lyrics.offline();
                synchronizedLyrics.setFocusable(offline);
                synchronizedLyrics.setImportantForAccessibility(offline
                        ? IMPORTANT_FOR_ACCESSIBILITY_YES : IMPORTANT_FOR_ACCESSIBILITY_NO);
                synchronizedLyrics.setContentDescription(offline ? "Tentar buscar a letra novamente" : null);
                styleLyrics(ui.lyrics.message());
                for (int i = 0; i < words.length; i++) {
                    words[i].setTextColor(i == 2 ? ui.ink() : ui.muted());
                }
            }
        }
        play.setContentDescription(media.playing ? "Pausar" : "Reproduzir");
        updateTransport(previous);
        updateTransport(play);
        updateTransport(next);
        NativePanelGlance.show(progress, layout.showProgress(media.available, media.duration, lyrics));
        paintPosition();
        progress.palette(overArt);
    }

    private void updateTransport(Transport button) {
        button.setEnabled(media.available);
        button.invalidate();
    }

    private void styleLyrics(boolean message) {
        if (lyricsStyleSet && lyricsMessage == message) return;
        lyricsStyleSet = true;
        lyricsMessage = message;
        for (int i = 0; i < words.length; i++) {
            TextView line = words[i];
            boolean current = i == 2;
            int lines = message || !layout.split ? 3 : 1;
            line.setTextSize(message ? 11 : current ? layout.currentLyric : layout.lyric);
            line.setSingleLine(lines == 1);
            line.setMaxLines(lines);
            line.setAlpha(message ? .60f : current ? 1f : i == 1 || i == 3 ? .52f : .32f);
            line.setVisibility(message && !current ? GONE : VISIBLE);
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) line.getLayoutParams();
            params.topMargin = message || i == 0 ? 0 : ui.dp(layout.lyricGap);
        }
    }

    private void paintPosition() {
        if (media == null) return;
        long position = ui.playback.position(media.position, media.duration);
        if (!showingLyrics) {
            if (progress.getVisibility() == VISIBLE) progress.update(position, media.duration);
            return;
        }
        String[] visible = ui.lyrics.at(position);
        if (visible == paintedLyrics) return;
        paintedLyrics = visible;
        for (int i = 0; i < words.length; i++) ui.text(words[i], visible[i]);
    }

    private final class LyricRows extends LinearLayout {
        LyricRows() {
            super(ui.context);
            setWillNotDraw(false);
            setVerticalFadingEdgeEnabled(true);
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            super.onSizeChanged(w, h, oldW, oldH);
            setFadingEdgeLength(Math.round(h * .22f));
        }

        @Override protected float getTopFadingEdgeStrength() { return 1f; }
        @Override protected float getBottomFadingEdgeStrength() { return 1f; }

        @Override protected void measureChildWithMargins(View child, int widthSpec, int widthUsed,
                                                        int heightSpec, int heightUsed) {
            // Centre the active verse at its full height and let the parent clip the surrounding rows.
            super.measureChildWithMargins(child, widthSpec, widthUsed, heightSpec, 0);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (getChildCount() != words.length) return;
            View current = words[2];
            int offset = (getHeight() - current.getTop() - current.getBottom()) / 2;
            if (offset == 0) return;
            for (View row : words) row.offsetTopAndBottom(offset);
        }
    }

    private final class Artwork extends View {
        private static final int TRANSITION_MS = 180;
        private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint outgoing = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint shade = new Paint();
        private final Matrix placement = new Matrix();
        private final Rect visible = new Rect();
        private Bitmap bitmap;
        private Bitmap previous;
        private boolean banner;
        private ValueAnimator transition;

        Artwork() {
            super(ui.context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            setTag("media:artwork");
        }

        boolean hasBitmap() { return bitmap != null; }

        void update(Bitmap next, boolean nextBanner) {
            if (bitmap == next && banner == nextBanner) return;
            boolean blend = bitmap != null && next != null && bitmap != next && banner == nextBanner
                    && canAnimate() && animationsEnabled();
            Bitmap old = bitmap;
            stopTransition();
            previous = blend ? old : null;
            bitmap = next;
            banner = nextBanner;
            configureShaders(getWidth(), getHeight());
            if (!blend) return;
            outgoing.setAlpha(255);
            transition = ValueAnimator.ofInt(255, 0);
            transition.setDuration(TRANSITION_MS);
            transition.addUpdateListener(animator -> {
                if (!canAnimate() || animator.getAnimatedFraction() >= 1f) {
                    stopTransition();
                } else {
                    outgoing.setAlpha((Integer) animator.getAnimatedValue());
                    invalidate();
                }
            });
            transition.start();
        }

        private boolean canAnimate() {
            return ui.foreground && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE
                    && getGlobalVisibleRect(visible);
        }

        private boolean animationsEnabled() {
            if (Build.VERSION.SDK_INT >= 26) return ValueAnimator.areAnimatorsEnabled();
            return android.provider.Settings.Global.getFloat(getContext().getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
        }

        private void stopTransition() {
            if (transition == null) return;
            transition.removeAllUpdateListeners();
            transition.cancel();
            transition = null;
            previous = null;
            outgoing.setShader(null);
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            stopTransition();
            super.onDetachedFromWindow();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            configureShaders(w, h);
        }

        private void configureShaders(int width, int height) {
            if (bitmap == null || width <= 0 || height <= 0) {
                image.setShader(null);
                outgoing.setShader(null);
                shade.setShader(null);
                invalidate();
                return;
            }
            Shader incomingCover = cover(bitmap, width, height);
            Shader outgoingCover = previous == null ? null : cover(previous, width, height);
            if (banner) {
                Shader mask = new LinearGradient(0, height * .55f, 0, height,
                        0xff000000, 0x00000000, Shader.TileMode.CLAMP);
                incomingCover = new ComposeShader(incomingCover, mask, PorterDuff.Mode.DST_IN);
                if (outgoingCover != null) outgoingCover = new ComposeShader(outgoingCover, mask, PorterDuff.Mode.DST_IN);
                shade.setShader(null);
            } else {
                if (!layout.split) {
                    boolean narrow = panel.columns == 1;
                    shade.setShader(new LinearGradient(0, 0, 0, height, narrow ? COMPACT_SCRIM : SOFT_SCRIM,
                            narrow ? COMPACT_STOPS : SOFT_STOPS, Shader.TileMode.CLAMP));
                } else shade.setShader(null);
            }
            image.setShader(incomingCover);
            outgoing.setShader(outgoingCover);
            invalidate();
        }

        private Shader cover(Bitmap bitmap, int width, int height) {
            float scale = Math.max((float) width / bitmap.getWidth(), (float) height / bitmap.getHeight());
            placement.setScale(scale, scale);
            placement.postTranslate((width - bitmap.getWidth() * scale) * .5f,
                    (height - bitmap.getHeight() * scale) * .5f);
            BitmapShader cover = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            cover.setLocalMatrix(placement);
            return cover;
        }

        @Override protected void onDraw(Canvas canvas) {
            if (image.getShader() == null) return;
            canvas.drawRect(0, 0, getWidth(), getHeight(), image);
            if (outgoing.getShader() != null) canvas.drawRect(0, 0, getWidth(), getHeight(), outgoing);
            if (shade.getShader() != null) canvas.drawRect(0, 0, getWidth(), getHeight(), shade);
        }
    }

    private final class LyricsToggle extends TextView {
        private int fill, border;
        LyricsToggle() {
            super(ui.context);
            setText("LETRA");
            setGravity(Gravity.CENTER);
            setSingleLine(true);
            setTextSize(10);
            setLetterSpacing(.10f);
            setFocusable(true);
            setOnClickListener(v -> {
                if (!isEnabled()) return;
                ui.toggleLyrics();
                paintMedia();
            });
        }

        void update(boolean selected, boolean enabled) {
            setSelected(selected);
            setEnabled(enabled);
            setContentDescription(selected ? "Ocultar letra" : "Letra");
            setTextColor(selected ? 0xff06131a : overArt ? 0xfff4f7fb : ui.ink());
            setAlpha(enabled ? 1f : .32f);
            int nextFill = selected ? ui.accent() : overArt ? 0x8036424e : ui.inset();
            int nextBorder = selected ? ui.accent() : overArt ? 0x91ebf6fc : ui.outline();
            if (nextFill != fill || nextBorder != border) {
                fill = nextFill;
                border = nextBorder;
                setBackground(new RippleDrawable(ColorStateList.valueOf(0x50718b9d), ui.box(fill, border, 99), null));
            }
        }

        @Override public CharSequence getAccessibilityClassName() { return android.widget.ToggleButton.class.getName(); }

        @SuppressWarnings("deprecation") // Android 9 exposes the boolean checked value.
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setCheckable(true);
            info.setChecked(isSelected());
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            float scale = isEnabled() && isPressed() ? .94f : 1f;
            setScaleX(scale);
            setScaleY(scale);
        }
    }

    private final class Disc extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        Disc() { super(ui.context); }
        @Override protected void onDraw(Canvas canvas) {
            paint.setColor(ui.ink());
            paint.setAlpha(128);
            paint.setStrokeWidth(Math.max(1f, Math.min(getWidth(), getHeight()) * .0275f));
            paint.setStyle(Paint.Style.STROKE);
            float x = getWidth() * .5f, y = getHeight() * .5f;
            float size = Math.min(getWidth(), getHeight());
            canvas.drawCircle(x, y, size * .165f, paint);
            canvas.drawCircle(x, y, size * .044f, paint);
        }
    }

    private final class Transport extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path triangle = new Path();
        final int glyph;
        Transport(int glyph, String description, String action) {
            super(ui.context);
            this.glyph = glyph;
            setContentDescription(description);
            setFocusable(true);
            setOnClickListener(v -> {
                if (ui.mediaSnapshot().available) ui.action(action);
            });
            GradientDrawable mask = new GradientDrawable();
            mask.setShape(GradientDrawable.OVAL);
            mask.setColor(0xffffffff);
            setBackground(new RippleDrawable(ColorStateList.valueOf(0x50718b9d), null, mask));
        }

        @Override public CharSequence getAccessibilityClassName() { return android.widget.Button.class.getName(); }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float x = getWidth() * .5f, y = getHeight() * .5f;
            boolean enabled = isEnabled();
            boolean accent = glyph == 0 && enabled;
            int ink = overArt ? 0xfff3f7fc : ui.ink();
            canvas.save();
            if (enabled && isPressed()) canvas.scale(.94f, .94f, x, y);
            float radius = Math.max(0, Math.min(x, y) - .5f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(accent ? ui.accent() : overArt ? 0x8036424e : ui.inset());
            if (!enabled) paint.setAlpha(Math.round(paint.getAlpha() * .32f));
            canvas.drawCircle(x, y, radius, paint);
            if (!accent) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(ui.dp(1));
                paint.setColor(overArt ? 0x91ebf6fc : ui.outline());
                if (!enabled) paint.setAlpha(Math.round(paint.getAlpha() * .32f));
                canvas.drawCircle(x, y, radius, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(accent ? 0xff06131a : ink);
            if (!enabled) paint.setAlpha(Math.round(paint.getAlpha() * .32f));
            canvas.save();
            canvas.translate(x, y);
            float glyphScale = Math.min(getWidth(), getHeight()) * .48f / 24f;
            canvas.scale(glyphScale, glyphScale);
            if (glyph == 0 && media != null && media.playing) {
                canvas.drawRoundRect(-5, -6, -1, 6, 1, 1, paint);
                canvas.drawRoundRect(1, -6, 5, 6, 1, 1, paint);
            } else {
                if (glyph < 0) canvas.scale(-1, 1);
                float offset = glyph == 0 ? 0 : -2;
                triangle.reset();
                triangle.moveTo(-4 + offset, -6);
                triangle.lineTo(6 + offset, 0);
                triangle.lineTo(-4 + offset, 6);
                triangle.close();
                canvas.drawPath(triangle, paint);
                if (glyph != 0) canvas.drawRoundRect(4, -6, 6, 6, 1, 1, paint);
            }
            canvas.restore();
            canvas.restore();
        }
    }

    private final class Progress extends View {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        int trackColor, fillColor, labelColor;
        long position, duration;
        String elapsed = "0:00", total = "";
        Progress() {
            super(ui.context);
            setTag("media:progress");
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        void update(long next, long length) {
            if (next == position && length == duration) return;
            if (next / 1000 != position / 1000) elapsed = NativePanelPlayback.time(next);
            if (length != duration) total = NativePanelPlayback.time(length);
            position = next;
            duration = length;
            invalidate();
        }

        void palette(boolean overArt) {
            int track = overArt ? 0x66ebf6fc : ui.outline();
            int current = ui.accent();
            int label = overArt ? 0xffc9d4df : ui.muted();
            if (trackColor == track && fillColor == current && labelColor == label) return;
            trackColor = track;
            fillColor = current;
            labelColor = label;
            invalidate();
        }

        @Override public CharSequence getAccessibilityClassName() { return android.widget.ProgressBar.class.getName(); }

        @SuppressWarnings("deprecation") // RangeInfo.obtain is available on the Android 9 head unit.
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            if (duration > 0) {
                info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                        AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, 100,
                        Math.round(position * 100d / duration)));
                info.setContentDescription(elapsed + " / " + total);
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            if (duration <= 0) return;
            float height = ui.dp(3), radius = height * .5f;
            paint.setColor(trackColor);
            canvas.drawRoundRect(0, 0, getWidth(), height, radius, radius, paint);
            paint.setColor(fillColor);
            float end = getWidth() * (float) ((double) position / duration);
            if (end > 0) canvas.drawRoundRect(0, 0, end, height, radius, radius, paint);
            if (panel.compact) return;
            paint.setColor(labelColor);
            paint.setTextSize(ui.dp(10));
            paint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(elapsed, 0, height + ui.dp(12), paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText(total, getWidth(), height + ui.dp(12), paint);
        }
    }

}
