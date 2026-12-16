package com.havalh6.viewer;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Environment;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A copy of the settings and trips.db on shared storage, so both survive an
 * uninstall / reinstall. targetSdk is 28, so WRITE_EXTERNAL_STORAGE is all it
 * takes; there is no scoped storage on this MMI.
 *
 * <p>The order that matters: on a fresh install the local data is EMPTY, and the
 * first thing that must happen is a restore, never a backup, or the empty state
 * overwrites the only copy. {@link #MARKER} in private files is that guard: it is
 * absent after an install or a data clear, and backups stay off until
 * the startup restore finishes or a late grant finds no shared trip data.
 *
 * <p>A file existing is not the same as it having the history. SQLite creates an
 * empty trips.db before storage permission is granted, and a later backup used
 * to copy that empty file over the shared one. Restore and backup now union-merge
 * the closed trips by primary key, within the recorder's own retention, and a
 * backup refuses to replace a shared file that has more trips than the local
 * database or that cannot be read. Day totals are rebuilt from the merged trips,
 * so one day's row cannot hide a richer copy.
 */
final class PersistBackup {
    private static final String TAG = "H6Persist";
    // Side-by-side installs must never overwrite one another's public backup.
    static final String DIR = BuildConfig.BACKUP_DIRECTORY;
    private static final String SETTINGS = "settings.json";
    private static final String TRIPS = "trips.db";
    private static final String MARKER = "persist_restored";

    private PersistBackup() {}

    static File dir() {
        return new File(Environment.getExternalStorageDirectory(), DIR);
    }

    static boolean hasPermission(Context c) {
        return c.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static File marker(Context c) {
        return new File(c.getFilesDir(), MARKER);
    }

    /** Backups are allowed only once this install has had its restore chance. */
    static boolean armed(Context c) {
        return marker(c).exists() && hasPermission(c);
    }

    static boolean hasTripBackup(File directory) {
        return new File(directory, TRIPS).isFile() || new File(directory, TRIPS + ".bak").isFile();
    }

    /** Only a trip import requires reopening the process-scoped database. */
    static boolean tripRestorePending(Context c) {
        return !marker(c).exists() && hasTripBackup(dir());
    }

    /** A late grant must never replace or reopen the recorder's live database. */
    static synchronized void armIfNoTripBackup(Context c) {
        if (marker(c).exists() || !hasPermission(c)
                || !Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState())) return;
        File directory = dir();
        if ((directory.exists() && !directory.canRead()) || hasTripBackup(directory)) return;
        markRestored(c);
    }

    /**
     * Run before anything opens trips.db. Seed only an empty local store,
     * then merge history from both copies. Leave the marker off if the
     * resulting count falls below either copy so the next launch tries again.
     * NativeDesktopView imports settings separately from the shared snapshot.
     */
    static void restoreIfFresh(Context c) {
        restoreIfFresh(c, dir());
    }

    static synchronized void restoreIfFresh(Context c, File directory) {
        if (marker(c).exists() || !hasPermission(c)) return;
        File local = c.getDatabasePath(TRIPS);
        File shared = new File(directory, TRIPS);
        File bak = new File(directory, TRIPS + ".bak");
        try {
            int sharedN = tripCount(shared);
            int bakN = tripCount(bak);
            if (sharedN < 0 || bakN < 0) {
                Log.w(TAG, "trips restore unreadable; will retry");
                return;
            }
            // The primary owns the current checkpoint, including an intentional
            // absence. Only use the previous generation as a seed if it stands alone.
            File seed = shared.length() > 0 ? shared : bak;
            if (seed.length() > 0 && emptyForRestore(local)) {
                replaceWith(local, seed);
                Log.w(TAG, "trips.db seeded from " + seed.getName()
                        + " (" + local.length() + " bytes)");
            }
            if (local.isFile() && local.length() > 0) {
                try (TripStore store = new TripStore(c, local.getAbsolutePath())) {
                    SQLiteDatabase db = store.getWritableDatabase();
                    absorb(c, db, shared);
                    absorb(c, db, bak);
                    if (!checkpoint(db)) return;
                }
            }
            int best = Math.max(sharedN, bakN);
            int now = tripCount(local);
            if (best > now) {
                Log.w(TAG, "trips restore incomplete " + now + " < " + best + "; will retry");
                return;
            }
            Log.w(TAG, "trips.db restore kept " + now + " trips");
        } catch (RuntimeException | IOException e) {
            Log.w(TAG, "trips.db restore failed", e);
            return; // leave the marker off: try again next launch
        }
        markRestored(c);
    }

    // Zero closed trips can still mean a first drive is in progress.
    private static boolean emptyForRestore(File local) {
        if (!local.isFile() || local.length() == 0) return true;
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(
                local.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
            for (String table : new String[]{"trips", "open_trip", "trip_points", "range_cycles",
                    "range_samples", "trip_settings", "trip_stops", "days"}) {
                if (!hasTable(db, "main", table)) continue;
                try (Cursor c = db.rawQuery("SELECT 1 FROM " + table + " LIMIT 1", null)) {
                    if (c.moveToFirst()) return false;
                }
            }
            return true;
        }
    }

    private static void markRestored(Context c) {
        try {
            if (!marker(c).createNewFile() && !marker(c).exists()) Log.w(TAG, "marker not written");
        } catch (IOException e) {
            Log.w(TAG, "marker not written", e);
        }
    }

    /** The saved localStorage snapshot, or "" when there is none. */
    static String readSettings(Context c) {
        if (!hasPermission(c)) return "";
        File f = new File(dir(), SETTINGS);
        if (!f.isFile()) return "";
        try {
            return new String(readAll(f), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Log.w(TAG, "settings read failed", e);
            return "";
        }
    }

    static void writeSettings(Context c, String json) {
        if (!armed(c) || json == null || json.isEmpty()) return;
        try {
            writeAtomic(new File(dir(), SETTINGS), json.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "settings backup failed", e);
        }
    }

    /**
     * The recorder folds the WAL into the main file before taking the
     * snapshot. The map worker shares this database and can also write to it.
     *
     * <p>Shared trips.db and trips.db.bak are absorbed first. A backup that has
     * fewer trips than the file it would replace is skipped, and .bak is rotated
     * only from a file that is at least as full as the .bak already there.
     */
    static void backupTrips(Context c, SQLiteDatabase db) {
        backupTrips(c, db, dir());
    }

    static void backupTrips(Context c, SQLiteDatabase db, File directory) {
        if (!armed(c)) return;
        if (!checkpoint(db)) return;
        File shared = new File(directory, TRIPS);
        File bak = new File(directory, TRIPS + ".bak");
        try {
            absorb(c, db, shared);
            absorb(c, db, bak);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "trips absorb failed; not overwriting backup", e);
            return;
        }
        if (!checkpoint(db)) return;
        File local = c.getDatabasePath(TRIPS);
        if (!local.isFile() || local.length() == 0) return;
        int localN = queryTrips(db);
        int sharedN = tripCount(shared);
        if (sharedN < 0) {
            Log.w(TAG, "refusing to replace unreadable trips backup");
            return;
        }
        if (sharedN > localN) {
            Log.w(TAG, "refusing to shrink trips backup " + sharedN + " -> " + localN);
            return;
        }
        try {
            // Rotate only from a file that is already as full as .bak. The copy
            // lands beside .bak and replaces it only after it is complete, so a
            // crash cannot leave .bak truncated. An unreadable .bak stays put.
            int bakN = tripCount(bak);
            if (bakN < 0) {
                Log.w(TAG, "leaving unreadable trips.db.bak in place");
            } else if (shared.isFile() && shared.length() > 0 && sharedN >= bakN && sharedN > 0) {
                File bakTmp = new File(bak.getPath() + ".tmp");
                copy(shared, bakTmp);
                if (bak.exists() && !bak.delete()) {
                    bakTmp.delete();
                    throw new IOException("could not rotate " + bak);
                }
                if (!bakTmp.renameTo(bak)) throw new IOException("bak rotate failed");
            }
            byte[] snapshot;
            try (FileInputStream in = new FileInputStream(local)) {
                snapshot = snapshot(db, in);
            }
            writeAtomic(shared, snapshot);
        } catch (IOException e) {
            Log.w(TAG, "trips.db backup failed", e);
        }
    }

    /** Pull every trip from {@code other} into the open database. Missing or identical files are skipped. */
    private static void absorb(Context context, SQLiteDatabase db, File other) throws IOException {
        if (other == null || !other.isFile() || other.length() == 0) return;
        if (sameFile(databasePath(db), other)) return;
        if (mergeHistory(db, other)) return;

        // Older copies can have fewer summary columns. Apply the same
        // migrations as the recorder without modifying the shared archive.
        File temp = File.createTempFile("trip-import", ".db", context.getCacheDir());
        try {
            copy(other, temp);
            try (TripStore legacy = new TripStore(context, temp.getAbsolutePath())) {
                if (!checkpoint(legacy.getWritableDatabase())) throw new IOException("migration checkpoint failed");
            }
            if (!mergeHistory(db, temp)) throw new IOException("incompatible trip history");
        } finally {
            SQLiteDatabase.deleteDatabase(temp);
        }
    }

    private static boolean mergeHistory(SQLiteDatabase db, File other) {
        String path = other.getAbsolutePath().replace("'", "''");
        db.execSQL("ATTACH DATABASE '" + path + "' AS src");
        try {
            if (!hasTable(db, "src", "trips")
                    || columns(db, "main", "trips") != columns(db, "src", "trips")) return false;
            db.beginTransaction();
            try {
                // Keep both verification reads out of optimized backups.
                TripStore.Checkpoint local = BuildConfig.DEBUG ? TripStore.Checkpoint.read(db) : null;
                db.execSQL("INSERT OR IGNORE INTO trips SELECT * FROM src.trips");
                // Merge history only. An older open trip may already have been
                // discarded, with no summary and no remaining checkpoint.
                db.execSQL("INSERT INTO trip_points (start_ms, t, lat, lon, alt, kmh, kw, fuel_mode, fuel_rate, ice, km) "
                        + "SELECT start_ms, t, lat, lon, alt, kmh, kw, fuel_mode, fuel_rate, ice, km FROM src.trip_points p "
                        + "WHERE p.start_ms IN (SELECT start_ms FROM main.trips WHERE detail_kept=1 OR route IS NULL) "
                        + "AND NOT EXISTS (SELECT 1 FROM trip_points d WHERE d.start_ms = p.start_ms AND d.t = p.t)");
                TripStore.pruneDetails(db);
                // days is a rollup of trips, keyed by day. INSERT OR IGNORE kept the
                // local day and dropped a richer shared total for that same day, then
                // the backup wrote the smaller rollup back. Rebuild from the merged
                // trips so a day that exists on both sides keeps every trip's totals.
                rebuildDays(db);
                if (hasTable(db, "src", "trip_stops")
                        && columns(db, "main", "trip_stops") == columns(db, "src", "trip_stops")) {
                    db.execSQL("INSERT INTO trip_stops (start_ms, t, kind, lat, lon, level_before, level_after, amount) "
                            + "SELECT start_ms, t, kind, lat, lon, level_before, level_after, amount FROM src.trip_stops s "
                            + "WHERE NOT EXISTS (SELECT 1 FROM trip_stops d "
                            + "WHERE d.start_ms = s.start_ms AND d.t = s.t AND d.kind = s.kind)");
                }
                if (hasTable(db, "src", "trip_settings") && hasTable(db, "main", "trip_settings")
                        && columns(db, "main", "trip_settings") == columns(db, "src", "trip_settings")) {
                    db.execSQL("INSERT INTO trip_settings SELECT * FROM src.trip_settings s "
                            + "WHERE s.start_ms IN (SELECT start_ms FROM main.trips) "
                            + "AND NOT EXISTS (SELECT 1 FROM trip_settings d WHERE d.start_ms = s.start_ms AND d.t = s.t)");
                }
                if (hasTable(db, "src", "trip_classes") && hasTable(db, "main", "trip_classes")
                        && columns(db, "main", "trip_classes") == columns(db, "src", "trip_classes")) {
                    db.execSQL("INSERT OR IGNORE INTO trip_classes SELECT * FROM src.trip_classes");
                }
                if (hasTable(db, "src", "trip_video") && hasTable(db, "main", "trip_video")
                        && columns(db, "main", "trip_video") == columns(db, "src", "trip_video")) {
                    db.execSQL("INSERT OR IGNORE INTO trip_video SELECT * FROM src.trip_video");
                }
                if (hasTable(db, "src", "range_cycles")
                        && columns(db, "main", "range_cycles") == columns(db, "src", "range_cycles")) {
                    db.execSQL("INSERT OR IGNORE INTO range_cycles SELECT * FROM src.range_cycles");
                }
                if (hasTable(db, "src", "range_samples")
                        && columns(db, "main", "range_samples") == columns(db, "src", "range_samples")) {
                    db.execSQL("INSERT INTO range_samples (cycle_id, t, soc, ev_km, km, oem, hist) "
                            + "SELECT cycle_id, t, soc, ev_km, km, oem, hist FROM src.range_samples p "
                            + "WHERE p.cycle_id IN (SELECT id FROM main.range_cycles) "
                            + "AND NOT EXISTS (SELECT 1 FROM range_samples d "
                            + "WHERE d.cycle_id = p.cycle_id AND d.t = p.t)");
                }
                TripStore.pruneCycles(db, RangeLedger.KEEP_CYCLES);
                if (local != null && !local.unchanged(TripStore.Checkpoint.read(db))) {
                    throw new AssertionError("history changed the local checkpoint");
                }
                db.setTransactionSuccessful();
                return true;
            } finally {
                db.endTransaction();
            }
        } finally {
            try {
                db.execSQL("DETACH DATABASE src");
            } catch (RuntimeException ignored) {}
        }
    }

    private static String databasePath(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("PRAGMA database_list", null)) {
            while (c.moveToNext()) {
                if ("main".equals(c.getString(1))) return c.getString(2);
            }
        }
        return null;
    }

    private static boolean sameFile(String open, File other) {
        if (open == null || open.isEmpty()) return false;
        try {
            return new File(open).getCanonicalPath().equals(other.getCanonicalPath());
        } catch (IOException e) {
            return new File(open).getAbsolutePath().equals(other.getAbsolutePath());
        }
    }

    private static boolean hasTable(SQLiteDatabase db, String schema, String table) {
        try (Cursor c = db.rawQuery(
                "SELECT 1 FROM " + schema + ".sqlite_master WHERE type='table' AND name=?",
                new String[]{table})) {
            return c.moveToFirst();
        }
    }

    private static int columns(SQLiteDatabase db, String schema, String table) {
        try (Cursor c = db.rawQuery("PRAGMA " + schema + ".table_info(" + table + ")", null)) {
            int n = 0;
            while (c.moveToNext()) n++;
            return n;
        }
    }

    private static int queryTrips(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("SELECT count(*) FROM trips", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    /**
     * Trips in a closed file. Missing or empty files count as 0.
     *
     * @return -1 when the file exists but cannot be read. Callers must not treat
     *         that as an empty database: a failed open used to pass the shrink
     *         check and replace the only copy.
     */
    private static int tripCount(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return 0;
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY);
            return queryTrips(db);
        } catch (RuntimeException e) {
            Log.w(TAG, "trip count failed for " + f, e);
            return -1;
        } finally {
            if (db != null) db.close();
        }
    }

    /** Replace {@code days} with a rollup of the merged {@code trips} table. */
    private static void rebuildDays(SQLiteDatabase db) {
        if (!hasTable(db, "main", "days") || columns(db, "main", "days") != 8) {
            Log.w(TAG, "skip day rebuild, days schema differs");
            return;
        }
        db.execSQL("DELETE FROM days");
        db.execSQL("INSERT INTO days (day, trips, km, drive_ms, fuel_l, kwh_out, kwh_in, ev_km) "
                + "SELECT day, COUNT(*), "
                + "COALESCE(SUM(km), 0), COALESCE(SUM(drive_ms), 0), COALESCE(SUM(fuel_l), 0), "
                + "COALESCE(SUM(kwh_out), 0), COALESCE(SUM(kwh_in), 0), COALESCE(SUM(ev_km), 0) "
                + "FROM trips WHERE day IS NOT NULL AND day != '' GROUP BY day");
    }

    /** @return false when the WAL could not be folded into the main file. */
    static boolean checkpoint(SQLiteDatabase db) {
        try (Cursor c = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null)) {
            if (!c.moveToNext() || c.isNull(0)) {
                Log.w(TAG, "no wal checkpoint result");
                return false;
            }
            if (c.getInt(0) != 0) {
                Log.w(TAG, "wal checkpoint busy");
                return false;
            }
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "wal checkpoint failed", e);
            return false;
        }
    }

    private static void replaceWith(File local, File seed) throws IOException {
        File parent = local.getParentFile();
        if (parent != null) parent.mkdirs();
        new File(local.getPath() + "-wal").delete();
        new File(local.getPath() + "-shm").delete();
        File tmp = new File(local.getPath() + ".restore");
        copy(seed, tmp);
        if (local.exists() && !local.delete()) {
            throw new IOException("could not replace " + local);
        }
        if (!tmp.renameTo(local)) throw new IOException("rename failed");
    }

    private static void writeAtomic(File target, byte[] data) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("cannot create " + parent);
        }
        File tmp = new File(target.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!tmp.renameTo(target)) throw new IOException("rename to " + target + " failed");
    }

    private static byte[] readAll(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            return readAll(in);
        }
    }

    static byte[] snapshot(SQLiteDatabase db, FileInputStream in) throws IOException {
        // Hold SQLite's writer lock only while reading the private file.
        // Rotation and syncing to shared storage run outside the transaction.
        db.beginTransaction();
        try {
            byte[] bytes = readAll(in);
            db.setTransactionSuccessful();
            return bytes;
        } finally {
            db.endTransaction();
        }
    }

    private static byte[] readAll(FileInputStream in) throws IOException {
        byte[] buf = new byte[(int) in.getChannel().size()];
        int at = 0;
        while (at < buf.length) {
            int n = in.read(buf, at, buf.length - at);
            if (n < 0) throw new IOException("short read");
            at += n;
        }
        return buf;
    }

    private static void copy(File from, File to) throws IOException {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[64 * 1024];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            ((FileOutputStream) out).getFD().sync();
        }
    }
}
