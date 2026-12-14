package com.havalh6.viewer;

import org.junit.Test;

import com.havalh6.viewer.NativePanelClimatePending.ClimateEvent;
import com.havalh6.viewer.NativePanelClimatePending.Request;

import static com.havalh6.viewer.NativePanelClimatePending.Phase.NONE;
import static com.havalh6.viewer.NativePanelClimatePending.Phase.RETRY;
import static com.havalh6.viewer.NativePanelClimatePending.Phase.WAITING;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class NativePanelClimateTest {
    @Test public void aRetryBelongsToOneLiveRequestAndCannotExtendItsDeadline() {
        Request sent = Request.STAGED.transition(ClimateEvent.SEND, 0);
        assertThrows(AssertionError.class, () -> sent.transition(ClimateEvent.RETRY, 1999));
        Request queued = sent.transition(ClimateEvent.CLOCK, 2000);
        assertEquals(Request.RETRY_QUEUED, queued);
        assertThrows(AssertionError.class, () -> queued.transition(ClimateEvent.RETRY, 1999));
        assertThrows(AssertionError.class, () -> queued.transition(ClimateEvent.RETRY, 4000));
        Request retried = queued.transition(ClimateEvent.RETRY, 3999);
        assertThrows(AssertionError.class, () -> retried.transition(ClimateEvent.RETRY, 3999));
        Request expired = retried.transition(ClimateEvent.CLOCK, 4000);
        assertEquals(Request.FINISHED, expired);
        assertThrows(AssertionError.class, () -> expired.transition(ClimateEvent.CONFIRM, 4001));
    }

    @Test public void stagedAndDemoRequestsCannotConsumeARealConfirmation() {
        assertEquals(Request.STAGED, Request.STAGED.transition(ClimateEvent.CLOCK, 5000));
        Request demo = Request.STAGED.transition(ClimateEvent.PREVIEW, 0);
        assertThrows(AssertionError.class, () -> Request.STAGED.transition(ClimateEvent.CONFIRM, 0));
        assertThrows(AssertionError.class, () -> demo.transition(ClimateEvent.CONFIRM, 1));
        assertEquals(Request.FINISHED, demo.transition(ClimateEvent.CLOCK, 260));
        Request original = Request.SENT.transition(ClimateEvent.CANCEL_RETRY, 100);
        assertEquals(Request.RETRY_DONE, original.transition(ClimateEvent.CLOCK, 2000));
        assertEquals(Request.FINISHED, original.transition(ClimateEvent.CONFIRM, 200));
    }

    @Test public void temperatureScrubClearsItsPreviewWithoutChangingTheCommittedValue() {
        NativePanelClimateData.TemperaturePreview preview = new NativePanelClimateData.TemperaturePreview();
        assertEquals(22, preview.driverOr(22), 0);
        assertTrue(preview.hold(23.5));
        assertFalse(preview.hold(23.5));
        assertTrue(preview.active());
        assertEquals(23.5, preview.driverOr(22), 0);
        assertTrue(preview.clear());
        assertFalse(preview.active());
        assertEquals(22, preview.driverOr(22), 0);
        assertFalse(preview.clear());
    }

    @Test public void wideSettingsFitSideBySideOrStackOnNarrowScreens() {
        assertEquals(NativePanelClimateData.STANDARD, NativePanelClimateData.popupLayout(false, 1600, 730));
        assertEquals(NativePanelClimateData.STACKED, NativePanelClimateData.popupLayout(true, 729, 730));
        assertEquals(NativePanelClimateData.WIDE, NativePanelClimateData.popupLayout(true, 730, 730));
    }

    @Test public void climatePopupKeepsTheCabinCenteredAndReservesSpaceForBothSeatControls() {
        int cabin = NativePanelClimateData.popupCabinWidth(794, 232);
        assertEquals(232, cabin);
        assertEquals(176, NativePanelClimateData.popupWheelWidth((794 - cabin) / 2, 176, 62));

        cabin = NativePanelClimateData.popupCabinWidth(594, 232);
        assertEquals(196, cabin);
        assertEquals(137, NativePanelClimateData.popupWheelWidth((594 - cabin) / 2, 176, 62));
        assertEquals(1, NativePanelClimateData.popupWheelWidth(60, 176, 62));
    }

    @Test public void onlyTheSquareWidgetShowsTheCabinAndTheWheelsFitNarrowBoards() {
        assertFalse(NativePanelClimateData.widgetHasCabin(1, 1));
        assertFalse(NativePanelClimateData.widgetHasCabin(2, 1));
        assertFalse(NativePanelClimateData.widgetHasCabin(3, 1));
        assertTrue(NativePanelClimateData.widgetHasCabin(2, 2));
        assertEquals(132, NativePanelClimateData.widgetWheelWidth(512, 132, 88, 105));
        assertEquals(95, NativePanelClimateData.widgetWheelWidth(378, 132, 88, 100));
        assertEquals(1, NativePanelClimateData.widgetWheelWidth(100, 132, 88, 55));
    }

    @Test public void aWidgetWheelYieldsOnlyToAnIntentionalHorizontalSwipe() {
        assertFalse(NativePanelClimateData.yieldControlToDesktop(9, 2, 10));
        assertFalse(NativePanelClimateData.yieldControlToDesktop(10, 0, 10));
        assertFalse(NativePanelClimateData.yieldControlToDesktop(24, 25, 10));
        assertFalse(NativePanelClimateData.yieldControlToDesktop(24, -24, 10));
        assertTrue(NativePanelClimateData.yieldControlToDesktop(27, 12, 10));
        assertTrue(NativePanelClimateData.yieldControlToDesktop(-27, -12, 10));
    }

    @Test public void forecastIconsProvideReadableLabelsAndUnknownConditionsStayQuiet() {
        assertEquals("Céu limpo", NativePanelClimateData.weatherCondition("night"));
        assertEquals("Parcialmente nublado", NativePanelClimateData.weatherCondition("partly-cloudy"));
        assertEquals("Pancadas de chuva", NativePanelClimateData.weatherCondition("pouring"));
        assertEquals("", NativePanelClimateData.weatherCondition("unexpected"));
    }

    @Test public void onlyTemperatureReadingsAcceptRoundingNearTheRequestedValue() {
        for (String key : new String[]{"car.hvac.driver_temperature", "car.hvac.pass_temperature"}) {
            assertTrue(NativePanelClimatePending.confirmed(key, "23.0", "23.04"));
            assertTrue(NativePanelClimatePending.confirmed(key, "23.0", "22.96"));
            assertFalse(NativePanelClimatePending.confirmed(key, "23.0", "23.06"));
            assertFalse(NativePanelClimatePending.confirmed(key, "23.0", ""));
        }
        assertFalse(NativePanelClimatePending.confirmed("car.hvac.fan_speed", "3", "3.01"));
        assertTrue(NativePanelClimatePending.confirmed("car.hvac.fan_speed", "3", "3.0"));
    }

    @Test public void retryHasItsOwnUnconfirmedWindow() {
        assertEquals(WAITING, NativePanelClimatePending.phase(1_999, false, false));
        assertEquals(RETRY, NativePanelClimatePending.phase(2_000, false, false));
        assertEquals(RETRY, NativePanelClimatePending.phase(3_999, false, false));
        assertEquals(NONE, NativePanelClimatePending.phase(4_000, false, false));
        assertEquals(1, NativePanelClimatePending.nextChange(1_999, false, WAITING));
        assertEquals(1, NativePanelClimatePending.nextChange(3_999, false, RETRY));
        assertEquals(0, NativePanelClimatePending.nextChange(4_000, false, NONE));
        assertEquals(800, WAITING.duration);
        assertArrayEquals(new float[]{.45f, 1f}, WAITING.alpha, 0f);
        assertEquals(1_100, RETRY.duration);
        assertArrayEquals(new float[]{1f, .35f, 1f}, RETRY.alpha, 0f);
    }

    @Test public void stagedAndDemoWritesNeverReachRetryBeforeSending() {
        assertEquals(WAITING, NativePanelClimatePending.phase(8_000, true, false));
        assertEquals(WAITING, NativePanelClimatePending.phase(259, false, true));
        assertEquals(NONE, NativePanelClimatePending.phase(260, false, true));
        assertEquals(NONE, NativePanelClimatePending.phase(2_000, false, true));
        assertEquals(1, NativePanelClimatePending.nextChange(259, true, WAITING));
    }

    @Test public void climatePulseDeadlineDoesNotApplyToTelemetryOrDrivingWrites() {
        assertTrue(NativePanelClimatePending.supports("car.hvac.cycle_mode"));
        assertTrue(NativePanelClimatePending.supports("car.comfort_setting.driver_seat_ventilation_level"));
        assertTrue(NativePanelClimatePending.supports("app.impulse.seat_vent_with_ac"));
        assertFalse(NativePanelClimatePending.supports("car.hvac.pm2.5_value"));
        assertFalse(NativePanelClimatePending.supports("car.hvac.fan_speed_range"));
        assertFalse(NativePanelClimatePending.supports("car.basic.driving_mode"));
    }

    @Test public void fanSegmentsRoundUpAndDraggingOutOfTheLeftEdgeClearsThem() {
        assertEquals(0, NativePanelClimateData.fanLevel(-2f, 140, 7));
        assertEquals(0, NativePanelClimateData.fanLevel(0, 140, 7));
        assertEquals(1, NativePanelClimateData.fanLevel(.1f, 140, 7));
        assertEquals(1, NativePanelClimateData.fanLevel(20f, 140, 7));
        assertEquals(2, NativePanelClimateData.fanLevel(20.1f, 140, 7));
        assertEquals(7, NativePanelClimateData.fanLevel(141f, 140, 7));
        assertEquals(3, NativePanelClimateData.fanLevel(75, 100, 4));
        assertEquals(0, NativePanelClimateData.fanLevel(75, 0, 4));
    }

    @Test public void explicitPassengerReadingAndRequestsWinWhileSynced() {
        assertTrue(NativePanelClimateData.passengerFollowsDriver(true, false, false, 1, 2, 0));
        assertTrue(NativePanelClimateData.passengerFollowsDriver(true, false, false, 3, 2, 4));
        assertFalse(NativePanelClimateData.passengerFollowsDriver(true, false, false, 4, 2, 3));
        assertFalse(NativePanelClimateData.passengerFollowsDriver(true, true, true, 0, 2, 3));
        assertTrue(NativePanelClimateData.passengerFollowsDriver(true, false, true, 4, 2, 3));
        assertFalse(NativePanelClimateData.passengerFollowsDriver(false, false, true, 4, 2, 3));
    }

    @Test public void cabinSensorRequiresPowerAndQualityUsesRoundedSample() {
        assertTrue(NativePanelClimateData.cabinAir(true, 8));
        assertFalse(NativePanelClimateData.cabinAir(false, 8));
        assertFalse(NativePanelClimateData.cabinAir(true, 0));
        assertFalse(NativePanelClimateData.cabinAir(true, Double.NaN));
        assertEquals("", NativePanelClimateData.airQuality(Double.POSITIVE_INFINITY));
        assertEquals("", NativePanelClimateData.airQuality(-1));
        assertEquals("EXCELENTE", NativePanelClimateData.airQuality(12.49));
        assertEquals("BOM", NativePanelClimateData.airQuality(12.5));
        assertEquals("BOM", NativePanelClimateData.airQuality(35));
        assertEquals("MODERADO", NativePanelClimateData.airQuality(35.5));
        assertEquals("MODERADO", NativePanelClimateData.airQuality(75));
        assertEquals("RUIM", NativePanelClimateData.airQuality(75.5));
    }

    @Test public void ionizerHaloRequiresSignalPowerAndValidDriverTemperature() {
        assertTrue(NativePanelClimateData.ionsOn(true, true, 22.5, true));
        assertTrue(NativePanelClimateData.ionsOn(true, true, 0, true));
        assertFalse(NativePanelClimateData.ionsOn(false, true, 22.5, true));
        assertFalse(NativePanelClimateData.ionsOn(true, false, 22.5, true));
        assertFalse(NativePanelClimateData.ionsOn(true, true, 22.5, false));
        assertFalse(NativePanelClimateData.ionsOn(true, true, -1, true));
        assertFalse(NativePanelClimateData.ionsOn(true, true, -.5, true));
        assertFalse(NativePanelClimateData.ionsOn(true, true, Double.NaN, true));
        assertFalse(NativePanelClimateData.ionsOn(true, true, Double.POSITIVE_INFINITY, true));
    }

    @Test public void temperatureWheelStaysAtRestWithoutFiniteTelemetryOrOffset() {
        assertEquals(0f, NativePanelClimateData.wheelOffset(Float.NaN), 0f);
        assertEquals(0f, NativePanelClimateData.wheelOffset(Float.POSITIVE_INFINITY), 0f);
        assertEquals(0f, NativePanelClimateData.wheelOffset(Float.NEGATIVE_INFINITY), 0f);
        assertEquals(-.25f, NativePanelClimateData.wheelOffset(-.25f), 0f);

        assertEquals(0f, NativePanelClimateData.wheelRollOffset(Double.NaN, Double.NaN), 0f);
        assertEquals(0f, NativePanelClimateData.wheelRollOffset(Double.NaN, 22), 0f);
        assertEquals(0f, NativePanelClimateData.wheelRollOffset(22, -1), 0f);
        assertEquals(0f, NativePanelClimateData.wheelRollOffset(Double.POSITIVE_INFINITY, 22), 0f);
        assertEquals(0f, NativePanelClimateData.wheelRollOffset(22, 22), 0f);
        assertEquals(-1f, NativePanelClimateData.wheelRollOffset(22, 22.5), 0f);
        assertEquals(1f, NativePanelClimateData.wheelRollOffset(22.5, 22), 0f);
    }

    @Test public void wheelMovesOneVisualPitchPerHalfDegreeAndEasesOutOverTwoTenths() {
        float popupPitch = NativePanelClimateData.wheelPitch(true, 1f);
        float widgetPitch = NativePanelClimateData.wheelPitch(false, 1f);
        assertEquals(50.7f, popupPitch, .001f);
        assertEquals(33.46f, widgetPitch, .001f);
        assertEquals(popupPitch / 2f, NativePanelClimateData.wheelPitch(true, .5f), .001f);
        assertEquals(200, NativePanelClimateData.WHEEL_SETTLE_MS);
        assertEquals(120, NativePanelClimateData.FAN_LIFT_MS);
        assertEquals(0f, NativePanelClimateData.wheelEase(0f), 0f);
        assertEquals(.875f, NativePanelClimateData.wheelEase(.5f), 0f);
        assertEquals(1f, NativePanelClimateData.wheelEase(1f), 0f);
    }

    @Test public void climateIndicatorsStayDarkWhenOffEvenIfTheControlCanWakeTheSystem() {
        for (boolean requested : new boolean[]{false, true}) {
            for (boolean requiresRunning : new boolean[]{false, true}) {
                assertEquals(NativePanelClimateData.Indicator.DISABLED,
                        NativePanelClimateData.indicator(false, requiresRunning, false, requested));
                // An absent driver setpoint is equivalent to off, even after power arrives.
                assertEquals(requiresRunning ? NativePanelClimateData.Indicator.DISABLED : NativePanelClimateData.Indicator.OFF,
                        NativePanelClimateData.indicator(true, requiresRunning, false, requested));
                assertEquals(requested ? NativePanelClimateData.Indicator.ON : NativePanelClimateData.Indicator.OFF,
                        NativePanelClimateData.indicator(true, requiresRunning, true, requested));
            }
        }
    }

    @Test public void wheelInterpolatesFromTheActualTypeSizesOfEachLayout() {
        for (boolean popup : new boolean[]{false, true}) {
            float selected = popup ? 70 : 46, adjacent = popup ? 24 : 16;
            for (float distance : new float[]{0, .25f, .5f, .75f, 1}) {
                float center = selected * NativePanelClimateData.wheelCenterScale(popup, distance);
                float neighbor = adjacent * NativePanelClimateData.wheelNeighborScale(popup, distance);
                assertEquals(selected + (adjacent - selected) * distance, center, .0001f);
                assertEquals(adjacent + (selected - adjacent) * distance * .35f, neighbor, .0001f);
                assertTrue(neighbor < selected);
            }
        }
    }

    @Test public void seatVentilationFadesFromDimTextToTheAccent() {
        int text = 0xff182a38, accent = 0xff82b8de;
        assertEquals(150, NativePanelClimateData.SEAT_FADE_MS);
        assertEquals(128, NativePanelClimateData.seatOpacity(0));
        assertEquals(191, NativePanelClimateData.seatOpacity(.5f));
        assertEquals(255, NativePanelClimateData.seatOpacity(1));
        assertEquals(text, NativePanelClimateData.seatColor(text, accent, 0));
        assertEquals(0xff4d718b, NativePanelClimateData.seatColor(text, accent, .5f));
        assertEquals(accent, NativePanelClimateData.seatColor(text, accent, 1));
    }

    @Test public void settingsSwitchProjectsConfirmedAndPendingPreferencesOnlyWhileRunning() {
        assertTrue(NativePanelClimateSwitchData.checked(true, true, true));
        assertFalse(NativePanelClimateSwitchData.checked(true, true, false));
        assertFalse(NativePanelClimateSwitchData.checked(true, false, true));
        assertFalse(NativePanelClimateSwitchData.checked(false, false, true));
        assertFalse(NativePanelClimateSwitchData.checked(false, true, true));
    }

    @Test public void settingsSwitchInterpolatesTrackWithItsOpacityOver150Milliseconds() {
        int accent = 0xff3ccf91;
        assertEquals(150, NativePanelClimateSwitchData.DURATION_MS);
        assertEquals(0x33ffffff, NativePanelClimateSwitchData.track(true, accent, 0f));
        assertEquals(0x29182a38, NativePanelClimateSwitchData.track(false, accent, 0f));
        assertEquals(0x995dd7a3, NativePanelClimateSwitchData.track(true, accent, .5f));
        assertEquals(accent, NativePanelClimateSwitchData.track(true, accent, 1f));
        assertEquals(accent, NativePanelClimateSwitchData.track(false, accent, 1f));
    }
}
