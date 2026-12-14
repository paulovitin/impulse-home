package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Rect;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Verifies the three-column layout and acts only on an off-screen simulated vehicle. */
public final class NativePanelStatusConsoleCheck {
    private NativePanelStatusConsoleCheck() {}

    static void verifyDemoClock(Instrumentation runner, NativeHome home) throws Exception {
        Recorder host = new Recorder();
        NativePanels[] isolated = new NativePanels[1];
        org.json.JSONObject card = new org.json.JSONObject().put("id", "status");
        org.json.JSONObject rail = new org.json.JSONObject().put("bottomCards", new org.json.JSONArray().put(card));
        try {
            runner.runOnMainSync(() -> {
                NativePanels ui = isolated[0] = new NativePanels(home.getContext(), host);
                ui.setSignal(NativePanels.DEMO_KEY, "1");
                ui.setForeground(true);
                ui.fillRail(rail);
            });
            require("closed,closed,closed,closed,closed".equals(card.optString("openingStates")),
                    "O exemplo começa com as portas fechadas");
            require(host.redraw.await(4, java.util.concurrent.TimeUnit.SECONDS), "A barra parada perdeu a fase de portas");
            runner.runOnMainSync(() -> isolated[0].fillRail(rail));
            require("open,closed,closed,closed,closed".equals(card.optString("openingStates")),
                    "A primeira fase deve representar a porta do motorista");
            runner.runOnMainSync(() -> isolated[0].setSignal(NativePanelStatus.DOORS, "{0,0,0,0,0,1}"));
            SystemClock.sleep(2700);
            runner.runOnMainSync(() -> isolated[0].fillRail(rail));
            require(isolated[0].demoDoorPhase()==1 && "closed,closed,closed,closed,open".equals(card.optString("openingStates")),
                    "Um vetor recebido deve substituir o exemplo e parar o relógio");
            require(host.signals.isEmpty(), "As fases visuais não podem provocar um comando");
        } finally {
            runner.runOnMainSync(() -> { if (isolated[0]!=null) isolated[0].release(); });
        }
    }

    static void verifyFeedTimeout(Instrumentation runner, NativeHome home) throws InterruptedException {
        Recorder host = new Recorder();
        NativePanels[] isolated = new NativePanels[1];
        long[] received = new long[1];
        try {
            runner.runOnMainSync(() -> {
                NativePanels ui = isolated[0] = new NativePanels(home.getContext(), host, () -> received[0]);
                long now = SystemClock.elapsedRealtime();
                received[0] = now - 19_700;
                ui.setSignal(NativePanelStatus.DOORS, "{0,0,0,0,0,0}");
                ui.setForeground(true);
                // A newer frame extends the existing deadline without re-posting it.
                received[0] = now - 19_300;
                ui.setSignal("car.basic.battery_voltage", "12.4");
            });
            require(host.redraw.await(3, java.util.concurrent.TimeUnit.SECONDS), "A barra não detectou a perda do sinal");
            runner.runOnMainSync(() -> {
                NativePanels ui = isolated[0];
                require(!ui.latchedLive(NativePanelStatus.DOORS), "A barra venceu antes do último sinal recebido");
                received[0] = SystemClock.elapsedRealtime();
                ui.setSignal("car.basic.battery_voltage", "12.4");
                require(ui.latchedLive(NativePanelStatus.DOORS), "A barra não retomou o estado das portas");
                ui.setSignal(NativePanelClimate.FAN, "3");
                ui.stageWrite(NativePanelClimate.FAN, "5");
                require(ui.awaiting(NativePanelClimate.FAN), "Faltou agendar a velocidade de ventilação");
                ui.resetVehicleSession();
                ui.setSignal("car.basic.battery_voltage", "12.5");
                require(!ui.awaiting(NativePanelClimate.FAN) && !ui.known(NativePanelClimate.FAN)
                        && !ui.latchedLive(NativePanelStatus.DOORS), "Dados antigos sobreviveram à troca do serviço");
            });
            SystemClock.sleep(410);
            runner.runOnMainSync(() -> require(host.signals.isEmpty(), "Comando reenviado após trocar o serviço"));
        } finally {
            runner.runOnMainSync(() -> { if (isolated[0] != null) isolated[0].release(); });
        }
    }

