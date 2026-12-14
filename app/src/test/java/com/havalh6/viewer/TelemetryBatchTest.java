package com.havalh6.viewer;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class TelemetryBatchTest {
    private static List<String> drain(TelemetryBatch batch) {
        List<String> data = new ArrayList<>();
        batch.drain((key, value) -> { data.add(key); data.add(value); });
        return data;
    }

    @Test public void repeatedValuesAndPulseEdgesRemainOrdered() {
        TelemetryBatch batch = new TelemetryBatch();
        assertTrue(drain(batch).isEmpty());
        assertTrue(batch.add("door", "open"));
        assertFalse(batch.add("speed", "10"));
        assertFalse(batch.add("door", "closed"));
        assertFalse(batch.add("door", "closed"));
        assertEquals(Arrays.asList("door","open","speed","10","door","closed","door","closed"), drain(batch));
        assertTrue(drain(batch).isEmpty());
        assertTrue(batch.add("door","open"));
        assertFalse(batch.add("speed","20"));
        assertEquals(Arrays.asList("door","open","speed","20"), drain(batch));
    }

    @Test public void arbitraryArgumentsAndPlaceJsonSurviveUnmodified() {
        TelemetryBatch batch = new TelemetryBatch();
        String place = "{\"name\":\"D'Avila\\\\road\"}";
        String text = "'\"\\\n\r\u2028\u2029\u0001";
        batch.add(text, text);
        batch.add("speed","10");
        batch.add("place",place);
        batch.add("","C:\\new\\'quoted\"\nnext\r\u2028\u2029\tend");
        assertEquals(Arrays.asList(text,text,"speed","10","place",place,"",
                "C:\\new\\'quoted\"\nnext\r\u2028\u2029\tend"), drain(batch));
    }

    @Test public void clearCancelsPendingSignalsAndResetsScheduling() {
        TelemetryBatch batch = new TelemetryBatch();
        batch.add("door","open");
        batch.clear();
        assertTrue(batch.add("door","closed"));
        assertEquals(Arrays.asList("door","closed"), drain(batch));
    }

    @Test public void aSynchronousEchoDoesNotPostAnotherDrain() {
        TelemetryBatch batch = new TelemetryBatch();
        batch.add("a","1");
        List<String> seen = new ArrayList<>();
        batch.drain((k,v) -> {
            seen.add(v);
            if (k.equals("a")) assertFalse(batch.add("b","2"));
        });
        assertEquals(Arrays.asList("1","2"),seen);
    }

    @Test public void sessionChangeRetainsOnlyNonVehicleEdgesThenRearmsTheQueue() {
        TelemetryBatch batch = new TelemetryBatch();
        batch.add("app", "1");
        batch.add("vehicle", "2");
        batch.add("app", "3");
        List<String> delivered = new ArrayList<>();
        batch.changeSession("vehicle"::equals, (k, v) -> delivered.add(k + v));
        assertEquals(Arrays.asList("app1", "app3"), delivered);
        assertTrue(drain(batch).isEmpty());
        assertTrue(batch.add("vehicle", "4"));
    }

    @Test public void nestedDrainFailsBeforeStealingTheTailAndTheNextPostRecovers() {
        TelemetryBatch batch = new TelemetryBatch();
        batch.add("a", "1");
        batch.add("b", "2");
        assertThrows(AssertionError.class, () -> batch.drain((k, v) -> drain(batch)));
        assertTrue(batch.add("c", "3"));
        assertEquals(Arrays.asList("b", "2", "c", "3"), drain(batch));
    }

    // Source contracts cover Android wiring while keeping these tests free of Android stubs.
    @Test
    public void placeCallbackUsesTheReceiverBatchWithNegativeControls() throws Exception {
        String source = mainActivitySource();
        assertPlaceBatchWiring(source);
        assertThrows(AssertionError.class, () -> assertPlaceBatchWiring(
                source.replace("home.onLocalPlace(json)", "null")));
        assertThrows(AssertionError.class, () -> assertPlaceBatchWiring(source.replace(
                "receiveSignal(PlaceGlance.KEY, json)", "null")));
        assertThrows(AssertionError.class, () -> assertPlaceBatchWiring(
                source.replace("mainHandler.post(telemetryFlush);", "")));
        assertThrows(AssertionError.class, () -> assertPlaceBatchWiring(
                source.replace("telemetryBatch.drain(home::setSignal);", "")));
        assertThrows(AssertionError.class, () -> assertPlaceBatchWiring(
                source.replace("if (home == null) telemetryCache.put", "telemetryCache.put")));
        assertThrows(AssertionError.class, () -> assertPlaceBatchWiring(
                source.replace("telemetryCache.clear();", "")));
    }

    @Test
    public void destroyCancelsAndResetsBeforeDestroyingNativeHomeWithNegativeControls() throws Exception {
        String source = mainActivitySource();
        assertDestroyCleanup(source);
        assertThrows(AssertionError.class, () -> assertDestroyCleanup(source.replace(
                "mainHandler.removeCallbacks(telemetryFlush);", "")));
        assertThrows(AssertionError.class, () -> assertDestroyCleanup(source.replace("telemetryBatch.clear();", "")));
        assertThrows(AssertionError.class, () -> assertDestroyCleanup(source.replace("releaseVehicleBridge();", "")));
        assertThrows(AssertionError.class, () -> assertDestroyCleanup(source.replace("releaseVehicleBridge();", "")
                .replace("home.release();", "home.release();\n        releaseVehicleBridge();")));
    }

    private static String mainActivitySource() throws Exception {
        Path path = Paths.get("app/src/main/java/com/havalh6/viewer/MainActivity.java");
        if (!Files.exists(path)) path = Paths.get("src/main/java/com/havalh6/viewer/MainActivity.java");
        return new String(Files.readAllBytes(path), StandardCharsets.UTF_8);
    }

    private static void assertPlaceBatchWiring(String source) {
        String callback = source.substring(source.indexOf("new PlaceGlance(this, mainHandler, json ->"));
        callback = callback.substring(0,callback.indexOf("});"));
        assertTrue(callback.contains("receiveSignal(PlaceGlance.KEY, json)"));
        assertTrue(callback.contains("home.onLocalPlace(json)"));
        assertTrue(source.contains("home.onLocalPlace(lastLocalPlace)"));
        assertTrue(source.contains("receiveSignal(key, value);"));
        assertTrue(source.contains("if (home == null) telemetryCache.put(key, value);"));
        assertTrue(source.contains("else if (telemetryBatch.add(key, value)) mainHandler.post(telemetryFlush);"));
        int replay = source.indexOf("home.setSignal(entry.getKey(), entry.getValue());");
        assertTrue(replay >= 0 && source.indexOf("telemetryCache.clear();", replay) > replay);
        assertTrue(source.contains("if (home != null) telemetryBatch.drain(home::setSignal);"));
        assertFalse(source.contains("evaluateJavascript"));
    }

    private static void assertDestroyCleanup(String source) {
        String destroy = source.substring(source.indexOf("    protected void onDestroy() {"));
        int release = destroy.indexOf("releaseVehicleBridge();");
        int destroyView = destroy.indexOf("home.release();");
        assertTrue("Release the bridge before destroying NativeHome", release >= 0 && release < destroyView);
        int start = source.indexOf("    private void releaseVehicleBridge() {");
        String cleanup = source.substring(start, source.indexOf("\n    }", start));
        int cancel = cleanup.indexOf("mainHandler.removeCallbacks(telemetryFlush);");
        int reset = cleanup.indexOf("telemetryBatch.clear();");
        assertTrue("Cancel the pending flush before resetting the batch", cancel >= 0 && reset > cancel);
    }

}
