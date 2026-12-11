package com.example.travelguide.itinerary;

import com.example.travelguide.places.AmapGate;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.amap.api.services.core.AMapException;
import com.amap.api.services.core.LatLonPoint;
import com.amap.api.services.core.ServiceSettings;
import com.amap.api.services.route.BusRouteResultV2;
import com.amap.api.services.route.DrivePathV2;
import com.amap.api.services.route.DriveRouteResultV2;
import com.amap.api.services.route.DriveStepV2;
import com.amap.api.services.route.Path;
import com.amap.api.services.route.RideRouteResultV2;
import com.amap.api.services.route.RouteSearchV2;
import com.amap.api.services.route.WalkRouteResultV2;
import com.amap.api.services.route.WalkStep;
import com.example.travelguide.ui.TravelUi;

import java.lang.ref.WeakReference;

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
    private ItineraryRoute route;
    private Runnable timeout;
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

    void show(ItineraryRoute next, boolean enabled) {
        // Editing keeps roads for surviving directed legs; only the single-segment estimate goes.
        if (route != next) clearEstimate();
        route = next;
        button.setVisibility(next.stops().size() > 1 ? View.VISIBLE : View.GONE);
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
        stopTimer();
        estimate.clear();
        setStatus("");
    }

    private void chooseSegment() {
        ItineraryRoute selected = route;
        if (selected == null || selected.stops().size() < 2) return;
        if (!AmapGate.hasConfiguredKey(host)) {
            setStatus("高德尚未配置，无法查询用时。");
            return;
        }
        if (!AmapGate.hasConsent(host)) {
            setStatus("请先在「出行」启用高德地图。");
            return;
        }
        String[] labels = new String[selected.stops().size() - 1];
        for (int i = 0; i < labels.length; i++) labels[i] = RouteEstimate.segment(selected, i).label();
        // Explicit selection also discloses that only this pair of coordinates is sent.
        AlertDialog dialog = new AlertDialog.Builder(host)
            .setTitle("选择路段 · 将向高德发送起终点坐标")
            .setItems(labels, (ignored, index) -> {
                if (selected == route && button.isEnabled()) request(RouteEstimate.segment(selected, index));
            }).setNegativeButton("取消", null).create();
        picker = dialog;
        dialog.setOnDismissListener(d -> { if (picker == dialog) picker = null; });
        dialog.show();
    }

    private void request(RouteEstimate.Segment segment) {
        if (segment.samePoint()) {
            clearEstimate();
            setStatus(segment.label() + "\n起点和终点坐标相同，无法查询用时。");
            return;
        }
        RouteEstimate.Query token = estimate.begin(segment);
        if (token == null) return;
        stopTimer();
        roads.onRouteQuery(segment);
        setStatus(estimate.display());
        timeout = () -> {
            receive(token, WALK, RouteEstimate.UNAVAILABLE);
            receive(token, DRIVE, RouteEstimate.UNAVAILABLE);
        };
        main.postDelayed(timeout, TIMEOUT_MS);
        try {
            Context app = host.getApplicationContext();
            ServiceSettings.updatePrivacyShow(app, true, true);
            ServiceSettings.updatePrivacyAgree(app, true);
            RouteSearchV2 search = new RouteSearchV2(app);
            RouteSearchV2.FromAndTo endpoints = new RouteSearchV2.FromAndTo(point(segment.from()), point(segment.to()));
            search.setRouteSearchListener(new Listener(this, token));
            try {
                var walk = new RouteSearchV2.WalkRouteQuery(endpoints);
                walk.setShowFields(RouteSearchV2.ShowFields.COST | RouteSearchV2.ShowFields.POLINE);
                search.calculateWalkRouteAsyn(walk);
            }
            catch (RuntimeException | LinkageError unavailable) { receive(token, WALK, RouteEstimate.UNAVAILABLE); }
            try {
                var drive = new RouteSearchV2.DriveRouteQuery(endpoints,
                    RouteSearchV2.DrivingStrategy.DEFAULT, null, null, null);
                drive.setShowFields(RouteSearchV2.ShowFields.COST | RouteSearchV2.ShowFields.POLINE);
                search.calculateDriveRouteAsyn(drive);
            } catch (RuntimeException | LinkageError unavailable) { receive(token, DRIVE, RouteEstimate.UNAVAILABLE); }
        } catch (AMapException | RuntimeException | LinkageError unavailable) {
            receive(token, WALK, RouteEstimate.UNAVAILABLE);
            receive(token, DRIVE, RouteEstimate.UNAVAILABLE);
        }
    }

    // SDK work may outlive the screen or its UI timeout; it should not retain the Activity.
    private static final class Listener implements RouteSearchV2.OnRouteSearchListener {
        private final WeakReference<ItineraryEstimatePanel> owner;
        private final RouteEstimate.Query token;

        Listener(ItineraryEstimatePanel owner, RouteEstimate.Query token) {
            this.owner = new WeakReference<>(owner);
            this.token = token;
        }

        @Override public void onWalkRouteSearched(WalkRouteResultV2 result, int code) {
            deliver(WALK, RouteEstimate.providerResult(code == AMapException.CODE_AMAP_SUCCESS,
                result == null ? null : result.getPaths(), Path::getDuration,
                path -> RouteEstimate.providerGeometry(path.getSteps(), WalkStep::getPolyline, Listener::point)));
        }

        @Override public void onDriveRouteSearched(DriveRouteResultV2 result, int code) {
            deliver(DRIVE, RouteEstimate.providerResult(code == AMapException.CODE_AMAP_SUCCESS,
                result == null ? null : result.getPaths(), Listener::driveDuration,
                path -> RouteEstimate.providerGeometry(path.getSteps(), DriveStepV2::getPolyline, Listener::point)));
        }

        @Override public void onBusRouteSearched(BusRouteResultV2 ignored, int code) { }
        @Override public void onRideRouteSearched(RideRouteResultV2 ignored, int code) { }

        private static long driveDuration(DrivePathV2 path) {
            var cost = path.getCost();
            float seconds = cost == null ? 0 : cost.getDuration();
            return Float.isFinite(seconds) && seconds > 0 ? Math.max(1L, (long) seconds) : 0;
        }

        private static RouteEstimate.Point point(LatLonPoint point) {
            return new RouteEstimate.Point(point.getLatitude(), point.getLongitude());
        }

        private void deliver(RouteEstimate.Mode mode, RouteEstimate.Result result) {
            ItineraryEstimatePanel panel = owner.get();
            if (panel != null) panel.host.runOnUiThread(() -> panel.receive(token, mode, result));
        }
    }

    private void receive(RouteEstimate.Query token, RouteEstimate.Mode mode, RouteEstimate.Result result) {
        if (host.isFinishing() || host.isDestroyed() || !estimate.finish(token, mode, result)) return;
        if (!estimate.pending()) stopTimer();
        setStatus(estimate.display());
        roads.onRoadResult(token.segment, mode, result);
    }

    private void stopTimer() {
        if (timeout != null) main.removeCallbacks(timeout);
        timeout = null;
    }

    private void setStatus(String message) {
        status.setText(message);
        status.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        refreshCard();
    }

    private static LatLonPoint point(ItineraryRoute.Stop stop) {
        return new LatLonPoint(stop.latitude, stop.longitude);
    }
}
