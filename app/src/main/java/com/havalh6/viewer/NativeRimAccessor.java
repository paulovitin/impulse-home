package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Reads the uncompressed position and index accessors of a glTF rim primitive. */
final class NativeRimAccessor {
    private static final int BYTE = 5120, UNSIGNED_BYTE = 5121, SHORT = 5122,
            UNSIGNED_SHORT = 5123, UNSIGNED_INT = 5125, FLOAT = 5126;
    private static final String QUANTIZATION = "KHR_mesh_quantization";

    interface Views {
        ByteBuffer view(int id) throws IOException, JSONException;
    }

    private NativeRimAccessor() {}

    static NativeRimScene.Mesh read(JSONObject gltf, JSONObject position, JSONObject indices, Views views)
            throws IOException, JSONException {
        int vertexCount = count(position, "VEC3", NativeRimGeometry.MAX_VERTICES);
        int corners = indices == null ? vertexCount : count(indices, "SCALAR", NativeRimGeometry.MAX_TRIANGLES * 3);
        if (corners % 3 != 0) throw new IllegalArgumentException("Rim index count is not a triangle list");

        int vertexType = integer(position, "componentType", -1);
        boolean normalized = normalized(position);
        if (vertexType == FLOAT ? normalized : !quantizedPosition(vertexType) || !usesQuantization(gltf)) {
            throw new IllegalArgumentException("Unsupported rim POSITION component type");
        }
        int indexType = indices == null ? 0 : integer(indices, "componentType", -1);
        if (indices != null && (!unsigned(indexType) || normalized(indices))) {
            throw new IllegalArgumentException("Unsupported rim index component type");
        }
        Layout vertices = layout(gltf, position, vertexCount, 3, vertexType, true, views);
        Layout elements = indices == null ? null : layout(gltf, indices, corners, 1, indexType, false, views);

        float[] xyz = new float[vertexCount * 3];
        if (vertices.base != null) for (int i = 0; i < vertexCount; i++) {
            putPosition(xyz, i, vertices.base, i, vertexType, normalized);
        }
        if (vertices.sparse != null) for (int i = 0; i < vertices.sparse.count; i++) {
            putPosition(xyz, vertices.sparse.destination(i), vertices.sparse.values, i, vertexType, normalized);
        }
        for (float value : xyz) {
            if (Float.isNaN(value) || Float.isInfinite(value)) throw new IllegalArgumentException("Nonfinite rim POSITION");
        }

        int[] result = null;
        if (elements != null) {
            result = new int[corners];
            if (elements.base != null) for (int i = 0; i < corners; i++) {
                result[i] = unsignedValue(elements.base.data, elements.base.at(i), indexType);
            }
            if (elements.sparse != null) for (int i = 0; i < elements.sparse.count; i++) {
                Region values = elements.sparse.values;
                result[elements.sparse.destination(i)] = unsignedValue(values.data, values.at(i), indexType);
            }
            int restart = indexType == UNSIGNED_BYTE ? 0xff : indexType == UNSIGNED_SHORT ? 0xffff : -1;
            for (int index : result) {
                if (index < 0 || index >= vertexCount || index == restart) {
                    throw new IllegalArgumentException("Invalid rim triangle index");
                }
            }
        }
        return new NativeRimScene.Mesh(xyz, result);
    }

    private static Layout layout(JSONObject gltf, JSONObject accessor, int count, int components,
            int type, boolean strided, Views views) throws IOException, JSONException {
        int bytes = componentBytes(type);
        int offset = integer(accessor, "byteOffset", 0);
        Region base = null;
        if (accessor.has("bufferView")) {
            base = region(gltf, accessor, count, components, bytes, strided, views);
        } else if (offset != 0) {
            throw new IllegalArgumentException("Rim accessor offset has no buffer view");
        }
        Sparse sparse = null;
        if (accessor.has("sparse")) {
            JSONObject patch = object(accessor, "sparse");
            int size = integer(patch, "count", -1);
            if (size <= 0 || size > count) throw new IllegalArgumentException("Invalid sparse rim accessor count");
            JSONObject sparseIndices = object(patch, "indices");
            int sparseType = integer(sparseIndices, "componentType", -1);
            if (!unsigned(sparseType)) throw new IllegalArgumentException("Unsupported sparse rim index type");
            Region destinations = region(gltf, sparseIndices, size, 1, componentBytes(sparseType), false, views);
            Region values = region(gltf, object(patch, "values"), size, components, bytes, false, views);
            sparse = new Sparse(size, sparseType, destinations, values);
            int previous = -1;
            for (int i = 0; i < size; i++) {
                int next = sparse.destination(i);
                if (next <= previous || next >= count) throw new IllegalArgumentException("Invalid sparse rim index order or range");
                previous = next;
            }
        }
        return new Layout(base, sparse);
    }

