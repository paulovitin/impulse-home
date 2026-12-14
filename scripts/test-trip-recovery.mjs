// Exercise the Android store's SQL in memory. No device, route files or location data.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {DatabaseSync} from 'node:sqlite';

const source = name => readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/' + name + '.java', import.meta.url), 'utf8');
const store = source('TripStore').replace(/"\s*\+\s*"/g, '');
const recorder = source('TripRecorder');
const sql = (prefix, text = store) => {
    const start = text.indexOf('"' + prefix);
    assert(start >= 0, prefix);
    return text.slice(start + 1, text.indexOf('"', start + 1));
};

function checkClose(text) {
    const start = text.indexOf('void insertTrip(');
    const end = text.indexOf('\n    }', start);
    assert(start >= 0 && end > start);
    const close = text.slice(start, end);
    let position = -1;
    for (const step of ['db.beginTransaction()', 'v.put("route", route)',
        'db.insertWithOnConflict("trips", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1',
        'UPDATE days SET', 'finishCheckpoint(db, Checkpoint.Event.CLOSE, s.startMs)',
        'db.setTransactionSuccessful()', 'db.endTransaction()']) {
        const next = close.indexOf(step, position + 1);
        assert(next > position, step);
        position = next;
    }
    const finish = text.slice(text.indexOf('void finishCheckpoint('), text.indexOf('TripState loadCheckpoint('));
    assert(finish.includes('Checkpoint current = Checkpoint.read(db);'));
    assert.match(finish, /if \(current.transition\(event, startMs\) != current\) \{\s*db.delete\("open_trip", null, null\)/);
}
checkClose(store);
assert.throws(() => checkClose(store.replace('Checkpoint.Event.CLOSE', 'Checkpoint.Event.DISCARD')), assert.AssertionError);
assert.throws(() => checkClose(store.replace('db.delete("open_trip", null, null)', '')), assert.AssertionError);
assert.throws(() => checkClose(store.replace('CONFLICT_IGNORE', 'CONFLICT_REPLACE')), assert.AssertionError);
assert.throws(() => checkClose(store.replace('v.put("route", route)', '')), assert.AssertionError);
assert.match(store, /if \(!c\.moveToFirst\(\)\) return saved;[\s\S]*if \(needsRoute\) saveRoute\(saved.startMs, ROUTE_POINTS\);\s*finishCheckpoint\(getWritableDatabase\(\), Checkpoint.Event.ALREADY_COUNTED, saved.startMs\);\s*return null;/);
assert.match(recorder, /engine\.restore\(s\.loadCheckpoint\(\), now\(\)\)/);

const db = new DatabaseSync(':memory:');
for (const table of ['trips', 'days', 'open_trip', 'trip_points']) db.exec(sql('CREATE TABLE ' + table + ' ('));
const value = query => Object.values(db.prepare(query).get())[0];
const totals = () => [value('SELECT count(*) FROM trips'), value('SELECT coalesce(sum(trips),0) FROM days'),
    value('SELECT coalesce(sum(km),0) FROM days'), value('SELECT count(*) FROM open_trip')];
const route = '[[0,0],[0,1]]';
const insert = db.prepare('INSERT OR IGNORE INTO trips(start_ms,end_ms,day,km,route) VALUES (1,2,?,10,?)');
function close(path) {
    if (!insert.run('day', path).changes) return;
    db.prepare(sql('INSERT OR IGNORE INTO days')).run('day');
    db.prepare(sql('UPDATE days SET trips')).run(10, 100, 1, 2, 3, 4, 'day');
}
db.exec("INSERT INTO open_trip VALUES (1,'synthetic',1)");
db.exec('INSERT INTO trip_points(start_ms,t) VALUES (1,1)');

// Power loss immediately before commit leaves the original checkpoint and samples.
db.exec('BEGIN');
close(route);
db.exec('DELETE FROM open_trip');
db.exec('ROLLBACK');
assert.deepEqual(totals(), [0,0,0,1]);
assert.equal(value('SELECT count(*) FROM trip_points'), 1);
assert.equal(db.prepare(sql('SELECT route IS NULL FROM trips')).get(1), undefined);

// An older build committed the totals and was interrupted before saving the route.
// Retention must not discard the points, even if the trip is outside the newest 30.
close(null);
assert.deepEqual(totals(), [1,1,10,1]);
const prune = () => {
    for (const prefix of ['DELETE FROM trip_points WHERE start_ms IN', 'UPDATE trips SET detail_kept = 0']) {
        db.exec(sql(prefix) + 'SELECT 2)');
    }
};
prune();
assert.equal(value('SELECT detail_kept FROM trips'), 1);
assert.equal(value('SELECT count(*) FROM trip_points'), 1);
assert.equal(Object.values(db.prepare(sql('SELECT route IS NULL FROM trips')).get(1))[0], 1);
const update = db.prepare('UPDATE trips SET route = ? WHERE ' + sql('start_ms = ? AND route IS NULL'));
assert.equal(update.run(route, 1).changes, 1);
// A second interruption after rebuilding must not overwrite the recovered route.
assert.equal(update.run('[]', 1).changes, 0);
db.exec('DELETE FROM open_trip');
assert.deepEqual(totals(), [1,1,10,0]);
assert.equal(value('SELECT route FROM trips'), route);
prune();
assert.equal(value('SELECT count(*) FROM trip_points'), 0);
assert.equal(value('SELECT detail_kept FROM trips'), 0);
assert.equal(value('SELECT route FROM trips'), route);

// Replaying a closed summary must not contribute mileage twice.
close('[]');
assert.equal(value('SELECT route FROM trips'), route);
assert.deepEqual(totals(), [1,1,10,0]);
// A small export should seek IDs even in a long history. Test the plan
// independently of wall time, which includes Android's cursor and JSON costs.
db.exec(`WITH RECURSIVE ids(id) AS (VALUES(2) UNION ALL SELECT id+1 FROM ids WHERE id<10000)
         INSERT INTO trips(start_ms,end_ms,day,km) SELECT id,id+1,'day',10 FROM ids`);
const exportBody = store.slice(store.indexOf('ExportCount exportTrips('), store.indexOf('private static String csvRow('));
const selection = exportBody.match(/query \+= "([^"]+)" \+ android\.text\.TextUtils\.join/);
assert(selection && exportBody.includes('only.size() <= DETAIL_TRIPS'));
const select = sql('SELECT start_ms FROM trips', exportBody);
const order = sql(' ORDER BY start_ms', exportBody);
function checkSelection(predicate, ids) {
    const query = select + predicate + ids.map(() => '?').join(',') + ')' + order;
    const plan = db.prepare('EXPLAIN QUERY PLAN ' + query).all(...ids);
    assert(plan.some(row => row.detail.startsWith('SEARCH trips ')), JSON.stringify(plan));
    assert(!plan.some(row => row.detail.startsWith('SCAN ')), JSON.stringify(plan));
    assert.deepEqual(db.prepare(query).all(...ids).map(row => row.start_ms),
        ids.filter(id => id <= 10000).sort((a, b) => a - b));
}
for (const count of [1, 10, 30]) {
    checkSelection(selection[1], Array.from({length: count}, (_, i) => 10000 - i * 3));
}
checkSelection(selection[1], [3, 10001, 1]);
assert.throws(() => checkSelection(' WHERE +start_ms IN (', [9999]), assert.AssertionError);
db.close();

