package com.havalh6.viewer;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs only in a side-by-side test install. No broadcast or exported measurement endpoint. */
public final class NativeBenchmark extends Instrumentation {
    private static final String[] SCENARIOS = {"idle","orbit","drive","xray","power","panels","pages"};
    private static final String[] CARDS = {"climate",null,"consumption",null,"driving",null,"range",null,"power",null};
    private static final int[] DESKTOPS = {2,1,0,1};
    private final Handler main = new Handler(Looper.getMainLooper());
    private NativeHome home;
    private MainActivity activity;
    private Bundle options;
    private int duration;
    private String pkg;
    private int step;

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        options = arguments == null ? new Bundle() : arguments;
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            pkg = getTargetContext().getPackageName();
            check(pkg.equals("com.havalh6.viewer.nativepreview"),"Use -PnativePreview");
            if ("persistence".equals(options.getString("scenarios"))) {
                NativeTripPersistenceCheck.verify(getTargetContext(), report);
                report.putString("result","PASS");
                result = Activity.RESULT_OK;
                return;
            }
            int repeats = Math.min(10,Math.max(1,Integer.parseInt(options.getString("runs","3"))));
            duration = Math.max(2500,Math.min(60000,Integer.parseInt(options.getString("ms","10000"))));
            Intent start = new Intent(getTargetContext(),MainActivity.class);
            start.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            String mode = options.getString("scenarios", "");
            boolean directGt = "bodyframes".equals(mode) || "gtwheels".equals(mode) || "tyres".equals(mode);
            if (directGt)
                NativeGtWheelCheck.launch(this, () -> launchPreview(start), () -> home);
            else launchPreview(start);
            check(home != null && "1".equals(home.read("app.viewer.demo")),"Use the emulator in DEMO");
            // A wallpaper-only desktop deliberately stops 3D rendering. Enter Focus before
            // waiting for frames so repeated runs also work after a desktop swipe.
            runOnMainSync(() -> {
                if ("appsOnly".equals(home.desktop.activeShellMode())) home.launcher.setShellMode("appCar");
                if (home.desktop.currentIndex()!=1) home.desktop.switchDesktop(1);
            });
            boolean ready = false;
            for (int i=0;i<300 && !ready;i++) {
                SystemClock.sleep(100);
                AtomicBoolean done = new AtomicBoolean();
                runOnMainSync(() -> {
                    if (home.showing("welcome")) home.finishSetup();
                    // A startup submission may be empty, or still queued behind the
                    // intro. Only a latched, complete model can supply the initial pose.
                    done.set(home.interactive() && home.scene.getRenderedFrameCount()>0
                            && (!directGt || home.scene.displayedFramePose()!=null));
                });
                ready = done.get();
            }
            if (!ready && directGt) throw missingFrame("GT startup");
            check(ready,"Model or dashboard did not load");
            // The dedicated test preview may have been interrupted while X-ray
            // was enabled. Body markers and the idle control require opaque mode.
            String requested = options.getString("scenarios",String.join(",",SCENARIOS));
            runOnMainSync(() -> {
                // The modal permission dialog is tested separately. Keep scripted
                // gestures on the dashboard without granting any system access.
                if (!requested.equals("permissions")) home.deferPermissions(3_600_000L);
                home.desktop.setXray(false);
            });
            SystemClock.sleep(5900);
            checkFocus();
            if (requested.equals("catalog") || requested.equals("smoke") || requested.equals("textures"))
                checkTextureProviders();
            if (requested.equals("smoke")) {
                smoke();
                checkTextureProviders();
            } else if (requested.equals("textures")) {
                check(home.scene.getRenderedFrameCount() > 0,"Missing textured model");
            } else if (requested.equals("portref")) {
                NativeCatalogSnapshots.capture(this, activity, home);
            } else if (requested.equals("transitions")) {
                checkTransitions();
            } else if (requested.equals("desktopswipe")) {
                NativeDesktopTransitionCheck.verify(this, activity, home);
            } else if (requested.equals("popupframes")) {
                checkPopupFrames();
            } else if (requested.equals("navigation")) {
                NativePanelNavigationCheck.verify(this, home);
            } else if (requested.equals("desktopcamera")) {
                NativeDesktopCameraCheck.verify(this, home);
            } else if (requested.equals("orbitcamera")) {
                NativeOrbitCameraCheck.verify(this, home);
            } else if (requested.equals("energypopup")) {
                NativeEnergyPopupCheck.verify(this, home);
            } else if (requested.equals("mediawidget")) {
                NativeMediaWidgetCheck.verify(this, activity);
            } else if (requested.equals("mediasession")) {
                NativeMediaSessionCheck.verify(this, activity, home);
            } else if (requested.equals("projectionmedia")) {
                NativeMediaProjectionCheck.verify(this);
                NativeMediaProjectionBinderCheck.verify(this);
            } else if (requested.equals("thumbnails")) {
                checkCameraTiles();
                checkCameraSelection();
                checkModelTabs();
            } else if (requested.equals("hotspots")) {
                checkCameraShortcut();
                checkHotspots();
            } else if (requested.equals("engine")) {
                checkEngineShortcut();
                // Exercise the outgoing bitmap while new camera frames are being latched.
                runOnMainSync(() -> home.scene.setOrbit(true));
                try {
                    checkEngineShortcut();
                } finally {
                    runOnMainSync(() -> home.scene.setOrbit(false));
                }
            } else if (requested.equals("driving")) {
                runOnMainSync(() -> {
                    NativePanelDrivingCheck.verify(home.getContext());
                    NativeDrivingWidgetCheck.verify(home);
                });
                checkDriving();
            } else if (requested.equals("commands")) {
                android.os.Bundle payload = new android.os.Bundle();
                runOnMainSync(() -> payload.putString("commands", NativeCommandSurfaceCheck.verify(home.getContext())));
                sendStatus(1, payload);
            } else if (requested.equals("status")) {
                checkStatusArt();
            } else if (requested.equals("statusconsole")) {
                NativePanelStatusConsoleCheck.verify(this, home);
                NativePanelStatusConsoleCheck.verifyFeedTimeout(this, home);
            } else if (requested.equals("statusdemo")) {
                NativePanelStatusConsoleCheck.verifyDemoClock(this, home);
            } else if (requested.equals("statuswidget")) {
                NativePanelStatusWidgetCheck.verify(this, home);
            } else if (requested.equals("openings")) {
                checkOpenings();
                checkSimulationTargets();
            } else if (requested.equals("openingtiming")) {
                NativeOpeningTimingCheck.verify(this,home);
            } else if (requested.equals("lighting")) {
                checkLightControls();
                new NativeSceneLightingCheck(this,home,options).verify();
            } else if (requested.equals("openingmotion")) {
                new NativeOpeningMotionCheck(this,home,"true".equals(options.getString("snapshots"))).verify();
            } else if (requested.equals("bodyframes")) {
                NativeBodyFrameCheck.verify(this, home);
            } else if (requested.equals("gtwheels")) {
                NativeGtWheelCheck.verify(this, home);
            } else if (requested.equals("motionpath")) {
                new NativeMotionPathCheck(this,home,"true".equals(options.getString("snapshots"))).verify();
            } else if (requested.equals("gthatch")) {
                checkGtHatch();
            } else if (requested.equals("powerart")) {
                checkPowerArt();
            } else if (requested.equals("powerwidgets")) {
                NativePanelPowerCheck.verify(this, home);
            } else if (requested.equals("power3d")) {
                checkPowertrain();
            } else if (requested.equals("powerpacks")) {
                NativePowerPacksCheck.run(this, home, "true".equals(options.getString("snapshots")));
            } else if (requested.equals("cadence")) {
                checkFrameCadence();
            } else if (requested.equals("fog")) {
                checkFogSelection();
            } else if (requested.equals("appearance")) {
                checkAppearance();
            } else if (requested.equals("wind")) {
                NativeWindCheck.verify(this,activity,home);
            } else if (requested.equals("wallpaper")) {
                NativeWallpaperCheck.verify(this,activity,home);
            } else if (requested.equals("editorgallery")) {
                NativeEditorGalleryCheck.verify(this,activity,home);
            } else if (requested.equals("damping")) {
                checkDamping();
            } else if (requested.equals("eventorbit")) {
                checkEventOrbit();
            } else if (requested.equals("rimmotion")) {
                checkRimMotion();
            } else if (requested.equals("trimswap")) {
                NativeTrimCancellationCheck.verify(this, home);
                checkTrimSwaps(repeats);
            } else if (requested.equals("climate")) {
                NativeClimateCheck.verify(this,home);
                checkClimateWidth();
            } else if (requested.equals("range")) {
                NativePanelRangeCheck.verify(this,home);
                checkAlternateRange();
            } else if (requested.equals("rangewidget")) {
                NativePanelRangeWidgetCheck.verify(this, home);
            } else if (requested.equals("trips")) {
                NativeTripManagerCheck.verify(this, activity, home);
            } else if (requested.equals("player")) {
                NativePlayerPanelCheck.verify(this, activity, home);
            } else if (requested.equals("lamps")) {
                checkFrontLamps();
            } else if (requested.equals("streak")) {
                NativeLampStreakCheck.verify(this,home);
            } else if (requested.equals("streaktrims")) {
                String original = home.trim();
                try {
                    for (String trim : new String[]{"phev34","gt","hev","phev19"}) {
                        if (!home.trim().equals(trim)) loadTrim(trim);
                        android.util.Log.i("NativeLampStreak",trim);
                        Bundle status = new Bundle();
                        status.putString("trim", trim);
                        sendStatus(1, status);
                        NativeLampStreakCheck.verify(this,home);
                    }
                } finally {
                    if (!home.trim().equals(original)) loadTrim(original);
                }
            } else if (requested.equals("streakperf")) {
                measureLampStreak(repeats);
            } else if (requested.equals("energy")) {
                checkEnergy();
            } else if (requested.equals("tripdemo")) {
                NativeTripRecoveryCheck.verify(activity);
                NativePanelTripDemoCheck.verify(this,home);
            } else if (requested.equals("mediarail")) {
                checkMediaRail();
            } else if (requested.equals("defaultapps")) {
                checkDefaultApps();
                checkAppPickers();
            } else if (requested.equals("graphs")) {
                NativePanelGraphsCheck.verify(this, home);
                checkGraphEditorDrag();
            } else if (requested.equals("permissions")) {
                checkPermissionOffer();
            } else if (requested.equals("pagination")) {
                checkPagination();
            } else if (requested.equals("vignette")) {
                NativeSceneVignetteCheck.verify(this,home);
            } else if (requested.equals("map")) {
                NativeRouteMapCheck.verify(this,activity);
            } else if (requested.equals("widgets")) {
                checkProfileWidget();
                checkWidgetResize();
            } else if (requested.equals("ghostfallback")) {
                NativeGhostFallbackCheck.verify(this,home);
            } else if (requested.equals("tyres")) {
                NativeTyreCheck.verify(this,home);
            } else if (requested.equals("catalog")) {
                checkWheelPicker();
                NativeSceneCatalogCheck.verify(this,home,"true".equals(options.getString("snapshots")));
                checkTextureProviders();
            } else if (requested.equals("hdr")) {
                NativePaintReflectionCheck.verify(this,home);
                checkImportedEnvironment();
            } else if (requested.equals("settings")) {
                NativePlateCheck.verify(this, home, "true".equals(options.getString("snapshots")));
                NativeWheelSettingsCheck.verify(this,home);
                checkMotionSliders();
                checkSavedView();
                checkCameraTiles();
                checkNight();
            } else {
                for (int rep=1;rep<=repeats;rep++) {
                    for (String name : requested.split(",")) {
                        check(java.util.Arrays.asList(SCENARIOS).contains(name),"Unknown scenario " + name);
                        measure(rep,name);
                    }
                }
            }
            report.putString("result","PASS");
            result = Activity.RESULT_OK;
        } catch (Throwable error) {
            report.putString("error",android.util.Log.getStackTraceString(error));
            if (activity != null) {
                // finish() can return focus to the launcher before adb sees the result.
                try {
                    report.putString("focus", focusedWindow(shell("window windows")));
                } catch (Exception unavailable) {
                    report.putString("focus", "unavailable");
                }
            }
        } finally {
            main.removeCallbacksAndMessages(null);
            if (home!=null) {
                runOnMainSync(() -> {
                    home.desktop.setXray(false);
                    home.desktop.saveState();
                });
                // Instrumentation may terminate the process before the debounced
                // writer or the Activity pause callback has had time to run.
                if (!activity.getSharedPreferences("h6_native_desktops",0).edit().commit()) {
                    result = Activity.RESULT_CANCELED;
                    report.remove("result");
                    report.putString("error","Could not persist restored preview state");
                }
            }
            if (activity != null) runOnMainSync(() -> activity.finish());
            finish(result,report);
        }
    }

    private void launchPreview(Intent start) {
        activity = (MainActivity)startActivitySync(start);
        runOnMainSync(() -> home = findHome(activity.getWindow().getDecorView()));
    }

    private static NativeHome findHome(View view) {
        if (view instanceof NativeHome) return (NativeHome)view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i=0;i<group.getChildCount();i++) {
                NativeHome result = findHome(group.getChildAt(i));
                if (result != null) return result;
            }
        }
        return null;
    }

    private void checkLightControls() {
        check("1".equals(home.read("app.viewer.demo")),"Lighting controls require emulator DEMO");
        AtomicBoolean passed = new AtomicBoolean();
        runOnMainSync(() -> home.onAction("lights"));
        try {
            SystemClock.sleep(550);
            runOnMainSync(() -> {
                View front = byLabel(topLayer(),"Neblina dianteira");
                View rear = byLabel(topLayer(),"Neblina traseira");
                if (front == null || rear == null || !home.showing("lights")) return;
                String frontKey = "car.basic.front_fog_light_status";
                String rearKey = "car.basic.rear_fog_light_status";
                String frontRaw = home.read(frontKey), rearRaw = home.read(rearKey);
                boolean frontOn = front.isSelected(), rearOn = rear.isSelected();
                Object saved = home.desktop.store.options.opt("lights");
                String original = home.options("lights").toString();
                try {
                    home.setSignal(frontKey,"0");
                    home.setSignal(rearKey,"0");
                    if (front.isSelected() || rear.isSelected()) return;
                    home.setSignal(frontKey,"1");
                    home.setSignal(rearKey,"1");
                    if (!front.isSelected() || !rear.isSelected()
                            || !original.equals(home.options("lights").toString())) return;
                    Object priorRear = home.options("lights").opt("fogRear");
                    if (!front.performClick() || front.isSelected() || !rear.isSelected()
                            || home.options("lights").optBoolean("fogFront",true)
                            || !java.util.Objects.equals(priorRear,home.options("lights").opt("fogRear"))) return;
                    home.setSignal(frontKey,"0");
                    if (front.isSelected() || !rear.performClick() || rear.isSelected()) return;
                    passed.set(!home.options("lights").optBoolean("fogRear",true)
                            && front.performClick() && front.isSelected()
                            && home.options("lights").optBoolean("fogFront"));
                } finally {
                    // A simulated selection may differ from the last reported value.
                    home.setSignal(frontKey,frontOn ? "1" : "0");
                    home.setSignal(rearKey,rearOn ? "1" : "0");
                    home.setSignal(frontKey,frontRaw);
                    home.setSignal(rearKey,rearRaw);
                    if (front.isSelected()!=frontOn) front.performClick();
                    if (rear.isSelected()!=rearOn) rear.performClick();
                    home.put("lights",saved);
                }
            });
        } finally {
            runOnMainSync(home::closePopup);
        }
        check(passed.get(),"Fog controls failed signal, first click, echo or preference isolation");
    }

    private void checkLauncherPackages() {
        android.content.pm.ResolveInfo first = new android.content.pm.ResolveInfo();
        first.activityInfo = new android.content.pm.ActivityInfo();
        first.activityInfo.packageName = "com.havalh6.viewer";
        first.activityInfo.name = "Main";
        android.content.pm.ResolveInfo alias = new android.content.pm.ResolveInfo();
        alias.activityInfo = new android.content.pm.ActivityInfo(first.activityInfo);
        alias.activityInfo.name = "Alias";
        android.content.pm.ResolveInfo other = new android.content.pm.ResolveInfo();
        other.activityInfo = new android.content.pm.ActivityInfo(first.activityInfo);
        other.activityInfo.packageName = "com.havalh6.impulsenative";
        java.util.Map<String,android.content.pm.ResolveInfo> entries = MainActivity.launcherAppsByPackage(
                java.util.Arrays.asList(null, first, other, alias));
        check(new java.util.ArrayList<>(entries.values()).equals(java.util.Arrays.asList(first,other)),
                "Launcher aliases must share a tile without merging different packages");
    }

    private void smoke() throws Exception {
        checkLauncherPackages();
        NativeSceneVignetteCheck.verify(this,home);
        checkTransitions();
        checkSavedView();
        checkCameraTiles();
        checkNight();
        checkHotspots();
        checkEngineShortcut();
        checkEnergy();
        NativeRouteMapCheck.verify(this,activity);
        checkWheelPicker();
        for (String panel : new String[]{"climate","driving","status","tires","roof","range","power",
                "consumption","graphs","clock","media","navigation","profile"}) {
            runOnMainSync(() -> home.onCard(panel));
            SystemClock.sleep(440);
            checkVisible(panel);
            runOnMainSync(() -> home.closePopup());
            SystemClock.sleep(190);
        }
        for (String action : new String[]{"openModelSettings","paint","speed","doors","lights","env","performance"}) {
            runOnMainSync(() -> home.onAction(action));
            SystemClock.sleep(420);
            checkVisible(action);
            runOnMainSync(() -> home.closePopup());
            SystemClock.sleep(210);
        }
        checkAppPickers();
        for (String trim : new String[]{"gt","hev","phev19","phev34"}) loadTrim(trim);
        for (String action : new String[]{"openDesktopStudio","openLayoutCards","openLayoutAppearance","addWidget",
                "openClockSettings","closeDesktopStudio"}) {
            runOnMainSync(() -> home.onAction(action));
            SystemClock.sleep(400);
            checkFocus();
        }
        runOnMainSync(() -> {
            home.onCommand("car.hvac.fan_speed","4");
            home.onCommand("car.basic.door_status","{1,0,0,0,0,0}");
            home.onCommand("car.basic.sunroof_status","50");
        });
        SystemClock.sleep(550);
        check("4".equals(home.read("car.hvac.fan_speed")),"Missing DEMO signal");
        checkFocus();
    }

    /** Rebuild bodies and wheels, then animate the newly installed window and roof materials. */
    private void checkTrimSwaps(int repeats) throws Exception {
        String original = home.trim();
        try {
            for (int rep = 0; rep < repeats; rep++) {
                for (String trim : new String[]{"gt", "hev", "phev19", "phev34"}) {
                    if (!home.trim().equals(trim)) loadTrim(trim);
                }
                // Allow the asynchronous wheel capture to release its temporary renderables.
                SystemClock.sleep(2400);
                long before = home.scene.getRenderedFrameCount();
                runOnMainSync(() -> {
                    home.onCommand("car.basic.door_status", "{1,0,0,0,0,0}");
                    home.onCommand("car.basic.sunroof_status", "50");
                });
                SystemClock.sleep(650);
                check(home.scene.getRenderedFrameCount() > before + 2, "Rendering stalled after trim changes");
                checkFocus();
                runOnMainSync(() -> {
                    home.onCommand("car.basic.door_status", "{0,0,0,0,0,0}");
                    home.onCommand("car.basic.sunroof_status", "0");
                });
                SystemClock.sleep(850);
                checkTextureProviders();
            }
        } finally {
            if (!original.equals(home.trim())) loadTrim(original);
        }
    }

    /** Compare the roof silhouette during the actual GT animation with a fixed camera. */
    private void checkGtHatch() {
        NativeSceneView scene = home.scene;
        String initial = home.trim(), pose = scene.lastFramePose();
        try {
            if (!"gt".equals(initial)) loadTrim("gt");
            runOnMainSync(() -> {
                scene.setOrbit(false);
                scene.setCameraCycle(false);
                scene.setEventCamera(false);
                scene.setCameraPreset("rearSide");
                scene.setOpening(NativeSceneState.TRUNK,0);
                View close = findLabel(home,"Fechar",false);
                if (byLabel(home,"Permissões necessárias")!=null && close!=null) close.performClick();
            });
            SystemClock.sleep(3450);
            int[] closed = hatchOutline();
            runOnMainSync(() -> scene.setOpening(NativeSceneState.TRUNK,1));
            SystemClock.sleep(3000);
            int[] moving = hatchOutline();
            SystemClock.sleep(3550);
            int[] raised = hatchOutline();
            runOnMainSync(() -> scene.setOpening(NativeSceneState.TRUNK,0));
            SystemClock.sleep(6500);
            int[] restored = hatchOutline();
            String tops = java.util.Arrays.deepToString(new int[][]{closed,moving,raised,restored});
            android.util.Log.i("NativeHatch","Silhouette "+tops);
            check(closed[0] > 0 && raised[0] >= 0 && raised[0] < closed[0]-home.dp(30)
                    && moving[1] < closed[1]-home.dp(10) && raised[1] < moving[1]-home.dp(10)
                    && Math.abs(restored[0]-closed[0]) <= 2 && Math.abs(restored[1]-closed[1]) <= 2,
                    "GT hatch did not rise and close "+tops);
        } finally {
            runOnMainSync(() -> scene.setOpening(NativeSceneState.TRUNK,0));
            if (!initial.equals(home.trim())) loadTrim(initial);
            runOnMainSync(() -> {
                if (pose != null) scene.restorePose(pose,null);
                scene.setEventCamera(home.flag("camEventEnabled",false));
                scene.setCameraCycle(home.flag("camCycleEnabled",false));
                scene.setOrbit(home.flag("camOrbitEnabled",false));
            });
        }
    }

    private int[] hatchOutline() {
        android.graphics.Bitmap frame = sceneFrame();
        try {
            // In the rear three-quarter view the hatch starts lower than the roof.
            // Follow its outer edge as well as the highest point of the body.
            int[] row = new int[frame.getWidth()];
            int roof = -1;
            for (int y=0;y<frame.getHeight();y++) {
                frame.getPixels(row,0,row.length,0,y,row.length,1);
                int covered = 0, hatch = 0;
                for (int x=0;x<row.length;x++) {
                    if ((row[x]>>>24)<=224) continue;
                    if (++covered>=8 && roof<0) roof = y;
                    if (x>=row.length*57/100 && ++hatch>=8) return new int[]{roof,y};
                }
            }
            throw new AssertionError("No GT hatch silhouette");
        } finally { frame.recycle(); }
    }

    void loadTrim(String trim) {
        runOnMainSync(() -> home.loadTrim(trim));
        AtomicBoolean done = new AtomicBoolean();
        for (int i=0;i<120 && !done.get();i++) {
            SystemClock.sleep(100);
            runOnMainSync(() -> done.set(home.interactive() && trim.equals(home.trim())));
        }
        check(done.get(),"Model failed " + trim);
    }

    private View topLayer() { return home.getChildAt(home.getChildCount()-1); }

    private void clickControl(String label) {
        AtomicBoolean clicked = new AtomicBoolean();
        runOnMainSync(() -> {
            View control = byLabel(topLayer(), label);
            if (control != null && control.isEnabled() && control.isShown()) clicked.set(control.performClick());
        });
        check(clicked.get(),"Missing panel action "+label);
        SystemClock.sleep(200);
    }

    private void checkProfileWidget() throws Exception {
        java.util.concurrent.FutureTask<android.graphics.Bitmap[]> task = new java.util.concurrent.FutureTask<>(() -> {
            class ProfileHost extends NativePanelTestHost {
                String action;
                @Override public String read(String key) { return ""; }
                @Override public void onAction(String value) { action = value; }
                @Override public void onCommand(String key,String value) { throw new AssertionError(key); }
                @Override public void onOpening(int index,int percent,boolean manual) { throw new AssertionError(index); }
                @Override public void onCard(String type) { throw new AssertionError(type); }
                @Override public void onGraphLayoutChanged() {}
            }
            ProfileHost host = new ProfileHost();
            NativePanels ui = new NativePanels(activity,host);
            android.graphics.Bitmap[] cards = new android.graphics.Bitmap[5];
            try {
                int index = 0;
                for (int[] size : new int[][]{{1,1},{2,1},{2,2},{3,1},{3,2}}) {
                    int width = 280*size[0]-11, height = 240*size[1]-12;
                    ui.setSignal("app.viewer.trim","phev34");
                    ui.setSignal("app.viewer.scene","dyad");
                    ui.setSignal("app.viewer.night","0");
                    ui.setSignal("app.viewer.paint","#f4f5f7");
                    NativePanels.Panel panel = (NativePanels.Panel)ui.createWidget(new NativeDesktopStore.Widget(
                            "profile-test","profile",0,0,new NativeDesktopStore.Size(size[0],size[1]),null));
                    android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(width,height,
                            android.graphics.Bitmap.Config.ARGB_8888);
                    cards[index] = bitmap;
                    android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
                    for (int state=0;state<2;state++) {
                        boolean custom = state==1;
                        if (custom) {
                            ui.setSignal("app.viewer.paint","#1b2c3d");
                            ui.setSignal("app.viewer.trim","gt");
                            ui.setSignal("app.viewer.scene","urban");
                            ui.setSignal("app.viewer.night","1");
                            ui.setSignal("app.viewer.accent","#FF8000");
                            panel.paint(false);
                        }
                        panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));
                        panel.layout(0,0,width,height);
                        panel.draw(canvas);
                        int color = custom ? 0xff1b2c3d : 0xfff4f5f7;
                        check(bitmap.getPixel(width/2,height/2)==color,"Profile does not fill the card with the body paint");
                        check(bitmap.getPixel((int)(width*.78f),height/4)!=color,"Profile lost its accent");
                        check(byLabel(panel,custom ? "GT · Urban" : "PHEV34 · Studio")!=null
                                && byLabel(panel,custom ? "NOITE" : "DIA")!=null,"Stale profile trim, scene or time");
                        TextView name = (TextView)byLabel(panel,custom ? "Personalizada" : "Branco Ágata");
                        TextView code = (TextView)byLabel(panel,(custom ? "#1B2C3D" : "#F4F5F7")+" · TOQUE PARA PERSONALIZAR");
                        check(name!=null && code!=null && name.getCurrentTextColor()==(custom ? 0xfff7fbff : 0xff111820)
                                && code.getBottom()<=((View)code.getParent()).getHeight()
                                && code.getLayout().getEllipsisCount(0)==0 && name.getLayout().getEllipsisCount(0)==0,
                                "Profile paint, contrast or code is missing at "+width+" × "+height);
                    }
                    host.action = "";
                    check(panel.performClick() && "openLayoutAppearance".equals(host.action),"Wrong profile shortcut");
                    index++;
                }
                return cards;
            } finally {
                ui.release();
            }
        });
        runOnMainSync(task);
        android.graphics.Bitmap[] cards = task.get();
        try {
            for (android.graphics.Bitmap card : cards) {
                snapshot("widget-check","profile-"+card.getWidth()+"x"+card.getHeight(),card);
            }
        } finally {
            for (android.graphics.Bitmap card : cards) card.recycle();
        }
    }

    /** Resize a corner widget where the requested size only fits after relocation. */
    private void checkWidgetResize() throws Exception {
        NativeDesktopStore.Desktop focus = home.desktop.store.active();
        check(focus.widgets.isEmpty(),"Use an empty Focus desktop for the placement test");
        boolean enabled = focus.widgetsEnabled;
        try {
            runOnMainSync(() -> home.onAction("addWidget"));
            SystemClock.sleep(400);
            desktopButton("Coluna 6, linha 2");
            desktopButton("Adicionar Climatização");
            JSONObject original = singleWidget(focus,5,1,1,1);
            holdClimateWidget();
            desktopButton("Redimensionar");
            desktopButton("2 × 2");
            singleWidget(focus,5,1,1,1);
            desktopButton("Coluna 1, linha 1");
            JSONObject larger = singleWidget(focus,0,0,2,2);
            check(original.getString("id").equals(larger.getString("id")),"Resizing replaced the widget");
            checkHotspots();
            checkEngineShortcut();
            holdClimateWidget();
            desktopButton("Mover");
            tapWidgetOrigin();
            check(larger.toString().equals(singleWidget(focus,0,0,2,2).toString()), "Origin tap changed the widget");
            holdClimateWidget();
            desktopButton("Mover");
            desktopButton("Coluna 5, linha 1");
            JSONObject moved = singleWidget(focus,4,0,2,2);
            check(original.getString("id").equals(moved.getString("id")),"Moving replaced the widget");
            swipeAcrossClimateFan();
            checkDrivingWidgetHold(focus);
        } finally {
            runOnMainSync(() -> {
                home.onAction("closeDesktopStudio");
                focus.widgets.clear();
                focus.widgetsEnabled = enabled;
                home.desktop.changed(true);
                home.desktop.saveState();
            });
        }
    }

    private JSONObject singleWidget(NativeDesktopStore.Desktop focus,int x,int y,int w,int h) throws Exception {
        JSONArray items = focus.snapshot().getJSONObject("widgetLayout").getJSONObject("appCar")
                .getJSONObject("left").getJSONArray("items");
        check(items.length()==1,"Expected one widget");
        JSONObject item = items.getJSONObject(0);
        check("climate".equals(item.getString("type")) && item.getInt("x")==x && item.getInt("y")==y
                && item.getInt("w")==w && item.getInt("h")==h,"Incorrect placement "+item);
        return item;
    }

    private void desktopButton(String label) {
        AtomicBoolean clicked = new AtomicBoolean();
        runOnMainSync(() -> {
            View view = byLabel(home.desktop,label);
            if (view!=null && view.isShown()) clicked.set(view.performClick());
        });
        check(clicked.get(),"Missing desktop control "+label);
        SystemClock.sleep(330);
    }

    private void tapWidgetOrigin() {
        NativeDesktopView desktop = home.desktop;
        runOnMainSync(() -> {
            android.graphics.Rect cell = new android.graphics.Rect();
            desktop.cellBounds(0, 0, 1, 1, cell);
            long down = SystemClock.uptimeMillis();
            for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        cell.exactCenterX(), cell.exactCenterY(), 0);
                try { desktop.dispatchTouchEvent(event); }
                finally { event.recycle(); }
            }
        });
        waitForIdleSync();
        runOnMainSync(() -> check(!desktop.editor.isOpen() && !home.showing("climate"),
                "Tapping the original cell should leave placement without opening the card"));
    }

    private void swipeAcrossClimateFan() {
        NativeDesktopView desktop = home.desktop;
        int start = desktop.currentIndex();
        int next = desktop.store.wrap(start + 1);
        AtomicBoolean moved = new AtomicBoolean();
        try {
            runOnMainSync(() -> {
                View widget = findLabel(desktop, "Climatização", false);
                View fan = widget == null ? null : findLabel(widget, "Nível de ventilação", false);
                check(fan instanceof android.widget.SeekBar && fan.isShown(), "No visible widget fan");
                int level = ((android.widget.SeekBar) fan).getProgress();
                android.graphics.Rect bounds = new android.graphics.Rect();
                fan.getDrawingRect(bounds);
                desktop.offsetDescendantRectToMyCoords(fan, bounds);
                long down = SystemClock.uptimeMillis();
                int[] actions = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE,
                        MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
                float[] offsets = {0, .08f, .42f, .42f};
                for (int i = 0; i < actions.length; i++) {
                    MotionEvent event = MotionEvent.obtain(down, down + 16L * i, actions[i],
                            bounds.exactCenterX() - desktop.getWidth() * offsets[i], bounds.exactCenterY(), 0);
                    try { desktop.dispatchTouchEvent(event); }
                    finally { event.recycle(); }
                }
                check(((android.widget.SeekBar) fan).getProgress() == level, "Page swipe changed the fan level");
            });
            SystemClock.sleep(800);
            runOnMainSync(() -> moved.set(!desktop.isPaging() && desktop.currentIndex() == next && !home.showing("climate")));
            check(moved.get(), "The widget fan blocked desktop paging or opened a popup");
        } finally {
            runOnMainSync(() -> desktop.switchDesktop(start));
            SystemClock.sleep(800);
        }
    }

    private void holdClimateWidget() {
        android.graphics.Rect position = new android.graphics.Rect();
        runOnMainSync(() -> {
            View widget = findLabel(home.desktop,"Climatização",false);
            View title = widget == null ? null : widget.findViewWithTag("climate:widget-header");
            if (title!=null) title.getGlobalVisibleRect(position);
        });
        check(!position.isEmpty(),"No visible climate widget");
        holdWidgetAt(position);
    }

    private void checkDrivingWidgetHold(NativeDesktopStore.Desktop focus) {
        NativePanels controls = home.openingPanels();
        runOnMainSync(() -> {
            check(controls.demo() && home.desktop.store.active() == focus, "Driving gesture requires the DEMO desktop");
            focus.widgets.clear();
            focus.widgets.add(new NativeDesktopStore.Widget("hold-driving", "driving", 0, 0, NativeDesktopStore.SQUARE, null));
            home.desktop.changed(true);
        });
        waitForIdleSync();
        android.graphics.Rect position = new android.graphics.Rect();
        String[] before = new String[1];
        runOnMainSync(() -> {
            before[0] = controls.value(NativePanelDriving.POWER, "");
            View chip = byLabel(home.desktop, "3".equals(before[0]) ? "HEV" : "EV");
            if (chip instanceof TextView) chip = (View) chip.getParent();
            check(chip != null && chip.isEnabled() && chip.isClickable() && chip.getGlobalVisibleRect(position),
                    "No active driving control");
        });
        holdWidgetAt(position);
        runOnMainSync(() -> {
            check(home.desktop.editor.isOpen() && byLabel(home.desktop,"Redimensionar") != null,
                    "Holding a driving control should open the widget menu");
            check(before[0].equals(controls.value(NativePanelDriving.POWER, "")),
                    "Holding a driving control changed the energy mode");
        });
    }

    private void holdWidgetAt(android.graphics.Rect position) {
        long start = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,
                    position.exactCenterX(),position.exactCenterY(),0);
            try { runOnMainSync(() -> activity.dispatchTouchEvent(event)); }
            finally { event.recycle(); }
            SystemClock.sleep(action==MotionEvent.ACTION_DOWN ? 720 : 260);
        }
    }

    private void checkWheelPicker() {
        String trim = home.trim();
        String factory = "gt".equals(trim) ? "Haval GT" : "hev".equals(trim) ? "Haval HEV"
                : "phev19".equals(trim) ? "PHEV19" : "PHEV34";
        String[] keys = {"nativeWheel_"+trim,"nativeWheelSize_"+trim,"selectedCatalogKey","wheelSizeInch"};
        Object[] saved = new Object[keys.length];
        runOnMainSync(() -> {
            for (int i=0;i<keys.length;i++) saved[i] = home.desktop.store.options.opt(keys[i]);
            home.onAction("wheels");
        });
        try {
            SystemClock.sleep(550);
            checkVisible("wheels");
            AtomicBoolean ok = new AtomicBoolean();
            runOnMainSync(() -> {
                TextView stock = (TextView)byLabel(topLayer(),"Original");
                ok.set(stock!=null && stock.getCompoundDrawables()[1]!=null && byLabel(topLayer(),factory)==null
                        && byLabel(topLayer(),"gt".equals(trim) ? "PHEV34" : "Haval GT")!=null);
            });
            check(ok.get(),"Missing stock preview or duplicate factory wheel");
            clickControl("Original");
            clickControl("Vossen LC104T");
            runOnMainSync(() -> ok.set("vossen_lc104t".equals(home.selectedWheel()) &&
                    byLabel(topLayer(),"21″").isSelected()));
            check(ok.get(),"Custom wheel size");
            clickControl("22″");
            clickControl("Vossen LC104T");
            check(home.number("wheelSizeInch",0)==22,"Reselecting reset the custom size");
            clickControl("Original");
            runOnMainSync(() -> ok.set("stock".equals(home.selectedWheel()) && byLabel(topLayer(),"19″").isSelected()));
            check(ok.get() && home.number("wheelSizeInch",0)==19,"Factory wheel size");
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                for (int i=0;i<keys.length;i++) home.put(keys[i],saved[i]);
                home.applyAppearance();
            });
            SystemClock.sleep(350);
        }
    }

    /** Test both idle-card paths without launching an app or requiring a paired phone. */
    private void checkDefaultApps() throws Exception {
        String key = "h6_default_apps";
        String original = home.legacyPreference(key,"{}");
        String lastTrack = home.read("app.viewer.media");
        JSONObject idle = new JSONObject().put("hasTrack", false).put("playing", false);
        try {
            runOnMainSync(() -> {
                home.desktop.setLegacyPreference(key,"{}");
                home.setMedia(idle);
                home.onAction("pickDefaultApp:navigation");
            });
            GridView navigation = awaitAppGrid("App de navegação");
            check(byLabel(navigation,"CarPlay")==navigation.getChildAt(0)
                    && byLabel(navigation,"Android Auto")==navigation.getChildAt(1),
                    "The first two navigation choices must be the projection apps");
            check(byLabel(topLayer(),"LIMPAR")==null,"No default to clear");
            for (int i=0; i<2; i++) {
                TextView tile = (TextView) navigation.getChildAt(i);
                check(tile.getCompoundDrawables()[1]!=null,"Missing projection artwork");
            }
            tapPickerItem(navigation.getChildAt(1));
            checkFocus();
            String chosen = new JSONObject(home.legacyPreference(key,"{}"))
                    .getJSONObject("navigation").getString("packageName");
            check(ProjectionPresence.androidAutoAppPackage().equals(chosen),"Editing navigation lost Android Auto");
            runOnMainSync(() -> home.onAction("pickDefaultApp:navigation"));
            navigation = awaitAppGrid("App de navegação");
            check(navigation.getChildAt(1).isActivated() && !navigation.getChildAt(0).isActivated(),
                    "Current selection not marked on reopening");
            checkPickerTheme(navigation);
            android.net.Uri testPackage = android.net.Uri.parse("package:example.synthetic.player");
            GridView beforeUpdate = navigation;
            runOnMainSync(() -> activity.onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_REMOVED, testPackage)
                    .putExtra(Intent.EXTRA_REPLACING, true)));
            check(awaitAppGrid("App de navegação") == beforeUpdate, "Update removed the open picker");
            runOnMainSync(() -> activity.onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_ADDED, testPackage)
                    .putExtra(Intent.EXTRA_REPLACING, true)));
            navigation = awaitAppGrid("App de navegação");
            check(navigation != beforeUpdate && navigation.getChildAt(1).isActivated(),
                    "Package refresh lost the open picker or its selected app");
            GridView beforeToggle = navigation;
            runOnMainSync(() -> activity.onLauncherPackageEvent(new Intent(Intent.ACTION_PACKAGE_CHANGED, testPackage)));
            navigation = awaitAppGrid("App de navegação");
            check(navigation != beforeToggle && navigation.getChildAt(1).isActivated(),
                    "Component change left the old picker open or lost its selection");
            tapPickerItem(byLabel(topLayer(),"Fechar"));
            check(new JSONObject(home.legacyPreference(key,"{}")).has("navigation"),"Close cleared the choice");

            runOnMainSync(() -> home.onAction("pickDefaultApp:media"));
            GridView media = awaitAppGrid("App de mídia");
            for (int i=0; i<media.getCount(); i++) {
                MainActivity.CatalogApp app = (MainActivity.CatalogApp)media.getItemAtPosition(i);
                check(!ProjectionPresence.isProjectionPackage(app.packageName),"Projection duplicated in the media catalog");
            }
            check(byLabel(topLayer(),"LIMPAR")==null,"Navigation choice leaked into the media picker");
            String pkg = ((MainActivity.CatalogApp)media.getItemAtPosition(0)).packageName;
            tapPickerItem(media.getChildAt(0));
            checkFocus();
            JSONObject both = new JSONObject(home.legacyPreference(key,"{}"));
            check(pkg.equals(both.getJSONObject("media").getString("packageName"))
                    && chosen.equals(both.getJSONObject("navigation").getString("packageName")),
                    "Saving media changed the navigation choice");
            runOnMainSync(() -> home.onAction("pickDefaultApp:media"));
            media = awaitAppGrid("App de mídia");
            check(media.getChildAt(0).isActivated(),"Media choice not marked");
            tapPickerItem(byLabel(topLayer(),"LIMPAR"));
            JSONObject cleared = new JSONObject(home.legacyPreference(key,"{}"));
            check(!cleared.has("media") && cleared.has("navigation"),"Clear must touch only the open card");
            tapMediaBody();
            awaitAppGrid("App de mídia");
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                home.desktop.setLegacyPreference(key,original);
                home.setSignal("app.viewer.media",lastTrack);
                home.onPanelChanged();
            });
        }
    }

    private void checkPickerTheme(GridView grid) {
        String original = home.desktop.store.active().theme();
        boolean light = !home.desktop.isLightTheme();
        try {
            runOnMainSync(() -> home.desktop.setTheme(light ? "light" : "dark"));
            GridView updated = awaitAppGrid("App de navegação");
            AtomicBoolean tinted = new AtomicBoolean();
            runOnMainSync(() -> {
                TextView tile = (TextView) updated.getChildAt(1);
                TextView title = (TextView) byLabel(topLayer(), "APP PADRÃO · NAVEGAÇÃO");
                TextView clear = (TextView) byLabel(topLayer(), "LIMPAR");
                int ink = light ? 0xff172533 : 0xffedf5fa;
                tinted.set(tile.isActivated() && tile.getCurrentTextColor() == (light ? 0xe6172533 : 0xe6edf5fa)
                        && title.getCurrentTextColor() == ink && clear.getCurrentTextColor() == ink);
            });
            check(updated == grid && tinted.get(), "Theme change reset the picker or left stale app colours");
        } finally {
            runOnMainSync(() -> home.desktop.setTheme(original));
        }
    }

    private GridView awaitAppGrid(String description) {
        GridView[] grid = {null};
        SystemClock.sleep(420);
        for (int i=0; i<40 && grid[0]==null; i++) {
            runOnMainSync(() -> {
                View candidate = byLabel(topLayer(),description);
                if (!(candidate instanceof GridView) || !candidate.isShown()) return;
                GridView apps = (GridView)candidate;
                if (apps.getChildCount()<2) return;
                View frame = ((ViewGroup)topLayer()).getChildAt(0);
                android.graphics.Rect actual = new android.graphics.Rect();
                frame.getGlobalVisibleRect(actual);
                if (home.desktop.popupBounds().equals(actual) && apps.getNumColumns()==8) grid[0] = apps;
            });
            if (grid[0]==null) SystemClock.sleep(100);
        }
        check(grid[0]!=null,"Expected a loaded eight-column app grid on the Focus board for "+description);
        checkAppTiles(grid[0]);
        return grid[0];
    }

    private void checkAppTiles(GridView grid) {
        AtomicBoolean matching = new AtomicBoolean();
        runOnMainSync(() -> {
            if (grid.getChildCount()==0) return;
            for (int i=0; i<grid.getChildCount(); i++) {
                TextView tile = (TextView)grid.getChildAt(i);
                android.graphics.drawable.Drawable icon = tile.getCompoundDrawables()[1];
                if (icon==null || icon.getBounds().width()!=home.dp(52) || icon.getBounds().height()!=home.dp(52)
                        || tile.getMaxLines()!=2 || tile.getWidth()-tile.getPaddingLeft()-tile.getPaddingRight()>home.dp(76)
                        || tile.getBackground()==null) return;
            }
            matching.set(true);
        });
        check(matching.get(),"App grid lost its icon bounds, two-line labels or background");
    }

    private void tapPickerItem(View item) {
        check(item!=null,"Missing picker action");
        AtomicBoolean hit = new AtomicBoolean();
        runOnMainSync(() -> {
            android.graphics.Rect rect = new android.graphics.Rect();
            if (item.getGlobalVisibleRect(rect)) hit.set(tapWindow(rect.exactCenterX(),rect.exactCenterY()));
        });
        SystemClock.sleep(440);
        check(hit.get() && !home.showing("picker"),"Picker did not close after touch");
    }

    private void checkGraphEditorDrag() {
        int initial = home.desktop.currentIndex();
        runOnMainSync(() -> home.onAction("editGraphs"));
        SystemClock.sleep(440);
        try {
            checkVisible("graphs");
            android.graphics.Rect target = home.desktop.popupBounds();
            android.graphics.Rect moved = new android.graphics.Rect();
            runOnMainSync(() -> {
                View frame = ((ViewGroup)topLayer()).getChildAt(0);
                long t = SystemClock.uptimeMillis();
                for (int i=0; i<=7; i++) {
                    int action = i==0 ? MotionEvent.ACTION_DOWN : i==7 ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE;
                    MotionEvent e = MotionEvent.obtain(t,t+16*i,action,target.exactCenterX()+home.dp(50)*i,
                            target.top+home.dp(38)+home.dp(4)*i,0);
                    try { activity.dispatchTouchEvent(e); } finally { e.recycle(); }
                }
                frame.getGlobalVisibleRect(moved);
            });
            check(moved.left>=target.left+home.dp(200) && moved.width()==target.width() &&
                    moved.height()==target.height() && activity.popupWorkspaceBounds().contains(moved),
                    "Graph editor did not follow the header within the workspace "+moved);
            clickControl("Fechar");
            check(!home.showing("graphs") && home.desktop.currentIndex()==initial,"Graph drag paged or missed close");
        } finally {
            runOnMainSync(() -> {
                if (home.showing("graphs")) home.closePopup();
                if (home.desktop.currentIndex()!=initial) home.desktop.switchDesktop(initial);
            });
        }
    }

    private void checkMediaRail() throws Exception {
        String key = "h6_default_apps";
        String defaults = home.legacyPreference(key,"{}");
        String previous = home.read("app.viewer.media");
        JSONObject active = new JSONObject().put("title","DEMO").put("hasTrack",true)
                .put("packageName","com.example.unavailable").put("canLaunch",false);
        JSONObject playing = new JSONObject().put("playing",true).put("hasTrack",false)
                .put("packageName","com.example.unavailable").put("canLaunch",false);
        JSONObject album = new JSONObject().put("album","DEMO").put("hasTrack",false)
                .put("packageName","com.example.unavailable").put("canLaunch",false);
        JSONObject empty = new JSONObject().put("hasTrack",false).put("playing",false);
        AtomicBoolean picker = new AtomicBoolean();
        try {
            runOnMainSync(() -> home.desktop.setLegacyPreference(key,"{}"));
            for (JSONObject state : new JSONObject[]{active, playing, album}) {
                runOnMainSync(() -> home.setMedia(state));
                tapMediaBody();
                SystemClock.sleep(380);
                checkFocus();
                runOnMainSync(() -> picker.set(home.showing("picker")));
                check(!picker.get(),"An unlaunchable player fell through to the idle picker " + state);
            }
            runOnMainSync(() -> home.setMedia(empty));
            tapMediaBody();
            SystemClock.sleep(380);
            checkVisible("picker");
            runOnMainSync(() -> picker.set(byLabel(topLayer(),"App de mídia") != null));
            check(picker.get(),"Idle rail opened the wrong picker");
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                home.desktop.setLegacyPreference(key,defaults);
                home.setSignal("app.viewer.media",previous);
            });
        }
    }

    private void tapMediaBody() {
        AtomicBoolean hit = new AtomicBoolean();
        runOnMainSync(() -> {
            View card = activity.getWindow().getDecorView().findViewWithTag("bottomCard:media");
            android.graphics.Rect rect = new android.graphics.Rect();
            if (card != null && card.getGlobalVisibleRect(rect)) {
                hit.set(tapWindow(rect.left + rect.width() * .12f, rect.exactCenterY()));
            }
        });
        check(hit.get(),"Missing media rail artwork");
    }

    private void checkEnergy() {
        String widthKey = "h6_energy_popup_wide";
        String savedWidth = home.legacyPreference(widthKey,"0");
        try {
            runOnMainSync(() -> {
                home.desktop.setLegacyPreference(widthKey,"0");
                home.onCard("consumption");
            });
            SystemClock.sleep(450);
            checkVisible("consumption");
            clickControl("Histórico");
            clickControl("12 meses");
            clickControl("Todo o período");
            clickControl("Dados");
            AtomicBoolean totals = new AtomicBoolean();
            for (int i=0;i<30 && !totals.get();i++) {
                SystemClock.sleep(100);
                runOnMainSync(() -> totals.set(byLabel(topLayer(),"DISTÂNCIA")!=null &&
                        byLabel(topLayer(),"COMBUSTÍVEL")!=null && byLabel(topLayer(),"ELETRICIDADE")!=null));
            }
            check(totals.get(),"Energy history totals missing");
            clickControl("Alternar largura");
            clickControl("Viagens");
            clickControl("Viagem atual");
            clickControl("Mapa");
            View[] original = new View[1];
            int[] bounds = new int[2];
            runOnMainSync(() -> {
                original[0] = byLabel(topLayer(),"Mapa do trajeto simulado");
                if (original[0]!=null) {
                    bounds[0] = original[0].getWidth();
                    bounds[1] = original[0].getHeight();
                }
            });
            check(bounds[0]>0 && bounds[1]>0,"Missing inline trip map");
            check(original[0] instanceof NativeRouteMap && ((NativeRouteMap)original[0]).isSimulated(),
                    "DEMO should use its own offline route");
            clickControl("Ampliar mapa");
            AtomicBoolean resized = new AtomicBoolean();
            runOnMainSync(() -> {
                View expanded = byLabel(topLayer(),"Mapa expandido");
                resized.set(expanded!=null && byLabel(expanded,"Mapa do trajeto simulado")==original[0]
                        && original[0].getWidth()>bounds[0] && original[0].getHeight()>bounds[1]);
            });
            check(resized.get(),"Trip map did not expand in the workspace");
            clickControl("Recolher mapa");
            runOnMainSync(() -> resized.set(byLabel(topLayer(),"Mapa expandido")==null &&
                    byLabel(topLayer(),"Mapa do trajeto simulado")==original[0] && original[0].getWidth()==bounds[0] &&
                    original[0].getHeight()==bounds[1]));
            check(resized.get(),"Trip map lost state on collapse");
            clickControl("Gráfico");
            clickControl("Elétrico");
            clickControl("Configurações de consumo");
            clickControl("Voltar");
            checkFocus();
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                home.desktop.setLegacyPreference(widthKey,savedWidth);
            });
            SystemClock.sleep(240);
        }
    }

    private AssertionError missingFrame(String stage) {
        StringBuilder context = new StringBuilder(stage);
        runOnMainSync(() -> {
            NativeSceneView scene = home.scene;
            android.view.TextureView texture = (android.view.TextureView) scene.getChildAt(0);
            android.graphics.SurfaceTexture surface = texture.getSurfaceTexture();
            context.append(" trim=").append(home.trim()).append(" interactive=").append(home.interactive())
                    .append(" shown=").append(texture.isShown()).append(" frames=").append(scene.getRenderedFrameCount())
                    .append(" lastNs=").append(scene.getLastFrameNanos())
                    .append(" textureNs=").append(surface == null ? -1 : surface.getTimestamp())
                    .append(" displayedPose=").append(scene.displayedFramePose()!=null);
        });
        return new AssertionError(context.toString());
    }

    android.graphics.Bitmap sceneFrame() {
        java.util.concurrent.atomic.AtomicReference<android.graphics.Bitmap> frame = new java.util.concurrent.atomic.AtomicReference<>();
        for (int i=0;i<10 && frame.get()==null;i++) {
            runOnMainSync(() -> frame.set(home.scene.captureFrame()));
            if (frame.get()==null) SystemClock.sleep(50);
        }
        if (frame.get()==null) throw missingFrame("No complete model frame");
        return frame.get();
    }

    /** Compare successive front views. The opposite running lamp must remain steady. */
    private void checkFrontLamps() {
        String original = home.trim();
        NativeSceneView scene = home.scene;
        StringBuilder failures = new StringBuilder();
        try {
            for (String trim : new String[]{"gt","hev"}) {
                loadTrim(trim);
                long requested = System.nanoTime();
                runOnMainSync(() -> {
                    scene.setOrbit(false);
                    scene.setCameraCycle(false);
                    scene.setEventCamera(false);
                    for (String key : new String[]{"turnL","turnR","hazard"}) scene.setLight(key,false);
                    scene.setLight("position",true);
                    scene.setCameraPreset("front");
                });
                awaitCameraFrame("front",requested);
                for (String key : new String[]{"turnL","turnR","hazard"}) {
                    android.graphics.Bitmap base = sceneFrame();
                    int width = base.getWidth(), height = base.getHeight();
                    int[] originalPixels = new int[width*height];
                    base.getPixels(originalPixels,0,width,0,0,width,height);
                    base.recycle();
                    int minX = width, maxX = 0;
                    for (int i=0;i<originalPixels.length;i++) if ((originalPixels[i]>>>24)>225) {
                        minX = Math.min(minX,i%width);
                        maxX = Math.max(maxX,i%width);
                    }
                    int center = (minX+maxX)/2;
                    int[] peak = new int[2], frame = new int[originalPixels.length];
                    runOnMainSync(() -> scene.setLight(key,true));
                    for (int sample=0;sample<8;sample++) {
                        SystemClock.sleep(125);
                        android.graphics.Bitmap current = sceneFrame();
                        current.getPixels(frame,0,width,0,0,width,height);
                        current.recycle();
                        int[] changed = new int[2];
                        for (int i=0;i<frame.length;i++) {
                            int a = originalPixels[i], b = frame[i];
                            if (android.graphics.Color.red(b)-android.graphics.Color.blue(b) >
                                    android.graphics.Color.red(a)-android.graphics.Color.blue(a)+45) {
                                changed[i%width<center ? 0 : 1]++;
                            }
                        }
                        for (int i=0;i<2;i++) peak[i] = Math.max(peak[i],changed[i]);
                    }
                    long stopped = System.nanoTime();
                    runOnMainSync(() -> scene.setLight(key,false));
                    String label = trim+" "+key+" amber pixels "+java.util.Arrays.toString(peak);
                    android.util.Log.i("NativeBenchmark",label);
                    boolean leftSide = peak[1]>5, rightSide = peak[0]>5;
                    if (leftSide==key.equals("turnR") || rightSide==key.equals("turnL")) {
                        failures.append(label).append(' ');
                    }
                    awaitCameraFrame("front",stopped);
                }
            }
        } finally {
            runOnMainSync(() -> {
                for (String key : new String[]{"turnL","turnR","hazard","position"}) scene.setLight(key,false);
            });
            loadTrim(original);
            runOnMainSync(() -> {
                scene.setEventCamera(home.flag("camEventEnabled",false));
                scene.setCameraCycle(home.flag("camCycleEnabled",false));
                scene.setOrbit(home.flag("camOrbitEnabled",false));
            });
        }
        check(failures.length()==0,failures.toString());
    }

    void awaitCameraFrame(String preset,long requested) {
        NativeSceneView scene = home.scene;
        NativeSceneCameraPose target = NativeSceneCameraFlight.preset(preset);
        AtomicBoolean ready = new AtomicBoolean();
        long[] stable = {0,0};
        long deadline = SystemClock.uptimeMillis() + 6000;
        while (!ready.get() && SystemClock.uptimeMillis() < deadline) {
            runOnMainSync(() -> {
                android.view.TextureView texture = (android.view.TextureView) scene.getChildAt(0);
                android.graphics.SurfaceTexture surface = texture.getSurfaceTexture();
                if (surface == null || surface.getTimestamp() < requested) return;
                // A tiny capture checks the renderer is stationary and pairs the latched buffer with its pose.
                android.graphics.Bitmap image = scene.captureThumbnail(1);
                if (image == null) return;
                image.recycle();
                NativeSceneCameraPose pose = NativeSceneCameraPose.decode(scene.lastFramePose());
                if (pose == null || Math.abs(Math.IEEEremainder(pose.azimuth-target.azimuth,360)) >= .01
                        || Math.abs(pose.elevation-target.elevation) >= .01) return;
                // The last frame of motion can already have the destination pose.
                // Wait for the final full-quality buffer to reach the TextureView.
                if (stable[0] != surface.getTimestamp()) {
                    stable[0] = surface.getTimestamp();
                    stable[1] = SystemClock.uptimeMillis();
                } else if (SystemClock.uptimeMillis()-stable[1] >= 180) ready.set(true);
            });
            if (!ready.get()) SystemClock.sleep(32);
        }
        check(ready.get(),"No settled "+preset+" frame for "+home.trim()+": "+scene.lastFramePose());
    }

    private void checkDriving() {
        runOnMainSync(() -> home.onAction("openDriving"));
        SystemClock.sleep(450);
        try {
            checkVisible("driving");
            clickControl("Neve");
            checkSelected("Neve");
            runOnMainSync(() -> home.onAction("cycleDriveMode"));
            SystemClock.sleep(180);
            checkSelected("Normal");
            runOnMainSync(() -> home.onAction("cycleDriveMode"));
            SystemClock.sleep(180);
            checkSelected("Esportivo");
            runOnMainSync(() -> home.onAction("cycleDriveMode"));
            SystemClock.sleep(180);
            checkSelected("Eco");
            clickControl("EVP");
            checkSelected("EVP");
            clickControl("Conforto");
            checkSelected("Conforto");
            clickControl("Alto");
            clickControl("Pedal único, DESLIGADO");
            AtomicBoolean enabled = new AtomicBoolean();
            runOnMainSync(() -> enabled.set(byLabel(topLayer(),"Pedal único, LIGADO")!=null));
            check(enabled.get(),"One pedal did not engage");
            runOnMainSync(() -> home.onAction("cycleRegenMode"));
            SystemClock.sleep(180);
            checkSelected("Alto");
            runOnMainSync(() -> enabled.set(byLabel(topLayer(),"Pedal único, DESLIGADO")!=null));
            check(enabled.get(),"Recovery shortcut did not leave one pedal");
            clickControl("Normal");
        } finally {
            runOnMainSync(() -> home.closePopup());
        }
    }

    private void checkSelected(String name) {
        AtomicBoolean selected = new AtomicBoolean();
        AtomicBoolean tinted = new AtomicBoolean();
        runOnMainSync(() -> {
            View button = byLabel(topLayer(),name);
            selected.set(button!=null && button.isSelected() && button.isShown());
            if (!(button instanceof ViewGroup)) return;
            ViewGroup tile = (ViewGroup) button;
            for (int i = 0; i < tile.getChildCount(); i++) {
                View child = tile.getChildAt(i);
                if (child instanceof TextView && name.contentEquals(((TextView) child).getText())) {
                    tinted.set(((TextView) child).getCurrentTextColor() == home.desktop.accentColor());
                    break;
                }
            }
        });
        check(selected.get(),"Driving selection missing "+name);
        check(tinted.get(),"Driving selection differs from the desktop accent: "+name);
    }

    /** Keep the unscaled reference frame used for lens and rim coordinates. */
    private void cameraSnapshot(String name, android.graphics.Bitmap frame) throws java.io.IOException {
        snapshot("camera-check",name,frame);
    }

    void snapshot(String directory, String name, android.graphics.Bitmap frame) throws java.io.IOException {
        if (!wanted(name)) return;
        java.io.File dir = getTargetContext().getExternalFilesDir(directory);
        check(dir != null, "No preview storage for camera reference");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(dir, name + ".png"))) {
            check(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out), "Cannot save " + name);
        }
    }

    /** Snapshots are on ({@code -e snapshots true}), and {@code -e only <prefix>} names this one. */
    boolean wanted(String name) {
        String only = options.getString("only");
        return "true".equals(options.getString("snapshots")) && (only == null || name.startsWith(only));
    }

    /** Stock PHEV 34 on the reference 1920x720 display, both side presets. */
    private void checkRimMotion() throws java.io.IOException {
        check("phev34".equals(home.trim()) && "stock".equals(home.selectedWheel()), "Expected stock PHEV 34");
        NativeSceneView scene = home.scene;
        String saved = scene.lastFramePose();
        try {
            runOnMainSync(() -> {
                scene.setSpeedKmh(0);
                scene.setSteeringDegrees(0);
                scene.setOrbit(false);
                scene.setCameraCycle(false);
                scene.setNight(false);
            });
            for (String side : new String[]{"side","sideLeft"}) {
                runOnMainSync(() -> scene.setCameraPreset(side));
                SystemClock.sleep(1600);
                int[] speeds = {0,6,8,10,20,30,0};
                double[][] contrast = new double[2][speeds.length];
                for (int i=0;i<speeds.length;i++) {
                    int speed = speeds[i];
                    runOnMainSync(() -> scene.setSpeedKmh(speed));
                    SystemClock.sleep(550);
                    // Uniform sampling can hit the same spoke phase at a given speed.
                    // Cover more phases with a staggered interval on both sides.
                    int count = speed == 0 ? 1 : 16;
                    for (int sample = 0; sample < count; sample++) {
                        if (sample > 0) SystemClock.sleep(21 + (sample * 17) % 37);
                        android.graphics.Bitmap frame = sceneFrame();
                        try {
                            check(frame.getWidth()==1920 && frame.getHeight()==720,"Unexpected wheel test viewport");
                            if (sample == 0) cameraSnapshot("rim-" + side + "-" + (i == speeds.length - 1 ? "stop" : speed), frame);
                            // Fixed axle centers measured on the full-resolution
                            // stock car with the centered WebView side presets.
                            contrast[0][i] += spokeContrast(frame,843,412) / count;
                            contrast[1][i] += spokeContrast(frame,1076,412) / count;
                        } finally {
                            frame.recycle();
                        }
                    }
                }
                for (double[] samples : contrast) {
                    String detail = side + " " + java.util.Arrays.toString(samples);
                    Bundle status = new Bundle();
                    status.putString("rim", detail);
                    sendStatus(1, status);
                    check(samples[0] > 15 && samples[1] > .70*samples[0] && samples[2] > .70*samples[0],
                            "Lost low-speed spoke detail " + detail);
                    check(samples[4] < .80*samples[3] && samples[5] < .92*samples[4],
                            "No separate shutter and high-speed blur stages " + detail);
                    check(samples[6] > 1.45*samples[5], "Rim stayed blurred after stopping " + detail);
                }
            }
        } finally {
            runOnMainSync(() -> {
                scene.setSpeedKmh(0);
                if (saved != null) scene.restorePose(saved,null);
            });
        }
    }

    private static double spokeContrast(android.graphics.Bitmap frame,int cx,int cy) {
        // Measure local gradients in the spoke annulus. Exclude hub, tire and wheel arch.
        final int radius = 16, stride = 2 * radius + 2;
        int[] pixels = new int[stride * stride];
        frame.getPixels(pixels,0,stride,cx-radius,cy-radius,stride,stride);
        int sum = 0, count = 0;
        for (int y=-radius;y<=radius;y++) for (int x=-radius;x<=radius;x++) {
            int r2 = x*x+y*y;
            if (r2 < 16 || r2 > radius*radius) continue;
            int i = (y+radius)*stride+x+radius;
            int value = android.graphics.Color.green(pixels[i]);
            sum += Math.abs(value-android.graphics.Color.green(pixels[i+1]))
                    + Math.abs(value-android.graphics.Color.green(pixels[i+stride]));
            count++;
        }
        return (double)sum/count;
    }

    private String pickerFrame(NativeSceneView scene, String key) {
        runOnMainSync(() -> scene.setCameraPreset(key));
        SystemClock.sleep(1500);
        return scene.lastFramePose();
    }

    private void checkOpeningCamera(NativeSceneView scene, String manual, int panel, float fraction) {
        runOnMainSync(() -> scene.setOpening(panel, fraction));
        SystemClock.sleep(1650);
        String shown = scene.lastFramePose();
        NativeSceneCameraPose event = NativeSceneCameraPose.decode(shown);
        NativeSceneCameraPose picked = NativeSceneCameraPose.decode(manual);
        check(sameView(manual, shown) && event.hasFrame() && picked.hasFrame()
                && Math.abs(event.frameY - .5f) < .001f
                && Math.abs(event.frameX - picked.frameX) < .001f
                && Math.abs(event.frameDistance - picked.frameDistance) < .01f,
                "Event camera " + panel + " differs from picker " + manual + " vs " + shown);
    }

    private void checkEventOrbit() {
        NativeSceneView scene = home.scene;
        String saved = scene.lastFramePose();
        try {
            runOnMainSync(() -> {
                scene.setSpeedKmh(0);
                scene.setCameraCycle(false);
                scene.setOrbit(false);
                scene.setEventCamera(false);
            });
            String roof = pickerFrame(scene, "topSide");
            String rear = pickerFrame(scene, "rear");
            String doors = pickerFrame(scene, "top");
            String front = pickerFrame(scene, "front");
            runOnMainSync(() -> scene.setEventCamera(true));
            // Each opening overrides the preceding one, retaining the original return view.
            // The automatic shade takes 11.1 s. Use 6% so it shuts before the door.
            checkOpeningCamera(scene, roof, NativeSceneState.SHADE, .06f);
            checkOpeningCamera(scene, rear, NativeSceneState.TRUNK, .1f);
            checkOpeningCamera(scene, doors, 0, 1);
            runOnMainSync(() -> scene.setOrbit(true));
            SystemClock.sleep(350);
            NativeSceneCameraPose start = NativeSceneCameraPose.decode(scene.lastFramePose());
            check(start != null && start.elevation > 60, "Door did not trigger overhead camera");
            SystemClock.sleep(820);
            NativeSceneCameraPose end = NativeSceneCameraPose.decode(scene.lastFramePose());
            check(end != null && end.elevation > 60 && Math.IEEEremainder(start.azimuth-end.azimuth,360) > .55,
                    "Orbit stalled after opening camera flight");
            runOnMainSync(() -> scene.setOrbit(false));
            SystemClock.sleep(250);
            String stopped = scene.lastFramePose();
            SystemClock.sleep(400);
            check(sameView(stopped,scene.lastFramePose()),"Camera moved with orbit disabled");
            runOnMainSync(() -> {
                scene.setOpening(NativeSceneState.SHADE, 0);
                scene.setOpening(NativeSceneState.TRUNK, 0);
                scene.setOpening(0, 0);
            });
            SystemClock.sleep(1700);
            check(sameView(stopped, scene.lastFramePose()),
                    "Camera moved during the hold " + stopped + " vs " + scene.lastFramePose());
            SystemClock.sleep(3000);
            check(sameView(front,scene.lastFramePose()),"Closing did not restore pre-event camera");
            checkEventGesture(scene,front,doors,true);
            checkEventGesture(scene,front,doors,false);
        } finally {
            runOnMainSync(() -> {
                scene.setOpening(NativeSceneState.SHADE, 0);
                scene.setOpening(NativeSceneState.TRUNK, 0);
                scene.setOpening(0, 0);
                scene.setOrbit(false);
                scene.setEventCamera(false);
                if (saved != null) scene.restorePose(saved,null);
            });
        }
    }

    private void checkEventGesture(NativeSceneView scene,String front,String doors,boolean drag) {
        NativeSceneCameraPose from = NativeSceneCameraPose.decode(front);
        NativeSceneCameraPose top = NativeSceneCameraPose.decode(doors);
        if (drag) {
            // Catch the actual outbound flight, independently of the render cadence.
            runOnMainSync(() -> scene.setOpening(0,1));
            long deadline = SystemClock.uptimeMillis()+2500;
            NativeSceneCameraPose sample;
            do {
                SystemClock.sleep(16);
                sample = NativeSceneCameraPose.decode(scene.lastFramePose());
            } while ((sample==null || sample.elevation<from.elevation+5)
                    && SystemClock.uptimeMillis()<deadline);
            check(sample!=null && sample.elevation>=from.elevation+5 && sample.elevation<top.elevation-5,
                    "No intermediate door camera frame available for the drag");
        } else {
            // A fresh event after the interruption must rearm the overhead view.
            checkOpeningCamera(scene,doors,0,1);
        }
        AtomicBoolean handled = new AtomicBoolean();
        runOnMainSync(() -> {
            long start = SystemClock.uptimeMillis();
            float x = scene.getWidth()*.5f, y = scene.getHeight()*.5f;
            int[] actions = drag ? new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}
                    : new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP};
            for (int action : actions) {
                if (action==MotionEvent.ACTION_MOVE) x += scene.getHeight()/6f;
                MotionEvent event = MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,x,y,0);
                try {
                    // Same orbit input path, with hotspot actions suppressed.
                    if (!scene.handleSceneTouch(event,true)) return;
                } finally { event.recycle(); }
            }
            handled.set(true);
        });
        check(handled.get(),"Door camera gesture was not accepted");
        if (drag) SystemClock.sleep(2750);
        String selected = scene.lastFramePose();
        NativeSceneCameraPose pose = NativeSceneCameraPose.decode(selected);
        check(pose!=null && pose.hasFrame(),"Missing camera after door gesture");
        if (drag) {
            // Both axes share the same easing. Recover the yaw at interruption
            // from the preserved elevation, then account for the 60 degree drag.
            double progress = (pose.elevation-from.elevation)/(top.elevation-from.elevation);
            double expected = from.azimuth + progress*Math.IEEEremainder(top.azimuth-from.azimuth,360) - 60;
            check(progress>0 && progress<1 && Math.abs(Math.IEEEremainder(pose.azimuth-expected,360))<.2,
                    "Drag failed to interrupt the event flight " + selected);
        } else check(sameView(doors,selected),"Tap displaced the overhead camera");
        runOnMainSync(() -> scene.setOpening(0,0));
        // Allow door travel, the two-second hold and a full unwanted return flight.
        SystemClock.sleep(4700);
        String closed = scene.lastFramePose();
        NativeSceneCameraPose after = NativeSceneCameraPose.decode(closed);
        check(sameView(selected,closed) && after.hasFrame()
                        && Math.abs(after.frameDistance-pose.frameDistance)<.01,
                (drag ? "Drag" : "Tap")+" lost its view after closing "+selected+" vs "+closed);
    }

    private void checkDamping() {
        runOnMainSync(() -> {
            home.scene.setCameraPreset("front");
            home.scene.setOrbit(false);
            home.scene.setCameraCycle(false);
        });
        SystemClock.sleep(1600);
        String initial = home.scene.lastFramePose();
        checkFovDolly(initial);
        runOnMainSync(() -> {
            long start = SystemClock.uptimeMillis();
            for (int action : new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP}) {
                MotionEvent event = MotionEvent.obtain(start,start,action,action==MotionEvent.ACTION_DOWN ? 960 : 780,260,0);
                try { activity.dispatchTouchEvent(event); } finally { event.recycle(); }
            }
        });
        SystemClock.sleep(180);
        String partial = home.scene.lastFramePose();
        SystemClock.sleep(2100);
        String end = home.scene.lastFramePose();
        check(!sameView(initial,partial) && !sameView(partial,end),"Camera did not coast after release");
        NativeSceneCameraPose start = NativeSceneCameraPose.decode(initial);
        NativeSceneCameraPose finish = NativeSceneCameraPose.decode(end);
        double expected = 180.0*360/home.scene.getHeight();
        check(start!=null && finish!=null &&
                Math.abs(Math.IEEEremainder(finish.azimuth-start.azimuth-expected,360))<.1,
                "Damping lost part of the gesture");
        check(Math.abs(start.frameDistance - finish.frameDistance) < .01,
                "Manual orbit changed the camera radius " + initial + " vs " + end);
        long frames = home.scene.getRenderedFrameCount();
        SystemClock.sleep(460);
        check(frames==home.scene.getRenderedFrameCount(),"Orbit did not settle");
        checkFovDolly(end);
    }

    private void checkFovDolly(String original) {
        NativeSceneCameraPose pose = NativeSceneCameraPose.decode(original);
        check(pose != null && pose.hasFrame(), "Missing camera before FOV change");
        double reach = pose.frameDistance * Math.tan(Math.toRadians(pose.frameFov / 2));
        try {
            for (float degrees : new float[]{25, 50, 25}) {
                runOnMainSync(() -> home.scene.setCameraFov(degrees));
                SystemClock.sleep(240);
                // On API 28 a static TextureView may latch the last frame after its
                // callback. Sample the displayed bitmap and its timestamp together.
                sceneFrame().recycle();
                String encoded = home.scene.lastFramePose();
                NativeSceneCameraPose frame = NativeSceneCameraPose.decode(encoded);
                check(sameView(original, encoded) && frame.frameFov == degrees
                                && Math.abs(frame.frameDistance * Math.tan(Math.toRadians(degrees / 2)) / reach - 1) < .01,
                        "FOV changed framing " + original + " vs " + encoded);
            }
        } finally {
            runOnMainSync(() -> home.scene.setCameraFov(pose.frameFov));
        }
    }


    private void checkFogSelection() throws Exception {
        String key = "h6_fog_v2";
        String previous = home.legacyPreference(key,"");
        String savedTrim = home.trim();
        try {
            for (String trim : new String[]{"phev34","gt"}) {
                if (!home.trim().equals(trim)) loadTrim(trim);
                runOnMainSync(() -> {
                    home.desktop.setLegacyPreference(key,"");
                    home.scene.setFogAssignments("");
                    home.scene.setEventCamera(false);
                });
                for (boolean rear : new boolean[]{false,true}) {
                    runOnMainSync(() -> home.onAction("lights"));
                    SystemClock.sleep(550);
                    View[] prompt = new View[1];
                    long requested = System.nanoTime();
                    runOnMainSync(() -> {
                        View trigger = byLabel(topLayer(),rear ? "Neblina traseira" : "Neblina dianteira");
                        if (trigger != null && trigger.performLongClick()) {
                            prompt[0] = byLabel(home,rear ? "Toque na lente traseira   ·   Cancelar"
                                    : "Toque na lente dianteira   ·   Cancelar");
                        }
                    });
                    check(prompt[0]!=null,"Fog selection did not start");
                    awaitCameraFrame(rear ? "rear" : "front",requested);
                    String before = home.legacyPreference(key,"");
                    if ("true".equals(options.getString("snapshots"))) {
                        android.graphics.Bitmap frame = sceneFrame();
                        try { cameraSnapshot(trim + (rear ? "-rear" : "-front"), frame); }
                        finally { frame.recycle(); }
                    }
                    // 1920 x 720 Focus, centered front/rear presets. Check
                    // the negative point on the glass before the actual lens.
                    boolean gt = "gt".equals(trim);
                    int x = rear ? 960 : gt ? 881 : 887;
                    int y = rear ? (gt ? 425 : 426) : (gt ? 402 : 421);
                    for (int i=0;i<(rear ? 2 : 3);i++) {
                        boolean windshield = i==0;
                        runOnMainSync(() -> {
                            tapWindow(windshield ? 960 : x,windshield ? 318 : y);
                            check(!prompt[0].isEnabled(),"Touch did not reach fog selection "+trim+" rear="+rear);
                        });
                        AtomicBoolean complete = new AtomicBoolean();
                        long deadline = SystemClock.uptimeMillis() + 3000;
                        while (!complete.get() && SystemClock.uptimeMillis() < deadline) {
                            runOnMainSync(() -> complete.set(prompt[0].isEnabled() || !prompt[0].isAttachedToWindow()));
                            if (!complete.get()) SystemClock.sleep(32);
                        }
                        check(complete.get(),"Fog tap did not complete "+trim+" rear="+rear);
                        String next = home.legacyPreference(key,"");
                        if (windshield) {
                            check(next.equals(before),"Windshield accepted as a lens");
                        } else if (i==1) {
                            check(!before.equals(next),"Lens tap missed "+trim+" rear="+rear);
                            // The first front tap removes the factory-assigned emitter and the second restores it.
                            if (!rear) check(new JSONObject(next).getJSONArray("fogFront").length()==0,
                                    "Front lens remained assigned");
                        }
                    }
                    String selected = home.legacyPreference(key,"");
                    check(!before.equals(selected),"No fog lens selected "+trim+" rear="+rear);
                    JSONArray ids = new JSONObject(selected).getJSONArray(rear ? "fogRear" : "fogFront");
                    if (rear) {
                        check(ids.length() == 1 && ids.getString(0).contains("|f"),"Missing rear fog face " + trim);
                    } else {
                        String factory = gt ? "13_Headlight_Map_c_f_5|Fog Front" : "BuildingMesh-00026|HeadlightMain";
                        check(ids.length() == 1 && factory.equals(ids.getString(0)), "Wrong front emitter " + trim);
                    }
                }
            }
        } finally {
            runOnMainSync(() -> {
                home.onBack();
                home.desktop.setLegacyPreference(key,previous);
                home.scene.setFogAssignments(previous);
                home.scene.setEventCamera(home.flag("camEventEnabled",false));
            });
            if (!savedTrim.equals(home.trim())) loadTrim(savedTrim);
        }
    }

    private void adjustMotionSliders() {
        for (String slider : new String[]{"Velocidade","Direção"}) {
            AtomicBoolean touched = new AtomicBoolean();
            runOnMainSync(() -> {
                View view = byLabel(topLayer(),slider);
                int[] location = new int[2];
                if (view==null || !view.isShown()) return;
                view.getLocationInWindow(location);
                touched.set(tapWindow(location[0]+view.getWidth()*.7f,location[1]+view.getHeight()*.5f));
            });
            check(touched.get(),"Could not adjust "+slider);
        }
    }

    private void awaitMotionSliders(int speed,int tenths) {
        int[] actual = {-1,-1};
        String[] label = {""};
        String expected = Math.abs(speed) + " km/h" + (speed < 0 ? " ↩" : "");
        for (int attempt=0;attempt<40;attempt++) {
            SystemClock.sleep(50);
            runOnMainSync(() -> {
                View velocity = byLabel(topLayer(),"Velocidade");
                View steering = byLabel(topLayer(),"Direção");
                if (velocity instanceof android.widget.SeekBar && steering instanceof android.widget.SeekBar
                        && velocity.isShown() && steering.isShown()) {
                    actual[0] = ((android.widget.SeekBar)velocity).getProgress();
                    actual[1] = ((android.widget.SeekBar)steering).getProgress()-350;
                    ViewGroup group = (ViewGroup)velocity.getParent();
                    TextView caption = (TextView)group.getChildAt(group.indexOfChild(velocity)-1);
                    label[0] = caption.getText().toString();
                    check(((android.widget.SeekBar)velocity).getMax()==200,"Wrong manual speed limit");
                }
            });
            if (actual[0]==Math.min(200,Math.max(0,speed)) && actual[1]==tenths
                    && Math.round(home.scene.motionSpeedKmh())==speed && label[0].endsWith(" "+expected)
                    && home.scene.steeringTenths()==tenths) return;
        }
        check(false,"Motion sliders expected "+speed+"/"+tenths+" got "+actual[0]+"/"+actual[1]
                +" scene "+home.scene.motionSpeedKmh()+"/"+home.scene.steeringTenths()+" label "+label[0]);
    }

    private void checkSpeedDrag() {
        runOnMainSync(() -> {
            android.widget.SeekBar bar = (android.widget.SeekBar)byLabel(topLayer(),"Velocidade");
            float before = home.number("motionSpeed",0);
            int width = bar.getWidth()-bar.getPaddingLeft()-bar.getPaddingRight();
            long down = SystemClock.uptimeMillis();
            int[] actions = {MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP};
            for (int i=0;i<actions.length;i++) {
                float x = bar.getPaddingLeft()+width*(i==0 ? .354f : .356f);
                MotionEvent event = MotionEvent.obtain(down,down+16L*i,actions[i],x,bar.getHeight()*.5f,0);
                try { check(bar.dispatchTouchEvent(event),"Manual speed gesture was lost"); }
                finally { event.recycle(); }
                check(bar.getProgress()==(i==0 ? 70 : 72),"Wrong manual speed step");
                if (i<2) check(home.number("motionSpeed",0)==before,"Unfinished drag reached preferences");
            }
            check(!bar.isPressed() && Math.round(home.number("motionSpeed",0)*40)==72,
                    "Speed release did not persist the final preview");
        });
    }

    private void checkMotionSliders() {
        String speed = "car.basic.vehicle_speed", steering = "car.basic.steering_wheel_angle";
        String oldSpeed = home.read(speed), oldSteering = home.read(steering);
        Object priorSpeed = home.desktop.store.options.opt("motionSpeed");
        Object priorAngle = home.desktop.store.options.opt("wheelAngle");
        float initialSpeed = home.scene.motionSpeedKmh();
        int initialAngle = home.scene.steeringTenths();
        try {
            runOnMainSync(() -> {
                home.onAction("speed");
                home.setSignal(speed,"0");
                home.setSignal(steering,"0");
            });
            SystemClock.sleep(500);
            runOnMainSync(() -> {
                home.setSignal(speed,"42.8");
                home.setSignal(steering,"143");
            });
            awaitMotionSliders(43,-100);
            checkSpeedDrag();
            awaitMotionSliders(72,-100);
            adjustMotionSliders();
            int manualSpeed = Math.round(home.number("motionSpeed",0)*40);
            int manualAngle = Math.round(home.number("wheelAngle",0)*10);
            check(manualSpeed>43 && manualAngle>0,"Motion gestures did not override telemetry");
            // Repeated samples keep both previews. New values release them independently.
            runOnMainSync(() -> {
                home.setSignal(speed,"42.8");
                home.setSignal(steering,"143");
            });
            SystemClock.sleep(250);
            awaitMotionSliders(manualSpeed,manualAngle);
            runOnMainSync(() -> home.setSignal(speed,"20"));
            awaitMotionSliders(20,manualAngle);
            runOnMainSync(() -> home.setSignal(steering,"-143"));
            awaitMotionSliders(20,100);
            runOnMainSync(() -> home.setSignal(speed,"-20"));
            awaitMotionSliders(-20,100);
            runOnMainSync(() -> home.setSignal(speed,"212"));
            awaitMotionSliders(212,100);
            runOnMainSync(() -> home.setSignal(speed,"0"));
            awaitMotionSliders(0,100);
            check(Math.round(home.number("motionSpeed",0)*40)==manualSpeed
                    && Math.round(home.number("wheelAngle",0)*10)==manualAngle,
                    "Telemetry overwrote manual motion preferences");
            // In reverse the thumb already sits at zero. A tap here is still a manual override.
            runOnMainSync(() -> home.setSignal(speed,"-20"));
            awaitMotionSliders(-20,100);
            runOnMainSync(() -> {
                View velocity = byLabel(topLayer(),"Velocidade");
                int[] location = new int[2];
                velocity.getLocationInWindow(location);
                check(tapWindow(location[0]+velocity.getPaddingLeft(),location[1]+velocity.getHeight()*.5f),
                        "Pinned speed thumb did not receive the tap");
            });
            awaitMotionSliders(0,100);
            check(home.number("motionSpeed",-1)==0,"Tapping zero during reverse did not save the preview");
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                home.put("motionSpeed",priorSpeed);
                home.put("wheelAngle",priorAngle);
                home.setSignal(speed,oldSpeed);
                home.setSignal(steering,oldSteering);
                if (oldSpeed.isEmpty() && initialSpeed!=0) home.scene.setSpeedKmh(initialSpeed);
                if (oldSteering.isEmpty()) home.scene.setSteeringDegrees(initialAngle/10f);
            });
        }
    }

    private void checkWheelFinish(boolean manual,int metalness) {
        AtomicBoolean matches = new AtomicBoolean();
        runOnMainSync(() -> {
            View root = topLayer();
            View toggle = byLabel(root,"Personalizar acabamento");
            View color = byLabel(root,"Cor da roda");
            View metal = byLabel(root,"Metalizado do aro");
            View rough = byLabel(root,"Rugosidade do aro");
            matches.set(toggle!=null && toggle.isSelected()==manual && toggle.isEnabled()
                    && color!=null && color.isEnabled()==manual
                    && metal instanceof android.widget.SeekBar && metal.isEnabled()==manual
                    && ((android.widget.SeekBar)metal).getProgress()==metalness
                    && rough instanceof android.widget.SeekBar && rough.isEnabled()==manual
                    && home.flag("wheelTintOverride",!manual)==manual);
        });
        check(matches.get(),"Wheel finish controls missing or inconsistent with manual tint="+manual);
    }

    private void checkImportedEnvironment() {
        Object active = home.desktop.store.options.opt("hdriKey");
        Object imported = home.desktop.store.options.opt("nativeImportedHdri");
        // An invalid path in our private provider fails deterministically without a picker or grants.
        String missing = "content://"+TripExportProvider.authority(activity)+"/missing.hdr";
        AtomicBoolean ok = new AtomicBoolean();
        try {
            runOnMainSync(() -> {
                home.put("hdriKey",missing);
                home.onAction("env");
            });
            waitForIdleSync();
            runOnMainSync(() -> {
                View custom = byLabel(topLayer(),"HDR importado");
                ok.set(custom!=null && custom.isSelected() && custom.isEnabled());
            });
            check(ok.get(),"Previously imported HDR missing from environment choices");
            clickControl("Estúdio");
            runOnMainSync(() -> {
                View custom = byLabel(topLayer(),"HDR importado");
                ok.set(custom!=null && custom.performClick() && home.environment.loading()
                        && !custom.isEnabled() && !custom.isSelected());
            });
            check(ok.get(),"Reusing the imported file must wait for renderer validation");
            for (int i=0;i<100;i++) {
                runOnMainSync(() -> ok.set(!home.environment.loading()));
                if (ok.get()) break;
                SystemClock.sleep(50);
            }
            check(ok.get(),"HDR validation did not finish");
            runOnMainSync(() -> {
                View custom = byLabel(topLayer(),"HDR importado");
                View studio = byLabel(topLayer(),"Estúdio");
                ok.set(custom!=null && !custom.isSelected() && custom.isEnabled()
                        && studio!=null && studio.isSelected()
                        && "studio".equals(home.read("app.viewer.scene"))
                        && "studio".equals(home.environment.active())
                        && missing.equals(home.environment.imported()));
            });
            check(ok.get(),"Unreadable HDR replaced the active environment or its highlight");
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                home.put("hdriKey",active);
                home.put("nativeImportedHdri",imported);
                home.applySavedEnvironment();
                home.setSignal("app.viewer.scene",home.environment.active());
            });
        }
    }

    private void checkAppearance() {
        String[] keys = {"carColor","windowTint","wheelColor","wheelTintOverride","wheelMetalness",
                "wheelRoughness","wheelAngle","motionSpeed"};
        Object[] prior = new Object[keys.length];
        runOnMainSync(() -> {
            for (int i=0;i<keys.length;i++) prior[i]=home.desktop.store.options.opt(keys[i]);
            home.put("wheelTintOverride",true);
            home.put("wheelMetalness",.15f);
            home.put("windowTint",.95f);
            home.onAction("paint");
        });
        SystemClock.sleep(550);
        try {
            checkWheelFinish(true,15);
            clickControl("Personalizar acabamento");
            checkWheelFinish(false,15);
            AtomicBoolean independent = new AtomicBoolean();
            runOnMainSync(() -> {
                View body = byLabel(topLayer(),"Metalizado");
                View roughness = byLabel(topLayer(),"Rugosidade");
                independent.set(body!=null && body.isEnabled() && roughness!=null && roughness.isEnabled());
            });
            check(independent.get(),"Disabling wheel tint blocked the body finish controls");
            clickControl("Rodas");
            checkVisible("wheels");
            checkWheelFinish(false,15);
            clickControl("Personalizar acabamento");
            clickControl("Pintura");
            checkVisible("paint");
            checkWheelFinish(true,15);
            clickControl("Vermelho Granada");
            check("#8B0000".equals(home.read("app.viewer.paint")),"Swatch was modified by rendering");
            clickControl("Redefinir cores");
            SystemClock.sleep(400);
            check("stock".equals(home.pref("carColor","")) && "#F4F5F7".equals(home.read("app.viewer.paint"))
                    && !home.flag("wheelTintOverride",true) && home.number("windowTint",0)==.5f
                    && home.number("wheelMetalness",0)==1 && home.number("wheelRoughness",0)==.14f,
                    "Body, tint and wheel reset diverged");
            AtomicBoolean white = new AtomicBoolean();
            runOnMainSync(() -> {
                View chip = findLabel(topLayer(),"Branco Ágata",false);
                white.set(chip!=null && chip.isShown() && chip.isSelected());
            });
            check(white.get(),"Stock material did not select the white paint chip");
            checkWheelFinish(false,100);
            runOnMainSync(() -> {
                home.closePopup();
                home.onAction("speed");
            });
            SystemClock.sleep(600);
            adjustMotionSliders();
            float steer = home.number("wheelAngle",0);
            check(steer>0 && home.number("motionSpeed",0)>0,"Simulated movement missing");
            clickControl("Parar");
            checkVisible("speed");
            check(home.number("wheelAngle",0)==steer && home.number("motionSpeed",-1)==0,
                    "Stopping also reset the steering");
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                for (int i=0;i<keys.length;i++) home.put(keys[i],prior[i]);
                home.applyAppearance();
                home.scene.setSteeringDegrees(home.number("wheelAngle",0));
                home.scene.setSpeedKmh(home.number("motionSpeed",0)*40);
            });
        }
    }

    /** Independent display callback counter. Keep it out of the paired CPU measurements. */
    private void checkFrameCadence() throws Exception {
        class Counter implements Choreographer.FrameCallback {
            int frames;
            long first,last;
            @Override public void doFrame(long now) {
                if (frames++==0) first=now;
                last=now;
                Choreographer.getInstance().postFrameCallback(this);
            }
        }
        for (boolean driving : new boolean[]{false,true,false}) {
            Counter display = new Counter();
            runOnMainSync(() -> {
                main.removeCallbacks(drive);
                home.scene.setOrbit(false);
                home.scene.setCameraCycle(false);
                home.scene.setSpeedKmh(0);
                home.scene.setSteeringDegrees(0);
                if (driving) drive.run();
            });
            SystemClock.sleep(1700);
            runOnMainSync(() -> Choreographer.getInstance().postFrameCallback(display));
            home.scene.beginMeasurement();
            SystemClock.sleep(4500);
            JSONObject sample = home.scene.endMeasurement();
            runOnMainSync(() -> Choreographer.getInstance().removeFrameCallback(display));
            check(display.frames>2,"Missing Android frame callbacks");
            double hz = 1e9*(display.frames-1)/(display.last-display.first);
            sample.put("displayHz",hz).put("driving",driving);
            Bundle snapshot = new Bundle();
            snapshot.putString("cadence",sample.toString());
            sendStatus(1,snapshot);
            check(driving ? sample.getDouble("fps")>0 : sample.getLong("frames")<=1,
                    "Unexpected render loop activity "+sample);
        }
    }

    private void checkClimateWidth() {
        String key = "h6_climate_popup_wide";
        String previous = home.legacyPreference(key,"0");
        runOnMainSync(() -> {
            home.desktop.setLegacyPreference(key,"0");
            home.onCard("climate");
        });
        SystemClock.sleep(620);
        try {
            for (int phase=0;phase<3;phase++) {
                if (phase>0) {
                    clickControl("Alternar largura");
                    SystemClock.sleep(410);
                }
                boolean expanded = phase==1;
                AtomicBoolean matched = new AtomicBoolean();
                runOnMainSync(() -> {
                    View panel = topLayer();
                    View side = byLabel(panel,"QUALIDADE DO AR");
                    View primary = panel.findViewWithTag("climate:airflow");
                    if (primary==null || !primary.isShown() || primary.getWidth()==0) return;
                    if (!expanded) matched.set(side==null || !side.isShown());
                    else if (side!=null && side.isShown()) {
                        int[] a = new int[2], b = new int[2];
                        primary.getLocationInWindow(a);
                        side.getLocationInWindow(b);
                        matched.set(b[0] >= a[0]+primary.getWidth() && byLabel(panel,"AJUSTES")!=null);
                    }
                });
                check(matched.get(),"Incorrect climate sidebar layout, expanded="+expanded);
            }
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                home.desktop.setLegacyPreference(key,previous);
            });
        }
    }

    private void checkAlternateRange() {
        String key = NativePanelRange.SOURCE;
        String previous = home.pref(key,null);
        android.graphics.Bitmap[] cards = new android.graphics.Bitmap[4];
        try {
            runOnMainSync(() -> home.onCard("range"));
            SystemClock.sleep(480);
            clickControl("Ajustes");
            clickControl("Veículo");
            cards[0] = rangeCard();
            clickControl("Histórico");
            cards[1] = rangeCard();
            check(!cards[0].sameAs(cards[1]),"Vehicle and historical demo ranges are identical");
            clickControl("Alternar");
            runOnMainSync(() -> home.closePopup());
            for (int i=2;i<4;i++) {
                // No injected telemetry. Verify two consecutive five-second boundaries.
                SystemClock.sleep(5600 - System.currentTimeMillis()%5000);
                int phase = (int)(System.currentTimeMillis()/5000%2);
                cards[i] = rangeCard();
                check(cards[i].sameAs(cards[phase]),"Wrong range source on the stationary rail, phase "+phase);
            }
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                home.put(key,previous);
            });
            for (android.graphics.Bitmap card : cards) if (card!=null) card.recycle();
        }
    }

    private android.graphics.Bitmap rangeCard() {
        SystemClock.sleep(420);
        android.graphics.Bitmap[] snapshot = new android.graphics.Bitmap[1];
        runOnMainSync(() -> {
            View card = activity.getWindow().getDecorView().findViewWithTag("bottomCard:range");
            if (card==null || !card.isShown() || card.getWidth()==0 || card.getHeight()==0) return;
            snapshot[0] = android.graphics.Bitmap.createBitmap(card.getWidth(),card.getHeight(),
                    android.graphics.Bitmap.Config.ARGB_8888);
            card.draw(new android.graphics.Canvas(snapshot[0]));
        });
        check(snapshot[0]!=null,"Missing range card");
        return snapshot[0];
    }

    private void checkPowerArt() throws java.io.IOException {
        String previous = home.read("app.viewer.model");
        runOnMainSync(() -> home.onCard("power"));
        SystemClock.sleep(570);
        try {
            checkVisible("power");
            verifyPower("gt","v1|hybrid|1|1|-1|legacy","64.5","Híbrido",true);
            verifyPower("phev34","v1|regen|0|0|-1","64.5","Regenerando",true);
            verifyPower("phev19","v1|ev|0|0|1","64.5","Elétrico",false);
            verifyPower("phev34","v1|charge|0|0|0","12.5","Carregando",true);
            verifyPower("phev34","v1|charge|0|0|0","100","Carregado",false);
            verifyPower("phev34","v1|idle|1|0|0","64","Motor carregando",true);
            verifyPower("hev","v1|charge|0|0|0","12.5","Parado",false);
            verifyPower("phev34","v1|unknown|0|0|1","12.5","Fluxo indisponível",false);
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                home.setSignal("app.viewer.model",previous);
            });
        }
    }

    private void verifyPower(String trim,String packet,String soc,String state,boolean moving) throws java.io.IOException {
        runOnMainSync(() -> {
            home.setSignal("app.viewer.model",trim);
            home.setSignal(NativePanels.SOC,soc);
            home.setSignal(NativePanels.FLOW,packet);
        });
        SystemClock.sleep(530);
        android.graphics.Bitmap[] frames = new android.graphics.Bitmap[2];
        try {
            for (int i=0;i<2;i++) {
                int index = i;
                runOnMainSync(() -> {
                    View diagram = topLayer().findViewWithTag("power:diagram");
                    if (diagram==null || !diagram.isShown() || byLabel(topLayer(),state)==null) return;
                    String label = String.valueOf(diagram.getContentDescription());
                    if (!label.startsWith("Diagrama de energia") || !label.contains(Math.round(Double.parseDouble(soc))+"%")) return;
                    frames[index] = android.graphics.Bitmap.createBitmap(diagram.getWidth(),diagram.getHeight(),
                            android.graphics.Bitmap.Config.ARGB_8888);
                    diagram.draw(new android.graphics.Canvas(frames[index]));
                });
                check(frames[i]!=null,"Missing diagram or state "+trim+" "+state);
                if (i==0) SystemClock.sleep(230);
            }
            boolean animated = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled();
            check(!frames[0].sameAs(frames[1])==(moving && animated),"Unexpected motion in "+trim+" "+state+" "+soc);
            String id = trim + "-" + packet.split("\\|")[1] + "-" + soc;
            for (int i=0; i<frames.length; i++) snapshot("power-motion", id + "-" + i, frames[i]);
        } finally {
            for (android.graphics.Bitmap frame : frames) if (frame!=null) frame.recycle();
        }
    }

    private void checkSimulationTargets() {
        String mirrors = NativeSceneState.Signal.MIRROR_FOLD.key;
        String[] signals = {NativePanelStatus.DOORS,NativePanelStatus.WINDOWS,mirrors,
                NativePanelStatus.SUN,NativePanelStatus.SHADE};
        String[] reported = {"{1,0,0,0,0,5}","{3,1,1,1}","0","200","0"};
        String[] labels = {"Simulação · Porta Dianteira E","Simulação · Porta-malas",
                "Simulação · Vidro DE","Simulação · Retrovisores","Simular teto e cortina"};
        String[] keys = {"doorFLOpen","trunkOpen","windowFL","mirrorsOpen","sunroofOpen","curtainOpen"};
        String[] before = new String[signals.length];
        Object[] saved = new Object[keys.length];
        int[] original = new int[NativeSceneState.MIRRORS+1];
        home.scene.openingTargets().copyInto(original);
        try {
            runOnMainSync(() -> {
                for (int i=0;i<keys.length;i++) saved[i] = home.desktop.store.options.opt(keys[i]);
                for (int i=0;i<signals.length;i++) before[i] = home.read(signals[i]);
                // Open the menu after the door report. The other reports arrive while it is open.
                home.setSignal(signals[0],reported[0]);
            });
            int[] target = new int[original.length];
            for (int attempt=0;attempt<40;attempt++) {
                home.scene.openingTargets().copyInto(target);
                if (target[0]==100 && target[NativeSceneState.TRUNK]==100) break;
                SystemClock.sleep(50);
            }
            runOnMainSync(() -> {
                home.onAction("doors");
                for (int i=1;i<signals.length;i++) home.setSignal(signals[i],reported[i]);
            });
            AtomicBoolean selected = new AtomicBoolean();
            for (int attempt=0;attempt<40 && !selected.get();attempt++) {
                SystemClock.sleep(50);
                runOnMainSync(() -> {
                    for (String label : labels) {
                        View button = byLabel(topLayer(),label);
                        if (button==null || !button.isSelected()) return;
                    }
                    selected.set(true);
                });
            }
            check(selected.get(),"Simulated doors, hatch, windows, mirrors or roof missed a live target");
            runOnMainSync(() -> {
                for (int i=0;i<keys.length;i++) {
                    check(java.util.Objects.equals(saved[i],home.desktop.store.options.opt(keys[i])),
                            "A vehicle report overwrote a local preview "+keys[i]);
                }
                for (String label : labels) byLabel(topLayer(),label).performClick();
                for (String key : keys) check(home.number(key,-1)==0,"First tap did not close "+key);
                for (int i=0;i<signals.length;i++) {
                    check(reported[i].equals(home.read(signals[i])),"Simulation changed "+signals[i]);
                }
            });
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                for (int i=0;i<keys.length;i++) home.put(keys[i],saved[i]);
                for (int i=0;i<signals.length;i++) home.setSignal(signals[i],before[i]);
                for (int i=0;i<original.length;i++) home.scene.setOpening(i,original[i]/100f);
            });
        }
    }

    private void checkOpenings() {
        NativePanelStatusOpeningCheck.verify(this,home);
        runOnMainSync(() -> {
            String[] keys = {"doorFLOpen","doorFROpen","doorRLOpen","doorRROpen","trunkOpen",
                    "windowFL","windowFR","windowRL","windowRR","sunroofOpen","curtainOpen"};
            Object[] saved = new Object[keys.length];
            float[] openingLevels = new float[keys.length];
            for (int i=0;i<keys.length;i++) {
                saved[i] = home.desktop.store.options.opt(keys[i]);
                float fallback = i>=NativeSceneState.WINDOWS && i<NativeSceneState.ROOF
                        ? home.number("windowsOpen",0) : 0;
                openingLevels[i] = home.number(keys[i],fallback)/100f;
            }
            String[] signals = {NativePanelStatus.DOORS,NativePanelStatus.WINDOWS,NativePanelStatus.SUN,
                    NativePanelStatus.SHADE};
            String[] before = new String[signals.length];
            for (int i=0;i<signals.length;i++) before[i] = home.read(signals[i]);

            try {
                home.onAction("doors");
                View panel = topLayer();
                java.util.function.Function<String,View> control = label -> {
                    View found = byLabel(panel,label);
                    check(found!=null && found.isClickable(),"Missing opening control "+label);
                    return found;
                };
                View allBody = control.apply("Simular portas, porta-malas, teto e cortina");
                View roof = control.apply("Simular teto e cortina");
                View allWindows = control.apply("Simular todos os vidros");
                String[] windowLabels = {"Vidro DE","Vidro DD","Vidro TE","Vidro TD"};
                View[] windows = new View[windowLabels.length];
                for (int i=0;i<windows.length;i++) windows[i] = control.apply("Simulação · "+windowLabels[i]);

                windows[0].performClick();
                check(windows[0].isSelected(),"Individual window did not open");
                allWindows.performClick();
                for (int i=0;i<windows.length;i++) {
                    check(!windows[i].isSelected() && home.number(keys[NativeSceneState.WINDOWS+i],-1)==0,
                            "Mixed window state did not close together");
                }
                allWindows.performClick();
                for (int i=0;i<windows.length;i++) {
                    check(windows[i].isSelected() && home.number(keys[NativeSceneState.WINDOWS+i],-1)==100,
                            "Window selector did not open together");
                }

                roof.performClick();
                check(home.number("sunroofOpen",-1)==100 && home.number("curtainOpen",-1)==100,
                        "Roof and shade did not open together");
                allBody.performClick();
                allBody.performClick();
                for (int i=0;i<keys.length;i++) {
                    check(home.number(keys[i],-1)==100,"Body shortcut did not open "+keys[i]);
                }
                roof.performClick();
                check(home.number("sunroofOpen",-1)==0 && home.number("curtainOpen",-1)==0
                                && home.number("trunkOpen",-1)==100,
                        "Roof shortcut changed the body group");
                allBody.performClick();
                for (int i=0;i<keys.length;i++) {
                    int expected = i>=NativeSceneState.WINDOWS && i<NativeSceneState.ROOF ? 100 : 0;
                    check(home.number(keys[i],-1)==expected,"Body shortcut closed the wrong opening "+keys[i]);
                }
                for (int i=0;i<signals.length;i++) {
                    check(android.text.TextUtils.equals(before[i],home.read(signals[i])),
                            "Simulated opening changed the confirmed vehicle signal "+signals[i]);
                }
            } finally {
                home.closePopup();
                for (int i=0;i<keys.length;i++) {
                    home.put(keys[i],saved[i]);
                    home.scene.setOpening(i,openingLevels[i]);
                }
            }
        });
    }

    private void checkStatusArt() {
        runOnMainSync(() -> home.onCard("status"));
        SystemClock.sleep(740);
        try {
            checkVisible("status");
            int min = Integer.MAX_VALUE, max = 0;
            for (int sample=0;sample<14;sample++) {
                int[] red = new int[1];
                runOnMainSync(() -> {
                    View view = topLayer().findViewWithTag("status:diagram");
                    if (view==null || !view.isShown()) return;
                    int w = view.getWidth(), h = view.getHeight();
                    android.graphics.Bitmap pixels = android.graphics.Bitmap.createBitmap(w,h,android.graphics.Bitmap.Config.ARGB_8888);
                    view.draw(new android.graphics.Canvas(pixels));
                    for (int y=h/2-8;y<h/2+4;y++) for (int x=w/2-15;x<w/2-5;x++) {
                        int argb = pixels.getPixel(x,y);
                        red[0] = Math.max(red[0],(argb>>16&255)-(argb>>8&255));
                    }
                    pixels.recycle();
                });
                min = Math.min(min,red[0]);
                max = Math.max(max,red[0]);
                SystemClock.sleep(73);
            }
            check(max>120,"Front belt marker missing");
            if (android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled())
                check(max-min>60,"Seat belt warning did not pulse "+min+".."+max);
            clickControl("Ventilar");
            clickControl("Metade");
            check("200.0".equals(home.read(NativePanelStatus.SUN)) &&
                    "50.0".equals(home.read(NativePanelStatus.SHADE)),"Glass and shade controls overlap");
        } finally {
            runOnMainSync(() -> home.closePopup());
        }
    }

    // The PHEV 34 reference uses frontTopSide at 1920 x 720. These two
    // rectangles lie on the visible faces of the rims, beyond the tread.
    private enum BandTone { HYBRID, DRIVE, REGEN }
    private int[] idleFront, idleRear;

    private void checkPowerBands(String name, android.graphics.Bitmap image) {
        if (image.getWidth() != 1920 || image.getHeight() != 720 || name.equals("body")) return;
        int[] front = new int[38 * 48], rear = new int[30 * 56];
        image.getPixels(front, 0, 38, 905, 443, 38, 48);
        image.getPixels(rear, 0, 30, 1104, 357, 30, 56);
        if (name.equals("idle")) {
            idleFront = front;
            idleRear = rear;
            return;
        }
        if (name.equals("charge")) return; // A separate floor ring crosses the rear region.
        int frontGain = bandPixels(front, idleFront, name.equals("mixed") ? BandTone.HYBRID : BandTone.DRIVE);
        int rearGain = bandPixels(rear, idleRear, name.equals("ev") ? BandTone.DRIVE : BandTone.REGEN);
        Bundle status = new Bundle();
        status.putString("bands", name + " " + frontGain + " " + rearGain);
        sendStatus(1, status);
        boolean drivesFront = name.equals("ev") || name.equals("mixed");
        check(drivesFront ? frontGain >= 30 : frontGain < 15, "Front tire band in " + name + ": " + frontGain);
        check(name.equals("ice") ? rearGain < 15 : rearGain >= 100, "Rear tire band in " + name + ": " + rearGain);
    }

    private static int bandPixels(int[] current, int[] idle, BandTone tone) {
        int count = 0;
        for (int i = 0; i < current.length; i++) {
            int r = android.graphics.Color.red(current[i]), g = android.graphics.Color.green(current[i]);
            int b = android.graphics.Color.blue(current[i]);
            int delta = Math.abs(r - android.graphics.Color.red(idle[i]))
                    + Math.abs(g - android.graphics.Color.green(idle[i]))
                    + Math.abs(b - android.graphics.Color.blue(idle[i]));
            if (delta < 75) continue;
            if (tone == BandTone.HYBRID ? r - g > 15 && g > b : tone == BandTone.DRIVE ? b - r > 36 && b - g > 12
                    : g - r > 30 && g - b > 14) count++;
        }
        return count;
    }

    // Optional screenshots are confined to the preview's own external files directory.
    private void powerSnapshot(String name) throws java.io.IOException {
        if (!"true".equals(options.getString("snapshots"))) return;
        checkFocus();
        java.io.File dir = getTargetContext().getExternalFilesDir("power-check");
        check(dir != null, "No preview storage for power screenshots");
        android.graphics.Bitmap image = getUiAutomation().takeScreenshot();
        check(image != null, "No power snapshot for "+name);
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(dir,name+".png"))) {
            check(image.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out), "Could not save "+name);
            checkPowerBands(name, image);
        } finally {
            image.recycle();
        }
    }

    private void checkPowertrain() throws Exception {
        String original = home.trim();
        String camera = home.scene.lastFramePose();
        boolean prior = home.desktop.store.active().config.optBoolean("nativeXray");
        try {
            if (!"phev34".equals(original)) loadTrim("phev34");
            runOnMainSync(() -> {
                home.desktop.setXray(false);
                home.scene.setOrbit(false);
                home.scene.setSpeedKmh(0);
                home.scene.setCameraPreset("frontTopSide");
            });
            if ("true".equals(options.getString("snapshots"))) {
                SystemClock.sleep(1600);
                NativeSceneCameraPose pose = NativeSceneCameraPose.decode(home.scene.lastFramePose());
                check(pose != null && Math.abs(pose.frameY - .5f) < .002f,
                        "Built-in camera did not land at the original vertical center");
                powerSnapshot("body");
            }
            runOnMainSync(() -> {
                home.setSignal(NativePanels.FLOW,"v1|idle|0|0|0");
                home.setSignal(NativePanels.SOC,"12.5");
                home.desktop.setXray(true);
            });
            SystemClock.sleep(2300);
            checkTextureProviders();
            android.graphics.Bitmap empty = sceneFrame();
            int partialArea = NativeLampStreakCheck.batteryArea(this,home.scene);
            runOnMainSync(() -> home.setSignal(NativePanels.SOC,"88"));
            SystemClock.sleep(470);
            android.graphics.Bitmap full = sceneFrame();
            boolean changed = !empty.sameAs(full);
            empty.recycle();
            full.recycle();
            check(changed,"3D battery did not respond to charge level");
            int fullArea = NativeLampStreakCheck.batteryArea(this,home.scene);
            check(fullArea > 2*partialArea, "Cell glow did not expand with state of charge");
            powerSnapshot("idle");
            runOnMainSync(() -> {
                home.setSignal(NativePanels.SOC,"0");
                home.setSignal(NativePanels.FLOW,"v1|charge|0|0|0");
            });
            SystemClock.sleep(550);
            NativeLampStreakCheck.assertActive(this,home.scene,false);
            runOnMainSync(() -> home.setSignal(NativePanels.SOC,"88"));
            for (String state : new String[]{"ev|0|1|1","hybrid|1|1|-1","regen|0|0|-1","charge|0|0|0","idle|1|0|0",
                    "idle|0|0|0","unknown|1|1|1"}) {
                runOnMainSync(() -> home.setSignal(NativePanels.FLOW,"v1|"+state));
                SystemClock.sleep(780);
                long baseline = home.scene.getRenderedFrameCount();
                android.graphics.Bitmap before = sceneFrame();
                SystemClock.sleep(250);
                android.graphics.Bitmap after = sceneFrame();
                boolean motion = !before.sameAs(after);
                long frames = home.scene.getRenderedFrameCount()-baseline;
                before.recycle();
                after.recycle();
                boolean active = !state.startsWith("idle|0") && !state.startsWith("unknown");
                check(motion==active && (active ? frames>=2 : frames<=1),
                        "Unexpected X-ray activity in "+state+" motion="+motion+" frames="+frames);
                if (active) powerSnapshot(state.startsWith("hybrid") ? "mixed" :
                        state.startsWith("idle") ? "ice" : state.substring(0,state.indexOf('|')));
            }
        } finally {
            idleRear = idleFront = null;
            runOnMainSync(() -> home.desktop.setXray(prior));
            if (!"phev34".equals(original)) loadTrim(original);
            runOnMainSync(() -> {
                if (NativeSceneView.isValidPose(camera)) home.scene.restorePose(camera,null);
                home.scene.setOrbit(home.flag("camOrbitEnabled",false));
                home.scene.setSpeedKmh(home.number("motionSpeed",0)*40);
            });
        }
    }

    private void checkEngineShortcut() {
        NativeDesktopStore.Desktop desk = home.desktop.store.active();
        boolean prior = desk.config.optBoolean("nativeXray");
        try {
            runOnMainSync(() -> {
                home.scene.setCameraPreset("frontTopSide");
                home.scene.showHotspots(true);
            });
            SystemClock.sleep(1500);
            for (boolean target : new boolean[]{!prior,prior}) {
                AtomicBoolean tapped = new AtomicBoolean();
                runOnMainSync(() -> {
                    android.graphics.PointF pt = new android.graphics.PointF();
                    if (!home.scene.hotspotPosition(NativeSceneState.XRAY,pt)) return;
                    int[] offset = new int[2];
                    home.scene.getLocationInWindow(offset);
                    tapped.set(tapWindow(pt.x+offset[0],pt.y+offset[1]));
                });
                check(tapped.get() && desk.config.optBoolean("nativeXray")==target &&
                        desk.config.optBoolean("powertrainOn")==target,"Engine shortcut did not switch the active desktop");
                boolean[] result = new boolean[3];
                for (int attempt=0;attempt<125 && !result[2];attempt++) {
                    SystemClock.sleep(40);
                    runOnMainSync(() -> {
                        android.graphics.PointF point = new android.graphics.PointF();
                        boolean button = home.scene.hotspotPosition(NativeSceneState.XRAY,point);
                        boolean roof = home.scene.hotspotPosition(NativeSceneState.ROOF,point);
                        result[0] |= home.scene.xrayFading();
                        result[1] = button && target!=roof;
                        result[2] = result[1] && !home.scene.xrayChanging();
                    });
                }
                check(result[1],"Engine shortcut or body controls missing after switching layers");
                check(result[2],"Powertrain never became visible or failed to return to the body");
                if (android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled()) {
                    check(result[0],"Missing engine dissolve, target="+target);
                }
            }
            runOnMainSync(() -> {
                home.desktop.setXray(!prior);
                home.desktop.setXray(prior);
            });
            SystemClock.sleep(750);
            AtomicBoolean stable = new AtomicBoolean();
            runOnMainSync(() -> stable.set(!home.scene.xrayChanging() && desk.config.optBoolean("nativeXray")==prior
                    && home.scene.hotspotPosition(NativeSceneState.ROOF,new android.graphics.PointF())!=prior));
            check(stable.get(),"Quick reversal left a stale engine layer");
        } finally {
            runOnMainSync(() -> {
                home.desktop.setXray(prior);
                home.scene.showHotspots(false);
            });
        }
    }

    private boolean cameraShortcutVisible() {
        AtomicBoolean visible = new AtomicBoolean();
        runOnMainSync(() -> {
            View shortcut = findLabel(home, "Vistas de câmera", false);
            visible.set(shortcut != null && shortcut.isShown() && shortcut.isEnabled()
                    && shortcut.getAlpha() > .95f);
        });
        return visible.get();
    }

    private void checkCameraShortcut() {
        String key = "cameraShortcutEnabled";
        Object[] saved = new Object[1];
        runOnMainSync(() -> {
            saved[0] = home.desktop.store.options.opt(key);
            home.put(key, false);
            home.scene.showHotspots(true);
        });
        try {
            SystemClock.sleep(250);
            check(!cameraShortcutVisible(), "Camera shortcut appears when disabled");
            runOnMainSync(() -> home.scene.showHotspots(false));
            SystemClock.sleep(450);
            runOnMainSync(() -> home.put(key, true));
            check(!cameraShortcutVisible(), "Camera shortcut appears without markers");
            runOnMainSync(() -> home.scene.showHotspots(true));
            SystemClock.sleep(250);
            check(cameraShortcutVisible(), "Camera shortcut missing beside markers");
            runOnMainSync(() -> home.scene.showHotspots(false));
            SystemClock.sleep(100);
            check(cameraShortcutVisible(), "Camera shortcut disappeared before the marker fade");
            runOnMainSync(() -> home.scene.showHotspots(true));
            SystemClock.sleep(450);
            check(cameraShortcutVisible(), "Previous marker fade hid the renewed shortcut");
            SystemClock.sleep(10_200);
            check(!cameraShortcutVisible(), "Camera shortcut remained after marker timeout");
        } finally {
            runOnMainSync(() -> {
                home.scene.showHotspots(false);
                home.put(key, saved[0]);
            });
        }
    }

    private void checkHotspots() {
        runOnMainSync(() -> {
            // Start with a closed tailgate regardless of the 2.5 s DEMO rail cycle.
            home.setSignal(NativePanelStatus.DOORS, "{0,0,0,0,0,0}");
            home.scene.setCameraPreset("rearTopSide");
        });
        SystemClock.sleep(1450);
        checkHotspot(NativeSceneState.ROOF,"hotspotRoof",NativePanelStatus.SUN,"Ventilar","200.0");
        checkHotspot(NativeSceneState.WINDOWS,"hotspotWindows",NativePanelStatus.WINDOWS,
                "Traseiro dir.\nAbrir","{3,2,1,2}");
        checkHotspot(NativeSceneState.TRUNK,"hotspotTrunk",NativePanelStatus.DOORS,
                "Abrir porta-malas","{0,0,0,0,0,1}");
    }

    private void checkHotspot(int id,String popup,String key,String label,String expected) {
        String before = home.read(key);
        runOnMainSync(() -> home.scene.showHotspots(true));
        SystemClock.sleep(450);
        AtomicBoolean hit = new AtomicBoolean();
        AtomicBoolean anchored = new AtomicBoolean();
        android.graphics.PointF point = new android.graphics.PointF(-1,-1);
        android.graphics.Bitmap frame = sceneFrame();
        try {
            runOnMainSync(() -> {
                if (!home.scene.hotspotPosition(id,point)) return;
                int x = (int)(point.x * frame.getWidth() / home.scene.getWidth());
                int y = (int)(point.y * frame.getHeight() / home.scene.getHeight());
                anchored.set(x>=0 && x<frame.getWidth() && y>=0 && y<frame.getHeight()
                        && (frame.getPixel(x,y)>>>24)>100);
                int[] offset = new int[2];
                home.scene.getLocationInWindow(offset);
                hit.set(tapWindow(point.x+offset[0],point.y+offset[1]));
            });
        } finally {
            frame.recycle();
        }
        check(anchored.get(),"Marker outside the displayed model "+popup+" at "+point);
        check(hit.get(),"Missing projected touch target "+popup);
        SystemClock.sleep(340);
        checkVisible(popup);
        check(before.equals(home.read(key)),"Opening menu issued a body command "+popup);
        AtomicBoolean clicked = new AtomicBoolean();
        runOnMainSync(() -> {
            View control = byLabel(topLayer(),label);
            android.graphics.Rect bounds = new android.graphics.Rect();
            if (control!=null && control.isEnabled() && control.getGlobalVisibleRect(bounds)) {
                clicked.set(tapWindow(bounds.exactCenterX(),bounds.exactCenterY()));
            }
        });
        SystemClock.sleep(160);
        check(clicked.get() && expected.equals(home.read(key)),
                "Unexpected DEMO action " + popup + ", tap=" + clicked.get() + ", signal=" + home.read(key));
        if (id==NativeSceneState.ROOF) checkRoofSlider();
        runOnMainSync(() -> home.closePopup());
        SystemClock.sleep(220);
    }

    private void checkRoofSlider() {
        String key = NativePanelStatus.SHADE;
        String before = home.read(key);
        int desktop = home.desktop.currentIndex();
        runOnMainSync(() -> dragShade(80,true));
        SystemClock.sleep(220);
        check(before.equals(home.read(key)),"Cancelled shade drag still sent a command");
        runOnMainSync(() -> dragShade(54,false));
        SystemClock.sleep(240);
        check(home.desktop.currentIndex()==desktop && home.showing("hotspotRoof"),"Slider switched desktops");
        check("50.0".equals(home.read(key)),"Shade did not snap to half open on release, got "+home.read(key));
        runOnMainSync(() -> dragShade(20,false));
        SystemClock.sleep(240);
        check("20.0".equals(home.read(key)),"Shade discarded a quick reversal");
    }

    private void dragShade(int target,boolean cancel) {
        View bar = findLabel(topLayer(),"CORTINA",false);
        check(bar instanceof android.widget.SeekBar && bar.isEnabled(),"Missing shade slider");
        int[] offset = new int[2];
        bar.getLocationInWindow(offset);
        float left = offset[0]+bar.getPaddingLeft(), y = offset[1]+bar.getHeight()/2f;
        float x = left+(bar.getWidth()-bar.getPaddingLeft()-bar.getPaddingRight())*target/100f;
        long start = SystemClock.uptimeMillis();
        int[] actions = {MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,
                cancel ? MotionEvent.ACTION_CANCEL : MotionEvent.ACTION_UP};
        for (int action : actions) {
            MotionEvent ev = MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,
                    action==MotionEvent.ACTION_DOWN ? left : x,y,0);
            try { activity.dispatchTouchEvent(ev); } finally { ev.recycle(); }
        }
    }

    private void checkNight() {
        final String low = "car.basic.low_beam_light_status", high = "car.basic.high_beam_light_status";
        String mode = home.pref("timeMode","auto");
        String previousLow = home.read(low), previousHigh = home.read(high);
        String previousNight = home.read("isNight");
        boolean[] state = new boolean[6];
        runOnMainSync(() -> {
            home.desktop.selectTime("auto");
            home.setSignal(low,"0");
            home.setSignal(high,"0");
            home.setSignal("isNight","true");
            state[0] = home.desktop.effectiveNight();
            home.setSignal(high,"1");
            state[1] = home.desktop.effectiveNight();
            home.setSignal(low,"1");
            home.setSignal(high,"0");
            state[2] = home.desktop.effectiveNight();
            home.desktop.selectTime("day");
            state[3] = home.desktop.effectiveNight();
            home.desktop.selectTime("night");
            home.setSignal(low,"0");
            state[4] = home.desktop.effectiveNight();
            home.desktop.selectTime("auto");
            state[5] = home.desktop.effectiveNight();
            home.setSignal(low,previousLow);
            home.setSignal(high,previousHigh);
            home.setSignal("isNight",previousNight);
            home.desktop.selectTime(mode);
        });
        check(java.util.Arrays.equals(state,new boolean[]{false,true,true,false,true,false}),
                "Beam or manual lighting override failed "+java.util.Arrays.toString(state));
    }

    private android.widget.ScrollView cameraScroll() {
        View child = byLabel(topLayer(),"Vista atual");
        while (child!=null && !(child instanceof android.widget.ScrollView)) {
            child = child.getParent() instanceof View ? (View)child.getParent() : null;
        }
        return (android.widget.ScrollView)child;
    }

    private void checkModelTabs() {
        runOnMainSync(() -> home.onAction("openModelSettings"));
        try {
            checkVisible("openModelSettings");
            AtomicBoolean ok = new AtomicBoolean();
            runOnMainSync(() -> ok.set(byLabel(topLayer(),"Vista atual")!=null
                    && byLabel(topLayer(),"Câmera").isSelected()));
            check(ok.get(),"Model settings must open on the camera tab");
            runOnMainSync(() -> {
                home.onAction("camera");
                ok.set(!home.showing("camera") && !home.showing("openModelSettings"));
                home.onAction("openModelSettings");
                home.onAction("openModelSettings");
            });
            check(ok.get(),"Camera shortcut must dismiss the camera tab opened from model settings");
            checkVisible("openModelSettings");
            waitForIdleSync();
            int[] offset = new int[1];
            runOnMainSync(() -> {
                android.widget.ScrollView scroll = cameraScroll();
                if (scroll!=null) {
                    scroll.scrollTo(0,160);
                    offset[0] = scroll.getScrollY();
                }
            });
            check(offset[0]>0,"Camera content cannot scroll");
            String[][] tabs = {{"Rodas","wheels"},{"Pintura","paint"},{"Ajustes","tune"},
                    {"Avançado","env"},{"Movimento","speed"},{"Luzes","lights"},{"Câmera","camera"}};
            for (String[] tab : tabs) {
                clickControl(tab[0]);
                checkVisible(tab[1]);
                runOnMainSync(() -> {
                    View active = byLabel(topLayer(),tab[0]);
                    ok.set(active!=null && active.isSelected() && active.getGlobalVisibleRect(new android.graphics.Rect()));
                });
                check(ok.get(),"Missing active model tab "+tab[0]);
            }
            waitForIdleSync();
            runOnMainSync(() -> {
                android.widget.ScrollView scroll = cameraScroll();
                ok.set(scroll!=null && scroll.getScrollY()==offset[0]);
            });
            check(ok.get(),"Returning to the camera tab lost its scroll position");
            runOnMainSync(() -> ok.set(home.onBack() && !home.showing("camera")));
            check(ok.get(),"Back did not dismiss model settings");
        } finally {
            runOnMainSync(() -> home.closePopup());
        }
    }

    private void checkCameraSelection() {
        AtomicBoolean exclusive = new AtomicBoolean();
        runOnMainSync(() -> {
            home.onAction("camera");
            try {
                View front = byLabel(topLayer(),"Frente");
                View saved = byLabel(topLayer(),"Vista 1");
                if (front==null || saved==null) return;
                // Choosing a preset replaces the previous selection. Only the matching
                // key is active, including when a named pose replaces a custom slot.
                front.performClick();
                if (!front.isSelected() || saved.isSelected()) return;
                saved.performClick();
                if (front.isSelected() || !saved.isSelected()) return;
                front.performClick();
                exclusive.set(front.isSelected() && !saved.isSelected());
            } finally {
                home.closePopup();
            }
        });
        check(exclusive.get(),"Named and saved cameras must share one selection");
    }

    private void checkCameraTileImages(int attempts) {
        AtomicBoolean ready = new AtomicBoolean();
        String[] detail = new String[]{"missing menu"};
        for (int attempt=0;attempt<attempts && !ready.get();attempt++) {
            SystemClock.sleep(100);
            runOnMainSync(() -> {
                android.graphics.Bitmap first = null;
                View current = byLabel(home,"Vista atual");
                detail[0] = "current view without image";
                if (!(current instanceof TextView) ||
                        !(((TextView)current).getCompoundDrawables()[1] instanceof android.graphics.drawable.BitmapDrawable)) return;
                for (int slot=1;slot<=3;slot++) {
                    View tile = byLabel(home,"Vista "+slot);
                    detail[0] = "slot "+slot+" missing";
                    if (!(tile instanceof TextView)) return;
                    detail[0] = "slot "+slot+" without image";
                    android.graphics.drawable.Drawable image = ((TextView)tile).getCompoundDrawables()[1];
                    if (!(image instanceof android.graphics.drawable.BitmapDrawable)) return;
                    android.graphics.Bitmap bitmap = ((android.graphics.drawable.BitmapDrawable)image).getBitmap();
                    if (first==null) first = bitmap;
                    else if (first.sameAs(bitmap)) {
                        detail[0] = "slot "+slot+" duplicates first image";
                        return;
                    }
                }
                ready.set(true);
            });
        }
        checkVisible("camera");
        check(ready.get(),"Camera thumbnails did not render the seeded views, "+detail[0]);
    }

    private void checkCameraTiles() {
        NativeSceneView scene = home.scene;
        String[] shown = new String[2];
        AtomicBoolean sampled = new AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<String> moved = new java.util.concurrent.atomic.AtomicReference<>();
        int remaining = 60;
        try {
            while (remaining > 0 && shown[0] == null) {
                runOnMainSync(() -> {
                    // The final buffer can latch after the last texture callback. Read
                    // a stationary displayed frame before opening the menu in this turn.
                    android.graphics.Bitmap pixel = scene.captureThumbnail(1);
                    if (pixel == null) return;
                    pixel.recycle();
                    String before = scene.lastFramePose();
                    if (before == null) return;
                    shown[0] = before;
                    scene.setMotionProbe((values, parts, eye) -> {
                        NativeSceneCameraPose pose = NativeSceneCameraPose.fromFrame(values);
                        String frame = pose == null ? "invalid" : pose.encode();
                        if (!sameView(before, frame)) moved.compareAndSet(null, frame);
                        sampled.set(true);
                    });
                    home.onAction("camera");
                });
                if (shown[0] == null) {
                    remaining--;
                    SystemClock.sleep(100);
                }
            }
            check(shown[0] != null, "No stationary displayed camera before thumbnails");
            checkCameraTileImages(remaining);
            runOnMainSync(() -> shown[1] = scene.displayedFramePose());
        } finally {
            runOnMainSync(() -> scene.setMotionProbe(null));
        }
        check(sampled.get(), "No complete live frame during thumbnail generation");
        check(moved.get() == null && sameView(shown[0], shown[1]), "Thumbnail generation moved the live camera"
                + " before=" + shown[0] + " during=" + moved.get() + " after=" + shown[1]);
        AtomicBoolean independent = new AtomicBoolean();
        runOnMainSync(() -> {
            View cycle = byLabel(topLayer(),"Ciclo de 60 s"), orbit = byLabel(topLayer(),"Órbita");
            if (cycle==null || orbit==null) return;
            boolean wasCycling = cycle.isSelected(), wasOrbiting = orbit.isSelected();
            if (!wasCycling) cycle.performClick();
            if (!wasOrbiting) orbit.performClick();
            independent.set(cycle.isSelected() && orbit.isSelected());
            if (!wasOrbiting) orbit.performClick();
            if (!wasCycling) cycle.performClick();
        });
        check(independent.get(),"Orbit disabled camera cycling");
        runOnMainSync(() -> home.closePopup());
        SystemClock.sleep(200);
    }

    /** A dock save is scoped to one desktop and must restore its actual displayed camera. */
    private void checkSavedView() {
        NativeDesktopStore store = home.desktop.store;
        NativeDesktopStore.Desktop focus = store.active();
        JSONObject prior = focus.config.optJSONObject("cameras");
        Object shadow = store.options.opt("groundShadow");
        java.util.concurrent.atomic.AtomicReference<String> saved = new java.util.concurrent.atomic.AtomicReference<>();
        try {
            runOnMainSync(() -> home.scene.setCameraPreset("front"));
            SystemClock.sleep(1500);
            runOnMainSync(() -> {
                home.onAction("save");
                saved.set(home.desktop.cameraConfig().optString("nativePose"));
            });
            check(NativeSceneView.isValidPose(saved.get()),"Save failed to record the camera");
            long deadline = SystemClock.uptimeMillis()+1500;
            while (home.scene.activeCameraPreset()!=null && SystemClock.uptimeMillis()<deadline)
                SystemClock.sleep(20);
            check(home.scene.activeCameraPreset()==null && sameView(saved.get(),home.scene.lastFramePose()),
                    "Saving a desktop must release the preset without moving the camera");
            runOnMainSync(() -> home.desktop.switchDesktop(0));
            SystemClock.sleep(1450);
            AtomicBoolean different = new AtomicBoolean();
            runOnMainSync(() -> {
                different.set(store.active()!=focus && !saved.get().equals(home.desktop.cameraConfig().optString("nativePose"))
                        && !sameView(saved.get(),home.scene.lastFramePose()));
                home.desktop.switchDesktop(1);
            });
            check(different.get(),"Desktop save leaked into the next page or car did not turn");
            SystemClock.sleep(1450);
            AtomicBoolean restored = new AtomicBoolean();
            runOnMainSync(() -> {
                restored.set(store.active()==focus && sameView(saved.get(),home.scene.lastFramePose()));
                home.onAction("lights");
            });
            check(restored.get(),"Saved desktop pose was not restored");
            SystemClock.sleep(350);
            AtomicBoolean adjusted = new AtomicBoolean();
            runOnMainSync(() -> {
                View reset = byLabel(home,"Restaurar sombra");
                View less = byLabel(home,"Diminuir suavidade");
                if (reset==null || less==null) return;
                reset.performClick();
                byLabel(home,"Diminuir suavidade").performClick();
                adjusted.set(home.options("groundShadow").optDouble("soft")==3.75);
                reset.performClick();
                adjusted.set(adjusted.get() && home.options("groundShadow").length()==0);
            });
            check(adjusted.get(),"Shadow adjustment/reset did not persist");
        } finally {
            runOnMainSync(() -> {
                home.closePopup();
                focus.set("cameras",prior);
                home.put("groundShadow",shadow);
                home.scene.setGroundShadow(home.options("groundShadow"));
                home.desktop.changed(false);
                home.desktop.saveState();
            });
        }
    }

    private boolean sameView(String expected,String actual) {
        NativeSceneCameraPose a = NativeSceneCameraPose.decode(expected);
        NativeSceneCameraPose b = NativeSceneCameraPose.decode(actual);
        return a!=null && b!=null && Math.abs(Math.IEEEremainder(a.azimuth-b.azimuth,360))<.1
                && Math.abs(a.elevation-b.elevation)<.1 && Math.abs(a.zoom-b.zoom)<.005
                && Math.abs(a.panX-b.panX)<.005 && Math.abs(a.panY-b.panY)<.005;
    }

    /** Assert the real frame, hit regions and intermediate motion on the Android 9 Focus desktop. */
    private void checkPopupRows() {
        NativePanels ui = new NativePanels(home.getContext(), home);
        try {
            NativePanels.Panel panel = new NativePanels.Panel(ui, "climate", true, 3, 2);
            class Cell extends View {
                int measurements;
                Cell() { super(home.getContext()); }
                @Override protected void onMeasure(int width, int height) {
                    measurements++;
                    super.onMeasure(width, height);
                }
            }
            for (LinearLayout row : new LinearLayout[]{panel.header, panel.row()}) {
                Cell cell = new Cell();
                row.addView(cell, new LinearLayout.LayoutParams(0, ui.dp(24), 1));
                int w = ui.dp(840), h = ui.dp(48);
                row.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                row.layout(0, 0, w, h);
                boolean atEnd = row.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                        ? cell.getLeft() == 0 : cell.getRight() == w;
                check(cell.measurements == 1 && cell.getWidth() > 0 && atEnd
                        && Math.abs(cell.getTop() + cell.getBottom() - h) <= 1,
                        "Weighted popup cell lost its bounds or took " + cell.measurements + " measurements");
            }
        } finally {
            ui.release();
        }
    }

    private void checkPopupFrames() {
        runOnMainSync(() -> {
            checkPopupRows();
            View close = findLabel(home,"Fechar",false);
            if (byLabel(home,"Permissões necessárias")!=null && close!=null) close.performClick();
        });
        SystemClock.sleep(300);
        for (String key : new String[]{"climate","driving","status","range","consumption","power"}) {
            String pref = key.equals("consumption") ? "h6_energy_popup_wide" :
                    key.equals("climate") || key.equals("range") ? "h6_"+key+"_popup_wide" : null;
            String saved = pref==null ? null : home.legacyPreference(pref,"0");
            View[] layer = new View[2];
            boolean[] closing = {false}, motion = {false,false};
            android.view.ViewTreeObserver.OnPreDrawListener sample = () -> {
                View frame = layer[1];
                if (frame!=null && frame.isAttachedToWindow() && frame.getAlpha()>0 && frame.getAlpha()<1 &&
                        frame.getTranslationY()>0 && frame.getScaleY()<1 && frame.getScaleX()==frame.getScaleY())
                    motion[closing[0] ? 1 : 0] = true;
                return true;
            };
            try {
                runOnMainSync(() -> {
                    if (pref!=null) home.desktop.setLegacyPreference(pref,"0");
                    home.onCard(key);
                    layer[0] = topLayer();
                    layer[1] = ((ViewGroup)layer[0]).getChildAt(0);
                    home.getViewTreeObserver().addOnPreDrawListener(sample);
                });
                SystemClock.sleep(450);
                checkVisible(key);
                CountDownLatch reopened = new CountDownLatch(1);
                runOnMainSync(() -> {
                    ViewGroup outgoing = (ViewGroup) layer[0];
                    View resize = byLabel(outgoing, "Alternar largura");
                    home.closePopup();
                    check(outgoing.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                    && outgoing.getDescendantFocusability() == ViewGroup.FOCUS_BLOCK_DESCENDANTS,
                            "Outgoing popup retained focus targets for " + key);
                    if (pref != null) check(resize != null && resize.getVisibility() != View.VISIBLE
                                    && !resize.isClickable() && resize.getContentDescription() == null,
                            "Resize handle survived dismissal for " + key);
                    // Reverse before another animation pulse. The new layer owns all further taps.
                    home.onCard(key);
                    layer[0] = replacePopupLayer(outgoing, key);
                    ViewGroup current = (ViewGroup) layer[0];
                    layer[1] = current.getChildAt(0);
                    layer[1].addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                        if (r > l && b > t) reopened.countDown();
                    });
                    check(current.isEnabled() && current.getImportantForAccessibility() != View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                    && current.getDescendantFocusability() != ViewGroup.FOCUS_BLOCK_DESCENDANTS,
                            "Reopened popup lost focus targets for " + key);
                });
                try {
                    check(reopened.await(3, TimeUnit.SECONDS), "Popup did not relayout after reversal for " + key);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(interrupted);
                }
                if (pref != null) checkResizeReversal(layer[0], key, pref);
                for (int step=0;step<(pref==null ? 1 : 3);step++) {
                    boolean wide = step==1;
                    boolean close = pref==null || step==2;
                    AtomicBoolean placed = new AtomicBoolean(), hit = new AtomicBoolean();
                    StringBuilder diagnostics = new StringBuilder();
                    runOnMainSync(() -> {
                        View shade = layer[0], frame = layer[1];
                        android.graphics.Rect target = home.desktop.popupBounds(wide);
                        android.graphics.Rect actual = new android.graphics.Rect();
                        frame.getGlobalVisibleRect(actual);
                        diagnostics.append(target).append(" vs ").append(actual);
                        if (!target.equals(actual) ||
                                frame.getAlpha()!=1 || frame.getScaleX()!=1 || frame.getTranslationY()!=0 ||
                                (shade.getBackground()!=null && shade.getBackground().getAlpha()!=0)) return;
                        View button = byLabel(frame,"Fechar");
                        android.graphics.Rect area = new android.graphics.Rect();
                        if (button==null || !button.getGlobalVisibleRect(area) ||
                                area.centerX()>actual.left+home.dp(52) || area.centerY()>actual.top+home.dp(52)) return;
                        if (!close) {
                            View resize = byLabel(shade,"Alternar largura");
                            if (resize==null || !resize.isClickable() || !resize.isEnabled()
                                    || resize.getAlpha()!=1 || !resize.getGlobalVisibleRect(area)) return;
                            diagnostics.append(", handle ").append(area);
                            if (wide) {
                                if (area.centerX()!=actual.centerX() || area.centerY()!=actual.bottom) return;
                            } else if (area.right<=actual.right || area.top!=actual.top || area.bottom!=actual.bottom) return;
                        }
                        placed.set(true);
                        closing[0] = close;
                        hit.set(tapWindow(area.exactCenterX(),area.exactCenterY()));
                    });
                    check(placed.get(),"Frame, backdrop or button mismatch for "+key+", wide="+wide+" "+diagnostics);
                    check(hit.get(),"Missed "+(close ? "close" : "resize")+" touch for "+key);
                    if (close) SystemClock.sleep(380);
                    else awaitResize(layer[0], key, pref, !wide);
                }
                AtomicBoolean removed = new AtomicBoolean();
                runOnMainSync(() -> removed.set(!home.showing(key) && layer[0].getParent()==null));
                check(removed.get(),"Dismissed overlay still present for "+key);
                if (android.os.Build.VERSION.SDK_INT>=26 && android.animation.ValueAnimator.areAnimatorsEnabled())
                    check(motion[0] && motion[1],"Missing enter/exit frames for "+key);
            } finally {
                runOnMainSync(() -> {
                    home.getViewTreeObserver().removeOnPreDrawListener(sample);
                    if (home.showing(key)) home.closePopup();
                    if (pref!=null) home.desktop.setLegacyPreference(pref,saved);
                });
            }
        }
        checkPopupReplacement();
    }

    private void awaitResize(View shade, String key, String pref, boolean wide) {
        long deadline = SystemClock.uptimeMillis() + 3000;
        AtomicBoolean ready = new AtomicBoolean();
        do {
            runOnMainSync(() -> {
                View button = byLabel(shade, "Alternar largura");
                ready.set((wide ? "1" : "0").equals(home.legacyPreference(pref, ""))
                        && button != null && button.isShown() && button.isClickable()
                        && button.isEnabled() && button.getAlpha() == 1);
            });
            if (ready.get()) return;
            SystemClock.sleep(16);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("Width or active resize handle did not settle for " + key);
    }

    private static boolean ownsResize(View active, View outgoing) {
        return active != null && outgoing != null && active != outgoing
                && "Alternar largura".equals(active.getContentDescription())
                && active.getVisibility() == View.VISIBLE && active.isEnabled() && active.isClickable()
                && outgoing.getContentDescription() == null && !outgoing.isEnabled() && !outgoing.isClickable()
                && outgoing.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_NO;
    }

    private static boolean rejectsResizeTouch(View outgoing) {
        long now = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                outgoing.getWidth() / 2f, outgoing.getHeight() / 2f, 0);
        try {
            if (!outgoing.dispatchTouchEvent(event)) return true;
            event.setAction(MotionEvent.ACTION_CANCEL);
            outgoing.dispatchTouchEvent(event);
            return false;
        } finally {
            event.recycle();
        }
    }

    private void checkResizeReversal(View shade, String key, String pref) {
        boolean animated = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled();
        class Probe implements android.view.ViewTreeObserver.OnPreDrawListener {
            final CountDownLatch done = new CountDownLatch(1);
            View grow, shrink;
            boolean returning, intermediate;
            int attempts;
            String failure;

            void fail(String message) {
                failure = message;
                done.countDown();
            }

            void expand() {
                returning = false;
                attempts++;
                grow = byLabel(shade, "Alternar largura");
                if (grow == null || !grow.performClick()) { fail("Could not expand"); return; }
                shrink = byLabel(shade, "Alternar largura");
                if (!ownsResize(shrink, grow)) fail("Expansion left the wrong handle active");
            }

            @Override public boolean onPreDraw() {
                if (done.getCount() == 0) return true;
                View active = returning ? grow : shrink;
                View outgoing = returning ? shrink : grow;
                if (!ownsResize(active, outgoing)) { fail("Handle ownership changed during fade"); return true; }
                float in = active.getAlpha(), out = outgoing.getAlpha();
                boolean settled = in == 1 && out == 0 && outgoing.getVisibility() == View.INVISIBLE;
                if (returning) {
                    if (!settled) return true;
                    if (!"0".equals(home.legacyPreference(pref, ""))) fail("Reversal did not restore compact mode");
                    else if (!animated || intermediate) done.countDown();
                    else if (attempts < 3) expand(); // A stalled frame may skip the entire fade.
                    else fail("No intermediate resize frame");
                    return true;
                }
                intermediate = in > 0 && in < 1 && out > 0 && out < 1
                        && outgoing.getVisibility() == View.VISIBLE;
                if (!intermediate && !settled) return true;
                // Reverse synchronously before the next animation pulse advances either handle.
                returning = true;
                if (!rejectsResizeTouch(grow) || !shrink.performClick() || !ownsResize(grow, shrink)
                        || !rejectsResizeTouch(shrink)) fail("Resize accepted an inactive handle or lost the active one");
                else if (intermediate && (Math.abs(grow.getAlpha() - out) > .01f
                        || Math.abs(shrink.getAlpha() - in) > .01f)) fail("Reversal jumped to an endpoint");
                return true;
            }
        }
        Probe probe = new Probe();
        try {
            runOnMainSync(() -> {
                home.getViewTreeObserver().addOnPreDrawListener(probe);
                probe.expand();
            });
            check(probe.done.await(4, TimeUnit.SECONDS), "Resize did not settle for " + key);
            check(probe.failure == null, key + " / " + probe.failure);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        } finally {
            runOnMainSync(() -> home.getViewTreeObserver().removeOnPreDrawListener(probe));
        }
    }

    private void checkPopupReplacement() {
        View[] previous = new View[1], replacement = new View[1];
        runOnMainSync(() -> {
            home.onCard("climate");
            previous[0] = topLayer();
        });
        SystemClock.sleep(450);
        runOnMainSync(() -> {
            home.onCard("driving");
            previous[0] = replacePopupLayer(previous[0], "driving");
        });

        boolean animated = android.os.Build.VERSION.SDK_INT < 26
                || android.animation.ValueAnimator.areAnimatorsEnabled();
        AtomicBoolean scheduled = new AtomicBoolean();
        CountDownLatch reversed = new CountDownLatch(1);
        android.view.ViewTreeObserver.OnPreDrawListener reverse = () -> {
            View frame = ((ViewGroup) previous[0]).getChildAt(0);
            if (frame.getAlpha() > 0 && frame.getAlpha() < 1 && scheduled.compareAndSet(false, true)) {
                home.post(() -> {
                    home.onCard("range");
                    replacement[0] = replacePopupLayer(previous[0], "range");
                    reversed.countDown();
                });
            }
            return true;
        };
        try {
            runOnMainSync(() -> {
                if (animated) home.getViewTreeObserver().addOnPreDrawListener(reverse);
                home.closePopup();
                if (!animated) {
                    home.onCard("range");
                    replacement[0] = replacePopupLayer(previous[0], "range");
                    reversed.countDown();
                }
            });
            try {
                check(reversed.await(2, TimeUnit.SECONDS), "Did not reverse the outgoing card");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            SystemClock.sleep(450);
            runOnMainSync(() -> {
                View frame = ((ViewGroup) replacement[0]).getChildAt(0);
                check(home.showing("range") && previous[0].getParent() == null &&
                        frame.isShown() && frame.getAlpha() == 1f && frame.getTranslationY() == 0f
                        && frame.getScaleX() == 1f, "Outgoing animation interfered with replacement");
            });
        } finally {
            runOnMainSync(() -> {
                home.getViewTreeObserver().removeOnPreDrawListener(reverse);
                home.closePopup();
            });
            SystemClock.sleep(380);
        }
    }

    private View replacePopupLayer(View previous, String type) {
        View oldFrame = ((ViewGroup) previous).getChildAt(0);
        View shade = topLayer();
        View frame = ((ViewGroup) shade).getChildAt(0);
        check(home.showing(type) && previous.getParent() == null && shade != previous
                && frame.getAlpha() == oldFrame.getAlpha(),
                "Card replacement restarted the fade for " + type);
        check(Math.abs(frame.getTranslationY() - oldFrame.getTranslationY()) < .01f
                && frame.getScaleX() == oldFrame.getScaleX(),
                "Card replacement restarted the movement for " + type);
        return shade;
    }

    /** Follow actual MotionEvents through the rail so a post-swipe tap cannot disappear silently. */
    private void checkTransitions() {
        AtomicBoolean placementClosed = new AtomicBoolean();
        AtomicBoolean fadedOut = new AtomicBoolean();
        AtomicBoolean fadedIn = new AtomicBoolean();
        AtomicBoolean hidden = new AtomicBoolean();
        AtomicBoolean visible = new AtomicBoolean();
        java.util.concurrent.atomic.AtomicInteger phase = new java.util.concurrent.atomic.AtomicInteger();
        android.view.ViewTreeObserver.OnPreDrawListener progress = () -> {
            float alpha = home.scene.getAlpha();
            if (alpha > 0f && alpha < 1f) (phase.get()==0 ? fadedOut : fadedIn).set(true);
            return true;
        };
        runOnMainSync(() -> {
            home.scene.getViewTreeObserver().addOnPreDrawListener(progress);
            // A shortcut can change desktops while a finger is still resting on the scene.
            android.graphics.Rect board = home.desktop.boardBounds();
            long now = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                    board.exactCenterX(), board.exactCenterY(), 0);
            try { home.desktop.observeSceneTouch(down); }
            finally { down.recycle(); }
            home.desktop.switchDesktop(2);
        });
        SystemClock.sleep(Math.max(550, NativeDesktopView.HOLD_MS + 50));
        runOnMainSync(() -> {
            placementClosed.set(!home.desktop.editor.isOpen());
            hidden.set(home.desktop.currentIndex()==2 && home.scene.getAlpha()==0f
                    && home.scene.getChildAt(0).getVisibility()!=View.VISIBLE);
            phase.set(1);
            home.desktop.switchDesktop(1);
        });
        SystemClock.sleep(660);
        runOnMainSync(() -> {
            home.scene.getViewTreeObserver().removeOnPreDrawListener(progress);
            visible.set(home.desktop.currentIndex()==1 && home.scene.getAlpha()==1f
                    && home.scene.getChildAt(0).isShown());
        });
        check(placementClosed.get(),"Scene hold opened the widget picker on the destination desktop");
        check(hidden.get() && visible.get(),"Car visibility did not follow desktop");
        if (android.os.Build.VERSION.SDK_INT >= 26 && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            check(fadedOut.get(),"Car disappeared without fading when leaving the vehicle desktop");
            check(fadedIn.get(),"Car appeared without fading when returning from the wallpaper");
        }
        tapCard("range");
        SystemClock.sleep(100);
        checkVisible("range");
        runOnMainSync(() -> home.closePopup());
        SystemClock.sleep(250);

        // Reverse on an actual frame between the page commit and the end of the car fade.
        AtomicBoolean reversed = new AtomicBoolean();
        boolean animated = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled();
        android.view.ViewTreeObserver.OnPreDrawListener reverse = () -> {
            float alpha = home.scene.getAlpha();
            if (!reversed.get() && home.desktop.currentIndex()==2 && !home.desktop.isPaging()
                    && (!animated || (alpha > 0f && alpha < 1f))) {
                reversed.set(true);
                home.desktop.switchDesktop(1);
            }
            return true;
        };
        runOnMainSync(() -> {
            home.scene.getViewTreeObserver().addOnPreDrawListener(reverse);
            home.desktop.switchDesktop(2);
        });
        long deadline = SystemClock.uptimeMillis() + 1500;
        while (!reversed.get() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20);
        runOnMainSync(() -> home.scene.getViewTreeObserver().removeOnPreDrawListener(reverse));
        check(reversed.get(),"No frame to reverse the swipe during the car fade");
        SystemClock.sleep(650);
        runOnMainSync(() -> visible.set(home.desktop.currentIndex()==1 && home.scene.getAlpha()==1f
                && home.scene.getChildAt(0).isShown()));
        check(visible.get(),"Reversing the swipe left a hidden car");
    }

    private void tapCard(String id) {
        AtomicBoolean handled = new AtomicBoolean();
        runOnMainSync(() -> {
            View card = activity.getWindow().getDecorView().findViewWithTag("bottomCard:"+id);
            android.graphics.Rect rect = new android.graphics.Rect();
            if (card == null || !card.getGlobalVisibleRect(rect)) return;
            handled.set(tapWindow(rect.exactCenterX(),rect.exactCenterY()));
        });
        check(handled.get(),"No visible rail target "+id);
    }

    private boolean tapWindow(float x,float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,x,y,0);
        MotionEvent up = MotionEvent.obtain(now,now,MotionEvent.ACTION_UP,x,y,0);
        try {
            boolean hit = activity.dispatchTouchEvent(down);
            return activity.dispatchTouchEvent(up) && hit;
        } finally {
            down.recycle();
            up.recycle();
        }
    }

    private static View byLabel(View view,String label) {
        return findLabel(view,label,true);
    }

    private static View findLabel(View view,String label,boolean includeText) {
        if (label.equals(view.getContentDescription())) return view;
        if (includeText && view instanceof TextView) {
            CharSequence text = ((TextView)view).getText();
            if (label.contentEquals(text)) return view;
            if ("Viagem atual".equals(label) && view.isClickable() && text.toString().startsWith(label+" · ")) return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i=0;i<group.getChildCount();i++) {
                View item = findLabel(group.getChildAt(i),label,includeText);
                if (item!=null) return item;
            }
        }
        return null;
    }

    private void checkPagination() {
        // The footer occupies the last 22 pixels before the Impulse reserve on the target display.
        try {
            for (int[] step : new int[][]{{920,1},{976,2},{960,1},{944,0},{960,1}}) {
                runOnMainSync(() -> tapWindow(step[0],649));
                SystemClock.sleep(780);
                AtomicBoolean selected = new AtomicBoolean();
                runOnMainSync(() -> selected.set(home.desktop.currentIndex()==step[1]));
                check(selected.get(),"Unexpected desktop after touching footer x="+step[0]);
            }
        } finally {
            runOnMainSync(() -> home.desktop.switchDesktop(1));
            SystemClock.sleep(580);
        }
    }

    private void checkPermissionOffer() {
        AtomicBoolean tapped = new AtomicBoolean();
        AtomicBoolean backgroundBlocked = new AtomicBoolean();
        runOnMainSync(() -> {
            CharSequence app = activity.getPackageManager().getApplicationLabel(activity.getApplicationInfo());
            String hint = "Para mostrar a música atual, libere o acesso às notificações. "
                    + "Ative o " + app + " em Acesso às notificações.";
            check(byLabel(new NativePermissionOffer(home,"media"),hint)!=null,
                    "Permission instructions must identify this launcher in Android settings");
            check(byLabel(new NativePermissionOffer(home,"location"),hint)==null,
                    "Granted access must not be requested again");
            View title = byLabel(home,"Permissões necessárias");
            if (title==null || !title.isShown()) return;
            View allow = byLabel(home,"Permitir");
            if (allow==null || !allow.isClickable() || !allow.isShown()) return;
            int[] pos = new int[2];
            allow.getLocationInWindow(pos);
            if (pos[1]+allow.getHeight()>activity.popupWorkspaceBounds().bottom) return;
            View close = findLabel(home,"Fechar",false);
            if (close==null || !close.isShown()) return;
            View offer = title;
            while (offer.getParent() instanceof View && offer.getParent()!=home) {
                offer = (View)offer.getParent();
            }
            if (offer.getParent()!=home) return;
            View probe = new View(activity);
            AtomicBoolean command = new AtomicBoolean();
            probe.setOnTouchListener((v,event) -> {
                if (event.getActionMasked()==MotionEvent.ACTION_UP) command.set(true);
                return true;
            });
            int x = home.getWidth()*3/4;
            int y = home.getHeight()/2;
            int radius = home.dp(24);
            home.addView(probe,home.indexOfChild(offer),
                    new android.widget.FrameLayout.LayoutParams(2*radius,2*radius));
            probe.layout(x-radius,y-radius,x+radius,y+radius);
            try {
                probe.getLocationInWindow(pos);
                float hitX = pos[0]+radius, hitY = pos[1]+radius;
                offer.setVisibility(View.INVISIBLE);
                boolean hitsProbe = tapWindow(hitX,hitY) && command.getAndSet(false);
                offer.setVisibility(View.VISIBLE);
                backgroundBlocked.set(hitsProbe && tapWindow(hitX,hitY) && !command.get() && title.isShown());
            } finally {
                offer.setVisibility(View.VISIBLE);
                home.removeView(probe);
            }
            close.getLocationInWindow(pos);
            if (pos[1]<activity.popupWorkspaceBounds().top) return;
            tapped.set(tapWindow(pos[0]+close.getWidth()/2f,pos[1]+close.getHeight()/2f));
        });
        check(tapped.get(),"Start with at least one missing permission and a fully visible prompt");
        check(backgroundBlocked.get(),"Permission backdrop did not block a command behind the dialog");
        SystemClock.sleep(220);
        AtomicBoolean closed = new AtomicBoolean();
        runOnMainSync(() -> closed.set(byLabel(home,"Permissões necessárias")==null));
        check(closed.get(),"Close button did not dismiss the permission prompt");
        SystemClock.sleep(780);
        runOnMainSync(() -> home.refreshPermissions());
        SystemClock.sleep(8100);
        AtomicBoolean early = new AtomicBoolean();
        runOnMainSync(() -> early.set(byLabel(home,"Permissões necessárias")!=null));
        check(!early.get(),"A recheck bypassed the ten-second wait");
        SystemClock.sleep(1300);
        AtomicBoolean back = new AtomicBoolean();
        runOnMainSync(() -> back.set(byLabel(home,"Permissões necessárias")!=null));
        check(back.get(),"Missing permissions were not offered again");
    }

    private void checkAppPickers() throws Exception {
        runOnMainSync(() -> home.onAction("pickDefaultApp:navigation"));
        AtomicBoolean loaded = new AtomicBoolean();
        for (int i=0;i<60 && !loaded.get();i++) {
            SystemClock.sleep(100);
            runOnMainSync(() -> loaded.set(home.showing("picker") &&
                    byLabel(home,"Android Auto")!=null && byLabel(home,"CarPlay")!=null));
        }
        check(loaded.get(),"Projection choices missing from navigation settings");
        String saved = new JSONObject(home.launcher.getShellLayout()).optString("splitRatio","1:1");
        try {
            runOnMainSync(() -> {
                home.closePopup();
                home.launcher.setShellMode("appsOnly");
            });
            for (String ratio : new String[]{"1:1","2:1","1:2"}) {
                runOnMainSync(() -> home.launcher.setSplitRatio(ratio));
                loaded.set(false);
                for (int i=0;i<60 && !loaded.get();i++) {
                    SystemClock.sleep(100);
                    runOnMainSync(() -> {
                        GridView left = (GridView)byLabel(home,"Aplicativos à esquerda");
                        GridView right = (GridView)byLabel(home,"Aplicativos à direita");
                        if (left==null || right==null || !left.isShown() || !right.isShown()) return;
                        int diff = left.getWidth()-right.getWidth();
                        loaded.set(left.getCount()>0 && left.getCount()==right.getCount() && left.getChildCount()>0
                                && right.getChildCount()>0 && (ratio.equals("1:1") ? Math.abs(diff)<=1 :
                                ratio.equals("1:2") ? diff<0 : diff>0));
                    });
                }
                check(loaded.get(),"Side by Side missing apps or wrong bounds "+ratio);
                SystemClock.sleep(400);
                checkAppTiles((GridView)byLabel(home,"Aplicativos à esquerda"));
                checkAppTiles((GridView)byLabel(home,"Aplicativos à direita"));
            }
            runOnMainSync(() -> home.launcher.setShellMode("appCar"));
            SystemClock.sleep(45);
            runOnMainSync(() -> home.launcher.setShellMode("appsOnly"));
            SystemClock.sleep(800);
            AtomicBoolean restored = new AtomicBoolean(true);
            runOnMainSync(() -> {
                for (String side : new String[]{"Aplicativos à esquerda","Aplicativos à direita"}) {
                    View grid = byLabel(home,side);
                    if (grid == null || !grid.isShown() || !grid.isEnabled()) {
                        restored.set(false);
                        return;
                    }
                    for (View v = grid; v != home && v.getParent() instanceof View; v = (View)v.getParent()) {
                        if (v.getAlpha() < .95f) restored.set(false);
                    }
                }
            });
            check(restored.get(), "A previous exit removed or dimmed the reopened app grids");
        } finally {
            runOnMainSync(() -> {
                home.launcher.setSplitRatio(saved);
                home.launcher.setShellMode("appCar");
            });
        }
        SystemClock.sleep(500);
        checkFocus();
    }

    private void checkVisible(String name) {
        AtomicBoolean open = new AtomicBoolean();
        runOnMainSync(() -> open.set(home.showing(name)));
        check(open.get(),"Panel is missing " + name);
        checkFocus();
    }

    private void checkFocus() {
        AtomicBoolean focused = new AtomicBoolean();
        runOnMainSync(() -> focused.set(activity.hasWindowFocus() && home.interactive() && home.isShown()));
        check(focused.get(),"Home lost focus");
    }

    private final Runnable drive = new Runnable() {
        @Override public void run() {
            home.scene.setSpeedKmh(60+5*(float)Math.sin(++step/10.0));
            home.scene.setSteeringDegrees(8*(float)Math.sin(step/7.0));
            main.postDelayed(this,50);
        }
    };

    private void measureLampStreak(int repeats) throws Exception {
        NativeSceneView scene = home.scene;
        String pose = scene.lastFramePose();
        try {
            runOnMainSync(() -> {
                scene.setOrbit(false);
                scene.setCameraCycle(false);
                scene.setEventCamera(false);
                scene.setNightKeepDayLighting(false);
                scene.setNight(true);
                scene.setCameraPreset("front");
                scene.setLight("headlight",true);
            });
            SystemClock.sleep(2000);
            NativeLampStreakCheck.assertActive(this,scene,true);
            for (int rep=1;rep<=repeats;rep++) {
                for (int arm=0;arm<2;arm++) {
                    boolean enabled = (rep + arm) % 2 == 0;
                    runOnMainSync(() -> {
                        scene.setOrbit(false);
                        scene.setCameraPreset("front");
                        scene.setLampStreakEnabledForTest(enabled);
                    });
                    SystemClock.sleep(1500);
                    measure(rep,"orbit",enabled);
                }
            }
        } finally {
            runOnMainSync(() -> {
                scene.setOrbit(false);
                scene.setLampStreakEnabledForTest(true);
                scene.setLight("headlight",false);
                scene.setNight(false);
                if (pose != null) scene.restorePose(pose,null);
            });
        }
    }

    private void measure(int rep,String name) throws Exception {
        measure(rep,name,null);
    }

    private void measure(int rep,String name,Boolean streakEnabled) throws Exception {
        boolean steadyFlow = "power".equals(name) && "true".equals(options.getString("steadyFlow"));
        runOnMainSync(() -> {
            main.removeCallbacks(drive);
            home.closePopup();
            if (home.desktop.currentIndex()!=1) home.desktop.switchDesktop(1);
            home.scene.setSpeedKmh(0);
            home.scene.setSteeringDegrees(0);
            home.desktop.setXray("xray".equals(name));
            home.scene.setOrbit("orbit".equals(name) || "xray".equals(name));
            if ("drive".equals(name)) { step = 0; drive.run(); }
            if (steadyFlow) {
                // Keep the same two-axle hybrid state across samples. DEMO normally
                // cycles through charging, driving and idle every 4.2 seconds.
                home.setSignal(NativePanels.FLOW,"v1|hybrid|1|1|1");
                home.setSignal(NativePanels.SOC,"64.5");
                home.setSignal(NativePanels.VOLTS,"360");
                home.setSignal(NativePanels.AMPS,"50");
            }
            if ("power".equals(name)) home.onCard("power");
        });
        SystemClock.sleep("xray".equals(name) ? 4800 : 3200);
        checkFocus();
        if ("power".equals(name)) checkVisible("power");
        check(home.desktop.currentIndex()==1,"Expected Focus desktop");
        JSONArray responses = new JSONArray();
        PanelStep[] steps = name.equals("panels") && duration == 10000 ? new PanelStep[CARDS.length] : null;
        int panelOffset = Integer.parseInt(options.getString("panelOffset","0"));
        check(panelOffset >= 0 && panelOffset < CARDS.length/2, "Invalid first panel");
        boolean measurePanels = steps != null && "true".equals(options.getString("presentation"));
        String[] histories = measurePanels ? new String[CARDS.length/2] : null;
        StringBuilder failure = new StringBuilder();
        boolean measureLayer = "true".equals(options.getString("presentation")) &&
                (steadyFlow || name.equals("orbit") || name.equals("drive") || name.equals("xray"));
        boolean fullWindow = measureLayer && duration == 10000
                && "true".equals(options.getString("fullPresentation"));
        String[] layerHistory = fullWindow ? new String[6] : null;
        // Pin one exact window before timing. A new Activity need not receive suffix #0.
        String layer = fullWindow ? activityLayer(pkg, shell("SurfaceFlinger --list")) : null;
        // Read the scheduler outside the timed interval, separately from nominal Hz.
        boolean measureSync = (measureLayer || measurePanels) && android.os.Build.VERSION.SDK_INT == 28;
        String syncStart = measureSync ? shell("SurfaceFlinger --dispsync") : null;
        shell("gfxinfo " + pkg + " reset");
        boolean measureWindow = name.equals("pages") || "true".equals(options.getString("windowStats"));
        NativeWindowMetrics timings = measureWindow && android.os.Build.VERSION.SDK_INT >= 26
                ? new NativeWindowMetrics(activity,duration) : null;
        long cpu = Process.getElapsedCpuTime();
        long layerStart = fullWindow ? System.nanoTime() : 0;
        long layerEnd = 0;
        home.scene.beginMeasurement();
        long scheduled = SystemClock.uptimeMillis();
        if ("panels".equals(name)) for (int i=0;i<CARDS.length;i++) {
            int index = (i + panelOffset * 2) % CARDS.length;
            String card = CARDS[index];
            PanelStep step = steps == null ? null : (steps[i] = new PanelStep(index));
            main.postDelayed(() -> {
                long start = System.nanoTime();
                if (step != null) step.started = start;
                if (card == null) home.closePopup(); else home.onCard(card);
                if (step != null) step.dispatch = System.nanoTime() - start;
                response(start,responses,step);
                if (card != null && !home.showing(card)) failure.append(card);
                if (step != null) main.postDelayed(() -> step.verify(home),350);
            },panelDelay(i));
        }
        if ("pages".equals(name)) for (int i=0;i<DESKTOPS.length;i++) {
            int index = DESKTOPS[i];
            main.postDelayed(() -> {
                long start = System.nanoTime();
                home.desktop.switchDesktop(index);
                response(start,responses,null);
                main.postDelayed(() -> {
                    if (home.desktop.currentIndex()!=index) failure.append("desktop ").append(index);
                },350);
            },(300L+2400L*i)*duration/10000);
        }
        try {
            if (measurePanels) {
                // SurfaceFlinger keeps only 127 buffers. Read once per pair on the
                // instrumentation thread, between the close animation and the next open.
                for (int pair=0; pair<histories.length; pair++) {
                    long at = scheduled + panelDelay(2*pair+1) + 570;
                    SystemClock.sleep(Math.max(0,at-SystemClock.uptimeMillis()));
                    histories[pair] = motionLayerHistory();
                }
                SystemClock.sleep(Math.max(0,scheduled+duration-SystemClock.uptimeMillis()));
            } else if (fullWindow) {
                // Leave overlap even at 60 Hz. Keep collection off the UI thread.
                for (int i = 0; i < layerHistory.length - 1; i++) {
                    long at = scheduled + (i + 1) * 1650L;
                    SystemClock.sleep(Math.max(0, at - SystemClock.uptimeMillis()));
                    layerHistory[i] = motionLayerHistory(layer);
                }
                SystemClock.sleep(Math.max(0, scheduled + duration - SystemClock.uptimeMillis()));
                layerEnd = System.nanoTime();
            } else SystemClock.sleep(duration);
        } finally {
            if (timings != null) timings.close();
        }
        JSONObject data = home.scene.endMeasurement();
        long cpuMs = Process.getElapsedCpuTime()-cpu;
        if (measureLayer) {
            // Collect before the next scenario replaces the rolling layer history.
            data.put("presentationEnd", System.nanoTime());
            data.put("layerHistory", fullWindow ? motionLayerHistory(layer) : motionLayerHistory());
            if (fullWindow) data.put("measuredLayer", layer);
            if (measureSync) data.put("syncStart", syncStart).put("syncEnd", shell("SurfaceFlinger --dispsync"));
        }
        if (steps != null) {
            JSONArray trace = new JSONArray();
            for (PanelStep step : steps) {
                JSONObject item = step.json();
                if (measurePanels) item.put("startedNs",step.started);
                trace.put(item);
            }
            data.put("panelTrace",trace);
            if (measurePanels) {
                data.put("panelLayers",new JSONArray(java.util.Arrays.asList(histories)));
                if (measureSync) data.put("syncStart",syncStart).put("syncEnd",shell("SurfaceFlinger --dispsync"));
            }
        }
        if (timings != null) {
            timings.awaitCallbacks();
            JSONObject window = timings.summary();
            if (steps != null) {
                long[] vsync = new long[steps.length];
                for (int i=0; i<steps.length; i++) vsync[i] = steps[i].vsync;
                timings.panelFrames(window, data.getJSONArray("panelTrace"), vsync);
            }
            data.put("windowMs",window);
        }
        String graphics = shell("gfxinfo " + pkg);
        String memory = shell("meminfo " + pkg);
        if (fullWindow) {
            // Let the final present fences resolve outside the measurement.
            SystemClock.sleep(Math.max(0, scheduled + duration + 150 - SystemClock.uptimeMillis()));
            layerHistory[layerHistory.length - 1] = motionLayerHistory(layer);
            String prefix = steadyFlow ? "power" : "motion";
            data.put(prefix + "Start", layerStart).put(prefix + "End", layerEnd)
                    .put(prefix + "History", new JSONArray(java.util.Arrays.asList(layerHistory)));
        }
        checkFocus();
        if (steadyFlow) {
            AtomicBoolean hybrid = new AtomicBoolean();
            runOnMainSync(() -> {
                View diagram = topLayer().findViewWithTag("power:diagram");
                hybrid.set(diagram != null && diagram.isShown() && byLabel(topLayer(),"Híbrido 4x4")!=null);
            });
            check(hybrid.get(),"Lost all-wheel drive hybrid diagram");
            data.put("steadyFlow",true);
        }
        check(failure.length()==0,"Actions failed " + failure);
        if (name.equals("panels")) check(responses.length()==CARDS.length,"Missing card cycles");
        if (name.equals("pages")) check(responses.length()==DESKTOPS.length && home.desktop.currentIndex()==1,"Missing pages");
        if (name.equals("orbit") || name.equals("drive") || name.equals("xray"))
            check(data.getLong("frames")>0,"No 3D frames");
        data.put("rep",rep).put("name",name).put("cpu",100.0*cpuMs/data.getDouble("elapsedMs"))
                .put("pssMiB",capture(memory,"TOTAL:")/1024.0)
                .put("ui",capture(graphics,"Total frames rendered:"))
                .put("jank",capture(graphics,"Janky frames:"))
                .put("missed",capture(graphics,"Number Frame deadline missed:"))
                .put("slowUi",capture(graphics,"Number Slow UI thread:"))
                .put("inputLatency",capture(graphics,"Number High input latency:"))
                .put("slowDraw",capture(graphics,"Number Slow issue draw commands:"))
                .put("slowUpload",capture(graphics,"Number Slow bitmap uploads:"))
                .put("missedVsync",capture(graphics,"Number Missed Vsync:"))
                .put("responseMs",responses);
        if (streakEnabled != null) {
            NativeLampStreakCheck.assertActive(this,home.scene,streakEnabled);
            data.put("streakEnabled",streakEnabled);
        }
        Bundle status = new Bundle();
        status.putString("sample",data.toString());
        sendStatus(1,status);
    }

    private long panelDelay(int index) {
        return (150L+970L*index)*duration/10000;
    }

    private static double milliseconds(long nanos) {
        return Math.round(nanos / 100000.0) / 10.0;
    }

    // Capture only timestamps in the callbacks. Serialize after the CPU window.
    private static final class PanelStep {
        final int index;
        long started, dispatch, first, second, vsync;
        volatile boolean verified;

        PanelStep(int index) { this.index = index; }

        void verify(NativeHome home) {
            if (home.desktop.currentIndex()!=1 || home.desktop.isPaging()) return;
            for (String id : CARDS) {
                if (id != null && home.showing(id) != id.equals(CARDS[index])) return;
            }
            verified = true;
        }

        JSONObject json() throws org.json.JSONException {
            check(verified && second > 0, "Unconfirmed panel step " + index);
            return new JSONObject().put("card",CARDS[index & ~1]).put("open",CARDS[index]!=null)
                    .put("dispatchMs",milliseconds(dispatch)).put("firstMs",milliseconds(first))
                    .put("secondMs",milliseconds(second));
        }
    }

    private void response(long start,JSONArray samples,PanelStep step) {
        Choreographer.getInstance().postFrameCallback(t -> {
            if (step != null) {
                step.first = System.nanoTime() - start;
                step.vsync = t;
            }
            Choreographer.getInstance().postFrameCallback(t2 -> {
                long elapsed = System.nanoTime() - start;
                if (step != null) step.second = elapsed;
                samples.put((Object)milliseconds(elapsed));
            });
        });
    }

    // Same clocks as the continuous scenarios. Read them outside each drag.
    long motionSyncPeriod() throws Exception {
        if (!"true".equals(options.getString("presentation")) || android.os.Build.VERSION.SDK_INT != 28)
            return 0;
        return capture(shell("SurfaceFlinger --dispsync"),"mPeriod:");
    }

    static String activityLayer(String pkg, String listing) {
        String prefix = pkg + "/com.havalh6.viewer.MainActivity#";
        String chosen = null;
        for (String line : listing.split("\\n")) {
            String name = line.trim();
            if (!name.startsWith(prefix) || !name.substring(prefix.length()).matches("[0-9]+")) continue;
            check(chosen == null, "Ambiguous SurfaceFlinger layers for " + prefix);
            chosen = name;
        }
        check(chosen != null, "Missing SurfaceFlinger layer for " + prefix);
        return chosen;
    }

    private String motionLayerHistory(String layer) throws Exception {
        return shell("SurfaceFlinger --latency " + layer);
    }

    String motionLayerHistory() throws Exception {
        return shell("SurfaceFlinger --latency " + pkg + "/com.havalh6.viewer.MainActivity#0");
    }

    private String shell(String args) throws Exception {
        return commandOutput("dumpsys " + args);
    }

    private void checkTextureProviders() throws Exception {
        String errors = commandOutput("logcat -d --pid=" + Process.myPid() + " -s Filament:E");
        check(!errors.contains("Missing texture provider"),"Filament could not read a texture MIME type");
    }

    private String commandOutput(String command) throws Exception {
        StringBuilder text = new StringBuilder();
        ParcelFileDescriptor fd = getUiAutomation().executeShellCommand(command);
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new ParcelFileDescriptor.AutoCloseInputStream(fd)))) {
            String line;
            while ((line=in.readLine())!=null) text.append(line).append('\n');
        }
        return text.toString();
    }

    private static String focusedWindow(String windows) {
        Matcher focus = Pattern.compile("(?m)^\\s*mCurrentFocus=(.*)$").matcher(windows);
        if (!focus.find()) return "unknown";
        if ("null".equals(focus.group(1))) return "none";
        // Discard arbitrary window titles, which may contain user content.
        Matcher window = Pattern.compile("Window\\{\\w+ u\\d+ (ImmersiveModeConfirmation|[\\w.]+/[\\w.$]+)\\}")
                .matcher(focus.group(1));
        return window.matches() ? window.group(1) : "unknown";
    }

    private static int capture(String source,String prefix) {
        Matcher match = Pattern.compile(Pattern.quote(prefix)+"\\s+(\\d+)").matcher(source);
        check(match.find(),"Missing metric " + prefix);
        return Integer.parseInt(match.group(1));
    }

    private static void check(boolean ok,String message) {
        if (!ok) throw new AssertionError(message);
    }
}
