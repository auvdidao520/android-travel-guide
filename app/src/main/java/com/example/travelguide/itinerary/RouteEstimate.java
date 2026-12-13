package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/** The duration of each mode is scoped to a single explicit query for an adjacent pair. */
final class RouteEstimate {
    private static final int MAX_GEOMETRY_POINTS = 20_000;
    // A provider polyline starts/ends at the road nearest each
    // endpoint, so some snap offset is normal. Beyond this the line
    // plainly never reaches the requested endpoint (#594), matching
    // the Node Web-service lookup (#562).
    private static final double MAX_ENDPOINT_OFFSET_M = 1_000;
    // Near-ties may be due to snapping. Only reject the direction when
    // BOTH endpoints clearly favour the opposite stop, as on the server.
    private static final double REVERSE_ENDPOINT_ADVANTAGE_M = 25;
    static final Result UNAVAILABLE = new Result(0, Collections.emptyList());
    enum Mode { WALK, DRIVE }

    /**
     * One offered leg. {@code fromLabel}/{@code toLabel} are the
     * map's stop numbers for the endpoints (#725): same-name stops
     * ("入口 → 入口" twice) must still read as different legs in the
     * picker, the status line and for screen readers, matching the
     * numbered pins/timeline. Empty when a caller built the leg
     * without a route context; the label then falls back to names.
     * Numbering never changes the endpoints a query sends.
     */
    record Segment(ItineraryRoute.Stop from, ItineraryRoute.Stop to,
            String fromLabel, String toLabel) {
        Segment(ItineraryRoute.Stop from, ItineraryRoute.Stop to) {
            this(from, to, "", "");
        }

        String label() {
            return numbered(fromLabel, from.name) + " → " + numbered(toLabel, to.name);
        }

        private static String numbered(String number, String name) {
            return number == null || number.isEmpty() ? name : number + ". " + name;
        }

        boolean samePoint() { return from.latitude == to.latitude && from.longitude == to.longitude; }
    }

    static Segment segment(ItineraryRoute route, int index) {
        return new Segment(route.stops().get(index), route.stops().get(index + 1),
            Integer.toString(index + 1), Integer.toString(index + 2));
    }

    /**
     * Legs the road query may offer. With a saved day layout only
     * same-day neighbours pair up — never a leg bridging two days
     * (#195); without one, the route's own adjacent pairs apply.
     */
    static List<Segment> segments(ItineraryRoute route, ItineraryDays days) {
        List<Segment> legs = new ArrayList<>();
        if (days == null) {
            for (int i = 0; i + 1 < route.stops().size(); i++) legs.add(segment(route, i));
            return Collections.unmodifiableList(legs);
        }
        java.util.Map<String, ItineraryRoute.Stop> byId = new java.util.HashMap<>();
        for (ItineraryRoute.Stop stop : route.stops()) byId.put(stop.id, stop);
        // The same numbering the pins and timeline show (#725):
        // route order for one day, day-within ("1-2") across days.
        java.util.Map<String, String> numbers =
            ItineraryDays.stopLabels(route, days, false);
        for (ItineraryDays.Day day : days.days) {
            for (int i = 0; i + 1 < day.stopIds.size(); i++) {
                ItineraryRoute.Stop from = byId.get(day.stopIds.get(i));
                ItineraryRoute.Stop to = byId.get(day.stopIds.get(i + 1));
                if (from != null && to != null)
                    legs.add(new Segment(from, to,
                        numbers.getOrDefault(from.id, ""),
                        numbers.getOrDefault(to.id, "")));
            }
        }
        return Collections.unmodifiableList(legs);
    }

    /**
     * Whether two offered-leg lists are substantively the same legs.
     * A result callback re-renders with a fresh list object whose
     * content is unchanged; an already-open segment picker must stay
     * usable then, instead of swallowing the tap on an identity check
     * (#223). A genuinely different list still invalidates the picker.
     */
    static boolean sameLegs(List<Segment> offered, List<Segment> current) {
        return offered != null && offered.equals(current);
    }

