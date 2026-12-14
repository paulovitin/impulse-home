package com.havalh6.viewer;

import android.app.Instrumentation;
import android.graphics.Point;
import android.opengl.Matrix;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.TextureView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/** Checks the displayed Focus camera against the WebView pose and the bundled GLB. */
final class NativeOrbitCameraCheck {
    private static final String SLOT = "__orbit_check_focus";
    private static final String LEGACY_FOCUS = "{\"f\":-0.4005,\"r\":0.4161,\"y\":0.2214,"
            + "\"tf\":0,\"tr\":0,\"ty\":0,\"px\":-0.123,\"py\":0.1168,\"viewShift\":0}";
    private static final double FOCUS_RADIUS = Math.hypot(Math.hypot(.4005,.4161),.2214);
    private static final double FOCUS_AZIMUTH = Math.toDegrees(Math.atan2(.4161,-.4005));
    private static final double FOCUS_ELEVATION = Math.toDegrees(Math.atan2(.2214,Math.hypot(.4005,.4161)));
    private final Instrumentation runner;
    private final NativeHome home;
    private final NativeSceneView scene;

    private NativeOrbitCameraCheck(Instrumentation runner, NativeHome home) {
        this.runner = runner;
        this.home = home;
        scene = home.scene;
    }

    static void verify(Instrumentation runner, NativeHome home) throws Exception {
        new NativeOrbitCameraCheck(runner, home).run();
    }

