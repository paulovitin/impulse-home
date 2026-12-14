package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Measures local wheels on the asset worker. Filament still owns resource loading and rendering. */
final class NativeRimImport implements NativeRimScene.Decoder, NativeRimAccessor.Views {
    private static final int JSON_LIMIT = 1024 * 1024;
    private static final int INLINE_LIMIT = 12 * 1024 * 1024;
    private static final int GLB = 0x46546c67;
    private static final int JSON = 0x4e4f534a;
    private static final int BIN = 0x004e4942;
    private final List<ByteBuffer> inline = new ArrayList<>();
    private final Map<Integer,ByteBuffer> buffers = new HashMap<>();
    private final JSONObject gltf;
    private final ByteBuffer binary;
    private final Base64Decoder decoder;
    private int inlineBytes, vertices, triangles;

    interface Base64Decoder {
        byte[] decode(byte[] bytes);
    }

    static NativeRimFit.WheelProfile measure(ByteBuffer source) {
        return measure(source, bytes -> android.util.Base64.decode(bytes, android.util.Base64.DEFAULT));
    }

    static NativeRimFit.WheelProfile measure(ByteBuffer source, Base64Decoder decoder) {
        try {
            NativeRimImport reader = new NativeRimImport(source,decoder);
            return NativeRimScene.measure(reader.gltf,reader);
        } catch (IOException | JSONException | RuntimeException | LinkageError e) {
            // An unmeasurable rim can still be rendered with Filament's bounds.
            return null;
        }
    }

    private NativeRimImport(ByteBuffer source, Base64Decoder decoder) throws JSONException,IOException {
        this.decoder = decoder;
        ByteBuffer input = source.slice().order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer json = input, bin = null;
        if (input.remaining() >= 20 && input.getInt(0)==GLB) {
            require(input.getInt(4)==2 && input.getInt(8)==input.limit() && input.getInt(16)==JSON);
            int length = input.getInt(12);
            json = slice(input,20,length);
            if (input.limit()-length-20 >= 8 && input.getInt(24+length)==BIN) {
                bin = slice(input,28+length,input.getInt(20+length));
            }
        }
        binary = bin;
        gltf = metadata(json);
    }

    // Leave potentially large embedded textures and buffers in place. Decode only
    // those buffer views actually referenced by a triangle or its position accessor.
    private JSONObject metadata(ByteBuffer json) throws IOException,JSONException {
        int start = 0, depth = 0;
        boolean string = false;
        ByteArrayOutputStream compact = new ByteArrayOutputStream(Math.min(json.limit(),16384));
        for (int i=0; i<json.limit(); i++) {
            require(compact.size()+i-start < JSON_LIMIT);
            byte c = json.get(i);
            if (string) {
                if (c=='\\') i++;
                else if (c=='"') string = false;
            } else if (c=='"') {
                string = true;
                if (json.limit()-i<7 || json.get(i+1)!='d' || json.get(i+2)!='a'
                        || json.get(i+3)!='t' || json.get(i+4)!='a' || json.get(i+5)!=':') continue;
                require(inline.size()<1024);
                append(compact,json,start,i+1-start);
                int first = i+6;
                i = first;
                while (i<json.limit() && json.get(i)!='"') i++;
                require(i<json.limit());
                compact.write(("data:"+inline.size()).getBytes(StandardCharsets.US_ASCII));
                inline.add(slice(json,first,i-first));
                start = i;
                string = false;
            } else if (c=='{' || c=='[') require(++depth<=96);
            else if (c=='}' || c==']') require(--depth>=0);
        }
        require(!string && depth==0);
        append(compact,json,start,json.limit()-start);
        return new JSONObject(new String(compact.toByteArray(),StandardCharsets.UTF_8));
    }

    private static void append(ByteArrayOutputStream out, ByteBuffer src, int offset, int length) {
        byte[] part = new byte[length];
        ByteBuffer copy = src.duplicate();
        copy.position(offset);
        copy.get(part);
        out.write(part,0,length);
    }

    @Override public NativeRimScene.Mesh decode(JSONObject primitive) throws JSONException,IOException {
        JSONArray accessors = gltf.getJSONArray("accessors");
        JSONObject pos = accessors.getJSONObject(primitive.getJSONObject("attributes").getInt("POSITION"));
        JSONObject idx = primitive.has("indices") ? accessors.getJSONObject(primitive.getInt("indices")) : null;
        int count = pos.getInt("count");
        require("VEC3".equals(pos.getString("type")) && count>0 && count<=NativeRimGeometry.MAX_VERTICES-vertices);
        int corners = idx==null ? count : idx.getInt("count");
        require((idx==null || "SCALAR".equals(idx.getString("type"))) && corners>0
                && corners%3==0 && corners/3<=NativeRimGeometry.MAX_TRIANGLES-triangles);
        vertices += count;
        triangles += corners/3;
        JSONObject ext = primitive.optJSONObject("extensions");
        JSONObject draco = ext==null ? null : ext.optJSONObject("KHR_draco_mesh_compression");
        if (draco==null) return NativeRimAccessor.read(gltf,pos,idx,this);
        int id = draco.getJSONObject("attributes").getInt("POSITION");
        ByteBuffer stream = view(draco.getInt("bufferView"));
        if (!stream.isDirect()) {
            ByteBuffer direct = ByteBuffer.allocateDirect(stream.remaining());
            direct.put(stream).flip();
            stream = direct;
        }
        float[] xyz = new float[3*count];
        int[] indices = new int[corners];
        require(NativeRimDraco.extract(stream,id,xyz,indices));
        return new NativeRimScene.Mesh(xyz,indices);
    }

    @Override public ByteBuffer view(int id) throws JSONException,IOException {
        JSONObject view = gltf.getJSONArray("bufferViews").getJSONObject(id);
        int index = view.getInt("buffer");
        ByteBuffer data = buffers.get(index);
        if (data==null) {
            JSONObject buffer = gltf.getJSONArray("buffers").getJSONObject(index);
            int length = buffer.getInt("byteLength");
            require(length>0);
            if (buffer.has("uri")) {
                String uri = buffer.getString("uri");
                require(uri.startsWith("data:") && length<=INLINE_LIMIT-inlineBytes);
                inlineBytes += length;
                ByteBuffer raw = inline.get(Integer.parseInt(uri.substring(5))).duplicate();
                int start = 0;
                while (start<raw.limit() && start<128 && raw.get(start)!=',') start++;
                require(start<raw.limit() && raw.get(start)==',');
                byte[] type = new byte[start];
                raw.get(type);
                require(new String(type,StandardCharsets.US_ASCII).endsWith(";base64"));
                raw.get();
                require(raw.remaining()<=length*2+8);
                byte[] encoded = new byte[raw.remaining()];
                raw.get(encoded);
                data = ByteBuffer.wrap(decoder.decode(encoded));
                require(data.limit()==length);
            } else {
                require(index==0 && binary!=null);
                data = slice(binary,0,length);
            }
            buffers.put(index,data);
        }
        return slice(data,view.optInt("byteOffset",0),view.getInt("byteLength"));
    }

    private static ByteBuffer slice(ByteBuffer input, int offset, int length) throws IOException {
        require(offset>=0 && length>0 && length<=input.limit()-offset);
        ByteBuffer copy = input.duplicate();
        copy.position(offset).limit(offset+length);
        return copy.slice().order(ByteOrder.LITTLE_ENDIAN);
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Cannot measure the imported rim");
    }
}
