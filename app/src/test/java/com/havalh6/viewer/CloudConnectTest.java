package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** CloudCopy.droppedOnConnect: what a connection finds queued from before it. */
public class CloudConnectTest {

    private static List<CloudUpload.Job> queue(long... trips) {
        List<CloudUpload.Job> q = new ArrayList<>();
        for (long t : trips) q.add(new CloudUpload.Job(t, 1L));
        return q;
    }

    @Test
    public void aNewConnectionLeavesWhatWasQueuedBeforeToTheOldTripsQuestion() {
        List<CloudUpload.Job> q = queue(100L, 200L, 300L);
        assertEquals(3, CloudCopy.droppedOnConnect(q, true));
        assertTrue(q.isEmpty());
    }

    @Test
    public void signingInAgainToTheSameAccountKeepsItsQueue() {
        List<CloudUpload.Job> q = queue(100L, 200L);
        q.get(0).part = 4;
        q.get(0).session = "upload-session";
        assertEquals(0, CloudCopy.droppedOnConnect(q, false));
        assertEquals(2, q.size());
        assertEquals(4, q.get(0).part);
        assertEquals("upload-session", q.get(0).session);
    }

    @Test
    public void nothingQueuedDropsNothing() {
        assertEquals(0, CloudCopy.droppedOnConnect(queue(), true));
    }
}
