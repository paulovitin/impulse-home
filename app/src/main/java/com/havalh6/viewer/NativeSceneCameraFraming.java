package com.havalh6.viewer;

/** The distance and film shift used by imported WebView cameras. */
final class NativeSceneCameraFraming {
    private NativeSceneCameraFraming() {}

    static NativeSceneCameraPose proceduralHome(float gapFraction) {
        // The WebView backs away only when the widget-free gap is narrow.
        float gapScale = gapFraction >= .45f
                ? Math.max(.86f, Math.min(1.08f, .72f + Math.min(.62f, gapFraction)*.45f))
                : Math.min(2.4f, .9225f*.45f/Math.max(.1f, gapFraction));
        return NativeSceneCameraPose.fromLegacy(.66f*gapScale, .70f*gapScale, .30f*gapScale, 0, 0);
    }

    static double webDistance(double longestDimension, float fov, double radius) {
        double defaultHalfFov = Math.toRadians(15);
        double base = longestDimension * .6 * 1.28 / Math.sin(defaultHalfFov);
        return dollyDistance(base * radius,30,fov);
    }

    static double dollyDistance(double distance,float fromFov,float toFov) {
        if (fromFov == toFov) return distance;
        return distance * Math.tan(Math.toRadians(fromFov / 2)) / Math.tan(Math.toRadians(toFov / 2));
    }

    static NativeSceneCameraPose forLayout(NativeSceneCameraPose web, double longestDimension,
            float fov, float centerY, double nativeFitDistance) {
        if (web.webRadius == 0) return web;
        float zoom = (float) (nativeFitDistance / webDistance(longestDimension,fov,web.webRadius));
        // Legacy setViewOffset projected vertically from .5. The native band has its own center.
        float panY = .5f - NativeSceneCameraPose.WEB_RAIL_LIFT + web.panY - centerY;
        return new NativeSceneCameraPose(web.azimuth, web.elevation, zoom, web.panX, panY);
    }
}
