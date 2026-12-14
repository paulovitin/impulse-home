package com.havalh6.viewer;

import android.annotation.TargetApi;
import android.app.Activity;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.FrameMetrics;
import android.view.Window;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;

/** Optional diagnostics for the Android window, separate from the Filament scene. */
@TargetApi(26)
final class NativeWindowMetrics implements Window.OnFrameMetricsAvailableListener {
    private final HandlerThread thread = new HandlerThread("Window frame samples");
    private final Window window;
    private final long[][] stages;
    private final long[] vsync;
    private int count;
    private int dropped;
    private int late;
    private final long budget;
    private static final int[] METRICS = {
        FrameMetrics.TOTAL_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION,
        FrameMetrics.DRAW_DURATION, FrameMetrics.SYNC_DURATION,
        FrameMetrics.COMMAND_ISSUE_DURATION, FrameMetrics.SWAP_BUFFERS_DURATION,
        FrameMetrics.UNKNOWN_DELAY_DURATION, FrameMetrics.INPUT_HANDLING_DURATION,
        FrameMetrics.ANIMATION_DURATION
    };
    private static final String[] LABELS = {"total","layout","draw","sync","commands","swap",
            "unknownDelay","input","animation"};

    NativeWindowMetrics(Activity activity, int ms) {
        window = activity.getWindow();
        float hz = activity.getWindowManager().getDefaultDisplay().getRefreshRate();
        budget = (long) (1_000_000_000d / hz);
        stages = new long[METRICS.length][(int) (hz * ms / 1000) + 60];
        vsync = new long[stages[0].length];
        thread.start();
        window.addOnFrameMetricsAvailableListener(this, new Handler(thread.getLooper()));
    }

    @Override public synchronized void onFrameMetricsAvailable(Window window, FrameMetrics frame, int missing) {
        dropped += missing;
        if (count == stages[0].length) {
            dropped++;
            return;
        }
        for (int i=0; i<METRICS.length; i++) stages[i][count] = frame.getMetric(METRICS[i]);
        vsync[count] = frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP);
        if (stages[0][count] > budget) late++;
        count++;
    }

    void close() {
        window.removeOnFrameMetricsAvailableListener(this);
        thread.quitSafely();
    }

    void awaitCallbacks() throws InterruptedException {
        thread.join(1000);
        if (thread.isAlive()) throw new IllegalStateException("Window callbacks still pending");
    }

    // Match the first 350 ms after each callback by actual vsync, independent of listener latency.
    // Keep the stages of the same slowest frame together. Other frames remain in the global totals.
    void panelFrames(JSONObject window, JSONArray trace, long[] starts) throws JSONException {
        int outside = count, outsideLate = late;
        long end = 0;
        for (int i=0; i<starts.length; i++) {
            if (starts[i] <= 0 || starts[i] < end) throw new IllegalStateException("Invalid panel clock");
            end = starts[i] + 350_000_000L;
            int frames = 0, over = 0, worst = -1;
            for (int j=0; j<count; j++) {
                if (vsync[j] < starts[i] || vsync[j] >= end) continue;
                frames++;
                if (stages[0][j] > budget) over++;
                if (worst < 0 || stages[0][j] > stages[0][worst]) worst = j;
            }
            JSONObject action = new JSONObject().put("samples",frames).put("overBudget",over);
            if (worst >= 0) {
                JSONObject peak = new JSONObject();
                for (int k=0; k<METRICS.length; k++) peak.put(LABELS[k],stages[k][worst]/1e6);
                action.put("peak",peak);
            }
            trace.getJSONObject(i).put("windowMs",action);
            outside -= frames;
            outsideLate -= over;
        }
        window.put("outsidePanels",new JSONObject().put("samples",outside).put("overBudget",outsideLate));
    }

    synchronized JSONObject summary() throws JSONException {
        JSONObject obj = new JSONObject().put("samples",count).put("dropped",dropped)
                .put("overBudget",late).put("budgetMs",budget/1e6);
        if (count == 0) return obj;
        for (int i=0; i<METRICS.length; i++) {
            long[] values = Arrays.copyOf(stages[i],count);
            Arrays.sort(values);
            obj.put(LABELS[i], new JSONObject().put("p50",values[(count-1)/2]/1e6)
                    .put("p90",values[(int)((count-1)*.9)]/1e6)
                    .put("p99",values[(int)((count-1)*.99)]/1e6).put("max",values[count-1]/1e6));
        }
        return obj;
    }
}
