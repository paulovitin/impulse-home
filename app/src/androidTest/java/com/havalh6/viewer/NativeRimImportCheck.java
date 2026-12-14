package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.res.AssetManager;
import android.os.Bundle;

import org.json.JSONObject;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

/** Compare the actual on-device importer with the independently baked catalog. */
final class NativeRimImportCheck {
    private NativeRimImportCheck() {}

    static void verify(Instrumentation runner) throws Exception {
        AssetManager assets = runner.getTargetContext().getAssets();
        NativeRimCatalog catalog;
        try (InputStream table = assets.open("scene-wheels/catalog.bin")) {
            catalog = NativeRimCatalog.read(table);
        }
        String[] files = assets.list("www/assets/wheels");
        if (files==null) throw new AssertionError("No wheel models to compare");
        double[] elapsed = new double[files.length];
        int count = 0;
        float maxTransform = 0, maxDepth = 0;
        for (String file : files) {
            if (!file.endsWith(".glb")) continue;
            String path = "wheels/"+file;
            NativeRimFit.WheelProfile expected = catalog.wheelProfile(path);
            ByteBuffer source;
            try (InputStream in = assets.open("www/assets/"+path)) {
                source = NativeSceneAssets.readImported(in);
            }
            int limit = source.limit();
            long start = System.nanoTime();
            NativeRimFit.WheelProfile actual = NativeRimImport.measure(source);
            elapsed[count++] = (System.nanoTime()-start)/1e6;
            if (source.position()!=0 || source.limit()!=limit) throw new AssertionError("Importer consumed "+file);
            if (actual==null || expected==null) throw new AssertionError("Unmeasured wheel: "+file);
            for (int i=0; i<16; i++) {
                maxTransform = Math.max(maxTransform,Math.abs(expected.normalization[i]-actual.normalization[i]));
            }
            maxDepth = Math.max(maxDepth,Math.abs(expected.outerZ-actual.outerZ));
            maxDepth = Math.max(maxDepth,Math.abs(expected.halfSpan-actual.halfSpan));
            maxDepth = Math.max(maxDepth,Math.abs(expected.centerRayZ-actual.centerRayZ));
            if (!(maxTransform<2e-5f && maxDepth<2e-5f)) {
                throw new AssertionError("Unexpected transform or depth for "+file+": "+maxTransform+", "+maxDepth);
            }
        }
        if (count<26) throw new AssertionError("Insufficient wheel files");
        Arrays.sort(elapsed,0,count);
        Bundle report = new Bundle();
        report.putString("importProfiles",new JSONObject().put("files",count)
                .put("maxTransformDelta",maxTransform).put("maxDepthDelta",maxDepth)
                .put("medianMs",(elapsed[(count-1)/2]+elapsed[count/2])*.5)
                .put("maxMs",elapsed[count-1]).toString());
        runner.sendStatus(1,report);
    }
}
