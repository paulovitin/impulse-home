package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Turn-by-turn and idle glances on the widget board and in the focused panel. */
final class NativePanelNavigationView {
    private NativePanelNavigationView() {}

    static void build(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        p.watch(NativePanelNavigation.NAV, NativePanelNavigation.SESSION, NativePanelNavigation.PLACE);
        LinearLayout header = row(ui);
        p.body.addView(header, new LinearLayout.LayoutParams(-1, -2));
        if (!p.popup) {
            TextView title = p.text("NAVEGAÇÃO", p.compact ? 9 : 10, false);
            title.setLetterSpacing(.1f);
            header.addView(title);
        }
        TextView source = single(p, "", p.compact ? 8 : 10, true);
        source.setGravity(p.popup ? Gravity.START : Gravity.END);
        LinearLayout.LayoutParams sourceSize = new LinearLayout.LayoutParams(0, -2, 1);
        sourceSize.leftMargin = p.popup ? 0 : ui.dp(5);
        header.addView(source, sourceSize);
        NativePanelGlance.SourceChip app = new NativePanelGlance.SourceChip(ui, false);
        header.addView(app, new LinearLayout.LayoutParams(-2, -2));

        FrameLayout glance = new FrameLayout(ui.context);
        LinearLayout.LayoutParams glanceSize = new LinearLayout.LayoutParams(-1, p.popup ? -2 : 0, p.popup ? 0 : 1);
        glanceSize.topMargin = ui.dp(4);
        p.body.addView(glance, glanceSize);
        boolean compact = p.compact;
        boolean wide = !p.popup && !compact;
        LinearLayout live = column(ui);
        LinearLayout idle = column(ui);
        glance.addView(live, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        glance.addView(idle, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));

        TurnIcon turn = new TurnIcon(ui);
        turn.setTag("navigation:turn");
        Doodle route = new Doodle(ui);
        route.setTag("navigation:route");
        TextView distance = single(p, "", compact ? 17 : 22, false);
        distance.setGravity(Gravity.CENTER);
        TextView headline = single(p, "", compact ? 21 : 24, false);
        headline.setTag("navigation:street");
        TextView locality = single(p, "", compact ? 21 : 24, false);
        locality.setTag("navigation:locality");
        TextView city = single(p, "", compact ? 12 : 14, true);
        city.setTag("navigation:city");
        TextView hint = p.text("", 11, true);
        TextView guidance = p.text(NativePanelNavigation.START_GUIDANCE, compact ? 9 : 11, true);
        LinearLayout readings = compact ? column(ui) : row(ui);
        readings.setTag("navigation:trip");
        LinearLayout idleCopy = column(ui);
        idleCopy.addView(city);
        if (p.popup) idleCopy.addView(hint);
        idleCopy.addView(guidance);

        if (compact) {
            compactGlance(ui, live, headline, maneuver(ui, turn, distance, false, 45), readings);
            compactGlance(ui, idle, locality, route, idleCopy);
        } else if (wide) {
            wideGlance(ui, live, headline, maneuver(ui, turn, distance, true, 48), readings);
            wideGlance(ui, idle, locality, route, idleCopy);
        } else {
            popupGlance(ui, live, headline, maneuver(ui, turn, distance, false, 62), readings);
            popupGlance(ui, idle, locality, route, idleCopy);
        }

        Metric remaining = new Metric(p, readings, "RESTANTE", compact, false);
        Metric duration = new Metric(p, readings, "TEMPO", compact, false);
        Metric eta = new Metric(p, readings, "CHEGADA", compact, true);
        p.bind(() -> {
            NativePanelNavigation.Snapshot state = ui.navigationSnapshot();
            ui.text(source, state.source);
            app.update(state.packageName, state.packageName.isEmpty() ? "" : "Android Auto", false);
            NativePanelGlance.show(live, state.active);
            NativePanelGlance.show(idle, !state.active);
            if (state.active) {
                turn.update(state.state);
                ui.text(headline, state.street);
                ui.text(distance, state.distance);
                NativePanelGlance.show(distance, !state.distance.isEmpty());
                remaining.update(state.remaining);
                duration.update(state.duration);
                eta.update(state.eta);
            } else {
                turn.resetAnimation();
                route.update();
                ui.text(locality, state.street);
                ui.text(city, state.city);
                NativePanelGlance.show(city, !state.city.isEmpty());
                if (p.popup) {
                    ui.text(hint, state.hint);
                    NativePanelGlance.show(hint, !NativePanelNavigation.OPEN.equals(state.hint));
                }
            }
        });

        if (p.popup) {
            p.space(8);
            LinearLayout actions = p.row();
            p.cell(actions, p.button(NativePanelNavigation.OPEN, () -> ui.action("openNavigation")));
            p.cell(actions, p.button("App padrão…", () -> ui.action("pickDefaultApp:navigation")));
        } else {
            p.setOnClickListener(v -> ui.action("openNavigation"));
        }
    }

