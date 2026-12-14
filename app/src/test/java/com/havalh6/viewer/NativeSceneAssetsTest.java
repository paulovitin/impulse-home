package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeSceneAssetsTest {
    @Test public void aStalledImportFailsInsteadOfSpinningOrReturningPartialData() {
        ByteArrayInputStream stalled = new ByteArrayInputStream(new byte[2]) {
            private int reads;
            @Override public int read(byte[] dst, int off, int len) {
                if (++reads == 1) return super.read(dst, off, 1);
                if (reads == 2) return 0;
                throw new AssertionError("import retried an empty read");
            }
        };
        org.junit.Assert.assertThrows(IOException.class, () -> NativeSceneAssets.readImported(stalled));
    }

    @Test public void fragmentedImportsPreserveEveryByteAroundChunkBoundaries() throws IOException {
        java.util.Random random = new java.util.Random(184);
        for (int size : new int[]{0, 1, 65535, 65536, 65537, 131072, 131073, 300000}) {
            byte[] bytes = new byte[size];
            random.nextBytes(bytes);
            ByteBuffer data = NativeSceneAssets.readImported(new ByteArrayInputStream(bytes) {
                @Override public int available() { throw new AssertionError("length unknown"); }
                @Override public int read(byte[] dst, int off, int len) {
                    return super.read(dst, off, Math.min(len, 1 + random.nextInt(500)));
                }
            });
            assertTrue(data.isDirect());
            assertEquals(ByteOrder.BIG_ENDIAN, data.order());
            assertEquals(size, data.capacity());
            assertEquals(0, data.position());
            assertEquals(ByteBuffer.wrap(bytes), data);
        }
    }

    @Test public void plateFramesKeepFrontAndRearInSupportCoordinates() throws IOException {
        ByteBuffer bytes = ByteBuffer.allocate(128);
        bytes.putFloat(12 * 4, -2f).putFloat(15 * 4, 1f);
        bytes.putFloat(64 + 12 * 4, 2f).putFloat(64 + 15 * 4, 1f);
        float[][] frames = NativeSceneAssets.readPlateFrames(new ByteArrayInputStream(bytes.array()));
        assertEquals(-2f, frames[0][12], 0f);
        assertEquals(2f, frames[1][12], 0f);
        for (float[] frame : frames) assertEquals(1f, frame[15], 0f);
    }

    @Test(expected = IOException.class) public void plateFramesRejectMissingRearData() throws IOException {
        NativeSceneAssets.readPlateFrames(new ByteArrayInputStream(new byte[127]));
    }

    @Test(expected = IOException.class) public void plateFramesRejectNonFiniteValues() throws IOException {
        byte[] data = ByteBuffer.allocate(128).putFloat(100, Float.NaN).array();
        NativeSceneAssets.readPlateFrames(new ByteArrayInputStream(data));
    }

    @Test(expected = IOException.class) public void customEnvironmentRejectsNonHdrData() throws IOException {
        NativeSceneAssets.readImportedEnvironment(new ByteArrayInputStream("glTF".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test(expected = IOException.class) public void customWheelRejectsAnUnrecognizedDocument() throws IOException {
        NativeSceneAssets.readImportedWheel(new ByteArrayInputStream(new byte[100]));
    }

    @Test public void singleFileGltfKeepsTheOriginalUtf8PayloadWithoutBomOrWhitespace() throws IOException {
        String body = "{\"asset\":{\"version\":\"2.0\"},\"extras\":\"Roda de alumínio\"}";
        byte[] bytes = ("\ufeff\n\t " + body + " \r\n").getBytes(StandardCharsets.UTF_8);
        ByteBuffer gltf = NativeSceneAssets.readImportedWheel(new ByteArrayInputStream(bytes)).glb;
        assertTrue(gltf.isDirect());
        assertEquals(0, gltf.position());
        assertEquals(body, StandardCharsets.UTF_8.decode(gltf).toString());
        assertTrue(NativeSceneAssets.selfContained(new String[0]));
        assertTrue(NativeSceneAssets.selfContained(new String[]{"data:application/octet-stream;base64,AQ=="}));
        assertFalse(NativeSceneAssets.selfContained(new String[]{"data:image/png;base64,AQ==","rim.bin"}));
        assertFalse(NativeSceneAssets.selfContained(new String[]{"https://example.invalid/wheel.png"}));
    }

    @Test(expected = IOException.class) public void customWheelRejectsTruncatedText() throws IOException {
        NativeSceneAssets.readImportedWheel(new ByteArrayInputStream("{\"asset\":".getBytes(StandardCharsets.UTF_8)));
    }

    @Test(expected = IOException.class) public void missingProviderStreamIsNotASuccessfulImport() throws IOException {
        NativeSceneAssets.readImportedEnvironment(null);
    }

    private static final int JSON_CHUNK = 0x4e4f534a;

    @Test public void initialBodyIsSingleUseEvenIfTheVehicleChangesBeforeLoading() throws Exception {
        NativeSceneAssets.InitialBody prepared = new NativeSceneAssets.InitialBody();
        String hev = NativeSceneAssets.body("hev");
        String gt = NativeSceneAssets.body("gt");
        NativeSceneAssets body = load(fixture("{}"), NativeSceneAssets.BODY);
        org.junit.Assert.assertNull(prepared.take(hev));
        prepared.put(hev, body);
        org.junit.Assert.assertSame(body, prepared.take(NativeSceneAssets.body("phev34")));
        org.junit.Assert.assertNull(prepared.take(hev));
        prepared.put(hev, body);
        org.junit.Assert.assertNull(prepared.take(gt));
        org.junit.Assert.assertNull(prepared.take(hev));
    }

    @Test public void materialEditsKeepTextureMimeTypesReadableByGltfio() throws Exception {
        byte[] glb = fixture("{\"images\":[{\"mimeType\":\"image\\/ktx2\"},{\"mimeType\":\"image\\/png\"}],"
                + "\"nodes\":[{\"name\":\"A\\\\/B\"}]}");
        for (int kind : new int[]{NativeSceneAssets.BODY, NativeSceneAssets.GHOST}) {
            ByteBuffer output = load(glb, kind).glb;
            byte[] json = new byte[output.getInt(12)];
            output.position(20);
            output.get(json);
            String encoded = new String(json, StandardCharsets.UTF_8);
            assertFalse(encoded.contains("image\\/"));
            JSONObject descriptor = new JSONObject(encoded);
            assertEquals("image/ktx2", descriptor.getJSONArray("images").getJSONObject(0).getString("mimeType"));
            assertEquals("image/png", descriptor.getJSONArray("images").getJSONObject(1).getString("mimeType"));
            assertEquals("A\\/B", descriptor.getJSONArray("nodes").getJSONObject(0).getString("name"));
        }
    }

    @Test public void preservesRearLensColorsAndDarkensTurnSignalPlastic() throws Exception {
        byte[] glb = fixture("{\"materials\":["
                + "{\"name\":\"Light Turn L\",\"pbrMetallicRoughness\":{\"baseColorFactor\":[0.33,0.33,0.33,0.39]}},"
                + "{\"name\":\"BrakeLight\",\"pbrMetallicRoughness\":{\"baseColorFactor\":[0.55,0.001,0,1]}},"
                + "{\"name\":\"ReverseLight\"}]}");
        NativeSceneAssets body = load(glb, NativeSceneAssets.BODY);
        assertArrayEquals(new float[]{.55f, .001f, 0f, 1f}, body.rearLampColors.get("brakelight"), 0f);
        assertArrayEquals(new float[]{1f, 1f, 1f, 1f}, body.rearLampColors.get("reverselight"), 0f);
        JSONArray color = material(body.glb).getJSONObject("pbrMetallicRoughness").getJSONArray("baseColorFactor");
        assertEquals(.03, color.getDouble(0), 0);
        assertEquals(.015, color.getDouble(1), 0);
        assertEquals(0, color.getDouble(2), 0);
        assertEquals(.39, color.getDouble(3), 1e-7);
    }

    @Test public void factoryRimsFollowTrimUnlessExplicitlyOverridden() {
        for (String trim : new String[]{"gt","phev34","phev19","hev"}) {
            String factory = NativeSceneAssets.stockWheel(trim);
            assertEquals(NativeSceneAssets.wheels(factory,trim),NativeSceneAssets.wheels("stock",trim));
            assertEquals("stock",NativeSceneAssets.selectedWheel(trim,factory,"vossen_hf5"));
            assertEquals("stock",NativeSceneAssets.selectedWheel(trim,"","haval_gt"));
            assertEquals("vossen_hf5",NativeSceneAssets.selectedWheel(trim,"","vossen_hf5"));
        }
        assertEquals("haval_gt",NativeSceneAssets.selectedWheel("phev34","haval_gt","stock"));
        assertEquals("content://rim",NativeSceneAssets.selectedWheel("hev","content://rim","stock"));
    }
    private static final byte[] BINARY = {4, 0, 0, 0, 0x42, 0x49, 0x4e, 0, 2, 7, 1, 8};

    @Test public void modelGlassUsesAlphaAndPreservesTheBinaryChunk() throws Exception {
        byte[] glb = fixture("{\"materials\":[{\"name\":\"Car glass\",\"alphaMode\":\"BLEND\",\"doubleSided\":true,"
                + "\"pbrMetallicRoughness\":{\"baseColorFactor\":[0,0,0,0.98],\"roughnessFactor\":0.9},"
                + "\"extensions\":{\"KHR_materials_transmission\":{\"transmissionFactor\":1}}}]}");
        NativeSceneAssets data = load(glb, NativeSceneAssets.BODY);
        JSONObject material = material(data.glb);
        assertEquals("BLEND", material.getString("alphaMode"));
        assertFalse(material.getBoolean("doubleSided"));
        assertFalse(material.getJSONObject("extensions").has("KHR_materials_transmission"));
        assertArrayEquals(new float[] {0.015f, 0.017f, 0.020f, 0.756f},
                data.glass.get("car glass"), 1e-6f);
        assertNotNull(data.reflectionGlass.get("car glass"));
        assertEquals(0.04, material.getJSONObject("pbrMetallicRoughness").getDouble("roughnessFactor"), 1e-6);
        byte[] binary = new byte[data.glb.remaining()];
        data.glb.get(binary);
        assertArrayEquals(BINARY, binary);
    }

    @Test public void matchingWindowNamesDoesNotApplyWindowTintToLampLenses() throws Exception {
        for (String label : new String[] {"Car glass", "Glass Black", "Windscreen"}) {
            byte[] glb = fixture("{\"materials\":[{\"name\":\"" + label + "\"}]}");
            assertEquals(1, load(glb, NativeSceneAssets.BODY).glass.size());
        }
        for (String label : new String[] {"Glass (Rear Lights)", "Glass (Headlight).001", "Body"}) {
            byte[] glb = fixture("{\"materials\":[{\"name\":\"" + label + "\"}]}");
            NativeSceneAssets data = load(glb, NativeSceneAssets.BODY);
            assertEquals(0, data.glass.size());
            assertEquals(0, data.reflectionGlass.size());
        }
    }

    @Test public void opaqueGtRearLensUsesTheWebDefaultTintAndOpacity() throws Exception {
        byte[] glb = fixture("{\"materials\":[{\"name\":\"Glass (Rear)\",\"doubleSided\":true,"
                + "\"pbrMetallicRoughness\":{}}]}");
        NativeSceneAssets data = load(glb, NativeSceneAssets.BODY);
        JSONObject lens = material(data.glb);
        JSONArray rgba = lens.getJSONObject("pbrMetallicRoughness").getJSONArray("baseColorFactor");
        assertEquals("BLEND", lens.getString("alphaMode"));
        assertEquals(.60, rgba.getDouble(3), 1e-6);
        assertEquals(0x5c / 255d, rgba.getDouble(0), 1e-6);
        assertEquals(0x08 / 255d, rgba.getDouble(1), 1e-6);
        assertEquals(0x08 / 255d, rgba.getDouble(2), 1e-6);
        assertEquals(.15, lens.getJSONObject("pbrMetallicRoughness").getDouble("roughnessFactor"), 1e-6);
        assertFalse(lens.has("extensions"));
        assertTrue(data.glass.isEmpty());
    }

    @Test public void limitsTheWindowShaderToUntexturedGlassWithPlainClearCoat() throws Exception {
        String simple = "{\"name\":\"Car glass\"}";
        String coat = "{\"name\":\"Glass Black\",\"extensions\":{\"KHR_materials_clearcoat\":{}}}";
        String textured = "{\"name\":\"Car glass\",\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0}}}";
        String varied = "{\"name\":\"Glass Black\",\"extensions\":{\"KHR_materials_clearcoat\":"
                + "{\"clearcoatRoughnessTexture\":{\"index\":0}}}}";
        NativeSceneAssets compatible = load(fixture("{\"materials\":[" + simple + "," + coat + "]}"), NativeSceneAssets.BODY);
        assertNotNull(compatible.reflectionGlass.get("car glass"));
        assertNotNull(compatible.reflectionGlass.get("glass black"));
        NativeSceneAssets mixed = load(fixture("{\"materials\":[" + simple + "," + textured + "," + varied + "]}"),
                NativeSceneAssets.BODY);
        assertNotNull(mixed.glass.get("car glass"));
        assertNotNull(mixed.glass.get("glass black"));
        assertNull(mixed.reflectionGlass.get("car glass"));
        assertNull(mixed.reflectionGlass.get("glass black"));
    }

    @Test public void windowReflectionGainKeepsTheWebEnvironmentLevelWhenCabinLightingDims() {
        assertEquals(3.84f, NativeSceneWindowGlass.reflectionGain(false), 1e-6f);
        assertEquals(2.4f, NativeSceneWindowGlass.reflectionGain(true) * NativeSceneWindowGlass.DIM_IBL / 38_400f, 1e-6f);
    }

    @Test public void windowReflectanceScalesBaseFresnelWithinThePhysicalRange() {
        assertEquals(.50f, NativeSceneWindowGlass.reflectance(1f), 1e-6f);
        float dayReflectance = NativeSceneWindowGlass.reflectance(NativeSceneWindowGlass.reflectionGain(false));
        assertEquals(.04f * 3.84f, .16f * dayReflectance * dayReflectance, 1e-6f);
        assertEquals(1f, NativeSceneWindowGlass.reflectance(NativeSceneWindowGlass.reflectionGain(true)), 1e-6f);
    }

    @Test public void rimReflectionPreservesDiffuseAndAmplifiesFresnelBeforeSaturation() {
        float color = .21f, metal = .47f, gain = 1.6f;
        NativeSceneRimMaterial.Reflection result = new NativeSceneRimMaterial.Reflection(gain, metal, color);
        float adjusted = color * result.colorScale;
        assertEquals(color * (1f - metal), adjusted * (1f - result.metallic), 1e-6f);
        assertEquals(gain * (color * metal + .04f * (1f - metal)),
                adjusted * result.metallic + .16f * result.reflectance * result.reflectance * (1f - result.metallic), 1e-6f);
        NativeSceneRimMaterial.Reflection white = new NativeSceneRimMaterial.Reflection(gain, metal, 1f);
        assertEquals(1f, white.colorScale, 1e-6f);
        assertEquals(result.metallic, white.metallic, 1e-6f);
        NativeSceneRimMaterial.Reflection black = new NativeSceneRimMaterial.Reflection(5f, 1f, 0f);
        assertEquals(0f, 0f * black.colorScale, 1e-6f);
        assertEquals(1f, black.metallic, 1e-6f);
        assertEquals(1f, black.reflectance, 1e-6f);
    }

    @Test public void usesFactoryRimIblOnlyWithReproducibleMetallicRoughnessProperties() throws Exception {
        String chrome = "{\"name\":\"car_metal_mirror_hub.004\",\"pbrMetallicRoughness\":{\"metallicFactor\":0.4727}}";
        String dark = "{\"name\":\"car_black_metal_hub.004\",\"pbrMetallicRoughness\":{\"roughnessFactor\":0.2}}";
        String textured = "{\"name\":\"car_black_metal_hub.004\",\"normalTexture\":{\"index\":0},\"pbrMetallicRoughness\":{}}";
        String rubber = "{\"name\":\"Tire Top\",\"pbrMetallicRoughness\":{}}";
        ByteBuffer body = ByteBuffer.wrap(fixture("{\"materials\":[" + chrome + "," + dark + "," + rubber + "]}"));
        java.util.Map<String, JSONObject> styles = NativeSceneAssets.readRimStyles(body);
        assertEquals(2, styles.size());
        assertEquals(0.4727, styles.get("car_metal_mirror_hub.004").getJSONObject("pbrMetallicRoughness")
                .getDouble("metallicFactor"), 1e-6);
        assertEquals(0, body.position());
        assertEquals(1.6f, NativeSceneRimMaterial.reflectionGain(false), 1e-6f);
        ByteBuffer incompatible = ByteBuffer.wrap(fixture("{\"materials\":[" + textured + "," + rubber + "]}"));
        assertEquals(0, NativeSceneAssets.readRimStyles(incompatible).size());
        ByteBuffer mixed = ByteBuffer.wrap(fixture("{\"materials\":[" + textured + "," + dark + "," + rubber + "]}"));
        assertEquals(0, NativeSceneAssets.readRimStyles(mixed).size());
        assertEquals(0, NativeSceneAssets.readRimStyles(ByteBuffer.wrap(new byte[31])).size());
    }

    @Test public void ghostGlbRewritesOnlyItsMaterialDescriptor() throws Exception {
        byte[] glb = fixture("{\"materials\":[{\"name\":\"xray-ghost\"}]}");
        NativeSceneAssets data = load(glb, NativeSceneAssets.GHOST);
        JSONObject material = material(data.glb);
        assertEquals("BLEND", material.getString("alphaMode"));
        assertEquals(0.024, material.getJSONObject("pbrMetallicRoughness")
                .getJSONArray("baseColorFactor").getDouble(3), 0.001);
        byte[] binary = new byte[data.glb.remaining()];
        data.glb.get(binary);
        assertArrayEquals(BINARY, binary);
    }

    @Test public void appliesTheWebPaintFinishWithoutRemovingBodyNormals() throws Exception {
        byte[] flat = fixture("{\"materials\":[{\"name\":\"Roof\","
                + "\"pbrMetallicRoughness\":{\"baseColorTexture\":{\"index\":0}},\"normalTexture\":{\"index\":1}}]}");
        JSONObject body = material(load(flat, NativeSceneAssets.BODY).glb);
        assertFalse(body.has("extensions"));
        assertFalse(body.getJSONObject("pbrMetallicRoughness").has("baseColorTexture"));
        assertEquals(1, body.getJSONObject("normalTexture").getInt("index"));
        byte[] original = fixture("{\"materials\":[{\"name\":\"Body\",\"extensions\":{"
                + "\"KHR_materials_clearcoat\":{\"clearcoatFactor\":0.4,\"clearcoatNormalTexture\":{\"index\":0}}}}]}");
        body = material(load(original, NativeSceneAssets.BODY).glb);
        JSONObject coat = body.getJSONObject("extensions").getJSONObject("KHR_materials_clearcoat");
        assertEquals(1.0, coat.getDouble("clearcoatFactor"), 1e-6);
        assertEquals(0.08, coat.getDouble("clearcoatRoughnessFactor"), 1e-6);
        assertFalse(coat.has("clearcoatNormalTexture"));
    }

    @Test(expected = IOException.class) public void truncatedBinaryChunkIsRejected() throws Exception {
        byte[] glb = fixture("{\"materials\":[]}");
        NativeSceneAssets.prepareGlb(new ByteArrayInputStream(glb, 0, glb.length - 1), glb.length,
                NativeSceneAssets.BODY);
    }

    @Test public void decodesRepeatedAndLiteralRadiancePacketsToTheSameRgb() throws Exception {
        int size = NativeSceneAssets.CUBE_SIZE;
        ByteArrayOutputStream hdr = new ByteArrayOutputStream();
        hdr.write(("#?RADIANCE\nFORMAT=32-bit_rle_rgbe\n\n-Y " + size + " +X " + size + "\n")
                .getBytes(StandardCharsets.US_ASCII));
        for (int y = 0; y < size; y++) {
            hdr.write(new byte[] {2, 2, 0, (byte) size});
            hdr.write(128 + size);
            hdr.write(128);
            hdr.write(size);
            for (int x = 0; x < size; x++) hdr.write(64);
            hdr.write(size);
            for (int x = 0; x < size; x++) hdr.write(x);
            hdr.write(128 + size);
            hdr.write(128);
        }
        ByteBuffer decoded = ByteBuffer.allocate(size * size * 3 * Float.BYTES);
        NativeSceneAssets.downsampleHdr(new ByteArrayInputStream(hdr.toByteArray()), decoded);
        int last = (size * size - 1) * 3 * Float.BYTES;
        assertEquals(0.5f, decoded.getFloat(last), 0f);
        assertEquals(0.25f, decoded.getFloat(last + Float.BYTES), 0f);
        assertEquals((size - 1) / 256f, decoded.getFloat(last + 2 * Float.BYTES), 0f);
    }

    private static NativeSceneAssets load(byte[] glb, int kind) throws Exception {
        return NativeSceneAssets.prepareGlb(new ByteArrayInputStream(glb), glb.length, kind);
    }

    private static JSONObject material(ByteBuffer data) throws Exception {
        assertEquals(0x46546c67, data.getInt());
        assertEquals(2, data.getInt());
        assertEquals(data.limit(), data.getInt());
        byte[] json = new byte[data.getInt()];
        assertEquals(JSON_CHUNK, data.getInt());
        data.get(json);
        return new JSONObject(new String(json, StandardCharsets.UTF_8)).getJSONArray("materials").getJSONObject(0);
    }

    private static byte[] fixture(String descriptor) {
        byte[] json = descriptor.getBytes(StandardCharsets.UTF_8);
        int padded = (json.length + 3) & ~3;
        ByteBuffer data = ByteBuffer.allocate(20 + padded + BINARY.length).order(ByteOrder.LITTLE_ENDIAN);
        data.putInt(0x46546c67).putInt(2).putInt(data.capacity()).putInt(padded).putInt(JSON_CHUNK).put(json);
        for (int i = json.length; i < padded; i++) data.put((byte) 0x20);
        data.put(BINARY);
        return data.array();
    }
}
