package com.havalh6.viewer;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Composes the native scene and the dashboard below the Activity's launcher strip. */
final class NativeHome extends FrameLayout implements NativeDesktopView.Host, NativePanels.Host {
    private static final int PICK_WALLPAPER = 1101;
    private static final int PICK_WHEEL = 1102;
    private static final int PICK_ENV = 1103;
    private static final String TAG = "H6Native";
    final MainActivity activity;
    final MainActivity.AppLauncherBridge launcher;
    private final MainActivity.TelemetryBridge vehicle;
    private final MainActivity.MediaBridge playback;
    private final TripBridge tripStore;
    final NativeDesktopView desktop;
    final NativeSceneView scene;
    private final NativePanels panels;
    private final NativeControls controls;
    final NativeEnvironmentSelection environment;
    private final NativeWeather weather;
    private String cameraDesktop;
    private final NativeDesktopCameraSession desktopCameraSession = new NativeDesktopCameraSession();
    private Runnable settleDesktopCamera;
    private Runnable desktopCameraTimeout;
    private boolean deferDesktopXray;
    private static final int DESKTOP_CAMERA_SETTLE_MS = 600;
    private static final int DESKTOP_CAMERA_TIMEOUT_MS = 2600;
    private final NativeLaunchState launch = new NativeLaunchState();
    private final Map<String,String> signals = new HashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final boolean demo;
    private long nextControlNotice;
    private final long startTime = SystemClock.elapsedRealtime();
    private final Runnable pushRail = this::publishRail;
    private boolean rangeScheduled;
    private final Runnable alternateRange = () -> {
        rangeScheduled = false;
        queueRail(0);
    };
    private final Runnable permissionCheck = this::showPermissionOffer;
    private final Runnable autoClose = () -> {
        if (automaticClimate()) closePopup();
    };
    private final Runnable showClimate = this::openAutomaticClimate;
    private final NativeClimatePulse climatePulse = new NativeClimatePulse();
    private final NativeResumeCache resumeCache;
    private final int version;
    private ImageView preview;
    private TextView lensPrompt;
    private static final String FOG_SELECTION = "h6_fog_v2";
    private boolean cameraStarted;
    private final Runnable previewTimeout = () -> finishPreview(false);
    private View overlay;
    private NativeVehicleSetup.SetupPanel setupPanel;
    private TextView fps;
    private ImageView cameraShortcut;
    private NativeFilmGrain grain;
    private final NativeSceneVignette vignette;
    private NativeAppSlots appSlots;
    private float centerX = Float.NaN, centerY = Float.NaN, cameraGap = Float.NaN;
    private Runnable placePanel;
    private NativeFocusPopup focusPopup;
    private String popup;
    private boolean started, foreground, released, revealed, setup, loading;
    private boolean xray, night;
    private boolean sceneWanted = true;
    private final android.view.animation.PathInterpolator desktopFade = new android.view.animation.PathInterpolator(.25f,.1f,.25f,1);
    private final android.animation.ObjectAnimator carFade;
    private boolean fadingOut;
    private boolean waitingForCarReveal;
    private int revealFrameCount;
    private final Runnable revealCar = this::revealCar;
    private boolean swipeChromeHidden;
    private boolean themeInitialized;
    private boolean toneMappedBackdrop;
    private int backdropColor;
    private int shellBackdropColor;
    private boolean appsOnly;
    private boolean railPending, studioOpen, chromeRaised;
    private long permissionAt, lastFrameCount, lastSample;
    private String lastMode = "";
    private String trim;
    private String modelError;
    private boolean persistTrim;
    private int wheelDiameterRevision;
    private int brakeRevision;
    private final NativeSetupConfirmation confirmation = new NativeSetupConfirmation();
    private TextView confirmationButton;
    private final Rect band = new Rect();

