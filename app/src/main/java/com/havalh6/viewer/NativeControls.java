package com.havalh6.viewer;

import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Vehicle customization and simulation. NativePanelStatus owns confirmed vehicle controls. */
final class NativeControls {
    private static final String[] PERF = {"off","lev1","lev2","on","max"};
    private static final String[] PRESETS = {"home","front","frontSide","side","rearSide","rear",
            "rearSideLeft","sideLeft","frontSideLeft","frontTopSide","top","rearTopSide","topSide"};
    private static final String[] CAMERA_LABELS = {"Inicial","Frente","Frente D","Direita","Traseira D","Traseira",
            "Traseira E","Esquerda","Frente E","Frente alta","Superior","Traseira alta","Lateral alta"};
    private static final String[] LIGHTS = {"headlight","highbeam","position","fogFront","fogRear",
            "turnL","turnR","hazard","brake","reverse","ready"};
    private static final String[] LIGHT_LABELS = {"Farol baixo","Farol alto","Posição","Neblina dianteira",
            "Neblina traseira","Seta esquerda","Seta direita","Pisca-alerta","Freio","Ré","Pronto"};
    private static final String[] OPENINGS = {"Dianteira E","Dianteira D","Traseira E","Traseira D",
            "Porta-malas","Vidro DE","Vidro DD","Vidro TE","Vidro TD","Teto solar","Cortina","Retrovisores"};
    private static final int[] BODY_OPENINGS = {0,1,2,3,NativeSceneState.TRUNK,NativeSceneState.ROOF,NativeSceneState.SHADE};
    private static final int[] WINDOW_OPENINGS = {NativeSceneState.WINDOWS,NativeSceneState.WINDOWS+1,
            NativeSceneState.WINDOWS+2,NativeSceneState.WINDOWS+3};
    private static final String[] ENV = {"dyad","studio","st_peters","venice","quarry","overpass",
            "studio_small","studio_loft"};
    private static final String[] ENV_LABELS = {"Dyad","Estúdio","São Pedro","Veneza","Pedreira","Viaduto",
            "Estúdio pequeno","Estúdio loft"};

    static String environmentLabel(String key) {
        if (key.startsWith("content://")) return "Importado";
        int index = Arrays.asList(ENV).indexOf(key);
        return index < 0 ? key : ENV_LABELS[index];
    }
    private static final String[][] WHEELS = {
        {"stock","Original"},
        {"haval_gt","Haval GT"},
        {"haval_phev","PHEV34"},
        {"haval_phev19","PHEV19"},
        {"haval_hev","Haval HEV"},
        {"vossen_lc104t","Vossen LC104T"},
        {"audi_rs5","Audi RS5"},
        {"bmw_19","BMW 19\""},
        {"conceptl","Concept L"},
        {"forgiato_multato","Forgiato Multato"},
        {"forgiato_solcare","Forgiato Solcare ECL"},
        {"forgiato_spettro","Forgiato Spettro M"},
        {"jeep_rim","Jeep Rim"},
        {"rotiform_kps","Rotiform KPS"},
        {"rotiform_ozr","Rotiform OZR"},
        {"vw_rim","Volkswagen Rim"},
        {"vorsteiner_vff109","Vorsteiner V-FF109"},
        {"vorsteiner_vfe403","Vorsteiner VFE403"},
        {"vorsteiner_vfe404","Vorsteiner VFE404"},
        {"vossen_cg203","Vossen CG203"},
        {"vossen_hf5","Vossen HF-5"},
        {"vossen_hf5_black","Vossen HF-5 Black"},
        {"vossen_lc109t","Vossen LC109T"},
        {"vossen_vfs1","Vossen VFS1"},
        {"vossen_vfs4","Vossen VFS4"},
        {"vossen_vps310t","Vossen VPS 310T"},
        {"vossen_vps315t","Vossen VPS 315T"},
    };
    private final NativeHome home;
    private final NativeSceneView scene;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    // UI-thread copy. LIGHTS follows the bit order from LOW through READY.
    private final NativeSceneState preview = new NativeSceneState();
    private TextView[] lightButtons;
    private int automaticLamps;
    private final int[] openings = new int[OPENINGS.length];
    private static final String[] OPEN_KEYS = {"doorFLOpen","doorFROpen","doorRLOpen","doorRROpen",
            "trunkOpen","windowFL","windowFR","windowRL","windowRR","sunroofOpen","curtainOpen","mirrorsOpen"};
    private volatile boolean released;
    private volatile int generation;
    private String pendingWheel;
    private String pendingWheelTrim;
    private int wheelSelection;
    private Runnable repaintCatalog;
    private Runnable repaintEnvironment;
    private AlertDialog colorDialog;
    private View colorAnchor;
    private String picker;
    private boolean pickerOpenApp;
    private final String[] cameraSlots;

    NativeControls(NativeHome home) {
        this.home = home;
        scene = home.scene;
        cameraSlots = NativeCameraSettings.slots(home.desktop.store);
        for (int i=0;i<cameraSlots.length;i++) {
            if (!cameraSlots[i].isEmpty()) scene.setCameraSlot("view"+i,cameraSlots[i]);
        }
    }

    void restorePreview() {
        JSONObject lights = home.options("lights");
        for (int i=0;i<LIGHTS.length;i++) {
            boolean on = lights.optBoolean(LIGHTS[i]);
            preview.setLight(1 << i,on,0);
            if (preview.previewLightOn(i)) scene.setLight(LIGHTS[i],true);
        }
        syncBeamTheme();
        for (int i=0;i<openings.length;i++) {
            float fallback = i>=5 && i<=8 ? home.number("windowsOpen",0) : 0;
            openings[i] = Math.max(0,Math.min(100,Math.round(home.number(OPEN_KEYS[i],fallback))));
            if (openings[i]>0) scene.setOpening(i,openings[i]/100f);
        }
        int speed = Math.max(0,Math.min(240,Math.round(home.number("motionSpeed",0)*40)));
        int steerTenths = Math.max(-350,Math.min(350,Math.round(home.number("wheelAngle",0)*10)));
        if (speed>0) scene.setSpeedKmh(speed);
        if (steerTenths!=0) scene.setSteeringDegrees(steerTenths/10f);
    }

    void resetVehicleSession() {
        preview.resetVehicleSession();
        automaticLamps = 0;
        syncBeamTheme();
        if (lightButtons != null && home.showing("lights")) {
            for (int i=0;i<LIGHTS.length;i++) paintLight(i);
        }
    }

    void lightSignal(String key, String raw) {
        int changed = preview.previewLightSignal(key,raw);
        if (NativeSceneState.Signal.LOW_BEAM.key.equals(key) ||
                NativeSceneState.Signal.HIGH_BEAM.key.equals(key)) syncBeamTheme();
        if (changed == 0 || lightButtons == null || !home.showing("lights")) return;
        for (int i=0;i<LIGHTS.length;i++) {
            if ((changed & (1 << i)) != 0) paintLight(i);
        }
    }

    private boolean lampHighlighted(int i) {
        return preview.previewLightOn(i) || (automaticLamps & (1 << i)) != 0;
    }

    private void paintLight(int i) {
        boolean auto = !preview.previewLightOn(i) && (automaticLamps & (1 << i)) != 0;
        TextView button = lightButtons[i];
        button.setText(auto ? LIGHT_LABELS[i] + " · auto" : LIGHT_LABELS[i]);
        paintButton(button, lampHighlighted(i));
    }

    private void refreshAutomaticLamps() {
        int next = scene.automaticLamps();
        int changed = automaticLamps ^ next;
        if (changed == 0 || lightButtons == null) return;
        automaticLamps = next;
        for (int i=0;i<LIGHTS.length;i++) if ((changed & (1 << i)) != 0) paintLight(i);
    }

    private void syncBeamTheme() {
        home.desktop.setNight(NativeSceneState.autoNightForBeams(preview.lights,
                home.read(NativeSceneState.Signal.LOW_BEAM.key),home.read(NativeSceneState.Signal.HIGH_BEAM.key)));
    }

