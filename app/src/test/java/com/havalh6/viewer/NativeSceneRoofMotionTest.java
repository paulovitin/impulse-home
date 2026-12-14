package com.havalh6.viewer;

import org.junit.Test;

import java.nio.ByteBuffer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NativeSceneRoofMotionTest {
    private static final float EPSILON = 0.0001f;

    @Test public void curtainFrameFacesUpAndDoesNotCoverTheOpening() {
        int stride = NativeSceneGeometry.VERTEX_STRIDE;
        ByteBuffer data = ByteBuffer.allocate(8 * stride);
        ByteBuffer order = ByteBuffer.allocate(24 * Short.BYTES);
        NativeSceneGeometry.writeCurtainFrame(data,order,1.3f,.8f);
        assertEquals(data.capacity(),data.position());
        assertEquals(order.capacity(),order.position());
        order.flip();
        double area = 0;
        while (order.hasRemaining()) {
            int a=order.getShort()*stride, b=order.getShort()*stride, c=order.getShort()*stride;
            double x=data.getFloat(a), y=data.getFloat(a+4);
            double u=data.getFloat(b), v=data.getFloat(b+4);
            double p=data.getFloat(c), q=data.getFloat(c+4);
            double twiceArea = (u-x)*(q-y) - (p-x)*(v-y);
            assertTrue(twiceArea > 0);
            assertTrue(Math.abs((x+u+p)/3) >= .65 - EPSILON || Math.abs((y+v+q)/3) >= .4 - EPSILON);
            area += twiceArea/2;
        }
        assertEquals(1.4*.9 - 1.3*.8,area,1e-6);
    }

    @Test public void ventLiftsWithoutSlidingOrPitching() {
        float[] frame = identity();
        NativeSceneRoofMotion.apply(false, 0.25f, 0.6f, frame);
        assertEquals(0, frame[12], EPSILON);
        assertEquals(0.015, frame[13], EPSILON);
        assertEquals(0, frame[1], EPSILON);
    }

    @Test public void hevGlassSlidesAndRotatesInItsLocalXYPlane() {
        float[] frame = identity();
        NativeSceneRoofMotion.apply(false, 1, 0.6f, frame);
        assertEquals(0.6, frame[12], EPSILON);
        assertEquals(0.015, frame[13], EPSILON);
        assertEquals(Math.sin(0.08), frame[1], EPSILON);
        assertEquals(0, frame[2], EPSILON);
    }

    @Test public void gtLimitsTravelAndPitchesAroundItsDifferentLocalAxis() {
        float[] max = identity();
        float[] limit = identity();
        NativeSceneRoofMotion.apply(true, 1, 0.9f, max);
        NativeSceneRoofMotion.apply(true, 0.75f, 0.9f, limit);
        assertArrayEquals(limit, max, EPSILON);
        assertEquals(0.60, max[12], EPSILON);
        assertEquals(0.026, max[13], EPSILON);
        assertEquals(0, max[1], EPSILON);
        assertTrue(max[2] > 0);
    }

    @Test public void curtainKeepsItsRearEdgeUntilTheVeryLastStepInBothDirections() {
        for (float closed : new float[]{.8f,1.3f}) {
            for (float open : new float[]{0,.25f,.995f,.999f,1,.999f,.995f,.25f,0}) {
                float width = NativeSceneRoofMotion.curtainWidth(closed,open);
                assertEquals(closed * (1.0 - open),width,1e-7);
                assertEquals(open < 1,width > 0);
            }
        }
    }

    private static float[] identity() {
        return new float[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    }
}
