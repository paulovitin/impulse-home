# Only the instrumented preview needs these cross-APK calls. Production uses the usual R8 rules.
-keep,allowoptimization class com.havalh6.viewer.NativeHome { !private *; }
-keep,allowoptimization class com.havalh6.viewer.TripStore {
    <init>(android.content.Context,java.lang.String);
    void saveCheckpoint(java.lang.String,long);
    com.havalh6.viewer.TripState loadCheckpoint();
    void insertTrip(com.havalh6.viewer.TripSummary);
    void discardTrip(long);
    boolean appendPoints(long,java.util.List);
    void setTripPlaces(long,java.lang.String,java.lang.String,java.lang.String,java.lang.String);
    void pruneCycles(int);
    double[][] fixes(long,int);
    java.lang.String tripJson(long,int);
    java.lang.String livePointsJson(long,long,int,java.util.List);
    com.havalh6.viewer.TripStore$ExportCount exportTrips(java.io.Writer,java.io.Writer,long,java.util.Set);
}
-keep,allowoptimization class com.havalh6.viewer.TripStore$ExportCount { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NetworkInput {
    static android.graphics.Bitmap image(byte[],int);
}
-keep,allowoptimization class com.havalh6.viewer.TripExport$Publication { !private *; }
-keep,allowoptimization class com.havalh6.viewer.LegacyLevelDb {
    static byte[] decodeSnappy(byte[],int,int,int);
}
-keep,allowoptimization class com.havalh6.viewer.PersistBackup {
    static boolean armed(...);
    static void restoreIfFresh(android.content.Context,java.io.File);
    static void backupTrips(android.content.Context,android.database.sqlite.SQLiteDatabase,java.io.File);
    static boolean checkpoint(...);
    static byte[] snapshot(...);
}
-keep,allowoptimization class com.havalh6.viewer.TripRecorder {
    static void closeBatch(...);
    static boolean flushPoints(...);
    static void recordFix(...);
}
-keep,allowoptimization class com.havalh6.viewer.TripEngine {
    <init>(...);
    void onSignal(...);
    void tick(long);
    void restore(...);
    void finishNow(long);
    boolean isOpen();
    java.lang.String checkpoint();
    com.havalh6.viewer.TripSummary live(long);
}
-keep,allowoptimization interface com.havalh6.viewer.TripEngine$Listener { *; }
-keep,allowoptimization class com.havalh6.viewer.TripStop
-keep,allowoptimization class com.havalh6.viewer.TripSetting
-keep,allowoptimization class com.havalh6.viewer.TripPoint {
    <init>(...);
    long t;
    boolean hasFix();
}
-keep,allowoptimization class com.havalh6.viewer.TripState {
    <init>();
    boolean open;
    long startMs;
    java.lang.String encode();
}
-keep,allowoptimization class com.havalh6.viewer.TripSummary {
    <init>(com.havalh6.viewer.TripState,long,double);
    long startMs;
}
-keep,allowoptimization class com.havalh6.viewer.NativeEnvironmentSelection {
    java.lang.String imported();
    java.lang.String active();
    boolean loading();
}
-keepclassmembers,allowoptimization class com.havalh6.viewer.TripExportProvider {
    static java.lang.String authority(android.content.Context);
}
-keepclassmembers,allowoptimization class com.havalh6.viewer.MainActivity {
    android.graphics.Rect popupWorkspaceBounds();
    void notifyMediaNowPlaying(org.json.JSONObject);
    void onLauncherPackageEvent(android.content.Intent);
    static java.util.Map launcherAppsByPackage(java.util.List);
}
-keep,allowoptimization class com.havalh6.viewer.NativeDesktopStore { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeDesktopStore$Desktop { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeDesktopView { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeDesktopWallpaper$Entry
-keep,allowoptimization class com.havalh6.viewer.NativeDesktopWallpaper {
    java.lang.Boolean bright(com.havalh6.viewer.NativeDesktopWallpaper$Entry);
    android.graphics.Bitmap blurred(com.havalh6.viewer.NativeDesktopWallpaper$Entry, int);
}
-keep,allowoptimization interface com.havalh6.viewer.NativeDesktopView$Host { *; }
-keep,allowoptimization class com.havalh6.viewer.NativeDesktopStore$Widget { <init>(...); }
-keep,allowoptimization class com.havalh6.viewer.NativeDesktopStore$Size { <init>(int,int); }
-keep,allowoptimization class com.havalh6.viewer.NativeSceneView { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeSceneAssets {
    static java.nio.ByteBuffer readImported(java.io.InputStream);
}
-keep,allowoptimization class com.havalh6.viewer.NativeRimImport {
    static com.havalh6.viewer.NativeRimFit$WheelProfile measure(java.nio.ByteBuffer);
}
-keep,allowoptimization class com.havalh6.viewer.NativeRimFit$WheelProfile { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeRimCatalog {
    static com.havalh6.viewer.NativeRimCatalog read(java.io.InputStream);
    com.havalh6.viewer.NativeRimFit$WheelProfile wheelProfile(java.lang.String);
}
-keep,allowoptimization interface com.havalh6.viewer.NativeSceneView$MotionProbe { *; }
-keep,allowoptimization enum com.havalh6.viewer.NativeSceneRenderer$AssetLoad { *; }
# The preview's cancellation test observes pending loads on the render thread.
-keepclassmembers class com.havalh6.viewer.NativeSceneView {
    android.os.Handler renderHandler;
    com.havalh6.viewer.NativeSceneRenderer renderer;
}
-keep,allowoptimization class com.havalh6.viewer.NativeSceneRenderer {
    com.havalh6.viewer.NativeSceneRenderer$Request activeLoad;
    com.havalh6.viewer.NativeSceneModel model;
    int[] rimEntities;
    void loadModel(...);
    void setWheel(...);
}
-keep,allowoptimization class com.havalh6.viewer.NativeSceneRenderer$Request {
    int kind;
    boolean cancelled;
    com.havalh6.viewer.NativeSceneAssets donorData;
    com.google.android.filament.gltfio.FilamentAsset donor;
    com.google.android.filament.gltfio.FilamentAsset asset;
}
-keep,allowoptimization class com.havalh6.viewer.NativeSceneModel {
    boolean gt;
    com.google.android.filament.gltfio.FilamentAsset wheelDonor;
    int tyreMorphCount();
}
-keep,allowoptimization class com.havalh6.viewer.NativeSceneState { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeSceneState$OpeningTargets {
    void copyInto(int[]);
}
-keep,allowoptimization enum com.havalh6.viewer.NativeSceneState$Signal {
    static com.havalh6.viewer.NativeSceneState$Signal MIRROR_FOLD;
    java.lang.String key;
}
-keep,allowoptimization class com.havalh6.viewer.NativePlate { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeSceneVignette { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeSceneCameraPose { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeSceneCameraFlight {
    static com.havalh6.viewer.NativeSceneCameraPose preset(java.lang.String);
}
-keep,allowoptimization class com.havalh6.viewer.NativeRouteMap { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativeRouteMapData
-keep,allowoptimization class com.havalh6.viewer.NativeRouteMapData$Camera { !private *; }
-keep,allowoptimization class com.havalh6.viewer.MainActivity$AppLauncherBridge { !private *; }
-keep,allowoptimization class com.havalh6.viewer.MainActivity$CatalogApp { java.lang.String packageName; }
-keep,allowoptimization class com.havalh6.viewer.ProjectionPresence {
    static java.lang.String androidAutoAppPackage();
    static boolean isProjectionPackage(java.lang.String);
}
-keep,allowoptimization class com.havalh6.viewer.NativePanels { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelDriving {
    static java.lang.String source(com.havalh6.viewer.NativePanels);
}
-keep,allowoptimization class com.havalh6.viewer.NativePanelPlayback { long position(long,long); }
-keep,allowoptimization interface com.havalh6.viewer.NativeDesktopView$ScrollContainer
-keep,allowoptimization class com.havalh6.viewer.NativePanelEnergy$Snapshot { !private *; }
-keep,allowoptimization class com.havalh6.viewer.MediaProjectionTracks { !private *; }
-keep,allowoptimization class com.havalh6.viewer.TripSignals { static double parseNumber(java.lang.String); }
-keep,allowoptimization class com.havalh6.viewer.MediaTrack { !private *; }
-keep,allowoptimization class com.havalh6.viewer.CarPlaySource { !private *; }
-keep,allowoptimization interface com.havalh6.viewer.CarPlaySource$Listener { *; }
-keep,allowoptimization class com.havalh6.viewer.MediaCenterSource { !private *; }
-keep,allowoptimization interface com.havalh6.viewer.MediaCenterSource$Listener { *; }
-keep,allowoptimization class com.havalh6.viewer.MediaNowPlaying {
    static void emitFromController(android.media.session.MediaController);
}
-keep,allowoptimization interface com.havalh6.viewer.NativePanels$Host { *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelClimate$Climate { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelClimateFan { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelClimatePending$Phase { *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelClimatePulse { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanels$Panel { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelPower$Snapshot { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelPower$History { int count; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelPower$Flow { boolean engineCharging(); }
-keep,allowoptimization class com.havalh6.viewer.NativePanelRange$Data { org.json.JSONArray cycles; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelStatus { !private *; }
-keep,allowoptimization class com.havalh6.viewer.NativePanelStatus$Snapshot { !private *; }

# Reflective fault injection only in the dedicated benchmark target.
-keepclassmembers class com.havalh6.viewer.NativeSceneRenderer {
    java.lang.String installedGhost;
    java.lang.Integer paint;
    boolean xrayVisible;
    com.havalh6.viewer.NativeSceneRenderer$Request[] requests;
    com.google.android.filament.Scene scene;
    void requestAsset(int,java.lang.String);
    void requestFrame();
}
-keepclassmembers class com.havalh6.viewer.NativeSceneModel {
    int[] chassis;
}
-keepclassmembers class com.google.android.filament.Scene {
    boolean hasEntity(int);
    void removeEntities(int[]);
    void addEntities(int[]);
}
