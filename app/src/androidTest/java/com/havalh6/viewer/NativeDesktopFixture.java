package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** One temporary window and preference file per desktop scenario. */
abstract class NativeDesktopFixture implements NativeDesktopView.Host {
    private final Instrumentation runner;
    private final String prefName;
    final MainActivity activity;
    final SharedPreferences prefs;
    FrameLayout window;
    NativeDesktopView desktop;

    NativeDesktopFixture(Instrumentation runner, MainActivity activity, String prefix) {
        this.runner = runner;
        this.activity = activity;
        prefName = prefix + UUID.randomUUID();
        prefs = activity.getSharedPreferences(prefName, Context.MODE_PRIVATE);
    }

    final void close() {
        try {
            ui(() -> {
                try {
                    if (desktop != null) desktop.release();
                } finally {
                    if (window != null && window.getParent() instanceof ViewGroup) {
                        ((ViewGroup) window.getParent()).removeView(window);
                    }
                }
                return null;
            });
        } finally {
            boolean flushed = prefs.edit().commit();
            boolean removed = activity.deleteSharedPreferences(prefName);
            require(flushed && removed, "Falha ao remover as preferências de teste");
        }
    }

    final <T> T ui(Callable<T> action) {
        FutureTask<T> work = new FutureTask<>(action);
        runner.runOnMainSync(work);
        try {
            return work.get();
        } catch (ExecutionException error) {
            throw new AssertionError(error.getCause());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    static FrameLayout.LayoutParams full() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
