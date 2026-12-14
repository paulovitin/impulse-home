package com.havalh6.viewer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;

import static org.junit.Assert.*;

public class NativeRimCatalogTest {
    @Test public void modelAndWheelMustBothMatch() throws Exception {
        NativeRimCatalog catalog = read(example());
        assertNull(catalog.fit("other","wheels/test.glb","test",19,1));
        assertNull(catalog.fit("body","custom","test",19,1));
        NativeRimFit.Result fit = catalog.fit("body","wheels/test.glb","test",20,2);
        assertEquals(.52f,fit.rimRadius,1e-6f);
        assertEquals(.226f,fit.rimFace,1e-6f);
        assertEquals(-.0224f,fit.autoDepthMeters,1e-6f);
        assertEquals(fit.left[14],-fit.right[14],1e-6f);
    }

    @Test public void truncatedCorruptAndUnknownProfilesAreRejected() throws Exception {
        byte[] bytes = example();
        for (int size : new int[]{0,4,8,15,bytes.length-1,bytes.length+1}) {
            assertThrows(IOException.class,() -> read(Arrays.copyOf(bytes,size)));
        }
        byte[] unknown = bytes.clone();
        unknown[3] = '2';
        assertThrows(IOException.class,() -> read(unknown));
        Arrays.fill(bytes,bytes.length-4,bytes.length,(byte)0xff);
        assertThrows(IOException.class,() -> read(bytes));
    }

    private static NativeRimCatalog read(byte[] bytes) throws IOException {
        return NativeRimCatalog.read(new ByteArrayInputStream(bytes));
    }

    private static byte[] example() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeBytes("RIM1");
        out.writeShort(1);
        out.writeShort(1);
        out.writeUTF("body");
        out.writeFloat(.08f);
        for (int i = 0; i < 4; i++) out.writeFloat(.25f+.01f*i);
        for (int i = 0; i < 8; i++) out.writeFloat(.11f);
        out.writeUTF("wheels/test.glb");
        for (int i = 0; i < 16; i++) out.writeFloat(i%5==0 ? 1f : 0f);
        out.writeFloat(.2f);
        out.writeFloat(.2f);
        out.writeFloat(.1f);
        return bytes.toByteArray();
    }
}
