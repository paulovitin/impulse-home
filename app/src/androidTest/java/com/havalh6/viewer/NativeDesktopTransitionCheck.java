package com.havalh6.viewer;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;

/** Exercises Android paging with an isolated, offline desktop fixture. */
final class NativeDesktopTransitionCheck implements NativeDesktopView.Host {
    private static final String WALLPAPER = "assets/backgrounds/wallhaven-3kkrj9.jpg";
    private static final String MISSING = "assets/backgrounds/transition-test-missing.jpg";
    private final Instrumentation runner;
    private final MainActivity activity;
    private final String prefName = "desktop-transition-check-" + UUID.randomUUID();
    private final SharedPreferences prefs;
    private FrameLayout window;
    private FrameLayout popup;
    private NativeDesktopView desktop;
    private ImageView wallpaper;
    private int hostAccent;
    private int commits;
    private int settled;
    private int closes;
    private int indexAtPopupClose = -1;
    private int popupBackdropTaps;
    private int popupControlTaps;
    private int railUpdates;
    private float railAlpha = 1f;
    private boolean railRestoredWhilePaging;
    private boolean swipeChromeHidden;
    private int chromeOutMs;
    private int chromeInMs;
    private long down;
    private float startX;
    private float startY;

    private NativeDesktopTransitionCheck(Instrumentation runner, MainActivity activity) {
        this.runner = runner;
        this.activity = activity;
        prefs = activity.getSharedPreferences(prefName, Context.MODE_PRIVATE);
    }

    static void verify(Instrumentation runner, MainActivity activity, NativeHome home) throws Exception {
        NativeDesktopTransitionCheck check = new NativeDesktopTransitionCheck(runner, activity);
        String liveId = check.ui(() -> home.desktop.store.active().id);
        try {
            check.seed();
            check.mount();
            check.cancelAndReverse();
            check.interrupt();
            check.popupSwipe();
            check.shortRelease();
            check.twoFingerRelease();
            check.editorStripKeepsAVerticalDrag();
            check.programmaticAndDirectSwitch();
        } finally {
            check.close();
            require(liveId.equals(check.ui(() -> home.desktop.store.active().id)), "O cenário modificou a área real");
        }
    }

    private void seed() throws Exception {
        JSONObject clock = new JSONObject().put("type", "clock").put("id", "transition-clock")
                .put("x", 0).put("y", 0).put("w", 1).put("h", 1);
        JSONObject left = new JSONObject().put("use", "widgets").put("items", new JSONArray().put(clock));
        JSONObject layout = new JSONObject().put("version", 2).put("appCar", new JSONObject().put("left", left));
        JSONArray areas = new JSONArray().put(area("A", "wallpaper", WALLPAPER).put("widgetLayout", layout))
                .put(area("B", "wallpaper", MISSING)).put(area("C", "car", ""));
        JSONObject store = new JSONObject().put("version", 5).put("activeIndex", 0).put("desktops", areas);
        require(prefs.edit().putString("store", store.toString()).commit(), "Falha ao gravar a área de teste");
    }

    private static JSONObject area(String id, String fill, String url) throws Exception {
        return new JSONObject().put("id", id).put("name", "Área " + id).put("centerFill", fill)
                .put("wallpaperSource", "web").put("wallpaperWebUrl", url);
    }

    private void mount() {
        ui(() -> {
            Context context = new ContextWrapper(activity) {
                @Override public SharedPreferences getSharedPreferences(String name, int mode) { return prefs; }
                @Override public int checkSelfPermission(String permission) {
                    return Manifest.permission.WRITE_EXTERNAL_STORAGE.equals(permission)
                            ? PackageManager.PERMISSION_DENIED : super.checkSelfPermission(permission);
                }
            };
            window = new FrameLayout(context);
            window.setBackgroundColor(Color.BLACK);
            wallpaper = new ImageView(context);
            desktop = new NativeDesktopView(context, this);
            window.addView(wallpaper, full());
            window.addView(desktop, full());
            activity.getWindow().addContentView(window, full());
            return null;
        });
        await("Área de teste não apareceu", () -> desktop.getWidth() > 0 && desktop.isShown());
        ui(() -> { desktop.setWallpaperTarget(wallpaper); return null; });
        await("A imagem local do cenário não foi carregada", () -> wallpaper.isShown() && wallpaper.getAlpha() > .99f);
    }

