package com.example.travelguide.itinerary;

import android.content.Context;
import android.database.sqlite.SQLiteException;

import java.util.List;
import java.util.Set;

final class ItineraryVisitStoreCheck {
    static void run(Context context) {
        String database = "trip-visits-test-" + System.nanoTime() + ".db";
        try {
            var a = new ItineraryRoute.Stop("A", "同名地点", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "同名地点", 120.17, 30.26);
            var c = new ItineraryRoute.Stop("C", "另一地点", 120.20, 30.27);
            var route = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
            long first, second;
            try (var store = new DeviceItineraryStore(context, database)) {
                store.save("first", "", "original snapshot", false, route);
                first = store.list().get(0).id;
                store.save("second", "", "second snapshot", false, route);
                second = store.list().get(0).id;
                store.save("old text", "", "text only", false);
                var old = store.list().get(0);
                require(store.setVisited(old.id, route.toJson(), "A", true) == null, "no marks on text-only trips");
                require(store.visits(first).isEmpty(), "old database starts with no visit marks");
                require(store.setVisited(first, route.toJson(), "bad", true) == null, "unknown place must be rejected");
                require(store.setVisited(first, route.toJson(), "A", true).equals(Set.of("A")), "mark A");
                require(store.setVisited(first, route.toJson(), "A", true).equals(Set.of("A")), "repeat mark is idempotent");
                require(store.visits(second).isEmpty(), "same POI ID must be isolated by itinerary");
            }
            var reordered = route.move(1, 0);
            var replaced = reordered.replace(1, c);
            try (var store = new DeviceItineraryStore(context, database)) {
                require(store.visits(first).equals(Set.of("A")), "visit survives reopening the database");
                require(store.updateRoute(first, route.toJson(), reordered), "order changes");
                require(store.visits(first).equals(Set.of("A")), "order changes retain place IDs");
                require(store.setVisited(first, route.toJson(), "B", true) == null, "stale route must not write");
                store.getWritableDatabase().execSQL("CREATE TRIGGER visits_test_fail BEFORE DELETE ON trip_visits"
                    + " BEGIN SELECT RAISE(ABORT, 'test storage failure'); END");
                try {
                    store.updateRoute(first, reordered.toJson(), replaced);
                    throw new AssertionError("expected storage failure during visit cleanup");
                } catch (SQLiteException expected) {
                    require(store.get(first).routeJson.equals(reordered.toJson()), "route rolls back with cleanup failure");
                    require(store.visits(first).equals(Set.of("A")), "failed write does not erase progress");
                }
                store.getWritableDatabase().execSQL("DROP TRIGGER visits_test_fail");
                require(store.updateRoute(first, reordered.toJson(), replaced), "replace visited place");
                require(store.visits(first).isEmpty(), "removed place is cleared");
                require(store.updateRoute(first, replaced.toJson(), route), "bring original place back");
                require(store.visits(first).isEmpty(), "re-introduced place does not restore an old mark");
                require(store.get(first).snapshot.equals("original snapshot"), "planner snapshot unchanged");
                require(store.setVisited(first, route.toJson(), "B", true).equals(Set.of("B")), "mark B");
                require(store.setVisited(first, route.toJson(), "B", false).isEmpty(), "undo B");
                require(store.setVisited(second, route.toJson(), "A", true).equals(Set.of("A")), "mark separate trip");
                store.getWritableDatabase().delete("trips", "id=?", new String[]{Long.toString(second)});
                require(store.visits(second).isEmpty(), "deleting a trip removes its marks");
            }
            try (var store = new DeviceItineraryStore(context, database)) {
                require(store.visits(first).isEmpty(), "undo survives reopening the database");
            }
        } finally {
            context.deleteDatabase(database);
        }
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private ItineraryVisitStoreCheck() { }
}
