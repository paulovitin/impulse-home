package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Geometry and the legacy global fog assignment format. */
final class NativeSceneFogSelection {
    static final String FRONT = "fogFront";
    static final String REAR = "fogRear";
    static final int STRIDE = 5;

    static final class Surface {
        final String id;
        final String entity;
        final int primitive;
        final String group;
        final float[] vertices;
        final int[] indices;
        private final int[] components;

        Surface(String id, String entity, int primitive, String group, float[] vertices, int[] indices) {
            this.id = id;
            this.entity = entity;
            this.primitive = primitive;
            this.group = group;
            this.vertices = vertices;
            this.indices = indices;
            int count = indices.length / 3;
            components = new int[count];
            int[] firstFace = new int[vertices.length / STRIDE];
            Arrays.fill(firstFace, -1);
            for (int face = 0; face < count; face++) {
                components[face] = face;
                for (int corner = 0; corner < 3; corner++) {
                    int vertex = indices[face * 3 + corner];
                    if (firstFace[vertex] < 0) firstFace[vertex] = face;
                    else {
                        int previous = component(firstFace[vertex]);
                        int current = component(face);
                        components[Math.max(previous, current)] = Math.min(previous, current);
                    }
                }
            }
        }

        private int component(int face) {
            int root = face;
            while (components[root] != root) root = components[root];
            while (components[face] != root) {
                int next = components[face];
                components[face] = root;
                face = next;
            }
            return root;
        }

        int[] componentIndices(int seed) {
            if (seed < 0 || seed >= components.length) return new int[0];
            int[] result = new int[indices.length];
            int size = 0;
            int component = component(seed);
            for (int face = 0; face < components.length; face++) {
                if (component(face) != component) continue;
                System.arraycopy(indices, face * 3, result, size, 3);
                size += 3;
            }
            return Arrays.copyOf(result, size);
        }

        int count() { return components.length; }

        float[] normals() {
            float[] normals = new float[vertices.length / STRIDE * 3];
            for (int face = 0; face < indices.length; face += 3) {
                int a = indices[face] * STRIDE, b = indices[face + 1] * STRIDE, c = indices[face + 2] * STRIDE;
                float x = vertices[b] - vertices[a], y = vertices[b + 1] - vertices[a + 1], z = vertices[b + 2] - vertices[a + 2];
                float u = vertices[c] - vertices[a], v = vertices[c + 1] - vertices[a + 1], w = vertices[c + 2] - vertices[a + 2];
                for (int corner = 0; corner < 3; corner++) {
                    int index = indices[face + corner] * 3;
                    normals[index] += y * w - z * v;
                    normals[index + 1] += z * u - x * w;
                    normals[index + 2] += x * v - y * u;
                }
            }
            return normals;
        }

        private float[] worldVertices(float[] world) {
            float[] positions = new float[vertices.length / STRIDE * 3];
            for (int vertex = 0; vertex < vertices.length / STRIDE; vertex++) {
                int p = vertex * STRIDE;
                for (int axis = 0; axis < 3; axis++) {
                    positions[vertex * 3 + axis] = world[axis] * vertices[p]
                            + world[4 + axis] * vertices[p + 1] + world[8 + axis] * vertices[p + 2]
                            + world[12 + axis];
                }
            }
            return positions;
        }

        int nearestFace(float[] world, float[] point, float[] score) {
            float[] positions = worldVertices(world);
            int nearest = -1;
            for (int face = 0; face < count(); face++) {
                int offset = face * 3;
                float distance = distanceSquared(positions, indices[offset] * 3, indices[offset + 1] * 3,
                        indices[offset + 2] * 3, point);
                if (distance < score[0]) {
                    score[0] = distance;
                    nearest = face;
                }
            }
            return nearest;
        }

        int rayFace(float[] world, float[] ray, float[] score) {
            float[] positions = worldVertices(world);
            int nearest = -1;
            float dx = ray[3] - ray[0], dy = ray[4] - ray[1], dz = ray[5] - ray[2];
            for (int face = 0; face < count(); face++) {
                int offset = face * 3;
                float hit = rayTriangle(positions, indices[offset] * 3, indices[offset + 1] * 3,
                        indices[offset + 2] * 3, ray, dx, dy, dz);
                if (hit < score[0]) {
                    score[0] = hit;
                    nearest = face;
                }
            }
            return nearest;
        }
    }

    private NativeSceneFogSelection() {}

