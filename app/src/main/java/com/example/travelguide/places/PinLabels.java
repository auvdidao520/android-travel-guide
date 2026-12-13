package com.example.travelguide.places;

/**
 * Chooser labels for notebook pin candidates, kept pure for host
 * tests. A unique name stays plain; a duplicate name gains its
 * address (coordinates when no address is saved) so two branches
 * never render identically (#264). The pin id is untouched, so
 * selection still saves the chosen place itself. The travel map's
 * pin drawer shares the rule via {@link #drawer} (#663).
 */
final class PinLabels {
    private PinLabels() {}

    static String candidate(String placeName, String placeAddress,
                            double latitude, double longitude, boolean duplicateName) {
        String name = placeName == null ? null : placeName.trim();
        if (!duplicateName || name == null || name.isEmpty()) return pin(placeName);
        String detail = placeAddress == null ? "" : placeAddress.trim();
        if (detail.isEmpty()) detail = String.format(java.util.Locale.US,
            "%.5f, %.5f", latitude, longitude);
        String suffix = " · " + detail;
        if (suffix.length() > 119) {
            // The distinguishing part of a long address is its tail
            // (door number), but pin() caps from the end, so two
            // branches sharing a prefix rendered identically (#462).
            // Keep the tail plus coordinates instead of the head.
            String tail = detail.substring(detail.length() - 80);
            if (Character.isLowSurrogate(tail.charAt(0))) tail = tail.substring(1);
            detail = "…" + tail + " · " + String.format(java.util.Locale.US,
                "%.5f, %.5f", latitude, longitude);
            suffix = " · " + detail;
        }
        if (name.length() + suffix.length() > 120) {
            int keep = Math.max(1, 120 - suffix.length());
            int end = Math.min(keep, name.length());
            // Keep whole characters (#359): a cut between an emoji's
            // two UTF-16 units would leave an illegal half-character
            // mid-label once the suffix is appended, pin validation
            // would reject it, and this valid place would vanish
            // from the chooser. Drop the split character instead.
            if (end > 0 && end < name.length()
                    && Character.isHighSurrogate(name.charAt(end - 1))) end--;
            name = name.substring(0, end).trim();
        }
        return pin(name + suffix);
    }

    /** One pin-drawer row's label inputs (#663). */
    record Row(String name, String note, String address,
               double latitude, double longitude, boolean demo) {}

    /**
     * Travel-map pin drawer labels (#663): rows were name-only, so
     * two same-name custom markers rendered identically and the
     * note telling them apart appeared only after tapping one --
     * which already jumps to that marker's coordinates. A unique
     * shown name (demo suffix included) stays plain; a duplicate
     * gains its differing note, else its differing address, else
     * its coordinates, reusing {@link #candidate}'s capping so a
     * long note keeps its distinguishing tail. Row order and the
     * tap target (the place itself) are untouched.
     */
    static java.util.List<String> drawer(java.util.List<Row> rows) {
        java.util.Map<String, Integer> nameCounts = new java.util.HashMap<>();
        java.util.Map<String, Integer> detailCounts = new java.util.HashMap<>();
        for (Row row : rows) {
            nameCounts.merge(shownName(row), 1, Integer::sum);
            detailCounts.merge(shownName(row) + "\0" + detail(row),
                1, Integer::sum);
        }
        java.util.List<String> labels = new java.util.ArrayList<>();
        for (Row row : rows) {
            String shown = shownName(row);
            String detail = detail(row);
            if (nameCounts.getOrDefault(shown, 0) <= 1) {
                labels.add(shown);
            } else if (!detail.isEmpty()
                    && detailCounts.getOrDefault(
                        shown + "\0" + detail, 0) <= 1) {
                labels.add(candidate(shown, detail,
                    row.latitude(), row.longitude(), true));
            } else if (Double.isFinite(row.latitude())
                    && Double.isFinite(row.longitude())
                    && Math.abs(row.latitude()) <= 90
                    && Math.abs(row.longitude()) <= 180) {
                labels.add(candidate(shown, "",
                    row.latitude(), row.longitude(), true));
            } else if (!detail.isEmpty()) {
                labels.add(candidate(shown, detail,
                    row.latitude(), row.longitude(), true));
            } else {
                labels.add(shown);
            }
        }
        return labels;
    }

    /**
     * Display-only detail aligned with a planner candidate (#816).
     * The picker labels same-name rows "name · detail" (#128), but
     * custom markers keep their distinguishing note in description
     * with an empty address, so address-only candidates rendered two
     * identical rows for different IDs/coordinates. A local marker's
     * note travels here -- with its coordinates, so even same-note
     * markers differ -- while a network place keeps its address and
     * its description never becomes a label. This text is only ever
     * shown locally: name, ID and coordinates handed to planning are
     * untouched, and the note joins no planning request.
     */
    static String plannerDetail(boolean localMarker, String note,
                                String address, double latitude,
                                double longitude) {
        boolean located = Double.isFinite(latitude)
            && Double.isFinite(longitude)
            && Math.abs(latitude) <= 90 && Math.abs(longitude) <= 180;
        String coordinates = located ? String.format(java.util.Locale.US,
            "%.5f, %.5f", latitude, longitude) : "";
        if (localMarker) {
            String text = oneLine(note);
            if (!text.isEmpty())
                return coordinates.isEmpty() ? text
                    : text + "（" + coordinates + "）";
            return coordinates;
        }
        String text = oneLine(address);
        return text.isEmpty() ? coordinates : text;
    }

    private static String shownName(Row row) {
        String name = oneLine(row.name());
        return row.demo() ? name + "（示例）" : name;
    }

    /** Note first (custom markers), else the saved address. */
    private static String detail(Row row) {
        String note = oneLine(row.note());
        return note.isEmpty() ? oneLine(row.address()) : note;
    }

    // One row line: whitespace/control runs (a note may keep its
    // line breaks) collapse to single spaces, as marker names do.
    private static String oneLine(String value) {
        return value == null ? "" : value.replaceAll(
            "[\\s\\p{Cc}\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029"
                + "\\u202F\\u205F\\u3000\\uFEFF]+", " ").strip();
    }

    /** Pin labels are capped at 120 chars; a longer POI name is truncated, not dropped. */
    static String pin(String name) {
        if (name == null) return null;
        String label = name.trim();
        if (label.length() <= 120) return label;
        int end = 120;
        if (Character.isHighSurrogate(label.charAt(end - 1))) end--;
        return label.substring(0, end).trim();
    }
}
