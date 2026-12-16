package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class DemoVideoTest {
    private static final long START = 1_796_930_000_000L;

    @Test
    public void aTripIsCoveredInOneMinuteClipsOfTheSameRecording() {
        String id = "demo-" + START + "-" + (START + 22 * 60_000 + 30_000);
        List<RecordingGroups.Clip> clips = DemoVideo.spans(id);
        assertEquals(23, clips.size());
        assertEquals(id, clips.get(0).name);
        assertEquals(START, clips.get(0).start);
        for (int i = 1; i < clips.size(); i++) {
            assertEquals(clips.get(i - 1).end, clips.get(i).start);
            assertEquals(DemoVideo.CLIP_MS, clips.get(i).end - clips.get(i).start);
        }
        // The last clip runs past the trip's end, as a real one would.
        assertEquals(START + 23 * 60_000, clips.get(22).end);
        // One recording, as the page lists it: the clips group together.
        assertEquals(1, RecordingGroups.of(clips).size());
    }

    @Test
    public void aShortTripStillHasAClip() {
        assertEquals(1, DemoVideo.spans("demo-" + START + "-" + (START + 1)).size());
    }

    @Test
    public void malformedIdsHaveNoClips() {
        assertTrue(DemoVideo.spans(null).isEmpty());
        assertTrue(DemoVideo.spans("cam-20261215-101010.mp4").isEmpty());
        assertTrue(DemoVideo.spans("demo-" + START).isEmpty());
        assertTrue(DemoVideo.spans("demo-" + START + "-" + START).isEmpty());
        assertTrue(DemoVideo.spans("demo-x-y").isEmpty());
    }

    @Test
    public void theIdCarriesTheTripsSpan() {
        long[] span = DemoVideo.span("demo-" + START + "-" + (START + 900_000));
        assertEquals(START, span[0]);
        assertEquals(START + 900_000, span[1]);
        assertEquals(null, DemoVideo.span("demo-" + (START + 1) + "-" + START));
    }

    @Test
    public void anOwnVideoKeepsItsShapeAtAnEvenHeight() {
        assertEquals(360, DemoVideo.heightFor(640, 1920, 1080));
        assertEquals(480, DemoVideo.heightFor(640, 1280, 960));
        assertEquals(0, DemoVideo.heightFor(640, 1920, 1081) % 2);
        assertEquals(360, DemoVideo.heightFor(640, 0, 0));
    }

    @Test
    public void onlyDemoIdsAreTakenAndOnlyInDebugBuilds() {
        assertEquals(BuildConfig.DEBUG, DemoVideo.isId("demo-" + START + "-" + (START + 60_000)));
        assertFalse(DemoVideo.isId("cam-20261215-101010.mp4"));
        assertFalse(DemoVideo.isId(null));
    }
}
