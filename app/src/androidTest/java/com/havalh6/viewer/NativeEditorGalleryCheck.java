package com.havalh6.viewer;

import android.Manifest;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;

/** Exercises the production editor and touch dispatch with an isolated desktop and local thumbnails. */
final class NativeEditorGalleryCheck implements NativeDesktopView.Host {
    private static final int WALLPAPERS = 40;
    private static final String FIRST_THUMBNAIL = "assets/backgrounds/wallhaven-3kkrj9.jpg";
    private final Instrumentation runner;
    private final MainActivity activity;
    private final String prefName = "editor-gallery-check-" + UUID.randomUUID();
    private final SharedPreferences prefs;
    private FrameLayout window;
    private NativeDesktopView desktop;
    private String openedWidget;

    private NativeEditorGalleryCheck(Instrumentation runner, MainActivity activity) {
        this.runner = runner;
        this.activity = activity;
        prefs = activity.getSharedPreferences(prefName, Context.MODE_PRIVATE);
    }

    static void verify(Instrumentation runner, MainActivity activity, NativeHome home) throws Exception {
        NativeEditorGalleryCheck check = new NativeEditorGalleryCheck(runner, activity);
        String liveDesktop = check.ui(() -> home.desktop.store.active().id);
        try {
            check.seed();
            check.mount();
            check.verifyGallery();
            check.verifyWidgetAvailability();
            check.verifyWidgetHold();
            check.verifyWidgetOutline();
            check.verifyPlacementBackdrop();
            check.verifyAnchoredWidgetGallery();
            check.verifyWidgetMenu();
        } finally {
            try {
                check.close();
            } finally {
                require(liveDesktop.equals(check.ui(() -> home.desktop.store.active().id)),
                        "A área real mudou durante o teste isolado");
            }
        }
    }

    private void seed() throws Exception {
        JSONArray favorites = new JSONArray();
        for (int i = 0; i < WALLPAPERS; i++) {
            favorites.put(new JSONObject().put("url", url(i)).put("thumbnail", FIRST_THUMBNAIL).put("title", title(i)));
        }
        JSONArray items = new JSONArray().put(widget("consumption", 0, 4)).put(widget("range", 4, 2));
        JSONObject left = new JSONObject().put("use", "widgets").put("items", items);
        JSONObject layout = new JSONObject().put("version", 2).put("appCar", new JSONObject().put("left", left));
        JSONObject area = new JSONObject().put("id", "editor-gallery-fixture").put("name", "Área de teste")
                .put("centerFill", "wallpaper").put("wallpaperSource", "favorites").put("widgetLayout", layout);
        JSONObject target = new JSONObject().put("id", "editor-gallery-target").put("name", "Outra área")
                .put("centerFill", "wallpaper");
        JSONObject store = new JSONObject().put("version", 5).put("activeIndex", 0)
                .put("desktops", new JSONArray().put(area).put(target)).put("legacyKeys", new JSONObject()
                        .put("h6_wallpaper_favorites_v1", favorites.toString()));
        require(prefs.edit().putString("store", store.toString()).commit(), "Falha ao gravar a área isolada");
    }

