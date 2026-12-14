package com.havalh6.viewer;

import android.content.Context;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;

/** Uses the recorder's schema and transaction on Android SQLite, with synthetic data only. */
final class NativeTripRecoveryCheck {
    static void verify(Context context) {
        try (TripStore store = new TripStore(context, null)) {
            SQLiteDatabase db = store.getWritableDatabase();
            check(":memory:".equals(db.getPath()), "O banco da simulação deve estar em memória");
            TripState state = new TripState();
            state.open = true;
            state.startMs = 1000;
            store.saveCheckpoint(state.encode(), 2000);
            db.execSQL("INSERT INTO trip_points(start_ms,t,lat,lon) VALUES(1000,2000,1.5,2.5)");
            TripSummary summary = new TripSummary(state, 3000, 10);

            // Simulate losing the uncommitted transaction just before a successful close.
            db.beginTransaction();
            try {
                store.insertTrip(summary);
                check(count(db, "open_trip") == 0 && count(db, "days") == 1,
                        "O resumo e a remoção do ponto de retomada devem estar na mesma transação");
            } finally {
                db.endTransaction();
            }
            check(count(db,"days") == 0 && count(db,"trips") == 0 && count(db,"trip_points") == 1,
                    "A reversão deve preservar apenas a amostra e a viagem em aberto");
            TripState restored = store.loadCheckpoint();
            check(restored != null && restored.open && restored.startMs == 1000, "Viagem em aberto perdida");
            store.insertTrip(summary);
            String route = DatabaseUtils.stringForQuery(db, "SELECT route FROM trips", null);
            check(route.contains("[1.5,2.5,") && count(db, "open_trip") == 0, "Rota ausente no fechamento");

            // Older versions could leave a committed summary with a checkpoint but no route.
            db.execSQL("UPDATE trips SET route=NULL");
            store.saveCheckpoint(state.encode(), 2000);
            check(store.loadCheckpoint() == null && count(db, "open_trip") == 0, "Viagem encerrada reaberta");
            check(route.equals(DatabaseUtils.stringForQuery(db, "SELECT route FROM trips", null)),
                    "Não recuperou a rota legada");
            db.execSQL("DELETE FROM trip_points");
            store.insertTrip(new TripSummary(state, 4000, 20));
            check(count(db,"trips") == 1 && DatabaseUtils.longForQuery(db,
                    "SELECT COUNT(*) FROM days WHERE trips=1 AND km=10", null) == 1
                    && route.equals(DatabaseUtils.stringForQuery(db, "SELECT route FROM trips", null)),
                    "Fechar novamente duplicou totais ou substituiu a rota");
        }
    }

    private static long count(SQLiteDatabase db, String table) {
        return DatabaseUtils.queryNumEntries(db, table);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
