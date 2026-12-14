package com.havalh6.viewer;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Explanations stay above the launcher strip, with a fixed close button at large font sizes. */
final class NativePermissionOffer extends FrameLayout {
    private static final int[] SCRIM_COLORS = {0x6b0a1018, 0x140a1018, 0x000a1018};
    private static final float[] SCRIM_STOPS = {0f, .46f, .62f};
    static String notificationHint(android.content.Context context) {
        CharSequence label = context.getApplicationInfo().loadLabel(context.getPackageManager());
        return "Ative o " + label + " em Acesso às notificações.";
    }

    private final NativeHome home;
    private final LinearLayout body;
    private final FrameLayout card;
    private final Paint scrim = new Paint();

    NativePermissionOffer(NativeHome home,String missing) {
        super(home.getContext());
        this.home = home;
        setWillNotDraw(false);
        setClickable(true);
        setFocusable(false);
        if (Build.VERSION.SDK_INT >= 28) setAccessibilityPaneTitle("Permissões");
        card = new FrameLayout(getContext());
        card.setBackground(home.box(0xf00e141b,20));
        card.setElevation(home.dp(16));
        card.setClipToOutline(true);
        card.setClickable(true);
        ScrollView scroll = new ScrollView(getContext());
        body = new LinearLayout(getContext());
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(home.dp(22),home.dp(22),home.dp(22),home.dp(18));
        TextView title = line("Permissões necessárias",16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLetterSpacing(.04f);
        title.setPaddingRelative(0,0,home.dp(44),0);
        CharSequence app = getContext().getApplicationInfo().loadLabel(getContext().getPackageManager());
        line("Confirme as permissões que faltam para o " + app + ".",14);
        for (String key : missing.split(",")) {
            switch (key) {
                case "location":
                    line("A localização mostra a cidade no cartão de navegação e registra as viagens.",14);
                    break;
                case "storage":
                    line("O armazenamento guarda as configurações e o histórico de viagens, mesmo se o aplicativo for reinstalado.",14);
                    break;
                case "media":
                    line("Para mostrar a música atual, libere o acesso às notificações. " + notificationHint(getContext()),14);
                    break;
            }
        }
        line("Toque em Permitir e confirme na tela do Android. Se fechar, a pergunta volta em 10 segundos enquanto ainda faltar alguma permissão.",13)
                .setTextColor(0xb8edf5fa);
        TextView allow = line("Permitir",14);
        allow.setGravity(Gravity.CENTER);
        allow.setTypeface(Typeface.DEFAULT_BOLD);
        allow.setMinHeight(home.dp(46));
        allow.setTextColor(0xff08131a);
        allow.setBackground(home.box(home.desktop.accentColor(),12));
        allow.setOnClickListener(v -> home.dismissPermissions(true));
        scroll.addView(body,LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT);
        card.addView(scroll,LayoutParams.MATCH_PARENT,LayoutParams.WRAP_CONTENT);
        TextView close = home.text("×",20);
        close.setContentDescription("Fechar");
        close.setBackground(home.box(0x14ffffff,10));
        close.setOnClickListener(v -> home.dismissPermissions(false));
        LayoutParams button = new LayoutParams(home.dp(42),home.dp(42),Gravity.TOP|Gravity.END);
        button.topMargin = button.rightMargin = home.dp(7);
        card.addView(close,button);
        addView(card,new LayoutParams(home.dp(460),LayoutParams.WRAP_CONTENT,Gravity.START|Gravity.TOP));
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        scrim.setShader(w == 0 ? null : new LinearGradient(0, 0, w, 0,
                SCRIM_COLORS, SCRIM_STOPS, Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas canvas) {
        if (scrim.getShader() != null) canvas.drawRect(0, 0, getWidth(), getHeight(), scrim);
    }

    private TextView line(String message,int size) {
        TextView view = home.text(message,size);
        view.setGravity(Gravity.START);
        view.setTextColor(0xffedf5fa);
        view.setLineSpacing(0,1.2f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        if (body.getChildCount()>0) lp.topMargin = home.dp(12);
        body.addView(view,lp);
        return view;
    }

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        Rect workspace = home.activity.popupWorkspaceBounds();
        int width = MeasureSpec.getSize(widthSpec), height = MeasureSpec.getSize(heightSpec);
        if (workspace.isEmpty()) workspace.set(0,0,width,height);
        LayoutParams lp = (LayoutParams)card.getLayoutParams();
        int gap = Math.min(home.dp(64),width/12);
        lp.leftMargin = gap;
        lp.width = Math.min(home.dp(460),Math.max(Math.round(width*.42f),Math.min(home.dp(320),width-2*gap)));
        lp.topMargin = workspace.top;
        lp.bottomMargin = Math.max(0,height-workspace.bottom);
        super.onMeasure(widthSpec,heightSpec);
        lp.topMargin += Math.max(0,(workspace.height()-card.getMeasuredHeight())/2);
    }
}
