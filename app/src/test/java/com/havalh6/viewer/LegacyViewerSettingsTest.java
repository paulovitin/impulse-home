package com.havalh6.viewer;

import org.iq80.leveldb.DB;
import org.iq80.leveldb.Options;
import org.iq80.leveldb.impl.Iq80DBFactory;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class LegacyViewerSettingsTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void readsOnlyThisViewersKnownSettingsWithoutChangingTheOriginal() throws Exception {
        System.setProperty("leveldb.mmap","false");
        File original = folder.newFolder("source");
        String defaults = "{\"modelTrim\":\"gt\",\"carColor\":\"#8B0000\"}";
        String desktops = "{\"activeIndex\":0,\"desktops\":[{\"name\":\"Visão ☀\"}]}";
        try (DB db = Iq80DBFactory.factory.open(original,new Options().createIfMissing(true))) {
            db.put("_https://appassets.androidplatform.net\0\1h6_settings_v1".getBytes(StandardCharsets.UTF_8),
                    ("\1"+defaults).getBytes(StandardCharsets.ISO_8859_1));
            db.put(LegacyViewerSettings.key("h6_desktops_v1",false),
                    utf16(desktops));
            db.put(LegacyViewerSettings.key("h6_setup_completed",true),new byte[]{1,'1'});
            db.put(LegacyViewerSettings.key("h6_weather",true),new byte[]{1,'1'});
            db.put(LegacyViewerSettings.key("not_a_setting",true),new byte[]{1,'1'});
            db.put(LegacyViewerSettings.key("h6_custom_cam_v1",true),new byte[]{1,'1'});
            db.delete(LegacyViewerSettings.key("h6_custom_cam_v1",true));
            db.put("_https://unrelated.invalid\0\1h6_default_apps".getBytes(StandardCharsets.UTF_8),new byte[]{1,'1'});
        }
        File pointer = new File(original,"CURRENT");
        byte[] before = Files.readAllBytes(pointer.toPath());
        String backup = LegacyViewerSettings.read(original);
        JSONObject keys = new JSONObject(backup).getJSONObject("keys");
        assertEquals(3,keys.length());
        assertEquals(defaults,keys.getString("h6_settings_v1"));
        assertEquals(desktops,keys.getString("h6_desktops_v1"));
        assertEquals("1",keys.getString("h6_setup_completed"));
        assertFalse(keys.has("h6_weather"));
        assertFalse(keys.has("h6_default_apps"));
        assertFalse(keys.has("h6_custom_cam_v1"));
        assertArrayEquals(before,Files.readAllBytes(pointer.toPath()));
        NativeDesktopStore store = new NativeDesktopStore("",backup,"");
        assertEquals("gt",store.options.getString("modelTrim"));
    }

    @Test public void readsCompressedTablesAndNewerFragmentedWrites() throws Exception {
        System.setProperty("leveldb.mmap","false");
        System.setProperty("leveldb.snappy","iq80");
        File original = folder.newFolder("tables");
        Options opts = new Options().createIfMissing(true).compressionType(org.iq80.leveldb.CompressionType.SNAPPY);
        byte[] settings = LegacyViewerSettings.key("h6_settings_v1",true);
        byte[] layout = LegacyViewerSettings.key("h6_desktops_v1",true);
        byte[] cameras = LegacyViewerSettings.key("h6_custom_cam_v1",true);
        String pages = "{\"name\":\"" + "A".repeat(50000) + "\"}";
        String fresh = "{\"paint\":\"" + "B".repeat(67000) + "\"}";
        try (DB db = Iq80DBFactory.factory.open(original,opts)) {
            db.put(settings,utf16("outdated"));
            db.put(layout,utf16(pages));
            db.put(cameras,utf16("old camera"));
        }
        // Reopening flushes the recovered batch into a table. Leave newer records in the journal.
        try (DB db = Iq80DBFactory.factory.open(original,opts)) {
            db.delete(cameras);
            db.put(settings,utf16(fresh));
        }
        File[] tables = original.listFiles((d,n) -> n.endsWith(".ldb") || n.endsWith(".sst"));
        assertTrue(tables.length>0);
        assertTrue(tables[0].length()<pages.length());
        JSONObject data = new JSONObject(LegacyViewerSettings.read(original)).getJSONObject("keys");
        assertEquals(fresh,data.getString("h6_settings_v1"));
        assertEquals(pages,data.getString("h6_desktops_v1"));
        assertFalse(data.has("h6_custom_cam_v1"));
        byte[] bytes = Files.readAllBytes(tables[0].toPath());
        bytes[0] ^= 1;
        Files.write(tables[0].toPath(),bytes);
        assertThrows(java.io.IOException.class,() -> LegacyViewerSettings.read(original));
    }

    @Test public void aWidgetOnlyLegacyOriginSurvivesTheInPlaceUpgrade() throws Exception {
        System.setProperty("leveldb.mmap", "false");
        File original = folder.newFolder("widgets");
        JSONObject item = new JSONObject().put("id", "saved-graph").put("type", "graphs")
                .put("x", 3).put("y", 1).put("w", 2).put("h", 1)
                .put("graph", new JSONObject().put("futureField", "keep"));
        JSONObject left = new JSONObject().put("use", "app").put("items", new JSONArray().put(item));
        String layout = new JSONObject().put("version", 2).put("appCar", new JSONObject().put("left", left)).toString();
        try (DB db = Iq80DBFactory.factory.open(original, new Options().createIfMissing(true))) {
            db.put(LegacyViewerSettings.key("h6_widgets", false), utf16(layout));
        }

        String backup = LegacyViewerSettings.read(original);
        assertEquals(layout, new JSONObject(backup).getJSONObject("keys").getString("h6_widgets"));
        NativeDesktopStore imported = new NativeDesktopStore("", backup, "");
        NativeDesktopStore restored = new NativeDesktopStore("", imported.backupSnapshot(), "");
        assertEquals(0, restored.index);
        assertFalse(restored.active().widgetsEnabled);
        NativeDesktopStore.Widget graph = restored.active().widget("graphs");
        assertNotNull(graph);
        assertEquals("saved-graph", graph.id);
        assertEquals(3, graph.x);
        assertEquals(1, graph.y);
        assertEquals("keep", graph.extra.getJSONObject("graph").getString("futureField"));
    }

    @Test public void anInterruptedSettingsWriteStillPreservesACompletedFirstRun() throws Exception {
        System.setProperty("leveldb.mmap", "false");
        File original = folder.newFolder("setup");
        try (DB db = Iq80DBFactory.factory.open(original, new Options().createIfMissing(true))) {
            db.put(LegacyViewerSettings.key("h6_first_run_completed", true), new byte[]{1, '1'});
        }
        NativeDesktopStore imported = new NativeDesktopStore("", LegacyViewerSettings.read(original), "");
        assertEquals("1", imported.legacyKeys.getString("h6_first_run_completed"));
        assertFalse(imported.options.optBoolean("plateOn", true));
    }

    @Test public void emptyAndCorruptDataLeaveTheSourceUntouched() throws Exception {
        File original = folder.newFolder("source");
        assertEquals("",LegacyViewerSettings.read(original));
        File pointer = new File(original,"CURRENT");
        Files.write(pointer.toPath(),new byte[]{'?'});
        assertThrows(Exception.class,() -> LegacyViewerSettings.read(original));
        assertArrayEquals(new byte[]{'?'}, Files.readAllBytes(pointer.toPath()));
        assertNull(LegacyViewerSettings.value(new byte[]{7,'A'}));
        assertNull(LegacyViewerSettings.value(new byte[]{0,1}));
        assertNull(LegacyViewerSettings.value(new byte[524290]));
        assertEquals("ação",LegacyViewerSettings.value("\1ação".getBytes(StandardCharsets.ISO_8859_1)));
    }

    private static byte[] utf16(String text) {
        byte[] raw = text.getBytes(StandardCharsets.UTF_16LE);
        byte[] out = new byte[raw.length+1];
        System.arraycopy(raw,0,out,1,raw.length);
        return out;
    }
}