    private void run() throws Exception {
        Point screen = new Point();
        runner.runOnMainSync(() -> {
            home.activity.getWindowManager().getDefaultDisplay().getRealSize(screen);
            check(screen.x == 1920 && screen.y == 720,"Expected the 1920 × 720 preview");
            check("Focus".equalsIgnoreCase(home.desktop.store.active().name)
                    && "car".equals(home.desktop.centerFill()),"Expected Focus with its solid 3D background");
            check("phev34".equals(home.trim()) && home.interactive(),"Expected the ready PHEV34");
            check(scene.getWidth() == 1920 && home.desktop.carGapBounds().width() == scene.getWidth(),
                    "Expected the empty Focus layout at the full panel width");
        });
        double longest = longestBodyDimension();
        boolean orbit = home.flag("camOrbitEnabled",false);
        boolean cycle = home.flag("camCycleEnabled",false);
        boolean event = home.flag("camEventEnabled",false);
        String initial = startingPose();
        boolean verified = false;
        try {
            runner.runOnMainSync(() -> {
                scene.setOrbit(false);
                scene.setCameraCycle(false);
                scene.setEventCamera(false);
                scene.setCameraPreset("front");
            });
            NativeSceneCameraPose front = await(pose -> angleDifference(pose.azimuth,0) < .05,
                    "Front camera did not reach the display");
            runner.runOnMainSync(() -> {
                scene.setCameraSlot(SLOT,LEGACY_FOCUS);
                scene.setCameraPreset(SLOT);
            });
            NativeSceneCameraPose focus = await(pose -> angleDifference(pose.azimuth,FOCUS_AZIMUTH) < .05,
                    "Imported Focus camera did not reach the display");
            // Confirm the pose across several reads after the flight lands.
            for (int i = 0; i < 3; i++) {
                SystemClock.sleep(70);
                NativeSceneCameraPose sample = displayed();
                assertFocus(sample,longest,front.frameFov);
                check(sample.frameOrthographic == front.frameOrthographic,"Preset changed the projection type");
                focus = sample;
            }
            final String savedFocus = focus.encode();
            verifyHotspotPress();
            verifyPinchRelease(focus);
            verifySaveBetweenTextureUpdates();

            AtomicBoolean restored = new AtomicBoolean();
            runner.runOnMainSync(() -> scene.restorePose(savedFocus,() -> restored.set(true)));
            NativeSceneCameraPose beforeOrbit = await(pose -> restored.get(),
                    "Restored Focus did not latch on the TextureView");
            assertFocus(beforeOrbit,longest,front.frameFov);
            near(focus.frameDistance,beforeOrbit.frameDistance,longest*.0001,"restored physical radius");
            check(beforeOrbit.frameOrthographic == focus.frameOrthographic,"Restore changed the projection type");

            runner.runOnMainSync(() -> scene.setOrbit(true));
            double[] travel = {0};
            int[] movingSamples = {0};
            double[] prior = {beforeOrbit.azimuth};
            NativeSceneCameraPose end = await(pose -> {
                near(beforeOrbit.frameDistance,pose.frameDistance,longest*.0001,"continuous orbit radius");
                near(beforeOrbit.frameFov,pose.frameFov,.001,"continuous orbit FOV");
                near(beforeOrbit.frameX,pose.frameX,.001,"continuous orbit horizontal film shift");
                near(beforeOrbit.frameY,pose.frameY,.001,"continuous orbit vertical film shift");
                check(pose.frameOrthographic == beforeOrbit.frameOrthographic,"Orbit changed the projection type");
                double delta = Math.IEEEremainder(pose.azimuth - prior[0],360);
                if (Math.abs(delta) > .001) {
                    check(delta < 0,"Orbit reversed during the sample window");
                    travel[0] -= delta;
                    movingSamples[0]++;
                    prior[0] = pose.azimuth;
                }
                return movingSamples[0] >= 5 && travel[0] > 2;
            },"Restored camera did not orbit through five displayed positions and two degrees");
            Log.i("H6Native","Focus orbit: GLB "+longest+", film "+focus.frameX+","+focus.frameY
                    +", azimuth "+focus.azimuth+" → "+end.azimuth+", radius "+end.frameDistance
                    +", FOV "+end.frameFov+", moving samples "+movingSamples[0]);
            verifyOrbitTouch(end,false);
            verifyRestoreWithoutCallback(savedFocus);
            verifyWelcomeTouch();
            verifyReload(savedFocus);
            verifyCancelledPreview();
            verified = true;
        } finally {
            AtomicBoolean reset = new AtomicBoolean();
            Runnable restoreFlags = () -> {
                scene.setOrbit(orbit);
                scene.setCameraCycle(cycle);
                scene.setEventCamera(event);
                reset.set(true);
            };
            runner.runOnMainSync(() -> {
                scene.setOrbit(false);
                scene.cancelRestore();
                scene.setCameraSlot(SLOT,null);
                scene.restorePose(initial,restoreFlags);
            });
            long cleanupDeadline = SystemClock.uptimeMillis()+5000;
            while (!reset.get() && SystemClock.uptimeMillis() < cleanupDeadline) SystemClock.sleep(40);
            if (!reset.get()) {
                runner.runOnMainSync(() -> {
                    scene.cancelRestore();
                    restoreFlags.run();
                });
                if (verified) throw new AssertionError("The starting camera did not restore after the check");
            }
        }
    }