    /**
     * Timeline leg under each stop, keyed by the stop's id: exactly the
     * offered legs, so with a day layout a stop shows only its same-day
     * successor and no cross-day distance or duration appears (#222).
     * The queried duration for that leg is looked up by the same
     * from->to pair, so a same-day result lands under its stop.
     */
    static java.util.Map<String, Segment> timelineLegs(List<Segment> legs) {
        java.util.Map<String, Segment> byFrom = new java.util.HashMap<>();
        if (legs != null) {
            for (Segment leg : legs) {
                if (leg != null) byFrom.putIfAbsent(leg.from().id, leg);
            }
        }
        return byFrom;
    }

    record Point(double latitude, double longitude) { }

    // Preserved per provider step: not flattened into one synthetic connecting line.
    record Result(long seconds, List<List<Point>> lines) { }

    static final class Query {
        final Segment segment;
        Result walk, drive;
        Query(Segment segment) { this.segment = segment; }
    }

    // Latest query per segment: different legs may be in flight at once
    // and each keeps its own result (#221); only a retry of the same leg
    // supersedes its predecessor. `latest` is the segment the status
    // line describes.
    private final Map<Segment, Query> queries = new HashMap<>();
    private Query latest;

    Query begin(Segment segment) {
        // A leg is its direction and endpoint ids/coordinates, not
        // the Segment object (#620): saving an unrelated stop
        // change re-reads the route from storage under fresh Stop
        // objects, and the unchanged leg's in-flight query (kept
        // by retainLegs on exactly this identity) must still bar
        // a duplicate. Two racing queries let the older failure
        // erase the newer query's road line.
        for (Query existing : queries.values())
            if (pending(existing) && sameEndpoints(existing.segment, segment))
                return null;
        // A settled query for the same leg is replaced whole, so
        // its late callbacks are rejected by finish below.
        queries.values().removeIf(existing -> sameEndpoints(existing.segment, segment));
        Query query = new Query(segment);
        queries.put(segment, query);
        latest = query;
        return query;
    }

    void clear() { queries.clear(); latest = null; }

    /**
     * Keep queries whose directed leg survives an edit (#568): same
     * direction and same endpoint ids/coordinates, even under fresh
     * Stop objects after a re-parse. Replacing an unrelated stop
     * used to clear every query while the timeline kept the
     * unchanged leg's 查询中 marker, so it waited forever. Queries
     * for changed legs are dropped and their late results rejected
     * by {@link #finish}; the caller cancels their timers/callbacks.
     *
     * @return the dropped queries, in no particular order
     */
    List<Query> retainLegs(List<Segment> surviving) {
        List<Query> dropped = new ArrayList<>();
        queries.values().removeIf(query -> {
            boolean keep = surviving != null && surviving.stream()
                .anyMatch(leg -> leg != null && sameEndpoints(leg, query.segment));
            if (!keep) dropped.add(query);
            return !keep;
        });
        if (latest != null && dropped.contains(latest)) {
            latest = null;
            for (Query query : queries.values())
                if (pending(query)) { latest = query; break; }
            if (latest == null && !queries.isEmpty())
                latest = queries.values().iterator().next();
        }
        return dropped;
    }

    private static boolean sameEndpoints(Segment a, Segment b) {
        return sameStop(a.from(), b.from()) && sameStop(a.to(), b.to());
    }

    private static boolean sameStop(ItineraryRoute.Stop a, ItineraryRoute.Stop b) {
        return a.id.equals(b.id) && a.latitude == b.latitude
            && a.longitude == b.longitude;
    }

    boolean pending() {
        for (Query query : queries.values()) if (pending(query)) return true;
        return false;
    }

    static boolean pending(Query query) {
        return query != null && (query.walk == null || query.drive == null);
    }

    boolean finish(Query token, Mode mode, Result result) {
        // Identity, not the segment key (#620): a superseded or
        // dropped token is no longer among the live queries, so
        // only the latest query for a leg can change its result.
        if (token == null || !queries.containsValue(token)) return false;
        if (mode == Mode.WALK && token.walk == null) token.walk = result;
        else if (mode == Mode.DRIVE && token.drive == null) token.drive = result;
        else return false;
        return true;
    }

