package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/** Vehicle swatch. The gradients only change on resize or a new accent. */
final class NativePanelProfile extends LinearLayout {
    private TextView model, theme, title, name, code;
    private final Paint base = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reflection = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlight = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int radius;
    private int accent, ink;

    static void build(NativePanels.Panel panel) {
        NativePanels ui = panel.ui;
        NativePanelProfile swatch = new NativePanelProfile(ui.context);
        swatch.addLabels(ui, panel.compact);
        if (!panel.popup) {
            int inset = ui.dp(10);
            panel.setPadding(inset, inset, inset, inset + ui.dp(1));
        }
        panel.body.addView(swatch, new LayoutParams(-1, panel.popup ? ui.dp(204) : -1));
        panel.watch("app.viewer.paint", "app.viewer.trim", "app.viewer.scene", "app.viewer.night");
        panel.bind(() -> swatch.update(ui));
        panel.setOnClickListener(v -> ui.action("openLayoutAppearance"));
        if (panel.popup) {
            panel.space(8);
            panel.cell(panel.row(), panel.button("Personalizar veículo", () -> ui.action("openModelSettings")));
        }
    }

    NativePanelProfile(Context context) {
        super(context);
        radius = Math.round(16 * getResources().getDisplayMetrics().density);
        setOrientation(VERTICAL);
        setWillNotDraw(false);
    }

    private void addLabels(NativePanels ui, boolean compact) {
        setPadding(radius, ui.dp(14), radius, ui.dp(14));
        LinearLayout top = new LinearLayout(ui.context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        addView(top, new LayoutParams(-1, -2));
        int size = compact ? 7 : 8;
        model = label(size);
        theme = label(size);
        theme.setPadding(ui.dp(7), ui.dp(5), ui.dp(7), ui.dp(5));
        LayoutParams fit = new LayoutParams(0, -2, 1);
        fit.setMarginEnd(ui.dp(8));
        top.addView(model, fit);
        top.addView(theme);
        addView(new View(ui.context), new LayoutParams(-1, 0, 1));
        title = label(size);
        title.setText(R.string.widget_vehicle_profile);
        addView(title);
        name = label(compact ? 20 : 38);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setLetterSpacing(-.035f);
        LayoutParams middle = new LayoutParams(-1, -2);
        middle.topMargin = ui.dp(4);
        middle.bottomMargin = ui.dp(3);
        addView(name, middle);
        code = label(size);
        addView(code);
    }

    private TextView label(int size) {
        TextView text = new TextView(getContext());
        text.setTextSize(size);
        text.setSingleLine(true);
        text.setIncludeFontPadding(false);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setLetterSpacing(.09f);
        return text;
    }

    private void update(NativePanels ui) {
        String trim = NativePanelData.first(ui.read("app.viewer.trim"), ui.read("app.viewer.model"), "phev34");
        ui.text(model, trim.toUpperCase(Locale.ROOT) + " · " + sceneName(ui.read("app.viewer.scene")));
        ui.text(theme, NativePanelData.on(ui.read("app.viewer.night")) ? "NOITE" : "DIA");
        int color = NativePanelData.color(ui.read("app.viewer.paint"), 0xfff4f5f7);
        if (base.getColor() != color || ink == 0) {
            base.setColor(color);
            String hex = String.format(Locale.ROOT, "#%06X", color & 0xffffff);
            ui.text(name, paintName(hex));
            ui.text(code, getResources().getString(R.string.widget_profile_code_hint, hex));
            ink = NativeAppearance.luminance(color) > .54 ? 0xff111820 : 0xfff7fbff;
            int muted = (ink & 0xffffff) | 0x9e000000;
            model.setTextColor(muted);
            theme.setTextColor(muted);
            theme.setBackground(ui.box(0, muted, 16));
            title.setTextColor(muted);
            name.setTextColor(ink);
            code.setTextColor(muted);
            invalidate();
        }
        int nextAccent = NativePanelData.color(ui.read("app.viewer.accent"), 0xff63d9e7);
        if (accent != nextAccent) {
            accent = nextAccent;
            gradients(getWidth(), getHeight());
            invalidate();
        }
    }

    @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
        super.onSizeChanged(w, h, oldWidth, oldHeight);
        gradients(w, h);
    }

    private void gradients(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float reach = .34f * (float) Math.hypot(.78f * w, .76f * h);
        reflection.setShader(new RadialGradient(.78f * w, .24f * h, reach,
                0xad000000 | (accent & 0xffffff), accent & 0xffffff, Shader.TileMode.CLAMP));
        // Original 128° white sheen, fading out at 42% of the gradient line.
        float dx = .78801f, dy = .61566f, length = dx * w + dy * h;
        float x = (w - length * dx) / 2, y = (h - length * dy) / 2;
        highlight.setShader(new LinearGradient(x, y, x + .42f * length * dx, y + .42f * length * dy,
                0x45ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, base);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, reflection);
        canvas.drawRoundRect(0, 0, getWidth(), getHeight(), radius, radius, highlight);
    }

    private static String sceneName(String key) {
        switch (key) {
            case "": case "dyad": case "studio": return "Studio";
            case "urban": return "Urban";
            case "mountain": return "Mountain";
            case "night": return "Noite";
            default: return NativeControls.environmentLabel(key);
        }
    }

    private String paintName(String color) {
        switch (color) {
            case "#F4F5F7": return "Branco Ágata";
            case "#121214": return "Preto Hematita";
            case "#C2C2C2": return "Cinza Diamante";
            case "#8AABD4": return "Cinza Amazonita";
            case "#1B365D": return "Azul Topázio";
            case "#4A3C31": return "Marrom Citrino";
            case "#8B0000": return "Vermelho Granada";
            default: return getResources().getString(R.string.widget_profile_custom_paint);
        }
    }
}
