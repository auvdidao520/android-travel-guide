package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.TextView;

import com.example.travelguide.BuildConfig;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

final class MapDraftFlowCheck {
    private final Instrumentation test;

    MapDraftFlowCheck(Instrumentation test) { this.test = test; }

    void run() throws IOException, InterruptedException {
        Context app = test.getTargetContext();
        require(BuildConfig.DEBUG && BuildConfig.OVSA_ASYNC_MAP_DRAFT
                && "http://127.0.0.1:9096/api/plan-trip".equals(BuildConfig.OVSA_MAP_DRAFT_URL),
            "test requires dedicated debug loopback build");
        require(entries(app).isEmpty(), "test must run on a fresh installation");

        var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
        var c = new ItineraryRoute.Stop("C", "丙测试点", 120.22, 30.27);
        ItineraryActivity chat = (ItineraryActivity) test.startActivitySync(
            new Intent(app, ItineraryActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            String pending = "下午出发，带老人，少走路。";
            submit(chat, pending);
            ItineraryActivity first = chat;
            EditText composer = (EditText) find(first, v -> v instanceof EditText);
            test.runOnMainSync(() -> {
                require(pending.contentEquals(composer.getText()) && composer.getError() != null,
                    "initial submit needs coordinates but keeps preferences");
                first.onNewIntent(selection(List.of(a, b, c)));
                require(pending.contentEquals(composer.getText()) && composer.getError() == null,
                    "first valid selection retains unsent preferences and clears the place error");
            });
            test.waitForIdleSync();
            require(find(chat, v -> v instanceof TextView && "甲测试点  →  乙测试点  →  丙测试点".contentEquals(
                ((TextView) v).getText())) != null, "first selection is shown before sending");
            test.runOnMainSync(() -> {
                first.onNewIntent(selection(List.of(a, b)));
                require(composer.length() == 0, "switching an existing trip still clears its input");
            });

            submit(chat, "坐标异常");
            waitFor(chat, "行程返回不完整，请重试。", false);

            submit(chat, "回执未知");
            waitFor(chat, "找不到上次回执，无法确认任务结果。未重新发送。", false);
            require(fixtureStatus("GET", "missing-once") == 200, "unknown receipt is not re-submitted");

            submit(chat, "旋转及重连");
            waitFor(chat, "已受理，等待行程草案…", false);
            require(fixtureStatus("POST", "native-created") == 204, "real Connector accepts the scripted creation notice");
            String created = "工单 t1 已建立，等待 Worker 接手…";
            waitFor(chat, created, false);
            require(fixtureStatus("POST", "begin-reconnect") == 204, "drop polling connections");
            chat = recreate(chat);
            waitFor(chat, created + "\n连接中断，正在查询同一回执…", false);
            require(fixtureStatus("GET", "rotated-once") == 200, "recreating chat cannot start a second HTTP POST");
            require(fixtureStatus("POST", "native-started") == 204, "resume polling after the worker notice");
            waitFor(chat, "工单 t1 的 Worker 已接手，等待行程草案…", false);
            require(fixtureStatus("POST", "finish-rotation") == 204, "release the same native draft");
            require(fixtureStatus("GET", "rotated-once") == 200, "milestones did not create another submission");
            waitFor(chat, "Vika 地图草案", false);
            require(entries(app).isEmpty(), "recovered drafts are not saved automatically");

            submit(chat, "旧请求");
            waitFor(chat, "已受理，等待行程草案…", false);
            for (int i = 0; i < 30 && fixtureStatus("GET", "old-in-flight") != 200; i++) SystemClock.sleep(50);
            require(fixtureStatus("GET", "old-in-flight") == 200, "old request must be on the wire");
            ItineraryActivity current = chat;
            test.runOnMainSync(() -> current.onNewIntent(selection(List.of(b, c))));
            require(fixtureStatus("POST", "release-old") == 204, "let the earlier reply arrive");
            submit(chat, "按顺序试跑");
            waitFor(chat, "Vika 地图草案", false);
            waitFor(chat, "丙测试点", false);
            // The original selection stays under 从地图带入; the draft
            // order is labelled 当前草案, not passed off as the input (#470).
            waitFor(chat, "乙测试点  ·  丙测试点", false);
            waitFor(chat, "当前草案", false);
            waitFor(chat, "丙测试点  ·  乙测试点", false);
            require(find(chat, v -> v instanceof TextView && "甲测试点".contentEquals(((TextView) v).getText())) == null,
                "prior response may not overwrite the new selection");
            require(entries(app).isEmpty(), "the reply must not save any trip");

            Instrumentation.ActivityMonitor monitor = test.addMonitor(ItineraryRouteActivity.class.getName(), null, false);
            click(waitFor(chat, "在地图上编辑", false));
            Activity editor = test.waitForMonitorWithTimeout(monitor, 7000);
            test.removeMonitor(monitor);
            require(editor != null, "open the existing map editor");
            waitFor(editor, "1. 丙测试点", false);
            click(waitFor(editor, "上移 乙测试点", true));
            waitFor(editor, "1. 乙测试点", false);
            click(waitFor(editor, "应用修改", false));
            require(entries(app).isEmpty(), "applying a map edit only returns to chat");
            // Returning from an Activity is asynchronous. Wait for the edited row,
            // not just its title, which was also present in the previous order.
            // Stop chain layout: the number node sits in a rail beside the
            // name column, so search the whole stop row (the grandparent).
            waitFor(chat, v -> v instanceof TextView && "乙测试点".contentEquals(((TextView) v).getText())
                && v.getParent() instanceof ViewGroup
                && ((ViewGroup) v.getParent()).getParent() instanceof ViewGroup
                && find((ViewGroup) ((ViewGroup) v.getParent()).getParent(),
                    sibling -> sibling instanceof TextView && "1".contentEquals(((TextView) sibling).getText())) != null,
                "map editor and chat share the same edited order");
            var wrong = ItineraryRouteActivity.editDraft(chat, ItineraryRoute.ordered(List.of(a), List.of("A")), "old");
            require(ItineraryRouteActivity.readDraftResult(wrong, "new") == null,
                "an older editor result must not apply to a newer draft");

            saveWhileComposing(chat);
            waitFor(chat, "已保存", false);
            List<DeviceItineraryStore.Entry> saved = entries(app);
            require(saved.size() == 1 && saved.get(0).route != null
                && saved.get(0).route.stops().get(0).id.equals("B")
                && saved.get(0).route.stops().get(1).id.equals("C")
                && saved.get(0).route.stops().get(0).longitude == b.longitude,
                "explicit save stores the edited order and original coordinates exactly once");
            require("乙测试点 · 丙测试点".equals(saved.get(0).title),
                "saved title follows the edited route order");

            // A ready leg's mode/duration and the per-stop note reach the chat card.
            click(waitFor(chat, "发送", true));
            waitFor(chat, "建议步行 · 约 25 分钟", false);
            waitFor(chat, "提示：先看湖边日落", false);
            require(entries(app).size() == 1, "a new draft does not save itself");
            test.runOnMainSync(() -> checkDraftEditorRoads(a, b, c));
        } finally {
            test.runOnMainSync(chat::finish);
        }
    }

    private static void checkDraftEditorRoads(ItineraryRoute.Stop a,
            ItineraryRoute.Stop b, ItineraryRoute.Stop c) {
        ItineraryRoute route = ItineraryRoute.ordered(List.of(a, b, c), List.of("A", "B", "C"));
        RouteEstimate.Result road = new RouteEstimate.Result(420,
            List.of(List.of(new RouteEstimate.Point(a.latitude, a.longitude),
                new RouteEstimate.Point(b.latitude, b.longitude))));
        PlanTripClient.Draft walk = new PlanTripClient.Draft("same-revision", route, List.of(),
            List.of(new PlanTripClient.Leg("walk", "ready", road),
                new PlanTripClient.Leg("taxi", "unavailable", null)), List.of());
        PlanTripClient.Draft drive = new PlanTripClient.Draft("same-revision", route, List.of(),
            List.of(new PlanTripClient.Leg("taxi", "ready", road),
                new PlanTripClient.Leg("walk", "pending", null)), List.of());
        DraftEditorRoads first = DraftEditorRoads.from(walk), second = DraftEditorRoads.from(drive);
        var ticket = first.offer(route, walk.revision());
        var other = second.offer(route, drive.revision());
        require(DraftEditorRoads.receive(other.owner(), ticket.key(), route, walk.revision()) == null,
            "same route and revision are not authority to take another chat's roads");
        require(DraftEditorRoads.receive(ticket.owner(), ticket.key(), route.move(0, 1), walk.revision()) == null,
            "same revision cannot bootstrap a different route");
        DraftEditorRoads transferred = DraftEditorRoads.receive(ticket.owner(), ticket.key(), route, walk.revision());
        require(transferred.surviving(route).size() == 1
            && transferred.surviving(route).get(0).mode() == RouteEstimate.Mode.WALK
            && transferred.surviving(route).get(0).result().seconds() == 420,
            "only ready trusted data arrives, in its confirmed mode");
        require(DraftEditorRoads.receive(ticket.owner(), ticket.key(), route, walk.revision()) == null,
            "opening the same ticket twice cannot replay roads");
        require(DraftEditorRoads.receive(other.owner(), other.key(), route, drive.revision())
                .surviving(route).get(0).mode() == RouteEstimate.Mode.DRIVE,
            "a conflicting read did not consume or change the other chat's road");
        require(transferred.afterEdit(route.move(0, 1)) == null,
            "reversed or no-longer-adjacent legs do not inherit evidence");
    }

    private ItineraryActivity recreate(ItineraryActivity old) throws InterruptedException {
        var ready = new CountDownLatch(1);
        var newPage = new AtomicReference<ItineraryActivity>();
        Application app = old.getApplication();
        Application.ActivityLifecycleCallbacks observer = new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity a, Bundle state) { }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityResumed(Activity a) {
                if (a != old && a instanceof ItineraryActivity) {
                    newPage.set((ItineraryActivity) a);
                    ready.countDown();
                }
            }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle out) { }
            @Override public void onActivityDestroyed(Activity a) { }
        };
        test.runOnMainSync(() -> { app.registerActivityLifecycleCallbacks(observer); old.recreate(); });
        try {
            require(ready.await(10, TimeUnit.SECONDS), "chat must recreate");
            return newPage.get();
        } finally {
            test.runOnMainSync(() -> app.unregisterActivityLifecycleCallbacks(observer));
        }
    }

    private static int fixtureStatus(String method, String command) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:9096/test/" + command)
            .openConnection(java.net.Proxy.NO_PROXY);
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(1500);
            connection.setReadTimeout(1500);
            return connection.getResponseCode();
        } finally {
            connection.disconnect();
        }
    }

    private Intent selection(List<ItineraryRoute.Stop> stops) {
        ArrayList<String> names = new ArrayList<>(), ids = new ArrayList<>();
        for (ItineraryRoute.Stop stop : stops) { names.add(stop.name); ids.add(stop.id); }
        return ItineraryActivity.chatIntent(test.getTargetContext(), names, ids, stops);
    }

    private void saveWhileComposing(Activity chat) {
        View save = waitFor(chat, "保存行程", false);
        View send = waitFor(chat, "发送", true);
        EditText input = (EditText) waitFor(chat, v -> v instanceof EditText, "composer");
        test.runOnMainSync(() -> {
            // Hold saveOnce at its normal serialization point (#824). No
            // sleeps and no database I/O on this thread.
            synchronized (DeviceItineraryStore.class) {
                require(save.isEnabled() && save.performClick(), "start saving A");
                require(input.isEnabled() && !send.isEnabled(), "allow typing but not sending");
                input.setText("道路已返回");
                input.onEditorAction(EditorInfo.IME_ACTION_SEND);
                require("道路已返回".contentEquals(input.getText()), "IME keeps unsent B");
            }
        });
    }

    private void submit(Activity activity, String goal) {
        View composer = find(activity, v -> v instanceof EditText);
        require(composer != null, "chat composer");
        test.runOnMainSync(() -> ((EditText) composer).setText(goal));
        // #62: icon-only send key, found by its accessible name.
        click(waitFor(activity, "发送", true));
    }

    private List<DeviceItineraryStore.Entry> entries(Context context) {
        try (DeviceItineraryStore store = new DeviceItineraryStore(context)) { return store.list(); }
    }

    private void click(View view) {
        test.runOnMainSync(() -> require(view.isEnabled() && view.performClick(), "clickable enabled control"));
        test.waitForIdleSync();
    }

    private View waitFor(Activity activity, String label, boolean contentDescription) {
        return waitFor(activity, v -> contentDescription ? label.contentEquals(
            v.getContentDescription() == null ? "" : v.getContentDescription())
            : v instanceof TextView && label.contentEquals(((TextView) v).getText()), label);
    }

    private View waitFor(Activity activity, Predicate<View> match, String label) {
        long expires = SystemClock.elapsedRealtime() + 14_000;
        do {
            View view = find(activity, match);
            if (view != null) return view;
            SystemClock.sleep(50);
        } while (SystemClock.elapsedRealtime() < expires);
        throw new AssertionError("missing label: " + label);
    }

    private View find(Activity activity, Predicate<View> match) {
        AtomicReference<View> result = new AtomicReference<>();
        test.runOnMainSync(() -> result.set(find(activity.getWindow().getDecorView(), match)));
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

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