    private void verifyHotspotPress() {
        runner.runOnMainSync(() -> {
            scene.showHotspots(false);
            long down = SystemClock.uptimeMillis();
            fingers(down,MotionEvent.ACTION_DOWN,2,2);
            check(scene.hotspotsVisible(),"Orbit press did not reveal markers");
            fingers(down,MotionEvent.ACTION_UP,2,2);
            check(scene.hotspotsVisible(),"First empty tap dismissed the markers it revealed");
        });
        SystemClock.sleep(320);
        Point target = new Point();
        runner.runOnMainSync(() -> {
            // The input comes from the displayed body, away from any projected button.
            android.graphics.Bitmap frame = scene.captureFrame();
            check(frame != null,"No image to choose the body tap");
            try {
                android.graphics.PointF marker = new android.graphics.PointF();
                for (int y=frame.getHeight()/2;y>0;y-=12) {
                    scan: for (int x=frame.getWidth()/5;x<frame.getWidth()*4/5;x+=16) {
                        if ((frame.getPixel(x,y)>>>24)<245) continue;
                        int px = x * scene.getWidth() / frame.getWidth();
                        int py = y * scene.getHeight() / frame.getHeight();
                        for (int id : new int[]{NativeSceneState.WINDOWS, NativeSceneState.ROOF,
                                NativeSceneState.TRUNK, NativeSceneState.XRAY}) {
                            if (scene.hotspotPosition(id,marker) && Math.hypot(px-marker.x,py-marker.y)<60) continue scan;
                        }
                        target.set(px,py);
                        return;
                    }
                }
            } finally { frame.recycle(); }
        });
        check(target.x>0, "No unobstructed body pixel");
        try {
            checkBodyTap(target.x,target.y,true);
            checkBodyTap(2,2,false);
            runner.runOnMainSync(() -> {
                long down = SystemClock.uptimeMillis();
                fingers(down,MotionEvent.ACTION_DOWN,2,2);
                fingers(down,MotionEvent.ACTION_POINTER_DOWN | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,2,90);
                fingers(down,MotionEvent.ACTION_CANCEL,2,2,90);
                check(scene.hotspotsVisible(),"Cancelled pinch was interpreted as a tap");
            });
            checkBodyTap(2,2,false);
        } finally {
            runner.runOnMainSync(() -> scene.showHotspots(false));
        }
    }

    private void checkBodyTap(int x,int y,boolean hit) {
        AtomicBoolean pending = new AtomicBoolean();
        AtomicBoolean visible = new AtomicBoolean();
        runner.runOnMainSync(() -> {
            long down = SystemClock.uptimeMillis();
            fingers(down,MotionEvent.ACTION_DOWN,y,x);
            fingers(down,MotionEvent.ACTION_UP,y,x);
            pending.set(scene.bodyTapPending());
        });
        check(pending.get(), "Tap did not enter picking at "+x+","+y);
        long until = SystemClock.uptimeMillis()+2800;
        while (pending.get() && SystemClock.uptimeMillis()<until) {
            SystemClock.sleep(20);
            runner.runOnMainSync(() -> {
                pending.set(scene.bodyTapPending());
                visible.set(scene.hotspotsVisible());
            });
        }
        check(!pending.get() && visible.get()==hit,"Unexpected body hit at "+x+","+y+" expected "+hit);
    }

