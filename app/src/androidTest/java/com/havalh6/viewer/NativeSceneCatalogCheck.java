package com.havalh6.viewer;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Exercise all bundled wheel GLBs and local environments through Filament in the preview. */
final class NativeSceneCatalogCheck {
    private static final float DEPTH_TOLERANCE_METERS = .00002f;
    private final Instrumentation runner;
    private final NativeSceneView scene;

    private NativeSceneCatalogCheck(Instrumentation runner,NativeSceneView scene) {
        this.runner = runner;
        this.scene = scene;
    }

    static void verify(Instrumentation runner,NativeHome home,boolean snapshots) throws Exception {
        NativeSceneCatalogCheck test = new NativeSceneCatalogCheck(runner,home.scene);
        String originalWheel = home.selectedWheel();
        String originalEnvironment = home.pref("hdriKey","dyad");
        float originalDiameter = home.wheelDiameter();
        float originalBrakeDepth = home.number("wheelDepthOffset",Float.NaN);
        String originalCamera = home.scene.activeCameraPreset();
        try {
            test.checkRejectedImports(home, originalWheel, originalEnvironment);
            test.run(snapshots,originalDiameter);
            NativeRimImportCheck.verify(runner);
        } finally {
            runner.runOnMainSync(() -> {
                home.scene.setWheelSizeInches(originalDiameter);
                home.scene.setWheelDepthOffset(originalBrakeDepth);
                if (originalWheel.startsWith("content://")) home.scene.setCustomWheel(Uri.parse(originalWheel));
                else home.scene.setWheel(originalWheel);
                if (originalEnvironment.startsWith("content://")) home.scene.setCustomHdri(Uri.parse(originalEnvironment));
                else home.scene.setEnvironment(originalEnvironment);
                if (originalCamera != null) home.scene.setCameraPreset(originalCamera);
                home.scene.setOrbit(home.flag("camOrbitEnabled",false));
            });
        }
    }

    private void checkRejectedImports(NativeHome home, String wheel, String environment) throws Exception {
        String diameter = home.pref("wheelSizeInch","");
        java.io.File document = java.io.File.createTempFile("invalid-model", ".dat",
                runner.getTargetContext().getCacheDir());
        try {
            try (java.io.FileOutputStream stream = new java.io.FileOutputStream(document)) {
                stream.write(new byte[96]);
            }
            for (boolean rim : new boolean[]{true, false}) {
                CountDownLatch done = new CountDownLatch(1);
                AtomicReference<NativeSceneRenderer.AssetLoad> status = new AtomicReference<>();
                runner.runOnMainSync(() -> home.importAsset(Uri.fromFile(document), rim, value -> {
                    status.set(value);
                    done.countDown();
                }));
                if (!done.await(5, TimeUnit.SECONDS) || status.get() != NativeSceneRenderer.AssetLoad.FAILED)
                    throw new AssertionError("Invalid document accepted for " + (rim ? "wheel" : "environment"));
                if (!wheel.equals(home.selectedWheel()) || !environment.equals(home.pref("hdriKey", "dyad"))
                        || !diameter.equals(home.pref("wheelSizeInch","")))
                    throw new AssertionError("Failed import displaced a saved choice");
            }
        } finally {
            if (!document.delete()) document.deleteOnExit();
        }
    }

