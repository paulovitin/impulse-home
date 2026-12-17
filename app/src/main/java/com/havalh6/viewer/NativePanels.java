package com.havalh6.viewer;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.havalh6.viewer.NativePanelClimatePending.ClimateEvent;
import com.havalh6.viewer.NativePanelClimatePending.Request;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

/** Native dashboard widgets and the content of their focused panels. */
final class NativePanels {
    interface Host {
        void onAction(String action);
        boolean requestVehicleControl();
        boolean requestCarDataWrite();
        void onCommand(String command, String value);
        default void beginRoofGesture(int index) {}
        void onOpening(int index, int percent, boolean manual);
        void onCard(String type);
        default void onWidgetPanel(String type) { onCard(type); }
        String read(String key);
        default TripBridge trips() { return null; }
        /** The camera's recordings, for the trip manager; null where there is no recorder. */
        default CameraRecorder recorder() { return null; }
        default void playRecording(String id) {}
        default void playTrip(long start) {}
        /** Debug builds: a demo recording as a trip, with the demo trip's points ({"points": [...]}). */
        default void playDemoTrip(String id, String json) {}
        default MediaTrack media() { return null; }
        default Bitmap mediaArt() { return null; }
        default Drawable sourceIcon(String packageName, String label) { return null; }
        default void onPanelChanged() {}
        default String pref(String key, String fallback) { return fallback; }
        default String legacyPreference(String key, String fallback) { return fallback; }
        default void put(String key, Object value) {}
        default boolean canPrompt() { return true; }
        default boolean copyAudioLevels(float[] levels) { return false; }
        void onGraphLayoutChanged();
    }

    static final String DEMO = "DEMO · SIMULADO · NÃO É DO VEÍCULO";
    static final String READY = "car.basic.driving_ready_state";
    static final String SPEED = "car.basic.vehicle_speed";
    static final String SOC = "car.ev_info.cur_battery_power_percentage";
    static final String VOLTS = "car.ev_info.power_battery_voltage";
    static final String AMPS = "car.ev_info.cur_charge_current";
    static final String EV_RANGE = "car.ev_info.electric_mode_remain_odometer";
    static final String FUEL_RANGE = "car.ev_info.fuel_mode_remain_odometer";
    static final String FUEL_LEVEL = "car.basic.remain_fuel_percentage";
    static final String FLOW = "haval.power.flow";
    static final String DEMO_KEY = "app.viewer.demo";
    static final String MEDIA_KEY = "app.viewer.media";
    static final String MEDIA_POSITION = "app.viewer.mediaPosition";
    static final String MEDIA_LYRICS = "app.viewer.lyrics";
    static final long FRESH_MS = 120_000;
    private static final long BUS_LIVE_MS = 20_000;
    private final LongSupplier signalClock;
    private long lastVehicleFrame = -1;
    private boolean busExpiryScheduled;
    private final Runnable busExpiry = this::checkBusExpiry;
    static final long WRITE_MS = 8_000;
    static final int FUEL_COLOR = 0xffefac63;
    static final int REGEN_COLOR = 0xff53ed91;

    final Context context;
    final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayList<Panel> active = new ArrayList<>();
    private final Map<String, Signal> signals = new HashMap<>();
    private final Map<String, String> preview = new HashMap<>();
    private final Map<String, Signal> pending = new LinkedHashMap<>();
    private final Map<String, StagedWrite> staged = new HashMap<>();
    final NativePanelRoofGesture.Owner glassDrag = new NativePanelRoofGesture.Owner();
    final NativePanelRoofGesture.Owner shadeDrag = new NativePanelRoofGesture.Owner();

    private final NativeSceneOpeningStatus bodyCommands = new NativeSceneOpeningStatus();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Runnable refreshTask = this::refresh;
    private final Runnable tick = this::tick;
    private final Runnable expireWrites = this::expireWrites;
    private final Runnable expireBodyCommands = this::expireBodyCommands;
    private boolean queued;
    private boolean released;
    private long climateSignalOrder;
    private String syncedPassenger;
    boolean foreground;
    private boolean night = true;
    private String mediaRaw;
    private JSONObject media;
    private NativePanelGlance.Media mediaSnapshot;
    final NativePanelPlayback playback = new NativePanelPlayback();
    final NativePanelLyrics lyrics = new NativePanelLyrics();
    private boolean lyricsRetryQueued;
    private final Runnable lyricsRetry = () -> {
        lyricsRetryQueued = false;
        retryLyrics(true);
    };
    boolean lyricsOpen;
    final NativePanelPower.History powerHistory = new NativePanelPower.History();
    final NativePanelEnergy.History energyHistory = new NativePanelEnergy.History();
    final NativePanelEnergy.Selection energyPopupSelection = new NativePanelEnergy.Selection();
    final NativePanelRange.Data rangeData = new NativePanelRange.Data();
    final NativePanelEnergy.Data energyData = new NativePanelEnergy.Data();
    final NativePanelNavigation navigation = new NativePanelNavigation();
    private final Runnable navDemoTick = this::advanceNavDemo;
    private boolean navDemoQueued, navRail;
    private final Runnable doorTick = this::advanceDoors;
    private boolean doorTickQueued, statusRail;
    private int doorPhase;
    final NativePanelArt art = new NativePanelArt(this);
    final NativePanelPrice prices = new NativePanelPrice(this);
    final NativePanelGraphs.Data graphData = new NativePanelGraphs.Data();
    String regenBeforeOnePedal = "";

    NativePanels(Context context, Host host) {
        this(context, host, SystemClock::elapsedRealtime);
    }

    NativePanels(Context context, Host host, LongSupplier signalClock) {
        this.context = context;
        this.host = host;
        this.signalClock = signalClock;
    }

    View createWidget(NativeDesktopStore.Widget widget) {
        return build(widget.type, false, widget.size.w, widget.size.h, widget);
    }
    Panel createPopup(String type, NativeDesktopStore.Widget widget) { return build(type, true, 3, 2, widget); }

    void invalidatePanels() { dirty(null); }

    NativePanelNavigation.Snapshot navigationSnapshot() {
        return navigation.snapshot(demo(), System.currentTimeMillis());
    }

    boolean navigationGuidingOrConnected() {
        return navigation.guidingOrConnected();
    }