    private void verifyPinchRelease(NativeSceneCameraPose start) {
        float x = scene.getWidth() * start.frameX;
        float y = scene.getHeight() * start.frameY;
        int second = 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        int third = 2 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        long down = SystemClock.uptimeMillis();
        boolean released = false;
        try {
            runner.runOnMainSync(() -> {
                fingers(down,MotionEvent.ACTION_DOWN,y,x-60);
                fingers(down,MotionEvent.ACTION_POINTER_DOWN | second,y,x-60,x+60);
                fingers(down,MotionEvent.ACTION_MOVE,y,x-90,x+90);
            });
            double first = start.frameDistance * 2.0 / 3;
            awaitPinch(start,first,"First two-finger spread");
            runner.runOnMainSync(() -> {
                fingers(down,MotionEvent.ACTION_POINTER_UP | second,y,x-90,x+90);
                // The remaining finger travels 144 px. Treating this as a new
                // rotation would request 72 degrees of yaw on the preview.
                fingers(down,MotionEvent.ACTION_MOVE,y,x+54);
                // A new second contact restarts the pinch with a fresh baseline.
                fingers(down,MotionEvent.ACTION_POINTER_DOWN | second,y,x+54,x+174);
                fingers(down,MotionEvent.ACTION_MOVE,y,x+39,x+189);
            });
            double secondRadius = first * .8;
            awaitPinch(start,secondRadius,"Pinch after trailing finger");
            runner.runOnMainSync(() -> {
                fingers(down,MotionEvent.ACTION_POINTER_DOWN | third,y,x+39,x+189,x-100);
                // Both movements must be ignored, even after the third finger lifts.
                fingers(down,MotionEvent.ACTION_MOVE,y,x+14,x+214,x-100);
                fingers(down,MotionEvent.ACTION_POINTER_UP | third,y,x+14,x+214,x-100);
                fingers(down,MotionEvent.ACTION_MOVE,y,x-11,x+239);
                fingers(down,MotionEvent.ACTION_POINTER_UP | second,y,x-11,x+239);
                fingers(down,MotionEvent.ACTION_UP,y,x-11);
            });
            released = true;
            // A distinct displayed yaw proves the third-finger events have been
            // processed. Reading an unchanged cached radius alone could pass early.
            float pull = scene.getHeight() / 10f;
            runner.runOnMainSync(() -> {
                long next = SystemClock.uptimeMillis();
                fingers(next,MotionEvent.ACTION_DOWN,y,x);
                fingers(next,MotionEvent.ACTION_MOVE,y,x-pull);
                fingers(next,MotionEvent.ACTION_UP,y,x-pull);
                scene.showHotspots(false);
            });
            await(pose -> {
                near(secondRadius,pose.frameDistance,.003,"Third finger changed the zoom");
                checkPinchFrame(start,pose);
                return angleDifference(pose.azimuth,start.azimuth+36) < .08;
            },"New one-finger orbit did not reach 36 degrees",true);
        } finally {
            if (!released) runner.runOnMainSync(() -> fingers(down,MotionEvent.ACTION_CANCEL,y,x));
            runner.runOnMainSync(() -> scene.showHotspots(false));
        }
    }

    private void awaitPinch(NativeSceneCameraPose start,double radius,String label) {
        await(pose -> {
            checkPinchFrame(start,pose);
            near(0,angleDifference(start.azimuth,pose.azimuth),.03,label+" yaw");
            return Math.abs(pose.frameDistance-radius) < .003;
        },label+" did not reach radius "+radius,true);
    }

    private static void checkPinchFrame(NativeSceneCameraPose start,NativeSceneCameraPose pose) {
        near(start.elevation,pose.elevation,.03,"Pinch pitch");
        near(start.frameX,pose.frameX,.001,"Pinch horizontal shift");
        near(start.frameY,pose.frameY,.001,"Pinch vertical shift");
        near(start.frameFov,pose.frameFov,.001,"Pinch FOV");
        check(start.frameOrthographic == pose.frameOrthographic,"Pinch changed the projection");
    }

    private void fingers(long down,int action,float y,float... xs) {
        MotionEvent.PointerProperties[] ids = new MotionEvent.PointerProperties[xs.length];
        MotionEvent.PointerCoords[] points = new MotionEvent.PointerCoords[xs.length];
        for (int i=0;i<xs.length;i++) {
            ids[i] = new MotionEvent.PointerProperties();
            ids[i].id = i;
            ids[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            points[i] = new MotionEvent.PointerCoords();
            points[i].x = xs[i];
            points[i].y = y;
            points[i].pressure = 1;
        }
        MotionEvent input = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,xs.length,
                ids,points,0,0,1,1,0,0,InputDevice.SOURCE_TOUCHSCREEN,0);
        try {
            check(scene.onTouchEvent(input),"Scene refused touch action "+action);
        } finally {
            input.recycle();
        }
    }

    private void verifyWelcomeTouch() {
        // Mount the first-run panel without clearing completion flags or changing the vehicle.
        runner.runOnMainSync(() -> {
            home.showWelcome();
            scene.setOrbit(true,true);
        });
        try {
            NativeSceneCameraPose moving = await(pose -> angleDifference(pose.azimuth,0)>3,
                    "Welcome orbit did not start");
            verifyOrbitTouch(moving,true);
            runner.runOnMainSync(() -> {
                check(home.showing("welcome") && !home.desktop.isPaging(),"Preview gesture left setup");
                check(!scene.hotspotControlsVisible(),"Preview drag opened dashboard controls");
            });
        } finally {
            runner.runOnMainSync(() -> {
                scene.setOrbit(false);
                home.closePopup();
            });
        }
    }

