package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThrows;

public class NativeSceneGroundShadowTest {
    @Test public void optionsUseLegacyDefaultsAndClampEachRange() throws Exception {
        assertTrue(NativeSceneGroundShadow.DEFAULT.matches(NativeSceneGroundShadow.decode(null)));
        NativeSceneGroundShadow shadow = parse("{\"gain\":9,\"soft\":-1,\"contact\":\"invalid\"}");
        assertEquals(2f, shadow.gain, 0);
        assertEquals(0.25f, shadow.soft, 0);
        assertEquals(0.7f, shadow.contact, 0);
    }

    @Test public void contactOnlyStrengthensTheTyrePatches() throws Exception {
        NativeSceneGroundShadow plain = parse("{\"contact\":0}");
        NativeSceneGroundShadow contact = parse("{\"contact\":1.5}");
        assertEquals(plain.opacity(0, 0), contact.opacity(0, 0), 0.001f);
        float axle = .59f / NativeSceneGroundShadow.LENGTH_SCALE;
        float wheel = .83f / NativeSceneGroundShadow.WIDTH_SCALE;
        assertTrue(contact.opacity(axle, wheel) - plain.opacity(axle, wheel) > .2f);
        assertEquals(contact.opacity(axle, wheel), contact.opacity(-axle, -wheel), .0001f);
        assertEquals(0, contact.opacity(1, 1), 0.001f);
        assertEquals(NativeSceneGroundShadow.SIZE * NativeSceneGroundShadow.SIZE * 4, contact.pixels().remaining());
    }

    @Test public void penumbraReachesBeyondBothBumpersAndFadesBeforeTheTextureEdge() {
        NativeSceneGroundShadow shadow = NativeSceneGroundShadow.DEFAULT;
        float bumper = 1f / NativeSceneGroundShadow.LENGTH_SCALE;
        float sill = 1f / NativeSceneGroundShadow.WIDTH_SCALE;
        assertTrue(shadow.opacity(bumper, 0) > .42f);
        assertTrue(shadow.opacity(-bumper, sill) > .26f);
        assertEquals(0f, shadow.opacity(1, 0), .001f);
        assertEquals(0f, shadow.opacity(0, -1), .001f);
    }

    @Test public void darkeningAndPenumbraAreIndependent() throws Exception {
        NativeSceneGroundShadow soft = parse("{\"contact\":0,\"soft\":4}");
        NativeSceneGroundShadow hard = parse("{\"contact\":0,\"soft\":0.25}");
        NativeSceneGroundShadow dark = parse("{\"contact\":0,\"soft\":4,\"gain\":2}");
        assertEquals(soft.opacity(0, 0), hard.opacity(0, 0), 0);
        assertTrue(soft.opacity(0.8f, 0.4f) < hard.opacity(0.8f, 0.4f));
        assertTrue(dark.opacity(0.8f, 0.4f) > soft.opacity(0.8f, 0.4f));
    }

    @Test public void higherMovingPanelsCastWiderShadowsAlongTheLightDirection() throws Exception {
        NativeSceneGroundShadow shadow = parse("{\"soft\":4}");
        assertEquals(.9487f, NativeSceneGroundShadow.floorX(1f, 1f), 0.0001f);
        assertEquals(1.0513f, NativeSceneGroundShadow.floorZ(1f, 1f), 0.0001f);
        assertTrue(shadow.openingScale(1.2f) > shadow.openingScale(0.2f));
        assertEquals(0f, shadow.openingOpacity(0f), 0f);
        assertTrue(shadow.openingOpacity(1f) > shadow.openingOpacity(0.2f));
    }

