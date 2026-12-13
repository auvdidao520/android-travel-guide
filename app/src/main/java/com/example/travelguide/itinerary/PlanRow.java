package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.List;

/**
 * One displayed itinerary row. The kind comes from the draft structure that
 * produced the row (a stop, a leg, or a note), never from the text: a place
 * may legally be named 「建议从南门进」 or 「提示：南门集合」 and must still
 * render as a numbered stop (#113), while real transport suggestions and
 * tips stay unnumbered detail rows.
 */
record PlanRow(Kind kind, String text, String time) {
    enum Kind { STOP, TRANSPORT, TIP }

    /**
     * Whether a pending leg's fresh road can actually be queried on
     * this device (#727): {@code QUEUED} a query is queued or running,
     * {@code AWAITING_CONSENT} granting AMap consent can still start
     * one, {@code UNCONFIGURED} this build has no AMap Android key so
     * no local query can ever be submitted. Only {@code QUEUED} may
     * promise 路线待查询.
     */
    enum RoadQuery { QUEUED, AWAITING_CONSENT, UNCONFIGURED }

    static PlanRow stop(String text) { return new PlanRow(Kind.STOP, text, null); }

    /**
     * A stop whose plan really returned an arrival window (legacy text
     * plan). The window travels as its own field so rendering never has
     * to guess a badge out of a place name that merely starts with a
     * clock time, e.g. 「08:30 西湖晨跑」 (#214).
     */
    static PlanRow timedStop(String time, String text) {
        return new PlanRow(Kind.STOP, text, time);
    }

    static PlanRow transport(String text) { return new PlanRow(Kind.TRANSPORT, text, null); }
    static PlanRow tip(String text) { return new PlanRow(Kind.TIP, text, null); }

    boolean numbered() { return kind == Kind.STOP; }

    /**
     * Row text that identifies the plan for save-state purposes (#192).
     * Transport rows are excluded: their label is re-derived whenever a
     * road result lands (路线待查询 -> 高德约 7 分钟, or a label appears
     * for a leg that had none), and that display update must not flip
     * 已保存 back to 保存行程 or make the same save look like a new
     * trip. Stops and tips keep their text — a stop legally named like
     * a transport label (#113) is still a stop here, by kind.
     */
    /**
     * Plain plan text stored as the history snapshot (#457). Every
     * row keeps its place, transport rows included, and a stop that
     * really carries an arrival window (legacy text plan) keeps it
     * beside its name instead of losing it at save time; rows with
     * no window gain none. Unlike {@link #identityText} this is the
     * record itself, so leg labels stay as shown when saved.
     */
    static String historyText(List<PlanRow> rows) {
        StringBuilder text = new StringBuilder();
        for (PlanRow row : rows) {
            if (text.length() > 0) text.append('\n');
            if (row.time() != null) text.append(row.time()).append(' ');
            text.append(snapshotText(row, Snapshot.HISTORY));
        }
        return text.toString();
    }

    private enum Snapshot { HISTORY, STOPS_ONLY }

    /** Only a transport row can lose a live query promise (#552, #727, #783). */
    private static String snapshotText(PlanRow row, Snapshot target) {
        String text = row.text();
        if (row.kind() != Kind.TRANSPORT) return text;
        int split = text.lastIndexOf(" · ");
        if (split < 0) return text;
        String status = text.substring(split);
        boolean history = target == Snapshot.HISTORY;
        // An unconfigured build still cannot query after a process restart.
        if (status.equals(" · 路线待查询") || status.equals(" · 同意高德地图后可查路线")
                || (history && status.equals(" · 本机未配置，不能查路"))) {
            return text.substring(0, split) + (history ? " · 保存时未获得用时" : " · 道路未恢复");
        }
        return text;
    }

    static String identityText(List<PlanRow> rows) {
        StringBuilder text = new StringBuilder();
        for (PlanRow row : rows) {
            if (row.kind() == Kind.TRANSPORT) continue;
            if (text.length() > 0) text.append('\n');
            if (row.time() != null) text.append(row.time()).append(' ');
            text.append(row.text());
        }
        return text.toString();
    }

