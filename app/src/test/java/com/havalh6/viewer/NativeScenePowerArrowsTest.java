package com.havalh6.viewer;

import org.json.JSONArray;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.Assert.*;

public class NativeScenePowerArrowsTest {
    private static final int STRIDE = NativeSceneGeometry.VERTEX_STRIDE;

    private static ByteBuffer frame(NativeScenePowerPath path, int sign, long ms, float x, float y, float z) {
        ByteBuffer data = ByteBuffer.allocate(81 * STRIDE).order(ByteOrder.nativeOrder());
        NativeScenePowerArrows.write(data, path, sign, ms, x, y, z, new float[4], new float[3]);
        assertEquals(data.capacity(), data.position());
        data.flip();
        return data;
    }

    private static float axis(ByteBuffer data, int vertex, int coordinate) {
        return data.getFloat(vertex * STRIDE + coordinate * 4);
    }

    @Test public void nineTipsMarchByArcLengthAndKeepTheirBasesBehindEvenOnVerticalLegs() throws Exception {
        for (String route : new String[]{"[[0,0,0],[0,2,0]]", "[[0,0,0],[0,0,2]]",
                "[[0,0,0],[0,0,-2]]", "[[0,0,0],[0.4,0.8,-0.2],[1,0.2,-0.3]]"}) {
            NativeScenePowerPath path = NativeScenePowerPath.parse(new JSONArray(route));
            for (int sign : new int[]{1,-1}) {
                ByteBuffer data = frame(path, sign, 625, 0, 3, 0);
                assertEquals(data, frame(path, sign, 625 + 2500L * 100000, 0, 3, 0));
                for (int i = 0; i < 9; i++) {
                    float u = (.25f + i / 9f) % 1;
                    float[] p = new float[4], t = new float[3];
                    path.locate(sign < 0 ? 1-u : u, p, t);
                    int tip = i * 9 + 4;
                    for (int k = 0; k < 3; k++) {
                        assertEquals(p[k], axis(data,tip,k), 1e-6);
                        for (int side = 1; side <= 2; side++) {
                            float center = (axis(data,tip+side,k)+axis(data,tip+side+2,k))/2;
                            assertEquals(p[k] - sign * .052f * t[k], center, 1e-6);
                        }
                    }
                    for (int side = 1; side <= 4; side++) {
                        float sum = 0, dot = 0;
                        for (int k = 0; k < 3; k++) {
                            float d = axis(data,tip+side,k)-p[k]+sign*.052f*t[k];
                            sum += d*d;
                            dot += d*t[k];
                        }
                        assertEquals(.02, Math.sqrt(sum), 1e-6);
                        assertEquals(0, dot, 1e-6);
                    }
                }
            }
        }
    }

    @Test public void billboardFacesBothSideCamerasAndTheOverheadCamera() throws Exception {
        NativeScenePowerPath path = NativeScenePowerPath.parse(new JSONArray("[[0,0,0],[0,1,0]]"));
        for (int sign : new int[]{1,-1}) {
            for (float[] eye : new float[][]{{3,0,0},{-3,0,0},{0,3,0},{0,0,-3}}) {
                ByteBuffer data = frame(path,sign,sign>0 ? 0 : 2499,eye[0],eye[1],eye[2]);
                float width = 0, height = 0;
                for (int k = 0; k < 3; k++) {
                    float x = axis(data,1,k)-axis(data,0,k);
                    float y = axis(data,3,k)-axis(data,0,k);
                    width += x*x;
                    height += y*y;
                    assertEquals(axis(data,4,k), (axis(data,0,k)+axis(data,2,k))/2,1e-6);
                }
                assertEquals(.052*3.4,Math.sqrt(width),1e-6);
                assertEquals(.052*3.4,Math.sqrt(height),1e-6);
                assertEquals(sign>0,axis(data,0,4)<.5f);
                assertEquals(.5,axis(data,4,4),0);
            }
        }
    }

    @Test public void offAxisHalosKeepTheirProjectedSizeInAnOrthographicView() throws Exception {
        NativeScenePowerPath path = NativeScenePowerPath.parse(new JSONArray("[[-2,0,0],[2,0,0]]"));
        ByteBuffer data = frame(path,1,0,0,0,1);
        for (int i=0;i<9;i++) {
            int start = 9*i;
            for (int k=0;k<4;k++) assertEquals(0,axis(data,start+k,2),1e-6);
            assertEquals(.052*3.4,axis(data,start+1,0)-axis(data,start,0),1e-6);
            assertEquals(.052*3.4,axis(data,start+3,1)-axis(data,start,1),1e-6);
        }
    }

    @Test public void atlasSeparatesBlueDriveMintRecoveryAndWhiteHeads() {
        ByteBuffer atlas = ByteBuffer.allocate(32*68*4);
        NativeScenePowerArrows.pixels(atlas);
        assertEquals(0,atlas.get(3));
        assertEquals(0xbfe4ff,atlas.getInt((16*32+16)*4)>>>8);
        assertEquals(0xbfffdd,atlas.getInt((52*32+16)*4)>>>8);
        assertEquals(-1,atlas.getInt((34*32+16)*4));
        assertTrue((atlas.get((16*32+16)*4+3)&255)>55);
    }

    @Test public void shaderThresholdSeparatesEveryGlowTexelFromSolidHeads() {
        ByteBuffer atlas = ByteBuffer.allocate(32*68*4);
        NativeScenePowerArrows.pixels(atlas);
        for (int row = 0; row < 68; row++) {
            for (int col = 0; col < 32; col++) {
                int alpha = atlas.get((row*32+col)*4+3) & 255;
                if (row >= 32 && row < 36) assertEquals(255, alpha);
                else assertTrue(alpha <= Math.round(.30f * 255));
            }
        }
    }

    @Test public void haloTrianglesPrecedeClosedConeTrianglesAndNeverCrossArrows() {
        ByteBuffer data = ByteBuffer.allocate(9*24*2);
        NativeScenePowerArrows.indices(data);
        assertEquals(data.capacity(),data.position());
        data.flip();
        for (int i=0;i<9*24;i++) {
            int vertex = data.getShort();
            assertEquals(i<54 ? i/6 : (i-54)/18,vertex/9);
            assertEquals(i<54,vertex%9<4);
        }
    }
}
