package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;

import java.io.IOException;

/** Validate the packaged face and the same Android canvas uploaded to both plate meshes. */
final class NativePlateCheck {
    private static void checkSetup(NativeHome home) {
        Object text = home.desktop.store.options.opt("plateText");
        Object visible = home.desktop.store.options.opt("plateOn");
        home.showWelcome();
        try {
            ViewGroup backdrop = (ViewGroup) home.getChildAt(home.getChildCount()-1);
            ViewGroup panel = (ViewGroup) backdrop.getChildAt(0);
            EditText input = findInput(panel);
            if (input == null) throw new AssertionError("Missing plate input");
            input.setShowSoftInputOnFocus(false);
            ViewGroup row = (ViewGroup) input.getParent();
            View toggle = row.getChildAt(row.indexOfChild(input)+1);
            View confirm = panel.getChildAt(panel.getChildCount()-1);
            int normalWidth = panel.getLayoutParams().width;
            if (toggle.isSelected()) toggle.performClick();
            if (!input.requestFocus() || confirm.getVisibility() != View.GONE
                    || panel.getLayoutParams().width >= normalWidth)
                throw new AssertionError("First-run plate editor did not enter keyboard layout");
            input.setText("abc1d23");
            toggle.performClick();
            if (input.hasFocus() || confirm.getVisibility() != View.VISIBLE
                    || panel.getLayoutParams().width != normalWidth)
                throw new AssertionError("No-plate choice left confirmation behind the keyboard");
            if (!toggle.isSelected() || home.flag("plateOn",true)
                    || !"ABC1D23".equals(home.pref("plateText","")))
                throw new AssertionError("No-plate choice lost the seven characters");
            if (!input.requestFocus()) throw new AssertionError("Hidden plate is not editable");
            input.setText("abc12345");
            if (!"ABC1234".equals(home.pref("plateText","")) || home.flag("plateOn",true))
                throw new AssertionError("Editing the hidden plate changed visibility or length");
            toggle.performClick();
            if (!home.flag("plateOn",false) || !"ABC1234".contentEquals(input.getText()))
                throw new AssertionError("Restoring the plate did not keep its new value");
        } finally {
            home.closePopup();
            home.put("plateText",text);
            home.put("plateOn",visible);
            home.scene.setPlate(home.pref("plateText","HAV4L06"),home.flag("plateOn",true));
        }
    }

    private static EditText findInput(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i=0;i<group.getChildCount();i++) {
                EditText input = findInput(group.getChildAt(i));
                if (input != null) return input;
            }
        }
        return null;
    }

    static void verify(NativeBenchmark runner, NativeHome home, boolean snapshots) throws IOException {
        runner.runOnMainSync(() -> checkSetup(home));
        NativePlate plate = new NativePlate(runner.getTargetContext().getAssets());
        Bitmap frame = Bitmap.createBitmap(256, 84, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(frame);
            for (String text : new String[]{"HAV4L06", "ABC1234", "MW1", ""}) {
                frame.eraseColor(Color.TRANSPARENT);
                plate.draw(canvas, text);
                if (frame.getPixel(64, 9) != 0xff0b3d91 || frame.getPixel(64, 24) != 0xfff7f7f5)
                    throw new AssertionError("Missing plate background");
                for (int slot = 0; slot < 7; slot++) {
                    int center = Math.round(128 + (slot - 3) * 204.8f / 7);
                    int ink = 0;
                    for (int x = center - 13; x <= center + 13; x++) {
                        for (int y = 24; y < 79; y++) {
                            if (Color.red(frame.getPixel(x, y)) < 100) ink++;
                        }
                    }
                    boolean occupied = Math.abs(slot - 3) * 2 < text.length();
                    if (occupied ? ink < 40 : ink > 0)
                        throw new AssertionError("Incorrect plate glyph in slot " + slot + " for " + text);
                }
                if (snapshots) runner.snapshot("plate-check", text.isEmpty() ? "blank" : text, frame);
            }
        } finally {
            frame.recycle();
        }
    }
}
