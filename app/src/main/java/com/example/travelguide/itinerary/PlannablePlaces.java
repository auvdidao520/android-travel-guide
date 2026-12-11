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
 * <p>Filtering runs before {@link PlaceSelection#options}, so a
 * coordinate-less row cannot eat a slot under the picker's row cap and push
 * a valid place out of reach. Kept rows are not deduped here; that stays
 * with {@code PlaceSelection} (#87). The excluded count is deduped, so the
 * picker can say how many distinct places were hidden for lacking
 * coordinates when too few valid places remain.
 */
final class PlannablePlaces {
    private PlannablePlaces() {}

    /** Aligned kept names/IDs plus how many distinct places were excluded. */
    record Filtered(ArrayList<String> names, ArrayList<String> ids,
            int excludedNoCoordinate) {}

    static Filtered filter(List<String> names, List<String> ids,
            Set<String> plannableIds) {
        boolean paired = ids != null && names != null && ids.size() == names.size();
        ArrayList<String> keptNames = new ArrayList<>();
        ArrayList<String> keptIds = new ArrayList<>();
        LinkedHashSet<String> excluded = new LinkedHashSet<>();
        if (names != null) for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            if (name == null || name.trim().isEmpty()) continue;
            String id = paired ? ids.get(i) : null;
            if (id != null && plannableIds != null && plannableIds.contains(id)) {
                keptNames.add(name);
                keptIds.add(id);
            } else {
                // No aligned ID or no coordinate stop for it: this place
                // cannot be planned, so it is not offered at all.
                excluded.add(id != null && !id.trim().isEmpty()
                    ? "id:" + id : "name:" + name.trim());
            }
        }
        return new Filtered(keptNames, keptIds, excluded.size());
    }
}