    @Test public void filteredSunAndContactBlendOnceEvenAtIntermediateSoftness() throws Exception {
        int size = NativeSceneGroundShadow.SIZE, area = size * size;
        ByteBuffer data = ByteBuffer.allocate(16 + 10*area);
        data.putInt(0x49475244).putInt(1).putInt(size).putInt(5);
        for (int step = 0; step < 5; step++) {
            data.put(16 + step*2*area, (byte)(step*50));
            data.put(16 + (step*2+1)*area, (byte)102);
        }
        NativeSceneGroundShadow.Profile profile = new NativeSceneGroundShadow.Profile(
                new ByteArrayInputStream(data.array()));
        assertTrue(!profile.hasOpenings);
        NativeSceneGroundShadow medium = parse("{\"gain\":1,\"soft\":1.5,\"contact\":1}");
        ByteBuffer pixels = profile.pixels(medium);
        assertEquals(area*4, pixels.remaining());
        assertEquals(75 + 72, pixels.getInt()); // 75/255 sunlight plus 40% of the uncovered area
        assertEquals(0, pixels.getInt());
        assertEquals(75, profile.pixels(parse("{\"gain\":1,\"soft\":1.5,\"contact\":0}")).getInt());
        assertEquals(255, profile.pixels(parse("{\"gain\":2,\"soft\":4}")).getInt());
        assertEquals(0, profile.pixels(parse("{\"soft\":0.25,\"contact\":0}")).getInt());
        assertThrows(IOException.class, () -> new NativeSceneGroundShadow.Profile(
                new ByteArrayInputStream(data.array(),0,20)));
        data.putInt(8, 16);
        assertThrows(IOException.class, () -> new NativeSceneGroundShadow.Profile(new ByteArrayInputStream(data.array())));
    }

    @Test public void animatedLayersPreserveHingesAndInterpolateOnlySoftness() throws Exception {
        int size = NativeSceneGroundShadow.SIZE, area = size * size, tile = area * 4;
        int first = 16 + 10*area;
        ByteBuffer data = ByteBuffer.allocate(first + 30*tile);
        data.putInt(0x49475244).putInt(2).putInt(size).putInt(5);
        for (int step = 0; step < 5; step++) {
            data.put(16 + step*2*area, (byte)(step*10));
            data.put(16 + (step*2+1)*area, (byte)200);
            for (int panel = 0; panel < 6; panel++) {
                int base = first + (panel*5+step)*tile;
                for (int channel = 0; channel < 4; channel++)
                    data.put(base+channel, (byte)(panel*40 + step*10 + channel));
                data.put(base+tile-1, (byte)(250-step));
            }
        }
        NativeSceneGroundShadow.Profile profile = new NativeSceneGroundShadow.Profile(
                new ByteArrayInputStream(data.array()));
        assertTrue(profile.animated);
        for (float soft : new float[]{.25f, 1.5f, 4f}) {
            NativeSceneGroundShadow option = parse("{\"soft\":" + soft + "}");
            ByteBuffer atlas = profile.pixels(option, true);
            assertEquals(tile*7, atlas.remaining());
            int bias = soft == .25f ? 0 : Math.round(soft*10);
            assertEquals(bias, atlas.get(0) & 255);
            assertEquals(200, atlas.get(1) & 255);
            for (int panel = 0; panel < 6; panel++) {
                int base = (panel+1)*tile;
                for (int c = 0; c < 4; c++) assertEquals(panel*40+bias+c, atlas.get(base+c) & 255);
                assertEquals(Math.round(250-bias/10f), atlas.get(base+tile-1) & 255);
            }
        }
        assertThrows(IOException.class, () -> new NativeSceneGroundShadow.Profile(
                new ByteArrayInputStream(data.array(), 0, data.capacity()-1)));

        // A closed vehicle only needs the header and base layers, even for a v2 file.
        NativeSceneGroundShadow.Profile closed = new NativeSceneGroundShadow.Profile(
                new ByteArrayInputStream(data.array(), 0, first), false);
        assertTrue(closed.hasOpenings && !closed.animated);
        assertEquals(profile.pixels(NativeSceneGroundShadow.DEFAULT), closed.pixels(NativeSceneGroundShadow.DEFAULT));
        assertThrows(IllegalStateException.class, () -> closed.pixels(NativeSceneGroundShadow.DEFAULT, true));
        assertThrows(IOException.class, () -> new NativeSceneGroundShadow.Profile(
                new ByteArrayInputStream(data.array(), 0, first-1), false));
    }

    private static NativeSceneGroundShadow parse(String options) throws Exception {
        return NativeSceneGroundShadow.decode(new JSONObject(options));
    }
}
