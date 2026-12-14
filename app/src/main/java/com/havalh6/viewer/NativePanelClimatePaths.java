package com.havalh6.viewer;

import android.graphics.Path;

/** Filled outlines from the bundled climate artwork. */
final class NativePanelClimatePaths {
    static final Path FAN = fan();
    static final Path SEAT = seat();

    private NativePanelClimatePaths() {}

    // The fan is Material Design Icons 7.4.47 by Pictogrammers (Apache 2.0).
    private static Path fan() {
        Path path = new Path();
        path.addCircle(12f, 12f, 1f, Path.Direction.CCW);
        path.moveTo(12.5f, 2f);
        path.cubicTo(17f, 2f, 17.11f, 5.57f, 14.75f, 6.75f);
        path.cubicTo(13.76f, 7.24f, 13.32f, 8.29f, 13.13f, 9.22f);
        path.cubicTo(13.61f, 9.42f, 14.03f, 9.73f, 14.35f, 10.13f);
        path.cubicTo(18.05f, 8.13f, 22.03f, 8.92f, 22.03f, 12.5f);
        path.cubicTo(22.03f, 17f, 18.46f, 17.1f, 17.28f, 14.73f);
        path.cubicTo(16.78f, 13.74f, 15.72f, 13.3f, 14.79f, 13.11f);
        path.cubicTo(14.59f, 13.59f, 14.28f, 14f, 13.88f, 14.34f);
        path.cubicTo(15.87f, 18.03f, 15.08f, 22f, 11.5f, 22f);
        path.cubicTo(7f, 22f, 6.91f, 18.42f, 9.27f, 17.24f);
        path.cubicTo(10.25f, 16.75f, 10.69f, 15.71f, 10.89f, 14.79f);
        path.cubicTo(10.4f, 14.59f, 9.97f, 14.27f, 9.65f, 13.87f);
        path.cubicTo(5.96f, 15.85f, 2f, 15.07f, 2f, 11.5f);
        path.cubicTo(2f, 7f, 5.56f, 6.89f, 6.74f, 9.26f);
        path.cubicTo(7.24f, 10.25f, 8.29f, 10.68f, 9.22f, 10.87f);
        path.cubicTo(9.41f, 10.39f, 9.73f, 9.97f, 10.14f, 9.65f);
        path.cubicTo(8.15f, 5.96f, 8.94f, 2f, 12.5f, 2f);
        path.close();
        return path;
    }

