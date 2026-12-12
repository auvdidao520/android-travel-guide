package com.example.travelguide.itinerary;

import android.content.Context;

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

import java.lang.ref.WeakReference;
import java.util.function.Consumer;

/**
 * One directed AMap road query (walk or drive) between two saved stops, shared
 * by the editor's explicit estimate and the edited-trip road refresh (#123).
 * Callers gate on configured key and consent before calling, and own their
 * timeout: an unavailable SDK answer is delivered as
 * {@link RouteEstimate#UNAVAILABLE}, never as an invented road.
 *
 * <p>The SDK listener only weakly references the callback, so SDK work that
 * outlives a screen does not retain its Activity; the caller must keep the
 * callback strongly reachable until it is done with the answer. The callback
 * runs on the SDK thread; callers post to the UI thread themselves.
 */
final class AmapRoadSearch {
    private AmapRoadSearch() { }

    static void search(Context host, ItineraryRoute.Stop from, ItineraryRoute.Stop to,
            RouteEstimate.Mode mode, Consumer<RouteEstimate.Result> callback) {
        try {
            Context app = host.getApplicationContext();
            ServiceSettings.updatePrivacyShow(app, true, true);
            ServiceSettings.updatePrivacyAgree(app, true);
            RouteSearchV2 search = new RouteSearchV2(app);
            RouteSearchV2.FromAndTo endpoints =
                new RouteSearchV2.FromAndTo(point(from), point(to));
            search.setRouteSearchListener(new Listener(callback, mode, from, to));
            if (mode == RouteEstimate.Mode.WALK) {
                var walk = new RouteSearchV2.WalkRouteQuery(endpoints);
                walk.setShowFields(RouteSearchV2.ShowFields.COST | RouteSearchV2.ShowFields.POLINE);
                search.calculateWalkRouteAsyn(walk);
            } else {
                var drive = new RouteSearchV2.DriveRouteQuery(endpoints,
                    RouteSearchV2.DrivingStrategy.DEFAULT, null, null, null);
                drive.setShowFields(RouteSearchV2.ShowFields.COST | RouteSearchV2.ShowFields.POLINE);
                search.calculateDriveRouteAsyn(drive);
            }
        } catch (AMapException | RuntimeException | LinkageError unavailable) {
            callback.accept(RouteEstimate.UNAVAILABLE);
        }
    }

    private static LatLonPoint point(ItineraryRoute.Stop stop) {
        return new LatLonPoint(stop.latitude, stop.longitude);
    }

    private static final class Listener implements RouteSearchV2.OnRouteSearchListener {
        private final WeakReference<Consumer<RouteEstimate.Result>> callback;
        private final RouteEstimate.Mode mode;
        // Requested endpoints, so candidate selection can judge
        // whether a polyline actually covers this leg (#594).
        private final RouteEstimate.Point from;
        private final RouteEstimate.Point to;

        Listener(Consumer<RouteEstimate.Result> callback, RouteEstimate.Mode mode,
                ItineraryRoute.Stop from, ItineraryRoute.Stop to) {
            this.callback = new WeakReference<>(callback);
            this.mode = mode;
            this.from = new RouteEstimate.Point(from.latitude, from.longitude);
            this.to = new RouteEstimate.Point(to.latitude, to.longitude);
        }

        @Override public void onWalkRouteSearched(WalkRouteResultV2 result, int code) {
            if (mode != RouteEstimate.Mode.WALK) return;
            deliver(RouteEstimate.providerResult(code == AMapException.CODE_AMAP_SUCCESS,
                result == null ? null : result.getPaths(), Path::getDuration,
                path -> RouteEstimate.providerGeometry(path.getSteps(), WalkStep::getPolyline, Listener::point), from, to));
        }

        @Override public void onDriveRouteSearched(DriveRouteResultV2 result, int code) {
            if (mode != RouteEstimate.Mode.DRIVE) return;
            deliver(RouteEstimate.providerResult(code == AMapException.CODE_AMAP_SUCCESS,
                result == null ? null : result.getPaths(), Listener::driveDuration,
                path -> RouteEstimate.providerGeometry(path.getSteps(), DriveStepV2::getPolyline, Listener::point), from, to));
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

        private void deliver(RouteEstimate.Result result) {
            Consumer<RouteEstimate.Result> current = callback.get();
            if (current != null) current.accept(result);
        }
    }
}
