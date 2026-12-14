package com.havalh6.viewer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PersistBackupTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void sharedBackupFollowsTheInstalledPackage() {
        switch (BuildConfig.APPLICATION_ID) {
            case "com.havalh6.viewer":
                assertEquals("HavalH6Viewer", PersistBackup.DIR);
                break;
            case "com.havalh6.impulsenative":
                assertEquals("ImpulseHomeNativo", PersistBackup.DIR);
                break;
            case "com.havalh6.viewer.nativepreview":
                assertEquals("ImpulseHomePreview", PersistBackup.DIR);
                break;
            default:
                throw new AssertionError("Choose a separate backup directory for " + BuildConfig.APPLICATION_ID);
        }
    }

    @Test public void settingsAloneDoNotRequireReopeningTheTripDatabase() throws Exception {
        File root = folder.getRoot();
        assertFalse(PersistBackup.hasTripBackup(root));
        folder.newFile("settings.json");
        folder.newFile("trips.db.tmp");
        assertFalse(PersistBackup.hasTripBackup(root));
    }

    @Test public void eachTripCopyMustGoThroughTheRecorderEvenIfItIsUnreadable() throws Exception {
        for (String name : new String[]{"trips.db", "trips.db.bak"}) {
            File directory = folder.newFolder();
            Files.write(new File(directory, "trips.db.tmp").toPath(), new byte[]{1});
            File copy = new File(directory, name);
            Files.createFile(copy.toPath());
            assertTrue(name, PersistBackup.hasTripBackup(directory));
            Files.write(copy.toPath(), new byte[]{1, 2, 3});
            assertTrue(name, PersistBackup.hasTripBackup(directory));
        }
    }
}