    NativeHome(MainActivity activity, TripBridge tripStore, boolean demo) {
        super(activity);
        this.activity = activity;
        resumeCache = new NativeResumeCache(activity);
        int code = 0;
        try { code = activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionCode; }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        version = code;
        this.demo = demo;
        this.tripStore = tripStore;
        launcher = activity.new AppLauncherBridge();
        vehicle = activity.new TelemetryBridge();
        playback = activity.new MediaBridge();
        setClipChildren(false);
        ImageView wallpaper = new ImageView(activity);
        wallpaper.setScaleType(ImageView.ScaleType.CENTER_CROP);
        addView(wallpaper, full());
        scene = new NativeSceneView(activity);
        // The slide and the car must sample the same alpha when a swipe reverses.
        carFade = android.animation.ObjectAnimator.ofFloat(scene,View.ALPHA,1f);
        carFade.setDuration(NativeDesktopView.CAR_FADE_MS);
        carFade.addUpdateListener(animation -> scene.markers.setAlpha((Float)animation.getAnimatedValue()));
        carFade.setInterpolator(desktopFade);
        carFade.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (fadingOut && (!sceneWanted || appsOnly)) scene.setSceneVisible(false);
                fadingOut = false;
            }
        });
        scene.setPowerPreview(demo);
        addView(scene, full());
        vignette = new NativeSceneVignette(activity);
        addView(vignette, full());
        addView(scene.markers, full());
        signals.put("app.viewer.demo", demo ? "1" : "0");
        panels = new NativePanels(activity, this);
        desktop = new NativeDesktopView(activity, this);
        trim = pref("modelTrim", "phev34");
        setup = !"1".equals(desktop.legacyPreference("h6_setup_completed","0"))
                && !"1".equals(desktop.legacyPreference("h6_first_run_completed","0"));
        // Overlap PNG decoding with body preparation, launcher setup and telemetry replay.
        // The actual desktop and theme are checked again after onResume.
        if (!setup && !"wallpaper".equals(desktop.centerFill())) {
            resumeCache.prefetch(resumeSignature(desktop.effectiveNight(),
                    desktop.store.active().config.optBoolean("nativeXray", false)));
        }
        scene.setOnTouchListener((view, event) -> {
            if (lensPrompt != null) return false;
            // Holding the engine shortcut must not also open the desktop widget picker.
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                    && scene.engineAt(event.getX(), event.getY())) return false;
            return desktop.observeSceneTouch(event);
        });
        scene.setFogAssignments(desktop.legacyPreference(FOG_SELECTION,""));
        desktop.setWallpaperTarget(wallpaper);
        desktop.setAlpha(0f);
        addView(desktop, full());
        if (flag("grainEnabled",false)) {
            grain = new NativeFilmGrain(activity);
            addView(grain,indexOfChild(desktop),full());
        }
        environment = new NativeEnvironmentSelection(desktop.store.options,desktop::setPreference);
        controls = new NativeControls(this);
        scene.setOnHotspotOpen(this::showHotspot);
        scene.setOnHotspotControlsChanged(this::refreshCameraShortcut);
        scene.setEngineGlyph(() -> activity.dockToolGlyph("xray",dp(18)));
        weather = new NativeWeather(this,demo);
        scene.prepareBody(trim);
        scene.setOnModelReady(() -> modelFinished(null));
        scene.setOnModelError(this::modelFinished);
        desktop.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> frameScene());
        if (demo) controls.restorePreview();
    }

    private void start() {
        started = true;
        if (setup) {
            loadTrim(trim);
            scene.setCenterOffset(.74f,.48f);
            scene.setOrbit(true,true);
            showWelcome();
            return;
        }
        loading = true;
        enterDashboard();
        if (!sceneWanted || appsOnly) {
            resumeCache.discardPrefetch();
            loadTrim(trim);
            return;
        }
        // Decode the last transparent vehicle frame while the first dashboard layout is drawn.
        String signature = resumeSignature();
        int token = launch.begin();
        resumeCache.load(signature,entry -> {
            if (!launch.active(token)) {
                if (entry != null) entry.bitmap.recycle();
                return;
            }
            if (entry!=null && sceneWanted && !appsOnly && signature.equals(resumeSignature())
                    && entry.pose!=null) {
                mountPreview(entry,() -> {
                    if (launch.active(token)) finishPreview(true);
                });
            } else if (entry != null) entry.bitmap.recycle();
            beginModel(trim);
        });
    }

    void mountPreview(NativeResumeCache.Entry entry,Runnable firstDisplayed) {
        preview = new ImageView(activity) {
            private boolean drawn;
            @Override protected void onDraw(android.graphics.Canvas canvas) {
                super.onDraw(canvas);
                if (!drawn) {
                    drawn = true;
                    Log.i(TAG,"Preview first draw " + elapsed() + " ms");
                }
            }
        };
        preview.setScaleType(ImageView.ScaleType.FIT_XY);
        preview.setImageBitmap(entry.bitmap);
        preview.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(preview,indexOfChild(scene)+1,full());
        cameraStarted = true;
        // NativeSceneView delivers this callback after Android's display-list traversal.
        scene.restoreFrame(entry.pose,firstDisplayed);
        launch.mountPreview();
        if (foreground) schedulePreviewTimeout();
        Log.i(TAG,"Preview mounted " + elapsed() + " ms");
    }

    private String resumeSignature() {
        return resumeSignature(night, xray);
    }

    private String resumeSignature(boolean night, boolean xray) {
        android.util.DisplayMetrics display = getResources().getDisplayMetrics();
        return NativeLaunchState.signature(desktop.store,NativeCameraSettings.readOnly(desktop.store),trim,night,xray,
                display.widthPixels,display.heightPixels,version);
    }

    private void schedulePreviewTimeout() {
        handler.postAtTime(previewTimeout,launch.resumePreview(SystemClock.uptimeMillis()));
    }

    private void finishPreview(boolean displayed) {
        if (preview==null) return;
        if (!displayed) scene.cancelRestore();
        handler.removeCallbacks(previewTimeout);
        preview.setImageDrawable(null);
        removeView(preview);
        preview = null;
        // A mounted preview already claimed camera startup, even if it timed out or was cancelled.
        if (!released) scene.setOrbit(flag("camOrbitEnabled",false));
        if (displayed) Log.i(TAG,"Restored model displayed " + elapsed() + " ms");
    }

    @Override public android.graphics.Bitmap captureDesktopThumbnail(int maxWidth) {
        if (!interactive() || !sceneWanted || appsOnly || desktop.isPaging() || preview!=null || scene.xrayChanging()
                || !desktopCameraSession.canCapture() || deferDesktopXray || scene.getAlpha()<1
                || (flag("plateOn",true) && !"HAV4L06".equals(pref("plateText","HAV4L06")))) {
            return null;
        }
        return scene.captureThumbnail(maxWidth);
    }

    /** Called before Android can detach the TextureView. The cache never captures the Activity. */
    void rememberFrame() {
        if (!interactive() || appsOnly || !sceneWanted || desktop.isPaging() || preview!=null
                || !desktopCameraSession.canCapture() || deferDesktopXray
                || scene.xrayChanging() || scene.getAlpha()<1) return;
        android.graphics.Bitmap image = scene.captureFrame();
        if (image==null) return;
        String pose = scene.lastFramePose();
        if (NativeSceneView.isValidPose(pose)) resumeCache.save(resumeSignature(),pose,image);
        else image.recycle();
    }

    void loadTrim(String value) {
        loadTrim(value, false);
    }

    void chooseTrim(String value) {
        if (value.equals(trim) && modelError == null) return;
        loadTrim(value, true);
    }

    private void loadTrim(String value, boolean saveOnSuccess) {
        persistTrim = saveOnSuccess;
        finishLensSelection();
        launch.cancel();
        finishPreview(false);
        beginModel(value);
    }

    private void beginModel(String value) {
        trim = value;
        loading = true;
        if (setupPanel != null) setupPanel.setModelLoading(true);
        if (waitingForCarReveal) {
            removeCallbacks(revealCar);
            revealFrameCount = 0;
        }
        modelError = null;
        setSignal("app.viewer.model", trim);
        setSignal("app.viewer.trim", trim);
        scene.setPerfMode(pref("resScaleMode","off"));
        applyAppearance();
        scene.loadModel(trim);
        queueRail(0);
    }

    private void modelFinished(String error) {
        if (released) return;
        loading = false;
        modelError = error;
        Log.i(TAG, "Model " + trim + (error == null ? " ready " : " failed ") + elapsed() + " ms");
        if (error == null) {
            if (persistTrim) {
                String previousTrim = pref("modelTrim","phev34");
                NativeWheelSettings.Selection previousWheel = savedWheelSelection(previousTrim);
                NativeWheelSettings.Selection nextWheel = wheelSelection();
                if (!previousTrim.equals(trim) && (!pref("nativeWheel_"+previousTrim,"").isEmpty()
                        || !previousWheel.wheel.equals(nextWheel.wheel)
                        || previousWheel.diameter!=nextWheel.diameter)) {
                    rememberWheelBeforeSwitch(previousTrim,previousWheel);
                }
                put("modelVariant","gt".equals(trim) ? "gt" : "hev");
                put("modelTrim",trim);
                put("selectedCatalogKey",nextWheel.wheel);
                put("wheelSizeInch",nextWheel.diameter);
                persistTrim = false;
            }
            scene.setNight(night);
            if (!deferDesktopXray) scene.setXray(xray);
            frameScene();
            if (waitingForCarReveal) postOnAnimation(revealCar);
            if (!cameraStarted && revealed && sceneWanted && !appsOnly) {
                cameraStarted = true;
                scene.setOrbit(flag("camOrbitEnabled",false));
                scene.playIntro(desktopCamera(),true);
            }
        } else {
            cancelCarReveal();
            finishPreview(false);
            Log.e(TAG, error);
            toast("Modelo 3D indisponível: " + error);
        }
        if (setup && confirmation.waiting()) {
            boolean proceed = confirmation.loaded(error == null);
            if (confirmationButton != null) {
                confirmationButton.setEnabled(true);
                confirmationButton.setText(R.string.vehicle_confirm);
                confirmationButton = null;
            }
            if (proceed) finishSetup();
        }
        if (setupPanel != null) setupPanel.setModelLoading(false);
        queueRail(0);
    }

    void applyBodyColor(String paint) {
        scene.setPaint(NativeAppearance.bodyColor(paint));
        applyFinish(paint);
        setSignal("app.viewer.paint",NativeAppearance.swatch(paint));
    }

    void applyAppearance() {
        applyBodyColor(pref("carColor",NativeAppearance.WHITE));
        scene.setWindowTint(number("windowTint", 0.5f) * 100f);
        scene.setNightKeepDayLighting(flag("nightKeepDayLighting",true));
        scene.setExposure(number("exposure",1f));
        scene.setLightIntensity(number("lightIntensity",1.1f));
        scene.setGroundShadow(options("groundShadow"));
        applyGrade();
        scene.setRideHeightMm(number("carHeightOffset",0) * 1000f);
        scene.setPlate(pref("plateText","HAV4L06"), flag("plateOn",true));
        applySavedEnvironment();
        scene.setOrthographic(flag("camOrthoEnabled",false));
        scene.setEventCamera(flag("camEventEnabled",false));
        scene.setCameraCycle(flag("camCycleEnabled",false));
        scene.setCameraFov(NativeCameraSettings.fov(desktop.store,NativeCameraSettings.readOnly(desktop.store)));
        scene.setWheelSizeInches(wheelSelection().diameter);
        controls.applyWheelAppearance();
        applySavedWheel();
    }

    void applySavedEnvironment() {
        if (environment.active().startsWith("content://")) selectImportedEnvironment();
        else {
            environment.cancel();
            scene.setEnvironment(environment.active());
            controls.refreshEnvironment();
        }
    }

    void selectEnvironment(String key) {
        environment.preset(key);
        scene.setEnvironment(key);
        refreshEnvironment();
    }

    private void refreshEnvironment() {
        setSignal("app.viewer.scene",environment.active());
        controls.refreshEnvironment();
    }

    void selectImportedEnvironment() {
        String saved = environment.imported();
        if (saved.isEmpty()) return;
        // Always reopen through the renderer, even for the same URI. Grants and file
        // contents may have changed. Only a fresh document pick takes a grant.
        int request = environment.begin();
        controls.refreshEnvironment();
        scene.setCustomHdri(Uri.parse(saved), result -> {
            if (released || !environment.current(request)) return;
            if (result == NativeSceneRenderer.AssetLoad.SUPERSEDED) {
                environment.cancel();
                controls.refreshEnvironment();
                return;
            }
            boolean installed = result == NativeSceneRenderer.AssetLoad.INSTALLED;
            environment.complete(request,saved,installed);
            if (!installed) {
                scene.setEnvironment(environment.active());
                toast("HDR indisponível. Verifique o arquivo ou importe outro.");
            }
            refreshEnvironment();
        });
    }

    private void applySavedWheel() {
        String wheel = selectedWheel();
        if (wheel.startsWith("content://")) scene.setCustomWheel(Uri.parse(wheel));
        else scene.setWheel(wheel);
    }

    String selectedWheel() {
        return wheelSelection().wheel;
    }

    float wheelDiameter() { return wheelSelection().diameter; }

    private NativeWheelSettings.Selection savedWheelSelection(String savedTrim) {
        String wheel = NativeSceneAssets.selectedWheel(savedTrim,pref("nativeWheel_"+savedTrim,""),
                pref("selectedCatalogKey","stock"));
        return new NativeWheelSettings.Selection(wheel,
                number("nativeWheelSize_"+savedTrim,number("wheelSizeInch",Float.NaN)));
    }

    private NativeWheelSettings.Selection wheelSelection() {
        String savedTrim = pref("modelTrim","phev34");
        if (trim.equals(savedTrim)) return savedWheelSelection(trim);
        NativeWheelSettings.Selection source = savedWheelSelection(savedTrim);
        String explicit = pref("nativeWheel_"+trim,"");
        String target = explicit.isEmpty() ? "" : NativeSceneAssets.selectedWheel(trim,explicit,"stock");
        return source.forOtherTrim(target,number("nativeWheelSize_"+trim,Float.NaN));
    }

    private void rememberWheelBeforeSwitch(String previousTrim,NativeWheelSettings.Selection selection) {
        boolean explicitWheel = !pref("nativeWheel_"+previousTrim,"").isEmpty();
        boolean adjustedSize = selection.diameter!=NativeWheelSettings.defaultDiameter(selection.wheel);
        if (!explicitWheel && (adjustedSize || !NativeWheelSettings.factoryWheel(selection.wheel))) {
            put("nativeWheel_"+previousTrim,selection.wheel);
        }
        if ((explicitWheel || adjustedSize) && pref("nativeWheelSize_"+previousTrim,"").isEmpty()) {
            put("nativeWheelSize_"+previousTrim,selection.diameter);
        }
    }

    int wheelDiameterRevision() { return wheelDiameterRevision; }

    void adjustWheelDiameter(int diameter) {
        ++wheelDiameterRevision;
        saveWheelSelection(selectedWheel(),diameter);
    }

    int brakeRevision() { return brakeRevision; }

    void adjustBrakeDepth(float meters) {
        ++brakeRevision;
        put("wheelDepthOffset",meters);
        scene.setWheelDepthOffset(meters);
    }

    void commitWheelSelection(String key,int startingSizeRevision,int startingBrakeRevision) {
        if (brakeRevision==startingBrakeRevision && Float.isFinite(scene.fittedWheelDepth())) {
            put("wheelDepthOffset",null);
            scene.setWheelDepthOffset(Float.NaN);
        }
        float diameter = NativeWheelSettings.diameterOnInstall(key,wheelDiameter(),
                startingSizeRevision!=wheelDiameterRevision);
        saveWheelSelection(key,diameter);
    }

    private void saveWheelSelection(String key,float diameter) {
        put("nativeWheel_"+trim,key);
        put("nativeWheelSize_"+trim,diameter);
        if (trim.equals(pref("modelTrim","phev34"))) {
            put("selectedCatalogKey",key);
            put("wheelSizeInch",diameter);
        }
        scene.setWheelSizeInches(diameter);
        controls.refreshWheelCatalog();
    }

    JSONObject options(String key) {
        JSONObject value = desktop.store.options.optJSONObject(key);
        return value==null ? new JSONObject() : value;
    }

    NativeAppearance paintFinish(String paint) {
        return new NativeAppearance(paint,options("paintFinish"));
    }

    void applyFinish(String paint) {
        NativeAppearance finish = paintFinish(paint);
        scene.setPaintFinish(finish.metallic,finish.roughness);
    }

    void applyGrade() {
        JSONObject grade = options("grade");
        int contrast = grade.optInt("contrast");
        scene.setToneGrade(NativeAppearance.gain(contrast,grade.optInt("whites")),NativeAppearance.lift(contrast));
        if (preview!=null) preview.setColorFilter(scene.toneFilter());
    }

    void finishSetup() { finishSetup(null); }

    void finishSetup(TextView button) {
        if (!setup || released || confirmation.waiting()) return;
        if (!confirmation.request(loading, modelError != null)) {
            confirmationButton = button;
            if (button != null) {
                button.setEnabled(false);
                button.setText(R.string.vehicle_waiting);
            }
            if (!loading) loadTrim(trim, persistTrim);
            return;
        }
        desktop.setLegacyPreference("h6_setup_completed","1");
        desktop.setLegacyPreference("h6_first_run_completed","1");
        setup = false;
        cameraStarted = true;
        closePopup();
        enterDashboard();
        scene.setOrbit(flag("camOrbitEnabled",false));
        scene.setCameraPreset(desktopCamera());
    }

    private void enterDashboard() {
        if (released || revealed) return;
        revealed = true;
        frameScene();
        cameraDesktop = desktop.store.active().id;
        launcher.revealLauncher();
        playback.onViewerReady();
        queueRail(0);
        permissionAt = SystemClock.uptimeMillis()+900;
        desktop.setAlpha(1f);
        desktop.prepareAdjacentDesktops();
        if (flag("showFps",false)) showFps(true);
        desktop.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                desktop.getViewTreeObserver().removeOnPreDrawListener(this);
                if (!released) Log.i(TAG,"Dashboard first draw " + elapsed() + " ms");
                return true;
            }
        });
        refreshPermissions();
        Log.i(TAG,"Dashboard revealed " + elapsed() + " ms");
    }

    private long elapsed() { return SystemClock.elapsedRealtime() - startTime; }

    void resume() {
        if (released) return;
        if (!foreground && desktopCameraTimeout != null) scheduleDesktopCamera();
        if (!foreground && preview != null) schedulePreviewTimeout();
        foreground = true;
        if (grain!=null) grain.setVisibility(VISIBLE);
        scene.onResume();
        desktop.onResume();
        panels.setForeground(true);
        if (!started) start();
        else queueRail(0);
        refreshPermissions();
        if (fps != null) startStats();
    }

    void pause() {
        if (!foreground) return;
        finishLensSelection();
        foreground = false;
        if (preview != null) {
            handler.removeCallbacks(previewTimeout);
            launch.pausePreview(SystemClock.uptimeMillis());
        }
        // The destination may have committed while its camera still holds the
        // old desktop's frame. Keep that session and its capture guard alive.
        unscheduleDesktopCamera();
        if (grain!=null) grain.setVisibility(GONE);
        scene.onPause();
        desktop.onPause();
        setSceneImmediately(sceneWanted && !appsOnly);
        settleShortcutAlpha();
        panels.setForeground(false);
        scheduleRange(false);
        handler.removeCallbacks(showClimate);
        climatePulse.suppress(0);
        handler.removeCallbacks(stats);
        handler.removeCallbacks(permissionCheck);
    }

    void release() {
        released = true;
        dismissPopup(false);
        cancelDesktopCamera();
        cancelCarReveal();
        carFade.cancel();
        settleShortcutAlpha();
        launch.release();
        handler.removeCallbacksAndMessages(null);
        resumeCache.release();
        finishPreview(false);
        weather.release();
        controls.release();
        if (appSlots!=null) appSlots.release();
        panels.release();
        desktop.release();
        scene.release();
    }

    void shellLayout(Rect frame, String mode, Rect right) {
        if (released) return;
        boolean dual = "appsOnly".equals(mode);
        boolean modeChanged = appsOnly != dual;
        if (modeChanged || !lastMode.equals(mode)) {
            appsOnly = dual;
            vignette.setOverScene(!appsOnly && (sceneWanted || setup));
            lastMode = mode;
            desktop.setSideBySide(dual);
            updateOfferVisibility();
            queueRail(0);
        }
        if (dual && right!=null) {
            boolean enteringApps = appSlots==null || modeChanged;
            if (appSlots==null) {
                if (!setup) closePopup();
                appSlots = new NativeAppSlots(this);
                addView(appSlots,indexOfChild(desktop)+1,full());
            }
            appSlots.position(frame,right);
            if (enteringApps) appSlots.fadeChrome(swipeChromeHidden, foreground ? 600 : 0, desktopFade, null);
        } else if (appSlots!=null && modeChanged) {
            NativeAppSlots outgoing = appSlots;
            outgoing.fadeChrome(true, foreground ? 160 : 0, desktopFade, () -> {
                if (appSlots!=outgoing || appsOnly) return;
                appSlots = null;
                outgoing.release();
                removeView(outgoing);
            });
        }
        if (!frame.equals(band) && !frame.isEmpty()) {
            band.set(frame);
            desktop.setBoardBand(frame.left,frame.top,frame.bottom);
        }
        if (dual) setSceneImmediately(false);
        else if (!fadingOut) scene.setSceneVisible(sceneWanted);
        frameScene();
        if (placePanel!=null) placePanel.run();
    }

    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH) {
        super.onSizeChanged(w,h,oldW,oldH);
        updateBackdrop();
    }

    void updateBackdrop() {
        previewBackdropColor(null, null);
    }

    void previewBackdropColor(String key, String hex) {
        JSONObject shading = options("vignette");
        String active = night ? "nightBg" : "dayBg";
        String background = active.equals(key) ? hex : pref(active,"");
        toneMappedBackdrop = "car".equals(desktop.centerFill());
        int base = toneMappedBackdrop ? NativeAppearance.sceneBackground(background,night,number("exposure",1f))
                : NativeAppearance.background(background,night);
        String tint = "vignette".equals(key) ? hex : shading.optString("color","#000000");
        int strength = shading.optInt("intensity",30);
        if (backdropColor != base) {
            backdropColor = base;
            setBackgroundColor(base);
        }
        vignette.setTint(tint,strength);
        if (key != null) return;
        int edge = NativeAppearance.edge(base,tint,strength);
        if (edge != shellBackdropColor) {
            shellBackdropColor = edge;
            launcher.saveShellBackground(String.format(Locale.ROOT,"#%06X",edge&0xffffff));
        }
    }

    private void frameScene() {
        if (desktop == null || getWidth() == 0 || getHeight() == 0 || setup) return;
        Rect gap = desktop.carGapBounds();
        updateCameraShortcut(gap);
        if (gap == null || gap.isEmpty() || !sceneWanted) return;
        float x = gap.exactCenterX()/getWidth(), y = gap.exactCenterY()/getHeight();
        float width = (float) gap.width()/getWidth();
        if (x!=centerX || y!=centerY || width!=cameraGap) {
            centerX = x;
            centerY = y;
            cameraGap = width;
            scene.setCenterOffset(x,y,width);
        }
        desktop.setOrbitBounds(gap.exactCenterX(),gap.exactCenterY(),Math.min(gap.width(),gap.height())*.48f);
    }

    private void refreshCameraShortcut() {
        if (cameraShortcut!=null || flag("cameraShortcutEnabled",false)) updateCameraShortcut(desktop.carGapBounds());
    }

    private void updateCameraShortcut(Rect gap) {
        boolean visible = scene.hotspotControlsVisible() && revealed && sceneWanted && !appsOnly && !studioOpen && overlay==null
                && gap!=null && !gap.isEmpty() && flag("cameraShortcutEnabled",false);
        if (!visible) {
            if (cameraShortcut!=null) {
                settleShortcutAlpha();
                cameraShortcut.setVisibility(GONE);
            }
            return;
        }
        if (cameraShortcut==null) {
            cameraShortcut = new ImageView(activity);
            cameraShortcut.setAlpha(swipeChromeHidden ? 0f : 1f);
            cameraShortcut.setEnabled(!swipeChromeHidden);
            cameraShortcut.setContentDescription("Vistas de câmera");
            cameraShortcut.setImageDrawable(activity.dockToolGlyph("camera",dp(25)));
            cameraShortcut.setColorFilter(Color.WHITE);
            cameraShortcut.setScaleType(ImageView.ScaleType.CENTER);
            cameraShortcut.setBackground(box(0xb51b2630,21));
            cameraShortcut.setOnClickListener(v -> onAction("camera"));
            addView(cameraShortcut,new LayoutParams(dp(42),dp(42),Gravity.TOP | Gravity.START));
        }
        Rect board = desktop.boardBounds();
        cameraShortcut.setX(gap.left>board.left ? gap.left+dp(10) : board.left);
        cameraShortcut.setY(board.bottom-dp(42));
        cameraShortcut.setVisibility(VISIBLE);
    }

    @Override public void onDesktopRailFade(boolean fading,int durationMs) {
        if (revealed) launcher.fadeLauncherStrip(fading ? 0f : 1f,durationMs);
    }

    private void desktopClimateGuard(boolean dragging) {
        handler.removeCallbacks(showClimate);
        climatePulse.desktopMotion(dragging, SystemClock.uptimeMillis());
    }

    @Override public void onDesktopSwipeSettled() {
        desktopClimateGuard(false);
        queueRail(0);
    }

    @Override public void onDesktopRailProgress(float alpha) {
        if (revealed) launcher.fadeLauncherStrip(alpha, 0);
    }

    @Override public void onDesktopSwipeChrome(boolean fading,int durationMs) {
        if (fading) desktopClimateGuard(true);
        swipeChromeHidden = fading;
        if (appsOnly && appSlots!=null) {
            appSlots.fadeChrome(fading, foreground && !released ? durationMs : 0, desktopFade, null);
        }
        if (cameraShortcut==null) return;
        cameraShortcut.setEnabled(!fading);
        if (released || !foreground || cameraShortcut.getVisibility()!=VISIBLE) settleShortcutAlpha();
        else cameraShortcut.animate().alpha(fading ? 0f : 1f).setDuration(durationMs).setInterpolator(desktopFade).start();
    }

    private void settleShortcutAlpha() {
        if (cameraShortcut==null) return;
        cameraShortcut.animate().cancel();
        cameraShortcut.setAlpha(swipeChromeHidden ? 0f : 1f);
    }

    @Override public void onDesktopPopupCommit() {
        if (!setup) dismissPopup(false);
    }

    private void setSceneImmediately(boolean show) {
        cancelCarReveal();
        carFade.cancel();
        fadingOut = false;
        scene.setAlpha(show ? 1f : 0f);
        scene.markers.setAlpha(scene.getAlpha());
        scene.setSceneVisible(show);
    }

    @Override public void onDesktopSlideCommit(boolean nextShowsCar) {
        if (released) return;
        // Direct destinations do not run the swipe-settled callback.
        if (!desktop.isPaging()) desktopClimateGuard(false);
        rememberDesktopCamera();
        cancelDesktopCamera();
        if (nextShowsCar && revealed && !appsOnly && !setup) scene.holdDesktopCamera();
        if (revealed && !appsOnly && sceneWanted && !nextShowsCar) fadeCarOut();
    }

    private void fadeCarOut() {
        cancelCarReveal();
        if (fadingOut) return;
        carFade.cancel();
        fadingOut = true;
        carFade.setFloatValues(scene.getAlpha(),0f);
        carFade.start();
    }

    private void updateSceneVisibility(boolean show, boolean desktopChanged) {
        if (!revealed || appsOnly || !foreground) {
            setSceneImmediately(show && !appsOnly);
        } else if (!show) {
            if (scene.getAlpha() > 0f) fadeCarOut();
            else setSceneImmediately(false);
        } else if (!sceneWanted || fadingOut) {
            fadingOut = false;
            carFade.cancel();
            scene.setSceneVisible(true);
            if (desktopChanged) {
                waitingForCarReveal = true;
                revealFrameCount = 0;
                if (!loading) postOnAnimation(revealCar);
            } else fadeCarIn();
        } else {
            scene.setSceneVisible(true);
        }
    }

    private void revealCar() {
        if (!waitingForCarReveal || released || !foreground || !sceneWanted || appsOnly || loading) return;
        if (++revealFrameCount < 2) postOnAnimation(revealCar);
        else fadeCarIn();
    }

    private void fadeCarIn() {
        cancelCarReveal();
        carFade.setFloatValues(scene.getAlpha(),1f);
        carFade.start();
    }

    private void cancelCarReveal() {
        if (!waitingForCarReveal) return;
        waitingForCarReveal = false;
        removeCallbacks(revealCar);
    }

    @Override public void onDesktopChanged(int index, boolean showCar, boolean xray, boolean night) {
        if (released || desktop == null) return;
        String desktopId = desktop.store.active().id;
        boolean changed = !desktopId.equals(cameraDesktop);
        boolean fly = revealed && showCar && !appsOnly && (changed || !cameraStarted && interactive());
        if (changed) {
            rememberDesktopCamera();
            cancelDesktopCamera();
            if (preview != null) finishPreview(false);
            if (fly) scene.holdDesktopCamera();
        } else if (!showCar || appsOnly) cancelDesktopCamera();
        updateSceneVisibility(showCar, changed);
        this.sceneWanted = showCar;
        vignette.setOverScene(!appsOnly && (showCar || setup));
        if (fly && changed) deferDesktopXray = xray;
        else if (this.xray != xray || !showCar || appsOnly) deferDesktopXray = false;
        this.xray = xray;
        if (!themeInitialized || this.night != night) {
            themeInitialized = true;
            this.night = night;
            String mode = night ? "1" : "0";
            signals.put("app.viewer.night",mode);
            panels.setSignal("app.viewer.night",mode);
            updateBackdrop();
        } else if (toneMappedBackdrop != "car".equals(desktop.centerFill())) updateBackdrop();
        scene.setNight(night);
        if (!deferDesktopXray) scene.setXray(xray);
        boolean light = desktop.isLightTheme();
        panels.setNight(!light);
        if (appSlots != null) appSlots.theme(light);
        if (focusPopup != null) focusPopup.theme();
        weather.setNight(night);
        String activeEnvironment = pref("hdriKey","dyad");
        signals.put("app.viewer.scene",activeEnvironment);
        panels.setSignal("app.viewer.scene",activeEnvironment);
        String accent = String.format(Locale.US,"#%06X",desktop.accentColor() & 0xffffff);
        signals.put("app.viewer.accent",accent);
        panels.setSignal("app.viewer.accent",accent);
        frameScene();
        if (changed || !showCar || xray) finishLensSelection();
        if (preview!=null && !showCar) finishPreview(false);
        if (fly) {
            cameraStarted = true;
            startDesktopCamera(desktopId, desktopCamera());
        } else cameraDesktop = desktopId;
        queueRail(0);
    }

    private void rememberDesktopCamera() {
        if (interactive() && sceneWanted && !appsOnly && preview == null) {
            desktopCameraSession.leave(cameraDesktop, scene.displayedFramePose());
        }
    }

    private void startDesktopCamera(String desktopId, String preset) {
        int request = desktopCameraSession.begin(desktopId);
        long start = SystemClock.uptimeMillis();
        Runnable finish = () -> {
            if (!desktopCameraSession.active(request, desktop.store.active().id)) return;
            scene.setXray(xray);
            cancelDesktopCamera();
        };
        desktopCameraTimeout = finish;
        settleDesktopCamera = new Runnable() {
            private long last = start;
            private int quickFrames;

            @Override public void run() {
                if (released || !desktopCameraSession.active(request, desktop.store.active().id)) return;
                long now = SystemClock.uptimeMillis();
                quickFrames = now - last < 40 ? quickFrames + 1 : 0;
                last = now;
                if (quickFrames < 2 && now - start < DESKTOP_CAMERA_SETTLE_MS) {
                    postOnAnimation(this);
                    return;
                }
                settleDesktopCamera = null;
                scene.flyDesktopCamera(preset, finish);
            }
        };
        if (foreground) scheduleDesktopCamera();
    }

    private void scheduleDesktopCamera() {
        handler.postDelayed(desktopCameraTimeout, DESKTOP_CAMERA_TIMEOUT_MS);
        if (settleDesktopCamera != null) postOnAnimation(settleDesktopCamera);
    }

    private void unscheduleDesktopCamera() {
        if (settleDesktopCamera != null) removeCallbacks(settleDesktopCamera);
        if (desktopCameraTimeout != null) handler.removeCallbacks(desktopCameraTimeout);
    }

    private void cancelDesktopCamera() {
        desktopCameraSession.finish();
        unscheduleDesktopCamera();
        settleDesktopCamera = desktopCameraTimeout = null;
        deferDesktopXray = false;
        scene.finishDesktopCamera();
    }

    private String desktopCamera() {
        cameraDesktop = desktop.store.active().id;
        JSONObject camera = desktop.cameraConfig();
        scene.setCameraFov(NativeCameraSettings.fov(desktop.store,camera));
        String recent = desktopCameraSession.get(cameraDesktop);
        if (recent != null) {
            scene.setCameraSlot("desktop", recent);
            return "desktop";
        }
        if (camera.has("nativePose")) {
            scene.setCameraSlot("desktop",camera.optString("nativePose"));
            return "desktop";
        } else if (camera.has("f") && camera.has("r") && camera.has("y")) {
            scene.setCameraSlot("desktop",camera.toString());
            return "desktop";
        }
        return camera.optString("preset","home");
    }

    JSONObject displayedCamera() {
        return interactive() && sceneWanted && !appsOnly && !desktop.isPaging() && preview==null
                ? NativeCameraSettings.fromDisplayedFrame(scene.displayedFramePose()) : null;
    }

    boolean saveView(boolean settings) {
        JSONObject camera = displayedCamera();
        if (camera!=null) {
            desktop.setCameraConfig(camera);
            String saved = camera.optString("nativePose");
            desktopCameraSession.remember(desktop.store.active().id, saved);
            scene.saveDesktopCamera(saved);
        }
        desktop.saveState();
        if (settings) toast("Configurações salvas");
        else toast(camera!=null ? "Vista salva nesta área" : "Aguarde o carro aparecer para salvar a vista");
        return camera!=null;
    }

    private void queueRail(long delay) {
        if (railPending || released) return;
        railPending = true;
        handler.postDelayed(pushRail, delay);
    }

    private void scheduleRange(boolean active) {
        if (rangeScheduled == active) return;
        rangeScheduled = active;
        if (active) handler.postDelayed(alternateRange, NativePanelRange.nextAlternateDelay(System.currentTimeMillis()));
        else handler.removeCallbacks(alternateRange);
    }

    private void publishRail() {
        railPending = false;
        if (released || desktop.isPaging()) return;
        JSONObject payload = desktop.railCards();
        if (payload == null) return;
        studioOpen = payload.optBoolean("desktopStudioOpen");
        updateOverlayPolicy();
        scheduleRange(foreground && !appsOnly && "cards".equals(payload.optString("dockMode"))
                && desktop.store.active().cards.contains("range")
                && "alt".equals(panels.preference(NativePanelRange.SOURCE,"oem")));
        panels.fillRail(payload);
        try {
            payload.put("model",NativeVehicleSetup.dockLabel(trim))
                    .put("paint",read("app.viewer.paint"))
                    .put("perf",pref("resScaleMode","off").toUpperCase(Locale.ROOT))
                    .put("fps",fps != null).put("time",pref("timeMode","auto")).put("xray",xray);
            launcher.updateCenterFill(desktop.centerFill());
        } catch (JSONException ex) { Log.w(TAG,"Dock metadata",ex); }
        launcher.updateDockIndicators(payload);
    }

    void setSignal(String key, String value) {
        if (released || key == null || value == null || NativePanels.DEMO_KEY.equals(key)) return;
        signals.put(key,value);
        panels.setSignal(key,value);
        scene.setVehicleSignal(key,value);
        if ("car.basic.vehicle_speed".equals(key) || "car.basic.steering_wheel_angle".equals(key)) return;
        if ("car.drive_setting.drive_mode".equals(key)) desktop.setDriveMode(value);
        controls.lightSignal(key,value);
        if (key.startsWith("car.hvac.") || key.startsWith("car.comfort_setting.") ||
                "app.viewer.climate_handoff".equals(key)) {
            switch (climatePulse.accept(key,value,SystemClock.uptimeMillis())) {
                case SHOW: openAutomaticClimate(); break;
                case DEFER:
                    handler.removeCallbacks(showClimate);
                    handler.postDelayed(showClimate,NativeClimatePulse.GRACE_MS);
                    break;
                case CANCEL:
                    handler.removeCallbacks(showClimate);
                    if (automaticClimate()) closePopup();
                    break;
                default: break;
            }
        }
        queueRail(200);
    }

    private boolean automaticClimate() { return climatePulse.ownsPopup(popup); }
    private void openAutomaticClimate() {
        handler.removeCallbacks(showClimate);
        if (!climatePulse.canOpen(SystemClock.uptimeMillis(), activity.hasClimateLease())
                || !foreground || !revealed) return;
        if (!"climate".equals(popup)) {
            onCard("climate");
            climatePulse.afterAutomaticOpen(popup);
        }
        handler.removeCallbacks(autoClose);
        if (automaticClimate()) handler.postDelayed(autoClose,10000);
    }

    void onLocalPlace(String value) { if (!released) weather.onFix(value); }
    void clockChanged() { panels.setSignal("app.viewer.clock",String.valueOf(System.currentTimeMillis())); }
    void appsChanged() {
        controls.appsChanged();
        if (appSlots!=null) appSlots.reload();
    }
    void setMedia(JSONObject data) {
        JSONObject summary = new JSONObject();
        try {
            for (String key : new String[]{"packageName","title","artist","album","durationMs","positionMs",
                    "playing","available","appLabel","source","trackKey","access","needsListener","hasTrack","canLaunch"}) {
                if (data.has(key)) summary.put(key,data.opt(key));
            }
        } catch (JSONException ignored) {}
        signals.put("app.viewer.media",summary.toString());
        panels.setSignal("app.viewer.media",read("app.viewer.media"));
    }
    void mediaPosition(long ms) { panels.setSignal("app.viewer.mediaPosition",Long.toString(ms)); }
    void mediaLyrics(String track, String lrc, boolean definitive) {
        try {
            String lyrics = new JSONObject().put("trackKey",track).put("lrc",lrc).put("definitive",definitive).toString();
            signals.put("app.viewer.lyrics",lyrics);
            panels.setSignal("app.viewer.lyrics",lyrics);
        } catch (JSONException ignored) {}
    }
    @Override public String read(String key) {
        String value = signals.get(key);
        return value == null ? "" : value;
    }
    @Override public TripBridge trips() { return tripStore; }
    @Override public CameraRecorder recorder() { return CameraRecorder.get(activity); }
    @Override public void playRecording(String id) { activity.openRecordingPlayer(id); }
    @Override public void playTrip(long start) { activity.openTripPlayer(start); }
    @Override public void playDemoTrip(String id, String json) { activity.openDemoTrip(id, json); }
    @Override public MediaTrack media() { return activity.currentMedia(); }
    @Override public android.graphics.Bitmap mediaArt() { return activity.currentMediaArt(); }
    @Override public android.graphics.drawable.Drawable sourceIcon(String packageName,String label) {
        return activity.panelSourceIcon(packageName,label);
    }
    boolean navigationGuidingOrConnected() { return panels.navigationGuidingOrConnected(); }
    NativePanelGlance.Media mediaSnapshot() { return panels.mediaSnapshot(); }
    @Override public Boolean orbitHit(float x, float y) { return scene.orbitHit(x, y); }
    @Override public View createWidget(NativeDesktopStore.Widget widget) { return panels.createWidget(widget); }

    void onVehicleServiceChanged() {
        if (released || demo) return;
        nextControlNotice = 0;
        NativePanels.removeVehicleSignals(signals);
        handler.removeCallbacks(showClimate);
        climatePulse.resetVehicleSession();
        scene.resetVehicleSession();
        controls.resetVehicleSession();
        panels.resetVehicleSession();
    }

    @Override public boolean requestVehicleControl() { return requestChannel(false); }
    @Override public boolean requestCarDataWrite() { return requestChannel(true); }

    private boolean requestChannel(boolean data) {
        if (released) return false;
        if (demo || activity.vehicleAccess().allows(data)) return true;
        long now = SystemClock.elapsedRealtime();
        if (now >= nextControlNotice) {
            nextControlNotice = now + 2500;
            toast(activity.vehicleAccess().message);
        }
        return false;
    }

    @Override public void beginRoofGesture(int index) {
        if (requestVehicleControl()) scene.beginRoofGesture(index);
    }

    @Override public void onOpening(int index,int percent,boolean manual) {
        if (requestVehicleControl()) scene.setOpeningFromCommand(index,percent/100f,manual);
    }

    @Override public void onCommand(String command, String value) {
        if (command == null) return;
        boolean data = command.startsWith("car.") || command.startsWith("app.impulse.");
        if (!requestChannel(data)) return;
        if (command.startsWith("car.hvac.")) climatePulse.suppress(SystemClock.uptimeMillis() + 2500);
        if (demo) {
            if (data) setSignal(command,value);
            else controls.previewCommand(command,value);
        } else if (data) {
            vehicle.setCarData(command,value);
        } else vehicle.invokeVehicleCommand(command,value);
        queueRail(0);
    }


    @Override public boolean canPrompt() {
        return interactive() && !studioOpen && (popup == null || "consumption".equals(popup));
    }

    @Override public boolean copyAudioLevels(float[] levels) { return activity.copyAudioLevels(levels); }

    private NativeDesktopStore.Widget graphWidget() {
        if (desktop != null) for (NativeDesktopStore.Widget widget : desktop.store.active().widgets) {
            if ("graphs".equals(widget.type)) return widget;
        }
        return null;
    }

    @Override public void onGraphLayoutChanged() { desktop.persist(); }

    NativePanels openingPanels() { return panels; }

    @Override public void onPanelChanged() { queueRail(0); }

    @Override public void onAction(String action) {
        if (released || action == null || action.isEmpty()) return;
        switch (action) {
            case "mediaPrev": playback.prev(); return;
            case "mediaPlayPause": playback.playPause(); return;
            case "mediaNext": playback.next(); return;
            case "mediaRequestLyrics": playback.requestLyrics(); return;
            case "openNotificationAccess": activity.requestMediaAccess(); return;
            case "climateWidgetTouch":
                climatePulse.suppress(SystemClock.uptimeMillis() + 2500);
                return;
            case "openWheelFile": case "openEnvironmentFile": case "openWallpaperFile":
                int request = "openWheelFile".equals(action) ? PICK_WHEEL :
                        "openEnvironmentFile".equals(action) ? PICK_ENV : PICK_WALLPAPER;
                Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(request == PICK_WALLPAPER ? "image/*" : "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                try { activity.startActivityForResult(pick,request); }
                catch (android.content.ActivityNotFoundException e) { toast("Seletor de arquivos indisponível."); }
                return;
            case "closePanel": closePopup(); return;
            case "openTrips": openTrips(); return;
            case "placePopup": if (focusPopup != null) focusPopup.position(); return;
            case "fps": showFps(fps == null); return;
            case "unitsChanged": panels.invalidatePanels(); queueRail(0); return;
            case "editGraphs": showPanel("graphs",panels.createPopup("graphs",graphWidget()),false); return;
            case "save": saveView(true); return;
            case "toggleClimatePower":
                climatePulse.suppress(SystemClock.uptimeMillis()+2500);
                break;
        }
        if (desktop.openRailAction(action)) {
            if (!desktop.isPaging()) closePopup();
            queueRail(0);
            return;
        }
        switch (action) {
            case "ac": case "openClimate": onCard("climate"); return;
            case "openConsumption": onCard("consumption"); return;
            case "openPower": onCard("power"); return;
            case "openVehicleStatus": onCard("status"); return;
            case "openTires": case "openRoofControls": onWidgetPanel("status"); return;
            case "openRange": onCard("range"); return;
            case "openDriving": case "openDrivingOnePedal": onCard("driving"); return;
        }
        if (panels.handleDockCommand(action)) { queueRail(0); return; }
        controls.action(action);
    }

    @Override public void onCard(String type) {
        openCard(type, true);
    }

    @Override public void onWidgetPanel(String type) {
        openCard(type, false);
    }

    /** Viagens (the GWM hub): ENERGIA's popup as the trip manager, at full width as in 1.0.3. */
    private void openTrips() {
        if (released || !revealed || desktop.isPaging()) return;
        desktop.setLegacyPreference("h6_energy_popup_wide", "1");
        panels.energyPopupSelection.openManager = true;
        // As in 1.0.3 Viagens opens on its first row; only ‹ Viagens keeps the one chosen.
        panels.energyPopupSelection.managerKey = "";
        showPanel("consumption", panels.createPopup("consumption", null), false);
    }

    private void openCard(String type, boolean useDestination) {
        if (released || !revealed || type == null || desktop.isPaging()) return;
        if (useDestination) {
            if (type.equals(popup)) { closePopup(); return; }
            if (desktop.openWidgetDestination(type)) {
                if (!desktop.isPaging()) closePopup();
                return;
            }
        }
        showPanel(type,panels.createPopup(type,"graphs".equals(type) ? graphWidget() : null),false);
    }

    boolean interactive() { return revealed && !released && !loading && modelError == null && foreground; }
    boolean showing(String id) { return id.equals(popup); }

    private void updateOverlayPolicy() {
        boolean raised = studioOpen || (overlay != null && !setup);
        updateOfferVisibility();
        refreshCameraShortcut();
        if (chromeRaised == raised) return;
        chromeRaised = raised;
        launcher.setChromeOnTop(raised);
    }

    void selectLens(String group) {
        if (!interactive() || !sceneWanted || appsOnly || xray || preview!=null) {
            toast("Abra a vista externa do carro para escolher a lente");
            return;
        }
        closePopup();
        boolean rear = "fogRear".equals(group);
        scene.setOrbit(false);
        scene.setCameraCycle(false);
        scene.setCameraPreset(rear ? "rear" : "front");
        TextView prompt = text(rear ? "Toque na lente traseira   ·   Cancelar" : "Toque na lente dianteira   ·   Cancelar",16);
        prompt.setGravity(Gravity.CENTER);
        prompt.setBackground(box(0xec111b25,20));
        prompt.setTextColor(Color.WHITE);
        prompt.setPadding(dp(24),0,dp(24),0);
        prompt.setOnClickListener(v -> finishLensSelection());
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-2,dp(48),Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        params.topMargin = dp(36);
        lensPrompt = prompt;
        updateOfferVisibility();
        addView(prompt,params);
        scene.setLensTap(point -> {
            if (!prompt.isEnabled()) return;
            prompt.setEnabled(false);
            scene.pickLens(group,point,result -> {
                if (lensPrompt!=prompt) return;
                prompt.setEnabled(true);
                if (result==null) {
                    toast("Toque diretamente na lente com a câmera parada");
                    return;
                }
                desktop.setLegacyPreference(FOG_SELECTION,result);
                if (rear) finishLensSelection();
                else prompt.setText("Toque em outra lente dianteira   ·   Concluir");
                toast("Seleção de neblina atualizada");
            });
        });
    }

    private void finishLensSelection() {
        if (lensPrompt==null) return;
        removeView(lensPrompt);
        lensPrompt = null;
        updateOfferVisibility();
        scene.setLensTap(null);
        scene.setOrbit(flag("camOrbitEnabled",false));
        scene.setCameraCycle(flag("camCycleEnabled",false));
    }

    private void showHotspot(int panel) {
        if (!interactive() || !sceneWanted || appsOnly || desktop.isPaging() || overlay!=null || preview!=null) return;
        String id;
        switch (panel) {
            case NativeSceneState.XRAY: desktop.setXray(!xray); return;
            case NativeSceneState.ROOF: id = "hotspotRoof"; break;
            case NativeSceneState.WINDOWS: id = "hotspotWindows"; break;
            case NativeSceneState.TRUNK: id = "hotspotTrunk"; break;
            default: return;
        }
        PointF anchor = new PointF();
        if (!scene.hotspotPosition(panel,anchor)) return;
        anchor.offset(scene.getX(),scene.getY());
        showPanel(id,panels.createPopup(id,null),true,anchor);
    }

    void showPanel(String id, View body, boolean compact) {
        showPanel(id,body,compact,null);
    }

    private void showPanel(String id, View body, boolean compact, PointF anchor) {
        showPanel(id,body,compact,anchor,true);
    }

    void showPanel(String id, View body, boolean compact, PointF anchor, boolean animate) {
        if (released) return;
        finishLensSelection();
        boolean useFocus = !compact
                && (body instanceof NativePanels.Panel || body instanceof NativeDefaultAppPicker);
        NativeFocusPopup previous = useFocus ? focusPopup : null;
        dismissPopup(false, previous != null);
        popup = id;
        FrameLayout shade = desktop.createSwipeOverlay();
        overlay = shade;
        updateOverlayPolicy();
        if (useFocus) {
            NativeFocusPopup focus = body instanceof NativePanels.Panel
                    ? new NativeFocusPopup(this, shade, (NativePanels.Panel) body)
                    : new NativeFocusPopup(this, shade, body, id);
            focusPopup = focus;
            placePanel = focus::position;
            addView(shade, full());
            focus.open(previous);
            return;
        }
        shade.setBackgroundColor(compact ? 0x10000000 : 0x5505090e);
        shade.setOnClickListener(v -> closePopup());
        FrameLayout frame = new FrameLayout(activity);
        frame.setClickable(true);
        frame.setBackground(box(desktop.isLightTheme() ? 0xffedf2f6 : 0xff111b25,24));
        frame.setClipToOutline(true);
        frame.setElevation(dp(8));
        frame.addView(body,full());
        TextView close = text("×",28);
        close.setTextColor(desktop.isLightTheme() ? 0xff233441 : 0xffeef7ff);
        close.setContentDescription("Fechar");
        close.setBackground(box(0x20495560,24));
        close.setOnClickListener(v -> closePopup());
        LayoutParams cp = new LayoutParams(dp(46),dp(46),Gravity.TOP | Gravity.END);
        cp.topMargin = cp.rightMargin = dp(10);
        frame.addView(close,cp);
        shade.addView(frame);
        addView(shade,full());
        Runnable position = () -> {
            Rect area = desktop.popupBounds();
            if (area == null || area.isEmpty()) area = new Rect(0,0,getWidth(),getHeight());
            Rect workspace = activity.popupWorkspaceBounds();
            if (!workspace.isEmpty() && !area.intersect(workspace)) area.set(workspace);
            int margin = dp(12);
            int w = Math.max(1,Math.min(area.width()-2*margin,dp(compact ? 572 : 1024)));
            int h = Math.max(1,Math.min(area.height()-2*margin,dp(610)));
            if (anchor!=null) {
                w = Math.min(w,dp("hotspotTrunk".equals(id) ? 280 : 376));
                h = Math.min(h,dp("hotspotRoof".equals(id) ? 340 : "hotspotWindows".equals(id) ? 180 : 130));
            }
            LayoutParams lp = new LayoutParams(w,h,Gravity.TOP | Gravity.START);
            lp.leftMargin = compact ? area.left + margin : area.centerX() - w/2;
            lp.topMargin = area.centerY() - h/2;
            if (anchor!=null) {
                int right = Math.round(anchor.x)+dp(30);
                int left = right+w <= area.right-margin ? right : Math.round(anchor.x)-dp(30)-w;
                lp.leftMargin = Math.max(area.left+margin,Math.min(area.right-margin-w,left));
                lp.topMargin = Math.max(area.top+margin,Math.min(area.bottom-margin-h,Math.round(anchor.y)-h/2));
            }
            LayoutParams prior = (LayoutParams)frame.getLayoutParams();
            if (prior==null || prior.width!=w || prior.height!=h || prior.leftMargin!=lp.leftMargin
                    || prior.topMargin!=lp.topMargin) frame.setLayoutParams(lp);
        };
        placePanel = position;
        position.run();
        shade.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r-l != or-ol || b-t != ob-ot) position.run();
        });
        if (animate) animateEntry(frame,compact && anchor==null);
    }

    private int setupPanelWidth(boolean editing) {
        int screen = getResources().getDisplayMetrics().widthPixels;
        return Math.min(dp(editing ? 680 : 760), Math.round(screen * (editing ? .44f : .46f)));
    }

    void setSetupPlateEditing(boolean editing) {
        if (setupPanel == null) return;
        LayoutParams layout = (LayoutParams) setupPanel.getLayoutParams();
        layout.width = setupPanelWidth(editing);
        layout.gravity = Gravity.START | (editing ? Gravity.TOP : Gravity.CENTER_VERTICAL);
        layout.topMargin = editing ? dp(12) : 0;
        setupPanel.setLayoutParams(layout);
    }

    void showWelcome() {
        NativeVehicleSetup.SetupPanel body = new NativeVehicleSetup(this).build(true);
        popup = "welcome";
        // The preview and the backdrop share the full home bounds. Keep blank
        // panel space local and bypass desktop swipes on the dimmed dashboard.
        body.setClickable(true);
        FrameLayout container = new FrameLayout(activity) {
            @Override public boolean onTouchEvent(android.view.MotionEvent event) {
                return scene.handleSceneTouch(event,true) || super.onTouchEvent(event);
            }
        };
        overlay = container;
        container.setClickable(true);
        LayoutParams layout = new LayoutParams(setupPanelWidth(false),
                LayoutParams.WRAP_CONTENT,Gravity.CENTER_VERTICAL | Gravity.START);
        layout.leftMargin = dp(64);
        container.addView(body,layout);
        setupPanel = body;
        body.setModelLoading(loading);
        addView(container,full());
        animateEntry(body,true);
    }

    private void animateEntry(View v,boolean left) {
        v.setAlpha(0);
        v.setTranslationX(left ? -dp(38) : 0);
        v.setTranslationY(left ? 0 : dp(30));
        v.setScaleX(.965f);
        v.setScaleY(.965f);
        v.animate().translationX(0).translationY(0).scaleX(1).scaleY(1).alpha(1)
                .setInterpolator(new DecelerateInterpolator()).setDuration(270).start();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (automaticClimate() && event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            handler.removeCallbacks(autoClose);
            handler.postDelayed(autoClose,10000);
        }
        return super.dispatchTouchEvent(event);
    }

    void closePopup() { if (!setup) dismissPopup(true); }
    private void dismissPopup(boolean animate) {
        dismissPopup(animate, false);
    }

    private void dismissPopup(boolean animate, boolean replacingFocus) {
        View old = overlay;
        if (old == null) {
            if (!animate && focusPopup != null) focusPopup.dismiss(false, replacingFocus);
            return;
        }
        old.setEnabled(false);
        if (climatePulse.popupDismissed(popup)) handler.removeCallbacks(showClimate);
        popup = null;
        overlay = null;
        setupPanel = null;
        placePanel = null;
        if (!replacingFocus) updateOverlayPolicy();
        handler.removeCallbacks(autoClose);
        if (focusPopup != null) {
            focusPopup.dismiss(animate, replacingFocus);
        } else if (animate) old.animate().alpha(0).setDuration(160).withEndAction(() -> removeView(old)).start();
        else removeView(old);
    }

    void focusPopupRemoved(NativeFocusPopup removed) {
        if (focusPopup == removed) focusPopup = null;
    }

    boolean onBack() {
        if (setup) return true;
        if (lensPrompt!=null) { finishLensSelection(); return true; }
        if (overlay != null) { closePopup(); return true; }
        return desktop.onBack();
    }

    void activityResult(int requestCode,int resultCode,Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) return;
        if (requestCode != PICK_WALLPAPER && requestCode != PICK_ENV && requestCode != PICK_WHEEL) return;
        Uri uri = data.getData();
        if (uri == null) return;
        if (requestCode == PICK_WALLPAPER) {
            if (retainDocument(uri)) desktop.setWallpaperUri(uri);
        } else {
            boolean wheel = requestCode == PICK_WHEEL;
            importAsset(uri, wheel, result -> {
                if (result == NativeSceneRenderer.AssetLoad.FAILED)
                    toast(wheel ? "Não foi possível carregar a roda." : "Não foi possível abrir o ambiente HDR.");
            });
        }
    }

    private boolean retainDocument(Uri uri) {
        try {
            activity.getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return true;
        } catch (SecurityException ex) {
            toast("O provedor não permite manter acesso ao arquivo.");
            return false;
        }
    }

    void importAsset(Uri uri, boolean wheel, java.util.function.Consumer<NativeSceneRenderer.AssetLoad> callback) {
        int request = wheel ? 0 : environment.begin();
        if (!wheel) controls.refreshEnvironment();
        String targetTrim = trim;
        int startingSizeRevision = wheelDiameterRevision;
        int startingBrakeRevision = brakeRevision;
        java.util.function.Consumer<NativeSceneRenderer.AssetLoad> complete = result -> {
            if (released || result == NativeSceneRenderer.AssetLoad.SUPERSEDED
                    || (wheel ? !targetTrim.equals(trim) : !environment.current(request))) {
                if (!released && !wheel && environment.current(request)) {
                    environment.cancel();
                    controls.refreshEnvironment();
                }
                callback.accept(NativeSceneRenderer.AssetLoad.SUPERSEDED);
                return;
            }
            if (result == NativeSceneRenderer.AssetLoad.FAILED || !retainDocument(uri)) {
                if (wheel) applySavedWheel();
                else applySavedEnvironment();
                callback.accept(NativeSceneRenderer.AssetLoad.FAILED);
                return;
            }
            if (wheel) {
                commitWheelSelection(uri.toString(),startingSizeRevision,startingBrakeRevision);
            } else {
                environment.complete(request,uri.toString(),true);
                refreshEnvironment();
            }
            callback.accept(NativeSceneRenderer.AssetLoad.INSTALLED);
        };
        if (wheel) scene.setCustomWheel(uri,complete);
        else scene.setCustomHdri(uri,complete);
    }

    private View offer;
    void refreshPermissions() {
        handler.removeCallbacks(permissionCheck);
        if (!revealed || !foreground || released) return;
        hideOffer();
        handler.postDelayed(permissionCheck,Math.max(800,permissionAt-SystemClock.uptimeMillis()));
    }

    private void hideOffer() {
        if (offer != null) removeView(offer);
        offer = null;
    }

    private void updateOfferVisibility() {
        if (offer!=null) offer.setVisibility(overlay==null && !studioOpen && lensPrompt==null && !appsOnly
                ? VISIBLE : GONE);
    }

    private void showPermissionOffer() {
        if (offer!=null || !revealed || !foreground || released || setup) return;
        String missing = launcher.missingRuntimePermissions();
        if (missing.isEmpty()) return;
        offer = new NativePermissionOffer(this,missing);
        addView(offer,full());
        updateOfferVisibility();
    }

    void dismissPermissions(boolean allow) {
        deferPermissions(10000);
        if (allow) launcher.requestRuntimePermissions();
    }

    void deferPermissions(long delayMs) {
        permissionAt = SystemClock.uptimeMillis() + delayMs;
        refreshPermissions();
    }

    private final Runnable stats = new Runnable() {
        @Override public void run() {
            if (released || !foreground || fps == null) return;
            long now = SystemClock.elapsedRealtime();
            long count = scene.getRenderedFrameCount();
            long interval = Math.max(1,now-lastSample);
            float rate = (count-lastFrameCount)*1000f/interval;
            float submitMs = scene.getLastFrameSubmitNanos()/1_000_000f;
            fps.setText(String.format(Locale.ROOT,"%.1f FPS  ·  %.1f ms",rate,submitMs));
            if (activity.isDebuggableBuild()) Log.i("H6Perf",String.format(Locale.ROOT,
                    "{\"frames\":%d,\"intervalMs\":%d,\"fps\":%.2f,\"lastSubmitMs\":%.3f}",
                    count-lastFrameCount,interval,rate,submitMs));
            lastFrameCount = count;
            lastSample = now;
            handler.postDelayed(this,1000);
        }
    };

    private void startStats() {
        handler.removeCallbacks(stats);
        lastFrameCount = scene.getRenderedFrameCount();
        lastSample = SystemClock.elapsedRealtime();
        handler.postDelayed(stats,1000);
    }
    void showFps(boolean enable) {
        if (enable && fps == null) {
            fps = text("FPS",16);
            fps.setBackground(box(0xcb0c1820,16));
            fps.setOnClickListener(v -> showFps(false));
            LayoutParams lp = new LayoutParams(dp(188),dp(42),Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            lp.topMargin = dp(8);
            addView(fps,lp);
            startStats();
        } else if (!enable && fps != null) {
            handler.removeCallbacks(stats);
            removeView(fps);
            fps = null;
        }
        put("showFps",enable);
    }

    @Override public String legacyPreference(String key,String fallback) {
        return desktop.legacyPreference(key,fallback);
    }
    @Override public String pref(String key,String fallback) { return desktop.preference(key,fallback); }
    boolean flag(String key,boolean fallback) {
        String value = pref(key,String.valueOf(fallback));
        return "1".equals(value) || Boolean.parseBoolean(value);
    }
    float number(String key,float fallback) {
        try {
            float value = Float.parseFloat(pref(key,String.valueOf(fallback)));
            return Float.isFinite(value) ? value : fallback;
        } catch (NumberFormatException ex) { return fallback; }
    }
    @Override public void put(String key,Object value) {
        desktop.setPreference(key,value);
        queueRail(0);
    }
    String trim() { return trim; }
    int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    GradientDrawable box(int color,int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(color);
        return shape;
    }
    TextView text(String label,int size) {
        TextView view = new TextView(activity);
        view.setText(label);
        view.setTextColor(Color.WHITE);
        view.setTextSize(size);
        view.setGravity(Gravity.CENTER);
        return view;
    }
    private static LayoutParams full() { return new LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT); }
    void toast(String message) { Toast.makeText(activity,message,Toast.LENGTH_SHORT).show(); }
}
