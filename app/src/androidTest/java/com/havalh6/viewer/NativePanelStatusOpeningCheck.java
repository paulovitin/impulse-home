package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.SeekBar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

/** Checks the Aberturas panel off-window using a recorder with no vehicle bridge. */
public final class NativePanelStatusOpeningCheck {
    private NativePanelStatusOpeningCheck() {}

    public static void verify(Instrumentation runner, NativeHome home) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable test = () -> {
            try {
                checkVehicleGates(home.getContext());
                checkHotspotPopups(home.getContext());
                checkWideWindows(home.getContext());
                checkStatusStrip(home.getContext());
                checkReadOnly(home.getContext());
                checkRoofReversal(home.getContext());
                checkRoofSession(home.getContext());
                checkPresetBeforeRepaint(home.getContext());
                checkDemo(home.getContext());
            } catch (Throwable error) {
                failure.set(error);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) test.run();
        else runner.runOnMainSync(test);
        if (failure.get() != null) throw new AssertionError("Falha nas aberturas de teste", failure.get());
    }

    /** Exercise the real popup views independently of picking, demo previews and the vehicle bridge. */
    private static void checkHotspotPopups(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            NativePanels.Panel glass = ui.createPopup("hotspotWindows", null);
            NativePanels.Panel hatch = ui.createPopup("hotspotTrunk", null);
            NativePanels.Panel roof = ui.createPopup("hotspotRoof", null);
            glass.paint(true);
            hatch.paint(true);
            roof.paint(true);
            assertDisabled(glass, "Dianteiro esq.\n—");
            assertDisabled(hatch, "Abrir porta-malas");
            assertDisabled(roof, "Ventilar");
            assertDisabled(roof, "Metade");
            check(host.commands.isEmpty() && host.animations.isEmpty(), "Sem sinal, os atalhos devem ficar inativos");

            ui.setSignal(NativePanelStatus.WINDOWS, "{1,2,3,1}");
            ui.setSignal(NativePanelStatus.DOORS, "{0,0,0,0,0,1}");
            ui.setSignal(NativePanelStatus.SUN, "0");
            ui.setSignal(NativePanelStatus.SHADE, "0");
            glass.paint(false);
            hatch.paint(false);
            roof.paint(false);
            press(glass, "Dianteiro esq.\nAbrir");
            press(glass, "Dianteiro dir.\nFechar");
            press(glass, "Traseiro esq.\nFechar");
            press(glass, "Traseiro dir.\nAbrir");
            press(hatch, "Fechar porta-malas");
            glass.paint(false);
            hatch.paint(false);
            assertDisabled(glass, "Dianteiro esq.\nMovendo…");
            assertDisabled(hatch, "Porta-malas · movendo…");
            check(host.commands.equals(Arrays.asList("toggle_window_fl=", "toggle_window_fr=",
                    "toggle_window_rl=", "toggle_window_rr=", "toggle_trunk=")),
                    "Comando de vidro ou porta-malas incorreto ou repetido: " + host.commands);
            check(host.animations.equals(Arrays.asList("5:100", "6:0", "7:0", "8:100", "4:0")),
                    "O sentido da animação deve seguir cada abertura: " + host.animations);

            roof.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(376), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(ui.dp(340), View.MeasureSpec.EXACTLY));
            roof.layout(0, 0, roof.getMeasuredWidth(), roof.getMeasuredHeight());
            checkHotspotRoofRow(roof, host, "TETO SOLAR", "Ventilar", "sunroof", 25);
            checkHotspotRoofRow(roof, host, "CORTINA", "Metade", "curtain", 50);
        } finally { ui.release(); }
    }

    private static void press(View root, String label) {
        View target = find(root, label);
        check(target.isEnabled() && target.performClick(), "Botão inativo: " + label);
    }

    private static void checkHotspotRoofRow(NativePanels.Panel panel, Recorder host, String title,
            String preset, String command, int detent) {
        host.commands.clear();
        View row = (View) find(panel, preset).getParent();
        press(row, "Abrir");
        press(row, preset);
        press(row, "Fechar");
        panel.paint(false);
        SeekBar slider = findRoofSlider(panel, title);
        check(slider != null && slider.isEnabled() && slider.getWidth() > 0, "Controle ausente: " + title);
        long now = SystemClock.uptimeMillis();
        touch(slider, now, MotionEvent.ACTION_DOWN, 0);
        touch(slider, now, MotionEvent.ACTION_MOVE, 77);
        touch(slider, now, MotionEvent.ACTION_UP, 77);
        int level = slider.getProgress();
        check(Math.abs(level - 77) <= 1 && host.commands.equals(Arrays.asList("open_" + command + "=",
                "set_" + command + "_level=" + detent, "close_" + command + "=",
                "set_" + command + "_level=" + level)), title + " com comandos incorretos: " + host.commands);
    }

    private static void checkReadOnly(Context context) {
        Recorder host = new Recorder();
        host.allowControl = false;
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelStatus.WINDOWS, "{1,1,1,1}");
            ui.setSignal(NativePanelStatus.SUN, "0");
            ui.setSignal(NativePanelStatus.SHADE, "0");
            NativePanels.Panel panel = NativePanelStatus.vehicleOpenings(ui);
            panel.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(480), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(ui.dp(440), View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, panel.getMeasuredWidth(), panel.getMeasuredHeight());
            find(panel, "Abrir vidros").performClick();
            find(panel, "Abrir teto e cortina").performClick();
            SeekBar roof = findRoofSlider(panel);
            long now = SystemClock.uptimeMillis();
            touch(roof, now, MotionEvent.ACTION_DOWN, 0);
            touch(roof, now, MotionEvent.ACTION_MOVE, 80);
            check(roof.getProgress() == 0, "A prévia não pode mover o teto em modo de leitura");
            touch(roof, now, MotionEvent.ACTION_UP, 80);
            check(!ui.bodyMoving("windows") && !ui.bodyMoving("sunroof") && !ui.bodyMoving("curtain"),
                    "Abertura sem autorização não pode indicar movimento");
            String temp = "car.hvac.driver_temperature", mode = "car.hvac.power_mode";
            ui.setSignal(temp, "21");
            ui.setSignal(mode, "0");
            ui.stageWrite(temp, "25");
            ui.write(mode, "1");
            check(!ui.awaiting(temp) && !ui.awaiting(mode) && "21".equals(ui.value(temp, ""))
                    && "0".equals(ui.value(mode, "")), "Ação recusada alterou a leitura da climatização");
            check(host.denied > 0 && host.commands.isEmpty() && host.animations.isEmpty(),
                    "A instalação paralela deve avisar sem enviar comandos nem simular confirmações");
            ui.setSignal(temp, "22");
            check("22".equals(ui.value(temp, "")), "A telemetria deve continuar disponível");
        } finally {
            ui.release();
        }
    }

    private static void checkRoofSession(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            NativePanels.Panel panel = ui.createPopup("status", null);
            panel.paint(true);
            panel.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(1080), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(ui.dp(660), View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, panel.getMeasuredWidth(), panel.getMeasuredHeight());
            for (boolean glass : new boolean[]{true, false}) {
                String key = glass ? NativePanelStatus.SUN : NativePanelStatus.SHADE;
                SeekBar slider = findRoofSlider(panel, glass ? "TETO SOLAR" : "CORTINA");
                ui.setSignal(key, "20");
                panel.paint(false);
                long now = SystemClock.uptimeMillis();
                touch(slider, now, MotionEvent.ACTION_DOWN, slider.getProgress());
                touch(slider, now, MotionEvent.ACTION_MOVE, 85);
                check(slider.getProgress() >= 80, "O gesto deve estar ativo na sessão antiga");
                ui.resetVehicleSession();
                ui.setSignal(key, "0");
                panel.paint(false);
                View preset = find(panel, glass ? "Ventilar" : "Metade");
                touch(slider, now, MotionEvent.ACTION_MOVE, 70);
                check(slider.getProgress() == 0, "O movimento antigo não pode alterar a nova leitura");
                touch(slider, now, MotionEvent.ACTION_UP, 60);
                check(slider.getProgress() == 0 && host.commands.isEmpty(),
                        "Soltar na nova sessão deve preservar o valor exibido sem enviar comandos");
                preset.performClick();
                check(host.commands.equals(Arrays.asList(glass ? "set_sunroof_level=25" : "set_curtain_level=50")),
                        "O atalho precisa executar a ação exibida após a reconexão");
                host.commands.clear();
            }
        } finally {
            ui.release();
        }
    }

    private static void checkPresetBeforeRepaint(Context context) {
        for (boolean glass : new boolean[]{true, false}) {
            Recorder host = new Recorder();
            NativePanels ui = new NativePanels(context, host);
            try {
                ui.setForeground(true);
                String key = glass ? NativePanelStatus.SUN : NativePanelStatus.SHADE;
                String label = glass ? "Ventilar" : "Metade";
                NativePanels.Panel panel = ui.createPopup("status", null);
                ui.setSignal(key, "0");
                panel.paint(true);
                View primary = find(panel, label);
                ui.setSignal(key, "20");
                primary.performClick();
                panel.paint(false);
                View alternate = find(panel, label);
                check(primary != alternate, "Os botões precisam trocar de função ao abrir");
                ui.setSignal(key, "0");
                alternate.performClick();
                check(host.commands.isEmpty() && host.animations.isEmpty(),
                        "O atalho mudou antes do clique e ainda não foi redesenhado");
                panel.paint(false);
                primary.performClick();
                check(host.commands.equals(Arrays.asList(glass ? "set_sunroof_level=25" : "set_curtain_level=50")),
                        "O botão atualizado deve enviar exatamente um pedido");
            } finally {
                ui.release();
            }
        }
    }

    private static void checkRoofReversal(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelStatus.SUN, "0");
            NativePanels.Panel panel = NativePanelStatus.vehicleOpenings(ui);
            int width = ui.dp(480), height = ui.dp(440);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, width, height);
            SeekBar roof = findRoofSlider(panel);
            check(roof != null && roof.getWidth() > 0, "Controle de teto sem layout");
            long now = SystemClock.uptimeMillis();
            touch(roof, now, MotionEvent.ACTION_DOWN, 0);
            touch(roof, now, MotionEvent.ACTION_UP, 0);
            check(host.commands.isEmpty() && host.animations.isEmpty(), "Tocar a posição atual não deve mover o teto");
            touch(roof, now, MotionEvent.ACTION_DOWN, 0);
            touch(roof, now, MotionEvent.ACTION_MOVE, 80);
            touch(roof, now, MotionEvent.ACTION_CANCEL, 80);
            check(roof.getProgress() == 0 && host.commands.isEmpty(), "Cancelar o gesto não deve enviar o alvo virtual");

            ui.setSignal(NativePanelStatus.SHADE, "0");
            panel.paint(false);
            for (boolean glass : new boolean[]{true, false}) {
                SeekBar slider = glass ? roof : findRoofSlider(panel, "CORTINA");
                String signal = glass ? NativePanelStatus.SUN : NativePanelStatus.SHADE;
                int actuator = glass ? NativeSceneState.ROOF : NativeSceneState.SHADE;
                touch(slider, now, MotionEvent.ACTION_DOWN, 0);
                touch(slider, now, MotionEvent.ACTION_MOVE, 80);
                ui.setSignal(signal, "20");
                panel.paint(false);
                check(slider.getProgress() >= 75, "A leitura não deve interromper a prévia");
                touch(slider, now, MotionEvent.ACTION_CANCEL, 80);
                int reported = glass ? 40 : 20;
                check(slider.getProgress() == reported && host.commands.isEmpty()
                                && (actuator + ":" + reported).equals(host.animations.get(host.animations.size() - 1)),
                        "Cancelar deve restaurar a leitura recebida durante o gesto no controle e na cena");
                ui.setSignal(signal, "0");
                panel.paint(false);
            }

            for (boolean pause : new boolean[]{false, true}) {
                touch(roof, now, MotionEvent.ACTION_DOWN, 0);
                touch(roof, now, MotionEvent.ACTION_MOVE, 80);
                check(roof.getProgress() >= 75, "O gesto precisa começar antes da interrupção");
                if (pause) {
                    ui.setForeground(false);
                    ui.setForeground(true);
                } else {
                    roof.onWindowFocusChanged(false);
                    roof.onWindowFocusChanged(true);
                }
                check(roof.getProgress() == 0, "A interrupção deve desfazer a prévia pendente");
                touch(roof, now, MotionEvent.ACTION_MOVE, 60);
                touch(roof, now, MotionEvent.ACTION_UP, 60);
                panel.paint(false);
                check(host.commands.isEmpty() && roof.getProgress() == 0,
                        "O fim de um gesto interrompido não pode enviar um novo comando");
            }

            touch(roof, now, MotionEvent.ACTION_DOWN, 0);
            touch(roof, now, MotionEvent.ACTION_MOVE, 80);
            touch(roof, now, MotionEvent.ACTION_UP, 80);
            int forward = roof.getProgress();
            check(forward >= 75 && host.commands.equals(Arrays.asList("set_sunroof_level=" + forward)),
                    "Soltar após arrastar deve enviar um pedido");
            touch(roof, now, MotionEvent.ACTION_DOWN, forward);
            touch(roof, now, MotionEvent.ACTION_MOVE, 10);
            ui.setSignal(NativePanelStatus.SUN, "20");
            panel.paint(false);
            touch(roof, now, MotionEvent.ACTION_CANCEL, 10);
            check(host.commands.size() == 1, "Cancelar uma reversão não deve repetir o comando");
            check(roof.getProgress() == forward, "Um eco de trânsito não deve deslocar o alvo exibido");
            touch(roof, now, MotionEvent.ACTION_DOWN, forward);
            touch(roof, now, MotionEvent.ACTION_MOVE, 40);
            touch(roof, now, MotionEvent.ACTION_UP, 40);
            int reversed = roof.getProgress();
            check(reversed <= 45 && host.commands.equals(Arrays.asList("set_sunroof_level=" + forward,
                    "set_sunroof_level=" + reversed)), "O teto em trânsito deve aceitar uma reversão");

            host.commands.clear();
            touch(roof, now, MotionEvent.ACTION_DOWN, reversed);
            touch(roof, now, MotionEvent.ACTION_MOVE, 85);
            check(roof.getProgress() >= 80, "O arrasto precisa estar ativo antes de ventilar");
            find(panel, "Ventilar").performClick();
            touch(roof, now, MotionEvent.ACTION_UP, 85);
            check(host.commands.equals(Arrays.asList("set_sunroof_level=25")),
                    "Soltar não pode substituir o preset de ventilação");
            ui.setSignal(NativePanelStatus.SHADE, "0");
            panel.paint(false);
            host.commands.clear();
            touch(roof, now, MotionEvent.ACTION_DOWN, 25);
            touch(roof, now, MotionEvent.ACTION_MOVE, 85);
            check(roof.getProgress() >= 80, "Novo arrasto após o preset");
            find(panel, "Teto e cortina · movendo…").performClick();
            touch(roof, now, MotionEvent.ACTION_UP, 85);
            check(host.commands.equals(Arrays.asList("close_sunroof=", "close_curtain=")),
                    "O coletivo deve substituir o arrasto sem envio adicional");
        } finally {
            ui.release();
        }
    }

    private static SeekBar findRoofSlider(View view) {
        return findRoofSlider(view, "TETO SOLAR");
    }

    private static SeekBar findRoofSlider(View view, String title) {
        if (view instanceof SeekBar && title.contentEquals(view.getContentDescription())) return (SeekBar) view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            SeekBar found = findRoofSlider(group.getChildAt(i), title);
            if (found != null) return found;
        }
        return null;
    }

    private static void touch(SeekBar seek, long start, int action, int percent) {
        float travel = seek.getWidth() - seek.getPaddingLeft() - seek.getPaddingRight();
        float x = seek.getPaddingLeft() + travel * percent / 100;
        MotionEvent event = MotionEvent.obtain(start, start, action, x, seek.getHeight() * .5f, 0);
        try { seek.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    private static void checkVehicleGates(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelStatus.WINDOWS, "{1,0,1,1}");
            ui.setSignal(NativePanelStatus.SUN, "200");
            NativePanels.Panel panel = NativePanelStatus.vehicleOpenings(ui);
            assertDisabled(panel, "Vidros · movendo…");
            assertDisabled(panel, "Teto e cortina · sem confirmação");
            check(host.commands.isEmpty(), "Sinais incompletos e movimento devem bloquear os coletivos");

            ui.setSignal(NativePanelStatus.WINDOWS, "{1,1,1,1}");
            panel.paint(false);
            find(panel, "Abrir vidros").performClick();
            panel.paint(false);
            assertDisabled(panel, "Vidros · movendo…");
            check(host.commands.equals(Arrays.asList("open_windows=")), "O coletivo deve enviar um único pedido");
            check(host.animations.equals(Arrays.asList("5:100", "6:100", "7:100", "8:100")),
                    "Os quatro vidros devem seguir pelo caminho de animação normal");
        } finally {
            ui.release();
        }
    }

    private static void checkStatusStrip(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setSignal(NativePanels.DEMO_KEY, "1");
            ViewGroup widget = (ViewGroup) ui.createWidget(new NativeDesktopStore.Widget(
                    "test-strip", "status", 0, 0, new NativeDesktopStore.Size(3, 1), null));
            for (int height : new int[]{216, 230}) {
                widget.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(828), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(ui.dp(height), View.MeasureSpec.EXACTLY));
                widget.layout(0, 0, widget.getMeasuredWidth(), widget.getMeasuredHeight());
                for (String label : new String[]{"Ventilar", "Metade"}) {
                    View target = find(widget, label);
                    android.graphics.Rect bounds = new android.graphics.Rect();
                    target.getDrawingRect(bounds);
                    widget.offsetDescendantRectToMyCoords(target, bounds);
                    check(bounds.height() >= ui.dp(40) && bounds.top >= 0 && bounds.bottom <= widget.getHeight(),
                            "Alvo recortado no Status 3×1: " + label);
                    // performClick bypasses clipping. Observe both events before the detached view posts its click.
                    ArrayList<Integer> received = new ArrayList<>();
                    target.setOnTouchListener((v, e) -> { received.add(e.getActionMasked()); return false; });
                    long now = SystemClock.uptimeMillis();
                    for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
                        MotionEvent event = MotionEvent.obtain(now, now, action, bounds.centerX(), bounds.centerY(), 0);
                        try { widget.dispatchTouchEvent(event); }
                        finally { event.recycle(); }
                    }
                    target.setOnTouchListener(null);
                    check(received.equals(Arrays.asList(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)),
                            "O toque não chegou ao controle " + label);
                }
            }
        } finally {
            ui.release();
        }
    }

    private static void checkWideWindows(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            NativePanels.Panel widget = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget(
                    "test-glass", "status", 0, 0, new NativeDesktopStore.Size(3, 2), null));
            View controls = widget.findViewWithTag("status-widget:windows");
            for (int width : new int[]{559, 560, 559, 650}) {
                int w = ui.dp(width) + widget.getPaddingLeft() + widget.getPaddingRight();
                int h = ui.dp(520);
                widget.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
                widget.layout(0, 0, w, h);
                check(controls != null && controls.getVisibility() == (width >= 560 ? View.VISIBLE : View.GONE),
                        "Os seis controles devem acompanhar a largura útil do widget");
            }
            assertDisabled(controls, "ABRIR TODAS");
            assertDisabled(controls, "FECHAR TODAS");
            assertDisabled(controls, "Dianteiro esq.\n—");
            check(host.commands.isEmpty(), "Vidro sem leitura não aceita ação");

            ui.setSignal(NativePanelStatus.WINDOWS, "{1,2,3,1}");
            widget.paint(false);
            find(controls, "Dianteiro esq.\nAbrir").performClick();
            find(controls, "Dianteiro dir.\nFechar").performClick();
            find(controls, "Traseiro esq.\nFechar").performClick();
            find(controls, "Traseiro dir.\nAbrir").performClick();
            widget.paint(false);
            assertDisabled(controls, "ABRIR TODAS");
            assertDisabled(controls, "FECHAR TODAS");
            check(host.commands.equals(Arrays.asList("toggle_window_fl=", "toggle_window_fr=",
                    "toggle_window_rl=", "toggle_window_rr=")), "Um comando sem valor por vidro");
            check(host.animations.equals(Arrays.asList("5:100", "6:0", "7:0", "8:100")),
                    "Vidro parcial deve fechar e vidro fechado deve abrir");
            ui.setSignal(NativePanelStatus.WINDOWS, "{2,1,1,2}");
            widget.paint(false);
            find(controls, "FECHAR TODAS").performClick();
            ui.setSignal(NativePanelStatus.WINDOWS, "{1,1,1,1}");
            widget.paint(false);
            find(controls, "ABRIR TODAS").performClick();
            check(host.commands.subList(4, host.commands.size()).equals(Arrays.asList("close_windows=", "open_windows=")),
                    "Cada coletivo explícito deve gerar um comando sem valor");
        } finally {
            ui.release();
        }
    }

    private static void checkDemo(Context context) {
        Recorder host = new Recorder();
        host.allowControl = false;
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setSignal(NativePanels.DEMO_KEY, "1");
            ui.setForeground(true);
            NativePanels.Panel panel = NativePanelStatus.vehicleOpenings(ui);
            find(panel, "Fechar vidros").performClick();
            find(panel, "Ventilar").performClick();
            find(panel, "Metade").performClick();
            panel.paint(false);
            for (String command : host.commands) {
                check(command.startsWith("car.basic."), "O DEMO só deve atualizar sinais virtuais");
            }
            check(host.commands.size() == 3, "Vidros, teto e cortina devem atualizar a simulação");
            check(host.animations.equals(Arrays.asList("9:25", "10:50")), "Os detentes devem mover a cena");
            find(panel, "25%");
            find(panel, "50%");
        } finally {
            ui.release();
        }
    }

    private static void assertDisabled(View root, String label) {
        View control = find(root, label);
        check(!control.isEnabled(), label + " deveria estar desativado");
        control.performClick();
    }

    private static View find(View root, String label) {
        View value = match(root, label);
        if (value == null) throw new AssertionError("Controle ausente: " + label);
        return value;
    }

    private static View match(View root, String label) {
        if (root instanceof TextView && label.contentEquals(((TextView) root).getText())) return root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View value = match(group.getChildAt(i), label);
            if (value != null) return value;
        }
        return null;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Recorder extends NativePanelTestHost {
        boolean allowControl = true;
        int denied;
        @Override public boolean requestVehicleControl() {
            if (!allowControl) denied++;
            return allowControl;
        }
        final ArrayList<String> commands = new ArrayList<>();
        final ArrayList<String> animations = new ArrayList<>();

        @Override public void onCommand(String key, String value) { commands.add(key + "=" + value); }
        @Override public void beginRoofGesture(int index) {
            check(index == NativeSceneState.ROOF || index == NativeSceneState.SHADE, "Atuador de teto inválido");
        }
        @Override public void onOpening(int index, int percent, boolean manual) { animations.add(index + ":" + percent); }
        @Override public void onAction(String action) {}
        @Override public void onCard(String type) {}
        @Override public String read(String key) { return ""; }
        @Override public void onGraphLayoutChanged() {}
        @Override public void onPanelChanged() {}
        @Override public String pref(String key, String fallback) { return fallback; }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
    }
}
