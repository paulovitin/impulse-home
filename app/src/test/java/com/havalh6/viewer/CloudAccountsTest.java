package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** CloudCopy.switchAccount and elsewhere: what each account was sent, across switches. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class CloudAccountsTest {

    private static JSONObject sent(String... trips) throws JSONException {
        JSONObject o = new JSONObject();
        for (String t : trips) o.put(t, "id-" + t);
        return o;
    }

    @Test
    public void switchingBackSendsNothingTwice() throws JSONException {
        JSONObject others = new JSONObject();
        // Drive had 1 and 2; Dropbox comes in with nothing.
        JSONObject now = CloudCopy.switchAccount(others, "drive-a", "gdrive", sent("1", "2"), "dropbox-b");
        assertEquals(0, now.length());
        assertEquals("gdrive", CloudCopy.elsewhere(others).getString("1"));
        // Dropbox gets 3; back to Drive, which still has 1 and 2.
        now.put("3", "id-3");
        now = CloudCopy.switchAccount(others, "dropbox-b", "dropbox", now, "drive-a");
        assertEquals(2, now.length());
        assertEquals("id-1", now.getString("1"));
        JSONObject there = CloudCopy.elsewhere(others);
        assertEquals("dropbox", there.getString("3"));
        assertFalse("its own trips are not elsewhere", there.has("1"));
    }

    @Test
    public void anAccountWithNothingSentLeavesNoTrace() throws JSONException {
        JSONObject others = new JSONObject();
        assertEquals(0, CloudCopy.switchAccount(others, "a", "gdrive", new JSONObject(), "b").length());
        assertEquals(0, others.length());
        assertEquals(0, CloudCopy.switchAccount(others, null, null, sent("1"), "b").length());
        assertEquals(0, others.length());
    }

    @Test
    public void tripsDeletedToMakeRoomAreMarkedAndNotElsewhere() throws JSONException {
        long a = 1_796_000_000_000L, b = a + 86_400_000L;
        JSONObject sent = sent(Long.toString(a), Long.toString(b));
        java.util.Set<String> gone = new java.util.HashSet<>(java.util.Arrays.asList(CloudPrune.key(a)));
        assertEquals(1, CloudCopy.markPruned(sent, gone));
        assertEquals(CloudCopy.PRUNED, sent.getString(Long.toString(a)));
        assertEquals("id-" + b, sent.getString(Long.toString(b)));
        JSONObject others = new JSONObject().put("acc", new JSONObject().put("p", "gdrive").put("t", sent));
        JSONObject there = CloudCopy.elsewhere(others);
        assertFalse("deleted there", there.has(Long.toString(a)));
        assertEquals("gdrive", there.getString(Long.toString(b)));
    }
}