    private void cancelAndReverse() {
        ui(() -> { startDrag(); move(-desktop.getWidth() * .125f); return null; });
        await("A barra deveria estar em 50% durante o arraste",
                () -> desktop.isPaging() && railAlpha == .5f && swipeChromeHidden);
        int updates = ui(() -> {
            require(wallpaperPixel(.25f) == 255 && wallpaperPixel(.96f) == 0,
                    "O fundo de saída vazou para a área revelada sem imagem");
            int previousUpdates = railUpdates;
            move(-desktop.getWidth() * .125f - 1);
            return previousUpdates;
        });
        await("Os widgets não acompanharam o deslocamento do dedo", () -> {
            View widget = described(desktop, "Relógio");
            return widget != null && Math.abs(((View) widget.getParent()).getTranslationX()
                    + desktop.getWidth() * .125f + 1) < .5f;
        });
        ui(() -> {
            require(railUpdates == updates, "O mesmo passo de opacidade disparou outra atualização da barra");
            int originalAccent = hostAccent;
            desktop.setDriveMode("1");
            require(desktop.accentColor() != originalAccent && hostAccent == originalAccent,
                    "A cor Sport deve aguardar o fim do arraste");
            pointer(MotionEvent.ACTION_CANCEL, -desktop.getWidth() * .125f);
            require(railRestoredWhilePaging && !swipeChromeHidden && chromeOutMs == 160 && chromeInMs == 220,
                    "A barra e os controles deveriam começar a voltar junto com a animação");
            return null;
        });
        await("Cancelar não restaurou a área A", () -> !desktop.isPaging() && desktop.currentIndex() == 0 && settled == 1);
        ui(() -> {
            require(hostAccent == desktop.accentColor(), "Os painéis mantiveram a cor antiga após cancelar");
            desktop.setDriveMode("0");
            return null;
        });
        require(ui(() -> commits == 0 && railAlpha == 1f && selected("Área A") && wallpaperPixel(.96f) == 255),
                "Cancelar modificou a seleção ou deixou o fundo da origem recortado");

        ui(() -> { startDrag(); move(-desktop.getWidth() * .125f); return null; });
        await("O segundo arraste não foi armado", () -> railAlpha == .5f);
        ui(() -> { move(4); return null; });
        await("Cruzar o centro dentro da margem deveria restaurar a barra", () -> railAlpha == 1f);
        ui(() -> { pointer(MotionEvent.ACTION_UP, 4); return null; });
        await("O gesto dentro da margem não terminou", () -> !desktop.isPaging() && settled == 2);
        require(ui(() -> desktop.currentIndex() == 0 && commits == 0 && selected("Área A")),
                "Uma liberação no lado oposto, dentro da margem, trocou de área");
    }

    private void interrupt() {
        ui(() -> { startDrag(); move(-desktop.getWidth() * .125f); return null; });
        await("O arraste a ser interrompido não foi armado", () -> railAlpha == .5f);
        ui(() -> {
            desktop.switchDesktop(2);
            move(-desktop.getWidth() * .5f);
            pointer(MotionEvent.ACTION_UP, -desktop.getWidth() * .5f);
            return null;
        });
        await("O movimento antigo substituiu a troca solicitada", () -> !desktop.isPaging() && desktop.currentIndex() == 2);
        require(ui(() -> commits == 1 && selected("Área C") && !wallpaper.isShown()),
                "A troca interrompida repetiu o commit, a seleção ou o papel de parede");
    }

