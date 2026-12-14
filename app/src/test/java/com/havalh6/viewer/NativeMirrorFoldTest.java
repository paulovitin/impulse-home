package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativeMirrorFoldTest {
    // Captured from _initDoors and _initMirrors after reversing the Web root
    // transform. Both GT supports are on the negative side of the world origin.
    @Test public void gtFoldsAtTheDoorAndMirrorEdgesOfTheNormalizedModel() {
        float length = 4.77380236f;
        NativeSceneGeometry.Bounds left = new NativeSceneGeometry.Bounds();
        left.maxZ = -1.83927034f;
        left.minZ = -2.16090883f;
        assertEquals(-1.84881795f,NativeSceneModel.doorHingeZ(left,true,length),1e-6f);
        left.minZ = -1.88188858f;
        left.maxZ = -1.70891656f;
        assertEquals(-1.87425049f,NativeSceneModel.mirrorHingeZ(left,true,length),1e-6f);

        NativeSceneGeometry.Bounds right = new NativeSceneGeometry.Bounds();
        right.minZ = -3.72975437f;
        right.maxZ = -3.40811598f;
        assertEquals(-3.72020677f,NativeSceneModel.doorHingeZ(right,false,length),1e-6f);
        right.minZ = -3.86014296f;
        right.maxZ = -3.68717095f;
        assertEquals(-3.69480903f,NativeSceneModel.mirrorHingeZ(right,false,length),1e-6f);
    }

    @Test public void hevAndBothPhevsAlreadyUseTheFiveUnitBody() {
        NativeSceneGeometry.Bounds box = new NativeSceneGeometry.Bounds();
        box.minZ = .93669503f;
        box.maxZ = 1.15224043f;
        assertEquals(.94469503f,NativeSceneModel.mirrorHingeZ(box,true,5),1e-6f);
        box.minZ = -1.15392104f;
        box.maxZ = -.93996654f;
        assertEquals(-.94796654f,NativeSceneModel.mirrorHingeZ(box,false,5),1e-6f);
    }

    @Test public void foldAndReverseFollowTheSameLinearTravelAtDifferentFrameRates() {
        for (int fps : new int[]{20,30,60}) {
            NativeSceneState state = new NativeSceneState();
            for (int pass=0;pass<2;pass++) {
                state.signal(NativeSceneState.Signal.MIRROR_FOLD,pass==0 ? "0" : "1",1);
                for (int frame=1;frame<=fps;frame++) {
                    state.advanceFrame(1f/fps);
                    double progress = Math.min(1,.02*60*frame/fps);
                    assertEquals(pass==0 ? progress : 1-progress,state.opening[NativeSceneState.MIRRORS],2e-6);
                }
            }
        }
    }
}
