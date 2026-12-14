package com.havalh6.viewer;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeLensPickTest {
    @Test public void preserveOnePixelLensesAndClampToTheScaledViewport() {
        assertEquals(426, NativeLensPick.bufferPixel(426,720,720));
        assertEquals(425, NativeLensPick.bufferPixel(425.99f,720,720));
        assertEquals(255, NativeLensPick.bufferPixel(426,720,432));
        assertEquals(576, NativeLensPick.bufferPixel(960,1920,1152));
        assertEquals(0, NativeLensPick.bufferPixel(-1,720,432));
        assertEquals(431, NativeLensPick.bufferPixel(720,720,432));
    }

    @Test public void perspectiveUsesShiftAndWorldCameraOrientation() {
        NativeLensPick pick = new NativeLensPick(1000,500,.7f,.6f);
        pick.projection[0]=pick.projection[5]=1;
        pick.projection[10]=pick.projection[11]=-1;
        pick.projection[14]=-2;
        pick.view[1]=pick.view[10]=1;
        pick.view[4]=-1;
        pick.view[14]=-5;
        // Relative to the optical center (700,200), taps 125 px right and
        // 250 px up project to (+.5,+2,-2) at this depth before the camera turn.
        assertArrayEquals(new float[]{2,-.5f,3},pick.world(new float[]{825,450,.5f}),1e-5f);
        assertNull(pick.world(new float[]{825,450,1}));
        float[] ray = pick.ray(new float[]{825,450,.36f});
        assertArrayEquals(ray,pick.ray(new float[]{825,450,.99f}),0);
        assertEquals(4,ray[2],1e-4);
        assertTrue(ray[5]<-100);
    }

    @Test public void orthographicHandlesOffAxisTranslationAndRejectsInvalidPicks() {
        NativeLensPick pick = new NativeLensPick(200,100,.5f,.5f);
        pick.view[0]=pick.view[5]=pick.view[10]=1;
        pick.projection[0]=pick.projection[5]=pick.projection[15]=1;
        pick.projection[10]=-.125;
        pick.projection[12]=.25;
        assertArrayEquals(new float[]{.25f,.5f,-4},pick.world(new float[]{150,75,.75f}),1e-5f);
        assertNull(pick.world(null));
        assertNull(pick.world(new float[]{Float.NaN,75,.75f}));
    }
}
