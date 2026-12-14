package com.havalh6.viewer;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** Synthetic inputs only. No Activity, transport, device, file or network calls. */
public final class Replay {
    private static int bit(boolean b) { return b ? 1 : 0; }
    private static int[] out(int... values) { return values; }

    public static int[] observe(String domain, String[] events) {
        return switch (domain) {
            case "Pacing" -> pacing(events);
            case "Climate" -> climate(events);
            case "Rail" -> rail(events);
            case "Setup" -> setup(events);
            case "Queue" -> queue(events);
            case "Trip" -> trip(events);
            case "Restore" -> restore(events);
            case "Import" -> environment(events);
            case "Playback" -> playback(events);
            case "Window", "Roof" -> opening(events, domain.equals("Window"));
            case "Editor" -> editor(events);
            case "Frames" -> frames(events);
            case "Camera" -> camera(events);
            case "Weather" -> weather(events);
            case "TripLoad" -> tripLoad(events);
            case "Power" -> power(events);
            case "Preview" -> preview(events);
            case "Prefetch" -> prefetch(events);
            case "Corners" -> corners(events);
            default -> throw new IllegalArgumentException(domain);
        };
    }

    private static int[] pacing(String[] trace) {
        NativeFramePacing p = new NativeFramePacing(100);
        long now = 1000;
        boolean delayed = false;
        for (String event : trace) {
            delayed = false;
            switch (event) {
                case "late" -> p.sample(now += 100, 130, 60, 0);
                case "fast" -> p.sample(now += 100, 90, 10, 0);
                case "repeat" -> p.sample(now, 130, 60, 0);
                case "idle" -> now += 500;
                case "take" -> delayed = p.take(now);
                default -> throw new IllegalArgumentException(event);
            }
        }
        return out(bit(delayed));
    }

    private static int[] climate(String[] trace) {
        NativeClimatePulse pulse = new NativeClimatePulse();
        String grant = "app.viewer.climate_handoff";
        pulse.accept(grant, "1", 0);
        long now = 1000;
        boolean shown = false;
        for (String event : trace) {
            now += 500;
            shown = false;
            switch (event) {
                case "notify" -> pulse.accept("car.hvac.panel_display_notify", "1", now);
                case "local" -> pulse.suppress(now + 400);
                case "grant" -> pulse.accept(grant, "1", now);
                case "revoke" -> pulse.accept(grant, "0", now);
                case "timer" -> shown = pulse.canOpen(now, true);
                case "lost" -> shown = pulse.canOpen(now, false);
                case "close" -> pulse.popupDismissed("climate");
                default -> throw new IllegalArgumentException(event);
            }
        }
        return out(bit(shown));
    }

    private static int[] rail(String[] trace) {
        NativeRailPress press = new NativeRailPress();
        int action = 0;
        for (String event : trace) {
            action = 0;
            switch (event) {
                case "body" -> press.down(0, 0, NativeRailPress.Target.BODY);
                case "menu" -> press.down(0, 0, NativeRailPress.Target.MENU);
                case "move" -> press.move(9, 0, 8);
                case "cancel" -> press.cancel();
                case "hold" -> action = bit(press.arm());
                case "up" -> action = bit(press.up(8, 0, 8, NativeRailPress.Target.MENU) != null);
                default -> throw new IllegalArgumentException(event);
            }
        }
        return out(action);
    }

    private static int[] setup(String[] trace) {
        NativeSetupConfirmation gate = new NativeSetupConfirmation();
        int accepted = 0;
        for (String event : trace) {
            boolean ok = switch (event) {
                case "loading" -> gate.request(true, false);
                case "retry" -> gate.request(false, true);
                case "ready" -> gate.request(false, false);
                case "success" -> gate.loaded(true);
                case "fail" -> gate.loaded(false);
                default -> throw new IllegalArgumentException(event);
            };
            if (ok) accepted++;
        }
        return out(bit(gate.waiting()), accepted);
    }

