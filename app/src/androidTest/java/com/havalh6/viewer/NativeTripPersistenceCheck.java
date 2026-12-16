package com.havalh6.viewer;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteCursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.location.Location;
import android.os.Bundle;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** The preview's cache holds both sides of each restore. No storage grant or activity required. */
final class NativeTripPersistenceCheck extends ContextWrapper implements TripEngine.Listener {
    private final File root, local, backups, shared;
    private boolean granted = true;
    private TripPoint observed;
    private TripStore store;

    private NativeTripPersistenceCheck(Context context) throws IOException {
        super(context);
        root = Files.createTempDirectory(context.getCacheDir().toPath(), "trips").toFile();
        local = getDatabasePath("trips.db");
        backups = new File(root, "shared");
        shared = new File(backups, "trips.db");
        check(backups.mkdir(), "backup directory");
    }

    @Override public File getDatabasePath(String name) { return new File(root, name); }
    @Override public File getFilesDir() { return root; }
    @Override public int checkSelfPermission(String permission) {
        return granted ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
    }

    private TripStore open(File file) { return new TripStore(this, file.getAbsolutePath()); }
    private void restore() { PersistBackup.restoreIfFresh(this, backups); }
    private void backup(SQLiteDatabase db) { PersistBackup.backupTrips(this, db, backups); }

    @Override public void onTripOpened(long id) {}
    @Override public void onPoint(long id, TripPoint point) { observed = point; }
    @Override public void onStop(long id, TripStop stop) {}
    @Override public void onSetting(long id, TripSetting setting) {}
    @Override public void onTripClosed(TripSummary summary) { store.insertTrip(summary); }
    @Override public void onTripDiscarded(long id) {
        store.discardTrip(id);
    }

    private interface Scenario { void run(NativeTripPersistenceCheck test) throws Exception; }

    static void verify(Context context, Bundle report) throws Exception {
        run(context, report, "FirstTripSurvives", NativeTripPersistenceCheck::firstTrip);
        run(context, report, "DiscardStaysClosed", NativeTripPersistenceCheck::discard);
        run(context, report, "CloseRollback", test -> NativeTripRecoveryCheck.verify(test));
        run(context, report, "CheckpointStaysLocal", NativeTripPersistenceCheck::checkpointStaysLocal);
        run(context, report, "PrunedDetailStaysAbsent", test -> test.retention(false));
        run(context, report, "RangeBound", test -> test.retention(true));
        run(context, report, "NoLostPoint", NativeTripPersistenceCheck::failedInsert);
        run(context, report, "EmptyKeepsBackup", test -> test.checkpointFailure(false));
        run(context, report, "ExceptionKeepsBackup", test -> test.checkpointFailure(true));
        run(context, report, "ConsistentSnapshot", NativeTripPersistenceCheck::concurrentMap);
        run(context, report, "ShortSnapshot", NativeTripPersistenceCheck::shortSnapshot);
        run(context, report, "NoNegativeAge", test -> test.fix(0, -60000, false));
        run(context, report, "CallbackKeepsAge", test -> test.fix(5001, 0, false));
        run(context, report, "FreshFix", test -> test.fix(4000, 1000, true));
        run(context, report, "ExpiredInQueue", test -> test.fix(4000, 1001, false));
        run(context, report, "PreviousAlone", NativeTripPersistenceCheck::previousAlone);
        run(context, report, "OlderCheckpoint", NativeTripPersistenceCheck::olderCheckpoint);
        run(context, report, "LegacyPair", test -> test.legacyPair(true));
        run(context, report, "LegacyPrevious", test -> test.legacyPair(false));
        run(context, report, "LateClosure", NativeTripPersistenceCheck::lateClosure);
        run(context, report, "RetryClosure", NativeTripPersistenceCheck::retryClosure);
        run(context, report, "MixedHistory", NativeTripPersistenceCheck::mixedHistory);
        run(context, report, "BatchRetries", NativeTripPersistenceCheck::batchRetries);
        run(context, report, "PointLimits", NativeTripPersistenceCheck::pointLimits);
        run(context, report, "ImageLimits", test -> imageLimits());
        run(context, report, "MediaThumbnails", test -> mediaThumbnails());
        run(context, report, "ExportFiles", NativeTripPersistenceCheck::exportFiles);
        run(context, report, "SelectedExport", NativeTripPersistenceCheck::selectedExport);
        run(context, report, "LegacyBlock", test -> legacyBlock());
        for (String name : report.keySet()) check("PASS".equals(report.getString(name)), name);
    }