    private void run(boolean snapshots,float originalDiameter) throws Exception {
        runner.runOnMainSync(() -> {
            scene.setCameraPreset("side");
            scene.setWheel("stock");
            scene.setWheelDepthOffset(Float.NaN);
            scene.setSpeedKmh(0);
            scene.setOrbit(false);
            scene.setEnvironment("dyad");
        });
        SystemClock.sleep(1900);
        checkWheelFormats();
        runner.runOnMainSync(() -> scene.setWheelSizeInches(originalDiameter));
        String[] entries = runner.getTargetContext().getAssets().list("www/assets/wheel-thumbnails");
        if (entries == null) throw new AssertionError("Missing wheel catalog");
        Arrays.sort(entries);
        int count = 0;
        int shallowest = Integer.MIN_VALUE, deepest = Integer.MAX_VALUE;
        java.util.Set<Integer> offsets = new java.util.HashSet<>();
        for (String entry : entries) {
            if (!entry.endsWith(".png")) continue;
            String key = entry.substring(0,entry.length()-4);
            verifyWheel(key);
            int mm = Math.round(1000*scene.fittedWheelDepth());
            shallowest = Math.max(shallowest,mm);
            deepest = Math.min(deepest,mm);
            offsets.add(mm);
            if (snapshots && (key.startsWith("haval_") || key.equals("audi_rs5") || key.equals("rotiform_kps"))) {
                saveRim(key);
            }
            count++;
        }
        if (count!=26) throw new AssertionError("Incomplete wheel catalog: "+count);
        if (offsets.size()<2) throw new AssertionError("One brake depth was reused for the entire catalog");
        android.os.Bundle report = new android.os.Bundle();
        report.putString("wheelFit",new JSONObject().put("count",count).put("distinctMm",offsets.size())
                .put("minimumMm",deepest).put("maximumMm",shallowest).toString());
        runner.sendStatus(1,report);
        verifyCompletion("absent_catalog_wheel",NativeSceneRenderer.AssetLoad.FAILED);
        verifyCompletion(entries[entries.length-1].replace(".png",""),NativeSceneRenderer.AssetLoad.INSTALLED);
        verifySuperseded();
        for (String key : new String[]{"studio","st_peters","dyad"}) {
            change(key,() -> scene.setEnvironment(key));
        }
    }

    private void saveRim(String key) throws Exception {
        File root = runner.getTargetContext().getExternalFilesDir("wheel-fit");
        if (root==null) throw new AssertionError("No wheel snapshot directory");
        AtomicReference<Bitmap> result = new AtomicReference<>();
        runner.runOnMainSync(() -> result.set(scene.captureThumbnail(1920)));
        Bitmap image = result.get();
        if (image==null) throw new AssertionError("No snapshot for "+key);
        try (FileOutputStream out = new FileOutputStream(new File(root,key+".png"))) {
            if (!image.compress(Bitmap.CompressFormat.PNG,100,out)) throw new AssertionError("Snapshot failed");
        } finally {
            image.recycle();
        }
    }

