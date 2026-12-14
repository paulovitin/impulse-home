package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;

/** Per-desktop view, followed by the two layout defaults from the previous viewer. */
final class NativeCameraSettings {
    private NativeCameraSettings() {}

    private static final String DEFAULT_CAMERAS = "[{f:-0.4005,r:0.4161,y:0.2214,py:0.1168},"
            + "{f:-0.0159,r:0.601,y:0.1454,py:0.1168},{f:0.3631,r:0.4593,y:0.1994,py:0.1168}]";

    /** Settings override individual legacy slots. An explicit native deletion always wins. */
    static String[] slots(NativeDesktopStore store) {
        JSONArray settings = NativeDesktopStore.parseArray(store.options.optString("customCamViews",""));
        String defaults = store.options.has("customCamViews") ? "[]" : DEFAULT_CAMERAS;
        JSONArray legacy = NativeDesktopStore.parseArray(store.legacyKeys.optString("h6_custom_cam_v1",defaults));
        String[] slots = new String[6];
        for (int i=0;i<slots.length;i++) {
            String saved = store.options.optString("nativeCamera_view"+i,null);
            if (saved!=null && (saved.isEmpty() || NativeSceneCameraPose.decode(saved)!=null)) {
                slots[i] = saved;
                continue;
            }
            JSONObject pose = settings.optJSONObject(i);
            if (!legacyPose(pose)) pose = legacy.optJSONObject(i);
            slots[i] = legacyPose(pose) ? pose.toString() : "";
        }
        return slots;
    }

    static JSONObject resolve(NativeDesktopStore store) {
        JSONObject camera = readOnly(store);
        return camera.length()==0 ? camera : NativeDesktopStore.copy(camera);
    }

    /** Borrow the current configuration for immediate reads. Never retain or modify it. */
    static JSONObject readOnly(NativeDesktopStore store) {
        JSONObject config = store.active().config;
        JSONObject modes = config.optJSONObject("cameras");
        if (modes == null) modes = config;
        JSONObject camera = modes.optJSONObject("appCar");
        if (usable(camera)) return camera;
        camera = modes.optJSONObject("triple");
        if (usable(camera)) return camera;
        camera = config.optJSONObject("camera");
        if (usable(camera)) return camera;
        JSONObject layouts = store.options.optJSONObject("layoutCameras");
        camera = layouts == null ? null : layouts.optJSONObject("appCar");
        if (usable(camera)) return camera;
        camera = NativeDesktopStore.parse(store.legacyKeys.optString("h6_layout_cam_v1","")).optJSONObject("appCar");
        return usable(camera) ? camera : new JSONObject();
    }

    static boolean usable(JSONObject camera) {
        if (camera == null) return false;
        if (camera.has("nativePose")) return NativeSceneCameraPose.decode(camera.optString("nativePose")) != null;
        if (!camera.optString("preset","").isEmpty()) return true;
        return legacyPose(camera);
    }

    private static boolean legacyPose(JSONObject camera) {
        if (camera == null) return false;
        for (String key : new String[]{"f","r","y"}) {
            if (!(camera.opt(key) instanceof Number)) return false;
        }
        return NativeSceneCameraPose.fromLegacy(
                (float)(camera.optDouble("f")-camera.optDouble("tf",0)),
                (float)(camera.optDouble("r")-camera.optDouble("tr",0)),
                (float)(camera.optDouble("y")-camera.optDouble("ty",0)),0,0) != null;
    }

    /** The angle belongs to a desktop. The field of view is a global setting. */
    static float fov(NativeDesktopStore store,JSONObject camera) {
        double value = store.options.optDouble("camFov",camera.optDouble("fov",30));
        return Double.isFinite(value) ? (float)Math.max(15,Math.min(60,value)) : 30f;
    }

    static JSONObject fromDisplayedFrame(String encoded) {
        NativeSceneCameraPose displayed = NativeSceneCameraPose.decode(encoded);
        if (displayed == null) return null;
        // Screen coordinates and distance in metres belong only to the temporary startup image.
        NativeSceneCameraPose pose = new NativeSceneCameraPose(displayed.azimuth,displayed.elevation,
                displayed.zoom,displayed.panX,displayed.panY);
        JSONObject camera = new JSONObject();
        NativeDesktopStore.put(camera,"nativePose",pose.encode());
        if (displayed.hasFrame()) NativeDesktopStore.put(camera,"fov",displayed.frameFov);
        return camera;
    }
}
