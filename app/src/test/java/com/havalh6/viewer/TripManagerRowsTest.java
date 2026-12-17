package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TripManagerRowsTest {
    private static final long MIN = 60_000L;
    private static final long T1 = 1_796_900_000_000L, T2 = T1 + 600 * MIN, T3 = T1 + 1200 * MIN;

    private static JSONObject trip(long start) throws Exception {
        return new JSONObject().put("startMs", start).put("endMs", start + 20 * MIN).put("km", 8.0);
    }

    private static JSONArray trips() throws Exception {
        return new JSONArray().put(trip(T3)).put(trip(T2)).put(trip(T1));
    }

    private static TripManagerRows.Recording rec(String id, long start, long trip, boolean kept, boolean usb, boolean live) {
        return new TripManagerRows.Recording(id, start, start + 20 * MIN, 5 << 20, trip, kept, usb, live);
    }

    private static List<String> keys(List<TripManagerRows.Row> rows) {
        String[] out = new String[rows.size()];
        for (int i = 0; i < out.length; i++) out[i] = rows.get(i).key();
        return Arrays.asList(out);
    }

    @Test
    public void tripsAndRecordingsOfNoListedTripShareOneListNewestFirst() throws Exception {
        List<TripManagerRows.Recording> recs = Arrays.asList(
                rec("a", T2, T2, false, false, false),
                rec("old", T1 - 900 * MIN, T1 - 900 * MIN, false, false, false),
                rec("loose", T2 + 100 * MIN, 0, false, false, false));
        List<TripManagerRows.Row> rows = TripManagerRows.rows(trip(T3 + MIN), trips(), 3, recs,
                new HashMap<>(), TripManagerRows.Now.NONE, false);
        assertEquals(Arrays.asList("live", Long.toString(T3), "rec:loose", Long.toString(T2), Long.toString(T1), "rec:old"), keys(rows));
        assertEquals("a trip's own recording stays in its row", 1, rows.get(3).recordings.size());
    }

    @Test
    public void tripsPastTheCountLeaveTheirRecordingsARowOfTheirOwn() throws Exception {
        List<TripManagerRows.Recording> recs = Collections.singletonList(rec("a", T1, T1, false, false, false));
        List<TripManagerRows.Row> rows = TripManagerRows.rows(null, trips(), 2, recs, new HashMap<>(), TripManagerRows.Now.NONE, false);
        assertEquals(Arrays.asList(Long.toString(T3), Long.toString(T2), "rec:a"), keys(rows));
        assertEquals("Viagem · ", TripManagerRows.kind(rows.get(2).recording));
    }

    @Test
    public void theRecordingInProgressIsTheLiveRowNotARowOfItsOwn() throws Exception {
        List<TripManagerRows.Recording> recs = Collections.singletonList(rec("now", T3 + MIN, 0, false, false, true));
        List<TripManagerRows.Row> withLive = TripManagerRows.rows(trip(T3 + MIN), trips(), 3, recs, new HashMap<>(), TripManagerRows.Now.REC, false);
        assertEquals(4, withLive.size());
        assertEquals(Collections.singletonList(TripManagerRows.Mark.REC), withLive.get(0).marks);
        List<TripManagerRows.Row> without = TripManagerRows.rows(null, trips(), 3, recs, new HashMap<>(), TripManagerRows.Now.PARK, false);
        assertEquals("rec:now", without.get(0).key());
        assertEquals(Collections.singletonList(TripManagerRows.Mark.PARK), without.get(0).marks);
    }

    @Test
    public void marksSayVideoExpiredFiguresStorageAndStar() {
        Map<Long, Boolean> video = new HashMap<>();
        video.put(T1, false);
        assertEquals(Arrays.asList(TripManagerRows.Mark.EXPIRED, TripManagerRows.Mark.USE),
                TripManagerRows.marks(T1, Collections.emptyList(), video));
        assertEquals(Collections.singletonList(TripManagerRows.Mark.USE),
                TripManagerRows.marks(T2, Collections.emptyList(), video));
        assertEquals(Arrays.asList(TripManagerRows.Mark.VIDEO, TripManagerRows.Mark.USE, TripManagerRows.Mark.LOCAL,
                        TripManagerRows.Mark.USB, TripManagerRows.Mark.KEPT),
                TripManagerRows.marks(T2, Arrays.asList(rec("a", T2, T2, true, false, false), rec("b", T2 + MIN, T2, true, true, false)), video));
        assertEquals("one unstarred clip leaves the trip unstarred",
                Arrays.asList(TripManagerRows.Mark.VIDEO, TripManagerRows.Mark.USE, TripManagerRows.Mark.LOCAL),
                TripManagerRows.marks(T2, Arrays.asList(rec("a", T2, T2, true, false, false), rec("b", T2 + MIN, T2, false, false, false)), video));
        assertEquals("a recording of its own has no figures",
                Arrays.asList(TripManagerRows.Mark.VIDEO, TripManagerRows.Mark.USB),
                TripManagerRows.marks(0, Collections.singletonList(rec("a", T2, 0, false, true, false)), video));
    }

    @Test
    public void salvasKeepsTheStarredRowsOnly() throws Exception {
        List<TripManagerRows.Recording> recs = Arrays.asList(
                rec("a", T2, T2, true, false, false), rec("loose", T1 - MIN, 0, true, false, false), rec("b", T3, T3, false, false, false));
        List<TripManagerRows.Row> rows = TripManagerRows.rows(trip(T3 + MIN), trips(), 3, recs, new HashMap<>(), TripManagerRows.Now.NONE, true);
        assertEquals(Arrays.asList(Long.toString(T2), "rec:loose"), keys(rows));
    }

    @Test
    public void theVideoBoxSaysWhyThereIsNoVideo() throws Exception {
        Map<Long, Boolean> video = new HashMap<>();
        video.put(T1, false);
        video.put(T2, true);
        List<TripManagerRows.Row> rows = TripManagerRows.rows(trip(T3 + MIN), trips(), 3, Collections.emptyList(),
                video, TripManagerRows.Now.REC, false);
        TripManagerRows.Box live = TripManagerRows.box(rows.get(0), video, TripManagerRows.Now.REC, true);
        assertEquals(TripManagerRows.Picture.REC, live.picture);
        assertEquals("Gravando", live.text);
        assertEquals("Em viagem", TripManagerRows.box(rows.get(0), video, TripManagerRows.Now.NONE, true).text);
        assertEquals("Sem vídeo", TripManagerRows.box(rows.get(1), video, TripManagerRows.Now.REC, true).text);
        TripManagerRows.Box away = TripManagerRows.box(rows.get(2), video, TripManagerRows.Now.REC, false);
        assertEquals(TripManagerRows.Picture.USB, away.picture);
        assertEquals("Sem USB", away.text);
        assertEquals("with the USB stick in, a trip whose video is not listed has none",
                "Sem vídeo", TripManagerRows.box(rows.get(2), video, TripManagerRows.Now.REC, true).text);
        TripManagerRows.Box gone = TripManagerRows.box(rows.get(3), video, TripManagerRows.Now.REC, true);
        assertEquals(TripManagerRows.Picture.CAMERA_OFF, gone.picture);
        assertEquals("Expirado", gone.text);
        List<TripManagerRows.Row> withVideo = TripManagerRows.rows(null, trips(), 3,
                Collections.singletonList(rec("a", T2, T2, false, false, false)), video, TripManagerRows.Now.NONE, false);
        assertTrue(TripManagerRows.box(withVideo.get(1), video, TripManagerRows.Now.NONE, true).open);
    }

    @Test
    public void demoVideoGoesOnEachThirdTripAndTheFifthHasExpired() throws Exception {
        JSONArray demo = new JSONArray();
        for (int i = 0; i < 7; i++) demo.put(trip(T3 - i * 300 * MIN));
        TripManagerRows.Demo state = new TripManagerRows.Demo();
        Map<Long, Boolean> video = new HashMap<>();
        List<TripManagerRows.Recording> recs = state.recordings(demo, video);
        assertEquals(3, recs.size());
        assertEquals(DemoVideo.PREFIX + T3 + "-" + (T3 + 20 * MIN), recs.get(0).id);
        assertEquals(Boolean.FALSE, video.get(T3 - 4 * 300 * MIN));
        assertEquals(4, video.size());
        state.kept.add(T3);
        state.gone.put(T3 - 3 * 300 * MIN, T3);
        recs = state.recordings(demo, video);
        assertEquals(2, recs.size());
        assertTrue(recs.get(0).kept);
        assertFalse(video.get(T3 - 3 * 300 * MIN));
    }

    @Test
    public void textsReadAsIn103() {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.DECEMBER, 16, 18, 10, 0);
        long now = c.getTimeInMillis();
        assertEquals("Hoje 18:10", TripManagerRows.when(now, now));
        assertEquals("Ontem 08:13", TripManagerRows.when(now - 34 * 3600_000L + 3 * 60_000L, now));
        c.set(2026, Calendar.DECEMBER, 14, 18, 22, 0);
        assertEquals("Seg 14 · 18:22", TripManagerRows.when(c.getTimeInMillis(), now));
        assertEquals("45 s", TripManagerRows.length(45_000));
        assertEquals("12 min", TripManagerRows.length(12 * MIN));
        assertEquals("1 h 05", TripManagerRows.length(65 * MIN));
        assertEquals("320 MB", TripManagerRows.size(320L << 20));
        assertEquals("1,5 GB", TripManagerRows.size(1536L << 20));
    }
}
