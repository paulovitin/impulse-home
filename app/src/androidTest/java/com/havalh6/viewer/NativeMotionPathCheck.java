package com.havalh6.viewer;

import android.graphics.PointF;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Sample submitted camera and model transforms on the render thread without GPU readback. */
final class NativeMotionPathCheck {
    private static final int[] PARTS = {0, NativeSceneState.WINDOWS, NativeSceneState.TRUNK,
            NativeSceneState.MIRRORS, NativeSceneState.ROOF, NativeSceneState.SHADE};
    private static final int[] TRAVEL_MS = {833, 3333, 5952, 833, 833, 833};
    private final NativeBenchmark runner;
    private final NativeHome home;
    private final NativeSceneView scene;
    private final File output;
    private String trim;

    NativeMotionPathCheck(NativeBenchmark runner, NativeHome home, boolean save) {
        this.runner = runner;
        this.home = home;
        scene = home.scene;
        output = save ? runner.getTargetContext().getExternalFilesDir("motion-path") : null;
        require(!save || output != null, "No storage for traces");
    }

    void verify() throws Exception {
        String original = home.trim();
        String camera = scene.lastFramePose();
        try {
            for (String key : new String[]{"phev34", "hev", "phev19", "gt"}) {
                trim = key;
                if (!key.equals(home.trim())) {
                    runner.loadTrim(key);
                    SystemClock.sleep(1900);
                }
                long requested = System.nanoTime();
                runner.runOnMainSync(() -> {
                    scene.setOrbit(false);
                    scene.setCameraCycle(false);
                    scene.setEventCamera(false);
                    scene.setSpeedKmh(0);
                    scene.setPerfMode("off");
                    scene.setCameraFov(30);
                    scene.setOrthographic(false);
                    scene.setCameraPreset("front");
                });
                runner.awaitCameraFrame("front",requested);
                verifyTrim();
            }
        } finally {
            runner.runOnMainSync(() -> {
                scene.setMotionProbe(null);
                scene.showHotspots(false);
                setParts(0);
            });
            if (!original.equals(home.trim())) runner.loadTrim(original);
            runner.runOnMainSync(() -> {
                if (NativeSceneView.isValidPose(camera)) scene.restorePose(camera, null);
                scene.setOrbit(home.flag("camOrbitEnabled", false));
                scene.setCameraCycle(home.flag("camCycleEnabled", false));
                scene.setEventCamera(home.flag("camEventEnabled", false));
                scene.setSpeedKmh(home.number("motionSpeed", 0f) * 40f);
                scene.setPerfMode(home.pref("resScaleMode", "off"));
            });
        }
    }

    private void verifyTrim() throws Exception {
        Trace horizontal = sample("drag", () -> drag(-180, 0), 2600);
        horizontal.orbit(90, 0);
        if (output != null) {
            // Keep both observations. A first drag can pay the cost of building
            // shaders that are already resident when the movement is repeated.
            long requested = System.nanoTime();
            runner.runOnMainSync(() -> {
                scene.showHotspots(false);
                scene.setCameraPreset("front");
            });
            runner.awaitCameraFrame("front",requested);
            sample("dragRepeat", () -> drag(-180, 0), 2600).orbit(90, 0);
        }
        Trace picker = sample("picker", () -> scene.setCameraPreset("frontTopSide"), 1900);
        picker.flight();
        Trace vertical = sample("tilt", () -> drag(0, 72), 2600);
        vertical.orbit(0, 36);
        runner.runOnMainSync(() -> scene.showHotspots(false));
        Trace pinch = sample("pinch", () -> spread(90), 1300);
        float ratio = pinch.last(3) / pinch.rows[0][3];
        require(Math.abs(ratio - 2f/3f) < .005, "Pinch radius ratio " + ratio);
        if ("phev34".equals(trim)) checkPinchedMarker();

        runner.runOnMainSync(() -> {
            scene.showHotspots(false);
            scene.setCameraPreset("frontTopSide");
        });
        SystemClock.sleep(1550);
        Trace open = sample("open", () -> setParts(1), 7900);
        Trace close = sample("close", () -> setParts(0), 7900);
        if ("phev34".equals(trim)) checkOrthographic();
        JSONObject summary = new JSONObject().put("model", trim)
                .put("yaw", horizontal.last(1) - horizontal.rows[0][1])
                .put("pitch", vertical.last(2) - vertical.rows[0][2])
                .put("pinch", ratio)
                .put("pinchFrames", pinch.count - 1)
                .put("pinchFirstSubmitMs", pinch.rows[1][0])
                .put("pinchFirstVsyncMs", pinch.firstVsyncMs)
                .put("pickerMs", picker.last(0))
                .put("openMs", open.travel(1)).put("closeMs", close.travel(0));
        Bundle message = new Bundle();
        message.putString("motionPath", summary.toString());
        runner.sendStatus(1, message);
    }