    private void verifyOrbitTouch(NativeSceneCameraPose beforeTouch, boolean welcome) {
        float x = scene.getWidth() * (welcome ? .74f : beforeTouch.frameX);
        float y = scene.getHeight() * beforeTouch.frameY;
        long downTime = SystemClock.uptimeMillis();
        runner.runOnMainSync(() -> touch(welcome,downTime,MotionEvent.ACTION_DOWN,x,y));
        boolean lifted = false;
        try {
            // Let already submitted frames latch before sampling the held camera.
            SystemClock.sleep(180);
            NativeSceneCameraPose atPress = displayed();
            check(atPress != null,"Missing pose while the pointer is down");
            SystemClock.sleep(310);
            NativeSceneCameraPose held = displayed();
            check(held != null,"Missing held orbit pose");
            near(0,angleDifference(held.azimuth,atPress.azimuth),.06,"orbit while holding a stationary pointer");
            near(beforeTouch.frameDistance,held.frameDistance,.002,"held orbit radius");

            float pull = scene.getHeight() / 16f;
            runner.runOnMainSync(() -> {
                touch(welcome,downTime,MotionEvent.ACTION_MOVE,x,y + pull);
                touch(welcome,downTime,MotionEvent.ACTION_UP,x,y + pull);
            });
            lifted = true;
            // A vertical drag contributes no yaw. A change in yaw while pitch
            // is still settling proves auto-rotation resumed on pointer up.
            await(pose -> {
                near(held.frameDistance,pose.frameDistance,.002,"drag and orbit sharing a fixed radius");
                double yaw = Math.IEEEremainder(pose.azimuth - held.azimuth,360);
                return yaw < -.1 && pose.elevation > held.elevation + 1
                        && pose.elevation < held.elevation + 22.5f - .3f;
            },"Orbit did not resume while the released vertical drag was settling");
        } finally {
            if (!lifted) runner.runOnMainSync(() -> touch(welcome,downTime,MotionEvent.ACTION_CANCEL,x,y));
            runner.runOnMainSync(() -> {
                scene.setOrbit(false);
                scene.showHotspots(false);
            });
        }
    }

    /** Simulate API 28 latching the final buffer after the last texture notification. */
    private void verifySaveBetweenTextureUpdates() {
        AtomicBoolean savedFront = new AtomicBoolean();
        runner.runOnMainSync(() -> {
            TextureView texture = (TextureView) scene.getChildAt(0);
            check(texture.getSurfaceTextureListener() == scene, "Unexpected scene listener");
            texture.setSurfaceTextureListener(null);
            scene.setCameraPreset("front");
        });
        try {
            long end = SystemClock.uptimeMillis() + 5000;
            while (!savedFront.get() && SystemClock.uptimeMillis() < end) {
                SystemClock.sleep(50);
                runner.runOnMainSync(() -> {
                    JSONObject camera = home.displayedCamera();
                    if (camera == null) return;
                    NativeSceneCameraPose pose = NativeSceneCameraPose.decode(camera.optString("nativePose"));
                    savedFront.set(pose != null && angleDifference(pose.azimuth,0) < .05);
                });
            }
            check(savedFront.get(), "Saving the visible camera kept the old Focus pose after the front view latched");
        } finally {
            runner.runOnMainSync(() -> ((TextureView) scene.getChildAt(0)).setSurfaceTextureListener(scene));
        }
    }

    private void awaitModel() {
        AtomicBoolean ready = new AtomicBoolean();
        long deadline = SystemClock.uptimeMillis()+12000;
        while (!ready.get() && SystemClock.uptimeMillis()<deadline) {
            runner.runOnMainSync(() -> ready.set(home.interactive()));
            if (!ready.get()) SystemClock.sleep(50);
        }
        check(ready.get(),"Reload did not complete");
    }

