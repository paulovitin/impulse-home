package com.havalh6.viewer;

import android.app.Activity;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Viagens on the demo trips (debug build, so the demo recordings are there): one list with the
 * trip being recorded first, the marks of video, expired video and figures, the video box, the
 * figures, ★ with the Salvas filter, delete on the second tap, CONSUMO and back, and ENERGIA's own
 * open left as it was.
 */
final class NativeTripManagerCheck {
    private NativeTripManagerCheck() {}

    static void verify(NativeBenchmark runner, Activity activity, NativeHome home) throws Exception {
        java.lang.reflect.Field field = NativeHome.class.getDeclaredField("panels");
        field.setAccessible(true);
        NativePanels panels = (NativePanels) field.get(home);
        String wide = home.desktop.legacyPreference("h6_energy_popup_wide", "0");
        View root = activity.getWindow().getDecorView();
        try {
            require(panels.demo(), "O cenário precisa do DEMO");
            JSONArray trips = panels.energyData.examples().trips;
            require(trips.length() > 5, "Poucas viagens de demonstração");
            String video = Long.toString(trips.getJSONObject(0).getLong("startMs"));
            String plain = Long.toString(trips.getJSONObject(1).getLong("startMs"));
            String expired = Long.toString(trips.getJSONObject(4).getLong("startMs"));

            main(runner, () -> home.desktop.setLegacyPreference("h6_energy_popup_wide", "0"));
            main(runner, () -> home.onAction("openTrips"));
            SystemClock.sleep(1200);
            main(runner, () -> {
                View manager = find(root, "trips:manager");
                require("1".equals(home.desktop.legacyPreference("h6_energy_popup_wide", "0")), "Viagens abre a largura toda");
                require(manager.getWidth() > root.getWidth() * .75f, "O gerenciador deve ocupar a largura do popup largo");
                require(find(root, "energy:tabs").getVisibility() != View.VISIBLE, "As abas de ENERGIA ficam fora do gerenciador");
                require(text(find(root, "trips:head"), "Viagens") != null, "Título Viagens ausente");
                require(text(find(root, "trips:head"), "Viagem atual") != null, "A viagem atual vem selecionada");
                ViewGroup list = (ViewGroup) find(root, "trips:list");
                require("trips:row:live".equals(list.getChildAt(0).getTag()), "A viagem atual abre a lista");
                View row = find(root, "trips:row:" + video);
                require(has(row, "trips:mark:video") && has(row, "trips:mark:use") && has(row, "trips:mark:local"),
                        "Viagem com vídeo sem as marcas de vídeo, consumo e LOCAL");
                View none = find(root, "trips:row:" + plain);
                require(!has(none, "trips:mark:video") && has(none, "trips:mark:use"), "Viagem sem vídeo marcada com vídeo");
                require(has(find(root, "trips:row:" + expired), "trips:mark:expired"), "Vídeo expirado sem marca");
                require(text(find(root, "trips:video"), "Em viagem") != null || text(find(root, "trips:video"), "Gravando") != null
                        || text(find(root, "trips:video"), "Estacionado") != null, "Caixa do vídeo da viagem atual");
                require(text(find(root, "trips:figures"), "Tempo") != null, "Números da viagem ausentes");
                require(((ViewGroup) find(root, "trips:actions")).getChildCount() == 0, "A viagem atual não tem ações");
                row.performClick();
            });
            SystemClock.sleep(600);
            main(runner, () -> {
                require(find(root, "trips:row:" + video).isSelected(), "O toque seleciona a viagem");
                require(find(root, "trips:video-length") != null, "A caixa do vídeo mostra a duração");
                require(find(root, "trips:video").isClickable(), "A caixa do vídeo abre o vídeo");
                require(find(root, "trips:open") != null && find(root, "trips:consumption") != null, "ABRIR e CONSUMO ausentes");
                require(find(root, "trips:map").getVisibility() == View.VISIBLE, "Mapa da viagem ausente");
                require(find(root, "trips:stored:local") != null, "O vídeo não diz onde está guardado");
            });
            // 1.4: the timelapse's first still (the demo video is made on first use), then a fade to another.
            require(waitStill(runner, root, null, 15_000) != null, "A caixa do vídeo não mostra o timelapse");
            android.graphics.drawable.Drawable first = waitStill(runner, root, null, 0);
            require(waitStill(runner, root, first, 4_000) != null, "O timelapse não avança");
            main(runner, () -> find(root, "trips:keep").performClick());
            SystemClock.sleep(300);
            main(runner, () -> {
                require(has(find(root, "trips:row:" + video), "trips:mark:kept"), "★ não marcou a viagem");
                ((ViewGroup) find(root, "trips:filter")).getChildAt(1).performClick();
            });
            SystemClock.sleep(300);
            main(runner, () -> {
                ViewGroup list = (ViewGroup) find(root, "trips:list");
                require(list.getChildCount() == 1 && ("trips:row:" + video).equals(list.getChildAt(0).getTag()),
                        "Salvas deve mostrar só a viagem com ★");
                ((ViewGroup) find(root, "trips:filter")).getChildAt(0).performClick();
            });
            SystemClock.sleep(300);
            main(runner, () -> {
                find(root, "trips:row:" + video).performClick();
                find(root, "trips:keep").performClick();
            });
            SystemClock.sleep(300);
            main(runner, () -> {
                require(!has(find(root, "trips:row:" + video), "trips:mark:kept"), "★ não desmarcou");
                find(root, "trips:delete").performClick();
                require("APAGAR?".contentEquals(((TextView) find(root, "trips:delete")).getText()), "O primeiro toque só pergunta");
                require(has(find(root, "trips:row:" + video), "trips:mark:video"), "O primeiro toque apagou o vídeo");
                find(root, "trips:delete").performClick();
            });
            SystemClock.sleep(300);
            main(runner, () -> {
                View row = find(root, "trips:row:" + video);
                require(!has(row, "trips:mark:video") && has(row, "trips:mark:expired"), "Apagar deve deixar o vídeo expirado");
                require(has(row, "trips:mark:use"), "Apagar o vídeo não apaga a viagem");
                find(root, "trips:consumption").performClick();
            });
            SystemClock.sleep(800);
            main(runner, () -> {
                require(find(root, "trips:manager") == null, "CONSUMO deve sair do gerenciador");
                require(find(root, "energy:tabs").getVisibility() == View.VISIBLE, "As abas de ENERGIA voltam no CONSUMO");
                require(find(root, "energy:trip:" + video) != null, "CONSUMO abre VIAGENS de ENERGIA");
                View back = find(root, "popup:back");
                require(back != null && back.getVisibility() == View.VISIBLE, "Falta o caminho de volta para Viagens");
                ViewGroup head = (ViewGroup) back.getParent();
                require(head.getChildAt(head.indexOfChild(back) - 1).getVisibility() != View.VISIBLE,
                        "VOLTAR fica no lugar do ×, como na 1.0.3");
                back.performClick();
            });
            SystemClock.sleep(800);
            main(runner, () -> {
                require(find(root, "trips:manager") != null, "VOLTAR volta ao gerenciador");
                require(find(root, "trips:row:" + video).isSelected(), "A volta mantém a viagem escolhida");
                home.closePopup();
            });
            SystemClock.sleep(500);
            main(runner, () -> home.onCard("consumption"));
            SystemClock.sleep(900);
            main(runner, () -> {
                require(find(root, "trips:manager") == null, "ENERGIA abriu como Viagens");
                View back = find(root, "popup:back");
                require(back == null || back.getVisibility() != View.VISIBLE, "ENERGIA abriu com a volta para Viagens");
                home.closePopup();
            });
            SystemClock.sleep(400);
            main(runner, () -> home.onAction("openTrips"));
            SystemClock.sleep(1200);
            main(runner, () -> {
                require(find(root, "trips:row:live").isSelected(), "Viagens abre de novo na viagem atual");
                home.closePopup();
            });
            SystemClock.sleep(400);
        } finally {
            main(runner, () -> {
                home.closePopup();
                home.desktop.setLegacyPreference("h6_energy_popup_wide", wide);
                panels.energyPopupSelection.demoVideo.kept.clear();
                panels.energyPopupSelection.demoVideo.gone.clear();
                panels.energyPopupSelection.managerKey = "";
                panels.energyPopupSelection.tab = 0;
            });
        }
    }