    void setForeground(boolean value) {
        if (foreground == value) return;
        foreground = value;
        // Only cancel taps still inside the debounce window. Released drags and
        // already transmitted commands keep their normal confirmation tracking.
        if (!value) {
            // A later resume must not actuate an adjustment from the previous visit.
            cancelClimateRetries();
            discardStagedWrites();
            glassDrag.replace(null);
            shadeDrag.replace(null);
        }
        prices.setForeground(value);
        handler.removeCallbacks(tick);
        handler.removeCallbacks(busExpiry);
        busExpiryScheduled = false;
        handler.removeCallbacks(expireBodyCommands);
        cancelLyricsRetry();
        updateNavDemoTimer();
        updateDoorTimer();
        if (value) {
            if (!pending.isEmpty()) scheduleWriteExpiry();
            scheduleBodyExpiry(SystemClock.elapsedRealtime());
            scheduleBusExpiry(SystemClock.elapsedRealtime());
            invalidatePanels();
            scheduleTick();
            syncLyrics();
        }
    }

    void fillRail(JSONObject payload) {
        int timed = NativePanelRail.fill(this, payload);
        navRail = (timed & NativePanelRail.NAVIGATION) != 0;
        statusRail = (timed & NativePanelRail.STATUS) != 0;
        updateNavDemoTimer();
        updateDoorTimer();
    }

    int demoDoorPhase() { return doorPhase; }

    private boolean showDemoDoors() {
        if (released || !foreground || !demo() || known(NativePanelStatus.DOORS)
                || preview.containsKey(NativePanelStatus.DOORS)) return false;
        if (statusRail) return true;
        for (int i = 0; i < active.size(); i++) {
            Panel panel = active.get(i);
            if (panel.type.equals("status") && panel.isShown()) return true;
        }
        return false;
    }

    private void updateDoorTimer() {
        boolean enabled = showDemoDoors();
        if (doorTickQueued == enabled) return;
        doorTickQueued = enabled;
        if (enabled) handler.postDelayed(doorTick, 2500);
        else handler.removeCallbacks(doorTick);
    }

    private void advanceDoors() {
        doorTickQueued = false;
        if (!showDemoDoors()) return;
        // The example rotates through five openings and a closed phase between each.
        doorPhase = (doorPhase + 1) % 10;
        dirty(NativePanelStatus.DOORS);
        if (statusRail) host.onPanelChanged();
        updateDoorTimer();
    }

    private boolean navDemoVisible() {
        if (released || !foreground || !demo() || navigation.guidingOrConnected()) return false;
        if (navRail) return true;
        for (Panel panel : active) if (panel.type.equals("navigation") && panel.isShown()) return true;
        return false;
    }

    private void updateNavDemoTimer() {
        boolean visible = navDemoVisible();
        if (visible == navDemoQueued) return;
        navDemoQueued = visible;
        if (visible) handler.postDelayed(navDemoTick, NativePanelNavigation.DEMO_PERIOD);
        else handler.removeCallbacks(navDemoTick);
    }

    private void advanceNavDemo() {
        navDemoQueued = false;
        if (!navDemoVisible()) return;
        navigation.advanceDemo();
        dirty(NativePanelNavigation.NAV);
        if (navRail) host.onPanelChanged();
        updateNavDemoTimer();
    }

    boolean handleDockCommand(String command) {
        switch (command) {
            case "toggleClimatePower":
                NativePanelClimate.Climate climate = new NativePanelClimate.Climate(this);
                if (climate.enabled()) {
                    if (climate.power()) climate.turnOff();
                    else climate.ensurePower(true);
                }
                return true;
            case "cycleDriveMode": NativePanelDriving.cycle(this, "driveMode"); return true;
            case "cyclePowerMode": NativePanelDriving.cycle(this, "powerMode"); return true;
            case "cycleRegenMode": NativePanelDriving.cycle(this, "regen"); return true;
            default: return false;
        }
    }

    JSONObject mediaPayload() {
        String raw = read(MEDIA_KEY);
        if (!raw.equals(mediaRaw)) {
            mediaRaw = raw;
            media = NativePanelRange.parse(raw);
        }
        return media;
    }

    NativePanelGlance.Media mediaSnapshot() {
        if (mediaPayload() == null) return new NativePanelGlance.Media(this);
        if (mediaSnapshot == null) mediaSnapshot = new NativePanelGlance.Media(this);
        return mediaSnapshot;
    }

    void toggleLyrics() {
        lyricsOpen = !lyricsOpen;
        if (lyricsOpen) retryLyrics(false);
        else scheduleLyricsRetry();
        dirty(MEDIA_LYRICS);
    }

    void syncLyrics() {
        if (showingLyrics() && lyrics.select(mediaSnapshot().trackKey)) {
            cancelLyricsRetry();
            dirty(MEDIA_LYRICS);
            action("mediaRequestLyrics");
        }
        scheduleLyricsRetry();
    }

    void retryLyrics(boolean auto) {
        if (!showingLyrics() || !lyrics.retry(mediaSnapshot().trackKey, auto)) return;
        cancelLyricsRetry();
        dirty(MEDIA_LYRICS);
        action("mediaRequestLyrics");
    }

    private boolean showingLyrics() {
        if (released || !foreground || !lyricsOpen) return false;
        for (Panel panel : active) {
            if (panel.mediaLyrics && panel.getWindowVisibility() == View.VISIBLE && panel.isShown()) return true;
        }
        return false;
    }

    private void scheduleLyricsRetry() {
        int delay = lyrics.retryDelay();
        if (delay > 0 && showingLyrics()) {
            if (!lyricsRetryQueued) {
                lyricsRetryQueued = true;
                handler.postDelayed(lyricsRetry, delay);
            }
        } else {
            cancelLyricsRetry();
        }
    }

    private void cancelLyricsRetry() {
        if (!lyricsRetryQueued) return;
        lyricsRetryQueued = false;
        handler.removeCallbacks(lyricsRetry);
    }

