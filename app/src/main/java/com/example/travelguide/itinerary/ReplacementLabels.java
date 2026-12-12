package com.example.travelguide.itinerary;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Display labels for the map editor's saved-place replacement picker
 * (issue #229), kept pure for host tests. Same-name candidates are
 * distinguished by address, falling back to (or, when the address
 * text also collides, adding) their coordinates, so two identical
 * rows can never silently save different places. Unique names stay
 * bare; the picker still submits the original stop id/coordinates.
 */
final class ReplacementLabels {
    private ReplacementLabels() {}

    record Candidate(String name, String address, double longitude, double latitude) {}

    static List<String> of(List<Candidate> candidates) {
        Map<String, Integer> nameCounts = new HashMap<>();
        Map<String, Integer> nameAddressCounts = new HashMap<>();
        for (Candidate candidate : candidates) {
            nameCounts.merge(candidate.name(), 1, Integer::sum);
            nameAddressCounts.merge(candidate.name() + "\n" + address(candidate),
                    1, Integer::sum);
        }
        List<String> labels = new ArrayList<>(candidates.size());
        for (Candidate candidate : candidates) {
            if (nameCounts.get(candidate.name()) == 1) {
                labels.add(candidate.name());
                continue;
            }
            String address = address(candidate);
            String detail = address;
            if (detail.isEmpty()
                    || nameAddressCounts.get(candidate.name() + "\n" + address) > 1) {
                String coordinates = String.format(Locale.CHINA, "%.5f, %.5f",
                        candidate.latitude(), candidate.longitude());
                detail = detail.isEmpty() ? coordinates : detail + " · " + coordinates;
            }
            labels.add(candidate.name() + "（" + detail + "）");
        }
        return labels;
    }

    private static String address(Candidate candidate) {
        return candidate.address() == null ? "" : candidate.address().trim();
    }
}
