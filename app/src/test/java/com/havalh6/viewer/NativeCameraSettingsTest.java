package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class NativeCameraSettingsTest {
    @Test public void independentCameraSlotsPreserveOverridesAndDeletions() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        String[] seeded = NativeCameraSettings.slots(store);
        assertFalse(seeded[0].isEmpty());
        assertFalse(seeded[2].isEmpty());
        assertTrue(seeded[3].isEmpty());
        store.legacyKeys.put("h6_custom_cam_v1","[{f:1,r:2,y:3},{f:4,r:5,y:6},{f:7,r:8,y:9}]");
        store.options.put("customCamViews",new org.json.JSONArray("[{f:9,r:8,y:7},null,{f:0,r:0,y:0}]"));
        String[] merged = NativeCameraSettings.slots(store);
        assertEquals(9,new JSONObject(merged[0]).getInt("f"));
        assertEquals(4,new JSONObject(merged[1]).getInt("f"));
        assertEquals(7,new JSONObject(merged[2]).getInt("f"));
        store.options.put("nativeCamera_view0","");
        store.options.put("nativeCamera_view1","34,22,1,0,0");
        store.options.put("nativeCamera_view2","12,broken");
        String[] restored = NativeCameraSettings.slots(new NativeDesktopStore(store.nativeSnapshot(),"",""));
        assertArrayEquals(new String[]{"","34,22,1,0,0",merged[2],"","",""},restored);
    }

    @Test public void prefersDesktopThenGlobalThenOriginalLocalStorage() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        store.active().config.remove("cameras");
        store.active().config.remove("camera");
        assertEquals(0,NativeCameraSettings.resolve(store).length());
        store.legacyKeys.put("h6_layout_cam_v1","{\"appCar\":{\"f\":0.8,\"r\":0.6,\"y\":0.3}}");
        assertEquals(.8,NativeCameraSettings.resolve(store).getDouble("f"),.001);
        JSONObject layout = new JSONObject().put("f",.5).put("r",.2).put("y",.4);
        store.options.put("layoutCameras",new JSONObject().put("appCar",layout));
        assertEquals(.5,NativeCameraSettings.resolve(store).getDouble("f"),.001);
        JSONObject modes = new JSONObject().put("appCar",new JSONObject().put("nativePose","broken"));
        store.active().set("cameras",modes);
        assertEquals(.5,NativeCameraSettings.resolve(store).getDouble("f"),.001);
        modes.put("triple",new JSONObject().put("f",1.5).put("r",.4).put("y",.4));
        assertEquals(1.5,NativeCameraSettings.resolve(store).getDouble("f"),.001);
        modes.put("appCar",new JSONObject().put("nativePose","45,30,1,0,0"));
        assertEquals("45,30,1,0,0",NativeCameraSettings.resolve(store).getString("nativePose"));
        NativeCameraSettings.resolve(store).remove("nativePose");
        assertTrue(modes.getJSONObject("appCar").has("nativePose"));
    }

    @Test public void startupValidatesTheSelectedCameraOnceAndRechecksAfterEdits() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        class Camera extends JSONObject {
            int reads;
            @Override public String optString(String key) {
                if ("nativePose".equals(key)) reads++;
                return super.optString(key);
            }
        }
        Camera camera = new Camera();
        camera.put("nativePose","45,30,1,0,0");
        JSONObject modes = new JSONObject().put("appCar",camera).put("triple",new JSONObject().put("preset","rear"));
        store.active().config.put("cameras",modes);
        JSONObject snapshot = NativeCameraSettings.resolve(store);
        assertEquals(1,camera.reads);
        assertNotSame(camera,snapshot);
        assertSame(camera,NativeCameraSettings.readOnly(store));
        assertEquals(snapshot.toString(),NativeCameraSettings.readOnly(store).toString());
        camera.put("nativePose","invalid");
        assertEquals("rear",NativeCameraSettings.readOnly(store).getString("preset"));
        assertEquals("45,30,1,0,0",snapshot.getString("nativePose"));
    }

    @Test public void savesAngleWithoutFreezingScreenCoordinatesOrFov() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        JSONObject camera = NativeCameraSettings.fromDisplayedFrame("74,15,1.5,-.1,0,35,.58,.5,7,0");
        assertNotNull(camera);
        assertEquals("74.0,15.0,1.5,-0.1,0.0",camera.getString("nativePose"));
        assertEquals(35,NativeCameraSettings.fov(store,camera),.001);
        store.options.put("camFov",22);
        assertEquals(22,NativeCameraSettings.fov(store,camera),.001);
        store.options.put("camFov",72);
        assertEquals(60,NativeCameraSettings.fov(store,camera),.001);
        assertNull(NativeCameraSettings.fromDisplayedFrame(null));
        assertNull(NativeCameraSettings.fromDisplayedFrame("0,NaN,1,0,0"));
    }

    @Test public void desktopSaveSurvivesReorderAndRestartWithoutAffectingOtherDesktops() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        String id = store.active().id;
        JSONObject camera = NativeCameraSettings.fromDisplayedFrame("32,15,1,0,0");
        store.active().set("cameras",new JSONObject().put("appCar",camera));
        assertTrue(store.add(true));
        NativeDesktopStore next = new NativeDesktopStore(store.nativeSnapshot(),"","");
        assertEquals(id,next.active().id);
        assertEquals(camera.toString(),NativeCameraSettings.resolve(next).toString());
        next.index = next.wrap(next.index+1);
        assertNotEquals(id,next.active().id);
        assertFalse(NativeCameraSettings.resolve(next).has("nativePose"));
    }

    @Test public void incompleteTripleKeepsAppCarAngleAndFilmOffsetAcrossRestart() throws Exception {
        JSONObject single = new JSONObject("{f:-0.4,r:0.42,y:0.22,px:-0.123,py:0.1168,viewShift:0.24}");
        JSONObject triple = new JSONObject().put("f",.3);
        JSONObject modes = new JSONObject().put("appCar",single).put("triple",triple);
        JSONObject desk = new JSONObject().put("shellMode","triple").put("cameras",modes);
        JSONObject root = new JSONObject().put("version",3).put("desktops",new org.json.JSONArray().put(desk));
        NativeDesktopStore imported = new NativeDesktopStore(root.toString(),"","");
        assertEquals(single.toString(),NativeCameraSettings.resolve(imported).toString());
        NativeDesktopStore restored = new NativeDesktopStore(imported.nativeSnapshot(),"","");
        assertEquals(single.toString(),NativeCameraSettings.resolve(restored).toString());
        triple.put("r",.7).put("y",.15);
        NativeDesktopStore complete = new NativeDesktopStore(root.toString(),"","");
        assertEquals(triple.toString(),NativeCameraSettings.resolve(complete).toString());
    }
}
