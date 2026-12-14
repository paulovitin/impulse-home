package com.havalh6.viewer;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.Surface;

import com.google.android.filament.Camera;
import com.google.android.filament.Colors;
import com.google.android.filament.Engine;
import com.google.android.filament.Filament;
import com.google.android.filament.IndirectLight;
import com.google.android.filament.LightManager;
import com.google.android.filament.Material;
import com.google.android.filament.MaterialInstance;
import com.google.android.filament.RenderableManager;
import com.google.android.filament.Renderer;
import com.google.android.filament.Scene;
import com.google.android.filament.SwapChain;
import com.google.android.filament.SwapChainFlags;
import com.google.android.filament.Texture;
import com.google.android.filament.TransformManager;
import com.google.android.filament.View;
import com.google.android.filament.Viewport;
import com.google.android.filament.gltfio.Animator;
import com.google.android.filament.gltfio.AssetLoader;
import com.google.android.filament.gltfio.FilamentAsset;
import com.google.android.filament.gltfio.FilamentInstance;
import com.google.android.filament.gltfio.Gltfio;
import com.google.android.filament.gltfio.ResourceLoader;
import com.google.android.filament.gltfio.UbershaderProvider;
import com.google.android.filament.utils.HDRLoader;
import com.google.android.filament.utils.IBLPrefilterContext;
import com.google.android.filament.utils.Utils;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

final class NativeSceneRenderer {
    static final int[] HOTSPOT_PANELS = {NativeSceneState.ROOF, NativeSceneState.WINDOWS,
            NativeSceneState.TRUNK, NativeSceneState.XRAY};
    static final int HOTSPOT_STRIDE = 3;
    private static final String TAG = "ImpulseScene";
    private static final int BODY = NativeSceneAssets.BODY;
    private static final int WHEELS = NativeSceneAssets.WHEELS;
    private static final int GHOST = NativeSceneAssets.GHOST;
    private static final int POWERTRAIN = NativeSceneAssets.POWERTRAIN;
    private static final int[] NO_ENTITIES = new int[0];
    private static final float HOME_AZIMUTH = 35f;
    private static final float HOME_ELEVATION = 26f;
    private static final float INTRO_ORBIT_SEC = 1.35f;
    private static final float INTRO_FRONT_ELEVATION = 8f;
    private static final float INTRO_FOV = 30f;

    private final Context application;
    private final AssetManager assets;
    private final Handler handler;
    private final Handler mainHandler;
    private Consumer<String> modelResult;
    private final Consumer<String> error;
    private final Runnable hotspotsChanged;
    private final ExecutorService assetIo = Executors.newSingleThreadExecutor(r -> new Thread(r, "Impulse model I/O"));
    private final NativeSceneAssets.InitialBody initialBody = new NativeSceneAssets.InitialBody();
    private final ExecutorService environmentIo = Executors.newSingleThreadExecutor(r -> new Thread(r, "Impulse environment I/O"));
    private final NativeSceneState vehicle = new NativeSceneState();
    private volatile int automaticLamps;
    private final NativeSceneResolution resolution = new NativeSceneResolution();
    final NativeSceneMeasurements measurements = new NativeSceneMeasurements();
    NativeFramePacing windowPacing;
    NativeSceneView.MotionProbe motionProbe;
    final NativeScenePresentedFrames presentedFrames = new NativeScenePresentedFrames();
    volatile NativeSceneOrbit orbitBounds;
    private final float[] framePose = new float[NativeSceneCameraPose.FRAME_VALUES];
    private final Request[] requests = new Request[4];
    private final Runnable loadPump = this::pumpLoads;
    private boolean wakePending;
    private final Runnable blinkFrame = () -> {
        wakePending = false;
        requestFrame();
    };
    private final Runnable wheelBlurFrame = this::requestWheelBlurFrame;
    private final NativeWheelBlurReadback wheelReadback = new NativeWheelBlurReadback();
    private final Runnable wheelBlurTimeout = () -> {
        if (wheelReadback.timeout()) scheduleWheelBlur();
    };
    private final Runnable cameraThumbnailPoll = this::pollCameraThumbnail;
    private final Choreographer.FrameCallback frameCallback = this::draw;
    private final float[] transform = new float[16];
    private final float[] viewMatrix = new float[16];
    private final double[] projectionMatrix = new double[16];
    private final float[] cameraPosition = new float[3];
    private final float[] cameraBack = new float[3];
    private final float[] hotspotPoints = new float[HOTSPOT_PANELS.length * HOTSPOT_STRIDE];
    private final Map<Long, NativeSceneRimMaterial> rimMaterials = new HashMap<>();
    private final List<RimSurface> rimSurfaces = new ArrayList<>();
    private final Map<String, NativeSceneCameraPose> cameraSlots = new HashMap<>();

    private Engine engine;
    private Renderer renderer;
    private Scene scene;
    private View view;
    private Camera camera;
    private int cameraEntity;
    private int sunEntity;
    private UbershaderProvider materials;
    private AssetLoader assetLoader;
    private ResourceLoader resourceLoader;
    private NativeSceneWheelBlur wheelBlurCapture;
    private NativeSceneCameraThumbnail cameraThumbnail;
    private NativeSceneGlow glow;
    private int glowSources;
    private boolean glowFailed;
    private boolean lampStreakEnabled = true;
    private final Runnable retireGlow = this::releaseGlow;
    private Consumer<Bitmap> pendingThumbnail;
    private NativeSceneCameraPose thumbnailPose;
    private int thumbnailRequest;
    private long thumbnailDeadline;
    private NativeSceneGeometry geometry;
    private NativeSceneModel model;
    private Request activeLoad;
    private FilamentAsset rimAsset;
    private FilamentInstance[] rimInstances;
    private int[] rimEntities = NO_ENTITIES;
    private FilamentAsset ghostAsset;
    private Material ghostMaterial;
    private FilamentAsset powertrain;
    private NativeScenePowertrainFx powertrainFx;
    private NativeSceneWind wind;
    private boolean windRequested;
    private NativeSceneWindProfile windProfile;
    private String windProfileBody;
    private NativeSceneSignalPools signalPools;
    private int[] powerEntities = NO_ENTITIES;
    private NativeSceneGeometry.Quad shadow;
    private final NativeSceneGeometry.Quad[] powerBands = new NativeSceneGeometry.Quad[4];
    private Texture plateTexture;
    private Texture shadowTexture;
    private Material groundMaterial;
    private boolean groundAnimated;
    private boolean groundLoading, groundUnavailable;
    private final float[] groundProgress = new float[NativeSceneGroundShadow.Profile.PANELS];
    private NativeSceneGroundShadow groundShadow = NativeSceneGroundShadow.DEFAULT;
    private NativeSceneGroundShadow.Profile groundProfile;
    private Material powerBandMaterial;
    private Texture environmentTexture;
    private boolean equirectangular;
    private NativeSceneReflectionPaint reflectionPaint;
    private Map<String, JSONObject> rimStyles = Collections.emptyMap();
    private float reflectionPhase;
    private IndirectLight ambient;
    private SurfaceTexture surfaceTexture;
    private Surface surface;
    private SwapChain swapChain;
    private Choreographer choreographer;

    private String trim = "hev";
    private String installedBody;
    private String wheel = "stock";
    private String installedWheel;
    private NativeRimFit.WheelProfile importedRim;
    private InputSource wheelSource;
    // Only the identity crosses to environmentIo. All transitions run on the render thread.
    private volatile EnvironmentLoad environment = new EnvironmentLoad("dyad", null, null);
    private boolean hdrUtilsReady; // Confined to environmentIo.
    private String plate = "";
    private boolean plateVisible;
    private Integer paint;
    private Integer rimPaint;
    private Integer brakePaint;
    private float rimMetallic = Float.NaN;
    private float rimRoughness = Float.NaN;
    private float paintMetallic = 0.63f;
    private float paintRoughness = 0.38f;
    private float exposure = 1f;
    private float lightIntensity = 1.1f;
    private int modelGeneration;
    private int appearanceGeneration;
    private int width;
    private int height;
    private float bufferScale;
    private boolean running;
    private boolean released;
    private boolean startupFailed;
    private boolean framePosted;
    private boolean wheelBlurDue;
    private int wheelBlurPolls;
    private boolean needsModelReady;
    private boolean introRequested;
    private String requestedIntroTarget;
    private boolean requestedIntroSkip;
    private boolean introActive;
    private boolean introSettled;
    private boolean reportedFirstModelFrame;
    private boolean orbit;
    private boolean orbitTouchActive;
    private float orbitDegreesPerSecond = 1.32f;
    private boolean xray;
    private boolean xrayVisible;
    private boolean night;
    private boolean keepDayLighting;
    private boolean powerPreview;
    private boolean effectsWereActive;
    private boolean bloomEnabled;
    private int groundLampMode = -1;
    private boolean orthographic;
    private double eyeDistance;
    private boolean desktopCameraHeld;
    private int desktopFlight;
    private boolean hotspots;
    private float[] projectedAnchors;
    private int projectedWidth, projectedHeight, projectedFlags;
    private float projectedRide;
    private boolean eventCamera;
    private boolean cameraCycle;
    private final NativeSceneCameraFlight.Automation automation = new NativeSceneCameraFlight.Automation();
    private String dismissedEventPreset;
    private NativeSceneCameraPose preEventPose;
    private long eventRestoreAt;
    private String selectedCamera;
    private volatile String activeCameraPreset;
    private boolean presetSelected;
    private boolean cameraDirty = true;
    private NativeSceneCameraPose restoredPose;
    private int restoreRequest;
    private boolean suppressNextIntro;
    private long restoreStarted;
    private boolean restoreFrameReported;
    private boolean exposureDirty = true;
    private boolean changedPower;
    private long powerClock;
    private long nextDemoPowerNanos;
    private float powerSocDrawn = Float.NaN;
    private float tint = NativeAppearance.DEFAULT_WINDOW_TINT;
    private float rideHeight;
    private float rimSize = 19f;
    private float wheelDepthOffset = Float.NaN;
    // Populated by the asset worker, read only when fitting a newly installed wheel or body.
    private volatile NativeRimCatalog rimCatalog;
    private volatile float fittedWheelDepth = Float.NaN;
    private float cameraFov = 30f;
    private float centerX = 0.5f;
    private float centerY = 0.5f;
    private float layoutGap = 1f;
    private float panX;
    private float panY;
    private float zoom = 1f;
    private float azimuth = HOME_AZIMUTH;
    private float elevation = HOME_ELEVATION;
    private NativeSceneCameraFlight flight;
    private float introElapsed;
    private float introHold;
    private long introStartNanos;
    private NativeSceneCameraPose introPose;
    private long lastTickNanos;
    private final NativeOrbitDamping drag = new NativeOrbitDamping();

    volatile long renderedFrameCount;
    volatile long lastFrameNanos;
    volatile long lastFrameSubmitNanos;
    volatile boolean cameraMoving;

    enum AssetLoad { INSTALLED, FAILED, SUPERSEDED }

    static final class Request {
        final int kind;
        final String path;
        final boolean imported;
        NativeRimFit.WheelProfile rimProfile;
        NativeSceneAssets data;
        volatile boolean cancelled;
        NativeSceneAssets donorData;
        FilamentAsset donor;
        NativeSceneGroundShadow.Profile groundProfile;
        NativeSceneGroundShadow groundOptions;
        ByteBuffer groundPixels;
        ByteBuffer groundProgram;
        ByteBuffer xrayProgram;
        ByteBuffer cellProgram;
        ByteBuffer arrowProgram;
        FilamentAsset asset;
        FilamentInstance[] instances;
        Consumer<AssetLoad> wheelCompletion;

        Request(int kind, String path, boolean imported) {
            this.kind = kind;
            this.path = path;
            this.imported = imported;
        }

        FilamentAsset takeAsset() {
            FilamentAsset result = asset;
            asset = null;
            return result;
        }
    }

    private static final class RimSurface {
        final int entity;
        final int primitive;
        final MaterialInstance original;

        RimSurface(int entity, int primitive, MaterialInstance original) {
            this.entity = entity;
            this.primitive = primitive;
            this.original = original;
        }
    }

    interface InputSource {
        InputStream open() throws IOException;
    }

    NativeSceneRenderer(Context application, Handler handler, Handler mainHandler,
            Consumer<String> error, Runnable hotspotsChanged) {
        this.application = application;
        this.assets = application.getAssets();
        this.handler = handler;
        this.mainHandler = mainHandler;
        this.error = error;
        this.hotspotsChanged = hotspotsChanged;
        Arrays.fill(hotspotPoints, -1f);
    }

    private boolean initialize() {
        if (engine != null) return true;
        if (startupFailed || released) return false;
        try {
            Filament.init();
            Gltfio.init();
            engine = Engine.create(Engine.Backend.OPENGL);
            renderer = engine.createRenderer();
            Renderer.ClearOptions clear = new Renderer.ClearOptions();
            clear.clear = true;
            clear.discard = true;
            clear.clearColor = new float[] {0, 0, 0, 0};
            renderer.setClearOptions(clear);
            scene = engine.createScene();
            view = engine.createView();
            view.setName("Impulse vehicle");
            view.setBlendMode(View.BlendMode.TRANSLUCENT);
            view.setScene(scene);
            view.setAntiAliasing(View.AntiAliasing.NONE);
            view.setDithering(View.Dithering.NONE);
            cameraEntity = engine.getEntityManager().create();
            camera = engine.createCamera(cameraEntity);
            camera.setExposure(16f, 1 / 125f, 100f * cameraExposure());
            view.setCamera(camera);

            sunEntity = engine.getEntityManager().create();
            LightManager.ShadowOptions shadows = new LightManager.ShadowOptions();
            shadows.mapSize = 1024;
            shadows.shadowFar = 22f;
            shadows.normalBias = 0.4f;
            shadows.constantBias = 0.005f;
            new LightManager.Builder(LightManager.Type.DIRECTIONAL)
                    // Incoming rays from the original 86-degree elevation, 135-degree azimuth.
                    .direction(-.0493253f, -.9975641f, .0493253f).color(1f, 1f, 1f).intensity(70_000f)
                    .castShadows(true).shadowOptions(shadows).build(engine, sunEntity);
            scene.addEntity(sunEntity);

            materials = new UbershaderProvider(engine);
            assetLoader = new AssetLoader(engine, materials, engine.getEntityManager());
            resourceLoader = new ResourceLoader(engine, true);
            geometry = new NativeSceneGeometry(engine, scene, materials);
            plateTexture = geometry.texture(256, 84);
            if (plateVisible) geometry.setPlate(plateTexture, plate, assets);

            choreographer = Choreographer.getInstance();
            setReflections(null, false);
            handler.post(() -> {
                if (!released && engine != null && environment.phase == EnvironmentPhase.SELECTED) loadEnvironment();
            });
            return true;
        } catch (RuntimeException | LinkageError exception) {
            startupFailed = true;
            Log.e(TAG, "Could not initialize Filament", exception);
            mainHandler.post(() -> error.accept("Renderização 3D indisponível"));
            destroyEngine();
            return false;
        }
    }

    void attach(SurfaceTexture texture, int width, int height) {
        if (!initialize()) return;
        if (surfaceTexture != null) detach(surfaceTexture, false);
        presentedFrames.reset();
        surfaceTexture = texture;
        surface = new Surface(texture);
        try {
            swapChain = engine.createSwapChain(surface, SwapChainFlags.CONFIG_TRANSPARENT);
            resize(texture, width, height);
        } catch (RuntimeException exception) {
            Log.e(TAG, "Could not create the vehicle surface", exception);
            detach(texture, false);
            mainHandler.post(() -> error.accept("Renderização 3D indisponível"));
        }
    }

