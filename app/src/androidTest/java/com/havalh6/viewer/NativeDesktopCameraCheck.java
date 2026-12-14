package com.havalh6.viewer;

import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

final class NativeDesktopCameraCheck {
    private final NativeBenchmark runner;
    private final NativeHome home;

    private NativeDesktopCameraCheck(NativeBenchmark runner, NativeHome home) {
        this.runner = runner;
        this.home = home;
    }

    static void verify(NativeBenchmark runner, NativeHome home) {
        new NativeDesktopCameraCheck(runner, home).run();
    }

    private void run() {
        int source = home.desktop.currentIndex();
        int target = source == 0 ? 1 : 0;
        NativeDesktopStore.Desktop from = home.desktop.store.desktops.get(source);
        NativeDesktopStore.Desktop to = home.desktop.store.desktops.get(target);
        String initial = home.scene.lastFramePose();
        String savedCamera = home.desktop.cameraConfig().toString();
        String oldDestination = from.destinations.get("driving");
        boolean sourceXray = from.config.optBoolean("nativeXray");
        Object targetXray = to.config.opt("nativeXray");
        Object targetPowertrain = to.config.opt("powertrainOn");
        try {
            long requested = System.nanoTime();
            runner.runOnMainSync(() -> {
                check(!"wallpaper".equals(from.fill()) && !"wallpaper".equals(to.fill()), "Use two car desktops");
                home.desktop.setXray(false);
                home.scene.setOrbit(false);
                home.scene.setCameraCycle(false);
                home.scene.setEventCamera(false);
                home.scene.setCameraPreset("rear");
                from.destinations.put("driving", to.id);
                to.set("nativeXray", true);
                to.set("powertrainOn", true);
            });
            runner.awaitCameraFrame("rear", requested);
            await(() -> !home.scene.xrayChanging() && rear(), "Rear pose did not display");
            runner.runOnMainSync(() -> {
                home.onWidgetPanel("driving");
                check(home.showing("driving") && home.desktop.currentIndex() == source
                                && to.id.equals(from.destinations.get("driving")),
                        "The widget menu should open the panel without following or clearing its destination");
                home.closePopup();
            });
            SystemClock.sleep(320);
            runner.runOnMainSync(() -> {
                home.onAction("openDriving");
                check(home.desktop.currentIndex() == target && !home.desktop.isPaging(),
                        "Card destination used the horizontal desktop swipe");
                // Return before even the first settling frame. The destination is
                // already active, so onResume will not announce that desktop again.
                home.pause();
                home.resume();
                check(!home.scene.xrayChanging(), "Resume exposed X-ray over the outgoing pose");
            });
            await(() -> {
                if (!home.scene.desktopCameraFlying()) return false;
                check(!home.scene.xrayChanging(), "X-ray started before the camera landed");
                home.pause();
                home.resume();
                check(home.scene.desktopCameraFlying(), "Pause discarded the in-flight destination");
                return true;
            }, "Desktop camera did not start flying");
            await(() -> {
                if (!home.scene.xrayChanging()) return false;
                check(!home.scene.desktopCameraFlying(), "X-ray captured a mid-flight pose");
                return true;
            }, "X-ray did not activate at the destination");
            // Loading may consume the full five seconds. Only a complete X-ray buffer on
            // the current surface starts the separate 450 ms dissolve and presentation wait.
            await(home.scene::displaysXray, "X-ray frame did not reach the destination surface");
            await(() -> !home.scene.xrayChanging() && home.scene.displaysXray(),
                    "X-ray did not settle after presentation", 750);
            runner.runOnMainSync(() -> home.scene.setCameraPreset("front"));
            // Powertrain effects keep producing buffers even with the camera at rest.
            // Verify the pose of the displayed frame without requiring an idle texture.
            NativeSceneCameraPose front = NativeSceneCameraFlight.preset("front");
            await(() -> {
                NativeSceneCameraPose shown = NativeSceneCameraPose.decode(home.scene.displayedFramePose());
                return shown != null && Math.abs(Math.IEEEremainder(shown.azimuth-front.azimuth,360)) < .01
                        && Math.abs(shown.elevation-front.elevation) < .01;
            }, "Front pose did not display during X-ray");
            runner.runOnMainSync(() -> {
                // Direct destinations may reverse in the same traversal. The source
                // must keep its unsaved rear pose until it has actually landed.
                home.desktop.switchDesktopFromStudio(source);
                check(home.desktop.currentIndex() == source, "Direct return did not reach the source");
                home.desktop.switchDesktopFromStudio(target);
                check(home.desktop.currentIndex() == target, "Rapid reversal did not reach the target");
                home.desktop.switchDesktop(source);
            });
            await(() -> home.desktop.currentIndex() == source && !home.scene.desktopCameraFlying()
                    && rear(), "Unsaved rear pose was lost on return");
            runner.runOnMainSync(() -> check(savedCamera.equals(home.desktop.cameraConfig().toString()),
                    "Temporary desktop view overwrote the saved configuration"));
        } finally {
            runner.runOnMainSync(() -> {
                if (oldDestination == null) from.destinations.remove("driving");
                else from.destinations.put("driving", oldDestination);
                to.set("nativeXray", targetXray);
                to.set("powertrainOn", targetPowertrain);
                if (home.desktop.currentIndex() != source) home.desktop.switchDesktop(source);
            });
            await(() -> home.desktop.currentIndex() == source, "Could not restore the starting desktop");
            runner.runOnMainSync(() -> {
                home.desktop.setXray(sourceXray);
                if (NativeSceneView.isValidPose(initial)) home.scene.restorePose(initial, null);
                home.scene.setOrbit(home.flag("camOrbitEnabled", false));
                home.scene.setCameraCycle(home.flag("camCycleEnabled", false));
                home.scene.setEventCamera(home.flag("camEventEnabled", false));
                // A direct destination may have already flushed the temporary layout.
                home.desktop.persist();
                home.desktop.saveState();
            });
        }
    }

    private boolean rear() {
        NativeSceneCameraPose pose = NativeSceneCameraPose.decode(home.scene.lastFramePose());
        return pose != null && Math.abs(Math.abs(pose.azimuth) - 180f) < .5f;
    }

    private void await(BooleanSupplier condition, String failure) {
        await(condition, failure, 5_000);
    }

    private void await(BooleanSupplier condition, String failure, long timeoutMs) {
        long end = SystemClock.uptimeMillis() + timeoutMs;
        AtomicBoolean passed = new AtomicBoolean();
        while (SystemClock.uptimeMillis() < end) {
            runner.runOnMainSync(() -> passed.set(condition.getAsBoolean()));
            if (passed.get()) return;
            SystemClock.sleep(32);
        }
        throw new AssertionError(failure + ", desktop=" + home.desktop.currentIndex()
                + ", flight=" + home.scene.desktopCameraFlying() + ", pose=" + home.scene.lastFramePose());
    }

    private static void check(boolean condition, String failure) {
        if (!condition) throw new AssertionError(failure);
    }
}