    private static Region region(JSONObject gltf, JSONObject reference, int count, int components, int bytes,
            boolean strided, Views views) throws IOException, JSONException {
        int id = integer(reference, "bufferView", -1);
        JSONArray definitions = gltf.optJSONArray("bufferViews");
        JSONObject definition = definitions == null || id < 0 ? null : definitions.optJSONObject(id);
        if (definition == null) throw new IllegalArgumentException("Invalid rim buffer view reference");
        int element = components * bytes;
        int stride = integer(definition, "byteStride", element);
        if (definition.has("byteStride") && (!strided || stride < element || stride < 4 || stride > 252 || stride % 4 != 0)) {
            throw new IllegalArgumentException("Invalid rim accessor stride");
        }
        int offset = integer(reference, "byteOffset", 0);
        int viewOffset = integer(definition, "byteOffset", 0);
        if (offset % bytes != 0 || ((long) offset + viewOffset) % bytes != 0) {
            throw new IllegalArgumentException("Misaligned rim accessor");
        }
        ByteBuffer slice = views.view(id);
        long end = offset + (long) (count - 1) * stride + element;
        if (slice == null || end > slice.limit()) throw new IllegalArgumentException("Truncated rim accessor");
        return new Region(slice.duplicate().order(ByteOrder.LITTLE_ENDIAN), offset, stride);
    }

    private static void putPosition(float[] result, int destination, Region source, int row,
            int type, boolean normalized) {
        int start = source.at(row), bytes = componentBytes(type);
        for (int axis = 0; axis < 3; axis++) {
            int at = start + axis * bytes;
            float value;
            switch (type) {
                case BYTE:
                    value = source.data.get(at);
                    if (normalized) value = Math.max(-1, value / 127);
                    break;
                case UNSIGNED_BYTE:
                    value = source.data.get(at) & 0xff;
                    if (normalized) value /= 255;
                    break;
                case SHORT:
                    value = source.data.getShort(at);
                    if (normalized) value = Math.max(-1, value / 32767);
                    break;
                case UNSIGNED_SHORT:
                    value = source.data.getShort(at) & 0xffff;
                    if (normalized) value /= 65535;
                    break;
                default:
                    value = source.data.getFloat(at);
            }
            result[destination * 3 + axis] = value;
        }
    }

    private static int unsignedValue(ByteBuffer data, int offset, int type) {
        if (type == UNSIGNED_BYTE) return data.get(offset) & 0xff;
        if (type == UNSIGNED_SHORT) return data.getShort(offset) & 0xffff;
        // Values above the signed range cannot address the bounded vertex array.
        return data.getInt(offset);
    }

    private static int componentBytes(int type) {
        if (type == BYTE || type == UNSIGNED_BYTE) return 1;
        return type == SHORT || type == UNSIGNED_SHORT ? 2 : 4;
    }

    private static boolean unsigned(int type) {
        return type == UNSIGNED_BYTE || type == UNSIGNED_SHORT || type == UNSIGNED_INT;
    }

    private static boolean quantizedPosition(int type) {
        return type == BYTE || type == UNSIGNED_BYTE || type == SHORT || type == UNSIGNED_SHORT;
    }

    private static boolean usesQuantization(JSONObject gltf) {
        return includesQuantization(gltf.optJSONArray("extensionsRequired"))
                || includesQuantization(gltf.optJSONArray("extensionsUsed"));
    }

    private static boolean includesQuantization(JSONArray extensions) {
        if (extensions != null) for (int i = 0; i < extensions.length(); i++) {
            if (QUANTIZATION.equals(extensions.opt(i))) return true;
        }
        return false;
    }

    private static int count(JSONObject accessor, String shape, int cap) {
        if (accessor == null || !shape.equals(accessor.opt("type"))) throw new IllegalArgumentException("Invalid rim accessor type");
        int count = integer(accessor, "count", -1);
        if (count <= 0 || count > cap) throw new IllegalArgumentException("Invalid or oversized rim accessor count");
        return count;
    }

    private static boolean normalized(JSONObject accessor) {
        if (!accessor.has("normalized")) return false;
        Object value = accessor.opt("normalized");
        if (!(value instanceof Boolean)) throw new IllegalArgumentException("Invalid rim accessor normalization flag");
        return (Boolean) value;
    }

    private static int integer(JSONObject object, String key, int fallback) {
        if (!object.has(key)) return fallback;
        Object value = object.opt(key);
        double number = value instanceof Number ? ((Number) value).doubleValue() : Double.NaN;
        if (!(number >= 0 && number <= Integer.MAX_VALUE) || (int) number != number) {
            throw new IllegalArgumentException("Invalid rim accessor " + key);
        }
        return (int) number;
    }

    private static JSONObject object(JSONObject from, String key) {
        JSONObject value = from.optJSONObject(key);
        if (value == null) throw new IllegalArgumentException("Invalid sparse rim accessor " + key);
        return value;
    }

    private static final class Region {
        final ByteBuffer data;
        final int offset, stride;

        Region(ByteBuffer data, int offset, int stride) {
            this.data = data;
            this.offset = offset;
            this.stride = stride;
        }

        int at(int row) { return offset + row * stride; }
    }

    private static final class Layout {
        final Region base;
        final Sparse sparse;

        Layout(Region base, Sparse sparse) {
            this.base = base;
            this.sparse = sparse;
        }
    }

    private static final class Sparse {
        final int count, type;
        final Region destinations, values;

        Sparse(int count, int type, Region destinations, Region values) {
            this.count = count;
            this.type = type;
            this.destinations = destinations;
            this.values = values;
        }

        int destination(int row) { return unsignedValue(destinations.data, destinations.at(row), type); }
    }
}
