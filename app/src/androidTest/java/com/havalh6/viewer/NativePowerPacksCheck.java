package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicReference;

/** Checks the battery glow pass across the four body and powertrain combinations. */
final class NativePowerPacksCheck {
    private static final String IDLE = "v1|idle|0|0|0";
    // Every pack can recover from the front axle, including the FWD configurations.
    private static final String REGEN = "v1|regen|0|-1|0";
    private static final String[] TRIMS = {"phev34", "phev19", "hev", "gt"};

    private NativePowerPacksCheck() {}

    static void run(NativeBenchmark runner, NativeHome home, boolean snapshots) throws Exception {
        AtomicReference<Initial> saved = new AtomicReference<>();
        runner.runOnMainSync(() -> saved.set(new Initial(home)));
        Initial initial = saved.get();
        try {
            for (String trim : TRIMS) checkPack(runner, home, trim, snapshots);
        } finally {
            runner.runOnMainSync(() -> {
                home.setSignal(NativePanels.FLOW, initial.flow);
                home.setSignal(NativePanels.SOC, initial.soc);
                home.desktop.setXray(initial.xray);
                home.desktop.saveState();
            });
            try {
                if (!initial.trim.equals(home.trim())) runner.loadTrim(initial.trim);
            } finally {
                runner.runOnMainSync(() -> {
                    if (NativeSceneView.isValidPose(initial.pose)) home.scene.restorePose(initial.pose, null);
                    home.scene.setPerfMode(initial.perf);
                    home.scene.setEventCamera(initial.eventCamera);
                    home.scene.setCameraCycle(initial.cycle);
                    home.scene.setOrbit(initial.orbit);
                    home.scene.setSpeedKmh(initial.speed);
                });
            }
        }
    }

    private static void checkPack(NativeBenchmark runner, NativeHome home, String trim, boolean snapshots) throws Exception {
        if (!trim.equals(home.trim())) runner.loadTrim(trim);
        NativeSceneView scene = home.scene;
        long requested = System.nanoTime();
        runner.runOnMainSync(() -> {
            scene.setPerfMode("off");
            scene.setEventCamera(false);
            scene.setCameraCycle(false);
            scene.setOrbit(false);
            scene.setSpeedKmh(0f);
            scene.setCameraPreset("frontTopSide");
            home.setSignal(NativePanels.FLOW, IDLE);
            home.setSignal(NativePanels.SOC, "15");
            home.desktop.setXray(true);
        });
        // The body can be interactive before the trim's X-ray assets have been presented.
        runner.awaitCameraFrame("frontTopSide", requested);
        int low = area(runner, scene, trim, "SOC 15");
        if (snapshots) snapshot(runner, scene, trim + "-low");

        sample(runner, home, IDLE, "100");
        int full = area(runner, scene, trim, "SOC 100");
        check(full - low > Math.max(8, low / 2), trim + ": o brilho não cresceu de SOC 15 a SOC 100 ("
                + low + " → " + full + " px)");

        if (snapshots) {
            snapshot(runner, scene, trim + "-full");
            String initialPose = scene.lastFramePose();
            try {
                // Exercise both projection modes, including off-center and edge-clipped packs.
                pose(runner, home, "12,52,1,0,0,30,0.25,0.36,12,0", trim + "-left");
                pose(runner, home, "123,38,1,0,0,30,0.79,0.72,8,0", trim + "-right");
                pose(runner, home, "-65,65,1,0,0,30,0.46,0.52,4.5,1", trim + "-ortho");
                pose(runner, home, "-15,48,1,0,0,30,0.84,0.27,3.8,0", trim + "-edge");
            } finally {
                runner.runOnMainSync(() -> scene.restorePose(initialPose, null));
                SystemClock.sleep(240);
            }
        }

        // An energized recovery path must not turn on any cell at SOC zero.
        sample(runner, home, REGEN, "0");
        Bitmap zero = NativeLampStreakCheck.glowFrame(runner, scene);
        if (zero != null) {
            zero.recycle();
            throw new AssertionError(trim + ": o passe de bateria emitiu brilho com SOC zero");
        }

        sample(runner, home, REGEN, "60");
        int frames = checkRecovery(runner, scene, trim);
        Bundle report = new Bundle();
        report.putString("powerpack", trim + " low=" + low + " full=" + full + " zero=0 regen_frames=" + frames);
        runner.sendStatus(1, report);
    }

