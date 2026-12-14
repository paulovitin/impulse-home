package com.havalh6.viewer;

import java.util.Arrays;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class NativeRimGeometryTest {
    private static final float EPSILON = 2e-6f;
    private static final double[] IDENTITY = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private static final float[] HUB = {-.4f,-.4f,.12f, .4f,-.4f,.12f, 0,.4f,.12f};

    @Test public void measuresAGenuineCenterHitAndFallsBackToTheDeepestPointForAnOpenHub() {
        NativeRimGeometry geometry = new NativeRimGeometry();
        annulus(geometry,128,2,1.6,.25,true,IDENTITY);
        annulus(geometry,64,2,1.6,-.25,false,IDENTITY);
        NativeRimFit.WheelProfile open = geometry.finish();
        assertEquals(-.125f,open.centerRayZ,EPSILON);
        geometry.add(HUB,null,false,IDENTITY,null);
        NativeRimFit.WheelProfile covered = geometry.finish();
        assertEquals(.125f,covered.outerZ,EPSILON);
        assertEquals(.125f,covered.halfSpan,EPSILON);
        assertEquals(.06f,covered.centerRayZ,EPSILON);
    }

    @Test public void alignsTheNegativeFaceOfATransformedNodeWithoutMutatingItsPositions() {
        // -90° around Y, scale 2 and translation. The outward face is on world -X.
        double[] transform = {0,0,2,0, 0,2,0,0, -2,0,0,0, 5,2,-3,1};
        NativeRimGeometry geometry = new NativeRimGeometry();
        annulus(geometry,128,2,1.6,.25,true,transform);
        annulus(geometry,64,2,1.6,-.25,false,transform);
        float[] hub = HUB.clone();
        geometry.add(hub,null,false,transform,null);
        Arrays.fill(transform,0); // Caller may reuse its matrix for another node.
        NativeRimFit.WheelProfile rim = geometry.finish();
        float[] outward = point(rim.normalization,4.5f,2,1);
        assertEquals(1,Math.hypot(outward[0],outward[1]),EPSILON);
        assertEquals(.125f,outward[2],EPSILON);
        assertEquals(.06f,rim.centerRayZ,EPSILON);
        assertArrayEquals(new float[]{0,0,0},point(rim.normalization,5,2,-3),EPSILON);
        assertArrayEquals(HUB,hub,0);
    }

    @Test public void prefersTheFrontLipRayConsensusOverDenselyTessellatedRearVertices() {
        NativeRimGeometry geometry = new NativeRimGeometry();
        annulus(geometry,64,2,1.6,.25,true,IDENTITY);
        annulus(geometry,960,2,1.6,-.25,false,IDENTITY);
        annulus(geometry,1400,1.2,.7,.19,true,IDENTITY);
        NativeRimFit.WheelProfile rim = geometry.finish();
        assertEquals(.125f,rim.outerZ,EPSILON);
        assertEquals(.125f,rim.halfSpan,EPSILON);
    }

    @Test public void honorsMaterialSidednessAndAccessorBounds() {
        NativeRimGeometry geometry = new NativeRimGeometry();
        annulus(geometry,128,2,1.6,.25,true,IDENTITY);
        annulus(geometry,64,2,1.6,-.25,false,IDENTITY);
        float[] clockwiseHub = {-.4f,-.4f,.12f, 0,.4f,.12f, .4f,-.4f,.12f};
        float[] bounds = {-.4f,-.4f,.12f, .4f,.4f,.35f};
        geometry.add(clockwiseHub,null,false,IDENTITY,bounds);
        NativeRimFit.WheelProfile culled = geometry.finish();
        assertEquals(-.15f,culled.centerRayZ,EPSILON);
        geometry.add(clockwiseHub,null,true,IDENTITY,bounds);
        NativeRimFit.WheelProfile bothSides = geometry.finish();
        assertEquals(.035f,bothSides.centerRayZ,EPSILON);
        assertEquals(.1f,bothSides.outerZ,EPSILON);
    }

    @Test public void rejectsMalformedMeshesWithoutAddingThem() {
        NativeRimGeometry geometry = new NativeRimGeometry();
        assertThrows(IllegalArgumentException.class,geometry::finish);
        assertThrows(IllegalArgumentException.class,() -> geometry.add(HUB,new int[]{0,1,3},true,IDENTITY,null));
        assertThrows(IllegalArgumentException.class,() -> geometry.add(
                new float[]{0,0,0, Float.NaN,0,0, 0,0,0},null,true,IDENTITY,null));
        assertThrows(IllegalArgumentException.class,() -> geometry.add(HUB,null,true,IDENTITY,
                new float[]{1,0,0,-1,0,0}));
        assertThrows(IllegalArgumentException.class,geometry::finish);
        geometry.add(new float[9],null,true,IDENTITY,null);
        assertThrows(IllegalArgumentException.class,geometry::finish);
    }

    @Test public void rejectsOverBudgetMeshesIncludingRepeatedLargeTriangles() {
        NativeRimGeometry geometry = new NativeRimGeometry();
        assertThrows(IllegalArgumentException.class,() -> geometry.add(new float[600_003],
                new int[]{0,1,2},false,IDENTITY,null));
        int[] indices = new int[60_000];
        for (int i=0;i<indices.length;i++) indices[i] = i%3;
        geometry.add(new float[]{-2,-2,0, 2,-2,0, 0,2,0},indices,false,IDENTITY,null);
        assertThrows(IllegalArgumentException.class,geometry::finish);
    }

    private static void annulus(NativeRimGeometry geometry,int count,double outer,double inner,
            double z,boolean forward,double[] matrix) {
        float[] xyz = new float[count*6];
        int[] indices = new int[count*6];
        for (int i=0;i<count;i++) {
            double angle = i*2*Math.PI/count;
            int p = i*6;
            xyz[p] = (float)(outer*Math.cos(angle));
            xyz[p+1] = (float)(outer*Math.sin(angle));
            xyz[p+2] = (float)z;
            xyz[p+3] = (float)(inner*Math.cos(angle));
            xyz[p+4] = (float)(inner*Math.sin(angle));
            xyz[p+5] = (float)z;
            int a = 2*i, b = 2*((i+1)%count);
            indices[p] = a;
            indices[p+1] = forward ? b : b+1;
            indices[p+2] = forward ? b+1 : b;
            indices[p+3] = a;
            indices[p+4] = forward ? b+1 : a+1;
            indices[p+5] = forward ? a+1 : b+1;
        }
        geometry.add(xyz,indices,false,matrix,null);
    }

    private static float[] point(float[] matrix,float x,float y,float z) {
        return new float[]{matrix[0]*x+matrix[4]*y+matrix[8]*z+matrix[12],
                matrix[1]*x+matrix[5]*y+matrix[9]*z+matrix[13],
                matrix[2]*x+matrix[6]*y+matrix[10]*z+matrix[14]};
    }
}