    private void checkPinchedMarker() throws Exception {
        runner.sceneFrame().recycle();
        NativeSceneCameraPose pose = NativeSceneCameraPose.decode(scene.lastFramePose());
        PointF roof = new PointF();
        runner.runOnMainSync(() -> {
            if (!scene.hotspotPosition(NativeSceneState.ROOF, roof)) roof.x = Float.NaN;
        });
        require(Float.isFinite(roof.x), "Pinching with hidden controls did not reveal the roof marker");
        // Pan the same zoomed pose, first leaving a visible slice and then none.
        for (int x : new int[]{-4, -100}) {
            float frameX = pose.frameX + (x - roof.x) / scene.getWidth();
            String shifted = new NativeSceneCameraPose(pose.azimuth, pose.elevation, pose.zoom, 0, 0).encode()
                    + "," + pose.frameFov + "," + frameX + "," + pose.frameY + "," + pose.frameDistance + ",0";
            java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
            runner.runOnMainSync(() -> scene.restorePose(shifted, () -> ready.countDown()));
            require(ready.await(4, java.util.concurrent.TimeUnit.SECONDS), "Missing shifted frame");
            PointF point = new PointF();
            runner.runOnMainSync(() -> {
                if (!scene.hotspotPosition(NativeSceneState.ROOF, point)) point.x = Float.NaN;
            });
            require(x == -4 ? Math.abs(point.x - x) < 1 && Math.abs(point.y - roof.y) < 1 : Float.isNaN(point.x),
                    "Unexpected clipped roof position at " + x + ": " + point);
        }
    }

    private void setParts(float level) {
        for (int i = 0; i <= NativeSceneState.MIRRORS; i++) scene.setOpeningFromSlider(i, level);
    }

    private void drag(int dx, int dy) {
        long now = SystemClock.uptimeMillis();
        for (int i = 0; i < 4; i++) {
            int action = i == 0 ? MotionEvent.ACTION_DOWN : i == 3 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
            // The first few pixels precede touch slop and still count toward the full rotation.
            float fraction = i == 0 ? 0 : i == 1 ? .02f : 1;
            MotionEvent e = MotionEvent.obtain(now, now, action, 960 + dx * fraction, 260 + dy * fraction, 0);
            try { scene.onTouchEvent(e); } finally { e.recycle(); }
        }
    }

    private void checkOrthographic() throws Exception {
        runner.runOnMainSync(() -> {
            scene.setCameraPreset("front");
            scene.setOrthographic(true);
        });
        SystemClock.sleep(1550);
        try {
            Trace trace = sample("ortho", () -> spread(720), 1300);
            float start = trace.rows[0][3];
            require(Math.abs(trace.last(3) / start - 1f / 12f) < .001, "Ortho pinch limited like perspective");
            require(Math.abs(trace.last(12) - start) < .01, "Ortho pinch moved the eye through the car");
            runner.runOnMainSync(() -> scene.setOrthographic(false));
            SystemClock.sleep(300);
            runner.sceneFrame().recycle();
            NativeSceneCameraPose perspective = NativeSceneCameraPose.decode(scene.lastFramePose());
            // The front pose at 30 degrees spans a five-unit Web body.
            double frontRadius = NativeSceneCameraFlight.preset("front").webRadius;
            double minimum = start * 2 * Math.sin(Math.PI/12) / (5 * .768 * frontRadius);
            require(perspective != null && !perspective.frameOrthographic
                    && Math.abs(perspective.frameDistance - minimum) < .01,
                    "Leaving orthographic did not enforce the perspective near limit");
        } finally {
            runner.runOnMainSync(() -> scene.setOrthographic(false));
        }
    }

