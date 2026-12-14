package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

public final class NativeSceneView extends FrameLayout implements TextureView.SurfaceTextureListener {
    private static final int[] HOTSPOT_PANELS = NativeSceneRenderer.HOTSPOT_PANELS;
    private static final int HOTSPOT_STRIDE = NativeSceneRenderer.HOTSPOT_STRIDE;
    private static final long HOTSPOT_SHOW_MS = 180;
    private static final long HOTSPOT_HIDE_MS = 350;
    private static final long HOTSPOT_PULSE_MS = 1440;
    private static final long HOTSPOT_PULSE_PERIOD_MS = 2400;
    private final HandlerThread renderThread = new HandlerThread("Impulse renderer");
    private final Handler renderHandler;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final NativeSceneRenderer renderer;
    private final TextureView texture;
    private final NativeSceneXray xrayTransition;
    private boolean xray, enginePressed;
    private final Paint marker = new Paint(Paint.ANTI_ALIAS_FLAG);
    // NativeHome places these controls above the color effects, like the original DOM controls.
    final View markers = new View(getContext()) {
        @Override protected void onDraw(Canvas canvas) {
            drawMarkers(canvas);
        }
    };
    private final Paint tonePaint = new Paint();
    private final Runnable hideHotspots = () -> showHotspots(false);
    private final Runnable hideHotspotControls = () -> setHotspotControlsVisible(false);
    private boolean pulseScheduled;
    private final Runnable nextPulse = () -> {
        pulseScheduled = false;
        markers.invalidate();
    };
    private final Runnable checkRestoredTexture = this::checkRestoredTexture;
    private final Runnable checkDesktopTexture = this::checkDesktopTexture;
    // Use the same snapshot for drawing, hit testing and menu placement. The
    // renderer can project another pose before the UI draws the next marker layer.
    private final float[] hotspotPoints = new float[HOTSPOT_PANELS.length * HOTSPOT_STRIDE];
    private final float[] displayedPose = new float[NativeSceneCameraPose.FRAME_VALUES];
    private final float touchSlop;
    private final float hotspotRadius;
    private final float hotspotTouchRadius;
    private Runnable onModelReady;
    private int modelRequest;
    private Consumer<String> onModelError;
    private Consumer<Integer> onHotspotOpen;
    private Runnable onHotspotControlsChanged;
    private Consumer<PointF> lensTap;
    private Runnable onRestoredFrame;
    private Runnable onDesktopFrame;
    private int desktopFlight;
    private int nextDesktopFlight;
    private volatile String encodedDisplayedPose;
    private long displayedTimestamp;
    private int displayedRestoreRequest;
    private int restoreRequest;
    private int nextRestoreRequest;
    private int postedRestoreRequest;
    private boolean restoreLayerHidden;
    private long firstRestoreUpdate, lastRestoreUpdate;
    private boolean groundWarmupRequested;
    private boolean toneGradeActive;
    private boolean released;
    private boolean sceneVisible = true;
    private boolean resumed;
    private boolean automaticOrbit;
    private Runnable stopWindowObserver;
    private boolean hotspotsVisible;
    private boolean hotspotControlsVisible;
    private long hotspotsTransitionAt;
    private boolean touchMoved;
    private boolean hotspotsAtPress;
    private int hotspotGesture;
    private boolean bodyTapPending;
    private int pointerCount;
    private float lastX;
    private float lastY;
    private float lastSpan;
    private float downX;
    private float downY;