    private static JSONObject widget(String type, int x, int columns) throws Exception {
        return new JSONObject().put("type", type).put("id", "fixture-" + type)
                .put("x", x).put("y", 0).put("w", columns).put("h", 2);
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
            desktop = new NativeDesktopView(context, this);
            window.addView(desktop, full());
            activity.getWindow().addContentView(window, full());
            return null;
        });
        await("Área de teste não apareceu", () -> desktop.isShown() && desktop.getWidth() > 0);
    }

    private void verifyGallery() {
        ui(() -> desktop.handleDockCommand("configureWallpaper"));
        await("Galeria de favoritos não apareceu", () -> ready(thumbnail(desktop, 0)));

        int firstHidden = ui(() -> {
            View first = thumbnail(desktop, 0);
            View tile = (View) first.getParent();
            ViewGroup firstRow = (ViewGroup) tile.getParent();
            ScrollView gallery = scrollParent(tile);
            ScrollView panel = scrollParent(gallery);
            require(gallery != null && panel != null && gallery.canScrollVertically(1),
                    "A galeria precisa ter rolagem própria dentro do editor, painel=" + panel
                            + ", galeria=" + gallery + ", conteúdo=" + (gallery == null ? null : gallery.getChildAt(0))
                            + ", primeira linha=" + firstRow + ", bloco=" + tile);
            require(Math.abs(tile.getHeight() - tile.getWidth() * 9f / 16f) <= 1f,
                    "A miniatura deve ter proporção 16:9");
            float density = desktop.getResources().getDisplayMetrics().density;
            int gap = Math.round(10 * density);
            int available = firstRow.getWidth();
            int expected = Math.max(1, (available + gap) / (Math.round(130 * density) + gap));
            require(firstRow.getChildCount() == expected, "O número de colunas precisa acompanhar a largura da galeria");
            require(gallery.getHeight() <= Math.round(236 * density), "A galeria cresceu além do recorte original");
            for (int i = 1; i < WALLPAPERS; i++) {
                if (!visible(thumbnail(desktop, i))) return i;
            }
            throw new AssertionError("O primeiro quadro deveria recortar parte da galeria");
        });

        int target = ui(() -> {
            ScrollView gallery = scrollParent(thumbnail(desktop, 0));
            ScrollView panel = scrollParent(gallery);
            View tabs = label(desktop, "Favoritos");
            Rect initialTabs = bounds(tabs);
            int initialPanelOffset = panel.getScrollY();
            for (int attempt = 0; attempt < 4; attempt++) {
                dragUp(gallery);
                require(gallery.getScrollY() > 0, "O gesto vertical não moveu as miniaturas");
                require(panel.getScrollY() == initialPanelOffset && initialTabs.equals(bounds(tabs)),
                        "O gesto na galeria arrastou as abas ou o painel inteiro");
                for (int i = firstHidden; i < WALLPAPERS; i++) {
                    View candidate = thumbnail(desktop, i);
                    Rect clip = bounds(candidate);
                    if (clip.height() >= candidate.getHeight() * .8f) return i;
                }
            }
            throw new AssertionError("Nenhuma miniatura recortada ficou disponível após o gesto");
        });

        int galleryOffset = ui(() -> {
            View preview = thumbnail(desktop, target);
            int offset = scrollParent(preview).getScrollY();
            tap(preview);
            return offset;
        });
        await("A capa selecionada perdeu posição ou estado no redesenho", () -> {
            View selected = thumbnail(desktop, target);
            return url(target).equals(desktop.currentWallpaperUrl()) && selected != null && selected.isSelected()
                    && scrollParent(selected).getScrollY() == galleryOffset && visible(selected);
        });
        ui(() -> {
            View preview = thumbnail(desktop, target);
            View star = label((View) preview.getParent(), "Remover dos favoritos");
            tap(star);
            return null;
        });
        await("A estrela não removeu a capa ou reiniciou a rolagem", () -> thumbnail(desktop, target) == null
                && scrollParent(thumbnail(desktop, 0)).getScrollY() == galleryOffset);
    }

    private void verifyWidgetAvailability() {
        ui(() -> {
            desktop.handleDockCommand("closeDesktopStudio");
            desktop.openLayout("widgets");
            return null;
        });
        // Disabled entries intentionally retain 45% opacity when the transition settles.
        await("O catálogo não identificou a grade lotada", () -> {
            View clock = label(desktop, "Relógio · Sem espaço");
            return visible(clock) && clock.getAlpha() == .45f && ready((View) clock.getParent());
        });
        ui(() -> {
            View unavailable = label(desktop, "Relógio · Sem espaço");
            require(!unavailable.isEnabled() && !unavailable.isClickable(), "Widget sem encaixe recebeu uma ação");
            tap(unavailable);
            return null;
        });
        ui(() -> {
            require(label(desktop, "Relógio · Sem espaço") != null, "Selecionar um widget sem espaço abriu o seletor");
            View existing = label(desktop, "Editar Consumo");
            require(existing != null && existing.isEnabled() && existing.performClick(),
                    "A edição de um widget existente precisa continuar disponível");
            return null;
        });
        await("O catálogo não abriu as ações do widget existente", () -> ready(label(desktop, "Remover")));
        NativeDesktopStore.Widget removed = ui(() -> {
            NativeDesktopStore.Widget item = desktop.store.active().widget("consumption");
            tap(label(desktop, "Remover"));
            return item;
        });
        await("O widget ou seu destaque permaneceu na grade", () -> desktop.store.active().widget("consumption") == null
                && desktop.findViewWithTag(removed) == null);
        ui(() -> {
            desktop.openLayout("widgets");
            return null;
        });
        await("O relógio continuou indisponível após liberar espaço", () -> {
            View available = label(desktop, "Adicionar Relógio");
            return ready(available) && available.isEnabled() && available.isClickable();
        });
        ui(() -> {
            tap(label(desktop, "Adicionar Relógio"));
            return null;
        });
        await("O widget disponível não abriu a grade", () -> ready(label(desktop, "Posicionar Relógio")));
        ui(() -> {
            require(label(desktop, "Coluna 1, linha 1") != null && label(desktop, "Coluna 6, linha 1") == null,
                    "A grade precisa expor as células livres e preservar as ocupadas");
            tap(label(desktop, "Cancelar"));
            return null;
        });
        // View posts performClick after ACTION_UP. Observe the result on a later UI turn.
        await("Cancelar adição deve voltar à área sem inserir um widget",
                () -> label(desktop, "Cancelar") == null && label(desktop, "Adicionar Relógio") == null
                        && desktop.store.active().widget("clock") == null);
    }

    private void verifyWidgetMenu() {
        NativeDesktopStore.Widget original = ui(() -> {
            desktop.openLayout("widgets");
            return desktop.store.active().widget("range");
        });
        await("O catálogo não abriu para mover a autonomia", () -> ready(label(desktop, "Editar Autonomia")));
        ui(() -> {
            tap(label(desktop, "Editar Autonomia"));
            return null;
        });
        await("O widget existente não pode ser movido", () -> ready(label(desktop, "Mover")));
        ui(() -> {
            tap(label(desktop, "Mover"));
            return null;
        });
        await("Os alvos de movimento não apareceram", () -> ready(label(desktop, "Cancelar")));
        ui(() -> {
            tap(label(desktop, "Cancelar"));
            return null;
        });
        await("Cancelar movimento deve encerrar a edição e preservar o widget",
                () -> label(desktop, "Cancelar") == null && label(desktop, "Remover") == null
                        && desktop.store.active().widget("range") == original);
        ui(() -> {
            desktop.store.active().destinations.put("range", "editor-gallery-target");
            desktop.openLayout("widgets");
            return null;
        });
        await("O catálogo não abriu antes da abertura direta", () -> ready(label(desktop, "Editar Autonomia")));
        ui(() -> {
            tap(label(desktop, "Editar Autonomia"));
            return null;
        });
        await("Faltou a ação Abrir no menu da autonomia", () -> ready(label(desktop, "Abrir")));
        ui(() -> {
            tap(label(desktop, "Abrir"));
            return null;
        });
        await("Abrir precisa chamar o painel diretamente e preservar o destino cadastrado",
                () -> "range".equals(openedWidget) && desktop.currentIndex() == 0
                        && "editor-gallery-target".equals(desktop.store.active().destinations.get("range"))
                        && label(desktop, "Remover") == null);
        ui(() -> {
            View widget = label(desktop, "Autonomia");
            require(widget != null && widget.performClick(), "O widget da área não aceitou o toque normal");
            return null;
        });
        await("O toque comum deixou de seguir o destino cadastrado", () -> desktop.currentIndex() == 1);
    }

    private void verifyWidgetHold() {
        View range = ui(() -> label(desktop, "Autonomia"));
        require(range != null, "O widget de autonomia está ausente");
        Rect box = ui(() -> bounds(range));
        Rect root = ui(() -> bounds(window));
        float x = box.exactCenterX() - root.left, y = box.exactCenterY() - root.top;
        ui(() -> {
            long down = SystemClock.uptimeMillis();
            pointer(down, 0, MotionEvent.ACTION_DOWN, x, y);
            pointer(down, 20, MotionEvent.ACTION_MOVE, x, y + desktop.dp(24));
            // Simulate the framework timeout while the finger is still inside the same widget.
            range.performLongClick();
            pointer(down, 30, MotionEvent.ACTION_CANCEL, x, y + desktop.dp(24));
            require(label(desktop, "Remover") == null, "Arrastar dentro do widget reabriu o menu");
            return null;
        });
        long down = ui(() -> {
            long start = SystemClock.uptimeMillis();
            pointer(start, 0, MotionEvent.ACTION_DOWN, x, y);
            return start;
        });
        try {
            await("A pressão longa não abriu o menu do widget", () -> ready(label(desktop, "Remover")));
        } finally {
            ui(() -> {
                pointer(down, SystemClock.uptimeMillis() - down, MotionEvent.ACTION_UP, x, y);
                return null;
            });
        }
        ui(() -> {
            tap(label(desktop, "Fechar Autonomia"));
            return null;
        });
        await("Fechar o menu alterou a autonomia", () -> label(desktop, "Remover") == null
                && desktop.store.active().widget("range") != null && openedWidget == null);
    }

    private void verifyWidgetOutline() {
        NativeDesktopStore.Widget item = ui(() -> desktop.store.active().widget("range"));
        await("O destaque da pressão longa permaneceu na área", () -> desktop.findViewWithTag(item) == null);
        View range = ui(() -> label(desktop, "Autonomia"));
        View ring = ui(() -> {
            require(range.performLongClick(), "O menu não abriu por acessibilidade");
            View remove = label(desktop, "Remover");
            for (View v = remove; v != null && v != desktop; v = (View) v.getParent()) {
                require(v.getAlpha() == 1 && v.getTranslationY() == 0, "O conteúdo do menu ainda desliza ao abrir");
            }
            View outline = desktop.findViewWithTag(item);
            require(remove != null && outline != null && !outline.isClickable() && !outline.isFocusable()
                            && outline.getImportantForAccessibility() == View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                    "O destaque do menu precisa ser decorativo");
            return outline;
        });
        await("O destaque não foi posicionado sobre o widget", () -> visible(ring));
        int gap = desktop.dp(5);
        Bitmap pixels = Bitmap.createBitmap(1, gap + desktop.dp(2), Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(pixels);
            canvas.translate(-ring.getWidth() / 2f, 0);
            await("Faltou a borda ou o brilho do widget selecionado", () -> {
                pixels.eraseColor(Color.TRANSPARENT);
                ring.draw(canvas);
                return Color.alpha(pixels.getPixel(0, gap)) == 255
                        && Color.alpha(pixels.getPixel(0, gap / 2)) >= 24;
            });
            ui(() -> {
                require(label(desktop, "Fechar Autonomia").performClick(), "O menu não fechou");
                boolean fading = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled();
                require(range.performLongClick(), "O menu não reabriu");
                if (fading) {
                    require(desktop.findViewWithTag(item) == ring, "A reversão criou um segundo destaque");
                    pixels.eraseColor(Color.TRANSPARENT);
                    ring.draw(canvas);
                    require(Color.alpha(pixels.getPixel(0, gap)) == 255, "O destaque piscou ao reabrir");
                }
                return null;
            });
            await("O botão de fechar não reapareceu", () -> ready(label(desktop, "Fechar Autonomia")));
            ui(() -> {
                tap(label(desktop, "Fechar Autonomia"));
                return null;
            });
            await("O destaque sobreviveu ao fechamento", () -> desktop.findViewWithTag(item) == null);
        } finally {
            pixels.recycle();
        }
    }

    private void verifyPlacementBackdrop() {
        ui(() -> desktop.handleDockCommand("addWidget"));
        await("A grade de posições não abriu", () -> ready(label(desktop, "Cancelar")));
        ui(() -> {
            tap(label(desktop, "Escolher posição do widget"));
            tap(label(desktop, "Autonomia"));
            return null;
        });
        ui(() -> {
            require(label(desktop, "Cancelar") != null, "O aviso ou o widget ocupado cancelou a seleção");
            Rect root = bounds(window);
            Rect board = desktop.boardBounds();
            require(board.left > 0, "Área de teste sem margem lateral");
            float x = board.left / 2f + bounds(desktop).left - root.left;
            float y = board.exactCenterY() + bounds(desktop).top - root.top;
            long down = SystemClock.uptimeMillis();
            pointer(down, 0, MotionEvent.ACTION_DOWN, x, y);
            pointer(down, 15, MotionEvent.ACTION_CANCEL, x, y);
            require(label(desktop, "Cancelar") != null, "Um toque interrompido fechou a seleção");
            pointer(down, 0, MotionEvent.ACTION_DOWN, x, y);
            pointer(down, 15, MotionEvent.ACTION_MOVE, x, y + desktop.dp(32));
            pointer(down, 30, MotionEvent.ACTION_UP, x, y);
            require(label(desktop, "Cancelar") != null, "Arrastar no fundo fechou a seleção");
            pointer(down, 0, MotionEvent.ACTION_DOWN, x, y);
            pointer(down, 30, MotionEvent.ACTION_UP, x, y);
            return null;
        });
        await("Tocar no fundo não cancelou a escolha da célula", () -> label(desktop, "Cancelar") == null
                && desktop.store.active().widgets.size() == 1 && desktop.store.active().widget("range") != null);
    }

    private void verifyAnchoredWidgetGallery() {
        ui(() -> desktop.handleDockCommand("addWidget"));
        await("A seleção por célula não abriu", () -> ready(label(desktop, "Coluna 4, linha 1")));
        ui(() -> {
            tap(label(desktop, "Coluna 4, linha 1"));
            return null;
        });
        await("A galeria da célula escolhida não apareceu", () -> ready(label(desktop, "Adicionar Relógio")));
        ui(() -> {
            View existing = label(desktop, "Autonomia · Adicionado");
            require(existing != null && !existing.isEnabled() && !existing.isClickable(),
                    "A galeria por célula deve mostrar a Autonomia já inserida sem oferecer edição");
            existing.requestRectangleOnScreen(new Rect(0, 0, existing.getWidth(), existing.getHeight()), true);
            return null;
        });
        await("O widget já adicionado não apareceu ao rolar", () -> visible(label(desktop, "Autonomia · Adicionado")));
        ui(() -> {
            tap(label(desktop, "Autonomia · Adicionado"));
            return null;
        });
        ui(() -> {
            View clock = label(desktop, "Adicionar Relógio");
            require(clock != null && label(desktop, "Remover") == null,
                    "Tocar em um widget já adicionado não deve abrir edição nem fechar a galeria");
            scrollParent(clock).scrollTo(0, 0);
            tap(clock);
            return null;
        });
        await("Os tamanhos do relógio para a célula não apareceram", () -> ready(label(desktop, "1 × 2")));
        ui(() -> {
            require(label(desktop, "2 × 1") == null && label(desktop, "2 × 2") == null,
                    "A célula só deve oferecer tamanhos que não colidem com a Autonomia");
            int[] compact = footprintPixels((TextView) label(desktop, "1 × 1"));
            int[] tall = footprintPixels((TextView) label(desktop, "1 × 2"));
            require(Color.alpha(tall[0]) > 0 && compact[0] == tall[0]
                            && tall[0] == tall[1] && compact[1] != tall[1],
                    "O glifo de 1 × 2 deve preencher as duas linhas, e o de 1 × 1 apenas a primeira");
            tap(label(desktop, "Fechar Tamanho do widget"));
            return null;
        });
        await("Fechar o seletor de tamanho inseriu um widget ou deixou a galeria aberta",
                () -> desktop.store.active().widget("clock") == null && label(desktop, "1 × 2") == null
                        && label(desktop, "Adicionar Relógio") == null);
    }

    private static int[] footprintPixels(TextView button) {
        require(button != null, "Tamanho do widget ausente");
        Drawable icon = button.getCompoundDrawablesRelative()[0];
        require(icon != null && !icon.getBounds().isEmpty(), "Prévia da área ocupada ausente");
        Rect box = icon.getBounds();
        Bitmap pixels = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(pixels);
            canvas.translate(-box.left, -box.top);
            icon.draw(canvas);
            int x = box.width() / 8, y = box.height() / 4;
            return new int[]{pixels.getPixel(x, y), pixels.getPixel(x, box.height() - 1 - y)};
        } finally {
            pixels.recycle();
        }
    }

    private void dragUp(View gallery) {
        Rect clip = bounds(gallery);
        Rect root = bounds(window);
        float x = clip.centerX() - root.left;
        float start = clip.top + clip.height() * .89f - root.top;
        long down = SystemClock.uptimeMillis();
        pointer(down, 0, MotionEvent.ACTION_DOWN, x, start);
        for (int i = 1; i <= 5; i++) {
            pointer(down, i * 25L, MotionEvent.ACTION_MOVE, x, start - i * clip.height() * .14f);
        }
        pointer(down, 140L, MotionEvent.ACTION_CANCEL, x, start - clip.height() * .7f);
    }

    private void tap(View view) {
        Rect clip = bounds(view);
        require(!clip.isEmpty(), "O controle precisa estar visível para receber o toque");
        Rect root = bounds(window);
        float x = clip.centerX() - root.left, y = clip.centerY() - root.top;
        long down = SystemClock.uptimeMillis();
        pointer(down, 0, MotionEvent.ACTION_DOWN, x, y);
        pointer(down, 30L, MotionEvent.ACTION_UP, x, y);
    }

    private void pointer(long down, long delta, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, down + delta, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { window.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    private static String title(int index) { return "Imagem de teste " + index; }
    private static String url(int index) { return "assets/backgrounds/editor-gallery-test-" + index + ".jpg"; }

    // The fixed footer repeats the selected image title as a TextView.
    private static View thumbnail(View root, int index) {
        return label(root, title(index), true);
    }

    private static View label(View view, String target) {
        return label(view, target, false);
    }

    private static View label(View view, String target, boolean imageOnly) {
        if (!view.isShown()) return null;
        if ((!imageOnly || view instanceof ImageView) && (target.equals(view.getContentDescription())
                || view instanceof TextView && target.contentEquals(((TextView) view).getText()))) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View found = label(group.getChildAt(i), target, imageOnly);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static ScrollView scrollParent(View view) {
        if (view == null) return null;
        for (ViewParent parent = view.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
        }
        return null;
    }

    private static Rect bounds(View view) {
        Rect rect = new Rect();
        if (view != null && !view.getGlobalVisibleRect(rect)) rect.setEmpty();
        return rect;
    }

    private static boolean visible(View view) { return !bounds(view).isEmpty(); }

    private static boolean ready(View view) {
        if (view == null || !visible(view)) return false;
        for (View current = view; current != null;
                current = current.getParent() instanceof View ? (View) current.getParent() : null) {
            if (current.getAlpha() < .99f || Math.abs(current.getTranslationY()) > 1f) return false;
        }
        return true;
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
            SystemClock.sleep(40L);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(message);
    }

    private <T> T ui(Callable<T> action) {
        FutureTask<T> task = new FutureTask<>(action);
        runner.runOnMainSync(task);
        try {
            return task.get();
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
    @Override public void onWidgetPanel(String type) { openedWidget = type; }
    @Override public void onAction(String action) {}
    @Override public void onDesktopChanged(int index, boolean showCar, boolean xray, boolean night) {}
    @Override public void onDesktopSlideCommit(boolean nextShowsCar) {}
    @Override public void onDesktopRailFade(boolean fading, int durationMs) {}
    @Override public void onDesktopRailProgress(float alpha) {}
    @Override public void onDesktopSwipeChrome(boolean fading, int durationMs) {}
    @Override public void onDesktopPopupCommit() {}
    @Override public void onDesktopSwipeSettled() {}
    @Override public View createWidget(NativeDesktopStore.Widget widget) { return new View(window.getContext()); }
    @Override public Boolean orbitHit(float x, float y) { return false; }
    @Override public Bitmap captureDesktopThumbnail(int maxWidth) { return null; }
}
