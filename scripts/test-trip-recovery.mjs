// Exercise the Android store's SQL in memory. No device, route files or location data.
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {DatabaseSync} from 'node:sqlite';

const source = name => readFileSync(new URL('../app/src/main/java/com/havalh6/viewer/' + name + '.java', import.meta.url), 'utf8');
const store = source('TripStore').replace(/"\s*\+\s*"/g, '');
const recorder = source('TripRecorder');
const sql = prefix => {
    const start = store.indexOf('"' + prefix);
    assert(start >= 0, prefix);
    return store.slice(start + 1, store.indexOf('"', start + 1));
};

function checkClose(text) {
    const close = text.slice(text.indexOf('void insertTrip('), text.indexOf('void deleteOrphanPoints('));
    let position = -1;
    for (const step of ['db.beginTransaction()', 'v.put("route", route)',
        'db.insertWithOnConflict("trips", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1',
        'UPDATE days SET', 'db.delete("open_trip", null, null)', 'db.setTransactionSuccessful()', 'db.endTransaction()']) {
        const next = close.indexOf(step, position + 1);
        assert(next > position, step);
        position = next;
    }
}
checkClose(store);
assert.throws(() => checkClose(store.replace('db.delete("open_trip", null, null)', '')), assert.AssertionError);
assert.throws(() => checkClose(store.replace('CONFLICT_IGNORE', 'CONFLICT_REPLACE')), assert.AssertionError);
assert.throws(() => checkClose(store.replace('v.put("route", route)', '')), assert.AssertionError);
assert.match(store, /if \(!c\.moveToFirst\(\)\) return saved;[\s\S]*if \(needsRoute\) saveRoute\(saved.startMs, ROUTE_POINTS\);\s*clearCheckpoint\(\);\s*return null;/);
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
db.close();
