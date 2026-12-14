package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class MediaCenterSourceTest {
    @Test
    public void androidAutoTakesPriorityOverUsbInEitherSourceField() {
        assertEquals(MediaCenterSource.SOURCE_ANDROID_AUTO, MediaCenterSource.pickSource(
                MediaCenterSource.SOURCE_ANDROID_AUTO, MediaCenterSource.SOURCE_USB));
        assertEquals(MediaCenterSource.SOURCE_ANDROID_AUTO, MediaCenterSource.pickSource(
                MediaCenterSource.SOURCE_USB, MediaCenterSource.SOURCE_ANDROID_AUTO));
    }

    @Test
    public void missingOrUnrelatedSourcesDoNotSuppressUsb() {
        assertEquals(MediaCenterSource.SOURCE_USB,
                MediaCenterSource.pickSource(null, MediaCenterSource.SOURCE_USB));
        assertEquals(MediaCenterSource.SOURCE_USB,
                MediaCenterSource.pickSource(MediaCenterSource.SOURCE_USB, 100));
        assertEquals(0, MediaCenterSource.pickSource(100, null));
    }

    @Test
    public void playbackClockHonorsValidRatesAndFallsBackForInvalidRates() {
        assertEquals(1.5f, MediaTrack.playbackSpeed(1.5f), 0f);
        assertEquals(0.5f, MediaTrack.playbackSpeed(0.5f), 0f);
        assertEquals(1f, MediaTrack.playbackSpeed(0f), 0f);
        assertEquals(1f, MediaTrack.playbackSpeed(-1f), 0f);
        assertEquals(1f, MediaTrack.playbackSpeed(Float.NaN), 0f);
        assertEquals(1f, MediaTrack.playbackSpeed(Float.POSITIVE_INFINITY), 0f);
    }

    @Test
    public void transportStopsWhenThePlayerDisappearsOrLosesItsTrack() {
        assertFalse(MediaTrack.hasTransportMetadata(null));
        for (int source : new int[]{MediaTrack.SRC_SESSION, MediaTrack.SRC_CARPLAY, MediaTrack.SRC_MEDIA_CENTER}) {
            MediaTrack track = new MediaTrack(source, 0);
            track.title = "Track";
            assertTrue(MediaTrack.hasTransportMetadata(track));
            track.title = "";
            track.playing = true;
            track.album = "Album";
            assertTrue(track.hasTrack());
            assertFalse(MediaTrack.hasTransportMetadata(track));
            track.artist = "Artist";
            assertTrue(MediaTrack.hasTransportMetadata(track));
        }
    }

    @Test
    public void projectionStatusDoesNotTakeTransportFromAnEquallyActiveTrack() {
        MediaTrack session = new MediaTrack(MediaTrack.SRC_SESSION, 0);
        MediaTrack center = new MediaTrack(MediaTrack.SRC_MEDIA_CENTER, 0);
        MediaTrack phone = new MediaTrack(MediaTrack.SRC_CARPLAY, 0);
        session.playing = center.playing = phone.playing = true;
        session.title = "Track";
        assertSame(session, MediaProjectionTracks.select(phone, center, session));
        assertSame(phone, MediaProjectionTracks.select(phone, center, null));
        center.artist = "Artist";
        assertSame(center, MediaProjectionTracks.select(phone, center, session));
        phone.title = "Phone";
        assertSame(phone, MediaProjectionTracks.select(phone, center, session));
        phone.playing = false;
        assertSame(center, MediaProjectionTracks.select(phone, center, session));
        center.playing = session.playing = false;
        center.artist = phone.title = "";
        center.album = "Album";
        assertSame(session, MediaProjectionTracks.select(null, center, session));
        assertSame(center, MediaProjectionTracks.select(null, center, null));
    }

    @Test
    public void playingAndAlbumOnlySnapshotsAreEligibleWhileMetadataArrives() {
        MediaTrack track = new MediaTrack(MediaTrack.SRC_MEDIA_CENTER, 0);
        assertFalse(track.hasTrack());
        track.playing = true;
        assertTrue(track.hasTrack());
        track.playing = false;
        track.album = "Album";
        assertTrue(track.hasTrack());
    }
}
