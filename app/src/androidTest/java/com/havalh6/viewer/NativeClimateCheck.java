package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Android gesture and confirmation check with an isolated command recorder. */
public final class NativeClimateCheck {
    private NativeClimateCheck() {}

    public static void verify(Instrumentation instrumentation, NativeHome home) {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("Use instrumentation thread");
        verifyPendingIndicator(instrumentation, home);
        FakeHost host = new FakeHost();
        AtomicReference<NativePanels> fixture = new AtomicReference<>();
        try {
            onMain(instrumentation, () -> {
                Context context = home.getContext();
                checkTemperatureDrag(context);
                checkInterruptedDrag(context);
                checkFanStepsWhileOff(context);
                checkClimateShortcut(context);
                checkClimateCommands(context);
                checkSeatControls(context);
                checkDelayedSync(context);
                checkPowerAcrossSurfaces(context);
                checkClimateHandoff(context);
                checkIonizerHalo(context);
                checkPopupGeometry(context);
                checkSignalState(home);
                checkSettingsSwitches(home);
                checkWidgetSizesAndGestures(context);
                NativePanels ui = new NativePanels(context, host);
                fixture.set(ui);
                ui.setForeground(true);
                ui.setSignal(NativePanelClimate.POWER, "1");
                ui.setSignal(NativePanelClimate.SYNC, "1");
                ui.setSignal(NativePanelClimate.DRIVER, "22.0");
                ui.setSignal(NativePanelClimate.FAN, "3");
                NativePanelClimate.Climate climate = new NativePanelClimate.Climate(ui);
                FrameLayout parent = new FrameLayout(context);
                NativePanelClimateFan fan = new NativePanelClimateFan(climate, true);
                parent.addView(fan, new FrameLayout.LayoutParams(280, 60));
                parent.measure(View.MeasureSpec.makeMeasureSpec(280, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(60, View.MeasureSpec.EXACTLY));
                parent.layout(0, 0, 280, 60);
                fan.refresh();
                gesture(fan, MotionEvent.ACTION_CANCEL);
                check(host.commands.isEmpty() && fan.getProgress() == 3, "Cancelar deve restaurar o nível confirmado");
                ui.stageWrite(NativePanelClimate.FAN, "4");
                gesture(fan, MotionEvent.ACTION_CANCEL);
                check(!ui.awaiting(NativePanelClimate.FAN) && fan.getProgress() == 3 && host.commands.isEmpty(),
                        "Arrastar cancela o toque agendado no mesmo controle, mesmo sem soltar");
                gesture(fan, MotionEvent.ACTION_UP);
                check(host.commands.equals(Arrays.asList(NativePanelClimate.FAN + "=5")), "Soltar envia o nível uma vez");
                ui.stageWrite(NativePanelClimate.FAN, "6");
                check(climate.fan() == 6, "O novo toque deve aparecer antes do envio");
                climate.adjust(NativePanelClimate.DRIVER, .5);
                check(ui.awaiting(NativePanelClimate.DRIVER), "O toque deve aguardar o envio");
                ui.setForeground(false);
                ui.stageWrite(NativePanelClimate.PASS, "24.0");
                ui.setForeground(true);
                check(ui.awaiting(NativePanelClimate.FAN) && climate.fan() == 5 && !ui.awaiting(NativePanelClimate.PASS)
                                && !ui.awaiting(NativePanelClimate.DRIVER) && climate.temp(NativePanelClimate.DRIVER) == 22,
                        "Pausar preserva o envio final do gesto e descarta apenas os toques não enviados");
                ui.stageWrite(NativePanelClimate.FAN, "7");
                ui.setSignal(NativePanelClimate.FAN, "5");
                check(climate.fan() == 7, "O eco anterior não deve substituir o novo toque");
                ui.setForeground(false);
                ui.setForeground(true);
                check(!ui.awaiting(NativePanelClimate.FAN) && climate.fan() == 5,
                        "O eco recebido durante o novo toque deve confirmar o envio anterior");

                climate.adjust(NativePanelClimate.PASS, .5);
                climate.adjust(NativePanelClimate.PASS, .5);
                check(climate.temp(NativePanelClimate.PASS) == 23, "O rolete deve acumular toques locais");
                check(host.commands.size() == 1, "O ajuste deve esperar a janela de coalescência");
            });

            NativePanels ui = fixture.get();
            long deadline = SystemClock.uptimeMillis() + 3_800;
            AtomicBoolean retry = new AtomicBoolean();
            while (!retry.get() && SystemClock.uptimeMillis() < deadline) {
                onMain(instrumentation, () -> retry.set(host.commands.size() >= 3
                        && ui.climatePending(NativePanelClimate.PASS)
                        == NativePanelClimatePending.Phase.RETRY));
                if (!retry.get()) SystemClock.sleep(32);
            }
            check(retry.get(), "A falta de confirmação deve repetir o ajuste uma vez após dois segundos");
            onMain(instrumentation, () -> {
                check(host.commands.equals(Arrays.asList(NativePanelClimate.FAN + "=5",
                        NativePanelClimate.PASS + "=23.0", NativePanelClimate.PASS + "=23.0")),
                        "Somente o ajuste ainda sem confirmação pode ser repetido");
                ui.setSignal(NativePanelClimate.PASS, "23.02");
                check(ui.climatePending(NativePanelClimate.PASS) == NativePanelClimatePending.Phase.NONE,
                        "Confirmar a temperatura interrompe o retry");
                ui.stageWrite(NativePanelClimate.DRIVER, "24.0");
                check(ui.awaiting(NativePanelClimate.DRIVER), "O ajuste deve aguardar o envio");
                host.allowed = false;
            });
            SystemClock.sleep(410);
            onMain(instrumentation, () -> {
                check(host.commands.size() == 3 && !ui.awaiting(NativePanelClimate.DRIVER)
                                && "22.0".equals(ui.value(NativePanelClimate.DRIVER, "")),
                        "Perder a autorização antes do envio deve restaurar o valor confirmado");
            });
        } finally {
            if (fixture.get() != null) onMain(instrumentation, () -> fixture.get().release());
        }
    }

    private static void checkWidgetSizesAndGestures(Context context) {
        FakeHost host = new FakeHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal(NativePanelClimate.DRIVER, "22.0");
            ui.setSignal(NativePanelClimate.PASS, "22.0");
            ui.setSignal(NativePanelClimate.SYNC, "1");
            ui.setSignal("car.comfort_setting.seat_ventilation_max_level", "3");
            ui.setSignal(NativePanelClimate.FAN, "3");
            NativePanels.Panel wide = null;
            for (int[] shape : new int[][]{{1,1}, {2,1}, {3,1}, {2,2}}) {
                int columns = shape[0], rows = shape[1];
                NativeDesktopStore.Size size = new NativeDesktopStore.Size(columns, rows);
                NativePanels.Panel widget = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget(
                        "climate-check", "climate", 0, 0, size, null));
                widget.paint(true);
                int width = ui.dp(columns * 260), height = ui.dp(rows * 224);
                widget.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                widget.layout(0, 0, width, height);
                boolean single = columns == 1;
                ViewGroup toolbar = widget.findViewWithTag("climate:controls");
                check(toolbar.getChildCount() == 7 && toolbar.getBottom() <= widget.getHeight(),
                        "O widget deve trazer sete controles de Clima em uma única faixa visível");
                check((widget.findViewWithTag("climate:cabin") != null) == (rows == 2)
                                && (widget.findViewWithTag("climate:airflow") != null) == (rows == 2),
                        "Só o 2×2 deve mostrar a cabine e os modos de circulação");
                check((described(widget, "PASSAGEIRO 22°") == null) == single
                                && (widget.findViewWithTag("climate:fan") == null) == single,
                        "O widget 1×1 deve ter um rolete e esconder a faixa de ventilação");
                check(described(widget, "MOTORISTA aumentar temperatura") == null,
                        "Os botões explícitos de temperatura ficam no popup");
                if (!single) {
                    ViewGroup strip = widget.findViewWithTag("climate:fan");
                    View bar = strip.getChildAt(1);
                    for (int i : new int[]{0, 2}) {
                        View step = strip.getChildAt(i);
                        float gap = i == 0 ? (step.getRight() + bar.getLeft()) / 2f
                                : (bar.getRight() + step.getLeft()) / 2f;
                        host.actions.clear();
                        tapFanStrip(strip, gap);
                        check(host.actions.contains("climateWidgetTouch") && host.cards.isEmpty()
                                        && host.commands.isEmpty() && "3".equals(ui.value(NativePanelClimate.FAN, "")),
                                "A margem do ventilador deve reter o toque sem abrir o popup ou alterar o nível");
                        tapFanStrip(strip, (step.getLeft() + step.getRight()) / 2f);
                        check((i == 0 ? "2" : "4").equals(ui.value(NativePanelClimate.FAN, ""))
                                        && host.cards.isEmpty() && host.commands.isEmpty(),
                                "O botão ao lado da margem deve ajustar exatamente um nível");
                        ui.discardStage(NativePanelClimate.FAN);
                        widget.paint(true);
                    }
                }
                if (columns == 2 && rows == 1) wide = widget;
            }
            View wheel = described(wide, "MOTORISTA 22°");
            NativePanelClimateFan fan = (NativePanelClimateFan) described(wide, "Nível de ventilação");
            int original = fan.getProgress();
            gesture(fan, MotionEvent.ACTION_UP);
            check(host.commands.isEmpty() && fan.getProgress() == original,
                    "Deslizar pelo ventilador do widget deve manter o nível anterior");
            check(wheel != null && !wheel.isClickable(), "O rolete não deve bloquear o gesto horizontal do desktop");
            long time = SystemClock.uptimeMillis();
            touchWheel(wheel, time, 0, MotionEvent.ACTION_DOWN, 0, 0);
            touchWheel(wheel, time, 16, MotionEvent.ACTION_MOVE, ui.dp(60), ui.dp(5));
            touchWheel(wheel, time, 32, MotionEvent.ACTION_MOVE, ui.dp(60), ui.dp(90));
            touchWheel(wheel, time, 48, MotionEvent.ACTION_UP, ui.dp(60), ui.dp(90));
            check(host.commands.isEmpty() && host.cards.isEmpty() && host.actions.contains("climateWidgetTouch"),
                    "Controle abandonado pelo swipe não deve trocar temperatura nem abrir o popup");

            time = SystemClock.uptimeMillis();
            touchWheel(wheel, time, 0, MotionEvent.ACTION_DOWN, 0, 0);
            touchWheel(wheel, time, 16, MotionEvent.ACTION_UP, 0, 0);
            check(host.commands.isEmpty() && host.cards.isEmpty(), "Toque no rolete deve ficar no widget");
            time = SystemClock.uptimeMillis();
            touchWheel(wheel, time, 0, MotionEvent.ACTION_DOWN, 0, 0);
            touchWheel(wheel, time, 16, MotionEvent.ACTION_MOVE, 0, ui.dp(66));
            touchWheel(wheel, time, 32, MotionEvent.ACTION_UP, 0, ui.dp(66));
            check(host.commands.equals(Arrays.asList(NativePanelClimate.DRIVER + "=23.0")) && host.cards.isEmpty(),
                    "O arraste vertical deve enviar somente o ajuste final do motorista");
            wide.performClick();
            check(host.cards.equals(Arrays.asList("climate")), "A área livre do widget ainda abre o popup");
            ui.setSignal(NativePanelClimate.POWER, "");
            wide.paint(false);
            check(described(wide, "MOTORISTA —") != null, "Temperatura antiga deve ficar inativa sem sinal do carro");
        } finally { ui.release(); }
    }

    private static void tapFanStrip(View strip, float x) {
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, down + 16L * action, action, x, strip.getHeight() / 2f, 0);
            try { check(strip.dispatchTouchEvent(event), "A faixa deve consumir o toque antes do widget"); }
            finally { event.recycle(); }
        }
    }

    private static void touchWheel(View view, long down, long elapsed, int action, float dx, float dy) {
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, action,
                view.getWidth() * .5f + dx, view.getHeight() * .5f + dy, 0);
        try { view.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    private static void checkPopupGeometry(Context context) {
        FakeHost host = new FakeHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setSignal("app.viewer.demo", "1");
            NativePanels.Panel popup = ui.createPopup("climate", null);
            popup.paint(true);
            int width = ui.dp(828), height = ui.dp(470);
            popup.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            popup.layout(0, 0, width, height);
            View summary = popup.findViewWithTag("climate:summary");
            View airflow = popup.findViewWithTag("climate:airflow");
            ViewGroup zones = popup.findViewWithTag("climate:zones");
            View fan = popup.findViewWithTag("climate:fan");
            ViewGroup controls = popup.findViewWithTag("climate:controls");
            check(summary != null && summary.getParent() == popup.header
                            && summary.getContentDescription().toString().contains("SIMULADO"),
                    "Sensores, modo e aviso demo pertencem ao cabeçalho");
            check(airflow.getBottom() <= zones.getTop() && zones.getBottom() <= fan.getTop()
                            && fan.getBottom() <= controls.getTop() && controls.getChildCount() == 7,
                    "Ar, cabine, ventilador e sete ações seguem a ordem da referência");
            View cabin = zones.findViewWithTag("climate:cabin");
            check(cabin == zones.getChildAt(1) && cabin.getWidth() == ui.dp(232)
                            && Math.abs(cabin.getLeft() + cabin.getRight() - zones.getWidth()) <= 2,
                    "A cabine fica centrada entre os dois roletes");
            check(described(zones.getChildAt(0), "Ventilação do banco · Motorista · Nível 1") != null
                            && described(zones.getChildAt(2), "Ventilação do banco · Passageiro · Nível 0") != null,
                    "Cada assento aparece com o nível ao lado do seu rolete");
            check(described(zones, "MOTORISTA aumentar temperatura") != null
                            && described(zones, "PASSAGEIRO diminuir temperatura") != null,
                    "As setas mantêm os comandos acessíveis dos roletes");

            String tag = "climate:setting:car.hvac.setting.auto_defrost_enable";
            check(popup.findViewWithTag(tag) == null && popup.findViewWithTag("climate:air-quality-source") == null,
                    "O clima compacto montou ajustes e previsão ocultos");
            host.wideClimate = true;
            popup.paint(false);
            CompoundButton setting = popup.findViewWithTag(tag);
            check(setting != null && setting.isChecked() && setting.isEnabled(),
                    "A primeira expansão deve aplicar os dados atuais na mesma atualização");
            host.wideClimate = false;
            popup.paint(false);
            ui.setNight(false);
            ui.preview("car.hvac.setting.auto_defrost_enable", "0");
            host.wideClimate = true;
            popup.paint(true);
            check(popup.findViewWithTag(tag) == setting && !setting.isChecked() && host.commands.isEmpty(),
                    "Reabrir deve atualizar a mesma coluna sem emitir comandos");
        } finally { ui.release(); }
    }

    private static void checkIonizerHalo(Context context) {
        NativePanels ui = new NativePanels(context, new FakeHost());
        Bitmap pixels = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888);
        try {
            ui.setSignal(NativePanelClimate.ANION, "1");
            NativePanels.Panel popup = ui.createPopup("climate", null);
            popup.paint(true);
            check(described(popup, "MOTORISTA —") != null && described(popup, "PASSAGEIRO —") != null,
                    "Os roletes devem abrir em repouso com temperaturas indisponíveis");
            Drawable background = popup.getBackground();
            background.setBounds(0, 0, pixels.getWidth(), pixels.getHeight());
            int padding = popup.getPaddingStart();
            Canvas canvas = new Canvas(pixels);
            renderHalo(background, pixels, canvas);
            check(pixels.getPixel(44, 34) == Color.TRANSPARENT, "Sem sinal, o ionizador não gera halo");

            ui.setSignal(NativePanelClimate.POWER, "1");
            popup.paint(false);
            renderHalo(background, pixels, canvas);
            check(pixels.getPixel(44, 34) == Color.TRANSPARENT, "Sem temperatura, o ionizador não gera halo");

            ui.setSignal(NativePanelClimate.DRIVER, "22.0");
            popup.paint(false);
            renderHalo(background, pixels, canvas);
            int nightCenter = pixels.getPixel(44, 34);
            int shoulder = pixels.getPixel(100, 34);
            check(Color.alpha(nightCenter) > 90 && Color.green(nightCenter) > 190,
                    "O halo noturno deve ter o centro verde na posição da referência");
            check(Color.alpha(shoulder) >= 26 && Color.alpha(shoulder) <= 36
                            && pixels.getPixel(199, 34) == Color.TRANSPARENT,
                    "O gradiente decai até a borda sem tingir o painel inteiro");

            ui.setNight(false);
            popup.paint(true);
            check(popup.getBackground() == background && popup.getPaddingStart() == padding,
                    "A mudança de tema mantém o fundo e o espaçamento dos controles");
            renderHalo(background, pixels, canvas);
            int dayCenter = pixels.getPixel(44, 34);
            check(Color.alpha(dayCenter) > 72 && Color.alpha(dayCenter) < Color.alpha(nightCenter)
                            && Color.green(dayCenter) < Color.green(nightCenter),
                    "O halo diurno usa o verde mais escuro e a opacidade mais baixa");

            ui.setSignal(NativePanelClimate.DRIVER, "-1");
            popup.paint(false);
            renderHalo(background, pixels, canvas);
            check(pixels.getPixel(44, 34) == Color.TRANSPARENT, "Temperatura desligada deve limpar o halo");

            ui.setSignal(NativePanelClimate.DRIVER, "22.0");
            ui.setSignal(NativePanelClimate.POWER, "0");
            popup.paint(false);
            renderHalo(background, pixels, canvas);
            check(pixels.getPixel(44, 34) == Color.TRANSPARENT, "Climatização desligada deve limpar o halo");
        } finally {
            pixels.recycle();
            ui.release();
        }
    }

    private static void checkSignalState(NativeHome home) {
        FakeHost host = new FakeHost();
        host.wideClimate = true;
        NativePanels ui = new NativePanels(home.getContext(), host);
        NativePanels.Panel popup = ui.createPopup("climate", null);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal(NativePanelClimate.DRIVER, "22");
            ui.setSignal(NativePanelClimate.PASS, "24");
            ui.setSignal(NativePanelClimate.FAN, "3");
            ui.setSignal("car.hvac.pm2.5_value", "8");
            ui.setSignal("app.viewer.weather", "{\"pm\":41}");
            home.addView(popup, new FrameLayout.LayoutParams(ui.dp(1500), ui.dp(470)));
            NativePanelClimateFan fan = (NativePanelClimateFan) described(popup, "Nível de ventilação");
            TextView source = popup.findViewWithTag("climate:air-quality-source");
            check(fan.getProgress() == 3 && "PM2.5 · CABINE".contentEquals(source.getText()),
                    "O clima ativo deve mostrar o ventilador e a medição da cabine");

            ui.setSignal(NativePanelClimate.DRIVER, "-1");
            popup.paint(false);
            check(fan.getProgress() == 0 && "PM2.5 · FORA".contentEquals(source.getText()),
                    "A temperatura desligada deve ocultar o ventilador e usar a medição externa");

            ui.setSignal(NativePanelClimate.DRIVER, "22");
            ui.setSignal(NativePanelClimate.POWER, "");
            popup.paint(false);
            check(described(popup, "MOTORISTA —") != null && described(popup, "PASSAGEIRO —") != null
                            && !fan.isEnabled() && fan.getProgress() == 0
                            && "PM2.5 · FORA".contentEquals(source.getText()),
                    "Perder o sinal deve ocultar as temperaturas recebidas anteriormente e inativar o ventilador");
            gesture(fan, MotionEvent.ACTION_UP);
            check(host.commands.isEmpty(), "O ventilador sem sinal não deve enviar comandos");

            ui.setSignal(NativePanelClimate.POWER, "1");
            popup.paint(false);
            check(described(popup, "MOTORISTA 22°") != null && described(popup, "PASSAGEIRO 24°") != null
                            && fan.isEnabled() && fan.getProgress() == 3
                            && "PM2.5 · CABINE".contentEquals(source.getText()),
                    "O retorno do sinal deve restaurar os últimos valores e controles ativos");
        } finally {
            home.removeView(popup);
            ui.release();
        }
    }

    @SuppressWarnings("deprecation")
    private static void checkSettingsSwitches(NativeHome home) {
        Context context = home.getContext();
        String defrost = "car.hvac.setting.auto_defrost_enable";
        String unlockAc = "app.impulse.max_ac_on_unlock";
        FakeHost host = new FakeHost();
        host.wideClimate = true;
        NativePanels ui = new NativePanels(context, host);
        Bitmap image = Bitmap.createBitmap(ui.dp(44), ui.dp(26), Bitmap.Config.ARGB_8888);
        try {
            ui.setForeground(true);
            ui.setNight(true);
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal(NativePanelClimate.DRIVER, "22");
            ui.setSignal(defrost, "1");
            NativePanels.Panel panel = ui.createPopup("climate", null);
            panel.paint(true);
            int width = ui.dp(1500), height = ui.dp(470);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, width, height);
            CompoundButton button = panel.findViewWithTag("climate:setting:" + defrost);
            // API 28 fills in accessibility metadata only for an attached view.
            // Detach before pixel checks so the track settles at each new endpoint.
            home.addView(panel, new FrameLayout.LayoutParams(width, height));
            AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain();
            try {
                check(button != null && button.getWidth() > 0 && button.getHeight() > 0
                                && button.isShown() && button.isEnabled() && button.isChecked(),
                        "A preferência confirmada deve aparecer ligada no clima em operação");
                button.onInitializeAccessibilityNodeInfo(info);
                check(Switch.class.getName().equals(String.valueOf(info.getClassName())) && info.isCheckable()
                                && info.isChecked() && info.isClickable(),
                        "A linha inteira deve expor um interruptor acessível com seu estado");
            } finally {
                info.recycle();
                home.removeView(panel);
            }

            Drawable track = button.getCompoundDrawablesRelative()[2];
            check(track.getIntrinsicWidth() == image.getWidth() && track.getIntrinsicHeight() == image.getHeight(),
                    "O trilho deve medir 44×26dp");
            Canvas canvas = new Canvas(image);
            track.draw(canvas);
            check(image.getPixel(ui.dp(13), ui.dp(13)) == ui.accent()
                            && image.getPixel(ui.dp(31), ui.dp(13)) == Color.WHITE,
                    "Quando ligado, o thumb branco deve ficar à direita do trilho com a cor de destaque");

            ui.setSignal(NativePanelClimate.POWER, "0");
            panel.paint(false);
            image.eraseColor(Color.TRANSPARENT);
            track.draw(canvas);
            check(button.isEnabled() && !button.isChecked()
                            && image.getPixel(ui.dp(13), ui.dp(13)) == Color.WHITE
                            && Color.alpha(image.getPixel(ui.dp(31), ui.dp(13))) == 0x33,
                    "Desligar o clima apaga o indicador, mas mantém a preferência acessível");
            button.performClick();
            check(host.commands.equals(Arrays.asList(defrost + "=0")),
                    "O clique com o clima desligado deve inverter a preferência confirmada, sem alterar a alimentação");
            ui.setSignal(defrost, "0");
            ui.setSignal(NativePanelClimate.POWER, "1");
            panel.paint(false);
            check(!button.isChecked(), "Religar o clima deve mostrar o novo valor confirmado");
            ui.setSignal(NativePanelClimate.POWER, "");
            panel.paint(false);
            button.performClick();
            check(!button.isEnabled() && host.commands.size() == 1, "Sem sinal, o toque não grava a preferência");

            ui.setSignal("app.viewer.demo", "1");
            panel.paint(false);
            CompoundButton demoPreference = panel.findViewWithTag("climate:setting:" + unlockAc);
            check(demoPreference != null && !demoPreference.isChecked(), "A preferência DEMO começa desligada");
            demoPreference.performClick();
            check(demoPreference.isChecked() && host.commands.size() == 1,
                    "O interruptor DEMO responde sem encaminhar um comando ao veículo");
        } finally {
            image.recycle();
            ui.release();
        }
    }

    private static void renderHalo(Drawable background, Bitmap pixels, Canvas canvas) {
        pixels.eraseColor(Color.TRANSPARENT);
        background.draw(canvas);
    }

    private static void checkClimateHandoff(Context context) {
        FakeHost host = new FakeHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal(NativePanelClimate.PASS, "19");
            ui.setSignal(NativePanelClimate.SYNC, "1");
            ui.setSignal("car.comfort_setting.seat_ventilation_max_level", "3");
            ui.setSignal("car.comfort_setting.driver_seat_ventilation_level", "2");
            NativePanels.Panel widget = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget(
                    "climate-handoff", "climate", 0, 0, new NativeDesktopStore.Size(2, 1), null));
            NativePanels.Panel popup = ui.createPopup("climate", null);
            popup.paint(true);
            for (View panel : new View[]{widget, popup}) {
                check(described(panel, "PASSAGEIRO 19°") != null && described(panel, "MOTORISTA —") != null,
                        "SYNC sem temperatura do motorista apagou a leitura do passageiro");
                check(described(panel, "Ventilação do banco · Motorista · Nível 2").isSelected(),
                        "O banco não deve depender da temperatura do motorista");
            }
            described(popup, "PASSAGEIRO aumentar temperatura").performClick();
            ui.setSignal(NativePanelClimate.DRIVER, "23");
            widget.paint(false);
            check(described(widget, "PASSAGEIRO 19,5°") != null && host.commands.isEmpty(),
                    "O retorno tardio do motorista substituiu o ajuste do passageiro");
            ui.discardStage(NativePanelClimate.PASS);
            widget.paint(false);
            check(described(widget, "PASSAGEIRO 23°") != null, "SYNC não retomou o valor compartilhado");

            ui.setSignal(NativePanels.DEMO_KEY, "1");
            described(popup, "MOTORISTA aumentar temperatura").performClick();
            described(widget, "SYNC").performClick();
            popup.paint(false);
            check(described(popup, "PASSAGEIRO 22,5°") != null && host.commands.isEmpty(),
                    "Desvincular pelo widget descartou o último ajuste compartilhado da simulação");
        } finally { ui.release(); }
    }

    private static void checkPowerAcrossSurfaces(Context context) {
        FakeHost host = new FakeHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            String power = NativePanelClimate.POWER;
            ui.setSignal(power, "1");
            ui.setSignal(NativePanelClimate.FAN, "3");
            NativePanels.Panel widget = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget(
                    "power", "climate", 0, 0, new NativeDesktopStore.Size(2, 1), null));
            NativePanels.Panel popup = ui.createPopup("climate", null);
            popup.paint(true);
            View card = described(widget, "Desligar climatização");
            View button = described(popup, "Desligar climatização");
            check(button != null && card != null && !button.isSelected() && !card.isSelected(),
                    "A ação de energia deve coincidir mesmo sem temperatura");
            ui.setSignal(NativePanelClimate.DRIVER, "-1");
            popup.paint(false);
            button.performClick();
            card.performClick();
            check(host.commands.equals(Arrays.asList(power + "=0")),
                    "O cartão desatualizado não deve religar o ar");
            check("Ligar climatização".contentEquals(button.getContentDescription()), "Ação seguinte incorreta");
            button.performClick();
            check(host.commands.equals(Arrays.asList(power + "=0", power + "=1")),
                    "Uma nova ação explícita deve poder inverter o pedido");
            ui.setSignal(power, "1");
            ui.setSignal(power, "0");
            button.performClick();
            check(host.commands.size() == 2, "Um retorno antes da pintura inverteu o comando");
            popup.paint(false);
            button.performClick();
            check(host.commands.equals(Arrays.asList(power + "=0", power + "=1", power + "=1")),
                    "O controle atualizado deve aceitar o toque");
        } finally { ui.release(); }
    }

    private static void checkDelayedSync(Context context) {
        FakeHost host = new FakeHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            String pass = NativePanelClimate.PASS, driver = NativePanelClimate.DRIVER, sync = NativePanelClimate.SYNC;
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal(pass, "19");
            ui.setSignal(sync, "1");
            ui.setSignal(driver, "23");
            NativePanelClimate.Climate climate = new NativePanelClimate.Climate(ui);
            climate.toggle(sync, "1", true);
            check(climate.temp(pass) == 23 && "19".equals(ui.read(pass)),
                    "Desvincular deve manter a referência compartilhada sem alterar a leitura original");
            ui.setSignal(sync, "0");
            ui.setSignal(driver, "25");
            climate.temp(pass, climate.baseTemp(pass) + .5, false);
            check(host.commands.equals(Arrays.asList(sync + "=0", pass + "=23.5")),
                    "O próximo ajuste partiu de uma temperatura antiga: " + host.commands);
            ui.setSignal(pass, "19");
            check(ui.awaiting(pass) && climate.temp(pass) == 23.5, "Uma resposta atrasada venceu o ajuste");
            ui.setSignal(sync, "1");
            check(ui.awaiting(pass), "Uma referência diferente não pode confirmar o pedido");
            ui.setSignal(driver, "23.5");
            check(!ui.awaiting(pass), "Um retorno compartilhado deve confirmar o mesmo valor");
            climate.adjust(pass, .5);
            ui.setSignal(driver, "24");
            check(ui.awaiting(pass), "A resposta não pode cancelar um ajuste ainda na fila");
            ui.discardStage(pass);
            ui.setSignal(sync, "0");
            ui.setSignal(pass, "19");
            check(climate.temp(pass) == 19 && host.commands.size() == 2,
                    "Uma leitura direta repetida deve substituir a referência sem gerar escritas");
            ui.setSignal(sync, "1");
            climate.temp(pass, 23.5, false);
            climate.temp(driver, 25, false);
            check(!ui.awaiting(pass) && climate.temp(pass) == 25,
                    "O novo ajuste compartilhado deve substituir o pedido antigo do passageiro");
            ui.setSignal(driver, "25");
            check(!ui.awaiting(driver) && climate.temp(pass) == 25,
                    "O retorno do motorista não pode reativar o pedido antigo do passageiro");
            ui.resetVehicleSession();
            check(!NativePanelData.finite(climate.temp(pass)), "O valor compartilhado vazou para a próxima sessão");
        } finally { ui.release(); }
    }

    private static void checkClimateShortcut(Context context) {
        NativeDesktopStore.Card card = NativeDesktopStore.CARDS.get("climate");
        check("openClimate".equals(card.action) && card.iconAction.isEmpty(),
                "Tocar no cartão do ar deve abrir o painel sem ligar ou desligar o ar");
        // A legacy dock shortcut can still request power separately from the full climate card.
        FakeHost host = new FakeHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal(NativePanelClimate.FAN, "3");
            check(!ui.handleDockCommand(card.action) && host.commands.isEmpty(),
                    "Abrir o painel não deve escrever no veículo");
            check(ui.handleDockCommand("toggleClimatePower"), "Atalho do ar não reconhecido");
            ui.setSignal(NativePanelClimate.POWER, "0");
            ui.setSignal(NativePanelClimate.FAN, "0");
            ui.handleDockCommand("toggleClimatePower");
            check(host.commands.equals(Arrays.asList("car.hvac.power_mode=0", "car.hvac.power_mode=1",
                    "car.hvac.fan_speed=1")), "A sequência do atalho de energia mudou " + host.commands);
        } finally { ui.release(); }
    }

    private static void checkSeatControls(Context context) {
        FakeHost host = new FakeHost();
        host.wideClimate = true;
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            String driver = "car.comfort_setting.driver_seat_ventilation_level";
            String passenger = "car.comfort_setting.passenger_seat_ventilation_level";
            String unlock = "app.impulse.max_ac_on_unlock", vent = "app.impulse.seat_vent_with_ac";
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal("car.comfort_setting.seat_ventilation_max_level", "{2,3}");
            ui.setSignal(driver, "2");
            ui.setSignal(passenger, "0");
            ui.setSignal(unlock, "1");
            ui.setSignal(vent, "0");
            NativePanels.Panel panel = ui.createPopup("climate", null);
            panel.paint(true);
            NativePanels.Panel widget = (NativePanels.Panel) ui.createWidget(new NativeDesktopStore.Widget(
                    "seat-check", "climate", 0, 0, new NativeDesktopStore.Size(2, 1), null));
            String left = "Ventilação do banco · Motorista · Nível 2";
            String right = "Ventilação do banco · Passageiro · Nível 0";
            for (View root : new View[]{panel, widget}) {
                View seat = described(root, left);
                check(seat.isSelected() && !seat.isEnabled() && !described(root, right).isEnabled(),
                        "Sem temperatura, manter o nível informado sem liberar os bancos");
                seat.performClick();
            }
            check(host.commands.isEmpty(), "Temperatura ausente permitiu alterar o banco");

            ui.setSignal(NativePanelClimate.DRIVER, "22");
            widget.paint(false);
            panel.paint(false);
            described(widget, left).performClick();
            described(panel, right).performClick();
            ui.setSignal(driver, "2");
            panel.paint(false);
            described(panel, "Ventilação do banco · Motorista · Nível 3").performClick();
            check(host.commands.equals(Arrays.asList(driver + "=3", passenger + "=1", driver + "=0")),
                    "O painel deve continuar o ciclo do widget sem confundir os bancos");
            host.commands.clear();
            ui.setSignal(driver, "0");
            ui.setSignal(driver, "2");
            described(widget, left).performClick();
            ui.setSignal(NativePanelClimatePending.SEAT_LIMIT, "{1,2}");
            panel.paint(false);
            check(!ui.awaiting(driver) && ui.awaiting(passenger), "Só o nível fora da faixa deve ser retirado");
            described(panel, left).performClick();
            check(host.commands.equals(Arrays.asList(driver + "=3", driver + "=0")),
                    "Ao reduzir a escala, o toque após o máximo deve desligar o banco");
            host.commands.clear();
            ui.setSignal(NativePanelClimate.DRIVER, "-1");
            // The last rendered controls are still enabled until the next paint.
            described(widget, right).performClick();
            described(panel, "Ventilação do banco · Passageiro · Nível 1").performClick();
            check(host.commands.isEmpty(), "O toque usou a disponibilidade anterior à temperatura desligada");

            ui.setSignal(NativePanelClimate.POWER, "0");
            panel.paint(false);
            for (String key : new String[]{unlock, vent}) {
                CompoundButton pref = panel.findViewWithTag("climate:setting:" + key);
                check(pref.isEnabled() && !pref.isChecked() && pref.getText().toString().contains("Impulse"),
                        "A preferência do Impulse deve continuar acessível com o ar desligado");
                pref.performClick();
            }
            check(host.commands.equals(Arrays.asList(unlock + "=0", vent + "=1")),
                    "As preferências não devem ligar o ar nem alterar um banco diretamente");
        } finally { ui.release(); }
    }

    private static void checkClimateCommands(Context context) {
        FakeHost host = new FakeHost();
        host.wideClimate = true;
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelClimate.POWER, " 1 ");
            ui.setSignal(NativePanelClimate.DRIVER, "22");
            String[][] toggles = {
                    {"car.hvac.cycle_mode", "Recircular o ar", "0"},
                    {"car.hvac.auto_enable", "AUTO", "1"},
                    {"car.hvac.ac_enable", "A/C", "0"},
                    {"car.hvac.sync_enable", "SYNC", "1"},
                    {"car.hvac.front_defrost_enable", "Para-brisa", "0"},
                    {"car.hvac.rear_defrost_enable", "Vidro traseiro", "1"},
                    {"car.hvac.anion_enable", "Ionizador", "1"},
                    {"car.hvac.aqs_enable", "Qualidade do ar", "0"},
                    {"car.hvac.setting.auto_defrost_enable", "", "1"},
                    {"car.hvac.setting.limit_enable", "", "0"},
                    {"app.impulse.max_ac_on_unlock", "", "1"},
                    {"app.impulse.seat_vent_with_ac", "", "0"}
            };
            for (String[] item : toggles) ui.setSignal(item[0], " " + item[2] + "\n");
            String driver = "car.comfort_setting.driver_seat_ventilation_level";
            String passenger = "car.comfort_setting.passenger_seat_ventilation_level";
            ui.setSignal("car.comfort_setting.seat_ventilation_max_level", "{2,3}");
            ui.setSignal(driver, "2");
            ui.setSignal(passenger, "0");
            String curve = "car.hvac.setting.comfort_curve";
            ui.setSignal(curve, " 1 ");
            NativePanels.Panel panel = ui.createPopup("climate", null);
            panel.paint(true);
            View recirc = described(panel, "Recircular o ar");
            View face = described(panel, "Rosto");
            check(recirc.isEnabled() && face.isEnabled(), "Faltam os controles de circulação");
            ui.setSignal(NativePanelClimate.DRIVER, "-1");
            // A release can arrive after the off signal but before the next paint.
            recirc.performClick();
            face.performClick();
            check(host.commands.isEmpty(), "Temperatura desligada permitiu alterar a circulação");
            panel.paint(false);
            for (String label : new String[]{"Recircular o ar", "AUTO", "SYNC", "Para-brisa", "Vidro traseiro", "Rosto"}) {
                View control = described(panel, label);
                check(!control.isEnabled() && !control.isSelected(), "Controle ativo com o ar desligado: " + label);
            }
            check(described(panel, "A/C").isEnabled(), "O A/C deve continuar disponível");
            ui.setSignal(NativePanelClimate.DRIVER, "22");
            panel.paint(false);
            for (String[] item : toggles) {
                String key = item[0], before = item[2];
                View button = item[1].isEmpty() ? panel.findViewWithTag("climate:setting:" + key)
                        : described(panel, item[1]);
                check(button != null && button.isEnabled(), "Controle indisponível: " + key);
                if (key.equals("car.hvac.cycle_mode")) check(button.isSelected(), "0 indica recirculação");
                if (!item[1].isEmpty()) {
                    ui.setSignal(key, "1".equals(before) ? "0" : "1");
                    button.performClick();
                    check(host.commands.isEmpty() && !ui.awaiting(key),
                            "Leitura recebida antes da pintura inverteu o comando " + key);
                    ui.setSignal(key, before);
                    panel.paint(false);
                }
                check(button.performClick() && ui.awaiting(key), "Pedido ausente: " + key);
                check(button.performClick(), "Segundo toque ignorado: " + key);
                check(host.commands.equals(Arrays.asList(key + ("1".equals(before) ? "=0" : "=1"), key + "=" + before)),
                        "O segundo toque deve inverter o valor pendente: " + host.commands);
                ui.setSignal(key, before);
                check(!ui.awaiting(key), "Confirmação ignorada: " + key);
                host.commands.clear();
            }
            View left = described(panel, "Ventilação do banco · Motorista · Nível 2");
            View right = described(panel, "Ventilação do banco · Passageiro · Nível 0");
            check(left != null && right != null && left.performClick() && right.performClick()
                    && left.performClick() && right.performClick(), "Controles dos bancos ausentes");
            check(host.commands.equals(Arrays.asList(driver + "=3", passenger + "=1", driver + "=0", passenger + "=2")),
                    "Níveis dos bancos não são independentes: " + host.commands);
            host.commands.clear();
            for (String name : new String[]{"Eco", "Padrão", "Forte"}) {
                ArrayList<View> matches = new ArrayList<>();
                panel.findViewsWithText(matches, name, View.FIND_VIEWS_WITH_TEXT);
                check(matches.size() == 1, "Opção de conforto ausente: " + name);
                View button = matches.get(0);
                if ("Eco".equals(name)) check(button.isSelected(), "Curva Eco não selecionada");
                check(button.performClick(), "Opção não acionou: " + name);
            }
            check(host.commands.equals(Arrays.asList(curve + "=1", curve + "=2", curve + "=3")),
                    "Curvas de conforto incorretas: " + host.commands);
            host.commands.clear();
            for (String mode : new String[]{"Rosto", "Rosto e pés", "Pés", "Pés e para-brisa"}) {
                View button = described(panel, mode);
                check(button != null && button.isEnabled() && button.performClick(), "Saída de ar ausente " + mode);
            }
            check(host.commands.equals(Arrays.asList("car.hvac.blower_mode=0", "car.hvac.blower_mode=1",
                    "car.hvac.blower_mode=2", "car.hvac.blower_mode=3")), "Saídas de ar incorretas " + host.commands);
        } finally {
            ui.release();
        }
    }

    private static void checkFanStepsWhileOff(Context context) {
        for (String level : new String[]{"0", "3"}) {
            FakeHost host = new FakeHost();
            NativePanels ui = new NativePanels(context, host);
            try {
                ui.setForeground(true);
                ui.setSignal(NativePanelClimate.POWER, "0");
                ui.setSignal(NativePanelClimate.FAN, level);
                NativePanels.Panel panel = ui.createPopup("climate", null);
                panel.paint(true);
                View start = described(panel, "Ligar climatização");
                check(start != null && start.performClick(), "Botão de ligar ausente");
                List<String> expected = new ArrayList<>();
                expected.add("car.hvac.power_mode=1");
                if ("0".equals(level)) expected.add("car.hvac.fan_speed=1");
                check(host.commands.equals(expected), "Ventilação ao ligar " + level + " " + host.commands);
            } finally {
                ui.release();
            }
        }
        for (boolean increase : new boolean[]{true, false}) {
            FakeHost host = new FakeHost();
            NativePanels ui = new NativePanels(context, host);
            try {
                ui.setForeground(true);
                ui.setSignal(NativePanelClimate.POWER, "0");
                ui.setSignal(NativePanelClimate.FAN, "3");
                NativePanels.Panel panel = ui.createPopup("climate", null);
                panel.paint(true);
                NativePanelClimateFan fan = (NativePanelClimateFan) described(panel, "Nível de ventilação");
                check(fan.getProgress() == 0, "O ventilador desligado mantém a escala apagada");
                described(panel, increase ? "Aumentar ventilação" : "Diminuir ventilação").performClick();
                check(host.commands.equals(Arrays.asList(NativePanelClimate.POWER + "=1")),
                        "O toque liga o clima antes de enviar o nível após a pausa");
                check((increase ? "4" : "2").equals(ui.value(NativePanelClimate.FAN, "")),
                        "O ajuste deve partir do nível informado pelo veículo mesmo com o clima desligado");
            } finally {
                ui.release();
            }
        }
    }

    private static void checkInterruptedDrag(Context context) {
        for (String key : new String[]{NativePanelClimate.DRIVER, NativePanelClimate.PASS, NativePanelClimate.FAN}) {
            FakeHost host = new FakeHost();
            NativePanels ui = new NativePanels(context, host);
            try {
                ui.setForeground(true);
                boolean fan = NativePanelClimate.FAN.equals(key);
                boolean driver = NativePanelClimate.DRIVER.equals(key);
                ui.setSignal(NativePanelClimate.POWER, "1");
                ui.setSignal(NativePanelClimate.DRIVER, "22");
                ui.setSignal(NativePanelClimate.PASS, "22");
                ui.setSignal(NativePanelClimate.SYNC, "1");
                ui.setSignal(NativePanelClimate.FAN, "3");
                NativePanels.Panel panel = ui.createPopup("climate", null);
                panel.paint(true);
                int width = ui.dp(900), height = ui.dp(600);
                panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                panel.layout(0, 0, width, height);
                View control = described(panel, fan ? "Nível de ventilação" : driver ? "MOTORISTA 22°" : "PASSAGEIRO 22°");
                for (boolean reconnect : new boolean[]{false, true}) {
                    long down = SystemClock.uptimeMillis();
                    ui.setSignal(NativePanelClimate.POWER, "1");
                    if (fan) {
                        touch(control, down, 0, MotionEvent.ACTION_DOWN, 0);
                        touch(control, down, 16, MotionEvent.ACTION_MOVE, control.getWidth() * .65f);
                    } else {
                        dragTemperature(control, down, 0, MotionEvent.ACTION_DOWN, 0);
                        dragTemperature(control, down, 16, MotionEvent.ACTION_MOVE, ui.dp(100));
                    }
                    if (reconnect) ui.resetVehicleSession();
                    ui.setSignal(NativePanelClimate.POWER, "0");
                    if (fan) touch(control, down, 32, MotionEvent.ACTION_UP, control.getWidth() * .65f);
                    else dragTemperature(control, down, 32, MotionEvent.ACTION_UP, ui.dp(100));
                    if (reconnect) check(host.commands.isEmpty(), "Gesto antigo enviado na nova sessão: " + host.commands);
                    else check(host.commands.equals(Arrays.asList(key + (fan ? "=5" : "=23.0"))),
                            "Soltar deve enviar só o ajuste sem religar o ar: " + host.commands);
                    host.commands.clear();
                }
            } finally { ui.release(); }
        }
    }

    private static void checkTemperatureDrag(Context context) {
        FakeHost host = new FakeHost();
        NativePanels ui = new NativePanels(context, host);
        try {
            ui.setForeground(true);
            ui.setSignal(NativePanelClimate.POWER, "1");
            ui.setSignal(NativePanelClimate.PASS, "22.0");
            ui.setSignal(NativePanelClimate.SYNC, "1");
            ui.setSignal(NativePanelClimate.DRIVER, "22.0");
            ui.setSignal(NativePanelClimate.FAN, "3");
            NativePanels.Panel panel = ui.createPopup("climate", null);
            panel.paint(true);
            int width = ui.dp(900), height = ui.dp(600);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, width, height);
            View driver = described(panel, "MOTORISTA 22°");
            View passenger = described(panel, "PASSAGEIRO 22°");
            check(driver != null && passenger != null, "As duas temperaturas devem começar sincronizadas");

            long down = SystemClock.uptimeMillis();
            dragTemperature(driver, down, 0, MotionEvent.ACTION_DOWN, 0);
            dragTemperature(driver, down, 16, MotionEvent.ACTION_MOVE, ui.dp(22));
            check("MOTORISTA 22°".contentEquals(driver.getContentDescription()),
                    "Menos de meio passo desloca o rolete sem trocar a temperatura");
            dragTemperature(driver, down, 24, MotionEvent.ACTION_MOVE, ui.dp(50));
            check("PASSAGEIRO 22,5°".contentEquals(passenger.getContentDescription()),
                    "Um passo visual deve ajustar meio grau");
            dragTemperature(driver, down, 32, MotionEvent.ACTION_MOVE, ui.dp(100));
            check("PASSAGEIRO 23°".contentEquals(passenger.getContentDescription()),
                    "O passageiro deve acompanhar antes de soltar");
            check(host.commands.isEmpty(), "A prévia não deve enviar comandos");
            dragTemperature(driver, down, 48, MotionEvent.ACTION_CANCEL, ui.dp(100));
            check("PASSAGEIRO 22°".contentEquals(passenger.getContentDescription())
                    && "MOTORISTA 22°".contentEquals(driver.getContentDescription()),
                    "Cancelar deve restaurar as duas temperaturas");
            check(host.commands.isEmpty(), "Cancelar não deve enviar nenhum comando");

            View up = described(panel, "MOTORISTA aumentar temperatura");
            down = SystemClock.uptimeMillis();
            dragTemperature(up, down, 0, MotionEvent.ACTION_DOWN, 0);
            dragTemperature(up, down, 16, MotionEvent.ACTION_MOVE, ui.dp(100));
            dragTemperature(up, down, 32, MotionEvent.ACTION_UP, ui.dp(100));
            check(host.commands.equals(Arrays.asList(NativePanelClimate.DRIVER + "=23.0")),
                    "Soltar deve enviar só o ajuste do motorista");
            check("PASSAGEIRO 23°".contentEquals(passenger.getContentDescription()),
                    "O passageiro deve manter o valor após soltar");

            View minus = described(panel, "Diminuir ventilação");
            NativePanelClimateFan fan = (NativePanelClimateFan) described(panel, "Nível de ventilação");
            int targetX = fan.getLeft() - minus.getLeft() + fan.getWidth() * 4 / 7 + 2;
            int centerX = minus.getWidth() / 2;
            down = SystemClock.uptimeMillis();
            touch(minus, down, 0, MotionEvent.ACTION_DOWN, centerX);
            check(fan.getProgress() == 3, "Pressionar antes do arraste mantém a ventoinha no nível confirmado");
            touch(minus, down, 16, MotionEvent.ACTION_MOVE, targetX);
            check(fan.getProgress() == 5 && host.commands.size() == 1,
                    "O arraste iniciado pelo botão deve atualizar apenas a prévia do ventilador");
            touch(minus, down, 32, MotionEvent.ACTION_UP, targetX);
            check(host.commands.equals(Arrays.asList(NativePanelClimate.DRIVER + "=23.0",
                    NativePanelClimate.FAN + "=5")), "Soltar na faixa grava somente o nível final");

            ui.setSignal(NativePanelClimate.FAN, "5");
            panel.paint(false);
            host.commands.clear();
            down = SystemClock.uptimeMillis();
            touch(fan, down, 0, MotionEvent.ACTION_DOWN, 0);
            touch(fan, down, 16, MotionEvent.ACTION_MOVE, fan.getWidth() * .3f);
            ui.setSignal("car.hvac.fan_speed_range", "4");
            ui.setSignal(NativePanelClimate.FAN, "1");
            panel.paint(false);
            check(fan.getMax() == 4 && fan.getProgress() == 3 && host.commands.isEmpty(),
                    "A escala tardia deve preservar a prévia sem aplicar o nível recebido");
            touch(fan, down, 32, MotionEvent.ACTION_MOVE, fan.getWidth() * .45f);
            touch(fan, down, 48, MotionEvent.ACTION_UP, fan.getWidth() * .45f);
            check(host.commands.equals(Arrays.asList(NativePanelClimate.FAN + "=2")),
                    "O último movimento deve usar a nova escala de ventilação");

            ui.setSignal(NativePanelClimate.FAN, "2");
            ui.setSignal(NativePanelClimate.DRIVER, "23.0");
            ui.setSignal("car.hvac.front_temperature_range", "{18,30}");
            ui.setSignal(NativePanelClimate.POWER, "0");
            ui.setSignal(NativePanelClimate.FAN, "0");
            ui.setSignal(NativePanelClimate.DRIVER, "-1");
            panel.paint(false);
            host.commands.clear();
            for (int distance : new int[]{15, 100}) {
                down = SystemClock.uptimeMillis();
                dragTemperature(driver, down, 0, MotionEvent.ACTION_DOWN, 0);
                dragTemperature(driver, down, 16, MotionEvent.ACTION_MOVE, ui.dp(distance));
                dragTemperature(driver, down, 32, MotionEvent.ACTION_UP, ui.dp(distance));
                if (distance == 15) check(host.commands.isEmpty(), "Menos de meio passo não deve ligar o ar");
            }
            check(host.commands.equals(Arrays.asList(NativePanelClimate.POWER + "=1",
                    NativePanelClimate.FAN + "=1", NativePanelClimate.DRIVER + "=18.0")),
                    "O arraste a partir de −1 deve ligar no limite inferior: " + host.commands);
            panel.paint(false);
            check("PASSAGEIRO 18°".contentEquals(passenger.getContentDescription()),
                    "SYNC deve espelhar o limite sem outro comando");
        } finally {
            ui.release();
        }
    }

    private static View described(View root, String text) {
        if (root.getContentDescription() != null && text.contentEquals(root.getContentDescription())) return root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = described(group.getChildAt(i), text);
            if (found != null) return found;
        }
        return null;
    }

    private static void dragTemperature(View view, long down, long elapsed, int action, float offset) {
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, action,
                view.getWidth() * .5f, view.getHeight() * .5f + offset, 0);
        try {
            view.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static void gesture(NativePanelClimateFan fan, int finish) {
        long down = SystemClock.uptimeMillis();
        touch(fan, down, 0, MotionEvent.ACTION_DOWN, 40);
        touch(fan, down, 16, MotionEvent.ACTION_MOVE, 190);
        touch(fan, down, 32, finish, 190);
    }

    private static void touch(View view, long down, long elapsed, int action, float x) {
        MotionEvent event = MotionEvent.obtain(down, down + elapsed, action, x, 28, 0);
        try {
            view.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    // A pending control may disappear during a desktop switch. Exercise a
    // real attached View so the animator and detach listener run on Android.
    private static void verifyPendingIndicator(Instrumentation instrumentation, NativeHome home) {
        for (NativePanelClimatePending.Phase phase : new NativePanelClimatePending.Phase[]{
                NativePanelClimatePending.Phase.WAITING, NativePanelClimatePending.Phase.RETRY}) {
            AtomicReference<View> view = new AtomicReference<>();
            AtomicReference<NativePanelClimatePulse> pulse = new AtomicReference<>();
            AtomicReference<NativePanels> fixture = new AtomicReference<>();
            try {
                onMain(instrumentation, () -> {
                    NativePanels ui = new NativePanels(home.getContext(), new FakeHost());
                    fixture.set(ui);
                    ui.setForeground(true);
                    View indicator = new View(home.getContext());
                    view.set(indicator);
                    pulse.set(new NativePanelClimatePulse(indicator, ui));
                    home.addView(indicator, new FrameLayout.LayoutParams(32, 32));
                });
                instrumentation.waitForIdleSync();
                AtomicBoolean feedback = new AtomicBoolean();
                AtomicReference<Float> firstAlpha = new AtomicReference<>();
                long deadline = SystemClock.uptimeMillis() + 3000;
                do {
                    onMain(instrumentation, () -> {
                        pulse.get().show(phase);
                        float alpha = view.get().getAlpha();
                        boolean animated = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
                        if (!animated) {
                            float expected = phase == NativePanelClimatePending.Phase.RETRY ? .65f : .8f;
                            check(Math.abs(alpha - expected) < .001f, "Incorrect static climate indicator");
                            feedback.set(true);
                        } else if (alpha > 0 && alpha < .98f) {
                            // A frozen first frame is visible but never pulses.
                            if (firstAlpha.get() == null) firstAlpha.set(alpha);
                            else feedback.set(Math.abs(alpha - firstAlpha.get()) > .02f);
                        }
                        if (feedback.get()) {
                            Log.i("NativeClimateCheck", phase + " animated=" + animated
                                    + " first=" + firstAlpha.get() + " alpha=" + alpha);
                        }
                    });
                    if (!feedback.get()) SystemClock.sleep(30);
                } while (!feedback.get() && SystemClock.uptimeMillis() < deadline);
                check(feedback.get(), "Missing or frozen climate feedback for " + phase);
                onMain(instrumentation, () -> {
                    home.removeView(view.get());
                    check(view.get().getAlpha() == 1f, "Detached control retained pending opacity");
                    pulse.get().show(phase);
                    check(view.get().getAlpha() == 1f, "Detached control restarted pending feedback");
                    pulse.get().show(NativePanelClimatePending.Phase.NONE);
                });
            } finally {
                onMain(instrumentation, () -> {
                    if (view.get() != null && view.get().getParent() == home) home.removeView(view.get());
                    if (fixture.get() != null) fixture.get().release();
                });
            }
        }
    }

    private static void onMain(Instrumentation instrumentation, Runnable work) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try {
                work.run();
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        if (failure.get() != null) throw new AssertionError("O teste isolado de climatização falhou", failure.get());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class FakeHost extends NativePanelTestHost {
        final ArrayList<String> commands = new ArrayList<>();
        final ArrayList<String> actions = new ArrayList<>();
        final ArrayList<String> cards = new ArrayList<>();
        boolean wideClimate;

        boolean allowed = true;
        @Override public boolean requestVehicleControl() { return allowed; }
        @Override public void onCommand(String key, String value) { commands.add(key + "=" + value); }
        @Override public void onAction(String action) { actions.add(action); }
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) { cards.add(type); }
        @Override public String read(String key) { return ""; }
        // The instrumented APK cannot call desugared default methods removed by R8.
        @Override public void onPanelChanged() {}
        @Override public String pref(String key, String fallback) { return fallback; }
        @Override public String legacyPreference(String key, String fallback) {
            return wideClimate && "h6_climate_popup_wide".equals(key) ? "1" : fallback;
        }
        @Override public void put(String key, Object value) {}
        @Override public TripBridge trips() { return null; }
        @Override public MediaTrack media() { return null; }
        @Override public android.graphics.Bitmap mediaArt() { return null; }
        @Override public android.graphics.drawable.Drawable sourceIcon(String pkg, String label) { return null; }
        @Override public boolean canPrompt() { return false; }
        @Override public boolean copyAudioLevels(float[] levels) { return false; }
        @Override public void onGraphLayoutChanged() {}
    }
}
