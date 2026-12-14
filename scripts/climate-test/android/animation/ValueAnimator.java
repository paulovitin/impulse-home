package android.animation;

/** Records requests and advances only when the test delivers a frame. */
public final class ValueAnimator {
    public interface AnimatorUpdateListener {
        void onAnimationUpdate(ValueAnimator animator);
    }

    public static boolean enabled;
    public static ValueAnimator latest;
    public static boolean areAnimatorsEnabled() { return enabled; }
    public static ValueAnimator ofFloat(float... values) {
        latest = new ValueAnimator();
        latest.values = values;
        return latest;
    }

    public boolean running;
    public long duration;
    public int repeatCount, repeatMode;
    public float[] values;
    public TimeInterpolator interpolator;
    private AnimatorUpdateListener listener;
    private float value;

    public void setInterpolator(TimeInterpolator easing) { interpolator = easing; }
    public ValueAnimator setDuration(long ms) { duration = ms; return this; }
    public void setRepeatCount(int count) { repeatCount = count; }
    public void setRepeatMode(int mode) { repeatMode = mode; }
    public void addUpdateListener(AnimatorUpdateListener l) { listener = l; }
    public void start() { running = true; }
    public void cancel() { running = false; }
    public Object getAnimatedValue() { return value; }
    public void frame(float alpha) {
        if (!running || listener == null) throw new AssertionError("No frame callback");
        value = alpha;
        listener.onAnimationUpdate(this);
    }
}
