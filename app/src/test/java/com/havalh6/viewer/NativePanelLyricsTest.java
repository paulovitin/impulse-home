package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.*;

public class NativePanelLyricsTest {
    @Test public void followsFiveLinesAndKeepsInstrumentalGaps() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        assertTrue(lyrics.select("Track\u0001Artist"));
        assertTrue(lyrics.result("Track\u0001Artist", "[ar:Artist]\n[offset:+200]\n"
                + "[00:01.00][00:04.00]Refrão\n[00:02.10]\n[00:03.00]Verso\n[00:06]Fim", true));
        assertArrayEquals(new String[]{"", "", "", "Refrão", "♪"}, lyrics.at(799));
        assertArrayEquals(new String[]{"", "", "Refrão", "♪", "Verso"}, lyrics.at(800));
        String[] before = lyrics.at(1900);
        assertArrayEquals(new String[]{"", "Refrão", "♪", "Verso", "Refrão"}, before);
        assertSame(before, lyrics.at(2100));
        assertArrayEquals(new String[]{"♪", "Verso", "Refrão", "Fim", ""}, lyrics.at(3800));
        assertArrayEquals(new String[]{"", "", "Refrão", "♪", "Verso"}, lyrics.at(801));
    }

    @Test public void rejectsAnEarlierTrackAndDoesNotWaitForAnEmptyTitle() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        assertTrue(lyrics.select("A\u0001Artist"));
        assertTrue(lyrics.select("B\u0001Artist"));
        assertFalse(lyrics.result("A\u0001Artist", "[00:00]Mensagem anterior", true));
        assertEquals("Buscando letra…", lyrics.at(0)[2]);
        assertFalse(lyrics.select("\u0001Artist"));
        assertEquals("Sem letras sincronizadas para esta faixa", lyrics.at(0)[2]);
        assertFalse(lyrics.select(""));
        assertFalse(lyrics.result("", "", true));
        assertFalse(lyrics.select(""));
    }

    @Test public void backsOffTemporaryFailuresAndResetsOnManualRetry() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        String track = "A\u0001Artist";
        assertTrue(lyrics.select(track));
        for (int delay : new int[]{4000, 10000, 20000}) {
            assertTrue(lyrics.result(track, "", false));
            assertTrue(lyrics.offline());
            assertEquals(delay, lyrics.retryDelay());
            assertTrue(lyrics.retry(true));
            assertEquals("Buscando letra…", lyrics.at(0)[2]);
        }
        assertTrue(lyrics.result(track, "", false));
        assertEquals(0, lyrics.retryDelay());
        assertFalse(lyrics.retry(true));
        assertTrue(lyrics.retry(false));
        assertTrue(lyrics.result(track, "", false));
        assertEquals(4000, lyrics.retryDelay());
        assertTrue(lyrics.result(track, "", true));
        assertFalse(lyrics.retry(false));
        assertEquals(0, lyrics.retryDelay());
    }

    @Test public void movingToAnotherTrackReplacesAQueuedRetryAndRejectsTheOldResponse() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        String previous = "A\u0001Artist";
        String current = "B\u0001Artist";
        assertTrue(lyrics.select(previous));
        assertTrue(lyrics.result(previous, "", false));
        assertEquals(4000, lyrics.retryDelay());
        assertFalse(lyrics.result(current, previous, "[00:00]Antiga", true));
        assertTrue(lyrics.retry(current, true));
        assertFalse(lyrics.result(current, previous, "[00:00]Antiga", true));
        assertTrue(lyrics.result(current, current, "[00:00]Nova", true));
        assertEquals("Nova", lyrics.at(0)[2]);
        assertFalse(lyrics.retry(current, false));
    }

    @Test public void closedLyricsFinishWhileAnotherTrackPlaysWithoutRepaintingIt() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        String first = "A\u0001Artist", second = "B\u0001Artist";
        assertTrue(lyrics.select(first));
        assertFalse(lyrics.result(second, first, "[00:00]Retorno", true));
        assertFalse(lyrics.retry(first, false));
        assertEquals("Retorno", lyrics.at(0)[2]);
        assertTrue(lyrics.select(second));
        assertFalse(lyrics.result(second, first, "[00:00]Antiga", true));
        assertEquals("Buscando letra…", lyrics.at(0)[2]);
    }

    @Test public void delayedOutageCanBeRetriedWhenTheOriginalTrackIsReopened() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        String first = "A\u0001Artist";
        assertTrue(lyrics.select(first));
        assertFalse(lyrics.result("", first, "", false));
        assertTrue(lyrics.retry(first, false));
        assertFalse(lyrics.retry(first, false));
    }

    @Test public void interruptionHidesLyricsThenResumesAtTheNewPositionWithoutRefetching() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        String track = "Faixa\u0001Artista";
        assertTrue(lyrics.select(track));
        assertTrue(lyrics.result(track, "[00:01]Início\n[00:04]Refrão", true));
        assertEquals("Refrão", lyrics.at(4000)[2]);
        assertFalse(lyrics.select(""));
        assertFalse(lyrics.select(""));
        assertTrue(lyrics.message());
        assertEquals("Sem letras sincronizadas para esta faixa", lyrics.at(4000)[2]);
        assertFalse(lyrics.select(track));
        assertFalse(lyrics.message());
        assertEquals("Início", lyrics.at(1000)[2]);
        assertFalse(lyrics.select(""));
        assertTrue(lyrics.select("Nova\u0001Artista"));
        assertFalse(lyrics.result(track, "[00:00]Antiga", true));
        assertEquals("Buscando letra…", lyrics.at(0)[2]);
    }

    @Test public void interruptionCanFinishAnOutstandingRequestWithoutDisplayingIt() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        String track = "Faixa\u0001Artista";
        assertTrue(lyrics.select(track));
        assertFalse(lyrics.select(""));
        assertFalse(lyrics.result("", track, "[00:00]Retorno", true));
        assertEquals("Sem letras sincronizadas para esta faixa", lyrics.at(0)[2]);
        assertFalse(lyrics.retry(track, false));
        assertEquals("Retorno", lyrics.at(0)[2]);
    }

    @Test public void offlineRetryWaitsUntilTheTrackReturns() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        String track = "Faixa\u0001Artista";
        assertTrue(lyrics.select(track));
        assertFalse(lyrics.select(""));
        assertFalse(lyrics.result("", track, "", false));
        assertEquals(0, lyrics.retryDelay());
        assertFalse(lyrics.retry("", true));
        assertFalse(lyrics.select(track));
        assertEquals(4000, lyrics.retryDelay());
        assertTrue(lyrics.retry(track, true));
    }

    @Test public void reopeningWithoutATrackNeverRetriesThePreviousSong() {
        NativePanelLyrics lyrics = new NativePanelLyrics();
        String track = "Faixa\u0001Artista";
        assertTrue(lyrics.select(track));
        assertTrue(lyrics.result(track, "", false));
        assertFalse(lyrics.retry("", false));
        assertFalse(lyrics.result("", track, "[00:00]Antiga", true));
        assertEquals(0, lyrics.retryDelay());
        assertEquals("Sem letras sincronizadas para esta faixa", lyrics.at(0)[2]);
    }
}
