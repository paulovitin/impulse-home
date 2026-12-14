package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;

/** Compare actual emissive surfaces, isolated from the camera streak effect. */
final class NativeSceneLightingCheck {
    private static final int W = 720, H = 420;
    private final NativeBenchmark runner;
    private final NativeHome home;
    private final NativeSceneView scene;
    private final File output;
    private String trim;

    NativeSceneLightingCheck(NativeBenchmark runner, NativeHome home, Bundle options) {
        this.runner = runner;
        this.home = home;
        scene = home.scene;
        boolean snapshots = "true".equals(options.getString("snapshots"));
        output = snapshots ? runner.getTargetContext().getExternalFilesDir("lighting-check") : null;
        require(!snapshots || output != null,"No preview storage");
    }

    void verify() throws Exception {
        String initial = home.trim();
        String pose = scene.lastFramePose();
        try {
            for (String key : new String[]{"phev34","gt","hev","phev19"}) {
                trim = key;
                if (!key.equals(home.trim())) {
                    runner.loadTrim(key);
                    SystemClock.sleep(1900);
                }
                runner.runOnMainSync(() -> {
                    scene.setPerfMode("off");
                    scene.setOrbit(false);
                    scene.setEventCamera(false);
                    scene.setCameraCycle(false);
                    scene.setSpeedKmh(0);
                    scene.setNight(false);
                    scene.setLampStreakEnabledForTest(false);
                    scene.setGroundShadow(null);
                    clear();
                    scene.setLight("position",true);
                });
                verifyTrim();
            }
        } finally {
            runner.runOnMainSync(() -> {
                clear();
                scene.setLampStreakEnabledForTest(true);
                scene.setGroundShadow(home.options("groundShadow"));
            });
            if (!initial.equals(home.trim())) runner.loadTrim(initial);
            runner.runOnMainSync(() -> {
                if (NativeSceneView.isValidPose(pose)) scene.restorePose(pose,null);
                scene.setEventCamera(home.flag("camEventEnabled",false));
                scene.setCameraCycle(home.flag("camCycleEnabled",false));
                scene.setOrbit(home.flag("camOrbitEnabled",false));
                scene.setPerfMode(home.pref("resScaleMode","off"));
                scene.setSpeedKmh(home.number("motionSpeed",0f)*40f);
                scene.setNight(home.desktop.effectiveNight());
            });
        }
    }

    private void clear() {
        for (String key : new String[]{"position","headlight","fogFront","brake","reverse"}) scene.setLight(key,false);
    }

    private void verifyTrim() throws Exception {
        JSONObject data = new JSONObject().put("trim",trim);
        view("front");
        int[] base = frame("front");
        checkHalo(data, false);
        int[] low = light("headlight");
        delta(data,"low",base,low);
        delta(data,"high",low,light("highbeam"));
        runner.runOnMainSync(() -> scene.setLight("headlight",false));
        delta(data,"fog",base,light("fogFront"));
        runner.runOnMainSync(() -> scene.setLight("fogFront",false));
        view("rear");
        base = frame("rear");
        delta(data,"brake",base,light("brake"));
        checkHalo(data, true);
        runner.runOnMainSync(() -> scene.setLight("brake",false));
        delta(data,"reverse",base,light("reverse"));
        JSONObject faint = new JSONObject().put("gain",.4).put("contact",0);
        runner.runOnMainSync(() -> {
            scene.setLight("reverse",false);
            scene.setGroundShadow(faint);
        });
        SystemClock.sleep(370);
        int[] lighter = frame("faint");
        int reduced = 0;
        for (int i=0;i<base.length;i++) {
            int before = Color.alpha(base[i]);
            if (before<250 && before>Color.alpha(lighter[i])+20) reduced++;
        }
        data.put("ground",reduced);
        runner.runOnMainSync(() -> { clear(); scene.setGroundShadow(null); });
        Bundle status = new Bundle();
        status.putString("lighting",data.toString());
        runner.sendStatus(1,status);
        JSONObject lowBeam = data.getJSONObject("low");
        require(lowBeam.getInt("offset")>data.getJSONObject("high").getInt("offset")+6,
                "High beam outside low beam "+data);
        require(data.getJSONObject("fog").getInt("y")>lowBeam.getInt("y")+18,
                "Fog light above bumper "+data);
        require(reduced>200,"Ground shadow did not respond to gain");
    }

