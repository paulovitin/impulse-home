package com.havalh6.viewer;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import org.junit.Test;

import static org.junit.Assert.*;

public class NativePanelNavigationTest {
    @Test public void shellAndPanelShareDirectionIcons() {
        assertEquals(0, NativePanelNavigationView.iconFor(null));
        assertEquals(0, NativePanelNavigationView.iconFor("unknown"));
        assertEquals(R.drawable.ic_tbt_turn_left, NativePanelNavigationView.iconFor("turn_left"));
        assertEquals(R.drawable.ic_tbt_turn_right, NativePanelNavigationView.iconFor("turn_right"));
        assertEquals(R.drawable.ic_tbt_straight, NativePanelNavigationView.iconFor("straight"));
        assertEquals(R.drawable.ic_tbt_uturn, NativePanelNavigationView.iconFor("uturn"));
        assertEquals(R.drawable.ic_tbt_roundabout, NativePanelNavigationView.iconFor("roundabout"));
        assertEquals(R.drawable.ic_tbt_fork, NativePanelNavigationView.iconFor("fork"));
        assertEquals(R.drawable.ic_tbt_merge, NativePanelNavigationView.iconFor("merge"));
    }

    private static final long NOW = 1_786_000_000_000L;

    @Test public void onlyWebGuidanceFlagsSelectProjectionWithoutAnActiveSession() {
        NativePanelNavigation model = new NativePanelNavigation();
        for (String flag : new String[]{"true", "1", "1.0", "\"true\""}) {
            model.signal(NativePanelNavigation.NAV, "{\"active\":" + flag + "}", NOW);
            assertTrue(flag, model.guidingOrConnected());
            assertEquals(NativePanelNavigation.AA, model.snapshot(false, NOW).packageName);
            model.signal(NativePanelNavigation.NAV, "", NOW);
        }
        for (String flag : new String[]{"\"1\"", "\"TRUE\"", "\" true \"", "0", "false", "null"}) {
            model.signal(NativePanelNavigation.NAV, "{\"active\":" + flag + "}", NOW);
            assertFalse(flag, model.guidingOrConnected());
            assertEquals("", model.snapshot(false, NOW).packageName);
        }
        model.signal(NativePanelNavigation.SESSION, "active", NOW);
        model.signal(NativePanelNavigation.NAV, "{\"active\":false}", NOW);
        assertTrue(model.guidingOrConnected());
        assertFalse(model.snapshot(false, NOW).active);
    }