    private static void pose(NativeBenchmark runner, NativeHome home, String encoded, String name) throws Exception {
        java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        runner.runOnMainSync(() -> {
            home.setSignal(NativePanels.FLOW, IDLE);
            home.setSignal(NativePanels.SOC, "100");
            home.scene.restorePose(encoded, () -> ready.countDown());
        });
        check(ready.await(4, java.util.concurrent.TimeUnit.SECONDS), "No presented pose for " + name);
        snapshot(runner, home.scene, name);
    }

    private static void snapshot(NativeBenchmark runner, NativeSceneView scene, String name) throws java.io.IOException {
        Bitmap image = runner.sceneFrame();
        try {
            runner.snapshot("pack-check",name,image);
        } finally {
            image.recycle();
        }
    }

    private static void sample(NativeBenchmark runner, NativeHome home, String flow, String soc) {
        runner.runOnMainSync(() -> {
            home.setSignal(NativePanels.FLOW, flow);
            home.setSignal(NativePanels.SOC, soc);
        });
        SystemClock.sleep(470L);
    }

    private static int area(NativeBenchmark runner, NativeSceneView scene, String trim, String stage) {
        try {
            return NativeLampStreakCheck.batteryArea(runner, scene);
        } catch (AssertionError error) {
            throw new AssertionError(trim + " · " + stage, error);
        }
    }

    private static int checkRecovery(NativeBenchmark runner, NativeSceneView scene, String trim) {
        long baseline = scene.getRenderedFrameCount();
        Bitmap before = NativeLampStreakCheck.glowFrame(runner, scene);
        check(before != null, trim + ": regeneração sem brilho na bateria");
        try {
            boolean changed = false;
            for (int i = 0; i < 4 && !changed; i++) {
                SystemClock.sleep(170L + i * 37L);
                Bitmap after = NativeLampStreakCheck.glowFrame(runner, scene);
                try {
                    check(after != null && before.getWidth() == after.getWidth() && before.getHeight() == after.getHeight(),
                            trim + ": a máscara de regeneração deixou de ser válida");
                    changed = !before.sameAs(after);
                } finally {
                    if (after != null) after.recycle();
                }
            }
            int frames = (int) (scene.getRenderedFrameCount() - baseline);
            check(changed && frames >= 2, trim + ": a regeneração não animou o brilho das células (" + frames + " quadros)");
            return frames;
        } finally {
            before.recycle();
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Initial {
        final String trim, pose, flow, soc, perf;
        final boolean xray, eventCamera, cycle, orbit;
        final float speed;

        Initial(NativeHome home) {
            trim = home.trim();
            pose = home.scene.lastFramePose();
            flow = home.read(NativePanels.FLOW);
            soc = home.read(NativePanels.SOC);
            perf = home.pref("resScaleMode", "off");
            xray = home.desktop.store.active().config.optBoolean("nativeXray");
            eventCamera = home.flag("camEventEnabled", false);
            cycle = home.flag("camCycleEnabled", false);
            orbit = home.flag("camOrbitEnabled", false);
            float demoSpeed = home.number("motionSpeed", 0f) * 40f;
            float signalSpeed = (float) TripSignals.parseNumber(home.read(NativePanels.SPEED));
            speed = demoSpeed == 0f && Float.isFinite(signalSpeed) ? signalSpeed : demoSpeed;
        }
    }
}
