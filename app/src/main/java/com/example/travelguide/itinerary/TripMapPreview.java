package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Single in-process handoff from a validated draft to the existing map tab. It is never stored to disk.
 *
 * <p>The map page registers a {@link Listener} while it is resumed, so a draft that
 * finishes while the map is already in the foreground is delivered immediately instead
 * of waiting for a later {@code onResume}. Without a listener the preview stays pending
 * for {@link #take()} (the map page's resume fallback). A new selection or a new plan
 * request calls {@link #clear()} so a stale, unconsumed preview is never drawn against
 * a selection it no longer belongs to. All entry points are called on the main thread.
 *
 * <p>Once the map page draws a preview it {@link #retain(TripMapPreview) retains} it
 * here: rotation recreates the page (and its panel) in the same process, and the new
 * panel redraws the retained stops and road lines instead of losing the whole route
 * (#95). The lines can hold tens of thousands of points, so they stay in-process like
 * the pending handoff rather than going into the saved-state Bundle; a process death
 * still drops them, exactly as it drops the pending preview.
 */
public record TripMapPreview(ItineraryRoute route, List<Line> lines) {
    public record Point(double latitude,double longitude) {}
    public record Line(boolean walking,List<Point> points) {}

    /** Receives a published preview while the map page is in the foreground. */
    public interface Listener { void onTrip(TripMapPreview trip); }

    private static final AtomicReference<TripMapPreview> pending=new AtomicReference<>();
    private static final AtomicReference<Listener> listener=new AtomicReference<>();
    private static final AtomicReference<TripMapPreview> retained=new AtomicReference<>();

    static void publish(PlanTripClient.Draft draft) {
        List<Line> lines=new ArrayList<>();
        for(var leg:draft.legs()){
            if(leg.road()==null||leg.mapMode()==null)continue;
            for(var part:leg.road().lines()){
                List<Point> points=new ArrayList<>(part.size());
                for(var p:part)points.add(new Point(p.latitude(),p.longitude()));
                lines.add(new Line(leg.mapMode()==RouteEstimate.Mode.WALK,List.copyOf(points)));
            }
        }
        publish(new TripMapPreview(draft.route(),List.copyOf(lines)));
    }

    static void publish(TripMapPreview trip) {
        Listener current=listener.get();
        if(current!=null)current.onTrip(trip);
        else pending.set(trip);
    }

    /** Registers the foreground map page and immediately delivers any pending preview. */
    public static void listen(Listener next) {
        listener.set(next);
        TripMapPreview waiting=pending.getAndSet(null);
        if(waiting!=null)next.onTrip(waiting);
    }

    public static void unlisten(Listener current) { listener.compareAndSet(current,null); }

    public static TripMapPreview take() { return pending.getAndSet(null); }

    /** Keeps the trip the map page is showing, for redraw after page recreation. */
    public static void retain(TripMapPreview trip) { retained.set(trip); }

    /** The trip last drawn on the map page, or null if none is current. */
    public static TripMapPreview retained() { return retained.get(); }

    /** Drops an unconsumed preview and the retained trip; a new selection/request supersedes both. */
    public static void clear() { pending.set(null); retained.set(null); }
}
