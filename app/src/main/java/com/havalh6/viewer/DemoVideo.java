package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.util.Log;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Debug builds only: with no car on the bus the trip manager shows demo trips, and some of them get
 * a sample video, so the timelapse, the player, the star and delete can be tried on the emulator
 * (owner, 2026-12-15). The page names a demo recording {@code demo-<trip start>-<trip end>}; it is
 * that span in one-minute clips, every clip the same file. Release builds never answer to these ids.
 *
 * <p>The sample is made here, so no video is in the repository: a minute drawn by the device's own
 * encoder, or, when a video of one's own was put at {@link #source} (scripts/demo-video-emulator.ps1),
 * a minute from its middle, shrunk to 640 px wide so it stays a few MB. The source is deleted once
 * used.
 */
final class DemoVideo {
    private static final String TAG = "H6DemoVideo";
    static final String PREFIX = "demo-";
    /** The recorder cuts a clip a minute; the sample is one such clip. */
    static final long CLIP_MS = 60_000L;
    private static final int W = 640;
    private static final int H = 360;
    private static final int FPS = 10;
    /** ~3.7 MB a minute. */
    private static final int BIT_RATE = 500_000;
    /** The recorder's key-frame interval: the timelapse reads key frames. */
    private static final int KEY_FRAME_S = 5;
    private static final Object LOCK = new Object();
    private static volatile boolean making;

    private DemoVideo() {}

    static boolean on() {
        return BuildConfig.DEBUG;
    }

    static boolean isId(String id) {
        return on() && id != null && id.startsWith(PREFIX);
    }

    static File file(Context c) {
        return new File(new File(c.getFilesDir(), "demo-video"), "cam-demo.mp4");
    }

    /**
     * A video of one's own to take the sample from; gone once used. In the app's external folder,
     * where adb can push it straight (one copy of a large file, not two).
     */
    static File source(Context c) {
        File ext = c.getExternalFilesDir(null);
        return new File(ext != null ? ext : file(c).getParentFile(), "demo-source.mp4");
    }

    /** The sample is there, and no newer source waits to replace it. */
    static boolean ready(Context c) {
        File f = file(c);
        File s = source(c);
        return f.isFile() && f.length() > 0 && !(s.isFile() && s.length() > 0);
    }

    /** Makes the sample in the background, once. */
    static void prepare(Context c) {
        if (!on() || making || ready(c)) return;
        final Context app = c.getApplicationContext();
        making = true;
        new Thread(() -> {
            try {
                make(app);
            } finally {
                making = false;
            }
        }, "demo-video").start();
    }

    /** The recording's clips, or null for another id or before the sample exists. */
    static RecordingGroups.Group group(Context c, String id) {
        if (!isId(id) || !ready(c)) return null;
        List<RecordingGroups.Clip> clips = spans(id);
        if (clips.isEmpty()) return null;
        RecordingGroups.Group g = new RecordingGroups.Group();
        File f = file(c);
        for (RecordingGroups.Clip clip : clips) {
            clip.file = f;
            g.clips.add(clip);
        }
        return g;
    }

    /**
     * Pure. {@code demo-<start>-<end>}: one-minute clips from the trip's start until its end is
     * covered (so the last runs past it, as a real clip would). Empty for a malformed id.
     */
    static List<RecordingGroups.Clip> spans(String id) {
        List<RecordingGroups.Clip> out = new ArrayList<>();
        long[] span = span(id);
        if (span == null) return out;
        long start = span[0];
        long end = span[1];
        long n = Math.max(1, (end - start + CLIP_MS - 1) / CLIP_MS);
        for (long i = 0; i < n; i++) {
            long at = start + i * CLIP_MS;
            out.add(new RecordingGroups.Clip(i == 0 ? id : id + "#" + i, at, at + CLIP_MS, 5L << 20, false));
        }
        return out;
    }

