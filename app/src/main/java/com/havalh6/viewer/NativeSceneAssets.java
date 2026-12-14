package com.havalh6.viewer;

import android.content.res.AssetManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class NativeSceneAssets {
    static final int BODY = 0;
    static final int WHEELS = 1;
    static final int GHOST = 2;
    static final int POWERTRAIN = 3;
    static final int CUBE_SIZE = 32;

    private static final String ROOT = "www/assets/";
    private static final int GLB_MAGIC = 0x46546c67;
    private static final int JSON_CHUNK = 0x4e4f534a;
    private static final String[] CUBE_FACES = {"px", "nx", "py", "ny", "pz", "nz"};
    private static final float[] RGBE_SCALE = new float[256];

    static {
        for (int i = 1; i < RGBE_SCALE.length; i++) RGBE_SCALE[i] = Math.scalb(1f, i - 136);
    }

    final ByteBuffer glb;
    final Map<String, float[]> glass;
    final JSONObject manifest;
    final Map<String, JSONObject> reflectionPaint;
    final Map<String, JSONObject> reflectionGlass;
    final Map<String, JSONObject> reflectionRim;
    final Map<String, float[]> rearLampColors;
    float[][] plateFrames;

    private NativeSceneAssets(ByteBuffer glb, Map<String, float[]> glass) {
        this(glb, glass, null);
    }

    private NativeSceneAssets(ByteBuffer glb, Map<String, float[]> glass, JSONObject manifest) {
        this(glb, glass, manifest, Collections.emptyMap(), Collections.emptyMap(), Collections.emptyMap(),
                Collections.emptyMap());
    }

    private NativeSceneAssets(ByteBuffer glb, Map<String, float[]> glass, JSONObject manifest,
            Map<String, JSONObject> reflectionPaint, Map<String, JSONObject> reflectionGlass,
            Map<String, JSONObject> reflectionRim, Map<String, float[]> rearLampColors) {
        this.glb = glb;
        this.glass = glass;
        this.manifest = manifest;
        this.reflectionPaint = reflectionPaint;
        this.reflectionGlass = reflectionGlass;
        this.reflectionRim = reflectionRim;
        this.rearLampColors = rearLampColors;
    }

    static String body(String trim) {
        return "haval-h6-" + ("gt".equals(trim) ? "gt" : "hev") + "-lite.glb";
    }

    /** Confined to the model I/O worker. Only the first matching body can consume this buffer. */
    static final class InitialBody {
        private String path;
        private NativeSceneAssets data;

        void put(String file, NativeSceneAssets prepared) {
            path = file;
            data = prepared;
        }

        NativeSceneAssets take(String file) {
            NativeSceneAssets match = file.equals(path) ? data : null;
            data = null;
            path = null;
            return match;
        }
    }

    static String ghost(String trim) {
        return "haval-h6-" + ("gt".equals(trim) ? "gt" : "hev") + "-ghost.glb";
    }

    static String stockWheel(String trim) {
        if ("gt".equals(trim) || "hev".equals(trim) || "phev19".equals(trim)) return "haval_"+trim;
        return "haval_phev";
    }

    static String selectedWheel(String trim, String perTrim, String legacy) {
        // Legacy factory keys were placeholders. Only a per-trim choice can override stock.
        if (perTrim == null || perTrim.isEmpty()) {
            if (legacy == null || legacy.isEmpty() || legacy.startsWith("haval_")) return "stock";
            return legacy;
        }
        return perTrim.equals(stockWheel(trim)) ? "stock" : perTrim;
    }

    static String wheels(String key, String trim) {
        if (key == null || key.isEmpty() || "stock".equals(key)) {
            key = stockWheel(trim);
        }
        String file;
        switch (key) {
            case "haval_hev": file = "HavalHEV-wheel.glb"; break;
            case "haval_phev19": file = "HavalPHEV19-wheel.glb"; break;
            case "haval_phev": file = "HavalPHEV34-wheel.glb"; break;
            case "haval_gt": file = "HavalGT-wheel.glb"; break;
            case "vossen_lc104t": file = "3d_vossen_lc104t.glb"; break;
            case "audi_rs5": file = "Audi-RS5.glb"; break;
            case "bmw_19": file = "bmw_wheel_19inch_model_859.glb"; break;
            case "conceptl": file = "conceptl_rim.glb"; break;
            case "forgiato_multato": file = "forgiato_multato.glb"; break;
            case "forgiato_solcare": file = "forgiato_solcare-ecl.glb"; break;
            case "forgiato_spettro": file = "forgiato_spettro_m.glb"; break;
            case "jeep_rim": file = "jeep_rim_.glb"; break;
            case "rotiform_kps": file = "rotiform_kps.glb"; break;
            case "rotiform_ozr": file = "rotiform_ozr.glb"; break;
            case "vw_rim": file = "volkswagen_rim.glb"; break;
            case "vorsteiner_vff109": file = "vorsteiner_v-ff109.glb"; break;
            case "vorsteiner_vfe403": file = "vorsteiner_vfe403.glb"; break;
            case "vorsteiner_vfe404": file = "vorsteiner_vfe404.glb"; break;
            case "vossen_cg203": file = "vossen_cg203.glb"; break;
            case "vossen_hf5": file = "vossen_hf-5.glb"; break;
            case "vossen_hf5_black": file = "vossen_hf-5-black.glb"; break;
            case "vossen_lc109t": file = "vossen_lc109t.glb"; break;
            case "vossen_vfs1": file = "vossen_vfs1.glb"; break;
            case "vossen_vfs4": file = "vossen_vfs4.glb"; break;
            case "vossen_vps310t": file = "vossen_vps_310t.glb"; break;
            case "vossen_vps315t": file = "vossen_vps_315t.glb"; break;
            default: return null;
        }
        return "wheels/" + file;
    }

    static float wheelRepeat(String key) {
        switch (key) {
            case "forgiato_multato": return 12;
            case "conceptl": return 20;
            case "vossen_vfs1":
            case "vossen_vfs4":
            case "vossen_vps310t": return 36;
            default: return 72;
        }
    }

    // The recipe already contains the final glTF material definitions.
    static NativeSceneAssets readWheelDonor(AssetManager assets, java.util.function.BooleanSupplier cancelled)
            throws IOException {
        try (InputStream index = assets.open("scene-wheels/hev.whl", AssetManager.ACCESS_STREAMING);
             InputStream hev = assets.open(ROOT + body("hev"), AssetManager.ACCESS_STREAMING)) {
            return new NativeSceneAssets(NativeWheelPrefix.read(index, hev, cancelled), Collections.emptyMap());
        }
    }

    static NativeSceneAssets readModel(AssetManager assets, String path, int kind) throws IOException, JSONException {
        try (InputStream source = assets.open(ROOT + path, AssetManager.ACCESS_STREAMING)) {
            if (kind == GHOST) return prepareGlb(source, source.available(), kind);
            if (kind == BODY) {
                NativeSceneAssets model = prepareGlb(source, source.available(), kind);
                String trim = path.equals(body("gt")) ? "gt" : "hev";
                try (InputStream in = assets.open("scene-fog/plates-" + trim + ".bin")) {
                    model.plateFrames = readPlateFrames(in);
                } catch (IOException missingFrames) {
                    // Older bundles can still position the plates from the support bounds.
                }
                return model;
            }
            JSONObject manifest = kind == POWERTRAIN ? readPowertrainManifest(assets) : null;
            ByteBuffer model = readDirect(source);
            Map<String, JSONObject> rimStyles = kind == WHEELS && isFactoryWheel(path)
                    ? readRimStyles(model) : Collections.emptyMap();
            return new NativeSceneAssets(model, Collections.emptyMap(), manifest,
                    Collections.emptyMap(), Collections.emptyMap(), rimStyles, Collections.emptyMap());
        }
    }

    static boolean isFactoryWheel(String path) {
        return path.equals(wheels("stock", "hev")) || path.equals(wheels("stock", "gt"))
                || path.equals(wheels("stock", "phev34")) || path.equals(wheels("stock", "phev19"));
    }

    static float[][] readPlateFrames(InputStream source) throws IOException {
        float[][] frames = new float[2][16];
        byte[] bytes = new byte[2 * 16 * 4]; // Big-endian float32 matrices.
        new DataInputStream(source).readFully(bytes);
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        for (float[] matrix : frames) {
            for (int i = 0; i < matrix.length; i++) {
                matrix[i] = buffer.getFloat();
                if (!Float.isFinite(matrix[i])) throw new IOException("Invalid plate transform");
            }
        }
        return frames;
    }

    static Map<String, JSONObject> readRimStyles(ByteBuffer source) {
        ByteBuffer glb = source.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        if (glb.remaining() < 20 || glb.getInt(0) != GLB_MAGIC || glb.getInt(4) != 2
                || glb.getInt(8) != glb.limit() || glb.getInt(16) != JSON_CHUNK) return Collections.emptyMap();
        int length = glb.getInt(12);
        if (length <= 0 || length > glb.limit() - 20) return Collections.emptyMap();
        byte[] json = new byte[length];
        glb.position(20);
        glb.get(json);
        try {
            JSONArray materials = new JSONObject(new String(json, StandardCharsets.UTF_8).trim()).optJSONArray("materials");
            if (materials == null) return Collections.emptyMap();
            Map<String, JSONObject> styles = new HashMap<>();
            for (int i = 0; i < materials.length(); i++) {
                JSONObject style = materials.getJSONObject(i);
                String name = style.optString("name", "").toLowerCase(Locale.ROOT);
                rememberMaterial(styles, name, style, NativeSceneRimMaterial.supported(name, style));
            }
            styles.values().removeAll(Collections.singleton(null));
            return styles;
        } catch (JSONException malformedMetadata) {
            return Collections.emptyMap();
        }
    }

    private static JSONObject readPowertrainManifest(AssetManager assets) {
        try (InputStream input = assets.open(ROOT + "power/haval-powertrain.json")) {
            byte[] bytes = new byte[input.available()];
            new DataInputStream(input).readFully(bytes);
            return new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        } catch (IOException | JSONException ignored) {
            return null;
        }
    }

    static ByteBuffer readImported(InputStream source) throws IOException {
        if (source == null) throw new IOException("Cannot open imported asset");
        final int limit = 48 * 1024 * 1024;
        // Provider and network streams have no reliable length. Keep complete
        // chunks until EOF and copy them once into the exact-size direct buffer.
        ArrayList<byte[]> full = new ArrayList<>();
        byte[] chunk = new byte[64 * 1024];
        int used = 0, total = 0;
        while (true) {
            int n = source.read(chunk, used, chunk.length - used);
            if (n < 0) break;
            if (n == 0) throw new IOException("Stalled asset import");
            if (n > limit - total) throw new IOException("Imported asset exceeds 48 MB");
            total += n;
            used += n;
            if (used == chunk.length) {
                full.add(chunk);
                chunk = new byte[chunk.length];
                used = 0;
            }
        }
        ByteBuffer direct = ByteBuffer.allocateDirect(total);
        for (byte[] page : full) direct.put(page);
        direct.put(chunk, 0, used).flip();
        return direct;
    }

    static ByteBuffer readImportedEnvironment(InputStream source) throws IOException {
        ByteBuffer data = readImported(source);
        byte[] prefix = new byte[Math.min(12, data.remaining())];
        data.duplicate().get(prefix);
        String header = new String(prefix, java.nio.charset.StandardCharsets.US_ASCII);
        if (!(header.startsWith("#?RADIANCE\n") || header.startsWith("#?RADIANCE\r\n")
                || header.startsWith("#?RGBE\n") || header.startsWith("#?RGBE\r\n")))
            throw new IOException("Invalid Radiance header");
        return maskHorizon(data);
    }

    static NativeSceneAssets readImportedWheel(InputStream source) throws IOException {
        ByteBuffer data = readImported(source).order(ByteOrder.LITTLE_ENDIAN);
        if (data.remaining() >= 4 && data.getInt(0) == GLB_MAGIC) {
            if (data.remaining() < 20 || data.getInt(4) != 2 || data.getInt(8) != data.limit())
                throw new IOException("Invalid GLB header");
        } else {
            // Both gltfio and the rim measurement worker read the same UTF-8 buffer.
            int start = data.limit() >= 3 && data.get(0) == (byte)0xef
                    && data.get(1) == (byte)0xbb && data.get(2) == (byte)0xbf ? 3 : 0;
            int end = data.limit();
            while (start < end && whitespace(data.get(start))) start++;
            while (end > start && whitespace(data.get(end-1))) end--;
            if (end-start < 2 || data.get(start) != '{' || data.get(end-1) != '}')
                throw new IOException("Expected a GLB or glTF document");
            data.position(start);
            data.limit(end);
            data = data.slice().order(ByteOrder.LITTLE_ENDIAN);
        }
        return new NativeSceneAssets(data, new HashMap<>());
    }

    private static boolean whitespace(byte c) {
        return c == ' ' || c == '\n' || c == '\r' || c == '\t';
    }

    static boolean selfContained(String[] resources) {
        for (String uri : resources) {
            if (uri == null || !uri.startsWith("data:")) return false;
        }
        return true;
    }

    static NativeSceneAssets prepareGlb(InputStream source, int fileLength, int kind) throws IOException, JSONException {
        byte[] header = new byte[20];
        DataInputStream input = new DataInputStream(source);
        input.readFully(header);
        ByteBuffer data = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        if (data.getInt() != GLB_MAGIC || data.getInt() != 2 || data.getInt() != fileLength) {
            throw new IOException("Invalid GLB header");
        }
        int jsonLength = data.getInt();
        if (data.getInt() != JSON_CHUNK || jsonLength < 1 || jsonLength > fileLength - 20) {
            throw new IOException("Invalid GLB JSON chunk");
        }
        byte[] jsonBytes = new byte[jsonLength];
        input.readFully(jsonBytes);
        JSONObject descriptor = new JSONObject(new String(jsonBytes, StandardCharsets.UTF_8).trim());
        JSONArray materials = descriptor.optJSONArray("materials");
        Map<String, float[]> glass = new HashMap<>();
        Map<String, JSONObject> reflectionPaint = new HashMap<>();
        Map<String, JSONObject> reflectionGlass = new HashMap<>();
        Map<String, float[]> rearLampColors = new HashMap<>();
        if (materials != null) {
            for (int i = 0; i < materials.length(); i++) {
                JSONObject material = materials.getJSONObject(i);
                if (kind == GHOST) prepareGhost(material);
                else {
                    String name = material.optString("name", "").toLowerCase(Locale.ROOT);
                    boolean paint = NativeSceneReflectionPaint.isPaint(name);
                    prepareBodyMaterial(material, glass, name, paint);
                    NativeSceneLamp.prepareMaterial(name, material, rearLampColors);
                    if (paint) {
                        rememberMaterial(reflectionPaint, name, material, NativeSceneReflectionPaint.supported(material));
                    } else if (glass.containsKey(name)) {
                        rememberMaterial(reflectionGlass, name, material, NativeSceneWindowGlass.supported(material));
                    }
                }
            }
        }
        // Android's JSONStringer escapes '/'. gltfio compares the raw image MIME
        // token to its decoder registry before unescaping it.
        byte[] json = descriptor.toString().replace("image\\/", "image/").getBytes(StandardCharsets.UTF_8);
        int paddedLength = (json.length + 3) & ~3;
        int binaryLength = fileLength - 20 - jsonLength;
        ByteBuffer output = ByteBuffer.allocateDirect(20 + paddedLength + binaryLength).order(ByteOrder.LITTLE_ENDIAN);
        output.putInt(GLB_MAGIC).putInt(2).putInt(output.capacity());
        output.putInt(paddedLength).putInt(JSON_CHUNK).put(json);
        for (int i = json.length; i < paddedLength; i++) output.put((byte) 0x20);
        copy(source, output);
        if (output.hasRemaining()) throw new EOFException("Truncated GLB data");
        output.flip();
        return new NativeSceneAssets(output, glass, null, reflectionPaint, reflectionGlass,
                Collections.emptyMap(), rearLampColors);
    }

    private static void rememberMaterial(Map<String, JSONObject> styles, String name, JSONObject material,
            boolean supported) {
        JSONObject previous = styles.get(name);
        if (!supported || styles.containsKey(name) && (previous == null || !previous.toString().equals(material.toString()))) {
            styles.put(name, null);
        } else {
            styles.put(name, material);
        }
    }

    private static void prepareBodyMaterial(JSONObject material, Map<String, float[]> glass,
            String name, boolean paint) throws JSONException {
        if (paint) {
            JSONObject pbr = object(material, "pbrMetallicRoughness");
            pbr.remove("baseColorTexture");
            JSONObject materialExtensions = material.optJSONObject("extensions");
            // Three adds clearcoat only to an existing MeshPhysicalMaterial.
            if (materialExtensions != null && (materialExtensions.has("KHR_materials_clearcoat")
                    || materialExtensions.has("KHR_materials_ior") || materialExtensions.has("KHR_materials_specular"))) {
                JSONObject coat = object(materialExtensions, "KHR_materials_clearcoat");
                coat.put("clearcoatFactor", 1.0);
                coat.put("clearcoatRoughnessFactor", 0.08);
                coat.remove("clearcoatNormalTexture");
            }
        }
        if (name.startsWith("panel") && name.matches("panel\\s*\\d+")) {
            JSONObject pbr = object(material, "pbrMetallicRoughness");
            color(pbr, new float[] {0, 0, 0, 1});
            pbr.put("metallicFactor", 0);
            pbr.put("roughnessFactor", 1);
            JSONObject screenExtensions = material.optJSONObject("extensions");
            if (screenExtensions != null) screenExtensions.remove("KHR_materials_emissive_strength");
        }
        if (name.equals("positionlight_rear") || name.equals("reflecting red")) {
            JSONObject pbr = object(material, "pbrMetallicRoughness");
            pbr.put("metallicFactor", name.equals("reflecting red") ? 0.3 : 0);
            pbr.put("roughnessFactor", name.equals("reflecting red") ? 0.25 : 1);
        }
        switch (name) {
            case "rubber":
            case "car_black_b.002":
            case "car_black_b.003":
            case "car_black_plastic.001":
            case "car_black_plastic_01.002":
            case "car_black_plastic_01.003":
            case "car_inner.003":
            case "car_chair.001":
                matteTrim(material, 0.097f, 0.88f);
                break;
            case "car_inner_door.001":
                matteTrim(material, 0.025f, 0.85f);
                break;
            default:
                break;
        }
        boolean window = isWindowGlass(name);
        if (!window && !name.startsWith("glass (") && !name.contains("rear.lights")) return;
        // Alpha-blended panes keep the composition transparent and work over launcher wallpaper.
        // Transmission would instead sample Filament's private background, which omits the wallpaper.
        JSONObject extensions = material.optJSONObject("extensions");
        if (extensions != null) {
            extensions.remove("KHR_materials_transmission");
            extensions.remove("KHR_materials_volume");
        }
        JSONObject pbr = object(material, "pbrMetallicRoughness");
        JSONArray color = pbr.optJSONArray("baseColorFactor");
        boolean tailLens = isTailLens(name);
        float[] rgba = window ? new float[] {NativeAppearance.GLASS_RED, NativeAppearance.GLASS_GREEN,
                NativeAppearance.GLASS_BLUE, NativeAppearance.windowOpacity(NativeAppearance.DEFAULT_WINDOW_TINT)}
                // Match the Web rearGlassTweaks defaults for unconfigured lenses like the GT's.
                : tailLens ? new float[] {0x5c / 255f, 0x08 / 255f, 0x08 / 255f, 0.60f}
                : new float[] {0.84f, 0.9f, 0.96f, 0.13f};
        if (!window && color != null && "BLEND".equals(material.optString("alphaMode"))) {
            for (int c = 0; c < 3; c++) rgba[c] = (float) color.optDouble(c, rgba[c]);
            rgba[3] = (float) Math.min(0.7, color.optDouble(3, rgba[3]));
        }
        color(pbr, rgba);
        pbr.put("metallicFactor", 0.0);
        pbr.put("roughnessFactor", tailLens ? 0.15 : window ? 0.04 : 0.08);
        material.put("alphaMode", "BLEND");
        if (window) {
            material.put("doubleSided", false);
            if (extensions != null) {
                JSONObject coat = extensions.optJSONObject("KHR_materials_clearcoat");
                if (coat != null) {
                    coat.put("clearcoatFactor", 1.0);
                    coat.put("clearcoatRoughnessFactor", 0.04);
                }
                JSONObject ior = extensions.optJSONObject("KHR_materials_ior");
                if (ior != null) ior.put("ior", 1.5);
                JSONObject specular = extensions.optJSONObject("KHR_materials_specular");
                if (specular != null) specular.put("specularFactor", 1.0);
            }
            glass.put(name, rgba);
        }
    }

    static boolean isWindowGlass(String name) {
        return (name.contains("glass") || name.contains("window") || name.contains("windshield")
                || name.contains("windscreen")) && !name.startsWith("glass (headlight") && !isTailLens(name);
    }

    private static boolean isTailLens(String name) {
        return name.equals("glass (rear lights)") || name.equals("glass (rear)") || name.contains("rear.lights");
    }

    private static void matteTrim(JSONObject material, float tone, float roughness) throws JSONException {
        JSONObject pbr = object(material, "pbrMetallicRoughness");
        pbr.remove("baseColorTexture");
        color(pbr, new float[] {tone, tone, tone, 1});
        pbr.put("metallicFactor", 0);
        pbr.put("roughnessFactor", roughness);
    }

    private static void prepareGhost(JSONObject material) throws JSONException {
        JSONObject pbr = object(material, "pbrMetallicRoughness");
        pbr.remove("baseColorTexture");
        // Fallback for a missing Fresnel shader. Use the face-on opacity.
        color(pbr, new float[] {1f, 1f, 1f, 0.024f});
        pbr.put("metallicFactor", 0);
        pbr.put("roughnessFactor", 1);
        material.put("alphaMode", "BLEND");
        material.put("doubleSided", false);
    }

    private static JSONObject object(JSONObject parent, String key) throws JSONException {
        JSONObject value = parent.optJSONObject(key);
        if (value != null) return value;
        value = new JSONObject();
        parent.put(key, value);
        return value;
    }

    private static void color(JSONObject pbr, float[] color) throws JSONException {
        JSONArray factor = new JSONArray();
        for (float component : color) factor.put((double) component);
        pbr.put("baseColorFactor", factor);
    }

    static ByteBuffer readCube(AssetManager assets) throws IOException {
        ByteBuffer output = ByteBuffer.allocateDirect(6 * CUBE_SIZE * CUBE_SIZE * 3 * Float.BYTES)
                .order(ByteOrder.nativeOrder());
        for (String face : CUBE_FACES) {
            try (InputStream source = assets.open(ROOT + "env/cubemap/" + face + ".hdr")) {
                downsampleHdr(new BufferedInputStream(source), output);
            }
        }
        output.rewind();
        return output;
    }

    static ByteBuffer maskHorizon(ByteBuffer source) {
        return NativeSceneHdrHorizon.mask(source);
    }

    static ByteBuffer readEnvironment(AssetManager assets, String name) throws IOException {
        String file;
        switch (name) {
            case "st_peters": file = "st_peters_square_night_1k.hdr"; break;
            case "venice": file = "venice_sunset_1k.hdr"; break;
            case "quarry": file = "quarry_01_1k.hdr"; break;
            case "overpass": file = "pedestrian_overpass_1k.hdr"; break;
            default: return readRemoteEnvironment(name);
        }
        try (InputStream source = assets.open(ROOT + file, AssetManager.ACCESS_STREAMING)) {
            return readDirect(source);
        } catch (IOException missingLocalAsset) {
            if ("st_peters".equals(name)) throw missingLocalAsset;
            return readRemoteEnvironment(name);
        }
    }

    static String environmentUrl(String name) {
        switch (name) {
            case "venice":
                return "https://threejs.org/examples/textures/equirectangular/venice_sunset_1k.hdr";
            case "quarry":
                return "https://threejs.org/examples/textures/equirectangular/quarry_01_1k.hdr";
            case "overpass":
                return "https://threejs.org/examples/textures/equirectangular/pedestrian_overpass_1k.hdr";
            case "studio_small":
                return "https://dl.polyhaven.org/file/ph-assets/HDRIs/hdr/1k/studio_small_08_1k.hdr";
            case "studio_loft":
                return "https://dl.polyhaven.org/file/ph-assets/HDRIs/hdr/1k/photo_studio_loft_hall_1k.hdr";
            default: return null;
        }
    }

    private static ByteBuffer readRemoteEnvironment(String name) throws IOException {
        String url = environmentUrl(name);
        if (url == null) return null;
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(1500);
        connection.setReadTimeout(1500);
        try (InputStream stream = connection.getInputStream()) {
            return readImported(stream);
        } finally {
            connection.disconnect();
        }
    }

    private static ByteBuffer readDirect(InputStream source) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocateDirect(source.available());
        copy(source, buffer);
        buffer.flip();
        return buffer;
    }

    private static void copy(InputStream source, ByteBuffer buffer) throws IOException {
        byte[] chunk = new byte[64 * 1024];
        int count;
        while ((count = source.read(chunk)) != -1) {
            if (count > buffer.remaining()) throw new IOException("Unexpected asset size");
            buffer.put(chunk, 0, count);
        }
    }

    static void downsampleHdr(InputStream source, ByteBuffer result) throws IOException {
        // The bundled Radiance faces use the standard top-down, left-to-right orientation.
        String line;
        do {
            line = readLine(source);
        } while (!line.isEmpty());
        String[] dimensions = readLine(source).trim().split("\\s+");
        if (dimensions.length != 4 || !"-Y".equals(dimensions[0]) || !"+X".equals(dimensions[2])) {
            throw new IOException("Unsupported HDR orientation");
        }
        int height;
        int width;
        try {
            height = Integer.parseInt(dimensions[1]);
            width = Integer.parseInt(dimensions[3]);
        } catch (NumberFormatException invalid) {
            throw new IOException("Invalid HDR dimensions", invalid);
        }
        if (width < CUBE_SIZE || width > 8192 || height < CUBE_SIZE || height > 8192) {
            throw new IOException("Invalid HDR dimensions");
        }
        float[] sum = new float[CUBE_SIZE * CUBE_SIZE * 3];
        int[] counts = new int[CUBE_SIZE * CUBE_SIZE];
        byte[] channels = new byte[width * 4];
        int[] columns = new int[width];
        for (int x = 0; x < width; x++) columns[x] = x * CUBE_SIZE / width;
        DataInputStream pixelInput = new DataInputStream(source);
        for (int y = 0; y < height; y++) {
            if (source.read() != 2 || source.read() != 2) throw new IOException("Invalid HDR scanline");
            int scanWidth = source.read() << 8 | source.read();
            if (scanWidth != width) throw new IOException("Invalid HDR scanline width");
            for (int c = 0; c < 4; c++) {
                int x = 0;
                int channel = c * width;
                while (x < width) {
                    int code = source.read();
                    if (code < 1) throw new EOFException("Invalid HDR run");
                    int count = code > 128 ? code - 128 : code;
                    if (count > width - x) throw new IOException("Invalid HDR run length");
                    if (code > 128) {
                        int value = source.read();
                        if (value < 0) throw new EOFException("Truncated HDR run");
                        Arrays.fill(channels, channel + x, channel + x + count, (byte) value);
                    } else {
                        pixelInput.readFully(channels, channel + x, count);
                    }
                    x += count;
                }
            }
            int row = y * CUBE_SIZE / height * CUBE_SIZE;
            for (int x = 0; x < width; x++) {
                int pixel = row + columns[x];
                counts[pixel]++;
                int exponent = channels[3 * width + x] & 255;
                if (exponent == 0) continue;
                float scale = RGBE_SCALE[exponent];
                for (int c = 0; c < 3; c++) sum[pixel * 3 + c] += (channels[c * width + x] & 255) * scale;
            }
        }
        for (int i = 0; i < sum.length; i++) {
            result.putFloat(Math.min(64f, sum[i] / counts[i / 3]));
        }
    }

    private static String readLine(InputStream source) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int c; (c = source.read()) != '\n'; ) {
            if (c < 0 || line.size() > 4096) throw new EOFException("Invalid HDR header");
            if (c != '\r') line.write(c);
        }
        return new String(line.toByteArray(), StandardCharsets.US_ASCII);
    }
}