    private static void run(Context context, Bundle report, String name, Scenario scenario) throws IOException {
        NativeTripPersistenceCheck test = new NativeTripPersistenceCheck(context);
        try {
            scenario.run(test);
            report.putString(name, "PASS");
        } catch (Exception | AssertionError error) {
            report.putString(name, error.toString() + " at " + error.getStackTrace()[0]);
        } finally {
            if (test.store != null) test.store.close();
            remove(test.root);
        }
    }

    private static void remove(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) remove(child);
        check(file.delete(), "fixture cleanup");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static long count(SQLiteDatabase db, String from) {
        return DatabaseUtils.longForQuery(db, "SELECT count(*) FROM " + from, null);
    }

    private static void closeTrip(TripStore trips, long id) {
        TripState state = new TripState();
        state.startMs = id;
        trips.getWritableDatabase().execSQL("INSERT INTO trip_points(start_ms,t,lat,lon) VALUES(?,?,1,2)",
                new Object[]{id, id + 1});
        trips.insertTrip(new TripSummary(state, id + 2, 1));
    }

    private TripEngine record() {
        store = open(local);
        TripEngine engine = new TripEngine(this);
        engine.onSignal(TripEngine.KEY_READY, "1", 100000);
        engine.tick(101000);
        store.appendPoints(100000, Arrays.asList(observed));
        store.saveCheckpoint(engine.checkpoint(), 101000);
        return engine;
    }

    private void reopen(boolean active) {
        store = open(local);
        TripEngine engine = new TripEngine(this);
        engine.restore(store.loadCheckpoint(), 110000);
        check(engine.isOpen() == active, "unexpected recovered checkpoint, open=" + engine.isOpen());
        engine.onSignal(TripEngine.KEY_READY, "1", 111000);
        check(engine.live(111000).startMs == (active ? 100000 : 111000), "wrong trip after READY");
        check(count(store.getReadableDatabase(), "trip_points WHERE start_ms=100000") == (active ? 1 : 0),
                "wrong point count after restart");
    }

    private void firstTrip() {
        try (TripStore history = open(shared)) { closeTrip(history, 1000); }
        granted = false;
        restore();
        record();
        store.close();
        granted = true;
        restore();
        check(PersistBackup.armed(this), "restore failed");
        reopen(true);
        check(count(store.getReadableDatabase(), "trips WHERE start_ms=1000") == 1, "history not restored");
    }

    private void discard() {
        restore();
        TripEngine engine = record();
        backup(store.getWritableDatabase());
        check(shared.length() > 0, "no initial copy");
        engine.onSignal(TripEngine.KEY_READY, "0", 107000);
        engine.finishNow(108000);
        check(!engine.isOpen() && store.loadCheckpoint() == null, "discard failed");
        backup(store.getWritableDatabase());
        store.close();
        restore();
        reopen(false);
    }

    private void checkpointStaysLocal() {
        String localState = record().checkpoint();
        store.close();
        // The same trip can have different data and a later clock in both archives.
        for (File file : new File[]{shared, new File(backups, "trips.db.bak")}) {
            try (TripStore archive = open(file)) {
                closeTrip(archive, file == shared ? 1 : 2);
                archive.saveCheckpoint("open=1\nstartMs=100000\nlastT=120000\n", 120000);
            }
        }
        restore();
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        check(PersistBackup.armed(this) && count(db, "trips") == 2, "merge did not run");
        check(count(db, "open_trip WHERE updated_ms=101000") == 1
                && localState.equals(DatabaseUtils.stringForQuery(db, "SELECT state FROM open_trip", null)),
                "archive replaced the local checkpoint");
    }