    private void verifyReload(String savedFocus) {
        // Keep the old surface attached but stop submissions. Reuse the same body
        // and wheels so no asynchronous asset load can hide the callback boundary.
        AtomicBoolean restored = new AtomicBoolean();
        try {
            runner.runOnMainSync(() -> {
                scene.onPause();
                home.loadTrim(home.trim());
            });
            awaitModel();
            runner.runOnMainSync(() -> {
                check(scene.lastFramePose()==null,"Previous pose survived model readiness");
                check(scene.displayedFramePose()==null,"Outgoing buffer still has a valid timestamp");
                android.graphics.Bitmap old = scene.captureFrame();
                if (old!=null) old.recycle();
                check(old==null,"Outgoing frame can be cached for the incoming model");
                scene.onResume();
            });
            await(pose -> true,"Reusing the body did not produce a new complete frame");
            runner.runOnMainSync(() -> {
                scene.onPause();
                home.loadTrim(home.trim());
                scene.restorePose(savedFocus,() -> restored.set(true));
            });
            awaitModel();
            check(!restored.get(),"Restore completed before presentation");
        } finally {
            runner.runOnMainSync(scene::onResume);
        }
        await(pose -> restored.get() && angleDifference(pose.azimuth,FOCUS_AZIMUTH)<.05,
                "Reload lost the pending restore or its first displayed frame");
    }

    private void verifyCancelledPreview() {
        runner.runOnMainSync(() -> {
            android.graphics.Bitmap image = scene.captureFrame();
            check(image!=null,"Missing vehicle image for preview cancellation");
            JSONObject options = home.desktop.store.options;
            Object saved = options.opt("camOrbitEnabled");
            try {
                NativeDesktopStore.put(options,"camOrbitEnabled",true);
                scene.setOrbit(false);
                home.mountPreview(new NativeResumeCache.Entry(image,NativeSceneCameraPose.decode(scene.lastFramePose())),
                        () -> { throw new AssertionError("Cancelled preview completed"); });
                home.loadTrim(home.trim());
            } finally {
                NativeDesktopStore.put(options,"camOrbitEnabled",saved);
            }
        });
        awaitModel();
        NativeSceneCameraPose start = await(pose -> true,"Missing frame after preview cancellation");
        await(pose -> Math.IEEEremainder(pose.azimuth-start.azimuth,360)<-.5,
                "Cancelling the preview left automatic orbit disabled");
    }

    private void verifyRestoreWithoutCallback(String savedFocus) {
        runner.runOnMainSync(() -> scene.restorePose(savedFocus,null));
        await(pose -> angleDifference(pose.azimuth,FOCUS_AZIMUTH) < .01,
                "Callback-free restore did not display Focus");
        runner.waitForIdleSync();
        runner.runOnMainSync(() -> scene.setCameraPreset("front"));
        await(pose -> angleDifference(pose.azimuth,0) < .05,
                "Callback-free restore still blocked the next camera command");
    }

    private void touch(boolean welcome,long downTime,int action,float x,float y) {
        MotionEvent input = MotionEvent.obtain(downTime,SystemClock.uptimeMillis(),action,x,y,0);
        try {
            check(welcome ? home.dispatchTouchEvent(input) : scene.onTouchEvent(input),
                    "The visible scene did not accept an orbit touch");
        } finally {
            input.recycle();
        }
    }

    private NativeSceneCameraPose displayed() {
        AtomicReference<NativeSceneCameraPose> frame = new AtomicReference<>();
        runner.runOnMainSync(() -> frame.set(NativeSceneCameraPose.decode(scene.lastFramePose())));
        return frame.get();
    }

