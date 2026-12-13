package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Single in-process handoff from a validated draft to the existing map tab. It is never stored to disk.
 *
 * <p>The map page registers a {@link Listener} while it is resumed, so a draft that
 * finishes while the map is already in the foreground is delivered immediately instead
 * of waiting for a later {@code onResume}. Without a listener the preview stays pending
 * for {@link #take()} (the map page's resume fallback). A new selection or a new plan
 * request takes ownership, so a stale, unconsumed preview is never drawn against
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
 * {@link #publishEdited(ItineraryRoute, String)} (#123): every {@link Line} carries the
 * directed leg it belongs to, so a leg whose direction or endpoints changed loses
 * its old road at once and is marked {@link Leg#roadPending} for a fresh query,
 * while a surviving directed leg keeps its road. Cancelling the edit publishes
 * nothing, so the drawn trip is untouched.
 */
public record TripMapPreview(ItineraryRoute route, List<Line> lines, List<Leg> legs,
        String draftRevision, boolean stopsOnly) {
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
    // A visible conversation observes accepted road changes without
    // consuming the map's pending handoff or replacing its listener (#795).
    private static final Set<Runnable> roadObservers=new CopyOnWriteArraySet<>();

    static void observeRoadResults(Runnable observer) { roadObservers.add(observer); }
    static void unobserveRoadResults(Runnable observer) { roadObservers.remove(observer); }

    // Fresh-road queries in flight, keyed by leg signature (owning
    // draft revision, directed endpoints with coordinates, mode).
    // This lives with the draft, not with a map panel instance:
    // rotation recreates the panel while a query is in flight, and a
    // per-panel dedupe let the new panel query the same leg again,
    // after which the old failure resolved the leg and the new
    // success was rejected as no longer pending (#161). Keying by
    // signature rather than route instance also keeps the claim
    // across a second edit that leaves the leg untouched (#329):
    // that edit is a new route instance, yet the leg, its endpoints
    // and its mode are the same, so no duplicate query races the
    // in-flight one. Settling the leg releases the claim, so a
    // later edit that makes the same leg pending again queries
    // afresh. The claim is bound to the trip instance that claimed
    // it, and an edit that removes the leg invalidates it (#441):
    // a leg deleted and later re-added (same endpoints, same mode)
    // is a new query, so the old query can neither block the fresh
    // claim nor settle the re-added leg with its timeout. Only a
    // leg present in every edit since the claim keeps it (#329).
    private static final Map<String,TripMapPreview> roadQueriesInFlight=new HashMap<>();

    // UI-thread publication right (#796), independent of the draft
    // revision and save operation. Keep it even while no preview is
    // drawn: an older chat must not win while the new one is waiting.
    private static String owner;

    /** A preview without leg bookkeeping (no edit can be derived from it). */
    public TripMapPreview(ItineraryRoute route,List<Line> lines) {
        this(route,lines,List.of(),null,false);
    }

    /** A preview with no owning draft revision: no edit may inherit from it. */
    public TripMapPreview(ItineraryRoute route,List<Line> lines,List<Leg> legs) {
        this(route,lines,legs,null,false);
    }

    /** A preview whose roads are whatever the draft carried (not stops-only). */
    public TripMapPreview(ItineraryRoute route,List<Line> lines,List<Leg> legs,
            String draftRevision) {
        this(route,lines,legs,draftRevision,false);
    }

    /** Legs whose fresh road still has to be queried, in route order. */
    public List<Leg> pendingRoads() {
        List<Leg> waiting=new ArrayList<>();
        for(Leg leg:legs)if(leg.roadPending())waiting.add(leg);
        return List.copyOf(waiting);
    }

    /**
     * Only explicit actions can take over the map. A new selection or
     * plan passes null; an applied edit may keep roads only when its
     * own session still owns the map. Rotate the ticket before callbacks.
     */
    static String claim(String previous) {
        if (previous == null || !previous.equals(owner)) clear();
        owner = java.util.UUID.randomUUID().toString();
        return owner;
    }

    /**
     * The publication ticket for the draft currently on the map, for
     * a chat adopting that draft after the original conversation was
     * exited (#849). Only the matching revision earns the ticket:
     * without it the adopting chat's first edit would claim with a
     * mismatched ticket, clear the retained trip and lose its roads.
     * Null when no current preview carries that revision.
     */
    static String ownerTicketFor(String revision) {
        if (revision == null) return null;
        TripMapPreview current = pending.get();
        if (current == null) current = retained.get();
        return current != null && revision.equals(current.draftRevision())
            ? owner : null;
    }

    /** A late answer still belongs in its chat, but must not switch tabs. */
    static boolean tryPublish(String ticket, PlanTripClient.Draft draft) {
        if (ticket == null || !ticket.equals(owner) || draft == null
                || pending.get() != null || retained.get() != null) return false;
        publish(draft);
        return true;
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
        publish(new TripMapPreview(draft.route(),List.copyOf(lines),List.copyOf(legs),draft.revision()));
    }

    static void publish(TripMapPreview trip) {
        Listener current=listener.get();
        if(current!=null)current.onTrip(trip);
        else pending.set(trip);
    }

    /**
     * Hands the map the same route the session just applied, bound to
     * the draft that produced it by {@code revision} (#328). Only a
     * current preview owned by that same revision is a baseline the
     * edit may inherit roads/modes/durations from. When another
     * draft has become current meanwhile (or the in-process preview
     * died with the process, #238), the confirmed edit still
     * switches the map to its own draft's stops, with no line, mode
     * or duration invented or borrowed from the other draft. A null
     * revision is an unconfirmed draft: nothing is published, so
     * editing a draft that was never confirmed invents no map trip
     * (#123). The edited preview becomes the retained trip at once,
     * so a recreated page cannot resurrect the previous draft.
     */
    static boolean publishEdited(ItineraryRoute edit,String revision) {
        if(edit==null||revision==null)return false;
        TripMapPreview base=pending.get();
        if(base==null)base=retained.get();
        TripMapPreview next;
        if(base!=null&&base.route()!=null&&revision.equals(base.draftRevision())){
            next=base.edited(edit);
        }else{
            List<Leg> legs=new ArrayList<>();
            List<ItineraryRoute.Stop> stops=edit.stops();
            for(int i=0;i+1<stops.size();i++)
                legs.add(new Leg(stops.get(i).id,stops.get(i+1).id,null,false));
            next=new TripMapPreview(edit,List.of(),List.copyOf(legs),revision,true);
        }
        retained.set(next);
        publish(next);
        return true;
    }

    /**
     * Republishes a confirmed draft the session restored from saved
     * state after the process was reclaimed (#726). The pending and
     * retained previews are in-process only, so without this the
     * restored session showed its stops and times while the travel
     * map showed nothing. The road geometry died with the process
     * and is not in the saved state, so the restored preview is
     * stops-only ({@link #stopsOnly}): no line, mode or duration is
     * invented or borrowed from another draft, and no new draft
     * request is sent; the map says the roads were not restored.
     *
     * <p>Only seed an unclaimed process. Rotation is not an explicit
     * change of route, even when this chat's revision differs or a new
     * request has cleared both preview slots but has not finished yet.
     *
     * @return whether a stops-only preview was published
     */
    static boolean restoreConfirmed(ItineraryRoute route,String revision) {
        if (route == null || revision == null || owner != null
                || pending.get() != null || retained.get() != null) return false;
        claim(null);
        // With no baseline, the existing edit fallback publishes stops only.
        return publishEdited(route, revision);
    }

    /**
     * Restores the draft the travel page was showing when the
     * process was reclaimed (#863) -- e.g. while the user was away
     * in external navigation and returns to the travel page before
     * any chat. The route and revision come from that page's saved
     * state; the road geometry died with the process, so the
     * restored preview is stops-only ({@link #stopsOnly}) and the
     * bar says the roads were not restored: no line, mode or
     * duration is invented, and no new draft request is sent. A
     * draft with no revision restores the same way, minus editing
     * rights it never had. Only seed an unclaimed process, exactly
     * like {@link #restoreConfirmed}: a live owner, pending or
     * retained preview means this process already has its trip.
     *
     * @return the restored preview, or the current retained one
     */
    public static TripMapPreview restoreSavedTrip(String routeJson,
            String revision) {
        if (owner != null || pending.get() != null
                || retained.get() != null) return retained.get();
        ItineraryRoute route = ItineraryRoute.parse(routeJson);
        if (route == null) return null;
        claim(null);
        if (revision != null) {
            // With no baseline, the edit fallback publishes stops only.
            publishEdited(route, revision);
        } else {
            List<Leg> legs = new ArrayList<>();
            List<ItineraryRoute.Stop> stops = route.stops();
            for (int i = 0; i + 1 < stops.size(); i++)
                legs.add(new Leg(stops.get(i).id, stops.get(i + 1).id,
                    null, false));
            TripMapPreview restored = new TripMapPreview(route, List.of(),
                List.copyOf(legs), null, true);
            retained.set(restored);
            publish(restored);
        }
        return retained.get();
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
        TripMapPreview next=new TripMapPreview(edit,List.copyOf(kept),
            List.copyOf(nextLegs),draftRevision,stopsOnly);
        // Continuity proof for in-flight claims (#441): a pending leg
        // this edit removed (or changed endpoints/mode, which changes
        // its signature) loses its claim now, so re-adding the same
        // leg in a later edit claims afresh instead of being blocked
        // by — and then settled by — the deleted leg's old query.
        Set<String> surviving=new HashSet<>();
        for(Leg leg:nextLegs){
            if(!leg.roadPending())continue;
            String signature=legSignature(next,leg);
            if(signature!=null)surviving.add(signature);
        }
        synchronized(roadQueriesInFlight){
            for(Leg leg:legs){
                if(!leg.roadPending())continue;
                String signature=legSignature(this,leg);
                if(signature!=null&&!surviving.contains(signature))
                    roadQueriesInFlight.remove(signature);
            }
        }
        return next;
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
     * result is accepted while the current trip is the same edit, or a
     * later edit of the same draft in which this leg survived unchanged
     * (same directed endpoints, coordinates and mode, still pending,
     * #329), so the in-flight query a second edit kept can still land.
     * A result from another draft, or for a leg that changed, is
     * rejected, so a late answer can never redraw a stale road.
     * Settling releases the leg's query claim either way.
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
        try{
            TripMapPreview current=pending.get();
            if(current==null)current=retained.get();
            if(current==null||expected==null||leg==null)return false;
            boolean sameEdit=current.route()==expected.route()
                &&java.util.Objects.equals(current.draftRevision(),expected.draftRevision());
            // Across edits only the query that was actually kept in
            // flight may land; an unclaimed result for a superseded
            // edit stays rejected (#147).
            String signature=legSignature(expected,leg);
            boolean inFlight;
            synchronized(roadQueriesInFlight){
                // Only the claiming trip's own query may land across
                // edits (#441): after a delete-and-re-add the claim
                // belongs to the re-added leg's fresh query, so the
                // old query's result is stale even though its leg
                // signature matches again.
                inFlight=signature!=null
                    &&roadQueriesInFlight.get(signature)==expected;
            }
            boolean sameDraftLeg=inFlight
                &&expected.draftRevision()!=null
                &&expected.draftRevision().equals(current.draftRevision())
                &&sameLegEndpoints(expected,current,leg);
            if(!sameEdit&&!sameDraftLeg)return false;
            TripMapPreview next=current.withRoad(leg,road,roadSeconds);
            if(next==null)return false;
            retained.set(next);
            publish(next);
            for(Runnable observer:roadObservers)observer.run();
            return true;
        }finally{
            String signature=expected==null||leg==null?null:legSignature(expected,leg);
            // Release only this trip's own claim: a stale query
            // settling late must not release the fresh claim a
            // re-added leg took meanwhile (#441).
            if(signature!=null)synchronized(roadQueriesInFlight){
                roadQueriesInFlight.remove(signature,expected);
            }
        }
    }

    /** Both trips carry this directed leg between identical endpoint coordinates. */
    private static boolean sameLegEndpoints(TripMapPreview a,TripMapPreview b,Leg leg) {
        var aFrom=a.stopById(leg.fromId());
        var aTo=a.stopById(leg.toId());
        var bFrom=b.stopById(leg.fromId());
        var bTo=b.stopById(leg.toId());
        return aFrom!=null&&aTo!=null&&bFrom!=null&&bTo!=null
            &&aFrom.latitude==bFrom.latitude&&aFrom.longitude==bFrom.longitude
            &&aTo.latitude==bTo.latitude&&aTo.longitude==bTo.longitude;
    }

    /**
     * Identity of one pending-leg query: owning draft (revision, or
     * the route instance for an unowned preview), directed endpoint
     * ids and coordinates, and mode. Null when the leg's endpoints
     * are not in the trip.
     */
    private static String legSignature(TripMapPreview trip,Leg leg) {
        if(trip==null||trip.route()==null||leg==null)return null;
        var from=trip.stopById(leg.fromId());
        var to=trip.stopById(leg.toId());
        if(from==null||to==null)return null;
        String owner=trip.draftRevision()!=null
            ?"rev:"+trip.draftRevision()
            :"route:"+System.identityHashCode(trip.route());
        return owner+"|"+leg.fromId()+"->"+leg.toId()+"|"+leg.walking()
            +"|"+from.latitude+","+from.longitude
            +"|"+to.latitude+","+to.longitude;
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
        return new TripMapPreview(route,List.copyOf(nextLines),List.copyOf(nextLegs),draftRevision,stopsOnly);
    }

    /**
     * Claims the one fresh-road query for a pending leg. Returns
     * false when the same leg of the same draft is already in
     * flight — claimed by the panel instance rotation just replaced
     * (#161), or before a second edit that left the leg unchanged
     * (#329) — so exactly one query settles the leg and no stale
     * failure can overtake its success.
     */
    static boolean claimRoadQuery(TripMapPreview trip,Leg leg) {
        if(leg==null||!leg.roadPending())return false;
        String signature=legSignature(trip,leg);
        if(signature==null)return false;
        synchronized(roadQueriesInFlight){
            return roadQueriesInFlight.putIfAbsent(signature,trip)==null;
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
    public static void clear() {
        owner = null;
        pending.set(null);
        retained.set(null);
        synchronized (roadQueriesInFlight) { roadQueriesInFlight.clear(); }
    }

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
