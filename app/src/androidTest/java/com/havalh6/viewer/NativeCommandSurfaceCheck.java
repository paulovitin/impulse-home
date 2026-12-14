package com.havalh6.viewer;

import android.content.Context;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The 39 routes reachable in the original UI. Detached panels report only to this recorder. */
final class NativeCommandSurfaceCheck extends NativePanelTestHost {
    private final List<String> calls = new ArrayList<>();
    private final JSONObject checked = new JSONObject();
    private final NativePanels ui;
    private NativePanels.Panel panel;

    private NativeCommandSurfaceCheck(Context context) {
        ui = new NativePanels(context, this);
    }

    static String verify(Context context) {
        NativeCommandSurfaceCheck recorder = new NativeCommandSurfaceCheck(context);
        try {
            recorder.ui.setForeground(true);
            recorder.body();
            recorder.driving();
            recorder.climate();
            require(recorder.checked.length() == 39, "Cobertura incompleta " + recorder.checked);
            return recorder.checked.toString();
        } finally {
            recorder.ui.release();
        }
    }

    private void popup(String type) {
        panel = ui.createPopup(type, null);
        panel.paint(true);
        panel.measure(View.MeasureSpec.makeMeasureSpec(ui.dp(1280), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(ui.dp(660), View.MeasureSpec.EXACTLY));
        panel.layout(0, 0, panel.getMeasuredWidth(), panel.getMeasuredHeight());
    }

    private void body() {
        ui.setSignal(NativePanelStatus.WINDOWS, "{1,1,1,1}");
        ui.setSignal(NativePanelStatus.DOORS, "{0,0,0,0,0,0}");
        ui.setSignal(NativePanelStatus.SUN, "0");
        ui.setSignal(NativePanelStatus.SHADE, "0");
        popup("status");
        String[] corners = {"fl", "fr", "rl", "rr"};
        for (int i=0; i<corners.length; i++) {
            press("status:glass:" + i, "toggle_window_" + corners[i] + "=");
        }
        ui.setSignal(NativePanelStatus.WINDOWS, "{2,2,2,2}");
        panel.paint(true);
        press("FECHAR TODAS", "close_windows=");
        ui.setSignal(NativePanelStatus.WINDOWS, "{1,1,1,1}");
        panel.paint(true);
        press("ABRIR TODAS", "open_windows=");
        popup("hotspotTrunk");
        press("Abrir porta-malas", "toggle_trunk=");
        panel = NativePanelStatus.vehicleOpenings(ui);
        press("Abrir teto e cortina", "open_sunroof=", "open_curtain=");
        panel.paint(true);
        press("Teto e cortina · movendo…", "close_sunroof=", "close_curtain=");
        panel.paint(true);
        press("Ventilar", "set_sunroof_level=25");
        press("Metade", "set_curtain_level=50");
    }

    private void driving() {
        ui.setSignal(NativePanels.READY, "1");
        ui.setSignal("car.drive_setting.esp_enable", "0");
        ui.setSignal("car.ev.setting.pedal_control_enable", "0");
        popup("driving");
        press("Neve", "car.drive_setting.drive_mode=3");
        press("EVP", "car.ev_setting.power_model_config=1");
        press("Alto", "car.ev_setting.energy_recovery_level=1");
        press("Conforto", "car.drive_setting.steering_wheel_assist_mode=2");
        press("ESP, DESLIGADO", "car.drive_setting.esp_enable=1");
        press("Pedal único, DESLIGADO", "car.ev.setting.pedal_control_enable=1");
    }

    private void climate() {
        ui.setSignal("car.hvac.power_mode", "1");
        ui.setSignal("car.hvac.driver_temperature", "22");
        ui.setSignal("car.hvac.pass_temperature", "22");
        ui.setSignal("car.hvac.fan_speed", "3");
        ui.setSignal("car.comfort_setting.seat_ventilation_max_level", "3");
        String[] switches = {"car.hvac.setting.auto_defrost_enable", "car.hvac.setting.limit_enable",
                "app.impulse.max_ac_on_unlock", "app.impulse.seat_vent_with_ac"};
        for (String key : switches) ui.setSignal(key, "0");
        popup("climate");
        drag("MOTORISTA 22°", false, "car.hvac.driver_temperature=23.0");
        drag("PASSAGEIRO 22°", false, "car.hvac.pass_temperature=23.0");
        drag("Nível de ventilação", true, "car.hvac.fan_speed=5");
        press("Pés", "car.hvac.blower_mode=2");
        press("A/C", "car.hvac.ac_enable=1");
        press("AUTO", "car.hvac.auto_enable=1");
        press("SYNC", "car.hvac.sync_enable=1");
        press("Recircular o ar", "car.hvac.cycle_mode=0");
        press("Para-brisa", "car.hvac.front_defrost_enable=1");
        press("Vidro traseiro", "car.hvac.rear_defrost_enable=1");
        press("Ventilação do banco · Motorista · Nível 0", "car.comfort_setting.driver_seat_ventilation_level=1");
        press("Ventilação do banco · Passageiro · Nível 0", "car.comfort_setting.passenger_seat_ventilation_level=1");
        for (String key : switches) press("climate:setting:" + key, key + "=1");
        press("Ionizador", "car.hvac.anion_enable=1");
        press("Qualidade do ar", "car.hvac.aqs_enable=1");
        press("Forte", "car.hvac.setting.comfort_curve=3");
        press("Desligar climatização", "car.hvac.power_mode=0");
    }

    private void drag(String id, boolean fan, String expected) {
        View v = control(id);
        long down = SystemClock.uptimeMillis();
        int[] sequence = {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP};
        for (int step=0; step<sequence.length; step++) {
            float x = v.getWidth() * (fan ? (step == 0 ? .3f : .65f) : .5f);
            float y = v.getHeight() * .5f + (fan || step == 0 ? 0 : ui.dp(100));
            MotionEvent e = MotionEvent.obtain(down, down + step * 16, sequence[step], x, y, 0);
            try { v.dispatchTouchEvent(e); } finally { e.recycle(); }
            if (step < 2) require(calls.isEmpty(), "Prévia enviou " + calls);
        }
        verifyPayload(id, expected);
    }

    private void press(String id, String... expected) {
        require(control(id).performClick(), "Toque sem ação em " + id);
        verifyPayload(id, expected);
    }

    private void verifyPayload(String id, String... expected) {
        require(calls.equals(Arrays.asList(expected)), id + " esperado " + Arrays.toString(expected) + " recebido " + calls);
        for (String entry : calls) {
            int split = entry.indexOf('=');
            String key = entry.substring(0, split);
            require(!checked.has(key), "Comando repetido " + key);
            try { checked.put(key, entry.substring(split + 1)); }
            catch (org.json.JSONException bad) { throw new AssertionError(bad); }
        }
        calls.clear();
    }

    private View control(String label) {
        View v = find(panel, label);
        require(v != null && v.isEnabled(), "Controle ausente ou desabilitado " + label);
        return v;
    }

    private static View find(View v, String id) {
        if (v.getVisibility() != View.VISIBLE) return null;
        if (id.equals(v.getTag()) || id.equals(String.valueOf(v.getContentDescription()))
                || v instanceof TextView && id.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) {
                View candidate = find(group.getChildAt(i), id);
                if (candidate != null) return candidate;
            }
        }
        return null;
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    @Override public void onCommand(String key, String value) { calls.add(key + "=" + value); }
    @Override public void onPanelChanged() {}
    @Override public void onAction(String action) { throw new AssertionError(action); }
    @Override public void beginRoofGesture(int index) {}
    @Override public void onOpening(int index, int percent, boolean manual) {}
    @Override public void onCard(String type) { throw new AssertionError(type); }
    @Override public void onGraphLayoutChanged() {}
    @Override public String read(String key) { return ""; }
    @Override public boolean canPrompt() { return false; }
    @Override public String pref(String key, String fallback) { return fallback; }
    @Override public String legacyPreference(String key, String fallback) {
        return "h6_climate_popup_wide".equals(key) ? "1" : fallback;
    }
    @Override public void put(String key, Object value) {}
}