    private Panel build(String type, boolean popup, int columns, int rows, NativeDesktopStore.Widget widget) {
        String panelType = canonical(type);
        Panel panel = new Panel(this, panelType, popup, columns, rows);
        switch (panelType) {
            case "climate": NativePanelClimate.build(panel); break;
            case "driving": NativePanelDriving.build(panel); break;
            case "status":
            case "tires":
            case "roof": NativePanelStatus.build(panel); break;
            case "hotspotRoof":
            case "hotspotWindows":
            case "hotspotTrunk": NativePanelStatus.hotspot(panel); break;
            case "range": NativePanelRange.build(panel); break;
            case "power": NativePanelPower.build(panel); break;
            case "consumption": NativePanelEnergy.build(panel); break;
            case "graphs": NativePanelGraphs.build(panel,widget); break;
            case "clock":
            case "clockRail":
            case "media":
            case "navigation":
            case "profile": NativePanelGlance.build(panel); break;
            default:
                panel.title(title(panelType));
                panel.label("Indisponível", 15, false);
                break;
        }
        // Focus panels attach synchronously. Bind their live data once, in attach().
        if (!popup) panel.paint(true);
        return panel;
    }

    private static String canonical(String type) {
        if (type == null) return "";
        switch (type) {
            case "vehicleStatus": return "status";
            case "energy": return "consumption";
            case "driveMode": case "powerMode": case "regen": case "modes": case "onePedal": return "driving";
            case "roofControls": return "roof";
            default: return type;
        }
    }

    static String title(String type) {
        switch (canonical(type)) {
            case "climate": return "Ar condicionado";
            case "driving": return "Controles de condução";
            case "status": return "Status do veículo";
            case "tires": return "Pressão dos pneus";
            case "hotspotWindows": return "Vidros";
            case "hotspotTrunk": return "Porta-malas";
            case "hotspotRoof":
            case "roof": return "Teto e cortina";
            case "range": return "Autonomia";
            case "power": return "Fluxo de energia";
            case "consumption": return "Consumo";
            case "graphs": return "Gráficos";
            case "clock": case "clockRail": return "Relógio";
            case "media": return "Mídia";
            case "navigation": return "Navegação";
            case "profile": return "Perfil";
            default: return type == null ? "" : type;
        }
    }

    void setSignal(String key, String value) {
        if (released || key == null) return;
        String raw = value == null ? "" : value;
        if (key.equals(MEDIA_POSITION)) {
            if (playback.tick(raw)) paintMediaPosition();
            return;
        }
        Signal previous = signals.get(key);
        if (key.equals(DEMO_KEY) && previous != null && !raw.equals(previous.value)) {
            preview.clear();
            discardVehicleCommands();
        }
        // Repeated battery readings are the parked vehicle's heartbeat. Media,
        // phone projection and app preferences must never refresh vehicle state.
        long now = signalClock.getAsLong();
        boolean carSignal = key.startsWith("car.");
        if (carSignal || FLOW.equals(key) || "isNight".equals(key)) {
            boolean recovered = lastVehicleFrame >= 0 && !busLive(now);
            lastVehicleFrame = now;
            if (foreground && !busExpiryScheduled) scheduleBusExpiry(now);
            if (foreground && recovered) vehicleFeedChanged();
        }
        boolean changed = previous == null || !previous.value.equals(raw);
        if (previous == null) {
            previous = new Signal(raw, now);
            signals.put(key, previous);
        } else {
            // A different mode selected in the car wins over a single outstanding choice.
            // With rapid taps the same frame could be a late echo of the previous request.
            if (changed && !pending.isEmpty()) {
                Signal request = pending.get(key);
                if (request != null && !request.replacedPending && request.climate != Request.DEMO
                        && NativePanelDrivingData.modeChanged(key, previous.value, raw)) {
                    pending.remove(key);
                }
            }
            previous.value = raw;
            previous.at = now;
        }
        if (changed && NativePanelClimatePending.SEAT_LIMIT.equals(key) && !pending.isEmpty() && !demo()) {
            int maximum = NativePanelClimatePending.seatLimit(raw, false);
            discardUnsupportedSeat(NativePanelClimatePending.DRIVER_SEAT, maximum);
            discardUnsupportedSeat(NativePanelClimatePending.PASSENGER_SEAT, maximum);
        }
        if (key.equals(NativePanelClimate.DRIVER) || key.equals(NativePanelClimate.PASS)
                || key.equals(NativePanelClimate.SYNC)) {
            previous.climateOrder = ++climateSignalOrder;
            // SYNC may publish only the driver's setpoint. Keep the last confirmed
            // shared value after unlinking, without inventing a passenger bus sample.
            if (key.equals(NativePanelClimate.PASS)) {
                changed |= syncedPassenger != null;
                syncedPassenger = null;
            } else if (NativePanelData.on(read(NativePanelClimate.SYNC).trim())) {
                String driver = read(NativePanelClimate.DRIVER);
                if (NativePanelData.finite(NativePanelData.number(driver))
                        && !NativePanelData.equivalent(confirmedValue(NativePanelClimate.PASS), driver)) {
                    syncedPassenger = driver;
                    confirmWrite(NativePanelClimate.PASS, driver);
                    changed = true;
                }
            }
        }
        if (key.equals(NativePanelNavigation.NAV) || changed && (key.equals(NativePanelNavigation.SESSION)
                || key.equals(NativePanelNavigation.PLACE))) {
            changed = navigation.signal(key, raw, System.currentTimeMillis());
            updateNavDemoTimer();
        }
        if (changed && key.equals(DEMO_KEY)) updateNavDemoTimer();
        if (changed && (key.equals(DEMO_KEY) || key.equals(NativePanelStatus.DOORS))) updateDoorTimer();
        if (key.equals(NativePanelStatus.WINDOWS) && (changed || bodyCommands.moving("windows", now))) {
            boolean confirmed = bodyCommands.confirmWindows(raw, now);
            if (changed || confirmed) scheduleBodyExpiry(now);
            if (confirmed) dirty("app.viewer.body.");
        }
        if (key.equals(NativePanelStatus.SUN) || key.equals(NativePanelStatus.SHADE)) {
            int panel = key.equals(NativePanelStatus.SUN) ? NativeSceneState.ROOF : NativeSceneState.SHADE;
            if (bodyCommands.awaitingRoof(panel)) {
                changed |= bodyCommands.roofReport(panel, NativePanelStatus.reportedRoof(this, panel));
            }
        }
        changed |= confirmWrite(key, raw);
        // A late OFF still ends this pedal session, unless a newer ON is outstanding.
        if (!regenBeforeOnePedal.isEmpty() && NativePanelDrivingData.PEDAL_KEY.equals(key)
                && !awaiting(key) && !demo() && "0".equals(NativePanelDrivingData.toggleState(raw))) {
            regenBeforeOnePedal = "";
        }
        if (key.equals(VOLTS) || key.equals(AMPS)) powerHistory.sample(this, now);
        if (key.equals(VOLTS) || key.equals(AMPS) || key.equals(SPEED)
                || key.equals(NativePanelEnergy.FUEL_INSTANT)) energyHistory.sample(this, now);
        if (carSignal) graphData.signal(this, key, now);
        if (key.equals(MEDIA_KEY)) {
            JSONObject next = mediaPayload();
            Bitmap artwork = host.mediaArt();
            if (artwork == null) {
                MediaTrack track = host.media();
                if (track != null) artwork = track.art;
            }
            NativePanelPlayback.Change publication = playback.publish(next, artwork);
            if (publication == NativePanelPlayback.Change.METADATA || (next == null && changed)) {
                mediaSnapshot = null;
                dirty(key);
                syncLyrics();
            } else if (publication == NativePanelPlayback.Change.POSITION) paintMediaPosition();
            return;
        }
        if (key.equals(MEDIA_LYRICS)) {
            JSONObject result = NativePanelRange.parse(raw);
            if (result != null && lyrics.result(mediaSnapshot().trackKey, result.optString("trackKey"),
                    result.optString("lrc"), result.optBoolean("definitive"))) {
                dirty(key);
                scheduleLyricsRetry();
            }
            return;
        }
        if (changed) dirty(key);
    }