    private static int[] queue(String[] trace) {
        TelemetryBatch batch = new TelemetryBatch();
        List<String> seen = new ArrayList<>();
        int posted = 0;
        for (String event : trace) {
            switch (event) {
                case "a", "b" -> posted += bit(batch.add("sample", event));
                case "clear" -> batch.clear();
                case "flush" -> batch.drain((key, value) -> seen.add(value));
                default -> throw new IllegalArgumentException(event);
            }
        }
        int order = 0;
        for (String item : seen) order = order * 3 + (item.equals("a") ? 1 : 2);
        return out(posted, order);
    }

    private static final class Trips implements TripEngine.Listener {
        int started, ended;
        public void onTripOpened(long startMs) { started++; }
        public void onPoint(long startMs, TripPoint point) {}
        public void onTripClosed(TripSummary summary) { ended++; }
        public void onTripDiscarded(long startMs) { ended++; }
        public void onStop(long startMs, TripStop stop) {}
        public void onSetting(long startMs, TripSetting setting) {}
    }

    private static int[] trip(String[] trace) {
        Trips events = new Trips();
        TripEngine engine = new TripEngine(events);
        long now = 10000;
        for (String event : trace) {
            now += 1000;
            switch (event) {
                case "on", "off" -> engine.onSignal(TripEngine.KEY_READY, event.equals("on") ? "1" : "0", now);
                case "tick" -> engine.tick(now);
                case "gap" -> engine.tick(now += 599000);
                case "finish" -> engine.finishNow(now);
                case "sleep" -> engine.closeInterrupted(now);
                case "restart" -> {
                    TripState saved = TripState.decode(engine.checkpoint());
                    engine = new TripEngine(events);
                    engine.restore(saved, now);
                }
                default -> throw new IllegalArgumentException(event);
            }
        }
        return out(bit(engine.isOpen()), events.started, events.ended);
    }

    private static int[] restore(String[] trace) {
        NativeLaunchState launch = new NativeLaunchState();
        int[] tokens = {-1, -1};
        for (String event : trace) {
            switch (event) {
                case "a" -> tokens[0] = launch.begin();
                case "b" -> tokens[1] = launch.begin();
                case "cancel" -> launch.cancel();
                case "release" -> launch.release();
                default -> throw new IllegalArgumentException(event);
            }
        }
        return out(bit(launch.active(tokens[0])), bit(launch.active(tokens[1])));
    }

    private static int[] environment(String[] trace) {
        JSONObject options = new JSONObject();
        NativeEnvironmentSelection env = new NativeEnvironmentSelection(options, options::put);
        int a = -1, b = -1;
        for (String event : trace) {
            switch (event) {
                case "a" -> a = env.begin();
                case "b" -> b = env.begin();
                case "saveA" -> env.complete(a, "content://a", true);
                case "saveB" -> env.complete(b, "content://b", true);
                case "cancel" -> env.cancel();
                case "preset" -> env.preset("dyad");
                default -> throw new IllegalArgumentException(event);
            }
        }
        return out(bit(env.loading()), id(env.active()), id(env.imported()));
    }

    private static int id(String uri) {
        return switch (uri) {
            case "content://a" -> 1;
            case "content://b" -> 2;
            case "dyad", "" -> 0;
            default -> throw new IllegalArgumentException(uri);
        };
    }

    private static int[] playback(String[] trace) {
        NativePanelPlayback player = new NativePanelPlayback();
        for (String event : trace) {
            switch (event) {
                case "a", "b" -> player.publish(new JSONObject().put("title", event).put("positionMs", 100), null);
                case "empty" -> player.publish(new JSONObject().put("hasTrack", false), null);
                case "tick" -> player.tick("200");
                case "seek" -> player.publish(new JSONObject().put("title", "a").put("positionMs", 300), null);
                default -> throw new IllegalArgumentException(event);
            }
        }
        return out((int)player.position(0, 1000));
    }

