package com.example.travelguide.itinerary;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import com.example.travelguide.BuildConfig;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

final class MapDraftFlowCheck {
    private final Instrumentation test;

    MapDraftFlowCheck(Instrumentation test) { this.test = test; }

    void run() throws IOException {
        Context app = test.getTargetContext();
        require(BuildConfig.DEBUG && "http://127.0.0.1:9096/api/plan-trip".equals(BuildConfig.OVSA_MAP_DRAFT_URL),
            "test requires dedicated debug loopback build");
        require(entries(app).isEmpty(), "test must run on a fresh installation");

        var a = new ItineraryRoute.Stop("A", "甲测试点", 120.12, 30.25);
        var b = new ItineraryRoute.Stop("B", "乙测试点", 120.17, 30.26);
        var c = new ItineraryRoute.Stop("C", "丙测试点", 120.22, 30.27);
        ItineraryActivity chat = (ItineraryActivity) test.startActivitySync(selection(List.of(a, b))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            submit(chat, "坐标异常");
            waitFor(chat, "行程返回不完整，请重试。", false);

            submit(chat, "旧请求");
            waitFor(chat, "正在规划…", false);
            for (int i = 0; i < 30 && fixtureStatus("GET", "old-in-flight") != 200; i++) SystemClock.sleep(50);
            require(fixtureStatus("GET", "old-in-flight") == 200, "old request must be on the wire");
            test.runOnMainSync(() -> chat.onNewIntent(selection(List.of(b, c))));
            submit(chat, "按顺序试跑");
            require(fixtureStatus("POST", "release-old") == 204, "let the earlier reply arrive");
            waitFor(chat, "Vika 地图草案", false);
            waitFor(chat, "丙测试点", false);
            // The context panel follows the draft order, not the original selection.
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

            click(waitFor(chat, "保存行程", false));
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
            submit(chat, "道路已返回");
            waitFor(chat, "建议步行 · 约 25 分钟", false);
            waitFor(chat, "提示：先看湖边日落", false);
            require(entries(app).size() == 1, "a new draft does not save itself");
        } finally {
            test.runOnMainSync(chat::finish);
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

    private void submit(Activity activity, String goal) {
        View composer = find(activity, v -> v instanceof EditText);
        require(composer != null, "chat composer");
        test.runOnMainSync(() -> ((EditText) composer).setText(goal));
        click(waitFor(activity, "发送", false));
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
        long expires = SystemClock.elapsedRealtime() + 10_000;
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
