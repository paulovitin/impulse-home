package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;

import java.util.Locale;

import static org.junit.Assert.*;

public class NativePresentationPropertyTest {
    @Test public void glassVentsBeforeSlidingAndNeverChangesTheLidScaleOrRotationAxis() {
        for (boolean gt : new boolean[]{false, true}) {
            float slide = 0, lift = 0, curtain = 1;
            for (int step = -5; step <= 105; step++) {
                float level = step / 100f;
                float[] m = new float[16];
                m[0] = m[5] = m[10] = m[15] = 1;
                NativeSceneRoofMotion.apply(gt, level, .6f, m);
                assertTrue(m[12] >= slide && m[13] >= lift);
                if (step <= 25) assertEquals(0, m[12], 0);
                if (step > (gt ? 75 : 100)) assertEquals(slide, m[12], 0);
                if (step > 25) assertTrue(m[12] > 0);
                assertEquals(1, m[gt ? 5 : 10], 0);
                for (int column = 0; column < 3; column++) {
                    for (int other = 0; other <= column; other++) {
                        double dot = 0;
                        for (int row = 0; row < 3; row++) dot += m[4 * column + row] * m[4 * other + row];
                        assertEquals(column == other ? 1 : 0, dot, 1e-6);
                    }
                }
                float width = NativeSceneRoofMotion.curtainWidth(1, level);
                assertTrue(width >= 0 && width <= curtain);
                curtain = width;
                slide = m[12];
                lift = m[13];
            }
            assertEquals(0, curtain, 0);
            assertEquals(gt ? .4 : .6, slide, 1e-6);
        }
    }

    @Test public void wheelChangesKeepTheMostRecentValidAdjustmentAndHeightStepsRoundTrip() {
        for (int step = -10; step <= NativeWheelSettings.MAX_HEIGHT_STEP + 10; step++) {
            float height = NativeWheelSettings.heightMeters(step);
            assertEquals(Math.max(0, Math.min(50, step)), NativeWheelSettings.heightStep(height));
        }
        for (String rim : new String[]{"stock", "haval_gt", "haval_hev", "custom"}) {
            for (int halfInches = 28; halfInches <= 50; halfInches++) {
                float inches = halfInches / 2f;
                int base = "custom".equals(rim) ? 21 : 19;
                assertEquals(base, NativeWheelSettings.diameterOnInstall(rim, inches, false), 0);
                assertEquals(inches >= 15 && inches <= 24 ? inches : base,
                        NativeWheelSettings.diameterOnInstall(rim, inches, true), 0);
            }
        }
    }

    @Test public void contactAndBodyShadowsRemainSymmetricAndBoundedWithEverySoftness() throws Exception {
        for (double soft : new double[]{0, .25, 1, 2, 4, 5}) {
            for (double contact : new double[]{0, .5, 1.5}) {
                NativeSceneGroundShadow shadow = NativeSceneGroundShadow.decode(
                        new JSONObject().put("soft", soft).put("contact", contact));
                for (int x = 0; x <= 20; x++) for (int y = 0; y <= 20; y++) {
                    float u = x / 20f, v = y / 20f;
                    float alpha = shadow.opacity(u, v);
                    assertTrue(alpha >= 0 && alpha <= 1);
                    assertEquals(alpha, shadow.opacity(-u, v), 0);
                    assertEquals(alpha, shadow.opacity(u, -v), 0);
                }
            }
        }
    }

    @Test public void cardPaintUsesTheLivePlayheadUntilAnActualTrackChange() throws Exception {
        NativePanelPlayback playback = new NativePanelPlayback();
        for (int song = 0; song < 20; song++) {
            JSONObject payload = new JSONObject().put("title", "Track " + song).put("positionMs", 0);
            assertEquals(NativePanelPlayback.Change.METADATA, playback.publish(payload, null));
            assertEquals(0, playback.position(7, 1000));
            for (int ms = 1; ms <= 1100; ms += 95) {
                assertTrue(playback.tick(String.valueOf(ms)));
                playback.publish(new JSONObject(payload.toString()).put("playing", ms % 2 == 0), new Object());
                assertEquals(Math.min(ms, 1000), playback.position(0, 1000));
            }
        }
    }

