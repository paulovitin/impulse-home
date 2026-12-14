package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/** Exercise the live 3D transforms on each trim, with no vehicle commands. */
final class NativeOpeningMotionCheck {
    private final NativeBenchmark runner;
    private final NativeHome home;
    private final NativeSceneView scene;
    private final File output;
    private final int[] first = new int[1920 * 720];
    private final int[] pixels = new int[first.length];
    private String trim;
    private JSONObject measurements;

    NativeOpeningMotionCheck(NativeBenchmark runner, NativeHome home, boolean snapshots) {
        this.runner = runner;
        this.home = home;
        scene = home.scene;
        output = snapshots ? runner.getTargetContext().getExternalFilesDir("opening-check") : null;
        require(!snapshots || output != null, "Preview storage unavailable");
    }

    void verify() throws Exception {
        String initial = home.trim();
        String pose = scene.lastFramePose();
        try {
            for (String key : new String[]{"phev34","gt","hev","phev19"}) {
                trim = key;
                if (!key.equals(home.trim())) {
                    runner.loadTrim(key);
                    // Let the incoming desktop restore its saved view first.
                    SystemClock.sleep(2000);
                }
                runner.runOnMainSync(() -> {
                    scene.setPerfMode("off");
                    scene.setOrbit(false);
                    scene.setEventCamera(false);
                    scene.setCameraCycle(false);
                    scene.setSpeedKmh(0);
                    scene.setSteeringDegrees(0);
                    scene.setNight(false);
                });
                checkTrim();
            }
        } finally {
            runner.runOnMainSync(() -> {
                for (int panel = 0; panel <= NativeSceneState.MIRRORS; panel++) scene.setOpeningFromSlider(panel, 0);
            });
            if (!initial.equals(home.trim())) runner.loadTrim(initial);
            runner.runOnMainSync(() -> {
                if (NativeSceneView.isValidPose(pose)) scene.restorePose(pose, null);
                scene.setEventCamera(home.flag("camEventEnabled", false));
                scene.setCameraCycle(home.flag("camCycleEnabled", false));
                scene.setOrbit(home.flag("camOrbitEnabled", false));
                scene.setPerfMode(home.pref("resScaleMode", "off"));
                scene.setSpeedKmh(home.number("motionSpeed", 0f) * 40f);
                scene.setNight(home.desktop.effectiveNight());
            });
        }
    }

    private void checkTrim() throws Exception {
        measurements = new JSONObject().put("trim",trim);
        view("frontTopSide","body");
        int half = move(0,.5f,417,"doors50");
        byte[] halfShadow = shadow();
        int open = move(0,1,417,"doors100");
        checkUnequalDoors(halfShadow, shadow());
        int closed = move(0,0,833,"closed");
        require(half > 800 && open > 800 && closed < open / 8, "Door travel or return");
        require(move(NativeSceneState.MIRRORS,1,833,"folded") > 10, "Mirrors did not fold");
        move(NativeSceneState.MIRRORS,0,833,null);

        view("rearSide","rear");
        int intermediate = move(NativeSceneState.TRUNK,.5f,2976,"hatch50");
        int full = move(NativeSceneState.TRUNK,1,2976,"hatch100");
        require(intermediate > 300 && full > intermediate, "Tailgate travel");
        move(NativeSceneState.TRUNK,0,5952,null);

        view("side","side");
        require(move(NativeSceneState.WINDOWS,1,3333,"lowered") > 100, "Windows did not open");
        move(NativeSceneState.WINDOWS,0,3333,null);

        view("topSide","roof");
        require(move(NativeSceneState.SHADE,1,833,"curtain") > 100, "Roof shade did not open");
        // Measure vent and slide relative to the same uncovered pane.
        System.arraycopy(pixels,0,first,0,pixels.length);
        int vent = move(NativeSceneState.ROOF,.25f,208,"vent");
        int slide = move(NativeSceneState.ROOF,1,625,"open");
        require(vent > 0 && slide > vent, "Sunroof lift and slide");
        move(NativeSceneState.ROOF,0,833,null);
        move(NativeSceneState.SHADE,0,833,null);
        Bundle status = new Bundle();
        status.putString("openings",measurements.toString());
        runner.sendStatus(1,status);
    }

