package com.havalh6.viewer;

import android.media.audiofx.Visualizer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Prototype: drive the MEDIA rail bars from {@link Visualizer} on audio
 * session 0 (the mixed output).
 *
 * <p>FFT is preferred (a real spectrum). Some captures on this MMI come back
 * flat even while music is audible; waveform RMS then fills the row with a
 * bass-heavy envelope so it does not freeze and does not clip every bar to
 * the ceiling the way a raw peak map did.
 *
 * <p>Measure on the car with music playing:
 * <pre>adb logcat -s H6Viz</pre>
 */
final class MediaAudioVisualizer {
    static final String TAG = "H6Viz";
    static final int BARS = 24;

    private static final long SILENT_GRACE_MS = 1500;
    static final long RETRY_MS = 5000;
    private static final float SILENT_MAG = 0.02f;
    private static final long STATUS_LOG_MS = 2000;
    /** FFT: hypot(re,im)/128, then gamma. Calm peaks were saturating the old waveform path. */
    private static final float FFT_GAIN = 1.6f;
    private static final float FFT_GAMMA = 0.62f;
    private static final float WAVE_GAIN = 1.35f;
    private static final float WAVE_GAMMA = 0.7f;
    private static final float LEVEL_CAP = 0.78f;
    /** FFT must move this much or we treat it as a dead capture. */
    private static final float FFT_USEFUL_MEAN = 0.06f;
    private static final float FFT_USEFUL_SPREAD = 0.04f;

    interface Capture {
        String configure();
        int enable();
        void release();
    }

    private final Supplier<Capture> createCapture;
    private final Consumer<String> log;
    private final float[] levels = new float[BARS];
    private final float[] fftBars = new float[BARS];
    private final float[] waveBars = new float[BARS];
    private final Object lock = new Object();

    private volatile Capture capture;
    private Handler main;
    private volatile Runnable onUpdate;
    private final Runnable notifyFrame = () -> {
        Runnable update = onUpdate;
        if (capture != null && update != null) update.run();
    };
    private long retryAt;
    private volatile long lastNonSilentAt;
    private long lastStatusAt;
    private int captureFrames;
    private float lastFftMean;
    private float lastFftPeak;
    private float lastFftSpread;
    private float lastWaveRms;

    MediaAudioVisualizer() {
        createCapture = AndroidCapture::new;
        log = message -> Log.w(TAG, message);
    }

    MediaAudioVisualizer(Supplier<Capture> createCapture, Consumer<String> log) {
        this.createCapture = createCapture;
        this.log = log;
    }

    void setOnUpdate(Runnable onUpdate) {
        if (onUpdate != null && main == null) main = new Handler(Looper.getMainLooper());
        this.onUpdate = onUpdate;
    }

    boolean hasLiveAudio() {
        if (capture == null) return false;
        long now = SystemClock.uptimeMillis();
        return lastNonSilentAt > 0 && (now - lastNonSilentAt) < SILENT_GRACE_MS;
    }

    /**
     * Copy the latest bar levels (0..1). Returns false when the probe is off
     * or the mix has been silent long enough that the UI should synthesise.
     */
    boolean copyLiveLevels(float[] dest) {
        if (dest == null || dest.length < BARS || !hasLiveAudio()) return false;
        synchronized (lock) {
            System.arraycopy(levels, 0, dest, 0, BARS);
        }
        return true;
    }

    void setWanted(boolean wanted) {
        setWanted(wanted, SystemClock.uptimeMillis());
    }

    void setWanted(boolean wanted, long now) {
        if (!wanted) {
            retryAt = 0;
            if (releaseCapture()) status("stopped", now);
            return;
        }
        if (capture != null || now < retryAt) return;
        Capture candidate = null;
        try {
            candidate = createCapture.get();
            String started = candidate.configure();
            requireSuccess("enable", candidate.enable());
            captureFrames = 0;
            lastNonSilentAt = 0;
            lastFftMean = 0;
            lastFftPeak = 0;
            lastFftSpread = 0;
            lastWaveRms = 0;
            java.util.Arrays.fill(fftBars, 0f);
            java.util.Arrays.fill(waveBars, 0f);
            capture = candidate;
            candidate = null;
            status(started, now);
        } catch (RuntimeException error) {
            retryAt = now + RETRY_MS;
            status("create-failed " + error.getClass().getSimpleName() + ": " + error.getMessage(), now);
        } finally {
            if (candidate != null) candidate.release();
        }
    }

    void release() {
        onUpdate = null;
        releaseCapture();
        retryAt = 0;
    }

    private boolean releaseCapture() {
        Capture previous = capture;
        capture = null;
        lastNonSilentAt = 0;
        if (main != null) main.removeCallbacks(notifyFrame);
        if (previous == null) return false;
        previous.release();
        return true;
    }

    static void requireSuccess(String operation, int result) {
        if (result != Visualizer.SUCCESS) throw new IllegalStateException(operation + " code=" + result);
    }

    private final class AndroidCapture implements Capture, Visualizer.OnDataCaptureListener {
        private final Visualizer visualizer = new Visualizer(0);

        @Override public String configure() {
            int[] range = Visualizer.getCaptureSizeRange();
            int size = range[1];
            if (size > 1024 && range[0] <= 1024) size = 1024;
            requireSuccess("capture-size", visualizer.setCaptureSize(size));
            int rate = Math.min(Visualizer.getMaxCaptureRate(), 15000);
            requireSuccess("listener", visualizer.setDataCaptureListener(this, rate, true, true));
            return "started session=0 size=" + size + " rateHz=" + (rate / 1000);
        }

