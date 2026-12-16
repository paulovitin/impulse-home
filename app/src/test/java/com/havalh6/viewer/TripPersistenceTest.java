package com.havalh6.viewer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.location.Location;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The trip database and its shared copies, on Android's own SQLite. Synthetic data only. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class TripPersistenceTest implements TripEngine.Listener {
    private static final long TRIP = 100_000;

    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private Context context;
    private File local, backups, shared, previous;
    private boolean granted = true;
    private TripPoint observed;
    private TripStore store;

    @Before public void setUp() throws IOException {
        File root = tmp.newFolder("app");
        local = new File(root, "trips.db");
        backups = tmp.newFolder("shared");
        shared = new File(backups, "trips.db");
        previous = new File(backups, "trips.db.bak");
        context = new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getDatabasePath(String name) {
                return new File(name).isAbsolute() ? new File(name) : new File(root, name);
            }
            @Override public File getFilesDir() { return root; }
            @Override public File getCacheDir() { return root; }
            @Override public int checkSelfPermission(String permission) {
                return granted ? PackageManager.PERMISSION_GRANTED : PackageManager.PERMISSION_DENIED;
            }
        };
    }

    @After public void tearDown() {
        if (store != null) store.close();
    }

    @Override public void onTripOpened(long id) {}
    @Override public void onPoint(long id, TripPoint point) { observed = point; }
    @Override public void onStop(long id, TripStop stop) {}
    @Override public void onSetting(long id, TripSetting setting) {}
    @Override public void onTripClosed(TripSummary summary) { store.insertTrip(summary); }
    @Override public void onTripDiscarded(long id) { store.discardTrip(id); }

    private TripStore open(File file) { return new TripStore(context, file.getAbsolutePath()); }
    private void restore() { PersistBackup.restoreIfFresh(context, backups); }
    private void backup() { PersistBackup.backupTrips(context, store.getWritableDatabase(), backups); }

    private static long count(SQLiteDatabase db, String from) {
        return DatabaseUtils.longForQuery(db, "SELECT count(*) FROM " + from, null);
    }

    private static TripPoint point(long t) {
        return new TripPoint(t, 1, 2, 3, 0, 0, 0, 0, 0, 0);
    }

    private static TripState state(long id) {
        TripState state = new TripState();
        state.open = true;
        state.startMs = id;
        return state;
    }

    private static void closeTrip(TripStore trips, long id) {
        assertTrue(trips.appendPoints(id, Collections.singletonList(point(id + 1))));
        TripState state = state(id);
        state.city.km = 3;
        state.road.km = 7;
        trips.insertTrip(new TripSummary(state, id + 2, 10));
    }

    /** A drive started at TRIP, one sample and the checkpoint on disk. */
    private TripEngine record() {
        store = open(local);
        TripEngine engine = new TripEngine(this);
        engine.onSignal(TripEngine.KEY_READY, "1", TRIP);
        engine.tick(TRIP + 1_000);
        assertTrue(store.appendPoints(TRIP, Collections.singletonList(observed)));
        store.saveCheckpoint(engine.checkpoint(), TRIP + 1_000);
        return engine;
    }

    /** The next start of the app: is the drive still open? */
    private void reopen(boolean active) {
        store = open(local);
        TripEngine engine = new TripEngine(this);
        engine.restore(store.loadCheckpoint(), TRIP + 10_000);
        assertEquals(active, engine.isOpen());
        engine.onSignal(TripEngine.KEY_READY, "1", TRIP + 11_000);
        assertEquals(active ? TRIP : TRIP + 11_000, engine.live(TRIP + 11_000).startMs);
        assertEquals(active ? 1 : 0, count(store.getReadableDatabase(), "trip_points WHERE start_ms=" + TRIP));
    }

    // ── Samples and closing ────────────────────────────────────────────────

    @Test public void aRefusedBatchStaysInMemoryAndIsSavedByTheNextFlush() {
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("CREATE TRIGGER refuse BEFORE INSERT ON trip_points WHEN NEW.t=2 BEGIN SELECT RAISE(ABORT,'test'); END");
        List<TripPoint> pending = new ArrayList<>();
        for (int t = 1; t <= 2; t++) pending.add(point(t));
        assertFalse(TripRecorder.flushPoints(store, 1, pending));
        assertEquals(2, pending.size());
        assertEquals(0, count(db, "trip_points"));
        db.execSQL("DROP TRIGGER refuse");
        assertTrue(TripRecorder.flushPoints(store, 1, pending));
        assertTrue(pending.isEmpty());
        assertEquals(2, count(db, "trip_points"));
    }

    @Test public void aRefusedCloseIsRetriedWithoutTouchingTheNextTrip() {
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("CREATE TRIGGER refuse BEFORE INSERT ON trip_points BEGIN SELECT RAISE(ABORT,'test'); END");
        List<TripPoint> buffer = new ArrayList<>();
        buffer.add(point(2));
        List<Runnable> retries = new ArrayList<>();
        int[] saved = {0};
        TripRecorder.closeBatch(store, new TripSummary(state(1), 3, 1), buffer, retries::add, () -> saved[0]++);
        assertTrue("the live buffer is the next trip's", buffer.isEmpty());
        assertEquals(1, retries.size());
        db.execSQL("DROP TRIGGER refuse");

        store.saveCheckpoint(state(4).encode(), 5);
        buffer.add(point(5));
        db.execSQL("CREATE TRIGGER refuse BEFORE INSERT ON trips BEGIN SELECT RAISE(ABORT,'test'); END");
        retries.remove(0).run();
        assertEquals(1, count(db, "trip_points"));
        assertEquals(0, saved[0]);
        db.execSQL("DROP TRIGGER refuse");
        retries.remove(0).run();

        assertEquals("no sample twice", 1, count(db, "trip_points"));
        assertEquals(1, count(db, "trips WHERE start_ms=1"));
        assertEquals(1, saved[0]);
        assertTrue(retries.isEmpty());
        assertEquals(1, buffer.size());
        assertEquals(4, store.loadCheckpoint().startMs);
    }

    @Test public void closingIsAllOrNothingAndCountsOnce() {
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        store.saveCheckpoint(state(1_000).encode(), 2_000);
        store.appendPoints(1_000, Collections.singletonList(point(2_000)));
        TripState closing = state(1_000);
        closing.city.km = 4;
        TripSummary summary = new TripSummary(closing, 3_000, 10);

        db.beginTransaction();
        try {
            store.insertTrip(summary);
        } finally {
            db.endTransaction();  // power lost just before the commit
        }
        for (String table : new String[]{"trips", "days", "trip_classes"}) assertEquals(table, 0, count(db, table));
        assertEquals(1, count(db, "trip_points"));
        assertEquals(1_000, store.loadCheckpoint().startMs);

        store.insertTrip(summary);
        String route = DatabaseUtils.stringForQuery(db, "SELECT route FROM trips", null);
        assertTrue(route, route.startsWith("[[1,2,"));
        assertEquals(0, count(db, "open_trip"));

        db.execSQL("DELETE FROM trip_points");
        store.insertTrip(new TripSummary(state(1_000), 4_000, 20));
        assertEquals(1, count(db, "days WHERE trips=1 AND km=10"));
        assertEquals(1, count(db, "trip_classes WHERE city_km=4"));
        assertEquals(route, DatabaseUtils.stringForQuery(db, "SELECT route FROM trips", null));
    }

    @Test public void theCompactRouteKeepsItsCapAndBothEnds() throws Exception {
        store = open(local);
        List<TripPoint> points = new ArrayList<>();
        for (int t = 1; t <= 700; t++) {
            // Every seventh sample but the last has no GPS fix: 601 fixes for 300 places.
            double lat = t % 7 == 0 && t != 700 ? Double.NaN : t / 1000.0;
            points.add(new TripPoint(t, lat, 2, 3, 40, 0, 0, 0, 0, 0));
        }
        assertTrue(store.appendPoints(1, points));
        store.insertTrip(new TripSummary(state(1), 701, 10));
        org.json.JSONArray route = new org.json.JSONArray(DatabaseUtils.stringForQuery(
                store.getReadableDatabase(), "SELECT route FROM trips", null));
        assertEquals(TripStore.ROUTE_POINTS, route.length());
        assertEquals(1, route.getJSONArray(0).getLong(7));
        assertEquals(700, route.getJSONArray(route.length() - 1).getLong(7));
        long last = 0;
        for (int i = 0; i < route.length(); i++) {
            org.json.JSONArray p = route.getJSONArray(i);
            assertTrue("in order, once each", p.getLong(7) > last);
            assertTrue("a fix, never a gap", p.getLong(7) % 7 != 0 || p.getLong(7) == 700);
            assertEquals(9, p.length());
            last = p.getLong(7);
        }
    }

    @Test public void aTripCountedByAnOlderBuildIsNotReopened() {
        store = open(local);
        closeTrip(store, 1_000);
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("UPDATE trips SET route=NULL");
        store.saveCheckpoint(state(1_000).encode(), 2_000);
        assertNull(store.loadCheckpoint());
        assertEquals(0, count(db, "open_trip"));
        assertEquals("route rebuilt", 1, count(db, "trips WHERE route LIKE '[[1,2,%'"));
    }

    // ── Restore and backup ─────────────────────────────────────────────────

    @Test public void aFirstTripSurvivesTheLateRestoreOfOlderHistory() {
        try (TripStore history = open(shared)) { closeTrip(history, 1_000); }
        granted = false;
        restore();
        record();
        store.close();
        granted = true;
        restore();
        assertTrue(PersistBackup.armed(context));
        reopen(true);
        assertEquals(1, count(store.getReadableDatabase(), "trips WHERE start_ms=1000"));
    }

    @Test public void aDiscardedTripDoesNotComeBackFromTheBackup() {
        restore();
        TripEngine engine = record();
        backup();
        assertTrue(shared.length() > 0);
        engine.onSignal(TripEngine.KEY_READY, "0", TRIP + 7_000);
        engine.finishNow(TRIP + 8_000);
        assertNull(store.loadCheckpoint());
        backup();
        store.close();
        reopen(false);
    }

    @Test public void anOlderCopyBringsItsHistoryButNotItsOpenTrip() {
        try (TripStore primary = open(shared)) { closeTrip(primary, 1); }
        try (TripStore older = open(previous)) {
            closeTrip(older, 2);
            closeTrip(older, 3);
            older.saveCheckpoint(state(TRIP).encode(), TRIP + 1_000);
            older.appendPoints(TRIP, Collections.singletonList(point(TRIP + 1_000)));
        }
        restore();
        reopen(false);
        assertEquals(3, count(store.getReadableDatabase(), "trips"));
    }

    @Test public void thePreviousCopyAloneIsEnough() {
        record();
        store.close();
        assertTrue(local.renameTo(previous));
        restore();
        assertTrue(PersistBackup.armed(context));
        reopen(true);
    }

    @Test public void prunedSamplesStayPrunedAndTheSplitIsKeptForever() {
        restore();
        store = open(local);
        for (int i = 1; i <= 30; i++) closeTrip(store, i);
        backup();
        closeTrip(store, 31);
        checkRetention(store.getReadableDatabase());
        backup();
        checkRetention(store.getReadableDatabase());
        try (TripStore copy = open(shared)) { checkRetention(copy.getReadableDatabase()); }
    }

    private static void checkRetention(SQLiteDatabase db) {
        assertEquals(31, count(db, "trips"));
        assertEquals(31, count(db, "trip_classes WHERE city_km=3 AND road_km=7"));
        assertEquals(30, count(db, "trips WHERE detail_kept=1"));
        assertEquals(30, count(db, "trip_points"));
        assertEquals(0, count(db, "trip_points WHERE start_ms=1"));
    }

    @Test public void prunedRangeCyclesStayPruned() {
        restore();
        store = open(local);
        for (int i = 1; i <= 40; i++) cycle(i);
        backup();
        cycle(41);
        backup();
        SQLiteDatabase db = store.getReadableDatabase();
        assertEquals(40, count(db, "range_cycles"));
        assertEquals(40, count(db, "range_samples"));
        assertEquals(0, count(db, "range_samples WHERE cycle_id=1"));
    }

    private void cycle(int id) {
        SQLiteDatabase db = store.getWritableDatabase();
        db.execSQL("INSERT INTO range_cycles(id) VALUES(?)", new Object[]{id});
        db.execSQL("INSERT INTO range_samples(cycle_id,t) VALUES(?,?)", new Object[]{id, id});
        store.pruneCycles(RangeLedger.KEEP_CYCLES);
    }

    @Test public void theSplitComesBackWithAReinstall() {
        try (TripStore history = open(shared)) { closeTrip(history, 1_000); }
        try (TripStore history = open(previous)) { closeTrip(history, 2_000); }
        restore();
        store = open(local);
        assertEquals(2, count(store.getReadableDatabase(), "trip_classes WHERE city_km=3 AND road_km=7"));
    }

    @Test public void copiesOlderThanTheSplitAreStillMerged() throws IOException {
        try (TripStore primary = open(shared); TripStore older = open(previous)) {
            closeTrip(primary, 1);
            closeTrip(older, 2);
            makeVersionThree(older);
        }
        byte[] archive = Files.readAllBytes(previous.toPath());
        restore();
        assertTrue(PersistBackup.armed(context));
        store = open(local);
        SQLiteDatabase db = store.getReadableDatabase();
        assertEquals(2, count(db, "trips"));
        assertEquals(2, count(db, "trip_points"));
        assertEquals("only trip 1 has a split", 1, count(db, "trip_classes"));
        assertArrayEquals("the archive is never written", archive, Files.readAllBytes(previous.toPath()));
    }

    /** v4 added the route and the stops, v5 range cycles, v6 settings, v7 the split, v8 trip video. */
    private static void makeVersionThree(TripStore trips) {
        SQLiteDatabase db = trips.getWritableDatabase();
        String sql = DatabaseUtils.stringForQuery(db, "SELECT sql FROM sqlite_master WHERE name='trips'", null);
        db.execSQL("CREATE TABLE kept AS SELECT * FROM trips");
        db.execSQL("DROP TABLE trips");
        db.execSQL(sql.substring(0, sql.indexOf(",route TEXT")) + ")");
        String columns;
        try (Cursor c = db.rawQuery("SELECT * FROM trips LIMIT 0", null)) {
            columns = String.join(",", c.getColumnNames());
        }
        db.execSQL("INSERT INTO trips SELECT " + columns + " FROM kept");
        for (String name : new String[]{"kept", "trip_stops", "range_cycles", "range_samples", "trip_settings", "trip_classes", "trip_video"}) {
            db.execSQL("DROP TABLE " + name);
        }
        db.setVersion(3);
    }

    @Test public void aTruncatedReadNeverBecomesTheBackup() throws IOException {
        store = open(local);
        SQLiteDatabase db = store.getWritableDatabase();
        closeTrip(store, 1);
        try (FileInputStream in = new FileInputStream(local) {
            @Override public int read(byte[] bytes, int offset, int length) { return -1; }
        }) {
            assertThrows(IOException.class, () -> PersistBackup.snapshot(db, in));
        }
        assertFalse("the write lock is released", db.inTransaction());
    }

    // ── GPS ────────────────────────────────────────────────────────────────

    @Test public void aFixIsAsOldAsItsCaptureNotItsDelivery() {
        assertTrue(hasFix(4_000, 1_000));
        assertFalse("expired while queued", hasFix(4_000, 1_001));
        assertFalse("already old on delivery", hasFix(5_001, 0));
        assertFalse("the clock went back", hasFix(0, -60_000));
    }

    private boolean hasFix(long delay, long later) {
        observed = null;
        store = null;
        TripEngine engine = new TripEngine(this);
        engine.onSignal(TripEngine.KEY_READY, "1", TRIP - delay);
        Location location = new Location("synthetic");
        location.setLatitude(1);
        location.setLongitude(2);
        location.setAccuracy(1);
        location.setElapsedRealtimeNanos((TRIP - delay) * 1_000_000);
        TripRecorder.recordFix(engine, location, TRIP, TRIP * 1_000_000);
        engine.tick(TRIP + later);
        assertNotNull(observed);
        return observed.hasFix();
    }
}
