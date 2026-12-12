package com.example.travelguide.itinerary;

import com.example.travelguide.places.AmapGate;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.travelguide.ui.TravelUi;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.example.travelguide.itinerary.RouteEstimate.Mode.DRIVE;
import static com.example.travelguide.itinerary.RouteEstimate.Mode.WALK;

final class ItineraryEstimatePanel {
    interface RoadListener {
        void onRouteQuery(RouteEstimate.Segment segment);
        void onRoadResult(RouteEstimate.Segment segment, RouteEstimate.Mode mode, RouteEstimate.Result result);
        void onInvalidate();
    }

    private static final long TIMEOUT_MS = 12_000;
    private final Activity host;
    private final RoadListener roads;
    private final LinearLayout card;
    private final Button button;
    private final TextView status;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final RouteEstimate estimate = new RouteEstimate();
    // AmapRoadSearch weakly references its callbacks; keep every in-flight
    // query's pair reachable until that query settles or is cleared, so a
    // second leg's query cannot orphan the first leg's callbacks (#221).
    private final Map<RouteEstimate.Query, List<Consumer<RouteEstimate.Result>>> roadCallbacks =
            new HashMap<>();
    private final Map<RouteEstimate.Query, Runnable> timeouts = new HashMap<>();
    private ItineraryRoute route;
    // Legs on offer: same-day neighbours under a saved day layout,
    // otherwise the route's adjacent pairs (#195).
    private List<RouteEstimate.Segment> segments = List.of();
    private AlertDialog picker;

    ItineraryEstimatePanel(Activity host, LinearLayout parent, RoadListener roads) {
        this.host = host;
        this.roads = roads;
        // White content card inside the route sheet (glass stays on the map).
        card = TravelUi.card(host);
        card.setPadding(TravelUi.dp(host, 14), TravelUi.dp(host, 12),
            TravelUi.dp(host, 14), TravelUi.dp(host, 12));
        card.setVisibility(View.GONE);
        button = new Button(host);
        button.setText("查询高德路线和用时");
        TravelUi.soften(host, button, 0x8cd9ecec, TravelUi.BLUE, 16);
        button.setVisibility(View.GONE);
        button.setOnClickListener(v -> chooseSegment());
        card.addView(button);
        status = TravelUi.text(host, "", 13, TravelUi.SECONDARY, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusSpace = new LinearLayout.LayoutParams(-1, -2);
        statusSpace.topMargin = TravelUi.dp(host, 8);
        card.addView(status, statusSpace);
        LinearLayout.LayoutParams cardSpace = new LinearLayout.LayoutParams(-1, -2);
        cardSpace.topMargin = TravelUi.dp(host, 12);
        parent.addView(card, cardSpace);
    }

    void show(ItineraryRoute next, List<RouteEstimate.Segment> legs, boolean enabled) {
        // Editing keeps roads for surviving directed legs (#568):
        // a query for a leg whose endpoints did not change stays in
        // flight with its timer and callbacks, so its result still
        // lands; only changed legs' queries are cancelled, matching
        // the timeline dropping their 查询中 marks. Clearing all
        // here stranded the unchanged leg on 查询中 forever.
        boolean legsUnchanged = RouteEstimate.sameLegs(segments, legs);
        if (route != next || !legsUnchanged) {
            if (picker != null) picker.dismiss();
            for (RouteEstimate.Query dropped : estimate.retainLegs(legs)) {
                Runnable timeout = timeouts.remove(dropped);
                if (timeout != null) main.removeCallbacks(timeout);
                roadCallbacks.remove(dropped);
            }
            setStatus(estimate.display());
        }
        route = next;
        // Keep the existing list object when the legs are unchanged, so a
        // picker opened before a result re-render still refers to the
        // current legs instead of a superseded copy (#223).
        if (!legsUnchanged) segments = legs;
        button.setVisibility(legs.isEmpty() ? View.GONE : View.VISIBLE);
        button.setEnabled(enabled);
        refreshCard();
    }

    private void refreshCard() {
        card.setVisibility(button.getVisibility() == View.VISIBLE
            || status.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE);
    }

    /** Leaving the screen drops the estimate and the drawn roads together. */
    void invalidate() {
        clearEstimate();
        roads.onInvalidate();
    }

    private void clearEstimate() {
        if (picker != null) picker.dismiss();
        stopTimers();
        roadCallbacks.clear();
        estimate.clear();
        setStatus("");
    }

    private void chooseSegment() {
        ItineraryRoute selected = route;
        List<RouteEstimate.Segment> offered = segments;
        if (selected == null || offered.isEmpty()) return;
        if (!AmapGate.hasConfiguredKey(host)) {
            setStatus("高德尚未配置，无法查询用时。");
            return;
        }
        if (!AmapGate.hasConsent(host)) {
            setStatus("请先在「出行」启用高德地图。");
            return;
        }
        String[] labels = new String[offered.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = offered.get(i).label();
        // Explicit selection also discloses that only this pair of coordinates is sent.
        AlertDialog dialog = new AlertDialog.Builder(host)
            .setTitle("选择路段 · 将向高德发送起终点坐标")
            .setItems(labels, (ignored, index) -> {
                if (selected == route && RouteEstimate.sameLegs(offered, segments)
                        && button.isEnabled())
                    request(offered.get(index));
            }).setNegativeButton("取消", null).create();
        picker = dialog;
        dialog.setOnDismissListener(d -> { if (picker == dialog) picker = null; });
        dialog.show();
    }

    private void request(RouteEstimate.Segment segment) {
        if (segment.samePoint()) {
            // This leg sends no request, so it must not cancel another
            // leg's in-flight query: clearing here dropped that leg's
            // callbacks, timer and pending result (#358). Only the
            // notice for this leg is shown; a late answer for the other
            // leg still lands and redraws the status.
            setStatus(segment.label() + "\n起点和终点坐标相同，无法查询用时。");
            return;
        }
        RouteEstimate.Query token = estimate.begin(segment);
        if (token == null) return;
        // A different leg's in-flight query keeps its own timer and
        // callbacks; starting this one must not cancel it (#221).
        roads.onRouteQuery(segment);
        setStatus(estimate.display());
        Runnable timeout = () -> {
            receive(token, WALK, RouteEstimate.UNAVAILABLE);
            receive(token, DRIVE, RouteEstimate.UNAVAILABLE);
        };
        timeouts.put(token, timeout);
        main.postDelayed(timeout, TIMEOUT_MS);
        List<Consumer<RouteEstimate.Result>> callbacks = new ArrayList<>();
        roadCallbacks.put(token, callbacks);
        for (RouteEstimate.Mode mode : List.of(WALK, DRIVE)) {
            Consumer<RouteEstimate.Result> callback =
                result -> host.runOnUiThread(() -> receive(token, mode, result));
            callbacks.add(callback);
            AmapRoadSearch.search(host, segment.from(), segment.to(), mode, callback);
        }
    }

    private void receive(RouteEstimate.Query token, RouteEstimate.Mode mode, RouteEstimate.Result result) {
        if (host.isFinishing() || host.isDestroyed() || !estimate.finish(token, mode, result)) return;
        if (!RouteEstimate.pending(token)) {
            Runnable timeout = timeouts.remove(token);
            if (timeout != null) main.removeCallbacks(timeout);
            roadCallbacks.remove(token);
        }
        setStatus(estimate.display());
        roads.onRoadResult(token.segment, mode, result);
    }

    private void stopTimers() {
        for (Runnable timeout : timeouts.values()) main.removeCallbacks(timeout);
        timeouts.clear();
    }

    private void setStatus(String message) {
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        refreshCard();
    }
}
