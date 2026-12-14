package com.havalh6.viewer;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

/** Exercises the widget topology and local playback state with synthetic tracks. */
public final class NativeMediaWidgetCheck {
    private NativeMediaWidgetCheck() {}

    public static void verify(Instrumentation instrumentation, MainActivity activity) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            try { verifyOnMain(activity); }
            catch (Throwable error) { failure.set(error); }
        });
        if (failure.get() != null) throw new AssertionError("Falha no widget de mídia", failure.get());
    }

    private static void verifyOnMain(MainActivity activity) throws Exception {
        ViewGroup content = activity.findViewById(android.R.id.content);
        FrameLayout fixture = new FrameLayout(activity);
        fixture.setAlpha(0f);
        content.addView(fixture, new ViewGroup.LayoutParams(1, 1));
        Bitmap artwork = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        artwork.eraseColor(0xffff2a81);
        Bitmap newerCover = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        newerCover.eraseColor(0xff00f122);
        FakeHost host = new FakeHost(artwork);
        NativePanels ui = new NativePanels(activity, host);
        try {
            ui.setForeground(true);
            NativePanels.Panel compact = widget(ui, fixture, 1, 1, 192, 174);
            NativePanels.Panel wide = widget(ui, fixture, 2, 1, 400, 174);
            NativePanels.Panel tall = widget(ui, fixture, 1, 2, 192, 354);
            check(described(compact, "Próxima faixa") == null && described(compact, "Letra") == null,
                    "1×1 deve oferecer só o comando de tocar/pausar");
            View emptyPlay = require(described(wide, "Reproduzir"), "play sem faixa");
            check(!emptyPlay.isEnabled(), "Player sem faixa deve manter transportes desabilitados");
            emptyPlay.performClick();
            check(host.actions.isEmpty(), "Transporte desabilitado não deve enviar comandos");
            require(wide.findViewWithTag("media:widget"), "corpo sem faixa").performClick();
            check(host.actions.equals(Collections.singletonList("openMediaApp")), "Sem faixa, o corpo abre o app padrão");
            host.actions.clear();

            JSONObject pending = new JSONObject().put("playing", true).put("hasTrack", false);
            ui.setSignal("app.viewer.media", pending.toString());
            paint(compact, wide, tall);
            for (NativePanels.Panel panel : new NativePanels.Panel[]{compact, wide, tall}) {
                View pendingPause = require(described(panel, "Pausar"), "pausa antes dos metadados");
                check(!pendingPause.isEnabled(), "Tocar sem metadados não deve habilitar o transporte");
                pendingPause.performClick();
            }
            check(host.actions.isEmpty(), "A pausa sem metadados não deve enviar comandos");
            ui.setSignal("app.viewer.media", pending.put("playing", false).toString());
            paint(compact, wide, tall);
            check(!require(described(wide, "Reproduzir"), "pausa sem faixa").isEnabled(),
                    "A pausa externa deve trocar o ícone sem habilitar o transporte");

            ui.setSignal("app.viewer.media", new JSONObject().put("needsListener", true).toString());
            paint(compact, wide, tall);
            for (NativePanels.Panel panel : new NativePanels.Panel[]{compact, wide, tall}) {
                require(panel.findViewWithTag("media:widget"), "corpo sem permissão").performClick();
                View permission = require(panel.findViewWithTag("media:access"), "ação de permissão");
                check(permission.isShown() && permission.isClickable() && permission.isFocusable(),
                        "O pedido de acesso deve ser uma ação própria, visível e acessível");
                permission.performClick();
                check(host.actions.equals(java.util.Arrays.asList("openMediaApp", "openNotificationAccess")),
                        "O corpo abre o app padrão e só a ação de permissão abre Notificações");
                host.actions.clear();
            }

            JSONObject track = new JSONObject().put("title", "Faixa exemplo").put("artist", "Artista")
                    .put("packageName", "example.synthetic.player").put("appLabel", "Player sintético")
                    .put("hasTrack", true).put("playing", true).put("canLaunch", true)
                    .put("positionMs", 0).put("durationMs", 60_000);
            ui.setSignal("app.viewer.media", track.toString());
            paint(compact, wide, tall);
            View trackTitle = require(wide.findViewWithTag("media:access"), "título após obter permissão");
            check(!trackTitle.isClickable() && !trackTitle.isFocusable(),
                    "O título da faixa não deve oferecer acesso quando a permissão já está ativa");
            View previous = require(described(wide, "Faixa anterior"), "faixa anterior");
            View pause = require(described(wide, "Pausar"), "pausar");
            View next = require(described(wide, "Próxima faixa"), "próxima faixa");
            View toggle = require(described(wide, "Letra"), "letra");
            for (View control : new View[]{previous, pause, next, toggle}) {
                Rect target = new Rect(0, 0, control.getWidth(), control.getHeight());
                wide.offsetDescendantRectToMyCoords(control, target);
                check(NativeDesktopView.interactiveChild(wide, target.exactCenterX(), target.exactCenterY(), false),
                        "O desktop interceptou " + control.getContentDescription());
            }
            check(previous.getParent() == pause.getParent() && next.getParent() == toggle.getParent()
                            && previous.getRight() <= pause.getLeft() && pause.getRight() <= next.getLeft()
                            && next.getRight() <= toggle.getLeft(), "Transportes e Letra devem compartilhar o rodapé horizontal");
            previous.performClick();
            pause.performClick();
            next.performClick();
            check(host.actions.equals(java.util.Arrays.asList("mediaPrev", "mediaPlayPause", "mediaNext")),
                    "Os três transportes devem usar suas ações originais");
            host.actions.clear();

            View art = require(tall.findViewWithTag("media:artwork"), "arte");
            check(!NativeDesktopView.interactiveChild(tall, tall.getWidth() * .5f, tall.getHeight() * .125f, false),
                    "A capa bloqueou a troca de área ou a edição");
            Rect titleRect = new Rect(0, 0, trackTitle.getWidth(), trackTitle.getHeight());
            wide.offsetDescendantRectToMyCoords(trackTitle, titleRect);
            check(!NativeDesktopView.interactiveChild(wide, titleRect.exactCenterX(), titleRect.exactCenterY(), false),
                    "O título bloqueou a troca de área ou a edição");
            check(tall.findViewWithTag("media:widget") == tall && tall.isClickable()
                            && !((View) art.getParent()).isClickable(),
                    "A capa deve deixar o corpo receber edição e swipe, sem virar um controle independente");
            View progress = require(tall.findViewWithTag("media:progress"), "progresso");
            check(art.getHeight() == tall.getHeight() && progress.getVisibility() == View.VISIBLE,
                    "A capa fechada deve preencher o widget e mostrar o progresso");
            require(tall.findViewWithTag("media:widget"), "corpo com faixa").performClick();
            check(host.actions.equals(Collections.singletonList("openMediaApp")), "A faixa abre a sua fonte");
            host.actions.clear();

            ui.setSignal("app.viewer.mediaPosition", "30000");
            checkProgress(progress, 50);
            track.put("playing", false);
            ui.setSignal("app.viewer.media", track.toString());
            paint(compact, wide, tall);
            check(described(wide, "Reproduzir") != null, "O botão não refletiu a pausa publicada");
            checkProgress(progress, 50);
            ui.setSignal("app.viewer.mediaPosition", "12000");
            checkProgress(progress, 20);
            toggle.performClick();
            paint(compact, wide, tall);
            ViewGroup lyrics = (ViewGroup) require(tall.findViewWithTag("media:lyrics"), "letras");
            check(lyrics.getVisibility() == View.VISIBLE && progress.getVisibility() == View.GONE,
                    "Letras devem substituir metadados e progresso também nos outros tamanhos");
            check(lyrics.isVerticalFadingEdgeEnabled() && lyrics.getHeight() > 0
                            && lyrics.getVerticalFadingEdgeLength() == Math.round(lyrics.getHeight() * .22f),
                    "As bordas da letra devem desaparecer nos 22% superiores e inferiores");
            check(toggle.isSelected() && art.getHeight() == ui.dp(140), "Letra selecionada deve expor a capa de 140 dp");
            check(host.actions.equals(Collections.singletonList("mediaRequestLyrics")), "Abrir Letras solicita uma única faixa");
            checkBannerPixels(art);

            String key = "Faixa exemplo\u0001Artista";
            ui.setSignal("app.viewer.lyrics", answer(key, "[00:01.00]Primeira linha\n[00:04.00]Segunda linha\n[00:07.00]"
                    + "\n[00:10.00]Uma linha de contexto que precisa ocupar vários espaços no cartão estreito durante a reprodução", true));
            paint(compact, wide, tall);
            ui.setSignal("app.viewer.mediaPosition", "4000");
            paint(compact, wide, tall);
            TextView current = (TextView) lyrics.getChildAt(2);
            check("Segunda linha".contentEquals(current.getText()) && current.getMaxLines() == 3,
                    "A posição deve selecionar a linha em destaque e permitir três linhas no widget alto");
            check("♪".contentEquals(((TextView) lyrics.getChildAt(3)).getText()), "Pausas instrumentais devem usar uma nota");
            check(Math.abs(current.getTop() + current.getBottom() - lyrics.getHeight()) <= 1,
                    "O verso ativo deve ficar no centro mesmo quando o contexto quebra em várias linhas");
            ui.setSignal("app.viewer.mediaPosition", "1500");
            check("Primeira linha".contentEquals(current.getText()), "Seek externo em pausa deve atualizar a letra");

            host.actions.clear();
            ui.setSignal("app.viewer.media", new JSONObject().put("hasTrack", false).toString());
            paint(compact, wide, tall);
            check(!"Primeira linha".contentEquals(current.getText()), "A interrupção deve ocultar o verso anterior");
            ui.setSignal("app.viewer.media", new JSONObject(track.toString()).put("positionMs", 4000).toString());
            paint(compact, wide, tall);
            check("Segunda linha".contentEquals(current.getText()) && host.actions.isEmpty(),
                    "Retomar a faixa deve sincronizar a letra sem nova consulta");
            ViewGroup wideLyrics = (ViewGroup) require(wide.findViewWithTag("media:lyrics"), "letras largas");
            check("Segunda linha".contentEquals(((TextView) wideLyrics.getChildAt(2)).getText()),
                    "Os dois tamanhos devem retomar no mesmo verso");

            String wrapped = "Um verso comprido precisa de espaço para continuar legível no cartão estreito";
            ui.setSignal("app.viewer.lyrics", answer(key,
                    "[00:01.00]" + wrapped + "\n[00:04.00]" + wrapped + "\n[00:07.00]" + wrapped
                            + "\n[00:10.00]" + wrapped + "\n[00:13.00]" + wrapped, true));
            ui.setSignal("app.viewer.mediaPosition", "7000");
            paint(compact, wide, tall);
            TextView earlier = (TextView) lyrics.getChildAt(1);
            check(earlier.getLineCount() == 3 && current.getLineCount() == 3,
                    "A faixa deve acionar o caso de versos seguidos com três linhas");
            int textHeight = current.getLayout().getLineBottom(2)
                    + current.getCompoundPaddingTop() + current.getCompoundPaddingBottom();
            check(current.getHeight() >= textHeight && current.getTop() >= 0
                            && current.getBottom() <= lyrics.getHeight(),
                    "Versos anteriores não podem cortar o verso ativo no widget estreito");
            check(Math.abs(current.getTop() + current.getBottom() - lyrics.getHeight()) <= 1,
                    "O verso ativo completo deve continuar centralizado");

            host.actions.clear();
            check(lyrics.isClickable(), "Tocar nas letras deve consumir o gesto");
            lyrics.performClick();
            check(host.actions.isEmpty(), "Tocar numa letra pronta não deve abrir o player");
            ui.setSignal("app.viewer.lyrics", answer(key, "", false));
            paint(compact, wide, tall);
            check(current.getText().toString().contains("toque para tentar de novo"), "Falha temporária deve oferecer nova tentativa");
            lyrics.performClick();
            check(host.actions.equals(Collections.singletonList("mediaRequestLyrics")), "Retry deve solicitar a letra, sem abrir o player");

            toggle.performClick();
            paint(compact, wide, tall);
            check(!toggle.isSelected() && lyrics.getVisibility() == View.GONE && art.getHeight() == tall.getHeight()
                    && progress.getVisibility() == View.VISIBLE, "Fechar Letras deve restaurar capa, metadados e progresso");

            host.actions.clear();
            JSONObject other = new JSONObject(track.toString()).put("title", "Outra faixa");
            ui.setSignal("app.viewer.media", other.toString());
            ui.setSignal("app.viewer.lyrics", answer(key, "[00:00]Letra recuperada", true));
            paint(compact, wide, tall);
            check(lyrics.getVisibility() == View.GONE && host.actions.isEmpty(),
                    "Uma resposta atrasada não deve abrir a letra nem buscar a faixa seguinte");
            ui.setSignal("app.viewer.media", track.toString());
            toggle.performClick();
            paint(compact, wide, tall);
            check("Letra recuperada".contentEquals(current.getText()) && host.actions.isEmpty(),
                    "Voltar à faixa deve mostrar a resposta recebida com Letras fechadas");
            toggle.performClick();
            paint(compact, wide, tall);

            JSONObject projection = track.put("appLabel", "Outra fonte").put("packageName", "test.player.projection")
                    .put("canLaunch", false);
            host.actions.clear();
            host.artwork = newerCover;
            ui.setSignal("app.viewer.media", projection.toString());
            paint(compact, wide, tall);
            checkProgress(progress, 0);
            View chip = require(tall.findViewWithTag("media:source"), "fonte");
            check("Outra fonte".contentEquals(chip.getContentDescription()), "Chip ficou preso à fonte anterior");
            require(tall.findViewWithTag("media:widget"), "corpo de fonte fechada").performClick();
            check(host.actions.isEmpty(), "Fonte sem launcher não deve abrir o app padrão");
            if (animationEnabled() && art.getGlobalVisibleRect(new Rect())) {
                check(Color.red(artPixel(art)) > Color.green(artPixel(art)), "A capa anterior deve iniciar a transição");
            }
            fixture.removeView(tall);
            check(Color.green(artPixel(art)) > Color.red(artPixel(art)), "A capa nova deve permanecer após cancelar a transição");
        } finally {
            content.removeView(fixture);
            ui.release();
            artwork.recycle();
            newerCover.recycle();
        }
    }

    private static void checkProgress(View progress, int percent) {
        AccessibilityNodeInfo info = progress.createAccessibilityNodeInfo();
        try {
            check(info.getRangeInfo() != null && info.getRangeInfo().getCurrent() == percent
                            && info.getRangeInfo().getMax() == 100,
                    "O progresso deveria indicar " + percent + "%");
            check(!progress.isClickable() && !info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS),
                    "A barra só informa a posição da fonte");
        } finally { info.recycle(); }
    }

    private static boolean animationEnabled() {
        return Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled();
    }

    private static int artPixel(View art) {
        Bitmap pixels = Bitmap.createBitmap(art.getWidth(), art.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            art.draw(new Canvas(pixels));
            return pixels.getPixel(art.getWidth() / 2, 5);
        } finally { pixels.recycle(); }
    }

    private static NativePanels.Panel widget(NativePanels ui, FrameLayout parent, int columns, int rows,
                                            int width, int height) throws Exception {
        JSONObject item = new JSONObject().put("id", "synthetic-media").put("type", "media")
                .put("w", columns).put("h", rows);
        JSONObject left = new JSONObject().put("use", "widgets").put("items", new JSONArray().put(item));
        JSONObject layout = new JSONObject().put("version", 2).put("appCar", new JSONObject().put("left", left));
        JSONObject desktop = new JSONObject().put("id", "synthetic-desktop").put("widgetLayout", layout);
        String config = new JSONObject().put("version", 4).put("desktops", new JSONArray().put(desktop)).toString();
        NativeDesktopStore store = new NativeDesktopStore(config, "", "");
        NativePanels.Panel panel = (NativePanels.Panel) ui.createWidget(store.active().widget("media"));
        parent.addView(panel, new FrameLayout.LayoutParams(ui.dp(width), ui.dp(height)));
        paint(panel);
        return panel;
    }

    private static void paint(NativePanels.Panel... panels) {
        for (NativePanels.Panel panel : panels) {
            panel.paint(false);
            ViewGroup.LayoutParams size = panel.getLayoutParams();
            panel.measure(View.MeasureSpec.makeMeasureSpec(size.width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(size.height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, size.width, size.height);
        }
    }

    private static void checkBannerPixels(View art) {
        Bitmap pixels = Bitmap.createBitmap(art.getWidth(), art.getHeight(), Bitmap.Config.ARGB_8888);
        try {
            art.draw(new Canvas(pixels));
            int x = art.getWidth() / 2;
            check(Color.alpha(pixels.getPixel(x, art.getHeight() / 4)) > 245,
                    "O topo da capa deve ficar opaco");
            check(Color.alpha(pixels.getPixel(x, art.getHeight() - 1)) < 20,
                    "A base da capa deve desaparecer gradualmente no tema");
        } finally { pixels.recycle(); }
    }

    private static String answer(String key, String lrc, boolean definitive) throws Exception {
        return new JSONObject().put("trackKey", key).put("lrc", lrc).put("definitive", definitive).toString();
    }

    private static View described(View root, String text) {
        if (root.getContentDescription() != null && text.contentEquals(root.getContentDescription())) return root;
        if (!(root instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) root;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = described(group.getChildAt(i), text);
            if (child != null) return child;
        }
        return null;
    }

    private static View require(View found, String name) {
        check(found != null, "Vista ausente: " + name);
        return found;
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }

    private static final class FakeHost extends NativePanelTestHost {
        final ArrayList<String> actions = new ArrayList<>();
        Bitmap artwork;
        FakeHost(Bitmap artwork) { this.artwork = artwork; }
        @Override public void onAction(String action) { actions.add(action); }
        @Override public void onCommand(String command, String value) {}
        @Override public void onOpening(int index, int percent, boolean manual) {}
        @Override public void onCard(String type) {}
        @Override public String read(String key) { return ""; }
        @Override public TripBridge trips() { return null; }
        @Override public MediaTrack media() { return null; }
        @Override public Bitmap mediaArt() { return artwork; }
        @Override public Drawable sourceIcon(String packageName, String label) { return null; }
        @Override public void onPanelChanged() {}
        @Override public String pref(String key, String fallback) { return fallback; }
        @Override public String legacyPreference(String key, String fallback) { return fallback; }
        @Override public void put(String key, Object value) {}
        @Override public boolean canPrompt() { return false; }
        @Override public boolean copyAudioLevels(float[] levels) { return false; }
        @Override public void onGraphLayoutChanged() {}
    }
}
