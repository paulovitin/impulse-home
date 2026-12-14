package com.havalh6.viewer;

/** Synthetic status views are independent from the scene and never write vehicle signals. */
final class NativePanelStatusDemo {
    static final int ROOF_PERCENT = 46, SHADE_PERCENT = 25;
    private static final String CLOSED = "{0,0,0,0,0,0}";
    private static final String[] OPEN = {
            "{1,0,0,0,0,0}", "{0,1,0,0,0,0}", "{0,0,1,0,0,0}", "{0,0,0,1,0,0}", "{0,0,0,0,0,1}"
    };

    private NativePanelStatusDemo() {}

    static String doors(int phaseIndex) {
        int phase = Math.max(0, phaseIndex) % (OPEN.length * 2);
        return (phase & 1) == 0 ? CLOSED : OPEN[phase / 2];
    }
}