    interface Step { void run() throws Exception; }

    /** The timelapse's bottom still once it differs from {@code not}; null when none came within {@code ms}. */
    private static android.graphics.drawable.Drawable waitStill(NativeBenchmark runner, View root,
            android.graphics.drawable.Drawable not, long ms) {
        android.graphics.drawable.Drawable[] got = {null};
        for (long waited = 0; ; waited += 200) {
            main(runner, () -> {
                View still = find(root, "trips:lapse");
                got[0] = still instanceof android.widget.ImageView ? ((android.widget.ImageView) still).getDrawable() : null;
            });
            if (got[0] != null && got[0] != not) return got[0];
            if (waited >= ms) return null;
            SystemClock.sleep(200);
        }
    }

    static void main(NativeBenchmark runner, Step step) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runner.runOnMainSync(() -> {
            try {
                step.run();
            } catch (Throwable e) {
                failure.set(e);
            }
        });
        if (failure.get() != null) throw new AssertionError("Viagens", failure.get());
    }

    static View find(View root, String tag) {
        return root.findViewWithTag(tag);
    }

    static boolean has(View row, String tag) {
        return row != null && row.findViewWithTag(tag) != null;
    }

    static TextView text(View root, String value) {
        if (root instanceof TextView && value.contentEquals(((TextView) root).getText())) return (TextView) root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup g = (ViewGroup) root;
        for (int i = 0; i < g.getChildCount(); i++) {
            TextView t = text(g.getChildAt(i), value);
            if (t != null) return t;
        }
        return null;
    }

    static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