    private void checkHalo(JSONObject data, boolean rear) throws Exception {
        runner.runOnMainSync(() -> scene.setLampStreakEnabledForTest(true));
        SystemClock.sleep(400);
        Bitmap mask = NativeLampStreakCheck.glowFrame(runner,scene);
        require(mask!=null,"Missing "+(rear ? "brake" : "running")+" light pass");
        try {
            int w = mask.getWidth(), h = mask.getHeight(), left = 0, right = 0;
            int[] pixels = new int[w*h];
            mask.getPixels(pixels,0,w,0,0,w,h);
            for (int i=0;i<pixels.length;i++) {
                int red = Color.red(pixels[i]), blue = Color.blue(pixels[i]);
                if (red<3 || (rear ? red-blue<3 : blue<2)) continue;
                if (i%w < w/2) left++;
                else right++;
            }
            require(left>5 && right>5,"Unlit halo rear="+rear+" "+left+"/"+right);
            require(left+right<w*h/20,"Glow escaped the lamp mask");
            data.put(rear ? "brakeHalo" : "runningHalo",left+right);
        } finally {
            mask.recycle();
            runner.runOnMainSync(() -> scene.setLampStreakEnabledForTest(false));
        }
    }

    private void delta(JSONObject data, String key, int[] base, int[] lit) throws Exception {
        int count = 0, left = 0, x = 0, y = 0, red = 0, blue = 0;
        for (int i=0;i<base.length;i++) {
            int a = base[i], b = lit[i];
            if (Color.alpha(a)<200 || Color.alpha(b)<200) continue;
            if (Color.red(b)-Color.red(a)+Color.green(b)-Color.green(a)+Color.blue(b)-Color.blue(a)<=54) continue;
            count++;
            if (i%W<W/2) left++;
            red += Color.red(b);
            blue += Color.blue(b);
            x += Math.abs(i%W-W/2);
            y += i/W;
        }
        require(left>=8 && count-left>=8,key+" missing on one side "+left+"/"+(count-left));
        if ("brake".equals(key)) require(red-blue>80*count,"Brake did not turn red");
        if ("reverse".equals(key)) require(Math.abs(red-blue)<50*count,"Reverse light is tinted");
        data.put(key,new JSONObject().put("pixels",count).put("offset",x/count).put("y",y/count+(720-H)/2));
    }

    private int[] light(String key) throws Exception {
        runner.runOnMainSync(() -> scene.setLight(key,true));
        SystemClock.sleep(370);
        return frame(key);
    }

    private void view(String preset) {
        long requested = System.nanoTime();
        runner.runOnMainSync(() -> scene.setCameraPreset(preset));
        runner.awaitCameraFrame(preset,requested);
    }

    private int[] frame(String name) throws Exception {
        Bitmap frame = runner.sceneFrame();
        try {
            require(frame.getWidth()==1920 && frame.getHeight()==720,"Expected 1920 by 720");
            int[] pixels = new int[W*H];
            frame.getPixels(pixels,0,W,(1920-W)/2,(720-H)/2,W,H);
            if (output!=null) {
                try (FileOutputStream out = new FileOutputStream(new File(output,trim+"-"+name+".png"))) {
                    require(frame.compress(Bitmap.CompressFormat.PNG,100,out),"Cannot write "+name);
                }
            }
            return pixels;
        } finally { frame.recycle(); }
    }

    private void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(trim+" "+reason);
    }
}