    void resize(SurfaceTexture texture, int width, int height) {
        if (texture != surfaceTexture) return;
        this.width = Math.max(1, width);
        this.height = Math.max(1, height);
        bufferScale = 0;
        setBufferScale(1f);
        cameraDirty = true;
        requestFrame();
    }

    void detach(SurfaceTexture texture, boolean releaseTexture) {
        if (texture == surfaceTexture) {
            cancelFrame();
            if (swapChain != null && engine != null) {
                engine.destroySwapChain(swapChain);
                engine.flushAndWait();
            }
            swapChain = null;
            surface.release();
            surface = null;
            surfaceTexture = null;
        }
        if (releaseTexture) texture.release();
    }

    void setRunning(boolean running, long pausedTimestamp) {
        this.running = running;
        if (running) {
            requestFrame();
            scheduleWheelBlur();
        } else {
            handler.removeCallbacks(wheelBlurFrame);
            // A pointer move applies rotation immediately but defers pan and
            // zoom to draw(). Resume from one complete, actually latched pose.
            if (pausedTimestamp > 0 && restoredPose == null && flight == null && !introActive
                    && !desktopCameraHeld && desktopFlight == 0
                    && presentedFrames.restoreInterruptedDrag(pausedTimestamp, drag, framePose)) {
                azimuth = framePose[0];
                elevation = framePose[1];
                zoom = framePose[2];
                panX = framePose[6] - centerX;
                panY = framePose[7] - centerY;
                cameraFov = framePose[5];
                orthographic = framePose[9] == 1;
                cameraDirty = true;
            }
            cancelFrame();
            cameraMoving = false;
        }
    }

    // Read the first GLB in parallel with the photo and Filament initialization.
    // The renderer still waits for the dashboard to select a pose before installing it.
    void prepareBody(String trim) {
        if (released) return;
        String file = NativeSceneAssets.body(trim);
        assetIo.execute(() -> {
            try {
                initialBody.put(file, NativeSceneAssets.readModel(assets, file, BODY));
            } catch (IOException | JSONException | RuntimeException unavailable) {
                // The regular load can retry and report any error for the final trim.
            }
        });
    }

    void loadModel(String trim, Consumer<String> completion) {
        if (startupFailed) {
            mainHandler.post(() -> completion.accept("Renderização 3D indisponível"));
            return;
        }
        if (!initialize()) return;
        modelResult = completion;
        String body = NativeSceneAssets.body(trim);
        if (trim.equals(this.trim) && needsModelReady) return;
        this.trim = trim;
        modelGeneration++;
        needsModelReady = true;
        if (!body.equals(installedBody)) requestAsset(BODY, body);
        else cancelBodyRequest();
        requestWheel();
        if (xray) requestXray();
        applyPowertrain();
        notifyReady();
    }

    void setWheel(String wheel) {
        setWheel(wheel,null);
    }

    void setWheel(String wheel, Consumer<AssetLoad> completion) {
        String next = wheel == null || wheel.isEmpty() ? "stock" : wheel;
        if (completion == null && this.wheel.equals(next) && wheelSource == null) return;
        if (completion != null && (released || startupFailed || engine == null
                || (model == null && !needsModelReady) || NativeSceneAssets.wheels(next,trim)==null)) {
            mainHandler.post(() -> completion.accept(AssetLoad.FAILED));
            return;
        }
        this.wheel = next;
        wheelSource = null;
        vehicle.wheelRepeatRadians = (float) Math.toRadians(NativeSceneAssets.wheelRepeat(next));
        if (engine != null && (model != null || needsModelReady)) requestWheel(completion);
    }

    void setCustomWheel(String id, InputSource source, Consumer<AssetLoad> completion) {
        if (completion != null && (released || engine == null || (model == null && !needsModelReady))) {
            mainHandler.post(() -> completion.accept(AssetLoad.FAILED));
            return;
        }
        this.wheel = id;
        wheelSource = source;
        vehicle.wheelRepeatRadians = (float) Math.toRadians(72);
        if (engine != null && (model != null || needsModelReady)) requestWheel(completion);
    }

    private void requestWheel() {
        requestWheel(null);
    }

    private void requestWheel(Consumer<AssetLoad> completion) {
        String file = wheelSource == null ? NativeSceneAssets.wheels(wheel, trim) : wheel;
        if (file == null) file = NativeSceneAssets.wheels("stock", trim);
        Request previous = requests[WHEELS];
        if (file.equals(installedWheel) && (completion == null || wheelSource == null)) {
            finishWheelRequest(previous,AssetLoad.SUPERSEDED);
            requests[WHEELS] = null;
            // BODY may have replaced the old pivots while waiting for a different rim.
            // Reusing the installed asset cancels the only remaining completion.
            if (previous != null && requests[BODY] == null) {
                if (rimEntities.length == 0 && model != null && rimAsset != null) {
                    fitRims();
                    invalidateWheelBlur(true);
                    requestFrame();
                }
                notifyReady();
            }
            if (completion != null) mainHandler.post(() -> completion.accept(AssetLoad.INSTALLED));
            return;
        }
        if (previous != null && file.equals(previous.path) && completion == null) return;
        finishWheelRequest(previous,AssetLoad.SUPERSEDED);
        requestAsset(WHEELS, file, wheelSource);
        if (requests[WHEELS] != null) requests[WHEELS].wheelCompletion = completion;
    }

    private void finishWheelRequest(Request request, AssetLoad result) {
        if (request == null || request.wheelCompletion == null) return;
        Consumer<AssetLoad> completion = request.wheelCompletion;
        request.wheelCompletion = null;
        mainHandler.post(() -> completion.accept(result));
    }

    void setWheelSizeInches(float inches) {
        if (!Float.isFinite(inches)) return;
        rimSize = NativeSceneState.clamp(inches, 15f, 24f);
        fitRims();
        invalidateWheelBlur(true);
        requestFrame();
    }

    void setWheelPaint(int color) {
        rimPaint = color;
        applyWheelMaterial();
        invalidateWheelBlur(false);
        requestFrame();
    }

    void clearWheelPaint() {
        if (!hasWheelFinish()) return;
        rimPaint = null;
        rimMetallic = rimRoughness = Float.NaN;
        restoreWheelMaterials();
        applyWheelMaterial();
        invalidateWheelBlur(false);
        requestFrame();
    }

    void setWheelFinish(float metallic, float roughness) {
        if (!Float.isFinite(metallic) || !Float.isFinite(roughness)) return;
        rimMetallic = NativeSceneState.clamp(metallic, 0, 1);
        rimRoughness = NativeSceneState.clamp(roughness, 0, 1);
        applyWheelMaterial();
        invalidateWheelBlur(false);
        requestFrame();
    }

    void setBrakePaint(int color) {
        brakePaint = color;
        if (model != null) model.brakePaint(color);
        requestFrame();
    }

    void setWheelDepthOffset(float meters) {
        if (Float.isInfinite(meters)) return;
        wheelDepthOffset = Float.isNaN(meters) ? meters : NativeSceneState.clamp(meters, -0.10f, 0.10f);
        applyWheelDepth();
        requestFrame();
    }

    float fittedWheelDepth() { return fittedWheelDepth; }

    int checkTyreMorph(float inches) {
        if (model == null) return -1;
        model.setTyreMorphForCheck(inches);
        requestFrame();
        return model.tyreMorphCount();
    }

    private void applyWheelDepth() {
        float depth = Float.isNaN(wheelDepthOffset) ? fittedWheelDepth : wheelDepthOffset;
        if (model != null) model.wheelDepthOffset(Float.isFinite(depth) ? depth : 0f);
    }

    void setOrbit(boolean orbit, boolean welcome) {
        this.orbit = orbit;
        orbitDegreesPerSecond = welcome ? 9f : 1.32f;
        requestFrame();
    }

    void setXray(boolean xray) {
        if (this.xray == xray) return;
        this.xray = xray;
        if (engine != null && xray && (model != null || needsModelReady)) requestXray();
        applyPowertrain();
    }

    private void requestXray() {
        if (powertrain == null) requestAsset(POWERTRAIN, "power/haval-powertrain.glb");
        if (ghostAsset == null || !NativeSceneAssets.ghost(trim).equals(installedGhost)) {
            requestAsset(GHOST, NativeSceneAssets.ghost(trim));
        }
    }

    private void cancelBodyRequest() {
        Request pending = requests[BODY];
        if (pending == null) return;
        pending.cancelled = true;
        // Only the render thread may cancel a Filament load. pumpLoads (or
        // destroyEngine during shutdown) still owns activeLoad until cleanup.
        requests[BODY] = null;
    }

    static boolean useHevWheels(String installed, String requested) {
        return NativeSceneAssets.body("hev").equals(installed) && NativeSceneAssets.body("gt").equals(requested);
    }

    private void requestAsset(int kind, String file) {
        requestAsset(kind, file, null);
    }

    private void requestAsset(int kind, String file, InputSource source) {
        if (released || (requests[kind] != null && requests[kind].path.equals(file))) return;
        if (kind == BODY) cancelBodyRequest();
        Request request = new Request(kind, file, source != null);
        requests[kind] = request;
        boolean needsGhostProgram = kind == GHOST && ghostMaterial == null;
        boolean inherit = kind == BODY && useHevWheels(installedBody, file);
        boolean openBody = kind == BODY && needsOpeningShadows();
        boolean needsGroundProgram = openBody && groundMaterial == null;
        if (kind == BODY) request.groundOptions = groundShadow;
        assetIo.execute(() -> {
            try {
                if (request.cancelled) return;
                // The fallback can use the same shader even when opening the GLB fails.
                if (needsGhostProgram || kind == POWERTRAIN) {
                    String program = needsGhostProgram ? "xray-ghost" : "xray-tire";
                    try (InputStream shader = assets.open("materials/" + program + ".filamat")) {
                        request.xrayProgram = NativeSceneAssets.readImported(shader);
                    } catch (IOException missing) {
                        Log.w(TAG, "Missing X-ray material " + program, missing);
                    }
                }
                NativeSceneAssets prepared = kind == BODY ? initialBody.take(file) : null;
                NativeSceneAssets data;
                if (source != null) {
                    try (InputStream input = source.open()) {
                        data = NativeSceneAssets.readImportedWheel(input);
                    }
                    request.rimProfile = NativeRimCache.load(application.getCacheDir(),data.glb,NativeRimImport::measure);
                } else {
                    data = prepared != null ? prepared : NativeSceneAssets.readModel(assets, file, kind);
                }
                if (kind == WHEELS && rimCatalog == null) {
                    try (InputStream input = assets.open("scene-wheels/catalog.bin")) {
                        rimCatalog = NativeRimCatalog.read(input);
                    } catch (IOException missing) {
                        rimCatalog = NativeRimCatalog.EMPTY;
                        Log.w(TAG, "Using rim bounds without catalog measurements", missing);
                    }
                }
                if (request.cancelled) return;
                if (inherit) {
                    try {
                        request.donorData = NativeSceneAssets.readWheelDonor(assets, () -> request.cancelled);
                    } catch (IOException | RuntimeException missing) {
                        if (request.cancelled) return;
                        Log.w(TAG, "Using GT tyres", missing);
                    }
                    if (request.cancelled) return;
                }
                if (kind == BODY) {
                    try {
                        readGround(request, openBody, needsGroundProgram);
                    } catch (IOException missing) {
                        request.groundProfile = null;
                        Log.w(TAG, "Using the procedural ground shadow", missing);
                        request.groundPixels = request.groundOptions.pixels();
                    }
                }
                if (kind == POWERTRAIN) {
                    try (InputStream shader = assets.open("materials/xray-arrow.filamat")) {
                        request.arrowProgram = NativeSceneAssets.readImported(shader);
                    } catch (IOException missing) {
                        Log.w(TAG, "Using the fallback arrow material", missing);
                    }
                    try (InputStream shader = assets.open("materials/xray-cell.filamat")) {
                        request.cellProgram = NativeSceneAssets.readImported(shader);
                    } catch (IOException missing) {
                        Log.w(TAG, "Using the fallback cell material", missing);
                    }
                }
                handler.post(() -> {
                    if (!released && requests[kind] == request) {
                        request.data = data;
                        pumpLoads();
                    }
                });
            } catch (Exception exception) {
                handler.post(() -> assetFailure(request, exception));
            }
        });
    }

    private void pumpLoads() {
        handler.removeCallbacks(loadPump);
        if (released || resourceLoader == null) return;
        if (activeLoad != null) {
            Request active = activeLoad;
            boolean complete = false;
            try {
                // Finish the current upload even if the model has been superseded.
                // Cancelling a texture upload here can stall the next load on this
                // shared ResourceLoader. A stale result never enters the scene.
                resourceLoader.asyncUpdateLoad();
                complete = resourceLoader.asyncGetLoadProgress() >= 1f;
            } catch (RuntimeException exception) {
                activeLoad = null;
                resourceLoader.asyncCancelLoad();
                resourceLoader.evictResourceData();
                assetFailure(active, exception);
            }
            if (complete) finishLoad(active);
        }
        if (activeLoad == null) {
            for (Request request : requests) {
                if (request == null || request.data == null) continue;
                try {
                    if (request.kind == WHEELS) {
                        request.instances = new FilamentInstance[4];
                        request.asset = assetLoader.createInstancedAsset(request.data.glb, request.instances);
                    } else {
                        NativeSceneAssets input = request.donorData != null ? request.donorData : request.data;
                        request.asset = assetLoader.createAsset(input.glb);
                    }
                    // The document picker grants access to one wheel file. Reject
                    // external buffers and images before replacing the current rim.
                    if (request.imported && request.asset != null
                            && !NativeSceneAssets.selfContained(request.asset.getResourceUris())) {
                        assetFailure(request, new IOException("The wheel must embed all resources"));
                        continue;
                    }
                    if (request.asset == null || !resourceLoader.asyncBeginLoad(request.asset)) {
                        assetFailure(request, new IOException("glTF resource initialization failed"));
                        continue;
                    }
                    activeLoad = request;
                    // Stock rims embed geometry without image jobs. During restore
                    // check once on the next handler turn, then keep normal polling
                    // if Filament still reports an incomplete upload.
                    if (restoredPose != null && request.kind == WHEELS && !request.imported
                            && NativeSceneAssets.isFactoryWheel(request.path)) {
                        handler.post(loadPump);
                        return;
                    }
                    break;
                } catch (RuntimeException exception) {
                    assetFailure(request, exception);
                }
            }
        }
        if (activeLoad != null) handler.postDelayed(loadPump, 16);
    }

    private String installedGhost;
    private String fogAssignments = "";
    private int pickGeneration;
    private Consumer<String> pendingLens;
    private Consumer<Boolean> pendingBodyHit;
    private Runnable submitBodyHit;
    private final Runnable bodyHitTimeout = () -> finishBodyHit(false);
    private final Runnable lensTimeout = () -> finishLensPick(null);

    private void destroyModel() {
        if (model == null) return;
        model.detach();
        if (model.wheelDonor != null) assetLoader.destroyAsset(model.wheelDonor);
        assetLoader.destroyAsset(model.asset);
        model = null;
    }

    private void discardDonor(Request request) {
        if (request.donor == null) return;
        FilamentAsset donor = request.donor;
        request.donor = null;
        discardAsset(donor);
    }

    private void discardAsset(Request request) {
        try {
            discardDonor(request);
        } finally {
            discardAsset(request.takeAsset());
        }
    }

