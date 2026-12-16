package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertThrows;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.zip.ZipInputStream;

public class TripExportTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void consecutiveExportsWithinOneSecondKeepBothFileSets() throws Exception {
        File dir = tmp.getRoot();
        long now = 1_000_000_000_000L;
        for (int i = 0; i < 3; i++) {
            try (TripExport.Publication files = new TripExport.Publication(dir, now + i * 200)) {
                Files.write(files.jsonTmp.toPath(), new byte[]{(byte)i});
                Files.write(files.csvTmp.toPath(), new byte[]{(byte)i});
                files.publish();
                assertTrue(TripExport.isZipName(files.zip.getName()));
                String name = files.json.getName();
                assertEquals(name, TripExport.linkFile(name, name.substring(0, name.length() - 5)));
                try (ZipInputStream in = new ZipInputStream(new FileInputStream(files.zip))) {
                    assertEquals(name, in.getNextEntry().getName());
                    assertEquals(i, in.read());
                    assertEquals(files.csv.getName(), in.getNextEntry().getName());
                    assertEquals(i, in.read());
                }
            }
            assertEquals((i + 1) * 3, dir.list().length);
        }
        assertEquals(0, Files.readAllBytes(new File(dir, TripExport.fileStem(now) + ".json").toPath())[0]);
    }

    @Test public void failedPublicationRollsBackOnlyItsOwnFiles() throws Exception {
        for (int failed = 0; failed < 3; failed++) {
            File dir = tmp.newFolder();
            try (TripExport.Publication files = new TripExport.Publication(dir, 1000)) {
                Files.write(files.jsonTmp.toPath(), new byte[]{1});
                Files.write(files.csvTmp.toPath(), new byte[]{2});
                File occupied = new File[]{files.json, files.csv, files.zip}[failed];
                assertTrue(occupied.mkdir());
                assertThrows(java.io.IOException.class, files::publish);
                assertTrue(occupied.isDirectory());
            }
            assertEquals(1, dir.list().length);
        }
    }

    @Test
    public void numbersAreWhatASpreadsheetReads() {
        assertEquals("18", TripExport.csvField(18.0));
        assertEquals("16.2", TripExport.csvField(16.2));
        assertEquals("0.0001", TripExport.csvField(0.0001));
        assertEquals("-23.55052", TripExport.csvField(-23.55052));
        assertEquals("1726221600000", TripExport.csvField(1726221600000L));
        assertEquals("", TripExport.csvField(Double.NaN));
        assertEquals("", TripExport.csvField(null));
    }

    @Test
    public void textIsQuotedOnlyWhenItMustBe() {
        assertEquals("Centro", TripExport.csvField("Centro"));
        assertEquals("\"Rua A, 10\"", TripExport.csvField("Rua A, 10"));
        assertEquals("\"o \"\"bairro\"\"\"", TripExport.csvField("o \"bairro\""));
        assertEquals("\"a\nb\"", TripExport.csvField("a\nb"));
    }

    @Test
    public void aLineIsCommaSeparatedAndCrlfTerminated() {
        assertEquals("1,,\"x,y\",2.5\r\n", TripExport.csvLine(new Object[]{1L, null, "x,y", 2.5}));
    }

    @Test
    public void headerHasOneUniqueColumnPerField() {
        String header = TripExport.csvHeader();
        assertTrue(header.startsWith("start,end,startMs,endMs,"));
        assertTrue(header.endsWith("\r\n"));
        assertEquals(TripExport.CSV_COLUMNS.length,
                new HashSet<>(Arrays.asList(TripExport.CSV_COLUMNS)).size());
    }

    @Test
    public void fileStemSortsByTime() {
        String a = TripExport.fileStem(1_000_000_000_000L);
        String b = TripExport.fileStem(1_000_000_001_000L);
        assertTrue(a.matches("viagens-\\d{8}-\\d{6}"));
        assertTrue(a.compareTo(b) < 0);
    }

    @Test
    public void theProviderServesOnlyAnExportZipByName() {
        String stem = TripExport.fileStem(1_000_000_000_000L);
        assertTrue(TripExport.isZipName(stem + ".zip"));
        assertFalse(TripExport.isZipName(stem + ".json"));
        assertFalse(TripExport.isZipName("../" + stem + ".zip"));
        assertFalse(TripExport.isZipName("trips.db"));
        assertFalse(TripExport.isZipName(null));
    }

    @Test
    public void aSelectionIsTheStartTimesThePageSent() {
        assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(1726221600000L, 1726308000000L)),
                TripExport.parseStarts(" 1726221600000,1726308000000,1726221600000"));
        assertEquals(new java.util.LinkedHashSet<>(Arrays.asList(5L)), TripExport.parseStarts("x,,5,-3,1e3"));
        assertTrue(TripExport.parseStarts("").isEmpty());
        assertTrue(TripExport.parseStarts(null).isEmpty());
    }

    @Test
    public void theZipCarriesBothFilesUnderTheirNames() throws Exception {
        File json = tmp.newFile("viagens-20261025-143005.json");
        File csv = tmp.newFile("viagens-20261025-143005.csv");
        Files.write(json.toPath(), "{\"trips\":[]}".getBytes(StandardCharsets.UTF_8));
        Files.write(csv.toPath(), "start,end\r\n".getBytes(StandardCharsets.UTF_8));
        File zip = new File(tmp.getRoot(), "viagens-20261025-143005.zip");
        TripExport.zip(zip, json, csv);
        try (ZipInputStream in = new ZipInputStream(new FileInputStream(zip))) {
            assertEquals(json.getName(), in.getNextEntry().getName());
            assertEquals("{\"trips\":[]}", read(in));
            assertEquals(csv.getName(), in.getNextEntry().getName());
            assertEquals("start,end\r\n", read(in));
            assertNull(in.getNextEntry());
        }
    }

    private static String read(ZipInputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[256];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    @Test
    public void theLinkServesTheExportsThreeFilesAndNothingElse() {
        String stem = "viagens-20261025-121141";
        for (String ext : new String[] {".zip", ".csv", ".json"}) assertEquals(stem + ext, TripExport.linkFile(stem + ext, stem));
        assertNull(TripExport.linkFile("trips.db", stem));
        assertNull(TripExport.linkFile("../trips.db", stem));
        assertNull(TripExport.linkFile("viagens-20261025-000000.zip", stem));
        assertNull(TripExport.linkFile("../etc.zip", "../etc"));
    }

    @Test
    public void videoNamesAndSizesReadWell() {
        String name = TripExport.videoName(1_796_925_000_000L, 1);
        assertTrue(name.matches("viagem-\\d{8}-\\d{4}\\.mp4"));
        assertTrue(TripExport.videoName(1_796_925_000_000L, 2).endsWith("-2.mp4"));
        assertEquals("1 MB", TripExport.sizeText(10));
        assertEquals("512 MB", TripExport.sizeText(512_300_000L));
        assertEquals("1,3 GB", TripExport.sizeText(1_280_000_000L));
    }

    @Test
    public void theTokenIsLongAndCameraSafe() {
        String a = TripExport.newLinkToken(new java.util.Random(1));
        String b = TripExport.newLinkToken(new java.util.Random(2));
        assertEquals(26, a.length());
        assertTrue(a.matches("[a-km-np-z2-9]+"));
        assertFalse(a.equals(b));
    }

    @Test
    public void onlyWifiInterfacesAreServed() {
        assertTrue(TripExport.isWifiInterface("wlan0"));
        assertTrue(TripExport.isWifiInterface("wlan2"));
        assertTrue(TripExport.isWifiInterface("ap0"));
        assertFalse(TripExport.isWifiInterface("eth0"));
        assertFalse(TripExport.isWifiInterface("vlan2"));
        assertFalse(TripExport.isWifiInterface("vt3"));
        assertFalse(TripExport.isWifiInterface("tun0"));
        assertFalse(TripExport.isWifiInterface(null));
    }

    @Test
    public void thePageLinksRelativelyToTheThreeFiles() {
        String page = TripExport.linkPage("viagens-20261025-121141", java.util.Collections.emptyList());
        assertTrue(page.contains("href=\"viagens-20261025-121141.zip\""));
        assertTrue(page.contains("href=\"viagens-20261025-121141.csv\""));
        assertTrue(page.contains("href=\"viagens-20261025-121141.json\""));
        assertFalse(page.contains("http"));
    }

    @Test
    public void theCodePathDrawsEveryDarkModuleInsideTheQuietZone() {
        io.nayuki.qrcodegen.QrCode qr = io.nayuki.qrcodegen.QrCode.encodeText(
                "http://192.0.2.1:35855/abcdefghijkmnpqrstuvwxyz23/", io.nayuki.qrcodegen.QrCode.Ecc.MEDIUM);
        int dark = 0;
        for (int y = 0; y < qr.size; y++) for (int x = 0; x < qr.size; x++) if (qr.getModule(x, y)) dark++;
        String path = TripExport.qrSvgPath(qr);
        assertEquals(dark, path.split("M").length - 1);
        // Top-left finder pattern: its corner module sits at the quiet zone's edge.
        assertTrue(path.startsWith("M4,4h1v1h-1z"));
    }
}
