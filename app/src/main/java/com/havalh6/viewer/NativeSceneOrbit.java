package com.havalh6.viewer;

/** Hit test the displayed camera on ACTION_DOWN, without projecting a box on every render. */
final class NativeSceneOrbit {
    private final double halfX, halfY, halfZ;

    NativeSceneOrbit(double length, double height, double width) {
        halfX = length * .5;
        halfY = height * .5;
        halfZ = width * .5;
    }

    boolean contains(NativeSceneCameraPose pose, int width, int height, float x, float y) {
        if (!pose.hasFrame() || width <= 0 || height <= 0) return false;
        double theta = Math.toRadians(pose.azimuth), phi = Math.toRadians(pose.elevation);
        double sin = Math.sin(theta), cos = Math.cos(theta);
        double up = Math.sin(phi), flat = Math.cos(phi);
        double focal = height / (2 * Math.tan(Math.toRadians(pose.frameFov) * .5));
        double left = Double.POSITIVE_INFINITY, right = Double.NEGATIVE_INFINITY;
        double top = Double.POSITIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;
        // Use the same camera basis and off-center projection as NativeSceneRenderer.
        for (int i = 0; i < 8; i++) {
            double dx = (i & 1) == 0 ? -halfX : halfX;
            double dy = (i & 2) == 0 ? -halfY : halfY;
            double dz = (i & 4) == 0 ? -halfZ : halfZ;
            double horizontal = cos * dx - sin * dz;
            double depth = pose.frameDistance + flat * horizontal - up * dy;
            // Orthographic frameDistance controls scale. It is not the physical
            // eye distance, which stays outside the body during a pinch.
            if (!pose.frameOrthographic && depth < .03) continue;
            double scale = focal / (pose.frameOrthographic ? pose.frameDistance : depth);
            double px = width * pose.frameX + scale * (sin * dx + cos * dz);
            double py = height * pose.frameY - scale * (up * horizontal + flat * dy);
            left = Math.min(left, px);
            right = Math.max(right, px);
            top = Math.min(top, py);
            bottom = Math.max(bottom, py);
        }
        if (left > right) return false;
        double radius = Math.max(140, Math.min(420, .56 * Math.hypot(right - left, bottom - top)));
        double deltaX = (left + right) * .5 - x;
        double deltaY = (top + bottom) * .5 - y;
        return deltaX * deltaX + deltaY * deltaY <= radius * radius;
    }
}
