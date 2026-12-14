package com.havalh6.viewer;

import android.os.Handler;
import android.os.SystemClock;

import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Observe the actual loader on its owning thread, without adding callbacks to production. */
final class NativeTrimCancellationCheck {
    private enum Phase { DONOR, BODY, RIM }

    private final Handler render;
    private final NativeSceneRenderer renderer;
    private final Field active = field(NativeSceneRenderer.class, "activeLoad");
    private final Field model = field(NativeSceneRenderer.class, "model");
    private final Field rims = field(NativeSceneRenderer.class, "rimEntities");

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private NativeTrimCancellationCheck(NativeSceneView view) throws ReflectiveOperationException {
        render = (Handler) field(NativeSceneView.class, "renderHandler").get(view);
        renderer = (NativeSceneRenderer) field(NativeSceneView.class, "renderer").get(view);
    }

    static void verify(NativeBenchmark runner, NativeHome home) throws Exception {
        String original = home.trim();
        NativeTrimCancellationCheck check = new NativeTrimCancellationCheck(home.scene);
        Throwable problem = null;
        try {
            runner.loadTrim("hev");
            CompletableFuture<Void> ready = new CompletableFuture<>();
            check.render.post(() -> check.renderer.setWheel("haval_hev", result -> {
                if (result == NativeSceneRenderer.AssetLoad.INSTALLED) ready.complete(null);
                else ready.completeExceptionally(new AssertionError("Could not prepare HEV rim"));
            }));
            ready.get(12, TimeUnit.SECONDS);
            for (Phase phase : Phase.values()) check.new Attempt(phase).verify();
        } catch (Exception | AssertionError error) {
            problem = error;
            throw error;
        } finally {
            // The final attempt changes the renderer directly. Reapply the home selection even if unchanged.
            try {
                runner.loadTrim(original);
            } catch (AssertionError failure) {
                if (problem == null) throw failure;
                problem.addSuppressed(failure);
            }
        }
    }

    private final class Attempt implements Runnable {
        final Phase phase;
        final CompletableFuture<Void> result = new CompletableFuture<>();
        final long deadline = SystemClock.uptimeMillis() + 12000;
        NativeSceneRenderer.Request cancelled;
        volatile boolean ready;

        Attempt(Phase phase) { this.phase = phase; }

        void verify() throws Exception {
            android.util.Log.i("H6Native","Loading GT before cancelling " + phase);
            render.post(() -> {
                renderer.loadModel("gt", error -> {
                    if (phase != Phase.RIM || error != null)
                        result.completeExceptionally(new AssertionError("Unexpected GT completion during " + phase));
                    else ready = true;
                });
                // Queue the GT rim after BODY. The HEV rim stays installed while BODY is loading.
                if (phase == Phase.RIM) renderer.setWheel("haval_gt");
                run();
            });
            try {
                result.get(15, TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException timeout) {
                AssertionError error = new AssertionError("Render thread stalled during " + phase, timeout);
                error.setStackTrace(render.getLooper().getThread().getStackTrace());
                throw error;
            }
        }

        @Override public void run() {
            if (result.isDone()) return;
            try {
                if (SystemClock.uptimeMillis() >= deadline)
                    throw new AssertionError("Did not cancel and drain " + phase);
                NativeSceneRenderer.Request request = (NativeSceneRenderer.Request) active.get(renderer);
                if (cancelled == null && matches(request)) {
                    cancelled = request;
                    android.util.Log.i("H6Native","Cancelling GT " + phase);
                    if (phase == Phase.RIM) {
                        if (((int[]) rims.get(renderer)).length != 0)
                            throw new AssertionError("Expected GT waiting for its rim");
                        renderer.setWheel("haval_hev");
                    } else {
                        renderer.loadModel("hev", error -> {
                            if (error == null) ready = true;
                            else result.completeExceptionally(new AssertionError(error));
                        });
                    }
                }
                if (cancelled != null && ready && active.get(renderer) != cancelled) {
                    NativeSceneModel current = (NativeSceneModel) model.get(renderer);
                    boolean gt = phase == Phase.RIM;
                    if (cancelled.asset != null || cancelled.donor != null || (!gt && !cancelled.cancelled)
                            || current.gt != gt || (current.wheelDonor != null) != gt
                            || current.tyreMorphCount() != 8 || ((int[]) rims.get(renderer)).length == 0)
                        throw new AssertionError("Wrong resources after cancelling " + phase);
                    android.util.Log.i("H6Native","GT cancellation complete " + phase);
                    result.complete(null);
                    return;
                }
                render.postDelayed(this, 2);
            } catch (Throwable error) {
                result.completeExceptionally(error);
            }
        }

        private boolean matches(NativeSceneRenderer.Request request) {
            if (request == null) return false;
            if (phase == Phase.RIM) return request.kind == NativeSceneAssets.WHEELS;
            return request.kind == NativeSceneAssets.BODY
                    && (phase == Phase.DONOR ? request.donorData != null : request.donor != null);
        }
    }
}