    private void toggleLight(int index) {
        String key = LIGHTS[index];
        boolean on = !preview.previewLightOn(index);
        if ("highbeam".equals(key) && on && !preview.previewLightOn(0)) {
            home.toast("Ligue o farol baixo primeiro");
            return;
        }
        int flag = 1 << index;
        preview.setLight(flag,on,0);
        if (lightButtons != null && (automaticLamps & flag) != 0) paintLight(index);
        scene.setLight(key,on);
        // Persist only this gesture and its exclusions, never unrelated bus state.
        int touched = flag | NativeSceneState.excludedLights(flag,on);
        JSONObject lights = NativeDesktopStore.copy(home.options("lights"));
        for (int i=0;i<LIGHTS.length;i++) {
            if ((touched & (1 << i)) != 0) NativeDesktopStore.put(lights,LIGHTS[i],preview.previewLightOn(i));
        }
        home.put("lights",lights);
        syncBeamTheme();
    }
    void release() {
        released = true;
        if (colorDialog!=null) colorDialog.dismiss();
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
    }

    private boolean showingCamera() {
        return home.showing("camera") || home.showing("pose") || home.showing("openModelSettings");
    }

    void action(String id) {
        if ("openModelSettings".equals(id) && showingCamera()) return;
        if ("camera".equals(id) ? showingCamera() : home.showing(id)) {
            home.closePopup();
            return;
        }
        switch (id) {
            case "model": NativeVehicleSetup.cycleTrim(home); return;
            case "perf":
                String current = home.pref("resScaleMode","off");
                String next = PERF[(Arrays.asList(PERF).indexOf(current)+1)%PERF.length];
                scene.setPerfMode(next);
                home.put("resScaleMode",next);
                home.toast("Desempenho · "+next.toUpperCase(java.util.Locale.ROOT));
                return;
            case "pickDefaultApp:navigation": pickApp("navigation",false); return;
            case "pickDefaultApp:media": pickApp("media",false); return;
            case "openMediaApp": launchCard("media"); return;
            case "openNavigation": launchCard("navigation"); return;
        }
        modelPanel(id, new java.util.HashMap<>());
    }

