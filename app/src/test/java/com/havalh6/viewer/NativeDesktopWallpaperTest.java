package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeDesktopWallpaperTest {
    @Test public void automaticThemeUsesTheFullSampleAndTheWebLuminanceThreshold() {
        int[] pixels = new int[32 * 32];
        java.util.Arrays.fill(pixels, 0xff000000);
        // The previous 8 by 4 grid would see only white.
        for (int y = 4; y < 32; y += 8) {
            for (int x = 2; x < 32; x += 4) pixels[y * 32 + x] = 0xffffffff;
        }
        assertFalse(NativeDesktopWallpaper.isBright(pixels));
        java.util.Arrays.fill(pixels, 0xff7a7a7a);
        assertFalse(NativeDesktopWallpaper.isBright(pixels));
        java.util.Arrays.fill(pixels, 0xff7b7b7b);
        assertTrue(NativeDesktopWallpaper.isBright(pixels));
        java.util.Arrays.fill(pixels, 0xff00ab00);
        assertFalse(NativeDesktopWallpaper.isBright(pixels));
        java.util.Arrays.fill(pixels, 0xff00ac00);
        assertTrue(NativeDesktopWallpaper.isBright(pixels));
    }

    @Test public void bingCaptionAndFavoriteSnapshotKeepTheFeedDate() {
        NativeDesktopWallpaper.Entry entry = new NativeDesktopWallpaper.Entry("https://www.bing.com/image.jpg", "",
                "Image", "Bing", "", "bing", "20260109");
        assertEquals("01/09", entry.dateLabel());
        assertEquals("20260109", entry.snapshot().optString("date"));
        assertEquals(entry.url, entry.thumbnail);
    }

    @Test public void olderOrDamagedEntriesDoNotInventDateLabels() {
        NativeDesktopWallpaper.Entry old = new NativeDesktopWallpaper.Entry("assets/backgrounds/image.jpg", "",
                "Imagem", "", "", "curated");
        assertEquals("", old.dateLabel());
        assertFalse(old.snapshot().has("date"));
        NativeDesktopWallpaper.Entry bad = new NativeDesktopWallpaper.Entry(old.url, "", "", "", "", "favorites", "invalid!");
        assertEquals("", bad.dateLabel());
    }

    @Test public void theSelectedWallpaperCreditShowsTheTitleAndAttributionOnce() {
        String url = "https://www.bing.com/example.jpg";
        assertEquals("Imagem · Bing", new NativeDesktopWallpaper.Entry(url, "", "Imagem", "Bing", "", "bing").creditLabel());
        assertEquals("Bing", new NativeDesktopWallpaper.Entry(url, "", "Bing", "Bing", "", "bing").creditLabel());
        assertEquals("Bing", new NativeDesktopWallpaper.Entry(url, "", "", "Bing", "", "bing").creditLabel());
        assertEquals("Imagem", new NativeDesktopWallpaper.Entry(url, "", "Imagem", "", "", "bing").creditLabel());
    }

    @Test public void dailyFeedRechecksAnEarlyFetchWithoutRefetchingAnAlreadyRotatedImage() {
        String day = "20260109";
        long halfHour = 30 * 60 * 1000L;
        List<NativeDesktopWallpaper.Entry> early = Collections.singletonList(bing("20260108"));
        assertFalse(NativeDesktopWallpaper.bingRefreshDue(early, day, day, 1, halfHour));
        assertTrue(NativeDesktopWallpaper.bingRefreshDue(early, day, day, 1, halfHour + 1));
        assertTrue(NativeDesktopWallpaper.bingRefreshDue(early, day, "20260108", 1, 2));
        assertTrue(NativeDesktopWallpaper.bingRefreshDue(Collections.emptyList(), day, day, 1, 2));
        assertFalse(NativeDesktopWallpaper.bingRefreshDue(Collections.singletonList(bing(day)), day, day, 1, halfHour * 2));
        assertEquals(halfHour, NativeDesktopWallpaper.bingRotationDelay(early, day, 20, 20));
        assertEquals(1L, NativeDesktopWallpaper.bingRotationDelay(early, day, 20, halfHour + 19));
        assertEquals(0L, NativeDesktopWallpaper.bingRotationDelay(early, day, 20, halfHour + 20));
        assertEquals(Long.MAX_VALUE, NativeDesktopWallpaper.bingRotationDelay(Collections.singletonList(bing(day)), day, 20, halfHour * 2));
    }

    @Test public void wallhavenPaginationKeepsPriorResultsAndDistinguishesAnErrorFromAnEmptyPage() throws Exception {
        String first = "https://w.wallhaven.cc/full/ab/example.jpg";
        String second = "https://w.wallhaven.cc/full/cd/another.jpg";
        JSONObject one = new JSONObject().put("path", first).put("id", "first");
        JSONObject two = new JSONObject().put("path", second).put("thumbs", new JSONObject()
                .put("large", "").put("small", "https://th.wallhaven.cc/small/cd/another.jpg"));
        JSONObject rejected = new JSONObject().put("path", "content://wallpaper.invalid/record.jpg");

        NativeDesktopWallpaper.SearchPage pageOne = NativeDesktopWallpaper.parseSearchPage(new JSONObject()
                .put("data", new JSONArray().put(one)).put("meta", new JSONObject().put("current_page", 1).put("last_page", 2)), 1);
        NativeDesktopWallpaper.SearchPage pageTwo = NativeDesktopWallpaper.parseSearchPage(new JSONObject()
                .put("data", new JSONArray().put(one).put(two).put(rejected)).put("meta", new JSONObject().put("current_page", 2).put("last_page", 2)), 2);
        assertTrue(pageOne.more);
        assertFalse(pageTwo.more);
        List<NativeDesktopWallpaper.Entry> combined = NativeDesktopWallpaper.appendSearchEntries(pageOne.entries, pageTwo.entries);
        assertEquals(2, combined.size());
        assertEquals(first, combined.get(0).url);
        assertEquals("first", combined.get(0).title);
        assertEquals(second, combined.get(1).url);
        assertEquals("https://th.wallhaven.cc/small/cd/another.jpg", combined.get(1).thumbnail);
        assertEquals(1, pageOne.entries.size());
        assertNull(NativeDesktopWallpaper.parseSearchPage(new JSONObject(), 1));
        NativeDesktopWallpaper.SearchPage empty = NativeDesktopWallpaper.parseSearchPage(new JSONObject().put("data", new JSONArray()), 1);
        assertTrue(empty.entries.isEmpty());
        assertFalse(empty.more);
        NativeDesktopWallpaper.SearchPage filtered = NativeDesktopWallpaper.parseSearchPage(new JSONObject()
                .put("data", new JSONArray().put(rejected)).put("meta", new JSONObject().put("current_page", 1).put("last_page", 2)), 1);
        assertTrue(filtered.entries.isEmpty());
        assertTrue(filtered.more);
    }

    private static NativeDesktopWallpaper.Entry bing(String date) {
        return new NativeDesktopWallpaper.Entry("https://www.bing.com/example.jpg", "", "", "", "", "bing", date);
    }
}
