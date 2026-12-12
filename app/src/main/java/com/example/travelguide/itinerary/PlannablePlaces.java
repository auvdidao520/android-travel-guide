package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Narrows picker candidates to places that can actually be planned: those
 * whose original ID has a usable coordinate stop. A search result without
 * coordinates stays visible in the ordinary place list, but must not be
 * offered as a pickable row here — picking it used to fill one of the 3
 * slots, enter the chat, and only fail when the route was submitted (#129).
 *
 * <p>Filtering runs before {@link PlaceSelection#options} (which has no
 * candidate cap, #127), and addresses are filtered in step with names/IDs
 * so same-name address labels (#128) stay aligned with surviving rows.
 * Kept rows are not deduped here; that stays
 * with {@code PlaceSelection} (#87). The excluded count is deduped, so the
 * picker can say how many distinct places were hidden for lacking
 * coordinates when too few valid places remain.
 */
final class PlannablePlaces {
    private PlannablePlaces() {}

    /**
     * Aligned kept names/IDs/addresses plus how many distinct places were
     * excluded; {@code addresses} is null when none were supplied aligned.
     */
    record Filtered(ArrayList<String> names, ArrayList<String> ids,
            ArrayList<String> addresses, int excludedNoCoordinate) {}

    static Filtered filter(List<String> names, List<String> ids,
            Set<String> plannableIds) {
        return filter(names, ids, null, plannableIds);
    }

    static Filtered filter(List<String> names, List<String> ids,
            List<String> addresses, Set<String> plannableIds) {
        boolean paired = ids != null && names != null && ids.size() == names.size();
        boolean addressed = addresses != null && names != null
            && addresses.size() == names.size();
        ArrayList<String> keptNames = new ArrayList<>();
        ArrayList<String> keptIds = new ArrayList<>();
        ArrayList<String> keptAddresses = addressed ? new ArrayList<>() : null;
        LinkedHashSet<String> excluded = new LinkedHashSet<>();
        if (names != null) for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            // Blank under the planner's Unicode trim (#445), not just
            // ASCII: a full-width-space-only name is never offered.
            if (name == null || name.replaceAll(
                    "[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]+",
                    "").isEmpty()) continue;
            String id = paired ? ids.get(i) : null;
            if (id != null && plannableIds != null && plannableIds.contains(id)) {
                keptNames.add(name);
                keptIds.add(id);
                if (addressed) keptAddresses.add(addresses.get(i));
            } else {
                // No aligned ID or no coordinate stop for it: this place
                // cannot be planned, so it is not offered at all.
                excluded.add(id != null && !id.strip().isEmpty()
                    ? "id:" + id : "name:" + name.strip());
            }
        }
        return new Filtered(keptNames, keptIds, keptAddresses, excluded.size());
    }
}