    /** Pure. The trip's {start, end} out of {@code demo-<start>-<end>}; null if malformed. */
    static long[] span(String id) {
        if (id == null || !id.startsWith(PREFIX)) return null;
        String[] p = id.substring(PREFIX.length()).split("-");
        if (p.length != 2) return null;
        try {
            long start = Long.parseLong(p[0]);
            long end = Long.parseLong(p[1]);
            return start > 0 && end > start ? new long[]{start, end} : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Pure. An even height for {@code w} wide at the source's shape, 16:9 when unknown. */
    static int heightFor(int w, int srcW, int srcH) {
        if (srcW <= 0 || srcH <= 0) return w * 9 / 16 / 2 * 2;
        return Math.max(2, Math.round(w * (float) srcH / srcW / 2f) * 2);
    }

    /** Makes the sample if it is not there or a source waits. Blocking; null if it failed. */
    static File make(Context c) {
        synchronized (LOCK) {
            File f = file(c);
            File src = source(c);
            boolean fromSource = src.isFile() && src.length() > 0;
            if (f.isFile() && f.length() > 0 && !fromSource) return f;
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return null;
            File tmp = new File(f.getPath() + ".tmp");
            try {
                if (fromSource) {
                    try {
                        shrink(src, tmp);
                    } catch (Exception e) {
                        Log.w(TAG, "own video unusable, drawing the sample", e);
                        tmp.delete();
                        draw(tmp);
                    }
                    // Used, or unusable: either way it goes (it is large).
                    src.delete();
                } else {
                    draw(tmp);
                }
                f.delete();
                if (!tmp.renameTo(f)) throw new IllegalStateException("rename failed");
                Log.i(TAG, "sample made: " + f.length() + " bytes" + (fromSource ? " from own video" : ""));
                return f;
            } catch (Exception e) {
                Log.w(TAG, "sample failed", e);
                tmp.delete();
                return f.isFile() && f.length() > 0 ? f : null;
            }
        }
    }

    // ── Encoding ─────────────────────────────────────────────────────────────

    /** H.264 at {@code w}×{@code h}, FPS, a key frame every 5 s, fed planar YUV 4:2:0. */
    private static final class Encoder {
        final int w;
        final int h;
        final MediaCodec codec;
        final MediaMuxer mux;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int track = -1;
        boolean started;

        Encoder(File out, int w, int h) throws Exception {
            this.w = w;
            this.h = h;
            MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE);
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEY_FRAME_S);
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }

        /** One frame; waits for room, writing out what is ready meanwhile. */
        void frame(byte[] y, byte[] u, byte[] v, long ptsUs) {
            while (true) {
                int in = codec.dequeueInputBuffer(10_000);
                if (in >= 0) {
                    Image img = codec.getInputImage(in);
                    if (img == null) throw new IllegalStateException("no input image");
                    put(img, y, u, v, w, h);
                    codec.queueInputBuffer(in, 0, w * h * 3 / 2, ptsUs, 0);
                    drain(false);
                    return;
                }
                drain(false);
            }
        }

        void finish(long ptsUs) {
            while (true) {
                int in = codec.dequeueInputBuffer(10_000);
                if (in >= 0) {
                    codec.queueInputBuffer(in, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                    break;
                }
                drain(false);
            }
            drain(true);
            if (started) mux.stop();
        }

        private void drain(boolean toEnd) {
            while (true) {
                int o = codec.dequeueOutputBuffer(info, toEnd ? 10_000 : 0);
                if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!toEnd) return;
                    continue;
                }
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(codec.getOutputFormat());
                    mux.start();
                    started = true;
                } else if (o >= 0) {
                    ByteBuffer data = codec.getOutputBuffer(o);
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (data != null && info.size > 0 && !config && started) {
                        data.position(info.offset);
                        data.limit(info.offset + info.size);
                        mux.writeSampleData(track, data, info);
                    }
                    codec.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
                }
            }
        }

        void release() {
            try { codec.stop(); } catch (RuntimeException ignored) {}
            codec.release();
            try { mux.release(); } catch (RuntimeException ignored) {}
        }
    }

    /** Planar Y, U, V into the codec's image, whatever its layout. */
    private static void put(Image img, byte[] y, byte[] u, byte[] v, int w, int h) {
        Image.Plane[] pl = img.getPlanes();
        copyIn(pl[0], y, w, h);
        copyIn(pl[1], u, w / 2, h / 2);
        copyIn(pl[2], v, w / 2, h / 2);
    }

    private static void copyIn(Image.Plane p, byte[] src, int w, int h) {
        ByteBuffer b = p.getBuffer();
        int rs = p.getRowStride();
        int ps = p.getPixelStride();
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) b.put(r * rs + c * ps, src[r * w + c]);
        }
    }

    // ── The drawn sample ─────────────────────────────────────────────────────

    private static void draw(File out) throws Exception {
        Encoder enc = new Encoder(out, W, H);
        try {
            Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            int[] px = new int[W * H];
            byte[] y = new byte[W * H];
            byte[] u = new byte[W * H / 4];
            byte[] v = new byte[W * H / 4];
            int frames = (int) (CLIP_MS / 1000) * FPS;
            for (int i = 0; i < frames; i++) {
                road(canvas, paint, i);
                bmp.getPixels(px, 0, W, 0, 0, W, H);
                toYuv(px, y, u, v);
                enc.frame(y, u, v, i * 1_000_000L / FPS);
            }
            enc.finish(frames * 1_000_000L / FPS);
        } finally {
            enc.release();
        }
    }

    /** A road at dusk going by: posts pass, the sky turns, and the clip's clock in the corner. */
    private static void road(Canvas c, Paint p, int frame) {
        float t = frame / (float) FPS;
        float hue = (t * 6) % 360;
        c.drawColor(Color.HSVToColor(new float[]{200 + hue / 12, 0.5f, 0.35f}));
        p.setColor(Color.rgb(40, 44, 52));
        c.drawRect(0, H * 0.55f, W, H, p);
        p.setColor(Color.rgb(230, 200, 60));
        float dash = (t * 160) % 80;
        for (float x = -dash; x < W; x += 80) c.drawRect(x, H * 0.78f, x + 40, H * 0.80f, p);
        p.setColor(Color.rgb(170, 170, 180));
        float post = (t * 240) % 160;
        for (float x = W - post; x > -20; x -= 160) c.drawRect(x, H * 0.30f, x + 8, H * 0.58f, p);
        p.setColor(Color.WHITE);
        p.setTextSize(44);
        p.setFakeBoldText(true);
        c.drawText("DEMO", 24, 60, p);
        p.setTextSize(28);
        p.setFakeBoldText(false);
        int s = (int) t;
        c.drawText(String.format(java.util.Locale.ROOT, "%02d:%02d", s / 60, s % 60), W - 110, 50, p);
    }

    /** ARGB -> planar YUV 4:2:0 (BT.601, limited range). */
    private static void toYuv(int[] px, byte[] y, byte[] u, byte[] v) {
        for (int r = 0; r < H; r++) {
            for (int col = 0; col < W; col++) {
                int c = px[r * W + col];
                int R = (c >> 16) & 0xff;
                int G = (c >> 8) & 0xff;
                int B = c & 0xff;
                y[r * W + col] = (byte) (((66 * R + 129 * G + 25 * B + 128) >> 8) + 16);
                if ((r & 1) == 0 && (col & 1) == 0) {
                    int k = (r >> 1) * (W / 2) + (col >> 1);
                    u[k] = (byte) (((-38 * R - 74 * G + 112 * B + 128) >> 8) + 128);
                    v[k] = (byte) (((112 * R - 94 * G - 18 * B + 128) >> 8) + 128);
                }
            }
        }
    }

    // ── One's own video, shrunk ──────────────────────────────────────────────

    /**
     * A minute from the middle of {@code src}'s video, at 640 px wide and FPS: decoded, each kept
     * frame sampled down (nearest pixel: it is a demo), encoded again.
     */
    private static void shrink(File src, File out) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec dec = null;
        Encoder enc = null;
        try {
            ex.setDataSource(src.getPath());
            int track = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/")) {
                    track = i;
                    fmt = f;
                    break;
                }
            }
            if (fmt == null) throw new IllegalStateException("no video track");
            ex.selectTrack(track);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            long durUs = fmt.containsKey(MediaFormat.KEY_DURATION) ? fmt.getLong(MediaFormat.KEY_DURATION) : 0;
            long fromUs = Math.max(0, durUs / 2 - CLIP_MS * 500);
            ex.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            int outH = heightFor(W, fmt.getInteger(MediaFormat.KEY_WIDTH), fmt.getInteger(MediaFormat.KEY_HEIGHT));
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            dec = softwareDecoder(mime);
            dec.configure(fmt, null, null, 0);
            dec.start();
            enc = new Encoder(out, W, outH);
            byte[] y = new byte[W * outH];
            byte[] u = new byte[W * outH / 4];
            byte[] v = new byte[W * outH / 4];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long firstUs = -1;
            long nextUs = 0;
            long lastOutUs = 0;
            boolean inDone = false;
            while (true) {
                if (!inDone) {
                    int in = dec.dequeueInputBuffer(10_000);
                    if (in >= 0) {
                        ByteBuffer b = dec.getInputBuffer(in);
                        int n = b == null ? -1 : ex.readSampleData(b, 0);
                        long t = ex.getSampleTime();
                        if (firstUs < 0 && n >= 0) firstUs = t;
                        if (n < 0 || t - firstUs >= CLIP_MS * 1000) {
                            dec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            dec.queueInputBuffer(in, 0, n, t, 0);
                            ex.advance();
                        }
                    }
                }
                int o = dec.dequeueOutputBuffer(info, 10_000);
                if (o < 0) continue;
                boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                long at = info.presentationTimeUs - firstUs;
                if (info.size > 0 && at >= nextUs && at < CLIP_MS * 1000) {
                    Image img = dec.getOutputImage(o);
                    if (img == null) throw new IllegalStateException("no output image");
                    sample(img, y, u, v, W, outH);
                    enc.frame(y, u, v, nextUs);
                    lastOutUs = nextUs;
                    nextUs += 1_000_000L / FPS;
                }
                dec.releaseOutputBuffer(o, false);
                if (end) break;
            }
            if (lastOutUs == 0) throw new IllegalStateException("no frames");
            enc.finish(lastOutUs + 1_000_000L / FPS);
        } finally {
            ex.release();
            if (dec != null) {
                try { dec.stop(); } catch (RuntimeException ignored) {}
                dec.release();
            }
            if (enc != null) enc.release();
        }
    }

    /** The platform's software decoder when there is one: its frames read reliably as images. */
    private static MediaCodec softwareDecoder(String mime) throws Exception {
        for (MediaCodecInfo ci : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (ci.isEncoder()) continue;
            String n = ci.getName();
            if (!(n.startsWith("c2.android.") || n.startsWith("OMX.google."))) continue;
            for (String t : ci.getSupportedTypes()) {
                if (t.equalsIgnoreCase(mime)) return MediaCodec.createByCodecName(n);
            }
        }
        return MediaCodec.createDecoderByType(mime);
    }

    /** The decoded picture (its crop) to {@code w}×{@code h} planar YUV, nearest pixel. */
    private static void sample(Image img, byte[] y, byte[] u, byte[] v, int w, int h) {
        Rect crop = img.getCropRect();
        Image.Plane[] pl = img.getPlanes();
        copyOut(pl[0], y, crop.left, crop.top, crop.width(), crop.height(), w, h);
        copyOut(pl[1], u, crop.left / 2, crop.top / 2, crop.width() / 2, crop.height() / 2, w / 2, h / 2);
        copyOut(pl[2], v, crop.left / 2, crop.top / 2, crop.width() / 2, crop.height() / 2, w / 2, h / 2);
    }

    private static void copyOut(Image.Plane p, byte[] dst, int x0, int y0, int sw, int sh, int w, int h) {
        ByteBuffer b = p.getBuffer();
        int rs = p.getRowStride();
        int ps = p.getPixelStride();
        for (int r = 0; r < h; r++) {
            int sr = y0 + r * sh / h;
            for (int c = 0; c < w; c++) dst[r * w + c] = b.get(sr * rs + (x0 + c * sw / w) * ps);
        }
    }
}