    private void popupSwipe() {
        ui(() -> { desktop.switchDesktop(0); return null; });
        await("A área A não voltou com seu papel de parede",
                () -> !desktop.isPaging() && desktop.currentIndex() == 0 && wallpaper.isShown());
        ui(() -> {
            popup = desktop.createSwipeOverlay();
            popup.setOnClickListener(view -> popupBackdropTaps++);
            popup.setBackgroundColor(0x77000000);
            View resize = new View(window.getContext());
            resize.setContentDescription("Alternar largura de teste");
            resize.setOnClickListener(view -> popupControlTaps++);
            FrameLayout.LayoutParams resizeBounds = new FrameLayout.LayoutParams(desktop.dp(50), desktop.dp(42));
            resizeBounds.leftMargin = desktop.dp(110);
            resizeBounds.topMargin = desktop.dp(95);
            popup.addView(resize, resizeBounds);
            window.addView(popup, full());
            return null;
        });
        await("O popup de teste não abriu", () -> popup.getWidth() > 0);
        verifyPopupTouchOwnership();
        ui(() -> { startDrag(); move(-desktop.getWidth() * .125f); return null; });
        await("O popup não acompanhou o início do arraste", () -> popup.getAlpha() < .01f && desktop.isPaging());
        ui(() -> { pointer(MotionEvent.ACTION_CANCEL, -desktop.getWidth() * .125f); return null; });
        await("Cancelar deveria restaurar o popup", () -> !desktop.isPaging() && popup.getAlpha() > .99f);
        require(ui(() -> closes == 0), "Cancelar o arraste fechou o popup");

        ui(() -> {
            startDrag();
            move(-desktop.getWidth() * .4f);
            pointer(MotionEvent.ACTION_CANCEL, -desktop.getWidth() * .4f);
            return null;
        });
        await("A troca confirmada deveria fechar o popup e selecionar B",
                () -> !desktop.isPaging() && desktop.currentIndex() == 1 && closes == 1 && selected("Área B"));
        require(ui(() -> commits == 3 && !wallpaper.isShown() && wallpaperPixel(.5f) == 0),
                "A troca confirmada repetiu o commit ou restaurou a imagem da página anterior");
    }