    private void discardAsset(FilamentAsset discarded) {
        if (discarded == null) return;
        try {
            scene.removeEntities(discarded.getRenderableEntities());
        } finally {
            assetLoader.destroyAsset(discarded);
        }
    }

    private void finishLoad(Request request) {
        activeLoad = null;
        try {
            request.asset.releaseSourceData();
            resourceLoader.evictResourceData();
            if (requests[request.kind] != request) {
                discardAsset(request);
                return;
            }
            // The same BODY request owns both loads, including cancellation.
            // pumpLoads starts the body immediately after this returns.
            if (request.donorData != null) {
                request.donor = request.takeAsset();
                request.donorData = null;
                return;
            }
            installAsset(request);
        } catch (RuntimeException failure) {
            assetFailure(request, failure);
            return;
        }
        requests[request.kind] = null;
        if (request.kind == WHEELS) finishWheelRequest(request,AssetLoad.INSTALLED);
        applyPowertrain();
        notifyReady();
        requestFrame();
    }

    private void installAsset(Request request) {
        switch (request.kind) {
            case BODY: {
                NativeSceneModel next = new NativeSceneModel(engine, scene, geometry, request.asset, request.data,
                        trim, plateTexture, request.donor);
                releaseGlow();
                glowFailed = false;
                if (model != null) {
                    removeRimEntities();
                    destroyModel();
                }
                model = next;
                request.takeAsset();
                if (next.wheelDonor != null) request.donor = null;
                else discardDonor(request);
                model.setFogAssets(assets);
                if (!fogAssignments.isEmpty()) model.setFogAssignments(fogAssignments);
                orbitBounds = new NativeSceneOrbit(next.bounds.width(), next.bounds.height(), next.bounds.depth());
                installedBody = request.path;
                if (paint != null) model.paint(paint);
                if (brakePaint != null) model.brakePaint(brakePaint);
                model.paintFinish(paintMetallic, paintRoughness);
                bindReflectionPaint();
                updateWindowReflections();
                model.tint(tint);
                model.setPlateVisible(plateVisible);
                model.pose(vehicle, rideHeight);
                fitRims();
                invalidateWheelBlur(true);
                groundLoading = groundUnavailable = false;
                installGround(request);
                cameraDirty = true;
                if (introRequested) playIntro(requestedIntroTarget, requestedIntroSkip);
                break;
            }
            case WHEELS:
                if (request.imported && request.asset.getRenderableEntities().length == 0)
                    throw new IllegalArgumentException("Imported wheel has no renderable geometry");
                removeRimEntities();
                restoreWheelMaterials();
                if (rimAsset != null) assetLoader.destroyAsset(rimAsset);
                rimAsset = request.takeAsset();
                rimInstances = request.instances;
                rimStyles = request.data.reflectionRim;
                installedWheel = request.path;
                importedRim = request.rimProfile;
                applyWheelMaterial();
                fitRims();
                invalidateWheelBlur(true);
                break;
            case POWERTRAIN:
                installPowertrain(request);
                break;
            case GHOST:
                installGhost(request);
                break;
            default:
                throw new IllegalStateException("Unknown asset");
        }
    }

