package com.havalh6.viewer;

import org.json.JSONObject;

import java.util.Locale;

/** Material defaults and tone controls shared by the renderer and the native settings panel. */
final class NativeAppearance {
    static final String WHITE = "#F4F5F7";
    static final String STOCK = "stock";
    static final int ORIGINAL_MATERIAL = 0;
    static final float DEFAULT_WINDOW_TINT = 50f;
    static final float GLASS_RED = .015f, GLASS_GREEN = .017f, GLASS_BLUE = .020f;
    static final float CURTAIN_SCALE = .92f, CURTAIN_LOWERING = .025f;

    static float windowOpacity(float percent) {
        float tint = Float.isFinite(percent) ? Math.max(0, Math.min(100, percent)) : DEFAULT_WINDOW_TINT;
        return .536f + .44f * tint / 100f;
    }

    static float paintComponent(int color, int shift) {
        // Three r137's Color.set(hex) used normalized channel bytes as linear values.
        return (color >> shift & 255) / 255f;
    }

    static String swatch(String hex) {
        return validColor(hex) ? hex : WHITE;
    }

    // Same byte-weighted brightness as the viewer's _hexLuminance.
    static double luminance(int color) {
        return (.2126 * (color >> 16 & 255) + .7152 * (color >> 8 & 255) + .0722 * (color & 255)) / 255d;
    }

    static int bodyColor(String hex) {
        if (STOCK.equals(hex)) return ORIGINAL_MATERIAL;
        int color = rgb(swatch(hex));
        if (color == 0xf4f5f7) return 0xfff4f5f7;
        // Legacy darkenHex caps the reduction at 40% of each swatch channel.
        return 0xff000000 | Math.round((color >> 16) * .6f) << 16
                | Math.round((color >> 8 & 255) * .6f) << 8 | Math.round((color & 255) * .6f);
    }

    final String key;
    final float metallic, roughness;

    NativeAppearance(String hex,JSONObject overrides) {
        key = validColor(hex) ? hex.toUpperCase(Locale.ROOT) : "stock";
        float metal = .63f, rough = .38f;
        switch (key) {
            case "#121214": metal=1f; rough=0f; break;
            case "#C2C2C2": metal=.68f; rough=.36f; break;
            case "#1B365D": metal=1f; rough=.8f; break;
            case "#4A3C31": metal=1f; rough=.5f; break;
            case "#8B0000": metal=.8f; rough=.8f; break;
            default:
                if (!"stock".equals(key)) {
                    double luma = luminance(rgb(key));
                    if (luma<.15) { metal=.85f; rough=.30f; }
                    else if (luma<.30) { metal=.75f; rough=.34f; }
                }
        }
        JSONObject entry = overrides == null ? null : overrides.optJSONObject(key);
        metallic = read(entry,"metalness",metal);
        roughness = read(entry,"roughness",rough);
    }

    static boolean validColor(String hex) {
        return hex!=null && hex.matches("#[a-fA-F0-9]{6}");
    }

    private static float read(JSONObject values,String field,float fallback) {
        double value = values==null ? fallback : values.optDouble(field,fallback);
        return Double.isFinite(value) ? Math.max(0,Math.min(1,(float)value)) : fallback;
    }

    private static int rgb(String value) { return Integer.parseInt(value.substring(1),16); }

    static int background(String hex,boolean night) {
        return 0xff000000 | (validColor(hex) ? rgb(hex) : night ? 0x060606 : 0xefefef);
    }

    static int sceneBackground(String hex,boolean night,float exposure) {
        int source = background(hex,night);
        double scale = (Float.isFinite(exposure) ? Math.max(.3f,Math.min(1.8f,exposure)) : 1f) / (255 * .6);
        // The WebView's CanvasTexture used linear encoding. Match its Three.js ACES transform
        // here since the transparent Filament surface is composited over this color.
        double r = (source >> 16 & 255) * scale;
        double g = (source >> 8 & 255) * scale;
        double b = (source & 255) * scale;
        double a = acesFit(.59719*r+.35458*g+.04823*b);
        double c = acesFit(.07600*r+.90834*g+.01566*b);
        double d = acesFit(.02840*r+.13383*g+.83777*b);
        return 0xff000000 | srgbByte(1.60475*a-.53108*c-.07367*d) << 16
                | srgbByte(-.10208*a+1.10813*c-.00605*d) << 8
                | srgbByte(-.00327*a-.07276*c+1.07602*d);
    }

    private static double acesFit(double v) {
        return (v*(v+.0245786)-.000090537)/(v*(.983729*v+.4329510)+.238081);
    }

    private static int srgbByte(double v) {
        v = Math.max(0,Math.min(1,v));
        return (int) Math.round(255*(v <= .0031308 ? v*12.92 : 1.055*Math.pow(v,1/2.4)-.055));
    }

    static int edge(int base,String color,int strength) {
        int target = validColor(color) ? rgb(color) : 0;
        int alpha = Math.max(0,Math.min(95,strength));
        int result = 0xff000000;
        for (int shift=0;shift<=16;shift+=8) {
            int start = (base>>shift)&255;
            int end = (target>>shift)&255;
            result |= ((start*(100-alpha)+end*alpha+50)/100)<<shift;
        }
        return result;
    }

    static int vignetteColor(String color,int strength) {
        int alpha = Math.round(255f * Math.max(0,Math.min(95,strength)) / 100f);
        return alpha << 24 | (validColor(color) ? rgb(color) : 0);
    }

    static float slope(int contrast) { return 1f+.005f*Math.max(0,Math.min(100,contrast)); }
    static float lift(int contrast) {
        float slope = slope(contrast);
        return .5f*(slope-1f)/slope;
    }
    static float gain(int contrast,int whites) {
        return slope(contrast)/(1f-.0025f*Math.max(0,Math.min(100,whites)));
    }
}