    static List<Surface> read(InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(stream);
        if (input.readInt() != 0x49464f47 || input.readInt() != 1) throw new IOException("Unsupported fog geometry");
        int count = checked(input.readInt(), 1, 64);
        List<Surface> surfaces = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String stable = string(input);
            String entity = string(input);
            int primitive = checked(input.readInt(), 0, 64);
            String group = checked(input.readInt(), 1, 2) == 1 ? FRONT : REAR;
            int vertexCount = checked(input.readInt(), 3, 16384);
            float[] vertices = new float[vertexCount * STRIDE];
            for (int vertex = 0; vertex < vertices.length; vertex++) {
                float value = input.readFloat();
                if (!Float.isFinite(value)) throw new IOException("Invalid fog vertex");
                vertices[vertex] = value;
            }
            int[] faces = new int[checked(input.readInt(), 3, 16384 * 3)];
            if (faces.length % 3 != 0) throw new IOException("Invalid fog triangle count");
            for (int index = 0; index < faces.length; index++) {
                faces[index] = checked(input.readInt(), 0, vertexCount - 1);
            }
            surfaces.add(new Surface(stable, entity, primitive, group, vertices, faces));
        }
        return surfaces;
    }

    static List<String> ids(String json, String group) {
        JSONArray array = jsonObject(json).optJSONArray(group);
        if (array == null) return Collections.emptyList();
        Set<String> unique = new LinkedHashSet<>();
        for (int i = 0; i < Math.min(64, array.length()); i++) {
            String id = array.optString(i, "");
            if (!id.isEmpty() && id.length() <= 384) unique.add(id);
        }
        return new ArrayList<>(unique);
    }

    static String replace(String json, String group, List<String> ids) {
        JSONObject settings = jsonObject(json);
        try {
            settings.put(group, new JSONArray(ids));
            return settings.toString();
        } catch (JSONException e) {
            throw new IllegalArgumentException("Invalid fog assignment", e);
        }
    }

    static int seed(Surface surface, String id) {
        if (surface.id.equals(id)) return -1;
        if (!id.startsWith(surface.id + "|")) return -2;
        String suffix = id.substring(surface.id.length() + 1);
        if (suffix.startsWith("cx")) return 0;
        if (suffix.startsWith("f")) {
            try {
                int index = Integer.parseInt(suffix.substring(1));
                if (index >= 0 && index < surface.count()) return index;
            } catch (NumberFormatException ignored) {
            }
        }
        return -2;
    }

    private static JSONObject jsonObject(String json) {
        if (json == null || json.isEmpty()) return new JSONObject();
        try {
            return new JSONObject(json);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static String string(DataInputStream input) throws IOException {
        byte[] bytes = new byte[checked(input.readInt(), 1, 384)];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static int checked(int value, int min, int max) throws IOException {
        if (value < min || value > max) throw new IOException("Fog geometry outside bounds");
        return value;
    }

    private static float distanceSquared(float[] v, int a, int b, int c, float[] p) {
        float abx = v[b] - v[a], aby = v[b + 1] - v[a + 1], abz = v[b + 2] - v[a + 2];
        float acx = v[c] - v[a], acy = v[c + 1] - v[a + 1], acz = v[c + 2] - v[a + 2];
        float ax = p[0] - v[a], ay = p[1] - v[a + 1], az = p[2] - v[a + 2];
        float ab = square(abx, aby, abz), ac = square(acx, acy, acz);
        float cross = abx * acx + aby * acy + abz * acz;
        float pu = abx * ax + aby * ay + abz * az, pv = acx * ax + acy * ay + acz * az;
        float determinant = ab * ac - cross * cross;
        if (determinant > 0f) {
            float u = (pu * ac - pv * cross) / determinant;
            float w = (pv * ab - pu * cross) / determinant;
            if (u >= 0f && w >= 0f && u + w <= 1f) {
                return square(ax - u * abx - w * acx, ay - u * aby - w * acy, az - u * abz - w * acz);
            }
        }
        return Math.min(segmentSquared(v, a, b, p), Math.min(segmentSquared(v, a, c, p), segmentSquared(v, b, c, p)));
    }

    private static float rayTriangle(float[] v, int a, int b, int c, float[] from, float dx, float dy, float dz) {
        float abx = v[b] - v[a], aby = v[b + 1] - v[a + 1], abz = v[b + 2] - v[a + 2];
        float acx = v[c] - v[a], acy = v[c + 1] - v[a + 1], acz = v[c + 2] - v[a + 2];
        float px = dy * acz - dz * acy, py = dz * acx - dx * acz, pz = dx * acy - dy * acx;
        double determinant = (double) abx * px + (double) aby * py + (double) abz * pz;
        if (determinant == 0.0 || !Double.isFinite(determinant)) return Float.POSITIVE_INFINITY;
        float tx = from[0] - v[a], ty = from[1] - v[a + 1], tz = from[2] - v[a + 2];
        double u = ((double) tx * px + (double) ty * py + (double) tz * pz) / determinant;
        final double edge = 1e-6;
        if (u < -edge || u > 1 + edge) return Float.POSITIVE_INFINITY;
        float qx = ty * abz - tz * aby, qy = tz * abx - tx * abz, qz = tx * aby - ty * abx;
        double w = ((double) dx * qx + (double) dy * qy + (double) dz * qz) / determinant;
        if (w < -edge || u + w > 1 + edge) return Float.POSITIVE_INFINITY;
        double t = ((double) acx * qx + (double) acy * qy + (double) acz * qz) / determinant;
        return t >= 0 && t <= 1 ? (float) t : Float.POSITIVE_INFINITY;
    }

    private static float segmentSquared(float[] v, int a, int b, float[] p) {
        float x = v[b] - v[a], y = v[b + 1] - v[a + 1], z = v[b + 2] - v[a + 2];
        float px = p[0] - v[a], py = p[1] - v[a + 1], pz = p[2] - v[a + 2];
        float magnitude = square(x, y, z);
        float t = magnitude == 0f ? 0f : Math.max(0f, Math.min(1f, (px * x + py * y + pz * z) / magnitude));
        return square(px - t * x, py - t * y, pz - t * z);
    }

    private static float square(float x, float y, float z) { return x * x + y * y + z * z; }
}