    private static int[] opening(String[] events, boolean window) {
        // Only the local 3D projection runs. No hardware or broadcast interface.
        NativeSceneState scene = new NativeSceneState();
        NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
        int index = window ? NativeSceneState.WINDOWS : NativeSceneState.ROOF;
        long now = 1_000_000_000L;
        for (String e : events) {
            now += 1_000_000L;
            switch (e) {
                case "raise", "lower" -> {
                    int percent = e.equals("raise") ? 100 : 0;
                    scene.setOpeningCommand(index, percent / 100f, now);
                    status.begin(index, 1, percent, Float.NaN, now / 1_000_000);
                }
                case "closed", "partial", "open" -> {
                    int level = e.equals("closed") ? 1 : e.equals("open") ? 2 : 3;
                    if (window) {
                        String reading = "{" + level + ",1,1,1}";
                        scene.signal("car.basic.window_status", reading, now);
                        status.confirmWindows(reading, now / 1_000_000);
                    } else {
                        scene.signal("car.basic.sunroof_status", level == 1 ? "0" : level == 2 ? "100" : "200", now);
                        status.roofReport(index, level == 1 ? 0 : level == 2 ? 100 : 25);
                    }
                }
                case "timeout" -> scene.applyExpiredOpeningEchoes(now += 20_000_000_000L);
                case "reset" -> {
                    scene.resetOpeningSession();
                    status.clear();
                }
                default -> throw new IllegalArgumentException(e);
            }
        }
        int[] visible = new int[scene.target.length];
        scene.openingTargets.copyInto(visible);
        int ui = status.target(window ? "fl" : "sunroof", now / 1_000_000);
        return out(visible[index], ui + 1);
    }

    private static int[] editor(String[] events) {
        boolean scrolled = false;
        float dx = 0;
        int decision = 0;
        for (String e : events) {
            decision = 0;
            switch (e) {
                case "drag" -> { scrolled = true; dx = -8; }
                case "reverse" -> dx = 0;
                case "up", "cancel" -> {
                    decision = switch (NativeDesktopEditorGesture.end(e.equals("cancel"), scrolled, dx, 8)) {
                        case NONE -> 0;
                        case RESTORE -> 1;
                        case SNAP -> 2;
                    };
                    dx = 0;
                    scrolled = false;
                }
                default -> throw new IllegalArgumentException(e);
            }
        }
        return out(decision);
    }

