package com.havalh6.viewer;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Build;
import android.os.PersistableBundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The Wi-Fi links returned for one trip export, in the recorder's order. */
final class NativePanelExportQr {
    static final Pattern MODULE = Pattern.compile("M(\\d+),(\\d+)h1v1h-1z");

    private NativePanelExportQr() {}

    static void show(NativePanels.Panel owner, TripBridge bridge, String zip) {
        NativePanels ui = owner.ui;
        // 1.5: with the trips-and-video setting on (1.0.3's h6_trip_group), the trips' camera
        // video goes along as one MP4 each, on the same link.
        boolean video = !"0".equals(ui.preference("h6_trip_group", "1"));
        Data data = Data.parse(video ? bridge.startTripLink(zip) : bridge.startExportLink(zip));
        if (data.links.isEmpty()) {
            if (data.started) bridge.stopExportLink();
            new AlertDialog.Builder(ui.context)
                    .setTitle("QR code indisponível")
                    .setMessage(data.reason.equals("no-wifi")
                            ? "Ligue o Wi-Fi do carro e tente de novo."
                            : "Não foi possível abrir o link. Exporte de novo e tente outra vez.")
                    .setPositiveButton("Fechar", null).show();
            return;
        }

        LinearLayout content = new LinearLayout(ui.context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(ui.dp(24), ui.dp(4), ui.dp(24), 0);
        TextView name = text(content, ui, 15);
        Qr qr = new Qr(ui);
        content.addView(qr, new LinearLayout.LayoutParams(-1, ui.dp(200)));
        TextView url = text(content, ui, 13);
        url.setTextIsSelectable(true);
        TextView instructions = text(content, ui, 15);
        instructions.setText("1. Entre no Wi-Fi do carro\n2. Aponte a câmera");
        State state = new State(ui);
        content.addView(state.box, new LinearLayout.LayoutParams(-2, ui.dp(40)) {{
            gravity = Gravity.CENTER_HORIZONTAL;
            topMargin = ui.dp(12);
        }});
        state.show(data.videoBytes, false, 0, 0);

        int[] selected = {0};
        NativePanels.Result<Integer> select = index -> {
            selected[0] = index;
            Link link = data.links.get(index);
            name.setText(link.label);
            url.setText(link.url);
            qr.setLink(link);
        };
        select.accept(0);
        if (data.links.size() > 1) {
            name.setVisibility(View.GONE);
            Spinner picker = new Spinner(ui.context, Spinner.MODE_DROPDOWN);
            picker.setContentDescription("Rede Wi-Fi do QR code");
            List<String> names = new ArrayList<>(data.links.size());
            for (int i = 0; i < data.links.size(); i++) names.add((i + 1) + ". " + data.links.get(i).label);
            ArrayAdapter<String> adapter = new ArrayAdapter<>(ui.context, android.R.layout.simple_spinner_item, names);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            picker.setAdapter(adapter);
            content.addView(picker, 0, new LinearLayout.LayoutParams(-1, -2));
            picker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    select.accept(position);
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
            qr.onSwipe(delta -> {
                int next = Math.max(0, Math.min(data.links.size() - 1, selected[0] + delta));
                if (next != selected[0]) {
                    picker.setSelection(next);
                    select.accept(next);
                }
            });
        }

        AlertDialog dialog = new AlertDialog.Builder(ui.context)
                .setTitle("Baixar no celular").setView(content)
                .setNeutralButton("Copiar link", null)
                .setPositiveButton("Fechar", null).create();
        // Once a second while the code shows: how the phone's download goes; the code goes away
        // with the server (5 minutes after the phone last took something, as 1.0.3).
        Runnable[] poll = {null};
        poll[0] = () -> {
            JSONObject st = NativePanelRange.parse(bridge.exportLinkStatus());
            if (st.has("on") && !st.optBoolean("on")) {
                dialog.dismiss();
                return;
            }
            boolean busy = st.optBoolean("sending");
            state.show(data.videoBytes, busy, st.optInt("percent"), st.optInt("done"));
            android.widget.Button close = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            if (close != null) close.setText(busy ? "Parar" : "Fechar");
            content.postDelayed(poll[0], 1000);
        };
        View.OnAttachStateChangeListener onDetach = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) { dialog.dismiss(); }
        };
        dialog.setOnDismissListener(d -> {
            content.removeCallbacks(poll[0]);
            owner.removeOnAttachStateChangeListener(onDetach);
            bridge.stopExportLink();
        });
        dialog.show();
        owner.addOnAttachStateChangeListener(onDetach);
        content.postDelayed(poll[0], 1000);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> copy(ui.context, data.links.get(selected[0])));
    }

    private static TextView text(LinearLayout content, NativePanels ui, int size) {
        TextView view = new TextView(ui.context);
        view.setTextSize(size);
        view.setGravity(Gravity.CENTER);
        view.setPadding(0, ui.dp(4), 0, ui.dp(4));
        content.addView(view, new LinearLayout.LayoutParams(-1, -2));
        return view;
    }

    private static void copy(Context context, Link link) {
        ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        ClipData clip = ClipData.newPlainText(link.label, link.url);
        if (Build.VERSION.SDK_INT >= 33) {
            PersistableBundle extras = new PersistableBundle();
            extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
            clip.getDescription().setExtras(extras);
        }
        clipboard.setPrimaryClip(clip);
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Link copiado", Toast.LENGTH_SHORT).show();
    }

    /** 1.0.3's state line under the steps: the video's size, then the phone's download. */
    static final class State {
        final LinearLayout box;
        private final TextView text;
        private final View bar;
        private final NativePanels ui;

        State(NativePanels ui) {
            this.ui = ui;
            box = new LinearLayout(ui.context);
            box.setTag("export:qr-state");
            box.setOrientation(LinearLayout.VERTICAL);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0x2e7f91a0);
            bg.setCornerRadius(ui.dp(12));
            box.setBackground(bg);
            box.setClipToOutline(true);
            text = new TextView(ui.context);
            text.setTextSize(17);
            text.setTypeface(NativeFonts.bold());
            text.setGravity(Gravity.CENTER_VERTICAL);
            text.setPadding(ui.dp(14), 0, ui.dp(14), 0);
            text.setCompoundDrawablePadding(ui.dp(10));
            box.addView(text, new LinearLayout.LayoutParams(-2, 0, 1));
            bar = new View(ui.context);
            bar.setBackgroundColor(0xffb48cff);
            box.addView(bar, new LinearLayout.LayoutParams(0, ui.dp(4)));
        }

        void show(long videoBytes, boolean busy, int percent, int done) {
            String line = line(videoBytes, busy, percent, done);
            box.setVisibility(line.isEmpty() ? View.GONE : View.VISIBLE);
            text.setText(line);
            boolean ok = !busy && done > 0;
            android.graphics.drawable.Drawable icon = ui.context.getDrawable(ok ? R.drawable.ic_tm_check : R.drawable.ic_tm_cam);
            if (icon != null) {
                icon.setTint(ok ? 0xff35c98a : 0xffc9a6ff);
                icon.setBounds(0, 0, ui.dp(22), ui.dp(22));
            }
            text.setCompoundDrawables(icon, null, null, null);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) bar.getLayoutParams();
            int w = busy ? Math.round(box.getWidth() * Math.max(0, Math.min(100, percent)) / 100f) : 0;
            if (lp.width != w) {
                lp.width = w;
                bar.setLayoutParams(lp);
            }
        }

        /** Pure: "Vídeo · 512 MB", "Enviando 43%", "Enviado"; "" when there is nothing to say. */
        static String line(long videoBytes, boolean busy, int percent, int done) {
            if (busy) return "Enviando " + percent + "%";
            if (done > 0) return "Enviado";
            if (videoBytes <= 0) return "";
            return "Vídeo · " + (videoBytes >= 1e9
                    ? String.format(java.util.Locale.ROOT, "%.1f", videoBytes / 1e9).replace('.', ',') + " GB"
                    : Math.max(1, Math.round(videoBytes / 1e6)) + " MB");
        }
    }

    static final class Data {
        final boolean started;
        final String reason;
        final long ttlMs;
        final long videoBytes;
        final List<Link> links;

        private Data(boolean started, String reason, long ttlMs, long videoBytes, List<Link> links) {
            this.started = started;
            this.reason = reason;
            this.ttlMs = ttlMs;
            this.videoBytes = videoBytes;
            this.links = links;
        }

        static Data parse(String raw) {
            JSONObject result = NativePanelRange.parse(raw);
            boolean started = "on".equals(NativePanelGlance.string(result, "state"));
            long ttl = started ? result.optLong("ttlMs") : 0;
            if (ttl <= 0) ttl = TripExportLink.TTL_MS;
            List<Link> links = new ArrayList<>();
            JSONArray rows = started ? result.optJSONArray("links") : null;
            if (rows != null) for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                int size = row.optInt("size");
                String url = NativePanelGlance.string(row, "url");
                String path = NativePanelGlance.string(row, "qr");
                if (size <= 0 || url.isEmpty() || path.isEmpty()) continue;
                String label = NativePanelData.first(NativePanelGlance.string(row, "label"), "Rede Wi-Fi");
                links.add(new Link(label, url, path, size));
            }
            return new Data(started, NativePanelGlance.string(result, "reason"), ttl,
                    started ? result.optLong("videoBytes") : 0, links);
        }
    }

    static final class Link {
        final String label, url, path;
        final int size;

        private Link(String label, String url, String path, int size) {
            this.label = label;
            this.url = url;
            this.path = path;
            this.size = size;
        }
    }

    private static final class Qr extends View {
        private final Paint paint = new Paint();
        private final Path path = new Path();
        private final int swipeDistance;
        private int size = 1;
        private float startX, startY;
        private NativePanels.Result<Integer> onSwipe;

        Qr(NativePanels ui) {
            super(ui.context);
            swipeDistance = ui.dp(44);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        void setLink(Link link) {
            size = link.size;
            path.reset();
            Matcher commands = MODULE.matcher(link.path);
            while (commands.find()) {
                float x = Integer.parseInt(commands.group(1)), y = Integer.parseInt(commands.group(2));
                path.addRect(x, y, x + 1, y + 1, Path.Direction.CW);
            }
            setContentDescription("QR code · " + link.label);
            invalidate();
        }

        void onSwipe(NativePanels.Result<Integer> onSwipe) { this.onSwipe = onSwipe; }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (onSwipe == null) return super.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = event.getX();
                    startY = event.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                    float dx = event.getX() - startX;
                    float dy = event.getY() - startY;
                    if (Math.abs(dx) >= swipeDistance && Math.abs(dx) > Math.abs(dy)) onSwipe.accept(dx < 0 ? 1 : -1);
                    else performClick();
                    return true;
                default: return true;
            }
        }

        @Override public boolean performClick() { return super.performClick(); }

        @Override protected void onDraw(Canvas canvas) {
            float edge = Math.min(getWidth(), getHeight());
            canvas.save();
            canvas.translate((getWidth() - edge) / 2, (getHeight() - edge) / 2);
            canvas.scale(edge / size, edge / size);
            paint.setColor(0xffffffff);
            canvas.drawRect(0, 0, size, size, paint);
            paint.setColor(0xff000000);
            canvas.drawPath(path, paint);
            canvas.restore();
        }
    }
}
