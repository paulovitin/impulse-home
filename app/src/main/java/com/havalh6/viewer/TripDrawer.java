package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;

/**
 * The Viagens drawer over the player's video: the trips of a period, newest first, the one playing
 * marked. Native because the page is under the video. Main thread only.
 */
final class TripDrawer extends LinearLayout {
    private static final String PREF_PERIOD = "tripPeriod";
    private static final String[] PERIODS = {"Semana", "Mês", "Tudo"};
    private static final int GREEN = 0xFF3FE0A8;

    interface Listener {
        void onTrip(long start);

        void onDismiss();
    }

    private final Listener listener;
    private final long current;
    private final String prefs;
    private final TextView[] chips = new TextView[PERIODS.length];
    private final TextView note;
    private final ListView list;
    private final Rows rows = new Rows();
    private List<TripList.Item> all = new ArrayList<>();
    private List<TripList.Item> shown = new ArrayList<>();
    private int period;

    TripDrawer(Context c, String prefs, long current, Listener listener) {
        super(c);
        this.listener = listener;
        this.current = current;
        this.prefs = prefs;
        period = Math.max(0, Math.min(TripList.ALL,
                c.getSharedPreferences(prefs, Context.MODE_PRIVATE).getInt(PREF_PERIOD, TripList.WEEK)));
        setOrientation(VERTICAL);
        setBackgroundColor(0xF20F141A);
        setClickable(true); // nothing under it takes its taps
        LinearLayout head = new LinearLayout(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(14), dp(8), dp(8), dp(8));
        for (int i = 0; i < PERIODS.length; i++) {
            final int p = i;
            TextView b = text(17, Color.WHITE);
            b.setText(PERIODS[i]);
            b.setGravity(Gravity.CENTER);
            b.setOnClickListener(v -> {
                getContext().getSharedPreferences(this.prefs, Context.MODE_PRIVATE).edit().putInt(PREF_PERIOD, p).apply();
                show(p);
            });
            chips[i] = b;
            LayoutParams lp = new LayoutParams(0, dp(48), 1f);
            lp.rightMargin = dp(8);
            head.addView(b, lp);
        }
        TextView close = text(24, 0xFFB8C2CC);
        close.setText("✕");
        close.setContentDescription("Fechar a lista de viagens");
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> listener.onDismiss());
        head.addView(close, new LayoutParams(dp(56), dp(48)));
        addView(head, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        note = text(18, 0xFF8B97A3);
        note.setGravity(Gravity.CENTER);
        note.setText("…");
        addView(note, new LayoutParams(LayoutParams.MATCH_PARENT, dp(90)));
        list = new ListView(c);
        list.setAdapter(rows);
        list.setDivider(new ColorDrawable(0x14FFFFFF));
        list.setDividerHeight(Math.max(1, dp(1)));
        list.setOnItemClickListener((parent, v, at, id) -> {
            long start = shown.get(at).start;
            if (start == current) listener.onDismiss();
            else listener.onTrip(start);
        });
        addView(list, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        styleChips();
    }

    /** The saved trips, newest first. Opens on the one playing, widening the period if it must. */
    void setTrips(List<TripList.Item> items) {
        all = items;
        show(TripList.showing(all, period, System.currentTimeMillis(), current));
    }

    private void show(int p) {
        period = p;
        styleChips();
        shown = TripList.inPeriod(all, p, System.currentTimeMillis());
        rows.notifyDataSetChanged();
        note.setText("sem viagens");
        note.setVisibility(shown.isEmpty() ? VISIBLE : GONE);
        int at = TripList.indexOf(shown, current);
        // One row above it, so the list does not look as if it started there.
        list.setSelection(Math.max(0, at - 1));
    }

    private void styleChips() {
        for (int i = 0; i < chips.length; i++) {
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(24));
            bg.setColor(i == period ? 0xFFE8EDF2 : 0x22FFFFFF);
            chips[i].setBackground(bg);
            chips[i].setTextColor(i == period ? 0xFF0A0D11 : 0xFFB8C2CC);
            chips[i].setSelected(i == period);
        }
    }

    private TextView text(int size, int color) {
        TextView t = new TextView(getContext());
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private final class Rows extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int i) {
            return shown.get(i);
        }

        @Override
        public long getItemId(int i) {
            return shown.get(i).start;
        }

        @Override
        public View getView(int i, View old, ViewGroup parent) {
            Row r = old instanceof Row ? (Row) old : new Row(getContext());
            r.bind(shown.get(i));
            return r;
        }
    }

    private final class Row extends LinearLayout {
        private final TextView title = text(19, Color.WHITE);
        private final TextView meta = text(15, 0xFF8B97A3);
        private final VideoIcon icon;

        Row(Context c) {
            super(c);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(16), 0, dp(16), 0);
            setMinimumHeight(dp(68));
            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(VERTICAL);
            texts.addView(title);
            texts.addView(meta);
            addView(texts, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
            icon = new VideoIcon(c);
            LayoutParams lp = new LayoutParams(dp(30), dp(30));
            lp.leftMargin = dp(10);
            addView(icon, lp);
        }

        void bind(TripList.Item i) {
            boolean on = i.start == current;
            title.setText(TripList.title(i));
            title.setTextColor(on ? GREEN : Color.WHITE);
            meta.setText(TripList.meta(i, TimeZone.getDefault()));
            setBackgroundColor(on ? 0x1F3FE0A8 : Color.TRANSPARENT);
            icon.setState(i.video);
            setContentDescription(title.getText() + ", " + meta.getText()
                    + (i.video == TripList.VIDEO ? ", com vídeo" : i.video == TripList.EXPIRED ? ", vídeo expirado" : ""));
        }
    }

    /** A camera; struck through when the video expired; nothing when there never was one. */
    private final class VideoIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int state;

        VideoIcon(Context c) {
            super(c);
        }

        void setState(int s) {
            state = s;
            setVisibility(s == TripList.NO_VIDEO ? INVISIBLE : VISIBLE);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float u = getWidth() / 24f;
            p.setColor(state == TripList.VIDEO ? 0xFFB48CFF : 0xFF5C6772);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * u);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeCap(Paint.Cap.ROUND);
            c.drawRoundRect(3 * u, 7 * u, 15 * u, 17 * u, 2 * u, 2 * u, p);
            android.graphics.Path lens = new android.graphics.Path();
            lens.moveTo(15 * u, 11 * u);
            lens.lineTo(21 * u, 8 * u);
            lens.lineTo(21 * u, 16 * u);
            lens.lineTo(15 * u, 13 * u);
            c.drawPath(lens, p);
            if (state == TripList.EXPIRED) c.drawLine(4 * u, 4 * u, 20 * u, 20 * u, p);
        }
    }
}
