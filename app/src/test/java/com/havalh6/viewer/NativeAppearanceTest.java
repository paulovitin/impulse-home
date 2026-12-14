package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class NativeAppearanceTest {
    @Test public void matchesOriginalLinearMaterialChannelsAndWindowFilmOpacity() {
        int gray = NativeAppearance.bodyColor("#C2C2C2");
        assertEquals(116/255f, NativeAppearance.paintComponent(gray,16), 0f);
        assertEquals(116/255f, NativeAppearance.paintComponent(gray, 8), 0f);
        assertEquals(116/255f, NativeAppearance.paintComponent(gray, 0), 0f);
        assertEquals(.536f, NativeAppearance.windowOpacity(-1), 1e-6f);
        assertEquals(.756f, NativeAppearance.windowOpacity(50), 1e-6f);
        assertEquals(.976f, NativeAppearance.windowOpacity(101), 1e-6f);
        assertEquals(.756f, NativeAppearance.windowOpacity(Float.NaN), 1e-6f);
    }

    @Test public void darkeningAffectsOnlyTheAppliedBodyColor() {
        assertEquals("#8B0000",NativeAppearance.swatch("#8B0000"));
        assertEquals(0xff530000,NativeAppearance.bodyColor("#8B0000"));
        assertEquals(0xff102038,NativeAppearance.bodyColor("#1B365D"));
        assertEquals(0xff747474,NativeAppearance.bodyColor("#C2C2C2"));
        assertEquals(0xfff4f5f7,NativeAppearance.bodyColor("#f4f5f7"));
        assertEquals(0xfff4f5f7,NativeAppearance.bodyColor("invalid"));
        assertEquals("#F4F5F7",NativeAppearance.swatch("stock"));
        assertEquals(0,NativeAppearance.bodyColor("stock"));
        assertEquals(0xff000000,NativeAppearance.bodyColor("#000000"));
    }

    @Test public void catalogAndCustomColorsSurviveReload() throws Exception {
        JSONObject saved = new JSONObject().put("#8B0000",new JSONObject().put("metalness",.23));
        NativeAppearance red = new NativeAppearance("#8b0000",saved);
        assertEquals(.23f,red.metallic,1e-5f);
        assertEquals(.8f,red.roughness,1e-5f);
        assertEquals(0,new NativeAppearance("#121214",saved).roughness,0);
        assertEquals(.85f,new NativeAppearance("#091104",saved).metallic,0);
        assertEquals(.75f,new NativeAppearance("#373738",saved).metallic,0);
        assertEquals(.63f,new NativeAppearance("invalid",saved).metallic,0);
    }

    @Test public void neutralGradeSkipsFilteringAndCombinedGradeStaysBounded() {
        assertEquals(1,NativeAppearance.gain(0,0),0);
        assertEquals(0,NativeAppearance.lift(0),0);
        assertEquals(2,NativeAppearance.gain(100,100),1e-5f);
        assertEquals(1/6f,NativeAppearance.lift(120),1e-5f);
        assertEquals(1,NativeAppearance.gain(-20,-30),0);
    }

    @Test public void vignetteBlendsRgbWithoutAffectingAlpha() {
        int base = NativeAppearance.background(null,false);
        assertEquals(0xffefefef,base);
        assertEquals(0xffa7a7a7,NativeAppearance.edge(base,"#000000",30));
        assertEquals(base,NativeAppearance.edge(base,"#ff1234",0));
        assertEquals(0xff060606,NativeAppearance.background("",true));
        assertEquals(0xff808000,NativeAppearance.edge(0xff00ff00,"#ff0000",50));
    }

    @Test public void vignetteOverlayCarriesTintAndBoundedOpacity() {
        assertEquals(0x80ff0000,NativeAppearance.vignetteColor("#ff0000",50));
        assertEquals(0xf2123456,NativeAppearance.vignetteColor("#123456",100));
        assertEquals(0x4d000000,NativeAppearance.vignetteColor("invalid",30));
        assertEquals(0x00ff0000,NativeAppearance.vignetteColor("#ff0000",-1));
    }

    @Test public void solidSceneBackgroundUsesTheWebExposureAndMatchesTheVignetteEdges() {
        int midday = NativeAppearance.sceneBackground("",false,1);
        assertEquals(0xffe0e0e0,midday);
        assertEquals(0xff9d9d9d,NativeAppearance.edge(midday,"#000000",30));
        assertEquals(0xff181818,NativeAppearance.sceneBackground("",true,1));
        assertEquals(0xffefefef,NativeAppearance.background("",false));
        assertEquals(midday,NativeAppearance.sceneBackground("",false,Float.NaN));
        assertTrue(NativeAppearance.sceneBackground("#6084bd",false,.5f)
                < NativeAppearance.sceneBackground("#6084bd",false,1.5f));
    }
}