    String display() {
        if (latest == null) return "";
        return latest.segment.label() + "\n步行：" + duration(latest.walk) + " · 驾车：" + duration(latest.drive);
    }

    /**
     * Pick one candidate whole: its own duration with its own
     * geometry, never spliced. A drawable candidate must also cover
     * the requested endpoints (#594): every step may have a valid
     * polyline yet the line ends kilometres short of the
     * destination, and that truncated line must not beat a complete
     * later candidate in the same response. A truncated candidate
     * degrades to duration-only like an incomplete one (#471).
     * A clearly reversed candidate is for the other direction and
     * must not contribute even a duration (#844).
     */
    static <T> Result providerResult(boolean success, List<T> paths, ToLongFunction<T> duration,
            Function<T, List<List<Point>>> geometry, Point from, Point to) {
        if (success && paths != null) {
            Result durationOnly = null;
            for (T path : paths) {
                if (path == null) continue;
                long seconds = duration.applyAsLong(path);
                if (seconds <= 0) continue;
                List<List<Point>> lines = geometry.apply(path);
                EndpointFit fit = endpointFit(lines, from, to);
                if (fit == EndpointFit.REVERSED) continue;
                if (fit == EndpointFit.FORWARD) {
                    // A drawable candidate wins over an earlier
                    // duration-only one in the same response, with its
                    // own duration (#398); never splice one candidate's
                    // time onto another's geometry.
                    return new Result(seconds, lines);
                }
                if (durationOnly == null) {
                    durationOnly = new Result(seconds, Collections.emptyList());
                }
            }
            // Every candidate was duration-only: keep the first
            // credible duration and invent no line.
            if (durationOnly != null) return durationOnly;
        }
        return UNAVAILABLE;
    }

    private enum EndpointFit { INCOMPLETE, FORWARD, REVERSED }

    private static EndpointFit endpointFit(List<List<Point>> lines, Point from, Point to) {
        if (from == null || to == null || lines == null || lines.isEmpty()) return EndpointFit.INCOMPLETE;
        List<Point> firstLine = lines.get(0);
        List<Point> lastLine = lines.get(lines.size() - 1);
        if (firstLine == null || firstLine.isEmpty()
                || lastLine == null || lastLine.isEmpty()) return EndpointFit.INCOMPLETE;

        Point first = firstLine.get(0), last = lastLine.get(lastLine.size() - 1);
        double forwardStart = metresBetween(first, from), forwardEnd = metresBetween(last, to);
        double reverseStart = metresBetween(first, to), reverseEnd = metresBetween(last, from);
        if (reverseStart <= MAX_ENDPOINT_OFFSET_M && reverseEnd <= MAX_ENDPOINT_OFFSET_M
                && reverseStart + REVERSE_ENDPOINT_ADVANTAGE_M <= forwardStart
                && reverseEnd + REVERSE_ENDPOINT_ADVANTAGE_M <= forwardEnd)
            return EndpointFit.REVERSED;
        return forwardStart <= MAX_ENDPOINT_OFFSET_M && forwardEnd <= MAX_ENDPOINT_OFFSET_M
            ? EndpointFit.FORWARD : EndpointFit.INCOMPLETE;
    }

    private static double metresBetween(Point a, Point b) {
        return metresBetween(a.latitude, a.longitude, b.latitude, b.longitude);
    }

    private static double metresBetween(double lat1, double lon1, double lat2, double lon2) {
        double lat = Math.toRadians(lat2 - lat1);
        double lng = Math.toRadians(lon2 - lon1);
        double h = Math.sin(lat / 2) * Math.sin(lat / 2)
            + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
            * Math.sin(lng / 2) * Math.sin(lng / 2);
        return 2 * 6_371_000 * Math.asin(Math.min(1, Math.sqrt(h)));
    }

