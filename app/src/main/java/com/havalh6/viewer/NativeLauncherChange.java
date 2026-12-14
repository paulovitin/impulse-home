package com.havalh6.viewer;

import android.content.Intent;

import java.util.Set;

enum NativeLauncherChange {
    IGNORE, REFRESH, REMOVE;

    static NativeLauncherChange resolve(String action, boolean replacing) {
        if (Intent.ACTION_PACKAGE_ADDED.equals(action) || Intent.ACTION_PACKAGE_CHANGED.equals(action)) {
            return REFRESH;
        }
        if (!replacing && (Intent.ACTION_PACKAGE_REMOVED.equals(action)
                || Intent.ACTION_PACKAGE_FULLY_REMOVED.equals(action))) return REMOVE;
        return IGNORE;
    }

    // The launcher starts with fixed shortcuts and recents, then one row per
    // eligible package in PackageManager order. Emulator-only stubs come last.
    static int rowIndex(String pkg, Iterable<String> catalog, Set<String> bound, int rowCount) {
        int index = rowCount - bound.size();
        for (String candidate : catalog) {
            if (candidate.equals(pkg)) return index;
            if (bound.contains(candidate)) index++;
        }
        return rowCount;
    }
}
