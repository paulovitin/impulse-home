package android.view;

import android.graphics.Rect;

public class View {
    public interface OnAttachStateChangeListener {
        void onViewAttachedToWindow(View v);
        void onViewDetachedFromWindow(View v);
    }

    public boolean attached = true, shown = true, visibleRect = true;
    public int windowVisibility;
    public OnAttachStateChangeListener listener;
    private float alpha = 1;

    public void addOnAttachStateChangeListener(OnAttachStateChangeListener l) { listener = l; }
    public boolean isAttachedToWindow() { return attached; }
    public boolean isShown() { return shown; }
    public int getWindowVisibility() { return windowVisibility; }
    public boolean getGlobalVisibleRect(Rect rect) { return visibleRect; }
    public void setAlpha(float value) { alpha = value; }
    public float getAlpha() { return alpha; }
}