    /**
     * Rows for an applied in-session edit (#148). A transport label is
     * carried over only for a leg the edit never touched -- still adjacent,
     * same direction, both endpoint coordinates unchanged -- exactly the
     * legs whose road the map keeps (#123); every changed or new leg gets
     * no old mode or duration. Tips are withdrawn as before: they may
     * describe the replaced stop or the old order. The pre-edit rows are
     * read structurally (STOP rows in route order, a TRANSPORT row belongs
     * to the leg after the stop above it), never by text; rows that do not
     * align with {@code before} attribute nothing, leaving stop names only.
     */
    static ArrayList<PlanRow> afterEdit(ItineraryRoute before, List<PlanRow> rows,
            ItineraryRoute edit) {
        ArrayList<PlanRow> result = new ArrayList<>();
        if (edit == null) return result;
        PlanRow[] legLabels = alignedLegLabels(before, rows);
        List<ItineraryRoute.Stop> stops = edit.stops();
        for (int i = 0; i < stops.size(); i++) {
            result.add(stop(stops.get(i).name));
            if (legLabels == null || i + 1 >= stops.size()) continue;
            PlanRow surviving = survivingLabel(before, legLabels, stops.get(i), stops.get(i + 1));
            if (surviving != null) result.add(surviving);
        }
        return result;
    }

    /**
     * Session rows re-labelled from the map draft's leg results (#162).
     * A leg an edit changed shows its queried mode and state: pending
     * while the fresh road is still being queried, the real duration
     * once it lands, or an explicit unavailable with no invented time
     * when the query found no road. Legs with no known result (public
     * transit, or an original leg the draft never resolved) keep the
     * label they already had, and tips stay where they were. Returns
     * null — syncing nothing — when the preview is not this route
     * (stale draft), the rows do not align with it, or the preview
     * belongs to a different draft revision than this session's
     * (#422): identical stops in identical order are still another
     * plan, and its modes/durations must not rewrite this session's
     * labels when the page is merely restored. An unconfirmed (null)
     * session revision owns no preview and syncs nothing.
     */
    static ArrayList<PlanRow> withRoadResults(ItineraryRoute route, List<PlanRow> rows,
            TripMapPreview preview, String revision, RoadQuery query) {
        if (route == null || rows == null || preview == null || preview.route() == null
                || revision == null || !revision.equals(preview.draftRevision())) {
            return null;
        }
        List<ItineraryRoute.Stop> stops = route.stops();
        List<ItineraryRoute.Stop> previewStops = preview.route().stops();
        if (previewStops.size() != stops.size()
                || preview.legs().size() != Math.max(0, stops.size() - 1)) return null;
        for (int i = 0; i < stops.size(); i++) {
            ItineraryRoute.Stop stop = stops.get(i), shown = previewStops.get(i);
            if (!stop.id.equals(shown.id) || stop.latitude != shown.latitude
                    || stop.longitude != shown.longitude) return null;
            if (i + 1 < stops.size()) {
                TripMapPreview.Leg leg = preview.legs().get(i);
                if (!leg.fromId().equals(stop.id)
                        || !leg.toId().equals(stops.get(i + 1).id)) return null;
            }
        }
        PlanRow[] oldLabels = alignedLegLabels(route, rows);
        if (oldLabels == null) return null;
        if (preview.stopsOnly()) {
            // A reclaimed process lost its queries, not the saved durations (#783).
            ArrayList<PlanRow> restored = new ArrayList<>(rows.size());
            for (PlanRow row : rows) {
                String label = snapshotText(row, Snapshot.STOPS_ONLY);
                restored.add(label.equals(row.text()) ? row : transport(label));
            }
            return restored;
        }
        // Tips belong to the stop above them and keep that place; only
        // the transport row after each stop is re-derived.
        List<List<PlanRow>> tips = new ArrayList<>();
        for (int i = 0; i < stops.size(); i++) tips.add(new ArrayList<>());
        List<PlanRow> trailing = new ArrayList<>();
        int stopIndex = -1;
        for (PlanRow row : rows) {
            switch (row.kind()) {
                case STOP -> stopIndex++;
                case TIP -> {
                    if (stopIndex < 0) trailing.add(row);
                    else tips.get(stopIndex).add(row);
                }
                case TRANSPORT -> { }
            }
        }
        ArrayList<PlanRow> result = new ArrayList<>(trailing);
        for (int i = 0; i < stops.size(); i++) {
            result.add(stop(stops.get(i).name));
            result.addAll(tips.get(i));
            if (i >= preview.legs().size()) continue;
            PlanRow label = roadLabel(preview.legs().get(i), oldLabels[i], query);
            if (label != null) result.add(label);
        }
        return result;
    }

