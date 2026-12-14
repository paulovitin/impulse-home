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
        Data data = Data.parse(bridge.startExportLink(zip));
        if (data.links.isEmpty()) {
            if (data.started) bridge.stopExportLink();
            new AlertDialog.Builder(ui.context)
                    .setTitle("QR code indisponível")
                    .setMessage(data.reason.equals("no-wifi")
                            ? "Conecte a central a uma rede Wi-Fi ou ligue o hotspot do carro."
                            : "Exporte as viagens novamente para gerar um link.")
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
        TextView instructions = text(content, ui, 12);
        long minutes = (data.ttlMs - 1) / 60_000 + 1;
        instructions.setText("Conecte o celular à rede exibida e aponte a câmera. O link expira em "
                + minutes + (minutes == 1 ? " minuto." : " minutos."));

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
        Runnable expire = dialog::dismiss;
        View.OnAttachStateChangeListener onDetach = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) { dialog.dismiss(); }
        };
        dialog.setOnDismissListener(d -> {
            content.removeCallbacks(expire);
            owner.removeOnAttachStateChangeListener(onDetach);
            bridge.stopExportLink();
        });
        dialog.show();
        owner.addOnAttachStateChangeListener(onDetach);
        content.postDelayed(expire, data.ttlMs);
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

    static final class Data {
        final boolean started;
        final String reason;
        final long ttlMs;
        final List<Link> links;

        private Data(boolean started, String reason, long ttlMs, List<Link> links) {
            this.started = started;
            this.reason = reason;
            this.ttlMs = ttlMs;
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
            return new Data(started, NativePanelGlance.string(result, "reason"), ttl, links);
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
