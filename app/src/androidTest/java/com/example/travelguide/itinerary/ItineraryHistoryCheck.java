package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.travelguide.MainActivity;
import com.example.travelguide.accounts.AccountActivity;
import com.example.travelguide.accounts.AccountStore;
import com.example.travelguide.places.LocalTravelChecks;
import com.example.travelguide.places.PlacesActivity;
import com.example.travelguide.ui.TravelUi;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * History isolation check. Runs against its own throwaway database, deleted
 * before and after, so it is rerunnable on any device and never touches real
 * accounts or leaves a logged-in test account behind.
 *
 * Passing -e seed_username/-e seed_password instead explicitly registers (or
 * logs into) that account in the real database; CI uses this to establish the
 * login its UI flow needs, rather than relying on this check's side effects.
 */
public final class ItineraryHistoryCheck extends Instrumentation {
    private static final String TEST_DATABASE = "travel_accounts_history_check.db";
    private static final String GUEST_TEST_DATABASE = "device_itineraries_history_check.db";
    private Bundle arguments;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args;
        start();
    }

    @Override public void onStart() {
        Bundle report = new Bundle();
        try {
            String seedUser = arguments == null ? null : arguments.getString("seed_username");
            if (arguments != null && "true".equals(arguments.getString("map_draft"))) {
                new MapDraftFlowCheck(this).run();
                report.putString("result", "PASS_MAP_DRAFT_CONVERSATION");
            } else if (arguments != null && "true".equals(arguments.getString("centered_icons"))) {
                checkCenteredChatIcons(getTargetContext());
                report.putString("result", "PASS_CENTERED_ACTION_ICONS");
            } else if (seedUser != null) {
                seedLogin(seedUser, arguments.getString("seed_password", ""));
                report.putString("result", "PASS_SEED_LOGIN");
            } else {
                checkIsolation();
                report.putString("result", "PASS_HISTORY_ISOLATION PASS_PIN_IMPORT_AND_PHOTO_NOTE PASS_NOTE_EXCHANGE PASS_ROUTE_MIGRATION PASS_ITINERARY_VISITS PASS_ITINERARY_FILE_COPY PASS_MULTI_DAY_LAYOUT PASS_HISTORY_PAGING PASS_HISTORY_DATE_ORDER PASS_READONLY_DAY_ROUTE PASS_SAVE_OPERATION_DEDUPE PASS_SECONDARY_BACK PASS_HISTORY_LOADED_PAGES PASS_CENTERED_ACTION_ICONS");
            }
            finish(Activity.RESULT_OK, report);
        } catch (Exception | AssertionError error) {
            report.putString("error", error.toString());
            finish(Activity.RESULT_CANCELED, report);
        }
    }

    private void seedLogin(String username, String password) throws Exception {
        char[] secret = password.toCharArray();
        try (AccountStore accounts = new AccountStore(getTargetContext())) {
            try {
                accounts.register(username, secret, "CI 预览");
            } catch (AccountStore.AccountException exists) {
                accounts.login(username, secret);
            }
        } finally {
            Arrays.fill(secret, '\0');
        }
    }

    private void checkIsolation() throws Exception {
        Context context = getTargetContext();
        context.deleteDatabase(TEST_DATABASE);
        char[] password = randomPassword();
        String suffix = Long.toString(System.nanoTime(), 36).replace("-", "a");
        String first = "demo" + suffix;
        String second = "other" + suffix;
        try {
            try (AccountStore accounts = new AccountStore(context, TEST_DATABASE)) {
                require(accounts.getActiveAccount() == null, "test database must start signed out");
                try {
                    accounts.saveItinerary("未登录", "", "not saved", true);
                    throw new AssertionError("guest must not save");
                } catch (AccountStore.AccountException expected) {
                    require(accounts.listItineraries().isEmpty(), "guest history must be empty");
                }
                accounts.register(first, password, "测试旅伴");
                accounts.saveItinerary("测试种子", "半天", "09:00 测试地点", true);
                accounts.saveItinerary("测试种子", "半天", "09:00 测试地点", true);
                require(accounts.listItineraries().size() == 1,
                    "saving the same itinerary twice must not duplicate history");
            }
            try (AccountStore accounts = new AccountStore(context, TEST_DATABASE)) {
                List<ItineraryEntry> one = accounts.listItineraries();
                require(one.size() == 1 && one.get(0).demo && one.get(0).snapshot.equals("09:00 测试地点"),
                    "snapshot must survive reopen");
                AccountStore.Account alternative = accounts.register(second, password, "第二个测试账号");
                require(accounts.listItineraries().isEmpty(), "B must not see A history");
                accounts.saveItinerary("B", "", "B only", true);
                require(accounts.listItineraries().size() == 1, "B can read its own history");
                accounts.logout(alternative.id);
                require(accounts.listItineraries().isEmpty(), "signed-out history must be empty");
                AccountStore.Account original = accounts.login(first, password);
                require(accounts.listItineraries().size() == 1
                    && accounts.listItineraries().get(0).title.equals("测试种子"), "A must not see B history");
                accounts.logout(original.id);
            }
            context.deleteDatabase(GUEST_TEST_DATABASE);
            try (DeviceItineraryStore guest = new DeviceItineraryStore(context, GUEST_TEST_DATABASE)) {
                require(guest.list().isEmpty(), "guest must not see legacy profiles");
                guest.save("guest route", "half day", "09:00 test", true);
            }
            try (DeviceItineraryStore guest = new DeviceItineraryStore(context, GUEST_TEST_DATABASE)) {
                require(guest.list().size() == 1 && guest.list().get(0).title.equals("guest route"),
                    "guest history must survive reload without signing in");
            } finally {
                context.deleteDatabase(GUEST_TEST_DATABASE);
            }
            checkHistoryPaging(context);
            checkHistoryDaySnapshot(context);
            checkImportedOldTripsKeepDateOrder(context);
            checkHistoryLoadedPagesRetained(context);
            checkSaveOperationDedupe(context);
            LocalTravelChecks.run(context);
            checkRouteMigration(context);
            ItineraryVisitStoreCheck.run(context);
            checkDayLayout(context);
            checkReadOnlyRoute(context);
            checkSecondaryBack(context);
            checkCenteredChatIcons(context);
            checkMapSearchSupersedesTab(context);
            checkFileCopy(context);
        } finally {
            Arrays.fill(password, '\0');
            context.deleteDatabase(TEST_DATABASE);
        }
    }

    private static void checkHistoryDaySnapshot(Context context) {
        String database = "history-snapshot-" + System.nanoTime() + ".db";
        try (DeviceItineraryStore store = new DeviceItineraryStore(context, database)) {
            ItineraryRoute.Stop a = new ItineraryRoute.Stop("A", "断桥", 120.02, 30.22);
            ItineraryRoute.Stop b = new ItineraryRoute.Stop("B", "苏堤", 120.14, 30.22);
            ItineraryRoute.Stop c = new ItineraryRoute.Stop("C", "灵隐", 120.20, 30.22);
            ItineraryRoute.Stop d = new ItineraryRoute.Stop("D", "龙井", 120.10, 30.22);
            ItineraryRoute oldRoute = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));
            store.save(oldRoute.title(), "", "test", false, oldRoute);
            DeviceItineraryStore.Entry old = store.listHistory().get(0);
            require(Boolean.FALSE.equals(old.historyScheduled) && old.historyLayout == null,
                "old snapshot records no schedule before its lazy table exists");
            ItineraryRoute newRoute = oldRoute.replace(0, d);
            require(store.updateRoute(old.id, old.routeJson, newRoute), "route edit committed");
            ItineraryDayStore.State loaded = ItineraryDayStore.load(store, old.id);
            ItineraryDays days = loaded.days.add("第二天", null, newRoute).move("C", 1, newRoute);
            require(ItineraryDayStore.save(store, loaded, days, false) == ItineraryDayStore.Result.SAVED,
                "day layout committed after route edit");
            // The card needs no visit marks; a broken visit schema
            // cannot prevent the matching route/layout from loading.
            SQLiteDatabase db = store.getWritableDatabase();
            db.execSQL("CREATE TABLE trip_visits (unused TEXT)");
            DeviceItineraryStore.Entry fresh = store.listHistoryFrom(old.id, old.createdAt).get(0);
            require(fresh.stopNames().equals(List.of("龙井", "苏堤", "灵隐"))
                    && Boolean.TRUE.equals(fresh.historyScheduled)
                    && fresh.historyLayout.days.get(0).stopIds.equals(List.of("D", "B"))
                    && old.stopNames().equals(List.of("断桥", "苏堤", "灵隐"))
                    && Boolean.FALSE.equals(old.historyScheduled),
                "each read holds its own route and matching schedule");
            store.save("newer", "", "test", true);
            DeviceItineraryStore.Entry cursor = store.listHistory().get(0);
            require(store.listHistoryBefore(cursor).get(0).historyLayout.days.get(0).stopIds.equals(List.of("D", "B")),
                "older page uses the same coherent read");

            db.execSQL("DROP TRIGGER trip_day_layout_protect");
            db.execSQL("DROP TRIGGER trip_day_layout_delete");
            db.execSQL("DROP TABLE trip_day_layouts");
            db.execSQL("CREATE TABLE trip_day_layouts (trip_id INTEGER PRIMARY KEY)");
            DeviceItineraryStore.Entry degraded = store.listHistoryFrom(old.id, old.createdAt).get(1);
            require(degraded.id == old.id && degraded.stopNames().equals(fresh.stopNames())
                    && degraded.historyScheduled == null && degraded.historyLayout == null,
                "layout query failure leaves the trip visible, schedule unknown");
        } finally {
            context.deleteDatabase(database);
        }
    }

    /**
     * Issue #98: past the 60-row first page the oldest trips must stay reachable
     * (count exact, older page loadable, oldest still openable/exportable).
     */
    private static void checkHistoryPaging(Context context) throws Exception {
        String database = "history-paging-" + System.nanoTime() + ".db";
        try (DeviceItineraryStore store = new DeviceItineraryStore(context, database)) {
            for (int i = 1; i <= 62; i++) {
                store.save("trip " + i, "", "snapshot " + i, true);
                if (i >= 59)
                    require(store.count() == i, "count must stay exact past one page: " + i);
            }
            List<DeviceItineraryStore.Entry> firstPage = store.list();
            require(firstPage.size() == 60 && firstPage.get(0).id == 62
                    && firstPage.get(59).id == 3,
                "first page keeps the newest 60");
            List<DeviceItineraryStore.Entry> older = store.listBefore(firstPage.get(59));
            require(older.size() == 2 && older.get(0).id == 2 && older.get(1).id == 1
                    && older.get(1).title.equals("trip 1"),
                "older page reaches the first trip saved");
            require(store.listBefore(older.get(1)).isEmpty(), "no page before the oldest trip");
            DeviceItineraryStore.Entry oldest = store.get(1);
            require(oldest != null && oldest.snapshot.equals("snapshot 1")
                    && ItineraryExchange.decode(ItineraryExchange.encode(oldest.forExchange()))
                        .title.equals("trip 1"),
                "oldest trip still opens and exports past one page");
            // Issue #149: refreshing the loaded interval (here ids 2..62)
            // re-reads exactly that interval; a save and a delete meanwhile
            // are reflected once each, with no duplicate or skipped rows.
            List<DeviceItineraryStore.Entry> loaded = store.listLoadedFrom(older.get(0));
            require(loaded.size() == 61 && loaded.get(0).id == 62
                    && loaded.get(60).id == 2,
                "loaded interval re-reads past one page");
            store.save("trip 63", "", "snapshot 63", true);
            store.getWritableDatabase().delete("trips", "id = ?", new String[]{"62"});
            loaded = store.listLoadedFrom(older.get(0));
            require(loaded.size() == 61 && loaded.get(0).id == 63
                    && loaded.get(1).id == 61 && loaded.get(60).id == 2
                    && loaded.stream().mapToLong(e -> e.id).distinct().count() == 61
                    && store.count() == 62,
                "refresh after save+delete keeps the interval exact");
            require(store.listLoadedFrom(oldest).size() == 62,
                "interval anchored at the oldest trip covers all history");
        } finally {
            context.deleteDatabase(database);
        }
    }

    /**
     * Issue #200: importing old trips keeps their original dates, so history
     * must page by that date, not by insertion id. A December save followed
     * by 60 imported October trips keeps December on the first page; only
     * the oldest October trip waits behind 「加载更早行程」, with no row
     * duplicated or skipped across pages and same-timestamp ties stable.
     */
    private static void checkImportedOldTripsKeepDateOrder(Context context) throws Exception {
        String database = "history-date-order-" + System.nanoTime() + ".db";
        long october = 1_760_000_000_000L, december = 1_765_000_000_000L;
        try (DeviceItineraryStore store = new DeviceItineraryStore(context, database)) {
            store.save("december", "", "snapshot december", true);
            long decemberId = store.list().get(0).id;
            store.getWritableDatabase().execSQL(
                "UPDATE trips SET created_at = ? WHERE id = ?",
                new Object[]{december, decemberId});
            for (int i = 0; i < 60; i++)
                store.importCopy(new ItineraryExchange.Trip("october " + i, "",
                    "snapshot october " + i, true, october + i, false, null));
            require(store.count() == 61, "import keeps every trip");
            List<DeviceItineraryStore.Entry> firstPage = store.list();
            require(firstPage.size() == 60 && firstPage.get(0).id == decemberId
                    && firstPage.get(0).createdAt == december,
                "newest original date heads the first page after importing old trips");
            for (int i = 1; i < firstPage.size(); i++)
                require(firstPage.get(i - 1).createdAt >= firstPage.get(i).createdAt,
                    "first page dates descend");
            List<DeviceItineraryStore.Entry> older = store.listBefore(firstPage.get(59));
            require(older.size() == 1 && older.get(0).title.equals("october 0"),
                "older page holds only the oldest imported trip");
            require(java.util.stream.Stream.concat(firstPage.stream(), older.stream())
                    .mapToLong(e -> e.id).distinct().count() == 61,
                "no duplicates or gaps across date-ordered pages");
            require(store.listLoadedFrom(firstPage.get(59)).size() == 60,
                "loaded interval refresh keeps the first page (#149)");
            store.importCopy(new ItineraryExchange.Trip("september", "",
                "snapshot september", true, october - 1, false, null));
            require(store.listLoadedFrom(firstPage.get(59)).size() == 60
                    && store.listBefore(firstPage.get(59)).size() == 2,
                "an older import stays behind the older page, still reachable");
            store.importCopy(new ItineraryExchange.Trip("tie first", "",
                "snapshot tie", true, december + 1, false, null));
            store.importCopy(new ItineraryExchange.Trip("tie second", "",
                "snapshot tie", true, december + 1, false, null));
            List<DeviceItineraryStore.Entry> ties = store.list();
            require(ties.get(0).title.equals("tie second")
                    && ties.get(1).title.equals("tie first")
                    && ties.get(0).id > ties.get(1).id,
                "same-timestamp trips break ties by id, newest first");
        } finally {
            context.deleteDatabase(database);
        }
    }

    /**
     * Issue #149: after 「加载更早行程」 expands past the first page, leaving
     * for a detail page and coming back (onResume → refresh) must keep the
     * loaded older page and the scroll position instead of snapping back to
     * the newest 60. A cover activity stands in for the detail page (same
     * pause/resume cycle); a trip saved while covered proves the refresh
     * actually landed and must not push the oldest loaded trip out. Seeds
     * the default store (the page reads it directly) and deletes its rows
     * afterwards; the seeded 61 are the newest, so this also holds on a
     * device that already has older history.
     */
    private void checkHistoryLoadedPagesRetained(Context context) {
        String prefix = "旧页保留" + Long.toString(System.nanoTime(), 36).replace("-", "a") + "-";
        String oldest = prefix + "01", newest = prefix + "61", added = prefix + "62";
        Activity history = null, cover = null;
        try {
            try (DeviceItineraryStore store = new DeviceItineraryStore(context)) {
                for (int i = 1; i <= 61; i++)
                    store.save(prefix + String.format("%02d", i), "", "snapshot " + i, true);
            }
            history = startActivitySync(new Intent(context, ItineraryHistoryActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            Activity page = history;
            waitFor(page, v -> v instanceof TextView
                    && ((TextView) v).getText().toString().startsWith("加载更早行程"),
                "first screen offers the older page");
            require(find(page, v -> v instanceof TextView
                    && ((TextView) v).getText().toString().contains(oldest)) == null,
                "first open still loads only the newest page");
            View more = find(page, v -> v instanceof TextView
                && ((TextView) v).getText().toString().startsWith("加载更早行程"));
            runOnMainSync(() -> require(more.performClick(), "load older page"));
            waitFor(page, v -> v instanceof TextView
                    && ((TextView) v).getText().toString().contains(oldest),
                "older page shows the oldest seeded trip");
            // Park the list partway down, as when opening an old trip's detail.
            View found = find(page, v -> v instanceof ScrollView);
            require(found instanceof ScrollView, "history list scrolls");
            ScrollView scroll = (ScrollView) found;
            runOnMainSync(() -> scroll.scrollTo(0, 3_000));
            SystemClock.sleep(300);
            int parkedY = scroll.getScrollY();
            require(parkedY > 0, "history list scrolled before leaving");
            String visibleBefore = firstVisibleSeededTitle(page, scroll, prefix);
            require(visibleBefore != null, "a seeded record is visible before leaving");
            cover = startActivitySync(new Intent(context, AccountActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitFor(cover, v -> "返回".equals(String.valueOf(v.getContentDescription())),
                "cover page opens over history");
            try (DeviceItineraryStore store = new DeviceItineraryStore(context)) {
                store.save(added, "", "snapshot 62", true);
            }
            Activity openCover = cover;
            runOnMainSync(openCover::finish);
            cover = null;
            // The new trip appearing proves the onResume refresh rendered.
            waitFor(page, v -> v instanceof TextView
                    && ((TextView) v).getText().toString().contains(added),
                "refresh after return shows the trip saved while away");
            require(find(page, v -> v instanceof TextView
                    && ((TextView) v).getText().toString().contains(oldest)) != null,
                "returning keeps the loaded older page (#149)");
            require(find(page, v -> v instanceof TextView
                    && ((TextView) v).getText().toString().contains(newest)) != null,
                "returning keeps the first page too");
            SystemClock.sleep(300);
            // #729: the trip saved while away sits above the visible
            // record, so keeping that record in view moves the pixel
            // offset down by the inserted card instead of keeping the
            // old coordinate (which would show a different record).
            String visibleAfter = firstVisibleSeededTitle(page, scroll, prefix);
            require(visibleBefore.equals(visibleAfter),
                "returning keeps the visible record: before=" + visibleBefore
                    + " after=" + visibleAfter);
            require(scroll.getScrollY() > parkedY,
                "insert above shifts the offset: parked=" + parkedY
                    + " now=" + scroll.getScrollY());
        } finally {
            if (cover != null) {
                Activity open = cover;
                runOnMainSync(open::finish);
            }
            if (history != null) {
                Activity open = history;
                runOnMainSync(open::finish);
            }
            try (DeviceItineraryStore store = new DeviceItineraryStore(context)) {
                store.getWritableDatabase().delete("trips", "title LIKE ?",
                    new String[]{prefix + "%"});
            }
        }
    }

    /**
     * Issue #115: dedupe is per save operation, not per content. Two
     * independent plans that happen to produce identical trips each keep
     * their own history row and creation time; retrying the same plan's
     * save (e.g. after rotation dropped the callback) stays one row; a
     * save that did not land for this content must not report success.
     */
    private static void checkSaveOperationDedupe(Context context) {
        String database = "save-operation-dedupe-" + System.nanoTime() + ".db";
        try {
            var a = new ItineraryRoute.Stop("A", "西湖", 120.15, 30.24);
            ItineraryRoute route = ItineraryRoute.ordered(List.of(a), List.of("A"));
            try (DeviceItineraryStore store = new DeviceItineraryStore(context, database)) {
                require(store.saveOnce("plan-1", "西湖", "半天", "09:00 西湖", false, route)
                        == DeviceItineraryStore.SaveResult.INSERTED,
                    "first plan inserts");
                long firstId = store.list().get(0).id;
                // Simulate the first save having happened a day earlier.
                long dayAgo = System.currentTimeMillis() - 86_400_000L;
                store.getWritableDatabase().execSQL(
                    "UPDATE trips SET created_at = ? WHERE id = ?",
                    new Object[]{dayAgo, firstId});
                require(store.saveOnce("plan-2", "西湖", "半天", "09:00 西湖", false, route)
                        == DeviceItineraryStore.SaveResult.INSERTED,
                    "independent identical plan must insert its own row");
                require(store.count() == 2, "two independent plans keep two history rows");
                var rows = store.list();
                require(rows.get(0).id != firstId && rows.get(0).createdAt > dayAgo
                        && rows.get(1).id == firstId && rows.get(1).createdAt == dayAgo,
                    "each row keeps its own creation time");
                require(store.saveOnce("plan-2", "西湖", "半天", "09:00 西湖", false, route)
                        == DeviceItineraryStore.SaveResult.ALREADY_SAVED
                        && store.count() == 2,
                    "retrying the same plan's save must not duplicate it");
                require(store.containsOperation("plan-1") && store.containsOperation("plan-2")
                        && !store.containsOperation("plan-3"),
                    "reconcile checks the save operation, not the content");
                // Same operation ID but different content: the earlier save
                // landed for other content, so this must not report saved.
                var conflict = store.saveOnce("plan-2", "西湖", "半天", "10:00 西湖", false, route);
                require(conflict == DeviceItineraryStore.SaveResult.CONFLICT
                        && !conflict.isSaved() && store.count() == 2,
                    "conflicting retry is a failure, not a saved trip");
                require(DeviceItineraryStore.SaveResult.INSERTED.isSaved()
                        && DeviceItineraryStore.SaveResult.ALREADY_SAVED.isSaved(),
                    "inserted and already-saved retries both count as saved");
                try {
                    store.saveOnce(" ", "西湖", "半天", "09:00 西湖", false, route);
                    throw new AssertionError("blank operation id must be rejected");
                } catch (IllegalArgumentException expected) {
                    require(store.count() == 2, "rejected save writes nothing");
                }
            }
            // A v2 database (no operation column) migrates without losing rows.
            String legacy = "save-operation-v2-" + System.nanoTime() + ".db";
            try {
                try (SQLiteDatabase v2 = context.openOrCreateDatabase(legacy, Context.MODE_PRIVATE, null)) {
                    v2.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                        + " title TEXT NOT NULL, preferences TEXT NOT NULL, snapshot TEXT NOT NULL,"
                        + " is_demo INTEGER NOT NULL CHECK(is_demo IN (0,1)), created_at INTEGER NOT NULL,"
                        + " route_json TEXT, route_edited INTEGER NOT NULL DEFAULT 0 CHECK(route_edited IN (0,1)))");
                    v2.execSQL("INSERT INTO trips (title, preferences, snapshot, is_demo, created_at) "
                        + "VALUES ('西湖', '半天', '09:00 西湖', 0, 12345)");
                    v2.setVersion(2);
                }
                try (DeviceItineraryStore store = new DeviceItineraryStore(context, legacy)) {
                    require(store.count() == 1 && store.list().get(0).createdAt == 12345,
                        "v2 migration preserves history");
                    require(store.saveOnce("plan-9", "西湖", "半天", "09:00 西湖", false, route)
                            == DeviceItineraryStore.SaveResult.INSERTED && store.count() == 2,
                        "identical new plan still inserts after migration");
                }
            } finally {
                context.deleteDatabase(legacy);
            }
        } finally {
            context.deleteDatabase(database);
        }
    }

    private static void checkRouteMigration(Context target) {
        String database = "route-migration-" + System.nanoTime() + ".db";
        try {
            try (SQLiteDatabase v1 = target.openOrCreateDatabase(database, Context.MODE_PRIVATE, null)) {
                v1.execSQL("CREATE TABLE trips (id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + " title TEXT NOT NULL, preferences TEXT NOT NULL, snapshot TEXT NOT NULL,"
                    + " is_demo INTEGER NOT NULL CHECK(is_demo IN (0,1)), created_at INTEGER NOT NULL)");
                v1.execSQL("INSERT INTO trips (title, preferences, snapshot, is_demo, created_at) "
                    + "VALUES ('v1 title', 'v1 preferences', 'v1 plan', 0, 60)");
                v1.setVersion(1);
            }
            var a = new ItineraryRoute.Stop("A", "地点甲", 120.12, 30.25);
            var b = new ItineraryRoute.Stop("B", "地点乙", 120.17, 30.26);
            var x = new ItineraryRoute.Stop("X", "收藏丙", 120.2, 30.27);
            ItineraryRoute original = ItineraryRoute.ordered(List.of(a, b), List.of("B", "A"));
            ItineraryRoute edited = original.move(1, 0).replace(1, x);
            long id;
            try (DeviceItineraryStore store = new DeviceItineraryStore(target, database)) {
                var old = store.get(1);
                require(old.route == null && !old.routeEdited && old.snapshot.equals("v1 plan")
                    && old.title.equals("v1 title") && old.preferences.equals("v1 preferences") && old.createdAt == 60,
                    "v1 migration preserves text history without fabricated coordinates");
                store.save("ignored", "", "A then B, original ETA 09:00", false, original);
                var saved = store.list().get(0);
                id = saved.id;
                require(saved.route.stops().get(0).id.equals("B") && saved.title.startsWith("地点乙"),
                    "save must persist planner order and coordinates");
                require(store.updateRoute(id, saved.routeJson, edited), "route edited");
                require(!store.updateRoute(id, saved.routeJson, original), "old route cannot overwrite latest edit");
                require(!store.updateRoute(1, original.toJson(), original), "old history is not treated as editable");
                store.save("demo", "", "sample", true, original);
                require(store.list().get(0).route == null, "demo cannot persist coordinate markers");
                require(!store.containsOperation("route-migration-plan"),
                    "a plain save carries no operation id to reconcile against");
                int before = store.list().size();
                require(store.saveOnce("route-migration-plan", "ignored", "", "another snapshot", false, edited)
                        == DeviceItineraryStore.SaveResult.INSERTED
                    && store.saveOnce("route-migration-plan", "ignored", "", "another snapshot", false, edited)
                        == DeviceItineraryStore.SaveResult.ALREADY_SAVED
                    && store.list().size() == before + 1,
                    "saveOnce inserts one plan's trip exactly once");
            }
            try (DeviceItineraryStore store = new DeviceItineraryStore(target, database)) {
                var updated = store.get(id);
                require(updated.routeEdited && updated.title.equals("地点甲 · 收藏丙")
                    && updated.route.stops().get(0).id.equals("A") && updated.route.stops().get(1).latitude == 30.27
                    && updated.snapshot.equals("A then B, original ETA 09:00"),
                    "reopen reads edits without overwriting original times");
            }
        } finally { target.deleteDatabase(database); }
    }

    private static void checkDayLayout(Context context) throws Exception {
        String database = "multi-day-" + System.nanoTime() + ".db";
        try {
            long id;
            try (DeviceItineraryStore store = new DeviceItineraryStore(context, database)) {
                var a = new ItineraryRoute.Stop("A", "地点甲", 120.12, 30.25);
                var b = new ItineraryRoute.Stop("B", "地点乙", 120.17, 30.26);
                var route = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
                store.save("old", "偏好", "09:00 原计划", false, route);
                id = store.list().get(0).id;
                var before = ItineraryDayStore.load(store, id);
                require(before.days.days.size() == 1 && before.stored == null, "old route defaults to one day");
                require(!ItineraryDayStore.hasSchedule(store, id), "no saved layout before day layout");
                var multi = before.days.add("第二天", java.time.LocalDate.of(2030, 1, 2), route)
                    .move("B", 1, route);
                require(ItineraryDayStore.save(store, before, multi, false) == ItineraryDayStore.Result.SAVED, "save");
                require(ItineraryDayStore.hasSchedule(store, id), "day layout saved");
                // Issue #35: the whole day-scheduled trip exports and imports
                // as a copy carrying its layout; the source row is untouched.
                var scheduled = ItineraryDayStore.load(store, id);
                var whole = ItineraryExchange.decode(ItineraryExchange.encode(
                    scheduled.entry.forExchange(scheduled.visited, scheduled.days)));
                require(whole.days != null && whole.days.json().equals(multi.json()),
                    "export file carries the whole day layout");
                long copy = store.importCopy(whole);
                require(copy > id && ItineraryDayStore.hasSchedule(store, copy),
                    "imported copy carries the day layout");
                var copyState = ItineraryDayStore.load(store, copy);
                require(copyState.days.dayOf("B") == 1
                    && copyState.days.days.get(1).date.toString().equals("2030-01-02"),
                    "imported copy keeps day partition and dates");
                require(ItineraryDayStore.load(store, id).days.json().equals(multi.json()),
                    "source layout unchanged by import");
                require(ItineraryDayStore.save(store, before, before.days, false) == ItineraryDayStore.Result.CHANGED,
                    "stale editor cannot overwrite");
                // Issue #196: after a commit whose read-back fails, the
                // locally rebuilt committed state carries the stored
                // token, so saving from it is not a bogus conflict.
                var committed = ItineraryDayStore.committed(before, multi);
                require(committed.stored != null
                    && committed.stored.equals(ItineraryDayStore.load(store, id).stored),
                    "issue 196: committed token matches the stored layout");
                require(ItineraryDayStore.save(store, committed, multi, false) == ItineraryDayStore.Result.SAVED,
                    "issue 196: save from committed state does not hit a version conflict");
                try {
                    store.updateRoute(id, before.entry.routeJson, route.move(1, 0));
                    throw new AssertionError("old editor cannot change frozen route");
                } catch (android.database.sqlite.SQLiteConstraintException expected) { }
            }
            try (DeviceItineraryStore store = new DeviceItineraryStore(context, database)) {
                var state = ItineraryDayStore.load(store, id);
                require(state.days.dayOf("B") == 1 && state.days.days.get(1).date.toString().equals("2030-01-02"),
                    "date and moved stop survive reopening");
                require(state.entry.snapshot.equals("09:00 原计划") && state.entry.preferences.equals("偏好")
                    && state.entry.route.stops().get(1).id.equals("B"), "original history/order unchanged");
                // Populated by separate #34 in production; use its additive table contract here.
                SQLiteDatabase db = store.getWritableDatabase();
                db.execSQL("CREATE TABLE trip_visits (trip_id INTEGER NOT NULL, stop_id TEXT NOT NULL, "
                    + "PRIMARY KEY(trip_id, stop_id))");
                db.execSQL("INSERT INTO trip_visits VALUES (?, 'B')", new Object[]{id});
                var movedBack = state.days.move("B", 0, state.entry.route);
                require(ItineraryDayStore.save(store, state, movedBack, false) == ItineraryDayStore.Result.VISITED,
                    "a new visit between load and save protects its day");
                require(ItineraryDayStore.load(store, id).visited.contains("B"), "visit remains intact");
            }
        } finally { context.deleteDatabase(database); }
    }

    /**
     * Issue #96: a trip with a saved day layout opens the map page read-only —
     * no reorder/replace/save controls, but directions and visit marking stay —
     * while an ordinary trip keeps its editing controls. Seeds the default
     * store (the page reads it directly) and deletes both rows afterwards.
     */
    private void checkReadOnlyRoute(Context context) {
        String suffix = Long.toString(System.nanoTime(), 36).replace("-", "a");
        long scheduledId = seedRoute(context, "只读" + suffix, "ro" + suffix, true);
        long ordinaryId = seedRoute(context, "普通" + suffix, "ord" + suffix, false);
        Activity page = null;
        try {
            page = startActivitySync(new Intent(context, ItineraryRouteActivity.class)
                .putExtra("route_itinerary_id", scheduledId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitFor(page, v -> v instanceof TextView
                    && ((TextView) v).getText().toString().contains("只读")
                    && ((TextView) v).getText().toString().contains("分天安排"),
                "read-only explanation pointing at day layout");
            for (String edit : new String[]{"上移", "下移", "替换"})
                require(find(page, v -> v.getContentDescription() != null
                        && v.getContentDescription().toString().startsWith(edit)) == null,
                    "day-scheduled route must not offer " + edit);
            require(find(page, v -> v instanceof TextView
                    && "保存顺序和地点".contentEquals(((TextView) v).getText())) == null,
                "day-scheduled route must not offer saving route edits");
            require(find(page, v -> v instanceof TextView
                    && "路线".contentEquals(((TextView) v).getText())) != null,
                "directions stay available read-only");
            require(find(page, v -> v.getContentDescription() != null
                    && v.getContentDescription().toString().startsWith("标记到访")) != null,
                "visit marking stays available read-only");
            Activity readOnlyPage = page;
            runOnMainSync(readOnlyPage::finish);
            page = startActivitySync(new Intent(context, ItineraryRouteActivity.class)
                .putExtra("route_itinerary_id", ordinaryId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitFor(page, v -> v instanceof TextView
                    && "可调整顺序或从本机收藏替换一站。".contentEquals(((TextView) v).getText()),
                "ordinary route stays editable");
            for (String edit : new String[]{"上移", "下移", "替换"})
                require(find(page, v -> v.getContentDescription() != null
                        && v.getContentDescription().toString().startsWith(edit)) != null,
                    "ordinary route keeps " + edit);
            View down = find(page, v -> v.getContentDescription() != null
                && v.getContentDescription().toString().startsWith("下移"));
            runOnMainSync(() -> require(down.isEnabled() && down.performClick(), "move ordinary stop"));
            waitFor(page, v -> v instanceof TextView
                    && "保存顺序和地点".contentEquals(((TextView) v).getText()) && v.isEnabled(),
                "ordinary route edit enables saving");
            // #137: the in-page back arrow reuses onBackPressed, so leaving
            // with unsaved edits asks first instead of finishing outright.
            View back = find(page, v -> "返回".equals(String.valueOf(v.getContentDescription())));
            require(back != null, "map route page offers in-page back");
            runOnMainSync(() -> require(back.performClick(), "tap in-page back with unsaved route"));
            SystemClock.sleep(500);
            require(!page.isFinishing(), "unsaved route back asks before leaving");
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            SystemClock.sleep(300);
            require(!page.isFinishing(), "dismissing the confirm keeps editing");
        } finally {
            if (page != null) {
                Activity open = page;
                runOnMainSync(open::finish);
            }
            try (DeviceItineraryStore store = new DeviceItineraryStore(context)) {
                SQLiteDatabase db = store.getWritableDatabase();
                db.delete("trips", "id IN (?,?)",
                    new String[]{Long.toString(scheduledId), Long.toString(ordinaryId)});
            }
        }
    }

    /**
     * Issue #137: secondary pages carry a top-left back arrow and no main
     * dock. The day-layout page is the clean-exit half here (the map route
     * dirty-confirm half lives in checkReadOnlyRoute): tapping back with no
     * unsaved edits leaves the page.
     */
    private void checkSecondaryBack(Context context) {
        String suffix = Long.toString(System.nanoTime(), 36).replace("-", "a");
        long id = seedRoute(context, "返回" + suffix, "back" + suffix, false);
        Activity page = null;
        try {
            page = startActivitySync(new Intent(context, ItineraryDaysActivity.class)
                .putExtra("day_trip", id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitFor(page, v -> v instanceof TextView
                    && "分天安排".contentEquals(((TextView) v).getText()),
                "day layout page opens");
            require(find(page, v -> "对话".equals(String.valueOf(v.getContentDescription()))) == null,
                "day layout page has no main dock");
            View back = find(page, v -> "返回".equals(String.valueOf(v.getContentDescription())));
            require(back != null, "day layout page offers in-page back");
            Activity open = page;
            runOnMainSync(() -> {
                requireCenteredForeground(back, "day layout back arrow");
                require(back.performClick(), "tap in-page back on day layout");
            });
            long expires = SystemClock.elapsedRealtime() + 5_000;
            while (!open.isFinishing() && SystemClock.elapsedRealtime() < expires)
                SystemClock.sleep(50);
            require(open.isFinishing(), "clean day layout back leaves the page");
        } finally {
            if (page != null && !page.isFinishing()) {
                Activity open = page;
                runOnMainSync(open::finish);
            }
            try (DeviceItineraryStore store = new DeviceItineraryStore(context)) {
                SQLiteDatabase db = store.getWritableDatabase();
                db.delete("trips", "id = ?", new String[]{Long.toString(id)});
            }
        }

        // Account half: the hero back arrow exists in every account state
        // (loading, guest, profile) and busy form disabling must not
        // disable it; tapping it leaves the page.
        Activity account = null;
        try {
            account = startActivitySync(new Intent(context, AccountActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            waitFor(account, v -> "返回".equals(String.valueOf(v.getContentDescription())),
                "account page offers in-page back");
            // The async account load re-renders the hero once; let it land
            // so the click hits the live button, not the loading one.
            SystemClock.sleep(1_500);
            View accountBack = find(account,
                v -> "返回".equals(String.valueOf(v.getContentDescription())));
            require(accountBack != null && accountBack.isEnabled(),
                "account back stays enabled");
            Activity openAccount = account;
            runOnMainSync(() -> {
                requireCenteredForeground(accountBack, "account back arrow");
                require(accountBack.performClick(), "tap account back");
            });
            long accountExpires = SystemClock.elapsedRealtime() + 5_000;
            while (!openAccount.isFinishing() && SystemClock.elapsedRealtime() < accountExpires)
                SystemClock.sleep(50);
            require(openAccount.isFinishing(), "account back leaves the page");
        } finally {
            if (account != null && !account.isFinishing()) {
                Activity openAccount = account;
                runOnMainSync(openAccount::finish);
            }
        }
    }

    private void checkCenteredChatIcons(Context context) {
        Activity chat = startActivitySync(new Intent(context, ItineraryActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            waitFor(chat, v -> "发送".equals(String.valueOf(v.getContentDescription())),
                "chat exposes its sends as an accessible button");
            View send = find(chat, v -> "发送".equals(String.valueOf(v.getContentDescription())));
            View selectedTab = find(chat, v -> "对话".equals(String.valueOf(v.getContentDescription()))
                && v.isSelected());
            runOnMainSync(() -> {
                requireCenteredForeground(send, "chat send icon");
                require(selectedTab instanceof ViewGroup
                    && ((ViewGroup) selectedTab).getChildCount() == 1, "selected tab contains its icon");
                View icon = ((ViewGroup) selectedTab).getChildAt(0);
                require(icon.getWidth() > 0 && icon.getHeight() > 0
                    && Math.abs(icon.getX() + icon.getWidth() / 2f - selectedTab.getWidth() / 2f) <= 1
                    && Math.abs(icon.getY() + icon.getHeight() / 2f - selectedTab.getHeight() / 2f) <= 1,
                    "selected tab icon stays in the centre of its hit area");
            });
        } finally {
            runOnMainSync(chat::finish);
        }
    }

    private static void requireCenteredForeground(View control, String label) {
        require(control != null && control.getWidth() > 0 && control.getHeight() > 0,
            label + " is laid out");
        Drawable image = control.getForeground();
        require(image != null, label + " uses an icon instead of a text glyph or leading drawable");
        Bitmap frame = Bitmap.createBitmap(control.getWidth(), control.getHeight(),
            Bitmap.Config.ARGB_8888);
        try {
            control.draw(new Canvas(frame));
            Rect bounds = image.getBounds();
            require(bounds.width() > 0 && bounds.height() > 0
                && Math.abs(bounds.exactCenterX() - control.getWidth() / 2f) <= 1
                && Math.abs(bounds.exactCenterY() - control.getHeight() / 2f) <= 1,
                label + " is centred on both axes");
        } finally {
            frame.recycle();
        }
    }

    // #831: keep both destinations from actually opening. The second
    // tap must cancel the first even before the map gets onPause.
    private void checkMapSearchSupersedesTab(Context context) {
        if (!TravelUi.animationsEnabled(context)) return; // no delayed navigation
        Activity map = startActivitySync(new Intent(context, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        var chatLaunch = addMonitor(ItineraryActivity.class.getName(), null, true);
        var searchLaunch = addMonitor(PlacesActivity.class.getName(), null, true);
        try {
            View chat = waitFor(map, v -> "对话".equals(v.getContentDescription())
                && v.getWidth() > 0, "chat tab");
            View search = waitFor(map, v -> v instanceof TextView
                && "搜索地点".contentEquals(((TextView) v).getText()), "search");
            runOnMainSync(() -> {
                require(chat.performClick() && chat.isSelected(), "start pending tab switch");
                require(search.performClick() && !chat.isSelected(), "search resets the dock");
            });
            SystemClock.sleep(TravelUi.DOCK_SLIDE_MS + 100);
            require(searchLaunch.getHits() == 1 && chatLaunch.getHits() == 0,
                "only search launches after the slide");
        } finally {
            removeMonitor(chatLaunch);
            removeMonitor(searchLaunch);
            runOnMainSync(map::finish);
        }
    }

    private static long seedRoute(Context context, String label, String idPrefix, boolean dayScheduled) {
        var a = new ItineraryRoute.Stop(idPrefix + "A", label + "甲", 120.12, 30.25);
        var b = new ItineraryRoute.Stop(idPrefix + "B", label + "乙", 120.17, 30.26);
        var route = ItineraryRoute.ordered(List.of(a, b), List.of(a.id, b.id));
        try (DeviceItineraryStore store = new DeviceItineraryStore(context)) {
            store.save(label, "", "09:00 原计划", false, route);
            long id = -1;
            for (DeviceItineraryStore.Entry entry : store.list())
                if (entry.route != null && entry.route.stops().stream()
                        .anyMatch(stop -> stop.id.equals(a.id))) { id = entry.id; break; }
            require(id > 0, "seeded route is stored");
            if (dayScheduled) {
                var before = ItineraryDayStore.load(store, id);
                var multi = before.days.add("第二天", java.time.LocalDate.of(2030, 1, 2), route)
                    .move(b.id, 1, route);
                require(ItineraryDayStore.save(store, before, multi, false) == ItineraryDayStore.Result.SAVED,
                    "seed day layout");
            }
            return id;
        }
    }

    /**
     * Title of the first seeded record (partly) visible in the
     * history list, by content position: the seeded card titles are
     * exactly {@code prefix} plus two digits.
     */
    private String firstVisibleSeededTitle(Activity activity, ScrollView scroll,
            String prefix) {
        AtomicReference<String> result = new AtomicReference<>();
        runOnMainSync(() -> {
            int[] scrollAt = new int[2];
            scroll.getLocationOnScreen(scrollAt);
            String best = null;
            int bestTop = Integer.MAX_VALUE;
            java.util.ArrayDeque<View> stack = new java.util.ArrayDeque<>();
            stack.push(activity.getWindow().getDecorView());
            while (!stack.isEmpty()) {
                View view = stack.pop();
                if (view.getVisibility() != View.VISIBLE) continue;
                if (view instanceof TextView) {
                    String text = ((TextView) view).getText().toString();
                    if (text.startsWith(prefix) && text.length() == prefix.length() + 2) {
                        int[] at = new int[2];
                        view.getLocationOnScreen(at);
                        int top = at[1] - scrollAt[1] + scroll.getScrollY();
                        if (top + view.getHeight() > scroll.getScrollY()
                                && top < bestTop) {
                            bestTop = top;
                            best = text;
                        }
                    }
                }
                if (view instanceof ViewGroup) {
                    ViewGroup group = (ViewGroup) view;
                    for (int i = 0; i < group.getChildCount(); i++)
                        stack.push(group.getChildAt(i));
                }
            }
            result.set(best);
        });
        return result.get();
    }

    private View waitFor(Activity activity, Predicate<View> match, String label) {
        long expires = SystemClock.elapsedRealtime() + 14_000;
        do {
            View view = find(activity, match);
            if (view != null) return view;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < expires);
        throw new AssertionError("missing: " + label);
    }

    private View find(Activity activity, Predicate<View> match) {
        AtomicReference<View> result = new AtomicReference<>();
        runOnMainSync(() -> result.set(find(activity.getWindow().getDecorView(), match)));
        return result.get();
    }

    private static View find(View view, Predicate<View> match) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (match.test(view)) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View result = find(group.getChildAt(i), match);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void checkFileCopy(Context target) throws Exception {
        String database = "route-file-copy-" + System.nanoTime() + ".db";
        long copy;
        try {
            try (DeviceItineraryStore store = new DeviceItineraryStore(target, database)) {
                var a = new ItineraryRoute.Stop("A", "地点甲", 120.1, 30.1);
                var b = new ItineraryRoute.Stop("B", "地点乙", 120.2, 30.2);
                var route = ItineraryRoute.ordered(List.of(a, b), List.of("A", "B"));
                store.save("existing", "慢慢走", "09:00 地点甲\n11:00 地点乙", false, route);
                var first = store.list().get(0);
                require(store.updateRoute(first.id, first.routeJson, route.move(1, 0)), "prepare edited entry");
                // Issue #132: the export must carry visit progress, and importing
                // it must restore the marks on the copy without touching the source.
                require(Set.of("B").equals(store.setVisited(first.id, store.get(first.id).routeJson, "B", true)),
                    "mark first stop visited");
                var trip = ItineraryExchange.decode(ItineraryExchange.encode(
                    store.get(first.id).forExchange(store.visits(first.id))));
                require(trip.visited.equals(Set.of("B")), "export file carries the visit mark");
                copy = store.importCopy(trip);
                require(copy > first.id && store.list().size() == 2, "import creates a new local row");
                require(store.get(first.id).route.stops().get(0).id.equals("B"), "source row unchanged");
                require(store.visits(copy).equals(Set.of("B")), "imported copy keeps visit progress");
                var copyProgress = new ItineraryVisitProgress(store.get(copy).route, store.visits(copy));
                require(copyProgress.visited == 1 && copyProgress.next.id.equals("A"),
                    "imported copy progress is 1/2 with the second stop next");
                require(store.visits(first.id).equals(Set.of("B")), "source progress unaffected by import");
                // A version-1 file (no marks) still imports, with empty progress.
                long plainCopy = store.importCopy(ItineraryExchange.decode(
                    ItineraryExchange.encode(store.get(first.id).forExchange())));
                require(store.visits(plainCopy).isEmpty(), "unmarked import starts with no progress");
                require(store.visits(first.id).equals(Set.of("B")), "source progress unaffected by plain import");
                byte[] corrupted = {1, 2, 3};
                try {
                    store.importCopy(ItineraryExchange.decode(corrupted));
                    throw new AssertionError("corrupted import should fail");
                } catch (ItineraryExchange.BadFile expected) {
                    require(store.list().size() == 3, "validation failure makes no DB write");
                }
            }
            try (DeviceItineraryStore store = new DeviceItineraryStore(target, database)) {
                var imported = store.get(copy);
                require(imported.routeEdited && imported.route.stops().get(0).latitude == 30.2
                    && imported.preferences.equals("慢慢走")
                    && imported.snapshot.equals("09:00 地点甲\n11:00 地点乙"),
                    "rebuilt database keeps the exact structured and text content");
                require(store.visits(copy).equals(Set.of("B")),
                    "rebuilt database keeps the imported visit progress");
            }
        } finally { target.deleteDatabase(database); }
    }

    private static char[] randomPassword() {
        String alphabet = "abcdefghjkmnpqrstuvwxyzABCDEFGHJKMNPQRSTUVWXYZ23456789";
        SecureRandom random = new SecureRandom();
        char[] password = new char[20];
        for (int i = 0; i < password.length; i++)
            password[i] = alphabet.charAt(random.nextInt(alphabet.length()));
        return password;
    }

    private static void require(boolean condition, String context) {
        if (!condition) throw new AssertionError(context);
    }
}
