package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.Map;

/** Traverses the selected glTF scene in the same coordinate frame as the imported asset. */
final class NativeRimScene {
    private static final int MAX_DEPTH = 128;
    private static final int MAX_NODE_VISITS = 16_384;
    private static final int MAX_PRIMITIVE_VISITS = 8_192;
    private static final double[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    private static final double[] ZERO = {0, 0, 0};
    private static final double[] ONE = {1, 1, 1};
    private static final double[] NO_ROTATION = {0, 0, 0, 1};

    interface Decoder {
        Mesh decode(JSONObject primitive) throws IOException, JSONException;
    }

    static final class Mesh {
        final float[] xyz;
        final int[] indices;

        Mesh(float[] xyz, int[] indices) {
            this.xyz = xyz;
            this.indices = indices;
        }
    }

    static NativeRimFit.WheelProfile measure(JSONObject gltf, Decoder decoder) throws IOException, JSONException {
        if (gltf == null || decoder == null) throw new IllegalArgumentException("Missing rim scene or decoder");
        NativeRimScene scene = new NativeRimScene(gltf, decoder);
        JSONArray scenes = array(gltf, "scenes");
        JSONObject selected = objectAt(scenes, index(gltf, "scene", 0), "scene");
        scene.visitNodes(array(selected, "nodes"), IDENTITY, 0);
        return scene.geometry.finish();
    }

    private final Decoder decoder;
    private final NativeRimGeometry geometry = new NativeRimGeometry();
    private final Map<JSONObject, Mesh> decoded = new IdentityHashMap<>();
    private final JSONArray nodes, meshes, accessors, materials;
    private final boolean[] visiting;
    private int nodeVisits, primitiveVisits;

    private NativeRimScene(JSONObject gltf, Decoder decoder) {
        this.decoder = decoder;
        nodes = array(gltf, "nodes");
        meshes = array(gltf, "meshes");
        accessors = array(gltf, "accessors");
        materials = array(gltf, "materials");
        int count = nodes == null ? 0 : nodes.length();
        if (count > MAX_NODE_VISITS) throw new IllegalArgumentException("Too many rim scene nodes");
        visiting = new boolean[count];
    }

    private void visitNodes(JSONArray children, double[] parent, int depth) throws IOException, JSONException {
        if (children == null || children.length() == 0) return;
        if (depth >= MAX_DEPTH || children.length() > MAX_NODE_VISITS - nodeVisits) {
            throw new IllegalArgumentException("Rim hierarchy exceeds traversal limits");
        }
        for (int i = 0; i < children.length(); i++) {
            if (++nodeVisits > MAX_NODE_VISITS) throw new IllegalArgumentException("Too many rim node references");
            int id = index(children.opt(i), "node");
            JSONObject node = objectAt(nodes, id, "node");
            if (visiting[id]) throw new IllegalArgumentException("Cycle in rim hierarchy");
            visiting[id] = true;
            double[] world = multiply(parent, localTransform(node));
            if (node.has("mesh")) {
                JSONObject mesh = objectAt(meshes, index(node, "mesh", -1), "mesh");
                addPrimitives(array(mesh, "primitives"), world);
            }
            visitNodes(array(node, "children"), world, depth + 1);
            visiting[id] = false;
        }
    }

    private void addPrimitives(JSONArray primitives, double[] world) throws IOException, JSONException {
        if (primitives == null || primitives.length() == 0) throw new IllegalArgumentException("Rim mesh has no primitives");
        if (primitives.length() > MAX_PRIMITIVE_VISITS - primitiveVisits) {
            throw new IllegalArgumentException("Too many rim primitive references");
        }
        primitiveVisits += primitives.length();
        for (int i = 0; i < primitives.length(); i++) {
            JSONObject primitive = objectAt(primitives, i, "primitive");
            int mode = index(primitive, "mode", 4);
            if (mode > 6) throw new IllegalArgumentException("Invalid rim primitive mode");
            if (mode != 4) continue;
            float[] bounds = positionBounds(primitive);
            boolean doubleSided = doubleSided(primitive);
            Mesh mesh = decoded.get(primitive);
            if (mesh == null) {
                mesh = decoder.decode(primitive);
                if (mesh == null) throw new IllegalArgumentException("Missing decoded rim primitive");
                decoded.put(primitive, mesh);
            }
            geometry.add(mesh.xyz, mesh.indices, doubleSided, world, bounds);
        }
    }

    private boolean doubleSided(JSONObject primitive) {
        if (!primitive.has("material")) return false;
        // No material variant is selected during import.
        JSONObject material = objectAt(materials, index(primitive, "material", -1), "material");
        if (!material.has("doubleSided")) return false;
        Object value = material.opt("doubleSided");
        if (!(value instanceof Boolean)) throw new IllegalArgumentException("Invalid doubleSided material property");
        return (Boolean) value;
    }

    private float[] positionBounds(JSONObject primitive) {
        JSONObject attributes = primitive.optJSONObject("attributes");
        if (attributes == null || !attributes.has("POSITION")) return null;
        int position = index(attributes, "POSITION", -1);
        if (accessors == null) return null;
        JSONObject accessor = objectAt(accessors, position, "position accessor");
        // glTF stores these bounds in component units even when the vertices are normalized.
        if (Boolean.TRUE.equals(accessor.opt("normalized"))) return null;
        if (!accessor.has("min") || !accessor.has("max")) return null;
        double[] min = vector(accessor, "min", 3, ZERO);
        double[] max = vector(accessor, "max", 3, ZERO);
        float[] bounds = new float[6];
        for (int axis = 0; axis < 3; axis++) {
            if (min[axis] > max[axis] || min[axis] < -Float.MAX_VALUE || max[axis] > Float.MAX_VALUE) {
                throw new IllegalArgumentException("Invalid rim position bounds");
            }
            bounds[axis] = (float) min[axis];
            bounds[axis + 3] = (float) max[axis];
        }
        return bounds;
    }

    private static double[] localTransform(JSONObject node) {
        if (node.has("matrix")) {
            double[] matrix = vector(node, "matrix", 16, IDENTITY);
            if (matrix[3] != 0 || matrix[7] != 0 || matrix[11] != 0 || matrix[15] != 1) {
                throw new IllegalArgumentException("Non-affine rim node matrix");
            }
            return matrix;
        }
        double[] q = vector(node, "rotation", 4, NO_ROTATION);
        double[] s = vector(node, "scale", 3, ONE);
        double[] t = vector(node, "translation", 3, ZERO);
        double x = q[0], y = q[1], z = q[2], w = q[3];
        return new double[]{
                (1 - 2 * (y * y + z * z)) * s[0], 2 * (x * y + z * w) * s[0], 2 * (x * z - y * w) * s[0], 0,
                2 * (x * y - z * w) * s[1], (1 - 2 * (x * x + z * z)) * s[1], 2 * (y * z + x * w) * s[1], 0,
                2 * (x * z + y * w) * s[2], 2 * (y * z - x * w) * s[2], (1 - 2 * (x * x + y * y)) * s[2], 0,
                t[0], t[1], t[2], 1
        };
    }

    private static double[] multiply(double[] a, double[] b) {
        double[] world = new double[16];
        world[15] = 1;
        for (int col = 0; col < 16; col += 4) {
            for (int row = 0; row < 3; row++) {
                double value = a[row] * b[col] + a[row + 4] * b[col + 1]
                        + a[row + 8] * b[col + 2] + a[row + 12] * b[col + 3];
                if (!finite(value)) throw new IllegalArgumentException("Nonfinite rim transform");
                world[col + row] = value;
            }
        }
        return world;
    }

    private static JSONArray array(JSONObject object, String key) {
        if (!object.has(key)) return null;
        JSONArray values = object.optJSONArray(key);
        if (values == null) throw new IllegalArgumentException("Invalid rim " + key + " array");
        return values;
    }

    private static JSONObject objectAt(JSONArray values, int index, String kind) {
        JSONObject value = values == null ? null : values.optJSONObject(index);
        if (value == null) throw new IllegalArgumentException("Invalid rim " + kind + " reference");
        return value;
    }

    private static int index(JSONObject object, String key, int defaultValue) {
        return object.has(key) ? index(object.opt(key), key) : defaultValue;
    }

    private static int index(Object source, String key) {
        double value = source instanceof Number ? ((Number) source).doubleValue() : Double.NaN;
        if (!(value >= 0 && value <= Integer.MAX_VALUE) || (int) value != value) {
            throw new IllegalArgumentException("Invalid rim " + key + " index");
        }
        return (int) value;
    }

    private static double[] vector(JSONObject object, String key, int count, double[] defaults) {
        JSONArray values = array(object, key);
        if (values == null) return defaults;
        if (values.length() != count) throw new IllegalArgumentException("Invalid rim " + key + " components");
        double[] result = new double[count];
        for (int i = 0; i < count; i++) {
            Object entry = values.opt(i);
            result[i] = entry instanceof Number ? ((Number) entry).doubleValue() : Double.NaN;
            if (!finite(result[i])) throw new IllegalArgumentException("Invalid rim " + key + " components");
        }
        return result;
    }

    private static boolean finite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }
}
