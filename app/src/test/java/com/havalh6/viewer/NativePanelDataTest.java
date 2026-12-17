package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import io.nayuki.qrcodegen.QrCode;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.regex.Matcher;

public class NativePanelDataTest {
    @Test
    public void packedFlowUsesReportedDirectionsAndIgnoresLegacySuffix() {
        NativePanelPower.Flow reported = NativePanelPower.Flow.parse("v1|hybrid|1|2|-4|legacy-label");
        assertEquals("hybrid", reported.state);
        assertTrue(reported.ice);
        assertEquals(1, reported.front);
        assertEquals(-1, reported.rear);
        assertNull(NativePanelPower.Flow.parse("v0|hybrid|1|2|-4"));
        assertNull(NativePanelPower.Flow.parse("v1|unknown|1|2|-4"));
        assertNull(NativePanelPower.Flow.parse("v1|ev|1|2|?"));
        assertNull(NativePanelPower.Flow.parse("v1|ev|2|1|0"));
        assertNull(NativePanelPower.Flow.parse("v1|ev|1|+1|0"));
        assertEquals(-21, NativePanelData.packPower(350, -60), 1e-9);
        assertTrue(Double.isNaN(NativePanelData.packPower(12, -60)));
    }

    @Test
    public void scalarAndOpeningVectorPreserveAnUnknownSlot() {
        double[] slots = NativePanelData.vector("{1,0,,4}");
        assertEquals(1, NativePanelData.at(slots, 0), 0);
        assertEquals(0, NativePanelData.at(slots, 1), 0);
        assertTrue(Double.isNaN(NativePanelData.at(slots, 2)));
        assertTrue(Double.isNaN(NativePanelData.at(slots, 4)));
        assertTrue(NativePanelData.equivalent("23.0", "23"));
        assertFalse(NativePanelData.equivalent("23.0", ""));
        assertEquals("2,4", NativePanelData.format(NativePanelData.truncate(2.48922, 1), 1));
        assertEquals("—", NativePanelData.limit(NativePanelData.percent(101), 0, "%"));
    }

    @Test
    public void exportedQrPathRestoresEveryModuleAndLeavesTheQuietZone() {
        QrCode code = QrCode.encodeText("Native trip export", QrCode.Ecc.MEDIUM);
        boolean[][] modules = new boolean[code.size + 8][code.size + 8];
        Matcher commands = NativePanelExportQr.MODULE.matcher(TripExport.qrSvgPath(code));
        while (commands.find()) {
            int x = Integer.parseInt(commands.group(1));
            int y = Integer.parseInt(commands.group(2));
            assertFalse(modules[y][x]);
            modules[y][x] = true;
        }
        for (int y = 0; y < modules.length; y++) {
            for (int x = 0; x < modules.length; x++) {
                assertEquals(code.getModule(x - 4, y - 4), modules[y][x]);
            }
        }
    }

    @Test
    public void tripExportKeepsBothWifiLinksInServerOrder() throws Exception {
        JSONObject hotspot = wifiLink("Wi-Fi do carro", "http://hotspot.invalid/export/");
        JSONObject client = wifiLink("Outra rede Wi-Fi", "http://client.invalid/export/");
        JSONObject response = new JSONObject().put("state", "on").put("ttlMs", 240_000)
                .put("links", new JSONArray().put(hotspot).put(new JSONObject()).put(client));
        NativePanelExportQr.Data parsed = NativePanelExportQr.Data.parse(response.toString());
        assertTrue(parsed.started);
        assertEquals(240_000, parsed.ttlMs);
        assertEquals(2, parsed.links.size());
        assertEquals("Wi-Fi do carro", parsed.links.get(0).label);
        assertEquals("http://hotspot.invalid/export/", parsed.links.get(0).url);
        assertEquals("Outra rede Wi-Fi", parsed.links.get(1).label);
        assertEquals("http://client.invalid/export/", parsed.links.get(1).url);
        assertEquals(client.getString("qr"), parsed.links.get(1).path);
        assertEquals(client.getInt("size"), parsed.links.get(1).size);
    }

