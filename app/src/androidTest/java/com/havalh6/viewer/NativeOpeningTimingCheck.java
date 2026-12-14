package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Context;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

final class NativeOpeningTimingCheck {
    static void verify(Instrumentation runner, NativeHome home) throws Exception {
        check(Looper.myLooper() != Looper.getMainLooper(), "O teste precisa rodar fora da thread da interface");
        Fixture[] fixture = new Fixture[2];
        try {
            onMain(runner, () -> {
                fixture[0] = new Fixture(home.getContext());
                fixture[1] = new Fixture(home.getContext());
                fixture[1].beginUnconfirmedRoof();
                fixture[0].begin();
            });
            Fixture car = fixture[0];
            waitUntil(car.trunkStarted + 850);
            onMain(runner, car::reportMidTravel);
            waitUntil(car.windowsStarted + 3750);
            onMain(runner, car::checkAfterWindows);
            waitUntil(car.trunkStarted + 6550);
            onMain(runner, car::checkAfterTrunk);
            onMain(runner, fixture[1]::checkUnconfirmedRoof);
        } finally {
            onMain(runner, () -> {
                for (Fixture f : fixture) if (f != null) f.ui.release();
            });
        }
    }

    private static final class Fixture extends NativePanelTestHost {
        final NativePanels ui;
        final NativeSceneState scene = new NativeSceneState();
        final ArrayList<String> commands = new ArrayList<>();
        final NativePanels.Panel collective;
        final NativePanels.Panel hatch;
        long windowsStarted;
        long trunkStarted;

        Fixture(Context context) {
            ui = new NativePanels(context, this);
            ui.setForeground(true);
            report(NativePanelStatus.DOORS, "{0,0,0,0,0,1}");
            report(NativePanelStatus.WINDOWS, "{1,1,1,1}");
            report(NativePanelStatus.SUN, "0");
            report(NativePanelStatus.SHADE, "0");
            scene.tick(6);
            collective = NativePanelStatus.vehicleOpenings(ui);
            hatch = ui.createPopup("hotspotTrunk", null);
        }

        void begin() {
            hatch.paint(true);
            find(collective, "Abrir teto e cortina").performClick();
            scene.tick(.15f);
            float sunroof = scene.opening[NativeSceneState.ROOF];
            float curtain = scene.opening[NativeSceneState.SHADE];
            check(sunroof > 0 && curtain > 0, "Teto e cortina não iniciaram a abertura");
            collective.paint(true);
            View reverse = find(collective, "Teto e cortina · movendo…");
            check(reverse.isEnabled(), "O coletivo deve aceitar a inversão em movimento");
            reverse.performClick();
            check(scene.opening[NativeSceneState.ROOF] == sunroof && scene.opening[NativeSceneState.SHADE] == curtain,
                    "Inverter o teto deve preservar o ponto atual da animação");
            scene.tick(.2f);
            check(scene.opening[NativeSceneState.ROOF] == 0 && scene.opening[NativeSceneState.SHADE] == 0,
                    "A segunda ação deveria fechar teto e cortina mesmo antes da confirmação");
            find(collective, "Abrir vidros").performClick();
            find(hatch, "Fechar porta-malas").performClick();
            check(commands.equals(Arrays.asList("open_sunroof", "open_curtain", "close_sunroof",
                    "close_curtain", "open_windows", "toggle_trunk")), "Pedidos inesperados " + commands);
        }

        void reportMidTravel() {
            report(NativePanelStatus.SUN, "50");
            report(NativePanelStatus.SHADE, "45");
            report(NativePanelStatus.WINDOWS, "{2,3,1,1}");
            report(NativePanelStatus.DOORS, "{0,0,0,0,0,4}");
            scene.applyExpiredOpeningEchoes(SystemClock.elapsedRealtimeNanos());
            check(!ui.bodyMoving("fl") && ui.bodyMoving("fr") && ui.bodyMoving("windows"),
                    "O endpoint confirmado deve liberar só o vidro correspondente");
            check(scene.target[NativeSceneState.WINDOWS + 1] == 1,
                    "O vidro deve ignorar a posição intermediária durante o pedido");
            check(scene.target[NativeSceneState.ROOF] == 0 && scene.target[NativeSceneState.SHADE] == 0,
                    "A telemetria atrasada não deve reabrir teto ou cortina");
            collective.paint(true);
            check(!find(collective, "Vidros · movendo…").isEnabled(), "O coletivo ainda deve aguardar os outros vidros");
        }

