package com.havalh6.viewer;

import com.sun.management.ThreadMXBean;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.function.LongSupplier;

/** Runs against the same debug classes as the model checker, with no device or private assets. */
public final class ViewerBenchmark {
    private static final ThreadMXBean MEMORY = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private static final int SAMPLES = 11;
    private static volatile long sink;

    public static void main(String[] args) {
        if (MEMORY == null || !MEMORY.isThreadAllocatedMemorySupported()) {
            throw new IllegalStateException("Use JDK 21 with thread allocation counters");
        }
        if (!MEMORY.isThreadAllocatedMemoryEnabled()) MEMORY.setThreadAllocatedMemoryEnabled(true);

        // Each budget is per operation. Keep time loose across hosts and bound heap growth separately.
        String[] layouts = layouts();
        measure("desktop", 500, 400, 230 * 1024, 2776L * 500, desktop(layouts, false));
        measure("saved", 180, 950, 430 * 1024, (8351L + 10459 + 12577) * 60, desktop(layouts, true));
        measure("trip", 500, 60, 16 * 1024, 1354L * 500, trip(false));
        measure("traffic", 250, 180, 16 * 1024, 1640L * 250, trip(true));
        measure("frames", 2000, 45, 128, 228960L * 2000, frames(false));
        measure("late", 2000, 55, 128, 214058L * 2000, frames(true));
        byte[] bytes = new byte[1024 * 1024 + 1];
        bytes[bytes.length - 1] = 42;
        measure("import", 4, 1800, 1200 * 1024, 4L * (bytes.length + 42), () -> read(bytes));
    }

    private static void measure(String name, int batch, int limitUs, int limitBytes,
            long expected, LongSupplier operation) {
        long[] nanos = new long[SAMPLES], bytes = new long[SAMPLES];
        for (int i = -6; i < SAMPLES; i++) {
            long sum = 0;
            long allocated = MEMORY.getCurrentThreadAllocatedBytes();
            long start = System.nanoTime();
            for (int k = 0; k < batch; k++) sum += operation.getAsLong();
            long elapsed = System.nanoTime() - start;
            long used = MEMORY.getCurrentThreadAllocatedBytes() - allocated;
            sink = sum;
            if (sum != expected || allocated < 0 || used < 0 || elapsed <= 0) {
                throw new AssertionError(name + " invalid sample, checksum " + sum + " expected " + expected);
            }
            if (i >= 0) {
                nanos[i] = elapsed;
                bytes[i] = used;
            }
        }
        Arrays.sort(nanos);
        Arrays.sort(bytes);
        double us = nanos[SAMPLES / 2] / (1000.0 * batch);
        double heap = (double) bytes[SAMPLES / 2] / batch;
        System.out.printf(Locale.ROOT, "%s median %.3f us (max %d), %.1f heap bytes (max %d), checksum %d%n",
                name, us, limitUs, heap, limitBytes, sink);
        if (us > limitUs || heap > limitBytes) throw new AssertionError(name + " exceeded its budget");
    }

    private static String[] layouts() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        String[] snapshots = new String[4];
        snapshots[0] = store.nativeSnapshot();
        Random random = new Random(72386);
        for (int i = 1; i < snapshots.length; i++) {
            store.add(false);
            for (NativeDesktopStore.Desktop desktop : store.desktops) {
                desktop.set("widgetThemeMode", random.nextBoolean() ? "light" : "auto");
                desktop.set("wallpaperSource", "curated");
                desktop.set("accentKey", "slate");
                desktop.set("wallpaperCuratedIdx", random.nextInt(15));
                desktop.name = "Painel " + (random.nextInt(70) + 10);
            }
            store.backupSnapshot();
            snapshots[i] = store.nativeSnapshot();
        }
        return snapshots;
    }

    private static LongSupplier desktop(String[] layouts, boolean saved) {
        return new LongSupplier() {
            private int cursor;

            @Override public long getAsLong() {
                String input = layouts[saved ? 1 + cursor++ % 3 : 0];
                return new NativeDesktopStore(input, "", "").nativeSnapshot().length();
            }
        };
    }

    private static final class Events implements TripEngine.Listener {
        int points;
        @Override public void onPoint(long t, TripPoint point) { points++; }
        @Override public void onTripOpened(long t) {}
        @Override public void onTripClosed(TripSummary summary) {}
        @Override public void onTripDiscarded(long t) {}
        @Override public void onStop(long t, TripStop stop) {}
        @Override public void onSetting(long t, TripSetting setting) {}
    }

    private static LongSupplier trip(boolean mixed) {
        String[] speed = new String[600], current = new String[600], voltage = new String[600];
        Random random = new Random(9923);
        for (int i = 0; i < speed.length; i++) {
            int kmh = i % 90 < 12 ? 0 : (int) (46 + 23 * Math.sin(i * .085) + random.nextInt(8));
            speed[i] = mixed ? Integer.toString(kmh) : (i % 2 == 0 ? "60" : "55");
            current[i] = String.valueOf((random.nextInt(1038) - 265) / 10.0);
            voltage[i] = Integer.toString(328 + random.nextInt(38));
        }
        return () -> {
            Events events = new Events();
            TripEngine engine = new TripEngine(events);
            engine.onSignal(TripEngine.KEY_READY, "1", 1000000L);
            for (int i = 0; i < speed.length; i++) {
                long t = 1000000L + i * 1000L;
                engine.onSignal(TripEngine.KEY_SPEED, speed[i], t);
                if (mixed) {
                    engine.onSignal(TripEngine.KEY_VOLTAGE, voltage[i], t + 120);
                    engine.onSignal(TripEngine.KEY_CURRENT, current[i], t + 220);
                    if (i % 30 == 0) engine.onSignal(TripEngine.KEY_ICE, i % 60 == 0 ? "1" : "0", t + 250);
                }
                engine.tick(mixed ? t + 500 : t);
            }
            return events.points + engine.checkpoint().length();
        };
    }

    private static LongSupplier frames(boolean late) {
        NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
        float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES], copy = pose.clone();
        return () -> {
            long sum = 0;
            frames.reset();
            copy[0] = 0; // A miss leaves the destination unchanged.
            for (int j = 1; j <= 480; j++) {
                pose[0] = j;
                frames.record(j, j, !late || j % 65 != 0, late && j % 20 < 5, pose);
                int lag = late ? (j % 19 == 0 ? 53 : j % 5) : 2;
                sum += frames.copyPose(j - lag, copy) + (long) copy[0];
            }
            return sum;
        };
    }

    private static long read(byte[] input) {
        try {
            ByteBuffer data = NativeSceneAssets.readImported(new ByteArrayInputStream(input));
            if (!data.isDirect() || data.position() != 0) throw new AssertionError("Invalid import");
            return data.remaining() + data.get(input.length - 1);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
