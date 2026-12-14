package com.havalh6.viewer;

import android.content.Context;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Run on the UI thread with a local host and synthetic vehicle frames only. */
final class NativePanelDrivingCheck {
    private NativePanelDrivingCheck() {}

    static void verify(Context context) {
        Recorder host = new Recorder();
        long[] received = {SystemClock.elapsedRealtime() - 130_000};
        NativePanels ui = new NativePanels(context, host, () -> received[0]);
        try {
            ui.setSignal(NativePanels.READY, "1");
            ui.setSignal(NativePanelDriving.DRIVE, "0");
            NativePanels.Panel popup = ui.createPopup("driving", null);
            popup.paint(true);
            View eco = labelParent(popup, "Eco");
            require(eco != null, "Controle Eco ausente");
            require(!eco.isEnabled(), "PRONTO antigo habilitou o painel com o barramento inativo");

            received[0] = SystemClock.elapsedRealtime();
            ui.setSignal("car.basic.battery_voltage", "12.4");
            popup.paint(true);
            require(eco.isEnabled(), "PRONTO retido perdeu validade com o barramento ativo");
            ui.handleDockCommand("cycleDriveMode");
            require(host.signals.equals(Arrays.asList(NativePanelDriving.DRIVE + "=1")), "Atalho de condução bloqueado");
            host.signals.clear();

            // Age the last vehicle frame without repainting the enabled tile.
            received[0] = SystemClock.elapsedRealtime() - 21_000;
            ui.setSignal("car.basic.battery_voltage", "12.4");
            ui.setSignal("app.viewer.clock", "12:10");
            eco.performClick();
            for (String action : Arrays.asList("cycleDriveMode", "cyclePowerMode", "cycleRegenMode")) {
                require(ui.handleDockCommand(action), "Atalho não reconhecido");
            }
            require(host.signals.isEmpty(), "Comando com o barramento vencido");
            require(NativePanelDriving.source(ui).startsWith("DESATUALIZADO"), "Pendência ocultou a perda de sinal");

            ui.resetVehicleSession();
            received[0] = SystemClock.elapsedRealtime();
            ui.setSignal("car.basic.battery_voltage", "12.5");
            ui.handleDockCommand("cycleDriveMode");
            popup.paint(true);
            require(!eco.isEnabled() && host.signals.isEmpty(), "A nova sessão herdou PRONTO");
            for (String raw : Arrays.asList("0", "-1", "false", "2", "invalid", "{0,1}")) {
                ui.setSignal(NativePanels.READY, raw);
                ui.handleDockCommand("cycleRegenMode");
                popup.paint(true);
                require(!eco.isEnabled() && host.signals.isEmpty(), "PRONTO inválido habilitou comandos: " + raw);
                require(NativePanelDriving.source(ui).startsWith("INDISPONÍVEL"), "Fonte incorreta para " + raw);
            }
            ui.setSignal(NativePanels.READY, "true");
            popup.paint(true);
            require(eco.isEnabled(), "PRONTO booleano não habilitou o painel");
            NativePanels.Panel widget = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget(
                    "w-driving", "driving", 0, 0, NativeDesktopStore.SQUARE, null));
            widget.paint(true);
            View ev = labelParent(widget, "EV");
            require(ev != null && ev.isEnabled(), "EV ausente no widget de condução");
            View oldPedal = labelParent(popup, "PEDAL ÚNICO");
            require(oldPedal != null && oldPedal.isEnabled(), "Pedal único ausente na sessão inicial");
            ui.resetVehicleSession();
            ui.setSignal(NativePanels.READY, "1");
            eco.performClick();
            ev.performClick();
            oldPedal.performClick();
            require(host.signals.isEmpty(), "O comando atravessou a troca de sessão " + host.signals);
            popup.paint(true);
            widget.paint(true);
            require(ev.performClick() && host.signals.equals(Arrays.asList(NativePanelDriving.POWER + "=3")),
                    "O widget não reativou após a reconexão " + host.signals);
            ui.setSignal(NativePanelDriving.POWER, "3");
            host.signals.clear();

            // Invalidate READY after paint. All three surfaces must recheck the current signal.
            ui.setSignal(NativePanels.READY, "{TRUE,0}");
            eco.performClick();
            ev.performClick();
            ui.handleDockCommand("cycleRegenMode");
            require(host.signals.isEmpty(), "PRONTO inválido permitiu comandos " + host.signals);
            ui.setSignal(NativePanels.READY, "{1,0}");
            popup.paint(true);
            eco.performClick();
            require(host.signals.equals(Arrays.asList(NativePanelDriving.DRIVE + "=2")), "PRONTO novo não reativou o painel");
            host.signals.clear();
            ui.setSignal(NativePanelDriving.DRIVE, "2");
            checkChoices(ui, popup, host, "MODO DE CONDUÇÃO", "car.drive_setting.drive_mode",
                    "Normal=0", "Esportivo=1", "Eco=2", "Neve=3", "Areia=4", "Lama=5", "AWD=11");
            checkChoices(ui, popup, host, "MODO DE ENERGIA", "car.ev_setting.power_model_config",
                    "HEV=0", "EVP=1", "EV=3");
            checkChoices(ui, popup, host, "RECUPERAÇÃO DE ENERGIA", "car.ev_setting.energy_recovery_level",
                    "Baixo=2", "Normal=0", "Alto=1");
            checkChoices(ui, popup, host, "ASSISTÊNCIA DA DIREÇÃO", "car.drive_setting.steering_wheel_assist_mode",
                    "Conforto=2", "Normal=0", "Esportivo=1");

            NativeDesktopStore.Card drive = railCard(ui, "driveMode", "cycleDriveMode", "");
            NativeDesktopStore.Card energy = railCard(ui, "powerMode", "cyclePowerMode", "");
            NativeDesktopStore.Card regen = railCard(ui, "regen", "cycleRegenMode", "openDrivingOnePedal");
            ui.setSignal(NativePanelDriving.DRIVE, "0");
            ui.handleDockCommand(drive.iconAction);
            ui.setSignal(NativePanelDriving.DRIVE, "0.0");
            require(ui.awaiting(NativePanelDriving.DRIVE), "Uma repetição cancelou o pedido de Esportivo");
            ui.setSignal(NativePanelDriving.DRIVE, "3");
            widget.paint(false);
            popup.paint(false);
            require(!ui.awaiting(NativePanelDriving.DRIVE) && labelParent(widget, "Neve").isSelected()
                            && labelParent(popup, "Neve").isSelected() && railHint(ui, drive.id).startsWith("Clique"),
                    "A seleção de Neve no veículo deve substituir o pedido de Esportivo");
            ui.handleDockCommand(drive.iconAction);
            require(host.signals.equals(Arrays.asList(NativePanelDriving.DRIVE + "=1", NativePanelDriving.DRIVE + "=0")),
                    "O atalho deve voltar de Neve para Normal: " + host.signals);
            ui.handleDockCommand(drive.iconAction);
            ui.setSignal(NativePanelDriving.DRIVE, "0");
            require(ui.awaiting(NativePanelDriving.DRIVE), "O eco de Normal apagou o novo pedido de Esportivo");
            ui.setSignal(NativePanelDriving.DRIVE, "1");
            host.signals.clear();
            for (String terrain : Arrays.asList("3", "4", "5", "11")) {
                ui.setSignal(NativePanelDriving.DRIVE, terrain);
                checkCycle(ui, host, drive, NativePanelDriving.DRIVE, "0", "1", "2", "0");
            }
            checkCycle(ui, host, energy, NativePanelDriving.POWER, "0", "1", "3");
            checkCycle(ui, host, regen, NativePanelDriving.REGEN, "2", "0", "1");

            String esp = "car.drive_setting.esp_enable";
            ui.setSignal(esp, "1");
            popup.paint(false);
            View stability = labelParent(popup, "ESP");
            require(stability != null && stability.performClick() && stability.performClick(),
                    "Falha na reversão rápida do ESP");
            ui.setSignal(esp, "0");
            require(ui.awaiting(esp), "A confirmação atrasada cancelou a reversão do ESP");
            ui.setSignal(esp, "1");
            require(!ui.awaiting(esp) && host.signals.equals(Arrays.asList(esp + "=0", esp + "=1")),
                    "Confirmação do ESP incorreta " + host.signals);
            host.signals.clear();

            stability.setPressed(true);
            ui.setSignal(esp, "false");
            stability.setPressed(false);
            require(stability.performClick() && host.signals.equals(Arrays.asList(esp + "=1")),
                    "O toque ignorou o novo estado do ESP");
            ui.setSignal(esp, "false");
            require(ui.awaiting(esp), "O eco divergente confirmou o ESP");
            ui.setSignal(esp, "true");
            require(!ui.awaiting(esp), "O eco booleano não confirmou o ESP");
            host.signals.clear();

            String pedal = "car.ev.setting.pedal_control_enable";
            ui.setSignal(pedal, "0");
            popup.paint(false);
            View button = labelParent(popup, "PEDAL ÚNICO");
            require(button != null && button.performClick(), "Pedal único ausente");
            ui.setSignal(pedal, "1");
            ui.setSignal("car.ev_setting.energy_recovery_level", "0");
            popup.paint(false);
            android.graphics.drawable.Drawable confirmed = button.getBackground();
            require(button.performClick(), "Falha ao desligar pedal único");
            popup.paint(false);
            require(button.isSelected() && button.getBackground() != confirmed
                            && button.getContentDescription().toString().contains("aguardando"),
                    "O pedido para desligar deve aparecer sem antecipar a confirmação");
            require(host.signals.equals(Arrays.asList(pedal + "=1", pedal + "=0",
                    "car.ev_setting.energy_recovery_level=1")), "Recuperação anterior não restaurada " + host.signals);

            host.signals.clear();
            ui.setSignal(pedal, "0");
            ui.setSignal(NativePanelDriving.REGEN, "1");
            popup.paint(false);
            require(button.performClick(), "Não ativou o pedal para testar o atalho");
            ui.handleDockCommand(regen.iconAction);
            require(ui.awaiting(pedal) && host.signals.equals(Arrays.asList(pedal + "=1")),
                    "O atalho alterou a recuperação antes de confirmar o pedal");
            ui.setSignal(pedal, "1");
            ui.setSignal(NativePanelDriving.REGEN, "0");
            host.signals.clear();
            ui.handleDockCommand(regen.iconAction);
            ui.handleDockCommand(regen.iconAction);
            require(host.signals.equals(Arrays.asList(pedal + "=0", NativePanelDriving.REGEN + "=1")),
                    "O atalho deve desligar o pedal e restaurar o nível uma única vez " + host.signals);
            host.signals.clear();
            ui.setSignal(pedal, "0");
            ui.setSignal(NativePanelDriving.REGEN, "1");
            checkCycle(ui, host, regen, NativePanelDriving.REGEN, "2");

            // Low -> Normal -> One Pedal before the Normal echo. The car reports High in One Pedal.
            ui.handleDockCommand(regen.iconAction);
            require(ui.awaiting(NativePanelDriving.REGEN) && button.performClick(), "Falha na troca rápida");
            ui.setSignal(NativePanelDriving.REGEN, "0.0");
            ui.setSignal(pedal, "1");
            ui.setSignal(NativePanelDriving.REGEN, "1");
            ui.handleDockCommand(regen.iconAction);
            require(host.signals.equals(Arrays.asList(NativePanelDriving.REGEN + "=0", pedal + "=1",
                    pedal + "=0", NativePanelDriving.REGEN + "=0")),
                    "O pedal perdeu a última escolha antes da confirmação " + host.signals);

            // The pedal echo arrives first and the requested recovery level never echoes.
            host.signals.clear();
            ui.setSignal(pedal, "0");
            ui.setSignal(NativePanelDriving.REGEN, "0");
            ui.handleDockCommand(regen.iconAction);
            require(button.performClick(), "Não ativou o pedal com recuperação pendente");
            ui.setSignal(pedal, "0");
            require("1".equals(ui.regenBeforeOnePedal), "Um eco antigo apagou o nível selecionado");
            ui.setSignal(pedal, "1");
            ui.setSignal(NativePanelDriving.REGEN, "2");
            ui.handleDockCommand(regen.iconAction);
            ui.handleDockCommand(regen.iconAction);
            require(host.signals.equals(Arrays.asList(NativePanelDriving.REGEN + "=1", pedal + "=1",
                    pedal + "=0", NativePanelDriving.REGEN + "=1")),
                    "A seleção pendente suprimiu a restauração após desligar o pedal " + host.signals);
            ui.setSignal(pedal, "1");
            require("1".equals(ui.regenBeforeOnePedal), "O desligamento sem confirmação perdeu o nível da próxima tentativa");

            host.signals.clear();
            ui.setSignal(NativePanelDriving.REGEN, "1");
            ui.setSignal(pedal, "false");
            require(ui.regenBeforeOnePedal.isEmpty(), "A confirmação manteve o nível de uma sessão encerrada");
            ui.handleDockCommand(regen.iconAction);
            require(host.signals.equals(Arrays.asList(NativePanelDriving.REGEN + "=2")),
                    "A confirmação booleana deixou a recuperação bloqueada " + host.signals);
        } finally {
            ui.release();
        }
    }

    private static NativeDesktopStore.Card railCard(NativePanels ui, String id, String icon, String hold) {
        NativeDesktopStore.Card card = NativeDesktopStore.CARDS.get(id);
        require(card != null && "openDriving".equals(card.action) && icon.equals(card.iconAction)
                && hold.equals(card.longAction), "Ações incorretas no rodapé " + id);
        require(!ui.handleDockCommand(card.action) && (hold.isEmpty() || !ui.handleDockCommand(hold)),
                "Abrir o painel não deve alternar o modo " + id);
        return card;
    }

    private static String railHint(NativePanels ui, String id) {
        try {
            org.json.JSONObject card = new org.json.JSONObject().put("id", id);
            ui.fillRail(new org.json.JSONObject().put("bottomCards", new org.json.JSONArray().put(card)));
            return card.getString("secondary");
        } catch (org.json.JSONException error) {
            throw new AssertionError(error);
        }
    }

    // Each tap advances the requested setting, even before the vehicle confirms the previous tap.
    private static void checkCycle(NativePanels ui, Recorder host, NativeDesktopStore.Card card,
                                   String key, String... values) {
        for (String value : values) {
            require(ui.handleDockCommand(card.iconAction), "Atalho ausente " + card.id);
            require(railHint(ui, card.id).startsWith("Alterando o modo de "), "Aviso pendente ausente " + card.id);
            require(ui.awaiting(key) && host.signals.equals(Arrays.asList(key + "=" + value)),
                    "Sequência incorreta " + card.id + " para " + value + " " + host.signals);
            host.signals.clear();
        }
        ui.setSignal(key, values[values.length - 1] + ".0");
        require(!ui.awaiting(key), "Confirmação ignorada no rodapé " + card.id);
        require(railHint(ui, card.id).startsWith("Clique no ícone"), "Aviso persistiu após confirmação " + card.id);
    }

    // Several sections share labels. Check the payload and selection in the section tapped.
    private static void checkChoices(NativePanels ui, NativePanels.Panel popup, Recorder host,
                                     String heading, String key, String... options) {
        View section = labelParent(popup, heading);
        require(section != null, "Seção ausente " + heading);
        for (String pair : options) {
            int split = pair.indexOf('=');
            String value = pair.substring(split + 1);
            View tile = labelParent(section, pair.substring(0, split));
            require(tile != null && tile.isEnabled() && tile.performClick(), "Opção ausente " + pair);
            require(ui.awaiting(key) && host.signals.equals(Arrays.asList(key + "=" + value)),
                    heading + " " + pair + " enviou " + host.signals);
            host.signals.clear();
            popup.paint(false);
            ViewGroup row = (ViewGroup) tile;
            View mark = row.getChildAt(row.getChildCount() - 1);
            boolean awd = pair.startsWith("AWD=");
            boolean hasMark = awd || !(mark instanceof TextView);
            if (hasMark) require(!tile.isSelected() && mark.getAlpha() == (awd ? .85f : .7f),
                    "O pedido ainda não confirmado ganhou destaque " + pair);
            ui.setSignal(key, value + ".0");
            popup.paint(false);
            require(!ui.awaiting(key) && tile.isSelected(), "Confirmação ignorada " + pair);
            if (hasMark) require(mark.getVisibility() == View.VISIBLE && mark.getAlpha() == 1f,
                    "Ícone ou selo sem destaque após confirmação " + pair);
        }
    }

    private static View labelParent(View view, String label) {
        if (view instanceof TextView && label.contentEquals(((TextView) view).getText())) {
            return (View) view.getParent();
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View tile = labelParent(group.getChildAt(i), label);
                if (tile != null) return tile;
            }
        }
        return null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static final class Recorder extends NativePanelTestHost {
        @Override public void onPanelChanged() {}
        @Override public boolean canPrompt() { return false; }
        @Override public String pref(String key, String fallback) { return fallback; }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
        @Override public void put(String key, Object value) {}
        final List<String> signals = new ArrayList<>();
        @Override public void onCommand(String key, String value) { signals.add(key + "=" + value); }
        @Override public void onAction(String action) {}
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) {}
        @Override public void onGraphLayoutChanged() {}
        @Override public String read(String key) { return ""; }
    }
}