    private String startingPose() {
        AtomicReference<String> visible = new AtomicReference<>();
        long deadline = SystemClock.uptimeMillis()+5000;
        while (SystemClock.uptimeMillis() < deadline) {
            runner.runOnMainSync(() -> {
                if (home.displayedCamera() != null && !scene.xrayChanging()) visible.set(scene.lastFramePose());
            });
            if (NativeSceneCameraPose.decode(visible.get()) != null) return visible.get();
            SystemClock.sleep(55);
        }
        throw new AssertionError("The starting camera was not visible after startup");
    }

    private NativeSceneCameraPose await(Predicate<NativeSceneCameraPose> condition,String label) {
        return await(condition,label,false);
    }

    private NativeSceneCameraPose await(Predicate<NativeSceneCameraPose> condition,String label,
            boolean sampleTexture) {
        long deadline = SystemClock.uptimeMillis()+5000;
        NativeSceneCameraPose last = null;
        while (SystemClock.uptimeMillis() < deadline) {
            if (sampleTexture) {
                // API 28 can latch the only pinch frame after its last texture callback.
                AtomicReference<String> pose = new AtomicReference<>();
                runner.runOnMainSync(() -> pose.set(scene.displayedFramePose()));
                last = NativeSceneCameraPose.decode(pose.get());
            } else last = displayed();
            if (last != null && last.hasFrame() && condition.test(last)) return last;
            SystemClock.sleep(55);
        }
        throw new AssertionError(label+" (last pose "+(last == null ? "none" : last.encode())+")");
    }

    private static void assertFocus(NativeSceneCameraPose pose,double longest,float fov) {
        check(pose != null && pose.hasFrame(),"Missing displayed Focus pose");
        double defaultHalfFov = Math.PI / 12;
        double legacyFit = longest * .60 * 1.28 / Math.sin(defaultHalfFov);
        double distance = legacyFit*FOCUS_RADIUS*Math.tan(defaultHalfFov)/Math.tan(Math.toRadians(fov*.5));
        near(0,angleDifference(pose.azimuth,FOCUS_AZIMUTH),.05,"Focus azimuth");
        near(FOCUS_ELEVATION,pose.elevation,.05,"Focus elevation");
        near(.623,pose.frameX,.0015,"Focus horizontal film shift");
        near(.3832,pose.frameY,.0015,"Focus vertical film shift");
        near(fov,pose.frameFov,.001,"Focus FOV");
        near(distance,pose.frameDistance,longest*.006,"Focus physical radius");
    }

    private static double angleDifference(double actual,double expected) {
        return Math.abs(Math.IEEEremainder(actual-expected,360));
    }

    /** Read POSITION ranges and node transforms instead of sharing the renderer's fit helper. */
    private double longestBodyDimension() throws Exception {
        JSONObject gltf;
        try (DataInputStream in = new DataInputStream(runner.getTargetContext().getAssets()
                .open("www/assets/haval-h6-hev-lite.glb"))) {
            check(in.readInt()==0x676c5446 && Integer.reverseBytes(in.readInt())==2,"Expected a glTF 2 GLB");
            int length = Integer.reverseBytes(in.readInt());
            int chunkLength = Integer.reverseBytes(in.readInt());
            check(chunkLength > 0 && chunkLength <= length - 20 && in.readInt()==0x4a534f4e,
                    "Invalid GLB JSON chunk");
            byte[] json = new byte[chunkLength];
            in.readFully(json);
            gltf = new JSONObject(new String(json,StandardCharsets.UTF_8));
        }
        Range bounds = new Range();
        float[] identity = new float[16];
        Matrix.setIdentityM(identity,0);
        JSONArray roots = gltf.getJSONArray("scenes").getJSONObject(gltf.optInt("scene",0)).getJSONArray("nodes");
        for (int i = 0; i < roots.length(); i++) include(gltf,roots.getInt(i),identity,bounds);
        double longest = 0;
        for (int axis = 0; axis < 3; axis++) longest = Math.max(longest,bounds.high[axis]-bounds.low[axis]);
        check(Double.isFinite(longest) && longest > 0,"Could not measure the body from the GLB");
        return longest;
    }