    private void spread(int endRadius) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties[] ids = new MotionEvent.PointerProperties[2];
        MotionEvent.PointerCoords[] points = new MotionEvent.PointerCoords[2];
        for (int i = 0; i < 2; i++) {
            ids[i] = new MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            points[i] = new MotionEvent.PointerCoords();
            points[i].y = 260;
            points[i].pressure = 1;
        }
        int second = 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN | second,
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_UP | second, MotionEvent.ACTION_UP}) {
            int count = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_UP ? 1 : 2;
            int radius = action == MotionEvent.ACTION_DOWN || action == (MotionEvent.ACTION_POINTER_DOWN | second) ? 60 : endRadius;
            points[0].x = 960 - radius;
            points[1].x = 960 + radius;
            MotionEvent e = MotionEvent.obtain(now, now, action, count, ids, points,
                    0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            try { scene.onTouchEvent(e); } finally { e.recycle(); }
        }
    }

    private Trace sample(String name, Runnable action, long timeoutMs) throws Exception {
        long period = output != null && ("drag".equals(name) || "dragRepeat".equals(name))
                ? runner.motionSyncPeriod() : 0;
        // Latch the last stationary frame once, before enabling the probe.
        runner.sceneFrame().recycle();
        NativeSceneCameraPose initial = NativeSceneCameraPose.decode(scene.lastFramePose());
        require(initial != null && initial.hasFrame(), "Missing starting pose for " + name);
        Trace trace = new Trace(name, initial, period);
        if (period > 0) scene.beginMeasurement();
        runner.runOnMainSync(() -> {
            trace.start = System.nanoTime();
            // A bound reference adds a partial j$.util.Objects to the test APK on API 28.
            scene.setMotionProbe((pose, parts, eye) -> trace.record(pose, parts, eye));
            action.run();
        });
        long limit = trace.start + timeoutMs * 1_000_000L;
        while (System.nanoTime() < limit) {
            SystemClock.sleep(40);
            long latest = trace.lastSubmit;
            if (latest != 0 && System.nanoTime() - latest > 200_000_000L) break;
        }
        runner.runOnMainSync(() -> scene.setMotionProbe(null));
        if (period > 0) trace.writeCadence(scene.endMeasurement());
        trace.finish();
        return trace;
    }

    private final class Trace {
        // Time, azimuth, elevation, framing distance, viewport center, PARTS and physical eye distance.
        final float[][] rows = new float[640][7 + PARTS.length];
        final String name;
        volatile long start;
        volatile long lastSubmit;
        float firstVsyncMs;
        int count = 1;
        boolean finished;

        final long syncStart;
        final long[][] timing;

        Trace(String name, NativeSceneCameraPose initial, long period) {
            syncStart = period;
            timing = period > 0 ? new long[rows.length][3] : null;
            this.name = name;
            float[] first = rows[0];
            first[1] = initial.azimuth;
            first[2] = initial.elevation;
            first[3] = initial.frameDistance;
            first[4] = initial.frameX;
            first[5] = initial.frameY;
            first[12] = initial.frameDistance;
            if ("close".equals(name)) java.util.Arrays.fill(first, 6, 12, 1);
        }

        synchronized void record(float[] pose, float[] parts, double eye) {
            // Choreographer dates a frame at vsync, which can precede the input
            // consumed in that frame. Timestamp the actual post-endFrame callback
            // so a single submitted zoom frame is never filtered out.
            long time = System.nanoTime();
            if (finished || start == 0 || time < start || count >= rows.length) return;
            if (count == 1) firstVsyncMs = (scene.getLastFrameNanos() - start) / 1_000_000f;
            if (timing != null) {
                timing[count][0] = scene.getLastFrameNanos();
                timing[count][1] = time;
                timing[count][2] = scene.getLastFrameSubmitNanos();
            }
            float[] row = rows[count++];
            row[0] = (time - start) / 1_000_000f;
            row[1] = pose[0];
            row[2] = pose[1];
            row[3] = pose[8];
            row[4] = pose[6];
            row[5] = pose[7];
            for (int i = 0; i < PARTS.length; i++) row[i + 6] = parts[PARTS[i]];
            row[12] = (float) eye;
            lastSubmit = time;
        }

        void writeCadence(JSONObject metrics) throws Exception {
            long end = System.nanoTime();
            String history = runner.motionLayerHistory();
            long syncEnd = runner.motionSyncPeriod();
            JSONArray frames = new JSONArray();
            synchronized (this) {
                finished = true;
                // Row i-1 describes submitted pose i. Pose zero predates the gesture.
                for (int i = 1; i < count; i++) frames.put(new JSONArray(timing[i]));
            }
            JSONObject data = new JSONObject().put("startNs",start).put("endNs",end)
                    .put("syncStartNs",syncStart).put("syncEndNs",syncEnd)
                    .put("layerHistory",history).put("skipped",metrics.getInt("skippedFrames"))
                    .put("deferred",metrics.getInt("deferredFrames"))
                    .put("vsyncProbeSubmitNs",frames);
            File dir = new File(output,"cadence");
            require(dir.isDirectory() || dir.mkdirs(),"No cadence output directory");
            try (FileOutputStream file = new FileOutputStream(new File(dir,trim+"-"+name+".json"))) {
                file.write(data.toString().getBytes(StandardCharsets.UTF_8));
            }
        }

        synchronized void finish() throws Exception {
            finished = true;
            // A symmetric spread has no pan or rotation to damp. The only
            // submitted frame can already contain the final projection.
            boolean instant = "pinch".equals(name) || "ortho".equals(name);
            require(count >= (instant ? 2 : 4) && count < rows.length, name + " incomplete trace " + count);
            if (instant) {
                float initial = rows[0][3];
                for (int i = 1; i < count; i++) {
                    require(rows[i][3] <= rows[i - 1][3] + .001f, name + " zoom reversed");
                    require(Math.abs(rows[i][1] - rows[0][1]) < .01 && Math.abs(rows[i][2] - rows[0][2]) < .01
                            && Math.abs(rows[i][4] - rows[0][4]) < .001 && Math.abs(rows[i][5] - rows[0][5]) < .001,
                            name + " changed angle or center");
                }
                require(last(3) < initial, name + " produced no zoom");
            }
            if (output == null) return;
            JSONArray frames = new JSONArray();
            for (int i = 0; i < count; i++) frames.put(new JSONArray(rows[i]));
            try (FileOutputStream file = new FileOutputStream(new File(output, trim + "-" + name + ".json"))) {
                file.write(frames.toString().getBytes(StandardCharsets.UTF_8));
            }
        }

        float last(int column) { return rows[count - 1][column]; }

        void orbit(float yaw, float pitch) {
            for (int i = 1; i < count; i++) {
                require(Math.abs(rows[i][3] / rows[0][3] - 1) < .001f, name + " changed radius at " + i);
                for (int axis = 1; axis <= 2; axis++) {
                    require(rows[i][axis] >= rows[i - 1][axis] - .001, name + " reversed at " + i);
                }
            }
            require(Math.abs(last(1) - rows[0][1] - yaw) < .1 && Math.abs(last(2) - rows[0][2] - pitch) < .1,
                    name + " ended at " + last(1) + ", " + last(2));
        }

        void flight() {
            require(Math.abs(last(1) - 46.68468f) < .05f && Math.abs(last(2) - 21.55289f) < .05f,
                    "Wrong three-quarter pose");
            require(Math.abs(last(0) - 1050) < 180, "Picker duration " + last(0));
            for (int i = 1; i < count; i++) {
                double t = Math.min(1, rows[i][0] / 1050);
                double expected = 1 - Math.pow(1 - t, 3);
                double progress = (rows[i][1] - rows[0][1]) / (last(1) - rows[0][1]);
                require(Math.abs(progress - expected) < .15, "Picker easing at " + rows[i][0]);
            }
        }

        JSONArray travel(int target) {
            JSONArray elapsed = new JSONArray();
            for (int i = 0; i < PARTS.length; i++) {
                int col = 6 + i, reached = -1;
                boolean middle = false;
                for (int j = 1; j < count; j++) {
                    float at = rows[j][col], prev = rows[j - 1][col];
                    require(target == 1 ? at >= prev : at <= prev, "Reversed part " + PARTS[i]);
                    if (at > .3f && at < .7f) middle = true;
                    if (at == target && reached < 0) reached = Math.round(rows[j][0]);
                }
                require(middle && Math.abs(reached - TRAVEL_MS[i]) < TRAVEL_MS[i] * .15 + 60,
                        name + " travel for part " + PARTS[i] + " took " + reached + " ms");
                elapsed.put(reached);
            }
            return elapsed;
        }
    }

    private void require(boolean ok, String detail) {
        if (!ok) throw new AssertionError(trim + " " + detail);
    }
}