    // The seat is the 33-point Impulse outline used in the original dashboard.
    private static Path seat() {
        Path path = new Path();
        path.moveTo(8.27f, 32.5f);
        path.cubicTo(8.27f, 32.5f, 15.979f, 32.5f, 19.25f, 32.5f);
        path.cubicTo(22.521f, 32.5f, 24.93f, 30.418f, 25.559f, 28.061f);
        path.cubicTo(27.58f, 20.47f, 29.536f, 13.05f, 31.633f, 3.995f);
        path.cubicTo(32.596f, -0.159f, 26.492f, -1.145f, 24.858f, 3.995f);
        path.cubicTo(23.224f, 9.135f, 17.848f, 21.751f, 17.848f, 21.751f);
        path.cubicTo(17.848f, 21.751f, 11.327f, 22.589f, 5.932f, 21.519f);
        path.cubicTo(1.668f, 20.671f, -0.259f, 25.14f, 2.662f, 29.462f);
        path.cubicTo(4.188f, 31.72f, 5.465f, 32.5f, 8.27f, 32.5f);
        path.close();
        path.moveTo(8.446f, 11.612f);
        path.lineTo(7.653f, 10.083f);
        path.cubicTo(7.557f, 9.899f, 7.403f, 9.6f, 7.307f, 9.416f);
        path.lineTo(6.514f, 7.888f);
        path.cubicTo(6.418f, 7.704f, 6.262f, 7.704f, 6.168f, 7.888f);
        path.lineTo(5.375f, 9.416f);
        path.cubicTo(5.28f, 9.6f, 5.125f, 9.899f, 5.03f, 10.083f);
        path.lineTo(4.237f, 11.612f);
        path.cubicTo(4.141f, 11.796f, 4.233f, 11.944f, 4.438f, 11.944f);
        path.lineTo(5.641f, 11.944f);
        path.cubicTo(5.537f, 12.839f, 5.299f, 13.84f, 4.87f, 14.257f);
        path.cubicTo(3.313f, 15.769f, 3.313f, 17.294f, 3.313f, 19.603f);
        path.lineTo(3.313f, 19.766f);
        path.lineTo(4.815f, 19.766f);
        path.lineTo(4.815f, 19.603f);
        path.cubicTo(4.813f, 17.406f, 4.813f, 16.404f, 5.915f, 15.334f);
        path.cubicTo(6.757f, 14.518f, 7.048f, 12.974f, 7.151f, 11.944f);
        path.lineTo(8.243f, 11.944f);
        path.cubicTo(8.45f, 11.944f, 8.54f, 11.796f, 8.446f, 11.612f);
        path.close();
        path.moveTo(14.137f, 11.612f);
        path.lineTo(13.344f, 10.083f);
        path.cubicTo(13.248f, 9.899f, 13.092f, 9.6f, 12.996f, 9.416f);
        path.lineTo(12.205f, 7.888f);
        path.cubicTo(12.109f, 7.704f, 11.953f, 7.704f, 11.859f, 7.888f);
        path.lineTo(11.066f, 9.416f);
        path.cubicTo(10.97f, 9.6f, 10.814f, 9.899f, 10.72f, 10.083f);
        path.lineTo(9.927f, 11.612f);
        path.cubicTo(9.831f, 11.796f, 9.921f, 11.944f, 10.128f, 11.944f);
        path.lineTo(11.329f, 11.944f);
        path.cubicTo(11.225f, 12.839f, 10.987f, 13.84f, 10.559f, 14.257f);
        path.cubicTo(9f, 15.769f, 9.002f, 17.294f, 9.002f, 19.603f);
        path.lineTo(9.002f, 19.766f);
        path.lineTo(10.502f, 19.766f);
        path.lineTo(10.502f, 19.603f);
        path.cubicTo(10.502f, 17.406f, 10.502f, 16.404f, 11.604f, 15.334f);
        path.cubicTo(12.446f, 14.518f, 12.737f, 12.974f, 12.84f, 11.944f);
        path.lineTo(13.932f, 11.944f);
        path.cubicTo(14.141f, 11.944f, 14.231f, 11.796f, 14.137f, 11.612f);
        path.close();
        path.moveTo(19.827f, 11.612f);
        path.lineTo(19.034f, 10.083f);
        path.cubicTo(18.938f, 9.899f, 18.784f, 9.6f, 18.688f, 9.416f);
        path.lineTo(17.895f, 7.888f);
        path.cubicTo(17.801f, 7.704f, 17.645f, 7.704f, 17.549f, 7.888f);
        path.lineTo(16.756f, 9.416f);
        path.cubicTo(16.66f, 9.6f, 16.506f, 9.899f, 16.41f, 10.083f);
        path.lineTo(15.617f, 11.612f);
        path.cubicTo(15.523f, 11.796f, 15.613f, 11.944f, 15.82f, 11.944f);
        path.lineTo(17.021f, 11.944f);
        path.cubicTo(16.917f, 12.839f, 16.679f, 13.84f, 16.25f, 14.257f);
        path.cubicTo(14.693f, 15.769f, 14.693f, 17.294f, 14.695f, 19.603f);
        path.lineTo(14.695f, 19.766f);
        path.lineTo(16.195f, 19.766f);
        path.lineTo(16.195f, 19.603f);
        path.cubicTo(16.195f, 17.406f, 16.195f, 16.404f, 17.295f, 15.334f);
        path.cubicTo(18.137f, 14.518f, 18.43f, 12.974f, 18.531f, 11.944f);
        path.lineTo(19.625f, 11.944f);
        path.cubicTo(19.831f, 11.944f, 19.922f, 11.796f, 19.827f, 11.612f);
        path.close();
        return path;
    }
}
