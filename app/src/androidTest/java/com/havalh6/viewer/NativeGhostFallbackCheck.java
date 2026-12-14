package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;

import com.google.android.filament.Scene;

import org.json.JSONObject;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Exercise the real asynchronous missing-asset path without removing a packaged file. */
final class NativeGhostFallbackCheck {
    private static final int GHOST = NativeSceneAssets.GHOST;
    private final NativeBenchmark runner;
    private final NativeHome home;
    private final NativeSceneView view;
    private final Handler handler;
    private final NativeSceneRenderer renderer;
    private final Field installed = field(NativeSceneRenderer.class, "installedGhost");
    private final Field requests = field(NativeSceneRenderer.class, "requests");
    private final Field visible = field(NativeSceneRenderer.class, "xrayVisible");
    private final Field scene = field(NativeSceneRenderer.class, "scene");
    private final Field model = field(NativeSceneRenderer.class, "model");
    private final Field chassis = field(NativeSceneModel.class, "chassis");
    private final Field paint = field(NativeSceneRenderer.class, "paint");
    private String originalGhost;
    private boolean hidden;
    private int width, height;

    private NativeGhostFallbackCheck(NativeBenchmark runner, NativeHome home) throws Exception {
        this.runner = runner;
        this.home = home;
        view = home.scene;
        handler = (Handler) field(NativeSceneView.class,"renderHandler").get(view);
        renderer = (NativeSceneRenderer) field(NativeSceneView.class,"renderer").get(view);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private Method method(String name, Class<?>... args) throws Exception {
        Method m = NativeSceneRenderer.class.getDeclaredMethod(name,args);
        m.setAccessible(true);
        return m;
    }

    private <T> T render(Callable<T> task) throws Exception {
        CompletableFuture<T> result = new CompletableFuture<>();
        check(handler.post(() -> {
            try { result.complete(task.call()); }
            catch (Throwable e) { result.completeExceptionally(e); }
        }),"Render thread stopped");
        return result.get(10,TimeUnit.SECONDS);
    }

    static void verify(NativeBenchmark runner, NativeHome home) throws Exception {
        String saved = home.trim();
        try {
            for (String trim : new String[]{"hev","gt"}) {
                if (!trim.equals(home.trim())) runner.loadTrim(trim);
                new NativeGhostFallbackCheck(runner,home).verifyTrim(trim);
            }
        } finally {
            if (!saved.equals(home.trim())) runner.loadTrim(saved);
        }
    }

    private int[] entities() throws Exception { return (int[]) chassis.get(model.get(renderer)); }

    private int count() throws Exception {
        return render(() -> {
            Scene world = (Scene) scene.get(renderer);
            int n = 0;
            for (int e : entities()) if (world.hasEntity(e)) n++;
            return n;
        });
    }

    private void isolate(boolean hide) throws Exception {
        render(() -> {
            Scene world = (Scene) scene.get(renderer);
            if (hide) world.removeEntities(entities());
            else world.addEntities(entities());
            hidden = hide;
            method("requestFrame").invoke(renderer);
            return null;
        });
    }

    private void failLoad() throws Exception {
        render(() -> {
            originalGhost = (String) installed.get(renderer);
            check(originalGhost != null && visible.getBoolean(renderer),"Missing valid reference shell");
            installed.set(renderer,null);
            method("requestAsset",int.class,String.class).invoke(renderer,GHOST,"test-missing-shell.glb");
            check(((Object[])requests.get(renderer))[GHOST] != null,"Fault not submitted");
            return null;
        });
    }

    private int[] capture(String name, boolean xray) throws Exception {
        long deadline = SystemClock.uptimeMillis()+18000;
        while (SystemClock.uptimeMillis()<deadline) {
            SystemClock.sleep(90);
            if (!render(() -> ((Object[])requests.get(renderer))[GHOST]==null
                    && visible.getBoolean(renderer)==xray)) continue;
            long before = view.getRenderedFrameCount();
            render(() -> method("requestFrame").invoke(renderer));
            SystemClock.sleep(180);
            if (view.getRenderedFrameCount()<=before) continue;
            AtomicReference<Bitmap> result = new AtomicReference<>();
            runner.runOnMainSync(() -> {
                if (!view.xrayChanging()) result.set(view.captureThumbnail(1920));
            });
            Bitmap b = result.get();
            if (b==null) continue;
            try {
                if (width==0) { width=b.getWidth();height=b.getHeight(); }
                check(width==b.getWidth() && height==b.getHeight(),"Changed viewport");
                check("side".equals(view.activeCameraPreset()),"Camera moved");
                runner.snapshot("ghost-check",name,b);
                int[] pixels = new int[width*height];
                b.getPixels(pixels,0,width,0,0,width,height);
                return pixels;
            } finally { b.recycle(); }
        }
        throw new AssertionError("No settled frame for "+name);
    }

    private void verifyTrim(String trim) throws Exception {
        String savedPose = view.lastFramePose();
        Integer savedPaint = render(() -> (Integer) paint.get(renderer));
        try {
            runner.runOnMainSync(() -> {
                view.setXray(false);
                view.setPerfMode("off");
                view.setEventCamera(false);
                view.setCameraCycle(false);
                view.setNight(false);
                view.setOrbit(false);
                view.setSpeedKmh(0);
                view.setSteeringDegrees(0);
                view.setCameraPreset("side");
                view.setPaint(0xffdc1212);
            });
            SystemClock.sleep(1600);
            int[] red = capture(trim+"-red",false);
            int solid = count();
            check(solid>0 && solid==render(() -> entities().length),"Incomplete solid chassis");
            runner.runOnMainSync(() -> view.setPaint(0xff1635ed));
            int[] blue = capture(trim+"-blue",false);
            runner.runOnMainSync(() -> view.setXray(true));
            capture(trim+"-merged",true);
            check(count()==0,"Normal path submitted both shells");
            failLoad();
            int[] first = capture(trim+"-fallback",true);
            int borrowed = count();
            check(render(() -> installed.get(renderer)==null),"Missing fixture unexpectedly loaded");
            if (borrowed>0) isolate(true);
            int[] absent = capture(trim+"-absent",true);
            check(count()==0,"Negative control still has a shell");
            if (hidden) isolate(false);
            int[] repeat = capture(trim+"-repeat",true);
            render(() -> { installed.set(renderer,originalGhost); return null; });
            runner.runOnMainSync(() -> view.setXray(false));
            int[] restored = capture(trim+"-restored",false);
            int returned = count();
            JSONObject report = new JSONObject().put("trim",trim).put("solid",solid)
                    .put("borrowed",borrowed).put("returned",returned).put("width",width).put("height",height);
            int[] stats = differences(red,blue,first,absent,repeat,restored);
            report.put("paintPixels",stats[0]).put("shellPixels",stats[1]).put("unstable",stats[2])
                    .put("paintRestored",stats[3]);
            Bundle status = new Bundle();
            status.putString("ghostCheck",report.toString());
            runner.sendStatus(1,status);
            check(borrowed==solid && returned==solid,"Chassis not restored "+report);
            check(valid(stats),"Insufficient repeatable shell or paint signal "+report);
        } finally {
            if (hidden) isolate(false);
            if (originalGhost!=null) render(() -> {installed.set(renderer,originalGhost);return null;});
            runner.runOnMainSync(() -> {
                view.setXray(false);
                view.setPaint(savedPaint==null ? 0 : savedPaint);
                view.setNight(home.desktop.effectiveNight());
                view.setPerfMode(home.pref("resScaleMode","off"));
                view.setSpeedKmh(home.number("motionSpeed",0f)*40f);
                if (NativeSceneView.isValidPose(savedPose)) view.restorePose(savedPose,null);
                view.setEventCamera(home.flag("camEventEnabled",false));
                view.setCameraCycle(home.flag("camCycleEnabled",false));
                view.setOrbit(home.flag("camOrbitEnabled",false));
            });
        }
    }

    // Compare premultiplied channels so RGB noise in nearly transparent pixels cannot pass.
    private static int distance(int a,int b) {
        int aa=a>>>24, ab=b>>>24;
        int d=Math.abs(aa-ab);
        for (int shift=0;shift<24;shift+=8)
            d=Math.max(d,Math.abs(((a>>>shift)&255)*aa-((b>>>shift)&255)*ab)/255);
        return d;
    }

    static int[] differences(int[] red,int[] blue,int[] first,int[] absent,int[] repeat,int[] restored) {
        int mask=0, shell=0, unstable=0, paint=0;
        for (int i=0;i<blue.length;i++) {
            if (distance(red[i],blue[i])<36) continue;
            mask++;
            if (distance(blue[i],restored[i])<=8) paint++;
            if (distance(first[i],repeat[i])>3) unstable++;
            else if (Math.min(distance(first[i],absent[i]),distance(repeat[i],absent[i]))>=4
                    && distance(first[i],absent[i])<=100 && distance(first[i],blue[i])>=24) shell++;
        }
        return new int[]{mask,shell,unstable,paint};
    }

    static boolean valid(int[] s) {
        return s[0]>=100 && s[1]>=Math.max(20,s[0]/10) && s[1]>s[2] && s[3]>=.95*s[0];
    }

    private static void check(boolean value,String message) {
        if (!value) throw new AssertionError(message);
    }
}