        @Override public int enable() { return visualizer.setEnabled(true); }

        @Override public void release() {
            try { visualizer.setEnabled(false); } catch (RuntimeException ignored) {}
            try { visualizer.setDataCaptureListener(null, 0, false, false); } catch (RuntimeException ignored) {}
            try { visualizer.release(); } catch (RuntimeException ignored) {}
        }

        @Override public void onWaveFormDataCapture(Visualizer source, byte[] waveform, int samplingRate) {
            if (capture == this) onWaveform(waveform);
        }

        @Override public void onFftDataCapture(Visualizer source, byte[] fft, int samplingRate) {
            if (capture == this) onFft(fft);
        }
    }

    private void onWaveform(byte[] waveform) {
        if (waveform == null || waveform.length < BARS) return;
        int n = BARS;
        int chunk = Math.max(1, waveform.length / n);
        float sumSq = 0f;
        for (int i = 0; i < n; i++) {
            int start = i * chunk;
            int end = Math.min(waveform.length, start + chunk);
            float acc = 0f;
            int count = 0;
            for (int j = start; j < end; j++) {
                float v = Math.abs((waveform[j] & 0xff) - 128) / 128f;
                acc += v * v;
                count++;
            }
            float rms = count > 0 ? (float) Math.sqrt(acc / count) : 0f;
            sumSq += acc;
            // Bass-heavy envelope so a single RMS does not paint a flat wall.
            float tilt = 0.28f + 0.72f * (1f - (float) i / Math.max(1, n - 1));
            waveBars[i] = cap(shape(rms * WAVE_GAIN, WAVE_GAMMA) * tilt);
        }
        lastWaveRms = (float) Math.sqrt(sumSq / Math.max(1, waveform.length));
        if (lastWaveRms >= SILENT_MAG) lastNonSilentAt = SystemClock.uptimeMillis();
        publish();
    }

    /**
     * Android FFT layout: byte 0 = DC, byte 1 = nyquist, then interleaved
     * real/imag pairs for bins 1..n/2-1.
     */
    private void onFft(byte[] fft) {
        if (fft == null || fft.length < 4) return;
        int n = BARS;
        int binCount = (fft.length / 2) - 1;
        if (binCount < n) return;

        float sumMag = 0f;
        float peakMag = 0f;
        float sumLevel = 0f;
        float minLevel = 1f;
        float maxLevel = 0f;
        for (int i = 0; i < n; i++) {
            float t0 = (float) i / n;
            float t1 = (float) (i + 1) / n;
            int b0 = 1 + (int) (Math.pow(t0, 1.55) * (binCount - 1));
            int b1 = 1 + (int) (Math.pow(t1, 1.55) * (binCount - 1));
            if (b1 <= b0) b1 = b0 + 1;
            if (b1 > binCount) b1 = binCount;

            float peak = 0f;
            float acc = 0f;
            int count = 0;
            for (int b = b0; b < b1; b++) {
                int idx = b * 2;
                if (idx + 1 >= fft.length) break;
                float re = fft[idx];
                float im = fft[idx + 1];
                float mag = (float) Math.hypot(re, im) / 128f;
                acc += mag;
                if (mag > peak) peak = mag;
                count++;
            }
            float avg = count > 0 ? acc / count : 0f;
            float raw = avg * 0.72f + peak * 0.28f;
            float level = cap(shape(raw * FFT_GAIN, FFT_GAMMA));
            fftBars[i] = level;
            sumLevel += level;
            sumMag += avg;
            if (peak > peakMag) peakMag = peak;
            if (level < minLevel) minLevel = level;
            if (level > maxLevel) maxLevel = level;
        }
        lastFftMean = sumLevel / n;
        lastFftPeak = peakMag;
        lastFftSpread = maxLevel - minLevel;
        if (peakMag >= SILENT_MAG) lastNonSilentAt = SystemClock.uptimeMillis();
        publish();
    }

    private void publish() {
        captureFrames++;
        boolean useFft = lastFftMean >= FFT_USEFUL_MEAN && lastFftSpread >= FFT_USEFUL_SPREAD;
        synchronized (lock) {
            System.arraycopy(useFft ? fftBars : waveBars, 0, levels, 0, BARS);
        }

        long now = SystemClock.uptimeMillis();
        if (now - lastStatusAt >= STATUS_LOG_MS) {
            if (hasLiveAudio()) {
                status(String.format(
                        java.util.Locale.US,
                        "live src=%s frames=%d fftMean=%.3f spread=%.3f waveRms=%.3f",
                        useFft ? "fft" : "wave",
                        captureFrames, lastFftMean, lastFftSpread, lastWaveRms));
            } else {
                status(String.format(
                        java.util.Locale.US,
                        "silent frames=%d fftMean=%.3f waveRms=%.3f (session 0 empty?)",
                        captureFrames, lastFftMean, lastWaveRms));
            }
        }

        if (onUpdate != null) {
            main.removeCallbacks(notifyFrame);
            main.post(notifyFrame);
        }
    }

    private static float shape(float mag, float gamma) {
        if (mag <= 0f) return 0f;
        if (mag > 1f) mag = 1f;
        return (float) Math.pow(mag, gamma);
    }

    private static float cap(float v) {
        if (v < 0f) return 0f;
        if (v > LEVEL_CAP) return LEVEL_CAP;
        return v;
    }

    private void status(String msg) {
        status(msg, SystemClock.uptimeMillis());
    }

    private void status(String msg, long now) {
        lastStatusAt = now;
        log.accept(msg);
    }
}
