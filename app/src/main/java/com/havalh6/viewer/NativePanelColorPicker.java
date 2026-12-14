package com.havalh6.viewer;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;
import java.util.function.Consumer;

final class NativePanelColorPicker {
    private final Context context;
    private final SeekBar[] channels = new SeekBar[3];
    private EditText editor;
    private View swatch;
    private boolean syncing;
    private Session session;
    private static final long PREVIEW_INTERVAL_MS = 66;
    private final Runnable previewFrame = () -> session.flush();

    NativePanelColorPicker(Context context) { this.context = context; }

    AlertDialog show(String title,String current,Consumer<String> preview,Runnable restore,Consumer<String> apply,Runnable closed) {
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(dp(24),dp(8),dp(24),dp(6));
        swatch = new View(context);
        controls.addView(swatch,-1,dp(36));
        editor = new EditText(context);
        editor.setSingleLine(true);
        editor.setContentDescription("Cor hexadecimal");
        editor.setHint("#RRGGBB");
        editor.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        controls.addView(editor,-1,-2);
        addChannel(controls,0,"Vermelho",0xffb42c37);
        addChannel(controls,1,"Verde",0xff278446);
        addChannel(controls,2,"Azul",0xff3967bc);
        controls.setFocusableInTouchMode(true);
        controls.requestFocus();
        String initial = NativeAppearance.validColor(current) ? current.toUpperCase(Locale.ROOT) : "#000000";
        session = new Session(initial,preview,restore,apply);
        editor.setText(initial);
        updateSwatchAndSliders();
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable text) {
                if (!syncing) updateSwatchAndSliders();
                String hex = text.toString().trim();
                if (!NativeAppearance.validColor(hex)) return;
                if (session.queue(hex.toUpperCase(Locale.ROOT))) editor.postDelayed(previewFrame,PREVIEW_INTERVAL_MS);
            }
        });
        AlertDialog dialog = new AlertDialog.Builder(context).setTitle(title).setView(controls)
                .setPositiveButton("Aplicar",null).setNegativeButton("Cancelar",null).show();
        dialog.setOnDismissListener(ignored -> {
            editor.removeCallbacks(previewFrame);
            session.finish(null);
            closed.run();
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String hex = editor.getText().toString().trim();
            if (!NativeAppearance.validColor(hex)) {
                editor.setError("Use #RRGGBB");
                return;
            }
            editor.removeCallbacks(previewFrame);
            session.finish(hex.toUpperCase(Locale.ROOT));
            dialog.dismiss();
        });
        return dialog;
    }

    private void addChannel(LinearLayout controls,int index,String name,int tint) {
        TextView label = new TextView(context);
        label.setText(name);
        controls.addView(label,-1,-2);
        SeekBar slider = new SeekBar(context);
        channels[index] = slider;
        slider.setMax(255);
        slider.setContentDescription(name);
        slider.setThumbTintList(ColorStateList.valueOf(tint));
        slider.setProgressTintList(ColorStateList.valueOf(tint));
        controls.addView(slider,-1,dp(36));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
            @Override public void onProgressChanged(SeekBar bar,int value,boolean user) {
                if (!user) return;
                int rgb = Color.rgb(channels[0].getProgress(),channels[1].getProgress(),channels[2].getProgress());
                swatch.setBackgroundColor(rgb);
                syncing = true;
                editor.setText(String.format(Locale.ROOT,"#%06X",rgb & 0xffffff));
                syncing = false;
            }
        });
    }

    private void updateSwatchAndSliders() {
        String hex = editor.getText().toString().trim();
        if (!NativeAppearance.validColor(hex)) return;
        int rgb = Color.parseColor(hex);
        swatch.setBackgroundColor(rgb);
        channels[0].setProgress(Color.red(rgb));
        channels[1].setProgress(Color.green(rgb));
        channels[2].setProgress(Color.blue(rgb));
    }

    private int dp(int value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    static final class Session {
        private final String initial;
        private final Consumer<String> preview;
        private final Runnable restore;
        private final Consumer<String> apply;
        private String pending;
        private String displayed;
        private boolean finished;

        Session(String initial,Consumer<String> preview,Runnable restore,Consumer<String> apply) {
            this.initial = displayed = initial;
            this.preview = preview;
            this.restore = restore;
            this.apply = apply;
        }

        boolean queue(String value) {
            if (finished) return false;
            boolean schedule = pending==null && !displayed.equals(value);
            if (schedule || pending!=null) pending = value;
            return schedule;
        }

        void flush() {
            String next = pending;
            pending = null;
            if (finished || next==null || next.equals(displayed)) return;
            displayed = next;
            if (initial.equals(next)) restore.run();
            else preview.accept(next);
        }

        void finish(String confirmed) {
            if (finished) return;
            finished = true;
            pending = null;
            if (confirmed!=null && !initial.equals(confirmed)) apply.accept(confirmed);
            else if (!initial.equals(displayed)) restore.run();
        }
    }
}