    @Test public void parsesNavigationMetricPairsAndNumericPrefixesWithoutErasingPartialTotals() {
        NativePanelNavigation model = new NativePanelNavigation();
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"distance_m\":\"{0, 324.6}\","
                + "\"remaining_m\":\"3450 m\",\"remaining_s\":\"{2, 120.2}\"}", NOW);
        NativePanelNavigation.Snapshot route = model.snapshot(false, NOW);
        assertEquals("325 m", route.distance);
        assertEquals("3,5 km", route.remaining);
        assertEquals("2 min", route.duration);
        assertEquals(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(NOW + 120_000)), route.eta);
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"distance_m\":\"{1, }\","
                + "\"remaining_m\":\"unknown\",\"remaining_s\":\"{2, NaN}\"}", NOW + 90000);
        NativePanelNavigation.Snapshot partial = model.snapshot(false, NOW + 90000);
        assertEquals("", partial.distance);
        assertEquals(route.remaining, partial.remaining);
        assertEquals(route.eta, partial.eta);
    }

    @Test public void initialStoppedSnapshotAllowsGuidanceBeforeSessionWithoutReopeningAfterDisconnect() {
        NativePanelNavigation model = new NativePanelNavigation();
        model.signal(NativePanelNavigation.SESSION, "stopped", NOW);
        assertFalse(model.guidingOrConnected());
        String route = "{\"active\":true,\"turn\":\"DESTINATION\",\"street\":\"Destino de teste\","
                + "\"distance_m\":0,\"remaining_m\":0,\"remaining_s\":0}";
        assertTrue(model.signal(NativePanelNavigation.NAV, route, NOW + 1));
        NativePanelNavigation.Snapshot live = model.snapshot(true, NOW + 1);
        assertTrue(model.guidingOrConnected());
        assertTrue(live.active);
        assertFalse(live.demo);
        assertEquals(NativePanelNavigation.AA, live.packageName);
        assertEquals("destination", live.state);
        assertEquals("Destino de teste", live.street);
        assertEquals("0 m", live.distance);
        assertEquals("0 m", live.remaining);
        assertEquals("<1 min", live.duration);

        model.signal(NativePanelNavigation.SESSION, "active", NOW + 2);
        model.signal(NativePanelNavigation.SESSION, "stopped", NOW + 3);
        assertFalse(model.signal(NativePanelNavigation.NAV, route, NOW + 4));
        assertFalse(model.guidingOrConnected());
        assertFalse(model.snapshot(false, NOW + 4).active);
        assertEquals("", model.snapshot(false, NOW + 4).packageName);
    }

    @Test public void emptyDirectionsEndAnEarlyRouteEvenAfterTheSessionArrives() {
        NativePanelNavigation model = new NativePanelNavigation();
        model.signal(NativePanelNavigation.PLACE, "{\"neighborhood\":\"Bairro\",\"city\":\"Município\"}", NOW);
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"turn\":\"TURN_LEFT\",\"eta\":\"10:35\"}", NOW);
        assertTrue(model.snapshot(false, NOW).active);
        model.signal(NativePanelNavigation.SESSION, "active", NOW + 1);
        assertTrue(model.signal(NativePanelNavigation.NAV, "", NOW + 2));
        NativePanelNavigation.Snapshot idle = model.snapshot(false, NOW + 2);
        assertFalse(idle.active);
        assertEquals("idle", idle.state);
        assertEquals("Bairro", idle.street);
        assertEquals("Município", idle.city);
        assertEquals("", idle.eta);
        assertFalse(model.signal(NativePanelNavigation.NAV, "", NOW + 3));
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"turn\":\"TURN_RIGHT\"}", NOW + 4);
        assertEquals("", model.snapshot(false, NOW + 4).eta);
    }

    @Test public void roundsSecondsBeforeFormattingDurationAndEstimatingArrival() {
        NativePanelNavigation model = new NativePanelNavigation();
        long wall = NOW - NOW % 60_000 + 15_000;
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"remaining_s\":44.6}", wall);
        NativePanelNavigation.Snapshot value = model.snapshot(false, wall);
        assertEquals("1 min", value.duration);
        assertEquals(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(wall + 45_000)), value.eta);
    }

    @Test public void roundsFallbackDistancesToWholeMetresBeforeChoosingTheirUnits() {
        NativePanelNavigation model = new NativePanelNavigation();
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"distance_m\":999.6,\"remaining_m\":999.6}", NOW);
        NativePanelNavigation.Snapshot value = model.snapshot(false, NOW);
        assertEquals("1 km", value.distance);
        assertEquals("1 km", value.remaining);
    }

    @Test public void carriesTripTotalsAcrossPartialWazeFramesAndPrefersAbsoluteEta() {
        NativePanelNavigation model = new NativePanelNavigation();
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"turn\":\"TURN_LEFT\",\"street\":\"Avenida\","
                + "\"distance_m\":340,\"remaining_m\":12300,\"remaining_s\":540,\"eta\":\"16:20\"}", NOW);
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"turn\":\"OFF_RAMP_RIGHT\","
                + "\"distance\":\"250 m\",\"remaining_s\":null,\"remaining_m\":null}", NOW + 10_000);
        NativePanelNavigation.Snapshot value = model.snapshot(true, NOW + 10_000);
        assertTrue(value.active);
        assertFalse(value.demo);
        assertEquals("12,3 km", value.remaining);
        assertEquals("9 min", value.duration);
        assertEquals("16:20", value.eta);
        assertEquals("exit", value.state);
        assertEquals("250 m", value.distance);
        assertEquals(NativePanelNavigation.AA, value.packageName);
        assertFalse(NativePanelNavigation.turnGlyph(value.state).isEmpty());
        model.signal(NativePanelNavigation.NAV, "{", NOW + 20_000);
        assertEquals(value.eta, model.snapshot(false, NOW + 20_000).eta);
    }

    @Test public void holdsTheArrivalAcrossPartialFramesAndRefreshesSameDurationWhenReportedAgain() {
        NativePanelNavigation model = new NativePanelNavigation();
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"remaining_s\":240}", NOW);
        String first = model.snapshot(false, NOW).eta;
        assertEquals(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(NOW + 240_000)), first);
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"turn\":\"DESTINATION_LEFT\"}", NOW + 90_000);
        assertEquals(first, model.snapshot(false, NOW + 90_000).eta);
        assertEquals("destination", model.snapshot(false, NOW + 90_000).state);
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"remaining_s\":200}", NOW + 90_000);
        assertNotEquals(first, model.snapshot(false, NOW + 90_000).eta);
        String second = model.snapshot(false, NOW + 90_000).eta;
        assertTrue(model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"remaining_s\":200}", NOW + 150_000));
        assertNotEquals(second, model.snapshot(false, NOW + 150_000).eta);
        assertFalse(model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"remaining_s\":200}", NOW + 150_001));
    }

    @Test public void missingSessionBeforeGuidanceCanBootButAnEmptyDisconnectDoesNotKeepAStaleRoute() {
        NativePanelNavigation model = new NativePanelNavigation();
        String route = "{\"active\":true,\"remaining_s\":120}";
        model.signal(NativePanelNavigation.SESSION, "", NOW);
        assertTrue(model.signal(NativePanelNavigation.NAV, route, NOW));
        assertTrue(model.guidingOrConnected());
        model.signal(NativePanelNavigation.SESSION, "active", NOW);
        model.signal(NativePanelNavigation.SESSION, "", NOW);
        assertFalse(model.guidingOrConnected());
        assertFalse(model.signal(NativePanelNavigation.NAV, route, NOW));
        model.signal(NativePanelNavigation.SESSION, "active", NOW);
        assertTrue(model.signal(NativePanelNavigation.NAV, route, NOW));
        assertTrue(model.snapshot(false, NOW).active);
    }

    @Test public void disconnectClearsRouteAndKeepsIdleLocality() {
        NativePanelNavigation model = new NativePanelNavigation();
        model.signal(NativePanelNavigation.PLACE, "{\"neighborhood\":\"Bairro\",\"city\":\"Município\",\"street\":\"Rua\"}", NOW);
        model.signal(NativePanelNavigation.SESSION, "active", NOW);
        assertTrue(model.guidingOrConnected());
        model.signal(NativePanelNavigation.NAV, "{\"active\":true,\"remaining_s\":10}", NOW);
        assertTrue(model.snapshot(false, NOW).active);
        model.signal(NativePanelNavigation.SESSION, "stopped", NOW);
        String repeatedFrame = "{\"active\":true,\"remaining_s\":10}";
        assertFalse(model.signal(NativePanelNavigation.NAV, repeatedFrame, NOW));
        assertFalse(model.signal(NativePanelNavigation.NAV,
                "{\"active\":true,\"turn\":\"TURN_LEFT\",\"remaining_s\":9}", NOW + 1000));
        assertFalse(model.guidingOrConnected());
        NativePanelNavigation.Snapshot value = model.snapshot(false, NOW);
        assertFalse(value.active);
        assertEquals("", value.eta);
        assertEquals("Bairro", value.street);
        assertEquals("Município", value.city);
        assertEquals("Rua", value.hint);
        model.signal(NativePanelNavigation.SESSION, "active", NOW);
        assertTrue(model.signal(NativePanelNavigation.NAV, repeatedFrame, NOW));
        assertFalse(model.signal(NativePanelNavigation.NAV, repeatedFrame, NOW));
        assertTrue(model.snapshot(false, NOW).active);
    }

    @Test public void traversesAllDemoManeuversWithoutOpeningAndroidAuto() {
        NativePanelNavigation model = new NativePanelNavigation();
        String[] turns = {"turn_right", "turn_left", "straight", "roundabout", "uturn", "fork", "merge",
                "exit", "destination", "idle", "turn_right"};
        for (String expected : turns) {
            NativePanelNavigation.Snapshot value = model.snapshot(true, NOW);
            assertTrue(value.demo);
            assertEquals(expected, value.state);
            assertFalse(model.guidingOrConnected());
            assertEquals("", value.packageName);
            model.advanceDemo();
        }
        model.signal(NativePanelNavigation.SESSION, "active", NOW);
        assertFalse(model.snapshot(true, NOW).demo);
        assertEquals("idle", model.snapshot(true, NOW).state);
    }

    @Test public void formatsUnknownDistanceAndMinutesLikeTheLegacyWidget() {
        assertEquals("", NativePanelNavigation.metres(Double.NaN));
        assertEquals("90 m", NativePanelNavigation.metres(90));
        assertEquals("1 km", NativePanelNavigation.metres(1000));
        assertEquals("2,3 km", NativePanelNavigation.metres(2300));
        assertEquals("101 km", NativePanelNavigation.metres(100_550));
        assertEquals("<1 min", NativePanelNavigation.duration(44));
        assertEquals("1 min", NativePanelNavigation.duration(45));
        assertEquals("1 h", NativePanelNavigation.duration(3600));
        assertEquals("1 h 12 min", NativePanelNavigation.duration(4320));
        assertEquals("", NativePanelNavigation.duration(Double.NaN));
    }

    @Test public void interpretsSeparatedManeuverTokensLikeTheWebWidget() {
        assertEquals("uturn", NativePanelNavigation.turnFamily("u - turn"));
        assertEquals("exit", NativePanelNavigation.turnFamily("off\t ramp-right"));
        assertEquals("straight", NativePanelNavigation.turnFamily("name -- change right"));
        assertEquals("turn_right", NativePanelNavigation.turnFamily("right"));
    }

    @Test public void idlePlaceUsesTheCityOnlyOnceAndIgnoresCoordinateOnlyChanges() {
        NativePanelNavigation model = new NativePanelNavigation();
        assertTrue(model.signal(NativePanelNavigation.PLACE,
                "{\"city\":\"Município\",\"street\":\"Via local\"}", NOW));
        assertFalse(model.signal(NativePanelNavigation.PLACE,
                "{\"city\":\" Município \",\"street\":\"Via local\",\"accuracy\":99}", NOW));
        NativePanelNavigation.Snapshot idle = model.snapshot(false, NOW);
        assertEquals("Município", idle.street);
        assertEquals("", idle.city);
        assertEquals("Via local", idle.hint);
        model.signal(NativePanelNavigation.PLACE, "{}", NOW);
        assertEquals("—", model.snapshot(false, NOW).street);
        for (int i = 0; i < 9; i++) model.advanceDemo();
        assertEquals("Centro", model.snapshot(true, NOW).street);
        assertEquals("—", model.snapshot(false, NOW).street);
    }
}