    private void paintMediaPosition() {
        if (!foreground) return;
        for (Panel panel : active) {
            if (!panel.dirty && panel.mediaTick != null && panel.getWindowVisibility() == View.VISIBLE && panel.isShown()) {
                panel.mediaTick.run();
            }
        }
    }

    void setNight(boolean night) {
        if (this.night == night || released) return;
        this.night = night;
        for (int i = 0; i < active.size(); i++) active.get(i).themeDirty = true;
        dirty(null);
    }

    static boolean vehicleSignal(String key) {
        return key.startsWith("car.") || key.startsWith("app.impulse.") || FLOW.equals(key);
    }

    static void removeVehicleSignals(Map<String, ?> values) {
        for (Iterator<String> keys = values.keySet().iterator(); keys.hasNext();) {
            if (vehicleSignal(keys.next())) keys.remove();
        }
    }

    private int vehicleSession;

    int vehicleSession() { return vehicleSession; }

    private void discardVehicleCommands() {
        vehicleSession++;
        glassDrag.replace(null);
        shadeDrag.replace(null);
        pending.clear();
        bodyCommands.clear();
        handler.removeCallbacks(expireBodyCommands);
        handler.removeCallbacks(expireWrites);
        discardStagedWrites();
        regenBeforeOnePedal = "";
        syncedPassenger = null;
    }

    private void discardStagedWrites() {
        for (StagedWrite write : staged.values()) handler.removeCallbacks(write);
        staged.clear();
    }

    void resetVehicleSession() {
        discardVehicleCommands();
        removeVehicleSignals(signals);
        lastVehicleFrame = -1;
        handler.removeCallbacks(busExpiry);
        busExpiryScheduled = false;
        vehicleFeedChanged();
    }

    void release() {
        released = true;
        foreground = false;
        handler.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        art.release();
        prices.release();
        active.clear();
        mediaSnapshot = null;
        playback.publish(null, null);
        preview.clear();
        pending.clear();
        staged.clear();
        bodyCommands.clear();
        signals.clear();
    }

    private void attach(Panel panel) {
        if (released) return;
        active.add(panel);
        panel.paint(true);
        if (active.size() == 1) scheduleTick();
        if (panel.type.equals("navigation")) updateNavDemoTimer();
        if (panel.type.equals("status")) updateDoorTimer();
    }

    private void detach(Panel panel) {
        active.remove(panel);
        if (active.isEmpty()) handler.removeCallbacks(tick);
        if (panel.mediaLyrics) scheduleLyricsRetry();
        if (panel.type.equals("navigation")) updateNavDemoTimer();
        if (panel.type.equals("status")) updateDoorTimer();
    }

    private void dirty(String key) {
        boolean needed = false;
        for (int i = 0; i < active.size(); i++) {
            Panel panel = active.get(i);
            if (key == null || panel.watches(key)) {
                panel.dirty = true;
                needed = true;
            }
        }
        if (needed && !queued && foreground) {
            queued = true;
            handler.postDelayed(refreshTask, 64);
        }
    }

    private void refresh() {
        queued = false;
        if (!foreground) return;
        for (int i = 0; i < active.size(); i++) {
            Panel panel = active.get(i);
            if (panel.dirty && panel.getWindowVisibility() == View.VISIBLE && panel.isShown()) panel.paint(false);
        }
    }

    private void tick() {
        for (int i = 0; i < active.size(); i++) {
            Panel panel = active.get(i);
            if ((panel.dirty || panel.timed) && panel.getWindowVisibility() == View.VISIBLE && panel.isShown()) panel.paint(false);
        }
        scheduleTick();
    }

    private void expireWrites() {
        long now = SystemClock.elapsedRealtime();
        long next = Long.MAX_VALUE;
        boolean expired = false;
        for (Iterator<Map.Entry<String, Signal>> i = pending.entrySet().iterator(); i.hasNext();) {
            Map.Entry<String, Signal> entry = i.next();
            String key = entry.getKey();
            Signal request = entry.getValue();
            long age = now - request.at;
            long remaining = WRITE_MS - age;
            if (request.climate != null) {
                Request before = request.climate;
                Request after = before.transition(ClimateEvent.CLOCK, age);
                if (after.phase == NativePanelClimatePending.Phase.RETRY && before.phase != after.phase) {
                    if (NativePanelClimatePending.confirmed(key, request.value, confirmedValue(key))) {
                        after = after.transition(ClimateEvent.CONFIRM, age);
                    } else if (after == Request.RETRY_QUEUED) {
                        // Leave the iterator before invoking a host that may confirm synchronously.
                        handler.post(() -> retryClimate(key, request));
                    }
                }
                request.climate = after;
                if (before.phase != after.phase) dirty(key);
                remaining = NativePanelClimatePending.nextChange(age, before == Request.DEMO, after.phase);
                assert (remaining <= 0) == (after == Request.FINISHED);
            }
            if (remaining <= 0) {
                assert pending.get(key) == request;
                i.remove();
                expired = true;
            } else {
                next = Math.min(next, remaining);
            }
        }
        if (next < Long.MAX_VALUE) handler.postDelayed(expireWrites, next);
        if (expired) { dirty(null); host.onPanelChanged(); }
    }

