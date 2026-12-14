package com.havalh6.viewer;

import android.content.Intent;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.havalh6.viewer.NativeLauncherChange.*;
import static org.junit.Assert.assertEquals;

public class NativeLauncherChangeTest {
    @Test public void toggleRefreshesBothWaysWhileReplacementKeepsPreferences() {
        assertEquals(REFRESH, resolve(Intent.ACTION_PACKAGE_CHANGED, false));
        assertEquals(IGNORE, resolve(Intent.ACTION_PACKAGE_REMOVED, true));
        assertEquals(REFRESH, resolve(Intent.ACTION_PACKAGE_ADDED, true));
        assertEquals(REMOVE, resolve(Intent.ACTION_PACKAGE_REMOVED, false));
        assertEquals(REMOVE, resolve(Intent.ACTION_PACKAGE_FULLY_REMOVED, false));
        assertEquals(IGNORE, resolve(null, false));
    }

    @Test public void returningRowUsesCatalogPositionAfterFixedSlotsAndBeforeStubs() {
        List<String> catalog = Arrays.asList("hub", "a", "b", "c");
        Set<String> rows = new HashSet<>(Arrays.asList("a", "c", "stub"));
        assertEquals(7, rowIndex("b", catalog, rows, 9));
        rows.add("b");
        assertEquals(7, rowIndex("b", catalog, rows, 10));
        assertEquals(6, rowIndex("b", Arrays.asList("b", "a", "c"), rows, 10));
        assertEquals(8, rowIndex("b", Arrays.asList("a", "c", "b"), rows, 10));
    }
}
