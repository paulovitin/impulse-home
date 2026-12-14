package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.*;

public class NativeScenePowerCellTest {
    @Test public void energizedUpperFaceFillsTheRecessButLeavesCellsSeparate() {
        checkGap("phev34", .230f, .0825f, .0485f, .0012f);
        checkGap("phev19", .192f, .0635f, .0523f, .0050f);
        checkGap("hev", .10933333f, .03326666f, .03614668f, .01050933f);
    }

    @Test public void customMaterialRequiresTheExpectedModuleShapeAndPivot() {
        NativeScenePowerCell profile = NativeScenePowerCell.forPack("phev34");
        float[] center = {0f, 0f, 0f};
        float[] dimensions = {.639f, .062075f, .105f};
        assertTrue(profile.matches(center, dimensions));
        assertFalse(profile.matches(new float[] {0f, .01f, 0f}, dimensions));
        assertFalse(profile.matches(center, new float[] {.639f, .062075f, .0825f}));
        assertFalse(NativeScenePowerCell.forPack("hev").matches(center, dimensions));
        assertNull(NativeScenePowerCell.forPack("unknown"));
    }

    private static void checkGap(String pack, float pitch, float authoredTop, float before, float after) {
        float[] shape = NativeScenePowerCell.forPack(pack).shaderShape();
        float expandedTop = authoredTop * (1f + shape[3]);
        assertEquals(shape[2] - NativeScenePowerCell.EDGE_MARGIN, expandedTop, 1e-6f);
        assertEquals(before, pitch - 2f * authoredTop * NativeScenePowerCell.LENGTH_SCALE, 1e-6f);
        assertEquals(after, pitch - 2f * expandedTop * NativeScenePowerCell.LENGTH_SCALE, 1e-6f);
    }
}
