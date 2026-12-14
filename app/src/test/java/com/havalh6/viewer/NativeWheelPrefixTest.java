package com.havalh6.viewer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;

public class NativeWheelPrefixTest {
    @Test public void onlySwitchingFromAnInstalledHevBodyUsesTheDonor() {
        String gt = NativeSceneAssets.body("gt");
        String hev = NativeSceneAssets.body("hev");
        for (String previous : new String[] { null, gt, hev }) {
            for (String target : new String[] { gt, hev }) {
                assertEquals(hev.equals(previous) && gt.equals(target),
                        NativeSceneRenderer.useHevWheels(previous, target));
            }
        }
    }

    @Test public void readsThePrefixOnlyAndRejectsStaleOrCancelledData() throws Exception {
        ByteBuffer source = ByteBuffer.allocate(52).order(ByteOrder.LITTLE_ENDIAN);
        source.putInt(0x46546c67).putInt(2).putInt(52).putInt(4).putInt(0x4e4f534a);
        source.putInt(0x20207d7b).putInt(20).putInt(0x004e4942).putInt(7);
        byte[] body = source.array();
        ByteBuffer glb = ByteBuffer.allocate(36).order(ByteOrder.LITTLE_ENDIAN);
        glb.putInt(0x46546c67).putInt(2).putInt(36).putInt(4).putInt(0x4e4f534a);
        glb.putInt(0x20207d7b).putInt(4).putInt(0x004e4942).putInt(7);
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(glb.array());
        byte[] index = ByteBuffer.allocate(80).putInt(0x57484c31).putInt(32).putInt(4)
                .putInt(32).put(hash).put(glb.array(), 0, 32).array();
        ByteArrayInputStream input = new ByteArrayInputStream(body);
        ByteBuffer result = NativeWheelPrefix.read(new ByteArrayInputStream(index), input);
        assertTrue(result.isDirect());
        assertEquals(ByteOrder.LITTLE_ENDIAN, result.order());
        assertEquals(0, result.position());
        assertEquals(16, input.available());
        byte[] actual = new byte[result.remaining()];
        result.get(actual);
        assertArrayEquals(glb.array(), actual);
        ByteArrayInputStream cancelled = new ByteArrayInputStream(body);
        reject(index, cancelled, () -> cancelled.available() < body.length);
        assertEquals(32, cancelled.available());
        for (int offset : new int[] {0, 4, 8, 12, 16, 24, 28, 32}) {
            body[offset] ^= 1;
            reject(index, new ByteArrayInputStream(body), () -> false);
            body[offset] ^= 1;
        }
        reject(index, new ByteArrayInputStream(body, 0, 35), () -> false);
        index[16] ^= 1;
        reject(index, new ByteArrayInputStream(body), () -> false);
    }

    private static void reject(byte[] index, ByteArrayInputStream body, BooleanSupplier cancelled) {
        try {
            NativeWheelPrefix.read(new ByteArrayInputStream(index), body, cancelled);
            fail("Accepted invalid or cancelled donor data");
        } catch (IOException expected) {
            // Keep the embedded GT tyres.
        }
    }
}
