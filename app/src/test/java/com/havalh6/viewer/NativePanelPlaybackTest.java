package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class NativePanelPlaybackTest {
    @Test public void takesDirectPositionAndResetsItOnTheNextMetadataSnapshot() throws Exception {
        NativePanelPlayback playback = new NativePanelPlayback();
        assertEquals(30_000, playback.position(30_000, 120_000));
        assertTrue(playback.tick("41250"));
        assertFalse(playback.tick("41250"));
        assertFalse(playback.tick("unknown"));
        assertEquals(41_250, playback.position(31_000, 120_000));
        assertTrue(playback.tick("52000"));
        assertEquals(50_000, playback.position(30_000, 50_000));
        assertEquals(52_000, playback.position(30_000, 0));
        assertEquals(NativePanelPlayback.Change.METADATA, playback.publish(track("Nova faixa", 0), null));
        assertEquals(0, playback.position(0, 120_000));
        assertEquals("1:05", NativePanelPlayback.time(65_999));
        assertEquals("60:00", NativePanelPlayback.time(3_600_000));
    }

    @Test public void positionRepublishingDoesNotRebindOrRewindVisibleMetadata() throws Exception {
        NativePanelPlayback playback = new NativePanelPlayback();
        Object firstCover = new Object(), secondCover = new Object();
        JSONObject first = track("Track", 1000);
        assertEquals(NativePanelPlayback.Change.METADATA, playback.publish(first, firstCover));
        assertTrue(playback.tick("1500"));
        assertEquals(NativePanelPlayback.Change.NONE, playback.publish(first, firstCover));
        assertEquals(1500, playback.position(0, 120_000));
        assertEquals(NativePanelPlayback.Change.POSITION, playback.publish(track("Track", 2000), firstCover));
        assertEquals(2000, playback.position(0, 120_000));
        assertEquals(NativePanelPlayback.Change.METADATA, playback.publish(track("Track", 2000), secondCover));
        assertEquals(NativePanelPlayback.Change.METADATA,
                playback.publish(track("Track", 2000).put("playing", false), secondCover));
        assertEquals(NativePanelPlayback.Change.METADATA, playback.publish(track("Outra faixa", 0), secondCover));
        assertEquals(0, playback.position(2000, 120_000));
    }

    private static JSONObject track(String title, long position) throws Exception {
        return new JSONObject().put("title", title).put("positionMs", position).put("durationMs", 120_000)
                .put("playing", true).put("hasTrack", true);
    }

    @Test public void artworkAndPauseCannotRewindANewerTickButExplicitSeekCan() throws Exception {
        NativePanelPlayback playback = new NativePanelPlayback();
        Object firstCover = new Object(), secondCover = new Object();
        playback.publish(track("Faixa", 1000), firstCover);
        assertTrue(playback.tick("4500"));
        assertEquals(NativePanelPlayback.Change.METADATA, playback.publish(track("Faixa", 1000), secondCover));
        assertEquals(4500, playback.position(0, 120_000));

        JSONObject paused = track("Faixa", 1000).put("playing", false).put("album", "Álbum");
        assertEquals(NativePanelPlayback.Change.METADATA, playback.publish(paused, secondCover));
        assertEquals(4500, playback.position(0, 120_000));
        assertTrue(playback.tick("1500"));
        assertEquals(1500, playback.position(0, 120_000));
        assertEquals(NativePanelPlayback.Change.NONE, playback.publish(paused, secondCover));
        assertEquals(1500, playback.position(0, 120_000));
        assertEquals(NativePanelPlayback.Change.POSITION,
                playback.publish(track("Faixa", 700).put("playing", false).put("album", "Álbum"), secondCover));
        assertEquals(700, playback.position(0, 120_000));
    }

    @Test public void changingSourceResetsPositionEvenIfTrackLabelsAndSnapshotPositionMatch() throws Exception {
        NativePanelPlayback playback = new NativePanelPlayback();
        playback.publish(track("Faixa", 0).put("packageName", "test.player.first"), null);
        assertTrue(playback.tick("36000"));
        JSONObject otherPlayer = track("Faixa", 0).put("packageName", "test.player.second");
        assertEquals(NativePanelPlayback.Change.METADATA, playback.publish(otherPlayer, null));
        assertEquals(0, playback.position(36_000, 120_000));
        playback.publish(new JSONObject().put("hasTrack", false), null);
        assertFalse(playback.tick("36000"));
    }

    @Test public void currentTitleOrArtistEnablesTransportAndProgressWithoutATrackFlag() throws Exception {
        NativePanelPlayback playback = new NativePanelPlayback();
        JSONObject title = new JSONObject().put("title", "Track");
        assertTrue(NativePanelPlayback.hasTrack(title, "", ""));
        JSONObject artist = new JSONObject().put("hasTrack", false).put("artist", "Artist");
        assertTrue(NativePanelPlayback.hasTrack(artist, "", ""));
        playback.publish(artist, null);
        assertTrue(playback.tick("1200"));
        assertEquals(1200, playback.position(0, 5000));
        assertFalse(NativePanelPlayback.hasTrack(title.put("needsListener", true), "", ""));
        assertFalse(NativePanelPlayback.hasTrack(new JSONObject().put("title", JSONObject.NULL), "", ""));
    }

    @Test public void respectsThePublishedTrackAndLaunchabilityFlags() throws Exception {
        JSONObject payload = new JSONObject().put("hasTrack", false).put("canLaunch", true);
        assertFalse(NativePanelPlayback.hasTrack(payload, "Track from an older winner", "Artist"));
        assertFalse(NativePanelPlayback.canLaunch(payload, false, "com.media.example"));
        payload.put("hasTrack", true).put("needsListener", true);
        assertFalse(NativePanelPlayback.hasTrack(payload, "", ""));
        payload.put("needsListener", false).put("canLaunch", false);
        assertTrue(NativePanelPlayback.hasTrack(payload, "", ""));
        assertFalse(NativePanelPlayback.canLaunch(payload, true, "com.media.example"));
        payload.put("canLaunch", true);
        assertFalse(NativePanelPlayback.canLaunch(payload, true, ""));
        assertTrue(NativePanelPlayback.canLaunch(payload, true, "com.media.example"));
        assertFalse(NativePanelPlayback.canLaunch(new JSONObject(), true, "com.media.example"));
        assertFalse(NativePanelPlayback.canLaunch(null, true, "com.media.example"));
        assertTrue(NativePanelPlayback.hasTrack(null, "", "Artist without title"));
        assertFalse(NativePanelPlayback.hasTrack(null, "", ""));
    }

    @Test public void aPlayerWithoutTrackMetadataCanOpenButStillCannotUseTransport() throws Exception {
        JSONObject payload = new JSONObject().put("hasTrack", false).put("playing", true).put("canLaunch", true);
        boolean hasTrack = NativePanelPlayback.hasTrack(payload, "", "");
        assertFalse(hasTrack);
        boolean active = NativePanelPlayback.hasActivePlayer(payload, hasTrack, "", false);
        assertTrue(active);
        assertTrue(NativePanelPlayback.canLaunch(payload, active, "com.media.example"));
        assertFalse(NativePanelPlayback.canLaunch(payload.put("canLaunch", false), active, "com.media.example"));
    }

    @Test public void albumOnlyIsActiveButAnEmptySessionFallsBackToTheIdleDefault() throws Exception {
        JSONObject payload = new JSONObject().put("hasTrack", false).put("playing", false).put("canLaunch", true);
        assertTrue(NativePanelPlayback.hasActivePlayer(payload, false, "Album", false));
        assertFalse(NativePanelPlayback.hasActivePlayer(payload, false, "", false));
        assertTrue(NativePanelPlayback.hasActivePlayer(payload, true, "", false));
        assertFalse(NativePanelPlayback.hasActivePlayer(payload.put("needsListener", true), true, "Album", false));
    }
}
