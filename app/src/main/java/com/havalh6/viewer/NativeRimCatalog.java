package com.havalh6.viewer;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Tiny build-time measurements, shared across the four wheels and all trim changes. */
final class NativeRimCatalog {
    static final NativeRimCatalog EMPTY = new NativeRimCatalog();
    private final Map<String, NativeRimFit.TireProfile> tires = new HashMap<>();
    private final Map<String, NativeRimFit.WheelProfile> rims = new HashMap<>();

    private NativeRimCatalog() {}

    static NativeRimCatalog read(InputStream input) throws IOException {
        NativeRimCatalog result = new NativeRimCatalog();
        DataInputStream data = new DataInputStream(new BufferedInputStream(input));
        if (data.readInt() != 0x52494d31) throw new IOException("Invalid wheel catalog");
        int cars = data.readUnsignedShort();
        int wheels = data.readUnsignedShort();
        if (cars > 64 || wheels > 512) throw new IOException("Invalid wheel catalog size");
        try {
            for (int i = 0; i < cars; i++) {
                String path = data.readUTF();
                NativeRimFit.TireProfile tire = new NativeRimFit.TireProfile(
                        number(data), floats(data, 4), floats(data, 4), floats(data, 4));
                if (result.tires.put(path, tire) != null) throw new IOException("Duplicate tyre profile");
            }
            for (int i = 0; i < wheels; i++) {
                String path = data.readUTF();
                NativeRimFit.WheelProfile wheel = new NativeRimFit.WheelProfile(
                        floats(data, 16), number(data), number(data), number(data));
                if (result.rims.put(path, wheel) != null) throw new IOException("Duplicate rim profile");
            }
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid wheel measurements", e);
        }
        if (data.read() != -1) throw new IOException("Trailing wheel catalog data");
        return result;
    }

    private static float number(DataInputStream data) throws IOException {
        float value = data.readFloat();
        if (!Float.isFinite(value)) throw new IOException("Nonfinite wheel measurement");
        return value;
    }

    private static float[] floats(DataInputStream data, int count) throws IOException {
        float[] values = new float[count];
        for (int i = 0; i < count; i++) values[i] = number(data);
        return values;
    }

    NativeRimFit.WheelProfile wheelProfile(String path) {
        return rims.get(path);
    }

    NativeRimFit.Result fit(String body, String wheel, String catalogKey, float inches, float unitsPerMeter) {
        NativeRimFit.TireProfile tire = tires.get(body);
        NativeRimFit.WheelProfile rim = wheelProfile(wheel);
        if (tire == null || rim == null || !(unitsPerMeter > 0)) return null;
        return NativeRimFit.calculate(rim, tire, inches, unitsPerMeter, catalogKey);
    }

    NativeRimFit.Result fitImport(String body, NativeRimFit.WheelProfile rim, float inches, float unitsPerMeter) {
        NativeRimFit.TireProfile tire = tires.get(body);
        if (tire == null || !(unitsPerMeter > 0)) return null;
        try {
            return NativeRimFit.calculate(rim, tire, inches, unitsPerMeter, null);
        } catch (IllegalArgumentException invalidTransform) {
            return null;
        }
    }
}