    // Removing an unsupported target also invalidates its already posted retry.
    private void discardUnsupportedSeat(String key, int maximum) {
        Signal request = pending.get(key);
        if (request != null && (maximum == 0 || NativePanelData.number(request.value) > maximum)) pending.remove(key);
    }

    private void retryClimate(String key, Signal request) {
        // One absolute climate setting, as in _climWatchConfirm. A retry does
        // not create a new request or extend the original four-second deadline.
        long age = SystemClock.elapsedRealtime() - request.at;
        if (released || !foreground || request.climate != Request.RETRY_QUEUED
                || pending.get(key) != request || staged.containsKey(key) || demo()
                || age >= NativePanelClimatePending.EXPIRE_MS
                || !latchedLive(NativePanelClimate.POWER) || !host.requestCarDataWrite()) return;
        assert pending.get(key) == request && !staged.containsKey(key);
        request.climate = request.climate.transition(ClimateEvent.RETRY, age);
        host.onCommand(key, request.value);
    }

    private void cancelClimateRetries() {
        for (Signal request : pending.values()) {
            request.cancelRetry();
        }
    }

    void supersedeClimateAdjustment(String key) {
        // Once a scrub owns this field, an earlier tap must not fire during
        // the gesture. StagedWrite.run checks its identity before dispatch.
        if (staged.remove(key) != null) {
            dirty(key);
            host.onPanelChanged();
        }
        Signal request = pending.get(key);
        if (request != null) request.cancelRetry();
    }

    private void scheduleTick() {
        if (foreground && !active.isEmpty()) {
            long now = SystemClock.elapsedRealtime();
            handler.postDelayed(tick, 1000 - now % 1000);
        }
    }

    interface Work<T> { T run(); }
    interface Result<T> { void accept(T value); }

    <T> void worker(Work<T> task, Result<T> result) {
        if (released) return;
        worker.execute(() -> {
            T value;
            try { value = task.run(); }
            catch (RuntimeException unavailable) { value = null; }
            T completed = value;
            handler.post(() -> { if (!released) result.accept(completed); });
        });
    }

    String read(String key) {
        Signal signal = signals.get(key);
        if (signal != null) return signal.value;
        String fromHost = host.read(key);
        return fromHost == null ? "" : fromHost;
    }

    long stamp(String key) {
        Signal signal = signals.get(key);
        return signal == null ? 0 : signal.at;
    }

    long climateOrder(String key) {
        Signal signal = signals.get(key);
        return signal == null ? 0 : signal.climateOrder;
    }

    boolean fresh(String key) {
        return known(key) && (stamp(key) == 0 || SystemClock.elapsedRealtime() - stamp(key) <= FRESH_MS);
    }

    boolean busLive(long now) {
        return lastVehicleFrame >= 0 && now >= lastVehicleFrame && now - lastVehicleFrame <= BUS_LIVE_MS;
    }

    // The rail has no periodic refresh. Keep one deadline, even during a 10 Hz
    // battery stream, and only wake it on a change in connection state.
    private void scheduleBusExpiry(long now) {
        if (!busLive(now)) return;
        busExpiryScheduled = handler.postDelayed(busExpiry, lastVehicleFrame + BUS_LIVE_MS + 1 - now);
    }

    private void checkBusExpiry() {
        busExpiryScheduled = false;
        if (!foreground) return;
        scheduleBusExpiry(SystemClock.elapsedRealtime());
        if (!busExpiryScheduled) vehicleFeedChanged();
    }

    private void vehicleFeedChanged() {
        dirty(null);
        host.onPanelChanged();
    }

    /** A door, a tyre or a selected mode can remain unchanged for the entire trip. */
    boolean latchedLive(String key) {
        return known(key) && busLive(SystemClock.elapsedRealtime());
    }

    boolean known(String key) { return !read(key).trim().isEmpty(); }
    boolean demo() { return NativePanelData.on(read(DEMO_KEY)); }
    boolean ready() { return Boolean.TRUE.equals(TripSignals.parseReady(read(READY))); }
    boolean night() { return night; }

    String value(String key, String example) {
        if (demo()) {
            String requested = preview.get(key);
            return requested == null ? example : requested;
        }
        StagedWrite draft = staged.get(key);
        if (draft != null) return draft.value;
        Signal requested = pending.get(key);
        return requested == null ? confirmedValue(key) : requested.value;
    }

    private boolean confirmWrite(String key, String raw) {
        Signal requested = pending.get(key);
        if (requested != null && requested.climate != Request.DEMO
                && (requested.climate != null
                    ? NativePanelClimatePending.confirmed(key, requested.value, raw)
                    : NativePanelDrivingData.isToggle(key)
                        ? NativePanelDrivingData.toggleConfirmed(requested.value, raw)
                        : NativePanelData.equivalent(requested.value, raw))) {
            if (requested.climate != null) {
                requested.climate = requested.climate.transition(ClimateEvent.CONFIRM, 0);
            }
            assert pending.get(key) == requested;
            pending.remove(key);
            return true;
        }
        return false;
    }

    private String confirmedValue(String key) {
        return syncedPassenger != null && NativePanelClimate.PASS.equals(key) ? syncedPassenger : read(key);
    }

    boolean awaiting(String key) {
        if (staged.containsKey(key)) return true;
        Signal request = pending.get(key);
        return request != null && request.climate != Request.DEMO;
    }

    NativePanelClimatePending.Phase climatePending(String key) {
        if (staged.containsKey(key)) return Request.STAGED.phase;
        Signal request = pending.get(key);
        return request == null || request.climate == null
                ? NativePanelClimatePending.Phase.NONE : request.climate.phase;
    }

    private void rememberWrite(String key, String value, boolean demoOnly) {
        Signal request = new Signal(value, SystemClock.elapsedRealtime());
        if (NativePanelClimatePending.supports(key)) {
            request.climate = Request.STAGED.transition(demoOnly ? ClimateEvent.PREVIEW : ClimateEvent.SEND, 0);
        }
        // Simultaneous climate retries follow send order. A replacement starts
        // its own timer after the other settings, as in _climWatchConfirm.
        request.replacedPending = pending.remove(key) != null;
        pending.put(key, request);
    }

