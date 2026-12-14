package com.havalh6.viewer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class NativeSceneStudioLight {
    private static final float BACKGROUND_R = linear(0x16);
    private static final float BACKGROUND_G = linear(0x17);
    private static final float BACKGROUND_B = linear(0x1b);
    private static final Panel[] PANELS = {
            new Panel(5, 5, 15, 0, 11, 0, 0),
            new Panel(3.2f, 3.5f, 11, -9, 6, 7, 2),
            new Panel(2.6f, 3, 12, 10, 5, -3, 2),
            new Panel(2, 4, 9, 5, 5, -11, 2),
            new Panel(0.5f, 26, 26, 0, -7, 0, 0)
    };

    static ByteBuffer cubemap(int size) {
        ByteBuffer data = ByteBuffer.allocateDirect(6 * size * size * 3 * Float.BYTES)
                .order(ByteOrder.nativeOrder());
        for (int face = 0; face < 6; face++) {
            for (int row = 0; row < size; row++) {
                float v = 2f * (row + 0.5f) / size - 1f;
                for (int column = 0; column < size; column++) {
                    float u = 2f * (column + 0.5f) / size - 1f;
                    switch (face) {
                        case 0: pixel(data, 1, -v, -u); break;
                        case 1: pixel(data, -1, -v, u); break;
                        case 2: pixel(data, u, 1, v); break;
                        case 3: pixel(data, u, -1, -v); break;
                        case 4: pixel(data, u, -v, 1); break;
                        default: pixel(data, -u, -v, -1);
                    }
                }
            }
        }
        data.flip();
        return data;
    }

    private static void pixel(ByteBuffer output, float x, float y, float z) {
        float nearest = Float.POSITIVE_INFINITY;
        float value = 0;
        for (Panel panel : PANELS) {
            float distance = panel.intersection(x, y, z);
            if (distance < nearest) {
                nearest = distance;
                value = panel.value;
            }
        }
        output.putFloat(value == 0 ? BACKGROUND_R : value);
        output.putFloat(value == 0 ? BACKGROUND_G : value);
        output.putFloat(value == 0 ? BACKGROUND_B : value);
    }

    private static float linear(int component) {
        return (float) Math.pow((component / 255f + 0.055f) / 1.055f, 2.4f);
    }

    private static final class Panel {
        final float value, halfWidth, halfHeight, x, y, z;
        final float nx, ny, nz, rx, rz, ux, uy, uz, planeDistance;

        Panel(float value, float width, float height, float x, float y, float z, float targetY) {
            this.value = value;
            halfWidth = width / 2;
            halfHeight = height / 2;
            this.x = x;
            this.y = y;
            this.z = z;
            float length = (float) Math.sqrt(x * x + (y - targetY) * (y - targetY) + z * z);
            nx = -x / length;
            ny = (targetY - y) / length;
            nz = -z / length;
            float horizontal = (float) Math.hypot(nx, nz);
            rx = horizontal == 0 ? 1 : nz / horizontal;
            rz = horizontal == 0 ? 0 : -nx / horizontal;
            ux = ny * rz;
            uy = nz * rx - nx * rz;
            uz = -ny * rx;
            planeDistance = nx * x + ny * y + nz * z;
        }

        float intersection(float dx, float dy, float dz) {
            float facing = nx * dx + ny * dy + nz * dz;
            if (facing >= -0.00001f) return Float.POSITIVE_INFINITY;
            float distance = planeDistance / facing;
            float px = dx * distance - x;
            float py = dy * distance - y;
            float pz = dz * distance - z;
            return Math.abs(px * rx + pz * rz) <= halfWidth && Math.abs(px * ux + py * uy + pz * uz) <= halfHeight
                    ? distance : Float.POSITIVE_INFINITY;
        }
    }
}