    private void modelPanel(String id, java.util.Map<String,Integer> offsets) {
        generation++;
        LinearLayout group = column();
        switch (id) {
            case "openModelSettings":
            case "camera":
            case "pose":
                camera(group);
                break;
            case "paint":
                NativeVehicleSetup setup = new NativeVehicleSetup(home);
                group.addView(setup.paintPalette(),MATCH_PARENT,WRAP_CONTENT);
                String paint = home.pref("carColor","#F4F5F7");
                NativeAppearance finish = home.paintFinish(paint);
                LinearLayout finishControls = new LinearLayout(home.activity);
                finishControls.setOrientation(LinearLayout.VERTICAL);
                SeekBar metalness = slider(finishControls,"Metalizado",0,100,Math.round(finish.metallic*100),"%",v -> finish("metalness",v));
                SeekBar roughness = slider(finishControls,"Rugosidade",0,100,Math.round(finish.roughness*100),"%",v -> finish("roughness",v));
                Runnable refreshFinish = () -> {
                    NativeAppearance current = home.paintFinish(home.pref("carColor",NativeAppearance.WHITE));
                    metalness.setProgress(Math.round(current.metallic*100));
                    roughness.setProgress(Math.round(current.roughness*100));
                };
                TextView customPaint = colorChoice(group,"carColor","Pintura personalizada",NativeAppearance.WHITE,() -> {
                    setup.paintSwatches();
                    refreshFinish.run();
                });
                group.addView(finishControls,MATCH_PARENT,WRAP_CONTENT);
                setup.setOnPaintChanged(() -> {
                    paintColorSwatch(customPaint,NativeAppearance.swatch(home.pref("carColor",NativeAppearance.WHITE)));
                    refreshFinish.run();
                });
                group.addView(button("Restaurar acabamento da cor",() -> {
                    String current = home.pref("carColor","#F4F5F7");
                    JSONObject all = NativeDesktopStore.copy(home.options("paintFinish"));
                    all.remove(home.paintFinish(current).key);
                    home.put("paintFinish",all);
                    home.applyFinish(current);
                    refreshFinish.run();
                }),MATCH_PARENT,dp(46));
                slider(group,"Película",0,100,Math.round(home.number("windowTint",.5f)*100),"%",v -> {
                    home.put("windowTint",v/100f);
                    scene.setWindowTint(v);
                });
                wheelFinish(group);
                group.addView(button("Redefinir cores",() -> {
                    home.put("carColor",NativeAppearance.STOCK);
                    home.put("windowTint",.5f);
                    home.put("wheelColor","#121212");
                    home.put("wheelMetalness",1);
                    home.put("wheelRoughness",.14f);
                    home.put("wheelTintOverride",false);
                    home.applyBodyColor(NativeAppearance.STOCK);
                    scene.setWindowTint(50);
                    applyWheelAppearance();
                    home.closePopup();
                    action(id);
                }),MATCH_PARENT,dp(46));
                break;
            case "performance":
                header(group,"Resolução da cena 3D");
                choices(group,new String[]{"Desligado · resolução integral",
                        "Nível 1 · ajustar em órbita ou abaixo de 14 FPS em movimento",
                        "Nível 2 · ajustar em órbita e em movimento",
                        "Ativado · reduzir durante a animação",
                        "Máximo · manter a resolução nativa"},1,
                        i -> PERF[i].equals(home.pref("resScaleMode","off")),i -> {
                            home.put("resScaleMode",PERF[i]);
                            scene.setPerfMode(PERF[i]);
                        });
                break;
            case "speed": motion(group); break;
            case "doors": doors(group); break;
            case "lights":
                header(group,"Iluminação simulada");
                automaticLamps = 0;
                TextView[] lamps = choices(group,LIGHT_LABELS,2,this::lampHighlighted,this::toggleLight);
                lightButtons = lamps;
                group.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    private final Runnable readout = NativeControls.this::refreshAutomaticLamps;
                    @Override public void onViewAttachedToWindow(View view) {
                        scene.observeMotion(readout);
                        readout.run();
                    }
                    @Override public void onViewDetachedFromWindow(View view) {
                        scene.stopObservingMotion(readout);
                        if (lightButtons == lamps) lightButtons = null;
                    }
                });
                for (int i=0;i<LIGHTS.length;i++) {
                    String key = LIGHTS[i];
                    if (!key.startsWith("fog")) continue;
                    lamps[i].setOnLongClickListener(view -> {
                        home.selectLens(key);
                        return true;
                    });
                }
                TextView hint = home.text("Mantenha o botão de neblina pressionado para escolher a lente.",13);
                hint.setTextColor(ink());
                hint.setPadding(dp(8),dp(8),dp(8),dp(8));
                group.addView(hint,MATCH_PARENT,WRAP_CONTENT);
                header(group,"Sombra no chão");
                LinearLayout shadow = new LinearLayout(home.activity);
                shadow.setOrientation(LinearLayout.VERTICAL);
                group.addView(shadow,MATCH_PARENT,WRAP_CONTENT);
                shadowControls(shadow);
                group.addView(button("Restaurar sombra",() -> {
                    home.put("groundShadow",new JSONObject());
                    scene.setGroundShadow(null);
                    shadowControls(shadow);
                }),MATCH_PARENT,dp(46));
                break;
            case "wheels": wheels(group); break;
            case "tune":
                header(group,"Ajustes da roda");
                TextView[] sizes = wheelDimensions(group);
                NativeVehicleSetup tuning = new NativeVehicleSetup(home);
                group.addView(tuning.build(false,() -> {
                    for (int i=0;i<sizes.length;i++) paintButton(sizes[i],home.wheelDiameter()==19+i);
                }),MATCH_PARENT,WRAP_CONTENT);
                break;
            case "env":
                header(group,"Ambiente");
                slider(group,"Exposição",30,180,Math.round(home.number("exposure",1)*100),"%",v -> {
                    home.put("exposure",v/100f);
                    scene.setExposure(v/100f);
                    home.updateBackdrop();
                });
                slider(group,"Intensidade da luz",0,600,Math.round(home.number("lightIntensity",1.1f)*100),"%",v -> {
                    home.put("lightIntensity",v/100f);
                    scene.setLightIntensity(v/100f);
                });
                choices(group,new String[]{"Manter iluminação diurna à noite"},1,
                        i -> home.flag("nightKeepDayLighting",true),i -> {
                            boolean next = !home.flag("nightKeepDayLighting",true);
                            home.put("nightKeepDayLighting",next);
                            scene.setNightKeepDayLighting(next);
                        });
                group.addView(button("Importar HDR…",() -> home.onAction("openEnvironmentFile")),MATCH_PARENT,dp(46));
                environmentChoices(group);
                header(group,"Fundo e tonalidade");
                colorChoice(group,"dayBg","Fundo diurno","#EFEFEF");
                colorChoice(group,"nightBg","Fundo noturno","#060606");
                colorChoice(group,"vignette","Cor da vinheta","#000000");
                slider(group,"Intensidade da vinheta",0,95,home.options("vignette").optInt("intensity",30),"%",v -> {
                    nested("vignette","intensity",v);
                    home.updateBackdrop();
                });
                slider(group,"Contraste",0,100,home.options("grade").optInt("contrast"),"%",v -> {
                    nested("grade","contrast",v);
                    home.applyGrade();
                });
                slider(group,"Brancos",0,100,home.options("grade").optInt("whites"),"%",v -> {
                    nested("grade","whites",v);
                    home.applyGrade();
                });
                break;
            default: return;
        }
        ScrollView scroll = new ScrollView(home.activity);
        scroll.addView(group,MATCH_PARENT,WRAP_CONTENT);
        LinearLayout panel = new LinearLayout(home.activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout tabs = column();
        // Reserve the upper right corner for NativeHome's close button.
        tabs.setPadding(dp(6),dp(5),dp(60),0);
        boolean cameraTab = "camera".equals(id) || "pose".equals(id) || "openModelSettings".equals(id);
        String current = cameraTab ? "camera" : id;
        String[] mainTabs = {"camera","paint","wheels","tune","env"};
        boolean advanced = !"camera".equals(current) && !"paint".equals(current)
                && !"wheels".equals(current) && !"tune".equals(current);
        java.util.function.Consumer<String> select = target -> {
            if (current.equals(target)) return;
            offsets.put(current,scroll.getScrollY());
            modelPanel(target,offsets);
        };
        choices(tabs,new String[]{"Câmera","Pintura","Rodas","Ajustes","Avançado"},5,
                i -> i==4 ? advanced : current.equals(mainTabs[i]),
                i -> { if (i!=4 || !advanced) select.accept(mainTabs[i]); });
        panel.addView(tabs,MATCH_PARENT,WRAP_CONTENT);
        if (advanced) {
            String[] sections = {"env","speed","doors","lights","performance"};
            choices(panel,new String[]{"Ambiente","Movimento","Aberturas","Luzes","Desempenho"},5,
                    i -> current.equals(sections[i]),i -> select.accept(sections[i]));
        }
        if (!cameraTab) {
            choices(group,new String[]{"Exibir FPS","Raio X","Salvar"},3,
                    i -> i==0 ? home.flag("showFps",false)
                            : i==1 && home.desktop.store.active().config.optBoolean("nativeXray"),
                    i -> {
                        if (i==0) home.showFps(!home.flag("showFps",false));
                        else if (i==1) home.desktop.handleDockCommand("xray");
                        else home.saveView(true);
                    });
        }
        panel.addView(scroll,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        home.showPanel(id,panel,!"paint".equals(id) && !"tune".equals(id),null,offsets.isEmpty());
        Integer y = offsets.get(current);
        if (y!=null && y>0) scroll.post(() -> scroll.scrollTo(0,y));
    }

    private void environmentChoices(LinearLayout group) {
        NativeEnvironmentSelection selection = home.environment;
        TextView imported = button("HDR importado",home::selectImportedEnvironment);
        imported.setContentDescription("HDR importado");
        group.addView(imported,MATCH_PARENT,dp(46));
        TextView[] presets = choices(group,ENV_LABELS,2,i -> ENV[i].equals(selection.active()),
                i -> home.selectEnvironment(ENV[i]));
        Runnable repaint = () -> {
            String uri = selection.imported();
            boolean loading = selection.loading();
            imported.setEnabled(!loading && !uri.isEmpty());
            imported.setAlpha(imported.isEnabled() || loading ? 1f : .45f);
            imported.setText(loading ? "Carregando HDR…" : "HDR importado");
            paintButton(imported,!loading && !uri.isEmpty() && uri.equals(selection.active()));
            for (int i=0;i<presets.length;i++) paintButton(presets[i],ENV[i].equals(selection.active()));
        };
        group.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                repaintEnvironment = repaint;
                repaint.run();
            }
            @Override public void onViewDetachedFromWindow(View view) {
                if (repaintEnvironment==repaint) repaintEnvironment = null;
            }
        });
    }

    void refreshEnvironment() {
        if (repaintEnvironment!=null) repaintEnvironment.run();
    }

    private void shadowControls(LinearLayout group) {
        group.removeAllViews();
        NativeSceneGroundShadow shadow = NativeSceneGroundShadow.decode(home.options("groundShadow"));
        shadowRow(group,"Intensidade","gain",shadow.gain,10,4,20);
        shadowRow(group,"Suavidade","soft",shadow.soft,4,1,16);
        shadowRow(group,"Contato","contact",shadow.contact,10,0,15);
    }

    private void shadowRow(LinearLayout group,String label,String key,float initial,int scale,int min,int max) {
        LinearLayout row = new LinearLayout(home.activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = home.text(label,15);
        title.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        title.setTextColor(ink());
        row.addView(title,new LinearLayout.LayoutParams(0,dp(46),1));
        TextView value = home.text("",16);
        value.setTextColor(ink());
        IntConsumer adjust = direction -> {
            int previous = (int)value.getTag();
            int next = Math.max(min,Math.min(max,previous+direction));
            double number = (double)next/scale;
            value.setText(String.format(java.util.Locale.getDefault(),scale==4 ? "%.2f" : "%.1f",number));
            value.setTag(next);
            if (next==previous) return;
            nested("groundShadow",key,number);
            scene.setGroundShadow(home.options("groundShadow"));
        };
        value.setTag(Math.round(initial*scale));
        adjust.accept(0);
        TextView less = button("−",() -> adjust.accept(-1));
        TextView more = button("+",() -> adjust.accept(1));
        less.setContentDescription("Diminuir "+label.toLowerCase(java.util.Locale.ROOT));
        more.setContentDescription("Aumentar "+label.toLowerCase(java.util.Locale.ROOT));
        row.addView(less,dp(48),dp(46));
        row.addView(value,dp(64),dp(46));
        row.addView(more,dp(48),dp(46));
        group.addView(row,MATCH_PARENT,dp(54));
    }

    private void camera(LinearLayout group) {
        header(group,"Câmera");
        CameraTiles tiles = new CameraTiles();
        tiles.addCurrent(group);
        choices(group,new String[]{"Órbita","Ciclo de 60 s"},2,
                i -> i==0 ? home.flag("camOrbitEnabled",false) : i==1 && home.flag("camCycleEnabled",false),
                i -> {
                    String key = i==0 ? "camOrbitEnabled" : "camCycleEnabled";
                    boolean enabled = !home.flag(key,false);
                    home.put(key,enabled);
                    if (i==0) scene.setOrbit(enabled);
                    else scene.setCameraCycle(enabled);
                });
        choices(group,new String[]{"Perspectiva","Ortográfica"},2,
                i -> home.flag("camOrthoEnabled",false)==(i==1),i -> {
                    home.put("camOrthoEnabled",i==1);
                    scene.setOrthographic(i==1);
                    tiles.refreshCurrent();
                });
        String[] toggles = {"camEventEnabled","cameraShortcutEnabled"};
        choices(group,new String[]{"Câmera de eventos","Atalho de câmera"},2,i -> home.flag(toggles[i],false),i -> {
            boolean enabled = !home.flag(toggles[i],false);
            home.put(toggles[i],enabled);
            if (i==0) scene.setEventCamera(enabled);
        });
        tiles.addPresets(group);
        header(group,"Vistas salvas");
        tiles.addSaved(group);
        float fov = NativeCameraSettings.fov(home.desktop.store,home.desktop.cameraConfig());
        slider(group,"Campo de visão",15,60,Math.round(fov),"°",v -> {
            home.put("camFov",v);
            scene.setCameraFov(v);
            tiles.refreshCurrent();
        });
    }

    private void finish(String property,int value) {
        String paint = home.pref("carColor","#F4F5F7");
        NativeAppearance finish = home.paintFinish(paint);
        JSONObject entry = new JSONObject();
        NativeDesktopStore.put(entry,"metalness",finish.metallic);
        NativeDesktopStore.put(entry,"roughness",finish.roughness);
        NativeDesktopStore.put(entry,property,value/100f);
        nested("paintFinish",finish.key,entry);
        home.applyFinish(paint);
    }

    private void nested(String group,String property,Object value) {
        JSONObject copy = NativeDesktopStore.copy(home.options(group));
        NativeDesktopStore.put(copy,property,value);
        home.put(group,copy);
    }

    /** Keep the thumbnails only for this menu. Issue one offscreen render at a time. */
    private final class CameraTiles {
        private final int menu = generation;
        private final TextView[] buttons = new TextView[cameraSlots.length];
        private final boolean[] pending = new boolean[cameraSlots.length];
        private static final long PREVIEW_INTERVAL_MS = 900;
        private TextView[] presets;
        private String selected;
        private int deleteArmed = -1;
        private LinearLayout deleteRow;
        private TextView deleteButton;
        private boolean busy;

        private TextView current;
        private boolean pendingCurrent = true;
        private String previewPose;
        private final Runnable poll = new Runnable() {
            @Override public void run() {
                if (!active()) return;
                syncSelected();
                String pose = scene.displayedFramePose();
                if (pose!=null && !pose.equals(previewPose)) pendingCurrent = true;
                next();
                current.postDelayed(this,PREVIEW_INTERVAL_MS);
            }
        };

        void addPresets(LinearLayout group) {
            presets = choices(group,CAMERA_LABELS,3,i -> PRESETS[i].equals(selected),
                    i -> select(PRESETS[i]));
        }

        private void select(String key) {
            if (key!=null) scene.setCameraPreset(key);
            paintSelected(key);
            refreshCurrent();
        }

        private void syncSelected() {
            paintSelected(scene.activeCameraPreset());
        }

        private void paintSelected(String key) {
            if (java.util.Objects.equals(selected,key)) return;
            String previous = selected;
            selected = key;
            // The named views and the six saved tiles share one camera selection.
            for (int i=0;i<presets.length;i++) {
                if (PRESETS[i].equals(previous) || PRESETS[i].equals(key))
                    paintButton(presets[i],PRESETS[i].equals(key));
            }
            for (int i=0;i<buttons.length;i++) {
                String slot = "view"+i;
                if (slot.equals(previous) || slot.equals(key)) paintTile(i);
            }
        }

        private void armDelete(int slot) {
            int previous = deleteArmed;
            deleteArmed = slot;
            if (previous>=0) paintTile(previous);
            if (slot>=0) {
                paintTile(slot);
                deleteButton.setText(home.activity.getString(R.string.camera_delete_slot, slot + 1));
            }
            deleteRow.setVisibility(slot>=0 ? View.VISIBLE : View.GONE);
        }

        private void delete() {
            if (deleteArmed<0) return;
            int slot = deleteArmed;
            armDelete(-1);
            if (("view"+slot).equals(selected)) select(null);
            update(slot,"");
        }

        private void tap(int slot) {
            if (deleteArmed>=0) {
                if (deleteArmed==slot) delete();
                else armDelete(-1);
            } else if (cameraSlots[slot].isEmpty()) save(slot);
            else select("view"+slot);
        }

        private final Runnable refresh = () -> {
            previewPose = null;
            if (!active()) return;
            pendingCurrent = true;
            next();
        };

        void refreshCurrent() {
            current.removeCallbacks(refresh);
            current.postDelayed(refresh,1100);
        }

        void addCurrent(LinearLayout group) {
            LinearLayout row = new LinearLayout(home.activity);
            group.addView(row,MATCH_PARENT,WRAP_CONTENT);
            current = home.text("Vista atual",12);
            current.setContentDescription("Vista atual");
            current.setTextColor(ink());
            current.setGravity(Gravity.CENTER);
            row.addView(current,dp(95),dp(82));
            TextView save = button(home.activity.getString(R.string.camera_save_on_desktop),() -> {});
            save.setOnClickListener(v -> {
                if (!home.saveView(false)) return;
                armDelete(-1);
                select(null);
                save.setText(R.string.camera_saved);
                save.removeCallbacks(restoreSaveLabel);
                save.postDelayed(restoreSaveLabel,1400);
            });
            saveButton = save;
            row.addView(save,new LinearLayout.LayoutParams(0,dp(72),1));
        }

        private TextView saveButton;
        private final Runnable restoreSaveLabel = () -> saveButton.setText(R.string.camera_save_on_desktop);

        void addSaved(LinearLayout group) {
            LinearLayout row = new LinearLayout(home.activity);
            group.addView(row,MATCH_PARENT,WRAP_CONTENT);
            for (int i=0;i<buttons.length;i++) {
                int slot = i;
                TextView tile = button("",() -> tap(slot));
                buttons[i] = tile;
                tile.setOnLongClickListener(v -> {
                    if (cameraSlots[slot].isEmpty()) return false;
                    armDelete(slot);
                    return true;
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,dp(82),1);
                lp.setMargins(dp(3),dp(4),dp(3),dp(4));
                row.addView(tile,lp);
                bind(i);
            }
            deleteRow = new LinearLayout(home.activity);
            deleteButton = button("",this::delete);
            deleteRow.addView(deleteButton,new LinearLayout.LayoutParams(0,dp(44),1));
            deleteRow.addView(button("Substituir",() -> {
                int slot = deleteArmed;
                armDelete(-1);
                if (slot>=0) save(slot);
            }),new LinearLayout.LayoutParams(0,dp(44),1));
            deleteRow.addView(button("Cancelar",() -> armDelete(-1)),new LinearLayout.LayoutParams(0,dp(44),1));
            deleteRow.setVisibility(View.GONE);
            group.addView(deleteRow,MATCH_PARENT,WRAP_CONTENT);
            current.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {
                    syncSelected();
                    view.postDelayed(poll,300);
                }
                @Override public void onViewDetachedFromWindow(View view) {
                    view.removeCallbacks(poll);
                    view.removeCallbacks(refresh);
                    saveButton.removeCallbacks(restoreSaveLabel);
                }
            });
        }

        private void bind(int i) {
            boolean filled = !cameraSlots[i].isEmpty();
            TextView tile = buttons[i];
            tile.setCompoundDrawables(null,null,null,null);
            pending[i] = filled;
            paintTile(i);
        }

        private void paintTile(int slot) {
            TextView tile = buttons[slot];
            boolean filled = !cameraSlots[slot].isEmpty();
            boolean deleting = deleteArmed==slot;
            tile.setContentDescription((deleting ? "Excluir vista " : filled ? "Vista " : "Salvar na vista ")+(slot+1));
            tile.setText(deleting ? "EXCL" : filled ? String.valueOf(slot+1) : "+");
            paintButton(tile,filled && ("view"+slot).equals(selected));
            if (deleting) {
                GradientDrawable fill = home.box(0x30ff4545,12);
                fill.setStroke(dp(1),0xffff7777);
                tile.setBackground(fill);
            }
        }

        private void save(int slot) {
            JSONObject camera = home.displayedCamera();
            if (camera==null) { home.toast("Aguarde o carro aparecer para salvar a vista"); return; }
            update(slot,camera.optString("nativePose"));
            android.animation.ObjectAnimator.ofFloat(buttons[slot],View.ALPHA,.35f,1f,.6f,1f)
                    .setDuration(700).start();
            home.toast("Vista salva");
        }

        private void update(int i,String pose) {
            String key = "view"+i;
            cameraSlots[i] = pose;
            home.put("nativeCamera_"+key,pose);
            scene.setCameraSlot(key,pose);
            bind(i);
            next();
        }

        private boolean active() {
            return !released && current.isAttachedToWindow() && generation==menu
                    && showingCamera();
        }

        private void next() {
            if (busy || !active() || !home.interactive()) return;
            for (int i=-1;i<pending.length;i++) {
                if (i<0 ? !pendingCurrent : !pending[i]) continue;
                if (i<0) pendingCurrent=false;
                else pending[i] = false;
                busy = true;
                int slot = i;
                TextView target = slot<0 ? current : buttons[slot];
                String pose = slot<0 ? scene.displayedFramePose() : cameraSlots[slot];
                scene.requestCameraThumbnail(slot<0 ? "current" : "view"+slot,bitmap -> {
                    busy = false;
                    if (bitmap!=null) {
                        if (active() && (slot<0 || pose.equals(cameraSlots[slot]))) {
                            BitmapDrawable icon = new BitmapDrawable(home.getResources(),bitmap);
                            icon.setBounds(0,0,dp(58),dp(58));
                            target.setCompoundDrawables(null,icon,null,null);
                            if (slot<0) previewPose = pose;
                        } else bitmap.recycle();
                    }
                    if (active()) target.postOnAnimation(this::next);
                });
                break;
            }
        }
    }

    private static int speedProgress(float kmh) {
        return Math.max(0, Math.min(200, Math.round(kmh)));
    }

    private static String speedCaption(float kmh) {
        return "Velocidade    " + Math.round(Math.abs(kmh)) + " km/h" + (kmh < 0 ? " ↩" : "");
    }

    private void motion(LinearLayout group) {
        header(group,"Movimento simulado");
        float initialSpeed = scene.motionSpeedKmh();
        TextView speedLabel = home.text(speedCaption(initialSpeed),14);
        // Keep 1 km/h readout precision for telemetry. The manual range has 100
        // intervals and applies even when the live thumb is pinned in reverse.
        SeekBar velocity = new SeekBar(home.activity) {
            private int pointer = -1;
            private int preview, initial;

            @Override public boolean onTouchEvent(MotionEvent event) {
                if (!isEnabled()) return false;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    pointer = event.getPointerId(0);
                    getParent().requestDisallowInterceptTouchEvent(true);
                    setPressed(true);
                    preview = -1;
                }
                if (pointer == -1) return true;
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    int at = event.findPointerIndex(pointer);
                    if (at < 0) return true;
                    float x = event.getX(at) - getPaddingLeft();
                    int width = getWidth() - getPaddingLeft() - getPaddingRight();
                    int speed = 2 * Math.max(0,Math.min(100,Math.round(100f*x/Math.max(1,width))));
                    if (action == MotionEvent.ACTION_DOWN) initial = speed;
                    if (speed != preview) {
                        preview = speed;
                        if (getProgress() == speed) speedLabel.setText(speedCaption(speed));
                        else setProgress(speed);
                        scene.setSpeedKmh(speed);
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL ||
                        (action == MotionEvent.ACTION_POINTER_UP && event.getPointerId(event.getActionIndex()) == pointer)) {
                    pointer = -1;
                    setPressed(false);
                    getParent().requestDisallowInterceptTouchEvent(false);
                    // Keep the last displayed preview on interruption, as the native slider does.
                    home.put("motionSpeed",preview/40f);
                    if (action == MotionEvent.ACTION_UP && initial == preview) performClick();
                }
                return true;
            }
            @Override public boolean performClick() { return super.performClick(); }
        };
        slider(group,"Velocidade",0,200,speedProgress(initialSpeed),speedLabel,velocity,
                NativeControls::speedCaption,v -> {
            scene.setSpeedKmh(v); home.put("motionSpeed",v/40f);
        });
        velocity.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        velocity.setKeyProgressIncrement(2);
        SeekBar steering = slider(group,"Direção",-350,350,scene.steeringTenths(),"°",true,v -> {
            scene.setSteeringDegrees(v/10f); home.put("wheelAngle",v/10f);
        });
        // Coalesce updates from displayed frames. Static scenes need no timer.
        class Readout implements View.OnAttachStateChangeListener, Runnable {
            private boolean pending;
            private float shownSpeed = initialSpeed;
            private final Runnable refresh = () -> {
                pending = false;
                if (!home.interactive() || !group.isShown()) return;
                if (!velocity.isPressed()) {
                    float speed = scene.motionSpeedKmh();
                    update(velocity,speedProgress(speed));
                    // In-range progress changes already refresh the caption in the slider listener.
                    if (shownSpeed != speed && (speed < 0 || shownSpeed < 0 || speed > 200 || shownSpeed > 200)) {
                        speedLabel.setText(speedCaption(speed));
                    }
                    shownSpeed = speed;
                }
                update(steering,scene.steeringTenths()+350);
            };
            @Override public void onViewAttachedToWindow(View view) {
                scene.observeMotion(this);
                run();
            }
            @Override public void onViewDetachedFromWindow(View view) {
                scene.stopObservingMotion(this);
                view.removeCallbacks(refresh);
                pending = false;
            }
            @Override public void run() {
                float speed = scene.motionSpeedKmh();
                if (pending || (shownSpeed == speed && velocity.getProgress()==speedProgress(speed) &&
                        steering.getProgress()==scene.steeringTenths()+350)) return;
                pending = true;
                group.postDelayed(refresh,100);
            }
            private void update(SeekBar bar,int progress) {
                if (!bar.isPressed() && bar.getProgress()!=progress) bar.setProgress(progress);
            }
        }
        group.addOnAttachStateChangeListener(new Readout());
        group.addView(button("Parar",() -> {
            velocity.setProgress(0);
            speedLabel.setText(speedCaption(0));
            home.put("motionSpeed",0);
            scene.setSpeedKmh(0);
        }),MATCH_PARENT,dp(50));
    }

    private void doors(LinearLayout group) {
        header(group,"Aberturas");
        group.addView(NativePanelStatus.vehicleOpenings(home.openingPanels()),MATCH_PARENT,WRAP_CONTENT);

        header(group,"Simulação do modelo 3D");
        NativeSceneState.OpeningTargets targets = scene.openingTargets();
        targets.copyInto(openings);
        int modelCount = NativeSceneState.TRUNK + 1;
        SeekBar[] levels = new SeekBar[modelCount];
        TextView[] toggles = choices(group,Arrays.copyOf(OPENINGS, modelCount),2,i -> openings[i]>0,i -> {
            setOpening(i,openings[i]>0 ? 0 : 100);
            if (levels[i]!=null) levels[i].setProgress(openings[i]);
        });
        for (int i=0;i<modelCount;i++) toggles[i].setContentDescription(modelOpeningLabel(i));
        TextView roof = button("Simular teto e cortina",() ->
                toggleSimulatedOpenings(NativeSceneState.ROOF,NativeSceneState.SHADE));
        group.addView(button("Simular portas, porta-malas, teto e cortina",() -> {
            int target = toggleSimulatedOpenings(BODY_OPENINGS);
            for (int panel=0;panel<modelCount;panel++) {
                paintButton(toggles[panel],target>0);
                levels[panel].setProgress(target);
            }
        }),MATCH_PARENT,dp(46));
        group.addView(roof,MATCH_PARENT,dp(46));
        header(group,"Ajuste fino do modelo");
        for (int door=0;door<NativeSceneState.TRUNK;door+=2) {
            LinearLayout row = new LinearLayout(home.activity);
            group.addView(row,MATCH_PARENT,WRAP_CONTENT);
            for (int panel=door;panel<door+2;panel++) {
                LinearLayout cell = new LinearLayout(home.activity);
                cell.setOrientation(LinearLayout.VERTICAL);
                row.addView(cell,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
                levels[panel] = modelOpeningSlider(cell,panel,toggles[panel]);
            }
        }
        levels[NativeSceneState.TRUNK] = modelOpeningSlider(group,NativeSceneState.TRUNK,toggles[NativeSceneState.TRUNK]);
        header(group,"Vidros e retrovisores simulados");
        int firstWindow = NativeSceneState.WINDOWS;
        TextView[] glass = choices(group,Arrays.copyOfRange(OPENINGS,firstWindow,NativeSceneState.ROOF),2,
                i -> openings[firstWindow+i]>0,
                i -> setOpening(firstWindow+i,openings[firstWindow+i]>0 ? 0 : 100));
        for (int i=0;i<glass.length;i++) glass[i].setContentDescription(modelOpeningLabel(firstWindow+i));
        group.addView(button("Simular todos os vidros",() -> {
            int target = toggleSimulatedOpenings(WINDOW_OPENINGS);
            for (TextView window : glass) paintButton(window,target>0);
        }),MATCH_PARENT,dp(46));
        TextView[] mirrors = choices(group,new String[]{OPENINGS[NativeSceneState.MIRRORS]},1,
                i -> openings[NativeSceneState.MIRRORS]>0,
                i -> setOpening(NativeSceneState.MIRRORS,openings[NativeSceneState.MIRRORS]>0 ? 0 : 100));
        mirrors[0].setContentDescription(modelOpeningLabel(NativeSceneState.MIRRORS));

        class Readout implements View.OnAttachStateChangeListener, Runnable {
            private final java.util.concurrent.atomic.AtomicBoolean pending =
                    new java.util.concurrent.atomic.AtomicBoolean();
            private final Runnable schedule = () -> {
                if (pending.compareAndSet(false,true)) main.post(this);
            };
            @Override public void onViewAttachedToWindow(View view) {
                targets.changed = schedule;
                run();
            }
            @Override public void onViewDetachedFromWindow(View view) {
                if (targets.changed == schedule) targets.changed = null;
                main.removeCallbacks(this);
                pending.set(false);
            }
            private void select(TextView button,boolean selected) {
                if (button.isSelected()!=selected) paintButton(button,selected);
            }
            @Override public void run() {
                pending.set(false);
                if (targets.changed != schedule) return;
                targets.copyInto(openings);
                boolean retry = false;
                for (int i=0;i<levels.length;i++) {
                    if (levels[i].isPressed()) {
                        retry |= levels[i].getProgress()!=openings[i];
                        continue;
                    }
                    select(toggles[i],openings[i]>0);
                    if (levels[i].getProgress()!=openings[i]) levels[i].setProgress(openings[i]);
                }
                for (int i=0;i<glass.length;i++) select(glass[i],openings[firstWindow+i]>0);
                select(mirrors[0],openings[NativeSceneState.MIRRORS]>0);
                select(roof,openings[NativeSceneState.ROOF]>0 || openings[NativeSceneState.SHADE]>0);
                if (retry && pending.compareAndSet(false,true)) main.postDelayed(this,100);
            }
        }
        group.addOnAttachStateChangeListener(new Readout());
    }

    private int toggleSimulatedOpenings(int... panels) {
        int target = 100;
        for (int panel : panels) {
            if (openings[panel]>0) {
                target = 0;
                break;
            }
        }
        for (int panel : panels) setOpening(panel,target);
        return target;
    }

    private SeekBar modelOpeningSlider(LinearLayout group,int panel,TextView toggle) {
        SeekBar control = slider(group,OPENINGS[panel],0,100,openings[panel],"%",value -> {
            setOpening(panel,value);
            paintButton(toggle,value>0);
        });
        control.setContentDescription(modelOpeningLabel(panel));
        return control;
    }

    private static String modelOpeningLabel(int panel) {
        return "Simulação · " + (panel < NativeSceneState.TRUNK ? "Porta " : "") + OPENINGS[panel];
    }

    private void setOpening(int i,int value) {
        openings[i] = value;
        home.put(OPEN_KEYS[i],value);
        scene.setOpening(i,value/100f);
    }

    void previewCommand(String command,String value) {
        String[] corners = {"fl","fr","rl","rr"};
        for (int i=0;i<4;i++) {
            if (command.equals("toggle_window_"+corners[i]) || command.equals("toggle_windows")
                    || command.equals("close_windows") || command.equals("open_windows")) {
                setOpening(i+5,command.startsWith("open") || command.startsWith("toggle") && openings[i+5]==0 ? 100 : 0);
            }
            if (command.equals("toggle_door_"+corners[i]) || command.equals("toggle_doors_all"))
                setOpening(i,openings[i]>0 ? 0 : 100);
        }
        int pos = command.contains("curtain") ? 10 : command.contains("sunroof") ? 9 :
                "toggle_trunk".equals(command) ? 4 : -1;
        if (pos<0) return;
        if (command.startsWith("set_")) {
            try { setOpening(pos,Math.min(100,Math.max(0,Integer.parseInt(value)))); }
            catch (NumberFormatException ignored) {}
        } else setOpening(pos,command.startsWith("open") || command.startsWith("toggle") && openings[pos]==0 ? 100 : 0);
    }

    void applyWheelAppearance() {
        scene.setWheelDepthOffset(home.number("wheelDepthOffset",Float.NaN));
        if (home.flag("wheelTintOverride",false)) {
            scene.setWheelPaint(readColor("wheelColor",0xff121212));
            scene.setWheelFinish(home.number("wheelMetalness",1),home.number("wheelRoughness",.14f));
        } else scene.clearWheelPaint();
        if (!home.pref("brakeColor","").isEmpty()) scene.setBrakePaint(readColor("brakeColor",0xffb42114));
    }

    private int readColor(String key,int fallback) {
        try { return android.graphics.Color.parseColor(home.pref(key,"")); }
        catch (IllegalArgumentException | IndexOutOfBoundsException ex) { return fallback; }
    }

    private TextView colorChoice(LinearLayout group,String key,String label,String fallback) {
        return colorChoice(group,key,label,fallback,() -> {});
    }

    private TextView colorChoice(LinearLayout group,String key,String label,String fallback,Runnable onApplied) {
        TextView item = home.text(label,14);
        paintButton(item,false);
        item.setOnClickListener(view -> {
            colorAnchor = view;
            colorDialog = new NativePanelColorPicker(home.activity).show(
                    label,selectedColor(key,fallback),hex -> previewColor(key,hex),() -> restoreColor(key),hex -> {
                        if ("vignette".equals(key)) nested(key,"color",hex);
                        else home.put(key,hex);
                        if ("carColor".equals(key)) home.applyBodyColor(hex);
                        else if ("wheelColor".equals(key) || "brakeColor".equals(key)) applyWheelAppearance();
                        else home.updateBackdrop();
                        paintColorSwatch(item,hex);
                        onApplied.run();
                    },() -> {
                        colorAnchor = null;
                        colorDialog = null;
                    });
        });
        item.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) {
                if (colorAnchor==view && colorDialog!=null) colorDialog.dismiss();
            }
        });
        paintColorSwatch(item,selectedColor(key,fallback));
        item.setPadding(dp(14),0,dp(14),0);
        group.addView(item,MATCH_PARENT,dp(44));
        return item;
    }

    private String selectedColor(String key,String fallback) {
        if ("vignette".equals(key)) return home.options(key).optString("color",fallback);
        String selected = home.pref(key,fallback);
        return "carColor".equals(key) ? NativeAppearance.swatch(selected) : selected;
    }

    private void previewColor(String key,String hex) {
        if (released) return;
        switch (key) {
            case "carColor":
                scene.setPaint(NativeAppearance.bodyColor(hex));
                home.applyFinish(hex);
                break;
            case "wheelColor":
                scene.setWheelPaint(NativeAppearance.background(hex,false));
                break;
            case "dayBg": case "nightBg": case "vignette":
                home.previewBackdropColor(key,hex);
                break;
            default: break;
        }
    }

    private void restoreColor(String key) {
        if (released) return;
        switch (key) {
            case "carColor":
                String paint = home.pref(key,NativeAppearance.WHITE);
                scene.setPaint(NativeAppearance.bodyColor(paint));
                home.applyFinish(paint);
                break;
            case "wheelColor":
                applyWheelAppearance();
                break;
            case "dayBg": case "nightBg": case "vignette":
                home.updateBackdrop();
                break;
            default: break;
        }
    }

    private void paintColorSwatch(TextView item,String current) {
        GradientDrawable color = home.box(NativeAppearance.background(current,false),14);
        color.setStroke(dp(1),home.desktop.isLightTheme() ? 0x65000000 : 0x70ffffff);
        color.setBounds(0,0,dp(26),dp(26));
        item.setCompoundDrawables(color,null,null,null);
    }

    private void wheels(LinearLayout group) {
        header(group,"Catálogo de aro");
        ScrollView catalog = new ScrollView(home.activity);
        LinearLayout catalogBody = column();
        catalog.addView(catalogBody,MATCH_PARENT,WRAP_CONTENT);
        // Keep both the suggested rim and tuning in reach on the head unit.
        group.addView(catalog,MATCH_PARENT,dp(225));
        catalog.setNestedScrollingEnabled(true);
        String stock = NativeSceneAssets.stockWheel(home.trim());
        String[] keys = new String[WHEELS.length-1];
        String[] labels = new String[keys.length];
        int next = 0;
        for (String[] option : WHEELS) {
            if (stock.equals(option[0])) continue;
            keys[next] = option[0];
            labels[next++] = option[1];
        }
        TextView[] chips = choices(catalogBody,labels,3,
                i -> keys[i].equals(home.selectedWheel()), i -> {
                    selectWheel(keys[i]);
                });
        final int request = generation;
        NativePanelWheelThumbnail[] thumbnails = new NativePanelWheelThumbnail[chips.length];
        Rect visible = new Rect();
        for (int i=0;i<chips.length;i++) {
            String thumbnail = i==0 ? stock : keys[i];
            TextView chip = chips[i];
            NativePanelWheelThumbnail icon = new NativePanelWheelThumbnail(() ->
                    !released && generation==request && chip.isShown() && home.showing("wheels")
                            && chip.getLocalVisibleRect(visible));
            icon.setBounds(0,0,dp(62),dp(62));
            thumbnails[i] = icon;
            chip.setCompoundDrawables(null,icon,null,null);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams)chip.getLayoutParams();
            lp.height = dp(102);
            io.execute(() -> {
                if (released || generation!=request) return;
                Bitmap decoded = null;
                try (InputStream stream = home.getResources().getAssets().open(
                        "www/assets/wheel-thumbnails/"+thumbnail+".png")) {
                    decoded = BitmapFactory.decodeStream(stream);
                } catch (java.io.IOException ignored) {}
                Bitmap thumb = decoded;
                main.post(() -> {
                    if (released || generation!=request || !chip.isAttachedToWindow()) {
                        if (thumb!=null) thumb.recycle();
                    } else icon.setImage(thumb);
                });
            });
        }
        header(group,"Ajustes da roda");
        TextView[] sizes = wheelDimensions(group);
        LinearLayout brake = new LinearLayout(home.activity);
        brake.setOrientation(LinearLayout.VERTICAL);
        String depthLabel = home.getResources().getString(R.string.wheel_brake_depth);
        java.util.function.IntFunction<String> depthText = mm ->
                home.getResources().getString(R.string.wheel_brake_depth_mm,depthLabel,mm);
        SeekBar depth = slider(brake,depthLabel,-100,100,0,depthText.apply(0),depthText,v -> {
            home.adjustBrakeDepth(v/1000f);
        });
        Runnable repaint = () -> {
            String loading = home.trim().equals(pendingWheelTrim) ? pendingWheel : null;
            String selected = home.selectedWheel();
            for (int i=0;i<chips.length;i++) {
                boolean busy = keys[i].equals(loading);
                chips[i].setContentDescription(busy ? "Carregando "+labels[i] : labels[i]);
                thumbnails[i].setLoadingWheel(busy);
                paintButton(chips[i],keys[i].equals(selected));
            }
            for (int i=0;i<sizes.length;i++) {
                paintButton(sizes[i],home.wheelDiameter()==19+i);
            }
            int mm = Math.round(home.number("wheelDepthOffset",scene.fittedWheelDepth())*1000);
            depth.setProgress(mm+100);
            // A deep hub can sit beyond the ends of the manual slider.
            ((TextView)brake.getChildAt(0)).setText(depthText.apply(mm));
        };
        group.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {
                repaintCatalog = repaint;
                repaint.run();
            }
            @Override public void onViewDetachedFromWindow(View view) {
                if (repaintCatalog==repaint) repaintCatalog = null;
                for (NativePanelWheelThumbnail thumbnail : thumbnails) thumbnail.stop();
            }
        });
        group.addView(button("Importar roda GLB / glTF…",() -> home.onAction("openWheelFile")),MATCH_PARENT,dp(46));
        wheelFinish(group);
        colorChoice(group,"brakeColor","Cor da pinça","#B42114");
        group.addView(brake,MATCH_PARENT,WRAP_CONTENT);
    }

    private void wheelFinish(LinearLayout group) {
        header(group,"Acabamento do aro");
        LinearLayout wheelFinish = new LinearLayout(home.activity);
        wheelFinish.setOrientation(LinearLayout.VERTICAL);
        TextView wheelColor = colorChoice(wheelFinish,"wheelColor","Cor da roda","#121212");
        SeekBar metalness = slider(wheelFinish,"Metalizado do aro",0,100,Math.round(home.number("wheelMetalness",1)*100),"%",v -> {
            home.put("wheelMetalness",v/100f);
            applyWheelAppearance();
        });
        SeekBar roughness = slider(wheelFinish,"Rugosidade do aro",0,100,Math.round(home.number("wheelRoughness",.14f)*100),"%",v -> {
            home.put("wheelRoughness",v/100f);
            applyWheelAppearance();
        });
        Runnable syncFinish = () -> {
            boolean enabled = home.flag("wheelTintOverride",false);
            wheelColor.setEnabled(enabled);
            metalness.setEnabled(enabled);
            roughness.setEnabled(enabled);
            wheelFinish.setAlpha(enabled ? 1f : .3f);
        };
        choices(group,new String[]{"Personalizar acabamento"},1,i -> home.flag("wheelTintOverride",false),i -> {
            home.put("wheelTintOverride",!home.flag("wheelTintOverride",false));
            applyWheelAppearance();
            syncFinish.run();
        });
        syncFinish.run();
        group.addView(wheelFinish,MATCH_PARENT,WRAP_CONTENT);
    }

    private void selectWheel(String key) {
        String trim = home.trim();
        boolean changed = !key.equals(home.selectedWheel());
        boolean loading = trim.equals(pendingWheelTrim);
        if (loading ? key.equals(pendingWheel) : !changed) return;
        pendingWheel = key;
        pendingWheelTrim = trim;
        int selection = ++wheelSelection;
        int startingSizeRevision = home.wheelDiameterRevision();
        int startingBrakeRevision = home.brakeRevision();
        refreshWheelCatalog();
        scene.selectCatalogWheel(key,result -> {
            if (released || selection!=wheelSelection) return;
            pendingWheel = pendingWheelTrim = null;
            if (trim.equals(home.trim())) {
                if (result==NativeSceneRenderer.AssetLoad.INSTALLED && changed) {
                    home.commitWheelSelection(key,startingSizeRevision,startingBrakeRevision);
                    return;
                } else if (result==NativeSceneRenderer.AssetLoad.FAILED) {
                    String previous = home.selectedWheel();
                    if (previous.startsWith("content://")) scene.setCustomWheel(android.net.Uri.parse(previous));
                    else scene.setWheel(previous);
                    if (home.showing("wheels")) home.toast("Roda indisponível");
                }
            }
            refreshWheelCatalog();
        });
    }

    void refreshWheelCatalog() {
        if (repaintCatalog!=null) repaintCatalog.run();
    }

    private TextView[] wheelDimensions(LinearLayout group) {
        rideHeight(group);
        return choices(group,new String[]{"19″","20″","21″","22″"},4,
                i -> home.wheelDiameter()==19+i,i -> home.adjustWheelDiameter(19+i));
    }

    private void rideHeight(LinearLayout group) {
        String label = "Altura do carro";
        float saved = home.number("carHeightOffset",0);
        java.util.function.IntFunction<String> format = mm -> String.format(
                java.util.Locale.getDefault(),"%s    %+.1f cm",label,mm/10f);
        slider(group,label,0,NativeWheelSettings.MAX_HEIGHT_STEP,NativeWheelSettings.heightStep(saved),
                format.apply(Math.round(saved*1000)),step -> format.apply(NativeWheelSettings.heightMm(step)),step -> {
                    home.put("carHeightOffset",NativeWheelSettings.heightMeters(step));
                    scene.setRideHeightMm(NativeWheelSettings.heightMm(step));
                });
    }

    private JSONObject defaults() {
        return NativeDefaultApps.load(home.desktop.legacyPreference("h6_default_apps","{}"));
    }

    private void launchCard(String kind) {
        if ("media".equals(kind)) {
            NativePanelGlance.Media track = home.mediaSnapshot();
            if (track.active) {
                if (!track.canLaunch) return;
                // The shell routes projection packages. A display label alone
                // cannot identify the app that owns this session.
                home.launcher.launchAppInPopup(track.packageName);
                return;
            }
        } else if (home.navigationGuidingOrConnected()) {
            home.launcher.launchProjection("AA");
            return;
        }
        JSONObject entry = defaults().optJSONObject(kind);
        String pkg = entry == null ? "" : entry.optString("packageName");
        PackageManager pm = home.activity.getPackageManager();
        if (!pkg.isEmpty() && (ProjectionPresence.isProjectionPackage(pkg) ||
                pm.getLaunchIntentForPackage(pkg)!=null)) home.launcher.launchAppInPopup(pkg);
        else pickApp(kind,true);
    }

    void appsChanged() {
        if (picker != null && home.showing("picker")) pickApp(picker,pickerOpenApp);
    }

    private void pickApp(String kind,boolean launch) {
        picker = kind;
        pickerOpenApp = launch;
        int request = ++generation;
        boolean navigation = "navigation".equals(kind);
        JSONObject current = defaults().optJSONObject(kind);
        String selected = current == null ? "" : current.optString("packageName", "");
        NativeDefaultAppPicker panel = new NativeDefaultAppPicker(home, navigation, selected, entry -> {
            if (released || generation!=request || !home.showing("picker")) return;
            JSONObject saved = defaults();
            String pkg = entry == null ? "" : entry.packageName;
            if (entry == null) {
                saved.remove(kind);
            } else {
                if (!NativeDefaultApps.valid(pkg)) return;
                String label = entry.label.isEmpty() ? pkg : entry.label;
                try {
                    saved.put(kind,new JSONObject().put("packageName",pkg)
                            .put("label",label.substring(0,Math.min(label.length(),40))));
                } catch (JSONException ignored) { return; }
            }
            home.desktop.setLegacyPreference("h6_default_apps",saved.toString());
            home.onPanelChanged();
            home.closePopup();
            if (entry != null) {
                if (launch) home.launcher.launchAppInPopup(pkg);
            }
        });
        home.showPanel("picker",panel,false);
        io.execute(() -> {
            if (generation!=request) return;
            java.util.List<MainActivity.CatalogApp> apps = home.launcher.getInstalledApps();
            if (navigation) {
                String aa = ProjectionPresence.androidAutoAppPackage();
                String cp = ProjectionPresence.displayPackagesFor(ProjectionPresence.Kind.CARPLAY)[0];
                apps.add(0,new MainActivity.CatalogApp(aa,"Android Auto",home.sourceIcon(aa,"Android Auto")));
                apps.add(0,new MainActivity.CatalogApp(cp,"CarPlay",home.sourceIcon(cp,"CarPlay")));
            }
            main.post(() -> {
                if (released || generation!=request || !home.showing("picker")) return;
                panel.loaded(apps);
            });
        });
    }

    private int dp(int n) { return home.dp(n); }
    private int ink() { return home.desktop.isLightTheme() ? 0xff172533 : 0xffeef5fc; }
    private LinearLayout column() {
        LinearLayout group = new LinearLayout(home.activity);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setPadding(dp(18),dp(18),dp(18),dp(18));
        return group;
    }
    private void header(LinearLayout group,String label) {
        TextView title = home.text(label,21);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.setTextColor(ink());
        title.setTypeface(Typeface.DEFAULT_BOLD);
        group.addView(title,MATCH_PARENT,dp(52));
    }
    private TextView button(String title,Runnable action) {
        TextView view = home.text(title,14);
        paintButton(view,false);
        view.setOnClickListener(v -> action.run());
        return view;
    }
    private void paintButton(TextView view,boolean active) {
        int accent = home.desktop.accentColor();
        view.setTextColor(active ? accent : ink());
        view.setSelected(active);
        GradientDrawable fill = home.box(active ? (accent & 0xffffff) | 0x28000000 : 0x208090a0,12);
        if (active) fill.setStroke(dp(1),accent);
        view.setBackground(fill);
    }
    private TextView[] choices(LinearLayout group,String[] titles,int columns,
                               java.util.function.IntPredicate active,IntConsumer action) {
        TextView[] buttons = new TextView[titles.length];
        LinearLayout row = null;
        for (int i=0;i<titles.length;i++) {
            if (i % columns == 0) {
                row = new LinearLayout(home.activity);
                group.addView(row,MATCH_PARENT,WRAP_CONTENT);
            }
            int index = i;
            TextView view = button(titles[i],() -> {
                action.accept(index);
                for (int k=0;k<buttons.length;k++) paintButton(buttons[k],active.test(k));
            });
            buttons[i] = view;
            paintButton(view,active.test(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,dp(50),1);
            lp.setMargins(dp(3),dp(4),dp(3),dp(4));
            row.addView(view,lp);
        }
        return buttons;
    }
    private SeekBar slider(LinearLayout group,String label,int min,int max,int value,String unit,IntConsumer action) {
        return slider(group,label,min,max,value,unit,false,action);
    }

    private SeekBar slider(LinearLayout group,String label,int min,int max,int value,String unit,
                           boolean tenths,IntConsumer action) {
        java.util.function.IntFunction<String> format = n -> label+"    "+(tenths ? String.format(
                java.util.Locale.getDefault(),"%.1f",n/10f) : Integer.toString(n))+unit;
        return slider(group,label,min,max,value,format.apply(value),format,action);
    }

    private SeekBar slider(LinearLayout group,String label,int min,int max,int value,String initialCaption,
                           java.util.function.IntFunction<String> format,IntConsumer action) {
        return slider(group,label,min,max,value,home.text(initialCaption,14),new SeekBar(home.activity),format,action);
    }

    private SeekBar slider(LinearLayout group,String label,int min,int max,int value,TextView caption,SeekBar slider,
                           java.util.function.IntFunction<String> format,IntConsumer action) {
        caption.setTextColor(ink());
        caption.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        group.addView(caption,MATCH_PARENT,dp(36));
        slider.setContentDescription(label);
        slider.setMax(max-min);
        slider.setProgress(value-min);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar,int progress,boolean user) {
                caption.setText(format.apply(min+progress));
                if (user) action.accept(min+progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        group.addView(slider,MATCH_PARENT,dp(42));
        return slider;
    }
}