    private static void include(JSONObject gltf,int index,float[] parent,Range bounds) throws Exception {
        JSONObject node = gltf.getJSONArray("nodes").getJSONObject(index);
        float[] world = new float[16];
        Matrix.multiplyMM(world,0,parent,0,nodeTransform(node),0);
        int mesh = node.optInt("mesh",-1);
        // This HEV/PHEV34 asset contains one large non-vehicle mesh named Floor.
        if (mesh >= 0 && !"floor".equalsIgnoreCase(node.optString("name"))) {
            Range local = new Range();
            JSONArray primitives = gltf.getJSONArray("meshes").getJSONObject(mesh).getJSONArray("primitives");
            for (int i = 0; i < primitives.length(); i++) {
                int position = primitives.getJSONObject(i).getJSONObject("attributes").getInt("POSITION");
                JSONObject accessor = gltf.getJSONArray("accessors").getJSONObject(position);
                JSONArray low = accessor.getJSONArray("min"), high = accessor.getJSONArray("max");
                for (int axis = 0; axis < 3; axis++) local.include(axis,low.getDouble(axis),high.getDouble(axis));
            }
            for (int corner = 0; corner < 8; corner++) {
                double x = (corner&1)==0 ? local.low[0] : local.high[0];
                double y = (corner&2)==0 ? local.low[1] : local.high[1];
                double z = (corner&4)==0 ? local.low[2] : local.high[2];
                for (int axis = 0; axis < 3; axis++) {
                    double point = world[axis]*x+world[axis+4]*y+world[axis+8]*z+world[axis+12];
                    bounds.include(axis,point,point);
                }
            }
        }
        JSONArray children = node.optJSONArray("children");
        if (children != null) for (int i = 0; i < children.length(); i++) {
            include(gltf,children.getInt(i),world,bounds);
        }
    }

    private static float[] nodeTransform(JSONObject node) throws Exception {
        float[] local = new float[16];
        JSONArray matrix = node.optJSONArray("matrix");
        if (matrix != null) {
            for (int i = 0; i < local.length; i++) local[i] = (float) matrix.getDouble(i);
            return local;
        }
        Matrix.setIdentityM(local,0);
        JSONArray translation = node.optJSONArray("translation");
        if (translation != null) Matrix.translateM(local,0,(float) translation.getDouble(0),
                (float) translation.getDouble(1),(float) translation.getDouble(2));
        JSONArray rotation = node.optJSONArray("rotation");
        if (rotation != null) {
            float x = (float) rotation.getDouble(0), y = (float) rotation.getDouble(1), z = (float) rotation.getDouble(2);
            double sin = Math.hypot(Math.hypot(x,y),z);
            if (sin > 1e-8) {
                float degrees = (float) Math.toDegrees(2*Math.atan2(sin,rotation.getDouble(3)));
                Matrix.rotateM(local,0,degrees,x,y,z);
            }
        }
        JSONArray scale = node.optJSONArray("scale");
        if (scale != null) Matrix.scaleM(local,0,(float) scale.getDouble(0),(float) scale.getDouble(1),
                (float) scale.getDouble(2));
        return local;
    }

    private static final class Range {
        final double[] low = new double[3], high = new double[3];

        Range() {
            Arrays.fill(low,Double.POSITIVE_INFINITY);
            Arrays.fill(high,Double.NEGATIVE_INFINITY);
        }

        void include(int axis,double min,double max) {
            low[axis] = Math.min(low[axis],min);
            high[axis] = Math.max(high[axis],max);
        }
    }

    private static void near(double expected,double actual,double tolerance,String label) {
        check(Math.abs(expected-actual) <= tolerance,label+": expected "+expected+", got "+actual);
    }

    private static void check(boolean condition,String message) {
        if (!condition) throw new AssertionError(message);
    }
}