    private void scheduleWriteExpiry() {
        handler.removeCallbacks(expireWrites);
        expireWrites();
    }

    // Under SYNC a newer driver setpoint owns both wheels. Do not let an older
    // passenger tap or retry unlink them after the shared value has arrived.
    private void supersedeSyncedPassenger(String key) {
        if (!NativePanelClimate.DRIVER.equals(key) || demo()
                || !NativePanelData.on(value(NativePanelClimate.SYNC, "1").trim())) return;
        discardStage(NativePanelClimate.PASS);
        pending.remove(NativePanelClimate.PASS);
    }

    boolean write(String key, String value) {
        if (!demo() && !host.requestCarDataWrite()) return false;
        // A staged driver tap already took ownership at tap time. A passenger
        // adjustment made during its 320 ms delay is newer and must survive.
        if (!staged.containsKey(key)) supersedeSyncedPassenger(key);
        discardStage(key);
        if (demo()) {
            preview.put(key, value);
            if (key.equals(NativePanelDriving.DRIVE)) host.onCommand(key, value);
            if (NativePanelClimatePending.supports(key)) {
                rememberWrite(key, value, true);
                scheduleWriteExpiry();
            }
        } else {
            if (NativePanelClimate.POWER.equals(key) && "0".equals(value)) cancelClimateRetries();
            rememberWrite(key, value, false);
            host.onCommand(key, value);
            scheduleWriteExpiry();
        }
        dirty(key);
        host.onPanelChanged();
        return true;
    }

    void stageWrite(String key, String value) {
        if (released || !foreground) return;
        if (demo()) { write(key, value); return; }
        if (!host.requestCarDataWrite()) return;
        supersedeSyncedPassenger(key);
        discardStage(key);
        supersedeClimateAdjustment(key);
        StagedWrite action = new StagedWrite(key, value);
        staged.put(key, action);
        handler.postDelayed(action, 320);
        dirty(key);
        host.onPanelChanged();
    }

    void discardStage(String key) {
        StagedWrite write = staged.remove(key);
        if (write != null) handler.removeCallbacks(write);
    }

    // A tap previews the next value without replacing a sent request. Its echo
    // and expiry still apply while the user decides whether to send the tap.
    private final class StagedWrite implements Runnable {
        final String key, value;

        StagedWrite(String key, String value) {
            this.key = key;
            this.value = value;
        }

        @Override public void run() {
            if (staged.get(key) != this) return;
            if (write(key, value)) return;
            assert staged.get(key) == this : "stale climate tap";
            discardStage(key);
            dirty(key);
            host.onPanelChanged();
        }
    }

    void preview(String key, String value) {
        preview.put(key, value);
        if (key.equals(NativePanelStatus.DOORS)) updateDoorTimer();
        if (key.equals(NativePanelStatus.WINDOWS) || key.equals(NativePanelStatus.DOORS)
                || key.equals(NativePanelStatus.SUN) || key.equals(NativePanelStatus.SHADE)) {
            host.onCommand(key, value);
        }
        dirty(key);
        host.onPanelChanged();
    }

    boolean bodyCommand(String command, String value, String target, int panel, int percent) {
        return bodyCommand(command, value, target, panel, percent, null);
    }

    boolean bodyCommand(String command, String value, String target, int panel, int percent,
                        NativePanelRoofGesture gesture) {
        if (released || !foreground || demo() || !host.requestVehicleControl()) return false;
        long now = SystemClock.elapsedRealtime();
        if (panel < NativeSceneState.ROOF && bodyCommands.moving(target, now)) return false;
        int count = "windows".equals(target) ? 4 : 1;
        float reported = panel >= NativeSceneState.ROOF ? NativePanelStatus.reportedRoof(this, panel) : Float.NaN;
        if (gesture != null) reported = gesture.travelReference(percent, reported, now);
        bodyCommands.begin(panel, count, percent, reported, now);
        scheduleBodyExpiry(now);
        host.onCommand(command, value);
        for (int i=0;i<count;i++) host.onOpening(panel+i,percent,command.startsWith("set_"));
        dirty("app.viewer.body.");
        return true;
    }

    boolean bodyMoving(String target) {
        return bodyCommands.moving(target, SystemClock.elapsedRealtime());
    }

    boolean reportedWindowTravel(int corner) {
        return bodyCommands.reportsTravel(corner, signalClock.getAsLong());
    }

    int bodyTarget(String target) {
        return bodyCommands.visualTarget(target, SystemClock.elapsedRealtime());
    }

    private void expireBodyCommands() {
        scheduleBodyExpiry(SystemClock.elapsedRealtime());
        dirty("app.viewer.body.");
    }

    private void scheduleBodyExpiry(long now) {
        handler.removeCallbacks(expireBodyCommands);
        long next = bodyCommands.expire(now);
        if (foreground && next != Long.MAX_VALUE) handler.postDelayed(expireBodyCommands, next - now);
    }

    void action(String action) { host.onAction(action); }
    void open(String type) { host.onCard(type); }

    String preference(String key, String fallback) {
        String value = host.pref(sharedPreference(key), null);
        return value == null ? host.legacyPreference(key, fallback) : value;
    }

    void preferenceSet(String key, String value) {
        host.put(sharedPreference(key), value);
        dirty(null);
        host.onPanelChanged();
    }

    private static String sharedPreference(String key) {
        switch (key) {
            case "h6_tire_pressure_unit": return "tirePressureUnit";
            case "h6_tire_temperature_unit": return "tireTemperatureUnit";
            case "h6_energy_fuel_unit": return "fuelUnit";
            case "h6_energy_ev_unit": return "evUnit";
            default: return key;
        }
    }

    int dp(float n) { return Math.round(n * context.getResources().getDisplayMetrics().density); }
    int ink() { return night ? 0xfff2f7fc : 0xff17232c; }
    int muted() { return night ? 0xffa7b8c6 : 0xff485967; }
    int accent() {
        // The desktop already resolved the theme and the optional Sport/Eco overrides.
        return NativePanelData.color(read("app.viewer.accent"), night ? 0xff63d9e7 : 0xff007683);
    }
    int outline() { return night ? 0x2df3faff : 0x2d213849; }
    int fill() { return night ? 0xf0141e27 : 0xf4f1f6fa; }
    int inset() { return night ? 0xff1c2934 : 0xffe0eaf0; }

