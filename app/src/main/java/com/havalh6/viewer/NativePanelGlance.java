package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.Locale;
import java.util.TimeZone;

final class NativePanelGlance {
    private NativePanelGlance() {}

    static void build(NativePanels.Panel p) {
        switch (p.type) {
            case "navigation": NativePanelNavigationView.build(p); break;
            case "media": NativePanelMediaView.build(p); break;
            case "profile": NativePanelProfile.build(p); break;
            default: clock(p); break;
        }
    }

    static void show(View view, boolean visible) {
        int next = visible ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != next) view.setVisibility(next);
    }

    static final class SourceChip extends LinearLayout {
        private final NativePanels ui;
        private final ImageView icon;
        private final TextView title;
        private final boolean name;
        private String identity;
        private Boolean onArtwork;

        SourceChip(NativePanels ui, boolean showName) {
            super(ui.context);
            this.ui = ui;
            name = showName;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(ui.dp(5), ui.dp(3), ui.dp(5), ui.dp(3));
            icon = new ImageView(ui.context);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(icon, new LayoutParams(ui.dp(18), ui.dp(18)));
            title = new TextView(ui.context);
            title.setTextSize(10);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            title.setMaxWidth(ui.dp(96));
            LayoutParams text = new LayoutParams(-2, -2);
            text.leftMargin = ui.dp(4);
            addView(title, text);
            setVisibility(GONE);
        }

        void update(String pkg, String label, boolean overArt) {
            String source = pkg + '|' + label;
            if (!source.equals(identity)) {
                identity = source;
                Drawable artwork = ui.art.sourceIcon(pkg, label);
                boolean hasText = name && !label.isEmpty();
                icon.setImageDrawable(artwork);
                show(icon, artwork != null);
                show(title, hasText);
                ui.text(title, label);
                show(this, artwork != null || hasText);
                setContentDescription(label.isEmpty() ? pkg : label);
            }
            int foreground = overArt ? 0xfff5f8fc : ui.ink();
            if (onArtwork == null || onArtwork != overArt || title.getCurrentTextColor() != foreground) {
                title.setTextColor(foreground);
                setBackground(ui.box(overArt ? 0x9b121b24 : ui.inset(), overArt ? 0x56ebf6fc : ui.outline(), 9));
                onArtwork = overArt;
            }
        }
    }

    private static void clock(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        boolean rail = p.type.equals("clockRail");
        p.watch("app.viewer.clock");
        JSONObject config = new JSONObject();
        try {
            config.put(rail ? "face" : "style", rail ? "panorama" : "meridian");
        } catch (org.json.JSONException ignored) {
            // Constant property names and values are valid JSON.
        }
        NativeDesktopClock face = new NativeDesktopClock(ui.context, config, rail, !ui.night(), ui.accent());
        if (p.popup) {
            p.graphic(face, 120);
            p.label(TimeZone.getDefault().getID(), 11, true);
            p.cell(p.row(), p.button("Configurar relógio", () -> ui.action("openClockSettings")));
        } else {
            p.addView(face, new LinearLayout.LayoutParams(-1, 0, 1));
            p.setOnClickListener(v -> ui.action("openClockSettings"));
        }
        p.bind(() -> {
            face.updateConfig(config, !ui.night(), ui.accent());
            face.invalidate();
        });
    }

    static String joined(String... words) {
        StringBuilder out = new StringBuilder();
        for (String word : words) {
            if (word == null || word.isEmpty()) continue;
            if (out.length() > 0) out.append(" · ");
            out.append(word);
        }
        return out.toString();
    }

    static final class Media {
        final String title, artist, album, app, source, trackKey, packageName;
        final boolean available, active, playing, needsListener, canLaunch;
        final Bitmap art;
        final long duration, position;
        Media(NativePanels ui) {
            JSONObject payload = ui.mediaPayload();
            MediaTrack track = ui.host.media();
            needsListener = payload != null && payload.optBoolean("needsListener");
            available = NativePanelPlayback.hasTrack(payload, track == null ? "" : track.title,
                    track == null ? "" : track.artist);
            // A new session can start playback before it publishes track metadata.
            playing = !needsListener && (payload != null ? payload.optBoolean("playing")
                    : track != null && track.playing);
            packageName = payload != null ? string(payload, "packageName") : track == null ? "" : track.packageName;
            String rawTitle = payload != null ? string(payload, "title") : track == null ? "" : track.title;
            String rawArtist = payload != null ? string(payload, "artist") : track == null ? "" : track.artist;
            app = payload != null ? string(payload, "appLabel") : track == null ? "" : track.appLabel;
            album = payload != null ? string(payload, "album") : track == null ? "" : track.album;
            active = NativePanelPlayback.hasActivePlayer(payload, available, album, track != null && track.playing);
            trackKey = available ? MediaNowPlaying.lyricsKey(rawTitle, rawArtist) : "";
            canLaunch = NativePanelPlayback.canLaunch(payload, active, packageName);
            title = available ? NativePanelData.first(rawTitle, "Faixa sem título") :
                    needsListener ? "Permitir acesso às notificações" : "Nada tocando";
            artist = available ? NativePanelData.first(rawArtist, album) : "";
            source = needsListener ? "ACESSO À MÍDIA NECESSÁRIO" : available
                    ? NativePanelData.first(app, "Mídia").toUpperCase(Locale.ROOT)
                        + (playing ? " · TOCANDO" : " · PAUSADO")
                    : "MÍDIA · SEM FAIXA";
            duration = payload != null ? payload.optLong("durationMs") : track == null ? 0 : track.durationMs;
            position = payload != null ? payload.optLong("positionMs") : track == null ? 0 : track.currentPositionMs();
            Bitmap publishedArt = available ? ui.host.mediaArt() : null;
            boolean sameTrack = track != null && packageName.equals(track.packageName)
                    && rawTitle.equals(track.title) && rawArtist.equals(track.artist);
            art = !available || publishedArt != null ? publishedArt : sameTrack ? track.art : null;
        }
    }

    static String string(JSONObject value, String key) {
        return value == null || value.isNull(key) ? "" : value.optString(key, "");
    }
}
