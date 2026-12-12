package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Normalizes the places handed to the chat page, keeping names and their original
 * place IDs aligned. Deduplication is by original ID when one is present: two
 * distinct POIs may share a display name (e.g. branches of the same chain), and
 * collapsing them by name would leave a full 3-place selection short. The name is
 * only the dedupe key for entries that carry no ID.
 */
final class PlaceSelection {
    private PlaceSelection() {}

    /** Aligned names/IDs; {@code ids} is null when no aligned ID list was supplied. */
    record Selection(ArrayList<String> names, ArrayList<String> ids) {}

    /**
     * Picker rows: {@code names}/{@code ids} are the real POI values handed on
     * when picked, {@code labels} is display-only text for the dialog rows.
     */
    record Options(ArrayList<String> names, ArrayList<String> ids, ArrayList<String> labels) {}

    /** Kept rows before labelling; {@code addresses} is null when not supplied aligned. */
    private record Kept(ArrayList<String> names, ArrayList<String> ids,
            ArrayList<String> addresses) {}

    static Selection normalize(List<String> names, List<String> ids, int maxPlaces) {
        Kept kept = select(names, ids, null, maxPlaces, true);
        return new Selection(kept.names(), kept.ids());
    }

    /**
     * Whether an incoming selection is exactly the one the chat already
     * holds -- same names, same original IDs, same order and the same
     * coordinate route JSON. Re-picking the identical three places on the
     * map must reuse the conversation (draft, messages, unsent input)
     * instead of clearing it (#250); any real difference starts a new
     * draft. A missing ID list or route on either side is a difference:
     * identity that cannot be verified is not identity.
     */
    static boolean sameSelection(List<String> currentNames, List<String> currentIds,
            String currentRouteJson, Selection incoming, String incomingRouteJson) {
        return incoming != null
            && currentNames != null && !currentNames.isEmpty()
            && currentNames.equals(incoming.names())
            && currentIds != null && currentIds.equals(incoming.ids())
            && currentRouteJson != null && currentRouteJson.equals(incomingRouteJson);
    }

    /**
     * Rows offered by the place picker, deduped by original ID so the same
     * place cannot be picked twice under two rows (which would normalize
     * back below 3 and block sending). Display names stay as supplied;
     * same-name branches with distinct IDs each keep their row. There is
     * deliberately no cap on candidates (#127): the picker's list scrolls,
     * and the only limit is how many places may be chosen (3), never how
     * many saved places may be chosen from.
     */
    static Options options(List<String> names, List<String> ids) {
        return options(names, ids, null);
    }

    /**
     * As {@link #options(List, List)}, with each candidate's address
     * aligned by index. When two kept rows share a name, their labels carry
     * the address so the branches can be told apart (#128); unique names and
     * rows without an address keep the bare name as label. Labels never feed
     * back into {@code names}: requests and storage keep the real POI name.
     */
    static Options options(List<String> names, List<String> ids, List<String> addresses) {
        Kept kept = select(names, ids, addresses, Integer.MAX_VALUE, false);
        Map<String, Integer> nameCounts = new HashMap<>();
        for (String name : kept.names()) nameCounts.merge(name.trim(), 1, Integer::sum);
        ArrayList<String> labels = new ArrayList<>(kept.names().size());
        for (int i = 0; i < kept.names().size(); i++) {
            String name = kept.names().get(i);
            String address = kept.addresses() == null ? null : kept.addresses().get(i);
            boolean colliding = nameCounts.getOrDefault(name.trim(), 0) > 1;
            labels.add(colliding && address != null && !address.trim().isEmpty()
                ? name.trim() + " · " + address.trim() : name);
        }
        return new Options(kept.names(), kept.ids(), labels);
    }

    /**
     * Picker rows to pre-check when the dialog reopens after recreation
     * (issue #241): the unsubmitted selection survives as place IDs in
     * the host's saved state, and rows are matched back by ID, in the
     * order the user checked them. IDs no longer offered drop out,
     * duplicates collapse, and at most 3 rows come back checked.
     */
    static ArrayList<Integer> restoredChosen(List<String> offeredIds,
                                             List<String> selectedIds) {
        ArrayList<Integer> chosen = new ArrayList<>();
        if (offeredIds == null || selectedIds == null) return chosen;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String id : selectedIds) {
            if (id == null || !seen.add(id)) continue;
            int index = offeredIds.indexOf(id);
            if (index >= 0 && chosen.size() < 3) chosen.add(index);
        }
        return chosen;
    }

    private static Kept select(List<String> names, List<String> ids, List<String> addresses,
            int max, boolean clean) {
        boolean paired = ids != null && names != null && ids.size() == names.size();
        boolean addressed = addresses != null && names != null
            && addresses.size() == names.size();
        ArrayList<String> keptNames = new ArrayList<>();
        ArrayList<String> keptIds = paired ? new ArrayList<>() : null;
        ArrayList<String> keptAddresses = addressed ? new ArrayList<>() : null;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        if (names != null) for (int i = 0; i < names.size() && keptNames.size() < max; i++) {
            String raw = names.get(i);
            if (raw == null || raw.trim().isEmpty()) continue;
            String name = raw.trim();
            if (clean) name = name.substring(0, name.offsetByCodePoints(0,
                Math.min(80, name.codePointCount(0, name.length()))));
            String id = paired ? ids.get(i) : null;
            String key = id != null && !id.trim().isEmpty() ? "id:" + id : "name:" + name;
            if (!seen.add(key)) continue;
            keptNames.add(clean ? name : raw);
            if (paired) keptIds.add(id);
            if (addressed) keptAddresses.add(addresses.get(i));
        }
        return new Kept(keptNames, keptIds, keptAddresses);
    }
}
