package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativeTyreVariantsTest {
    @Test public void usesThePristineRingForFallbackAndQuantizesLegacyDiameters() {
        assertEquals(0, NativeTyreVariants.preset(Float.NaN));
        assertEquals(1, NativeTyreVariants.preset(15));
        assertEquals(1, NativeTyreVariants.preset(19.49f));
        assertEquals(2, NativeTyreVariants.preset(19.5f));
        assertEquals(3, NativeTyreVariants.preset(20.9f));
        assertEquals(4, NativeTyreVariants.preset(24));
    }

    @Test public void matchesOnlyTheReservedChildNames() {
        assertEquals(0, NativeTyreVariants.ringIndex("ImpulseTyreBase"));
        assertEquals(1, NativeTyreVariants.ringIndex("ImpulseTyre19"));
        assertEquals(2, NativeTyreVariants.ringIndex("ImpulseTyre20"));
        assertEquals(3, NativeTyreVariants.ringIndex("ImpulseTyre21"));
        assertEquals(4, NativeTyreVariants.ringIndex("ImpulseTyre22"));
        assertEquals(-1, NativeTyreVariants.ringIndex("ImpulseTyre22-extra"));
        assertEquals(-1, NativeTyreVariants.ringIndex("Tire_SIDE"));
        assertEquals(-1, NativeTyreVariants.ringIndex(null));
    }

    @Test public void selectsExactlyOneChildFromACompleteGroup() {
        NativeTyreVariants.Group group = new NativeTyreVariants.Group();
        for (int i = 0; i < 5; i++) group.add(i, 100 + i);
        assertEquals(104, group.ring(NativeTyreVariants.preset(22)));
        assertEquals(101, group.ring(NativeTyreVariants.preset(19)));
        assertEquals(100, group.ring(NativeTyreVariants.preset(Float.NaN)));
    }

    @Test public void keepsOnlyThePristineRingForMissingDuplicateOrNonrenderableAlternatives() {
        NativeTyreVariants.Group legacy = new NativeTyreVariants.Group();
        assertEquals(0, legacy.ring(4));
        NativeTyreVariants.Group missing = new NativeTyreVariants.Group();
        missing.add(0, 100);
        missing.add(4, 104);
        assertEquals(100, missing.ring(4));
        NativeTyreVariants.Group duplicate = new NativeTyreVariants.Group();
        NativeTyreVariants.Group nonrenderable = new NativeTyreVariants.Group();
        for (int i = 0; i < 5; i++) {
            duplicate.add(i, 100 + i);
            nonrenderable.add(i, i == 1 ? 0 : 100 + i);
        }
        duplicate.add(2, 105);
        assertEquals(100, duplicate.ring(4));
        assertEquals(100, nonrenderable.ring(4));
    }
}
