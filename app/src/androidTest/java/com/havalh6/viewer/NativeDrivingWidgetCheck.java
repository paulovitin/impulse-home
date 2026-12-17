package com.havalh6.viewer;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import com.havalh6.viewer.NativePanelDrivingCheck.Recorder;
import java.util.Arrays;

/** Exercise the production widget at the current desktop's cell sizes, with a recording host. */
final class NativeDrivingWidgetCheck {
    private NativeDrivingWidgetCheck() {}

    static void verify(NativeHome home) {
        for (int w = 1; w <= 3; w++) {
            for (int h = 1; h <= 2; h++) checkSize(home, w, h);
        }
    }

    private static void checkSize(NativeHome home, int w, int h) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(home.getContext(), host);
        Rect bounds = new Rect();
        home.desktop.cellBounds(0, 0, w, h, bounds);
        String size = w + "x" + h + " " + bounds.toShortString() + " ";
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanels.READY, "1");
            String pedal = "car.ev.setting.pedal_control_enable";
            String esp = "car.drive_setting.esp_enable";
            ui.setSignal(pedal, "0");
            ui.setSignal(esp, "0");
            NativeDesktopStore.Widget item = new NativeDesktopStore.Widget("test", "driving", 0, 0,
                    new NativeDesktopStore.Size(w, h), null);
            NativePanels.Panel panel = (NativePanels.Panel) ui.createWidget(item);
            boolean compact = w == 1 && h == 1;
            boolean assists = h > 1 || w == 3;
            require(countTiles(panel) == (compact ? 9 : assists ? 18 : 13), size + "quantidade de opções");
            choices(ui, host, panel, bounds, size, "CONDUÇÃO", "car.drive_setting.drive_mode",
                    compact ? new String[]{"Eco=2", "Normal=0", "Esportivo=1"}
                            : new String[]{"Eco=2", "Normal=0", "Esportivo=1", "Neve=3", "Areia=4", "Lama=5", "AWD=11"});
            choices(ui, host, panel, bounds, size, "ENERGIA", "car.ev_setting.power_model_config",
                    "HEV=0", "EVP=1", "EV=3");
            choices(ui, host, panel, bounds, size, "RECUPERAÇÃO", "car.ev_setting.energy_recovery_level",
                    "Baixo=2", "Normal=0", "Alto=1");
            if (assists) {
                choices(ui, host, panel, bounds, size, "DIREÇÃO", "car.drive_setting.steering_wheel_assist_mode",
                        "Conforto=2", "Normal=0", "Esportivo=1");
                choices(ui, host, panel, bounds, size, "ASSISTÊNCIAS", pedal, "Pedal único=1");
                choices(ui, host, panel, bounds, size, "ASSISTÊNCIAS", esp, "ESP=1");
            }
        } finally {
            ui.release();
        }
    }

    private static int countTiles(ViewGroup root) {
        int count = 0;
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child.isClickable()) count++;
            else if (child instanceof ViewGroup) count += countTiles((ViewGroup) child);
        }
        return count;
    }

    private static void choices(NativePanels ui, Recorder host, NativePanels.Panel panel, Rect bounds,
                                String size, String heading, String key, String... pairs) {
        TextView title = find(panel, heading);
        require(title != null, size + heading);
        for (String pair : pairs) {
            int split = pair.indexOf('=');
            String value = pair.substring(split + 1);
            String context = size + heading + " " + pair;
            TextView label = find((ViewGroup) title.getParent(), pair.substring(0, split));
            require(label != null, context);
            View chip = (View) label.getParent();
            panel.measure(View.MeasureSpec.makeMeasureSpec(bounds.width(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(bounds.height(), View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, bounds.width(), bounds.height());
            Rect area = new Rect(0, 0, chip.getWidth(), chip.getHeight());
            for (View v = chip; v != panel;) {
                View parent = (View) v.getParent();
                area.offset(v.getLeft() - parent.getScrollX(), v.getTop() - parent.getScrollY());
                require(v.getVisibility() == View.VISIBLE && !area.isEmpty()
                        && area.left >= 0 && area.top >= 0 && area.right <= parent.getWidth()
                        && area.bottom <= parent.getHeight(), context + " cortado " + area);
                v = parent;
            }
            require(chip.isEnabled() && label.getWidth() > 0 && label.getHeight() > 0
                    && label.getLayout() != null && label.getLayout().getLineCount() > 0
                    && label.getLayout().getEllipsisCount(0) < label.length(), context + " ilegível");
            require(inked(label), context + " rótulo desenhado fora do botão");
            float x = area.exactCenterX(), y = area.exactCenterY();
            require(NativeDesktopView.interactiveChild(panel, x, y, false), context + " interceptado");
            // A detached View queues click callbacks until attachment. Probe hit testing with DOWN/CANCEL,
            // then invoke the same listener synchronously without attaching this panel to the real home.
            boolean[] reached = {false};
            chip.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) reached[0] = true;
                return false;
            });
            long now = SystemClock.uptimeMillis();
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL}) {
                MotionEvent event = MotionEvent.obtain(now, now, action, x, y, 0);
                try { panel.dispatchTouchEvent(event); } finally { event.recycle(); }
            }
            chip.setOnTouchListener(null);
            require(reached[0] && host.signals.isEmpty(), context + " toque ou cancelamento incorreto");
            require(chip.performClick() && host.signals.equals(Arrays.asList(key + "=" + value)),
                    context + " recebeu " + host.signals);
            host.signals.clear();
            ui.setSignal(key, value);
            panel.paint(false);
            require(chip.isSelected() && !ui.awaiting(key), context + " sem confirmação");
            if ("AWD=11".equals(pair)) {
                require(find((ViewGroup) chip, "4×4").getAlpha() == .9f, context + " selo 4×4");
                android.graphics.drawable.Drawable ring = chip.getBackground();
                ui.setSignal(NativePanels.READY, "0");
                panel.paint(false);
                require(chip.isSelected() && !chip.isEnabled() && chip.getAlpha() == .32f && chip.getBackground() != ring,
                        context + " destaque ativo permaneceu sem PRONTO");
                ui.setSignal(NativePanels.READY, "1");
                panel.paint(false);
                require(chip.isSelected() && chip.isEnabled() && chip.getAlpha() == 1f, context + " não retomou destaque");
            }
        }
    }

    /** Whether drawing the label puts any ink inside its own bounds. */
    private static boolean inked(TextView label) {
        android.graphics.Bitmap frame = android.graphics.Bitmap.createBitmap(label.getWidth(), label.getHeight(),
                android.graphics.Bitmap.Config.ARGB_8888);
        try {
            label.draw(new android.graphics.Canvas(frame));
            int[] pixels = new int[frame.getWidth() * frame.getHeight()];
            frame.getPixels(pixels, 0, frame.getWidth(), 0, 0, frame.getWidth(), frame.getHeight());
            for (int pixel : pixels) if ((pixel >>> 24) > 0x40) return true;
            return false;
        } finally {
            frame.recycle();
        }
    }

    private static TextView find(ViewGroup root, String name) {
        for (int i = 0; i < root.getChildCount(); i++) {
            View child = root.getChildAt(i);
            if (child instanceof TextView && name.contentEquals(((TextView) child).getText())) return (TextView) child;
            if (child instanceof ViewGroup) {
                TextView found = find((ViewGroup) child, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

}
