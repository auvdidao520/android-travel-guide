package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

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

    static Selection normalize(List<String> names, List<String> ids, int maxPlaces) {
        return select(names, ids, maxPlaces, true);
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
    static Selection options(List<String> names, List<String> ids) {
        return select(names, ids, Integer.MAX_VALUE, false);
    }

    private static Selection select(List<String> names, List<String> ids, int max, boolean clean) {
        boolean paired = ids != null && names != null && ids.size() == names.size();
        ArrayList<String> keptNames = new ArrayList<>();
        ArrayList<String> keptIds = paired ? new ArrayList<>() : null;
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
        }
        return new Selection(keptNames, keptIds);
    }
}
