package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class RecordingGroupsTest {
    private static RecordingGroups.Clip clip(String name, long startS, long endS, boolean kept) {
        return new RecordingGroups.Clip(name, startS * 1000, endS * 1000, 5, kept);
    }

    @Test
    public void adjacentClipsAreOneRecording() {
        List<RecordingGroups.Group> g = RecordingGroups.of(Arrays.asList(
                clip("a", 0, 60, false), clip("b", 61, 121, false), clip("c", 135, 190, false)));
        assertEquals(1, g.size());
        assertEquals("a", g.get(0).id());
        assertEquals(190_000, g.get(0).end());
        assertEquals(15, g.get(0).bytes());
    }

    @Test
    public void aRealPauseStartsANewRecording() {
        assertEquals(1, RecordingGroups.of(Arrays.asList(
                clip("a", 0, 60, false), clip("b", 75, 100, false))).size());
        assertEquals(2, RecordingGroups.of(Arrays.asList(
                clip("a", 0, 60, false), clip("b", 76, 100, false))).size());
    }

    @Test
    public void orderOfTheFilesDoesNotMatter() {
        List<RecordingGroups.Clip> in = new ArrayList<>(Arrays.asList(
                clip("a", 0, 60, false), clip("b", 61, 121, false), clip("c", 400, 460, false)));
        Collections.reverse(in);
        List<RecordingGroups.Group> g = RecordingGroups.of(in);
        assertEquals(2, g.size());
        assertEquals("a", g.get(0).id());
        assertEquals("c", g.get(1).id());
    }

    /** A restored file has a late modification time; it must not swallow the next recording. */
    @Test
    public void aLateModificationTimeDoesNotStretchAClip() {
        assertEquals(2, RecordingGroups.of(Arrays.asList(
                clip("a", 0, 9_000, false), clip("b", 500, 560, false))).size());
    }

    @Test
    public void starredOnlyWhenEveryClipIs() {
        assertFalse(RecordingGroups.of(Arrays.asList(
                clip("a", 0, 60, true), clip("b", 61, 121, false))).get(0).kept());
        assertTrue(RecordingGroups.of(Arrays.asList(
                clip("a", 0, 60, true), clip("b", 61, 121, true))).get(0).kept());
    }

    @Test
    public void findByFirstClip() {
        List<RecordingGroups.Group> g = RecordingGroups.of(Arrays.asList(
                clip("a", 0, 60, false), clip("b", 61, 121, false)));
        assertEquals(2, RecordingGroups.find(g, "a").clips.size());
        assertNull(RecordingGroups.find(g, "b"));
    }
}