    private static void legacyBlock() throws IOException {
        // A four-byte literal block at a nonzero offset, as in the LevelDB reader.
        byte[] block = {0, 4, 12, 't', 'e', 's', 't'};
        check(Arrays.equals(new byte[]{'t', 'e', 's', 't'}, LegacyLevelDb.decodeSnappy(block, 1, 6, 4)),
                "legacy bytes");
        byte[] copy = {6, 4, 'a', 'b', 1, 2};
        check(Arrays.equals(new byte[]{'a','b','a','b','a','b'}, LegacyLevelDb.decodeSnappy(copy, 0, 6, 6)),
                "overlapping legacy copy");
    }

    private void selectedExport() throws Exception {
        store = open(local);
        for (long id : new long[]{10, 20, 30}) closeTrip(store, id);
        java.util.Set<Long> ids = new java.util.LinkedHashSet<>(Arrays.asList(30L, 40L, 10L));
        java.io.StringWriter json = new java.io.StringWriter() {
            @Override public void write(String text) {
                if (getBuffer().length() == 0) closeTrip(store, 40);
                super.write(text);
            }
        };
        java.io.StringWriter csv = new java.io.StringWriter();
        TripStore.ExportCount count = store.exportTrips(json, csv, 100, ids);
        check(count(store.getReadableDatabase(), "trips WHERE start_ms = 40") == 1, "concurrent closure missing");
        org.json.JSONObject root = new org.json.JSONObject(json.toString());
        org.json.JSONArray trips = root.getJSONArray("trips");
        check(count.trips == 2 && count.points == 2 && trips.length() == 2, "selection changed while writing");
        check(trips.getJSONObject(0).getLong("startMs") == 10
                && trips.getJSONObject(1).getLong("startMs") == 30, "selection order");
        for (int i = 0; i < trips.length(); i++) {
            org.json.JSONObject trip = trips.getJSONObject(i);
            org.json.JSONArray points = trip.getJSONArray("points");
            check(points.length() == 1 && points.getJSONArray(0).getLong(0) == trip.getLong("startMs") + 1,
                    "selection sample");
        }
        check("selection".equals(root.getString("scope")) && !root.has("totals") && !root.has("days")
                && csv.toString().split("\n").length == 3, "selection scope");

        ids.remove(40L);
        for (long id = 100; id < 140; id++) ids.add(id);
        java.io.StringWriter large = new java.io.StringWriter(), rows = new java.io.StringWriter();
        store.exportTrips(large, rows, 100, ids);
        check(json.toString().equals(large.toString()) && csv.toString().equals(rows.toString()), "large selection");
        ids.clear();
        count = store.exportTrips(new java.io.StringWriter(), new java.io.StringWriter(), 100, ids);
        check(count.trips == 0 && count.points == 0, "empty selection");
    }

    private void exportFiles() throws IOException {
        for (int n = 0; n < 3; n++) {
            try (TripExport.Publication files = new TripExport.Publication(backups, 1000)) {
                Files.write(files.jsonTmp.toPath(), new byte[]{1});
                Files.write(files.csvTmp.toPath(), new byte[]{2});
                if (n < 2) {
                    files.publish();
                    check(files.zip.length() > 0, "empty archive");
                } else {
                    Files.write(files.zip.toPath(), new byte[]{3});
                    try {
                        files.publish();
                        throw new AssertionError("overwrote an existing export");
                    } catch (IOException expected) {
                        check(!files.json.exists() && !files.csv.exists(), "partial publication");
                        check(Arrays.equals(Files.readAllBytes(files.zip.toPath()), new byte[]{3}), "occupied ZIP");
                    }
                }
            }
        }
        check(backups.list().length == 7, "lost an earlier export or left temporary files");
    }

    private static void mediaThumbnails() {
        int[][] cases = {{120, 90, 0}, {95, 95, 0}, {96, 96, 1}, {121, 68, 1}};
        for (int[] size : cases) {
            android.graphics.Bitmap art = android.graphics.Bitmap.createBitmap(size[0], size[1], android.graphics.Bitmap.Config.ARGB_8888);
            check(MediaTrack.usableArt(art) == (size[2] == 1 ? art : null), "thumbnail dimensions");
            art.recycle();
            check(MediaTrack.usableArt(art) == null, "recycled thumbnail");
        }
    }

