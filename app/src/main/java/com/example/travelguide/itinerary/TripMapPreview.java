package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Single in-process handoff from a validated draft to the existing map tab. It is never stored to disk. */
public record TripMapPreview(ItineraryRoute route, List<Line> lines, int roadCount) {
    public record Point(double latitude,double longitude) {}
    public record Line(boolean walking,List<Point> points) {}
    private static final AtomicReference<TripMapPreview> pending=new AtomicReference<>();

    static void publish(PlanTripClient.Draft draft) {
        List<Line> lines=new ArrayList<>();
        int roads=0;
        for(var leg:draft.legs()){
            if(leg.road()==null||leg.mapMode()==null)continue;
            for(var part:leg.road().lines()){
                List<Point> points=new ArrayList<>(part.size());
                for(var p:part)points.add(new Point(p.latitude(),p.longitude()));
                lines.add(new Line(leg.mapMode()==RouteEstimate.Mode.WALK,List.copyOf(points)));
            }
            roads++;
        }
        pending.set(new TripMapPreview(draft.route(),List.copyOf(lines),roads));
    }

    public static TripMapPreview take() { return pending.getAndSet(null); }
}
