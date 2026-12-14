package com.havalh6.viewer;

import android.app.Instrumentation;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.SeekBar;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Exercise wheel and ride-height settings through the demo preview's real panels and renderer. */
final class NativeWheelSettingsCheck {
    private static final String AFTERMARKET = "audi_rs5";
    private static final String HEIGHT = "carHeightOffset";
    private final Instrumentation runner;
    private final NativeHome home;

    static void verify(Instrumentation runner,NativeHome home) throws Exception {
        new NativeWheelSettingsCheck(runner,home).run();
    }

    private NativeWheelSettingsCheck(Instrumentation runner,NativeHome home) {
        this.runner = runner;
        this.home = home;
    }

    private void run() throws Exception {
        String original = main(home::trim);
        String target = "phev19".equals(original) ? "phev34" : "phev19";
        String pose = main(home.scene::lastFramePose);
        String[] keys = {"modelTrim","modelVariant","selectedCatalogKey","wheelSizeInch",HEIGHT,"wheelDepthOffset",
                "nativeWheel_"+original,"nativeWheelSize_"+original,"nativeWheel_"+target,"nativeWheelSize_"+target};
        Map<String,Object> saved = main(() -> {
            require("1".equals(home.read("app.viewer.demo")) && home.interactive()
                    && !home.showing("wheels"),"Expected the idle demo preview");
            require(original.equals(home.pref("modelTrim","phev34")),"Expected the saved trim to be active");
            Map<String,Object> values = new LinkedHashMap<>();
            for (String key : keys) values.put(key,home.desktop.store.options.opt(key));
            return values;
        });
        try {
            main(() -> {
                // Legacy users may have a global size without a per-trim diameter yet.
                home.put("nativeWheel_"+original,AFTERMARKET);
                home.put("nativeWheelSize_"+original,null);
                home.put("selectedCatalogKey",AFTERMARKET);
                home.put("wheelSizeInch",22);
                home.put("wheelDepthOffset",.042f);
                home.put("nativeWheel_"+target,null);
                home.put("nativeWheelSize_"+target,null);
                home.put(HEIGHT,.078f);
                home.chooseTrim(target);
                return null;
            });
            awaitTrim(target);
            require(main(() -> wheelIs(AFTERMARKET,22) && home.pref("nativeWheel_"+target,"").isEmpty()),
                    "Trim switch lost the inherited wheel or turned it into an explicit choice");
            main(() -> {
                home.onAction("wheels");
                SeekBar slider = (SeekBar)find(home,"Altura do carro",true);
                require(slider!=null && slider.getMax()==50,"Height travel should contain 50 steps");
                require(slider.getProgress()==50 && heightIs(.078f),"Opening the panel changed a legacy height");
                setHeight(slider,0,-.040f);
                setHeight(slider,1,-.038f);
                setHeight(slider,50,.060f);
                require(brake().getProgress()==142,"Opening the panel reset the manual brake depth");
                click("Original");
                return null;
            });
            await(() -> wheelIs("stock",19),2400,"The original wheel did not settle at 19 inches");
            main(() -> {
                float fit = home.scene.fittedWheelDepth();
                require(Float.isFinite(fit) && home.pref("wheelDepthOffset","").isEmpty()
                        && brake().getProgress()==100+Math.round(fit*1000),"Missing automatic brake fit");
                Bundle depth = new Bundle();
                depth.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,125);
                require(brake().performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction
                        .ACTION_SET_PROGRESS.getId(),depth),"Manual brake depth not accepted");
                click("20″");
                require(brake().getProgress()==125 && home.number("wheelDepthOffset",0)==.025f,
                        "Diameter change overwrote the manual brake depth");
                require(wheelIs("stock",20),"Manual diameter did not reach the active wheel");
                require("stock".equals(home.pref("nativeWheel_"+target,""))
                        && home.number("nativeWheelSize_"+target,0)==20,"Explicit trim selection was not saved");
                return null;
            });
            rejectInvalidWheel(target);
            main(() -> {
                home.closePopup();
                home.chooseTrim(original);
                return null;
            });
            awaitTrim(original);
            require(main(() -> wheelIs(AFTERMARKET,22) && heightIs(.060f)
                            && "stock".equals(home.pref("nativeWheel_"+target,""))
                            && home.number("nativeWheelSize_"+target,0)==20),
                    "Returning to the first model lost a saved wheel, diameter or ride height");
        } finally {
            main(() -> {
                if (home.showing("wheels")) home.closePopup();
                for (Map.Entry<String,Object> entry : saved.entrySet()) home.put(entry.getKey(),entry.getValue());
                home.desktop.saveState();
                home.loadTrim(original);
                return null;
            });
            awaitTrim(original);
            main(() -> {
                if (NativeSceneView.isValidPose(pose)) home.scene.restorePose(pose,null);
                for (Map.Entry<String,Object> entry : saved.entrySet()) {
                    require(java.util.Objects.equals(entry.getValue(),home.desktop.store.options.opt(entry.getKey())),
                            "Wheel test did not restore "+entry.getKey());
                }
                return null;
            });
        }
    }

    private void rejectInvalidWheel(String trim) throws Exception {
        File document = File.createTempFile("invalid-wheel", ".glb",runner.getTargetContext().getCacheDir());
        try {
            try (FileOutputStream output = new FileOutputStream(document)) {
                output.write(new byte[24]);
            }
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<NativeSceneRenderer.AssetLoad> status = new AtomicReference<>();
            main(() -> {
                home.importAsset(Uri.fromFile(document),true,result -> {
                    status.set(result);
                    done.countDown();
                });
                return null;
            });
            require(done.await(1600,TimeUnit.MILLISECONDS) && status.get()==NativeSceneRenderer.AssetLoad.FAILED,
                    "Invalid GLB import did not report failure");
            require(main(() -> wheelIs("stock",20) && home.number("nativeWheelSize_"+trim,0)==20),
                    "Failed import displaced the current wheel or diameter");
        } finally {
            if (!document.delete()) document.deleteOnExit();
        }
    }

    private void awaitTrim(String trim) throws Exception {
        await(() -> home.interactive() && trim.equals(home.trim())
                        && trim.equals(home.pref("modelTrim","phev34")),
                3400,"Model did not settle after wheel test: "+trim);
    }

    private void await(Callable<Boolean> predicate,long timeout,String message) throws Exception {
        long until = SystemClock.uptimeMillis()+timeout;
        do {
            if (main(predicate)) return;
            SystemClock.sleep(36);
        } while (SystemClock.uptimeMillis()<until);
        throw new AssertionError(message);
    }

    private boolean wheelIs(String key,int diameter) {
        return key.equals(home.selectedWheel()) && home.wheelDiameter()==diameter;
    }

    private boolean heightIs(float meters) {
        return Math.abs(home.number(HEIGHT,0)-meters)<.00001f;
    }

    private SeekBar brake() {
        SeekBar bar = (SeekBar)find(home,"Profundidade do freio",true);
        require(bar!=null,"Missing brake slider");
        return bar;
    }

    private void setHeight(SeekBar slider,int step,float expectedMeters) {
        Bundle value = new Bundle();
        value.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,step);
        int action = AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId();
        require(slider.performAccessibilityAction(action,value) && slider.getProgress()==step
                && heightIs(expectedMeters),"Wrong height at slider step "+step);
    }

    private void click(String label) {
        View control = find(home,label,false);
        require(control!=null && control.performClick(),"Missing wheel control: "+label);
    }

    private static View find(View view,String label,boolean slider) {
        if (!view.isShown()) return null;
        if (slider ? view instanceof SeekBar && TextUtils.equals(label,view.getContentDescription())
                : view instanceof TextView && TextUtils.equals(label,((TextView)view).getText())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)view;
            for (int i=group.getChildCount()-1;i>=0;i--) {
                View match = find(group.getChildAt(i),label,slider);
                if (match!=null) return match;
            }
        }
        return null;
    }

    private <T> T main(Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        runner.runOnMainSync(task);
        return task.get();
    }

    private static void require(boolean condition,String message) {
        if (!condition) throw new AssertionError(message);
    }
}