    private void installPowertrain(Request request) {
        NativeScenePowertrainFx effects = null;
        try {
            if (request.data.manifest != null) {
                effects = new NativeScenePowertrainFx(engine, request.asset, geometry,
                        request.data.manifest, request.cellProgram, request.arrowProgram);
                effects.initializeMaterials();
            }
            powerBandMaterial = buildXrayMaterial(request.xrayProgram, "tire band");
        } catch (RuntimeException failure) {
            if (effects != null) {
                try {
                    effects.release();
                } catch (RuntimeException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
            }
            throw failure;
        }
        powertrainFx = effects;
        powertrain = request.takeAsset();
        changedPower = true;
    }

    private void installGhost(Request request) {
        int[] entities = request.asset.getRenderableEntities();
        if (entities.length == 0)
            throw new IllegalArgumentException("Empty X-ray shell");
        if (ghostMaterial == null) ghostMaterial = buildXrayMaterial(request.xrayProgram, "body ghost");
        MaterialInstance skin = ghostMaterial == null ? null : ghostMaterial.getDefaultInstance();
        RenderableManager renderables = engine.getRenderableManager();
        for (int entity : entities) {
            int renderable = renderables.getInstance(entity);
            if (renderable == 0) continue;
            renderables.setCastShadows(renderable, false);
            renderables.setReceiveShadows(renderable, false);
            if (skin == null) continue;
            int count = renderables.getPrimitiveCount(renderable);
            for (int i = 0; i < count; i++) renderables.setMaterialInstanceAt(renderable, i, skin);
        }

        FilamentAsset previous = ghostAsset;
        if (previous != null) scene.removeEntities(previous.getRenderableEntities());
        ghostAsset = request.takeAsset();
        installedGhost = request.path;
        if (previous != null) assetLoader.destroyAsset(previous);
    }

    private Material buildXrayMaterial(ByteBuffer data, String name) {
        if (data == null) return null;
        try {
            return new Material.Builder().payload(data, data.remaining()).build(engine);
        } catch (IllegalStateException | IllegalArgumentException failure) {
            Log.w(TAG, "Could not build X-ray " + name + " material", failure);
            return null;
        }
    }

    private void assetFailure(Request request, Exception exception) {
        try {
            discardAsset(request);
        } catch (RuntimeException cleanupFailure) {
            exception.addSuppressed(cleanupFailure);
        }
        if (released || requests[request.kind] != request) return;
        if (request.data != null && request.donorData != null) {
            request.donorData = null;
            Log.w(TAG, "Using GT tyres", exception);
            handler.post(loadPump);
            return;
        }
        requests[request.kind] = null;
        if (request.kind == GHOST && ghostMaterial == null) {
            ghostMaterial = buildXrayMaterial(request.xrayProgram, "fallback shell");
        }
        if (request.kind == WHEELS) finishWheelRequest(request,AssetLoad.FAILED);
        if (request.imported) {
            Log.w(TAG, "Could not load the imported wheel");
            // A document provider can lose access after a successful import.
            // Keep the saved choice for a later retry, with stock wheels for this launch.
            if (request.kind == WHEELS && rimAsset == null && needsModelReady) setWheel("stock");
        }
        else Log.w(TAG, "Could not load " + request.path, exception);
        if (request.kind == BODY) {
            needsModelReady = false;
            Consumer<String> completion = modelResult;
            modelResult = null;
            mainHandler.post(() -> completion.accept("Modelo 3D indisponível"));
        } else {
            applyPowertrain();
            notifyReady();
        }
    }

    private void notifyReady() {
        if (!needsModelReady || model == null || requests[BODY] != null || requests[WHEELS] != null) return;
        needsModelReady = false;
        engine.flush();
        int generation = modelGeneration;
        Consumer<String> completion = modelResult;
        modelResult = null;
        mainHandler.post(() -> {
            completion.accept(null);
            // Appearance setters issued synchronously by the shell above precede this barrier.
            handler.post(() -> {
                if (released || modelGeneration != generation) return;
                appearanceGeneration = generation;
                logRestore("appearance queued");
                requestFrame();
            });
        });
    }

    private void fitRims() {
        if (model == null || rimAsset == null || rimInstances == null) return;
        if (requests[WHEELS] != null && !requests[WHEELS].path.equals(installedWheel)) return;
        removeRimEntities();
        String key = "stock".equals(wheel) ? NativeSceneAssets.stockWheel(trim) : wheel;
        String tyreBody = model.wheelDonor == null ? installedBody : NativeSceneAssets.body("hev");
        NativeRimFit.Result fit = rimCatalog == null ? null
                : importedRim != null ? rimCatalog.fitImport(tyreBody, importedRim, rimSize, model.unitsPerMeter)
                : rimCatalog.fit(tyreBody, installedWheel, key, rimSize, model.unitsPerMeter);
        rimEntities = model.attachRims(rimAsset, rimInstances, rimSize, fit);
        if (rimEntities.length == 0) return;
        fittedWheelDepth = fit == null ? Float.NaN : fit.autoDepthMeters;
        applyWheelDepth();
        model.hideIntrinsicRims(true);
        scene.addEntities(rimEntities);
    }

    private void removeRimEntities() {
        if (rimEntities.length > 0) {
            if (glow != null) glow.forgetBindings();
            scene.removeEntities(rimEntities);
            rimEntities = NO_ENTITIES;
        }
    }

    private void invalidateWheelBlur(boolean newRim) {
        wheelReadback.invalidate();
        wheelBlurDue = false;
        if (newRim && model != null) model.clearWheelBlur();
        scheduleWheelBlur();
    }

    private void scheduleWheelBlur() {
        handler.removeCallbacks(wheelBlurFrame);
        if (running && !released && model != null && wheelReadback.ready()) {
            handler.postDelayed(wheelBlurFrame, 375);
        }
    }

    private void requestWheelBlurFrame() {
        if (introActive || needsModelReady || restoredPose != null) {
            scheduleWheelBlur();
            return;
        }
        if (running && model != null && wheelReadback.ready() && rimEntities.length > 0) {
            wheelBlurDue = true;
            requestFrame();
        }
    }

    private void captureWheelBlur() {
        if (!wheelBlurDue || !wheelReadback.ready() || model == null) return;
        wheelBlurDue = false;
        if (introActive || needsModelReady || restoredPose != null) {
            scheduleWheelBlur();
            return;
        }
        NativeSceneWheelBlur.Target target = model.wheelBlurTarget();
        if (target == null) {
            wheelReadback.cancel();
            return;
        }
        int readback = wheelReadback.begin();
        float roll = vehicle.wheelRoll;
        float repeat = vehicle.wheelRepeatRadians;
        wheelBlurPolls = 0;
        try {
            if (wheelBlurCapture == null) wheelBlurCapture = new NativeSceneWheelBlur(engine, sunEntity);
            wheelBlurCapture.prepareSprite(assets, geometry);
            // Bound GPU readback only. Filtering can wait behind GLB work on assetIo.
            handler.postDelayed(wheelBlurTimeout, 1500);
            wheelBlurCapture.capture(renderer, target, ambient, cameraExposure(), handler, pair -> {
                if (released || !wheelReadback.waitingFor(readback)) return;
                handler.removeCallbacks(wheelBlurTimeout);
                if (!wheelReadback.startFilter(readback)) {
                    scheduleWheelBlur();
                    return;
                }
                // A late callback may beat a queued retry, even after requestFrame().
                handler.removeCallbacks(wheelBlurFrame);
                wheelBlurDue = false;
                assetIo.execute(() -> {
                    NativeSceneWheelBlurFilter.Capture samples;
                    try {
                        samples = NativeSceneWheelBlurFilter.prepare(pair.lit, pair.neutral, NativeSceneWheelBlur.SIZE, repeat);
                    } catch (RuntimeException unavailable) {
                        Log.d(TAG, "Wheel blur filter unavailable", unavailable);
                        samples = null;
                    }
                    NativeSceneWheelBlurFilter.Capture result = samples;
                    handler.post(() -> completeWheelBlur(readback, roll, result));
                });
            });
        } catch (IOException | RuntimeException unavailable) {
            handler.removeCallbacks(wheelBlurTimeout);
            wheelReadback.cancel();
            Log.d(TAG, "Wheel blur capture unavailable", unavailable);
        }
    }

    private void completeWheelBlur(int readback, float roll, NativeSceneWheelBlurFilter.Capture samples) {
        if (released) return;
        boolean current = wheelReadback.finish(readback);
        if (engine == null || model == null) return;
        if (current && samples != null) {
            Texture sharp = uploadWheelBlur(samples.sharp, Texture.InternalFormat.SRGB8_A8);
            Texture baked = uploadWheelBlur(samples.baked, Texture.InternalFormat.SRGB8_A8);
            Texture light = samples.light == null ? null : uploadWheelBlur(samples.light, Texture.InternalFormat.RGBA8);
            model.setWheelBlur(wheelBlurCapture, sharp, baked, light, samples.baseGain, roll);
            Log.d(TAG, light == null ? "Captured wheel motion blur" : "Captured wheel motion blur with fixed lighting");
            if (vehicle.wheelBlurOpacity > 0) requestFrame();
        }
        scheduleWheelBlur();
    }

    private Texture uploadWheelBlur(ByteBuffer pixels, Texture.InternalFormat format) {
        Texture texture = new Texture.Builder().width(NativeSceneWheelBlur.SIZE).height(NativeSceneWheelBlur.SIZE)
                .levels(1).format(format).build(engine);
        texture.setImage(engine, 0, new Texture.PixelBufferDescriptor(pixels, Texture.Format.RGBA, Texture.Type.UBYTE));
        return texture;
    }

    private void bindWheelMaterials() {
        if (rimInstances == null || !rimSurfaces.isEmpty()) return;
        if (glow != null) glow.forgetBindings();
        RenderableManager renderables = engine.getRenderableManager();
        for (FilamentInstance rim : rimInstances) {
            if (rim == null) continue;
            for (int entity : rim.getEntities()) {
                int instance = renderables.getInstance(entity);
                if (instance == 0) continue;
                for (int primitive = 0; primitive < renderables.getPrimitiveCount(instance); primitive++) {
                    MaterialInstance original = renderables.getMaterialInstanceAt(instance, primitive);
                    String name = original.getName();
                    String label = name == null ? "" : name.toLowerCase(Locale.ROOT);
                    if (label.contains("tire") || label.contains("tyre") || label.contains("rubber")) continue;
                    long key = original.getNativeObject();
                    NativeSceneRimMaterial effect = rimMaterials.get(key);
                    if (effect == null) {
                        effect = new NativeSceneRimMaterial(original, rimStyles.get(label));
                        rimMaterials.put(key, effect);
                    }
                    rimSurfaces.add(new RimSurface(entity, primitive, original));
                    renderables.setMaterialInstanceAt(instance, primitive, effect.instance);
                }
            }
        }
    }

    private void restoreWheelMaterials() {
        if (rimSurfaces.isEmpty()) return;
        if (glow != null) glow.forgetBindings();
        RenderableManager renderables = engine.getRenderableManager();
        for (RimSurface binding : rimSurfaces) {
            renderables.setMaterialInstanceAt(renderables.getInstance(binding.entity), binding.primitive, binding.original);
        }
        for (NativeSceneRimMaterial material : rimMaterials.values()) engine.destroyMaterialInstance(material.instance);
        rimMaterials.clear();
        rimSurfaces.clear();
    }

    private void applyWheelMaterial() {
        if (rimStyles.isEmpty() && !hasWheelFinish()) return;
        bindWheelMaterials();
        float gain = NativeSceneRimMaterial.reflectionGain(night && !keepDayLighting);
        for (NativeSceneRimMaterial material : rimMaterials.values()) {
            material.apply(rimPaint, rimMetallic, rimRoughness, gain);
        }
    }

    private boolean hasWheelFinish() {
        return rimPaint != null || Float.isFinite(rimMetallic) || Float.isFinite(rimRoughness);
    }

    private void updateRimReflections() {
        if (!rimStyles.isEmpty()) applyWheelMaterial();
    }

    private void applyPowertrain() {
        if (model == null) return;
        try {
            syncPowertrain();
        } catch (RuntimeException failure) {
            xrayVisible = false;
            powerClock = 0;
            nextDemoPowerNanos = 0;
            try {
                model.ghost(false, false, materials, ghostMaterial);
                if (ghostAsset != null) scene.removeEntities(ghostAsset.getRenderableEntities());
                releaseGlow();
                releasePowertrain();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            Log.w(TAG, "Could not show the X-ray model", failure);
            requestFrame();
        }
    }

    private void syncPowertrain() {
        boolean ghostMatched = ghostAsset != null && NativeSceneAssets.ghost(trim).equals(installedGhost);
        boolean switchingBody = requests[BODY] != null;
        boolean visible = xray && powertrain != null && !switchingBody && (ghostMatched || requests[GHOST] == null);
        if (powerEntities.length > 0) scene.removeEntities(powerEntities);
        if (ghostAsset != null) scene.removeEntities(ghostAsset.getRenderableEntities());
        xrayVisible = visible;
        model.ghost(visible, visible && !ghostMatched, materials, ghostMaterial);
        if (powertrainFx != null) powertrainFx.setActive(visible);
        if (!visible) {
            for (NativeSceneGeometry.Quad band : powerBands) geometry.visible(band, false);
            powerClock = 0;
            nextDemoPowerNanos = 0;
        }
        if (visible) {
            TransformManager transforms = engine.getTransformManager();
            Matrix.setIdentityM(transform, 0);
            Matrix.translateM(transform, 0, model.axleMidX, model.ground, model.axleMidZ);
            Matrix.rotateM(transform, 0, 90, 0, 1, 0);
            Matrix.scaleM(transform, 0, model.unitsPerMeter, model.unitsPerMeter, model.unitsPerMeter);
            transforms.setTransform(transforms.getInstance(powertrain.getRoot()), transform);

            String pack = "gt".equals(trim) ? "phev34" : trim;
            if (powertrainFx != null) powertrainFx.selectPack(pack, model);
            Set<Integer> hidden = new HashSet<>();
            for (String option : new String[] {"phev34", "phev19", "hev"}) {
                if (!option.equals(pack)) hidden.add(powertrain.getFirstEntityByName("Battery_" + option.toUpperCase(Locale.ROOT)));
            }
            hidden.add(powertrain.getFirstEntityByName("Wheels"));
            if (!"phev34".equals(pack)) hidden.add(powertrain.getFirstEntityByName("Powerplant_Rear"));
            List<Integer> entities = new ArrayList<>();
            RenderableManager renderables = engine.getRenderableManager();
            for (int entity : powertrain.getRenderableEntities()) {
                if (within(entity, hidden, transforms)) continue;
                entities.add(entity);
                int node = renderables.getInstance(entity);
                renderables.setCastShadows(node, false);
            }
            powerEntities = NativeSceneModel.ints(entities);
            scene.addEntities(powerEntities);
            if (ghostMatched) scene.addEntities(ghostAsset.getRenderableEntities());
            updateGhostHeight();
            changedPower = true;
        }
        requestFrame();
    }

    private static boolean within(int entity, Set<Integer> hidden, TransformManager transforms) {
        for (int current = entity; current != 0; current = transforms.getParent(transforms.getInstance(current))) {
            if (hidden.contains(current)) return true;
        }
        return false;
    }

    private void updateGhostHeight() {
        if (ghostAsset == null || model == null) return;
        Matrix.setIdentityM(transform, 0);
        Matrix.translateM(transform, 0, 0, rideHeight * model.unitsPerMeter / 1000f, 0);
        TransformManager transforms = engine.getTransformManager();
        transforms.setTransform(transforms.getInstance(ghostAsset.getRoot()), transform);
    }

    void setNight(boolean night) {
        if (this.night == night) return;
        this.night = night;
        exposureDirty = true;
        updateWindowReflections();
        updateRimReflections();
        invalidateWheelBlur(false);
        requestFrame();
    }

    void setKeepDayLighting(boolean keep) {
        if (keepDayLighting == keep) return;
        keepDayLighting = keep;
        exposureDirty = true;
        updateWindowReflections();
        updateRimReflections();
        invalidateWheelBlur(false);
        requestFrame();
    }

    // Match the Web viewer's daylight midtones without changing persisted values
    // or the dim scene. Use the same calibration in wheel and thumbnail captures.
    private float cameraExposure() {
        return equirectangular || (night && !keepDayLighting) ? exposure : 1.25f * exposure;
    }

    void setExposure(float exposure) {
        if (!Float.isFinite(exposure)) return;
        this.exposure = NativeSceneState.clamp(exposure, 0.3f, 1.8f);
        if (camera != null) camera.setExposure(16f, 1 / 125f, 100f * cameraExposure());
        invalidateWheelBlur(false);
        requestFrame();
    }

    void setLightIntensity(float value) {
        if (!Float.isFinite(value)) return;
        lightIntensity = NativeSceneState.clamp(value, 0, 6);
        exposureDirty = true;
        invalidateWheelBlur(false);
        requestFrame();
    }

    void setPowerPreview(boolean preview) {
        if (powerPreview == preview) return;
        powerPreview = preview;
        changedPower = true;
        requestFrame();
    }

    float motionSpeedKmh() { return vehicle.motionSpeedKmh(); }
    int automaticLamps() { return automaticLamps; }
    int steeringTenths() { return vehicle.steeringTenths(); }
    NativeSceneState.OpeningTargets openingTargets() { return vehicle.openingTargets; }

    void setSpeed(float speed) {
        if (vehicle.setSpeedPreview(speed)) {
            changedPower = true;
            requestFrame();
        }
    }

    void setSteering(float steering) {
        if (vehicle.setSteeringPreview(steering)) requestFrame();
    }

    void setPaint(int color) {
        paint = color;
        if (model != null) model.paint(color);
        requestFrame();
    }

    void setPaintFinish(float metalness, float roughness) {
        if (!Float.isFinite(metalness) || !Float.isFinite(roughness)) return;
        paintMetallic = NativeSceneState.clamp(metalness, 0f, 1f);
        paintRoughness = NativeSceneState.clamp(roughness, 0, 1f);
        if (model != null) model.paintFinish(paintMetallic, paintRoughness);
        requestFrame();
    }

    void setPlate(String plate, boolean visible) {
        boolean changedText = !this.plate.equals(plate);
        boolean changedVisibility = plateVisible != visible;
        if (!changedText && !changedVisibility) return;
        this.plate = plate;
        plateVisible = visible;
        if (geometry != null && visible) geometry.setPlate(plateTexture, plate, assets);
        if (model != null && changedVisibility) model.setPlateVisible(visible);
        requestFrame();
    }

    void setWindowTint(float percent) {
        if (!Float.isFinite(percent)) return;
        tint = NativeSceneState.clamp(percent, 0f, 100f);
        if (model != null) model.tint(tint);
        requestFrame();
    }

    void setRideHeightMm(float mm) {
        if (!Float.isFinite(mm)) return;
        rideHeight = NativeSceneState.clamp(mm, -90f, 90f);
        cameraDirty = true;
        updateGhostHeight();
        requestFrame();
    }

    void setVehicleSignal(NativeSceneState.Signal key, String value) {
        if (key == null) return;
        boolean powerSignal = key.reportsPower();
        long now = powerSignal ? SystemClock.elapsedRealtimeNanos() : System.nanoTime();
        boolean wasPowerPreview = xrayVisible && powerPreview && !vehicle.hasPowerData();
        boolean changed = vehicle.signal(key, value, now);
        if (!changed && !(wasPowerPreview && vehicle.hasPowerData())) return;
        if (powerSignal) {
            if (!xrayVisible) return;
            // The x-ray has no electrical readout, but the first real sample ends the demo.
            if (!wasPowerPreview && (key == NativeSceneState.Signal.BATTERY_VOLTS
                    || key == NativeSceneState.Signal.BATTERY_AMPS)) return;
            changedPower = true;
        }
        requestFrame();
    }

    void setOpening(int panel, float fraction) {
        if (vehicle.setOpening(panel, fraction)) requestFrame();
    }

    void setOpeningFromSlider(int panel, float fraction) {
        if (vehicle.setOpening(panel, fraction, true)) requestFrame();
    }

    void resetVehicleSession() {
        vehicle.resetVehicleSession();
        changedPower = true;
        requestFrame();
    }

    void beginRoofGesture(int panel) {
        vehicle.beginRoofGesture(panel);
    }

    void setOpeningFromCommand(int panel, float fraction, boolean manual) {
        if (vehicle.setOpeningCommand(panel, fraction, manual, System.nanoTime())) requestFrame();
    }

    void setHotspots(boolean visible) {
        hotspots = visible;
        projectedAnchors = null;
        synchronized (hotspotPoints) {
            Arrays.fill(hotspotPoints, -1f);
        }
        requestFrame();
    }

    void copyHotspots(float[] target) {
        synchronized (hotspotPoints) {
            System.arraycopy(hotspotPoints, 0, target, 0, hotspotPoints.length);
        }
    }

    void setFogAssignments(String saved) {
        if (fogAssignments.equals(saved)) return;
        fogAssignments = saved;
        if (model!=null) {
            model.setFogAssignments(saved);
            requestFrame();
        }
    }

    // Filament resolves a single pixel on demand. A background tap never requires
    // copying the texture to the UI thread or keeping a CPU copy of the GLB.
    void pickBody(float x, float y, Consumer<Boolean> completion) {
        if (released || !running || swapChain == null || model == null || xrayVisible || pendingLens != null) {
            mainHandler.post(() -> completion.accept(false));
            return;
        }
        if (pendingBodyHit != null) finishBodyHit(false);
        NativeSceneModel current = model;
        int layoutWidth = width, layoutHeight = height;
        int token = ++pickGeneration;
        pendingBodyHit = completion;
        handler.postDelayed(bodyHitTimeout, 2000);
        // Releasing an orbit can restore full resolution before the next successful
        // beginFrame. Map the tap only when the target viewport is final.
        submitBodyHit = () -> {
            if (current != model || xrayVisible || layoutWidth != width || layoutHeight != height) {
                finishBodyHit(false);
                return;
            }
            Viewport viewport = view.getViewport();
            int px = NativeLensPick.bufferPixel(x, width, viewport.width);
            int py = viewport.height - 1 - NativeLensPick.bufferPixel(y, height, viewport.height);
            view.setTransparentPickingEnabled(true);
            view.pick(px, py, handler, result -> {
                if (released || token != pickGeneration) return;
                finishBodyHit(current == model && current.containsBodyPart(result.renderable));
            });
        };
        requestFrame();
    }

    private void finishBodyHit(boolean hit) {
        Consumer<Boolean> completion = pendingBodyHit;
        if (completion == null) return;
        pendingBodyHit = null;
        submitBodyHit = null;
        pickGeneration++;
        handler.removeCallbacks(bodyHitTimeout);
        view.setTransparentPickingEnabled(false);
        mainHandler.post(() -> completion.accept(hit));
    }

    void cancelLensPick() {
        finishBodyHit(false);
        pickGeneration++;
        if (pendingLens==null) return;
        handler.removeCallbacks(lensTimeout);
        pendingLens = null;
        view.setTransparentPickingEnabled(false);
    }

    private void finishLensPick(String result) {
        Consumer<String> completion = pendingLens;
        cancelLensPick();
        if (completion!=null) mainHandler.post(() -> completion.accept(result));
    }

    void pickLens(String group,float x,float y,Consumer<String> completion) {
        finishBodyHit(false);
        if (released || !running || model==null || xrayVisible || cameraMoving || pendingLens!=null) {
            mainHandler.post(() -> completion.accept(null));
            return;
        }
        NativeSceneModel current = model;
        Viewport viewport = view.getViewport();
        NativeLensPick pick = new NativeLensPick(viewport.width,viewport.height,framePose[6],framePose[7]);
        camera.getProjectionMatrix(pick.projection);
        camera.getViewMatrix(pick.view);
        int px = NativeLensPick.bufferPixel(x, width, pick.width);
        int py = pick.height - 1 - NativeLensPick.bufferPixel(y, height, pick.height);
        int token = ++pickGeneration;
        pendingLens = completion;
        view.setTransparentPickingEnabled(true);
        handler.postDelayed(lensTimeout,2000);
        view.pick(px,py,handler,result -> {
            if (released || token!=pickGeneration) return;
            float[] point = pick.ray(result.fragCoords);
            String selected = null;
            if (current==model && result.renderable!=0 && point!=null) {
                selected = model.assignFog(group,result.renderable,point,fogAssignments);
                if (selected!=null) {
                    fogAssignments = selected;
                    requestFrame();
                }
            }
            finishLensPick(selected);
        });
        requestFrame();
    }

    private void updateHotspots() {
        if (!hotspots) return;
        // Anchors are fixed at model construction. A camera write invalidates this snapshot.
        int flags = xrayVisible ? 1 << HOTSPOT_PANELS.length : 0;
        for (int i = 0; i < HOTSPOT_PANELS.length; i++) {
            if (hotspotIsOpen(HOTSPOT_PANELS[i])) flags |= 1 << i;
        }
        if (projectedAnchors == model.hotspotPositions && projectedWidth == width && projectedHeight == height
                && projectedRide == rideHeight && projectedFlags == flags) return;
        projectedAnchors = model.hotspotPositions;
        projectedWidth = width;
        projectedHeight = height;
        projectedRide = rideHeight;
        projectedFlags = flags;
        camera.getViewMatrix(viewMatrix);
        camera.getProjectionMatrix(projectionMatrix);
        camera.getPosition(cameraPosition);
        NativeSceneGeometry.Bounds bounds = model.bounds;
        boolean left = cameraPosition[2] >= bounds.z();
        float ride = rideHeight * model.unitsPerMeter / 1000f;
        float[] positions = model.hotspotPositions;
        synchronized (hotspotPoints) {
            Arrays.fill(hotspotPoints, -1f);
            for (int i = 0; i < HOTSPOT_PANELS.length; i++) {
                int panel = HOTSPOT_PANELS[i];
                if (xrayVisible && panel != NativeSceneState.XRAY) continue;
                int point = panel * 3;
                int partner = point;
                if (panel == NativeSceneState.WINDOWS) {
                    if (!left) point += 3;
                    partner = point + 6;
                } else if (panel == NativeSceneState.ROOF) {
                    partner = NativeSceneState.SHADE * 3;
                }
                if (!hasHotspotAnchor(positions, point)) point = partner;
                if (!hasHotspotAnchor(positions, partner)) partner = point;
                float x;
                float y;
                float z;
                if (hasHotspotAnchor(positions, point)) {
                    x = (positions[point] + positions[partner]) * 0.5f;
                    y = (positions[point + 1] + positions[partner + 1]) * 0.5f;
                    z = (positions[point + 2] + positions[partner + 2]) * 0.5f;
                } else if (panel == NativeSceneState.TRUNK) {
                    x = bounds.maxX - bounds.width() * 0.03f;
                    y = bounds.y() + bounds.height() * 0.14f;
                    z = bounds.z();
                } else if (panel == NativeSceneState.WINDOWS) {
                    x = bounds.x() + bounds.width() * 0.02f;
                    y = bounds.y() + bounds.height() * 0.16f;
                    z = bounds.z() + (left ? 0.38f : -0.38f) * bounds.depth();
                } else {
                    x = bounds.x();
                    y = bounds.maxY;
                    z = bounds.z();
                }
                y += ride;
                double viewX = viewMatrix[0] * x + viewMatrix[4] * y + viewMatrix[8] * z + viewMatrix[12];
                double viewY = viewMatrix[1] * x + viewMatrix[5] * y + viewMatrix[9] * z + viewMatrix[13];
                double viewZ = viewMatrix[2] * x + viewMatrix[6] * y + viewMatrix[10] * z + viewMatrix[14];
                double clipX = projectionMatrix[0] * viewX + projectionMatrix[4] * viewY
                        + projectionMatrix[8] * viewZ + projectionMatrix[12];
                double clipY = projectionMatrix[1] * viewX + projectionMatrix[5] * viewY
                        + projectionMatrix[9] * viewZ + projectionMatrix[13];
                double w = projectionMatrix[3] * viewX + projectionMatrix[7] * viewY
                        + projectionMatrix[11] * viewZ + projectionMatrix[15];
                // Filament returns the user projection before Camera.setShift. Apply the
                // same screen-space shift as the live camera, including pan and flight.
                clipX += (2.0 * framePose[6] - 1.0) * w;
                clipY += (1.0 - 2.0 * framePose[7]) * w;
                // A marker may still overlap the viewport after its centre leaves it.
                // The view clips in pixels using the same size at every zoom level.
                if (w <= 0) continue;
                int screen = i * HOTSPOT_STRIDE;
                hotspotPoints[screen] = (float) (width * (clipX / w + 1) / 2);
                hotspotPoints[screen + 1] = (float) (height * (1 - clipY / w) / 2);
                hotspotPoints[screen + 2] = (flags & (1 << i)) != 0 ? 1f : 0f;
            }
        }
        hotspotsChanged.run();
    }

    private static boolean hasHotspotAnchor(float[] positions, int index) {
        return positions[index] != 0 || positions[index + 1] != 0 || positions[index + 2] != 0;
    }

    private boolean hotspotIsOpen(int panel) {
        if (panel == NativeSceneState.XRAY) return xray;
        if (panel == NativeSceneState.TRUNK) return vehicle.opening[panel] > 0.02f;
        if (panel == NativeSceneState.ROOF) {
            return vehicle.opening[NativeSceneState.ROOF] > 0.02f || vehicle.opening[NativeSceneState.SHADE] > 0.02f;
        }
        for (int i = 0; i < 4; i++) {
            if (vehicle.opening[i] > 0.02f || vehicle.opening[NativeSceneState.WINDOWS + i] > 0.02f) return true;
        }
        return false;
    }

    void setLight(String light, boolean enabled) {
        if (light == null) return;
        int flag;
        switch (light) {
            case "headlight": flag = NativeSceneState.LOW; break;
            case "highbeam": flag = NativeSceneState.HIGH; break;
            case "position": flag = NativeSceneState.POSITION; break;
            case "fogFront": flag = NativeSceneState.FOG_FRONT; break;
            case "fogRear": flag = NativeSceneState.FOG_REAR; break;
            case "turnL": flag = NativeSceneState.LEFT; break;
            case "turnR": flag = NativeSceneState.RIGHT; break;
            case "hazard": flag = NativeSceneState.HAZARD; break;
            case "brake": flag = NativeSceneState.BRAKE; break;
            case "reverse": flag = NativeSceneState.REVERSE; break;
            case "ready": flag = NativeSceneState.READY; break;
            default: return;
        }
        if (vehicle.setLight(flag, enabled, System.nanoTime())) requestFrame();
    }

    private enum EnvironmentPhase { SELECTED, LOADING, INSTALLED, FAILED, SUPERSEDED }

    private final class EnvironmentLoad {
        private EnvironmentPhase phase = EnvironmentPhase.SELECTED;
        private String selected, installed;
        private Consumer<AssetLoad> completion;

        EnvironmentLoad(String selected, String installed, Consumer<AssetLoad> completion) {
            this.selected = selected;
            this.installed = installed;
            this.completion = completion;
        }

        void transition(EnvironmentPhase next) {
            assert this == environment && phase != EnvironmentPhase.SUPERSEDED;
            if (next == EnvironmentPhase.LOADING) {
                assert !released && phase == EnvironmentPhase.SELECTED;
                phase = next;
                return;
            }
            AssetLoad result;
            if (next == EnvironmentPhase.SUPERSEDED) {
                result = AssetLoad.SUPERSEDED;
            } else {
                assert !released && phase == EnvironmentPhase.LOADING;
                if (next == EnvironmentPhase.INSTALLED) {
                    installed = selected;
                    result = AssetLoad.INSTALLED;
                } else {
                    assert next == EnvironmentPhase.FAILED;
                    if (installed != null) selected = installed;
                    result = AssetLoad.FAILED;
                }
            }
            phase = next;
            Consumer<AssetLoad> callback = completion;
            completion = null;
            if (callback != null) mainHandler.post(() -> callback.accept(result));
        }
    }

    private void selectEnvironment(String name, Consumer<AssetLoad> completion) {
        environment.transition(EnvironmentPhase.SUPERSEDED);
        environment = new EnvironmentLoad(name, environment.installed, completion);
    }

    private EnvironmentLoad beginEnvironment() {
        environment.transition(EnvironmentPhase.LOADING);
        return environment;
    }

    void setEnvironment(String name) {
        if (released || name == null || name.equals(environment.selected)) return;
        selectEnvironment(name, null);
        if (engine != null) loadEnvironment();
    }

    void setCustomHdri(String id, InputSource source, Consumer<AssetLoad> completion) {
        if (completion == null && id.equals(environment.selected)) return;
        if (!initialize()) {
            if (completion != null) mainHandler.post(() -> completion.accept(AssetLoad.FAILED));
            return;
        }
        selectEnvironment(id, completion);
        final EnvironmentLoad generation = beginEnvironment();
        environmentIo.execute(() -> {
            if (generation != environment) return;
            ByteBuffer prepared = null;
            try (InputStream input = source.open()) {
                ByteBuffer data = NativeSceneAssets.readImportedEnvironment(input);
                ensureHdrUtils();
                prepared = data;
            } catch (IOException | RuntimeException exception) {
                Log.w(TAG, prepared == null ? "Could not read the imported HDR environment"
                        : "Could not close the imported HDR stream");
            }
            // A close failure cannot invalidate prepared pixels or queue a second result.
            ByteBuffer result = prepared;
            handler.post(() -> finishEnvironment(generation, result, false));
        });
    }

    private void loadEnvironment() {
        final EnvironmentLoad generation = beginEnvironment();
        final String name = generation.selected;
        environmentIo.execute(() -> {
            if (generation != environment) return;
            try {
                boolean cube = "dyad".equals(name) || "studio".equals(name);
                ByteBuffer data;
                if ("dyad".equals(name)) data = NativeSceneAssets.readCube(assets);
                else if ("studio".equals(name)) data = NativeSceneStudioLight.cubemap(NativeSceneAssets.CUBE_SIZE);
                else {
                    data = NativeSceneAssets.maskHorizon(NativeSceneAssets.readEnvironment(assets, name));
                    ensureHdrUtils();
                }
                handler.post(() -> finishEnvironment(generation, data, cube));
            } catch (IOException exception) {
                Log.d(TAG, "Environment asset unavailable: " + name);
                handler.post(() -> finishEnvironment(generation, null, false));
            }
        });
    }

    // Dyad and Studio use core Filament cubemaps. Load the HDR decoder's JNI
    // only for equirectangular data, before handing it to the render thread.
    private void ensureHdrUtils() throws IOException {
        if (hdrUtilsReady) return;
        try {
            Utils.INSTANCE.init();
            hdrUtilsReady = true;
        } catch (RuntimeException | LinkageError failure) {
            throw new IOException("HDR decoder unavailable", failure);
        }
    }

    private void finishEnvironment(EnvironmentLoad generation, ByteBuffer data, boolean cubemap) {
        if (released || generation != environment) return;
        assert generation.phase == EnvironmentPhase.LOADING : "duplicate environment result";
        boolean installed = data != null && installEnvironment(data, cubemap);
        generation.transition(installed ? EnvironmentPhase.INSTALLED : EnvironmentPhase.FAILED);
        if (!installed && generation.installed == null && !"dyad".equals(generation.selected)) {
            setEnvironment("dyad");
            return;
        }
        logRestore("environment settled");
        requestFrame();
    }

    private boolean installEnvironment(ByteBuffer data, boolean cubemap) {
        try {
            if (cubemap) {
                int size = NativeSceneAssets.CUBE_SIZE;
                Texture output = new Texture.Builder().width(size).height(size).levels(6)
                        .sampler(Texture.Sampler.SAMPLER_CUBEMAP).format(Texture.InternalFormat.R11F_G11F_B10F)
                        .build(engine);
                int[] offsets = new int[6];
                for (int i = 0; i < 6; i++) offsets[i] = i * size * size * 3 * Float.BYTES;
                Texture.PrefilterOptions options = new Texture.PrefilterOptions();
                options.sampleCount = 32;
                output.generatePrefilterMipmap(engine,
                        new Texture.PixelBufferDescriptor(data, Texture.Format.RGB, Texture.Type.FLOAT), offsets, options);
                setReflections(output, false);
                clearReflectionPaint();
            } else {
                return installEquirectangular(data);
            }
            return true;
        } catch (RuntimeException exception) {
            Log.w(TAG, "Could not initialize the scene reflections", exception);
            return false;
        }
    }

    private boolean installEquirectangular(ByteBuffer data) {
        Texture hdr = HDRLoader.INSTANCE.createTexture(engine, data, new HDRLoader.Options());
        if (hdr == null) return false;
        IBLPrefilterContext context = new IBLPrefilterContext(engine);
        IBLPrefilterContext.EquirectangularToCubemap converter = new IBLPrefilterContext.EquirectangularToCubemap(context);
        IBLPrefilterContext.SpecularFilter filter = new IBLPrefilterContext.SpecularFilter(context);
        Texture cube = null;
        try {
            cube = converter.run(hdr);
            setReflections(filter.run(cube), true);
            if (reflectionPaint == null) reflectionPaint = new NativeSceneReflectionPaint(engine, assets);
            bindReflectionPaint();
            return true;
        } finally {
            filter.destroy();
            converter.destroy();
            context.destroy();
            if (cube != null) engine.destroyTexture(cube);
            engine.destroyTexture(hdr);
        }
    }

    private void bindReflectionPaint() {
        if (model == null || reflectionPaint == null) return;
        try {
            model.installReflectionPaint(reflectionPaint, paint, paintMetallic, paintRoughness, reflectionPhase);
        } catch (IOException | RuntimeException exception) {
            clearReflectionPaint();
            Log.w(TAG, "Could not install the animated paint reflections", exception);
        }
    }

    private void clearReflectionPaint() {
        if (reflectionPaint == null) return;
        if (model != null) model.restoreReflectionPaint();
        reflectionPaint.release();
        reflectionPaint = null;
        reflectionPhase = 0f;
    }

    private void updateWindowReflections() {
        if (model != null) model.windowReflectionGain(NativeSceneWindowGlass.reflectionGain(night && !keepDayLighting));
    }

    private void setReflections(Texture texture, boolean fromHdr) {
        IndirectLight.Builder builder = new IndirectLight.Builder()
                .irradiance(1, new float[] {0.62f, 0.68f, 0.76f})
                .intensity(night && !keepDayLighting ? NativeSceneWindowGlass.DIM_IBL : NativeSceneWindowGlass.DAY_IBL);
        if (texture != null) builder.reflections(texture);
        IndirectLight light = builder.build(engine);
        scene.setIndirectLight(light);
        if (ambient != null) engine.destroyIndirectLight(ambient);
        if (environmentTexture != null) engine.destroyTexture(environmentTexture);
        ambient = light;
        environmentTexture = texture;
        if (equirectangular != fromHdr) {
            equirectangular = fromHdr;
            exposureDirty = true;
        }
        invalidateWheelBlur(false);
        requestFrame();
    }

    void setCameraFov(float degrees) {
        if (!Float.isFinite(degrees)) return;
        cameraFov = NativeSceneState.clamp(degrees, 15f, 60f);
        cameraDirty = true;
        requestFrame();
    }

    void setGroundShadow(NativeSceneGroundShadow options) {
        if (groundShadow.matches(options)) return;
        boolean needsTexture = !groundAnimated || groundShadow.soft != options.soft;
        groundShadow = options;
        if (model != null && needsTexture) uploadGroundShadow(null);
        if (groundAnimated) groundProgress[4] = -1f;
        requestFrame();
    }

    private boolean needsOpeningShadows() {
        if (xrayVisible) return false;
        for (int i = 0; i < groundProgress.length; i++) {
            if (vehicle.opening[i] > 0f || vehicle.target[i] > 0f) return true;
        }
        return false;
    }

    private void readGround(Request request, boolean openBody, boolean needsProgram) throws IOException {
        String name = "scene-ground/" + request.path.substring(0, request.path.length() - 4) + ".bin";
        try (InputStream input = assets.open(name, AssetManager.ACCESS_STREAMING)) {
            request.groundProfile = new NativeSceneGroundShadow.Profile(input, openBody);
            request.groundPixels = request.groundProfile.pixels(request.groundOptions, request.groundProfile.animated);
        }
        if (needsProgram && request.groundProfile.animated) request.groundProgram = readGroundProgram();
    }

    private ByteBuffer readGroundProgram() {
        try (InputStream shader = assets.open("materials/ground-motion.filamat")) {
            return NativeSceneAssets.readImported(shader);
        } catch (IOException missing) {
            Log.w(TAG, "Using separate opening shadows", missing);
            return null;
        }
    }

    private void buildGroundMaterial(ByteBuffer program) {
        if (groundMaterial != null || program == null) return;
        try {
            groundMaterial = new Material.Builder().payload(program, program.remaining()).build(engine);
        } catch (RuntimeException error) {
            Log.w(TAG, "Using separate opening shadows", error);
        }
    }

    // Schedule only after TextureView has received a complete model. A first-use
    // shader compile in the middle of door travel can otherwise stall several frames.
    void prepareGroundMaterial() {
        if (released || groundMaterial != null || groundLoading || groundUnavailable
                || groundProfile == null || !groundProfile.hasOpenings) return;
        assetIo.execute(() -> {
            ByteBuffer program = readGroundProgram();
            handler.post(() -> {
                if (released || groundMaterial != null || program == null) return;
                buildGroundMaterial(program);
                if (groundMaterial != null) {
                    groundMaterial.compile(Material.CompilerPriorityQueue.LOW, 0, handler, null);
                    engine.flush();
                }
            });
        });
    }

    private void requestOpeningShadows() {
        if (groundAnimated || groundLoading || groundUnavailable || groundProfile == null
                || !groundProfile.hasOpenings || !needsOpeningShadows()) return;
        NativeSceneGroundShadow.Profile source = groundProfile;
        Request request = new Request(BODY, installedBody, false);
        request.groundOptions = groundShadow;
        boolean needsProgram = groundMaterial == null;
        groundLoading = true;
        assetIo.execute(() -> {
            try {
                readGround(request, true, needsProgram);
            } catch (IOException missing) {
                request.groundProfile = null;
                Log.w(TAG, "Using separate opening shadows", missing);
            }
            handler.post(() -> {
                if (released || source != groundProfile) return;
                groundLoading = false;
                if (request.groundProfile != null) installGround(request);
                if (!groundAnimated) groundUnavailable = true;
                requestFrame();
            });
        });
    }

    private void installGround(Request request) {
        groundProfile = request.groundProfile;
        buildGroundMaterial(request.groundProgram);
        boolean atlas = groundProfile != null && groundProfile.animated;
        boolean animate = atlas && groundMaterial != null;
        if (atlas && !animate) groundUnavailable = true;
        if (animate) model.hideOpeningShadows();
        if (shadow == null || groundAnimated != animate) {
            geometry.destroy(shadow);
            if (shadowTexture != null) engine.destroyTexture(shadowTexture);
            int size = NativeSceneGroundShadow.SIZE;
            if (animate) {
                shadowTexture = new Texture.Builder().width(size).height(size * NativeSceneGroundShadow.Profile.TILES)
                        .levels(1).format(Texture.InternalFormat.RGBA8).build(engine);
                shadow = geometry.ground(groundMaterial.createInstance(), shadowTexture);
            } else {
                shadowTexture = geometry.texture(size, size);
                shadow = geometry.quad("Ground contact shadow", shadowTexture, true);
            }
            groundAnimated = animate;
        }
        Arrays.fill(groundProgress, -1f);
        uploadGroundShadow(atlas == animate && groundShadow.matches(request.groundOptions) ? request.groundPixels : null);
        updateGround();
    }

    private void uploadGroundShadow(ByteBuffer prepared) {
        if (prepared == null) prepared = groundProfile == null ? groundShadow.pixels() : groundProfile.pixels(groundShadow, groundAnimated);
        shadowTexture.setImage(engine, 0, new Texture.PixelBufferDescriptor(prepared,
                Texture.Format.RGBA, Texture.Type.UBYTE));
    }

    private void updateOpeningShadows() {
        if (!groundAnimated) {
            model.updateOpeningShadows(vehicle, groundShadow);
            return;
        }
        boolean changed = false;
        for (int i = 0; i < groundProgress.length; i++) {
            float p = xrayVisible ? 0f : vehicle.opening[i];
            if (p == groundProgress[i]) continue;
            groundProgress[i] = p;
            changed = true;
        }
        if (!changed) return;
        shadow.material.setParameter("doors", groundProgress[0], groundProgress[1], groundProgress[2], groundProgress[3]);
        shadow.material.setParameter("hatchGainContact", groundProgress[4], groundShadow.gain, groundShadow.contact);
    }

    void setOrthographic(boolean enabled) {
        if (orthographic == enabled) return;
        orthographic = enabled;
        cameraDirty = true;
        requestFrame();
    }

    void setEventCamera(boolean enabled) {
        if (eventCamera == enabled) return;
        eventCamera = enabled;
        dismissedEventPreset = null;
        if (!enabled) restoreEventCamera();
        requestFrame();
    }

    void setCameraCycle(boolean enabled) {
        if (cameraCycle == enabled) return;
        cameraCycle = enabled;
        automation.resetCycle();
        requestFrame();
    }

    private NativeSceneCameraPose currentCameraPose() {
        return new NativeSceneCameraPose(azimuth, elevation, zoom, panX, panY);
    }

    void saveDesktopCamera(String encoded) {
        setCameraSlot("desktop", encoded);
        // The saved home is independent of the preset it was captured from.
        clearCameraSelection();
    }

    private void clearCameraSelection() {
        selectedCamera = null;
        presetSelected = false;
        activeCameraPreset = null;
    }

    void setCameraSlot(String slot, String encoded) {
        if (slot == null || slot.isEmpty()) return;
        NativeSceneCameraPose pose;
        if (encoded != null && encoded.trim().startsWith("{")) {
            try {
                JSONObject legacy = new JSONObject(encoded);
                pose = NativeSceneCameraPose.fromLegacy(
                        (float) (legacy.getDouble("f") - legacy.optDouble("tf", 0)),
                        (float) (legacy.getDouble("r") - legacy.optDouble("tr", 0)),
                        (float) (legacy.getDouble("y") - legacy.optDouble("ty", 0)),
                        (float) legacy.optDouble("px", 0), (float) legacy.optDouble("py", 0));
            } catch (JSONException invalid) {
                pose = null;
            }
        } else {
            pose = NativeSceneCameraPose.decode(encoded);
        }
        if (pose == null) {
            cameraSlots.remove(slot);
            if (slot.equals(selectedCamera)) clearCameraSelection();
        } else cameraSlots.put(slot, pose);
    }

    void setCenterOffset(float x, float y) {
        if (!Float.isFinite(x) || !Float.isFinite(y)) return;
        centerX = NativeSceneState.clamp(x, 0.12f, 0.88f);
        centerY = NativeSceneState.clamp(y, 0.15f, 0.85f);
        cameraDirty = true;
        requestFrame();
    }

    void setCenterOffset(float x, float y, float gap) {
        layoutGap = NativeSceneState.clamp(gap, .01f, 1);
        setCenterOffset(x,y);
    }

    String activeCameraPreset() { return activeCameraPreset; }

    void setCameraPreset(String preset) {
        if (restoredPose != null) return;
        NativeSceneCameraPose pose = getCameraPreset(preset);
        if (pose == null) return;
        dismissEventCamera();
        selectedCamera = preset;
        boolean desktop = "desktop".equals(preset);
        presetSelected = !desktop && !"home".equals(preset);
        flyCamera(pose, desktop ? 0.85f : 1.05f, desktop);
    }

    void holdDesktopCamera() {
        if (restoredPose != null) return;
        desktopFlight = 0;
        desktopCameraHeld = true;
        flight = null;
        drag.cancel();
    }

    void flyDesktopCamera(String preset, int request) {
        desktopCameraHeld = false;
        if (restoredPose != null) return;
        NativeSceneCameraPose pose = getCameraPreset(preset);
        if (pose == null) pose = getCameraPreset("home");
        desktopFlight = request;
        dismissEventCamera();
        selectedCamera = preset;
        presetSelected = false;
        flyCamera(pose, 0.85f, true);
    }

    void finishDesktopCamera() {
        if (!desktopCameraHeld && desktopFlight == 0) return;
        desktopCameraHeld = false;
        desktopFlight = 0;
        requestFrame();
    }

    private NativeSceneCameraPose getCameraPreset(String preset) {
        if (preset == null) return null;
        NativeSceneCameraPose custom = cameraSlots.get(preset);
        NativeSceneCameraPose pose = custom != null ? custom : "home".equals(preset)
                ? NativeSceneCameraFraming.proceduralHome(layoutGap) : NativeSceneCameraFlight.preset(preset);
        if (pose == null || pose.webRadius == 0 || model == null) return pose;
        NativeSceneGeometry.Bounds bounds = model.bounds;
        double longest = Math.max(bounds.width(), Math.max(bounds.height(), bounds.depth()));
        double aspect = (double) Math.max(1, width) / Math.max(1, height);
        double room = fitDistance(bounds, aspect, pose.azimuth, pose.elevation, cameraFov, centerX, centerY, 1);
        return NativeSceneCameraFraming.forLayout(pose,longest,cameraFov,centerY,room);
    }

    void requestCameraThumbnail(String slot, Consumer<Bitmap> result) {
        NativeSceneCameraPose pose = "current".equals(slot) ? currentCameraPose() : getCameraPreset(slot);
        if (pose == null || released || model == null || needsModelReady || restoredPose != null
                || !running || swapChain == null || pendingThumbnail != null) {
            Log.d(TAG, "Camera thumbnail unavailable for " + slot);
            mainHandler.post(() -> result.accept(null));
            return;
        }
        pendingThumbnail = result;
        thumbnailPose = pose;
        ++thumbnailRequest;
        thumbnailDeadline = SystemClock.uptimeMillis() + 2_000;
        requestFrame();
        handler.postDelayed(cameraThumbnailPoll, 32);
    }

    private void drawCameraThumbnail() {
        NativeSceneCameraPose pose = thumbnailPose;
        if (pose == null) return;
        thumbnailPose = null;
        int request = thumbnailRequest;
        int generation = modelGeneration;
        boolean visibleShadow = shadow != null && shadow.visible;
        int openingShadows = model.hideOpeningShadows();
        int visibleWind = wind == null ? 0 : wind.hide();
        int visibleSignals = signalPools == null ? 0 : signalPools.hide();
        try {
            if (cameraThumbnail == null) cameraThumbnail = new NativeSceneCameraThumbnail(engine, scene);
            geometry.visible(shadow, false);
            NativeSceneGeometry.Bounds bounds = model.bounds;
            double distance = fitDistance(bounds, 1, pose.azimuth, pose.elevation, cameraFov, 0.5f, 0.5f, 1.12f);
            double centerY = bounds.y() + 0.0005 * rideHeight * model.unitsPerMeter;
            cameraThumbnail.capture(renderer, pose, bounds, distance, centerY, cameraFov, cameraExposure(), handler, pixels -> {
                if (pendingThumbnail == null || thumbnailRequest != request) return;
                Bitmap bitmap = null;
                try {
                    if (!released && modelGeneration == generation) bitmap = NativeSceneCameraThumbnail.bitmap(pixels);
                } catch (OutOfMemoryError ignored) {
                    // A missing tile leaves the preset available as text.
                }
                if (bitmap == null) Log.d(TAG, "Camera thumbnail readback contained no vehicle");
                completeCameraThumbnail(bitmap);
            });
        } catch (RuntimeException | OutOfMemoryError exception) {
            Log.w(TAG, "Could not generate a camera thumbnail", exception);
            completeCameraThumbnail(null);
        } finally {
            geometry.visible(shadow, visibleShadow);
            model.restoreOpeningShadows(openingShadows);
            if (wind != null) wind.restore(visibleWind);
            if (signalPools != null) signalPools.restore(visibleSignals);
        }
    }

    private void pollCameraThumbnail() {
        if (pendingThumbnail == null) return;
        if (released || SystemClock.uptimeMillis() >= thumbnailDeadline) {
            Log.d(TAG, "Camera thumbnail readback timed out");
            completeCameraThumbnail(null);
        } else {
            if (thumbnailPose == null) renderer.skipFrame(0);
            handler.postDelayed(cameraThumbnailPoll, 32);
        }
    }

    private void completeCameraThumbnail(Bitmap bitmap) {
        handler.removeCallbacks(cameraThumbnailPoll);
        Consumer<Bitmap> callback = pendingThumbnail;
        pendingThumbnail = null;
        thumbnailPose = null;
        if (callback != null) mainHandler.post(() -> callback.accept(bitmap));
    }

    private void flyCamera(NativeSceneCameraPose target, float duration, boolean easeInOut) {
        drag.cancel();
        NativeSceneCameraPose from = NativeSceneCameraPose.fromFrame(framePose);
        if (from == null) from = currentCameraPose();
        introActive = false;
        introRequested = false;
        introSettled = false;
        flight = new NativeSceneCameraFlight(from, target, duration, easeInOut);
        // Still latch a destination frame for the desktop and deferred X-ray callbacks.
        if (desktopFlight != 0 && flight.alreadyDisplayed(centerX, centerY, cameraFov, orthographic))
            flight.advance(duration);
        requestFrame();
    }

    void playIntro(String targetSlot, boolean skipped) {
        drag.cancel();
        if (restoredPose != null || suppressNextIntro) {
            suppressNextIntro = false;
            return;
        }
        if (model == null) {
            introRequested = true;
            requestedIntroTarget = targetSlot;
            requestedIntroSkip = skipped;
            return;
        }
        introRequested = false;
        introActive = true;
        introSettled = false;
        introElapsed = 0;
        introStartNanos = 0;
        introHold = skipped ? 1.1f : 4.1f;
        presetSelected = false;
        introPose = getCameraPreset(targetSlot);
        if (introPose == null) introPose = currentCameraPose();
        else selectedCamera = targetSlot;
        flight = null;
        requestFrame();
    }

    void setOrbitTouchActive(boolean active) {
        if (orbitTouchActive == active) return;
        orbitTouchActive = active;
        if (active && flight == null && restoredPose == null && !desktopCameraHeld && desktopFlight == 0)
            automation.startGesture();
        if (orbit) requestFrame();
    }

    void gesture(float dx, float dy, float distanceScale, boolean pan) {
        if (width <= 0 || height <= 0) return;
        if (restoredPose != null || desktopCameraHeld || desktopFlight != 0) return;
        if (introActive) {
            NativeSceneCameraPose shown = NativeSceneCameraPose.fromFrame(framePose);
            if (shown != null) {
                azimuth = shown.azimuth;
                elevation = shown.elevation;
                zoom = shown.zoom;
                panX = shown.panX;
                panY = shown.panY;
            }
            introActive = false;
        }
        introRequested = false;
        introSettled = false;
        flight = null;
        // Scroll has no pointer down. A move can also interrupt a newly started event.
        if (!orbitTouchActive || automation.inEvent()) automation.startGesture();
        presetSelected = false;
        drag.move(dx, dy, pan, width, height, distanceScale, framePose[8],
                model == null ? 0 : model.bounds.width(), orthographic);
        applyDrag();
        requestFrame();
    }

    private void applyDrag() {
        drag.advance();
        azimuth = (azimuth + drag.yaw) % 360f;
        elevation = NativeSceneState.clamp(elevation + drag.pitch,
                NativeSceneCameraPose.MIN_ELEVATION, NativeSceneCameraPose.MAX_ELEVATION);
        cameraDirty = true;
    }

    void restorePose(NativeSceneCameraPose pose, int request) {
        drag.cancel();
        restoreRequest = request;
        restoredPose = pose;
        restoreStarted = pose == null ? 0 : System.nanoTime();
        restoreFrameReported = false;
        if (pose != null) {
            introActive = false;
            introRequested = false;
            introSettled = false;
            suppressNextIntro = true;
            presetSelected = false;
            flight = null;
            azimuth = pose.azimuth;
            elevation = pose.elevation;
            zoom = pose.zoom;
            panX = pose.panX;
            panY = pose.panY;
            cameraDirty = true;
        }
        requestFrame();
    }

    void restoreDisplayed(int request) {
        if (restoreRequest != request) return;
        restoreRequest = 0;
        restoreStarted = 0;
        NativeSceneCameraPose pose = restoredPose;
        restoredPose = null;
        if (pose == null) return;
        if (!restoreFrameReported) {
            // A cancelled preview can release orbit before any restored frame
            // was submitted. Never reuse the previous camera's radius or eye.
            pose.seedFrame(framePose);
            eyeDistance = 0;
        }
        if (pose.hasFrame()) {
            cameraFov = pose.frameFov;
            orthographic = pose.frameOrthographic;
            panX = pose.frameX - centerX;
            panY = pose.frameY - centerY;
            if (model != null) {
                double aspect = (double) Math.max(1, width) / Math.max(1, height);
                zoom = (float) (fitDistance(model.bounds, aspect, azimuth, elevation, cameraFov, centerX,
                        centerY, 1) / pose.frameDistance);
            }
        }
        // A timeout can also release a preview while its assets are still loading.
        if (orbit || eventCamera || !restoreFrameReported) requestFrame();
    }

    private void logRestore(String stage) {
        if (restoreStarted != 0) Log.i("H6Native", "Restore " + stage + " "
                + (System.nanoTime() - restoreStarted) / 1_000_000L + " ms");
    }

    void setPerfMode(String mode) {
        resolution.setMode(mode);
        requestFrame();
    }

    private void setBufferScale(float scale) {
        if (surfaceTexture == null || width <= 0 || height <= 0 || bufferScale == scale) return;
        bufferScale = scale;
        int w = Math.max(1, Math.round(width * scale));
        int h = Math.max(1, Math.round(height * scale));
        surfaceTexture.setDefaultBufferSize(w, h);
        view.setViewport(new Viewport(0, 0, w, h));
    }

    private void requestFrame() {
        if (framePosted || !running || swapChain == null || released) return;
        framePosted = true;
        choreographer.postFrameCallback(frameCallback);
    }

    // Only idle frames schedule a timed wake. Continuous animation already
    // requests its next frame through Choreographer.
    private void cancelWake() {
        if (!wakePending) return;
        handler.removeCallbacks(blinkFrame);
        wakePending = false;
    }

    private void cancelFrame() {
        drag.cancel();
        orbitTouchActive = false;
        cancelWake();
        if (framePosted && choreographer != null) choreographer.removeFrameCallback(frameCallback);
        framePosted = false;
        lastTickNanos = 0;
        resolution.pause();
        if (introActive && introStartNanos != 0) {
            introElapsed = (System.nanoTime() - introStartNanos) / 1e9f;
            introStartNanos = 0;
        }
    }

    private boolean modelComplete() {
        return model != null && !needsModelReady && !groundLoading && requests[BODY] == null && requests[WHEELS] == null
                && appearanceGeneration == modelGeneration && environment.phase != EnvironmentPhase.LOADING
                && (!xray || xrayVisible || requests[POWERTRAIN] == null && requests[GHOST] == null);
    }

    private void draw(long time) {
        framePosted = false;
        if (!running || swapChain == null || released) return;
        if (model != null && requests[BODY] == null) requestOpeningShadows();
        // The saved image already covers this surface. Each asset completion schedules
        // a frame, so leave the GPU queue free until the restored frame can be used.
        if (restoredPose != null && !modelComplete()) return;
        long start = System.nanoTime();
        if (windowPacing != null && windowPacing.take(start)
                && xrayVisible && orbit && !orbitTouchActive && !drag.active() && !drag.pendingFrame()
                && flight == null && !introActive && !introRequested && restoredPose == null
                && !desktopCameraHeld && desktopFlight == 0 && !automation.inEvent() && pendingLens == null
                && !cameraDirty && !vehicle.openingsMoving() && lastTickNanos != 0 && modelComplete()) {
            // Let HWUI present its queued buffer. Keep lastTickNanos so the
            // next automatic update still advances by all of the elapsed time.
            measurements.deferFrame();
            requestFrame();
            return;
        }
        float dt = lastTickNanos == 0 ? 1 / 60f : Math.max(0f, (time - lastTickNanos) / 1e9f);
        lastTickNanos = time;
        boolean powerAnimated = false;
        if (model != null) {
            vehicle.applyExpiredOpeningEchoes(start);
            vehicle.advanceFrame(dt);
            model.pose(vehicle, rideHeight);
            updateOpeningShadows();
            if (reflectionPaint != null && !xrayVisible && vehicle.speed > 0.025f) {
                reflectionPhase = NativeSceneReflectionPaint.advance(reflectionPhase,
                        vehicle.reverse ? -vehicle.speed : vehicle.speed, dt);
                model.setReflectionPhase(reflectionPhase);
            }
            model.blurWheels(vehicle.wheelBlurOpacity, vehicle.wheelShutterMix, vehicle.wheelShutterArc);
            if (restoredPose == null && !desktopCameraHeld && desktopFlight == 0) {
                if (drag.prepareTick()) applyDrag();
                updateEventCamera(start);
                updateCameraCycle(dt);
            }
            updateCamera(dt, start);
            String active = presetSelected && !orbit && !automation.inEvent() && !introActive ? selectedCamera : null;
            if (activeCameraPreset != active) activeCameraPreset = active;
            updateHotspots();
            updateSceneLights(start);
            updateWind(dt);
            powerAnimated = updatePower(start);
        }
        boolean introOrbit = introActive && introElapsed >= introHold;
        boolean cameraBusy = model != null && !desktopCameraHeld && (flight != null || introOrbit
                || orbit && !orbitTouchActive && !introActive && restoredPose == null && desktopFlight == 0
                || drag.active());
        cameraMoving = cameraBusy || introActive;
        boolean moving = model != null && (vehicle.moving() || cameraBusy || powerAnimated);
        setBufferScale(resolution.scaleFor(start, moving, cameraBusy, vehicle.speed > 0));
        configureGlow();
        boolean rendered = renderer.beginFrame(swapChain, time);
        if (rendered) {
            drawCameraThumbnail();
            captureWheelBlur();
            if (glowSources != 0 && glow != null) {
                try {
                    glow.prepare(renderer,model,glowSources,framePose,vehicle.opening,rideHeight,
                            cameraBusy || vehicle.openingsMoving() || powerAnimated);
                } catch (RuntimeException failure) {
                    disableGlow(failure);
                }
            }
            if (submitBodyHit != null) {
                Runnable pick = submitBodyHit;
                submitBodyHit = null;
                pick.run();
            }
            renderer.render(view);
            if (wind != null) wind.composite(renderer,view.getViewport());
            if (glowSources != 0 && glow != null) glow.composite(renderer);
            long presentationTime = System.nanoTime();
            renderer.setPresentationTime(presentationTime);
            boolean completeModel = modelComplete();
            int settledFlight = flight == null && !desktopCameraHeld ? desktopFlight : 0;
            presentedFrames.record(presentationTime, restoreRequest, settledFlight, completeModel, xrayVisible, framePose);
            renderer.endFrame();
            drag.frameSubmitted();
            if (completeModel && restoreStarted != 0 && !restoreFrameReported) {
                restoreFrameReported = true;
                logRestore("frame submitted");
            }
            lastFrameSubmitNanos = System.nanoTime() - start;
            lastFrameNanos = time;
            renderedFrameCount++;
            measurements.recordFrame(time, lastFrameSubmitNanos);
            if (motionProbe != null && completeModel) motionProbe.accept(framePose, vehicle.opening, eyeDistance);
            if (model != null && !xrayVisible && !reportedFirstModelFrame) {
                reportedFirstModelFrame = true;
                Log.i("H6Native", "First model frame");
            }
            if (introSettled) {
                introSettled = false;
                Log.i("H6Native", "Intro finished");
            }
            if (moving) resolution.framePresented(time);
        } else measurements.skipFrame();
        cancelWake();
        if (moving || !rendered || pendingLens!=null || pendingBodyHit!=null) requestFrame();
        else {
            lastTickNanos = 0;
            long wait = Math.min(vehicle.nextLightChangeNanos(start, lastFrameSubmitNanos), vehicle.nextOpeningEchoNanos(start));
            if (wheelReadback.busy() && wheelBlurPolls++ < 4) wait = Math.min(wait, 34_000_000L);
            if (eventRestoreAt > start) wait = Math.min(wait, eventRestoreAt - start);
            if (nextDemoPowerNanos > start) wait = Math.min(wait, nextDemoPowerNanos - start);
            if (xrayVisible) wait = Math.min(wait, vehicle.nextPowerChangeNanos(SystemClock.elapsedRealtimeNanos()));
            if (introActive && introElapsed < introHold) {
                wait = Math.min(wait, (long) ((introHold - introElapsed) * 1e9));
            }
            if (model != null && wait < Long.MAX_VALUE) {
                wakePending = handler.postDelayed(blinkFrame, Math.max(1, wait / 1_000_000L));
            }
        }
    }

    private void updateEventCamera(long now) {
        if (!eventCamera || introActive || introRequested) return;
        String wanted = vehicle.eventCamera();
        if (!java.util.Objects.equals(wanted, dismissedEventPreset)) dismissedEventPreset = null;
        boolean driving = vehicle.drivingForCamera();
        boolean roofTravelling = "topSide".equals(wanted) && vehicle.roofMoving();
        boolean shouldHold = wanted != null && (!driving || roofTravelling);
        if (shouldHold) {
            eventRestoreAt = 0;
            if (wanted.equals(dismissedEventPreset) || !automation.enter(wanted)) return;
            if (preEventPose == null) {
                preEventPose = NativeSceneCameraFlight.eventReturnPose(flight, currentCameraPose());
            }
            flyCamera(getCameraPreset(wanted), 1.2f, false);
            return;
        }
        if (!automation.inEvent()) return;
        if (flight != null || (driving ? vehicle.roofMoving() : vehicle.openingsMoving())) {
            eventRestoreAt = 0;
            return;
        }
        if (eventRestoreAt == 0) eventRestoreAt = now + 2_000_000_000L;
        else if (now >= eventRestoreAt) restoreEventCamera();
    }

    private void dismissEventCamera() {
        dismissedEventPreset = automation.dismiss(eventCamera ? vehicle.eventCamera() : null);
        preEventPose = null;
        eventRestoreAt = 0;
    }

    private void restoreEventCamera() {
        NativeSceneCameraPose restore = automation.finish(preEventPose);
        preEventPose = null;
        eventRestoreAt = 0;
        if (restore == null) return;
        NativeSceneCameraPose preset = presetSelected ? getCameraPreset(selectedCamera) : null;
        if (preset != null) flyCamera(preset, 1.05f, false);
        else flyCamera(restore, 1.15f, false);
    }

    private void updateCameraCycle(float dt) {
        if (!cameraCycle || introActive || introRequested || flight != null) return;
        if (!automation.cycleDue(dt, vehicle.drivingForCamera())) return;
        String slot = NativeSceneCameraFlight.nextSlot(cameraSlots, selectedCamera);
        if (slot != null) setCameraPreset(slot);
    }

    private void updateCamera(float dt, long now) {
        if (desktopCameraHeld && restoredPose == null && !introActive && framePose[8] > 0) return;
        float shownAzimuth = azimuth;
        float shownElevation = elevation;
        float shownFov = cameraFov;
        float shownCenterX = centerX;
        float shownCenterY = centerY;
        float shownPanX = panX;
        float shownPanY = panY;
        boolean shownOrtho = orthographic;
        boolean automaticOrbit = false;
        double progress = -1;
        float flightProgress = 0;
        NativeSceneCameraFlight motion = flight;
        NativeSceneCameraPose exact = restoredPose != null && restoredPose.hasFrame() ? restoredPose : null;
        if (exact != null) {
            shownFov = exact.frameFov;
            shownCenterX = exact.frameX;
            shownCenterY = exact.frameY;
            shownPanX = 0;
            shownPanY = 0;
            shownOrtho = exact.frameOrthographic;
        } else if (introActive) {
            if (introStartNanos == 0) introStartNanos = now - (long) (introElapsed * 1e9);
            introElapsed = (now - introStartNanos) / 1e9f;
            progress = introProgress();
            shownAzimuth = (float) Math.toDegrees(introAzimuth(progress));
            shownElevation = (float) Math.toDegrees(introElevation(progress));
            shownFov = blend(INTRO_FOV, cameraFov, progress);
            shownCenterX = blend(0.5f, centerX, progress);
            shownCenterY = blend(0.5f, centerY, progress);
            shownPanX = blend(0, introPose.panX, progress);
            shownPanY = blend(0, introPose.panY, progress);
            if (progress >= 1) {
                azimuth = introPose.azimuth;
                elevation = introPose.elevation;
                zoom = introPose.zoom;
                panX = introPose.panX;
                panY = introPose.panY;
                introActive = false;
                introSettled = true;
            }
            shownOrtho = orthographic && !introActive;
            cameraDirty = true;
            Animator animator = model.asset.getInstance().getAnimator();
            if (animator.getAnimationCount() > 0) {
                animator.applyAnimation(0, Math.min(introElapsed, animator.getAnimationDuration(0)));
                animator.updateBoneMatrices();
            }
        } else if (motion != null) {
            flightProgress = motion.advance(dt);
            azimuth = motion.azimuth(flightProgress);
            elevation = blend(motion.from.elevation, motion.to.elevation, flightProgress);
            panX = motion.screenX(centerX, flightProgress) - centerX;
            panY = motion.screenY(centerY, flightProgress) - centerY;
            if (motion.from.hasFrame()) shownFov = blend(motion.from.frameFov, cameraFov, flightProgress);
            shownAzimuth = azimuth;
            shownElevation = elevation;
            shownPanX = panX;
            shownPanY = panY;
            cameraDirty = true;
        } else if (orbit && !orbitTouchActive && restoredPose == null && desktopFlight == 0) {
            // Resume auto-rotation as soon as the pointer lifts, while damping
            // consumes any remaining drag on top of the automatic movement.
            automaticOrbit = true;
            azimuth = (azimuth - dt * orbitDegreesPerSecond) % 360f;
            shownAzimuth = azimuth;
            cameraDirty = true;
        }
        if (!cameraDirty) return;
        cameraDirty = false;
        projectedAnchors = null;
        double aspect = (double) Math.max(1, width) / Math.max(1, height);
        double theta = Math.toRadians(shownAzimuth);
        double phi = Math.toRadians(shownElevation);
        double sin = Math.sin(theta);
        double cos = Math.cos(theta);
        double sinPhi = Math.sin(phi);
        double cosPhi = Math.cos(phi);
        NativeSceneGeometry.Bounds box = model.bounds;
        double verticalReach = Math.tan(Math.toRadians(shownFov) / 2);
        boolean orbitFrame = automaticOrbit || drag.pendingFrame();
        double distance;
        if (exact != null) {
            distance = exact.frameDistance;
        } else if (progress >= 0 && progress < 1) {
            double from = fitDistance(box, aspect, 0f, INTRO_FRONT_ELEVATION, INTRO_FOV, 0.5f, 0.5f, 1.26f);
            double to = fitDistance(box, aspect, introPose.azimuth, introPose.elevation, cameraFov,
                    centerX, centerY, introPose.zoom);
            distance = from + (to - from) * progress;
        } else if (motion != null) {
            double from = motion.from.hasFrame() ? motion.from.frameDistance : fitDistance(box, aspect,
                    motion.from.azimuth, motion.from.elevation, shownFov, centerX, centerY, motion.from.zoom);
            double to = fitDistance(box, aspect, motion.to.azimuth, motion.to.elevation, cameraFov,
                    centerX, centerY, motion.to.zoom);
            distance = from + (to - from) * flightProgress;
            if (flightProgress >= 1f) {
                zoom = motion.to.zoom;
                flight = null;
                if (automation.inEvent()) requestFrame();
            }
        } else if (orbitFrame) {
            // A drag rotates around the displayed target. Refitting a different
            // bounding box at every angle would zoom in and out during the turn.
            distance = framePose[8] > 0 && framePose[5] >= 15
                    ? NativeSceneCameraFraming.dollyDistance(framePose[8],framePose[5],shownFov)
                    : fitDistance(box, aspect, shownAzimuth, shownElevation, shownFov, shownCenterX, shownCenterY, zoom);
            if (drag.pendingFrame()) {
                shownPanX = panX = NativeSceneState.clamp(panX + drag.framePanX, -.5f, .5f);
                shownPanY = panY = NativeSceneState.clamp(panY + drag.framePanY, .1f - centerY, .9f - centerY);
                distance = drag.takeDistance(distance, box.width(), shownOrtho);
            }
        } else {
            distance = fitDistance(box, aspect, shownAzimuth, shownElevation, shownFov, shownCenterX, shownCenterY, zoom);
        }
        // OrbitControls.update also limits the perspective radius when switching
        // projections or recalling a saved view, before the next pointer move.
        double bounded = shownOrtho || exact != null || progress >= 0 ? distance
                : NativeOrbitDamping.perspectiveDistance(distance, box.width());
        boolean limited = bounded != distance;
        distance = bounded;
        double y = box.y() + 0.0005 * rideHeight * model.unitsPerMeter;
        // framePose[8] stores the perspective-equivalent framing for both projections.
        // Moving the eye during an orthographic pinch could put the near plane inside the hood.
        if (!shownOrtho) eyeDistance = distance;
        else if (framePose[9] == 0 || !orbitFrame || eyeDistance <= 0)
            eyeDistance = Math.max(box.width(), distance);
        double far = Math.max(70.0, eyeDistance * 5);
        if (shownOrtho) {
            double half = distance * verticalReach;
            camera.setProjection(Camera.Projection.ORTHO, -half * aspect, half * aspect,
                    -half, half, 0.03, far);
        } else {
            camera.setProjection(shownFov, aspect, 0.03, far, Camera.Fov.VERTICAL);
        }
        camera.setShift(shownCenterX + shownPanX - 0.5f, 0.5f - shownCenterY - shownPanY);
        cameraBack[0] = (float) (-cos * cosPhi);
        cameraBack[1] = (float) sinPhi;
        cameraBack[2] = (float) (sin * cosPhi);
        camera.lookAt(box.x() - cos * cosPhi * eyeDistance, y + sinPhi * eyeDistance,
                box.z() + sin * cosPhi * eyeDistance, box.x(), y, box.z(), 0, 1, 0);
        framePose[0] = shownAzimuth;
        framePose[1] = shownElevation;
        float shownZoom = zoom;
        if (exact != null) shownZoom = exact.zoom;
        else if (motion != null || progress >= 0 || orbitFrame || limited) {
            shownZoom = (float) (fitDistance(box, aspect, shownAzimuth, shownElevation, shownFov,
                    centerX, centerY, 1) / distance);
            if (motion != null || orbitFrame || limited) zoom = shownZoom;
        }
        framePose[2] = shownZoom;
        framePose[3] = shownCenterX + shownPanX - centerX;
        framePose[4] = shownCenterY + shownPanY - centerY;
        framePose[5] = shownFov;
        framePose[6] = shownCenterX + shownPanX;
        framePose[7] = shownCenterY + shownPanY;
        framePose[8] = (float) distance;
        framePose[9] = shownOrtho ? 1 : 0;
    }

    private double introProgress() {
        double position = NativeSceneState.clamp((introElapsed - introHold) / INTRO_ORBIT_SEC, 0, 1);
        return 1 - Math.pow(1 - position, 3);
    }

    private double introAzimuth(double progress) {
        return Math.toRadians(introPose.azimuth) * progress;
    }

    private double introElevation(double progress) {
        return Math.toRadians(blend(INTRO_FRONT_ELEVATION, introPose.elevation, progress));
    }

    private static float blend(float from, float to, double ratio) {
        return (float) (from + (to - from) * ratio);
    }

    private static final double DEFAULT_REACH = Math.tan(Math.PI / 12);

    private static double fitDistance(NativeSceneGeometry.Bounds box, double aspect, float azimuth,
            float elevation, float fov, float centerX, float centerY, float zoom) {
        double theta = Math.toRadians(azimuth);
        double phi = Math.toRadians(elevation);
        double sin = Math.abs(Math.sin(theta));
        double cos = Math.abs(Math.cos(theta));
        double sinPhi = Math.sin(phi);
        double cosPhi = Math.cos(phi);
        double verticalReach = Math.tan(Math.toRadians(fov) / 2);
        double halfWidth = (sin * box.width() + cos * box.depth()) * 0.5;
        double halfHeight = (cos * box.width() * sinPhi + sin * box.depth() * sinPhi
                + box.height() * cosPhi) * 0.5;
        double depth = (cos * box.width() * cosPhi + sin * box.depth() * cosPhi) * 0.31;
        double screenWidth = Math.max(0.25, 2.0 * Math.min(centerX, 1 - centerX));
        double screenHeight = Math.max(0.35, 2.0 * Math.min(centerY, 1 - centerY));
        // The entire 30-degree fit, including depth, must dolly with the FOV.
        // This keeps distance * tan(FOV / 2) constant when the angle is fixed.
        return (Math.max(halfHeight / screenHeight, halfWidth / (aspect * screenWidth))
                / 0.72 + depth * DEFAULT_REACH) / (verticalReach * zoom);
    }

    private void updateGround() {
        NativeSceneGeometry.Bounds box = model.bounds;
        // The filtered profiles cover 9 × 6 units around a five-unit body.
        float length = groundProfile == null ? box.width() * NativeSceneGroundShadow.LENGTH_SCALE : box.width() * 1.8f;
        float width = groundProfile == null ? box.depth() * NativeSceneGroundShadow.WIDTH_SCALE : box.width() * 1.2f;
        geometry.place(shadow, box.x(), model.ground - 0.001f, box.z(), length, width, -90f, 0f, 0);
        geometry.visible(shadow, true);
        groundLampMode = -1;
    }

    private void updateSceneLights(long time) {
        int lights = vehicle.visibleLights(time);
        int automatic = vehicle.automaticLamps(lights);
        if (automaticLamps != automatic) automaticLamps = automatic;
        model.lights(lights, vehicle.blinkingSides());
        int sources = lampStreakEnabled ? NativeLampMask.sources(lights,vehicle.blinkingSides()) : 0;
        if (xrayVisible) sources = powertrainFx != null && powerEntities.length > 0 ? NativeSceneGlow.BATTERY : 0;
        if (glowSources != sources) {
            glowSources = sources;
            handler.removeCallbacks(retireGlow);
            if (sources == 0 && glow != null) {
                glow.invalidate();
                handler.postDelayed(retireGlow,5000);
            }
        }
        updateLampPools(night && !xrayVisible ? lights : 0);
        if (exposureDirty) {
            exposureDirty = false;
            boolean dim = night && !keepDayLighting;
            camera.setExposure(16f, 1 / 125f, 100f * cameraExposure());
            LightManager lightsManager = engine.getLightManager();
            int light = lightsManager.getInstance(sunEntity);
            lightsManager.setIntensity(light, dim ? 6500f : 70_000f * (lightIntensity / 1.1f));
            lightsManager.setColor(light, dim ? 0.68f : 1f, dim ? 0.79f : 1f, 1f);
            if (ambient != null) ambient.setIntensity(dim ? NativeSceneWindowGlass.DIM_IBL : NativeSceneWindowGlass.DAY_IBL);
        }
        boolean hasBrightLamp = (lights & (NativeSceneState.LOW | NativeSceneState.HIGH
                | NativeSceneState.FOG_FRONT | NativeSceneState.BRAKE)) != 0;
        boolean enableBloom = !xrayVisible && night && hasBrightLamp;
        if (bloomEnabled != enableBloom) {
            bloomEnabled = enableBloom;
            View.BloomOptions bloom = new View.BloomOptions();
            bloom.enabled = enableBloom;
            bloom.strength = .16f;
            bloom.resolution = 160;
            bloom.levels = 4;
            view.setBloomOptions(bloom);
        }
    }

    // Filament commits material parameters and sampler bindings at beginFrame.
    private void configureGlow() {
        if (glowSources == 0 || glowFailed || model == null) return;
        try {
            boolean battery = glowSources == NativeSceneGlow.BATTERY;
            if (glow != null && glow.battery() != battery) releaseGlow();
            if (glow == null) glow = NativeSceneGlow.create(engine,camera,assets,battery);
            Viewport viewport = view.getViewport();
            glow.resize(viewport.width,viewport.height,width);
            if (battery) glow.configureCells(powertrainFx,powerEntities);
            else glow.configureLamps(glowSources,model.bounds.z());
        } catch (IOException | RuntimeException failure) {
            disableGlow(failure);
        }
    }

    private void disableGlow(Exception failure) {
        releaseGlow();
        glowFailed = true;
        Log.w(TAG,"Selective glow unavailable",failure);
    }

    private void releaseGlow() {
        handler.removeCallbacks(retireGlow);
        if (glow != null) glow.release();
        glow = null;
    }

    void setLampStreakEnabledForTest(boolean enabled) {
        lampStreakEnabled = enabled;
        requestFrame();
    }

    void captureGlowPass(Consumer<Bitmap> callback) {
        if (released || glow == null || glowSources == 0) callback.accept(null);
        else glow.capture(renderer,handler,callback);
    }

    private void updateLampPools(int lights) {
        int mode = lights & NativeSceneSignalPools.MASK;
        if (groundLampMode == mode) return;
        groundLampMode = mode;
        if (signalPools == null && mode != 0) signalPools = new NativeSceneSignalPools(engine, geometry);
        if (signalPools != null) signalPools.update(model, mode);
    }

    private void updateWind(float dt) {
        if (NativeSceneWind.enabled(vehicle.speed)) {
            if (!windRequested) requestWind();
            if (installedBody != null && !installedBody.equals(windProfileBody)) requestWindProfile(installedBody);
        }
        if (wind != null) wind.update(model, windProfile, vehicle.speed, vehicle.reverse, vehicle.steer, rideHeight, dt, handler);
    }

    private void requestWind() {
        windRequested = true;
        assetIo.execute(() -> {
            try (InputStream source = assets.open("materials/wind-trail.filamat");
                 InputStream edge = assets.open("materials/wind-edge.filamat")) {
                ByteBuffer program = NativeSceneAssets.readImported(source);
                ByteBuffer overlay = NativeSceneAssets.readImported(edge);
                handler.post(() -> {
                    if (!released) wind = new NativeSceneWind(engine, geometry, camera, program, overlay);
                });
            } catch (IOException missing) {
                Log.w(TAG, "Airflow material unavailable", missing);
            }
        });
    }

    private void requestWindProfile(String body) {
        windProfileBody = body;
        windProfile = null;
        assetIo.execute(() -> {
            String file = "scene-wind/" + body.substring(0, body.length() - 4) + ".bin";
            try (InputStream source = assets.open(file, AssetManager.ACCESS_STREAMING)) {
                NativeSceneWindProfile loaded = NativeSceneWindProfile.read(source);
                handler.post(() -> {
                    if (!released && body.equals(windProfileBody)) windProfile = loaded;
                });
            } catch (IOException missing) {
                Log.d(TAG, "Wind profile unavailable for " + body);
            }
        });
    }

    private boolean updatePower(long now) {
        if (!xrayVisible) return false;
        if (powerClock == 0) powerClock = now;
        boolean demo = powerPreview && !vehicle.hasPowerData();
        long demoClock = demo ? SystemClock.elapsedRealtime() : 0;
        NativePanelPower.Flow sample = demo ? NativePanelPower.demoFlow(demoClock) : null;
        long step = NativePanelPower.DEMO_STEP_MS;
        nextDemoPowerNanos = demo ? now + (step - demoClock % step) * 1_000_000L : 0;
        long telemetryTime = SystemClock.elapsedRealtimeNanos();
        boolean fresh = !demo && vehicle.readPowerFlow(telemetryTime);
        int combustion = demo ? (sample.ice ? 1 : 0) : fresh ? vehicle.powerIce : 0;
        int frontFlow = demo ? sample.front : fresh ? vehicle.powerFront : 0;
        int rearFlow = demo ? sample.rear : fresh ? vehicle.powerRear : 0;
        boolean chargeState = demo ? "charge".equals(sample.state) : fresh && vehicle.showPlugFlow();
        boolean awd = "gt".equals(trim) || "phev34".equals(trim);
        boolean charging = NativeScenePowerMotion.plugAllowed(awd || "phev19".equals(trim),
                chargeState, combustion != 0, frontFlow, rearFlow);
        if (!awd) rearFlow = 0;
        float soc = demo ? 64 : vehicle.powerSoc(telemetryTime);
        boolean regen = demo ? "regen".equals(sample.state) : fresh && vehicle.powerRegen;
        int packDirection = NativeScenePowerMotion.xrayPackDirection(frontFlow, rearFlow, charging || regen);
        boolean animated = charging || combustion != 0 || frontFlow != 0 || rearFlow != 0
                || (regen && powertrainFx != null
                    && NativeScenePowerMotion.xrayLitModules(powertrainFx.maskCellCount(), soc) > 0);
        if (!changedPower && !animated && !effectsWereActive && Float.compare(soc, powerSocDrawn) == 0) return false;
        changedPower = false;
        effectsWereActive = animated;
        powerSocDrawn = soc;
        long elapsedMs = (now - powerClock) / 1_000_000L;
        float seconds = elapsedMs / 1000f;
        boolean hybrid = frontFlow > 0 && combustion > 0;
        float turns = vehicle.speed > 0 ? vehicle.wheelRoll / (float) (2 * Math.PI) : seconds * .4f;
        for (int i = 0; i < powerBands.length; i++) {
            int flow = charging ? 0 : i < 2 ? frontFlow : rearFlow;
            if (flow != 0 && powerBands[i] == null && powerBandMaterial != null) {
                powerBands[i] = geometry.tireBand(powerBandMaterial.createInstance());
            }
            model.powerBand(powerBands[i], i, flow, turns, i < 2 && hybrid);
        }
        if (powertrainFx != null) {
            camera.getPosition(cameraPosition);
            powertrainFx.update(elapsedMs, combustion, frontFlow, rearFlow, charging, packDirection, soc, cameraPosition, cameraBack);
        }
        return animated;
    }

    void release() {
        if (released) return;
        cancelLensPick();
        released = true;
        cancelBodyRequest();
        finishWheelRequest(requests[WHEELS],AssetLoad.SUPERSEDED);
        environment.transition(EnvironmentPhase.SUPERSEDED);
        cancelFrame();
        handler.removeCallbacks(loadPump);
        handler.removeCallbacks(wheelBlurFrame);
        handler.removeCallbacks(wheelBlurTimeout);
        wheelReadback.cancel();
        completeCameraThumbnail(null);
        assetIo.shutdownNow();
        environmentIo.shutdownNow();
        if (surfaceTexture != null) detach(surfaceTexture, false);
        destroyEngine();
    }

    private void destroyEngine() {
        if (engine == null) return;
        releaseGlow();
        clearReflectionPaint();
        if (cameraThumbnail != null) cameraThumbnail.release();
        if (activeLoad != null) {
            resourceLoader.asyncCancelLoad();
            discardAsset(activeLoad);
            activeLoad = null;
        }
        removeRimEntities();
        restoreWheelMaterials();
        if (rimAsset != null) assetLoader.destroyAsset(rimAsset);
        destroyModel();
        if (wheelBlurCapture != null) wheelBlurCapture.release();
        if (ghostAsset != null) {
            scene.removeEntities(ghostAsset.getRenderableEntities());
            assetLoader.destroyAsset(ghostAsset);
        }
        if (ghostMaterial != null) engine.destroyMaterial(ghostMaterial);
        releasePowertrain();
        if (geometry != null) {
            if (wind != null) wind.release();
            if (signalPools != null) signalPools.release();
            geometry.destroy(shadow);
            geometry.release();
        }
        if (groundMaterial != null) engine.destroyMaterial(groundMaterial);
        if (assetLoader != null) assetLoader.destroy();
        if (resourceLoader != null) resourceLoader.destroy();
        if (materials != null) {
            materials.destroyMaterials();
            materials.destroy();
        }
        if (ambient != null) {
            scene.setIndirectLight(null);
            engine.destroyIndirectLight(ambient);
        }
        for (Texture texture : new Texture[] {plateTexture, shadowTexture, environmentTexture}) {
            if (texture != null) engine.destroyTexture(texture);
        }
        if (scene != null && sunEntity != 0) scene.removeEntity(sunEntity);
        if (sunEntity != 0) {
            engine.destroyEntity(sunEntity);
            engine.getEntityManager().destroy(sunEntity);
        }
        if (view != null) engine.destroyView(view);
        if (cameraEntity != 0) {
            engine.destroyCameraComponent(cameraEntity);
            engine.getEntityManager().destroy(cameraEntity);
        }
        if (scene != null) engine.destroyScene(scene);
        if (renderer != null) engine.destroyRenderer(renderer);
        engine.destroy();
        engine = null;
    }

    private void releasePowertrain() {
        NativeScenePowertrainFx effects = powertrainFx;
        FilamentAsset asset = powertrain;
        powertrainFx = null;
        powertrain = null;
        if (powerEntities.length > 0) {
            scene.removeEntities(powerEntities);
            powerEntities = NO_ENTITIES;
        }
        try {
            if (effects != null) effects.release();
        } finally {
            if (asset != null) assetLoader.destroyAsset(asset);
            for (int i = 0; i < powerBands.length; i++) {
                if (powerBands[i] != null) geometry.destroy(powerBands[i]);
                powerBands[i] = null;
            }
            if (powerBandMaterial != null) engine.destroyMaterial(powerBandMaterial);
            powerBandMaterial = null;
        }
    }
}