    public NativeSceneView(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        float density = getResources().getDisplayMetrics().density;
        xrayTransition = new NativeSceneXray(density);
        hotspotRadius = 11f * density;
        hotspotTouchRadius = 42f * density;
        Arrays.fill(hotspotPoints, -1f);
        renderThread.start();
        renderHandler = new Handler(renderThread.getLooper());
        renderer = new NativeSceneRenderer(context.getApplicationContext(), renderHandler,
                mainHandler, this::modelFailed, markers::postInvalidateOnAnimation);
        markers.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        texture = new TextureView(context);
        texture.setOpaque(false);
        texture.setSurfaceTextureListener(this);
        addView(texture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        setContentDescription("Visualização do veículo");
        setFocusable(true);
    }

    private void submit(Consumer<NativeSceneRenderer> operation) {
        if (!released) renderHandler.post(() -> operation.accept(renderer));
    }

    public void onResume() {
        if (!resumed && desktopFlight != 0) postOnAnimation(checkDesktopTexture);
        resumed = true;
        updateRunning();
    }

    public void onPause() {
        resumed = false;
        pointerCount = 0;
        touchMoved = true;
        setEnginePressed(false);
        if (desktopFlight != 0) removeCallbacks(checkDesktopTexture);
        xrayTransition.clear();
        showHotspots(false);
        updateRunning();
    }

    public void release() {
        if (released) return;
        stopObservingWindow();
        xrayTransition.clear();
        released = true;
        onRestoredFrame = null;
        motionReadout = null;
        removeCallbacks(checkRestoredTexture);
        removeCallbacks(checkDesktopTexture);
        onDesktopFrame = null;
        mainHandler.removeCallbacks(hideHotspots);
        mainHandler.removeCallbacks(hideHotspotControls);
        mainHandler.removeCallbacks(nextPulse);
        renderHandler.post(() -> {
            renderer.release();
            renderThread.quitSafely();
        });
    }

    public void setSceneVisible(boolean visible) {
        if (sceneVisible == visible) return;
        sceneVisible = visible;
        if (!visible) {
            xrayTransition.clear();
            showHotspots(false);
        }
        texture.setVisibility(visible ? VISIBLE : INVISIBLE);
        markers.setVisibility(visible ? VISIBLE : INVISIBLE);
        updateRunning();
    }

    private void updateRunning() {
        boolean running = sceneRunning();
        // captureFrame may have latched a newer texture. Keep the timestamp
        // paired with its pixels instead of sampling the surface again.
        long pausedTimestamp = !resumed && sceneVisible && !restoreLayerHidden ? displayedTimestamp : 0;
        submit(value -> value.setRunning(running, pausedTimestamp));
        observeWindow();
    }

    private boolean sceneRunning() {
        return resumed && sceneVisible && getWindowVisibility() == VISIBLE;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        observeWindow();
    }

    @Override protected void onDetachedFromWindow() {
        stopObservingWindow();
        super.onDetachedFromWindow();
    }

    private void observeWindow() {
        if (android.os.Build.VERSION.SDK_INT >= 26 && automaticOrbit && xray && sceneRunning()
                && !released && isAttachedToWindow() && getContext() instanceof android.app.Activity) {
            if (stopWindowObserver == null)
                stopWindowObserver = WindowObserver.start((android.app.Activity)getContext(), renderHandler, renderer);
        } else stopObservingWindow();
    }

    private void stopObservingWindow() {
        if (stopWindowObserver != null) {
            stopWindowObserver.run();
            stopWindowObserver = null;
        }
    }

    @androidx.annotation.RequiresApi(26)
    private static final class WindowObserver {
        static Runnable start(android.app.Activity activity, Handler handler, NativeSceneRenderer renderer) {
            android.view.Window window = activity.getWindow();
            float hz = activity.getWindowManager().getDefaultDisplay().getRefreshRate();
            if (!(hz > 0) || !Float.isFinite(hz)) return null;
            NativeFramePacing pacing = new NativeFramePacing((long)(1e9 / hz));
            android.view.Window.OnFrameMetricsAvailableListener listener = (w, frame, lost) ->
                    pacing.sample(frame.getMetric(android.view.FrameMetrics.INTENDED_VSYNC_TIMESTAMP),
                            frame.getMetric(android.view.FrameMetrics.TOTAL_DURATION),
                            frame.getMetric(android.view.FrameMetrics.SWAP_BUFFERS_DURATION),lost);
            window.addOnFrameMetricsAvailableListener(listener,handler);
            handler.post(() -> renderer.windowPacing = pacing);
            return () -> {
                window.removeOnFrameMetricsAvailableListener(listener);
                handler.post(() -> renderer.windowPacing = null);
            };
        }
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (renderer != null) updateRunning();
    }

    void prepareBody(String trim) {
        submit(value -> value.prepareBody(NativeSceneState.trim(trim)));
    }

    private void modelFailed(String message) {
        if (released) return;
        cancelRestore();
        if (onModelError != null) onModelError.accept(message);
    }

    public void loadModel(String trim) {
        xrayTransition.reset();
        // A completion can already be queued on the UI thread when the user
        // selects another trim. Only the latest request may commit that choice.
        int request = ++modelRequest;
        submit(value -> value.loadModel(NativeSceneState.trim(trim), message -> {
            if (released || request != modelRequest) return;
            if (message != null) modelFailed(message);
            else {
                // The new trim can be persisted before its first buffer reaches TextureView.
                // Drop the outgoing timestamps and the pose cached outside the frame history.
                renderer.presentedFrames.reset();
                clearDisplayedPose();
                if (onModelReady != null) onModelReady.run();
            }
        }));
    }

    String activeCameraPreset() { return renderer.activeCameraPreset(); }

    public void setWheel(String wheel) {
        submit(value -> value.setWheel(wheel));
    }

    void selectCatalogWheel(String wheel, Consumer<NativeSceneRenderer.AssetLoad> completion) {
        if (released) mainHandler.post(() -> completion.accept(NativeSceneRenderer.AssetLoad.SUPERSEDED));
        else submit(value -> value.setWheel(wheel, completion));
    }

    public void setCustomWheel(Uri uri) {
        setCustomWheel(uri, null);
    }

    void setCustomWheel(Uri uri, Consumer<NativeSceneRenderer.AssetLoad> result) {
        if (uri != null) submit(value -> value.setCustomWheel(uri.toString(),
                () -> getContext().getContentResolver().openInputStream(uri), result));
    }

    public void setWheelSizeInches(float size) {
        submit(value -> value.setWheelSizeInches(size));
    }

    public void setWheelPaint(int color) {
        submit(value -> value.setWheelPaint(color));
    }

    public void clearWheelPaint() {
        submit(NativeSceneRenderer::clearWheelPaint);
    }

    public void setWheelFinish(float metalness, float roughness) {
        submit(value -> value.setWheelFinish(metalness, roughness));
    }

    public void setBrakePaint(int color) {
        submit(value -> value.setBrakePaint(color));
    }

    float fittedWheelDepth() { return renderer.fittedWheelDepth(); }

    // Instrumentation changes only the bore. Keep the rim, brakes and camera
    // still so any pixel differences come from the tyre geometry.
    int checkTyreMorph(float inches) {
        if (released) return -1;
        FutureTask<Integer> task = new FutureTask<>(() -> renderer.checkTyreMorph(inches));
        if (!renderHandler.post(task)) return -1;
        try {
            return task.get(2, TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException failure) {
            throw new IllegalStateException("Could not isolate tyre geometry", failure);
        } finally {
            task.cancel(false);
        }
        return -1;
    }

    public void setWheelDepthOffset(float meters) {
        submit(value -> value.setWheelDepthOffset(meters));
    }

    public void setPerfMode(String mode) {
        submit(value -> value.setPerfMode(mode));
    }

    public void setOrbit(boolean enabled) {
        setOrbit(enabled, false);
    }

    public void setOrbit(boolean enabled, boolean welcome) {
        automaticOrbit = enabled && !welcome;
        submit(value -> value.setOrbit(enabled, welcome));
        observeWindow();
    }

    public void setXray(boolean enabled) {
        if (xray == enabled || released) return;
        xray = enabled;
        markers.invalidate();
        xrayTransition.clear();
        if (sceneVisible && resumed && displayedTimestamp != 0 && !restoreLayerHidden && isShown()) {
            SurfaceTexture surface = texture.getSurfaceTexture();
            if (surface != null && !renderer.presentedFrames.displays(surface.getTimestamp(),enabled)) {
                // The incoming layer has not been requested yet. Any currently displayed
                // pixels belong to the outgoing view, even if the camera is still moving.
                xrayTransition.begin(enabled, () -> captureBitmap(Integer.MAX_VALUE,false), tonePaint.getColorFilter());
                postInvalidateOnAnimation();
            }
        }
        submit(value -> value.setXray(enabled));
        observeWindow();
    }

    void setEngineGlyph(java.util.function.Supplier<android.graphics.drawable.Drawable> source) {
        xrayTransition.setGlyph(source);
    }

    boolean xrayFading() { return xrayTransition.fading(); }
    boolean xrayChanging() { return xrayTransition.active(); }

    boolean displaysXray() {
        if (released || restoreLayerHidden || !sceneVisible) return false;
        SurfaceTexture surface = texture.getSurfaceTexture();
        return surface != null && renderer.presentedFrames.displays(surface.getTimestamp(), true);
    }

    public void setNight(boolean enabled) {
        submit(value -> value.setNight(enabled));
    }

    public void setNightKeepDayLighting(boolean enabled) {
        submit(value -> value.setKeepDayLighting(enabled));
    }

    public void setExposure(float exposure) {
        submit(value -> value.setExposure(exposure));
    }

    public void setToneGrade(float gain, float lift) {
        if (released || !Float.isFinite(gain) || !Float.isFinite(lift)) return;
        if (gain == 1f && lift == 0f) {
            toneGradeActive = false;
            tonePaint.setColorFilter(null);
            updateLayerPaint();
            return;
        }
        toneGradeActive = true;
        float bias = -lift * 255f * gain;
        tonePaint.setColorFilter(new ColorMatrixColorFilter(new float[] {
                gain, 0, 0, 0, bias,
                0, gain, 0, 0, bias,
                0, 0, gain, 0, bias,
                0, 0, 0, 1, 0
        }));
        updateLayerPaint();
    }

    android.graphics.ColorFilter toneFilter() { return tonePaint.getColorFilter(); }

    private void updateLayerPaint() {
        tonePaint.setAlpha(restoreLayerHidden ? 0 : 255);
        texture.setLayerPaint(toneGradeActive || restoreLayerHidden ? tonePaint : null);
    }

    public void setLightIntensity(float intensity) {
        submit(value -> value.setLightIntensity(intensity));
    }

    public void setPowerPreview(boolean enabled) {
        submit(value -> value.setPowerPreview(enabled));
    }

    private Runnable motionReadout;

    void observeMotion(Runnable readout) { motionReadout = readout; }
    void stopObservingMotion(Runnable readout) {
        if (motionReadout == readout) motionReadout = null;
    }

    float motionSpeedKmh() { return renderer.motionSpeedKmh(); }
    int automaticLamps() { return renderer.automaticLamps(); }
    int steeringTenths() { return renderer.steeringTenths(); }
    NativeSceneState.OpeningTargets openingTargets() { return renderer.openingTargets(); }

    public void setSpeedKmh(float speed) {
        submit(value -> value.setSpeed(speed));
    }

    public void setSteeringDegrees(float degrees) {
        submit(value -> value.setSteering(degrees));
    }

    public void setPaint(int color) {
        submit(value -> value.setPaint(color));
    }

    public void setPaintFinish(float metalness, float roughness) {
        submit(value -> value.setPaintFinish(metalness, roughness));
    }

    public void setPlate(String text, boolean visible) {
        String plate = NativeSceneState.plate(text);
        submit(value -> value.setPlate(plate, visible));
    }

    public void setWindowTint(float percent) {
        submit(value -> value.setWindowTint(percent));
    }

    public void setRideHeightMm(float mm) {
        submit(value -> value.setRideHeightMm(mm));
    }

    public void setCameraFov(float degrees) {
        submit(value -> value.setCameraFov(degrees));
    }

    public void setOrthographic(boolean enabled) {
        submit(value -> value.setOrthographic(enabled));
    }

    public void setEventCamera(boolean enabled) {
        submit(value -> value.setEventCamera(enabled));
    }

    public void setCameraCycle(boolean enabled) {
        submit(value -> value.setCameraCycle(enabled));
    }

    void saveDesktopCamera(String encoded) {
        submit(value -> value.saveDesktopCamera(encoded));
    }

    public void setCameraSlot(String slot, String encoded) {
        submit(value -> value.setCameraSlot(slot, encoded));
    }

    public void setCenterOffset(float normalizedX, float normalizedY) {
        submit(value -> value.setCenterOffset(normalizedX, normalizedY));
    }

    void setCenterOffset(float normalizedX, float normalizedY, float gap) {
        submit(value -> value.setCenterOffset(normalizedX, normalizedY, gap));
    }

    public void setVehicleSignal(String key, String value) {
        NativeSceneState.Signal signal = NativeSceneState.Signal.forKey(key);
        if (signal != null) submit(scene -> scene.setVehicleSignal(signal, value));
    }

    public void setOpening(int panel, float fraction) {
        submit(value -> value.setOpening(panel, fraction));
    }

    public void setOpeningFromSlider(int panel, float fraction) {
        submit(value -> value.setOpeningFromSlider(panel, fraction));
    }

    void resetVehicleSession() {
        // Serialize the boundary with any queued echoes and the next snapshot.
        submit(NativeSceneRenderer::resetVehicleSession);
    }

    void beginRoofGesture(int panel) {
        submit(value -> value.beginRoofGesture(panel));
    }

    public void setOpeningFromCommand(int panel, float fraction) {
        setOpeningFromCommand(panel, fraction, false);
    }

    public void setOpeningFromCommand(int panel, float fraction, boolean manual) {
        submit(value -> value.setOpeningFromCommand(panel, fraction, manual));
    }

    public void setLight(String light, boolean enabled) {
        submit(value -> value.setLight(light, enabled));
    }

    void setLampStreakEnabledForTest(boolean enabled) {
        submit(value -> value.setLampStreakEnabledForTest(enabled));
    }

    void captureGlowPass(Consumer<Bitmap> callback) {
        if (released) callback.accept(null);
        else submit(value -> value.captureGlowPass(callback));
    }

    public void setGroundShadow(JSONObject options) {
        NativeSceneGroundShadow shadow = NativeSceneGroundShadow.decode(options);
        submit(scene -> scene.setGroundShadow(shadow));
    }

    public void setEnvironment(String name) {
        submit(value -> value.setEnvironment(name));
    }

    public void setCustomHdri(Uri uri) {
        setCustomHdri(uri, null);
    }

    void setCustomHdri(Uri uri, Consumer<NativeSceneRenderer.AssetLoad> result) {
        if (uri != null) submit(value -> value.setCustomHdri(uri.toString(),
                () -> getContext().getContentResolver().openInputStream(uri), result));
    }

    public void setOnModelReady(Runnable callback) {
        onModelReady = callback;
    }

    public void setOnModelError(Consumer<String> callback) {
        onModelError = callback;
    }

    public void setOnHotspotOpen(Consumer<Integer> callback) {
        onHotspotOpen = callback;
    }

    void setOnHotspotControlsChanged(Runnable callback) {
        onHotspotControlsChanged = callback;
    }

    boolean hotspotControlsVisible() { return hotspotControlsVisible; }

    private void setHotspotControlsVisible(boolean visible) {
        if (hotspotControlsVisible == visible) return;
        hotspotControlsVisible = visible;
        if (onHotspotControlsChanged != null) onHotspotControlsChanged.run();
    }

    boolean hotspotsVisible() { return hotspotsVisible; }
    boolean bodyTapPending() { return bodyTapPending; }

    public void showHotspots(boolean show) {
        showHotspots(show, false);
    }

    private void showHotspots(boolean show, boolean deferHide) {
        if (released) return;
        hotspotGesture++;
        bodyTapPending = false;
        if (hotspotsVisible != show) {
            hotspotsVisible = show;
            if (show) Arrays.fill(hotspotPoints, -1f);
            hotspotsTransitionAt = SystemClock.uptimeMillis();
            submit(value -> value.setHotspots(show));
            markers.invalidate();
            // Keep the camera shortcut until the marker fade has finished. A new tap
            // during the fade cancels the pending hide without flashing the shortcut.
            mainHandler.removeCallbacks(hideHotspotControls);
            if (show) setHotspotControlsVisible(true);
            else mainHandler.postDelayed(hideHotspotControls, HOTSPOT_HIDE_MS);
        }
        if (!show && (!resumed || !sceneVisible)) {
            mainHandler.removeCallbacks(hideHotspotControls);
            setHotspotControlsVisible(false);
        }
        mainHandler.removeCallbacks(hideHotspots);
        if (!show && pulseScheduled) {
            mainHandler.removeCallbacks(nextPulse);
            pulseScheduled = false;
        }
        if (show && !deferHide) mainHandler.postDelayed(hideHotspots, 10_000);
    }

    private boolean markerVisible(int point) {
        // The open flag is -1 for an absent projection. Negative x/y are valid.
        if (hotspotPoints[point + 2] < 0) return false;
        float x = hotspotPoints[point], y = hotspotPoints[point + 1];
        float radius = HOTSPOT_PANELS[point / HOTSPOT_STRIDE] == NativeSceneState.XRAY
                ? hotspotRadius * 17 / 11 : hotspotRadius;
        float dx = Math.max(0, Math.max(-x, x - getWidth()));
        float dy = Math.max(0, Math.max(-y, y - getHeight()));
        return dx*dx + dy*dy < radius*radius;
    }

    boolean hotspotPosition(int panel, PointF out) {
        if (!hotspotsVisible || !sceneVisible || released || out == null) return false;
        for (int i = 0; i < HOTSPOT_PANELS.length; i++) {
            if (HOTSPOT_PANELS[i] != panel) continue;
            int point = i * HOTSPOT_STRIDE;
            if (!markerVisible(point)) return false;
            out.set(hotspotPoints[point], hotspotPoints[point + 1]);
            return true;
        }
        return false;
    }

    public void playIntro() {
        playIntro(null);
    }

    public void playIntro(String targetSlot) {
        playIntro(targetSlot, false);
    }

    public void playIntro(String targetSlot, boolean skipped) {
        submit(value -> value.playIntro(targetSlot, skipped));
    }

    public void resetCamera() {
        setCameraPreset("home");
    }

    public void setCameraPreset(String preset) {
        submit(value -> value.setCameraPreset(preset));
    }

    void holdDesktopCamera() {
        clearDesktopFlight();
        submit(NativeSceneRenderer::holdDesktopCamera);
    }

    void flyDesktopCamera(String preset, Runnable firstDisplayed) {
        if (released) return;
        int request = ++nextDesktopFlight;
        desktopFlight = request;
        onDesktopFrame = firstDisplayed;
        submit(value -> value.flyDesktopCamera(preset, request));
        postOnAnimation(checkDesktopTexture);
    }

    void finishDesktopCamera() {
        clearDesktopFlight();
        submit(NativeSceneRenderer::finishDesktopCamera);
    }

    boolean desktopCameraFlying() { return desktopFlight != 0; }

    private void clearDesktopFlight() {
        desktopFlight = 0;
        onDesktopFrame = null;
        removeCallbacks(checkDesktopTexture);
    }

    private void checkDesktopTexture() {
        int request = desktopFlight;
        if (released || request == 0) return;
        SurfaceTexture surface = texture.getSurfaceTexture();
        long timestamp = surface == null ? 0 : surface.getTimestamp();
        if (!renderer.presentedFrames.completesDesktopFlight(timestamp, request)
                || !rememberDisplayedFrame(timestamp, false)) {
            postOnAnimation(checkDesktopTexture);
            return;
        }
        Runnable callback = onDesktopFrame;
        clearDesktopFlight();
        // Keep the final pose until the caller has copied any outgoing layer.
        try {
            if (callback != null) callback.run();
        } finally {
            if (desktopFlight == 0) submit(NativeSceneRenderer::finishDesktopCamera);
        }
    }

    public static boolean isValidPose(String pose) {
        return NativeSceneCameraPose.decode(pose) != null;
    }

    public void restorePose(String encoded, Runnable firstDisplayed) {
        restoreFrame(NativeSceneCameraPose.decode(encoded), firstDisplayed);
    }

    void restoreFrame(NativeSceneCameraPose pose, Runnable firstDisplayed) {
        if (released) return;
        int request = ++nextRestoreRequest;
        restoreRequest = request;
        firstRestoreUpdate = lastRestoreUpdate = 0;
        onRestoredFrame = firstDisplayed;
        restoreLayerHidden = pose != null && firstDisplayed != null;
        updateLayerPaint();
        submit(value -> value.restorePose(pose, request));
    }

    void cancelRestore() {
        if (restoreRequest == 0) return;
        int request = restoreRequest;
        restoreRequest = 0;
        removeCallbacks(checkRestoredTexture);
        onRestoredFrame = null;
        restoreLayerHidden = false;
        updateLayerPaint();
        submit(value -> value.restoreDisplayed(request));
    }

    public Bitmap captureFrame() {
        return captureBitmap(Integer.MAX_VALUE,true);
    }

    public Bitmap captureThumbnail(int maxWidth) {
        return maxWidth > 0 && sceneVisible && isShown() && !renderer.cameraMoving ? captureBitmap(maxWidth,true) : null;
    }

    public void requestCameraThumbnail(String slot, Consumer<Bitmap> onReady) {
        if (onReady == null) return;
        if (released) {
            mainHandler.post(() -> onReady.accept(null));
            return;
        }
        submit(renderer -> renderer.requestCameraThumbnail(slot, onReady));
    }

    private Bitmap captureBitmap(int maxWidth,boolean requirePose) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            throw new IllegalStateException("Capture must run on the UI thread");
        }
        SurfaceTexture surface = texture.getSurfaceTexture();
        int width = texture.getWidth();
        int height = texture.getHeight();
        if (released || restoreLayerHidden || surface == null || width <= 0 || height <= 0) return null;
        Bitmap bitmap = null;
        boolean captured = false;
        try {
            if (surface.getTimestamp() <= 0) return null;
            int targetWidth = Math.min(width, maxWidth);
            int targetHeight = Math.max(1, (int) Math.round((double) height * targetWidth / width));
            bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888);
            // getBitmap can latch a new buffer. Only pair its pixels with a stable matching timestamp.
            for (int attempt = 0; attempt < 2; attempt++) {
                long before = surface.getTimestamp();
                if (texture.getBitmap(bitmap) == null) return null;
                long after = surface.getTimestamp();
                if (requirePose && before != after) continue;
                if (requirePose && !rememberDisplayedFrame(after, false)) return null;
                captured = true;
                return bitmap;
            }
            return null;
        } catch (OutOfMemoryError | IllegalStateException unavailable) {
            return null;
        } finally {
            if (!captured && bitmap != null) bitmap.recycle();
        }
    }

    Boolean orbitHit(float x, float y) {
        NativeSceneOrbit bounds = renderer.orbitBounds;
        if (bounds == null || released || !sceneVisible) return null;
        SurfaceTexture surface = texture.getSurfaceTexture();
        if (surface != null) rememberDisplayedFrame(surface.getTimestamp(), false);
        synchronized (displayedPose) {
            if (displayedTimestamp == 0) return null;
            NativeSceneCameraPose pose = NativeSceneCameraPose.fromFrame(displayedPose);
            return pose == null ? null : bounds.contains(pose, getWidth(), getHeight(), x, y);
        }
    }

    /** Read on demand. On API 28 the final latch can follow the last update callback. */
    String displayedFramePose() {
        if (released || restoreLayerHidden || !sceneVisible) return null;
        SurfaceTexture surface = texture.getSurfaceTexture();
        return surface != null && rememberDisplayedFrame(surface.getTimestamp(), false)
                ? lastFramePose() : null;
    }

    /** Paired with captureFrame's pixels. Do not resample the surface here. */
    public String lastFramePose() {
        String cached = encodedDisplayedPose;
        if (cached != null) return cached;
        synchronized (displayedPose) {
            if (displayedTimestamp == 0) return null;
            if (encodedDisplayedPose == null) {
                NativeSceneCameraPose pose = NativeSceneCameraPose.fromFrame(displayedPose);
                if (pose != null) encodedDisplayedPose = pose.encode();
            }
            return encodedDisplayedPose;
        }
    }

    private boolean rememberDisplayedFrame(long timestamp, boolean finishRestore) {
        int request;
        synchronized (displayedPose) {
            if (timestamp <= 0) return false;
            if (timestamp == displayedTimestamp) {
                request = displayedRestoreRequest;
            } else {
                request = renderer.presentedFrames.copyPose(timestamp, displayedPose);
                if (request < 0) return false;
                displayedTimestamp = timestamp;
                displayedRestoreRequest = request;
                encodedDisplayedPose = null;
            }
        }
        if (finishRestore && !groundWarmupRequested) {
            groundWarmupRequested = true;
            submit(NativeSceneRenderer::prepareGroundMaterial);
        }
        if (finishRestore && request != 0 && request == restoreRequest && postedRestoreRequest != request) {
            postedRestoreRequest = request;
            if (restoreLayerHidden) {
                // Presentation timestamps come from System.nanoTime() just before endFrame.
                // An earlier update can still refer to the outgoing buffer on API 28.
                long matched = System.nanoTime();
                android.util.Log.i("H6Native","Restore transfer us "
                        + (firstRestoreUpdate - timestamp) / 1000 + " "
                        + (lastRestoreUpdate - timestamp) / 1000 + " " + (matched - timestamp) / 1000);
            }
            // Wait until TextureView's draw has finished before replacing the preview sibling.
            mainHandler.post(() -> finishRestore(request));
        }
        return true;
    }

    private void clearDisplayedPose() {
        synchronized (displayedPose) {
            displayedTimestamp = 0;
            displayedRestoreRequest = 0;
            encodedDisplayedPose = null;
        }
    }

    private void finishRestore(int request) {
        if (released || restoreRequest != request) return;
        // The UI may have paused or discarded the matched surface between
        // TextureView traversal and this post. Keep the preview until a live
        // texture matches again. Both resume and attach request a new frame.
        if (!sceneRunning() || displayedRestoreRequest != request) {
            postedRestoreRequest = 0;
            return;
        }
        Runnable callback = onRestoredFrame;
        cancelRestore();
        if (callback != null) callback.run();
    }

    public long getRenderedFrameCount() {
        return renderer.renderedFrameCount;
    }

    public long getLastFrameNanos() {
        return renderer.lastFrameNanos;
    }

    public long getLastFrameSubmitNanos() {
        return renderer.lastFrameSubmitNanos;
    }

    /** Instrumentation only. Borrowed arrays are valid during the render-thread callback. */
    interface MotionProbe {
        void accept(float[] pose, float[] opening, double eyeDistance);
    }

    void setMotionProbe(MotionProbe probe) {
        submit(renderer -> renderer.motionProbe = probe);
    }

    public void beginMeasurement() {
        renderer.measurements.begin(System.nanoTime());
    }

    public JSONObject endMeasurement() {
        return renderer.measurements.end(System.nanoTime());
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
        clearDisplayedPose();
        surface.setDefaultBufferSize(width, height);
        submit(value -> value.attach(surface, width, height));
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
        surface.setDefaultBufferSize(width, height);
        submit(value -> value.resize(surface, width, height));
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        xrayTransition.clear();
        clearDisplayedPose();
        return !renderHandler.post(() -> renderer.detach(surface, true));
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {
        if (!released && surface == texture.getSurfaceTexture()) {
            if (restoreLayerHidden) {
                lastRestoreUpdate = System.nanoTime();
                if (firstRestoreUpdate == 0) firstRestoreUpdate = lastRestoreUpdate;
            }
            rememberDisplayedFrame(surface.getTimestamp(), true);
            if (motionReadout != null) motionReadout.run();
            // On API 28 RenderThread can latch the final buffer during this traversal.
            // Recheck once after drawing, then only on display ticks if still unmatched.
            if (waitingForRestoredTexture()) {
                removeCallbacks(checkRestoredTexture);
                post(checkRestoredTexture);
            }
        }
    }

    private void checkRestoredTexture() {
        if (!waitingForRestoredTexture()) return;
        SurfaceTexture surface = texture.getSurfaceTexture();
        if (surface == null) return;
        rememberDisplayedFrame(surface.getTimestamp(), true);
        if (waitingForRestoredTexture()) postOnAnimation(checkRestoredTexture);
    }

    private boolean waitingForRestoredTexture() {
        return !released && resumed && sceneVisible && getWindowVisibility() == VISIBLE
                && restoreRequest != 0 && postedRestoreRequest != restoreRequest;
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (xrayTransition.active()) {
            SurfaceTexture surface = texture.getSurfaceTexture();
            boolean ring = xrayTransition.ringVisible();
            xrayTransition.draw(canvas,renderer.presentedFrames,surface == null ? 0 : surface.getTimestamp(),
                    getWidth(),getHeight(),displayedPose[6],displayedPose[7]);
            // NativeHome draws markers in a sibling view. Also erase the last arc when the spin ends.
            if (hotspotControlsVisible && (xrayTransition.spinning() || ring != xrayTransition.ringVisible())) {
                markers.postInvalidateOnAnimation();
            }
            if (xrayTransition.active()) postInvalidateOnAnimation();
        }
    }

    private void drawMarkers(Canvas canvas) {
        if (!sceneVisible || hotspotsTransitionAt == 0) return;
        long elapsed = SystemClock.uptimeMillis() - hotspotsTransitionAt;
        if (!hotspotsVisible && elapsed >= HOTSPOT_HIDE_MS) return;
        if (hotspotsVisible) renderer.copyHotspots(hotspotPoints);
        float fade = hotspotsVisible ? Math.min(1f, (float) elapsed / HOTSPOT_SHOW_MS)
                : 1f - (float) elapsed / HOTSPOT_HIDE_MS;
        long pulseTime = elapsed % HOTSPOT_PULSE_PERIOD_MS;
        float pulse = hotspotsVisible ? Math.min(1f, (float) pulseTime / HOTSPOT_PULSE_MS) : 1f;
        for (int point = 0; point < hotspotPoints.length; point += HOTSPOT_STRIDE) {
            float x = hotspotPoints[point];
            float y = hotspotPoints[point + 1];
            if (!markerVisible(point)) continue;
            if (HOTSPOT_PANELS[point / HOTSPOT_STRIDE] == NativeSceneState.XRAY) {
                xrayTransition.drawButton(canvas,x,y,fade,xray,enginePressed);
                continue;
            }
            boolean open = hotspotPoints[point + 2] > 0;
            if (pulse < 1) {
                marker.setColor(0xffc4d0dd);
                marker.setAlpha(Math.round(116 * fade * (1 - pulse)));
                marker.setStyle(Paint.Style.STROKE);
                marker.setStrokeWidth(hotspotRadius / 11f);
                canvas.drawCircle(x, y, hotspotRadius * (1f + 0.9f * pulse), marker);
            }
            marker.setStyle(Paint.Style.FILL);
            marker.setColor(0xff10151c);
            marker.setAlpha(Math.round((open ? 210 : 142) * fade));
            canvas.drawCircle(x, y, hotspotRadius, marker);
            marker.setStyle(Paint.Style.STROKE);
            marker.setStrokeWidth(hotspotRadius / 11f);
            marker.setColor(0xffe2f6fa);
            marker.setAlpha(Math.round((open ? 230 : 100) * fade));
            canvas.drawCircle(x, y, hotspotRadius, marker);
            marker.setStyle(Paint.Style.FILL);
            marker.setAlpha(Math.round(210 * fade));
            canvas.drawCircle(x, y, hotspotRadius * 0.32f, marker);
        }
        if (!hotspotsVisible || pulse < 1) markers.postInvalidateOnAnimation();
        else if (!pulseScheduled && !released) {
            pulseScheduled = true;
            mainHandler.postDelayed(nextPulse, HOTSPOT_PULSE_PERIOD_MS - pulseTime);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        return handleSceneTouch(event,false);
    }

    boolean handleSceneTouch(MotionEvent event, boolean preview) {
        int action = event.getActionMasked();
        if (!sceneVisible) return false;
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                submit(value -> value.setOrbitTouchActive(true));
                pointerCount = 1;
                touchMoved = false;
                downX = event.getX();
                downY = event.getY();
                // OrbitControls reveals the markers on press. A short tap on empty
                // space must remember whether it found them hidden.
                hotspotsAtPress = hotspotsVisible;
                if (!preview && lensTap == null) showHotspots(true, true);
                setEnginePressed(!preview && hotspotsAtPress && engineAt(downX, downY));
                remember(event);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                setEnginePressed(false);
                touchMoved = true;
                pointerCount = event.getPointerCount() == 2 ? 2 : 0;
                if (pointerCount == 2) {
                    // A pinch already counts as movement, bypassing the single-finger slop check.
                    if (!preview && lensTap == null) showHotspots(true, true);
                    submit(value -> value.setOrbitTouchActive(true));
                    remember(event);
                } else {
                    submit(value -> value.setOrbitTouchActive(false));
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                // OrbitControls ends the gesture on any pointer release. A trailing
                // finger must not turn a completed pinch into a new rotation.
                pointerCount = 0;
                if (!preview && hotspotsVisible) showHotspots(true);
                submit(value -> value.setOrbitTouchActive(false));
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pointerCount == 0 || pointerCount != event.getPointerCount()) return true;
                // Retain travel below touch slop until we know this is a drag.
                float x = touchMoved ? lastX : downX;
                float y = touchMoved ? lastY : downY;
                float span = lastSpan;
                remember(event);
                float dx = lastX - x;
                float dy = lastY - y;
                if (!touchMoved && Math.hypot(lastX - downX, lastY - downY) >= touchSlop) {
                    touchMoved = true;
                    setEnginePressed(false);
                }
                if (!touchMoved) return true;
                float distanceScale = lastSpan > 0 && span > 0 ? span / lastSpan : 1f;
                boolean pan = pointerCount > 1;
                boolean zoomOrPan = pan || (event.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0;
                submit(value -> value.gesture(dx, dy, distanceScale, zoomOrPan));
                return true;
            case MotionEvent.ACTION_UP:
                submit(value -> value.setOrbitTouchActive(false));
                boolean engineDown = enginePressed;
                setEnginePressed(false);
                getParent().requestDisallowInterceptTouchEvent(false);
                pointerCount = 0;
                if (preview) return true;
                if (hotspotsVisible) showHotspots(true);
                if (!touchMoved) tapped(event.getX(), event.getY(), event.getEventTime() - event.getDownTime(), engineDown);
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                pointerCount = 0;
                if (!preview && hotspotsVisible) showHotspots(true);
                submit(value -> value.setOrbitTouchActive(false));
                setEnginePressed(false);
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    boolean engineAt(float x, float y) {
        return hotspotsVisible && hotspotAt(x, y) == NativeSceneState.XRAY;
    }

    private void setEnginePressed(boolean pressed) {
        if (enginePressed == pressed) return;
        enginePressed = pressed;
        markers.invalidate();
    }

    private int hotspotAt(float x, float y) {
        int selected = -1;
        double distance = hotspotTouchRadius;
        for (int i = 0; i < HOTSPOT_PANELS.length; i++) {
            int point = i * HOTSPOT_STRIDE;
            float hx = hotspotPoints[point];
            float hy = hotspotPoints[point + 1];
            if (!markerVisible(point)) continue;
            double next = Math.hypot(x - hx, y - hy);
            boolean engine = HOTSPOT_PANELS[i] == NativeSceneState.XRAY;
            if (!NativeHotspotTap.matches(next, distance, engine, hotspotRadius * 30 / 11)) continue;
            distance = next;
            selected = HOTSPOT_PANELS[i];
        }
        return selected;
    }

    void setFogAssignments(String value) { submit(renderer -> renderer.setFogAssignments(value)); }

    void setLensTap(Consumer<PointF> callback) {
        lensTap = callback;
        if (callback==null) submit(NativeSceneRenderer::cancelLensPick);
        else showHotspots(false);
    }

    void pickLens(String group,PointF point,Consumer<String> callback) {
        float x = point.x, y = point.y;
        submit(renderer -> renderer.pickLens(group,x,y,callback));
    }

    private void tapped(float x, float y, long durationMs, boolean engineDown) {
        if (lensTap!=null) {
            lensTap.accept(new PointF(x,y));
            return;
        }
        int selected = hotspotsAtPress && hotspotsVisible ? hotspotAt(x,y) : -1;
        // ACTION_UP may carry the first displacement, even without an ACTION_MOVE.
        if (!NativeHotspotTap.acceptsRelease(engineDown, selected == NativeSceneState.XRAY,
                durationMs, x - downX, y - downY, getResources().getDisplayMetrics().density)) return;
        if (selected >= 0 && onHotspotOpen != null) onHotspotOpen.accept(selected);
        if (!hotspotsAtPress || selected == NativeSceneState.XRAY) return;
        if (selected >= 0) {
            showHotspots(false);
            return;
        }
        int gesture = hotspotGesture;
        bodyTapPending = true;
        submit(value -> value.pickBody(x, y, hit -> {
            if (released || gesture != hotspotGesture) return;
            showHotspots(hit);
        }));
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (sceneVisible && event.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float distanceScale = (float) Math.pow(.95, event.getAxisValue(MotionEvent.AXIS_VSCROLL));
            submit(value -> value.gesture(0, 0, distanceScale, false));
            return true;
        }
        return super.onGenericMotionEvent(event);
    }

    @Override public boolean performClick() {
        return super.performClick();
    }

    private void remember(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        if (pointerCount < 2) {
            lastX = x;
            lastY = y;
            lastSpan = 0;
            return;
        }
        float otherX = event.getX(1);
        float otherY = event.getY(1);
        lastX = (x + otherX) / 2;
        lastY = (y + otherY) / 2;
        lastSpan = (float) Math.hypot(x - otherX, y - otherY);
    }
}