    @Test public void navigationPreservesThePublishedArrivalTimeAndResetsWhenTheSessionEnds() {
        for (int h = 0; h < 24; h++) {
            NativePanelNavigation nav = new NativePanelNavigation();
            String eta = String.format(Locale.US, "%02d:30", h);
            nav.signal(NativePanelNavigation.NAV, "{\"active\":true,\"turn\":\"TURN_LEFT\",\"eta\":\""
                    + eta + "\",\"remainingSeconds\":120}", 1000);
            assertEquals(eta, nav.snapshot(false, 1000).eta);
            nav.signal(NativePanelNavigation.NAV, "{\"active\":false}", 1100);
            assertEquals("", nav.snapshot(false, 1100).eta);
        }
    }

    @Test public void clockRefreshAlignsToTheNextBoundaryAndNaturalTextNeverStretches() {
        for (int time = -62000; time <= 62000; time += 173) {
            for (boolean seconds : new boolean[]{true, false}) {
                long step = seconds ? 1000 : 60000;
                long delay = NativeDesktopClockModel.nextDelay(time, seconds);
                assertTrue(delay > 12 && delay <= step + 12);
                assertEquals(0, (time + delay - 12) % step);
                assertEquals(Math.floorDiv(time, 60000), NativeDesktopClockModel.minuteAt(time));
            }
        }
        for (int width = 1; width <= 300; width++) {
            float scale = NativeDesktopClockModel.spanScale(150, width, false);
            assertTrue(scale > 0 && scale <= 1 && 150 * scale <= width + .001);
        }
    }

    @Test public void bothFlowDirectionsUseTheSameTwelveFrameCycle() {
        for (int power = 0; power <= 60; power++) {
            int period = NativePanelPower.routePeriodMillis(power);
            assertEquals(period, NativePanelPower.routePeriodMillis(-power));
            boolean[] seen = new boolean[12];
            for (int t = 0; t < period; t += 13) {
                float phase = NativePanelPower.flowPhase(t, period);
                assertTrue(phase >= 0 && phase < 1);
                assertEquals(phase, NativePanelPower.flowPhase(t + 4L * period, period), 0);
                seen[Math.round(12 * phase)] = true;
            }
            for (boolean drawn : seen) assertTrue(drawn);
        }
    }

    @Test public void desktopFlightsCrossTheShortArcAndPreserveTheTargetDuringInterruptions() {
        for (int start = -360; start <= 360; start += 45) {
            for (int offset = -330; offset <= 330; offset += 30) {
                NativeSceneCameraPose a = new NativeSceneCameraPose(start, 20, 1, -.2f, .1f);
                NativeSceneCameraPose b = new NativeSceneCameraPose(start + offset, 35, 2, .2f, -.1f);
                NativeSceneCameraFlight f = new NativeSceneCameraFlight(a, b, 1, true);
                float last = 0;
                for (int i = 1; i <= 16; i++) {
                    float progress = f.advance(1f / 16);
                    assertTrue(progress >= last && progress <= 1);
                    double arc = Math.IEEEremainder(f.azimuth(progress) - start, 360);
                    assertEquals(Math.abs(Math.IEEEremainder(offset, 360)) * progress, Math.abs(arc), .001);
                    assertEquals(.3 + .4 * progress, f.screenX(.5f, progress), 1e-6);
                    assertEquals(.6 - .2 * progress, f.screenY(.5f, progress), 1e-6);
                    assertSame(b, NativeSceneCameraFlight.eventReturnPose(f, a));
                    last = progress;
                }
                assertEquals(1, last, 0);
                assertEquals(0, Math.IEEEremainder(f.azimuth(last) - b.azimuth, 360), .001);
            }
        }
    }