        void checkAfterWindows() {
            scene.applyExpiredOpeningEchoes(SystemClock.elapsedRealtimeNanos());
            collective.paint(true);
            hatch.paint(true);
            check(find(collective, "Fechar vidros").isEnabled(), "Os vidros devem liberar o controle ao expirar");
            check(scene.target[NativeSceneState.WINDOWS + 1] == .45f,
                    "Após o prazo, o vidro deve seguir a última posição recebida");
            check(!find(hatch, "Porta-malas · movendo…").isEnabled() && scene.target[NativeSceneState.TRUNK] == 0,
                    "O porta-malas não deve liberar o controle no prazo dos vidros");
        }

        void checkAfterTrunk() {
            scene.applyExpiredOpeningEchoes(SystemClock.elapsedRealtimeNanos());
            hatch.paint(true);
            check(find(hatch, "Fechar porta-malas").isEnabled() && scene.target[NativeSceneState.TRUNK] == 1,
                    "Ao expirar sem confirmação de fechamento, o porta-malas deve voltar ao estado recebido");
            check(commands.size() == 6, "Telemetria ou expiração enviou um comando adicional");
        }

        void beginUnconfirmedRoof() {
            NativePanels.Panel roof = ui.createPopup("hotspotRoof", null);
            roof.paint(true);
            find(roof, "Ventilar").performClick();
            find(roof, "Metade").performClick();
            check(commands.equals(Arrays.asList("set_sunroof_level", "set_curtain_level")),
                    "Os dois atalhos devem gerar um comando cada");
            // Only the shade responded. Its repeated zero is still a vehicle reading.
            report(NativePanelStatus.SHADE, "0");
        }

        void checkUnconfirmedRoof() {
            scene.applyExpiredOpeningEchoes(SystemClock.elapsedRealtimeNanos());
            check(!ui.bodyMoving("sunroof") && !ui.bodyMoving("curtain"),
                    "O fim do prazo deve encerrar o indicador de movimento");
            check(ui.bodyTarget("sunroof") == 25 && ui.bodyTarget("curtain") == -1
                            && scene.target[NativeSceneState.ROOF] == .25f
                            && scene.target[NativeSceneState.SHADE] == 0,
                    "O painel e a cena devem distinguir ausência de resposta de recusa");
            check("0".equals(ui.read(NativePanelStatus.SUN)), "O alvo visual substituiu o sinal do carro");
            NativePanels.Panel roof = ui.createPopup("hotspotRoof", null);
            roof.paint(true);
            find(roof, "SEM CONFIRMAÇÃO");
            collective.paint(true);
            find(collective, "Fechar teto e cortina").performClick();
            check(commands.equals(Arrays.asList("set_sunroof_level", "set_curtain_level",
                            "close_sunroof", "close_curtain")),
                    "Uma abertura sem confirmação deve permitir fechar sem repetir o pedido anterior");
        }

        private void report(String key, String value) {
            ui.setSignal(key, value);
            scene.signal(key, value, SystemClock.elapsedRealtimeNanos());
        }

        @Override public void onCommand(String command, String value) { commands.add(command); }
        @Override public void beginRoofGesture(int panel) { scene.beginRoofGesture(panel); }
        @Override public void onOpening(int panel, int percent, boolean manual) {
            if (panel >= NativeSceneState.WINDOWS && panel < NativeSceneState.ROOF) {
                windowsStarted = SystemClock.elapsedRealtime();
            }
            if (panel == NativeSceneState.TRUNK) trunkStarted = SystemClock.elapsedRealtime();
            scene.setOpeningCommand(panel, percent / 100f, manual, SystemClock.elapsedRealtimeNanos());
        }
        @Override public void onAction(String action) {}
        @Override public void onPanelChanged() {}
        @Override public void put(String key, Object value) {}
        @Override public boolean canPrompt() { return false; }
        @Override public void onCard(String type) {}
        @Override public void onGraphLayoutChanged() {}
        @Override public String read(String key) { return ""; }
        @Override public String pref(String key, String fallback) { return fallback; }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
    }

    private static void onMain(Instrumentation runner, Runnable operation) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runner.runOnMainSync(() -> {
            try {
                operation.run();
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        if (failure.get() != null) throw new AssertionError("Falha no teste de tempo das aberturas", failure.get());
    }

    private static void waitUntil(long elapsedMillis) {
        long remaining = elapsedMillis - SystemClock.elapsedRealtime();
        if (remaining > 0) SystemClock.sleep(remaining);
    }

    private static View find(View root, String label) {
        View match = match(root, label);
        if (match == null) throw new AssertionError("Controle ausente " + label);
        return match;
    }

    private static View match(View root, String label) {
        if (root instanceof TextView && label.contentEquals(((TextView) root).getText())) return root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup children = (ViewGroup) root;
        for (int i = 0; i < children.getChildCount(); i++) {
            View result = match(children.getChildAt(i), label);
            if (result != null) return result;
        }
        return null;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