    /** The label one leg's road result earns, or its previous label when unknown. */
    private static PlanRow roadLabel(TripMapPreview.Leg leg, PlanRow previous,
            RoadQuery query) {
        if (leg.walking() == null) return previous;
        String mode = leg.walking() ? "步行" : "打车";
        if (leg.roadPending()) {
            // A pending leg is only 待查询 when a local query can really
            // be submitted (#727): without a configured key nothing is
            // ever sent, and without consent nothing is sent until the
            // user grants it on the map page. The edited stops stay;
            // no polyline or duration is invented either way.
            return transport("建议" + mode + switch (query) {
                case QUEUED -> " · 路线待查询";
                case AWAITING_CONSENT -> " · 同意高德地图后可查路线";
                case UNCONFIGURED -> " · 本机未配置，不能查路";
            });
        }
        if (leg.roadSeconds() > 0) {
            return transport("建议" + mode + " · 高德约 "
                    + RouteEstimate.duration(new RouteEstimate.Result(leg.roadSeconds(), List.of())));
        }
        if (leg.roadSeconds() < 0) return transport("建议" + mode + " · 暂无高德路线");
        return previous;
    }

    /** Transport row per pre-edit leg, or null when rows do not align with the route. */
    private static PlanRow[] alignedLegLabels(ItineraryRoute before, List<PlanRow> rows) {
        if (before == null || rows == null) return null;
        List<ItineraryRoute.Stop> stops = before.stops();
        PlanRow[] labels = new PlanRow[Math.max(0, stops.size() - 1)];
        int stopIndex = -1;
        for (PlanRow row : rows) {
            if (row == null) return null;
            switch (row.kind()) {
                case STOP -> {
                    stopIndex++;
                    if (stopIndex >= stops.size()
                            || !stops.get(stopIndex).name.equals(row.text())) return null;
                }
                case TRANSPORT -> {
                    if (stopIndex < 0 || stopIndex >= labels.length
                            || labels[stopIndex] != null) return null;
                    labels[stopIndex] = row;
                }
                case TIP -> { }
            }
        }
        return stopIndex == stops.size() - 1 ? labels : null;
    }

    /** The old label for this directed pair, only if both endpoints kept their coordinates. */
    private static PlanRow survivingLabel(ItineraryRoute before, PlanRow[] labels,
            ItineraryRoute.Stop from, ItineraryRoute.Stop to) {
        List<ItineraryRoute.Stop> stops = before.stops();
        for (int i = 0; i < labels.length; i++) {
            ItineraryRoute.Stop oldFrom = stops.get(i), oldTo = stops.get(i + 1);
            if (oldFrom.id.equals(from.id) && oldTo.id.equals(to.id)
                    && oldFrom.latitude == from.latitude && oldFrom.longitude == from.longitude
                    && oldTo.latitude == to.latitude && oldTo.longitude == to.longitude) {
                return labels[i];
            }
        }
        return null;
    }

    // Saved-state form: a control-char marker plus a kind code, so the kind
    // survives recreation without ever being re-derived from the text.
    String encode() {
        if (time != null) return "\u0001T" + time + "\u0002" + text;
        char code = switch (kind) {
            case STOP -> 'S';
            case TRANSPORT -> 'R';
            case TIP -> 'N';
        };
        return "\u0001" + code + text;
    }

    static PlanRow decode(String stored) {
        if (stored.length() >= 2 && stored.charAt(0) == '\u0001') {
            String text = stored.substring(2);
            if (stored.charAt(1) == 'T') {
                int split = text.indexOf('\u0002');
                if (split > 0) return timedStop(text.substring(0, split), text.substring(split + 1));
                return stop(text);
            }
            return switch (stored.charAt(1)) {
                case 'S' -> stop(text);
                case 'R' -> transport(text);
                case 'N' -> tip(text);
                default -> stop(text);
            };
        }
        // Rows saved before kinds existed carry no marker; only those fall
        // back to the old prefix reading, exactly as they rendered then.
        if (stored.startsWith("建议")) return transport(stored);
        if (stored.startsWith("提示：")) return tip(stored);
        return stop(stored);
    }
}
