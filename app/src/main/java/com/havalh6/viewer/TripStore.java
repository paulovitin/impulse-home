package com.havalh6.viewer;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Trip persistence.
 *
 * <p>Retention (docs/features/energy-workspace.md, decision 2): per-sample detail
 * ({@code trip_points}) is kept for the last {@link #DETAIL_TRIPS} trips only;
 * trip summaries and daily totals are kept forever. Monthly totals are a GROUP
 * BY over {@code days}, not a table of their own.
 */
final class TripStore extends SQLiteOpenHelper implements RangeLedger.Store {
    private static final String TAG = "TripStore";
    static final int DETAIL_TRIPS = 30;
    private static final String DB_NAME = "trips.db";
    static final int ROUTE_POINTS = 300;
    private static final int DB_VERSION = 9;

    TripStore(Context context) {
        this(context, DB_NAME);
    }

    // A null name creates an isolated, in-memory database for instrumentation.
    TripStore(Context context, String name) {
        super(context.getApplicationContext(), name, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trips ("
                + "start_ms INTEGER PRIMARY KEY, end_ms INTEGER NOT NULL, day TEXT NOT NULL,"
                + "km REAL, km_integrated REAL, odo_start REAL, odo_end REAL,"
                + "drive_ms INTEGER, idle_ms INTEGER, ev_km REAL, ev_ms INTEGER,"
                + "kwh_out REAL, kwh_in REAL, fuel_l REAL, max_kmh REAL,"
                + "stops INTEGER, harsh_accel INTEGER, harsh_brake INTEGER, climb_m REAL,"
                + "start_lat REAL, start_lon REAL, end_lat REAL, end_lon REAL,"
                + "fuel_pct_start REAL, fuel_pct_end REAL,"
                + "start_place TEXT, end_place TEXT, snapshot_path TEXT,"
                + "raw_json TEXT, detail_kept INTEGER NOT NULL DEFAULT 1,"
                + "map_attempts INTEGER NOT NULL DEFAULT 0,"
                + "guided INTEGER NOT NULL DEFAULT 0, arrived INTEGER NOT NULL DEFAULT 0,"
                + "planned_km REAL, planned_s INTEGER, guided_km REAL, guided_s INTEGER,"
                + "route TEXT, snapshot_view TEXT, soc_start REAL, soc_end REAL,"
                + "start_city TEXT, end_city TEXT)");
        db.execSQL("CREATE INDEX trips_day ON trips(day)");
        db.execSQL("CREATE TABLE trip_points ("
                + "start_ms INTEGER NOT NULL, t INTEGER NOT NULL,"
                + "lat REAL, lon REAL, alt REAL, kmh REAL, kw REAL,"
                + "fuel_mode INTEGER, fuel_rate REAL, ice INTEGER, km REAL)");
        db.execSQL("CREATE INDEX trip_points_trip ON trip_points(start_ms, t)");
        db.execSQL("CREATE TABLE days ("
                + "day TEXT PRIMARY KEY, trips INTEGER NOT NULL DEFAULT 0,"
                + "km REAL NOT NULL DEFAULT 0, drive_ms INTEGER NOT NULL DEFAULT 0,"
                + "fuel_l REAL NOT NULL DEFAULT 0, kwh_out REAL NOT NULL DEFAULT 0,"
                + "kwh_in REAL NOT NULL DEFAULT 0, ev_km REAL NOT NULL DEFAULT 0)");
        db.execSQL("CREATE TABLE open_trip (id INTEGER PRIMARY KEY CHECK (id = 1),"
                + "state TEXT NOT NULL, updated_ms INTEGER NOT NULL)");
        createStops(db);
        createClasses(db);
        createRangeCycles(db);
        createSettings(db);
        createVideo(db);
    }

    /**
     * Which trips had camera video (TripMedia), kept forever: a row per trip. Video is pruned after
     * days, so this is what lets a trip say its video was deleted instead of looking unrecorded.
     * {@code video_ms} is the most video the trip ever had; {@code deleted_ms} is set once none is left.
     */
    private static void createVideo(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trip_video (trip_start INTEGER PRIMARY KEY, first_ms INTEGER NOT NULL,"
                + "last_ms INTEGER NOT NULL, video_ms INTEGER NOT NULL DEFAULT 0, deleted_ms INTEGER)");
    }

    /**
     * Driving settings per trip (TripSetting), kept forever: a few rows a trip.
     * Each row is what was in force from {@code t}, with the trip's totals then.
     */
    private static void createSettings(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trip_settings (start_ms INTEGER NOT NULL, t INTEGER NOT NULL,"
                + "drive_mode INTEGER, power_mode INTEGER, reserve INTEGER, soc_target INTEGER,"
                + "km REAL, kwh_out REAL, kwh_in REAL, fuel_l REAL, ev_km REAL, drive_ms INTEGER, idle_ms INTEGER)");
        db.execSQL("CREATE INDEX trip_settings_trip ON trip_settings(start_ms, t)");
    }

    /**
     * The battery range forecast, checked (RangeLedger): one row per cycle, and a
     * sample per SOC point. A few hundred rows a month; pruned to the newest
     * {@link RangeLedger#KEEP_CYCLES} cycles.
     */
    private static void createRangeCycles(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE range_cycles (id INTEGER PRIMARY KEY, start_kind TEXT,"
                + "soc0 REAL, oem0 REAL, hist0 REAL, odo0 REAL, ev_km REAL NOT NULL DEFAULT 0,"
                + "km REAL NOT NULL DEFAULT 0, end_ms INTEGER, end_kind TEXT,"
                + "last_soc REAL, last_oem REAL, last_hist REAL, samples INTEGER NOT NULL DEFAULT 0,"
                + "last_odo REAL, km_at_odo REAL, trip_start INTEGER, trip_ev REAL, trip_km REAL,"
                + "zero_from_km REAL, sample_soc REAL, sample_ev REAL)");
        db.execSQL("CREATE TABLE range_samples (cycle_id INTEGER NOT NULL, t INTEGER NOT NULL,"
                + "soc REAL, ev_km REAL, km REAL, oem REAL, hist REAL)");
        db.execSQL("CREATE INDEX range_samples_cycle ON range_samples(cycle_id, t)");
    }

    /** Refuels and charges, kept forever (a few rows a month). */
    private static void createStops(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE trip_stops (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "start_ms INTEGER NOT NULL, t INTEGER NOT NULL, kind TEXT NOT NULL,"
                + "lat REAL, lon REAL, level_before REAL, level_after REAL, amount REAL)");
        db.execSQL("CREATE INDEX trip_stops_trip ON trip_stops(start_ms)");
    }

    /**
     * City / road split and speed bins per trip. Its own table, not columns on
     * trips: PersistBackup only absorbs a backup whose trips table has the same
     * columns, so widening it would strand every older backup. Trips recorded
     * before v7 have no row.
     */
    private static void createClasses(SQLiteDatabase db) {
        StringBuilder sql = new StringBuilder("CREATE TABLE trip_classes (start_ms INTEGER PRIMARY KEY");
        for (String col : CLASS_COLUMNS) sql.append(',').append(col).append(" REAL NOT NULL DEFAULT 0");
        db.execSQL(sql.append(",speed_bins TEXT)").toString());
    }

    /** Order matches putClass and classJson. */
    private static final String[] CLASS_COLUMNS = {
            "city_km", "city_ms", "city_fuel_l", "city_kwh_out", "city_kwh_in", "city_ev_km", "city_ice_km",
            "road_km", "road_ms", "road_fuel_l", "road_kwh_out", "road_kwh_in", "road_ev_km", "road_ice_km"};

    private static void putClass(ContentValues v, String prefix, TripBucket b) {
        putReal(v, prefix + "km", b.km);
        v.put(prefix + "ms", b.ms);
        putReal(v, prefix + "fuel_l", b.fuelL);
        putReal(v, prefix + "kwh_out", b.kwhOut);
        putReal(v, prefix + "kwh_in", b.kwhIn);
        putReal(v, prefix + "ev_km", b.evKm);
        putReal(v, prefix + "ice_km", b.iceKm);
    }

    private static JSONObject classJson(TripBucket b) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("km", num(b.km));
        o.put("ms", b.ms);
        o.put("fuelL", num(b.fuelL));
        o.put("kwhOut", num(b.kwhOut));
        o.put("kwhIn", num(b.kwhIn));
        o.put("evKm", num(b.evKm));
        o.put("iceKm", num(b.iceKm));
        return o;
    }

    private static JSONArray binsJson(TripBucket[] bins) throws JSONException {
        JSONArray out = new JSONArray();
        for (TripBucket b : bins) out.put(classJson(b));
        return out;
    }

    /** The city and road buckets from fourteen cursor columns starting at {@code at}. */
    private static void putClasses(JSONObject o, Cursor c, int at) throws JSONException {
        String[] names = {"city", "road"};
        for (int n = 0; n < names.length; n++) {
            TripBucket b = new TripBucket();
            int i = at + n * 7;
            b.km = c.getDouble(i);
            b.ms = c.getLong(i + 1);
            b.fuelL = c.getDouble(i + 2);
            b.kwhOut = c.getDouble(i + 3);
            b.kwhIn = c.getDouble(i + 4);
            b.evKm = c.getDouble(i + 5);
            b.iceKm = c.getDouble(i + 6);
            o.put(names[n], classJson(b));
        }
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Migrate, never drop: summaries and daily totals are kept forever.
        if (oldVersion < 2) {
            // Phase 4: map snapshots and place names are filled in by TripMapWorker.
            db.execSQL("ALTER TABLE trips ADD COLUMN map_attempts INTEGER NOT NULL DEFAULT 0");
        }
        if (oldVersion < 3) {
            // Android Auto guidance per trip.
            db.execSQL("ALTER TABLE trips ADD COLUMN guided INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE trips ADD COLUMN arrived INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE trips ADD COLUMN planned_km REAL");
            db.execSQL("ALTER TABLE trips ADD COLUMN planned_s INTEGER");
            db.execSQL("ALTER TABLE trips ADD COLUMN guided_km REAL");
            db.execSQL("ALTER TABLE trips ADD COLUMN guided_s INTEGER");
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE trips ADD COLUMN route TEXT");
            db.execSQL("ALTER TABLE trips ADD COLUMN snapshot_view TEXT");
            db.execSQL("ALTER TABLE trips ADD COLUMN soc_start REAL");
            db.execSQL("ALTER TABLE trips ADD COLUMN soc_end REAL");
            createStops(db);
            // Snapshots used to have the route baked in; the page now draws it, coloured,
            // on top of a tiles-only image. Redraw them.
            db.execSQL("UPDATE trips SET snapshot_path = NULL, map_attempts = 0"
                    + " WHERE snapshot_path IS NOT NULL AND snapshot_path != ''");
        }
        if (oldVersion < 5) {
            createRangeCycles(db);
        }
        if (oldVersion < 6) {
            createSettings(db);
        }
        if (oldVersion < 7) {
            createClasses(db);
        }
        if (oldVersion < 8) {
            createVideo(db);
        }
        if (oldVersion < 9) {
            // The town of each end, beside its neighbourhood: NULL until TripMapWorker names it
            // again, so trips named before this get theirs too.
            db.execSQL("ALTER TABLE trips ADD COLUMN start_city TEXT");
            db.execSQL("ALTER TABLE trips ADD COLUMN end_city TEXT");
        }
    }

    // ── Checkpoint ─────────────────────────────────────────────────────────

    // An empty row is a decision too. A discarded trip leaves no summary to identify it.
    static final class Checkpoint {
        enum Event { CLOSE, DISCARD, ALREADY_COUNTED }
        static final Checkpoint EMPTY = new Checkpoint(null, 0);
        final String encoded;
        final long updatedMs;

        Checkpoint(String encoded, long updatedMs) {
            this.encoded = encoded;
            this.updatedMs = updatedMs;
        }

        static Checkpoint read(SQLiteDatabase db) {
            try (Cursor c = db.rawQuery("SELECT state,updated_ms FROM main.open_trip WHERE id=1", null)) {
                return c.moveToFirst() ? new Checkpoint(c.getString(0), c.getLong(1)) : EMPTY;
            }
        }

        Checkpoint transition(Event event, long startMs) {
            if (this == EMPTY) {
                assert event != Event.ALREADY_COUNTED;
                return EMPTY;
            }
            // Only the final flush can be retried after another drive starts.
            if (event == Event.CLOSE) return TripState.decode(encoded).startMs == startMs ? EMPTY : this;
            assert TripState.decode(encoded).startMs == startMs : "clearing another trip's checkpoint";
            return EMPTY;
        }

        boolean unchanged(Checkpoint after) {
            return updatedMs == after.updatedMs && java.util.Objects.equals(encoded, after.encoded);
        }
    }

    void saveCheckpoint(String state, long now) {
        assert TripState.decode(state).open;
        ContentValues v = new ContentValues();
        v.put("id", 1);
        v.put("state", state);
        v.put("updated_ms", now);
        getWritableDatabase().insertWithOnConflict("open_trip", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private static void finishCheckpoint(SQLiteDatabase db, Checkpoint.Event event, long startMs) {
        Checkpoint current = Checkpoint.read(db);
        if (current.transition(event, startMs) != current) {
            db.delete("open_trip", null, null);
            assert Checkpoint.read(db) == Checkpoint.EMPTY;
        }
    }

    TripState loadCheckpoint() {
        SQLiteDatabase db = getReadableDatabase();
        Checkpoint row = Checkpoint.read(db);
        if (row == Checkpoint.EMPTY) return null;
        TripState saved = TripState.decode(row.encoded);
        // Older builds committed the summary before the route and checkpoint
        // removal. Never reopen an already counted trip after a power cut.
        boolean needsRoute;
        try (Cursor c = db.rawQuery("SELECT route IS NULL FROM trips WHERE start_ms = ?",
                new String[]{String.valueOf(saved.startMs)})) {
            if (!c.moveToFirst()) return saved;
            needsRoute = c.getInt(0) != 0;
        }
        if (needsRoute) saveRoute(saved.startMs, ROUTE_POINTS);
        finishCheckpoint(getWritableDatabase(), Checkpoint.Event.ALREADY_COUNTED, saved.startMs);
        return null;
    }

    // ── Writes ─────────────────────────────────────────────────────────────

    boolean appendPoints(long startMs, List<TripPoint> points) {
        if (points.isEmpty()) return true;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            for (TripPoint p : points) {
                v.clear();
                v.put("start_ms", startMs);
                v.put("t", p.t);
                putReal(v, "lat", p.lat);
                putReal(v, "lon", p.lon);
                putReal(v, "alt", p.alt);
                putReal(v, "kmh", p.kmh);
                putReal(v, "kw", p.kw);
                v.put("fuel_mode", p.fuelMode);
                putReal(v, "fuel_rate", p.fuelRate);
                v.put("ice", p.ice);
                putReal(v, "km", p.km);
                if (db.insert("trip_points", null, v) == -1) return false;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return true;
    }

    void discardTrip(long startMs) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            String[] args = {String.valueOf(startMs)};
            db.delete("trip_points", "start_ms = ?", args);
            db.delete("trip_settings", "start_ms = ?", args);
            finishCheckpoint(db, Checkpoint.Event.DISCARD, startMs);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    void insertSetting(long startMs, TripSetting s) {
        ContentValues v = new ContentValues();
        v.put("start_ms", startMs);
        v.put("t", s.t);
        putInt(v, "drive_mode", s.driveMode);
        putInt(v, "power_mode", s.powerMode);
        putInt(v, "reserve", s.reserve);
        putInt(v, "soc_target", s.socTarget);
        putReal(v, "km", s.km);
        putReal(v, "kwh_out", s.kwhOut);
        putReal(v, "kwh_in", s.kwhIn);
        putReal(v, "fuel_l", s.fuelL);
        putReal(v, "ev_km", s.evKm);
        v.put("drive_ms", s.driveMs);
        v.put("idle_ms", s.idleMs);
        getWritableDatabase().insert("trip_settings", null, v);
    }

    List<TripSetting> settings(long startMs) {
        java.util.ArrayList<TripSetting> out = new java.util.ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT t, drive_mode, power_mode, reserve, soc_target, km, kwh_out, kwh_in, fuel_l, ev_km, drive_ms, idle_ms"
                        + " FROM trip_settings WHERE start_ms = ? ORDER BY t", new String[]{String.valueOf(startMs)})) {
            while (c.moveToNext()) {
                out.add(new TripSetting(c.getLong(0), intOr(c, 1), intOr(c, 2), intOr(c, 3), intOr(c, 4),
                        nan(c, 5), nan(c, 6), nan(c, 7), nan(c, 8), nan(c, 9), c.getLong(10), c.getLong(11)));
            }
        }
        return out;
    }

    /**
     * The trip's settings and the stretch each one covered, for the page and the
     * export: {settings: [...], settingSegments: [{label, km, kwhPer100Km, kmPerL, ...}]}
     * added to {@code trip} (a tripRow, so it carries the trip's end totals).
     */
    private void putSettings(JSONObject trip) throws JSONException {
        long startMs = trip.getLong("startMs");
        List<TripSetting> rows = settings(startMs);
        JSONArray list = new JSONArray();
        for (TripSetting s : rows) {
            JSONObject o = settingJson(s);
            o.put("km", num(s.km));
            list.put(o);
        }
        JSONArray segs = new JSONArray();
        for (TripSetting.Segment g : TripSetting.segments(rows, trip.optLong("endMs"),
                trip.optDouble("km", 0), trip.optDouble("kwhOut", 0), trip.optDouble("kwhIn", 0),
                trip.optDouble("fuelL", 0), trip.optDouble("evKm", 0), trip.optLong("driveMs"), trip.optLong("idleMs"))) {
            JSONObject o = settingJson(g.from);
            o.put("endT", g.endT);
            o.put("km", round(g.km, 3));
            o.put("kwhOut", round(g.kwhOut, 3));
            o.put("kwhIn", round(g.kwhIn, 3));
            o.put("fuelL", round(g.fuelL, 3));
            o.put("evKm", round(g.evKm, 3));
            o.put("driveMs", g.driveMs);
            o.put("idleMs", g.idleMs);
            o.put("kwhPer100Km", num(g.kwhPer100Km()));
            o.put("kmPerL", num(g.kmPerL()));
            segs.put(o);
        }
        trip.put("settings", list);
        trip.put("settingSegments", segs);
        // For the CSV's one row per trip: what it started with, what most of it was driven in, how often it changed.
        String main = null;
        double mainKm = -1;
        java.util.Map<String, Double> byLabel = new java.util.LinkedHashMap<>();
        for (int i = 0; i < segs.length(); i++) {
            JSONObject g = segs.getJSONObject(i);
            String label = g.getString("label");
            double km = byLabel.containsKey(label) ? byLabel.get(label) + g.getDouble("km") : g.getDouble("km");
            byLabel.put(label, km);
            if (km > mainKm) {
                mainKm = km;
                main = label;
            }
        }
        trip.put("settingsStart", rows.isEmpty() ? JSONObject.NULL : rows.get(0).label());
        trip.put("settingsMain", main == null ? JSONObject.NULL : main);
        trip.put("settingChanges", Math.max(0, rows.size() - 1));
    }

    private static JSONObject settingJson(TripSetting s) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("t", s.t);
        o.put("driveMode", s.driveMode == TripSetting.UNKNOWN ? JSONObject.NULL : s.driveMode);
        o.put("powerMode", s.powerMode == TripSetting.UNKNOWN ? JSONObject.NULL : s.powerMode);
        o.put("reserve", s.reserve == TripSetting.UNKNOWN ? JSONObject.NULL : s.reserve);
        o.put("socTarget", s.socTarget == TripSetting.UNKNOWN ? JSONObject.NULL : s.socTarget);
        o.put("label", s.label());
        return o;
    }

    /**
     * Stores a closed trip with its route and classes, adds it to its day, applies the
     * detail retention and clears its checkpoint, in one transaction. Closing a trip
     * again (a retry, a power cut) changes nothing.
     */
    void insertTrip(TripSummary s) {
        String day = dayKey(s.startMs);
        // Samples have been flushed. Build the route before taking the write lock.
        String route = compactRoute(s.startMs, ROUTE_POINTS);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            v.put("start_ms", s.startMs);
            v.put("end_ms", s.endMs);
            v.put("day", day);
            putReal(v, "km", s.km);
            putReal(v, "km_integrated", s.kmIntegrated);
            putReal(v, "odo_start", s.odoStart);
            putReal(v, "odo_end", s.odoEnd);
            v.put("drive_ms", s.driveMs);
            v.put("idle_ms", s.idleMs);
            putReal(v, "ev_km", s.evKm);
            v.put("ev_ms", s.evMs);
            putReal(v, "kwh_out", s.kwhOut);
            putReal(v, "kwh_in", s.kwhIn);
            putReal(v, "fuel_l", s.fuelL);
            putReal(v, "max_kmh", s.maxKmh);
            v.put("stops", s.stops);
            v.put("harsh_accel", s.harshAccel);
            v.put("harsh_brake", s.harshBrake);
            putReal(v, "climb_m", s.climbM);
            putReal(v, "start_lat", s.startLat);
            putReal(v, "start_lon", s.startLon);
            putReal(v, "end_lat", s.endLat);
            putReal(v, "end_lon", s.endLon);
            putReal(v, "fuel_pct_start", s.fuelPctStart);
            putReal(v, "fuel_pct_end", s.fuelPctEnd);
            v.put("raw_json", rawJson(s));
            putReal(v, "soc_start", s.socStart);
            putReal(v, "soc_end", s.socEnd);
            v.put("guided", s.guided ? 1 : 0);
            v.put("arrived", s.arrived ? 1 : 0);
            if (s.guided) {
                putReal(v, "planned_km", s.plannedKm);
                v.put("planned_s", s.plannedS);
                putReal(v, "guided_km", s.guidedKm);
                v.put("guided_s", s.guidedS);
            }
            v.put("route", route);
            // A repeated close must not replace the original route or add the day twice.
            if (db.insertWithOnConflict("trips", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
                ContentValues classes = new ContentValues();
                classes.put("start_ms", s.startMs);
                putClass(classes, "city_", s.city);
                putClass(classes, "road_", s.road);
                try {
                    classes.put("speed_bins", binsJson(s.speedBins).toString());
                } catch (JSONException ignored) {
                    // The split is still stored; only the speed curve is lost.
                }
                db.insertWithOnConflict("trip_classes", null, classes, SQLiteDatabase.CONFLICT_REPLACE);

                db.execSQL("INSERT OR IGNORE INTO days(day) VALUES (?)", new Object[]{day});
                db.execSQL("UPDATE days SET trips = trips + 1, km = km + ?, drive_ms = drive_ms + ?,"
                                + " fuel_l = fuel_l + ?, kwh_out = kwh_out + ?, kwh_in = kwh_in + ?,"
                                + " ev_km = ev_km + ? WHERE day = ?",
                        new Object[]{zero(s.km), s.driveMs, zero(s.fuelL), zero(s.kwhOut),
                                zero(s.kwhIn), zero(s.evKm), day});
            }

            pruneDetails(db);
            finishCheckpoint(db, Checkpoint.Event.CLOSE, s.startMs);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    // Keep the points until a missing legacy route has been rebuilt.
    static void pruneDetails(SQLiteDatabase db) {
        String keep = "SELECT start_ms FROM trips ORDER BY start_ms DESC LIMIT " + DETAIL_TRIPS;
        db.execSQL("DELETE FROM trip_points WHERE start_ms IN (SELECT start_ms FROM trips WHERE route IS NOT NULL)"
                + " AND start_ms NOT IN (" + keep + ")");
        db.execSQL("UPDATE trips SET detail_kept = 0 WHERE detail_kept = 1 AND route IS NOT NULL"
                + " AND start_ms NOT IN (" + keep + ")");
    }

    // ── Map snapshot and place names (TripMapWorker) ─────────────────────────

    /**
     * A closed trip still missing its map snapshot (NULL path) or its place names: none yet (NULL
     * start_place), or named before the town was kept (NULL start_city; "" means tried, nothing).
     */
    static final class PendingMap {
        final long startMs;
        final boolean needMap;
        final boolean needPlaces;
        final double startLat;
        final double startLon;
        final double endLat;
        final double endLon;

        PendingMap(long startMs, boolean needMap, boolean needPlaces,
                   double startLat, double startLon, double endLat, double endLon) {
            this.startMs = startMs;
            this.needMap = needMap;
            this.needPlaces = needPlaces;
            this.startLat = startLat;
            this.startLon = startLon;
            this.endLat = endLat;
            this.endLon = endLon;
        }
    }

    private static final String NEED_PLACES = "(start_place IS NULL OR (start_city IS NULL AND start_place != ''))";

    List<PendingMap> pendingMaps(int maxAttempts, int limit) {
        java.util.ArrayList<PendingMap> out = new java.util.ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT start_ms, snapshot_path IS NULL, " + NEED_PLACES + ", start_lat, start_lon, end_lat, end_lon"
                        + " FROM trips WHERE (snapshot_path IS NULL OR " + NEED_PLACES + ") AND map_attempts < ?"
                        + " ORDER BY start_ms DESC LIMIT ?",
                new String[]{String.valueOf(maxAttempts), String.valueOf(limit)})) {
            while (c.moveToNext()) {
                out.add(new PendingMap(c.getLong(0), c.getInt(1) == 1, c.getInt(2) == 1,
                        c.isNull(3) ? Double.NaN : c.getDouble(3), c.isNull(4) ? Double.NaN : c.getDouble(4),
                        c.isNull(5) ? Double.NaN : c.getDouble(5), c.isNull(6) ? Double.NaN : c.getDouble(6)));
            }
        }
        return out;
    }

    // Space the selected indices across the entire route. With one slot keep the latest fix.
    static int sampleIndex(int index, int count, int total) {
        assert index >= 0 && index < count && count <= total;
        return count == 1 ? total - 1 : (int) ((long) index * (total - 1) / (count - 1));
    }

    /** {lats, lons} of the trip's GPS samples in time order, limited to {@code max}. */
    double[][] fixes(long startMs, int max) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT lat, lon FROM trip_points WHERE start_ms = ? AND lat IS NOT NULL AND lon IS NOT NULL ORDER BY t",
                new String[]{String.valueOf(startMs)})) {
            int total = c.getCount(), count = Math.min(total, Math.max(0, max));
            double[][] out = new double[2][count];
            for (int i = 0; i < count; i++) {
                c.moveToPosition(sampleIndex(i, count, total));
                out[0][i] = c.getDouble(0);
                out[1][i] = c.getDouble(1);
            }
            return out;
        }
    }

    /** File name inside trip-maps/, or "" when the trip has no map to draw. */
    void setTripMap(long startMs, String fileName, String view) {
        ContentValues v = new ContentValues();
        v.put("snapshot_path", fileName);
        if (view == null) v.putNull("snapshot_view"); else v.put("snapshot_view", view);
        getWritableDatabase().update("trips", v, "start_ms = ?", new String[]{String.valueOf(startMs)});
    }

    /** Each end's name (the neighbourhood, else the town) and its town; "" for none. */
    void setTripPlaces(long startMs, String start, String end, String startCity, String endCity) {
        ContentValues v = new ContentValues();
        v.put("start_place", start);
        v.put("end_place", end);
        v.put("start_city", startCity);
        v.put("end_city", endCity);
        getWritableDatabase().update("trips", v, "start_ms = ?", new String[]{String.valueOf(startMs)});
    }

    void bumpMapAttempts(long startMs) {
        getWritableDatabase().execSQL("UPDATE trips SET map_attempts = map_attempts + 1 WHERE start_ms = ?",
                new Object[]{startMs});
    }

    // ── Route, stops and totals ──────────────────────────────────────────────

    /** Where and with what levels the car was last parked: the end of the newest trip. */
    static final class Parked {
        final double fuelPct;
        final double soc;
        final double lat;
        final double lon;
        final long endMs;

        Parked(double fuelPct, double soc, double lat, double lon, long endMs) {
            this.fuelPct = fuelPct;
            this.soc = soc;
            this.lat = lat;
            this.lon = lon;
            this.endMs = endMs;
        }
    }

    Parked lastParked() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT fuel_pct_end, soc_end, end_lat, end_lon, end_ms FROM trips ORDER BY start_ms DESC LIMIT 1", null)) {
            if (!c.moveToFirst()) return null;
            double fuel = c.isNull(0) ? Double.NaN : c.getDouble(0);
            double soc = c.isNull(1) ? Double.NaN : c.getDouble(1);
            double lat = c.isNull(2) ? Double.NaN : c.getDouble(2);
            double lon = c.isNull(3) ? Double.NaN : c.getDouble(3);
            long endMs = c.getLong(4);

            // If a recharge or refuel occurred after the trip ended, the battery/fuel level was raised by the stop
            try (Cursor sc = getReadableDatabase().rawQuery(
                    "SELECT kind, level_after FROM trip_stops WHERE t >= ? ORDER BY id ASC",
                    new String[]{String.valueOf(endMs)})) {
                while (sc.moveToNext()) {
                    String kind = sc.getString(0);
                    if (TripStop.CHARGE.equals(kind) && !sc.isNull(1)) soc = sc.getDouble(1);
                    if (TripStop.REFUEL.equals(kind) && !sc.isNull(1)) fuel = sc.getDouble(1);
                }
            } catch (Exception ignored) {}

            return new Parked(fuel, soc, lat, lon, endMs);
        }
    }

    void insertStop(long startMs, TripStop stop) {
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor c = db.rawQuery(
                "SELECT id, level_before, level_after, amount FROM trip_stops WHERE (start_ms = ? OR t = ?) AND kind = ? LIMIT 1",
                new String[]{String.valueOf(startMs), String.valueOf(stop.t), stop.kind})) {
            if (c.moveToFirst()) {
                long existingId = c.getLong(0);
                double before = c.isNull(1) ? stop.before : Math.min(c.getDouble(1), stop.before);
                double after = c.isNull(2) ? stop.after : Math.max(c.getDouble(2), stop.after);
                double amount = stop.amount;
                if (TripStop.CHARGE.equals(stop.kind)) {
                    amount = Math.max(0, after - before);
                } else if (TripStop.REFUEL.equals(stop.kind)) {
                    amount = Math.max(0, (after - before) * 55.0 / 100.0);
                }
                ContentValues v = new ContentValues();
                putReal(v, "level_before", before);
                putReal(v, "level_after", after);
                putReal(v, "amount", amount);
                db.update("trip_stops", v, "id = ?", new String[]{String.valueOf(existingId)});
                return;
            }
        } catch (Exception e) {
            Log.w(TAG, "stop check failed", e);
        }

        ContentValues v = new ContentValues();
        v.put("start_ms", startMs);
        v.put("t", stop.t);
        v.put("kind", stop.kind);
        putReal(v, "lat", stop.lat);
        putReal(v, "lon", stop.lon);
        putReal(v, "level_before", stop.before);
        putReal(v, "level_after", stop.after);
        putReal(v, "amount", stop.amount);
        db.insert("trip_stops", null, v);
    }

    /**
     * The route kept FOREVER, unlike the per-second samples (last
     * {@link #DETAIL_TRIPS} trips): up to {@code max} GPS points, each
     * [lat, lon, kmh, kw, fuelMode, fuelRate, alt, t, road], enough to draw and colour the
     * route by speed, electric, fuel, altitude or road class (replayed over every sample), and to plot it against time. "[]" for a trip with no fix, so the
     * sweep does not retry it.
     */
    private String compactRoute(long startMs, int max) {
        JSONArray route = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT lat, lon, kmh, kw, fuel_mode, fuel_rate, alt, t FROM trip_points"
                        + " WHERE start_ms = ? ORDER BY t",
                new String[]{String.valueOf(startMs)})) {
            long[] times = new long[c.getCount()];
            double[] speeds = new double[times.length];
            int fixes = 0;
            for (int n = 0; c.moveToNext(); n++) {
                times[n] = c.getLong(7);
                speeds[n] = c.isNull(2) ? Double.NaN : c.getDouble(2);
                if (!c.isNull(0) && !c.isNull(1)) fixes++;
            }
            boolean[] road = RoadClassifier.replay(times, speeds);
            int stride = Math.max(1, (int) Math.ceil(fixes / (double) Math.max(1, max)));
            int i = 0;
            c.moveToPosition(-1);
            while (c.moveToNext()) {
                if (c.isNull(0) || c.isNull(1)) continue;
                int fix = i++;
                if (fix % stride != 0 && fix != fixes - 1) continue;
                JSONArray p = new JSONArray();
                p.put(round(c.getDouble(0), 5));
                p.put(round(c.getDouble(1), 5));
                p.put(c.isNull(2) ? JSONObject.NULL : (Object) Math.round(c.getDouble(2)));
                p.put(c.isNull(3) ? JSONObject.NULL : (Object) round(c.getDouble(3), 1));
                p.put(c.getInt(4));
                p.put(c.isNull(5) ? JSONObject.NULL : (Object) round(c.getDouble(5), 1));
                p.put(c.isNull(6) ? JSONObject.NULL : (Object) Math.round(c.getDouble(6)));
                p.put(c.getLong(7));
                p.put(road[c.getPosition()] ? 1 : 0);
                route.put(p);
            }
        } catch (JSONException e) {
            return null;
        }
        return route.toString();
    }

    void saveRoute(long startMs, int max) {
        String route = compactRoute(startMs, max);
        if (route == null) return;
        ContentValues v = new ContentValues();
        v.put("route", route);
        getWritableDatabase().update("trips", v, "start_ms = ? AND route IS NULL", new String[]{String.valueOf(startMs)});
    }

    /** Trips still holding their samples but no compact route (recorded before routes were kept). */
    List<Long> pendingRoutes(int limit) {
        java.util.ArrayList<Long> out = new java.util.ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT start_ms FROM trips WHERE route IS NULL AND detail_kept = 1 ORDER BY start_ms DESC LIMIT ?",
                new String[]{String.valueOf(limit)})) {
            while (c.moveToNext()) out.add(c.getLong(0));
        }
        return out;
    }

    /**
     * Everything recorded: distance (and how much of it with the engine off),
     * fuel, pack energy, stops, and the usable battery capacity MEASURED from
     * trips where the SOC moved at least 10 points: net pack energy divided by
     * the SOC it cost. Absent until three such trips agree in sign.
     */
    String totalsJson() {
        try {
            JSONObject o = new JSONObject();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT SUM(trips), SUM(km), SUM(drive_ms), SUM(fuel_l), SUM(kwh_out), SUM(kwh_in), SUM(ev_km), MIN(day)"
                            + " FROM days", null)) {
                if (c.moveToFirst()) {
                    o.put("trips", c.getLong(0));
                    o.put("km", c.getDouble(1));
                    o.put("driveMs", c.getLong(2));
                    o.put("fuelL", c.getDouble(3));
                    o.put("kwhOut", c.getDouble(4));
                    o.put("kwhIn", c.getDouble(5));
                    o.put("evKm", c.getDouble(6));
                    o.put("firstDay", c.isNull(7) ? JSONObject.NULL : c.getString(7));
                }
            }
            o.put("refuels", 0);
            o.put("refuelL", 0);
            o.put("charges", 0);
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT kind, COUNT(*), SUM(amount) FROM trip_stops GROUP BY kind", null)) {
                while (c.moveToNext()) {
                    if (TripStop.REFUEL.equals(c.getString(0))) {
                        o.put("refuels", c.getLong(1));
                        o.put("refuelL", c.getDouble(2));
                    } else if (TripStop.CHARGE.equals(c.getString(0))) {
                        o.put("charges", c.getLong(1));
                    }
                }
            }
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT COUNT(*), SUM(kwh_out - kwh_in), SUM(soc_start - soc_end) FROM trips"
                            + " WHERE soc_start IS NOT NULL AND soc_end IS NOT NULL AND ABS(soc_start - soc_end) >= 10"
                            + " AND (soc_start - soc_end) * (kwh_out - kwh_in) > 0", null)) {
                if (c.moveToFirst() && c.getLong(0) >= 3 && c.getDouble(2) != 0) {
                    o.put("capacityKwh", c.getDouble(1) / c.getDouble(2) * 100.0);
                    o.put("capacityTrips", c.getLong(0));
                }
            }
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    /**
     * Refuels and charges since {@code fromMs}: how many, and the level points they
     * added (fuel %, SOC %). The page turns points into litres or kWh with the
     * version's tank or battery, so a stored figure never carries a guessed size.
     */
    String stopTotalsJson(long fromMs) {
        try {
            JSONObject o = new JSONObject();
            o.put("refuels", 0);
            o.put("refuelPct", 0);
            o.put("charges", 0);
            o.put("chargePct", 0);
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT kind, COUNT(*), SUM(level_after - level_before) FROM trip_stops WHERE t >= ? GROUP BY kind",
                    new String[]{String.valueOf(fromMs)})) {
                while (c.moveToNext()) {
                    if (TripStop.REFUEL.equals(c.getString(0))) {
                        o.put("refuels", c.getLong(1));
                        o.put("refuelPct", c.getDouble(2));
                    } else if (TripStop.CHARGE.equals(c.getString(0))) {
                        o.put("charges", c.getLong(1));
                        o.put("chargePct", c.getDouble(2));
                    }
                }
            }
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    /**
     * Every refuel and charge since {@code fromMs}, oldest first, with the levels
     * either side: the page prices them (asking the driver) and blends each into
     * what was left in the tank or pack.
     */
    String stopsJson(long fromMs) {
        JSONArray out = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT kind, t, start_ms, level_before, level_after, amount FROM trip_stops WHERE t >= ? ORDER BY t",
                new String[]{String.valueOf(fromMs)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("kind", c.getString(0));
                o.put("t", c.getLong(1));
                o.put("startMs", c.getLong(2));
                o.put("before", real(c, 3));
                o.put("after", real(c, 4));
                o.put("amount", real(c, 5));
                out.put(o);
            }
        } catch (JSONException e) {
            return "[]";
        }
        return out.toString();
    }

    private static double round(double v, int decimals) {
        double k = Math.pow(10, decimals);
        return Math.round(v * k) / k;
    }

    // ── Reads (JSON for the page) ──────────────────────────────────────────

    String tripsJson(int offset, int limit) {
        JSONArray out = new JSONArray();
        String sql = "SELECT * FROM trips ORDER BY start_ms DESC LIMIT ? OFFSET ?";
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{
                String.valueOf(Math.max(1, Math.min(200, limit))), String.valueOf(Math.max(0, offset))})) {
            while (c.moveToNext()) {
                JSONObject trip = tripRow(c);
                // The newest trip is what the rail card and AGORA show once parked.
                if (offset <= 0 && out.length() == 0) putTripClasses(trip, trip.getLong("startMs"));
                out.put(trip);
            }
        } catch (JSONException ignored) {
        }
        return out.toString();
    }

    /** Saved trips ending at or after {@code fromMs}, oldest first: what recordings join to (TripMedia). */
    List<TripMedia.Trip> tripSpans(long fromMs) {
        List<TripMedia.Trip> out = new ArrayList<>();
        String sql = "SELECT start_ms, end_ms, km FROM trips WHERE end_ms >= ? ORDER BY start_ms";
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(fromMs)})) {
            while (c.moveToNext()) out.add(new TripMedia.Trip(c.getLong(0), c.getLong(1), c.isNull(2) ? 0 : c.getDouble(2)));
        } catch (RuntimeException e) {
            Log.w(TAG, "trip spans unavailable", e);
        }
        return out;
    }

    /**
     * The trips that have video now ({@code now}: trip start -> first, last, video ms, from
     * TripMedia.videoByTrip). Each is written as having video. With {@code stampMissing}, every
     * other trip that had video and is not in {@code now} has lost all of it, and is stamped
     * deleted at {@code at}; without it (a disk may be out) absence proves nothing.
     */
    void syncVideo(Map<Long, long[]> now, long at, boolean stampMissing) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (Map.Entry<Long, long[]> e : now.entrySet()) {
                long[] v = e.getValue();
                String start = String.valueOf(e.getKey());
                db.execSQL("INSERT OR IGNORE INTO trip_video (trip_start, first_ms, last_ms, video_ms) VALUES (?, ?, ?, ?)",
                        new Object[]{e.getKey(), v[0], v[1], v[2]});
                db.execSQL("UPDATE trip_video SET first_ms = MIN(first_ms, ?), last_ms = MAX(last_ms, ?),"
                        + " video_ms = MAX(video_ms, ?), deleted_ms = NULL WHERE trip_start = ?",
                        new Object[]{v[0], v[1], v[2], start});
            }
            StringBuilder keep = new StringBuilder();
            for (Long k : now.keySet()) keep.append(keep.length() == 0 ? "" : ",").append(k);
            if (stampMissing) db.execSQL("UPDATE trip_video SET deleted_ms = ? WHERE deleted_ms IS NULL"
                    + (keep.length() == 0 ? "" : " AND trip_start NOT IN (" + keep + ")"), new Object[]{at});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Video history of trips starting at or after {@code fromMs}: [{trip, first, last, videoMs, deleted}]. */
    String videoJson(long fromMs) {
        JSONArray out = new JSONArray();
        String sql = "SELECT trip_start, first_ms, last_ms, video_ms, deleted_ms FROM trip_video"
                + " WHERE trip_start >= ? ORDER BY trip_start DESC";
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(fromMs)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject()
                        .put("trip", c.getLong(0))
                        .put("first", c.getLong(1))
                        .put("last", c.getLong(2))
                        .put("videoMs", c.getLong(3));
                if (!c.isNull(4)) o.put("deleted", c.getLong(4));
                out.put(o);
            }
        } catch (JSONException | RuntimeException e) {
            Log.w(TAG, "video history unavailable", e);
        }
        return out.toString();
    }

    /** One trip with its samples, limited to {@code maxPoints}. */
    String tripJson(long startMs, int maxPoints) {
        try {
            JSONObject trip = tripWithRoute(startMs, false);
            if (trip == null) return "null";
            putSettings(trip);
            JSONArray pts = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT t, lat, lon, alt, kmh, kw, fuel_mode, fuel_rate, ice, km FROM trip_points"
                            + " WHERE start_ms = ? ORDER BY t", new String[]{String.valueOf(startMs)})) {
                int total = c.getCount(), count = Math.min(total, maxPoints);
                for (int i = 0; i < count; i++) {
                    c.moveToPosition(sampleIndex(i, count, total));
                    pts.put(pointRow(c));
                }
            }
            trip.put("pointFields", new JSONArray(POINT_FIELDS));
            trip.put("points", pts);
            trip.put("stops", stopsArray(startMs));
            return trip.toString();
        } catch (JSONException e) {
            return "null";
        }
    }

    private static final String POINT_FIELDS =
            "[\"t\",\"lat\",\"lon\",\"alt\",\"kmh\",\"kw\",\"fuelMode\",\"fuelRate\",\"ice\",\"km\"]";
    private static final String ROUTE_FIELDS =
            "[\"lat\",\"lon\",\"kmh\",\"kw\",\"fuelMode\",\"fuelRate\",\"alt\",\"t\",\"road\"]";

    /** The trip's row with its kept route (and, for an export, its raw trip-computer values); null when absent. */
    /** "city", "road" and "speedBins" for a trip recorded since v7; absent before. */
    private void putTripClasses(JSONObject trip, long startMs) throws JSONException {
        String sql = "SELECT " + android.text.TextUtils.join(",", CLASS_COLUMNS)
                + ",speed_bins FROM trip_classes WHERE start_ms = ?";
        try (Cursor c = getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(startMs)})) {
            if (!c.moveToFirst()) return;
            putClasses(trip, c, 0);
            int bins = CLASS_COLUMNS.length;
            if (!c.isNull(bins)) trip.put("speedBins", new JSONArray(c.getString(bins)));
        }
    }

    private JSONObject tripWithRoute(long startMs, boolean withRaw) throws JSONException {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM trips WHERE start_ms = ?",
                new String[]{String.valueOf(startMs)})) {
            if (!c.moveToFirst()) return null;
            JSONObject trip = tripRow(c);
            putTripClasses(trip, startMs);
            int ri = c.getColumnIndexOrThrow("route");
            if (!c.isNull(ri)) trip.put("route", new JSONArray(c.getString(ri)));
            if (withRaw) {
                int wi = c.getColumnIndexOrThrow("raw_json");
                Object raw = JSONObject.NULL;
                if (!c.isNull(wi)) {
                    try {
                        raw = new JSONObject(c.getString(wi));
                    } catch (JSONException e) {
                        raw = c.getString(wi);
                    }
                }
                trip.put("raw", raw);
            }
            return trip;
        }
    }

    /** What one export wrote. */
    static final class ExportCount {
        int trips;
        long points;
        int stops;
    }

    /**
     * EXPORTAR VIAGENS (TripExport): every stored trip, or only those in
     * {@code only} (start times; null for all), oldest first, with its raw
     * trip-computer values, kept route, ALL its samples while they are kept (no
     * stride) and its stops, to {@code json}; one summary row per trip to
     * {@code csv}. The daily and all-time totals cover every trip, so they go
     * into a full export only ({@code "scope": "all"}), never a selection.
     *
     * <p>Streamed a trip at a time and a sample at a time, so a long drive is never
     * held as one JSON tree: each query holds the connection only while it reads,
     * and the recorder's writes interleave. A trip closed meanwhile is either in
     * the export or not, never half.
     */
    ExportCount exportTrips(java.io.Writer json, java.io.Writer csv, long nowMs, java.util.Set<Long> only)
            throws java.io.IOException {
        ExportCount n = new ExportCount();
        java.util.ArrayList<Long> starts = new java.util.ArrayList<>();
        // Seek small selections by primary key. Keep one ordered snapshot of
        // the IDs before writing, even if another trip closes during the export.
        String query = "SELECT start_ms FROM trips";
        String[] args = null;
        if (only != null && only.isEmpty()) {
            query += " WHERE 0";
        } else if (only != null && only.size() <= DETAIL_TRIPS) {
            args = new String[only.size()];
            int index = 0;
            for (Long id : only) args[index++] = String.valueOf(id);
            query += " WHERE start_ms IN (" + android.text.TextUtils.join(",",
                    java.util.Collections.nCopies(args.length, "?")) + ")";
        }
        try (Cursor c = getReadableDatabase().rawQuery(query + " ORDER BY start_ms", args)) {
            while (c.moveToNext()) {
                if (only == null || only.contains(c.getLong(0))) starts.add(c.getLong(0));
            }
        }
        json.write("{\"format\":" + JSONObject.quote(TripExport.FORMAT)
                + ",\"version\":" + TripExport.FORMAT_VERSION
                + ",\"exportedAt\":" + nowMs
                + ",\"exportedAtLocal\":" + JSONObject.quote(TripExport.localTime(nowMs))
                + ",\"dbVersion\":" + DB_VERSION
                + ",\"scope\":" + (only == null ? "\"all\"" : "\"selection\"")
                + ",\"pointFields\":" + POINT_FIELDS
                + ",\"routeFields\":" + ROUTE_FIELDS
                + (only == null ? ",\"totals\":" + totalsJson() + ",\"days\":" + daysJson("", "9999") : "")
                + ",\"trips\":[");
        csv.write(TripExport.csvHeader());
        try {
            for (long startMs : starts) {
                JSONObject trip = tripWithRoute(startMs, true);
                if (trip == null) continue;
                putSettings(trip);
                // "stops" becomes the refuels and charges; the count of halts keeps its own name.
                trip.put("stopCount", trip.optLong("stops", 0));
                JSONArray stops = stopsArray(startMs);
                trip.put("stops", stops);
                String head = trip.toString();
                json.write(n.trips == 0 ? "" : ",");
                // The samples go in after the row, streamed: drop the closing brace and reopen.
                json.write(head, 0, head.length() - 1);
                json.write(",\"points\":[");
                long before = n.points;
                try (Cursor c = getReadableDatabase().rawQuery(
                        "SELECT t, lat, lon, alt, kmh, kw, fuel_mode, fuel_rate, ice, km FROM trip_points"
                                + " WHERE start_ms = ? ORDER BY t", new String[]{String.valueOf(startMs)})) {
                    while (c.moveToNext()) {
                        if (n.points > before) json.write(',');
                        json.write(pointRow(c).toString());
                        n.points++;
                    }
                }
                json.write("]}");
                csv.write(csvRow(trip));
                n.trips++;
                n.stops += stops.length();
            }
        } catch (JSONException e) {
            throw new java.io.IOException("trip export", e);
        }
        json.write("]}");
        return n;
    }

    private static String csvRow(JSONObject trip) {
        Object[] row = new Object[TripExport.CSV_COLUMNS.length];
        for (int i = 0; i < row.length; i++) {
            String col = TripExport.CSV_COLUMNS[i];
            Object v;
            if ("start".equals(col)) v = TripExport.localTime(trip.optLong("startMs"));
            else if ("end".equals(col)) v = TripExport.localTime(trip.optLong("endMs"));
            else v = trip.opt(col);
            row[i] = v == JSONObject.NULL ? null : v;
        }
        return TripExport.csvLine(row);
    }

    /**
     * At most {@code maxPoints} across the saved and pending points after {@code afterT}.
     * {@code held} was copied BEFORE this query: a flush in between shows the same
     * points in both, and they are dropped by time here instead of being lost.
     */
    String livePointsJson(long startMs, long afterT, int maxPoints, List<TripPoint> held) {
        try {
            JSONArray pts = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery(
                    "SELECT t, lat, lon, alt, kmh, kw, fuel_mode, fuel_rate, ice, km FROM trip_points"
                            + " WHERE start_ms = ? AND t > ? ORDER BY t",
                    new String[]{String.valueOf(startMs), String.valueOf(afterT)})) {
                int stored = c.getCount();
                long lastT = c.moveToLast() ? c.getLong(0) : afterT;
                List<TripPoint> tail = new java.util.ArrayList<>(held.size());
                for (TripPoint point : held) {
                    if (point.t <= lastT) continue;
                    tail.add(point);
                    lastT = point.t;
                }
                int total = stored + tail.size(), count = Math.min(total, maxPoints);
                for (int i = 0; i < count; i++) {
                    int index = sampleIndex(i, count, total);
                    if (index < stored) {
                        c.moveToPosition(index);
                        pts.put(pointRow(c));
                    } else {
                        pts.put(pointRow(tail.get(index - stored)));
                    }
                }
            }
            JSONObject out = new JSONObject();
            out.put("points", pts);
            out.put("stops", stopsArray(startMs));
            return out.toString();
        } catch (JSONException e) {
            return "null";
        }
    }

    private static JSONArray pointRow(TripPoint p) throws JSONException {
        return new JSONArray().put(p.t).put(num(p.lat)).put(num(p.lon)).put(num(p.alt))
                .put(num(p.kmh)).put(num(p.kw)).put(p.fuelMode).put(num(p.fuelRate)).put(p.ice).put(num(p.km));
    }

    /** [t, lat, lon, alt, kmh, kw, fuelMode, fuelRate, ice, km], as the page reads a point. */
    private static JSONArray pointRow(Cursor c) {
        JSONArray p = new JSONArray();
        p.put(c.getLong(0));
        for (int col = 1; col <= 5; col++) p.put(real(c, col));
        p.put(c.getInt(6));
        p.put(real(c, 7));
        p.put(c.getInt(8));
        p.put(real(c, 9));
        return p;
    }

    private JSONArray stopsArray(long startMs) throws JSONException {
        JSONArray stops = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT kind, t, lat, lon, level_before, level_after, amount FROM trip_stops WHERE start_ms = ? ORDER BY t",
                new String[]{String.valueOf(startMs)})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("kind", c.getString(0));
                o.put("t", c.getLong(1));
                o.put("lat", real(c, 2));
                o.put("lon", real(c, 3));
                o.put("before", real(c, 4));
                o.put("after", real(c, 5));
                o.put("amount", real(c, 6));
                stops.put(o);
            }
        }
        return stops;
    }

    String daysJson(String fromDay, String toDay) {
        JSONArray out = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT day, trips, km, drive_ms, fuel_l, kwh_out, kwh_in, ev_km FROM days"
                        + " WHERE day >= ? AND day <= ? ORDER BY day",
                new String[]{fromDay == null ? "" : fromDay, toDay == null ? "9999" : toDay})) {
            while (c.moveToNext()) out.put(periodRow(c));
            addClasses(out, "t.day", fromDay == null ? "" : fromDay, toDay == null ? "9999" : toDay);
        } catch (JSONException ignored) {
        }
        return out.toString();
    }

    String monthsJson() {
        JSONArray out = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT substr(day, 1, 7) AS month, SUM(trips), SUM(km), SUM(drive_ms), SUM(fuel_l),"
                        + " SUM(kwh_out), SUM(kwh_in), SUM(ev_km) FROM days GROUP BY month ORDER BY month",
                null)) {
            while (c.moveToNext()) out.put(periodRow(c));
            addClasses(out, "substr(t.day, 1, 7)", "", "9999");
        } catch (JSONException ignored) {
        }
        return out.toString();
    }

    /** Adds "city" and "road" to each period row that has trips with a split. */
    private void addClasses(JSONArray rows, String period, String fromDay, String toDay) throws JSONException {
        StringBuilder sql = new StringBuilder("SELECT ").append(period).append(" AS period");
        for (String col : CLASS_COLUMNS) sql.append(", SUM(k.").append(col).append(')');
        sql.append(" FROM trip_classes k JOIN trips t ON t.start_ms = k.start_ms")
                .append(" WHERE t.day >= ? AND t.day <= ? GROUP BY period");
        try (Cursor c = getReadableDatabase().rawQuery(sql.toString(), new String[]{fromDay, toDay})) {
            while (c.moveToNext()) {
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject row = rows.getJSONObject(i);
                    if (row.optString("period").equals(c.getString(0))) putClasses(row, c, 1);
                }
            }
        }
    }

    /** The trips' speed bins added up; "[]" when none of them has any. */
    String speedBinsJson(String fromDay) {
        TripBucket[] sum = TripBucket.bins();
        boolean any = false;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT k.speed_bins FROM trip_classes k JOIN trips t ON t.start_ms = k.start_ms"
                        + " WHERE t.day >= ? AND k.speed_bins IS NOT NULL",
                new String[]{fromDay == null ? "" : fromDay})) {
            while (c.moveToNext()) {
                JSONArray bins = new JSONArray(c.getString(0));
                for (int i = 0; i < Math.min(sum.length, bins.length()); i++) {
                    JSONObject o = bins.getJSONObject(i);
                    sum[i].km += o.optDouble("km", 0);
                    sum[i].ms += o.optLong("ms", 0);
                    sum[i].fuelL += o.optDouble("fuelL", 0);
                    sum[i].kwhOut += o.optDouble("kwhOut", 0);
                    sum[i].kwhIn += o.optDouble("kwhIn", 0);
                    sum[i].evKm += o.optDouble("evKm", 0);
                    sum[i].iceKm += o.optDouble("iceKm", 0);
                }
                any = true;
            }
            return any ? binsJson(sum).toString() : "[]";
        } catch (JSONException e) {
            return "[]";
        }
    }

    static String summaryJson(TripSummary s) {
        try {
            JSONObject o = new JSONObject();
            o.put("open", s.open);
            o.put("startMs", s.startMs);
            o.put("endMs", s.endMs);
            o.put("km", num(s.km));
            o.put("kmIntegrated", num(s.kmIntegrated));
            o.put("driveMs", s.driveMs);
            o.put("idleMs", s.idleMs);
            o.put("evKm", num(s.evKm));
            o.put("evMs", s.evMs);
            o.put("kwhOut", num(s.kwhOut));
            o.put("kwhIn", num(s.kwhIn));
            o.put("fuelL", num(s.fuelL));
            o.put("maxKmh", num(s.maxKmh));
            o.put("stops", s.stops);
            o.put("harshAccel", s.harshAccel);
            o.put("harshBrake", s.harshBrake);
            o.put("climbM", num(s.climbM));
            o.put("guided", s.guided ? 1 : 0);
            o.put("arrived", s.arrived ? 1 : 0);
            o.put("plannedKm", num(s.plannedKm));
            o.put("plannedS", s.plannedS);
            o.put("guidedKm", num(s.guidedKm));
            o.put("guidedS", s.guidedS);
            o.put("kmPerL", num(s.kmPerLitre()));
            o.put("kwhPer100Km", num(s.kwhPer100Km()));
            o.put("evShare", num(s.evShare()));
            o.put("avgKmh", num(s.avgMovingKmh()));
            o.put("fuelPctStart", num(s.fuelPctStart));
            o.put("fuelPctEnd", num(s.fuelPctEnd));
            o.put("socStart", num(s.socStart));
            o.put("socEnd", num(s.socEnd));
            o.put("city", classJson(s.city));
            o.put("road", classJson(s.road));
            o.put("speedBins", binsJson(s.speedBins));
            o.put("roadNow", s.roadNow);
            return o.toString();
        } catch (JSONException e) {
            return "";
        }
    }

    // ── helpers ────────────────────────────────────────────────────────────

    static String dayKey(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date(ms));
    }

    private static JSONObject tripRow(Cursor c) throws JSONException {
        JSONObject o = new JSONObject();
        long startMs = c.getLong(c.getColumnIndexOrThrow("start_ms"));
        o.put("startMs", startMs);
        o.put("endMs", c.getLong(c.getColumnIndexOrThrow("end_ms")));
        o.put("day", c.getString(c.getColumnIndexOrThrow("day")));
        for (String col : new String[]{"km", "km_integrated", "odo_start", "odo_end", "ev_km",
                "kwh_out", "kwh_in", "fuel_l", "max_kmh", "climb_m", "start_lat", "start_lon",
                "end_lat", "end_lon", "fuel_pct_start", "fuel_pct_end", "planned_km", "guided_km", "soc_start", "soc_end"}) {
            o.put(camel(col), real(c, c.getColumnIndexOrThrow(col)));
        }
        for (String col : new String[]{"drive_ms", "idle_ms", "ev_ms", "stops", "harsh_accel",
                "harsh_brake", "detail_kept", "guided", "arrived", "planned_s", "guided_s"}) {
            o.put(camel(col), c.getLong(c.getColumnIndexOrThrow(col)));
        }
        for (String col : new String[]{"start_place", "end_place", "start_city", "end_city", "snapshot_path", "snapshot_view"}) {
            String v = c.getString(c.getColumnIndexOrThrow(col));
            o.put(camel(col), v == null ? JSONObject.NULL : v);
        }
        double km = c.getDouble(c.getColumnIndexOrThrow("km"));
        double fuel = c.getDouble(c.getColumnIndexOrThrow("fuel_l"));
        double net = c.getDouble(c.getColumnIndexOrThrow("kwh_out")) - c.getDouble(c.getColumnIndexOrThrow("kwh_in"));
        o.put("kmPerL", fuel >= TripSummary.MIN_FUEL_FOR_RATIO_L ? km / fuel : JSONObject.NULL);
        o.put("kwhPer100Km", km >= 0.1 ? net * 100.0 / km : JSONObject.NULL);
        o.put("evShare", km >= 0.1 ? Math.min(1.0, c.getDouble(c.getColumnIndexOrThrow("ev_km")) / km) : JSONObject.NULL);
        return o;
    }

    private static JSONObject periodRow(Cursor c) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("period", c.getString(0));
        o.put("trips", c.getLong(1));
        double km = c.getDouble(2);
        double fuel = c.getDouble(4);
        double net = c.getDouble(5) - c.getDouble(6);
        o.put("km", km);
        o.put("driveMs", c.getLong(3));
        o.put("fuelL", fuel);
        o.put("kwhOut", c.getDouble(5));
        o.put("kwhIn", c.getDouble(6));
        o.put("evKm", c.getDouble(7));
        o.put("kmPerL", fuel >= TripSummary.MIN_FUEL_FOR_RATIO_L ? km / fuel : JSONObject.NULL);
        o.put("kwhPer100Km", km >= 0.1 ? net * 100.0 / km : JSONObject.NULL);
        return o;
    }

    private static String rawJson(TripSummary s) {
        try {
            JSONObject o = new JSONObject();
            JSONObject first = new JSONObject();
            for (Map.Entry<String, String> e : s.rawFirst.entrySet()) first.put(e.getKey(), e.getValue());
            JSONObject last = new JSONObject();
            for (Map.Entry<String, String> e : s.rawLast.entrySet()) last.put(e.getKey(), e.getValue());
            o.put("first", first);
            o.put("last", last);
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    /** org.json throws on NaN, and SQLite has no NaN: both become null. */
    // ── Range forecast check (RangeLedger.Store) ───────────────────────────

    @Override
    public RangeLedger.Cycle loadLatestCycle() {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, start_kind, soc0, oem0, hist0, odo0, ev_km, km, end_ms, end_kind, last_soc, last_oem,"
                        + " last_hist, samples, last_odo, km_at_odo, trip_start, trip_ev, trip_km, zero_from_km,"
                        + " sample_soc, sample_ev FROM range_cycles ORDER BY id DESC LIMIT 1", null)) {
            if (!c.moveToFirst()) return null;
            RangeLedger.Cycle r = new RangeLedger.Cycle();
            r.id = c.getLong(0);
            r.startKind = c.getString(1);
            r.soc0 = nan(c, 2);
            r.oem0 = nan(c, 3);
            r.hist0 = nan(c, 4);
            r.odo0 = nan(c, 5);
            r.evKm = zero(nan(c, 6));
            r.km = zero(nan(c, 7));
            r.endMs = c.isNull(8) ? 0 : c.getLong(8);
            r.endKind = c.isNull(9) ? null : c.getString(9);
            r.lastSoc = nan(c, 10);
            r.lastOem = nan(c, 11);
            r.lastHist = nan(c, 12);
            r.samples = c.getInt(13);
            r.lastOdo = nan(c, 14);
            r.kmAtOdo = zero(nan(c, 15));
            r.tripStart = c.isNull(16) ? 0 : c.getLong(16);
            r.tripEv = zero(nan(c, 17));
            r.tripKm = zero(nan(c, 18));
            r.zeroFromKm = nan(c, 19);
            r.sampleSoc = nan(c, 20);
            r.sampleEv = zero(nan(c, 21));
            return r;
        }
    }

    @Override
    public void saveCycle(RangeLedger.Cycle r) {
        ContentValues v = new ContentValues();
        v.put("id", r.id);
        v.put("start_kind", r.startKind);
        putReal(v, "soc0", r.soc0);
        putReal(v, "oem0", r.oem0);
        putReal(v, "hist0", r.hist0);
        putReal(v, "odo0", r.odo0);
        v.put("ev_km", r.evKm);
        v.put("km", r.km);
        if (r.endKind == null) {
            v.putNull("end_ms");
            v.putNull("end_kind");
        } else {
            v.put("end_ms", r.endMs);
            v.put("end_kind", r.endKind);
        }
        putReal(v, "last_soc", r.lastSoc);
        putReal(v, "last_oem", r.lastOem);
        putReal(v, "last_hist", r.lastHist);
        v.put("samples", r.samples);
        putReal(v, "last_odo", r.lastOdo);
        v.put("km_at_odo", r.kmAtOdo);
        v.put("trip_start", r.tripStart);
        v.put("trip_ev", r.tripEv);
        v.put("trip_km", r.tripKm);
        putReal(v, "zero_from_km", r.zeroFromKm);
        putReal(v, "sample_soc", r.sampleSoc);
        v.put("sample_ev", r.sampleEv);
        getWritableDatabase().insertWithOnConflict("range_cycles", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override
    public void addSample(long cycleId, RangeLedger.Sample s) {
        ContentValues v = new ContentValues();
        v.put("cycle_id", cycleId);
        v.put("t", s.t);
        putReal(v, "soc", s.soc);
        putReal(v, "ev_km", s.evKm);
        putReal(v, "km", s.km);
        putReal(v, "oem", s.oem);
        putReal(v, "hist", s.hist);
        getWritableDatabase().insert("range_samples", null, v);
    }

    @Override
    public void pruneCycles(int keep) {
        pruneCycles(getWritableDatabase(), keep);
    }

    static void pruneCycles(SQLiteDatabase db, int keep) {
        String cut = "(SELECT id FROM range_cycles ORDER BY id DESC LIMIT -1 OFFSET " + keep + ")";
        db.execSQL("DELETE FROM range_samples WHERE cycle_id IN " + cut);
        db.execSQL("DELETE FROM range_cycles WHERE id IN " + cut);
    }

    /**
     * The newest {@code limit} cycles, newest first. The newest also carries its
     * samples as [t, soc, evKm, km, oem, hist]: it is the one the page draws.
     */
    String rangeCyclesJson(int limit) {
        JSONArray out = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id, start_kind, soc0, oem0, hist0, ev_km, km, end_ms, end_kind, last_soc, last_oem, last_hist,"
                        + " samples FROM range_cycles ORDER BY id DESC LIMIT ?",
                new String[]{String.valueOf(Math.max(1, limit))})) {
            while (c.moveToNext()) {
                JSONObject o = new JSONObject();
                long id = c.getLong(0);
                o.put("id", id);
                o.put("start", c.getString(1));
                o.put("soc0", real(c, 2));
                o.put("oem0", real(c, 3));
                o.put("hist0", real(c, 4));
                o.put("evKm", real(c, 5));
                o.put("km", real(c, 6));
                o.put("endMs", c.isNull(7) ? JSONObject.NULL : c.getLong(7));
                o.put("end", c.isNull(8) ? JSONObject.NULL : c.getString(8));
                o.put("lastSoc", real(c, 9));
                o.put("lastOem", real(c, 10));
                o.put("lastHist", real(c, 11));
                o.put("samples", c.getInt(12));
                if (out.length() == 0) o.put("points", rangeSamples(id));
                out.put(o);
            }
        } catch (JSONException e) {
            return "[]";
        }
        return out.toString();
    }

    private JSONArray rangeSamples(long cycleId) throws JSONException {
        JSONArray pts = new JSONArray();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT t, soc, ev_km, km, oem, hist FROM range_samples WHERE cycle_id = ? ORDER BY t",
                new String[]{String.valueOf(cycleId)})) {
            while (c.moveToNext()) {
                JSONArray p = new JSONArray();
                p.put(c.getLong(0));
                for (int i = 1; i <= 5; i++) p.put(c.isNull(i) ? JSONObject.NULL : round(c.getDouble(i), 2));
                pts.put(p);
            }
        }
        return pts;
    }

    private static double nan(Cursor c, int col) {
        return c.isNull(col) ? Double.NaN : c.getDouble(col);
    }

    private static Object num(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? JSONObject.NULL : v;
    }

    private static Object real(Cursor c, int col) {
        return c.isNull(col) ? JSONObject.NULL : c.getDouble(col);
    }

    private static void putInt(ContentValues v, String key, int value) {
        if (value == TripSetting.UNKNOWN) v.putNull(key); else v.put(key, value);
    }

    private static int intOr(Cursor c, int col) {
        return c.isNull(col) ? TripSetting.UNKNOWN : c.getInt(col);
    }

    private static void putReal(ContentValues v, String key, double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) v.putNull(key); else v.put(key, value);
    }

    private static double zero(double v) {
        return Double.isNaN(v) || Double.isInfinite(v) ? 0 : v;
    }

    private static String camel(String snake) {
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char ch : snake.toCharArray()) {
            if (ch == '_') { up = true; continue; }
            b.append(up ? Character.toUpperCase(ch) : ch);
            up = false;
        }
        return b.toString();
    }
}
