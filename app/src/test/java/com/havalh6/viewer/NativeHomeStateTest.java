package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.*;
import static com.havalh6.viewer.NativeClimatePulse.Decision.*;

public class NativeHomeStateTest {
    private static final String HANDOFF = "app.viewer.climate_handoff";
    private static final String NOTIFY = "car.hvac.panel_display_notify";
    private static final String RECIRC = "car.hvac.cycle_mode";
    private static final String FAN = "car.hvac.fan_speed";
    private static final String DRIVER = "car.hvac.driver_temperature";

    @Test public void aDelayedTimerCannotReuseASuppressedOrConsumedRequest() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(HANDOFF, "1", 0);
        assertEquals(DEFER, pulse.accept(NOTIFY, "1", 100));
        pulse.suppress(2600);
        assertFalse(pulse.canOpen(3000, true));
        assertEquals(DEFER, pulse.accept(NOTIFY, "1", 3100));
        assertTrue(pulse.canOpen(3500, true));
        assertFalse(pulse.canOpen(3501, true));
        assertEquals(CANCEL, pulse.accept(RECIRC, "0", 3550));
    }

    @Test public void previewTimeoutCountsOnlyTimeWithTheRendererResumed() {
        NativeLaunchState state = new NativeLaunchState();
        state.mountPreview();
        assertEquals(5100L,state.resumePreview(100));
        state.pausePreview(1100);
        assertEquals(15100L,state.resumePreview(11100));
        state.pausePreview(15099);
        assertEquals(25001L,state.resumePreview(25000));
        state.pausePreview(25002);
        assertEquals(26000L,state.resumePreview(26000));
        // A new photo may finish decoding while still paused.
        state.mountPreview();
        assertEquals(55000L,state.resumePreview(50000));
    }

    @Test public void latePreviewCannotReplaceANewerTrimOrDestroyedSurface() {
        NativeLaunchState state = new NativeLaunchState();
        int first = state.begin();
        assertTrue(state.active(first));
        state.cancel();
        assertFalse(state.active(first));
        int second = state.begin();
        assertTrue(state.active(second));
        state.release();
        assertFalse(state.active(second));
    }

    @Test public void onlyMatchingAppearanceAndFramingCanUseThePreviousFrame() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        org.json.JSONObject cam = new org.json.JSONObject();
        String sig = NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1);
        store.options.put("energyPrices","test");
        assertEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
        store.legacyKeys.put("h6_fog_v2","{\"fogFront\":[\"light\"]}");
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
        store.legacyKeys.remove("h6_fog_v2");
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"hev",false,false,1920,720,1));
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,true,1920,720,1));
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1280,720,1));
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,2));
        NativeDesktopStore.Desktop desk = store.active();
        desk.widgetsEnabled = !desk.widgetsEnabled;
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
        desk.widgetsEnabled = !desk.widgetsEnabled;
        String original = desk.fill();
        desk.set("centerFill","mixed".equals(original) ? "car" : "mixed");
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
        desk.set("centerFill",original);
        assertEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
        store.options.put("groundShadow",new org.json.JSONObject().put("gain",1.4));
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
        store.options.remove("groundShadow");
        store.options.put("carColor","#121214");
        assertNotEquals(sig,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
    }

    @Test public void modelAndSliderFloatsKeepThePhotoAfterSavingAndReloadingSettings() {
        org.json.JSONObject cam = new org.json.JSONObject();
        for (String key : new String[]{"wheelSizeInch","nativeWheelSize_gt","windowTint","exposure","carHeightOffset"}) {
            NativeDesktopStore store = new NativeDesktopStore("","","");
            NativeDesktopStore.put(store.options,"modelTrim","gt");
            float value = key.contains("Size") ? 20f : key.equals("carHeightOffset") ? 0f : 1f;
            NativeDesktopStore.put(store.options,key,value);
            String before = NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1);
            NativeDesktopStore loaded = new NativeDesktopStore(store.nativeSnapshot(),"","");
            assertEquals(key,before,NativeLaunchState.signature(loaded,cam,"gt",false,false,1920,720,1));
            NativeDesktopStore.put(loaded.options,key,value==20f ? 19f : value==0f ? .02f : .75f);
            assertNotEquals(key,before,NativeLaunchState.signature(loaded,cam,"gt",false,false,1920,720,1));
        }
    }

    @Test public void savedImageFollowsTheActiveWheelDiameter() throws Exception {
        NativeDesktopStore store = new NativeDesktopStore("","","");
        org.json.JSONObject cam = new org.json.JSONObject();
        store.options.put("wheelSizeInch",19);
        String legacy = NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1);
        store.options.put("nativeWheelSize_hev",21);
        assertEquals(legacy,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
        store.options.put("nativeWheelSize_gt",22);
        String larger = NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1);
        assertNotEquals(legacy,larger);
        store.options.put("wheelSizeInch",22);
        assertEquals(larger,NativeLaunchState.signature(store,cam,"gt",false,false,1920,720,1));
    }

    @Test public void revokedLeaseBeatsAQueuedClimateTimerOrControlEcho() {
        for (boolean echo : new boolean[]{false, true}) {
            NativeClimatePulse pulse = new NativeClimatePulse();
            pulse.accept(HANDOFF, "1", 800);
            pulse.accept(FAN, "2", 900);
            assertEquals(DEFER, pulse.accept(NOTIFY, "2", 1000));
            // Pause with a freeform slot or service revocation. The old grant is
            // still cached until the next telemetry flush on the main thread.
            TelemetryBatch batch = new TelemetryBatch();
            assertTrue(batch.add(HANDOFF, "0"));
            if (echo) assertEquals(SHOW, pulse.accept(FAN, "3", 1400));
            assertFalse(pulse.canOpen(1400, false));
            assertFalse(pulse.canOpen(1401, true));
            batch.drain((key, value) -> assertEquals(CANCEL, pulse.accept(key, value, 1402)));
            assertEquals(NONE, pulse.accept(NOTIFY, "2", 1500));
            pulse.accept(HANDOFF, "1", 1800);
            assertEquals(DEFER, pulse.accept(NOTIFY, "2", 1900));
            assertTrue(pulse.canOpen(2300, true));
        }
    }

    @Test public void automaticClimateCannotFollowASwipeOrItsCancellation() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(HANDOFF, "1", 0);
        assertEquals(DEFER, pulse.accept(NOTIFY, "2", 50));
        pulse.desktopMotion(true, 100);
        assertFalse(pulse.canOpen(450, true));
        assertEquals(NONE, pulse.accept(NOTIFY, "2", 1800));
        pulse.desktopMotion(false, 1900);
        assertEquals(NONE, pulse.accept(NOTIFY, "2", 3099));
        assertFalse(pulse.canOpen(3100, true));
        assertEquals(DEFER, pulse.accept(NOTIFY, "2", 3100));
        assertTrue(pulse.canOpen(3500, true));
    }

    @Test public void directClimateDestinationDoesNotImmediatelyRaiseAnotherPopup() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(HANDOFF, "1", 0);
        pulse.desktopMotion(false, 100);
        pulse.afterAutomaticOpen(null);
        pulse.accept(FAN, "2", 200);
        pulse.accept(FAN, "4", 1200);
        assertEquals(NONE, pulse.accept(NOTIFY, "2", 1299));
        assertFalse(pulse.ownsPopup("climate"));
        assertEquals(SHOW, pulse.accept(NOTIFY, "2", 1300));
        assertTrue(pulse.canOpen(1300, true));
    }

    @Test public void aClimateRequestRoutedToAnotherDesktopCannotOwnTheNextPopup() {
        for (String result : new String[]{null, "status"}) {
            NativeClimatePulse pulse = new NativeClimatePulse();
            pulse.accept(HANDOFF, "1", 900);
            assertEquals(DEFER, pulse.accept(NOTIFY, "2", 1000));
            assertTrue(pulse.canOpen(1400, true));
            pulse.afterAutomaticOpen(result);
            assertEquals(CANCEL, pulse.accept(RECIRC, "0", 1500));
            assertFalse(pulse.ownsPopup("status"));
            assertFalse(pulse.ownsPopup("climate"));
            assertEquals(CANCEL, pulse.accept(HANDOFF, "0", 1600));
            assertFalse(pulse.ownsPopup("status"));
        }
    }

    @Test public void onlyTheCarRaisedClimatePopupCanBeAutomaticallyClosed() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        assertFalse(pulse.ownsPopup("climate"));
        pulse.afterAutomaticOpen("climate");
        assertTrue(pulse.ownsPopup("climate"));
        assertFalse(pulse.ownsPopup("status"));
        assertTrue(pulse.popupDismissed("climate"));
        assertFalse(pulse.ownsPopup("climate"));
    }

    @Test public void closingClimateDuringGraceCancelsTheTimerAndLateControlEcho() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(HANDOFF, "1", 800);
        pulse.accept(FAN, "1", 900);
        assertEquals(DEFER, pulse.accept(NOTIFY, "2", 1000));
        assertTrue(pulse.popupDismissed("climate"));
        assertEquals(NONE, pulse.accept(FAN, "2", 1100));
        assertFalse(pulse.canOpen(1400, true));
        assertEquals(DEFER, pulse.accept(NOTIFY, "2", 1600));
        assertFalse(pulse.popupDismissed("status"));
        assertEquals(SHOW, pulse.accept(FAN, "3", 1700));
        assertTrue(pulse.canOpen(1700, true));
    }

    @Test public void recirculationAroundAnEdgeIsSilentEvenWithSensorTraffic() {
        for (int offset : new int[]{-250,-1,0,110,400}) {
            NativeClimatePulse pulse = new NativeClimatePulse();
            pulse.accept(HANDOFF,"1",500);
            if (offset<0) pulse.accept(RECIRC,"1",1000+offset);
            assertEquals(DEFER,pulse.accept(NOTIFY,"2",1000));
            assertEquals(NONE,pulse.accept(NOTIFY,"0",1001));
            if (offset>=0) pulse.accept(RECIRC,"1",1000+offset);
            pulse.accept("car.hvac.pm2.5_value","24",1400);
            pulse.accept("car.hvac.front_temperature_range","{16,32}",1400);
            assertFalse(pulse.canOpen(1400, true));
        }
    }

    @Test public void syncedPassengerEchoDoesNotTurnRecirculationIntoAUserRequest() {
        for (boolean syncFirst : new boolean[]{false, true}) {
            NativeClimatePulse pulse = syncedPulse(syncFirst, "19");
            assertEquals(NONE, pulse.accept("car.hvac.pass_temperature", "22.0", 1020));
            assertFalse(pulse.canOpen(1400, true));
        }
    }

    @Test public void firstIndependentPassengerAdjustmentCanOpenThePanelAfterSync() {
        for (boolean syncFirst : new boolean[]{false, true}) {
            NativeClimatePulse pulse = syncedPulse(syncFirst, null);
            assertEquals(SHOW, pulse.accept("car.hvac.pass_temperature", "22.5", 1020));
            assertTrue(pulse.canOpen(1020, true));
        }
    }

    private static NativeClimatePulse syncedPulse(boolean syncFirst, String passenger) {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(HANDOFF, "1", 50);
        if (passenger != null) pulse.accept("car.hvac.pass_temperature", passenger, 100);
        if (syncFirst) pulse.accept("car.hvac.sync_enable", "1", 150);
        pulse.accept(DRIVER, "22", 200);
        if (!syncFirst) pulse.accept("car.hvac.sync_enable", "1", 300);
        pulse.accept(RECIRC, "1", 920);
        assertEquals(DEFER, pulse.accept(NOTIFY, "2", 1000));
        return pulse;
    }

    @Test public void genuineChangeWinsAndLateRecirculationCanRetractAnOrphan() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        assertEquals(NONE,pulse.accept(NOTIFY,"2",900));
        pulse.accept(FAN,"3",900);
        pulse.accept(HANDOFF,"1",950);
        assertEquals(DEFER,pulse.accept(NOTIFY,"2",1000));
        assertTrue(pulse.canOpen(1400, true));
        assertEquals(CANCEL,pulse.accept(RECIRC,"0",1500));
        assertEquals(DEFER,pulse.accept(NOTIFY,"2",2000));
        pulse.accept(RECIRC,"1",2020);
        assertEquals(SHOW,pulse.accept(FAN,"4",2140));
        assertTrue(pulse.canOpen(2140, true));
        assertEquals(SHOW,pulse.accept(NOTIFY,"2",2320));
        assertTrue(pulse.canOpen(2320, true));
        assertEquals(NONE,pulse.accept(RECIRC,"0",2400));
    }

    @Test public void initialControlValuesAndEquivalentEchoesDoNotUnblockRecirculation() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(HANDOFF,"1",500);
        pulse.accept(DRIVER,"22",880);
        pulse.accept(RECIRC,"1",920);
        assertEquals(DEFER,pulse.accept(NOTIFY,"2",1000));
        assertEquals(NONE,pulse.accept(FAN,"3",1010));
        assertEquals(NONE,pulse.accept(DRIVER,"22.0",1020));
        assertEquals(NONE,pulse.accept(DRIVER,"22.02",1030));
        assertEquals(NONE,pulse.accept(DRIVER,"NaN",1040));
        assertFalse(pulse.canOpen(1400, true));

        assertEquals(DEFER,pulse.accept(NOTIFY,"2",2000));
        assertEquals(SHOW,pulse.accept(DRIVER,"22.5",2010));
        assertTrue(pulse.canOpen(2010, true));
    }

    @Test public void repeatingRecirculationDoesNotCancelAnUnrelatedPanelRequest() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(RECIRC,"0",100);
        pulse.accept(HANDOFF,"1",500);
        assertEquals(DEFER,pulse.accept(NOTIFY,"2",1000));
        assertEquals(NONE,pulse.accept(RECIRC," 0 ",1020));
        assertTrue(pulse.canOpen(1400, true));
        assertEquals(NONE,pulse.accept(RECIRC,"0",1500));
        assertEquals(CANCEL,pulse.accept(RECIRC,"1",1520));
    }

    @Test public void firstClimateSnapshotCannotReuseThePreviousServiceControl() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(HANDOFF, "1", 500);
        pulse.accept(FAN, "2", 700);
        pulse.accept(FAN, "4", 950);
        pulse.resetVehicleSession();
        pulse.accept(HANDOFF, "1", 1000);
        assertEquals(DEFER, pulse.accept(NOTIFY, "2", 1010));
        assertEquals(NONE, pulse.accept(FAN, "3", 1020));
        assertEquals(NONE, pulse.accept(RECIRC, "1", 1030));
        assertFalse(pulse.canOpen(1410, true));
        assertEquals(DEFER, pulse.accept(NOTIFY, "2", 1500));
        assertEquals(SHOW, pulse.accept(FAN, "4", 1510));
    }

    @Test public void pendingPulseCannotSurviveLostHandoffOrLocalSuppression() {
        NativeClimatePulse pulse = new NativeClimatePulse();
        pulse.accept(HANDOFF,"1",0);
        assertEquals(DEFER,pulse.accept(NOTIFY,"2",10));
        assertEquals(CANCEL,pulse.accept(HANDOFF,"0",20));
        assertFalse(pulse.canOpen(410, true));
        pulse.accept(HANDOFF,"1",500);
        assertEquals(DEFER,pulse.accept(NOTIFY,"2",600));
        pulse.suppress(3000);
        assertFalse(pulse.canOpen(1000, true));
        assertEquals(NONE,pulse.accept(NOTIFY,"2",2999));
        assertEquals(DEFER,pulse.accept(NOTIFY,"2",3000));
    }
}