    private static int[] frames(String[] events) {
        NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
        float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES];
        for (String e : events) {
            switch (e) {
                case "first" -> frames.record(10, 1, 1, true, false, pose);
                case "second" -> frames.record(20, 2, 2, true, true, pose);
                case "replace" -> frames.record(10, 2, 2, true, true, pose);
                case "incomplete" -> frames.record(10, 3, 3, false, false, pose);
                case "reset" -> frames.reset();
                default -> throw new IllegalArgumentException(e);
            }
        }
        return out(frames.copyPose(10, pose) + 1, frames.copyPose(20, pose) + 1,
                bit(frames.displays(10, false)), bit(frames.completesDesktopFlight(10, 2)));
    }

    private static int[] camera(String[] events) {
        NativeSceneCameraFlight.Automation camera = new NativeSceneCameraFlight.Automation();
        NativeSceneCameraPose previous = new NativeSceneCameraPose(0, 20, 1, 0, 0);
        boolean restored = false, cycled = false;
        for (String e : events) {
            restored = cycled = false;
            switch (e) {
                case "event" -> camera.enter("front");
                case "gesture" -> camera.startGesture();
                case "finish" -> { if (camera.inEvent()) restored = camera.finish(previous) != null; }
                case "drive", "stop" -> cycled = camera.cycleDue(30, e.equals("drive"));
                default -> throw new IllegalArgumentException(e);
            }
        }
        return out(bit(camera.inEvent()), bit(restored), bit(cycled));
    }

    private static int[] weather(String[] events) {
        JSONObject data = new JSONObject();
        long halfDay = 43_200_000L, now = 10 * halfDay, delay = 0;
        for (String e : events) {
            switch (e) {
                case "air" -> NativeWeatherData.setAir(data, 10, now);
                case "sky" -> NativeWeatherData.setForecast(data, new JSONObject().put("at", now)
                        .put("code", 1).put("days", new org.json.JSONArray()));
                case "later" -> now += halfDay;
                case "rollback" -> now -= halfDay;
                default -> throw new IllegalArgumentException(e);
            }
            delay = NativeWeatherData.expire(data, now);
        }
        return out(bit(data.has("pm")), bit(data.has("code")), bit(data.has("days")), (int)(delay / halfDay));
    }

    private static int[] tripLoad(String[] events) {
        int retries = 0, result = 0;
        for (String e : events) {
            JSONObject saved = switch (e) {
                case "empty" -> null;
                case "old" -> new JSONObject().put("startMs", 1);
                case "current" -> new JSONObject().put("startMs", 2);
                default -> throw new IllegalArgumentException(e);
            };
            result = switch (NativePanelTripLoad.result(2, saved, retries)) {
                case SAVED -> 1;
                case LIST -> 2;
                case RETRY -> 3;
            };
            retries = result == 3 ? retries + 1 : 0;
        }
        return out(result);
    }

    private static int[] power(String[] trace) {
        NativeSceneState scene = new NativeSceneState();
        long now = 1_000_000_000L;
        for (String e : trace) {
            switch (e) {
                case "drive" -> scene.signal("haval.power.flow", "v1|hybrid|1|1|0", now);
                case "regen" -> scene.signal("haval.power.flow", "v1|regen|0|-1|-1", now);
                case "unknown" -> scene.signal("haval.power.flow", "unknown", now);
                case "minute" -> now += 60_000_000_000L;
                case "reset" -> scene.resetVehicleSession();
                default -> throw new IllegalArgumentException(e);
            }
        }
        boolean visible = scene.readPowerFlow(now) && scene.powerFlowKnown;
        return out(bit(visible), bit(visible && scene.powerRegen), visible ? scene.powerIce : 0);
    }

    private static int[] preview(String[] trace) {
        NativeLaunchState launch = new NativeLaunchState();
        long now = 10000, deadline = 0;
        boolean mounted = false, resumed = false;
        for (String e : trace) {
            switch (e) {
                case "mount" -> {
                    mounted = true;
                    launch.mountPreview();
                    if (resumed) deadline = launch.resumePreview(now);
                }
                case "resume" -> {
                    if (!resumed && mounted) deadline = launch.resumePreview(now);
                    resumed = true;
                }
                case "pause" -> {
                    if (resumed && mounted) launch.pausePreview(now);
                    resumed = false;
                }
                case "wait" -> now += 2500;
                case "present" -> mounted = false;
                default -> throw new IllegalArgumentException(e);
            }
            if (resumed && mounted && now >= deadline) mounted = false;
        }
        return out(bit(mounted), mounted && resumed ? (int)(deadline - now) : 0);
    }

    private static int[] prefetch(String[] trace) {
        List<Integer> discarded = new ArrayList<>();
        NativeResumeCache.Prefetch<Integer> slot = new NativeResumeCache.Prefetch<>(discarded::add);
        int version = 0, value = 0;
        for (String e : trace) {
            value = 0;
            switch (e) {
                case "cache" -> slot.put("a", version, 1);
                case "newer" -> version++;
                case "clear" -> slot.clear();
                case "a", "b" -> value = slot.take(e, version, () -> 2);
                default -> throw new IllegalArgumentException(e);
            }
        }
        return out(discarded.size(), value);
    }

    private static int[] corners(String[] trace) {
        NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
        long now = 1000;
        for (String e : trace) {
            now++;
            switch (e) {
                case "all" -> status.begin(NativeSceneState.WINDOWS, 4, 100, 0, now);
                case "left" -> status.confirmWindows("{2,1,2,1}", now);
                case "right" -> status.confirmWindows("{1,2,1,2}", now);
                case "front" -> status.confirmWindows("{2,2,1,1}", now);
                case "short" -> status.confirmWindows("{2,2}", now);
                case "timeout" -> status.expire(now += 4000);
                default -> throw new IllegalArgumentException(e);
            }
        }
        return out(bit(status.moving("fl", now)), bit(status.moving("fr", now)), bit(status.moving("rl", now)),
                bit(status.moving("rr", now)), bit(status.moving("windows", now)));
    }
}
