package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Typeface;
import android.util.Log;

/**
 * The launcher's typeface: DM Sans, as 1.0.3's page drew it (res/font/dm_sans.xml, the page's own
 * latin files in 300, 400, 600 and 700). Code that names a system family keeps naming it here and
 * gets the DM Sans weight that stands for it: Regular for "sans-serif", SemiBold for
 * "sans-serif-medium" (the page's 600), Bold for bold and "sans-serif-black", Light for
 * "sans-serif-light". Loaded once in MainActivity.onCreate, before any screen is built; until
 * then, and where the font cannot load, the system faces stand in. The A/C overlay keeps its own
 * thin Roboto (ClimateOverlay), as in 1.0.3.
 */
final class NativeFonts {
    private static Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    private static Typeface regular = Typeface.DEFAULT;
    private static Typeface semibold = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static Typeface bold = Typeface.DEFAULT_BOLD;

    private NativeFonts() {}

    static void load(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 28) return;
        try {
            Typeface family = context.getResources().getFont(R.font.dm_sans);
            light = Typeface.create(family, 300, false);
            regular = Typeface.create(family, 400, false);
            semibold = Typeface.create(family, 600, false);
            bold = Typeface.create(family, 700, false);
        } catch (RuntimeException e) {
            Log.w("H6Font", "DM Sans not available, using the system faces", e);
        }
    }

    static Typeface light() { return light; }
    static Typeface regular() { return regular; }
    static Typeface semibold() { return semibold; }
    static Typeface bold() { return bold; }

    /** An anti-aliased paint that draws its text in DM Sans Regular, like the views around it. */
    static android.graphics.Paint paint() {
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(regular);
        return p;
    }

    /** The DM Sans weight for a system family name and style, as the code asked for Roboto. */
    static Typeface of(String family, int style) {
        boolean strong = (style & Typeface.BOLD) != 0;
        switch (family) {
            case "sans-serif-light":
            case "sans-serif-thin":
                return strong ? regular : light;
            case "sans-serif-medium":
                return strong ? bold : semibold;
            case "sans-serif-black":
                return bold;
            default:
                return strong ? bold : regular;
        }
    }
}