    private static void imageLimits() {
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(17, 11, android.graphics.Bitmap.Config.ARGB_8888);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out), "PNG fixture");
        image.recycle();
        byte[] bytes = out.toByteArray();
        check(NetworkInput.image(bytes, 186) == null, "one pixel over");
        android.graphics.Bitmap accepted = NetworkInput.image(bytes, 187);
        check(accepted != null && accepted.getWidth() == 17 && accepted.getHeight() == 11, "exact image limit");
        accepted.recycle();
        check(NetworkInput.image(new byte[]{1,2}, 187) == null, "invalid image");
    }

    private void pointLimits() throws Exception {
        store = open(local);
        List<TripPoint> points = new ArrayList<>();
        for (int i = 1; i <= 600; i++) {
            points.add(new TripPoint(i, i / 1000.0, 2, 3, 0, 0, 0, 0, 0, 0));
        }
        check(store.appendPoints(1, points), "sample setup");
        TripState state = new TripState();
        state.startMs = 1;
        store.insertTrip(new TripSummary(state, 600, 1));
        String route = DatabaseUtils.stringForQuery(store.getReadableDatabase(), "SELECT route FROM trips", null);
        check(new org.json.JSONArray(route).length() == 300, "compact route exceeded cap");
        points = new ArrayList<>(points.subList(598, 600));
        for (int i = 601; i <= 609; i++) points.add(new TripPoint(i, 0, 0, 0, 0, 0, 0, 0, 0, 0));
        for (int cap : new int[]{1, 2, 7, 300, 599, 600, 604, 800}) {
            double[][] fixes = store.fixes(1, cap);
            int count = Math.min(cap, 600);
            check(fixes[0].length == count && fixes[0][count - 1] == 0.6, "GPS cap");
            for (boolean live : new boolean[]{false, true}) {
                String json = live ? store.livePointsJson(1, 0, cap, points) : store.tripJson(1, cap);
                org.json.JSONArray rows = new org.json.JSONObject(json).getJSONArray("points");
                int end = live ? 609 : 600;
                check(rows.length() == Math.min(cap, end), "sample count");
                if (cap > 1) check(rows.getJSONArray(0).getLong(0) == 1, "missing first");
                long last = 0;
                for (int i = 0; i < rows.length(); i++) {
                    long t = rows.getJSONArray(i).getLong(0);
                    check(t > last, "duplicate or reordered point");
                    last = t;
                }
                check(last == end, "missing last");
            }
        }
    }

    private void previousAlone() {
        record();
        store.close();
        check(local.renameTo(new File(backups, "trips.db.bak")), "move to previous generation");
        restore();
        check(PersistBackup.armed(this), "restore previous");
        reopen(true);
    }

    private void olderCheckpoint() {
        // The older file is richer, but its active trip has since been discarded.
        try (TripStore primary = open(shared)) { closeTrip(primary, 1); }
        try (TripStore older = open(new File(backups, "trips.db.bak"))) {
            closeTrip(older, 2);
            closeTrip(older, 3);
            TripState state = new TripState();
            state.open = true;
            state.startMs = 100000;
            older.saveCheckpoint(state.encode(), 101000);
            older.getWritableDatabase().execSQL("INSERT INTO trip_points(start_ms,t) VALUES(100000,101000)");
        }
        restore();
        reopen(false);
        check(count(store.getReadableDatabase(), "trips") == 3, "missing history from previous file");
    }

    private void lateClosure() {
        record();
        closeTrip(store, 1000);
        TripState saved = store.loadCheckpoint();
        check(saved != null && saved.startMs == 100000, "old close removed the new checkpoint");
        check(count(store.getReadableDatabase(), "trips") == 1, "missing close");
    }

    private void retryClosure() {
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("CREATE TRIGGER refuse BEFORE INSERT ON trip_points BEGIN SELECT RAISE(ABORT,'test'); END");
        TripState state = new TripState();
        state.startMs = 1;
        List<TripPoint> buffer = new ArrayList<>();
        buffer.add(new TripPoint(2, 1, 2, 3, 0, 0, 0, 0, 0, 0));
        List<Runnable> retries = new ArrayList<>();
        int[] saved = {0};
        TripRecorder.closeBatch(store, new TripSummary(state, 3, 1), buffer, retries::add, () -> saved[0]++);
        check(buffer.isEmpty() && retries.size() == 1 && count(db, "trip_points") == 0, "lost retry");
        db.execSQL("DROP TRIGGER refuse");
        state.open = true;
        state.startMs = 4;
        store.saveCheckpoint(state.encode(), 5);
        buffer.add(new TripPoint(5, 1, 2, 3, 0, 0, 0, 0, 0, 0));
        db.execSQL("CREATE TRIGGER refuse BEFORE INSERT ON trips BEGIN SELECT RAISE(ABORT,'test'); END");
        retries.remove(0).run();
        check(count(db, "trip_points") == 1 && count(db, "trips") == 0 && saved[0] == 0
                && retries.size() == 1, "failed summary was acknowledged");
        db.execSQL("DROP TRIGGER refuse");
        retries.remove(0).run();
        TripState next = store.loadCheckpoint();
        check(count(db, "trip_points") == 1 && count(db, "trips WHERE start_ms=1") == 1
                && retries.isEmpty() && saved[0] == 1 && buffer.size() == 1 && buffer.get(0).t == 5
                && next != null && next.startMs == 4, "wrong checkpoint or duplicated batch");
    }

    // Version 4 added the compact route and stops, 5 range history, 6 settings,
    // 7 the city and road split, 8 trip video. Keep the real constraints on the v3 columns.
    private static void makeVersionThree(TripStore trips) {
        SQLiteDatabase db = trips.getWritableDatabase();
        String sql = DatabaseUtils.stringForQuery(db,
                "SELECT sql FROM sqlite_master WHERE name='trips'", null);
        db.execSQL("ALTER TABLE trips RENAME TO newer");
        db.execSQL(sql.substring(0, sql.indexOf(",route TEXT")) + ")");
        try (android.database.Cursor c = db.rawQuery("SELECT * FROM trips LIMIT 0", null)) {
            db.execSQL("INSERT INTO trips SELECT " + String.join(",", c.getColumnNames()) + " FROM newer");
        }
        for (String name : new String[]{"newer", "trip_stops", "range_cycles", "range_samples", "trip_settings", "trip_classes", "trip_video"}) {
            db.execSQL("DROP TABLE " + name);
        }
        db.setVersion(3);
    }

    private void legacyPair(boolean bothOld) throws IOException {
        File previous = new File(backups, "trips.db.bak");
        try (TripStore primary = open(shared); TripStore older = open(previous)) {
            closeTrip(primary, 1);
            closeTrip(older, 2);
            if (bothOld) makeVersionThree(primary);
            else closeTrip(older, 3);
            makeVersionThree(older);
        }
        byte[] current = Files.readAllBytes(shared.toPath()), old = Files.readAllBytes(previous.toPath());
        restore();
        check(PersistBackup.armed(this), "restore not armed");
        store = open(local);
        SQLiteDatabase db = store.getReadableDatabase();
        int expected = bothOld ? 2 : 3;
        check(count(db, "trips") == expected && count(db, "trip_points") == expected, "lost legacy history");
        check(Arrays.equals(current, Files.readAllBytes(shared.toPath()))
                && Arrays.equals(old, Files.readAllBytes(previous.toPath())), "rewrote an archive");
    }

    private static void cycle(TripStore trips, int id) {
        SQLiteDatabase db = trips.getWritableDatabase();
        db.execSQL("INSERT INTO range_cycles(id) VALUES(?)", new Object[]{id});
        db.execSQL("INSERT INTO range_samples(cycle_id,t) VALUES(?,?)", new Object[]{id, id});
        trips.pruneCycles(RangeLedger.KEEP_CYCLES);
    }

    private void retention(boolean range) {
        restore();
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        int limit = range ? 40 : 30;
        for (int i = 1; i <= limit; i++) {
            if (range) cycle(store, i);
            else closeTrip(store, i);
        }
        backup(db);
        check(shared.isFile(), "missing archive");
        if (range) cycle(store, 41);
        else closeTrip(store, 31);
        verifyLimit(db, range);
        backup(db);
        verifyLimit(db, range);
        try (TripStore copy = open(shared)) { verifyLimit(copy.getReadableDatabase(), range); }
    }

    private static void verifyLimit(SQLiteDatabase db, boolean range) {
        if (range) {
            check(count(db, "range_cycles") == 40 && count(db, "range_samples") == 40
                    && count(db, "range_samples WHERE cycle_id=1") == 0, "expired cycle or sample");
        } else {
            check(count(db, "trips") == 31 && count(db, "trips WHERE detail_kept=1") == 30
                    && count(db, "trip_points") == 30 && count(db, "trip_points WHERE start_ms=1") == 0,
                    "pruned detail returned");
        }
    }

    private void mixedHistory() {
        Random r = new Random(0x54726970);
        restore();
        store = open(local);
        // Legacy points still needed to build a missing route must survive every merge.
        closeTrip(store, 1);
        store.getWritableDatabase().execSQL("UPDATE trips SET route=NULL");
        int trips = 1, cycles = 0;
        for (int step = 0; step < 160; step++) {
            switch (r.nextInt(8)) {
                case 0:
                    store.close();
                    restore();
                    store = open(local);
                    break;
                case 1:
                    backup(store.getWritableDatabase());
                    try (TripStore copy = open(shared)) {
                        verifyHistory(copy.getReadableDatabase(), trips, cycles, step);
                    }
                    break;
                case 2: case 3: case 4: cycle(store, ++cycles); break;
                default: closeTrip(store, ++trips);
            }
            verifyHistory(store.getReadableDatabase(), trips, cycles, step);
        }
        check(trips > 30 && cycles > 40 && new File(backups, "trips.db.bak").isFile(), "history bounds");
    }

    private static void verifyHistory(SQLiteDatabase db, int trips, int cycles, int step) {
        int kept = Math.min(trips, 31);
        check(count(db, "trips") == trips && DatabaseUtils.longForQuery(db,
                "SELECT SUM(trips) FROM days", null) == trips, "lost summary at " + step);
        check(count(db, "trip_points") == kept && count(db, "trips WHERE detail_kept=1") == kept
                && count(db, "trip_points WHERE start_ms=1") == 1
                && count(db, "trip_points WHERE start_ms>1 AND start_ms<=" + (trips - 30)) == 0,
                "wrong detail at " + step);
        check(count(db, "range_cycles") == Math.min(cycles, 40)
                && count(db, "range_samples") == Math.min(cycles, 40)
                && count(db, "range_samples WHERE cycle_id<=" + (cycles - 40)) == 0
                && count(db, "range_samples WHERE cycle_id NOT IN (SELECT id FROM range_cycles)") == 0,
                "wrong retained cycles at " + step);
    }

    private void batchRetries() {
        Random r = new Random(0x425546);
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        List<TripPoint> pending = new ArrayList<>();
        int received = 0, committed = 0;
        for (int step = 0; step <= 200; step++) {
            if (step < 200 && (pending.isEmpty() || r.nextBoolean())) {
                pending.add(new TripPoint(++received, 1, 2, 3, 0, 0, 0, 0, 0, 0));
            } else {
                boolean fail = step < 200 && r.nextBoolean();
                if (fail) db.execSQL("CREATE TRIGGER refuse BEFORE INSERT ON trip_points WHEN NEW.t="
                        + pending.get(r.nextInt(pending.size())).t + " BEGIN SELECT RAISE(ABORT,'test'); END");
                check(TripRecorder.flushPoints(store, 1, pending) != fail, "flush result at " + step);
                if (fail) db.execSQL("DROP TRIGGER refuse");
                else committed = received;
            }
            check(count(db, "trip_points") == committed && pending.size() + committed == received
                    && DatabaseUtils.longForQuery(db, "SELECT COUNT(DISTINCT t) FROM trip_points", null) == committed,
                    "batch mismatch at " + step);
        }
    }

    private void failedInsert() {
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("CREATE TRIGGER fail_second BEFORE INSERT ON trip_points WHEN NEW.t=2 "
                + "BEGIN SELECT RAISE(ABORT,'forced failure'); END");
        List<TripPoint> pending = new ArrayList<>();
        for (int t = 1; t <= 2; t++) pending.add(new TripPoint(t, 1, 2, 3, 0, 0, 0, 0, 0, 0));
        TripRecorder.flushPoints(store, 1, pending);
        check(pending.size() == 2 && count(db, "trip_points") == 0, "partial commit, pending=" + pending.size());
        db.execSQL("DROP TRIGGER fail_second");
        TripRecorder.flushPoints(store, 1, pending);
        check(pending.isEmpty() && count(db, "trip_points") == 2, "retry failed");
    }

    private void checkpointFailure(boolean throwsError) throws IOException {
        restore();
        try (TripStore initial = open(local)) {
            closeTrip(initial, 1);
            backup(initial.getWritableDatabase());
            closeTrip(initial, 2);
        }
        byte[] before = Files.readAllBytes(shared.toPath());
        int[] calls = {0};
        SQLiteDatabase.CursorFactory factory = (db, driver, table, query) -> {
            if (query.toString().contains("wal_checkpoint") && ++calls[0] == 2) {
                return new SQLiteCursor(driver, table, query) {
                    @Override public int getCount() {
                        if (throwsError) throw new SQLiteException("forced checkpoint error");
                        return 0;
                    }
                };
            }
            return new SQLiteCursor(driver, table, query);
        };
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(local.getPath(), factory, SQLiteDatabase.OPEN_READWRITE)) {
            backup(db);
        }
        check(calls[0] == 2, "missed checkpoint");
        check(Arrays.equals(before, Files.readAllBytes(shared.toPath())), "overwrote previous backup");
        check(!new File(backups, "trips.db.bak").exists(), "rotated without a checkpoint");
    }

    private void shortSnapshot() throws IOException {
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        closeTrip(store, 1);
        try (FileInputStream in = new FileInputStream(local) {
            @Override public int read(byte[] bytes, int offset, int length) { return -1; }
        }) {
            try {
                PersistBackup.snapshot(db, in);
                throw new AssertionError("truncated database accepted");
            } catch (IOException expected) {
                check("short read".equals(expected.getMessage()), "unexpected snapshot error");
            }
        }
        check(!db.inTransaction(), "snapshot kept writer lock");
    }

    private void concurrentMap() throws Exception {
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        db.disableWriteAheadLogging();
        closeTrip(store, 1);
        store.setTripPlaces(1, "before", "before", "", "");
        check(PersistBackup.checkpoint(db) && PersistBackup.checkpoint(db), "checkpoint");
        byte[] before = Files.readAllBytes(local.toPath());
        CountDownLatch started = new CountDownLatch(1);
        FutureTask<Void> writer = new FutureTask<>(() -> {
            started.countDown();
            store.setTripPlaces(1, "after!", "after!", "", "");
            return null;
        });
        byte[] copy;
        try (FileInputStream in = new FileInputStream(local) {
            boolean first = true;
            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                if (!first) return super.read(bytes, offset, length);
                first = false;
                int n = super.read(bytes, offset, 100); // SQLite file header
                new Thread(writer, "test-map").start();
                try {
                    check(started.await(5, TimeUnit.SECONDS), "map writer failed to start");
                    writer.get(500, TimeUnit.MILLISECONDS);
                } catch (TimeoutException blocked) {
                    // A writer blocked by the snapshot must complete once it is released.
                } catch (Exception failure) {
                    throw new IOException(failure);
                }
                return n;
            }
        }) {
            copy = PersistBackup.snapshot(db, in);
        }
        writer.get(5, TimeUnit.SECONDS);
        byte[] after = Files.readAllBytes(local.toPath());
        check(!Arrays.equals(before, after), "no visible map write");
        check(Arrays.equals(before, copy) || Arrays.equals(after, copy), "mixed database revisions");
        check(Arrays.equals(before, copy), "map writer ran before the read completed");
    }

    private void fix(long delay, long offset, boolean expected) {
        TripEngine engine = new TripEngine(this);
        engine.onSignal(TripEngine.KEY_READY, "1", 100000 - delay);
        Location location = new Location("synthetic");
        location.setLatitude(1);
        location.setLongitude(2);
        location.setAccuracy(1);
        location.setElapsedRealtimeNanos((100000L - delay) * 1000000);
        TripRecorder.recordFix(engine, location, 100000, 100000000000L);
        engine.tick(100000 + offset);
        check(observed != null && observed.hasFix() == expected, "unexpected fix age");
    }
}
