package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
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
 *
 * <p>Applying an in-session edit republishes the same edited route through
 * {@link #publishEdited(ItineraryRoute)} (#123): every {@link Line} carries the
 * directed leg it belongs to, so a leg whose direction or endpoints changed loses
 * its old road at once and is marked {@link Leg#roadPending} for a fresh query,
 * while a surviving directed leg keeps its road. Cancelling the edit publishes
 * nothing, so the drawn trip is untouched.
 */
public record TripMapPreview(ItineraryRoute route, List<Line> lines, List<Leg> legs) {
    public record Point(double latitude,double longitude) {}

    /** One provider polyline part, tagged with its directed leg (from stop to stop). */
    public record Line(String fromId,String toId,boolean walking,List<Point> points) {}

    /**
     * One adjacent directed leg of {@link #route}. {@code walking} is the mode the
     * road is drawn in (true walk, false drive/taxi), or null when no road is
     * drawn for the leg (public transit). {@code roadPending} marks a leg changed
     * by an edit whose fresh road still has to be queried before it can be drawn;
     * legs of the original draft are never pending, so a pending/unavailable
     * original road is not silently re-queried. {@code roadSeconds} is the
     * queried road's real duration so the session can label the leg with the
     * same result the map draws (#162): positive when a road was found,
     * negative when a fresh query found none, zero when no duration is known
     * yet (never queried, or the original draft carried no road).
     */
    public record Leg(String fromId,String toId,Boolean walking,boolean roadPending,
            long roadSeconds) {
        public Leg(String fromId,String toId,Boolean walking,boolean roadPending) {
            this(fromId,toId,walking,roadPending,0);
        }
    }

    /** Receives a published preview while the map page is in the foreground. */
    public interface Listener { void onTrip(TripMapPreview trip); }

    private static final AtomicReference<TripMapPreview> pending=new AtomicReference<>();
    private static final AtomicReference<Listener> listener=new AtomicReference<>();
    private static final AtomicReference<TripMapPreview> retained=new AtomicReference<>();
    // Edited legs already sent for a fresh road query, keyed by the edited
    // route instance. This lives with the retained draft, not with a map
    // panel instance: rotation recreates the panel while a query is in
    // flight, and a per-panel dedupe let the new panel query the same leg
    // again, after which the old failure resolved the leg and the new
    // success was rejected as no longer pending (#161). A later edit is a
    // new route instance, so its legs query again.
    private static final Map<ItineraryRoute,Set<String>> roadQueriesStarted=new WeakHashMap<>();

    /** A preview without leg bookkeeping (no edit can be derived from it). */
    public TripMapPreview(ItineraryRoute route,List<Line> lines) {
        this(route,lines,List.of());
    }

    /** Legs whose fresh road still has to be queried, in route order. */
    public List<Leg> pendingRoads() {
        List<Leg> waiting=new ArrayList<>();
        for(Leg leg:legs)if(leg.roadPending())waiting.add(leg);
        return List.copyOf(waiting);
    }

    static void publish(PlanTripClient.Draft draft) {
        List<Line> lines=new ArrayList<>();
        List<Leg> legs=new ArrayList<>();
        List<ItineraryRoute.Stop> stops=draft.route().stops();
        for(int i=0;i+1<stops.size();i++){
            var from=stops.get(i);
            var to=stops.get(i+1);
            PlanTripClient.Leg leg=i<draft.legs().size()?draft.legs().get(i):null;
            RouteEstimate.Mode mode=leg==null?null:leg.mapMode();
            legs.add(new Leg(from.id,to.id,
                mode==null?null:mode==RouteEstimate.Mode.WALK,false,
                leg!=null&&leg.road()!=null?leg.road().seconds():0));
            if(leg==null||leg.road()==null||mode==null)continue;
            for(var part:leg.road().lines()){
                List<Point> points=new ArrayList<>(part.size());
                for(var p:part)points.add(new Point(p.latitude(),p.longitude()));
                lines.add(new Line(from.id,to.id,mode==RouteEstimate.Mode.WALK,List.copyOf(points)));
            }
        }
        publish(new TripMapPreview(draft.route(),List.copyOf(lines),List.copyOf(legs)));
    }

    static void publish(TripMapPreview trip) {
        Listener current=listener.get();
        if(current!=null)current.onTrip(trip);
        else pending.set(trip);
    }

    /**
     * Hands the map the same route the session just applied. Returns false and
     * publishes nothing when no draft was ever auto-drawn (no pending or retained
     * preview), so editing such a draft does not invent a map trip. The edited
     * preview also becomes the retained trip immediately: until the map page
     * consumes it, a recreated page must not resurrect the pre-edit order.
     */
    static boolean publishEdited(ItineraryRoute edit) {
        return publishEdited(edit,false);
    }

    /**
     * As {@link #publishEdited(ItineraryRoute)}, for a confirmed draft
     * restored from saved state after the process was reclaimed (#238):
     * the session recovered its stops and revision, but the in-process
     * preview (and its road geometry) died with the old process. The
     * edited order still goes to the map so the markers redraw; no road
     * line, mode or duration is invented for geometry that is gone, and
     * no receipt is persisted to make this work. Without a preview and
     * without that confirmed-restored marker, nothing is published, so
     * editing a draft that was never auto-drawn invents no map trip
     * (#123).
     */
    static boolean publishEdited(ItineraryRoute edit,boolean restoredConfirmed) {
        TripMapPreview base=pending.get();
        if(base==null)base=retained.get();
        if(edit==null)return false;
        TripMapPreview next;
        if(base!=null&&base.route()!=null){
            next=base.edited(edit);
        }else if(restoredConfirmed){
            List<Leg> legs=new ArrayList<>();
            List<ItineraryRoute.Stop> stops=edit.stops();
            for(int i=0;i+1<stops.size();i++)
                legs.add(new Leg(stops.get(i).id,stops.get(i+1).id,null,false));
            next=new TripMapPreview(edit,List.of(),List.copyOf(legs));
        }else return false;
        retained.set(next);
        publish(next);
        return true;
    }

    /**
     * The same trip re-expressed for the edited route: a directed leg that is
     * still adjacent with unchanged endpoint coordinates keeps its road lines;
     * every other leg drops its old lines and, when it has a drawable mode, is
     * marked pending a fresh query. A changed leg keeps the mode of the leg slot
     * it now occupies, matching how the original draft drew that slot.
     */
    TripMapPreview edited(ItineraryRoute edit) {
        List<Line> kept=new ArrayList<>();
        List<Leg> nextLegs=new ArrayList<>();
        List<ItineraryRoute.Stop> stops=edit.stops();
        for(int i=0;i+1<stops.size();i++){
            var from=stops.get(i);
            var to=stops.get(i+1);
            Leg surviving=survivingLeg(from,to);
            if(surviving!=null){
                nextLegs.add(surviving);
                for(Line line:lines){
                    if(line.fromId().equals(from.id)&&line.toId().equals(to.id))kept.add(line);
                }
            }else{
                Boolean walking=i<legs.size()?legs.get(i).walking():null;
                nextLegs.add(new Leg(from.id,to.id,walking,walking!=null));
            }
        }
        return new TripMapPreview(edit,List.copyOf(kept),List.copyOf(nextLegs));
    }

    /** The previous leg for this directed pair, only if both endpoints kept their coordinates. */
    private Leg survivingLeg(ItineraryRoute.Stop from,ItineraryRoute.Stop to) {
        for(Leg leg:legs){
            if(!leg.fromId().equals(from.id)||!leg.toId().equals(to.id))continue;
            var oldFrom=stopById(leg.fromId());
            var oldTo=stopById(leg.toId());
            if(oldFrom!=null&&oldTo!=null
                &&oldFrom.latitude==from.latitude&&oldFrom.longitude==from.longitude
                &&oldTo.latitude==to.latitude&&oldTo.longitude==to.longitude){
                // Keep the leg as it stands: a still-pending road stays
                // pending (a second edit before the fresh query lands must
                // not strand it), and a queried duration stays labelled.
                return leg;
            }
            return null;
        }
        return null;
    }

    private ItineraryRoute.Stop stopById(String id) {
        if(route==null)return null;
        for(var stop:route.stops())if(stop.id.equals(id))return stop;
        return null;
    }

    /**
     * Merges a freshly queried road for one pending leg and republishes. The
     * result is accepted only while the current trip is still the same edit
     * (same route instance) with that leg still pending, so a late answer for a
     * superseded edit or an old direction can never redraw a stale road.
     * Parallel queries for different legs of the same edit merge one by one.
     * Delivery is single-channel through {@link #publish(TripMapPreview)}:
     * the foreground listener receives the merged trip at once, or it stays
     * pending for the map page's next resume. The merged trip is deliberately
     * not returned, so the querying caller cannot hand the same result to the
     * map a second time and redraw it twice (#147). Returns whether the
     * result was accepted.
     */
    static boolean publishRoadResult(TripMapPreview expected,Leg leg,List<Line> road,
            long roadSeconds) {
        TripMapPreview current=pending.get();
        if(current==null)current=retained.get();
        if(current==null||expected==null||current.route()!=expected.route())return false;
        TripMapPreview next=current.withRoad(leg,road,roadSeconds);
        if(next==null)return false;
        retained.set(next);
        publish(next);
        return true;
    }

    /**
     * This trip with one pending leg resolved. The duration rides along
     * so the session label and the drawn road come from the same answer
     * (#162). Geometry and duration are independent (#227): a provider
     * answer with a confirmed duration but no polyline keeps the
     * duration and simply draws no line; only a non-positive duration
     * is unavailable and records a negative value, never invented.
     */
    TripMapPreview withRoad(Leg leg,List<Line> road,long roadSeconds) {
        List<Leg> nextLegs=new ArrayList<>(legs.size());
        boolean resolved=false;
        for(Leg current:legs){
            if(current.equals(leg)&&current.roadPending()){
                nextLegs.add(new Leg(current.fromId(),current.toId(),current.walking(),false,
                    roadSeconds<=0?-1:roadSeconds));
                resolved=true;
            }else nextLegs.add(current);
        }
        if(!resolved)return null;
        List<Line> nextLines=new ArrayList<>();
        for(Line line:lines){
            if(!(line.fromId().equals(leg.fromId())&&line.toId().equals(leg.toId())))nextLines.add(line);
        }
        nextLines.addAll(road);
        return new TripMapPreview(route,List.copyOf(nextLines),List.copyOf(nextLegs));
    }

    /**
     * Claims the one fresh-road query for a pending leg of this edit.
     * Returns false when the same directed leg in the same mode was
     * already claimed for the same route instance — e.g. by the panel
     * instance rotation just replaced — so exactly one query settles
     * the leg and no stale failure can overtake its success (#161).
     */
    static boolean claimRoadQuery(TripMapPreview trip,Leg leg) {
        if(trip==null||trip.route()==null||leg==null)return false;
        synchronized(roadQueriesStarted){
            Set<String> started=roadQueriesStarted.computeIfAbsent(
                trip.route(),route->new HashSet<>());
            return started.add(leg.fromId()+"->"+leg.toId()+"|"+leg.walking());
        }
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

    /**
     * Whether the trip a reused map panel still shows was superseded by a
     * {@link #clear()} (a new selection/request) while the panel was away.
     * The panel's own copy survives clear(), so without this check it kept
     * drawing the old numbered stops and lines as the current draft until
     * rotation recreated it from the (now empty) retained trip (#199). A
     * plain tab switch never clears, so the current trip stays current.
     */
    public static boolean superseded(TripMapPreview shown) {
        return shown!=null&&retained.get()==null;
    }
}