    /**
     * Drawable geometry only when every provider step contributes a
     * usable line (#471). A step with no polyline, an invalid point,
     * or a line collapsing to one point means the candidate cannot
     * be drawn whole: return no lines at all rather than a partial
     * route that stops short of the destination, so
     * {@link #providerResult} can prefer a later complete candidate
     * and otherwise keep just the confirmable duration. No straight
     * line is ever invented to bridge the gap.
     *
     * One exception (#722), matching the Node lookup: a zero-length
     * step whose single point is exactly where its neighbours
     * already join (A-&gt;B, B-&gt;B, B-&gt;C) leaves no gap, so
     * that step alone is skipped and the candidate keeps its own
     * line and duration. A collapsed step anywhere else --
     * separated, leading, trailing, or joining only one side --
     * still fails the whole road.
     */
    static <S, P> List<List<Point>> providerGeometry(List<S> steps,
            Function<S, List<P>> stepPoints, Function<P, Point> convert) {
        if (steps == null || steps.isEmpty()) return Collections.emptyList();
        List<List<Point>> parsed = new ArrayList<>();
        int pointCount = 0;
        for (S step : steps) {
            List<P> points = step == null ? null : stepPoints.apply(step);
            if (points == null || points.isEmpty()) return Collections.emptyList();
            if (points.size() > MAX_GEOMETRY_POINTS - pointCount) return Collections.emptyList();
            pointCount += points.size();
            List<Point> line = new ArrayList<>();
            for (P raw : points) {
                Point point = raw == null ? null : convert.apply(raw);
                if (point == null || !Double.isFinite(point.latitude) || Math.abs(point.latitude) > 90
                        || !Double.isFinite(point.longitude) || Math.abs(point.longitude) > 180) {
                    return Collections.emptyList();
                } else if (line.isEmpty() || !line.get(line.size() - 1).equals(point)) {
                    line.add(point);
                }
            }
            parsed.add(Collections.unmodifiableList(line));
        }
        List<List<Point>> polylines = new ArrayList<>();
        for (int i = 0; i < parsed.size(); i++) {
            List<Point> line = parsed.get(i);
            if (line.size() > 1) {
                polylines.add(line);
                continue;
            }
            Point point = line.get(0);
            List<Point> previous = i > 0 ? parsed.get(i - 1) : null;
            List<Point> next = i + 1 < parsed.size() ? parsed.get(i + 1) : null;
            boolean joined = previous != null && next != null
                && previous.get(previous.size() - 1).equals(point)
                && next.get(0).equals(point);
            if (!joined) return Collections.emptyList();
        }
        return polylines.isEmpty() ? Collections.emptyList()
            : Collections.unmodifiableList(polylines);
    }

    /** Straight-line metres between saved coordinates; labelled as such, never a road distance. */
    /**
     * Straight-line total over exactly the legs {@link #segments}
     * offers: same-day neighbours under a saved layout, original
     * adjacency without one. The history card must not sum the
     * original order once days reorder stops (#463).
     */
    static double straightTotal(ItineraryRoute route, ItineraryDays days) {
        double total = 0;
        for (Segment leg : segments(route, days))
            total += straightMeters(leg.from(), leg.to());
        return total;
    }

    static double straightMeters(ItineraryRoute.Stop from, ItineraryRoute.Stop to) {
        return metresBetween(from.latitude, from.longitude, to.latitude, to.longitude);
    }

    static String formatDistance(double meters) {
        if (!Double.isFinite(meters) || meters < 0) return "—";
        if (meters < 1000) return Math.round(meters) + " 米";
        return String.format(java.util.Locale.CHINA, "%.1f 公里", meters / 1000);
    }

    static String duration(Result result) {
        if (result == null) return "查询中…";
        long seconds = result.seconds;
        if (seconds <= 0) return "暂不可用";
        if (seconds < 60) return "不到 1 分钟";
        long minutes = Math.round(seconds / 60.0);
        return minutes < 60 ? minutes + " 分钟"
            : minutes / 60 + " 小时" + (minutes % 60 == 0 ? "" : " " + minutes % 60 + " 分钟");
    }
}
