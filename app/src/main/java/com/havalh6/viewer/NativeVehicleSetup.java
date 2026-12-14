package com.havalh6.viewer;

import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.DigitsKeyListener;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Shared by first run and the vehicle editor. All edits are previewed on the actual renderer. */
final class NativeVehicleSetup {
    static final String DEFAULT_PLATE = "HAV4L06";
    private static final String[] TRIMS = {"gt","phev34","phev19","hev"};
    private static final String[] NAMES = {"H6 GT","H6 PHEV","H6 PHEV19","H6 HEV"};
    private static final String[] PAINTS = {
            "#F4F5F7","#121214","#C2C2C2","#8AABD4","#1B365D","#4A3C31","#8B0000"
    };
    private static final String[] COLORS = {
            "Branco Ágata","Preto Hematita","Cinza Diamante","Cinza Amazonita",
            "Azul Topázio","Marrom Citrino","Vermelho Granada"
    };
    private static final int INK = 0xff1b293a;
    private static final int BLUE = 0xff70aefb;
    private final NativeHome home;
    private final TextView[] trims = new TextView[TRIMS.length];
    private final TextView[] swatches = new TextView[PAINTS.length];
    private TextView colorLabel, plateLabel, plateDisplay, plateButton;
    private LinearLayout platePreview;
    private EditText plate;
    private boolean plateOn;
    private boolean modelLoading;
    private LoadingLabel confirmationButton;
    private Runnable onPaintChanged;

    NativeVehicleSetup(NativeHome home) { this.home = home; }

    static String modelName(String trim) {
        for (int i=0;i<TRIMS.length;i++) if (trim.equals(TRIMS[i])) return NAMES[i];
        return "H6";
    }

    static void selectTrim(NativeHome home,String value) {
        home.chooseTrim(value);
    }

    // The dock cycles in a different order from the first-run picker.
    static String nextTrim(String current) {
        switch (current) {
            case "phev34": return "gt";
            case "gt": return "hev";
            case "hev": return "phev19";
            default: return "phev34";
        }
    }

    static String dockLabel(String trim) {
        return "phev34".equals(trim) ? "PHEV34" : modelName(trim).replace("H6 ", "");
    }

    static void cycleTrim(NativeHome home) {
        selectTrim(home, nextTrim(home.trim()));
        home.toast(modelName(home.trim()));
    }

    LinearLayout paintPalette() {
        LinearLayout picks = new LinearLayout(home.activity);
        picks.setOrientation(LinearLayout.VERTICAL);
        picks.setPadding(dp(28),dp(16),dp(28),dp(16));
        picks.setBackground(home.box(0xfdf8f8f9,20));
        addSwatches(picks);
        return picks;
    }

    private void addSwatches(LinearLayout picks) {
        colorLabel = title(picks,"COR");
        LinearLayout palette = row(picks,54);
        palette.setGravity(Gravity.CENTER);
        for (int i=0;i<PAINTS.length;i++) {
            int index = i;
            TextView chip = home.text("",20);
            swatches[i] = chip;
            chip.setContentDescription(COLORS[i]);
            chip.setOnClickListener(v -> {
                home.put("carColor",PAINTS[index]);
                home.applyBodyColor(PAINTS[index]);
                paintSwatches();
                if (onPaintChanged!=null) onPaintChanged.run();
            });
            palette.addView(chip);
        }
        paintSwatches();
    }

    SetupPanel build(boolean firstRun) { return build(firstRun,null); }