    @Test
    public void tripExportHandlesSingleWifiLinkAndNoWifiResponse() throws Exception {
        JSONObject response = new JSONObject().put("state", "on")
                .put("links", new JSONArray().put(wifiLink("Wi-Fi do carro", "http://hotspot.invalid/export/")));
        NativePanelExportQr.Data single = NativePanelExportQr.Data.parse(response.toString());
        assertEquals(1, single.links.size());
        assertEquals(TripExportLink.TTL_MS, single.ttlMs);

        NativePanelExportQr.Data offline = NativePanelExportQr.Data.parse("{\"state\":\"error\",\"reason\":\"no-wifi\"}");
        assertFalse(offline.started);
        assertTrue(offline.links.isEmpty());
        assertEquals("no-wifi", offline.reason);
    }

    @Test
    public void tripLinkKeepsTheVideoSizeAndSaysHowTheDownloadGoes() throws Exception {
        JSONObject response = new JSONObject().put("state", "on").put("videoBytes", 512_400_000L)
                .put("links", new JSONArray().put(wifiLink("Wi-Fi do carro", "http://hotspot.invalid/export/")));
        assertEquals(512_400_000L, NativePanelExportQr.Data.parse(response.toString()).videoBytes);
        assertEquals(0, NativePanelExportQr.Data.parse("{\"state\":\"error\",\"videoBytes\":5}").videoBytes);
        // 1.0.3's state line: the size, then the phone's download.
        assertEquals("Vídeo · 512 MB", NativePanelExportQr.State.line(512_400_000L, false, 0, 0));
        assertEquals("Vídeo · 1 MB", NativePanelExportQr.State.line(200_000L, false, 0, 0));
        assertEquals("Vídeo · 1,5 GB", NativePanelExportQr.State.line(1_500_000_000L, false, 0, 0));
        assertEquals("Enviando 43%", NativePanelExportQr.State.line(512_400_000L, true, 43, 0));
        assertEquals("Enviado", NativePanelExportQr.State.line(512_400_000L, false, 0, 1));
        assertEquals("", NativePanelExportQr.State.line(0, false, 0, 0));
    }

    private static JSONObject wifiLink(String label, String url) throws Exception {
        QrCode code = QrCode.encodeText(url, QrCode.Ecc.MEDIUM);
        return new JSONObject().put("label", label).put("url", url)
                .put("qr", TripExport.qrSvgPath(code)).put("size", code.size + 8);
    }

    @Test
    public void purchaseCostBlendsExistingAndNewEnergyByVolume() {
        assertEquals(5.5, NativePanelPrice.blend(5, 30, 7, 10), 1e-9);
        assertEquals(7, NativePanelPrice.blend(Double.NaN, 30, 7, 10), 1e-9);
        assertEquals(5, NativePanelPrice.blend(5, 30, 7, 0), 1e-9);
    }

    @Test
    public void demoTripsSupportAnalysisAndUseNoRealLocation() {
        NativePanelDemoTrips examples = new NativePanelDemoTrips();
        assertTrue(examples.trips.length() > 2);
        JSONObject sample = examples.detail(examples.trips.optJSONObject(0));
        assertTrue(sample.optBoolean(NativePanelDemoTrips.SIMULATED_ROUTE));
        assertTrue(Math.abs(sample.optJSONArray("points").optJSONArray(0).optDouble(1)) < .1);
        assertTrue(Math.abs(sample.optJSONArray("points").optJSONArray(0).optDouble(2)) < .1);
        NativePanelTripStats.Totals totals = NativePanelTripStats.totals(examples.days(), 30, System.currentTimeMillis());
        assertTrue(totals.km > 0);
        assertTrue(totals.electric > 0 && totals.electric < totals.km);
        assertEquals(2, NativePanelTripStats.extremes(examples.trips, System.currentTimeMillis()).length);
    }
}