    @Test public void stationaryIndicatorsBlinkIndependentlyOfTheRearPositionLamps() {
        int both = NativeSceneState.LEFT | NativeSceneState.RIGHT;
        long period = NativeSceneState.BLINK_NANOS;
        for (int flag : new int[]{NativeSceneState.LEFT, NativeSceneState.RIGHT, NativeSceneState.HAZARD}) {
            NativeSceneState scene = new NativeSceneState();
            scene.setLight(NativeSceneState.READY, true, 0);
            scene.setLight(flag, true, 10);
            int lit = flag == NativeSceneState.HAZARD ? both : flag;
            for (int phase = 0; phase < 12; phase++) {
                for (long offset : new long[]{0, period / 2, period - 1}) {
                    long now = 10 + phase * period + offset;
                    int visible = scene.visibleLights(now);
                    assertEquals(phase % 2 == 0 ? lit : 0, visible & both);
                    assertEquals(0, visible & NativeSceneState.POSITION_REAR);
                    assertEquals(period - offset, scene.nextLightChangeNanos(now));
                    assertEquals(0, scene.nextLightChangeNanos(now, period));
                }
            }
        }
    }

    @Test public void graphsResumeSamplingAfterLongPausesWithoutInventingIntermediateReadings() {
        NativePanelGraphsSeries.History history = new NativePanelGraphsSeries.History(3);
        for (int metric = 0; metric < 3; metric++) {
            long interval = metric == 0 ? 125 : 250;
            long now = 1000;
            for (int series = 0; series < 10; series++) {
                history.record(metric, now, series);
                history.record(metric, now + interval - 1, series + .5f);
                history.record(metric, now + interval, series + 1);
                assertEquals(2 * series + 2, history.count[metric]);
                int first = history.index(metric, 2 * series);
                int next = history.index(metric, 2 * series + 1);
                assertEquals(now, history.times[metric][first]);
                assertEquals(series + .5f, history.values[metric][first], 0);
                assertEquals(now + interval, history.times[metric][next]);
                assertEquals(series + 1, history.values[metric][next], 0);
                now += 360000;
            }
        }
    }

    @Test public void bothRimsFitTheSameTyreRadiusAndKeepTheirOuterFacesOpposite() {
        float[] identity = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        NativeRimFit.WheelProfile rim = new NativeRimFit.WheelProfile(identity, .5f, 1, .2f);
        NativeRimFit.TireProfile tire = new NativeRimFit.TireProfile(.08f,
                new float[]{.25f, .26f, .27f, .28f}, new float[]{.11f, .11f, .11f, .11f},
                new float[]{.12f, .12f, .12f, .12f});
        for (int quarter = 60; quarter <= 96; quarter++) {
            float diameter = quarter / 4f;
            for (float units : new float[]{.5f, 1, 2}) {
                for (String model : new String[]{"haval_gt", "stock"}) {
                    NativeRimFit.Result fit = NativeRimFit.calculate(rim, tire, diameter, units, model);
                    double radius = .25 + .01 * (Math.max(19, Math.min(diameter, 22)) - 19);
                    assertEquals(radius * units, fit.rimRadius, 1e-6);
                    assertEquals(fit.rimRadius, fit.left[0], 0);
                    assertEquals(-fit.left[0], fit.right[0], 0);
                    assertEquals(fit.left[5], fit.right[5], 0);
                    assertEquals(fit.rimFace, fit.left[14] + .5 * fit.left[10], 1e-6);
                    assertEquals(-fit.rimFace, fit.right[14] + .5 * fit.right[10], 1e-6);
                }
            }
        }
    }

    @Test public void fractionalPricesPreserveTheCostOfEachEnergySource() throws Exception {
        for (int cents = 1; cents <= 100; cents++) {
            double price = cents / 100.0;
            for (int recovered = 0; recovered <= 5; recovered++) {
                JSONObject trip = new JSONObject().put("fuelL", 2.5).put("kwhOut", 3.5).put("kwhIn", recovered);
                NativePanelPrice.Cost cost = NativePanelPrice.Cost.of(trip, price, 2 * price);
                assertEquals(2.5 * price + Math.max(0, 3.5 - recovered) * 2 * price, cost.total(), 1e-9);
                assertFalse(cost.partial);
            }
            double next = price + .37;
            assertEquals(price * 2.5 + 2 * next, NativePanelPrice.blend(price, 2.5, next, 2) * 4.5, 1e-9);
        }
    }
}
