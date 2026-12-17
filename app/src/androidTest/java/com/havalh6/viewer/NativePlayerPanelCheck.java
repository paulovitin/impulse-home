package com.havalh6.viewer;

import android.app.Activity;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import static com.havalh6.viewer.NativeTripManagerCheck.find;
import static com.havalh6.viewer.NativeTripManagerCheck.main;
import static com.havalh6.viewer.NativeTripManagerCheck.require;

/**
 * 1.3, the player's telemetry panel on the demo trip, opened as the driver does (Viagens, the trip
 * with video, ABRIR): the panel and the strip in the player's holes, the speed, the map with the
 * car, the figures on the trip's clock, a seek moving them, a tap on the chart seeking the video,
 * a chip remembered, and nothing left behind on close.
 */
final class NativePlayerPanelCheck {
    private NativePlayerPanelCheck() {}

    static void verify(NativeBenchmark runner, Activity activity, NativeHome home) throws Exception {
        View root = activity.getWindow().getDecorView();
        MainActivity main = (MainActivity) activity;
        String chips = home.desktop.legacyPreference("h6_trip_chips", null);
        try {
            main(runner, () -> home.desktop.setLegacyPreference("h6_trip_chips", "[\"spd\",\"kw\"]"));
            main(runner, () -> home.onAction("openTrips"));
            SystemClock.sleep(1200);
            main(runner, () -> {
                ViewGroup list = (ViewGroup) find(root, "trips:list");
                for (int i = 0; i < list.getChildCount(); i++) {
                    if (list.getChildAt(i).findViewWithTag("trips:mark:video") == null) continue;
                    list.getChildAt(i).performClick();
                    break;
                }
            });
            SystemClock.sleep(600);
            main(runner, () -> find(root, "trips:open").performClick());
            TextView speed = waitShown(runner, root);
            require(speed != null, "O painel do player não abriu com os dados");
            main(runner, () -> {
                View panel = find(root, "player:panel"), strip = find(root, "player:strip");
                require(panel.getWidth() > root.getWidth() * .3f && panel.getHeight() > 300, "Painel fora do buraco do player");
                require(strip.getWidth() >= root.getWidth() - 2 && strip.getHeight() > 100, "Faixa do gráfico fora do lugar");
                require(find(root, "player:route") != null, "O mapa da rota não abriu");
                require(find(root, "player:chip:spd").isSelected() && find(root, "player:chip:kw").isSelected(),
                        "Velocidade e Potência são os gráficos de partida");
            });
            main(runner, () -> main.seekRecordingForTest(120_000));
            SystemClock.sleep(1500);
            main(runner, () -> require(tile(root, "time").startsWith("2:0"), "O Tempo não segue o vídeo: " + tile(root, "time")));
            // Half-way along the chart: the video goes to the trip's middle.
            main(runner, () -> tap(find(root, "player:chart"), .5f));
            SystemClock.sleep(2000);
            main(runner, () -> require(tile(root, "time").startsWith("7:") || tile(root, "time").startsWith("8:"),
                    "O toque no gráfico não levou o vídeo ao meio: " + tile(root, "time")));
            main(runner, () -> find(root, "player:chip:kw").performClick());
            main(runner, () -> {
                require(!find(root, "player:chip:kw").isSelected(), "O chip Potência não saiu");
                require("[\"spd\"]".equals(home.desktop.legacyPreference("h6_trip_chips", "")), "A escolha dos chips não ficou guardada");
            });
            main(runner, activity::onBackPressed);
            SystemClock.sleep(800);
            main(runner, () -> require(root.findViewWithTag("player:panel") == null && root.findViewWithTag("player:strip") == null,
                    "O painel ficou na tela depois de fechar o player"));
        } finally {
            main(runner, () -> {
                if (chips == null) home.desktop.setLegacyPreference("h6_trip_chips", "[\"spd\",\"kw\"]");
                else home.desktop.setLegacyPreference("h6_trip_chips", chips);
                if (root.findViewWithTag("player:panel") != null) activity.onBackPressed();
                home.closePopup();
            });
            SystemClock.sleep(400);
        }
    }

    private static TextView waitShown(NativeBenchmark runner, View root) throws Exception {
        TextView[] out = {null};
        for (int waited = 0; waited < 20_000; waited += 300) {
            main(runner, () -> {
                View v = root.findViewWithTag("player:speed");
                out[0] = v instanceof TextView && v.isShown() && !"–".contentEquals(((TextView) v).getText()) ? (TextView) v : null;
            });
            if (out[0] != null) return out[0];
            SystemClock.sleep(300);
        }
        return null;
    }

    private static String tile(View root, String id) {
        return String.valueOf(((TextView) find(root, "player:tile:" + id)).getText());
    }

    private static void tap(View v, float share) {
        long t = SystemClock.uptimeMillis();
        float x = v.getWidth() * share, y = v.getHeight() * .5f;
        MotionEvent down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(t, t + 50, MotionEvent.ACTION_UP, x, y, 0);
        v.dispatchTouchEvent(down);
        v.dispatchTouchEvent(up);
        down.recycle();
        up.recycle();
    }
}