    private static LinearLayout row(NativePanels ui) {
        LinearLayout layout = new LinearLayout(ui.context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private static LinearLayout column(NativePanels ui) {
        LinearLayout layout = new LinearLayout(ui.context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private static TextView single(NativePanels.Panel p, String text, int sp, boolean muted) {
        TextView view = p.text(text, sp, muted);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    private static LinearLayout maneuver(NativePanels ui, View turn, TextView distance, boolean horizontal, int size) {
        LinearLayout layout = horizontal ? row(ui) : column(ui);
        layout.setGravity(Gravity.CENTER);
        layout.addView(turn, new LinearLayout.LayoutParams(ui.dp(size), ui.dp(size)));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(-2, -2);
        if (horizontal) second.leftMargin = ui.dp(5);
        else second.topMargin = ui.dp(2);
        layout.addView(distance, second);
        return layout;
    }

    private static void compactGlance(NativePanels ui, LinearLayout section, TextView heading, View figure, View readings) {
        heading.setGravity(Gravity.CENTER);
        section.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout details = row(ui);
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, -2);
        row.topMargin = ui.dp(6);
        section.addView(details, row);
        details.addView(figure, new LinearLayout.LayoutParams(0, figure instanceof Doodle ? ui.dp(46) : -2, 1));
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0, -2, 1);
        side.leftMargin = ui.dp(5);
        details.addView(readings, side);
    }

    private static void wideGlance(NativePanels ui, LinearLayout section, TextView heading, View figure, LinearLayout readings) {
        LinearLayout first = row(ui);
        first.setGravity(Gravity.CENTER);
        section.addView(first, new LinearLayout.LayoutParams(-1, -2));
        first.addView(figure, new LinearLayout.LayoutParams(figure instanceof Doodle ? ui.dp(52) : -2, ui.dp(50)));
        LinearLayout.LayoutParams title = new LinearLayout.LayoutParams(-2, -2);
        title.leftMargin = ui.dp(10);
        first.addView(heading, title);
        readings.setGravity(Gravity.CENTER);
        for (int i = 0; i < readings.getChildCount(); i++) {
            TextView label = (TextView) readings.getChildAt(i);
            label.setGravity(Gravity.CENTER);
        }
        LinearLayout.LayoutParams details = new LinearLayout.LayoutParams(-1, -2);
        details.topMargin = ui.dp(6);
        section.addView(readings, details);
    }

    private static void popupGlance(NativePanels ui, LinearLayout section, TextView heading, View figure, View readings) {
        LinearLayout group = row(ui);
        section.addView(group, new LinearLayout.LayoutParams(-1, -2));
        int size = figure instanceof Doodle ? ui.dp(60) : -2;
        group.addView(figure, new LinearLayout.LayoutParams(size, size));
        LinearLayout copy = column(ui);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.leftMargin = ui.dp(12);
        group.addView(copy, params);
        copy.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        copy.addView(readings, new LinearLayout.LayoutParams(-1, -2));
    }

    private static final class Metric {
        private final NativePanels ui;
        private final LinearLayout block;
        private final TextView value;
        private final boolean highlight;

        Metric(NativePanels.Panel p, LinearLayout owner, String name, boolean compact, boolean highlight) {
            ui = p.ui;
            this.highlight = highlight;
            block = column(ui);
            block.setGravity(compact ? Gravity.START : Gravity.CENTER_HORIZONTAL);
            owner.addView(block, new LinearLayout.LayoutParams(compact ? -1 : 0, -2, compact ? 0 : 1));
            TextView caption = p.text(name, compact ? 8 : 9, true);
            value = single(p, "", compact ? 15 : 20, false);
            if (compact) block.addView(caption);
            block.addView(value);
            if (!compact) block.addView(caption);
        }

        void update(String text) {
            NativePanelGlance.show(block, !text.isEmpty());
            ui.text(value, text);
            if (highlight && value.getCurrentTextColor() != ui.accent()) value.setTextColor(ui.accent());
        }
    }

    private static final class Doodle extends View {
        private final NativePanels ui;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int accent, track;

        Doodle(NativePanels ui) {
            super(ui.context);
            this.ui = ui;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            path.moveTo(9, 52);
            path.cubicTo(13, 30, 30, 40, 32, 25);
            path.cubicTo(34, 10, 45, 9, 55, 9);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void update() {
            int nextAccent = ui.accent(), nextTrack = ui.outline();
            if (accent == nextAccent && track == nextTrack) return;
            accent = nextAccent;
            track = nextTrack;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            int size = Math.min(getWidth(), getHeight());
            int save = canvas.save();
            canvas.translate((getWidth() - size) / 2f, (getHeight() - size) / 2f);
            canvas.scale(size / 60f, size / 60f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(track);
            paint.setStrokeWidth(6);
            canvas.drawPath(path, paint);
            paint.setColor(accent);
            paint.setStrokeWidth(2.6f);
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(9, 52, 3, paint);
            canvas.restoreToCount(save);
        }
    }

    private static final class TurnIcon extends View {
        private final NativePanels ui;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private String state = "";
        private Drawable direction;
        private int tint;

        TurnIcon(NativePanels ui) {
            super(ui.context);
            this.ui = ui;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.2f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void update(String next) {
            int color = ui.accent();
            boolean changed = !state.equals(next);
            if (!changed && tint == color) return;
            if (changed) {
                boolean wasVisible = !state.isEmpty() && isAttachedToWindow() && isShown();
                state = next;
                int resource = iconFor(next);
                direction = resource == 0 ? null : getContext().getDrawable(resource);
                if (direction != null) direction = direction.mutate();
                else {
                    path.rewind();
                    if (next.equals("exit")) {
                        path.moveTo(6, 4); path.lineTo(6, 20);
                        path.moveTo(6, 12); path.lineTo(18, 12);
                        path.moveTo(14.5f, 8.5f); path.lineTo(18, 12); path.lineTo(14.5f, 15.5f);
                    } else {
                        path.moveTo(12, 21); path.lineTo(6.8f, 10.2f);
                        path.cubicTo(5.7f, 7.8f, 7.4f, 4.8f, 12, 4.8f);
                        path.cubicTo(16.6f, 4.8f, 18.3f, 7.8f, 17.2f, 10.2f);
                        path.close();
                    }
                }
                if (wasVisible && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) {
                    animate().cancel();
                    setAlpha(.55f);
                    animate().alpha(1f).setDuration(140).start();
                }
            }
            tint = color;
            if (direction != null) direction.setTint(color);
            invalidate();
        }

        void resetAnimation() {
            if (state.isEmpty()) return;
            state = "";
            animate().cancel();
            setAlpha(1f);
        }

        @Override protected void onDetachedFromWindow() {
            resetAnimation();
            super.onDetachedFromWindow();
        }

        private static int iconFor(String state) {
            switch (state) {
                case "turn_right": return R.drawable.ic_tbt_turn_right;
                case "turn_left": return R.drawable.ic_tbt_turn_left;
                case "straight": return R.drawable.ic_tbt_straight;
                case "uturn": return R.drawable.ic_tbt_uturn;
                case "roundabout": return R.drawable.ic_tbt_roundabout;
                case "fork": return R.drawable.ic_tbt_fork;
                case "merge": return R.drawable.ic_tbt_merge;
                default: return 0;
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            int size = Math.min(getWidth(), getHeight());
            int x = (getWidth() - size) / 2, y = (getHeight() - size) / 2;
            if (direction != null) {
                direction.setBounds(x, y, x + size, y + size);
                direction.draw(canvas);
                return;
            }
            int save = canvas.save();
            canvas.translate(x, y);
            canvas.scale(size / 24f, size / 24f);
            paint.setColor(tint);
            canvas.drawPath(path, paint);
            canvas.restoreToCount(save);
        }
    }
}