    // Build a single-file text glTF from the packaged wheel on the device.
    // Its Draco stream is identical to the original binary model.
    private void checkWheelFormats() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream input = runner.getTargetContext().getAssets().open("www/assets/wheels/rotiform_kps.glb")) {
            byte[] chunk = new byte[16384];
            int n;
            while ((n = input.read(chunk)) != -1) bytes.write(chunk,0,n);
        }
        byte[] glb = bytes.toByteArray();
        ByteBuffer data = ByteBuffer.wrap(glb).order(ByteOrder.LITTLE_ENDIAN);
        int length = data.getInt(12);
        JSONObject document = new JSONObject(new String(glb,20,length,StandardCharsets.UTF_8));
        JSONObject buffer = document.getJSONArray("buffers").getJSONObject(0);
        String payload = android.util.Base64.encodeToString(glb,28+length,buffer.getInt("byteLength"),android.util.Base64.NO_WRAP);
        long entryFrame = scene.getRenderedFrameCount();
        runner.runOnMainSync(() -> scene.setWheelSizeInches(21f));
        int[] stock = settledFrame(entryFrame);
        entryFrame = scene.getRenderedFrameCount();
        verifyWheel("rotiform_kps");
        int[] catalog = settledFrame(entryFrame);
        float catalogDepth = wheelDepth("catalog KPS");
        buffer.put("uri","data:application/octet-stream;base64," + payload);
        int[] text = settledFrame(checkDocument(".gltf",gltfBytes(document),true));
        float textDepth = wheelDepth("text KPS");
        requireDepth(catalogDepth,textDepth,"catalog vs text KPS");
        buffer.put("uri","missing.bin");
        checkDocument(".gltf",gltfBytes(document),false);
        if (differentPixels(text,settledFrame(-1)) > 10) throw new AssertionError("Rejected file replaced the active wheel");
        requireDepth(textDepth,wheelDepth("after rejected import"),"rejected import");
        int[] binary = settledFrame(checkDocument(".glb",glb,true));
        float binaryDepth = wheelDepth("binary KPS");
        requireDepth(catalogDepth,binaryDepth,"catalog vs binary KPS");
        requireDepth(textDepth,binaryDepth,"text vs binary KPS");
        int changed = differentPixels(stock,binary);
        int different = differentPixels(binary,text);
        int catalogText = differentPixels(catalog,text), catalogBinary = differentPixels(catalog,binary);
        int pixelTolerance = Math.max(10,changed/100);
        if (changed < 50 || different > pixelTolerance || catalogText > pixelTolerance || catalogBinary > pixelTolerance) {
            throw new AssertionError("Wheel formats disagree: stock delta " + changed + ", format delta " + different
                    + ", catalog vs text " + catalogText + ", catalog vs binary " + catalogBinary);
        }
        byte[] bin = Arrays.copyOfRange(glb,28+length,28+length+buffer.getInt("byteLength"));
        JSONObject changedRim = new JSONObject(new String(glb,20,length,StandardCharsets.UTF_8));
        scaleSceneDepth(changedRim,.25);
        settledFrame(checkDocument(".glb",glbBytes(changedRim,bin),true));
        float deep = wheelDepth("modified Draco 1/4");
        scaleSceneDepth(changedRim,.125);
        settledFrame(checkDocument(".glb",glbBytes(changedRim,bin),true));
        float shallow = wheelDepth("modified Draco 1/8");
        // Offline measurement of KPS's normalized lip-to-hub gap is 0.14610884.
        // Both narrowed variants are below the tyre compression threshold.
        requireDepth(.00463896f,shallow-deep,"changed Draco geometry");
        JSONObject plain = checkUncompressedWheel();
        android.os.Bundle report = new android.os.Bundle();
        report.putString("wheelFormats",new JSONObject().put("pixels",binary.length)
                .put("changedFromStock",changed).put("changedBetweenFormats",different)
                .put("catalogVsBinaryPixels",catalogBinary).put("catalogVsTextPixels",catalogText)
                .put("catalogDepthMm",1000*catalogDepth).put("binaryDepthMm",1000*binaryDepth)
                .put("textDepthMm",1000*textDepth)
                .put("modifiedDracoQuarterDepthMm",1000*deep).put("modifiedDracoEighthDepthMm",1000*shallow)
                .put("modifiedDracoDepthDeltaMm",1000*(shallow-deep)).put("uncompressed",plain)
                .put("externalBufferRejected",true).toString());
        runner.sendStatus(1,report);
        verifyWheel("stock");
    }

    private static byte[] gltfBytes(JSONObject document) {
        return document.toString().replace("\\/","/").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] glbBytes(JSONObject document, byte[] bin) {
        byte[] json = gltfBytes(document);
        int jsonLength = (json.length + 3) & ~3, binLength = (bin.length + 3) & ~3;
        ByteBuffer output = ByteBuffer.allocate(28+jsonLength+binLength).order(ByteOrder.LITTLE_ENDIAN);
        output.putInt(0x46546c67).putInt(2).putInt(output.capacity()).putInt(jsonLength).putInt(0x4e4f534a);
        output.put(json);
        while (output.position() < 20+jsonLength) output.put((byte) ' ');
        output.putInt(binLength).putInt(0x004e4942).put(bin);
        return output.array();
    }

    private static void scaleSceneDepth(JSONObject document, double z) throws Exception {
        JSONArray roots = document.getJSONArray("scenes").getJSONObject(document.optInt("scene",0)).getJSONArray("nodes");
        JSONArray nodes = document.getJSONArray("nodes");
        for (int i=0;i<roots.length();i++) {
            JSONObject node = nodes.getJSONObject(roots.getInt(i));
            if (node.has("matrix") || node.has("rotation")) throw new AssertionError("KPS root orientation changed");
            node.put("scale",new JSONArray().put(1).put(1).put(z));
        }
    }

    private JSONObject checkUncompressedWheel() throws Exception {
        settledFrame(checkDocument(".glb",syntheticRim(.04f),true));
        float deep = wheelDepth("uncompressed deep hub");
        settledFrame(checkDocument(".glb",syntheticRim(.12f),true));
        float shallow = wheelDepth("uncompressed shallow hub");
        // The outer radius is 2 in source coordinates and no axial fit clamp
        // applies. Moving only the centre changes depth by (.12 - .04)/2 * .254.
        requireDepth(.01016f,shallow-deep,"changed uncompressed hub");
        return new JSONObject().put("deepDepthMm",1000*deep).put("shallowDepthMm",1000*shallow)
                .put("deltaMm",1000*(shallow-deep));
    }

    private static byte[] syntheticRim(float hub) throws Exception {
        int sides = 32, vertices = sides*12+3;
        ByteBuffer bin = ByteBuffer.allocate(vertices*3*Float.BYTES).order(ByteOrder.LITTLE_ENDIAN);
        int[] triangles = {0,2,3,0,3,1};
        for (int face : new int[]{1,-1}) {
            for (int i=0;i<sides;i++) {
                for (int vertex : triangles) {
                    double angle = face*2*Math.PI*(i+vertex/2)/sides;
                    float radius = vertex%2 == 0 ? 2f : 1.6f;
                    bin.putFloat(radius*(float) Math.cos(angle)).putFloat(radius*(float) Math.sin(angle))
                            .putFloat(face*.25f);
                }
            }
        }
        bin.putFloat(-.4f).putFloat(-.4f).putFloat(hub).putFloat(.4f).putFloat(-.4f).putFloat(hub)
                .putFloat(0f).putFloat(.4f).putFloat(hub);
        JSONObject document = new JSONObject("{\"asset\":{\"version\":\"2.0\"},\"scene\":0,"
                + "\"scenes\":[{\"nodes\":[0]}],\"nodes\":[{\"mesh\":0}],"
                + "\"meshes\":[{\"primitives\":[{\"attributes\":{\"POSITION\":0},\"material\":0}]}],"
                + "\"materials\":[{\"doubleSided\":true}],"
                + "\"accessors\":[{\"bufferView\":0,\"componentType\":5126,\"type\":\"VEC3\","
                + "\"min\":[-2,-2,-0.25],\"max\":[2,2,0.25]}]}");
        document.getJSONArray("accessors").getJSONObject(0).put("count",vertices);
        document.put("buffers",new JSONArray().put(new JSONObject().put("byteLength",bin.capacity())));
        document.put("bufferViews",new JSONArray().put(new JSONObject().put("buffer",0).put("byteLength",bin.capacity())));
        return glbBytes(document,bin.array());
    }

    private static void requireDepth(float expected, float measured, String label) {
        if (!Float.isFinite(expected) || !Float.isFinite(measured) || Math.abs(expected-measured)>DEPTH_TOLERANCE_METERS)
            throw new AssertionError("Brake depth " + label + ": expected " + expected + " m, got " + measured + " m");
    }

    private float wheelDepth(String label) {
        float depth = scene.fittedWheelDepth();
        if (!Float.isFinite(depth) || Math.abs(depth)>=.30f)
            throw new AssertionError("Missing or invalid brake fit for " + label + ": " + depth);
        return depth;
    }

    private long checkDocument(String suffix, byte[] bytes, boolean valid) throws Exception {
        long before = scene.getRenderedFrameCount();
        File file = File.createTempFile("wheel", suffix, runner.getTargetContext().getCacheDir());
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(bytes);
            }
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<NativeSceneRenderer.AssetLoad> result = new AtomicReference<>();
            runner.runOnMainSync(() -> scene.setCustomWheel(Uri.fromFile(file), value -> {
                result.set(value);
                done.countDown();
            }));
            NativeSceneRenderer.AssetLoad expected = valid ? NativeSceneRenderer.AssetLoad.INSTALLED
                    : NativeSceneRenderer.AssetLoad.FAILED;
            if (!done.await(5,TimeUnit.SECONDS) || result.get()!=expected)
                throw new AssertionError("Wheel " + suffix + " expected " + expected + ", received " + result.get());
        } finally {
            if (!file.delete()) file.deleteOnExit();
        }
        return before;
    }

    private static int differentPixels(int[] a, int[] b) {
        if (a.length != b.length) throw new AssertionError("Catalog preview size changed");
        int count = 0;
        for (int i=0; i<a.length; i++) {
            if (Math.abs((a[i]&255)-(b[i]&255))>8 || Math.abs((a[i]>>8&255)-(b[i]>>8&255))>8 ||
                    Math.abs((a[i]>>16&255)-(b[i]>>16&255))>8) count++;
        }
        return count;
    }

    private void verifyWheel(String wheel) throws InterruptedException {
        AtomicReference<NativeSceneRenderer.AssetLoad> result = new AtomicReference<>();
        CountDownLatch completed = new CountDownLatch(1);
        change(wheel,() -> scene.selectCatalogWheel(wheel,value -> {
            result.set(value);
            completed.countDown();
        }));
        if (!completed.await(5,TimeUnit.SECONDS) || result.get()!=NativeSceneRenderer.AssetLoad.INSTALLED) {
            throw new AssertionError("Wheel did not report installation: "+wheel+" ("+result.get()+")");
        }
        wheelDepth(wheel);
    }

    private void verifyCompletion(String wheel,NativeSceneRenderer.AssetLoad expected) throws InterruptedException {
        AtomicReference<NativeSceneRenderer.AssetLoad> result = new AtomicReference<>();
        CountDownLatch completed = new CountDownLatch(1);
        runner.runOnMainSync(() -> scene.selectCatalogWheel(wheel,value -> {
            result.set(value);
            completed.countDown();
        }));
        if (!completed.await(5,TimeUnit.SECONDS) || result.get()!=expected) {
            throw new AssertionError("Expected "+expected+" for "+wheel+", got "+result.get());
        }
    }

    private void verifySuperseded() throws InterruptedException {
        AtomicReference<NativeSceneRenderer.AssetLoad> old = new AtomicReference<>();
        AtomicReference<NativeSceneRenderer.AssetLoad> current = new AtomicReference<>();
        CountDownLatch completed = new CountDownLatch(2);
        runner.runOnMainSync(() -> {
            scene.selectCatalogWheel("audi_rs5",value -> {
                old.set(value);
                completed.countDown();
            });
            scene.selectCatalogWheel("stock",value -> {
                current.set(value);
                completed.countDown();
            });
        });
        if (!completed.await(5,TimeUnit.SECONDS) || old.get()!=NativeSceneRenderer.AssetLoad.SUPERSEDED
                || current.get()!=NativeSceneRenderer.AssetLoad.INSTALLED) {
            throw new AssertionError("Wheel requests did not settle after a replacement: "+old.get()+", "+current.get());
        }
    }

    private void change(String name,Runnable apply) {
        int[] before = frame();
        long count = scene.getRenderedFrameCount();
        runner.runOnMainSync(apply);
        for (int attempt=0;attempt<35;attempt++) {
            SystemClock.sleep(140);
            if (scene.getRenderedFrameCount()==count) continue;
            int[] after = frame();
            if (differentPixels(before,after)>=50) {
                SystemClock.sleep(160);
                return;
            }
        }
        throw new AssertionError("No visible frame change for "+name);
    }

    private int[] settledFrame(long after) {
        int[] previous = null;
        for (int i=0;i<25;i++) {
            SystemClock.sleep(100);
            if (scene.getRenderedFrameCount()<=after) continue;
            int[] current = frame();
            if (previous != null && differentPixels(previous,current)<=10) return current;
            previous = current;
        }
        throw new AssertionError("No settled frame after wheel fit");
    }

    private int[] frame() {
        AtomicReference<Bitmap> result = new AtomicReference<>();
        for (int i=0;i<10 && result.get()==null;i++) {
            runner.runOnMainSync(() -> result.set(scene.captureThumbnail(960)));
            if (result.get()==null) SystemClock.sleep(100);
        }
        Bitmap bitmap = result.get();
        if (bitmap==null) throw new AssertionError("No stable catalog frame");
        int[] pixels = new int[bitmap.getWidth()*bitmap.getHeight()];
        bitmap.getPixels(pixels,0,bitmap.getWidth(),0,0,bitmap.getWidth(),bitmap.getHeight());
        bitmap.recycle();
        return pixels;
    }
}
