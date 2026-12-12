package com.example.travelguide.itinerary;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.example.travelguide.places.AmapGate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Fresh road query for one leg an edit changed (#123). The edited trip is
 * already published without the old-direction line; this queries the new
 * direction in the leg's kept mode and merges the answer back through
 * {@link TripMapPreview#publishRoadResult}, which rejects it if the leg
 * changed or another draft superseded this trip meanwhile; a newer
 * edit that left the leg unchanged keeps this query (#329). A timeout or unavailable answer
 * resolves the leg with no line rather than resurrecting the old road.
 *
 * <p>Only runs once the map page shows the edited trip, under the same
 * configured-key and consent gate as every other AMap entry point; the
 * caller checks the gate first so it can retry after consent is granted.
 */
public final class TripRoadQuery {
    private static final long TIMEOUT_MS = 12_000;

    private TripRoadQuery() { }

    public static void query(Context host, TripMapPreview trip, TripMapPreview.Leg leg) {
        if (trip == null || trip.route() == null || leg == null || leg.walking() == null
                || !AmapGate.hasConfiguredKey(host) || !AmapGate.hasConsent(host)) return;
        ItineraryRoute.Stop from = null, to = null;
        for (var stop : trip.route().stops()) {
            if (stop.id.equals(leg.fromId())) from = stop;
            if (stop.id.equals(leg.toId())) to = stop;
        }
        if (from == null || to == null) return;
        // Exactly one query per pending leg of a draft, claimed
        // against the draft rather than the calling panel: a panel
        // recreated by rotation (#161), or a second edit that left
        // the leg unchanged (#329), must not duplicate the in-flight
        // query, whose failure could otherwise settle the leg before
        // the duplicate's success arrives. The timeout below
        // guarantees the claimed query always settles the leg and
        // releases the claim.
        if (!TripMapPreview.claimRoadQuery(trip, leg)) return;
        Handler main = new Handler(Looper.getMainLooper());
        AtomicBoolean delivered = new AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<Runnable> timeout =
            new java.util.concurrent.atomic.AtomicReference<>();
        // The timeout runnable keeps this callback reachable until the answer
        // or the timeout, whichever first; both resolve on the main thread.
        Consumer<RouteEstimate.Result> callback = result -> main.post(() -> {
            if (!delivered.compareAndSet(false, true)) return;
            Runnable pendingTimeout = timeout.get();
            if (pendingTimeout != null) main.removeCallbacks(pendingTimeout);
            List<TripMapPreview.Line> road = new ArrayList<>();
            for (var part : result.lines()) {
                List<TripMapPreview.Point> points = new ArrayList<>(part.size());
                for (var point : part) {
                    points.add(new TripMapPreview.Point(point.latitude(), point.longitude()));
                }
                road.add(new TripMapPreview.Line(leg.fromId(), leg.toId(), leg.walking(),
                    List.copyOf(points)));
            }
            // Single delivery channel: publishRoadResult hands the merged
            // trip to the foreground map listener, or leaves it pending for
            // the next resume. Forwarding it here as well redrew the same
            // result twice (#147).
            TripMapPreview.publishRoadResult(trip, leg, List.copyOf(road), result.seconds());
        });
        Runnable expire = () -> callback.accept(RouteEstimate.UNAVAILABLE);
        timeout.set(expire);
        main.postDelayed(expire, TIMEOUT_MS);
        if (from.latitude == to.latitude && from.longitude == to.longitude) {
            callback.accept(RouteEstimate.UNAVAILABLE);
            return;
        }
        AmapRoadSearch.search(host, from, to,
            leg.walking() ? RouteEstimate.Mode.WALK : RouteEstimate.Mode.DRIVE, callback);
    }
}
