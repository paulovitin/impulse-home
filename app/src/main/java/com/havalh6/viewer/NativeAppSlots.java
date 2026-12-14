package com.havalh6.viewer;

import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.Interpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Independent scroll positions under the two freeform tasks. The floating menu stays in MainActivity. */
final class NativeAppSlots extends FrameLayout {
    private final NativeHome home;
    private final LinearLayout left, right;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final NativeAppGrid adapter;
    private volatile int generation;
    private boolean chromeHidden;

    NativeAppSlots(NativeHome home) {
        super(home.activity);
        this.home = home;
        adapter = new NativeAppGrid(home, null);
        left = pane("ESQ.","left");
        right = pane("DIR.","right");
        setAlpha(0);
        reload();
    }

    void fadeChrome(boolean hidden, int durationMs, Interpolator easing, Runnable end) {
        chromeHidden = hidden;
        if (hidden) cancelPendingInputEvents();
        setDescendantFocusability(hidden ? FOCUS_BLOCK_DESCENDANTS : FOCUS_BEFORE_DESCENDANTS);
        setImportantForAccessibility(hidden ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        animate().cancel();
        float alpha = hidden ? 0f : 1f;
        if (durationMs <= 0 || getAlpha() == alpha) {
            setAlpha(alpha);
            if (end != null) end.run();
        } else {
            animate().alpha(alpha).setDuration(durationMs).setInterpolator(easing)
                    .withEndAction(end).start();
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        return (!chromeHidden || event.getActionMasked() == MotionEvent.ACTION_CANCEL)
                && super.dispatchTouchEvent(event);
    }

    void release() {
        generation++;
        worker.shutdownNow();
        animate().cancel();
    }

    void theme(boolean light) {
        adapter.theme(light, 0);
    }

    void reload() {
        int request = ++generation;
        worker.execute(() -> {
            if (request!=generation) return;
            List<MainActivity.CatalogApp> apps = home.launcher.getInstalledApps();
            if (request==generation) home.post(() -> {
                if (request!=generation) return;
                adapter.update(apps);
            });
        });
    }

    private LinearLayout pane(String name,String side) {
        LinearLayout pane = new LinearLayout(home.activity);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setBackground(home.box(0x8c0a0e14,10));
        pane.setPadding(home.dp(12),home.dp(14),home.dp(12),home.dp(18));
        TextView title = home.text(name,10);
        title.setGravity(Gravity.START);
        title.setPadding(home.dp(4),0,home.dp(4),0);
        title.setAlpha(.55f);
        title.setLetterSpacing(.16f);
        pane.addView(title,LayoutParams.MATCH_PARENT,home.dp(24));
        pane.addView(adapter.create("left".equals(side) ? "Aplicativos à esquerda" : "Aplicativos à direita",
                app -> home.launcher.launchAppInSlot(app.packageName,side)),LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT);
        addView(pane,new LayoutParams(1,1));
        return pane;
    }

    void position(Rect first,Rect second) {
        position(left,first);
        position(right,second);
    }

    private void position(View pane,Rect box) {
        LayoutParams lp = (LayoutParams)pane.getLayoutParams();
        if (box.isEmpty() || lp.width==box.width() && lp.height==box.height()
                && lp.leftMargin==box.left && lp.topMargin==box.top) return;
        lp.width = box.width();
        lp.height = box.height();
        lp.leftMargin = box.left;
        lp.topMargin = box.top;
        pane.setLayoutParams(lp);
    }
}
