package com.havalh6.viewer;

import static com.havalh6.viewer.ImpulseViewerAccess.*;
import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class ImpulseViewerAccessTest {
    @Test public void originalStillWorksWithExistingImpulse() {
        assertEquals(ALLOWED, check("com.havalh6.viewer", true, 0, false));
        assertEquals(UNAVAILABLE, check("com.havalh6.viewer", false, 0, false));
    }

    @Test public void retryAfterMissedPackageEventOrFailedLookup() {
        String original = "com.havalh6.viewer";
        assertEquals(true, UNAVAILABLE.needsRefreshOnResume(original, false, false));
        assertEquals(true, ALLOWED.needsRefreshOnResume(original, true, false));
        assertEquals(false, ALLOWED.needsRefreshOnResume(original, false, false));
        assertEquals(false, PREVIEW.needsRefreshOnResume(original + ".nativepreview", true, false));
        assertEquals(true, ALLOWED.needsRefreshOnResume(PARALLEL, false, true));
        assertEquals(true, BODY_ONLY.needsRefreshOnResume(PARALLEL, false, false));
        assertEquals(false, ALLOWED.needsRefreshOnResume(PARALLEL, false, false));
    }

    @Test public void parallelRequiresEnabledCapableSameSignerService() {
        String pkg = "com.havalh6.impulsenative";
        assertEquals(UNAVAILABLE, check(pkg, false, 1, true));
        assertEquals(LEGACY, check(pkg, true, 0, true));
        assertEquals(SIGNATURE, check(pkg, true, 1, false));
        assertEquals(ALLOWED, check(pkg, true, 1, true));
        assertEquals(ALLOWED, check(pkg, true, 2, true));
    }

    @Test public void previewAndUnknownPackagesRemainReadOnly() {
        assertEquals(PREVIEW, check("com.havalh6.viewer.nativepreview", true, 1, true));
        assertEquals(PREVIEW, check("com.havalh6.impulsenative.clone", true, 1, true));
        assertEquals(PREVIEW, check(null, true, 1, true));
    }
}