    public static void verify(Instrumentation runner, NativeHome home) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Runnable test = () -> {
            try {
                check(home.getContext());
                checkRoofPreviewDirection(home.getContext());
                checkOpeningPress(home.getContext());
                checkWindowButtons(home.getContext());
                checkTires(home.getContext());
                checkVehicleFeed(home.getContext());
            } catch (Throwable error) {
                failure.set(error);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) test.run();
        else runner.runOnMainSync(test);
        if (failure.get() != null) throw new AssertionError("Falha no painel Status do veículo", failure.get());
    }

    /** Both trees are detached. Their only command sink is the in-memory recorder. */
    private static void checkWindowButtons(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        String closed = "{1,1,1,1}", opened = "{2,2,2,2}";
        String key = NativePanelStatus.WINDOWS;
        try {
            ui.setSignal(NativePanels.DEMO_KEY, "0");
            ui.setForeground(true);
            ui.setSignal(key, closed);
            NativePanels.Panel console = ui.createPopup("status", null);
            NativePanels.Panel widget = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget(
                    "window-check", "status", 0, 0, new NativeDesktopStore.Size(2, 2), null));
            console.paint(true);
            widget.paint(true);
            View glass = console.findViewWithTag("status:windows");
            View open = text(glass, "ABRIR TODAS"), close = text(glass, "FECHAR TODAS");
            View quick = text(widget, "ABRIR\nVIDROS");
            View left = glass.findViewWithTag("status:glass:0");

            ui.setSignal(NativePanelStatus.DOORS, "{x,0,0,0,0,0}");
            ui.setSignal(key, "{1,x,1,1}");
            console.paint(false);
            View hatch = text(console, "Abrir porta-malas");
            left.performClick();
            hatch.performClick();
            require(!left.isEnabled() && !hatch.isEnabled() && host.requests == 0
                            && host.signals.isEmpty() && host.animations.isEmpty(),
                    "Vetor malformado não deve habilitar ações nem iniciar comandos");
            ui.setSignal(NativePanelStatus.DOORS, "{-1,0,0,0,0,0}");
            ui.setSignal(key, closed);
            console.paint(false);
            require(left.isEnabled() && hatch.isEnabled(), "Vetores válidos devem restaurar os controles");

            View heading = text(glass, "VIDROS");
            ui.setSignal(key, "{1,2,1}");
            console.paint(false);
            require(text(glass, "VIDROS · LEITURA PARCIAL") == heading && text(left, "INDISPONÍVEL") == left
                            && !left.isEnabled() && !open.isEnabled() && !open.isSelected(),
                    "Leitura incompleta não deve sugerir uma ação disponível");
            ui.setSignal(key, "{0,2,1,1}");
            console.paint(false);
            require(text(glass, "VIDROS · MOVENDO…") == heading && text(left, "MOVENDO…") == left
                            && !open.isSelected() && !open.isEnabled() && !close.isEnabled()
                            && glass.findViewWithTag("status:glass:1").isEnabled(),
                    "O movimento bloqueia os coletivos sem desativar os outros vidros");

            ui.setSignal(key, opened);
            console.paint(false);
            widget.paint(false);
            ui.setSignal(key, closed);
            left.performClick();
            quick.performClick();
            require(host.requests == 0 && host.signals.isEmpty() && host.animations.isEmpty(),
                    "Uma leitura antes da repintura não pode inverter o botão de fechar");
            long down = SystemClock.uptimeMillis();
            for (View control : new View[]{left, quick}) {
                ui.setSignal(key, opened);
                console.paint(false);
                widget.paint(false);
                control.layout(0, 0, ui.dp(150), ui.dp(80));
                event(control, down, MotionEvent.ACTION_DOWN, .5f);
                ui.setSignal(key, closed);
                console.paint(false);
                widget.paint(false);
                event(control, down, MotionEvent.ACTION_UP, .5f);
                require(!control.isPressed() && host.requests == 0,
                        "Mudar o sentido durante o toque deve cancelar a pressão");
                // These trees are detached. Deliver the click manually, after the
                // change that can precede View's posted click on a mounted tree.
                ui.setSignal(key, opened);
                console.paint(false);
                widget.paint(false);
                event(control, down, MotionEvent.ACTION_DOWN, .5f);
                event(control, down, MotionEvent.ACTION_UP, .5f);
                ui.setSignal(key, closed);
                console.paint(false);
                widget.paint(false);
                control.performClick();
                require(host.requests == 0 && host.signals.isEmpty() && host.animations.isEmpty(),
                        "A telemetria após soltar não pode inverter a ação agendada");
            }
            ui.setSignal(key, opened);
            console.paint(false);
            widget.paint(false);
            ui.resetVehicleSession();
            ui.setSignal(key, opened);
            close.performClick();
            left.performClick();
            quick.performClick();
            require(host.requests == 0 && host.signals.isEmpty() && host.animations.isEmpty(),
                    "A nova sessão precisa atualizar os controles antes de aceitar o toque");

            // A fresh report makes the buttons actionable, but does not grant control.
            host.registered = false;
            for (String report : Arrays.asList(closed, opened)) {
                ui.setSignal(key, report);
                console.paint(false);
                widget.paint(false);
                require(text(glass, "VIDROS") == heading && open.isSelected(),
                        "A leitura completa deve restaurar o título e o destaque");
                String action = report.equals(closed) ? "ABRIR" : "FECHAR";
                for (View button : new View[]{report.equals(closed) ? open : close, quick, left}) {
                    int before = host.requests;
                    press(button);
                    console.paint(false);
                    widget.paint(false);
                    require(host.requests == before + 1 && host.signals.isEmpty() && host.animations.isEmpty(),
                            "A recusa local não deve enviar um pedido nem animar o carro");
                    require(!ui.bodyMoving("windows") && report.equals(ui.value(key, ""))
                                    && button.isEnabled() && text(widget, action + "\nVIDROS") == quick
                                    && text(left, action) == left && left.isSelected() == report.equals(opened),
                            "A recusa alterou a posição, a ação ou o estado de movimento dos vidros");
                }
            }

            host.registered = true;
            // Open and close once from each surface. Ignore repeated taps until all corners agree.
            for (int i = 0; i < 4; i++) {
                boolean opening = i % 2 == 0;
                String before = opening ? closed : opened, after = opening ? opened : closed;
                ui.setSignal(key, before);
                console.paint(false);
                widget.paint(false);
                require(text(widget, (opening ? "ABRIR" : "FECHAR") + "\nVIDROS") == quick,
                        "O widget não refletiu a leitura dos vidros");
                View button = i < 2 ? (opening ? open : close) : quick;
                press(button);
                console.paint(false);
                widget.paint(false);
                require(before.equals(ui.value(key, "")) && ui.bodyMoving("windows") && left.isSelected() == !opening
                                && !open.isEnabled() && !close.isEnabled() && !quick.isEnabled()
                                && !open.isSelected() && text(glass, "VIDROS · MOVENDO…") == heading
                                && text(widget, "MOVENDO…\nVIDROS") == quick,
                        "O pedido coletivo deve aguardar confirmação sem substituir a leitura");
                ui.setSignal(key, opening ? "{2,2,2,1}" : "{1,1,1,2}");
                console.paint(false);
                widget.paint(false);
                require(ui.bodyMoving("rr") && !quick.isEnabled() && !open.isEnabled() && !close.isEnabled(),
                        "A confirmação parcial liberou os quatro vidros");
                // performClick bypasses View's enabled check, exercising the command guard as well.
                quick.performClick();
                open.performClick();
                close.performClick();
                require(host.signals.equals(Arrays.asList(opening ? "open_windows=" : "close_windows=")),
                        "Pedido coletivo ausente, duplicado ou invertido: " + host.signals);
                int target = opening ? 100 : 0;
                require(host.animations.equals(Arrays.asList("5:" + target, "6:" + target,
                                "7:" + target, "8:" + target)), "O coletivo deve animar somente os quatro vidros");
                ui.setSignal(key, after);
                require(!ui.bodyMoving("windows"), "A resposta completa não liberou o controle");
                host.signals.clear();
                host.animations.clear();
            }

            String[] corners = {"fl","fr","rl","rr"};
            String[] individual = {"{2,1,1,1}", "{1,2,1,1}", "{1,1,2,1}", "{1,1,1,2}"};
            for (int i = 0; i < corners.length; i++) {
                View tile = glass.findViewWithTag("status:glass:" + i);
                for (boolean opening : new boolean[]{true, false}) {
                    console.paint(false);
                    require(text(tile, opening ? "ABRIR" : "FECHAR") == tile, "Ação individual invertida");
                    press(tile);
                    require(host.signals.equals(Arrays.asList("toggle_window_" + corners[i] + "="))
                                    && host.animations.equals(Arrays.asList((5 + i) + ":" + (opening ? 100 : 0)))
                                    && ui.bodyMoving(corners[i]), "Vidro incorreto: " + corners[i]);
                    console.paint(false);
                    require(!tile.isEnabled() && tile.isSelected() == !opening,
                            "O vidro individual antecipou a posição antes da confirmação");
                    ui.setSignal(key, opening ? individual[i] : closed);
                    require(!ui.bodyMoving("windows"), "A confirmação individual não liberou o controle");
                    host.signals.clear();
                    host.animations.clear();
                }
            }

            host.registered = false;
            int requests = host.requests;
            ui.setSignal(NativePanels.DEMO_KEY, "1");
            console.paint(true);
            press(close);
            widget.paint(false);
            press(text(widget, "ABRIR\nVIDROS"));
            console.paint(false);
            press(left);
            widget.paint(false);
            press(text(widget, "FECHAR\nVIDROS"));
            console.paint(false);
            press(open);
            require(host.requests == requests && host.animations.isEmpty() && !ui.bodyMoving("windows")
                            && host.signals.equals(Arrays.asList(key + "=" + closed, key + "=" + opened,
                            key + "={1,2,2,2}", key + "=" + closed, key + "=" + opened)),
                    "O DEMO deve atualizar apenas os sinais simulados: " + host.signals);
        } finally {
            ui.release();
        }
    }

    private static void press(View button) {
        require(button != null && button.isEnabled() && button.performClick(), "Botão de vidro indisponível");
    }

    private static void checkVehicleFeed(Context context) {
        Recorder host = new Recorder();
        long now = SystemClock.elapsedRealtime();
        long[] received = {now - 130_000};
        NativePanels ui = new NativePanels(context,host,() -> received[0]);
        try {
            ui.setSignal(NativePanelStatus.DOORS, "32");
            NativePanelStatus.Snapshot mask = new NativePanelStatus.Snapshot(ui);
            require(mask.knownOpenings() == 5 && mask.trunkOpen() && mask.door(0) == 0 && !mask.hasTrunkReport(),
                    "A máscara deve indicar somente o porta-malas e não habilitar o comando");
            ui.setSignal(NativePanelStatus.DOORS, "{0,0,0,0,0,0}");
            require(new NativePanelStatus.Snapshot(ui).hasTrunkReport(), "O vetor deve informar o porta-malas");
            ui.setSignal(NativePanelStatus.WINDOWS, "{1,1,1,1}");
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal(NativePanelStatus.TIRES, "{2.4,29,2.4,30,2.3,31,2.3,31}");
            String voltage = "car.basic.battery_voltage";
            received[0] = now - 21_000;
            ui.setSignal(voltage, "12.4");
            received[0] = now;
            ui.setSignal("app.impulse.max_ac_on_unlock", "1");
            ui.setSignal("app.viewer.clock", "12:15");
            ui.setSignal("app.androidauto.session", "connected");
            NativePanelStatus.Snapshot state = new NativePanelStatus.Snapshot(ui);
            require(ui.busLive(now-1000) && !ui.busLive(now-999), "A janela do barramento deve durar vinte segundos");
            require(state.source(true).contains("DESATUALIZADO") && state.source(false).contains("DESATUALIZADO")
                    && "VIDROS · DADOS ANTIGOS".equals(state.windowHeading())
                    && !state.canControlWindows() && !ui.latchedLive(NativePanelClimate.POWER),
                    "Mensagens de aplicativos não podem manter o veículo ativo");
            ui.setSignal(voltage, "12.4");
            state = new NativePanelStatus.Snapshot(ui);
            require(state.source(true).contains("AO VIVO") && state.source(false).contains("AO VIVO")
                    && state.canControlWindows() && ui.latchedLive(NativePanelClimate.POWER)
                    && !ui.latchedLive(NativePanelStatus.SUN) && !ui.fresh(NativePanelStatus.TIRES),
                    "A tensão repetida deve manter só os estados conhecidos sem alterar a idade da leitura");
            require(host.signals.isEmpty(), "Revalidar leituras não pode comandar o veículo");
        } finally {
            ui.release();
        }
    }

    private static void checkTires(Context context) {
        NativePanels ui = new NativePanels(context, new Recorder());
        try {
            NativePanelStatus.Snapshot state = new NativePanelStatus.Snapshot(ui);
            require("Pressão indisponível".equals(state.tireSummary()) && state.warningCount() == 0,
                    "Ausência de TPMS deve indicar pressão indisponível");
            ui.setSignal(NativePanelStatus.TIRES, "{2.4,22,240,25}");
            ui.setSignal("car.basic.tirepress_warning", "{1}");
            state = new NativePanelStatus.Snapshot(ui);
            require("Pressão indisponível".equals(state.tireSummary()) && state.warningCount() == 0,
                    "Vetores truncados não devem inventar leituras nem um alerta dianteiro");

            ui.setSignal(NativePanelStatus.TIRES, "{35,22,240,25,2.17,31,0.5,-51}");
            ui.setSignal("car.basic.tirepress_warning", "{0,0,true,0}");
            state = new NativePanelStatus.Snapshot(ui);
            require(Math.abs(state.bar(0) - 2.413) < .001 && state.bar(1) == 2.4 && state.bar(2) == 2.17
                            && Double.isNaN(state.bar(3)) && Double.isNaN(state.celsius(3)),
                    "Normalize cada unidade e mantenha a roda com dados inválidos indisponível");
            require(state.warningCount() == 1 && "Traseiro esq. · verificar pressão".equals(state.tireSummary()),
                    "A flag deve alertar só para o pneu traseiro esquerdo, mesmo acima de 1,9 bar");

            checkCompactReadings(ui);
            ui.setSignal("car.basic.tirepress_warning", "{0,0,0,0}");
            ui.setSignal(NativePanelStatus.TIRES, "");
            ui.setSignal("car.ipk_light.tpms_warning", "1");
            state = new NativePanelStatus.Snapshot(ui);
            require(state.warningCount() == 0 && "Alerta TPMS · posição não informada".equals(state.tireSummary())
                            && "VEÍCULO · AO VIVO".equals(state.source(true)),
                    "A luz TPMS agregada deve aparecer mesmo sem as leituras de cada pneu");
            ui.setSignal("car.ipk_light.tpms_warning", "{0,1}");
            ui.setSignal("car.basic.tpms_warning", "{1,0}");
            state = new NativePanelStatus.Snapshot(ui);
            require(state.aggregateWarning() && state.warningCount()==0,
                    "Um alerta geral em vetor não identifica a roda");
            ui.setSignal("app.viewer.demo","1");
            state = new NativePanelStatus.Snapshot(ui);
            require(!state.tiresKnown() && state.aggregateWarning() && state.source(true).contains("AO VIVO"),
                    "Exemplos de pressão não podem acompanhar um alerta recebido");
        } finally {
            ui.release();
        }
    }

    private static void checkCompactReadings(NativePanels ui) {
        NativePanels.Panel panel = new NativePanels.Panel(ui, "status", false, 1, 1);
        NativePanelStatus.build(panel);
        panel.paint(true);
        View diagram = panel.findViewWithTag("status:diagram");
        require(diagram != null, "Diagrama compacto ausente");
        checkCompactSize(ui, panel, diagram, 270, 26, 8, 13);
        checkCompactSize(ui, panel, diagram, 180, 20, 7, 10);
    }

    private static void checkCompactSize(NativePanels ui, View panel, View diagram, int widthDp,
                                         int pressure, int unit, int temperature) {
        int width = ui.dp(widthDp), height = ui.dp(230);
        panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, width, height);
        require(diagram.getHeight() == height - 2 * ui.dp(14), "O Status 1×1 deve usar toda a altura útil");
        List<String> labels = new ArrayList<>();
        diagram.draw(new android.graphics.Canvas() {
            @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) {
                int size = "BAR".equals(text) ? unit : text.contains("°") ? temperature : pressure;
                if (!"—".equals(text)) require(paint.getTextSize() == ui.dp(size), "Tamanho incorreto para " + text);
                require(x >= -1 && x <= diagram.getWidth() + 1 && y > 0 && y < diagram.getHeight(),
                        "Leitura fora do widget " + text);
                labels.add(text);
            }
        });
        require(java.util.Collections.frequency(labels, "BAR") == 3 && labels.contains("31°C")
                        && java.util.Collections.frequency(labels, "—") == 2,
                "Só as três pressões válidas exibem unidade: " + labels);
    }

    private static void check(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            NativePanels.Panel panel = ui.createPopup("status", null);
            panel.paint(true);
            View windows = panel.findViewWithTag("status:windows");
            View roof = panel.findViewWithTag("status:roof");
            View vehicle = panel.findViewWithTag("status:vehicle");
            require(windows != null && roof != null && vehicle != null, "As três colunas devem existir");
            View allOpen = text(windows, "ABRIR TODAS"), allClosed = text(windows, "FECHAR TODAS");
            View left = panel.findViewWithTag("status:glass:0");
            require(!left.isEnabled() && !allOpen.isEnabled() && !allOpen.isSelected()
                            && text(windows, "VIDROS · SEM LEITURA") != null,
                    "Vidros sem leitura devem informar o motivo e ficar sem destaque");
            left.performClick();
            allOpen.performClick();
            require(host.signals.isEmpty(), "Controle sem estado confirmado enviou pedido");

            ui.setSignal("app.viewer.demo", "1");
            panel.paint(true);
            int width = ui.dp(828), height = ui.dp(468);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, width, height);
            require(bounds(panel, windows).right <= bounds(panel, roof).left
                            && bounds(panel, roof).right <= bounds(panel, vehicle).left,
                    "Controles de vidros, teto e veículo devem estar lado a lado");
            require("DEMO".contentEquals(panel.badge.getText()) && panel.badge.getContentDescription().toString().contains("SIMULADO"),
                    "A identificação do exemplo deve ficar no cabeçalho");
            View lowerWindow = panel.findViewWithTag("status:glass:2");
            require(bounds(panel, left).bottom <= bounds(panel, lowerWindow).top, "Os quatro vidros devem ficar em uma grade 2×2");
            require(allClosed.isEnabled() && allOpen.isEnabled() && allOpen.isSelected() && text(windows, "VIDROS") != null,
                    "Simulação dos vidros deve estar disponível");
            SeekBar sunroof = findSeek(roof, "TETO SOLAR"), shade = findSeek(roof, "CORTINA");
            require(sunroof.getProgress() == 46 && shade.getProgress() == 25 && host.signals.isEmpty(),
                    "O estado inicial do exemplo deve usar 46%/25% sem enviar comandos");
            dragAndCancel(sunroof);
            require(sunroof.getProgress() == 46 && host.signals.isEmpty(), "Arraste cancelado deve voltar ao estado original");
            allClosed.performClick();
            allOpen.performClick();
            require(host.signals.equals(Arrays.asList("car.basic.window_status={1,1,1,1}", "car.basic.window_status={2,2,2,2}")),
                    "Controles coletivos devem simular os quatro vidros, uma vez por toque");
            text(roof, "Ventilar").performClick();
            text(roof, "Metade").performClick();
            panel.paint(false);
            require(sunroof.getProgress() == 25 && shade.getProgress() == 50,
                    "Os detentes devem permanecer funcionais");
            require(host.signals.size() == 4 && host.signals.get(2).startsWith("car.basic.")
                    && host.signals.get(3).startsWith("car.basic."), "Comandos da simulação devem ficar no veículo virtual");

            View trunk = find(panel, "Abrir porta-malas", false);
            if (trunk == null) trunk = text(panel, "Fechar porta-malas");
            require(bounds(panel, trunk).bottom <= height - panel.getPaddingBottom(), "A abertura coletiva deve caber sem rolagem");
            for (String label : Arrays.asList("ABERTURAS", "CINTOS", "PNEUS", "bar", "kPa", "PSI", "°C", "°F")) text(vehicle, label);
        } finally {
            ui.release();
        }
    }

    private static void checkOpeningPress(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            String sun = NativePanelStatus.SUN, shade = NativePanelStatus.SHADE, doors = NativePanelStatus.DOORS;
            ui.setSignal(sun, "20");
            ui.setSignal(shade, "20");
            ui.setSignal(doors, "{0,0,0,0,0,1}");
            NativePanels.Panel panel = ui.createPopup("status", null);
            panel.paint(true);
            View group = text(panel, "Fechar teto e cortina"), hatch = text(panel, "Fechar porta-malas");
            ui.setSignal(sun, "0");
            ui.setSignal(shade, "0");
            ui.setSignal(doors, "{0,0,0,0,0,0}");
            // Click without touch, as with accessibility, before the next repaint.
            group.performClick();
            hatch.performClick();
            require(host.requests == 0 && host.signals.isEmpty() && host.animations.isEmpty(),
                    "A leitura não pode converter Fechar em Abrir antes da repintura");

            panel.paint(false);
            View vent = text(panel, "Ventilar"), half = text(panel, "Metade");
            for (View control : new View[]{vent, half, group, hatch}) {
                long down = SystemClock.uptimeMillis();
                control.layout(0, 0, ui.dp(150), ui.dp(80));
                event(control, down, MotionEvent.ACTION_DOWN, .5f);
                event(control, down, MotionEvent.ACTION_UP, .5f);
                ui.setSignal(sun, "20");
                ui.setSignal(shade, "20");
                ui.setSignal(doors, "{0,0,0,0,0,1}");
                panel.paint(false);
                control.performClick();
                require(host.requests == 0 && host.signals.isEmpty() && host.animations.isEmpty(),
                        "Uma ação substituída após soltar não deve trocar o alvo do comando");
                ui.setSignal(sun, "0");
                ui.setSignal(shade, "0");
                ui.setSignal(doors, "{0,0,0,0,0,0}");
                panel.paint(false);
            }

            ui.setSignal(sun, "20");
            ui.setSignal(doors, "{0,0,0,0,0,1}");
            panel.paint(false);
            ui.setSignal(sun, "30");
            ui.setSignal(doors, "{1,0,0,0,0,1}");
            group.performClick();
            hatch.performClick();
            group.performClick();
            hatch.performClick();
            require(host.signals.equals(Arrays.asList("close_curtain=", "close_sunroof=", "toggle_trunk=")),
                    "Ações ainda válidas devem executar uma vez sem inverter antes da próxima pintura");
            panel.paint(false);
            group.performClick();
            require(host.signals.equals(Arrays.asList("close_curtain=", "close_sunroof=", "toggle_trunk=",
                            "open_curtain=", "open_sunroof=")), "A reversão exibida deve permanecer disponível");
        } finally {
            ui.release();
        }
    }

    private static void checkRoofPreviewDirection(Context context) {
        Recorder host = new Recorder();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelStatus.SUN, "0");
            ui.setSignal(NativePanelStatus.SHADE, "0");
            NativePanels.Panel panel = ui.createPopup("status", null);
            panel.paint(true);
            int width = ui.dp(828), height = ui.dp(468);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, width, height);
            View roof = panel.findViewWithTag("status:roof");
            SeekBar shade = findSeek(roof, "CORTINA");
            View primary = text(roof, "Metade");
            long now = SystemClock.uptimeMillis();
            event(shade, now, MotionEvent.ACTION_DOWN, 0);
            event(shade, now, MotionEvent.ACTION_MOVE, .75f);
            panel.paint(false);
            require("Fechar".contentEquals(((TextView) primary).getText()),
                    "O botão deve acompanhar o sentido da prévia da cortina");
            text(panel, "Fechar teto e cortina").performClick();
            event(shade, now, MotionEvent.ACTION_UP, .75f);
            require(host.signals.equals(Arrays.asList("close_curtain=", "close_sunroof=")),
                    "O coletivo deve fechar e cancelar o envio posterior da prévia");
            panel.paint(false);
            text(panel, "Teto e cortina · movendo…").performClick();
            require(host.signals.equals(Arrays.asList("close_curtain=", "close_sunroof=",
                    "open_curtain=", "open_sunroof=")), "Reverter mantém a ordem cortina e teto");
        } finally {
            ui.release();
        }
    }

    private static void dragAndCancel(SeekBar slider) {
        long time = SystemClock.uptimeMillis();
        event(slider, time, MotionEvent.ACTION_DOWN, .45f);
        event(slider, time, MotionEvent.ACTION_MOVE, .75f);
        require(slider.getProgress() > 46, "O slider deve atualizar durante o arraste");
        event(slider, time, MotionEvent.ACTION_CANCEL, .75f);
    }

    private static void event(View slider, long time, int action, float fraction) {
        MotionEvent event = MotionEvent.obtain(time, time, action, slider.getWidth() * fraction, slider.getHeight() / 2f, 0);
        try { slider.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    private static Rect bounds(ViewGroup parent, View child) {
        Rect rect = new Rect();
        child.getDrawingRect(rect);
        parent.offsetDescendantRectToMyCoords(child, rect);
        return rect;
    }

    private static View text(View root, String label) {
        View view = find(root, label, false);
        require(view != null, "Controle ausente: " + label);
        return view;
    }

    private static SeekBar findSeek(View root, String label) {
        View view = find(root, label, true);
        require(view instanceof SeekBar, "Controle ausente: " + label);
        return (SeekBar) view;
    }

    private static View find(View view, String label, boolean seek) {
        if (seek && view instanceof SeekBar && label.contentEquals(view.getContentDescription())) return view;
        if (!seek && view instanceof TextView && label.contentEquals(((TextView) view).getText())) return view;
        if (!(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View result = find(group.getChildAt(i), label, seek);
            if (result != null) return result;
        }
        return null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class Recorder extends NativePanelTestHost {
        final java.util.concurrent.CountDownLatch redraw = new java.util.concurrent.CountDownLatch(1);
        @Override public boolean canPrompt() { return false; }
        @Override public String pref(String key, String fallback) {
            // The first-run price book write also redraws the rail after 1.5 s.
            // Only the vehicle feed may trigger the expiry check's latch.
            return "h6_energy_prices".equals(key) ? "{\"since\":1,\"ask\":false}" : fallback;
        }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
        @Override public void put(String key, Object value) {}
        final List<String> signals = new ArrayList<>();
        final List<String> animations = new ArrayList<>();
        boolean registered = true;
        int requests;
        @Override public boolean requestVehicleControl() { requests++; return registered; }
        @Override public void onCommand(String key, String value) { signals.add(key + "=" + value); }
        @Override public void onAction(String action) {}
        @Override public void beginRoofGesture(int index) {
            require(index == NativeSceneState.ROOF || index == NativeSceneState.SHADE, "Atuador de teto inválido");
        }
        @Override public void onOpening(int index, int percent, boolean manual) {
            animations.add(index + ":" + percent);
        }
        @Override public void onCard(String type) {}
        @Override public void onGraphLayoutChanged() {}
        @Override public void onPanelChanged() { redraw.countDown(); }
        @Override public String read(String key) { return ""; }
    }
}