    GradientDrawable box(int color, int border, float radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        if (border != 0) drawable.setStroke(dp(1), border);
        return drawable;
    }

    void text(TextView view, CharSequence next) {
        if (!TextUtils.equals(view.getText(), next)) view.setText(next);
    }

    void styleButton(TextView view, boolean selected, boolean enabled) {
        int key = (selected ? 1 : 0) | (enabled ? 2 : 0) | (night ? 4 : 0);
        // The default tag identifies the row when the selected trip changes.
        ButtonStyle previous = (ButtonStyle) view.getTag(R.id.native_button_style);
        int accent = selected ? accent() : 0;
        if (previous != null && previous.state == key && previous.accent == accent) return;
        view.setTag(R.id.native_button_style, new ButtonStyle(key, accent));
        view.setSelected(selected);
        view.setEnabled(enabled);
        view.setTextColor(selected ? accent : enabled ? ink() : muted());
        int fill = selected ? blend(inset(), accent, .17f) : inset();
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(night ? 0x2affffff : 0x24334455),
                box(fill, selected ? accent : outline(), 9), null));
    }

    private static int blend(int a, int b, float t) {
        return Color.rgb(Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    static final class Panel extends LinearLayout {
        private static final Typeface REGULAR = NativeFonts.of("sans-serif", Typeface.NORMAL);
        private static final Typeface MEDIUM = NativeFonts.of("sans-serif-medium", Typeface.NORMAL);

        final NativePanels ui;
        final String type;
        final boolean popup;
        final int columns;
        final int rows;
        final LinearLayout body;
        final LinearLayout header;
        final TextView badge;
        private final TextView close;
        private TextView back;
        final boolean compact;
        private final ArrayList<Runnable> updates = new ArrayList<>();
        private final ArrayList<TextView> inks = new ArrayList<>();
        private final ArrayList<TextView> mutes = new ArrayList<>();
        private final ArrayList<TextView> staticButtons = new ArrayList<>();
        boolean timed;
        boolean dirty;
        boolean themeDirty;
        boolean mediaLyrics;
        /** The trip manager: the popup reaches down to the workspace's bottom, as 1.0.3's tall popup. */
        boolean tall;
        Runnable mediaTick;
        String[] watch = new String[0];

        Panel(NativePanels ui, String type, boolean popup, int columns, int rows) {
            super(ui.context);
            this.ui = ui;
            this.type = type;
            this.popup = popup;
            this.columns = columns;
            this.rows = rows;
            compact = !popup && columns == 1 && rows == 1;
            setOrientation(VERTICAL);
            body = popup ? new LinearLayout(ui.context) : this;
            if (popup && !type.startsWith("hotspot")) {
                boolean power = type.equals("power");
                int side = ui.dp(power ? 19 : 17);
                setPadding(side, power ? ui.dp(13) : side, side, power ? ui.dp(15) : side);
                header = new LinearLayout(ui.context);
                if (power) header.setClipChildren(false);
                header.setGravity(Gravity.CENTER_VERTICAL);
                header.setBaselineAligned(false);
                addView(header, new LayoutParams(-1, ui.dp(power ? 38 : 48)));
                close = text("×", 21, false);
                close.setGravity(Gravity.CENTER);
                close.setContentDescription("Fechar");
                close.setOnClickListener(v -> ui.host.onAction("closePanel"));
                int button = ui.dp(44);
                header.addView(close, new LayoutParams(button, button));
                TextView title = text(NativePanels.title(type).toUpperCase(java.util.Locale.ROOT), 16, false);
                title.setTypeface(MEDIUM);
                title.setLetterSpacing(.04f);
                title.setSingleLine();
                title.setEllipsize(TextUtils.TruncateAt.END);
                LayoutParams label = new LayoutParams(-2, -2);
                label.setMarginStart(ui.dp(power ? 8 : 10));
                header.addView(title, label);
                badge = new TextView(ui.context);
                badge.setGravity(Gravity.CENTER);
                badge.setTextSize(9);
                badge.setTypeface(NativeFonts.bold());
                badge.setLetterSpacing(.07f);
                badge.setSingleLine();
                badge.setEllipsize(TextUtils.TruncateAt.END);
                int badgeInset = ui.dp(9);
                badge.setPadding(badgeInset, 0, badgeInset, 0);
                badge.setVisibility(GONE);
                int amber = ui.night() ? 0xffffba59 : 0xff935000;
                badge.setTextColor(amber);
                badge.setBackground(ui.box(0x1fffb443, amber, 12));
                LayoutParams tag = new LayoutParams(-2, ui.dp(24));
                tag.setMarginStart(ui.dp(10));
                header.addView(badge, tag);
            } else {
                int p = ui.dp(compact ? 9 : 13);
                setPadding(p, p, p, p);
                header = null;
                badge = null;
                close = null;
            }
            if (popup && header == null) {
                TextView heading = text(NativePanels.title(type) + (ui.demo() ? " · DEMO" : ""), 20, false);
                heading.setGravity(Gravity.CENTER_VERTICAL);
                heading.setMinHeight(ui.dp(46));
                heading.setPadding(0, 0, ui.dp(54), 0);
                addView(heading, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            }
            if (popup) {
                ScrollView scroll = new ScrollView(ui.context);
                scroll.setFillViewport(false);
                scroll.setClipToPadding(false);
                body.setOrientation(VERTICAL);
                scroll.addView(body, new ScrollView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
                addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
            }
        }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); ui.attach(this); }
        @Override protected void onDetachedFromWindow() { ui.detach(this); super.onDetachedFromWindow(); }

        boolean watches(String key) {
            if (key.equals(DEMO_KEY) || key.equals("app.viewer.accent") || key.equals("app.viewer.model")) return true;
            for (String prefix : watch) if (key.startsWith(prefix)) return true;
            return false;
        }

        /**
         * VOLTAR in the close button's place (1.0.3's hv-pop-back): from a view another one opened,
         * the way back to it. Made once, beside the close button; {@link #showBack} swaps the two.
         */
        TextView back(Runnable onBack) {
            if (back != null || close == null) return back;
            back = text("VOLTAR", 15, false);
            back.setTypeface(NativeFonts.bold());
            back.setTag("popup:back");
            back.setGravity(Gravity.CENTER_VERTICAL);
            back.setPadding(ui.dp(12), 0, ui.dp(16), 0);
            back.setCompoundDrawablePadding(ui.dp(6));
            back.setLetterSpacing(.02f);
            back.setOnClickListener(v -> onBack.run());
            back.setVisibility(GONE);
            header.addView(back, header.indexOfChild(close) + 1, new LinearLayout.LayoutParams(-2, ui.dp(44)));
            themeDirty = true;
            return back;
        }

        void showBack(boolean on) {
            if (back == null) return;
            NativePanelGlance.show(back, on);
            NativePanelGlance.show(close, !on);
        }

        void watch(String... keys) { watch = keys; }
        void bind(Runnable update) { updates.add(update); }

        void paint(boolean force) {
            dirty = false;
            if (force || themeDirty) {
                themeDirty = false;
                if (close != null) close.setBackground(ui.box(ui.night() ? 0x12ffffff : 0x120e141b, 0, 12));
                if (back != null) {
                    back.setBackground(ui.box(ui.night() ? 0x12ffffff : 0x120e141b, 0, 14));
                    android.graphics.drawable.Drawable arrow = ui.context.getDrawable(R.drawable.ic_tm_back);
                    if (arrow != null) {
                        arrow.setTint(ui.ink());
                        arrow.setBounds(0, 0, ui.dp(18), ui.dp(18));
                    }
                    back.setCompoundDrawables(arrow, null, null, null);
                }
                applyTextColor(inks, ui.ink());
                applyTextColor(mutes, ui.muted());
                for (TextView button : staticButtons) ui.styleButton(button, false, true);
            }
            for (int i = 0; i < updates.size(); i++) updates.get(i).run();
        }

        private static void applyTextColor(ArrayList<TextView> views, int color) {
            for (int i = 0; i < views.size(); i++) {
                TextView view = views.get(i);
                if (view.getCurrentTextColor() != color || view.getTextColors().isStateful()) {
                    view.setTextColor(color);
                }
            }
        }

        TextView label(CharSequence value, float size, boolean muted) {
            TextView view = text(value, size, muted);
            body.addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            return view;
        }

        TextView text(CharSequence value, float size, boolean muted) {
            TextView view = new TextView(ui.context);
            // Live readings start empty. Keep spans and clear any nonempty themed default.
            if (!"".equals(value) || view.length() != 0) view.setText(value);
            view.setTextSize(size);
            view.setIncludeFontPadding(false);
            view.setTextColor(muted ? ui.muted() : ui.ink());
            view.setTypeface(size >= 22 ? MEDIUM : REGULAR);
            (muted ? mutes : inks).add(view);
            return view;
        }

        TextView single(CharSequence value, float size, boolean muted) {
            TextView view = label(value, size, muted);
            view.setMaxLines(1);
            view.setEllipsize(TextUtils.TruncateAt.END);
            return view;
        }

        void title(String title) {
            TextView view = label(title.toUpperCase(java.util.Locale.ROOT), compact ? 9 : 11, true);
            view.setLetterSpacing(.095f);
            view.setTypeface(MEDIUM);
            space(compact ? 3 : 6);
        }

        void section(String title) {
            space(9);
            TextView view = label(title, 11, true);
            view.setLetterSpacing(.07f);
            space(5);
        }

        TextView button(String label, Runnable onClick) {
            TextView button = boundButton(label, onClick);
            staticButtons.add(button);
            ui.styleButton(button, false, true);
            return button;
        }

        /** The data binding owns this button's style and cache for every theme. */
        TextView boundButton(String label, Runnable onClick) {
            TextView button = new TextView(ui.context);
            button.setText(label);
            button.setTextSize(compact ? 10 : 12);
            button.setGravity(Gravity.CENTER);
            button.setIncludeFontPadding(false);
            button.setMinHeight(ui.dp(compact ? 30 : 40));
            int vertical = ui.dp(3), horizontal = compact ? vertical : ui.dp(8);
            button.setPadding(horizontal, vertical, horizontal, vertical);
            button.setOnClickListener(view -> onClick.run());
            button.setFocusable(true);
            return button;
        }

        LinearLayout row() {
            LinearLayout row = new LinearLayout(ui.context);
            row.setOrientation(HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            // Centered cells need no text baseline. Skip the unconstrained measurement
            // of 0-width weighted children before LinearLayout distributes the row.
            row.setBaselineAligned(false);
            body.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            return row;
        }

        void cell(LinearLayout row, View view) {
            LayoutParams params = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
            if (row.getChildCount() != 0) params.setMarginStart(ui.dp(compact ? 3 : 6));
            row.addView(view, params);
        }

        void space(int height) {
            body.addView(new View(ui.context), new LayoutParams(1, ui.dp(height)));
        }

        void graphic(View view, int height) {
            body.addView(view, new LayoutParams(LayoutParams.MATCH_PARENT, ui.dp(height)));
        }

        @Override protected void dispatchSetPressed(boolean pressed) {
            super.dispatchSetPressed(pressed);
            // The status body owns the click, but its desktop frame owns the press animation.
            // Action rows and sliders handle their own presses without pressing this panel.
            if (!popup && "status".equals(type) && getParent() instanceof View) {
                View frame = (View) getParent();
                if (frame.isPressed() != pressed) frame.setPressed(pressed);
            }
        }

        void openOnTap(String type) {
            if (popup) return;
            // The status diagram opens the local console even if the rail points to a desktop.
            if ("status".equals(type)) setOnClickListener(view -> ui.host.onWidgetPanel(type));
            else setOnClickListener(view -> ui.open(type));
        }
    }

    private static final class Signal {
        String value;
        long at;
        long climateOrder;
        Request climate;
        boolean replacedPending;
        Signal(String value, long at) { this.value = value; this.at = at; }

        void cancelRetry() {
            if (climate != null) climate = climate.transition(ClimateEvent.CANCEL_RETRY, 0);
        }
    }

    private static final class ButtonStyle {
        final int state;
        final int accent;
        ButtonStyle(int state, int accent) { this.state = state; this.accent = accent; }
    }
}
