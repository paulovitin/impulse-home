package com.havalh6.viewer;

/** Map the car's on-screen region to a downscaled texture and back into a preview. */
final class NativeDesktopThumbnail {
    final int left, top, right, bottom;
    final float relativeLeft, relativeTop, relativeRight, relativeBottom;

    private NativeDesktopThumbnail(int left, int top, int right, int bottom, int textureWidth, int textureHeight) {
        this.left = left;
        this.top = top;
        this.right = right;
        this.bottom = bottom;
        relativeLeft = left / (float) textureWidth;
        relativeTop = top / (float) textureHeight;
        relativeRight = right / (float) textureWidth;
        relativeBottom = bottom / (float) textureHeight;
    }

    static NativeDesktopThumbnail crop(int left, int top, int right, int bottom,
                                        int width, int height, int textureWidth, int textureHeight) {
        if (width <= 0 || height <= 0 || textureWidth <= 0 || textureHeight <= 0) return null;
        int l = scale(left, width, textureWidth, false);
        int t = scale(top, height, textureHeight, false);
        int r = scale(right, width, textureWidth, true);
        int b = scale(bottom, height, textureHeight, true);
        if (right <= left || bottom <= top || r <= l || b <= t) return null;
        return new NativeDesktopThumbnail(l, t, r, b, textureWidth, textureHeight);
    }

    private static int scale(int coordinate, int viewport, int texture, boolean end) {
        if (coordinate <= 0) return 0;
        if (coordinate >= viewport) return texture;
        long scaled = (long) coordinate * texture;
        return (int) ((scaled + (end ? viewport - 1 : 0)) / viewport);
    }
}
