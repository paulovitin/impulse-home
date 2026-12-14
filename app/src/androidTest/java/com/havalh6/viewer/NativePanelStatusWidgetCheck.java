package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Rect;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the Lounge status layout and its three simulated collective actions. */
public final class NativePanelStatusWidgetCheck {
    private NativePanelStatusWidgetCheck() {}

    public static void verify(Instrumentation runner, NativeHome home) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable test = () -> {
            try {
                check(home.getContext());
                checkLocalConsole(home);
            }
            catch (Throwable error) { failure.set(error); }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) test.run();
        else runner.runOnMainSync(test);
        if (failure.get() != null) throw new AssertionError("Falha nos widgets de Status", failure.get());
    }

    private static void checkLocalConsole(NativeHome home) {
        NativeDesktopStore store = home.desktop.store;
        int start = store.index;
        NativeDesktopStore.Desktop active = store.active();
        String target = store.desktops.get((start + 1) % store.desktops.size()).id;
        String previous = active.destinations.put("status", target);
        try {
            View status = home.createWidget(new NativeDesktopStore.Widget("local-status",
                    "status", 0, 0, new NativeDesktopStore.Size(1, 1), null));
            require(status.performClick(), "Toque no Status não reconhecido");
            require(store.index == start && home.showing("status")
                    && home.findViewWithTag("status:glass:0") != null,
                    "O atalho da barra desviou o toque no widget");
            for (String action : new String[]{"openTires", "openRoofControls"}) {
                home.onAction(action);
                require(home.showing("status") && store.index == start
                        && home.findViewWithTag("status:glass:3") != null, "Console incompleto " + action);
            }
            require(target.equals(active.destinations.get("status")), "Destino da barra perdido");
        } finally {
            home.closePopup();
            if (previous == null) active.destinations.remove("status");
            else active.destinations.put("status", previous);
        }
    }

    private static void check(Context context) {
        TestHost host = new TestHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            checkControlAreas(ui);
            NativePanels.Panel status = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget("status-square-check",
                    "status", 2, 0, new NativeDesktopStore.Size(2, 2), null));
            status.paint(true);
            ViewGroup actions = status.findViewWithTag("status-widget:actions");
            require(actions != null && actions.getChildCount() == 3, "Três ações coletivas devem estar presentes");
            for (int i = 0; i < actions.getChildCount(); i++) {
                View button = actions.getChildAt(i);
                require(!button.isEnabled(), "Controles devem estar bloqueados sem estado confirmado");
                button.performClick();
            }
            require(host.signals.isEmpty(), "Dados ausentes dispararam comando");

            ui.setSignal("app.viewer.demo", "1");
            ui.setNight(false);
            status.paint(true);
            ui.setNight(true);
            status.paint(true);
            int width = ui.dp(549), height = ui.dp(468);
            status.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            status.layout(0, 0, width, height);
            View summary = status.findViewWithTag("status-widget:summary"), diagram = status.findViewWithTag("status-widget:diagram");
            require(summary != null && diagram != null, "Resumo e diagrama devem estar presentes");
            Rect vehicleArea = bounds(status, diagram), actionArea = bounds(status, actions);
            require(vehicleArea.height() >= ui.dp(320) && bounds(status, summary).bottom <= vehicleArea.top && vehicleArea.bottom <= actionArea.top,
                    "O diagrama deve ocupar a altura central entre o resumo e as ações");
            require(actionArea.bottom == height - ui.dp(14), "As ações devem ficar encostadas na margem inferior");
            for (int i = 0; i < actions.getChildCount(); i++) {
                TextView action = (TextView) actions.getChildAt(i);
                require(action.getHeight() >= ui.dp(58) && action.getText().toString().contains("\n") && action.isEnabled(),
                        "Comando deve mostrar ação e sistema em duas linhas com alvo de 58dp");
                action.performClick();
            }
            require(diagram.getContentDescription().toString().contains("2,4 BAR")
                    && diagram.getContentDescription().toString().contains("31°C"), "O diagrama deve descrever as quatro leituras");
            require(host.signals.equals(Arrays.asList("car.basic.window_status", "car.basic.sunshade_status", "car.basic.sunroof_status",
                    "car.basic.door_status")), "Cada ação deve usar apenas os sinais simulados do dispositivo correspondente");
            actions.performClick();
            require(host.card.isEmpty(), "O espaço da faixa de ações não deve abrir painel");
            status.performClick();
            require("status".equals(host.card), "Ao tocar no widget, o painel completo deve abrir");
        } finally {
            ui.release();
        }
    }

    private static void checkControlAreas(NativePanels ui) {
        for (int[] size : new int[][]{{1,1}, {2,1}, {3,1}, {2,2}, {3,2}}) {
            int w = size[0], h = size[1];
            ViewGroup panel = (ViewGroup) ui.createWidget(new NativeDesktopStore.Widget("tap-check",
                    "status", 0, 0, new NativeDesktopStore.Size(w, h), null));
            android.widget.FrameLayout frame = new android.widget.FrameLayout(ui.context) {
                @Override public boolean shouldDelayChildPressedState() { return false; }
            };
            frame.addView(panel);
            int width = ui.dp(279 * w - 8), height = ui.dp(238 * h - 8);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, width, height);
            View diagram = panel.findViewWithTag(w == 2 && h == 2 ? "status-widget:diagram" : "status:diagram");
            Rect car = bounds(panel, diagram);
            checkDown(panel, car.centerX(), car.centerY(), true);
            ViewGroup actions = panel.findViewWithTag("status-widget:actions");
            if (w == 1) {
                require(actions == null, "O Status 1×1 deve mostrar apenas o veículo e os pneus");
                continue;
            }
            require(actions.getChildCount() == (w == 3 && h == 2 ? 2 : 3), "Ações coletivas duplicadas ou ausentes");
            Rect first = bounds(panel, actions.getChildAt(0)), next = bounds(panel, actions.getChildAt(1));
            if (h == 1) {
                require(first.right < car.left, "Ações à esquerda do veículo na grade de uma linha");
                checkDown(panel, first.centerX(), (first.bottom + next.top) / 2, false);
            } else checkDown(panel, (first.right + next.left) / 2, first.centerY(), false);
            if (w == 3) {
                ViewGroup sliders = panel.findViewWithTag("status-widget:sliders");
                Rect title = bounds(panel, sliders.getChildAt(0));
                checkDown(panel, title.centerX(), title.centerY(), false);
                if (h == 2) {
                    ViewGroup windows = panel.findViewWithTag("status-widget:windows");
                    Rect front = bounds(panel, windows.getChildAt(0)), rear = bounds(panel, windows.getChildAt(1));
                    checkDown(panel, front.centerX(), (front.bottom + rear.top) / 2, false);
                }
            }
        }
    }

    private static void checkDown(ViewGroup panel, int x, int y, boolean reachesPanel) {
        long time = android.os.SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0);
        try {
            View frame = (View) panel.getParent();
            require(panel.dispatchTouchEvent(event) && panel.isPressed() == reachesPanel,
                    "Somente a área do veículo deve receber o toque para abrir o painel");
            require(frame.isPressed() == reachesPanel, "O destaque da moldura deve acompanhar só o corpo do widget");
        } finally {
            event.setAction(MotionEvent.ACTION_CANCEL);
            panel.dispatchTouchEvent(event);
            event.recycle();
        }
        require(!((View) panel.getParent()).isPressed(), "Cancelar manteve a moldura pressionada");
    }

    private static Rect bounds(ViewGroup root, View view) {
        Rect rect = new Rect();
        view.getDrawingRect(rect);
        root.offsetDescendantRectToMyCoords(view, rect);
        return rect;
    }

    private static void require(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }

    private static final class TestHost extends NativePanelTestHost {
        final List<String> signals = new ArrayList<>();
        String card = "";
        @Override public String read(String key) { return ""; }
        @Override public String pref(String key, String fallback) { return fallback; }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
        @Override public void onCommand(String key, String value) { signals.add(key); }
        @Override public void onAction(String action) {}
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) { throw new AssertionError("Destino da barra " + type); }
        @Override public void onWidgetPanel(String type) { card = type; }
        @Override public void onPanelChanged() {}
        @Override public void onGraphLayoutChanged() {}
    }
}
