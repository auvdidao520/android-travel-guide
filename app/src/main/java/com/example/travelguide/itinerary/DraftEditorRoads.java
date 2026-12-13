package com.example.travelguide.itinerary;

import android.os.SystemClock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** Validated roads owned by one chat draft, not by the currently drawn travel map. */
final class DraftEditorRoads {
    record Road(RouteEstimate.Segment segment, RouteEstimate.Mode mode, RouteEstimate.Result result) {}
    record Ticket(String owner, String key) {}
    private record Pending(DraftEditorRoads evidence, long expiration) {}

    // The outgoing handoffs are bounded and use opaque, single-use tickets.
    // Only the internal Activities touch them, on the main thread. Neither
    // a request receipt nor a polyline is sent through the Intent/Bundle.
    private static final int MAX_HANDOFFS = 4;
    private static final long HANDOFF_MS = 60_000;
    private static final LinkedHashMap<String, Pending> handoffs = new LinkedHashMap<>();

    private final String owner;
    private final String revision;
    private final ItineraryRoute route;
    private final List<Road> roads;

    private DraftEditorRoads(String owner, String revision, ItineraryRoute route, List<Road> roads) {
        this.owner = owner;
        this.revision = revision;
        this.route = route;
        this.roads = List.copyOf(roads);
    }

    static DraftEditorRoads from(PlanTripClient.Draft draft) {
        if (draft == null || draft.revision() == null || draft.route() == null
                || draft.legs().size() != draft.route().stops().size() - 1) return null;
        List<Road> roads = new ArrayList<>();
        for (int i = 0; i < draft.legs().size(); i++) {
            PlanTripClient.Leg leg = draft.legs().get(i);
            // The wire parser already verified the ordered endpoints
            // and coordinates against the request, as well as this mode.
            RouteEstimate.Mode mode = leg.mapMode();
            if (mode != null && "ready".equals(leg.state()) && leg.road() != null
                    && leg.road().seconds() > 0) {
                roads.add(new Road(RouteEstimate.segment(draft.route(), i), mode, leg.road()));
            }
        }
        return roads.isEmpty() ? null
            : new DraftEditorRoads(UUID.randomUUID().toString(), draft.revision(), draft.route(), roads);
    }

    boolean owns(ItineraryRoute current, String currentRevision) {
        return current != null && revision.equals(currentRevision)
            && route.toJson().equals(current.toJson());
    }

    Ticket offer(ItineraryRoute current, String currentRevision) {
        if (!owns(current, currentRevision) || roads.isEmpty()) return null;
        long now = SystemClock.elapsedRealtime();
        handoffs.values().removeIf(p -> p.expiration() <= now);
        if (handoffs.size() >= MAX_HANDOFFS) handoffs.remove(handoffs.keySet().iterator().next());
        String key = UUID.randomUUID().toString();
        handoffs.put(key, new Pending(this, now + HANDOFF_MS));
        return new Ticket(owner, key);
    }

    static DraftEditorRoads receive(String claimedOwner, String key,
            ItineraryRoute original, String revision) {
        Pending pending = handoffs.get(key);
        if (pending == null) return null;
        if (pending.expiration() <= SystemClock.elapsedRealtime()) {
            handoffs.remove(key);
            return null;
        }
        DraftEditorRoads offered = pending.evidence();
        if (!offered.owner.equals(claimedOwner) || !offered.owns(original, revision)) return null;
        handoffs.remove(key);
        return offered;
    }

    void revokeHandoffs() {
        handoffs.values().removeIf(p -> owner.equals(p.evidence().owner));
    }

    /** No lookup by a name, unordered pair, or a path from another chat. */
    List<Road> surviving(ItineraryRoute edited) {
        List<Road> kept = new ArrayList<>();
        for (RouteEstimate.Segment segment : RouteEstimate.segments(edited, null)) {
            for (Road road : roads) {
                if (samePoint(segment.from(), road.segment().from())
                        && samePoint(segment.to(), road.segment().to())) {
                    kept.add(new Road(segment, road.mode(), road.result()));
                }
            }
        }
        return kept;
    }

    DraftEditorRoads afterEdit(ItineraryRoute edit) {
        List<Road> kept = surviving(edit);
        // A leg removed by an accepted edit cannot reappear from stale
        // evidence if a later edit puts the old stop back.
        return kept.isEmpty() ? null : new DraftEditorRoads(owner, revision, edit, kept);
    }

    private static boolean samePoint(ItineraryRoute.Stop a, ItineraryRoute.Stop b) {
        return a.id.equals(b.id) && a.latitude == b.latitude && a.longitude == b.longitude;
    }
}