// A shared copy may contain different trips from the same day. Every ordered
// pair of subsets of three trips includes empty, overlapping and disjoint copies.
const backup = source('PersistBackup').replace(/"\s*\+\s*"/g, '');
function mergeStatements(text) {
    // The SQLite fixture executes the SQL below. Check separately that the
    // Android merge actually calls the rollup before the transaction commits.
    const absorb = text.slice(text.indexOf('void absorb('), text.indexOf('void rebuildDays('));
    const rollup = text.slice(text.indexOf('void rebuildDays('));
    const mergeTrips = sql('INSERT OR IGNORE INTO trips SELECT', absorb);
    const clearDays = sql('DELETE FROM days', rollup);
    const rebuild = sql('INSERT INTO days (day, trips', rollup);
    const call = absorb.indexOf('rebuildDays(db);');
    assert(absorb.indexOf(mergeTrips) < call && call < absorb.indexOf('db.setTransactionSuccessful()'));
    assert(rollup.indexOf(clearDays) < rollup.indexOf(rebuild));
    return {mergeTrips, clearDays, rebuild};
}
const {mergeTrips, clearDays, rebuild} = mergeStatements(backup);
assert.throws(() => mergeStatements(backup.replace('rebuildDays(db);', '')), assert.AssertionError);

function checkMerge(union, aggregate) {
    const history = new DatabaseSync(':memory:');
    try {
        history.exec("ATTACH DATABASE ':memory:' AS src");
        const trips = sql('CREATE TABLE trips (');
        history.exec(trips);
        history.exec(trips.replace('CREATE TABLE trips', 'CREATE TABLE src.trips'));
        history.exec(sql('CREATE TABLE days ('));
        const columns = 'start_ms,end_ms,day,km,drive_ms,fuel_l,kwh_out,kwh_in,ev_km';
        const insert = schema => history.prepare(`INSERT INTO ${schema}.trips (${columns}) VALUES (?,?,?,?,?,?,?,?,?)`);
        const local = insert('main'), shared = insert('src');
        const rows = [
            [1, 2, 'a', 1, 10, 2, 3, 4, 5],
            [3, 4, 'a', 2, 20, 3, 4, 5, 6],
            [5, 6, 'b', 4, 40, null, null, null, null],
        ];
        const readTrips = history.prepare(`SELECT ${columns} FROM main.trips ORDER BY start_ms`);
        const readDays = history.prepare('SELECT * FROM days ORDER BY day');
        for (let a = 0; a < 8; a++) for (let b = 0; b < 8; b++) {
            history.exec("DELETE FROM main.trips; DELETE FROM src.trips; DELETE FROM days; INSERT INTO days(day) VALUES ('stale')");
            const expectedTrips = [], expectedDays = new Map();
            rows.forEach((row, i) => {
                const inLocal = a & (1 << i), inShared = b & (1 << i);
                if (!inLocal && !inShared) return;
                // A copy with a different end time distinguishes local precedence
                // from replacement even when the daily energy totals agree.
                const copy = row.slice();
                copy[1] += 100;
                if (inLocal) local.run(...row);
                if (inShared) shared.run(...copy);
                expectedTrips.push(inLocal ? row : copy);
                const day = row[2];
                if (!expectedDays.has(day)) expectedDays.set(day, [day, 0, 0, 0, 0, 0, 0, 0]);
                const total = expectedDays.get(day);
                total[1]++;
                row.slice(3).forEach((n, j) => { total[2 + j] += n ?? 0; });
            });
            for (let pass = 0; pass < 2; pass++) {
                history.exec(union);
                history.exec(clearDays);
                history.exec(aggregate);
                const scenario = `masks ${a},${b} pass ${pass}`;
                assert.deepEqual(readTrips.all().map(Object.values), expectedTrips, `trips ${scenario}`);
                assert.deepEqual(readDays.all().map(Object.values), [...expectedDays.values()], `days ${scenario}`);
            }
        }
    } finally {
        history.close();
    }
}
checkMerge(mergeTrips, rebuild);
assert.throws(() => checkMerge(mergeTrips + ' WHERE 0', rebuild), assert.AssertionError);
assert.throws(() => checkMerge(mergeTrips.replace('OR IGNORE', 'OR REPLACE'), rebuild), assert.AssertionError);
assert.throws(() => checkMerge(mergeTrips, rebuild.replace('SUM(km)', 'MAX(km)')), assert.AssertionError);