    private void view(String preset, String name) throws Exception {
        long requested = System.nanoTime();
        runner.runOnMainSync(() -> scene.setCameraPreset(preset));
        runner.awaitCameraFrame(preset, requested);
        capture(name,first);
        measurements.put(name,scene.lastFramePose());
    }

    private byte[] shadow() {
        byte[] result = new byte[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int pixel = pixels[i], alpha = pixel >>> 24;
            result[i] = (byte) (alpha < 250 && (pixel >> 8 & 255) <= 5 ? alpha : 255);
        }
        return result;
    }

    private void checkUnequalDoors(byte[] half, byte[] full) throws Exception {
        // Compare the same floor texels when swapping which side is fully open.
        move(417, "doorsLeft", () -> setSides(1, .5f));
        byte[] left = shadow();
        move(417, "doorsRight", () -> setSides(.5f, 1));
        byte[] right = shadow();
        int count = 0, collective = 0, swapped = 0;
        for (int i = 0; i < half.length; i++) {
            if (half[i] == -1 || full[i] == -1 || left[i] == -1 || right[i] == -1) continue;
            int change = Math.abs((half[i] & 255) - (full[i] & 255));
            if (change < 6) continue;
            count++;
            collective += change;
            swapped += Math.abs((left[i] & 255) - (right[i] & 255));
        }
        measurements.put("sideShadow", new JSONArray().put(count).put(collective).put(swapped));
        require(count > 100 && swapped > 0, "The door shadows did not change sides");
        move(0,1,417,null);
    }

    private void setSides(float left, float right) {
        for (int i = 0; i < 4; i++) scene.setOpeningFromSlider(i, (i & 1) == 0 ? left : right);
    }

    private int move(int panel, float target, int expectedMs, String frame) throws Exception {
        return move(expectedMs, frame, () -> {
            int count = panel == 0 || panel == NativeSceneState.WINDOWS ? 4 : 1;
            for (int i=0;i<count;i++) scene.setOpeningFromSlider(panel+i,target);
        });
    }

    private int move(int expectedMs, String frame, Runnable action) throws Exception {
        long previous = scene.getRenderedFrameCount();
        long start = System.nanoTime();
        runner.runOnMainSync(action);
        // Observe the renderer's clock. PNG readback happens only after motion.
        long latest;
        do {
            SystemClock.sleep(32);
            latest = scene.getLastFrameNanos();
            if (System.nanoTime() - start > (expectedMs + 2000L) * 1_000_000L) break;
        } while (latest < start || System.nanoTime() - latest < 160_000_000L);
        long elapsed = Math.round((latest - start) / 1e6);
        long frames = scene.getRenderedFrameCount() - previous;
        require(frames >= 2 && elapsed > expectedMs * .7 - 30 && elapsed < expectedMs * 1.35 + 180,
                "Opening " + frame + " expected " + expectedMs + " ms, got " + elapsed + " ms and " + frames + " frames");
        if (frame == null) return 0;
        capture(frame,pixels);
        int delta = 0;
        for (int i=0;i<pixels.length;i++) {
            int a=first[i], b=pixels[i];
            int alpha=a>>>24, beta=b>>>24;
            if (Math.abs(alpha-beta) > 20
                    || Math.abs(((a>>8)&255)*alpha-((b>>8)&255)*beta) > 20*255) delta++;
        }
        measurements.put(frame,new JSONArray().put(elapsed).put(frames).put(delta));
        return delta;
    }

    private void capture(String name, int[] destination) throws Exception {
        Bitmap frame = runner.sceneFrame();
        try {
            require(frame.getWidth()==1920 && frame.getHeight()==720,"Use the 1920 by 720 preview");
            frame.getPixels(destination,0,1920,0,0,1920,720);
            if (output != null) {
                try (FileOutputStream stream = new FileOutputStream(new File(output,trim+"-"+name+".png"))) {
                    require(frame.compress(Bitmap.CompressFormat.PNG,100,stream),"Failed to write "+name);
                }
            }
        } finally { frame.recycle(); }
    }

    private void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(trim + " " + message + " " + measurements);
    }
}