    private void verifyPopupTouchOwnership() {
        ui(() -> {
            View resize = described(popup, "Alternar largura de teste");
            startOver(resize);
            move(desktop.getWidth() * .31f);
            require(!desktop.isPaging(), "O botão de largura entregou seu gesto à troca de áreas");
            pointer(MotionEvent.ACTION_UP, desktop.getWidth() * .31f);
            startOver(resize);
            pointer(MotionEvent.ACTION_UP, 0);
            return null;
        });
        await("Um toque no botão de largura deixou de chegar ao controle", () -> popupControlTaps == 1);
        ui(() -> {
            View control = described(popup, "Alternar largura de teste");
            int[] cancels = {0};
            control.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) cancels[0]++;
                return false;
            });
            new PairGesture(1, control).release(0, 0, 50);
            require(cancels[0] == 1, "O segundo dedo não cancelou o botão do popup");
            PairGesture drag = new PairGesture(1, control);
            drag.dispatch(MotionEvent.ACTION_MOVE, 2, -desktop.getWidth() * .1f, 0, 80);
            require(desktop.isPaging(), "O botão reteve o arraste de dois dedos");
            drag.dispatch(MotionEvent.ACTION_CANCEL, 2, 0, 0, 90);
            control.setOnTouchListener(null);
            return null;
        });
        await("Cancelar dois dedos mudou a área", () -> !desktop.isPaging() && desktop.currentIndex() == 0);
        require(ui(() -> popupControlTaps == 1 && popupBackdropTaps == 0),
                "O gesto de dois dedos acionou um controle");
        ui(() -> {
            startDrag();
            pointerAt(MotionEvent.ACTION_MOVE, 0f, desktop.dp(35), 120L);
            pointerAt(MotionEvent.ACTION_UP, 0f, desktop.dp(35), 145L);
            return null;
        });
        require(ui(() -> popupBackdropTaps == 0 && !desktop.isPaging()),
                "O movimento vertical sem troca terminou como um clique no fundo");
        ui(() -> {
            startDrag();
            pointer(MotionEvent.ACTION_UP, 0);
            return null;
        });
        await("Um novo toque no fundo não chegou ao popup", () -> popupBackdropTaps == 1);
    }

    private void shortRelease() {
        int previousSettles = ui(() -> settled);
        ui(() -> {
            startDrag();
            float dx = -desktop.dp(30);
            pointerAt(MotionEvent.ACTION_MOVE, dx, 0f, 160L);
            require(desktop.isPaging(), "O arraste com pouco deslocamento não armou a troca");
            pointerAt(MotionEvent.ACTION_UP, dx, 0f, 185L);
            return null;
        });
        await("A soltura lenta e curta deveria retornar a B",
                () -> settled == previousSettles + 1 && !desktop.isPaging() && desktop.currentIndex() == 1);
        ui(() -> {
            startDrag();
            float dx = -desktop.dp(30);
            pointerAt(MotionEvent.ACTION_MOVE, dx, 0f, 17L);
            pointerAt(MotionEvent.ACTION_UP, dx, 0f, 28L);
            return null;
        });
        await("A soltura rápida na mesma direção deveria alcançar C",
                () -> settled == previousSettles + 2 && !desktop.isPaging() && desktop.currentIndex() == 2);
    }

    private void twoFingerRelease() {
        ui(() -> { desktop.switchDesktopFromStudio(1); return null; });
        await("O teste de dois dedos não abriu a área B", () -> desktop.currentIndex() == 1 && !desktop.isPaging());
        for (int order : new int[]{1, -1}) {
            ui(() -> {
                PairGesture gesture = new PairGesture(order);
                gesture.dispatch(MotionEvent.ACTION_MOVE, 2, desktop.dp(35), 0, 22);
                require(desktop.isPaging(), "A separação vertical dos dedos impediu um arraste horizontal");
                // A última amostra útil ainda está à direita, apesar da posição informada ao levantar o dedo.
                gesture.release(-desktop.dp(4), desktop.dp(25), 28);
                return null;
            });
            await("A soltura deveria usar a última posição do ponto médio",
                    () -> desktop.currentIndex() == 0 && !desktop.isPaging());
            ui(() -> { desktop.switchDesktopFromStudio(1); return null; });
        }
        ui(() -> {
            PairGesture gesture = new PairGesture(1);
            gesture.dispatch(MotionEvent.ACTION_MOVE, 2, desktop.dp(35), 0, 150);
            float distance = desktop.getWidth() * .27f;
            gesture.dispatch(MotionEvent.ACTION_MOVE, 2, distance, distance * 1.25f, 5000);
            require(desktop.currentIndex() == 1 && desktop.isPaging(), "O gesto diagonal confirmou antes da soltura");
            gesture.release(distance, distance * 1.25f, 5018);
            return null;
        });
        await("A soltura com dois dedos deveria preservar a distância horizontal",
                () -> desktop.currentIndex() == 0 && !desktop.isPaging());
        ui(() -> { desktop.switchDesktopFromStudio(2); return null; });
    }

    private void editorStripKeepsAVerticalDrag() {
        ui(() -> { desktop.openLayout(); return null; });
        String title = "Área atual, Área C";
        await("A miniatura do editor não apareceu", () -> {
            View tile = described(desktop, title);
            return tile != null && tile.getWidth() > 0;
        });
        ui(() -> {
            startOver(described(desktop, title));
            pointerAt(MotionEvent.ACTION_MOVE, 0f, -desktop.dp(28), 115L);
            pointerAt(MotionEvent.ACTION_UP, 0f, -desktop.dp(28), 140L);
            return null;
        });
        require(ui(() -> described(desktop, title) != null && !desktop.isPaging() && desktop.currentIndex() == 2),
                "O gesto vertical de edição fechou a faixa ou mudou a área");
        checkStripSwipe(title, 1, "B", 1, false);
        checkStripSwipe("Área atual, Área B", -1, "C", 2, false);
        checkStripSwipe(title, 1, "B", 1, true);
        checkStripSwipe("Área atual, Área B", -1, "C", 2, true);
        ui(() -> {
            swipeStrip(title, 1);
            desktop.onBack();
            desktop.onPause();
            desktop.onResume();
            desktop.openLayout();
            return null;
        });
        await("Fechar a faixa deveria cancelar a troca pendente", () -> {
            View current = described(desktop, title);
            return current!=null && current.getWidth()>0 && desktop.currentIndex()==2;
        });
        checkStripReorder(title);
        ui(() -> {
            startOver(described(desktop, title));
            pointer(MotionEvent.ACTION_UP, 0f);
            return null;
        });
        await("O toque na área atual deixou de fechar o editor", () -> described(desktop, title) == null);
    }

    private void swipeStrip(String title, int direction) {
        startOver(described(desktop, title));
        pointerAt(MotionEvent.ACTION_MOVE, direction*desktop.dp(32), 0, 45L);
        pointerAt(MotionEvent.ACTION_MOVE, direction*desktop.dp(100), 0, 90L);
        pointerAt(MotionEvent.ACTION_UP, direction*desktop.dp(110), 0, 110L);
    }

    private void checkStripSwipe(String title, int direction, String destination, int index, boolean interrupt) {
        ui(() -> {
            swipeStrip(title, direction);
            require(desktop.currentIndex()!=index, "A faixa trocou de área antes de estabilizar");
            if (!interrupt) return null;
            if (direction>0) {
                // Rebuild the open strip twice before its 320 ms focus callback.
                desktop.setBoardBand(desktop.getWidth()/5, 0, desktop.getHeight());
                desktop.setBoardBand(-1, 0, 0);
                require(desktop.currentIndex()!=index, "Redimensionar antecipou a seleção");
            } else {
                desktop.onPause();
                NativeDesktopStore saved = new NativeDesktopStore(prefs.getString("store",""), "", "");
                require(destination.equals(saved.active().id), "A pausa persistiu a área anterior");
                desktop.onResume();
            }
            return null;
        });
        await("A faixa não ativou a área mantendo o editor aberto", () -> {
            View current = described(desktop, "Área atual, Área " + destination);
            return desktop.currentIndex()==index && current!=null && current.getWidth()>0 && !desktop.isPaging();
        });
        ui(() -> {
            desktop.saveState();
            NativeDesktopStore restored = new NativeDesktopStore(prefs.getString("store",""), "", "");
            require(destination.equals(restored.active().id), "A área escolhida na faixa não foi persistida");
            return null;
        });
    }

    private void checkStripReorder(String title) {
        ui(() -> { startOver(described(desktop, title)); return null; });
        await("Segurar a miniatura não entrou em edição", () -> described(desktop, "Renomear Área C") != null);
        ui(() -> {
            View tile = (View) described(desktop, title).getParent();
            move(desktop.dp(8));
            require(tile.getScaleX() == 1 && tile.getTranslationX() == 0, "Um toque curto iniciou o arraste");
            float dx = -tile.getWidth();
            move(dx);
            require(tile.getScaleX() > 1 && Math.abs(tile.getTranslationX() - dx) < 1,
                    "A miniatura não acompanhou o dedo depois da pressão longa");
            pointer(MotionEvent.ACTION_CANCEL, dx);
            require(tile.getScaleX() == 1 && tile.getAlpha() == 1 && tile.getTranslationX() == 0
                    && desktop.currentIndex() == 2, "Cancelar alterou a ordem ou a aparência da miniatura");
            return null;
        });
        // Move the current desktop left and back, preserving its identity and the fixture order.
        for (int destination : new int[]{1, 2}) {
            await("As miniaturas não reapareceram", () -> {
                View preview = described(desktop, title);
                return preview != null && preview.getWidth() > 0 && described(desktop, "Renomear Área C") != null;
            });
            ui(() -> {
                View preview = described(desktop, title);
                View tile = (View) preview.getParent();
                startOver(preview);
                float dx = (destination == 1 ? -1 : 1) * (tile.getWidth() + desktop.dp(10));
                move(dx);
                // The release can report a position other than the last visible drop target.
                pointer(MotionEvent.ACTION_UP, destination == 1 ? 0f : dx);
                require(desktop.currentIndex() == destination && "C".equals(desktop.store.active().id),
                        "Soltar a miniatura trocou a área ativa ou errou a posição");
                desktop.saveState();
                NativeDesktopStore saved = new NativeDesktopStore(prefs.getString("store",""), "", "");
                require(saved.index==destination && "C".equals(saved.active().id),
                        "A ordem ou a área ativa se perdeu ao gravar o editor");
                return null;
            });
        }
        await("Edição interrompida após soltar", () -> {
            View preview = described(desktop, title);
            return preview != null && preview.getWidth() > 0 && described(desktop, "Renomear Área C") != null;
        });
        ui(() -> {
            startOver(described(desktop, title));
            pointer(MotionEvent.ACTION_UP, 0f);
            return null;
        });
        await("Um toque não encerrou a edição", () -> described(desktop, "Renomear Área C") == null);
    }

    private void programmaticAndDirectSwitch() {
        ui(() -> {
            popup = desktop.createSwipeOverlay();
            popup.setClickable(true);
            window.addView(popup, full());
            return null;
        });
        await("O popup não apareceu para a troca por comando", () -> popup != null && popup.getWidth() > 0);
        int previousCloses = ui(() -> {
            int before = closes;
            desktop.switchDesktop(0);
            if (ValueAnimator.areAnimatorsEnabled()) {
                require(desktop.isPaging() && desktop.currentIndex() == 2 && popup != null && closes == before,
                        "A troca por comando removeu o popup antes do commit");
            }
            return before;
        });
        await("O popup ficou aberto após a troca por comando",
                () -> !desktop.isPaging() && desktop.currentIndex() == 0 && popup == null && closes == previousCloses + 1);
        require(ui(() -> indexAtPopupClose == 2), "O popup foi fechado depois de instalar a nova área");

        ui(() -> {
            desktop.switchDesktopFromStudio(2);
            require(desktop.currentIndex() == 2 && !desktop.isPaging(), "Voltar à área com carro via miniatura deveria ser imediato");
            desktop.switchDesktopFromStudio(0);
            if (ValueAnimator.areAnimatorsEnabled()) {
                require(desktop.currentIndex() == 2 && desktop.isPaging(), "A área mudou antes de apagar o carro");
                desktop.switchDesktop(1);
                require(desktop.currentIndex() == 2, "Outro comando substituiu o alvo durante o fade direto");
            }
            return null;
        });
        await("A troca direta não terminou na área com papel de parede", () -> !desktop.isPaging() && desktop.currentIndex() == 0);
        await("A imagem da área A não apareceu antes do teste de troca direta", () -> wallpaper.isShown());
        ui(() -> {
            desktop.switchDesktopFromStudio(1);
            require(desktop.currentIndex() == 1 && !wallpaper.isShown(),
                    "A troca direta para um arquivo ainda ausente exibiu o papel de parede anterior");
            desktop.switchDesktopFromStudio(2);
            desktop.switchDesktopFromStudio(0);
            desktop.onPause();
            require(desktop.currentIndex() == 0 && !desktop.isPaging(), "A pausa deixou a troca direta pendente");
            return null;
        });
    }

    private int wallpaperPixel(float fraction) {
        if (!wallpaper.isShown()) return 0;
        Bitmap pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(pixel);
            canvas.translate(-wallpaper.getWidth() * fraction, -wallpaper.getHeight() * .5f);
            wallpaper.draw(canvas);
            return Color.alpha(pixel.getPixel(0, 0));
        } finally {
            pixel.recycle();
        }
    }

    private boolean selected(String title) {
        View view = described(desktop, title);
        return view != null && view.isSelected();
    }

    private static View described(View view, String title) {
        if (!view.isShown()) return null;
        if (title.equals(view.getContentDescription())) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = described(group.getChildAt(i), title);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void startDrag() {
        startDrag(desktop.getWidth() * .7f, desktop.boardBounds().exactCenterY());
    }

    private void startOver(View view) {
        int[] position = new int[2];
        int[] origin = new int[2];
        view.getLocationInWindow(position);
        window.getLocationInWindow(origin);
        startDrag(position[0] - origin[0] + view.getWidth() * .5f,
                position[1] - origin[1] + view.getHeight() * .5f);
    }

    private void startDrag(float x, float y) {
        startX = x;
        startY = y;
        down = SystemClock.uptimeMillis();
        pointer(MotionEvent.ACTION_DOWN, 0);
    }

    private void move(float dx) { pointer(MotionEvent.ACTION_MOVE, dx); }

    private void pointer(int action, float dx) {
        pointerAt(action, dx, 0f, SystemClock.uptimeMillis() - down);
    }

    private void pointerAt(int action, float dx, float dy, long delta) {
        MotionEvent event = MotionEvent.obtain(down, down + delta, action, startX + dx, startY + dy, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { window.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    private final class PairGesture {
        private final long start = SystemClock.uptimeMillis();
        private final float x;
        private final float[] y = new float[2];
        private final MotionEvent.PointerProperties[] pointers = new MotionEvent.PointerProperties[2];
        private final MotionEvent.PointerCoords[] positions = new MotionEvent.PointerCoords[2];

        PairGesture(int order) { this(order, null); }

        PairGesture(int order, View control) {
            float center = desktop.boardBounds().exactCenterY();
            float separation = Math.min(desktop.dp(95), desktop.boardBounds().height() * .22f);
            y[0] = center - order * separation;
            y[1] = center + order * separation;
            if (control == null) {
                x = desktop.getWidth() * .7f;
            } else {
                int[] position = new int[2], origin = new int[2];
                control.getLocationInWindow(position);
                window.getLocationInWindow(origin);
                x = position[0] - origin[0] + control.getWidth() * .5f;
                y[0] = position[1] - origin[1] + control.getHeight() * .5f;
                y[1] = y[0] + desktop.dp(72);
            }
            for (int i = 0; i < pointers.length; i++) {
                pointers[i] = new MotionEvent.PointerProperties();
                pointers[i].id = i;
                pointers[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
                positions[i] = new MotionEvent.PointerCoords();
                positions[i].pressure = 1f;
                positions[i].size = 1f;
            }
            dispatch(MotionEvent.ACTION_DOWN, 1, 0, 0, 0);
            dispatch(MotionEvent.ACTION_POINTER_DOWN | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT, 2, 0, 0, 5);
        }

        void release(float dx, float dy, long elapsed) {
            dispatch(MotionEvent.ACTION_POINTER_UP | 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT, 2, dx, dy, elapsed);
            dispatch(MotionEvent.ACTION_UP, 1, dx, dy, elapsed + 1);
        }

        void dispatch(int action, int count, float dx, float dy, long elapsed) {
            for (int i = 0; i < count; i++) {
                positions[i].x = x + dx;
                positions[i].y = y[i] + dy;
            }
            MotionEvent event = MotionEvent.obtain(start, start + elapsed, action, count, pointers, positions,
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
            try { window.dispatchTouchEvent(event); }
            finally { event.recycle(); }
        }
    }

    private void close() {
        try {
            ui(() -> {
                try {
                    if (desktop != null) desktop.release();
                } finally {
                    if (window != null && window.getParent() instanceof ViewGroup) {
                        ((ViewGroup) window.getParent()).removeView(window);
                    }
                }
                return null;
            });
        } finally {
            boolean flushed = prefs.edit().commit();
            boolean removed = activity.deleteSharedPreferences(prefName);
            require(flushed && removed, "Falha ao remover as preferências de teste");
        }
    }

    private void await(String message, BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 5000L;
        do {
            if (ui(() -> condition.getAsBoolean())) return;
            SystemClock.sleep(35L);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(message);
    }

    private <T> T ui(Callable<T> action) {
        FutureTask<T> work = new FutureTask<>(action);
        runner.runOnMainSync(work);
        try {
            return work.get();
        } catch (ExecutionException error) {
            throw new AssertionError(error.getCause());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    private static FrameLayout.LayoutParams full() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @Override public void onCard(String type) {}
    @Override public void onAction(String action) {
        if ("closePanel".equals(action) && popup != null) {
            indexAtPopupClose = desktop.currentIndex();
            window.removeView(popup);
            popup = null;
            closes++;
        }
    }
    @Override public void onDesktopChanged(int index, boolean showCar, boolean xray, boolean night) {
        hostAccent = desktop.accentColor();
    }
    @Override public void onDesktopSlideCommit(boolean nextShowsCar) { commits++; }
    @Override public void onDesktopRailFade(boolean fading, int durationMs) {
        if (!fading) railRestoredWhilePaging = desktop.isPaging();
        railAlpha = fading ? 0f : 1f;
    }
    @Override public void onDesktopRailProgress(float alpha) { railUpdates++; railAlpha = alpha; }
    @Override public void onDesktopSwipeChrome(boolean fading, int durationMs) {
        swipeChromeHidden = fading;
        if (fading) chromeOutMs = durationMs;
        else chromeInMs = durationMs;
    }
    @Override public void onDesktopPopupCommit() { onAction("closePanel"); }
    @Override public void onDesktopSwipeSettled() { settled++; }
    @Override public View createWidget(NativeDesktopStore.Widget widget) { return new View(window.getContext()); }
    @Override public Boolean orbitHit(float x, float y) { return false; }
    @Override public Bitmap captureDesktopThumbnail(int maxWidth) { return null; }
}