    SetupPanel build(boolean firstRun,Runnable onTrimChanged) {
        SetupPanel panel = new SetupPanel();
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(28),dp(22),dp(28),dp(22));
        panel.setBackground(home.box(0xfdf8f8f9,20));
        panel.setElevation(dp(14));
        panel.setFocusableInTouchMode(true);
        TextView name = label("HAVAL H6",17,INK);
        panel.addView(name,MATCH_PARENT,dp(30));
        View divider = new View(home.activity);
        divider.setBackgroundColor(0x16091621);
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(MATCH_PARENT,1);
        line.topMargin = dp(8);
        panel.addView(divider,line);
        LinearLayout picks = new LinearLayout(home.activity);
        picks.setOrientation(LinearLayout.VERTICAL);
        panel.addView(picks,MATCH_PARENT,WRAP_CONTENT);
        title(picks,"MODELO");
        LinearLayout models = row(picks,58);
        for (int i=0;i<TRIMS.length;i++) {
            int index = i;
            trims[i] = firstRun ? new LoadingLabel(false) : label(NAMES[i],13,INK);
            trims[i].setPadding(dp(13),0,0,0);
            trims[i].setOnClickListener(v -> {
                selectTrim(home,TRIMS[index]);
                if (onTrimChanged!=null) onTrimChanged.run();
                paintTrims();
            });
            weighted(models,trims[i],1);
        }
        paintTrims();
        if (firstRun) addSwatches(picks);
        plateOn = home.flag("plateOn",true);
        plateLabel = title(panel,"PLACA");
        LinearLayout plates = row(panel,45);
        plates.setGravity(Gravity.CENTER_VERTICAL);
        platePreview = new LinearLayout(home.activity);
        platePreview.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable outline = home.box(0xfffafaf8,5);
        outline.setStroke(dp(2),0xff181818);
        platePreview.setBackground(outline);
        platePreview.setPadding(dp(2),dp(2),dp(2),dp(2));
        TextView brazil = home.text("BRASIL",7);
        brazil.setLetterSpacing(.14f);
        brazil.setTextColor(Color.WHITE);
        brazil.setBackgroundColor(0xff073988);
        platePreview.addView(brazil,MATCH_PARENT,dp(10));
        plateDisplay = home.text("",22);
        plateDisplay.setTypeface(Typeface.createFromAsset(home.activity.getAssets(),NativePlate.FONT));
        plateDisplay.setIncludeFontPadding(false);
        plateDisplay.setLetterSpacing(.02f);
        plateDisplay.setPadding(dp(8),0,0,0);
        plateDisplay.setTextColor(0xff121212);
        plateDisplay.setSingleLine(true);
        platePreview.addView(plateDisplay,MATCH_PARENT,MATCH_PARENT);
        plates.addView(platePreview,dp(132),dp(43));
        plate = new EditText(home.activity) {
            @Override public boolean onKeyPreIme(int keyCode,KeyEvent event) {
                if (keyCode==KeyEvent.KEYCODE_BACK && hasFocus()) {
                    if (event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled()) finishPlateEditing();
                    return true;
                }
                return super.onKeyPreIme(keyCode,event);
            }
        };
        plate.setSingleLine();
        plate.setTextSize(18);
        plate.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        plate.setKeyListener(DigitsKeyListener.getInstance(
                "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"));
        plate.setRawInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        plate.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        plate.setImeOptions(EditorInfo.IME_ACTION_DONE);
        plate.setFilters(new InputFilter[]{new InputFilter.AllCaps(),new InputFilter.LengthFilter(7)});
        plate.setBackground(outline(Color.WHITE,0xffd5d5d5));
        plate.setPadding(dp(14),0,dp(12),0);
        plate.setLetterSpacing(.11f);
        plate.setTextColor(INK);
        plate.setHint(DEFAULT_PLATE);
        plate.setText(NativeSceneState.plate(home.pref("plateText",DEFAULT_PLATE)));
        plate.setContentDescription("Placa do veículo");
        plate.setHintTextColor(0xff687587);
        weighted(plates,plate,1);
        plateButton = label(home.activity.getString(R.string.vehicle_no_plate),12,INK);
        plateButton.setGravity(Gravity.CENTER);
        plateButton.setBackground(outline(0xffefefef,0xffd1d1d1));
        plateButton.setOnClickListener(v -> {
            if (plate.hasFocus()) finishPlateEditing();
            plateOn = !plateOn;
            home.put("plateOn",plateOn);
            previewPlate();
        });
        weighted(plates,plateButton,1);
        plate.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable text) {
                home.put("plateText",NativeSceneState.plate(text.toString()));
                previewPlate();
            }
        });
        previewPlate();
        TextView confirm = firstRun ? (confirmationButton = new LoadingLabel(true))
                : label(home.activity.getString(R.string.vehicle_confirm),12,Color.WHITE);
        confirm.setText(R.string.vehicle_confirm);
        confirm.setGravity(Gravity.CENTER);
        confirm.setBackground(home.box(0xff087b89,12));
        confirm.setElevation(dp(4));
        confirm.setOnClickListener(v -> {
            finishPlateEditing();
            if (firstRun) home.finishSetup(confirm);
            else home.closePopup();
        });
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(MATCH_PARENT,dp(44));
        cp.topMargin=dp(20);
        panel.addView(confirm,cp);
        plate.setOnEditorActionListener((view,action,event) -> {
            if (action==EditorInfo.IME_ACTION_DONE || event!=null && event.getKeyCode()==KeyEvent.KEYCODE_ENTER) {
                if (event==null || event.getAction()==KeyEvent.ACTION_UP) finishPlateEditing();
                return true;
            }
            return false;
        });
        plate.setOnFocusChangeListener((view,focused) -> {
            plate.setBackground(outline(Color.WHITE,focused ? 0xff087b89 : 0xffd5d5d5));
            if (firstRun) {
                picks.setVisibility(focused ? View.GONE : View.VISIBLE);
                confirm.setVisibility(focused ? View.GONE : View.VISIBLE);
                home.setSetupPlateEditing(focused);
                panel.setPadding(dp(focused ? 20 : 28),dp(focused ? 14 : 22),
                        dp(focused ? 20 : 28),dp(focused ? 14 : 22));
                // setLayoutParams schedules the resize for the next layout pass.
                int widthDp = Math.round(panel.getLayoutParams().width / home.getResources().getDisplayMetrics().density);
                int preview = focused ? editingPreviewWidth(widthDp) : 132;
                resizeHeight(plates, focused ? Math.max(52,Math.round(preview * 13f / 40)) : 45);
                LinearLayout.LayoutParams previewLayout = (LinearLayout.LayoutParams)platePreview.getLayoutParams();
                previewLayout.width = dp(preview);
                previewLayout.height = dp(Math.round(preview * 13f / 40));
                platePreview.setLayoutParams(previewLayout);
                resizeHeight(brazil,focused ? 14 : 10);
                brazil.setTextSize(focused ? 8 : 7);
                plateDisplay.setTextSize(focused ? Math.round(preview * 34f / 210) : 22);
                plateDisplay.setPadding(dp(focused ? 14 : 8),0,0,0);
                resizeHeight(plate,focused ? 52 : 44);
                resizeHeight(plateButton,focused ? 52 : 44);
                int controlWidth = (widthDp-60-preview)/2;
                plate.setTextSize(focused ? Math.max(16,Math.min(22,(controlWidth-26)/5)) : 18);
            }
        });
        return panel;
    }

    static int editingPreviewWidth(int panelWidthDp) {
        // Reserve the two controls, the panel's side padding and the row's gaps.
        return Math.max(96,Math.min(210,panelWidthDp-40-20-2*136));
    }

    private void resizeHeight(View view,int height) {
        android.view.ViewGroup.LayoutParams layout = view.getLayoutParams();
        layout.height = dp(height);
        view.setLayoutParams(layout);
    }

    private void finishPlateEditing() {
        InputMethodManager keyboard = home.activity.getSystemService(InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(plate.getWindowToken(),0);
        plate.clearFocus();
    }

    static String plateHint(String text, boolean visible) {
        if (!visible) return "SEM PLACA";
        if (text.isEmpty()) return "OPCIONAL";
        if (text.matches("[A-Z]{3}[0-9][A-Z][0-9]{2}")) return "PADRÃO MERCOSUL";
        if (text.matches("[A-Z]{3}[0-9]{4}")) return "FORMATO ANTIGO";
        return "INCOMPLETA";
    }

    private void previewPlate() {
        String text = plate.getText().toString();
        plateLabel.setText(plateHint(text,plateOn));
        plateButton.setSelected(!plateOn);
        plateButton.setTextColor(plateOn ? INK : Color.WHITE);
        plateButton.setBackground(plateOn ? outline(0xffefefef,0xffd1d1d1) : home.box(0xff087b89,11));
        plateDisplay.setText(text.isEmpty() ? DEFAULT_PLATE : text);
        plateDisplay.setTextColor(text.isEmpty() ? 0x48111111 : 0xff121212);
        platePreview.setAlpha(plateOn ? 1 : .4f);
        plate.setAlpha(plateOn ? 1 : .4f);
        home.scene.setPlate(text,plateOn);
    }

    private void paintTrims() {
        for (int i=0;i<TRIMS.length;i++) {
            boolean active = TRIMS[i].equals(home.trim());
            trims[i].setSelected(active);
            trims[i].setBackground(outline(active ? 0xffe4edf1 : 0xffefeff0,active ? BLUE : 0xffdedfe0));
            boolean busy = active && modelLoading;
            trims[i].setText(active && !busy ? home.activity.getString(R.string.vehicle_trim_selected, NAMES[i]) : NAMES[i]);
            if (trims[i] instanceof LoadingLabel) ((LoadingLabel)trims[i]).setLoading(busy);
            trims[i].setElevation(dp(active ? 4 : 0));
        }
    }

    void setOnPaintChanged(Runnable listener) { onPaintChanged = listener; }

    void paintSwatches() {
        String paint = NativeAppearance.swatch(home.pref("carColor",PAINTS[0]));
        colorLabel.setText(paint);
        for (int i=0;i<PAINTS.length;i++) {
            boolean active = PAINTS[i].equalsIgnoreCase(paint);
            if (active) colorLabel.setText(COLORS[i]);
            GradientDrawable circle = home.box(Color.parseColor(PAINTS[i]),30);
            circle.setStroke(dp(active ? 3 : 1),active ? BLUE : 0x33000000);
            TextView chip = swatches[i];
            chip.setSelected(active);
            chip.setBackground(circle);
            chip.setText(active ? "✓" : "");
            chip.setShadowLayer(3,0,2,0xbb000000);
            chip.setElevation(dp(active ? 6 : 2));
            int size = dp(active ? 52 : 42);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(size,size);
            cp.leftMargin = cp.rightMargin = dp(active ? 1 : 6);
            chip.setLayoutParams(cp);
        }
    }

    private int dp(int n) { return home.dp(n); }
    private GradientDrawable outline(int bg,int rim) {
        GradientDrawable box = home.box(bg,11);
        box.setStroke(dp(1),rim);
        return box;
    }
    private TextView label(String title,int size,int color) {
        TextView view = home.text(title,size);
        view.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        view.setTextColor(color);
        view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        view.setLetterSpacing(.065f);
        return view;
    }
    private LinearLayout row(LinearLayout parent,int height) {
        LinearLayout row = new LinearLayout(home.activity);
        parent.addView(row,MATCH_PARENT,dp(height));
        return row;
    }
    private TextView title(LinearLayout parent,String text) {
        LinearLayout row = row(parent,40);
        row.addView(label(text,10,0xff777f88),WRAP_CONTENT,MATCH_PARENT);
        TextView detail = label("",11,0xff478ed7);
        detail.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(detail,MATCH_PARENT,MATCH_PARENT);
        return detail;
    }
    private void weighted(LinearLayout parent,View v,float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,MATCH_PARENT,weight);
        if (parent.getChildCount()>0) p.leftMargin = dp(10);
        parent.addView(v,p);
    }

    final class SetupPanel extends LinearLayout {
        SetupPanel() { super(NativeVehicleSetup.this.home.activity); }

        void setModelLoading(boolean loading) {
            if (modelLoading==loading) return;
            modelLoading = loading;
            paintTrims();
            if (confirmationButton.isEnabled()) confirmationButton.setText(
                    loading ? R.string.vehicle_waiting : R.string.vehicle_confirm);
        }
    }

    private final class LoadingLabel extends TextView {
        private final boolean confirm;
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean loading;
        private long started;

        LoadingLabel(boolean confirm) {
            super(NativeVehicleSetup.this.home.activity);
            this.confirm = confirm;
            setTextColor(confirm ? Color.WHITE : INK);
            setTextSize(confirm ? 12 : 13);
            setGravity(confirm ? Gravity.CENTER : Gravity.START | Gravity.CENTER_VERTICAL);
            setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
            setLetterSpacing(.065f);
            setSingleLine();
        }

        @Override public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            if (!confirm) return;
            setLoading(!enabled);
            for (TextView trim : trims) trim.setEnabled(enabled);
            for (TextView swatch : swatches) swatch.setEnabled(enabled);
        }

        void setLoading(boolean busy) {
            if (loading==busy) return;
            loading = busy;
            if (busy) started = SystemClock.uptimeMillis();
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (!loading || !isShown() || getWindowVisibility()!=View.VISIBLE) {
                super.onDraw(canvas);
                return;
            }
            canvas.save();
            if (confirm) canvas.translate(dp(9),0);
            super.onDraw(canvas);
            canvas.restore();
            float centerX = confirm
                    ? getWidth()*.5f - getPaint().measureText(getText(),0,getText().length())*.5f - dp(4)
                    : getWidth()-dp(10);
            float centerY = getHeight()*.5f;
            float radius = dp(5);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(2));
            ring.setColor(confirm ? 0x59ffffff : 0x400e8594);
            canvas.drawCircle(centerX,centerY,radius,ring);
            ring.setColor(confirm ? Color.WHITE : 0xff0e8594);
            float angle = -135 + (SystemClock.uptimeMillis()-started)%750 * .48f;
            canvas.drawArc(centerX-radius,centerY-radius,centerX+radius,centerY+radius,angle,90,false,ring);
            postInvalidateOnAnimation();
        }
    }
}
